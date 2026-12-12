package com.aidrive.distancelab

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.*
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaMetadataRetriever
import android.os.*
import android.util.Log
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import ai.onnxruntime.*
import com.aidrive.assist.ai.*
import com.aidrive.assist.distance.*
import org.json.*
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.*

/** Separate internal research app. Default OFF; no alerts and no approved metre display. */
class MainActivity : ComponentActivity() {
    private val worker=Executors.newSingleThreadScheduledExecutor()
    private val handler=Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private var depth: MetricDepthRunner?=null
    private var detector: Yolo26nDetector?=null
    private var signs: VietnamTrafficSignDetector?=null
    private val tracker=ObjectTracker(maxMissedDurationMs=2500)
    private val estimator=VehicleDistanceEstimator()
    private val gate=LatestFrameGate()
    private var provider: ProcessCameraProvider?=null
    private var retriever: MediaMetadataRetriever?=null
    private val rows=JSONArray()
    private val events=JSONArray()
    private val report=JSONObject()
    @Volatile private var stopped=false
    private var finished=false
    private var epoch=1L
    private var previousSourceMs=-1L
    private var started=0L
    private var acquired=0
    private var dropped=0
    private var lastEnabled: Boolean?=null
    @Volatile private lateinit var sourceIdentity: String
    private val mode get()=intent.getStringExtra("mode") ?: "off"
    private val source get()=intent.getStringExtra("source") ?: "fixtures"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status=TextView(this).apply { text="Distance 6.6 internal lab\nOFF · -- m\nCalibration/scale not validated" }
        setContentView(status)
        report.put("mode",mode).put("source",source).put("abi",Build.SUPPORTED_ABIS[0]).put("api",Build.VERSION.SDK_INT)
        if(mode=="off") return
        val seconds=intent.getIntExtra("seconds",30).coerceIn(5,1800)
        started=SystemClock.elapsedRealtime()
        worker.execute {
            try {
                report.put("camera_characteristics",cameraMetadata())
                metric3dCheck() // actual ORT model inference, closed before the selected depth workload
                if(source=="video") {
                    val file=File(getExternalFilesDir(null),"test.mp4")
                    check(file.exists()) { "Push the local user-selected MP4 first" }
                    sourceIdentity=file.inputStream().use { stream ->
                        val digest=MessageDigest.getInstance("SHA-256"); val bytes=ByteArray(65536)
                        while(true) {val n=stream.read(bytes);if(n<0) break;digest.update(bytes,0,n)}
                        digest.digest().joinToString("") {"%02x".format(it)}
                    }
                    retriever=MediaMetadataRetriever().apply {setDataSource(file.path)}
                } else sourceIdentity=if(source=="camera") "emulator-back-camera-unverified" else "kitti-demo-fixtures"
                started=SystemClock.elapsedRealtime()
                handler.postDelayed({ stopRun() },seconds*1000L)
                if(source=="camera") handler.post { startCamera() } else tick()
            } catch(e: Throwable) { fail(e) }
        }
    }

    private fun cameraMetadata(): JSONArray {
        val manager=getSystemService(Context.CAMERA_SERVICE) as CameraManager
        return JSONArray(manager.cameraIdList.map { id ->
            val c=manager.getCameraCharacteristics(id)
            JSONObject().put("camera_id",id).put("intrinsics_raw",c.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)?.let {JSONArray(it.toList())})
                .put("focal_lengths_mm",c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.let {JSONArray(it.toList())})
                .put("sensor_size_mm",c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.toString())
                .put("active_array",c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.toShortString())
                .put("distortion_raw",c.get(CameraCharacteristics.LENS_DISTORTION)?.let {JSONArray(it.toList())})
                .put("sensor_orientation",c.get(CameraCharacteristics.SENSOR_ORIENTATION))
                .put("calibrated_profile_created",false)
        })
    }

    private fun metric3dCheck() {
        val env=OrtEnvironment.getEnvironment()
        val opts=OrtSession.SessionOptions().apply {setIntraOpNumThreads(2)}
        val file=File(filesDir,"metric3d.onnx")
        if(!file.exists()) assets.open("metric3d.onnx").use {src->file.outputStream().use {src.copyTo(it)}}
        val timing=JSONArray()
        try { env.createSession(file.path,opts).use { session ->
            for(name in listOf("0000000005.png","0000000050.png","0000000100.png")) {
                val im=assets.open(name).use {BitmapFactory.decodeStream(it)}
                try {
                    val side=min(im.width,im.height)
                    val crop=Bitmap.createBitmap(im,(im.width-side)/2,(im.height-side)/2,side,side)
                    val scaled=Bitmap.createScaledBitmap(crop,280,280,true)
                    val pixels=IntArray(280*280); scaled.getPixels(pixels,0,280,0,0,280,280)
                    val values=FloatArray(3*280*280)
                    for(i in pixels.indices) {values[i]=Color.red(pixels[i]).toFloat();values[pixels.size+i]=Color.green(pixels[i]).toFloat();values[2*pixels.size+i]=Color.blue(pixels[i]).toFloat()}
                    if(scaled!==crop) scaled.recycle(); if(crop!==im) crop.recycle()
                    OnnxTensor.createTensor(env,FloatBuffer.wrap(values),longArrayOf(1,3,280,280)).use { tensor ->
                        val start=System.nanoTime()
                        session.run(mapOf("pixel_values" to tensor)).use { result ->
                            val data=(result.get("predicted_depth").get() as OnnxTensor).floatBuffer
                            val out=FloatArray(data.remaining()); data.get(out)
                            check(out.size==280*280 && out.all {it.isFinite()})
                            timing.put(JSONObject().put("image",name).put("ms",(System.nanoTime()-start)/1e6).put("finite",out.size))
                        }
                    }
                } finally {im.recycle()}
            }
        } } finally {opts.close()}
        val maps=File("/proc/self/maps").readLines().filter {"libonnxruntime" in it}
        check(maps.isNotEmpty())
        report.put("metric3d_probe",timing).put("ort_native_maps",JSONArray(maps))
        event("METRIC3D_COMPLETE_CLOSED")
    }

    private fun tick() {
        if(stopped) return
        val now=SystemClock.elapsedRealtime()
        if(!gate.tryAcquire(now)) {dropped++;worker.schedule({tick()},50,TimeUnit.MILLISECONDS);return}
        try {
            if(source=="video") {
                val r=checkNotNull(retriever)
                val duration=r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                val elapsed=now-started
                val seekEvery=intent.getIntExtra("seek_every_seconds",0)
                val seekEpoch=if(seekEvery>0) elapsed/(seekEvery*1000) else 0
                val stamp=(elapsed+seekEpoch*20000)%duration
                val previousSegment=report.optLong("last_seek_segment",-1)
                if(previousSegment!=seekEpoch || stamp<previousSourceMs) {epoch++;tracker.reset();estimator.reset(null);event("SEEK_OR_VIDEO_LOOP");report.put("last_seek_segment",seekEpoch)}
                previousSourceMs=stamp
                val frame=r.getFrameAtTime(stamp*1000,MediaMetadataRetriever.OPTION_CLOSEST) ?: error("Decode MP4 frame")
                try { process(frame,stamp,now) } finally {frame.recycle()}
            } else {
                val names=listOf("0000000005.png","0000000050.png","0000000100.png")
                val frame=assets.open(names[acquired%3]).use {BitmapFactory.decodeStream(it)}
                try {process(frame,(now-started),now)} finally {frame.recycle()}
            }
        } catch(e: Throwable) { fail(e) } finally {gate.release()}
        if(!stopped) worker.schedule({tick()},max(1,1000-(SystemClock.elapsedRealtime()-now)),TimeUnit.MILLISECONDS)
    }

    @androidx.annotation.OptIn(markerClass=[androidx.camera.camera2.interop.ExperimentalCamera2Interop::class])
    private fun startCamera() {
        try {
            check(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)
            val future=ProcessCameraProvider.getInstance(this)
            future.addListener({
                try {
                    if(stopped) return@addListener
                    provider=future.get()
                    val analysis=ImageAnalysis.Builder().setTargetResolution(android.util.Size(640,480))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                    analysis.setAnalyzer(worker) { image ->
                        val now=SystemClock.elapsedRealtime()
                        if(stopped || !gate.tryAcquire(now)) {dropped++;image.close();return@setAnalyzer}
                        try {
                            val raw=image.toBitmap()
                            val oriented=if(image.imageInfo.rotationDegrees==0) raw else Bitmap.createBitmap(raw,0,0,raw.width,raw.height,Matrix().apply {postRotate(image.imageInfo.rotationDegrees.toFloat())},true)
                            try {process(oriented,image.imageInfo.timestamp/1000000,now)} finally {if(oriented!==raw) oriented.recycle();raw.recycle()}
                        } catch(e: Throwable) {fail(e)} finally {image.close();gate.release()}
                    }
                    val bound=provider!!.bindToLifecycle(this,CameraSelector.DEFAULT_BACK_CAMERA,analysis)
                    sourceIdentity=androidx.camera.camera2.interop.Camera2CameraInfo.from(bound.cameraInfo).cameraId
                    report.put("active_camera_id",sourceIdentity)
                    event("CAMERAX_BOUND")
                } catch(e: Throwable) {fail(e)}
            },ContextCompat.getMainExecutor(this))
        } catch(e: Throwable) {fail(e)}
    }

    private fun process(bitmap: Bitmap,stamp: Long,captured: Long) {
        if(stopped) return
        acquired++
        val toggle=intent.getIntExtra("toggle_every_seconds",0)
        val enabled=toggle<=0 || ((SystemClock.elapsedRealtime()-started)/(toggle*1000))%2L==0L
        if(lastEnabled!=enabled) {
            closeModels();tracker.reset();epoch++;estimator.reset(null);event(if(enabled) "ENABLED" else "DISABLED");lastEnabled=enabled
        }
        if(!enabled) return
        val startedNs=System.nanoTime()
        val runner=depth ?: MetricDepthRunner.create(this).also {depth=it;event("DEPTH_LOADED_${it.backend}")}
        val detections=if(mode in listOf("vehicles","signs")) {
            val yolo=detector ?: Yolo26nDetector.create(this).also {detector=it}
            yolo.detect(bitmap,collectDiagnostics=false).detections
        } else emptyList()
        val tracks=tracker.update(detections,stamp)
        val d=runner.infer(bitmap)
        val signCount=if(mode=="signs") {
            val sign=signs ?: VietnamTrafficSignDetector.create(this).also {signs=it}
            sign.detect(bitmap).detections.size
        } else 0
        val sourceKey=SourceKey(if(source=="camera") SourceKind.CAMERA else if(source=="video") SourceKind.VIDEO else SourceKind.FIXTURE,sourceIdentity,epoch)
        val results=estimator.estimate(DepthFrame(sourceKey,stamp,captured,DepthGeometry.centerSquare(bitmap.width,bitmap.height,518),d.values,"b6baf9e88a898350a9c2f517eaf26f638e0f6d53c33775157df51d69dcdba75a"),
            tracks.filter {it.trackId!=null && it.detection.classId in setOf(2,3,5,7)}.map {t->
                val b=t.detection.bounds;VehicleSample(t.trackId!!,t.detection.classId,Box(b.left,b.top,b.right,b.bottom),t.detection.confidence,t.missedFramesBeforeMatch)
            },SystemClock.elapsedRealtime())
        val latency=(System.nanoTime()-startedNs)/1e6
        val row=JSONObject().put("index",acquired).put("source_stamp_ms",stamp).put("session",epoch).put("completion_elapsed_ms",SystemClock.elapsedRealtime())
            .put("capture_to_completion_ms",SystemClock.elapsedRealtime()-captured).put("pipeline_ms",latency).put("depth_inference_ms",d.inferenceMs)
            .put("pss_kib",Debug.getPss()).put("finite_depth",d.finiteValues).put("vehicles",results.size).put("signs",signCount)
            .put("results",JSONArray(results.map {JSONObject().put("track_id",it.trackId).put("axial_meters",JSONObject.NULL)
                .put("research_raw_depth",it.researchRawDepth).put("quality_score",it.quality).put("status",it.status)}))
        rows.put(row)
        File(filesDir,"frames.jsonl").appendText(row.toString()+"\n")
        Log.i("Distance66","FRAME source=$source mode=$mode index=$acquired ms=$latency pss=${row.getInt("pss_kib")} vehicles=${results.size}")
        handler.post {status.text="Distance 6.6 internal lab\n$source · $mode · frames ${rows.length()}\n-- m · calibration/scale unverified\n${latency.toInt()} ms · ${results.size} tracked vehicles"}
    }

    @Synchronized private fun event(name: String) { events.put(JSONObject().put("event",name).put("elapsed_ms",SystemClock.elapsedRealtime()).put("pss_kib",Debug.getPss()));Log.i("Distance66",name) }
    private fun closeModels() {signs?.close();signs=null;detector?.close();detector=null;depth?.close();depth=null}
    private fun fail(e: Throwable) {Log.e("Distance66","FAILED",e);report.put("error",e.toString());handler.post {stopRun()}}
    private fun stopRun() {
        if(stopped) return
        stopped=true;provider?.unbindAll()
        worker.execute {
            try {
                closeModels();retriever?.release();retriever=null;event("CLOSED")
                report.put("rows",rows).put("events",events).put("acquired",acquired).put("dropped",dropped)
                    .put("duration_ms",SystemClock.elapsedRealtime()-started).put("calibration_approved",false)
                File(filesDir,"report.json").writeText(report.toString(2));finished=true
                Log.i("Distance66","COMPLETE report.json frames=${rows.length()}")
                handler.post {status.append("\nCOMPLETE · ${rows.length()} frames")}
            } catch(e: Throwable) {Log.e("Distance66","FAILED_CLOSE",e)}
        }
    }
    override fun onDestroy() {stopRun();worker.shutdown();super.onDestroy()}
}
