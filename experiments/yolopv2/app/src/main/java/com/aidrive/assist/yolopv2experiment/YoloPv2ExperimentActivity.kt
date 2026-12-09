package com.aidrive.assist.yolopv2experiment

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.os.Debug
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.floor

class YoloPv2ExperimentActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var sourcePreview: ImageView
    private lateinit var resultPreview: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(8, 14, 22))
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        val header = TextView(this).apply {
            text = "YOLOPv2 · THỬ NGHIỆM VÙNG MẶT ĐƯỜNG"
            textSize = 19f
            setTextColor(Color.WHITE)
        }
        root.addView(header, LinearLayout.LayoutParams(-1, -2))

        status = TextView(this).apply {
            text = "Đang nạp ONNX Runtime CPU…"
            textSize = 13f
            setTextColor(Color.rgb(166, 189, 203))
            setPadding(0, dp(5), 0, dp(8))
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))

        val previews = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sourcePreview = imageView("Ảnh mẫu đầu vào")
        resultPreview = imageView("Chỉ vùng drivable-area từ segmentation")
        previews.addView(sourcePreview, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(8) })
        previews.addView(resultPreview, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(previews, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        worker.execute { benchmark() }
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun benchmark() {
        var environment: OrtEnvironment? = null
        var session: OrtSession? = null
        try {
            val pssBefore = Debug.getPss()
            val original = assets.open(SAMPLE_ASSET).use { BitmapFactory.decodeStream(it) }
                ?: error("Không giải mã được ảnh mẫu YOLOPv2")
            val modelFile = File(filesDir, MODEL_ASSET)
            assets.open(MODEL_ASSET).use { input -> modelFile.outputStream().use(input::copyTo) }

            environment = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(4)
                setInterOpNumThreads(1)
                setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            try {
                session = environment.createSession(modelFile.absolutePath, options)
            } finally {
                options.close()
            }
            check(session.inputNames == setOf("images")) { "Contract input sai: ${session.inputNames}" }
            check(session.outputNames.size == 1) { "Model thử nghiệm phải chỉ xuất drivable-area logits: ${session.outputNames}" }
            val outputName = session.outputNames.single()
            val pssAfterLoad = Debug.getPss()
            var pssPeak = pssAfterLoad

            val originalFrame = Bitmap.createScaledBitmap(original, FRAME_WIDTH, FRAME_HEIGHT, true)
            val inferenceMs = mutableListOf<Double>()
            val pipelineMs = mutableListOf<Double>()
            var lastMask = IntArray(FRAME_WIDTH * FRAME_HEIGHT)
            var lastDrivableFraction = 0.0

            // One warm-up plus ten measured runs on the bundled official example image.
            for (index in 0 until WARMUP_RUNS + MEASURED_RUNS) {
                val pipelineStart = System.nanoTime()
                val inputValues = preprocess(original)
                val inferenceStart = System.nanoTime()
                val tensor = OnnxTensor.createTensor(
                    environment,
                    FloatBuffer.wrap(inputValues),
                    longArrayOf(1, 3, INPUT_HEIGHT.toLong(), INPUT_WIDTH.toLong()),
                )
                val logits: FloatArray
                try {
                    session.run(mapOf("images" to tensor)).use { results ->
                        check(results.size() == 1) { "Expected a single segmentation output" }
                        val outputTensor = results[0] as? OnnxTensor ?: error("Output is not a tensor")
                        val shape = outputTensor.info.shape
                        check(shape.contentEquals(longArrayOf(1, 2, INPUT_HEIGHT.toLong(), INPUT_WIDTH.toLong()))) {
                            "Segmentation tensor shape mismatch: ${shape.contentToString()}"
                        }
                        val raw = outputTensor.floatBuffer.duplicate()
                        check(raw.remaining() == LOGIT_COUNT) { "Unexpected DA output length: ${raw.remaining()}" }
                        logits = FloatArray(LOGIT_COUNT)
                        raw.get(logits)
                    }
                } finally {
                    tensor.close()
                }
                val inferMs = (System.nanoTime() - inferenceStart) / 1_000_000.0
                check(logits.all(Float::isFinite)) { "Segmentation logits contain non-finite values" }
                lastMask = decodeDrivableMask(logits)
                lastDrivableFraction = lastMask.count { it == 1 }.toDouble() / lastMask.size
                val totalMs = (System.nanoTime() - pipelineStart) / 1_000_000.0
                if (index >= WARMUP_RUNS) {
                    inferenceMs += inferMs
                    pipelineMs += totalMs
                }
                pssPeak = maxOf(pssPeak, Debug.getPss())
            }

            val overlay = makeOverlay(originalFrame, lastMask)
            val report = buildString {
                appendLine("YOLOPv2 official BDD100K checkpoint / drivable-area-only experiment")
                appendLine("runtime=ONNX Runtime Android CPUExecutionProvider; intra_op_threads=4; inter_op_threads=1")
                appendLine("onnx_asset=$MODEL_ASSET; app_package=$packageName")
                appendLine("sample_asset=$SAMPLE_ASSET; source_frame=${original.width}x${original.height}")
                appendLine("input_contract=float32 [1,3,384,640], RGB NCHW, /255; official 1280x720 stretch then 640x360 letterbox with 12px vertical pad")
                appendLine("output_contract=float32 [1,2,384,640], drivable-area binary logits only")
                appendLine("decoder=remove 12 top/bottom rows, bilinear x2, argmax over 2 classes")
                appendLine("warmup_runs=$WARMUP_RUNS; measured_runs=${inferenceMs.size}")
                appendLine("onnx_run_ms_median=${format(percentile(inferenceMs, 0.50))}")
                appendLine("onnx_run_ms_p95=${format(percentile(inferenceMs, 0.95))}")
                appendLine("onnx_run_ms_mean=${format(inferenceMs.average())}")
                appendLine("onnx_inference_fps_from_mean=${format(1000.0 / inferenceMs.average())}")
                appendLine("preprocess_run_decode_ms_median=${format(percentile(pipelineMs, 0.50))}")
                appendLine("preprocess_run_decode_ms_p95=${format(percentile(pipelineMs, 0.95))}")
                appendLine("preprocess_run_decode_ms_mean=${format(pipelineMs.average())}")
                appendLine("pipeline_fps_from_mean=${format(1000.0 / pipelineMs.average())}")
                appendLine("per_run_inference_ms=${inferenceMs.joinToString(",") { format(it) }}")
                appendLine("pss_kib_before_model=$pssBefore; pss_kib_after_model_load=$pssAfterLoad; pss_kib_peak_sampled=$pssPeak; pss_kib_after_run=${Debug.getPss()}")
                appendLine("finite_logits=$LOGIT_COUNT/$LOGIT_COUNT; drivable_pixel_fraction=${format(lastDrivableFraction)}")
                appendLine("paired_ground_truth=NOT_AVAILABLE; accuracy_not_claimed")
                appendLine("outputs_used=drivable_area_segmentation_only; detection_and_lane_outputs=not_exported")
                appendLine("traffic_instruction=none; distance_output=none")
            }
            File(filesDir, REPORT_FILE).writeText(report)
            File(filesDir, "yolopv2-drivable-area.png").outputStream().use {
                overlay.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            Log.i(TAG, report.replace('\n', '|'))
            runOnUiThread {
                sourcePreview.setImageBitmap(originalFrame)
                resultPreview.setImageBitmap(overlay)
                status.text = "CPU · p50 ${format(percentile(inferenceMs, 0.50))} ms · ${format(1000.0 / pipelineMs.average())} pipeline FPS · thử nghiệm, không hướng dẫn giao thông"
            }
        } catch (error: Throwable) {
            Log.e(TAG, "YOLOPv2 experiment failed", error)
            runOnUiThread { status.text = "Thử nghiệm lỗi: ${error.message ?: error.javaClass.simpleName}" }
        } finally {
            runCatching { session?.close() }
            runCatching { environment?.close() }
        }
    }

    private fun preprocess(source: Bitmap): FloatArray {
        val stretched = Bitmap.createScaledBitmap(source, FRAME_WIDTH, FRAME_HEIGHT, true)
        val resized = Bitmap.createScaledBitmap(stretched, INPUT_WIDTH, CONTENT_HEIGHT, true)
        val pixels = IntArray(INPUT_WIDTH * CONTENT_HEIGHT)
        resized.getPixels(pixels, 0, INPUT_WIDTH, 0, 0, INPUT_WIDTH, CONTENT_HEIGHT)
        val plane = INPUT_WIDTH * INPUT_HEIGHT
        val values = FloatArray(3 * plane) { 114f / 255f }
        for (y in 0 until CONTENT_HEIGHT) {
            val outputRow = (y + PAD_TOP) * INPUT_WIDTH
            val inputRow = y * INPUT_WIDTH
            for (x in 0 until INPUT_WIDTH) {
                val color = pixels[inputRow + x]
                val index = outputRow + x
                values[index] = Color.red(color) / 255f
                values[plane + index] = Color.green(color) / 255f
                values[2 * plane + index] = Color.blue(color) / 255f
            }
        }
        if (stretched !== source && stretched !== resized) stretched.recycle()
        if (resized !== source && resized !== stretched) resized.recycle()
        return values
    }

    private fun decodeDrivableMask(logits: FloatArray): IntArray {
        val mask = IntArray(FRAME_WIDTH * FRAME_HEIGHT)
        val channelPlane = INPUT_WIDTH * INPUT_HEIGHT
        for (outY in 0 until FRAME_HEIGHT) {
            val sourceY = (((outY + 0.5f) * 0.5f) - 0.5f).coerceAtLeast(0f)
            val y0 = floor(sourceY).toInt().coerceIn(0, CONTENT_HEIGHT - 1)
            val y1 = (y0 + 1).coerceAtMost(CONTENT_HEIGHT - 1)
            val fy = sourceY - y0
            val modelY0 = y0 + PAD_TOP
            val modelY1 = y1 + PAD_TOP
            val row0 = modelY0 * INPUT_WIDTH
            val row1 = modelY1 * INPUT_WIDTH
            val outputRow = outY * FRAME_WIDTH
            for (outX in 0 until FRAME_WIDTH) {
                val sourceX = (((outX + 0.5f) * 0.5f) - 0.5f).coerceAtLeast(0f)
                val x0 = floor(sourceX).toInt().coerceIn(0, INPUT_WIDTH - 1)
                val x1 = (x0 + 1).coerceAtMost(INPUT_WIDTH - 1)
                val fx = sourceX - x0
                val i00 = row0 + x0
                val i01 = row0 + x1
                val i10 = row1 + x0
                val i11 = row1 + x1
                val class0 = interpolate(logits[i00], logits[i01], logits[i10], logits[i11], fx, fy)
                val class1 = interpolate(
                    logits[channelPlane + i00], logits[channelPlane + i01],
                    logits[channelPlane + i10], logits[channelPlane + i11], fx, fy,
                )
                mask[outputRow + outX] = if (class1 > class0) 1 else 0
            }
        }
        return mask
    }

    private fun interpolate(v00: Float, v01: Float, v10: Float, v11: Float, fx: Float, fy: Float): Float {
        val top = v00 + (v01 - v00) * fx
        val bottom = v10 + (v11 - v10) * fx
        return top + (bottom - top) * fy
    }

    private fun makeOverlay(frame: Bitmap, mask: IntArray): Bitmap {
        val pixels = IntArray(FRAME_WIDTH * FRAME_HEIGHT)
        frame.getPixels(pixels, 0, FRAME_WIDTH, 0, 0, FRAME_WIDTH, FRAME_HEIGHT)
        for (index in pixels.indices) {
            if (mask[index] == 1) {
                val source = pixels[index]
                val red = (Color.red(source) * 0.68f).toInt()
                val green = (Color.green(source) * 0.68f + 255f * 0.32f).toInt()
                val blue = (Color.blue(source) * 0.68f).toInt()
                pixels[index] = Color.rgb(red, green, blue)
            }
        }
        return Bitmap.createBitmap(pixels, FRAME_WIDTH, FRAME_HEIGHT, Bitmap.Config.ARGB_8888)
    }

    private fun imageView(description: String) = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.BLACK)
        contentDescription = description
        layoutParams = ViewGroup.LayoutParams(-1, -1)
    }

    private fun percentile(values: List<Double>, fraction: Double): Double {
        require(values.isNotEmpty()) { "No timing samples" }
        val sorted = values.sorted()
        val position = (sorted.lastIndex * fraction).coerceIn(0.0, sorted.lastIndex.toDouble())
        val lower = floor(position).toInt()
        val upper = (lower + 1).coerceAtMost(sorted.lastIndex)
        val weight = position - lower
        return sorted[lower] * (1.0 - weight) + sorted[upper] * weight
    }

    private fun format(value: Double): String = String.format(Locale.US, "%.1f", value)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val TAG = "YoloPv2Experiment"
        private const val MODEL_ASSET = "yolopv2-drivable-area-fp32.onnx"
        private const val SAMPLE_ASSET = "example.jpg"
        private const val REPORT_FILE = "yolopv2-emulator-report.txt"
        private const val INPUT_WIDTH = 640
        private const val INPUT_HEIGHT = 384
        private const val CONTENT_HEIGHT = 360
        private const val PAD_TOP = 12
        private const val FRAME_WIDTH = 1280
        private const val FRAME_HEIGHT = 720
        private const val LOGIT_COUNT = 2 * INPUT_WIDTH * INPUT_HEIGHT
        private const val WARMUP_RUNS = 1
        private const val MEASURED_RUNS = 10
    }
}
