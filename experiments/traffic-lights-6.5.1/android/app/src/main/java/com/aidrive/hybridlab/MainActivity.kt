package com.aidrive.hybridlab

import android.app.Activity
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.graphics.*
import android.util.Log
import android.widget.TextView
import ai.onnxruntime.*
import com.google.ai.edge.litert.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import kotlin.math.*

data class Box(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val score: Float)

/** Isolated offline experiment: no camera, GPS, alert, tracker or main-app dependencies. */
class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val env = OrtEnvironment.getEnvironment()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val labels = listOf("GREEN", "RED", "RED", "RED", "RED", "RED", "UNKNOWN", "YELLOW", "RED", "RED", "RED")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val status = TextView(this).apply { text = "Phase 6.5.1: running offline labeled fixtures" }
        setContentView(status)
        worker.execute {
            try {
                val report = runChecks()
                File(filesDir, "report.json").writeText(report.toString(2))
                Log.i("Hybrid651", "COMPLETE report.json")
                runOnUiThread { status.text = "Phase 6.5.1 complete\nInternal experiment only\n" + report.toString(2) }
            } catch (e: Throwable) {
                Log.e("Hybrid651", "FAILED", e)
                runOnUiThread { status.text = "FAILED: $e" }
            }
        }
    }

    private fun session(name: String): OrtSession {
        val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
        return try { env.createSession(assets.open(name).use { it.readBytes() }, opts) } finally { opts.close() }
    }

    private fun runChecks(): JSONObject {
        val rows = JSONArray()
        val fixtures = JSONArray(assets.open("fixtures.json").bufferedReader().use { it.readText() })
        val modelFile = File(filesDir, "y26.tflite")
        assets.open("y26.tflite").use { input -> modelFile.outputStream().use { input.copyTo(it) } }
        val report = JSONObject().put("abi", android.os.Build.SUPPORTED_ABIS[0])
            .put("api", android.os.Build.VERSION.SDK_INT).put("ttl_ms", 1500)
            .put("scope", "synchronous fixture inference; not CameraX or MP4")
        session("vn.onnx").use { vn -> session("aw.onnx").use { aw ->
            Environment.create(this).use { liteEnv ->
                CompiledModel.create(modelFile.path, CompiledModel.Options(Accelerator.CPU), liteEnv).use { y26 ->
                    val inputs = y26.createInputBuffers()
                    val outputs = y26.createOutputBuffers()
                    try {
                        for (round in 0..1) for (i in 0 until fixtures.length()) {
                            val fixture = fixtures.getJSONObject(i)
                            val bitmap = assets.open(fixture.getString("asset")).use { BitmapFactory.decodeStream(it) } ?: error("image decode")
                            try {
                                val stamp = SystemClock.elapsedRealtime()
                                val start = System.nanoTime()
                                val tensor = letterbox(bitmap, 640, false)
                                val proposed = proposeVn(vn, tensor.data, tensor, bitmap)
                                val afterVn = System.nanoTime()
                                inputs.single().writeFloat(tensor.data)
                                y26.run(inputs, outputs)
                                val coco = proposeCoco(outputs.single().readFloat(), tensor, bitmap)
                                val afterCoco = System.nanoTime()
                                for ((mode, candidates) in listOf("vn" to proposed, "union" to (proposed + coco))) {
                                    val beginClassify = System.nanoTime()
                                    val boxes = nms(candidates)
                                    val predictions = JSONArray()
                                    for (box in boxes) {
                                        val (state, confidence) = classify(aw, bitmap, box)
                                        predictions.put(JSONObject().put("box", JSONArray(listOf(box.x1,box.y1,box.x2,box.y2)))
                                            .put("proposal_score",box.score).put("state",state).put("state_confidence",confidence))
                                    }
                                    val ms = ((if(mode == "vn") afterVn else afterCoco) - start + System.nanoTime() - beginClassify)/1e6
                                    // Computation budget for this synchronous path, not simulated video timing.
                                    val row = JSONObject().put("round",round).put("fixture",fixture).put("mode",mode)
                                        .put("predictions",predictions).put("latency_ms",ms)
                                        .put("over_1500ms",ms > 1500).put("pss_kib",Debug.getPss())
                                        .put("source_elapsed_ms",SystemClock.elapsedRealtime()-stamp)
                                    rows.put(row)
                                    Log.i("Hybrid651", "FRAME round=$round image=$i mode=$mode boxes=${boxes.size} latencyMs=$ms")
                                }
                            } finally { bitmap.recycle() }
                        }
                    } finally { inputs.forEach { it.close() }; outputs.forEach { it.close() } }
                }
            }
        } }
        val maps = File("/proc/self/maps").readLines().filter { "libonnxruntime" in it }
        check(maps.isNotEmpty()) { "ONNX Runtime native library absent" }
        return report.put("native_library_maps",JSONArray(maps)).put("rows",rows)
    }

    data class Input(val data: FloatArray, val scale: Float, val dx: Int, val dy: Int)

    private fun letterbox(bitmap: Bitmap, size: Int, normalized: Boolean): Input {
        val scale = min(size.toFloat()/bitmap.width, size.toFloat()/bitmap.height)
        val width = max(1,(bitmap.width*scale).roundToInt())
        val height = max(1,(bitmap.height*scale).roundToInt())
        val dx = (size-width)/2; val dy = (size-height)/2
        val target = Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        canvas.drawColor(Color.rgb(114,114,114))
        canvas.drawBitmap(bitmap,null,Rect(dx,dy,dx+width,dy+height),paint)
        val pixels = IntArray(size*size)
        target.getPixels(pixels,0,size,0,0,size,size); target.recycle()
        val output = FloatArray(size*size*3)
        val mean = floatArrayOf(123.675f,116.28f,103.53f)
        val std = floatArrayOf(58.395f,57.12f,57.375f)
        for (i in pixels.indices) {
            val rgb = intArrayOf(Color.red(pixels[i]),Color.green(pixels[i]),Color.blue(pixels[i]))
            for (c in 0..2) output[c*size*size+i] = if(normalized) (rgb[c]-mean[c])/std[c] else rgb[c]/255f
        }
        return Input(output,scale,dx,dy)
    }

    private fun decode(cx: Float, cy: Float, w: Float, h: Float, score: Float, t: Input, image: Bitmap): Box? {
        val box = Box(((cx-w/2-t.dx)/t.scale).coerceIn(0f,image.width.toFloat()),
            ((cy-h/2-t.dy)/t.scale).coerceIn(0f,image.height.toFloat()),
            ((cx+w/2-t.dx)/t.scale).coerceIn(0f,image.width.toFloat()),
            ((cy+h/2-t.dy)/t.scale).coerceIn(0f,image.height.toFloat()),score)
        return box.takeIf { listOf(it.x1,it.y1,it.x2,it.y2,it.score).all { v -> v.isFinite() } && it.x2>it.x1 && it.y2>it.y1 }
    }

    private fun proposeVn(session: OrtSession, input: FloatArray, t: Input, image: Bitmap): List<Box> {
        OnnxTensor.createTensor(env,FloatBuffer.wrap(input),longArrayOf(1,3,640,640)).use { tensor ->
            session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                val raw = (result[0] as OnnxTensor).floatBuffer
                val count = 8400
                check(raw.remaining() == 86*count)
                val boxes = mutableListOf<Box>()
                for (i in 0 until count) {
                    val score = max(raw.get((4+54)*count+i),raw.get((4+55)*count+i))
                    if(score >= .25f) decode(raw.get(i),raw.get(count+i),raw.get(2*count+i),raw.get(3*count+i),score,t,image)?.let { boxes.add(it) }
                }
                return nms(boxes)
            }
        }
    }

    private fun proposeCoco(raw: FloatArray, t: Input, image: Bitmap): List<Box> {
        check(raw.size == 84*8400)
        val count = 8400
        val mul = if(raw.take(4*count).max() <= 2f) 640f else 1f
        return nms((0 until count).mapNotNull { i ->
            val score = raw[(4+9)*count+i]
            if(score < .25f) null else decode(raw[i]*mul,raw[count+i]*mul,raw[2*count+i]*mul,raw[3*count+i]*mul,score,t,image)
        })
    }

    private fun classify(session: OrtSession, image: Bitmap, b: Box): Pair<String,Float> {
        val x1=b.x1.roundToInt(); val y1=b.y1.roundToInt()
        val w=b.x2.roundToInt()-x1; val h=b.y2.roundToInt()-y1
        if(w<=0 || h<=0) return "UNKNOWN" to 0f
        val crop = Bitmap.createBitmap(image,x1,y1,w,h)
        val rotated = if(h>w*1.2f) Bitmap.createBitmap(crop,0,0,w,h,Matrix().apply { postRotate(-90f) },true) else crop
        try {
            val input = letterbox(rotated,224,true).data
            OnnxTensor.createTensor(env,FloatBuffer.wrap(input),longArrayOf(1,3,224,224)).use { tensor ->
                session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                    val buffer=(result[0] as OnnxTensor).floatBuffer
                    val probs=FloatArray(buffer.remaining()); buffer.get(probs)
                    check(probs.size==11 && probs.all { it.isFinite() } && abs(probs.sum()-1f)<.01f)
                    val index=probs.indices.maxBy { probs[it] }
                    return labels[index] to probs[index]
                }
            }
        } finally { if(rotated !== crop) rotated.recycle(); crop.recycle() }
    }

    private fun iou(a: Box,b: Box): Float {
        val intersection=max(0f,min(a.x2,b.x2)-max(a.x1,b.x1))*max(0f,min(a.y2,b.y2)-max(a.y1,b.y1))
        val union=(a.x2-a.x1)*(a.y2-a.y1)+(b.x2-b.x1)*(b.y2-b.y1)-intersection
        return if(union>0f) intersection/union else 0f
    }

    private fun nms(boxes: List<Box>): List<Box> {
        val kept=mutableListOf<Box>()
        for(box in boxes.sortedByDescending { it.score }) if(kept.none { iou(it,box)>.45f }) kept.add(box)
        return kept
    }
}
