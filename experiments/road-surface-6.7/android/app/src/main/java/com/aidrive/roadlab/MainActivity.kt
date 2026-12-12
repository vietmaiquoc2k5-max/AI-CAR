package com.aidrive.roadlab

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.*
import com.aidrive.assist.ai.Yolo26nDetector
import com.aidrive.assist.ai.VietnamTrafficSignDetector
import com.aidrive.assist.ai.ObjectTracker
import android.os.*
import android.util.Log
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.aidrive.assist.road.*
import org.json.*
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.*

/** Isolated prediction viewer. No safe-road claim, distance, lane inference or driving alerts. */
class MainActivity : ComponentActivity() {
    private val worker=Executors.newSingleThreadScheduledExecutor()
    private val handler=Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var preview: ImageView
    private var displayed: Bitmap?=null
    private var runner: RoadRunner?=null
    private var streaming: StreamingVideo?=null
    private var vehicles: Yolo26nDetector?=null
    private var signs: VietnamTrafficSignDetector?=null
    private val tracker=ObjectTracker()
    private val decoderEvents=java.util.concurrent.ConcurrentLinkedQueue<JSONObject>()
    private var cameraProvider: ProcessCameraProvider?=null
    private val limiter=RoadFrameGate()
    private val publication=MaskPublicationGate()
    private val rows=JSONArray()
    private val events=JSONArray()
    private val renderEvents=java.util.concurrent.ConcurrentLinkedQueue<JSONObject>()
    private val report=JSONObject()
    @Volatile private var stopped=false
    private var startMs=0L
    @Volatile private var session=1L
    @Volatile private var identity="fixture:kitti-demo"
    private var frames=0
    private var dropped=0
    private var lastMask: ByteArray?=null
    private var lastOverlayPixels: IntArray?=null
    private var lastWidth=0
    private var lastHeight=0
    private val mode get()=intent.getStringExtra("mode") ?: "off"
    private val source get()=intent.getStringExtra("source") ?: "fixtures"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        status=TextView(this).apply {text="Phase 6.7.1  |  OFF\nExperimental mask only  |  no driving guidance"}
        preview=ImageView(this).apply {scaleType=ImageView.ScaleType.FIT_CENTER}
        root.addView(status);root.addView(preview,LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
        if(mode=="off") return
        report.put("mode",mode).put("source",source).put("abi",Build.SUPPORTED_ABIS[0]).put("api",Build.VERSION.SDK_INT)
        worker.execute {
            try {
                events.put(JSONObject().put("event","BEFORE_LOAD").put("pss_kib",Debug.getPss()))
                runner=RoadRunner(this,mode,intent.getStringExtra("ep")=="nnapi")
                report.put("hardware_requested",intent.getStringExtra("ep")=="nnapi")
                report.put("co_run",intent.getBooleanExtra("co_run",false))
                if(intent.getBooleanExtra("co_run",false)) {
                    vehicles=Yolo26nDetector.create(this)
                    signs=VietnamTrafficSignDetector.create(this)
                    report.put("vehicle_backend",vehicles!!.accelerator).put("sign_backend",signs!!.backend)
                }
                events.put(JSONObject().put("event","AFTER_LOAD").put("pss_kib",Debug.getPss()))
                if(source=="video") {
                    val file=File(getExternalFilesDir(null),"test.mp4");check(file.exists())
                    val digest=MessageDigest.getInstance("SHA-256")
                    file.inputStream().use {stream->val buffer=ByteArray(65536);while(true){val n=stream.read(buffer);if(n<0)break;digest.update(buffer,0,n)}}
                    identity=digest.digest().joinToString("") {"%02x".format(it)}
                    streaming=StreamingVideo(file,intent.getIntExtra("seek_every_seconds",0), { generation ->
                        session=generation
                        publication.reset(identity,generation)
                        decoderEvents.add(JSONObject().put("event","VIDEO_SESSION").put("session",generation))
                        handler.post {preview.setImageDrawable(null);displayed=null}
                    }, {error -> fail(error)})
                } else if(source=="camera") identity="camera:unverified-before-bind"
                publication.reset(identity,session)
                startMs=SystemClock.elapsedRealtime()
                handler.postDelayed({ stopRun() },intent.getIntExtra("seconds",20).coerceIn(5,1200)*1000L)
                if(source=="camera") handler.post {startCamera()} else {
                    streaming?.start()
                    tick()
                }
            } catch(e: Throwable) {fail(e)}
        }
    }

