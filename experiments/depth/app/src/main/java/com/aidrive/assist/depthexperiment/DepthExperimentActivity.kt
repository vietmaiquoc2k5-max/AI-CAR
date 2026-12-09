package com.aidrive.assist.depthexperiment

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Debug
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import java.io.Closeable
import java.io.File
import java.io.PrintWriter
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.floor
import kotlin.math.ceil
import kotlin.math.min

class DepthExperimentActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var runner: MetricDepthRunner? = null
    private lateinit var statusText: TextView
    private lateinit var sourceImage: ImageView
    private lateinit var depthImage: ImageView

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runSelectedVideo(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        window.decorView.systemUiVisibility = (
            android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(8, 14, 22))
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "DEPTH EXPERIMENT · Metric VKITTI Small"
            textSize = 18f
            setTextColor(Color.WHITE)
        }
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(Button(this).apply {
            text = "Chọn video MP4"
            setOnClickListener { picker.launch(arrayOf("video/mp4")) }
        })
        root.addView(header, LinearLayout.LayoutParams(-1, -2))

        statusText = TextView(this).apply {
            text = "Chế độ thử nghiệm. Chưa có khoảng cách nào được xác nhận."
            textSize = 13f
            setTextColor(Color.rgb(164, 183, 199))
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(statusText, LinearLayout.LayoutParams(-1, -2))

        val previews = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sourceImage = imageView()
        depthImage = imageView()
        previews.addView(sourceImage, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(8) })
        previews.addView(depthImage, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(previews, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    override fun onDestroy() {
        if (!worker.isShutdown) {
            worker.execute { runCatching { runner?.close() }; runner = null }
            worker.shutdown()
        }
        super.onDestroy()
    }

    private fun runSelectedVideo(uri: Uri) {
        statusText.text = "Đang đo LiteRT trên các khung hình video…"
        worker.execute {
            try {
                val retriever = MediaMetadataRetriever()
                val sampleCount = 11
                val warmupCount = 1
                val sampleTimesUs = mutableListOf<Long>()
                val inferenceTimesMs = mutableListOf<Double>()
                val pipelineTimesMs = mutableListOf<Double>()
                val pssBeforeModel = Debug.getPss()
                var pssAfterModel = pssBeforeModel
                var pssPeak = pssBeforeModel
                var lastFrame: Bitmap? = null
                var lastResult: DepthResult? = null
                val depthRunner: MetricDepthRunner
                try {
                    retriever.setDataSource(this, uri)
                    val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull()?.coerceAtLeast(1L) ?: error("Không đọc được thời lượng video")
                    depthRunner = runner ?: MetricDepthRunner.create(this).also { runner = it }
                    pssAfterModel = Debug.getPss()
                    pssPeak = maxOf(pssPeak, pssAfterModel)

                    val durationUs = durationMs * 1_000L
                    for (index in 0 until sampleCount) {
                        val sampleTimeUs = durationUs * (index + 1L) / (sampleCount + 1L)
                        val frame = retriever.getFrameAtTime(sampleTimeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                            ?: error("Không giải mã được khung hình tại ${sampleTimeUs}us")
                        sampleTimesUs += sampleTimeUs
                        val pipelineStartNs = System.nanoTime()
                        val result = depthRunner.infer(frame)
                        val pipelineMs = (System.nanoTime() - pipelineStartNs) / 1_000_000.0
                        if (index >= warmupCount) {
                            inferenceTimesMs += result.inferenceMs
                            pipelineTimesMs += pipelineMs
                        }
                        pssPeak = maxOf(pssPeak, Debug.getPss())
                        lastFrame = frame
                        lastResult = result
                    }
                } finally {
                    retriever.release()
                }

                val frame = checkNotNull(lastFrame)
                val result = checkNotNull(lastResult)
                val preview = makeDepthPreview(result.values, result.width, result.height)
                val minDepth = result.statistics[0]
                val medianDepth = result.statistics[1]
                val maxDepth = result.statistics[2]
                val meanInferenceMs = inferenceTimesMs.average()
                val meanPipelineMs = pipelineTimesMs.average()
                val report = buildString {
                    appendLine("Depth Anything V2 Metric VKITTI Small LiteRT experiment")
                    appendLine("input_uri=$uri")
                    appendLine("sample_times_us=${sampleTimesUs.joinToString(",")}")
                    appendLine("frame=${frame.width}x${frame.height}")
                    appendLine("input_contract=float32 [1,3,518,518], normalized RGB NCHW")
                    appendLine("output_contract=float32 [1,518,518], depth_metres")
                    appendLine("backend=${depthRunner.backend}")
                    appendLine("warmup_frames=$warmupCount")
                    appendLine("measured_frames=${inferenceTimesMs.size}")
                    appendLine("inference_ms_median=${"%.1f".format(Locale.US, percentile(inferenceTimesMs, 0.50))}")
                    appendLine("inference_ms_p95=${"%.1f".format(Locale.US, percentile(inferenceTimesMs, 0.95))}")
                    appendLine("inference_ms_mean=${"%.1f".format(Locale.US, meanInferenceMs)}")
                    appendLine("inference_fps_from_mean=${"%.3f".format(Locale.US, 1_000.0 / meanInferenceMs)}")
                    appendLine("preprocess_infer_output_ms_median=${"%.1f".format(Locale.US, percentile(pipelineTimesMs, 0.50))}")
                    appendLine("preprocess_infer_output_ms_p95=${"%.1f".format(Locale.US, percentile(pipelineTimesMs, 0.95))}")
                    appendLine("preprocess_infer_output_ms_mean=${"%.1f".format(Locale.US, meanPipelineMs)}")
                    appendLine("pipeline_fps_from_mean=${"%.3f".format(Locale.US, 1_000.0 / meanPipelineMs)}")
                    appendLine("per_frame_inference_ms=${inferenceTimesMs.joinToString(",") { "%.1f".format(Locale.US, it) }}")
                    appendLine("pss_kib_before_model=$pssBeforeModel")
                    appendLine("pss_kib_after_model_load=$pssAfterModel")
                    appendLine("pss_kib_peak_sampled=$pssPeak")
                    appendLine("finite_values=${result.finiteValues}/${result.values.size}")
                    appendLine("raw_model_min=${"%.3f".format(Locale.US, minDepth)}")
                    appendLine("raw_model_median=${"%.3f".format(Locale.US, medianDepth)}")
                    appendLine("raw_model_max=${"%.3f".format(Locale.US, maxDepth)}")
                    appendLine("preview=per-image 2nd-98th percentile color normalization; visualization only")
                    appendLine("distance_validation=NOT PERFORMED; source MP4 has no measured ground-truth distances")
                    appendLine("display_policy=No object distance in metres; raw map values are experimental only")
                }
                File(filesDir, "depth-experiment-report.txt").writeText(report)
                File(filesDir, "depth-output.f32").writeBytes(result.toLittleEndianBytes())
                File(filesDir, "depth-preview.png").outputStream().use { preview.compress(Bitmap.CompressFormat.PNG, 100, it) }
                Log.i("DepthExperiment", "backend=${depthRunner.backend} input=1x3x518x518 output=1x518x518 measured=${inferenceTimesMs.size} inferenceMedianMs=${"%.1f".format(Locale.US, percentile(inferenceTimesMs, 0.50))} inferenceP95Ms=${"%.1f".format(Locale.US, percentile(inferenceTimesMs, 0.95))} pipelineFps=${"%.3f".format(Locale.US, 1_000.0 / meanPipelineMs)} PSSKiB=$pssBeforeModel/$pssAfterModel/$pssPeak validation=NO_GROUND_TRUTH")
                runOnUiThread {
                    sourceImage.setImageBitmap(frame)
                    depthImage.setImageBitmap(preview)
                    statusText.text = "${depthRunner.backend} · p50 ${"%.0f".format(Locale.US, percentile(inferenceTimesMs, 0.50))} ms / ${"%.2f".format(Locale.US, 1_000.0 / meanPipelineMs)} FPS · ${inferenceTimesMs.size} frames · khoảng cách chưa xác minh"
                }
            } catch (error: Exception) {
                Log.e("DepthExperiment", "Inference failed", error)
                runOnUiThread { statusText.text = "Thử nghiệm lỗi: ${error.message ?: error.javaClass.simpleName}" }
            }
        }
    }

    private fun percentile(values: List<Double>, fraction: Double): Double {
        require(values.isNotEmpty()) { "No timing samples" }
        val sorted = values.sorted()
        val position = (sorted.lastIndex * fraction).coerceIn(0.0, sorted.lastIndex.toDouble())
        val lower = floor(position).toInt()
        val upper = ceil(position).toInt()
        val weight = position - lower
        return sorted[lower] * (1.0 - weight) + sorted[upper] * weight
    }

    private fun imageView() = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.BLACK)
        contentDescription = "Kết quả thử nghiệm depth"
        layoutParams = ViewGroup.LayoutParams(-1, -1)
    }

    private fun makeDepthPreview(values: FloatArray, width: Int, height: Int): Bitmap {
        val finite = values.filter { it.isFinite() }.sorted()
        check(finite.isNotEmpty()) { "Depth tensor has no finite values" }
        val low = finite[(finite.size * 0.02f).toInt().coerceIn(0, finite.lastIndex)]
        val high = finite[(finite.size * 0.98f).toInt().coerceIn(0, finite.lastIndex)]
        val span = (high - low).takeIf { it > 1e-6f } ?: 1f
        val pixels = IntArray(values.size) { index ->
            val t = ((values[index] - low) / span).coerceIn(0f, 1f)
            depthColor(t)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun depthColor(t: Float): Int {
        val r = (255f * (1.5f - kotlin.math.abs(4f * t - 3f)).coerceIn(0f, 1f)).toInt()
        val g = (255f * (1.5f - kotlin.math.abs(4f * t - 2f)).coerceIn(0f, 1f)).toInt()
        val b = (255f * (1.5f - kotlin.math.abs(4f * t - 1f)).coerceIn(0f, 1f)).toInt()
        return Color.rgb(r, g, b)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

private data class DepthResult(
    val values: FloatArray,
    val width: Int,
    val height: Int,
    val finiteValues: Int,
    val inferenceMs: Double,
) {
    val statistics: FloatArray by lazy {
        val sorted = values.filter { it.isFinite() }.sorted()
        floatArrayOf(sorted.first(), sorted[sorted.size / 2], sorted.last())
    }

    fun toLittleEndianBytes(): ByteArray {
        val buffer = java.nio.ByteBuffer.allocate(values.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buffer.asFloatBuffer().put(values)
        return buffer.array()
    }
}

private class MetricDepthRunner private constructor(
    private val environment: Environment,
    private val model: CompiledModel,
    private val input: List<com.google.ai.edge.litert.TensorBuffer>,
    private val output: List<com.google.ai.edge.litert.TensorBuffer>,
    val backend: String,
) : Closeable {
    fun infer(bitmap: Bitmap): DepthResult {
        val inputValues = preprocess(bitmap)
        input.single().writeFloat(inputValues)
        val startNs = System.nanoTime()
        model.run(input, output)
        val inferenceMs = (System.nanoTime() - startNs) / 1_000_000.0
        val values = output.single().readFloat()
        require(values.size == OUTPUT_SIDE * OUTPUT_SIDE) { "Expected 518×518 depth output, got ${values.size} values" }
        val finite = values.count { it.isFinite() }
        require(finite == values.size) { "Depth tensor contains ${values.size - finite} non-finite values" }
        return DepthResult(values, OUTPUT_SIDE, OUTPUT_SIDE, finite, inferenceMs)
    }

    override fun close() {
        output.forEach { it.close() }
        input.forEach { it.close() }
        model.close()
        environment.close()
    }

    private fun preprocess(bitmap: Bitmap): FloatArray {
        val width = bitmap.width
        val height = bitmap.height
        val side = min(width, height)
        val left = (width - side) / 2f
        val top = (height - side) / 2f
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val values = FloatArray(3 * OUTPUT_SIDE * OUTPUT_SIDE)
        val means = floatArrayOf(0.485f, 0.456f, 0.406f)
        val deviations = floatArrayOf(0.229f, 0.224f, 0.225f)

        for (y in 0 until OUTPUT_SIDE) {
            val sy = top + (y + 0.5f) * side / OUTPUT_SIDE - 0.5f
            val y0 = floor(sy).toInt()
            val fy = sy - y0
            for (x in 0 until OUTPUT_SIDE) {
                val sx = left + (x + 0.5f) * side / OUTPUT_SIDE - 0.5f
                val x0 = floor(sx).toInt()
                val fx = sx - x0
                for (channel in 0..2) {
                    val row0 = cubic(sample(pixels, width, height, x0 - 1, y0 - 1, channel), sample(pixels, width, height, x0, y0 - 1, channel), sample(pixels, width, height, x0 + 1, y0 - 1, channel), sample(pixels, width, height, x0 + 2, y0 - 1, channel), fx)
                    val row1 = cubic(sample(pixels, width, height, x0 - 1, y0, channel), sample(pixels, width, height, x0, y0, channel), sample(pixels, width, height, x0 + 1, y0, channel), sample(pixels, width, height, x0 + 2, y0, channel), fx)
                    val row2 = cubic(sample(pixels, width, height, x0 - 1, y0 + 1, channel), sample(pixels, width, height, x0, y0 + 1, channel), sample(pixels, width, height, x0 + 1, y0 + 1, channel), sample(pixels, width, height, x0 + 2, y0 + 1, channel), fx)
                    val row3 = cubic(sample(pixels, width, height, x0 - 1, y0 + 2, channel), sample(pixels, width, height, x0, y0 + 2, channel), sample(pixels, width, height, x0 + 1, y0 + 2, channel), sample(pixels, width, height, x0 + 2, y0 + 2, channel), fx)
                    val rgb = (cubic(row0, row1, row2, row3, fy) / 255f).coerceIn(0f, 1f)
                    val index = channel * OUTPUT_SIDE * OUTPUT_SIDE + y * OUTPUT_SIDE + x
                    values[index] = (rgb - means[channel]) / deviations[channel]
                }
            }
        }
        return values
    }

    private fun sample(pixels: IntArray, width: Int, height: Int, x: Int, y: Int, channel: Int): Float {
        val px = pixels[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)]
        return when (channel) {
            0 -> Color.red(px).toFloat()
            1 -> Color.green(px).toFloat()
            else -> Color.blue(px).toFloat()
        }
    }

    private fun cubic(p0: Float, p1: Float, p2: Float, p3: Float, fraction: Float): Float {
        val a = -0.75f
        val x = fraction
        val p0Weight = a * (-x * x * x + 2f * x * x - x)
        val p1Weight = (a + 2f) * x * x * x - (a + 3f) * x * x + 1f
        val p2Weight = -(a + 2f) * x * x * x + (2f * a + 3f) * x * x - a * x
        val p3Weight = a * (x * x * x - x * x)
        return p0 * p0Weight + p1 * p1Weight + p2 * p2Weight + p3 * p3Weight
    }

    companion object {
        private const val MODEL_ASSET = "Depth-Anything-V2-Metric-VKITTI-Small-fp32.tflite"
        private const val OUTPUT_SIDE = 518
        private const val INPUT_NAME = "pixel_values"
        private const val OUTPUT_NAME = "depth_metres"
        private val INPUT_SHAPE = listOf(1, 3, OUTPUT_SIDE, OUTPUT_SIDE)
        private val OUTPUT_SHAPE = listOf(1, OUTPUT_SIDE, OUTPUT_SIDE)

        fun create(activity: ComponentActivity): MetricDepthRunner {
            val errors = mutableListOf<Throwable>()
            for ((accelerator, name) in listOf(Accelerator.GPU to "GPU", Accelerator.CPU to "CPU")) {
                val environment = Environment.create(activity.applicationContext)
                var model: CompiledModel? = null
                var input: List<com.google.ai.edge.litert.TensorBuffer> = emptyList()
                var output: List<com.google.ai.edge.litert.TensorBuffer> = emptyList()
                try {
                    model = CompiledModel.create(activity.assets, MODEL_ASSET, CompiledModel.Options(accelerator), environment)
                    input = model.createInputBuffers()
                    output = model.createOutputBuffers()
                    require(input.size == 1 && output.size == 1) { "Expected one input and one output tensor" }
                    val inputType = model.getInputTensorType(INPUT_NAME)
                    val outputType = model.getOutputTensorType(OUTPUT_NAME)
                    val inputShape = checkNotNull(inputType.layout).dimensions
                    val outputShape = checkNotNull(outputType.layout).dimensions
                    require(inputShape == INPUT_SHAPE) { "Expected input $INPUT_SHAPE, got $inputShape" }
                    require(outputShape == OUTPUT_SHAPE) { "Expected output $OUTPUT_SHAPE, got $outputShape" }
                    input.single().writeFloat(FloatArray(3 * OUTPUT_SIDE * OUTPUT_SIDE))
                    model.run(input, output)
                    require(output.single().readFloat().size == OUTPUT_SIDE * OUTPUT_SIDE) { "Warmup output shape mismatch" }
                    Log.i("DepthExperiment", "model_loaded backend=$name input=$INPUT_NAME shape=$inputShape output=$OUTPUT_NAME shape=$outputShape")
                    return MetricDepthRunner(environment, model, input, output, name)
                } catch (error: Throwable) {
                    errors += error
                    Log.w("DepthExperiment", "$name backend unavailable; trying fallback", error)
                    output.forEach { runCatching { it.close() } }
                    input.forEach { runCatching { it.close() } }
                    runCatching { model?.close() }
                    runCatching { environment.close() }
                }
            }
            throw IllegalStateException("Could not initialize metric-depth LiteRT on GPU or CPU", errors.lastOrNull()).also { failure ->
                errors.dropLast(1).forEach(failure::addSuppressed)
            }
        }
    }
}
