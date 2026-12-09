package com.aidrive.vtsrtest

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var frameView: FrameOverlayView
    private lateinit var selectVideoButton: Button
    private lateinit var selectImageButton: Button
    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    @Volatile private var session: OrtSession? = null
    private var modelSha256: String = ""
    private var classCodes: List<String> = emptyList()
    private var labels: Map<String, String> = emptyMap()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(9, 15, 24))
            setPadding(14, 10, 14, 10)
        }
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        selectVideoButton = Button(this).apply {
            text = "Chọn video · chạy AI"
            setOnClickListener { pickVideo() }
        }
        selectImageButton = Button(this).apply {
            text = "Chọn ảnh"
            setOnClickListener { pickImage() }
        }
        controls.addView(selectVideoButton)
        controls.addView(selectImageButton)
        root.addView(controls, LinearLayout.LayoutParams(-1, -2))
        status = TextView(this).apply {
            text = "Đang nạp model biển báo thử nghiệm…"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(5, 3, 5, 7)
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))
        frameView = FrameOverlayView(this)
        root.addView(frameView, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        executor.execute { loadModel() }
    }

    private fun loadModel() {
        try {
            val classMap = org.json.JSONObject(assets.open(CLASS_MAP_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() })
            val codes = classMap.getJSONArray("class_order")
            classCodes = (0 until codes.length()).map(codes::getString)
            val labelsObject = classMap.getJSONObject("labels_vi")
            labels = classCodes.associateWith { labelsObject.getString(it) }
            require(classCodes == TRAINED_CLASSES) { "Class map differs from the trained six-class model contract" }
            val modelStatus = org.json.JSONObject(assets.open(MODEL_STATUS_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() })
            val checkpointEpoch = modelStatus.getInt("checkpoint_start_epoch")
            val qualityLabel = when (modelStatus.getString("accuracy_status")) {
                "validation_pending" -> "đang chờ đánh giá"
                "test_evaluated_experimental" -> "đã đo trên tập test · vẫn là thử nghiệm"
                else -> "chưa xác nhận an toàn"
            }
            require(modelStatus.getBoolean("driving_use").not()) { "This experimental model must not control a vehicle" }

            val model = File(cacheDir, MODEL_ASSET)
            if (!model.exists() || model.length() == 0L) {
                assets.open(MODEL_ASSET).use { input -> model.outputStream().use(input::copyTo) }
            }
            modelSha256 = sha256(model)
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(4)
                setInterOpNumThreads(1)
            }
            val loaded = env.createSession(model.absolutePath, options)
            options.close()
            val inputName = loaded.inputInfo.keys.single()
            val outputName = loaded.outputInfo.keys.single()
            val inputShape = (loaded.inputInfo[inputName]?.info as? TensorInfo)?.shape
            val outputShape = (loaded.outputInfo[outputName]?.info as? TensorInfo)?.shape
            require(inputShape?.contentEquals(longArrayOf(1, 3, 640, 640)) == true) { "Input contract mismatch: ${inputShape?.contentToString()}" }
            require(outputShape?.contentEquals(longArrayOf(1, 8_400, 11)) == true) { "Output contract mismatch: ${outputShape?.contentToString()}" }
            session = loaded
            Log.i(TAG, "ONNX Runtime loaded native session; bytes=${model.length()} sha256=$modelSha256 input=$inputName ${inputShape?.contentToString()} output=$outputName ${outputShape?.contentToString()} provider=CPU")
            runOnUiThread { status.text = "${modelStatus.getString("mode")} · checkpoint epoch $checkpointEpoch · $qualityLabel · chọn video/ảnh chạy inference thật" }
        } catch (error: Exception) {
            Log.e(TAG, "ONNX model load or contract check failed", error)
            runOnUiThread { status.text = "Không nạp được model: ${error.javaClass.simpleName}: ${error.message}" }
        }
    }

    private fun pickVideo() = pick("video/*", REQUEST_VIDEO)
    private fun pickImage() = pick("image/*", REQUEST_IMAGE)

    private fun pick(type: String, request: Int) {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            this.type = type
            addCategory(Intent.CATEGORY_OPENABLE)
        }, request)
    }

    @Deprecated("ACTION_OPEN_DOCUMENT result is kept compatible with API 26")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK || (requestCode != REQUEST_VIDEO && requestCode != REQUEST_IMAGE)) return
        if (session == null) {
            status.text = "Model chưa sẵn sàng. Kiểm tra trạng thái nạp model."
            return
        }
        setBusy(true)
        if (requestCode == REQUEST_VIDEO) executor.execute { analyzeVideo(uri) }
        else executor.execute { analyzeImage(uri) }
    }

    private fun analyzeImage(uri: Uri) {
        try {
            val bitmap = contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
                ?: error("Không giải mã được ảnh đã chọn")
            val start = System.nanoTime()
            val detections = infer(bitmap)
            val latencyMs = (System.nanoTime() - start) / 1_000_000.0
            Log.i(TAG, "Image inference uri=$uri size=${bitmap.width}x${bitmap.height} latency_ms=${format(latencyMs)} detections=${describe(detections)}")
            publishFrame(bitmap, detections)
            val report = JSONObjectBuilder.image(uri, bitmap.width, bitmap.height, latencyMs, detections, modelSha256)
            saveReport(report)
            showStatus("Inference ảnh hoàn tất · ${format(latencyMs)} ms · ${detections.size} detection(s)\n${describe(detections).ifEmpty { "Không có detection trên ngưỡng 0.25" }}")
        } catch (error: Exception) {
            Log.e(TAG, "Image inference failed", error)
            showStatus("Inference ảnh lỗi: ${error.javaClass.simpleName}: ${error.message}")
        } finally {
            setBusy(false)
        }
    }

    private fun analyzeVideo(uri: Uri) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(this, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: error("Không đọc được thời lượng video")
            require(durationMs > 0L) { "Video rỗng" }

            val maxSamples = 60
            val intervalMs = maxOf(1_000L, (durationMs + maxSamples - 1) / maxSamples)
            val frameReports = mutableListOf<org.json.JSONObject>()
            val classCounts = classCodes.associateWith { 0 }.toMutableMap()
            val latencies = mutableListOf<Double>()
            var framesDecoded = 0
            var framesWithDetections = 0
            var timeMs = 0L
            while (timeMs < durationMs && framesDecoded < maxSamples) {
                val bitmap = retriever.getFrameAtTime(timeMs * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST)
                if (bitmap != null) {
                    val start = System.nanoTime()
                    val detections = infer(bitmap)
                    val latencyMs = (System.nanoTime() - start) / 1_000_000.0
                    latencies += latencyMs
                    framesDecoded++
                    if (detections.isNotEmpty()) framesWithDetections++
                    detections.forEach { classCounts[it.code] = (classCounts[it.code] ?: 0) + 1 }
                    Log.i(TAG, "Video inference sample=$framesDecoded time_ms=$timeMs frame=${bitmap.width}x${bitmap.height} latency_ms=${format(latencyMs)} detections=${describe(detections)}")
                    frameReports += JSONObjectBuilder.frame(timeMs, latencyMs, detections)
                    publishFrame(bitmap, detections)
                    showStatus("Video inference · frame $framesDecoded · ${timeMs / 1000}s/${durationMs / 1000}s · ${format(latencyMs)} ms · ${detections.size} detection(s)")
                } else {
                    Log.w(TAG, "Video decoder returned no frame at time_ms=$timeMs")
                }
                timeMs += intervalMs
            }
            val mean = if (latencies.isEmpty()) 0.0 else latencies.average()
            val report = JSONObjectBuilder.video(uri, durationMs, intervalMs, framesDecoded, framesWithDetections, mean, classCounts, frameReports, modelSha256)
            val reportFile = saveReport(report)
            Log.i(TAG, "Video inference complete frames=$framesDecoded with_detections=$framesWithDetections mean_latency_ms=${format(mean)} classes=$classCounts report=${reportFile.absolutePath}")
            showStatus("Video inference hoàn tất · $framesDecoded frame · ${framesWithDetections} frame có detection · TB ${format(mean)} ms/frame\n${classCounts.filterValues { it > 0 }.entries.joinToString(" · ") { "${labels[it.key]}: ${it.value}" }.ifEmpty { "Không có detection trên ngưỡng 0.25" }}\nBáo cáo: ${reportFile.name}")
        } catch (error: Exception) {
            Log.e(TAG, "Video inference failed", error)
            showStatus("Inference video lỗi: ${error.javaClass.simpleName}: ${error.message}")
        } finally {
            retriever.release()
            setBusy(false)
        }
    }

    private fun infer(bitmap: Bitmap): List<Detection> {
        val scale = minOf(YoloXDecoder.INPUT_SIZE.toFloat() / bitmap.width, YoloXDecoder.INPUT_SIZE.toFloat() / bitmap.height)
        val resizedWidth = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val resizedHeight = (bitmap.height * scale).toInt().coerceAtLeast(1)
        val resized = Bitmap.createScaledBitmap(bitmap, resizedWidth, resizedHeight, true)
        val pixels = IntArray(resizedWidth * resizedHeight)
        resized.getPixels(pixels, 0, resizedWidth, 0, 0, resizedWidth, resizedHeight)
        if (resized !== bitmap) resized.recycle()

        // YOLOX training/evaluation reads OpenCV BGR, pads to top-left with 114 and keeps 0..255 values.
        val plane = YoloXDecoder.INPUT_SIZE * YoloXDecoder.INPUT_SIZE
        val input = FloatArray(3 * plane) { 114f }
        for (y in 0 until resizedHeight) {
            for (x in 0 until resizedWidth) {
                val pixel = pixels[y * resizedWidth + x]
                val offset = y * YoloXDecoder.INPUT_SIZE + x
                input[offset] = Color.blue(pixel).toFloat()
                input[plane + offset] = Color.green(pixel).toFloat()
                input[2 * plane + offset] = Color.red(pixel).toFloat()
            }
        }

        val loaded = session ?: error("ONNX session is unavailable")
        val inputName = loaded.inputInfo.keys.single()
        val outputName = loaded.outputInfo.keys.single()
        val tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, 640, 640))
        tensor.use { inputTensor ->
            loaded.run(Collections.singletonMap(inputName, inputTensor)).use { result ->
                val raw = result[0].value as Array<Array<FloatArray>>
                return YoloXDecoder.decode(raw[0], classCodes, labels, bitmap.width, bitmap.height, scale)
            }
        }
    }

    private fun publishFrame(bitmap: Bitmap, detections: List<Detection>) {
        runOnUiThread { frameView.setResult(bitmap, detections) }
    }

    private fun setBusy(busy: Boolean) {
        runOnUiThread {
            selectVideoButton.isEnabled = !busy
            selectImageButton.isEnabled = !busy
        }
    }

    private fun showStatus(text: String) = runOnUiThread { status.text = text }

    private fun describe(detections: List<Detection>): String = detections.joinToString("\n") {
        String.format(Locale.US, "%s · %.3f · [%.0f,%.0f,%.0f,%.0f]", it.label, it.confidence, it.x1, it.y1, it.x2, it.y2)
    }

    private fun saveReport(json: org.json.JSONObject): File {
        val directory = getExternalFilesDir("reports") ?: File(filesDir, "reports")
        directory.mkdirs()
        return File(directory, "last-run.json").apply { writeText(json.toString(2), Charsets.UTF_8) }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    override fun onDestroy() {
        executor.execute {
            session?.close()
            session = null
        }
        executor.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "VTSR_YOLOX"
        private const val MODEL_ASSET = "vtsr_yolox6.onnx"
        private const val CLASS_MAP_ASSET = "class-map.json"
        private const val MODEL_STATUS_ASSET = "model-status.json"
        private val TRAINED_CLASSES = listOf("speed_40", "speed_50", "speed_60", "speed_80", "stop", "no_entry")
        private const val REQUEST_VIDEO = 41
        private const val REQUEST_IMAGE = 42
        private fun format(value: Double) = String.format(Locale.US, "%.1f", value)
    }
}

