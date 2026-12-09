package com.aidrive.assist.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.Collections

data class VtsrImageDetection(
    val classId: Int,
    val classCode: String,
    val label: String,
    val confidence: Float,
    val bounds: RectF,
)

data class VtsrImageInferenceResult(
    val detections: List<VtsrImageDetection>,
    val elapsedMs: Double,
)

/**
 * Image-only adapter for the experimental VTSR model. It runs on the app's shared
 * inference executor and is deliberately kept out of the live camera/video pipeline.
 */
class VtsrImageSignRecognizer(context: Context) : AutoCloseable {
    private val appContext = context.applicationContext
    private var environment: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var classCodes: List<String> = emptyList()
    private var labels: Map<String, String> = emptyMap()

    val isLoaded: Boolean get() = session != null

    fun load(): String {
        if (session != null) return "VTSR đã tải · CPU · ${classCodes.size} lớp"

        val modelFile = File(appContext.cacheDir, MODEL_ASSET)
        if (!modelFile.exists() || sha256(modelFile) != MODEL_SHA256) {
            val tempFile = File(appContext.cacheDir, "$MODEL_ASSET.tmp")
            appContext.assets.open(MODEL_ASSET).use { input -> tempFile.outputStream().use(input::copyTo) }
            check(sha256(tempFile) == MODEL_SHA256) { "SHA-256 model VTSR không khớp" }
            if (modelFile.exists()) check(modelFile.delete()) { "Không thể thay model VTSR trong cache" }
            check(tempFile.renameTo(modelFile)) { "Không thể lưu model VTSR vào cache" }
        }

        val parsedCodes = appContext.assets.open(CLASS_CODES_ASSET).bufferedReader(Charsets.UTF_8).use {
            val json = JSONArray(it.readText())
            (0 until json.length()).map(json::getString)
        }
        val labelsJson = appContext.assets.open(LABELS_ASSET).bufferedReader(Charsets.UTF_8).use {
            JSONObject(it.readText())
        }
        check(parsedCodes.size == EXPECTED_CLASS_COUNT) { "Danh sách lớp VTSR không đúng ${EXPECTED_CLASS_COUNT} lớp" }
        val parsedLabels = parsedCodes.associateWith { labelsJson.optString(it) }
        check(parsedLabels.values.none(String::isBlank)) { "Thiếu tên tiếng Việt trong mapping VTSR" }

        val ortEnvironment = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions()
        try {
            options.setIntraOpNumThreads(INTRA_OP_THREADS)
            val ortSession = ortEnvironment.createSession(modelFile.absolutePath, options)
            check(INPUT_NAME in ortSession.inputInfo) { "Model VTSR thiếu tensor đầu vào $INPUT_NAME" }
            check(OUTPUT_NAME in ortSession.outputInfo) { "Model VTSR thiếu tensor đầu ra $OUTPUT_NAME" }
            val outputShape = (ortSession.outputInfo[OUTPUT_NAME]?.info as? ai.onnxruntime.TensorInfo)?.shape
            check(outputShape?.contentEquals(EXPECTED_OUTPUT_SHAPE) == true) {
                "Shape output VTSR không được hỗ trợ: ${outputShape?.contentToString()}"
            }
            environment = ortEnvironment
            session = ortSession
            classCodes = parsedCodes
            labels = parsedLabels
        } catch (error: Exception) {
            ortEnvironment.close()
            throw error
        } finally {
            options.close()
        }
        return "VTSR đã tải · CPU · ${classCodes.size} lớp"
    }