    private fun tick() {
        if(stopped) return
        val acquired=SystemClock.elapsedRealtime()
        if(source=="video") {
            val video=checkNotNull(streaming)
            if(!limiter.ready(acquired)) {worker.schedule({tick()},25,TimeUnit.MILLISECONDS);return}
            val frame=video.take()
            if(frame==null) {worker.schedule({tick()},25,TimeUnit.MILLISECONDS);return}
            check(limiter.acquire(acquired))
            try {
                if(frame!=null) process(frame.bitmap,frame.ptsMs,frame.dueMs,frame.session)
            } catch(e:Throwable) {fail(e)} finally {if(frame!=null)video.recycle(frame);limiter.release()}
            if(!stopped)worker.schedule({tick()},25,TimeUnit.MILLISECONDS)
            return
        }
        if(!limiter.acquire(acquired)){dropped++;worker.schedule({tick()},50,TimeUnit.MILLISECONDS);return}
        try {
            val fixture=intent.getIntExtra("fixture",-1)
            val name=if(fixture>=0) "gt$fixture.png" else "fixture${frames%3}.png"
            val image=assets.open(name).use {BitmapFactory.decodeStream(it)}
            try {process(image,acquired-startMs,acquired,session)} finally {image.recycle()}
        } catch(e: Throwable) {fail(e)} finally {limiter.release()}
        if(!stopped) worker.schedule({tick()},max(1,1000-(SystemClock.elapsedRealtime()-acquired)),TimeUnit.MILLISECONDS)
    }

    @androidx.annotation.OptIn(markerClass=[androidx.camera.camera2.interop.ExperimentalCamera2Interop::class])
    private fun startCamera() {
        try {
            check(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)
            val future=ProcessCameraProvider.getInstance(this)
            future.addListener({
                try {
                    if(stopped)return@addListener
                    cameraProvider=future.get()
                    val analyzer=ImageAnalysis.Builder().setTargetResolution(android.util.Size(640,480))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                    analyzer.setAnalyzer(worker) { image ->
                        val acquired=SystemClock.elapsedRealtime()
                        if(stopped || !limiter.acquire(acquired)){dropped++;image.close();return@setAnalyzer}
                        try {
                            val raw=image.toBitmap()
                            val upright=if(image.imageInfo.rotationDegrees==0)raw else Bitmap.createBitmap(raw,0,0,raw.width,raw.height,Matrix().apply {postRotate(image.imageInfo.rotationDegrees.toFloat())},true)
                            try {process(upright,image.imageInfo.timestamp/1000000,acquired,session)} finally {if(upright!==raw)upright.recycle();raw.recycle()}
                        } catch(e: Throwable){fail(e)} finally {image.close();limiter.release()}
                    }
                    val camera=cameraProvider!!.bindToLifecycle(this,CameraSelector.DEFAULT_BACK_CAMERA,analyzer)
                    identity="camera:"+androidx.camera.camera2.interop.Camera2CameraInfo.from(camera.cameraInfo).cameraId
                    publication.reset(identity,session)
                    report.put("camera_id",identity)
                }catch(e:Throwable){fail(e)}
            },ContextCompat.getMainExecutor(this))
        }catch(e:Throwable){fail(e)}
    }

    private fun process(original: Bitmap,sourceMs: Long,acquired: Long,frameSession: Long) {
        if(stopped)return
        val started=System.nanoTime()
        // Bounded display/inference source size; no full-resolution UI-mask loop on phone video.
        val scale=min(1f,min(640f/original.width,384f/original.height))
        val image=if(scale==1f)original else Bitmap.createScaledBitmap(original,max(1,(original.width*scale).roundToInt()),max(1,(original.height*scale).roundToInt()),true)
        try {
            val stamp=MaskStamp(identity,frameSession,sourceMs,acquired)
            if(SystemClock.elapsedRealtime()-acquired !in 0..1500 || frameSession!=session) {dropped++;return}
            val result=checkNotNull(runner).infer(image)
            // Co-run all three actual models on the same selected frame, one background owner.
            // Publish only after the complete workload; no optimistic timestamp before detector work.
            val coStart=System.nanoTime()
            val vehicleFrame=vehicles?.detect(image,collectDiagnostics=false)
            val signFrame=signs?.detect(image)
            vehicleFrame?.let {tracker.update(it.detections,sourceMs)}
            val coMs=(System.nanoTime()-coStart)/1e6
            val pixels=IntArray(image.width*image.height);image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
            for(i in pixels.indices) if(result.mask[i].toInt()==1) {
                val c=pixels[i];pixels[i]=Color.rgb((Color.red(c)*.68).toInt(),(Color.green(c)*.68+81.6).toInt().coerceAtMost(255),(Color.blue(c)*.68).toInt())
            }
            val overlay=Bitmap.createBitmap(pixels,image.width,image.height,Bitmap.Config.ARGB_8888)
            // Keep one bounded last prediction for artifact export after inference stops.
            lastMask=result.mask;lastOverlayPixels=pixels;lastWidth=image.width;lastHeight=image.height
            val sampledPss=Debug.getPss()
            val now=SystemClock.elapsedRealtime();val accepted=publication.accept(stamp,now)
            frames++
            val frameIndex=frames
            rows.put(JSONObject().put("frame",frames).put("session",frameSession).put("source_stamp_ms",sourceMs)
                .put("completion_elapsed_ms",now).put("age_ms",now-acquired).put("inference_ms",result.inferenceMs)
                .put("co_pipeline_ms",coMs).put("vehicle_count",vehicleFrame?.detections?.size ?: JSONObject.NULL)
                .put("sign_count",signFrame?.detections?.size ?: JSONObject.NULL)
                .put("vehicle_inference_ms",vehicleFrame?.inferenceMs ?: JSONObject.NULL)
                .put("sign_inference_ms",signFrame?.inferenceMs ?: JSONObject.NULL)
                .put("model_pipeline_ms",result.pipelineMs).put("pipeline_ms",(System.nanoTime()-started)/1e6)
                .put("width",image.width).put("height",image.height).put("road_pixels",result.mask.count {it.toInt()==1})
                .put("output_shape",JSONArray(result.outputShape)).put("accepted_for_publication",accepted).put("pss_kib",sampledPss))
            Log.i("Road67","FRAME source=$source mode=$mode index=$frames age=${now-acquired} accepted=$accepted")
            if(accepted) handler.post {
                val uiAge=SystemClock.elapsedRealtime()-stamp.acquiredElapsedMs
                if(!stopped && session==stamp.session && uiAge in 0..1500) {
                    renderEvents.add(JSONObject().put("frame",frameIndex).put("age_at_setimage_ms",uiAge).put("session",stamp.session))
                    preview.setImageDrawable(null);displayed?.recycle();displayed=overlay;preview.setImageBitmap(overlay)
                    status.text="Phase 6.7.1  |  $mode  |  $source  |  frame $frames\nPredicted mask, not a safe-driving corridor\n${result.inferenceMs.toInt()} ms inference"
                    handler.postDelayed({if(!stopped && displayed===overlay){preview.setImageDrawable(null);displayed=null;overlay.recycle();status.append("\nMASK EXPIRED")}},max(0,stamp.acquiredElapsedMs+1500-SystemClock.elapsedRealtime()))
                }else {
                    overlay.recycle()
                    if(!stopped) {preview.setImageDrawable(null);displayed=null;status.text="MASK UNAVAILABLE / STALE AT RENDER"}
                }
            } else {overlay.recycle();handler.post {preview.setImageDrawable(null);displayed?.recycle();displayed=null;status.text="MASK UNAVAILABLE / STALE"}}
        }finally {if(image!==original)image.recycle()}
    }

