package com.aidrive.yolo11sexperiment

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.roundToInt

/** Thread-confined CPU detector. Box coordinates refer to the supplied upright bitmap. */
internal class OptimizedTrafficSignDetector(context: Context, threads: Int = 2, nnapi: Boolean = false, private val size: Int = 640) : Closeable {
    private val plane = size * size
    private val input = ByteBuffer.allocateDirect(3 * plane * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val pixels = IntArray(plane)
    private val scaled = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(scaled)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val env = OrtEnvironment.getEnvironment()
    private val inputTensor = OnnxTensor.createTensor(env, input, longArrayOf(1,3,size.toLong(),size.toLong()))
    private val inputs = mapOf("images" to inputTensor)
    private val names: List<String>
    private val labels: Map<String, String>
    var lastTiming = JSONObject()
        private set
    val modelSha256: String
    private val session: OrtSession

    init {
        val table = context.assets.open("classes.json").bufferedReader().use { JSONArray(it.readText()) }
        require(table.length() == 82)
        names = (0 until table.length()).map { i ->
            val row = table.getJSONObject(i)
            require(row.getInt("id") == i)
            row.getString("name")
        }
        labels = names.mapIndexed { i, name -> name to table.getJSONObject(i).getString("vi") }.toMap()
        require(size in listOf(640,512,416))
        val bytes = if (size == 640) context.assets.open("traffic_sign_yolo11s.onnx").use { it.readBytes() }
            else java.io.File(context.getExternalFilesDir(null), "signs-$size.onnx").readBytes()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        modelSha256 = hash
        require(hash == when(size) { 512 -> "f5931a3bca34c1b8784b0ebdb18e32adefa908c3b24dc97828e038340a819ef3"; 416 -> "fd32589ea0917b503e42211f76fb326386f3dab7d89eb0e4b1754d35dabe08f5"; else -> MODEL_SHA256 })
        session = OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(threads)
            if (nnapi) options.addNnapi()
            env.createSession(bytes, options)
        }
        try {
            require((session.inputInfo.getValue("images").info as TensorInfo).shape.contentEquals(longArrayOf(1,3,size.toLong(),size.toLong())))
            require((session.outputInfo.getValue("output0").info as TensorInfo).shape.contentEquals(longArrayOf(1,86, (listOf(8,16,32).sumOf { (size/it)*(size/it) }).toLong())))
        } catch (failure: Throwable) {
            session.close()
            throw failure
        }
    }

    fun detect(bitmap: Bitmap): List<Detection> {
        val started = System.nanoTime()
        val scale = size.toFloat() / maxOf(bitmap.width, bitmap.height)
        val w = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val x = (size - w) / 2
        val y = (size - h) / 2
        canvas.drawColor(Color.rgb(114, 114, 114))
        canvas.drawBitmap(bitmap, null, Rect(x, y, x+w, y+h), paint)
        scaled.getPixels(pixels, 0, size, 0, 0, size, size)
        for (i in pixels.indices) {
            val pixel = pixels[i]
            input.put(i, Color.red(pixel) / 255f)
            input.put(plane+i, Color.green(pixel) / 255f)
            input.put(2*plane+i, Color.blue(pixel) / 255f)
        }
        run {
            val preprocessed = System.nanoTime()
            session.run(inputs).use { result ->
                val inferred = System.nanoTime()
                @Suppress("UNCHECKED_CAST")
                val output = result[0].value as Array<Array<FloatArray>>
                val detections = Yolo11Decoder.decode(output.single(), names, labels, bitmap.width, bitmap.height,
                    ImageTransform(scale, x.toFloat(), y.toFloat()))
                lastTiming = JSONObject().put("preprocess_ms", (preprocessed-started)/1e6)
                    .put("inference_ms", (inferred-preprocessed)/1e6)
                    .put("postprocess_ms", (System.nanoTime()-inferred)/1e6)
                return detections
            }
        }
    }

    override fun close() {
        session.close()
        inputTensor.close()
        scaled.recycle()
    }

    companion object {
        const val MODEL_SHA256 = "9c171487bc80e00ba6a8dadaaec0914b0760b92511bc58f13328ef7f7f7a8063"
    }
}
