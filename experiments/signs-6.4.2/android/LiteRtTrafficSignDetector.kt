package com.aidrive.yolo11sexperiment

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.math.roundToInt

internal class LiteRtTrafficSignDetector private constructor(
    context: Context,
    private val environment: Environment,
    private val model: CompiledModel,
    private val inputs: List<TensorBuffer>,
    private val outputs: List<TensorBuffer>,
    override val backend: String,
    override val modelSha256: String,
) : SignDetector {
    private val input = FloatArray(640 * 640 * 3)
    private val pixels = IntArray(640 * 640)
    private val channels = Array(86) { FloatArray(8400) }
    private val scaled = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(scaled)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val names: List<String>
    private val labels: Map<String, String>
    override var lastTiming = JSONObject()
        private set

    init {
        val table = context.assets.open("classes.json").bufferedReader().use { JSONArray(it.readText()) }
        require(table.length() == 82)
        names = (0 until 82).map { index ->
            val row = table.getJSONObject(index)
            require(row.getInt("id") == index)
            row.getString("name")
        }
        labels = names.mapIndexed { index, name -> name to table.getJSONObject(index).getString("vi") }.toMap()
        require(inputs.size == 1 && outputs.size == 1)
        require(model.getInputTensorType("images").layout!!.dimensions == listOf(1, 640, 640, 3))
        require(model.getOutputTensorType("output0").layout!!.dimensions == listOf(1, 86, 8400))
        inputs.single().writeFloat(input)
        model.run(inputs, outputs)
        val warmup = outputs.single().readFloat()
        require(warmup.size == 86 * 8400 && warmup.all { it.isFinite() })
    }

    override fun detect(bitmap: Bitmap): List<Detection> {
        val started = System.nanoTime()
        val scale = 640f / maxOf(bitmap.width, bitmap.height)
        val width = (bitmap.width * scale).roundToInt()
        val height = (bitmap.height * scale).roundToInt()
        val left = (640 - width) / 2
        val top = (640 - height) / 2
        canvas.drawColor(Color.rgb(114, 114, 114))
        canvas.drawBitmap(bitmap, null, Rect(left, top, left + width, top + height), paint)
        scaled.getPixels(pixels, 0, 640, 0, 0, 640, 640)
        for (index in pixels.indices) {
            input[3 * index] = Color.red(pixels[index]) / 255f
            input[3 * index + 1] = Color.green(pixels[index]) / 255f
            input[3 * index + 2] = Color.blue(pixels[index]) / 255f
        }
        inputs.single().writeFloat(input)
        val preprocessed = System.nanoTime()
        model.run(inputs, outputs)
        val inferred = System.nanoTime()
        val flat = outputs.single().readFloat()
        require(flat.size == 86 * 8400)
        for (channel in channels.indices) {
            flat.copyInto(channels[channel], 0, channel * 8400, (channel + 1) * 8400)
        }
        val found = Yolo11Decoder.decode(channels, names, labels, bitmap.width, bitmap.height,
            ImageTransform(scale, left.toFloat(), top.toFloat()))
        lastTiming = JSONObject().put("preprocess_ms", (preprocessed - started) / 1e6)
            .put("inference_ms", (inferred - preprocessed) / 1e6)
            .put("postprocess_ms", (System.nanoTime() - inferred) / 1e6)
        return found
    }

    override fun close() {
        outputs.forEach { it.close() }
        inputs.forEach { it.close() }
        model.close()
        environment.close()
        scaled.recycle()
    }

    companion object {
        fun create(context: Context, kind: String): LiteRtTrafficSignDetector {
            require(kind in listOf("float32", "float16"))
            val file = File(context.getExternalFilesDir(null), "signs-640_$kind.tflite")
            val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                .joinToString("") { "%02x".format(it) }
            val expectedSha = if (kind == "float32") "27f008b93b5a4048cc4a6b541423753ad0039048e3407c57783c1998c4fb6734" else "9a55d960c4f3334448cebd35cee00d6ac1e0fa7596bdad7c71d1bc3bfba16e00"
            require(sha == expectedSha)
            val environment = Environment.create(context.applicationContext)
            fun load(accelerator: Accelerator): LiteRtTrafficSignDetector {
                var compiled: CompiledModel? = null
                var inputs = emptyList<TensorBuffer>()
                var outputs = emptyList<TensorBuffer>()
                try {
                    val model = CompiledModel.create(file.path, CompiledModel.Options(accelerator), environment)
                    compiled = model
                    inputs = model.createInputBuffers()
                    outputs = model.createOutputBuffers()
                    return LiteRtTrafficSignDetector(context, environment, model, inputs, outputs,
                        accelerator.toString(), sha)
                } catch (error: Exception) {
                    outputs.forEach { runCatching { it.close() } }
                    inputs.forEach { runCatching { it.close() } }
                    runCatching { compiled?.close() }
                    throw error
                }
            }
            try {
                return try {
                    load(Accelerator.GPU)
                } catch (gpuError: Exception) {
                    Log.w("Signs642", "Sign GPU initialization failed, using CPU", gpuError)
                    load(Accelerator.CPU)
                }
            } catch (error: Exception) {
                environment.close()
                throw error
            }
        }
    }
}