    private fun fail(e:Throwable){Log.e("Road67","FAILED",e);report.put("error",e.toString());handler.post {preview.setImageDrawable(null);displayed=null;status.text="FAILED ? mask unavailable: ${e.message}";stopRun()}}
    private fun stopRun(){
        if(stopped)return
        stopped=true
        if(mode=="off")return
        cameraProvider?.unbindAll()
        worker.execute {
            try {
                streaming?.close()
                streaming?.let {report.put("decoder",JSONObject().put("decoded",it.decoded).put("skipped",it.skipped).put("latest_replaced",it.replaced).put("resets",it.resets))}
                streaming=null
                vehicles?.close();vehicles=null;signs?.close();signs=null
                runner?.let {it.close();report.put("road_backend_request",it.backend).put("road_fallback_reason",it.fallbackReason ?: JSONObject.NULL).put("road_provider_profile",it.providerProfile)}
                runner=null
                report.put("decoder_events",JSONArray(decoderEvents.toList()))
                report.put("age_basis",if(source=="video") "elapsedRealtime PTS playback deadline, includes decode and latest-slot wait" else "elapsedRealtime acquisition before conversion")
                report.put("fixture_index",intent.getIntExtra("fixture",-1))
                events.put(JSONObject().put("event","CLOSED").put("pss_kib",Debug.getPss()))
                val mask=lastMask
                val colors=lastOverlayPixels
                if(mask!=null && colors!=null) {
                    val mono=IntArray(mask.size) {if(mask[it].toInt()==1)Color.WHITE else Color.BLACK}
                    val maskBitmap=Bitmap.createBitmap(mono,lastWidth,lastHeight,Bitmap.Config.ARGB_8888)
                    val overlayBitmap=Bitmap.createBitmap(colors,lastWidth,lastHeight,Bitmap.Config.ARGB_8888)
                    try {
                        File(filesDir,"mask-last.png").outputStream().use {maskBitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
                        File(filesDir,"overlay-last.png").outputStream().use {overlayBitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
                    } finally {maskBitmap.recycle();overlayBitmap.recycle()}
                    lastMask=null;lastOverlayPixels=null
                }
                report.put("artifact_policy","last prediction exported after stop; no per-frame PNG I/O")
                val maps=File("/proc/self/maps").readLines().filter {"libonnxruntime" in it};check(maps.isNotEmpty())
                report.put("rows",rows).put("events",events).put("ui_setimage_events",JSONArray(renderEvents.toList())).put("dropped",dropped).put("duration_ms",SystemClock.elapsedRealtime()-startMs).put("native_library_maps",JSONArray(maps))
                File(filesDir,"report.json").writeText(report.toString(2));Log.i("Road67","COMPLETE report.json frames=$frames")
                handler.post {status.append("\nCOMPLETE  |  last image is a static prediction")}
            } catch(e:Throwable){Log.e("Road67","FAILED_CLOSE",e)}
        }
    }
    override fun onDestroy(){stopRun();worker.shutdown();preview.setImageDrawable(null);displayed=null;super.onDestroy()}
}
