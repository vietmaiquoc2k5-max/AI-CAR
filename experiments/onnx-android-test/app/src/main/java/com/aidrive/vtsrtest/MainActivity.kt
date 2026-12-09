package com.aidrive.vtsrtest

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var imageView: DetectionView
    private var session: OrtSession? = null
    private lateinit var env: OrtEnvironment
    private lateinit var classCodes: List<String>
    private lateinit var labels: Map<String, String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        env = OrtEnvironment.getEnvironment()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 24, 20, 16) }
        root.addView(Button(this).apply { text = "Chọn ảnh và chạy VTSR ONNX"; setOnClickListener { pickImage() } })
        root.addView(Button(this).apply { text = "Chạy ảnh mẫu CC BY 4.0"; setOnClickListener { runSmokeTest() } })
        status = TextView(this).apply { text = "Đang nạp model thật…"; textSize = 16f; setPadding(0, 12, 0, 12) }
        root.addView(status)
        imageView = DetectionView(this)
        root.addView(imageView, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        executor.execute {
            try {
                val modelFile = File(cacheDir, "vtsr_int8.onnx")
                if (!modelFile.exists() || modelFile.length() != 3_367_466L) assets.open("vtsr_int8.onnx").use { input -> modelFile.outputStream().use(input::copyTo) }
                val mapping = assets.open("label-mapping.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
                val json = JSONObject(mapping)
                labels = json.keys().asSequence().associateWith { json.getString(it) }
                classCodes = assets.open("class-codes.json").bufferedReader().use { org.json.JSONArray(it.readText()).let { arr -> (0 until arr.length()).map(arr::getString) } }
                val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
                session = env.createSession(modelFile.absolutePath, options)
                runOnUiThread { status.text = "Model đã nạp • ${classCodes.size} class • CPU • chọn ảnh để kiểm tra" }
                android.util.Log.i("VTSR_TEST", "Model loaded bytes=${modelFile.length()} input=${session!!.inputInfo.keys} output=${session!!.outputInfo.keys}")
                if (intent?.action == ACTION_RUN_SMOKE) runSmokeTest()
            } catch (e: Exception) {
                android.util.Log.e("VTSR_TEST", "Model load failed", e)
                runOnUiThread { status.text = "Không nạp được model: ${e.javaClass.simpleName}: ${e.message}" }
            }
        }
    }

    private fun pickImage() { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }, 41) }

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 41 || resultCode != RESULT_OK || data?.data == null) return
        val uri = data.data!!
        status.text = "Đang chạy inference CPU…"
        executor.execute {
            try {
                val bitmap = contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) } ?: error("Không đọc được ảnh")
                processBitmap(bitmap, uri.toString())
            } catch (e: Exception) {
                android.util.Log.e("VTSR_TEST", "Inference failed", e)
                runOnUiThread { status.text = "Inference lỗi: ${e.javaClass.simpleName}: ${e.message}" }
            }
        }
    }

    private fun runSmokeTest() {
        status.text = "Đang chạy ảnh mẫu CC BY 4.0…"
        executor.execute {
            try {
                val bitmap = assets.open("roboflow_example1_thumb.jpg").use(BitmapFactory::decodeStream)
                processBitmap(bitmap, "bundled_cc_by_4_image")
            } catch (e: Exception) {
                android.util.Log.e("VTSR_TEST", "Smoke image inference failed", e)
                runOnUiThread { status.text = "Smoke test lỗi: ${e.javaClass.simpleName}: ${e.message}" }
            }
        }
    }

    private fun processBitmap(bitmap: Bitmap, source: String) {
        val start = System.nanoTime()
        val detections = infer(bitmap)
        val latency = (System.nanoTime() - start) / 1_000_000.0
        val log = detections.joinToString("\n") {
            String.format(Locale.US, "%s | %s | %.5f | %.2f | %.2f | %.2f | %.2f", it.code, it.label, it.confidence, it.x1, it.y1, it.x2, it.y2)
        }
        android.util.Log.i("VTSR_TEST", "Inference source=$source image=${bitmap.width}x${bitmap.height} latency_ms=${String.format(Locale.US, "%.2f", latency)} detections=${detections.size}\n$log")
        runOnUiThread {
            imageView.setResult(bitmap, detections)
            val found = detections.joinToString("\n") { String.format(Locale.US, "%s — %s  %.3f", it.code, it.label, it.confidence) }
            status.text = "${bitmap.width}×${bitmap.height} • ${String.format(Locale.US, "%.1f", latency)} ms (inference + decode) • ${detections.size} detection(s)\n" + found.ifEmpty { "Không có detection trên ngưỡng 0.25" }
        }
    }

    private fun infer(bitmap: Bitmap): List<Detection> {
        val resized = Bitmap.createScaledBitmap(bitmap, 640, 640, true)
        val pixels = IntArray(640 * 640); resized.getPixels(pixels, 0, 640, 0, 0, 640, 640)
        val input = FloatArray(3 * 640 * 640)
        for (i in pixels.indices) { val p = pixels[i]; input[i] = Color.red(p) / 255f; input[640 * 640 + i] = Color.green(p) / 255f; input[2 * 640 * 640 + i] = Color.blue(p) / 255f }
        val tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, 640, 640))
        tensor.use { t ->
            val output = session!!.run(Collections.singletonMap("images", t))
            output.use { result ->
                @Suppress("UNCHECKED_CAST")
                val raw = (result[0].value as Array<Array<FloatArray>>)[0]
                return YoloPostprocessor.decode(raw, classCodes, labels, bitmap.width, bitmap.height)
            }
        }
    }

    override fun onDestroy() { executor.shutdown(); session?.close(); if (::env.isInitialized) env.close(); super.onDestroy() }

    companion object { const val ACTION_RUN_SMOKE = "com.aidrive.vtsrtest.RUN_SMOKE" }
}

private class DetectionView(context: android.content.Context) : View(context) {
    private var bitmap: Bitmap? = null
    private var detections: List<Detection> = emptyList()
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GREEN; style = Paint.Style.STROKE; strokeWidth = 4f }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 32f; style = Paint.Style.FILL }
    fun setResult(image: Bitmap, found: List<Detection>) { bitmap = image; detections = found; invalidate() }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val image = bitmap ?: return
        val scale = minOf(width.toFloat() / image.width, height.toFloat() / image.height)
        val dx = (width - image.width * scale) / 2f; val dy = (height - image.height * scale) / 2f
        canvas.drawBitmap(image, null, RectF(dx, dy, dx + image.width * scale, dy + image.height * scale), null)
        for (d in detections) {
            val r = RectF(dx + d.x1 * scale, dy + d.y1 * scale, dx + d.x2 * scale, dy + d.y2 * scale)
            canvas.drawRect(r, boxPaint)
            val caption = String.format(Locale.US, "%s %.2f", d.code, d.confidence)
            canvas.drawRect(r.left, (r.top - 38f).coerceAtLeast(dy), r.left + textPaint.measureText(caption) + 12f, r.top, boxPaint)
            canvas.drawText(caption, r.left + 6f, (r.top - 8f).coerceAtLeast(dy + 28f), textPaint)
        }
    }
}