private object JSONObjectBuilder {
    fun image(uri: Uri, width: Int, height: Int, latencyMs: Double, detections: List<Detection>, modelHash: String) =
        org.json.JSONObject().put("mode", "image").put("source", uri.toString()).put("width", width).put("height", height)
            .put("latency_ms", latencyMs).put("model_sha256", modelHash).put("detections", detectionsJson(detections))

    fun frame(timeMs: Long, latencyMs: Double, detections: List<Detection>) =
        org.json.JSONObject().put("time_ms", timeMs).put("latency_ms", latencyMs).put("detections", detectionsJson(detections))

    fun video(
        uri: Uri,
        durationMs: Long,
        intervalMs: Long,
        frames: Int,
        framesWithDetections: Int,
        meanLatencyMs: Double,
        classCounts: Map<String, Int>,
        frameReports: List<org.json.JSONObject>,
        modelHash: String,
    ) = org.json.JSONObject().put("mode", "video").put("source", uri.toString()).put("duration_ms", durationMs)
        .put("sample_interval_ms", intervalMs).put("frames_decoded", frames).put("frames_with_detections", framesWithDetections)
        .put("mean_latency_ms", meanLatencyMs).put("class_detection_counts", org.json.JSONObject(classCounts))
        .put("model_sha256", modelHash).put("frames", org.json.JSONArray(frameReports))

    private fun detectionsJson(detections: List<Detection>) = org.json.JSONArray().apply {
        detections.forEach { detection ->
            put(org.json.JSONObject().put("class_id", detection.classId).put("class_code", detection.code)
                .put("label", detection.label).put("confidence", detection.confidence)
                .put("xyxy", org.json.JSONArray(listOf(detection.x1, detection.y1, detection.x2, detection.y2))))
        }
    }
}
