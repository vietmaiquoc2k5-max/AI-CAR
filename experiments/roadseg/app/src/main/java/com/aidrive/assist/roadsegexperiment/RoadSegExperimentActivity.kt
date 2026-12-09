package com.aidrive.assist.roadsegexperiment

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.Executors

class RoadSegExperimentActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var runner: TwinLiteRunner? = null
    private lateinit var statusText: TextView
    private lateinit var sourceImage: ImageView
    private lateinit var overlayImage: ImageView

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
            text = "ROAD SEGMENTATION · TwinLiteNet"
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
            text = "Chế độ thử nghiệm. Chưa có vùng đường nào được xác nhận."
            textSize = 13f
            setTextColor(Color.rgb(164, 183, 199))
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(statusText, LinearLayout.LayoutParams(-1, -2))
        val previews = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sourceImage = imageView()
        overlayImage = imageView()
        previews.addView(sourceImage, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(8) })
        previews.addView(overlayImage, LinearLayout.LayoutParams(0, -1, 1f))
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
        statusText.text = "Đang giải mã và phân đoạn video…"
        worker.execute {
            try {
                val retriever = MediaMetadataRetriever()
                val timings = mutableListOf<Double>()
                val windows = mutableListOf<String>()
                var durationMs = 0L
                var finalFrame: Bitmap? = null
                var finalOverlay: Bitmap? = null
                var finalSmoothedMargin: FloatArray? = null
                try {
                    retriever.setDataSource(this, uri)
                    durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: error("Không đọc được thời lượng video")
                    val depthRunner = runner ?: TwinLiteRunner.create(this).also { runner = it }
                    val smoothingAlpha = 0.65f
                    val sampleSpanMs = (SAMPLE_FRAMES_PER_WINDOW - 1) * SAMPLE_SPACING_MS
                    val overviewWidth = 960
                    val overviewHeight = 540
                    val overview = Bitmap.createBitmap(
                        overviewWidth,
                        overviewHeight * SAMPLE_WINDOW_FRACTIONS.size,
                        Bitmap.Config.ARGB_8888,
                    )
                    try {
                        val overviewCanvas = Canvas(overview)
                        val overviewPaint = Paint(Paint.FILTER_BITMAP_FLAG)
                        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.WHITE
                            textSize = 22f
                            setShadowLayer(3f, 1f, 1f, Color.BLACK)
                        }
                        for ((windowIndex, fraction) in SAMPLE_WINDOW_FRACTIONS.withIndex()) {
                            val centerMs = (durationMs * fraction).toLong()
                            val latestStartMs = (durationMs - sampleSpanMs).coerceAtLeast(0L)
                            val sampleStartMs = (centerMs - sampleSpanMs / 2L).coerceIn(0L, latestStartMs)
                            val smoothedMargin = FloatArray(TwinLiteRunner.PIXELS)
                            var windowFrame: Bitmap? = null
                            val windowTimings = mutableListOf<Double>()
                            for (frameIndex in 0 until SAMPLE_FRAMES_PER_WINDOW) {
                                val timestampMs = (sampleStartMs + frameIndex * SAMPLE_SPACING_MS).coerceAtMost(durationMs)
                                val frame = retriever.getFrameAtTime(timestampMs * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST)
                                    ?: error("Không giải mã được khung hình tại ${timestampMs}ms")
                                val result = depthRunner.infer(frame)
                                check(result.drivableLogits.size == TwinLiteRunner.PIXELS * 2) {
                                    "Sai kích thước tensor segmentation: ${result.drivableLogits.size}"
                                }
                                check(result.drivableLogits.all { it.isFinite() }) { "Logit segmentation không hữu hạn" }
                                timings += result.inferenceMs
                                windowTimings += result.inferenceMs
                                for (pixel in smoothedMargin.indices) {
                                    val margin = result.drivableLogits[pixel + TwinLiteRunner.PIXELS] - result.drivableLogits[pixel]
                                    smoothedMargin[pixel] = if (frameIndex == 0) margin else
                                        smoothingAlpha * margin + (1f - smoothingAlpha) * smoothedMargin[pixel]
                                }
                                windowFrame?.recycle()
                                windowFrame = frame
                            }

                            val frame = checkNotNull(windowFrame)
                            val overlay = drawOverlay(frame, smoothedMargin)
                            val activePixels = smoothedMargin.count { it > 0f }
                            val maskFraction = activePixels.toDouble() / TwinLiteRunner.PIXELS
                            val thumbnail = Bitmap.createScaledBitmap(overlay, overviewWidth, overviewHeight, true)
                            val top = windowIndex * overviewHeight
                            overviewCanvas.drawBitmap(thumbnail, 0f, top.toFloat(), overviewPaint)
                            overviewCanvas.drawText(
                                "${windowIndex + 1}/${SAMPLE_WINDOW_FRACTIONS.size} · ${sampleStartMs}–${sampleStartMs + sampleSpanMs} ms",
                                14f,
                                top + 28f,
                                labelPaint,
                            )
                            thumbnail.recycle()
                            windows += "window_${windowIndex + 1}_start_ms=$sampleStartMs frames=$SAMPLE_FRAMES_PER_WINDOW " +
                                "mean_inference_ms=${"%.1f".format(Locale.US, windowTimings.average())} " +
                                "drivable_fraction=${"%.4f".format(Locale.US, maskFraction)}"
                            File(filesDir, "roadseg-overlay-window-${windowIndex + 1}.png").outputStream().use {
                                overlay.compress(Bitmap.CompressFormat.PNG, 100, it)
                            }
                            if (windowIndex == SAMPLE_WINDOW_FRACTIONS.lastIndex) {
                                finalFrame = frame
                                finalOverlay = overlay
                                finalSmoothedMargin = smoothedMargin
                            } else {
                                frame.recycle()
                                overlay.recycle()
                            }
                        }
                        File(filesDir, "roadseg-window-overview.png").outputStream().use {
                            overview.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                    } finally {
                        overview.recycle()
                    }
                } finally {
                    retriever.release()
                }

                val frame = checkNotNull(finalFrame)
                val overlay = checkNotNull(finalOverlay)
                val smoothedMargin = checkNotNull(finalSmoothedMargin)
                val avgInferenceMs = timings.average()
                val finite = smoothedMargin.count { it.isFinite() }
                val report = buildString {
                    appendLine("TwinLiteNet LiteRT drivable-area experiment")
                    appendLine("input_source=locally_selected_mp4")
                    appendLine("source_frame=${frame.width}x${frame.height}")
                    appendLine("video_duration_ms=$durationMs")
                    appendLine("sample_window_count=${SAMPLE_WINDOW_FRACTIONS.size}")
                    appendLine("sample_count=${timings.size}")
                    appendLine("samples_per_window=$SAMPLE_FRAMES_PER_WINDOW")
                    appendLine("window_fractions=${SAMPLE_WINDOW_FRACTIONS.joinToString(",")}")
                    appendLine("sample_spacing_ms=$SAMPLE_SPACING_MS")
                    windows.forEach(::appendLine)
                    appendLine("input_contract=float32 [1,3,360,640], RGB NCHW, x/255, direct 16:9 resize")
                    appendLine("output_contract=two float32 [1,2,360,640] logits (drivable_area, lane_line)")
                    appendLine("backend=${runner?.backend}")
                    appendLine("per_frame_inference_ms=${timings.joinToString(",") { "%.1f".format(Locale.US, it) }}")
                    appendLine("mean_inference_ms=${"%.1f".format(Locale.US, avgInferenceMs)}")
                    appendLine("finite_smoothed_values=$finite/${TwinLiteRunner.PIXELS}")
                    appendLine("temporal_smoothing=independent EMA margin per window, current=0.65 previous=0.35")
                    appendLine("overview=roadseg-window-overview.png; each row is an independently smoothed video window")
                    appendLine("lane_output=present in model contract but not rendered or integrated")
                    appendLine("validation=visual experiment only; no frame-wise road segmentation ground truth for this MP4")
                    appendLine("display_policy=overlay shows model class-1 drivable-area mask only; no lane guidance or control advice")
                }
                File(filesDir, "roadseg-experiment-report.txt").writeText(report)
                writeMargins(File(filesDir, "roadseg-smoothed-margin.f32"), smoothedMargin)
                File(filesDir, "roadseg-overlay.png").outputStream().use {
                    overlay.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                Log.i(
                    "RoadSegExperiment",
                    "backend=${runner?.backend} input=1x3x360x640 outputs=2x1x2x360x640 " +
                        "windows=${SAMPLE_WINDOW_FRACTIONS.size} samples=${timings.size} " +
                        "meanInferenceMs=${"%.1f".format(Locale.US, avgInferenceMs)} validation=NO_GROUND_TRUTH",
                )
                runOnUiThread {
                    sourceImage.setImageBitmap(frame)
                    overlayImage.setImageBitmap(overlay)
                    statusText.text = "${runner?.backend} · ${"%.1f".format(Locale.US, avgInferenceMs)} ms/frame · " +
                        "${SAMPLE_WINDOW_FRACTIONS.size} cửa sổ · ${timings.size} khung · vùng thử nghiệm, chưa xác nhận"
                }
            } catch (error: Exception) {
                Log.e("RoadSegExperiment", "Segmentation failed", error)
                runOnUiThread { statusText.text = "Thử nghiệm lỗi: ${error.message ?: error.javaClass.simpleName}" }
            }
        }
    }

    private fun drawOverlay(frame: Bitmap, margin: FloatArray): Bitmap {
        val pixels = IntArray(frame.width * frame.height)
        frame.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
        for (y in 0 until frame.height) {
            val maskY = (y * TwinLiteRunner.HEIGHT / frame.height).coerceIn(0, TwinLiteRunner.HEIGHT - 1)
            for (x in 0 until frame.width) {
                val maskX = (x * TwinLiteRunner.WIDTH / frame.width).coerceIn(0, TwinLiteRunner.WIDTH - 1)
                if (margin[maskY * TwinLiteRunner.WIDTH + maskX] > 0f) {
                    val index = y * frame.width + x
                    pixels[index] = blendGreen(pixels[index])
                }
            }
        }
        return Bitmap.createBitmap(pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
    }

    private fun blendGreen(source: Int): Int {
        val alpha = 82
        val inverse = 255 - alpha
        val red = (Color.red(source) * inverse) / 255
        val green = (Color.green(source) * inverse + 245 * alpha) / 255
        val blue = (Color.blue(source) * inverse + 70 * alpha) / 255
        return Color.rgb(red, green, blue)
    }

    private fun writeMargins(file: File, values: FloatArray) {
        val buffer = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asFloatBuffer().put(values)
        file.writeBytes(buffer.array())
    }

    private fun imageView() = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.BLACK)
        contentDescription = "Ảnh kết quả thử nghiệm phân đoạn mặt đường"
        layoutParams = ViewGroup.LayoutParams(-1, -1)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