    fun recognize(bitmap: Bitmap): VtsrImageInferenceResult {
        val activeSession = checkNotNull(session) { "Model VTSR chưa được tải" }
        require(bitmap.width > 0 && bitmap.height > 0) { "Ảnh không hợp lệ" }
        val startedAt = System.nanoTime()
        val resized = if (bitmap.width == INPUT_SIZE && bitmap.height == INPUT_SIZE) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
        }
        try {
            val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
            resized.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
            val input = FloatArray(3 * INPUT_SIZE * INPUT_SIZE)
            val planeSize = INPUT_SIZE * INPUT_SIZE
            for (index in pixels.indices) {
                val pixel = pixels[index]
                input[index] = Color.red(pixel) / 255f
                input[planeSize + index] = Color.green(pixel) / 255f
                input[2 * planeSize + index] = Color.blue(pixel) / 255f
            }

            val tensor = OnnxTensor.createTensor(
                checkNotNull(environment),
                FloatBuffer.wrap(input),
                longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong()),
            )
            val detections = tensor.use { inputTensor ->
                activeSession.run(Collections.singletonMap(INPUT_NAME, inputTensor)).use { output ->
                    @Suppress("UNCHECKED_CAST")
                    val channelMajor = (output[0].value as Array<Array<FloatArray>>)[0]
                    decode(channelMajor, bitmap.width, bitmap.height)
                }
            }
            return VtsrImageInferenceResult(detections, (System.nanoTime() - startedAt) / 1_000_000.0)
        } finally {
            if (resized !== bitmap) resized.recycle()
        }
    }

    private fun decode(channelMajor: Array<FloatArray>, sourceWidth: Int, sourceHeight: Int): List<VtsrImageDetection> {
        require(channelMajor.size == classCodes.size + 4) {
            "Output VTSR có ${channelMajor.size} kênh, cần ${classCodes.size + 4}"
        }
        val predictions = channelMajor[0].size
        require(channelMajor.all { it.size == predictions }) { "Các kênh output VTSR không đồng nhất" }

        val candidates = ArrayList<VtsrImageDetection>()
        for (index in 0 until predictions) {
            var bestClass = -1
            var bestScore = CONFIDENCE_THRESHOLD
            for (classId in classCodes.indices) {
                val score = channelMajor[classId + 4][index]
                if (score > bestScore) {
                    bestScore = score
                    bestClass = classId
                }
            }
            if (bestClass < 0) continue

            val centerX = channelMajor[0][index]
            val centerY = channelMajor[1][index]
            val boxWidth = channelMajor[2][index]
            val boxHeight = channelMajor[3][index]
            val code = classCodes[bestClass]
            candidates += VtsrImageDetection(
                classId = bestClass,
                classCode = code,
                label = labels.getValue(code),
                confidence = bestScore,
                bounds = RectF(
                    ((centerX - boxWidth / 2f) * sourceWidth / INPUT_SIZE).coerceIn(0f, sourceWidth.toFloat()),
                    ((centerY - boxHeight / 2f) * sourceHeight / INPUT_SIZE).coerceIn(0f, sourceHeight.toFloat()),
                    ((centerX + boxWidth / 2f) * sourceWidth / INPUT_SIZE).coerceIn(0f, sourceWidth.toFloat()),
                    ((centerY + boxHeight / 2f) * sourceHeight / INPUT_SIZE).coerceIn(0f, sourceHeight.toFloat()),
                ),
            )
        }

        return candidates.groupBy(VtsrImageDetection::classId).values.flatMap { group ->
            val kept = mutableListOf<VtsrImageDetection>()
            for (detection in group.sortedByDescending(VtsrImageDetection::confidence)) {
                if (kept.none { intersectionOverUnion(it.bounds, detection.bounds) > IOU_THRESHOLD }) {
                    kept += detection
                }
            }
            kept
        }.sortedByDescending(VtsrImageDetection::confidence)
    }

    private fun intersectionOverUnion(first: RectF, second: RectF): Float {
        val intersection = (minOf(first.right, second.right) - maxOf(first.left, second.left)).coerceAtLeast(0f) *
            (minOf(first.bottom, second.bottom) - maxOf(first.top, second.top)).coerceAtLeast(0f)
        val firstArea = first.width().coerceAtLeast(0f) * first.height().coerceAtLeast(0f)
        val secondArea = second.width().coerceAtLeast(0f) * second.height().coerceAtLeast(0f)
        return intersection / (firstArea + secondArea - intersection).coerceAtLeast(1e-9f)
    }

    override fun close() {
        session?.close()
        session = null
        environment?.close()
        environment = null
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MODEL_ASSET = "vtsr_int8.onnx"
        private const val CLASS_CODES_ASSET = "vtsr_class_codes.json"
        private const val LABELS_ASSET = "vtsr_label_mapping.json"
        private const val MODEL_SHA256 = "08586b55e8761ba257035a4c1fcd12aeec5ae5206eb737f4fe16029e64c01854"
        private const val INPUT_NAME = "images"
        private const val OUTPUT_NAME = "output0"
        private const val INPUT_SIZE = 640
        private const val EXPECTED_CLASS_COUNT = 56
        private const val INTRA_OP_THREADS = 4
        private const val CONFIDENCE_THRESHOLD = 0.25f
        private const val IOU_THRESHOLD = 0.45f
        private val EXPECTED_OUTPUT_SHAPE = longArrayOf(1, 60, 8400)
    }
}
