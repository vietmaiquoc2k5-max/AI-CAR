package com.aidrive.distancelab

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.activity.ComponentActivity
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import java.io.Closeable
import kotlin.math.*

// Reused from experiments/depth at e4ec6dca; preserves GPU/CPU fallback and cubic preprocessing.
internal data class DepthResult(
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

internal class MetricDepthRunner private constructor(
    private val environment: Environment,
    private val model: CompiledModel,
    private val input: List<com.google.ai.edge.litert.TensorBuffer>,
    private val output: List<com.google.ai.edge.litert.TensorBuffer>,
    val backend: String,
) : Closeable {
    private var reusablePixels=IntArray(0)
    private val reusableInput=FloatArray(3*518*518)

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
        val left = ((width - side) / 2).toFloat()
        val top = ((height - side) / 2).toFloat()
        if(reusablePixels.size!=width*height) reusablePixels=IntArray(width*height)
        val pixels=reusablePixels
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val values = reusableInput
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
        private const val MODEL_ASSET = "depth.tflite"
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