private val SAMPLE_WINDOW_FRACTIONS = listOf(0.1, 0.3, 0.5, 0.7, 0.9)
private const val SAMPLE_FRAMES_PER_WINDOW = 5
private const val SAMPLE_SPACING_MS = 300L

private data class SegmentationResult(
    val drivableLogits: FloatArray,
    val inferenceMs: Double,
)

private class TwinLiteRunner private constructor(
    private val environment: Environment,
    private val model: CompiledModel,
    private val input: List<com.google.ai.edge.litert.TensorBuffer>,
    private val output: List<com.google.ai.edge.litert.TensorBuffer>,
    val backend: String,
) : Closeable {
    fun infer(bitmap: Bitmap): SegmentationResult {
        val scaled = Bitmap.createScaledBitmap(bitmap, WIDTH, HEIGHT, true)
        val inputValues = FloatArray(3 * PIXELS)
        val pixelBuffer = IntArray(PIXELS)
        scaled.getPixels(pixelBuffer, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
        scaled.recycle()
        for (pixel in 0 until PIXELS) {
            val color = pixelBuffer[pixel]
            inputValues[pixel] = Color.red(color) / 255f
            inputValues[pixel + PIXELS] = Color.green(color) / 255f
            inputValues[pixel + PIXELS * 2] = Color.blue(color) / 255f
        }
        input.single().writeFloat(inputValues)
        val startNs = System.nanoTime()
        model.run(input, output)
        val inferenceMs = (System.nanoTime() - startNs) / 1_000_000.0
        val drivable = output[0].readFloat()
        val lane = output[1].readFloat()
        require(drivable.size == PIXELS * 2) { "Expected drivable-area output 2×360×640, got ${drivable.size}" }
        require(lane.size == PIXELS * 2) { "Expected lane-line output 2×360×640, got ${lane.size}" }
        require(drivable.all { it.isFinite() } && lane.all { it.isFinite() }) { "Segmentation output contains non-finite values" }
        return SegmentationResult(drivable, inferenceMs)
    }

    override fun close() {
        output.forEach { it.close() }
        input.forEach { it.close() }
        model.close()
        environment.close()
    }

    companion object {
        const val WIDTH = 640
        const val HEIGHT = 360
        const val PIXELS = WIDTH * HEIGHT
        private const val MODEL_ASSET = "twinlite.tflite"
        fun create(activity: ComponentActivity): TwinLiteRunner {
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
                    require(input.size == 1 && output.size == 2) { "Expected one input and two segmentation outputs" }
                    // This export exposes signature aliases, while the public API lookup uses raw
                    // tensor names. Validate the fixed contract via compiled buffer sizes.
                    input.single().writeFloat(FloatArray(3 * PIXELS))
                    model.run(input, output)
                    val drivableWarmup = output[0].readFloat()
                    val laneWarmup = output[1].readFloat()
                    require(drivableWarmup.size == PIXELS * 2 && laneWarmup.size == PIXELS * 2) {
                        "Warmup output buffer size mismatch"
                    }
                    Log.i(
                        "RoadSegExperiment",
                        "model_loaded backend=$name inputElements=${3 * PIXELS} " +
                            "drivableOutputElements=${drivableWarmup.size} laneOutputElements=${laneWarmup.size}",
                    )
                    return TwinLiteRunner(environment, model, input, output, name)
                } catch (error: Throwable) {
                    errors += error
                    Log.w("RoadSegExperiment", "$name backend unavailable; trying fallback", error)
                    output.forEach { runCatching { it.close() } }
                    input.forEach { runCatching { it.close() } }
                    runCatching { model?.close() }
                    runCatching { environment.close() }
                }
            }
            throw IllegalStateException("Could not initialize TwinLiteNet LiteRT on GPU or CPU", errors.lastOrNull()).also { failure ->
                errors.dropLast(1).forEach(failure::addSuppressed)
            }
        }
    }
}
