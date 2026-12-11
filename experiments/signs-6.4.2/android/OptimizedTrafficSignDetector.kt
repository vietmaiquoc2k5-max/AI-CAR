package com.aidrive.yolo11sexperiment

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.OrtProvider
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
internal class OptimizedTrafficSignDetector(context: Context, threads: Int = 2, nnapi: Boolean = false, private val size: Int = 640, variant: String = "baseline", xnnpack: Boolean = false, webgpu: Boolean = false) : SignDetector {
    private val useXnnpack = xnnpack && !webgpu && OrtProvider.XNNPACK in OrtEnvironment.getAvailableProviders()
    override var backend = when {
        webgpu -> "WebGPU with CPU fallback"
        useXnnpack -> "XNNPACK with CPU fallback"
        nnapi -> "NNAPI requested"
        xnnpack -> "CPU (XNNPACK unavailable)"
        else -> "CPU"
    }
        private set
    private val plane = size * size
    private val input = ByteBuffer.allocateDirect(3 * plane * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val pixels = IntArray(plane)
    private val scaled = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(scaled)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val env = OrtEnvironment.getEnvironment()
    private val inputTensor: OnnxTensor
    private val inputs: Map<String, OnnxTensor>
    private val candidateCount = listOf(8,16,32).sumOf { (size/it)*(size/it) }
    private val outputBuffer = ByteBuffer.allocateDirect(86 * candidateCount * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val outputTensor: OnnxTensor
    private val pinnedOutputs: Map<String, OnnxTensor>
    private val channels = Array(86) { FloatArray(candidateCount) }
    private val names: List<String>
    private val labels: Map<String, String>
    override var lastTiming = JSONObject()
        private set
    override val modelSha256: String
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
        require(variant in listOf("baseline", "optimized", "pt640"))
        require(size == 640 || variant == "baseline")
        val externalName = when (variant) {
            "optimized" -> "optimized-640.onnx"
            "pt640" -> "signs-640.onnx"
            else -> if (size == 640) null else "signs-$size.onnx"
        }
        val bytes = if (externalName == null)
            context.assets.open("traffic_sign_yolo11s.onnx").use { it.readBytes() }
        else java.io.File(context.getExternalFilesDir(null), externalName).readBytes()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        modelSha256 = hash
        val expectedHash = when {
            variant == "optimized" -> "575026d7b1dab493fb3426d5afcaa2faf0800cc95be33c8012c91f794bca7acd"
            variant == "pt640" -> "9f3123f9427b389ae784c9b7fc129f1236d14025f9cc213012cd9a30041a14c4"
            size == 512 -> "f5931a3bca34c1b8784b0ebdb18e32adefa908c3b24dc97828e038340a819ef3"
            size == 416 -> "fd32589ea0917b503e42211f76fb326386f3dab7d89eb0e4b1754d35dabe08f5"
            else -> MODEL_SHA256
        }
        require(hash == expectedHash)
        fun createSession(useWebGpu: Boolean): OrtSession =
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(if (useXnnpack) 1 else threads)
                if (useWebGpu) {
                    options.addWebGPU(emptyMap())
                } else if (useXnnpack) {
                    options.addConfigEntry("session.intra_op.allow_spinning", "0")
                    options.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
                }
                if (nnapi && !useWebGpu) options.addNnapi()
                val created = env.createSession(bytes, options)
                try {
                    if (useWebGpu) {
                        OnnxTensor.createTensor(env, input, longArrayOf(1, 3, size.toLong(), size.toLong())).use { tensor ->
                            created.run(mapOf("images" to tensor)).use { result ->
                                @Suppress("UNCHECKED_CAST")
                                val warmup = result[0].value as Array<Array<FloatArray>>
                                require(warmup.single().all { channel -> channel.all { it.isFinite() } })
                            }
                        }
                    }
                    created
                } catch (error: Exception) {
                    created.close()
                    throw error
                }
            }
        session = try {
            createSession(webgpu)
        } catch (error: Exception) {
            if (!webgpu) throw error
            android.util.Log.w("Signs642", "WebGPU initialization failed, using CPU", error)
            backend = "CPU (WebGPU initialization failed)"
            createSession(false)
        }
        try {
            require((session.inputInfo.getValue("images").info as TensorInfo).shape.contentEquals(longArrayOf(1,3,size.toLong(),size.toLong())))
            require((session.outputInfo.getValue("output0").info as TensorInfo).shape.contentEquals(longArrayOf(1,86, (listOf(8,16,32).sumOf { (size/it)*(size/it) }).toLong())))
            inputTensor = OnnxTensor.createTensor(env, input, longArrayOf(1, 3, size.toLong(), size.toLong()))
            outputTensor = try {
                OnnxTensor.createTensor(env, outputBuffer, longArrayOf(1, 86, candidateCount.toLong()))
            } catch (failure: Throwable) {
                inputTensor.close()
                throw failure
            }
            inputs = mapOf("images" to inputTensor)
            pinnedOutputs = mapOf("output0" to outputTensor)
        } catch (failure: Throwable) {
            session.close()
            scaled.recycle()
            throw failure
        }
    }

    override fun detect(bitmap: Bitmap): List<Detection> {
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
            session.run(inputs, pinnedOutputs).use {
                val inferred = System.nanoTime()
                outputBuffer.rewind()
                channels.forEach { outputBuffer.get(it) }
                val detections = Yolo11Decoder.decode(channels, names, labels, bitmap.width, bitmap.height,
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
        outputTensor.close()
        scaled.recycle()
    }

    companion object {
        const val MODEL_SHA256 = "9c171487bc80e00ba6a8dadaaec0914b0760b92511bc58f13328ef7f7f7a8063"
    }
}
