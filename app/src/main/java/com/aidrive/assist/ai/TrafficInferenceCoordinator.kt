package com.aidrive.assist.ai

import android.util.Log
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

data class TrafficFrameResult(
    val detections: List<TrafficDetection>,
    val signInferenceMs: Double,
    val lightInferenceMs: Double,
    val totalInferenceMs: Double,
)

/** Runs both models serially on the caller's existing single inference worker. */
class TrafficInferenceCoordinator(
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
) : Closeable {
    private var signDetector: TrafficSignDetector? = null
    private var lightDetector: TrafficLightDetector? = null
    private var lastInferenceAtMs = Long.MIN_VALUE
    private val inFlight = AtomicBoolean(false)

    init { require(intervalMs > 0) }

    val isReady: Boolean
        get() = signDetector?.status?.state == TrafficModelState.LOADED &&
            lightDetector?.status?.state == TrafficModelState.LOADED

    fun install(sign: TrafficSignDetector?, light: TrafficLightDetector?) {
        close()
        signDetector = sign
        lightDetector = light
        lastInferenceAtMs = Long.MIN_VALUE
        Log.i(TAG, "Traffic modules installed sign=${sign?.status?.state} light=${light?.status?.state}")
    }

    /** Call on the shared cameraExecutor only; image inputs are consumed before this returns. */
    fun analyzeIfDue(frame: TrafficFrameInput, nowMs: Long): TrafficFrameResult? {
        val sign = signDetector ?: return null
        val light = lightDetector ?: return null
        if (!isReady || !inFlight.compareAndSet(false, true)) return null
        if (lastInferenceAtMs != Long.MIN_VALUE && nowMs - lastInferenceAtMs < intervalMs) {
            inFlight.set(false)
            return null
        }
        lastInferenceAtMs = nowMs
        try {
            val started = System.nanoTime()
            val signResult = sign.detect(frame)
            val lightResult = light.detect(frame)
            val totalMs = (System.nanoTime() - started) / 1_000_000.0
            return TrafficFrameResult(
                detections = sanitize(signResult.detections + lightResult.detections, frame),
                signInferenceMs = signResult.inferenceMs,
                lightInferenceMs = lightResult.inferenceMs,
                totalInferenceMs = totalMs,
            )
        } catch (error: Exception) {
            Log.e(TAG, "Traffic inference failed", error)
            return null
        } finally {
            inFlight.set(false)
        }
    }

    override fun close() {
        runCatching { signDetector?.close() }
        runCatching { lightDetector?.close() }
        signDetector = null
        lightDetector = null
        inFlight.set(false)
    }

    private fun sanitize(detections: List<TrafficDetection>, frame: TrafficFrameInput): List<TrafficDetection> =
        detections.mapNotNull { detection ->
            if (!detection.confidence.isFinite() || detection.confidence !in 0f..1f) return@mapNotNull null
            val bounds = detection.bounds
            if (!bounds.left.isFinite() || !bounds.top.isFinite() || !bounds.right.isFinite() || !bounds.bottom.isFinite()) return@mapNotNull null
            val clamped = android.graphics.RectF(bounds).apply {
                left = left.coerceIn(0f, frame.width.toFloat())
                right = right.coerceIn(0f, frame.width.toFloat())
                top = top.coerceIn(0f, frame.height.toFloat())
                bottom = bottom.coerceIn(0f, frame.height.toFloat())
            }
            if (clamped.width() <= 0f || clamped.height() <= 0f) null else detection.copy(bounds = clamped)
        }

    companion object {
        const val DEFAULT_INTERVAL_MS = 500L
        private const val TAG = "TrafficAI"
    }
}
