package com.aidrive.assist.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import androidx.camera.core.ImageProxy
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorType
import java.io.Closeable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class Detection(
    val bounds: RectF,
    val classId: Int,
    val label: String,
    val confidence: Float,
)

data class DetectionDiagnostics(
    val maxScoreAnyClass: Float,
    val maxScoreAnyClassId: Int,
    val maxTargetScore: Float,
    val maxTargetClassId: Int,
    val anchorsBeforeThreshold: Int,
    val topTargetAnchor: Int,
    val topTargetBoxValues: List<Float>,
    val targetCandidatesAboveThreshold: Int,
    val validBoxesBeforeNms: Int,
    val nonFiniteOrInvalidBoxes: Int,
    val outsideImageBoxes: Int,
    val boxesAfterNms: Int,
    val targetClassMaxScores: Map<Int, Float>,
)

data class DetectionFrame(
    val detections: List<Detection>,
    val preprocessingMs: Double,
    val inferenceMs: Double,
    val postprocessingMs: Double,
    val diagnostics: DetectionDiagnostics?,
)

private data class DecodeResult(val detections: List<Detection>, val diagnostics: DetectionDiagnostics?)

/** YOLO26n w8a32 COCO detection model. All methods are confined to the caller's one worker thread. */
class Yolo26nDetector private constructor(
    private val environment: Environment,
    private val model: CompiledModel,
    private val inputs: List<com.google.ai.edge.litert.TensorBuffer>,
    private val outputs: List<com.google.ai.edge.litert.TensorBuffer>,
    val accelerator: String,
) : Closeable {
    private val inputData = FloatArray(CHANNELS * INPUT_SIZE * INPUT_SIZE)

    init {
        require(inputs.size == 1 && outputs.size == 1) { "Expected one input and one output tensor" }
        val inputType = model.getInputTensorType(INPUT_TENSOR_NAME)
        val outputType = model.getOutputTensorType(OUTPUT_TENSOR_NAME)
        val inputShape = checkNotNull(inputType.layout) { "LiteRT did not report input tensor layout" }.dimensions
        val outputShape = checkNotNull(outputType.layout) { "LiteRT did not report output tensor layout" }.dimensions
        android.util.Log.i(
            "YOLO_TENSOR",
            "input=$INPUT_TENSOR_NAME type=${inputType.elementType} shape=$inputShape layout=${inputType.layout} " +
                "output=$OUTPUT_TENSOR_NAME type=${outputType.elementType} shape=$outputShape layout=${outputType.layout}",
        )
        require(inputType.elementType == TensorType.ElementType.FLOAT) { "Input must be FLOAT, got ${inputType.elementType}" }
        require(outputType.elementType == TensorType.ElementType.FLOAT) { "Output must be FLOAT, got ${outputType.elementType}" }
        require(inputShape == INPUT_SHAPE) { "Expected input $INPUT_SHAPE, got $inputShape" }
        require(outputShape == OUTPUT_SHAPE) { "Expected output $OUTPUT_SHAPE, got $outputShape" }
        val warmup = FloatArray(inputData.size)
        inputs[0].writeFloat(warmup)
        model.run(inputs, outputs)
        val warmupOutput = outputs[0].readFloat()
        require(warmupOutput.size == FEATURES * ANCHORS) {
            "Expected YOLO26 output [1,84,8400], got ${warmupOutput.size} values"
        }
    }

    fun detect(
        image: ImageProxy,
        confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD,
        collectDiagnostics: Boolean = false,
    ): DetectionFrame {
        val started = System.nanoTime()
        preprocess(image)
        val preprocessingMs = (System.nanoTime() - started) / 1_000_000.0
        return inferAndDecode(image.width, image.height, image.imageInfo.rotationDegrees, confidenceThreshold, preprocessingMs, collectDiagnostics)
    }

    /** Debug-only still-image path used for reproducible backend/preprocessing checks. */
    fun detect(
        bitmap: Bitmap,
        confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD,
        rotationDegrees: Int = 0,
        collectDiagnostics: Boolean = true,
    ): DetectionFrame {
        require(rotationDegrees in listOf(0, 90, 180, 270)) { "Unsupported bitmap rotation: $rotationDegrees" }
        val started = System.nanoTime()
        preprocess(bitmap, rotationDegrees)
        val preprocessingMs = (System.nanoTime() - started) / 1_000_000.0
        return inferAndDecode(bitmap.width, bitmap.height, rotationDegrees, confidenceThreshold, preprocessingMs, collectDiagnostics)
    }

    private fun inferAndDecode(
        width: Int,
        height: Int,
        rotation: Int,
        threshold: Float,
        preprocessingMs: Double,
        collectDiagnostics: Boolean,
    ): DetectionFrame {
        val inputCopyStarted = System.nanoTime()
        inputs[0].writeFloat(inputData)
        val completePreprocessingMs = preprocessingMs + (System.nanoTime() - inputCopyStarted) / 1_000_000.0
        val started = System.nanoTime()
        model.run(inputs, outputs)
        val raw = outputs[0].readFloat()
        val inferenceMs = (System.nanoTime() - started) / 1_000_000.0
        val postprocessStarted = System.nanoTime()
        val decoded = decode(raw, width, height, rotation, threshold, collectDiagnostics)
        val postprocessingMs = (System.nanoTime() - postprocessStarted) / 1_000_000.0
        return DetectionFrame(decoded.detections, completePreprocessingMs, inferenceMs, postprocessingMs, decoded.diagnostics)
    }

    private fun preprocess(image: ImageProxy) {
        val rawWidth = image.width
        val rawHeight = image.height
        val rotation = image.imageInfo.rotationDegrees
        require(rotation in listOf(0, 90, 180, 270)) { "Unsupported image rotation: $rotation" }
        val uprightWidth = if (rotation == 90 || rotation == 270) rawHeight else rawWidth
        val uprightHeight = if (rotation == 90 || rotation == 270) rawWidth else rawHeight
        val gain = min(INPUT_SIZE.toFloat() / uprightWidth, INPUT_SIZE.toFloat() / uprightHeight)
        val resizedWidth = (uprightWidth * gain).roundToInt()
        val resizedHeight = (uprightHeight * gain).roundToInt()
        val padX = (INPUT_SIZE - resizedWidth) / 2
        val padY = (INPUT_SIZE - resizedHeight) / 2
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        val planeSize = INPUT_SIZE * INPUT_SIZE
        inputData.fill(0f)

        for (outY in 0 until resizedHeight) {
            val uprightY = min(uprightHeight - 1, (outY / gain).toInt())
            for (outX in 0 until resizedWidth) {
                val uprightX = min(uprightWidth - 1, (outX / gain).toInt())
                var rawX: Int
                var rawY: Int
                when (rotation) {
                    90 -> { rawX = uprightY; rawY = rawHeight - 1 - uprightX }
                    180 -> { rawX = rawWidth - 1 - uprightX; rawY = rawHeight - 1 - uprightY }
                    270 -> { rawX = rawWidth - 1 - uprightY; rawY = uprightX }
                    else -> { rawX = uprightX; rawY = uprightY }
                }
                val yIndex = rawY * yPlane.rowStride + rawX * yPlane.pixelStride
                val uvX = rawX / 2
                val uvY = rawY / 2
                val uIndex = uvY * uPlane.rowStride + uvX * uPlane.pixelStride
                val vIndex = uvY * vPlane.rowStride + uvX * vPlane.pixelStride
                val y = (yBuffer.get(yIndex).toInt() and 0xff) - 16
                val u = (uBuffer.get(uIndex).toInt() and 0xff) - 128
                val v = (vBuffer.get(vIndex).toInt() and 0xff) - 128
                val rgbR = clampByte((1192 * y + 1634 * v) shr 10)
                val rgbG = clampByte((1192 * y - 833 * v - 400 * u) shr 10)
                val rgbB = clampByte((1192 * y + 2066 * u) shr 10)
                val index = (outY + padY) * INPUT_SIZE + outX + padX
                inputData[index] = rgbR / 255f
                inputData[planeSize + index] = rgbG / 255f
                inputData[2 * planeSize + index] = rgbB / 255f
            }
        }
        // The exported model expects NCHW RGB float32 normalized to [0, 1].
    }

    private fun preprocess(bitmap: Bitmap, rotation: Int) {
        val oriented = if (rotation == 0) bitmap else Bitmap.createBitmap(
            bitmap,
            0,
            0,
            bitmap.width,
            bitmap.height,
            android.graphics.Matrix().apply { postRotate(rotation.toFloat()) },
            true,
        )
        val sourceWidth = oriented.width
        val sourceHeight = oriented.height
        val gain = min(INPUT_SIZE.toFloat() / sourceWidth, INPUT_SIZE.toFloat() / sourceHeight)
        val resizedWidth = (sourceWidth * gain).roundToInt()
        val resizedHeight = (sourceHeight * gain).roundToInt()
        val padX = (INPUT_SIZE - resizedWidth) / 2
        val padY = (INPUT_SIZE - resizedHeight) / 2
        val scaled = Bitmap.createBitmap(INPUT_SIZE, INPUT_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(scaled)
        canvas.drawColor(android.graphics.Color.BLACK)
        val destination = RectF(padX.toFloat(), padY.toFloat(), (padX + resizedWidth).toFloat(), (padY + resizedHeight).toFloat())
        canvas.drawBitmap(oriented, null, destination, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        if (oriented !== bitmap) oriented.recycle()
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        scaled.recycle()
        val planeSize = INPUT_SIZE * INPUT_SIZE
        for (index in pixels.indices) {
            val color = pixels[index]
            inputData[index] = android.graphics.Color.red(color) / 255f
            inputData[planeSize + index] = android.graphics.Color.green(color) / 255f
            inputData[2 * planeSize + index] = android.graphics.Color.blue(color) / 255f
        }
    }

    private fun decode(
        raw: FloatArray,
        rawWidth: Int,
        rawHeight: Int,
        rotation: Int,
        threshold: Float,
        collectDiagnostics: Boolean,
    ): DecodeResult {
        require(raw.size == FEATURES * ANCHORS) { "Unexpected output value count ${raw.size}" }
        val uprightWidth = if (rotation == 90 || rotation == 270) rawHeight else rawWidth
        val uprightHeight = if (rotation == 90 || rotation == 270) rawWidth else rawHeight
        val gain = min(INPUT_SIZE.toFloat() / uprightWidth, INPUT_SIZE.toFloat() / uprightHeight)
        val resizedWidth = (uprightWidth * gain).roundToInt()
        val resizedHeight = (uprightHeight * gain).roundToInt()
        val padX = (INPUT_SIZE - resizedWidth) / 2f
        val padY = (INPUT_SIZE - resizedHeight) / 2f
        val candidates = ArrayList<Detection>()
        var maxAnyScore = Float.NaN
        var maxAnyClassId = -1
        var maxTargetScore = Float.NEGATIVE_INFINITY
        var maxTargetClassId = -1
        var maxTargetAnchor = -1
        var targetCandidatesAboveThreshold = 0
        var invalidBoxes = 0
        var outsideBoxes = 0
        val targetClassMaxScores = if (collectDiagnostics) LABELS.keys.associateWith { Float.NEGATIVE_INFINITY }.toMutableMap() else null

        for (anchor in 0 until ANCHORS) {
            if (collectDiagnostics) {
                var bestAnyScore = Float.NEGATIVE_INFINITY
                var bestAnyClass = -1
                for (classId in 0 until CLASS_COUNT) {
                    val score = raw[(4 + classId) * ANCHORS + anchor]
                    if (score.isFinite() && score > bestAnyScore) {
                        bestAnyScore = score
                        bestAnyClass = classId
                    }
                }
                if (bestAnyScore > maxAnyScore || maxAnyScore.isNaN()) {
                    maxAnyScore = bestAnyScore
                    maxAnyClassId = bestAnyClass
                }
            }
            var bestClass = -1
            var bestScore = Float.NEGATIVE_INFINITY
            for (classId in LABELS.keys) {
                val score = raw[(4 + classId) * ANCHORS + anchor]
                if (collectDiagnostics && score.isFinite() && score > (targetClassMaxScores?.get(classId) ?: Float.NEGATIVE_INFINITY)) {
                    targetClassMaxScores?.set(classId, score)
                }
                if (score.isFinite() && score > bestScore) {
                    bestScore = score
                    bestClass = classId
                }
            }
            if (bestScore > maxTargetScore) {
                maxTargetScore = bestScore
                maxTargetClassId = bestClass
                maxTargetAnchor = anchor
            }
            if (bestClass < 0 || bestScore < threshold) continue
            targetCandidatesAboveThreshold++
            // LiteRT inspection on SM-S721B shows model outputs in [0,1] normalized XYWH,
            // unlike the pixel-coordinate tensor contract used by some YOLO exports.
            val centerX = raw[anchor] * INPUT_SIZE
            val centerY = raw[ANCHORS + anchor] * INPUT_SIZE
            val width = raw[2 * ANCHORS + anchor] * INPUT_SIZE
            val height = raw[3 * ANCHORS + anchor] * INPUT_SIZE
            if (!centerX.isFinite() || !centerY.isFinite() || !width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) {
                invalidBoxes++
                continue
            }
            val unboundedLeft = (centerX - width / 2f - padX) / gain
            val unboundedTop = (centerY - height / 2f - padY) / gain
            val unboundedRight = (centerX + width / 2f - padX) / gain
            val unboundedBottom = (centerY + height / 2f - padY) / gain
            if (unboundedRight <= 0f || unboundedBottom <= 0f || unboundedLeft >= uprightWidth || unboundedTop >= uprightHeight) {
                outsideBoxes++
                continue
            }
            val left = unboundedLeft.coerceIn(0f, uprightWidth.toFloat())
            val top = unboundedTop.coerceIn(0f, uprightHeight.toFloat())
            val right = unboundedRight.coerceIn(0f, uprightWidth.toFloat())
            val bottom = unboundedBottom.coerceIn(0f, uprightHeight.toFloat())
            if (right <= left || bottom <= top) {
                invalidBoxes++
                continue
            }
            val rawBox = when (rotation) {
                90 -> RectF(top, rawHeight - right, bottom, rawHeight - left)
                180 -> RectF(rawWidth - right, rawHeight - bottom, rawWidth - left, rawHeight - top)
                270 -> RectF(rawWidth - bottom, left, rawWidth - top, right)
                else -> RectF(left, top, right, bottom)
            }
            candidates += Detection(rawBox, bestClass, LABELS.getValue(bestClass), bestScore)
        }

        // YOLO26 export has NMS disabled; apply class-aware greedy NMS here.
        val kept = ArrayList<Detection>()
        for (candidate in candidates.sortedByDescending { it.confidence }) {
            if (kept.none { it.classId == candidate.classId && iou(it.bounds, candidate.bounds) > IOU_THRESHOLD }) {
                kept += candidate
                if (kept.size == MAX_DETECTIONS) break
            }
        }
        val diagnostics = if (collectDiagnostics) DetectionDiagnostics(
            maxScoreAnyClass = maxAnyScore,
            maxScoreAnyClassId = maxAnyClassId,
            maxTargetScore = maxTargetScore,
            maxTargetClassId = maxTargetClassId,
            anchorsBeforeThreshold = ANCHORS,
            topTargetAnchor = maxTargetAnchor,
            topTargetBoxValues = if (maxTargetAnchor >= 0) listOf(
                raw[maxTargetAnchor], raw[ANCHORS + maxTargetAnchor],
                raw[2 * ANCHORS + maxTargetAnchor], raw[3 * ANCHORS + maxTargetAnchor],
            ) else emptyList(),
            targetCandidatesAboveThreshold = targetCandidatesAboveThreshold,
            validBoxesBeforeNms = candidates.size,
            nonFiniteOrInvalidBoxes = invalidBoxes,
            outsideImageBoxes = outsideBoxes,
            boxesAfterNms = kept.size,
            targetClassMaxScores = targetClassMaxScores.orEmpty(),
        ) else null
        return DecodeResult(
            detections = kept,
            diagnostics = diagnostics,
        )
    }

    private fun iou(a: RectF, b: RectF): Float {
        val intersectionWidth = max(0f, min(a.right, b.right) - max(a.left, b.left))
        val intersectionHeight = max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))
        val intersection = intersectionWidth * intersectionHeight
        val union = a.width() * a.height() + b.width() * b.height() - intersection
        return if (union > 0f) intersection / union else 0f
    }

    private fun clampByte(value: Int) = value.coerceIn(0, 255)

    override fun close() {
        outputs.forEach { it.close() }
        inputs.forEach { it.close() }
        model.close()
        environment.close()
    }

    companion object {
        const val MODEL_ASSET = "yolo26n_w8a32.tflite"
        const val INPUT_SIZE = 640
        const val DEFAULT_CONFIDENCE_THRESHOLD = 0.35f
        private const val CHANNELS = 3
        private const val FEATURES = 84
        private const val CLASS_COUNT = 80
        private const val ANCHORS = 8400
        private const val IOU_THRESHOLD = 0.45f
        private const val MAX_DETECTIONS = 100
        private const val INPUT_TENSOR_NAME = "args_0"
        private const val OUTPUT_TENSOR_NAME = "output_0"
        private val INPUT_SHAPE = listOf(1, CHANNELS, INPUT_SIZE, INPUT_SIZE)
        private val OUTPUT_SHAPE = listOf(1, FEATURES, ANCHORS)
        val LABELS: Map<Int, String> = linkedMapOf(
            0 to "Person", 1 to "Bicycle", 2 to "Car", 3 to "Motorcycle", 5 to "Bus", 7 to "Truck",
            9 to "Traffic Light", 11 to "Stop Sign",
        )

        fun create(context: Context): Yolo26nDetector {
            val environment = Environment.create(context.applicationContext)
            try {
                try {
                    return createWithAccelerator(context, environment, Accelerator.GPU, "GPU")
                } catch (gpuError: Exception) {
                    android.util.Log.w("YOLO", "GPU initialization or warmup failed; falling back to CPU", gpuError)
                    return try {
                        createWithAccelerator(context, environment, Accelerator.CPU, "CPU")
                    } catch (cpuError: Exception) {
                        cpuError.addSuppressed(gpuError)
                        throw cpuError
                    }
                }
            } catch (error: Exception) {
                runCatching { environment.close() }
                throw error
            }
        }

        /** Explicit backend selection for debug comparisons; this never silently switches accelerators. */
        fun createForDebug(context: Context, backendName: String): Yolo26nDetector {
            val backend = when (backendName.uppercase()) {
                "GPU" -> Accelerator.GPU
                "CPU" -> Accelerator.CPU
                else -> error("Unsupported debug backend: $backendName")
            }
            val environment = Environment.create(context.applicationContext)
            return try {
                createWithAccelerator(context, environment, backend, backendName.uppercase())
            } catch (error: Exception) {
                runCatching { environment.close() }
                throw error
            }
        }

        private fun createWithAccelerator(
            context: Context,
            environment: Environment,
            accelerator: Accelerator,
            acceleratorName: String,
        ): Yolo26nDetector {
            var model: CompiledModel? = null
            var inputs: List<com.google.ai.edge.litert.TensorBuffer> = emptyList()
            var outputs: List<com.google.ai.edge.litert.TensorBuffer> = emptyList()
            try {
                val compiled = CompiledModel.create(
                    context.assets,
                    MODEL_ASSET,
                    CompiledModel.Options(accelerator),
                    environment,
                )
                model = compiled
                inputs = compiled.createInputBuffers()
                outputs = compiled.createOutputBuffers()
                return Yolo26nDetector(environment, compiled, inputs, outputs, acceleratorName)
            } catch (error: Exception) {
                outputs.forEach { runCatching { it.close() } }
                inputs.forEach { runCatching { it.close() } }
                runCatching { model?.close() }
                throw error
            }
        }
    }
}
