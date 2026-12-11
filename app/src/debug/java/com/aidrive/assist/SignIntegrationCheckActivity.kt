package com.aidrive.assist

import android.app.Activity
import android.graphics.*
import android.os.Bundle
import android.os.Debug
import android.util.Log
import android.widget.TextView
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.aidrive.assist.ai.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Internal debug validation only; never starts CameraX, tracking, GPS or driving alerts. */
class SignIntegrationCheckActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val status = TextView(this).apply { text="Internal 82-class sign checks running" }
        setContentView(status)
        worker.execute {
            try {
                val report = JSONObject().put("abi",android.os.Build.SUPPORTED_ABIS[0])
                    .put("api",android.os.Build.VERSION.SDK_INT).put("model_sha256",VietnamTrafficSignDetector.MODEL_SHA256)
                val labels = VietnamTrafficSignDetector.verifiedLabels(this)
                report.put("labels",JSONArray(labels.map {JSONObject().put("id",it.id).put("name",it.name).put("vi",it.vietnamese)}))
                val referenceBytes = assets.open("vietnam_sign_reference.onnx").use {it.readBytes()}
                val referenceSha = MessageDigest.getInstance("SHA-256").digest(referenceBytes).joinToString("") {"%02x".format(it)}
                check(referenceSha=="9c171487bc80e00ba6a8dadaaec0914b0760b92511bc58f13328ef7f7f7a8063")
                report.put("reference_sha256",referenceSha)
                val env = OrtEnvironment.getEnvironment()
                val options = OrtSession.SessionOptions().apply {setIntraOpNumThreads(2)}
                val session = try {env.createSession(referenceBytes,options)} finally {options.close()}
                val rows = JSONArray(); val referenceRows = JSONArray(); val lighting = JSONArray()
                session.use { reference -> VietnamTrafficSignDetector.create(this).use { detector ->
                    report.put("backend",detector.backend)
                    for (name in assets.list("sign_checks").orEmpty().filter {it.endsWith(".jpg")}.sorted()) {
                        val image=assets.open("sign_checks/$name").use {BitmapFactory.decodeStream(it)} ?: error(name)
                        try {
                            rows.put(row(name,image,detector.detect(image),detector))
                            val started=System.nanoTime()
                            val referenceResult=reference(reference,env,image)
                            referenceRows.put(row(name,image,VietnamSignFrame(referenceResult,0.0,(System.nanoTime()-started)/1e6,0.0),detector))
                            if(name=="STOP_3478.jpg" || name.startsWith("NO_SIGN")) {
                                for (gain in listOf(0.25f,1.75f)) {
                                    val changed=Bitmap.createBitmap(image.width,image.height,Bitmap.Config.ARGB_8888)
                                    try {
                                        val matrix=ColorMatrix(floatArrayOf(gain,0f,0f,0f,0f,0f,gain,0f,0f,0f,0f,0f,gain,0f,0f,0f,0f,0f,1f,0f))
                                        Canvas(changed).drawBitmap(image,0f,0f,Paint().apply {colorFilter=ColorMatrixColorFilter(matrix)})
                                        lighting.put(row("synthetic_gain_${gain}_$name",changed,detector.detect(changed),detector))
                                    } finally {changed.recycle()}
                                }
                            }
                        } finally {image.recycle()}
                    }
                    val blank=Bitmap.createBitmap(640,360,Bitmap.Config.ARGB_8888)
                    try { blank.eraseColor(Color.BLACK); lighting.put(row("synthetic_black",blank,detector.detect(blank),detector)) }
                    finally {blank.recycle()}
                    report.put("pss_kib_models_loaded",Debug.getPss())
                } }
                report.put("labeled_images",rows).put("reference_images",referenceRows).put("lighting_checks",lighting)
                    .put("ort_libraries",JSONArray(File("/proc/self/maps").readLines().filter {it.contains("libonnxruntime")} .map {it.substringAfterLast('/')}.distinct()))
                val file=File(filesDir,"sign-check-${System.currentTimeMillis()}.json")
                file.writeText(report.toString(2))
                Log.i("Signs643Check","COMPLETE ${file.name}")
                runOnUiThread {status.text="Internal checks complete: ${rows.length()} fixtures, ${lighting.length()} lighting/no-sign cases; ${file.name}"}
            } catch(e: Exception) {Log.e("Signs643Check","FAILED",e); runOnUiThread {status.text="Check failed: ${e.message}"}}
        }
    }

    private fun reference(session: OrtSession, env: OrtEnvironment, image: Bitmap): List<VietnamSignBox> {
        val t=SignLetterbox(image.width,image.height)
        val padded=Bitmap.createBitmap(640,640,Bitmap.Config.ARGB_8888)
        try {
            Canvas(padded).apply {
                drawColor(Color.rgb(114,114,114))
                drawBitmap(image,null,Rect(t.padX,t.padY,t.padX+t.resizedWidth,t.padY+t.resizedHeight),Paint(Paint.FILTER_BITMAP_FLAG))
            }
            val pixels=IntArray(640*640); padded.getPixels(pixels,0,640,0,0,640,640)
            val data=FloatArray(3*640*640)
            for(i in pixels.indices) {data[i]=Color.red(pixels[i])/255f; data[640*640+i]=Color.green(pixels[i])/255f; data[2*640*640+i]=Color.blue(pixels[i])/255f}
            OnnxTensor.createTensor(env,FloatBuffer.wrap(data),longArrayOf(1,3,640,640)).use { tensor ->
                session.run(mapOf("images" to tensor)).use { output ->
                    @Suppress("UNCHECKED_CAST") val channels=(output[0].value as Array<Array<FloatArray>>)[0]
                    check(channels.size==86 && channels.all {it.size==8400})
                    val raw=FloatArray(86*8400)
                    channels.forEachIndexed {i,c -> c.copyInto(raw,i*8400)}
                    return VietnamSignGeometry.decode(raw,t,0.25f,0.45f)
                }
            }
        } finally {padded.recycle()}
    }

    private fun row(name: String,image: Bitmap,result: VietnamSignFrame,detector: VietnamTrafficSignDetector)=JSONObject()
        .put("image",name).put("width",image.width).put("height",image.height)
        .put("preprocess_ms",result.preprocessingMs).put("inference_ms",result.inferenceMs).put("postprocess_ms",result.postprocessingMs)
        .put("detections",JSONArray(result.detections.map {box -> JSONObject().put("id",box.classId)
            .put("vi",detector.labels[box.classId].vietnamese).put("score",box.confidence)
            .put("xyxy_px",JSONArray(listOf(box.left,box.top,box.right,box.bottom))) }))

    override fun onDestroy() {worker.shutdown(); super.onDestroy()}
}
