package com.aidrive.vtsrtest

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.ceil

private data class TimedInference(
    val detections: List<Detection>,
    val preprocessMs: Double,
    val inferenceMs: Double,
    val postprocessMs: Double,
    val pipelineMs: Double,
)

private data class GroundTruth(val datasetClassId: Int, val name: String, val x1: Float, val y1: Float, val x2: Float, val y2: Float)

class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var imageView: DetectionView
    private lateinit var env: OrtEnvironment
    private var session: OrtSession? = null
    private lateinit var classCodes: List<String>
    private lateinit var labels: Map<String, String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        env = OrtEnvironment.getEnvironment()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(18, 20, 18, 12) }
        root.addView(Button(this).apply { text = "Chọn ảnh"; setOnClickListener { pickImage() } })
        root.addView(Button(this).apply { text = "Benchmark 7 ảnh · 5 warm-up + 30 đo"; setOnClickListener { startBenchmark() } })
        status = TextView(this).apply { text = "Đang nạp VTSR ONNX…"; textSize = 15f; setPadding(0, 10, 0, 10) }
        root.addView(ScrollView(this).apply { addView(status) }, LinearLayout.LayoutParams(-1, 0, 0.28f))
        imageView = DetectionView(this)
        root.addView(imageView, LinearLayout.LayoutParams(-1, 0, 0.72f))
        setContentView(root)
        executor.execute {
            try {
                val modelFile = File(cacheDir, "vtsr_int8.onnx")
                if (!modelFile.exists() || modelFile.length() != 3_367_466L) assets.open("vtsr_int8.onnx").use { input -> modelFile.outputStream().use(input::copyTo) }
                val mapping = assets.open("label-mapping.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
                val mappingJson = JSONObject(mapping)
                labels = mappingJson.keys().asSequence().associateWith { mappingJson.getString(it) }
                classCodes = assets.open("class-codes.json").bufferedReader().use { org.json.JSONArray(it.readText()).let { arr -> (0 until arr.length()).map(arr::getString) } }
                val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
                session = env.createSession(modelFile.absolutePath, options)
                android.util.Log.i(TAG, "Model loaded bytes=${modelFile.length()} inputs=${session!!.inputInfo.keys} outputs=${session!!.outputInfo.keys}")
                runOnUiThread { status.text = "Model nạp OK • ${classCodes.size} lớp • ONNX Runtime Android 1.32.0 • CPU" }
                if (intent?.action == ACTION_BENCHMARK) startBenchmark()
            } catch (e: Exception) {
                android.util.Log.e(TAG, "Model load failed", e)
                runOnUiThread { status.text = "Không nạp được model: ${e.javaClass.simpleName}: ${e.message}" }
            }
        }
    }

    private fun pickImage() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }, 54)
    }

    @Deprecated("Deprecated in Android API; retained for broad compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 54 || resultCode != RESULT_OK || data?.data == null) return
        val uri = data.data!!
        executor.execute {
            try {
                val bitmap = contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) } ?: error("Ảnh lỗi")
                val output = inferDetailed(bitmap)
                android.util.Log.i(TAG, "Selected image ${bitmap.width}x${bitmap.height} inference_ms=${fmt(output.inferenceMs)} pipeline_ms=${fmt(output.pipelineMs)} detections=${output.detections.size}")
                runOnUiThread {
                    imageView.setResult(bitmap, output.detections)
                    status.text = "Inference ${fmt(output.inferenceMs)} ms · preprocessing + inference + decoding/NMS ${fmt(output.pipelineMs)} ms\n" + output.detections.joinToString("\n") { "${it.code} ${it.label} ${fmt(it.confidence.toDouble())}" }.ifEmpty { "Không có detection trên ngưỡng 0.25" }
                }
            } catch (e: Exception) { android.util.Log.e(TAG, "Selected image inference failed", e) }
        }
    }

    private fun startBenchmark() {
        if (session == null) { status.text = "Model đang nạp, hãy chờ rồi chạy lại."; return }
        status.text = "Đang benchmark 7 ảnh · mỗi ảnh 5 warm-up + 30 lượt đo…"
        executor.execute { runBenchmark() }
    }

    private fun runBenchmark() {
        try {
            val manifest = assets.open("benchmark/manifest.json").bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
            val cases = manifest.getJSONArray("test_images")
            val outputCases = JSONArray()
            var lastBitmap: Bitmap? = null
            var lastDetections: List<Detection> = emptyList()
            var aggregateTp = 0; var aggregateFp = 0; var aggregateFn = 0
            for (caseIndex in 0 until cases.length()) {
                val case = cases.getJSONObject(caseIndex)
                val caseName = case.getString("case")
                val imageName = case.getString("image")
                val decodeStart = System.nanoTime()
                val bitmap = assets.open("benchmark/$imageName").use(BitmapFactory::decodeStream) ?: error("Cannot decode $imageName")
                val imageDecodeMs = elapsedMs(decodeStart)
                val groundTruth = parseGroundTruth(case.getJSONArray("ground_truth"), bitmap.width, bitmap.height)
                repeat(WARMUP_RUNS) { inferDetailed(bitmap) }
                val inferenceTimes = DoubleArray(MEASURED_RUNS)
                val pipelineTimes = DoubleArray(MEASURED_RUNS)
                val preprocessTimes = DoubleArray(MEASURED_RUNS)
                val postprocessTimes = DoubleArray(MEASURED_RUNS)
                var detections = emptyList<Detection>()
                repeat(MEASURED_RUNS) { i ->
                    val result = inferDetailed(bitmap)
                    inferenceTimes[i] = result.inferenceMs
                    pipelineTimes[i] = result.pipelineMs
                    preprocessTimes[i] = result.preprocessMs
                    postprocessTimes[i] = result.postprocessMs
                    detections = result.detections
                }
                val objectMatch = matchObjects(detections, groundTruth)
                aggregateTp += objectMatch.first; aggregateFp += objectMatch.second; aggregateFn += objectMatch.third
                val targetClassId = case.optInt("target_dataset_class_id", -1)
                val targetBoxes = groundTruth.filter { it.datasetClassId == targetClassId }
                val p102Match = if (caseName == "P-102") matchObjects(detections.filter { it.code == "P-102" }, targetBoxes) else Triple(0, 0, 0)
                val genericSpeedMatches = if (caseName.startsWith("speed_")) matchObjects(detections.filter { it.code == "P-127" }, targetBoxes).first else 0
                val exactTargetStatus = when (caseName) {
                    "P-102" -> "SUPPORTED_CLASS_EVALUATED"
                    "NO_SIGN" -> "NEGATIVE_IMAGE_EVALUATED"
                    else -> "UNSUPPORTED_EXACT_CLASS"
                }
                val targetExact = JSONObject().put("status", exactTargetStatus)
                    .put("tp", if (caseName == "P-102") p102Match.first else 0)
                    .put("fp", if (caseName == "P-102") p102Match.second else if (caseName == "NO_SIGN") detections.size else 0)
                    .put("fn", if (caseName == "P-102") p102Match.third else if (caseName == "NO_SIGN") 0 else targetBoxes.size)
                    .put("generic_P127_box_matches", genericSpeedMatches)
                    .put("note", if (caseName.startsWith("speed_")) "P-127 is generic; it is recorded as generic-only and never counted as exact speed TP." else if (caseName == "STOP") "VTSR has no STOP class; exact STOP is unsupported." else "")
                val caseReport = JSONObject()
                    .put("case", caseName).put("image", imageName).put("image_width", bitmap.width).put("image_height", bitmap.height)
                    .put("image_decode_ms_once", imageDecodeMs)
                    .put("warmup_runs_excluded", WARMUP_RUNS).put("measured_runs", MEASURED_RUNS)
                    .put("latency_ms", JSONObject().put("onnx_session", stats(inferenceTimes)).put("preprocess", stats(preprocessTimes)).put("postprocess_decode_nms", stats(postprocessTimes)).put("per_image_pipeline_excluding_file_load", stats(pipelineTimes)))
                    .put("ground_truth", groundTruthJson(groundTruth)).put("detections_last_measured_run", detectionsJson(detections))
                    .put("object_localization_iou50", JSONObject().put("tp", objectMatch.first).put("fp", objectMatch.second).put("fn", objectMatch.third))
                    .put("exact_target_class_evaluation", targetExact)
                outputCases.put(caseReport)
                lastBitmap = bitmap; lastDetections = detections
                android.util.Log.i(TAG, "BENCH case=$caseName runs=$MEASURED_RUNS warmups=$WARMUP_RUNS inference_median_ms=${fmt(percentile(inferenceTimes,.5))} inference_p90_ms=${fmt(percentile(inferenceTimes,.9))} inference_p95_ms=${fmt(percentile(inferenceTimes,.95))} pipeline_median_ms=${fmt(percentile(pipelineTimes,.5))} pipeline_p90_ms=${fmt(percentile(pipelineTimes,.9))} pipeline_p95_ms=${fmt(percentile(pipelineTimes,.95))} detections=${detections.size} object_tp=${objectMatch.first} object_fp=${objectMatch.second} object_fn=${objectMatch.third} exact_target=$exactTargetStatus")
            }
            val report = JSONObject().put("phase", "5.4").put("device", "Samsung Galaxy S24 FE SM-S721B / R5CY81PADTF")
                .put("model", "liamxdev/vtsr vtsr_int8.onnx").put("model_sha256", "08586b55e8761ba257035a4c1fcd12aeec5ae5206eb737f4fe16029e64c01854")
                .put("onnxruntime_android", "1.32.0").put("input", "images float32 [1,3,640,640] NCHW; RGB stretch /255")
                .put("output", "output0 float32 [1,60,8400]; YOLO xywh+56 class scores; per-class NMS IoU 0.45; conf 0.25")
                .put("timing_definition", "onnx_session is session.run only; per_image_pipeline includes bitmap resize/normalization/tensor creation + session.run + decode/NMS; image_decode_ms_once is reported separately")
                .put("warmup_runs_per_image", WARMUP_RUNS).put("measured_runs_per_image", MEASURED_RUNS)
                .put("thresholds", JSONObject().put("confidence", .25).put("iou_for_object_match", .5))
                .put("dataset", "star092304/Traffic-sign-detection-VietNam test split; CC BY 4.0")
                .put("test_images", outputCases).put("object_localization_iou50_total", JSONObject().put("tp",aggregateTp).put("fp",aggregateFp).put("fn",aggregateFn))
                .put("warning", "Seven-image smoke set is too small for accuracy claims; no traffic warnings or instructions are issued.")
            File(filesDir, "benchmark-report.json").writeText(report.toString(2), Charsets.UTF_8)
            android.util.Log.i(TAG, "BENCH_REPORT_PATH=${File(filesDir, "benchmark-report.json").absolutePath} object_tp=$aggregateTp object_fp=$aggregateFp object_fn=$aggregateFn")
            runOnUiThread {
                lastBitmap?.let { imageView.setResult(it, lastDetections) }
                status.text = "Benchmark hoàn tất • 7 ảnh × $MEASURED_RUNS lượt, warm-up $WARMUP_RUNS • Object TP=$aggregateTp FP=$aggregateFp FN=$aggregateFn • report trong app files/benchmark-report.json"
            }
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Benchmark failed", e)
            runOnUiThread { status.text = "Benchmark lỗi: ${e.javaClass.simpleName}: ${e.message}" }
        }
    }

    private fun inferDetailed(bitmap: Bitmap): TimedInference {
        val totalStart = System.nanoTime()
        val prepStart = System.nanoTime()
        val resized = Bitmap.createScaledBitmap(bitmap, 640, 640, true)
        val pixels = IntArray(640 * 640); resized.getPixels(pixels, 0, 640, 0, 0, 640, 640)
        val plane = 640 * 640; val data = FloatArray(plane * 3)
        for (i in pixels.indices) { val p = pixels[i]; data[i] = Color.red(p) / 255f; data[plane + i] = Color.green(p) / 255f; data[2 * plane + i] = Color.blue(p) / 255f }
        val tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, 640, 640))
        val preprocessMs = elapsedMs(prepStart)
        tensor.use { input ->
            val runStart = System.nanoTime()
            val output = session!!.run(Collections.singletonMap("images", input))
            val inferenceMs = elapsedMs(runStart)
            output.use { result ->
                @Suppress("UNCHECKED_CAST")
                val raw = (result[0].value as Array<Array<FloatArray>>)[0]
                val decodeStart = System.nanoTime()
                val detections = YoloPostprocessor.decode(raw, classCodes, labels, bitmap.width, bitmap.height, CONF_THRESHOLD, NMS_IOU)
                val postprocessMs = elapsedMs(decodeStart)
                return TimedInference(detections, preprocessMs, inferenceMs, postprocessMs, elapsedMs(totalStart))
            }
        }
    }

    private fun parseGroundTruth(items: JSONArray, width: Int, height: Int): List<GroundTruth> =
        (0 until items.length()).map { i ->
            val item = items.getJSONObject(i); val box = item.getJSONArray("xywh_normalized")
            val cx=box.getDouble(0).toFloat()*width; val cy=box.getDouble(1).toFloat()*height
            val w=box.getDouble(2).toFloat()*width; val h=box.getDouble(3).toFloat()*height
            GroundTruth(item.getInt("dataset_class_id"), item.getString("class_en"), cx-w/2,cy-h/2,cx+w/2,cy+h/2)
        }

    private fun matchObjects(detections: List<Detection>, truth: List<GroundTruth>): Triple<Int,Int,Int> {
        val unmatched=truth.indices.toMutableSet(); var tp=0; var fp=0
        for (d in detections.sortedByDescending { it.confidence }) {
            val best=unmatched.map { it to boxIou(d.x1,d.y1,d.x2,d.y2,truth[it]) }.maxByOrNull { it.second }
            if (best != null && best.second >= MATCH_IOU) { tp++; unmatched.remove(best.first) } else fp++
        }
        return Triple(tp,fp,unmatched.size)
    }

    private fun boxIou(x1:Float,y1:Float,x2:Float,y2:Float,g:GroundTruth):Float {
        val w=(minOf(x2,g.x2)-maxOf(x1,g.x1)).coerceAtLeast(0f); val h=(minOf(y2,g.y2)-maxOf(y1,g.y1)).coerceAtLeast(0f)
        val inter=w*h; val a=(x2-x1).coerceAtLeast(0f)*(y2-y1).coerceAtLeast(0f); val b=(g.x2-g.x1).coerceAtLeast(0f)*(g.y2-g.y1).coerceAtLeast(0f)
        return inter/(a+b-inter).coerceAtLeast(1e-9f)
    }

    private fun groundTruthJson(truth: List<GroundTruth>) = JSONArray().apply { truth.forEach { put(JSONObject().put("dataset_class_id",it.datasetClassId).put("dataset_class",it.name).put("box_xyxy", JSONArray().put(it.x1).put(it.y1).put(it.x2).put(it.y2))) } }
    private fun detectionsJson(detections: List<Detection>) = JSONArray().apply { detections.forEach { put(JSONObject().put("class_id",it.classId).put("class_code",it.code).put("label_vi",it.label).put("confidence",it.confidence.toDouble()).put("box_xyxy",JSONArray().put(it.x1).put(it.y1).put(it.x2).put(it.y2))) } }
    private fun stats(values: DoubleArray) = JSONObject().put("median_ms",percentile(values,.5)).put("p90_ms",percentile(values,.9)).put("p95_ms",percentile(values,.95)).put("min_ms",values.minOrNull()).put("max_ms",values.maxOrNull())
    private fun percentile(values: DoubleArray,p:Double):Double { val sorted=values.sorted(); val rank=ceil(p*sorted.size).toInt().coerceAtLeast(1); return sorted[rank-1] }
    private fun elapsedMs(start:Long)=(System.nanoTime()-start)/1_000_000.0
    private fun fmt(v:Double)=String.format(Locale.US,"%.2f",v)

    override fun onDestroy() { executor.shutdown(); session?.close(); if (::env.isInitialized) env.close(); super.onDestroy() }
    companion object { const val ACTION_BENCHMARK="com.aidrive.vtsrtest54.BENCHMARK"; private const val TAG="VTSR_BENCH"; private const val WARMUP_RUNS=5; private const val MEASURED_RUNS=30; private const val CONF_THRESHOLD=.25f; private const val NMS_IOU=.45f; private const val MATCH_IOU=.5f }
}

private class DetectionView(context: android.content.Context) : View(context) {
    private var bitmap: Bitmap? = null; private var detections: List<Detection> = emptyList()
    private val boxPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.GREEN; style=Paint.Style.STROKE; strokeWidth=4f }
    private val textPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.WHITE; textSize=30f }
    fun setResult(image:Bitmap,found:List<Detection>){bitmap=image;detections=found;invalidate()}
    override fun onDraw(canvas:Canvas){super.onDraw(canvas);val image=bitmap?:return;val scale=minOf(width.toFloat()/image.width,height.toFloat()/image.height);val dx=(width-image.width*scale)/2;val dy=(height-image.height*scale)/2;canvas.drawBitmap(image,null,RectF(dx,dy,dx+image.width*scale,dy+image.height*scale),null);for(d in detections){val r=RectF(dx+d.x1*scale,dy+d.y1*scale,dx+d.x2*scale,dy+d.y2*scale);canvas.drawRect(r,boxPaint);val text=String.format(Locale.US,"%s %.2f",d.code,d.confidence);canvas.drawText(text,r.left,(r.top-8).coerceAtLeast(dy+28),textPaint)}}
}
