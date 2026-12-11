package com.aidrive.yolo11sexperiment

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.aidrive.assist.ai.Yolo26nDetector
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

private data class TimedInference(
    val detections: List<Detection>, val preprocessMs: Double, val inferenceMs: Double,
    val postprocessMs: Double, val pipelineMs: Double,
)

private data class GroundTruth(
    val datasetClassId: Int, val name: String,
    val x1: Float, val y1: Float, val x2: Float, val y2: Float,
)

private data class ConcurrentSample(
    val caseName: String,
    val imageName: String,
    val bitmap: Bitmap,
    val groundTruth: List<GroundTruth>,
)

class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var benchmarkButton: Button
    private lateinit var imageView: DetectionView
    private lateinit var env: OrtEnvironment
    private var session: OrtSession? = null
    private lateinit var classNames: List<String>
    private lateinit var labels: Map<String, String>
    private var baselinePssKiB = 0L
    private var modelLoadedPssKiB = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
        baselinePssKiB = Debug.getPss()
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        imageView = DetectionView(this)
        root.addView(imageView, FrameLayout.LayoutParams(-1, -1))
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 14)
            setBackgroundColor(Color.argb(220, 9, 18, 29))
        }
        controls.addView(TextView(this).apply {
            text = "AI DRIVE ASSIST · YOLO11s LAB · DETECTIONS ONLY"
            setTextColor(Color.WHITE); textSize = 15f
        })
        status = TextView(this).apply {
            text = "Đang nạp model offline…"
            setTextColor(Color.WHITE); textSize = 13f; setPadding(0, 8, 0, 8)
        }
        controls.addView(ScrollView(this).apply { addView(status) }, LinearLayout.LayoutParams(-1, 72))
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(Button(this).apply {
            text = "Chọn ảnh"; setOnClickListener { pickImage() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        benchmarkButton = Button(this).apply {
            text = "Benchmark 7 ảnh"; isEnabled = false; setOnClickListener { startBenchmark() }
        }
        actions.addView(benchmarkButton, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(actions)
        root.addView(controls, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        setContentView(root)

        executor.execute {
            try {
                env = OrtEnvironment.getEnvironment()
                loadModelAndValidateContract()
                runOnUiThread {
                    status.text = "Model ONNX đã xác minh · 82 class · CPU offline · không phát chỉ dẫn"
                    benchmarkButton.isEnabled = true
                }
                when (intent?.action) {
                    ACTION_BENCHMARK -> runBenchmark()
                    ACTION_CONCURRENT_BENCHMARK -> runConcurrentBenchmark()
                }
            } catch (error: Exception) {
                android.util.Log.e(TAG, "Model load or contract check failed", error)
                runOnUiThread { status.text = "Model error: ${error.javaClass.simpleName}: ${error.message}" }
            }
        }
    }

    private fun loadModelAndValidateContract() {
        classNames = assets.open(CLASS_CODES_ASSET).bufferedReader(Charsets.UTF_8).use { stream ->
            val array = JSONArray(stream.readText())
            (0 until array.length()).map(array::getString)
        }
        val labelJson = JSONObject(assets.open(LABELS_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() })
        labels = labelJson.keys().asSequence().associateWith { labelJson.getString(it) }
        check(classNames.size == CLASS_COUNT) { "Expected $CLASS_COUNT classes, found ${classNames.size}" }

        val modelFile = File(cacheDir, "traffic_sign_yolo11s_9c171487.onnx")
        if (!modelFile.exists()) assets.open(MODEL_ASSET).use { input -> modelFile.outputStream().use(input::copyTo) }
        check(modelFile.length() == MODEL_BYTES) { "Model size mismatch: ${modelFile.length()} bytes" }
        val digest = sha256(modelFile)
        check(digest.equals(MODEL_SHA256, ignoreCase = true)) { "Model SHA-256 mismatch: $digest" }

        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
        session = env.createSession(modelFile.absolutePath, options)
        options.close()
        val inputNode = session!!.inputInfo[INPUT_NAME] ?: error("Missing input tensor $INPUT_NAME")
        val outputNode = session!!.outputInfo[OUTPUT_NAME] ?: error("Missing output tensor $OUTPUT_NAME")
        val inputInfo = inputNode.info as? TensorInfo ?: error("Input is not a tensor")
        val outputInfo = outputNode.info as? TensorInfo ?: error("Output is not a tensor")
        check(inputInfo.type == OnnxJavaType.FLOAT) { "Input must be float32, got ${inputInfo.type}" }
        check(inputInfo.shape.contentEquals(longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong()))) {
            "Unexpected input shape ${inputInfo.shape.contentToString()}"
        }
        check(outputInfo.type == OnnxJavaType.FLOAT) { "Output must be float32, got ${outputInfo.type}" }
        check(outputInfo.shape.contentEquals(longArrayOf(1, CLASS_COUNT + 4L, 8400))) {
            "Unexpected output shape ${outputInfo.shape.contentToString()}"
        }
        modelLoadedPssKiB = Debug.getPss()
        android.util.Log.i(TAG, "Model loaded sha256=$digest bytes=${modelFile.length()} input=${inputInfo.shape.contentToString()} output=${outputInfo.shape.contentToString()} classes=${classNames.size} provider=CPU threads=4")
    }

    private fun pickImage() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE)
        }, IMAGE_REQUEST)
    }

    @Deprecated("Deprecated API retained for this isolated experiment")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != IMAGE_REQUEST || resultCode != RESULT_OK || data?.data == null) return
        val uri = data.data!!
        executor.execute {
            try {
                val bitmap = contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
                    ?: error("Could not decode selected image")
                val output = inferDetailed(bitmap)
                android.util.Log.i(TAG, "Selected image ${bitmap.width}x${bitmap.height} inference_ms=${fmt(output.inferenceMs)} pipeline_ms=${fmt(output.pipelineMs)} detections=${output.detections.size}")
                runOnUiThread {
                    imageView.setResult(bitmap, output.detections)
                    status.text = output.detections.joinToString("\n") { "${it.label} ${fmt(it.confidence.toDouble())}" }
                        .ifEmpty { "Không có detection trên ngưỡng 0.25" }
                }
            } catch (error: Exception) {
                android.util.Log.e(TAG, "Selected image inference failed", error)
                runOnUiThread { status.text = "Inference error: ${error.message}" }
            }
        }
    }

    private fun startBenchmark() {
        if (session == null) { status.text = "Model đang nạp, vui lòng thử lại."; return }
        benchmarkButton.isEnabled = false
        status.text = "Đang chạy từng ảnh tuần tự; không chạy model khác…"
        executor.execute { runBenchmark() }
    }

    private fun runBenchmark() {
        try {
            val manifest = JSONObject(assets.open(BENCHMARK_MANIFEST).bufferedReader(Charsets.UTF_8).use { it.readText() })
            val cases = manifest.getJSONArray("test_images")
            val outputCases = JSONArray()
            val allInferenceMs = ArrayList<Double>()
            val allPipelineMs = ArrayList<Double>()
            var aggregateTp = 0; var aggregateFp = 0; var aggregateFn = 0
            var targetTp = 0; var targetFp = 0; var targetFn = 0
            var peakPssKiB = maxOf(modelLoadedPssKiB, Debug.getPss())
            var displayBitmap: Bitmap? = null
            var displayDetections: List<Detection> = emptyList()

            for (caseIndex in 0 until cases.length()) {
                val item = cases.getJSONObject(caseIndex)
                val caseName = item.getString("case")
                val imageName = item.getString("image")
                val decodeStart = System.nanoTime()
                val bitmap = assets.open("$BENCHMARK_DIR/$imageName").use(BitmapFactory::decodeStream)
                    ?: error("Cannot decode $imageName")
                val imageDecodeMs = elapsedMs(decodeStart)
                val groundTruth = parseGroundTruth(item.getJSONArray("ground_truth"), bitmap.width, bitmap.height)
                repeat(WARMUP_RUNS) { inferDetailed(bitmap) }
                val inferenceValues = DoubleArray(MEASURED_RUNS)
                val preprocessValues = DoubleArray(MEASURED_RUNS)
                val postprocessValues = DoubleArray(MEASURED_RUNS)
                val pipelineValues = DoubleArray(MEASURED_RUNS)
                var detections = emptyList<Detection>()
                repeat(MEASURED_RUNS) { index ->
                    val output = inferDetailed(bitmap)
                    inferenceValues[index] = output.inferenceMs
                    preprocessValues[index] = output.preprocessMs
                    postprocessValues[index] = output.postprocessMs
                    pipelineValues[index] = output.pipelineMs
                    allInferenceMs += output.inferenceMs; allPipelineMs += output.pipelineMs
                    peakPssKiB = maxOf(peakPssKiB, Debug.getPss())
                    detections = output.detections
                }
                val objectMatch = matchObjects(detections, groundTruth)
                aggregateTp += objectMatch.first; aggregateFp += objectMatch.second; aggregateFn += objectMatch.third
                val targetClassId = item.getInt("target_model_class_id")
                val targetPredictions = if (targetClassId >= 0) detections.filter { it.classId == targetClassId }
                    else detections.filter { it.classId in TARGET_CLASS_IDS }
                val targetTruth = if (targetClassId >= 0) groundTruth.filter { it.datasetClassId == targetClassId }
                    else emptyList()
                val targetMatch = matchObjects(targetPredictions, targetTruth)
                targetTp += targetMatch.first; targetFp += targetMatch.second; targetFn += targetMatch.third
                outputCases.put(JSONObject()
                    .put("case", caseName).put("image", imageName)
                    .put("image_width", bitmap.width).put("image_height", bitmap.height)
                    .put("image_decode_ms_once", imageDecodeMs)
                    .put("warmup_runs_excluded", WARMUP_RUNS).put("measured_runs", MEASURED_RUNS)
                    .put("latency_ms", JSONObject()
                        .put("onnx_session_run", stats(inferenceValues))
                        .put("preprocess_tensor", stats(preprocessValues))
                        .put("decode_nms", stats(postprocessValues))
                        .put("full_pipeline_excluding_image_decode", stats(pipelineValues))
                        .put("fps_from_median_pipeline", 1000.0 / percentile(pipelineValues, 0.5)))
                    .put("ground_truth", groundTruthJson(groundTruth))
                    .put("detections_last_run", detectionsJson(detections))
                    .put("all_object_class_aware_iou50", countsJson(objectMatch))
                    .put("target_class_id", targetClassId)
                    .put("target_class_evaluation", countsJson(targetMatch)))
                if (caseName == "STOP") { displayBitmap = bitmap; displayDetections = detections }
                android.util.Log.i(TAG, "BENCH case=$caseName n=$MEASURED_RUNS warmup=$WARMUP_RUNS inference_median_ms=${fmt(percentile(inferenceValues, 0.5))} inference_p95_ms=${fmt(percentile(inferenceValues, 0.95))} pipeline_median_ms=${fmt(percentile(pipelineValues, 0.5))} fps=${fmt(1000.0 / percentile(pipelineValues, 0.5))} detections=${detections.size} object_tp=${objectMatch.first} object_fp=${objectMatch.second} object_fn=${objectMatch.third} target_tp=${targetMatch.first} target_fp=${targetMatch.second} target_fn=${targetMatch.third}")
                runOnUiThread { status.text = "Đang benchmark · ${caseIndex + 1}/${cases.length()} · $caseName" }
            }

            val pssAfterBenchmarkKiB = Debug.getPss()
            val memoryInfo = ActivityManager.MemoryInfo()
            (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memoryInfo)
            val inferenceArray = allInferenceMs.toDoubleArray()
            val pipelineArray = allPipelineMs.toDoubleArray()
            val device = JSONObject()
            device.put("model", Build.MODEL)
            device.put("manufacturer", Build.MANUFACTURER)
            device.put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown")
            device.put("api_level", Build.VERSION.SDK_INT)
            device.put("system_total_ram_mb", memoryInfo.totalMem / (1024 * 1024))
            device.put("system_available_ram_after_benchmark_mb", memoryInfo.availMem / (1024 * 1024))
            val aggregateLatency = JSONObject()
            aggregateLatency.put("onnx_session_run", stats(inferenceArray))
            aggregateLatency.put("full_pipeline_excluding_image_decode", stats(pipelineArray))
            aggregateLatency.put("fps_from_median_pipeline", 1000.0 / percentile(pipelineArray, 0.5))
            aggregateLatency.put("fps_from_mean_pipeline", 1000.0 / pipelineArray.average())
            val processMemory = JSONObject()
            processMemory.put("baseline_before_onnx", baselinePssKiB)
            processMemory.put("after_model_load", modelLoadedPssKiB)
            processMemory.put("peak_sampled_during_benchmark", peakPssKiB)
            processMemory.put("after_benchmark", pssAfterBenchmarkKiB)
            processMemory.put("loaded_delta_vs_baseline", modelLoadedPssKiB - baselinePssKiB)
            val targetClassMap = JSONObject()
            targetClassMap.put("P-102", 0)
            targetClassMap.put("speed_40", 2)
            targetClassMap.put("speed_50", 39)
            targetClassMap.put("speed_60", 12)
            targetClassMap.put("speed_80", 41)
            targetClassMap.put("STOP", 64)
            val targetCounts = JSONObject()
            targetCounts.put("tp", targetTp); targetCounts.put("fp", targetFp); targetCounts.put("fn", targetFn)
            val objectCounts = JSONObject()
            objectCounts.put("tp", aggregateTp); objectCounts.put("fp", aggregateFp); objectCounts.put("fn", aggregateFn)
            val report = JSONObject()
            report.put("experiment", "YOLO11s Vietnam signs offline emulator test")
            report.put("device", device)
            report.put("model", "star092304/traffic-sign-detection-vietnam-yolo best.onnx")
            report.put("model_sha256", MODEL_SHA256)
            report.put("model_bytes", MODEL_BYTES)
            report.put("onnxruntime_android", "1.32.0")
            report.put("execution_provider", "CPUExecutionProvider")
            report.put("intra_op_threads", 4)
            report.put("input", "images float32 [1,3,640,640] NCHW; RGB /255; centered letterbox with value 114")
            report.put("output", "output0 float32 [1,86,8400]; xywh pixels + 82 class scores; no embedded NMS")
            report.put("postprocessing", "class-wise NMS IoU 0.45; confidence 0.25; unletterbox coordinates")
            report.put("class_count", classNames.size)
            report.put("warmup_runs_per_image", WARMUP_RUNS)
            report.put("measured_runs_per_image", MEASURED_RUNS)
            report.put("timing_definition", "session_run is OrtSession.run only; full_pipeline includes letterbox/RGB tensor + session.run + decode/NMS; image decode reported separately")
            report.put("aggregate_latency_ms", aggregateLatency)
            report.put("process_memory_kib", processMemory)
            report.put("dataset", "star092304/Traffic-sign-detection-VietNam test split (CC BY 4.0)")
            report.put("target_class_map", targetClassMap)
            report.put("target_class_counts_iou50", targetCounts)
            report.put("all_object_class_aware_counts_iou50", objectCounts)
            report.put("test_images", outputCases)
            report.put("warning", "Seven images are a smoke set, not a general accuracy estimate. Detections only; no driving instructions or alerts.")
            File(filesDir, REPORT_FILENAME).writeText(report.toString(2), Charsets.UTF_8)
            android.util.Log.i(TAG, "BENCH_REPORT_PATH=${File(filesDir, REPORT_FILENAME).absolutePath} target_tp=$targetTp target_fp=$targetFp target_fn=$targetFn object_tp=$aggregateTp object_fp=$aggregateFp object_fn=$aggregateFn pss_baseline_kib=$baselinePssKiB pss_loaded_kib=$modelLoadedPssKiB pss_peak_kib=$peakPssKiB pss_after_kib=$pssAfterBenchmarkKiB")
            runOnUiThread {
                displayBitmap?.let { imageView.setResult(it, displayDetections) }
                status.text = "Benchmark xong · target TP=$targetTp FP=$targetFp FN=$targetFn · PSS peak ${peakPssKiB} KiB · report đã lưu"
                benchmarkButton.isEnabled = true
            }
        } catch (error: Exception) {
            android.util.Log.e(TAG, "Benchmark failed", error)
            runOnUiThread { status.text = "Benchmark error: ${error.javaClass.simpleName}: ${error.message}"; benchmarkButton.isEnabled = true }
        }
    }

    /** Isolated resource test: unchanged YOLO26n on its own worker and signs on a slower worker. */
    private fun runConcurrentBenchmark() {
        val vehiclePeriodMs = 100L
        val signPeriodMs = 200L
        val peakPssKiB = AtomicLong(maxOf(Debug.getPss(), modelLoadedPssKiB))
        val vehicleRunning = AtomicBoolean(true)
        val vehicleReady = CountDownLatch(1)
        val startGate = CountDownLatch(1)
        val vehicleDone = CountDownLatch(1)
        val vehicleFailure = AtomicReference<Throwable?>(null)
        val vehicleLatencies = Collections.synchronizedList(ArrayList<Double>())
        var vehicleBackend = "unknown"

        try {
            val manifest = JSONObject(assets.open(BENCHMARK_MANIFEST).bufferedReader(Charsets.UTF_8).use { it.readText() })
            val items = manifest.getJSONArray("test_images")
            val samples = (0 until items.length()).map { index ->
                val item = items.getJSONObject(index)
                val imageName = item.getString("image")
                val bitmap = assets.open("$BENCHMARK_DIR/$imageName").use(BitmapFactory::decodeStream)
                    ?: error("Cannot decode $imageName")
                ConcurrentSample(
                    item.getString("case"), imageName, bitmap,
                    parseGroundTruth(item.getJSONArray("ground_truth"), bitmap.width, bitmap.height),
                )
            }
            check(samples.isNotEmpty()) { "Concurrent benchmark has no labeled images" }
            val vehicleAsset = File(cacheDir, "yolo26n_w8a32.tflite")
            if (!vehicleAsset.exists()) assets.open("yolo26n_w8a32.tflite").use { input ->
                vehicleAsset.outputStream().use(input::copyTo)
            }
            check(vehicleAsset.length() == VEHICLE_MODEL_BYTES) { "YOLO26n asset size mismatch: ${vehicleAsset.length()}" }
            val vehicleModelSha256 = sha256(vehicleAsset)
            check(vehicleModelSha256.equals(VEHICLE_MODEL_SHA256, ignoreCase = true)) {
                "YOLO26n asset SHA-256 mismatch: $vehicleModelSha256"
            }

            Thread {
                var detector: Yolo26nDetector? = null
                try {
                    detector = Yolo26nDetector.create(applicationContext)
                    vehicleBackend = detector.accelerator
                    android.util.Log.i(
                        CONCURRENT_TAG,
                        "YOLO26n ready sha256=$vehicleModelSha256 bytes=${vehicleAsset.length()} backend=$vehicleBackend",
                    )
                    peakPssKiB.updateAndGet { maxOf(it, Debug.getPss().toLong()) }
                    vehicleReady.countDown()
                    check(startGate.await(60, TimeUnit.SECONDS)) { "Concurrent benchmark start timed out" }
                    var frameIndex = 0
                    while (vehicleRunning.get()) {
                        val frameStarted = System.nanoTime()
                        val bitmap = samples[frameIndex % samples.size].bitmap
                        val result = detector.detect(bitmap, collectDiagnostics = false)
                        vehicleLatencies.add(
                            result.preprocessingMs + result.inferenceMs + result.postprocessingMs,
                        )
                        frameIndex++
                        if (frameIndex % 5 == 0) peakPssKiB.updateAndGet { maxOf(it, Debug.getPss().toLong()) }
                        val remainingMs = vehiclePeriodMs - elapsedMs(frameStarted).toLong()
                        if (remainingMs > 0) Thread.sleep(remainingMs)
                    }
                } catch (error: Throwable) {
                    vehicleFailure.set(error)
                    vehicleRunning.set(false)
                    vehicleReady.countDown()
                    android.util.Log.e(CONCURRENT_TAG, "YOLO26n worker failed", error)
                } finally {
                    detector?.close()
                    vehicleDone.countDown()
                }
            }.apply { name = "yolo26n-concurrent-worker" }.start()

            check(vehicleReady.await(60, TimeUnit.SECONDS)) { "YOLO26n worker did not load in 60 seconds" }
            vehicleFailure.get()?.let { throw it }
            val pssBothModelsLoadedKiB = Debug.getPss()
            peakPssKiB.updateAndGet { maxOf(it, pssBothModelsLoadedKiB.toLong()) }
            val concurrentStarted = System.nanoTime()
            startGate.countDown()
            android.util.Log.i(
                CONCURRENT_TAG,
                "START vehicle_hz=${1000.0 / vehiclePeriodMs} sign_hz=${1000.0 / signPeriodMs} " +
                    "samples=${samples.size} pss_both_models_kib=$pssBothModelsLoadedKiB",
            )

            val signStarted = System.nanoTime()
            val signSessionLatencies = ArrayList<Double>()
            val signPipelineLatencies = ArrayList<Double>()
            val signCases = JSONArray()
            var targetTp = 0
            var targetFp = 0
            var targetFn = 0
            var displaySample: ConcurrentSample? = null
            var displayDetections: List<Detection> = emptyList()

            for (sample in samples) {
                repeat(WARMUP_RUNS + MEASURED_RUNS) { runIndex ->
                    val output = inferDetailed(sample.bitmap)
                    if (runIndex >= WARMUP_RUNS) {
                        signSessionLatencies += output.inferenceMs
                        signPipelineLatencies += output.pipelineMs
                        peakPssKiB.updateAndGet { maxOf(it, Debug.getPss().toLong()) }
                    }
                    val pauseMs = signPeriodMs - output.pipelineMs.toLong()
                    if (pauseMs > 0) Thread.sleep(pauseMs)
                    if (runIndex == WARMUP_RUNS + MEASURED_RUNS - 1) {
                        val targetPredictions = output.detections.filter { it.classId in TARGET_CLASS_IDS }
                        val targetTruth = sample.groundTruth.filter { it.datasetClassId in TARGET_CLASS_IDS }
                        val counts = matchObjects(targetPredictions, targetTruth)
                        targetTp += counts.first; targetFp += counts.second; targetFn += counts.third
                        signCases.put(JSONObject()
                            .put("case", sample.caseName).put("image", sample.imageName)
                            .put("target_counts_iou50", countsJson(counts))
                            .put("detections", detectionsJson(targetPredictions)))
                        if (sample.caseName == "STOP") {
                            displaySample = sample
                            displayDetections = output.detections
                        }
                    }
                }
            }

            vehicleRunning.set(false)
            check(vehicleDone.await(60, TimeUnit.SECONDS)) { "YOLO26n worker did not stop" }
            vehicleFailure.get()?.let { throw it }
            val elapsedSeconds = (System.nanoTime() - concurrentStarted) / 1_000_000_000.0
            val pssAfterKiB = Debug.getPss()
            val vehicleLatencyArray = synchronized(vehicleLatencies) { vehicleLatencies.toDoubleArray() }
            check(vehicleLatencyArray.isNotEmpty()) { "YOLO26n produced no measured frames" }
            check(signPipelineLatencies.isNotEmpty()) { "YOLO11s produced no measured frames" }

            val memory = JSONObject()
                .put("process_baseline_before_sign_model_kib", baselinePssKiB)
                .put("after_sign_model_load_kib", modelLoadedPssKiB)
                .put("both_models_loaded_kib", pssBothModelsLoadedKiB)
                .put("peak_sampled_while_both_workers_ran_kib", peakPssKiB.get())
                .put("after_benchmark_kib", pssAfterKiB)
            val report = JSONObject()
                .put("experiment", "YOLO26n + YOLO11s concurrent labeled-image resource benchmark")
                .put("device", JSONObject()
                    .put("model", Build.MODEL).put("manufacturer", Build.MANUFACTURER)
                    .put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown")
                    .put("api_level", Build.VERSION.SDK_INT))
                .put("runtime", "YOLO26n LiteRT 2.3.0 on $vehicleBackend; YOLO11s ONNX Runtime Android 1.32.0 CPU (4 intra-op threads)")
                .put("workload", JSONObject()
                    .put("labeled_images", samples.size).put("warmup_runs_per_sign_image", WARMUP_RUNS)
                    .put("measured_sign_runs_per_image", MEASURED_RUNS)
                    .put("sign_worker_period_ms", signPeriodMs).put("vehicle_worker_period_ms", vehiclePeriodMs)
                    .put("note", "Both models ran on separate workers using the bundled seven labeled still images. Resource test only; not a video or accuracy claim for the vehicle model."))
                .put("duration_seconds", elapsedSeconds)
                .put("vehicle_model", JSONObject()
                    .put("name", "YOLO26n w8a32")
                    .put("sha256", vehicleModelSha256).put("bytes", vehicleAsset.length())
                    .put("measured_frames", vehicleLatencyArray.size)
                    .put("actual_fps", vehicleLatencyArray.size / elapsedSeconds)
                    .put("pipeline_latency_ms", stats(vehicleLatencyArray)))
                .put("sign_model", JSONObject()
                    .put("name", "YOLO11s Vietnam")
                    .put("sha256", MODEL_SHA256).put("bytes", MODEL_BYTES)
                    .put("measured_inferences", signPipelineLatencies.size)
                    .put("actual_fps", signPipelineLatencies.size / elapsedSeconds)
                    .put("session_latency_ms", stats(signSessionLatencies.toDoubleArray()))
                    .put("pipeline_latency_ms", stats(signPipelineLatencies.toDoubleArray()))
                    .put("target_counts_iou50", JSONObject().put("tp", targetTp).put("fp", targetFp).put("fn", targetFn))
                    .put("per_image", signCases))
                .put("process_memory_kib", memory)
                .put("warning", "Experimental resource run on still images. No traffic advice or alerts were generated.")

            File(filesDir, CONCURRENT_REPORT_FILENAME).writeText(report.toString(2), Charsets.UTF_8)
            android.util.Log.i(
                CONCURRENT_TAG,
                "REPORT_PATH=${File(filesDir, CONCURRENT_REPORT_FILENAME).absolutePath} " +
                    "vehicle_frames=${vehicleLatencyArray.size} vehicle_fps=${fmt(vehicleLatencyArray.size / elapsedSeconds)} " +
                    "vehicle_pipeline_p50_ms=${fmt(percentile(vehicleLatencyArray, 0.5))} " +
                    "sign_p50_ms=${fmt(percentile(signPipelineLatencies.toDoubleArray(), 0.5))} " +
                    "sign_p95_ms=${fmt(percentile(signPipelineLatencies.toDoubleArray(), 0.95))} " +
                    "target_tp=$targetTp target_fp=$targetFp target_fn=$targetFn peak_pss_kib=${peakPssKiB.get()}",
            )
            runOnUiThread {
                displaySample?.let { imageView.setResult(it.bitmap, displayDetections) }
                status.text = "Đồng thời xong · YOLO26n=${vehicleLatencyArray.size} frames · target TP=$targetTp FP=$targetFp FN=$targetFn"
            }
        } catch (error: Throwable) {
            vehicleRunning.set(false)
            startGate.countDown()
            android.util.Log.e(CONCURRENT_TAG, "Concurrent benchmark failed", error)
            runOnUiThread { status.text = "Concurrent benchmark error: ${error.javaClass.simpleName}: ${error.message}" }
        }
    }

    private fun inferDetailed(bitmap: Bitmap): TimedInference {
        val pipelineStart = System.nanoTime()
        val preprocessStart = System.nanoTime()
        val letterboxed = createLetterbox(bitmap)
        val plane = INPUT_SIZE * INPUT_SIZE
        val pixels = IntArray(plane)
        letterboxed.bitmap.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        val data = FloatArray(plane * 3)
        for (index in pixels.indices) {
            val pixel = pixels[index]
            data[index] = Color.red(pixel) / 255f
            data[plane + index] = Color.green(pixel) / 255f
            data[plane * 2 + index] = Color.blue(pixel) / 255f
        }
        val tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong()))
        val preprocessMs = elapsedMs(preprocessStart)
        tensor.use { input ->
            val inferenceStart = System.nanoTime()
            val output = session!!.run(Collections.singletonMap(INPUT_NAME, input))
            val inferenceMs = elapsedMs(inferenceStart)
            output.use { result ->
                @Suppress("UNCHECKED_CAST")
                val outputTensor = result[0] as? OnnxTensor ?: error("Output index 0 is not a tensor")
                val raw = (outputTensor.value as Array<Array<FloatArray>>)[0]
                val postprocessStart = System.nanoTime()
                val found = Yolo11Decoder.decode(raw, classNames, labels, bitmap.width, bitmap.height, letterboxed.transform, CONFIDENCE_THRESHOLD, NMS_IOU_THRESHOLD)
                val postprocessMs = elapsedMs(postprocessStart)
                return TimedInference(found, preprocessMs, inferenceMs, postprocessMs, elapsedMs(pipelineStart))
            }
        }
    }

    private data class LetterboxedImage(val bitmap: Bitmap, val transform: ImageTransform)

    private fun createLetterbox(source: Bitmap): LetterboxedImage {
        val scale = min(INPUT_SIZE.toFloat() / source.width, INPUT_SIZE.toFloat() / source.height)
        val resizedWidth = (source.width * scale).roundToInt().coerceAtLeast(1)
        val resizedHeight = (source.height * scale).roundToInt().coerceAtLeast(1)
        val left = ((INPUT_SIZE - resizedWidth) / 2f - 0.1f).roundToInt()
        val top = ((INPUT_SIZE - resizedHeight) / 2f - 0.1f).roundToInt()
        val resized = Bitmap.createScaledBitmap(source, resizedWidth, resizedHeight, true)
        val target = Bitmap.createBitmap(INPUT_SIZE, INPUT_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        canvas.drawColor(Color.rgb(114, 114, 114))
        canvas.drawBitmap(resized, left.toFloat(), top.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
        return LetterboxedImage(target, ImageTransform(scale, left.toFloat(), top.toFloat()))
    }

    private fun parseGroundTruth(items: JSONArray, width: Int, height: Int): List<GroundTruth> =
        (0 until items.length()).map { index ->
            val item = items.getJSONObject(index)
            val box = item.getJSONArray("xywh_normalized")
            val cx = box.getDouble(0).toFloat() * width
            val cy = box.getDouble(1).toFloat() * height
            val w = box.getDouble(2).toFloat() * width
            val h = box.getDouble(3).toFloat() * height
            GroundTruth(item.getInt("dataset_class_id"), item.getString("class_vi"), cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        }

    private fun matchObjects(detections: List<Detection>, truth: List<GroundTruth>): Triple<Int, Int, Int> {
        val unmatched = truth.indices.toMutableSet()
        var tp = 0; var fp = 0
        for (detection in detections.sortedByDescending { it.confidence }) {
            val match = unmatched.filter { truth[it].datasetClassId == detection.classId }
                .map { it to boxIou(detection, truth[it]) }.maxByOrNull { it.second }
            if (match != null && match.second >= MATCH_IOU_THRESHOLD) { tp++; unmatched.remove(match.first) } else fp++
        }
        return Triple(tp, fp, unmatched.size)
    }

    private fun boxIou(d: Detection, t: GroundTruth): Float {
        val width = (minOf(d.x2, t.x2) - maxOf(d.x1, t.x1)).coerceAtLeast(0f)
        val height = (minOf(d.y2, t.y2) - maxOf(d.y1, t.y1)).coerceAtLeast(0f)
        val intersection = width * height
        val a = (d.x2 - d.x1).coerceAtLeast(0f) * (d.y2 - d.y1).coerceAtLeast(0f)
        val b = (t.x2 - t.x1).coerceAtLeast(0f) * (t.y2 - t.y1).coerceAtLeast(0f)
        return intersection / (a + b - intersection).coerceAtLeast(1e-9f)
    }

    private fun groundTruthJson(items: List<GroundTruth>) = JSONArray().apply {
        items.forEach { put(JSONObject().put("dataset_class_id", it.datasetClassId).put("class_vi", it.name)
            .put("box_xyxy", JSONArray().put(it.x1).put(it.y1).put(it.x2).put(it.y2))) }
    }

    private fun detectionsJson(items: List<Detection>) = JSONArray().apply {
        items.forEach { put(JSONObject().put("class_id", it.classId).put("class_name", it.code).put("label_vi", it.label)
            .put("confidence", it.confidence.toDouble()).put("box_xyxy", JSONArray().put(it.x1).put(it.y1).put(it.x2).put(it.y2))) }
    }

    private fun countsJson(counts: Triple<Int, Int, Int>) = JSONObject().put("tp", counts.first).put("fp", counts.second).put("fn", counts.third)

    private fun stats(values: DoubleArray) = JSONObject()
        .put("mean_ms", values.average()).put("median_ms", percentile(values, 0.5))
        .put("p90_ms", percentile(values, 0.9)).put("p95_ms", percentile(values, 0.95))
        .put("min_ms", values.minOrNull()).put("max_ms", values.maxOrNull())

    private fun percentile(values: DoubleArray, fraction: Double): Double {
        val sorted = values.sorted()
        val rank = ceil(fraction * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1]
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count <= 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
    }

    private fun elapsedMs(start: Long) = (System.nanoTime() - start) / 1_000_000.0
    private fun fmt(value: Double) = String.format(Locale.US, "%.2f", value)

    override fun onDestroy() {
        vehicleExecutor.shutdownNow()
        executor.shutdown()
        session?.close()
        if (::env.isInitialized) env.close()
        super.onDestroy()
    }

    companion object {
        const val ACTION_BENCHMARK = "com.aidrive.yolo11sexperiment.BENCHMARK"
        const val ACTION_CONCURRENT_BENCHMARK = "com.aidrive.yolo11sexperiment.CONCURRENT_BENCHMARK"
        private const val TAG = "YOLO11S_BENCH"
        private const val CONCURRENT_TAG = "YOLO11S_CONCURRENT"
        private const val MODEL_ASSET = "traffic_sign_yolo11s.onnx"
        private const val CLASS_CODES_ASSET = "class-codes.json"
        private const val LABELS_ASSET = "label-mapping.json"
        private const val BENCHMARK_DIR = "benchmark"
        private const val BENCHMARK_MANIFEST = "benchmark/manifest.json"
        private const val REPORT_FILENAME = "benchmark-report.json"
        private const val CONCURRENT_REPORT_FILENAME = "concurrent-benchmark-report.json"
        private const val VEHICLE_MODEL_BYTES = 2_875_561L
        private const val VEHICLE_MODEL_SHA256 = "15c3726c854de95b3b676aa677f7f57727cb61221012aa741a9cc383c1665e50"
        private const val MODEL_BYTES = 38_055_211L
        private const val MODEL_SHA256 = "9c171487bc80e00ba6a8dadaaec0914b0760b92511bc58f13328ef7f7f7a8063"
        private const val INPUT_NAME = "images"
        private const val OUTPUT_NAME = "output0"
        private const val INPUT_SIZE = 640
        private const val CLASS_COUNT = 82
        private const val CONFIDENCE_THRESHOLD = 0.25f
        private const val NMS_IOU_THRESHOLD = 0.45f
        private const val MATCH_IOU_THRESHOLD = 0.5f
        private const val WARMUP_RUNS = 5
        private const val MEASURED_RUNS = 30
        private const val IMAGE_REQUEST = 54
        private val vehicleExecutor = Executors.newSingleThreadExecutor { Thread(it, "yolo26n-concurrent-worker") }
        private val TARGET_CLASS_IDS = setOf(0, 2, 12, 39, 41, 64)
    }
}

internal class DetectionView(context: android.content.Context) : View(context) {
    private var bitmap: Bitmap? = null
    private var detections: List<Detection> = emptyList()
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0, 255, 161); style = Paint.Style.STROKE; strokeWidth = 4f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 28f; setShadowLayer(5f, 0f, 2f, Color.BLACK)
    }
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 3, 23, 37) }

    fun setResult(image: Bitmap, found: List<Detection>) { bitmap = image; detections = found; invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.BLACK)
        val image = bitmap ?: return
        val scale = min(width.toFloat() / image.width, height.toFloat() / image.height)
        val dx = (width - image.width * scale) / 2f
        val dy = (height - image.height * scale) / 2f
        canvas.drawBitmap(image, null, RectF(dx, dy, dx + image.width * scale, dy + image.height * scale), null)
        for (d in detections) {
            val rect = RectF(dx + d.x1 * scale, dy + d.y1 * scale, dx + d.x2 * scale, dy + d.y2 * scale)
            canvas.drawRect(rect, boxPaint)
            val label = String.format(Locale.US, "%s %.2f", d.label, d.confidence)
            val textWidth = textPaint.measureText(label)
            val top = (rect.top - 38f).coerceAtLeast(dy)
            canvas.drawRoundRect(RectF(rect.left, top, rect.left + textWidth + 18f, top + 34f), 8f, 8f, backgroundPaint)
            canvas.drawText(label, rect.left + 9f, top + 25f, textPaint)
        }
    }
}
