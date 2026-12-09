package com.aidrive.assist.ai

import android.graphics.RectF
import kotlin.math.hypot

/** Per-track changes measured only in image coordinates; they are not vehicle speed or distance. */
data class ImageMotion(
    val trackId: Int,
    val deltaCenterXpx: Float,
    val deltaCenterYpx: Float,
    val deltaWidthPx: Float,
    val deltaHeightPx: Float,
    val imageCenterPxPerSecond: Float,
    val boxScalePercentPerSecond: Float,
    val trail: List<Pair<Float, Float>>,
)

class MotionAnalyzer(
    private val historyDurationMs: Long = 1500,
    private val maxTrailPoints: Int = 12,
) {
    private data class Sample(val timeMs: Long, val bounds: RectF, val centerX: Float, val centerY: Float)
    private val history = HashMap<Int, ArrayDeque<Sample>>()
    private val lastSeen = HashMap<Int, Long>()

    @Synchronized
    fun update(detections: List<TrackedDetection>, timestampMs: Long, frameWidth: Int, frameHeight: Int): List<ImageMotion> {
        if (frameWidth <= 0 || frameHeight <= 0) return emptyList()
        val output = ArrayList<ImageMotion>(detections.size)
        for (tracked in detections) {
            val id = tracked.trackId ?: continue
            val bounds = tracked.detection.bounds
            val samples = history.getOrPut(id) { ArrayDeque() }
            val previous = samples.lastOrNull()
            val centerX = bounds.centerX()
            val centerY = bounds.centerY()
            samples.addLast(Sample(timestampMs, RectF(bounds), centerX, centerY))
            while (samples.size > maxTrailPoints || (samples.size > 1 && timestampMs - samples.first().timeMs > historyDurationMs)) {
                samples.removeFirst()
            }
            lastSeen[id] = timestampMs
            if (previous != null && timestampMs > previous.timeMs) {
                val dtSeconds = (timestampMs - previous.timeMs) / 1000f
                val dx = centerX - previous.centerX
                val dy = centerY - previous.centerY
                val oldSize = (previous.bounds.width() + previous.bounds.height()).coerceAtLeast(1f)
                val sizeDelta = ((bounds.width() + bounds.height()) - oldSize) / oldSize * 100f
                output += ImageMotion(
                    trackId = id,
                    deltaCenterXpx = dx,
                    deltaCenterYpx = dy,
                    deltaWidthPx = bounds.width() - previous.bounds.width(),
                    deltaHeightPx = bounds.height() - previous.bounds.height(),
                    imageCenterPxPerSecond = hypot(dx, dy) / dtSeconds,
                    boxScalePercentPerSecond = sizeDelta / dtSeconds,
                    trail = samples.map { it.centerX / frameWidth to it.centerY / frameHeight },
                )
            }
        }
        val expired = lastSeen.filterValues { timestampMs - it > historyDurationMs }.keys
        expired.forEach { history.remove(it); lastSeen.remove(it) }
        return output
    }

    @Synchronized
    fun reset() {
        history.clear()
        lastSeen.clear()
    }
}
