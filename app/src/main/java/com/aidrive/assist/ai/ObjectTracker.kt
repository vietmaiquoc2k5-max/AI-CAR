package com.aidrive.assist.ai

import android.graphics.RectF
import kotlin.math.hypot
import kotlin.math.max

data class TrackedDetection(
    val detection: Detection,
    val trackId: Int?,
    val missedFramesBeforeMatch: Int = 0,
)

/** Class-aware global greedy IoU/center tracker with short retention and smoothed image boxes. */
class ObjectTracker(
    private val maxMissedFrames: Int = 8,
    private val maxMissedDurationMs: Long = 700,
    private val minIou: Float = 0.08f,
    private val maxCenterDistance: Float = 0.75f,
    private val smoothingAlpha: Float = 0.65f,
) {
    private data class Track(
        val id: Int,
        val classId: Int,
        var bounds: RectF,
        var previousCenterX: Float,
        var previousCenterY: Float,
        var centerX: Float,
        var centerY: Float,
        var previousTimestampMs: Long,
        var lastSeenTimestampMs: Long,
        var lastSeenFrame: Long,
    )

    private val tracks = ArrayList<Track>()
    private val matchedTracks = BooleanArray(MAX_TRACKS)
    private val matchedDetectionIds = IntArray(MAX_OBJECTS)
    private val matchedBounds = arrayOfNulls<RectF>(MAX_OBJECTS)
    private val missedFramesBeforeMatch = IntArray(MAX_OBJECTS)
    private var nextId = 1
    private var frameNumber = 0L
    private var currentTimestampMs = 0L
    private var suspectedIdSwitchCountValue = 0

    val activeTrackCount: Int
        @Synchronized get() = tracks.size

    val lostTrackCount: Int
        @Synchronized get() = tracks.count { frameNumber - it.lastSeenFrame > 0 }

    /** Proximity-based debugging hint only; it is not a ground-truth ID-switch metric. */
    val suspectedIdSwitchCount: Int
        @Synchronized get() = suspectedIdSwitchCountValue

    /** Supply source timestamps in milliseconds; camera timestamps use ImageProxy.sensor timestamp. */
    @Synchronized
    fun update(detections: List<Detection>, timestampMs: Long? = null): List<TrackedDetection> {
        require(detections.size <= MAX_OBJECTS) { "Tracker capacity exceeded: ${detections.size}" }
        val frameTimestampMs = timestampMs?.coerceAtLeast(0) ?: currentTimestampMs + DEFAULT_FRAME_INTERVAL_MS
        if (frameNumber > 0 && frameTimestampMs < currentTimestampMs) resetTracks()
        currentTimestampMs = frameTimestampMs
        frameNumber++
        tracks.removeAll {
            frameNumber - it.lastSeenFrame > maxMissedFrames || currentTimestampMs - it.lastSeenTimestampMs > maxMissedDurationMs
        }
        matchedTracks.fill(false)
        matchedDetectionIds.fill(0)
        matchedBounds.fill(null)
        missedFramesBeforeMatch.fill(0)

        // Greedy global best-pair matching; primitive work arrays avoid per-pair allocation/sorting.
        var assignments = 0
        while (assignments < minOf(tracks.size, detections.size)) {
            var bestTrack = -1
            var bestDetection = -1
            var bestScore = Float.NEGATIVE_INFINITY
            for (trackIndex in tracks.indices) {
                if (matchedTracks[trackIndex]) continue
                val track = tracks[trackIndex]
                for (detectionIndex in detections.indices) {
                    if (matchedDetectionIds[detectionIndex] != 0) continue
                    val detection = detections[detectionIndex]
                    if (detection.classId !in TRACKED_CLASSES || detection.classId != track.classId) continue
                    val score = associationScore(track, detection.bounds) ?: continue
                    if (score > bestScore) {
                        bestScore = score
                        bestTrack = trackIndex
                        bestDetection = detectionIndex
                    }
                }
            }
            if (bestTrack < 0) break
            val track = tracks[bestTrack]
            val detection = detections[bestDetection]
            missedFramesBeforeMatch[bestDetection] = (frameNumber - track.lastSeenFrame - 1).coerceAtLeast(0).toInt()
            val smoothed = smooth(track.bounds, detection.bounds)
            track.previousCenterX = track.centerX
            track.previousCenterY = track.centerY
            track.centerX = smoothed.centerX()
            track.centerY = smoothed.centerY()
            track.bounds = smoothed
            track.previousTimestampMs = track.lastSeenTimestampMs
            track.lastSeenTimestampMs = currentTimestampMs
            track.lastSeenFrame = frameNumber
            matchedTracks[bestTrack] = true
            matchedDetectionIds[bestDetection] = track.id
            matchedBounds[bestDetection] = track.bounds
            assignments++
        }

        detections.forEachIndexed { index, detection ->
            if (detection.classId !in TRACKED_CLASSES || matchedDetectionIds[index] != 0) return@forEachIndexed
            if (tracks.any { oldTrack ->
                    oldTrack.classId == detection.classId &&
                        (frameNumber - oldTrack.lastSeenFrame) in 1L..maxMissedFrames.toLong() &&
                        isNearOldTrack(oldTrack, detection.bounds)
                }
            ) suspectedIdSwitchCountValue++
            val id = nextId++
            val bounds = RectF(detection.bounds)
            tracks += Track(
                id = id,
                classId = detection.classId,
                bounds = bounds,
                previousCenterX = bounds.centerX(),
                previousCenterY = bounds.centerY(),
                centerX = bounds.centerX(),
                centerY = bounds.centerY(),
                previousTimestampMs = currentTimestampMs,
                lastSeenTimestampMs = currentTimestampMs,
                lastSeenFrame = frameNumber,
            )
            matchedDetectionIds[index] = id
            matchedBounds[index] = bounds
        }

        return detections.mapIndexed { index, detection ->
            val id = matchedDetectionIds[index]
            val box = matchedBounds[index] ?: detection.bounds
            TrackedDetection(detection.copy(bounds = RectF(box)), id.takeIf { it != 0 }, missedFramesBeforeMatch[index])
        }
    }

    @Synchronized
    fun reset() {
        resetTracks()
        nextId = 1
        suspectedIdSwitchCountValue = 0
    }

    private fun resetTracks() {
        tracks.clear()
        frameNumber = 0
    }

    private fun associationScore(track: Track, detection: RectF): Float? {
        val iou = intersectionOverUnion(track.bounds, detection)
        val elapsedMs = (currentTimestampMs - track.lastSeenTimestampMs).coerceAtLeast(1).toFloat()
        val referenceIntervalMs = (track.lastSeenTimestampMs - track.previousTimestampMs)
            .takeIf { it > 0 }?.toFloat() ?: DEFAULT_FRAME_INTERVAL_MS.toFloat()
        val elapsedFrames = (elapsedMs / referenceIntervalMs).coerceAtLeast(1f)
        val predictedX = track.centerX + (track.centerX - track.previousCenterX) * elapsedFrames
        val predictedY = track.centerY + (track.centerY - track.previousCenterY) * elapsedFrames
        val dx = detection.centerX() - predictedX
        val dy = detection.centerY() - predictedY
        val diagonal = hypot(track.bounds.width(), track.bounds.height()).coerceAtLeast(1f)
        val normalizedDistance = hypot(dx, dy) / diagonal
        if (iou < minIou && normalizedDistance > maxCenterDistance) return null
        return iou + 0.2f / (1f + normalizedDistance)
    }

    private fun isNearOldTrack(track: Track, detection: RectF): Boolean {
        val iou = intersectionOverUnion(track.bounds, detection)
        val distance = hypot(detection.centerX() - track.centerX, detection.centerY() - track.centerY)
        val diagonal = hypot(track.bounds.width(), track.bounds.height()).coerceAtLeast(1f)
        return iou > 0.01f || distance / diagonal <= POSSIBLE_SWITCH_DISTANCE
    }

    private fun smooth(previous: RectF, current: RectF): RectF {
        val alpha = smoothingAlpha
        val oldWeight = 1f - alpha
        return RectF(
            previous.left * oldWeight + current.left * alpha,
            previous.top * oldWeight + current.top * alpha,
            previous.right * oldWeight + current.right * alpha,
            previous.bottom * oldWeight + current.bottom * alpha,
        )
    }

    private fun intersectionOverUnion(first: RectF, second: RectF): Float {
        val left = max(first.left, second.left)
        val top = max(first.top, second.top)
        val right = minOf(first.right, second.right)
        val bottom = minOf(first.bottom, second.bottom)
        val intersection = max(0f, right - left) * max(0f, bottom - top)
        val union = first.width() * first.height() + second.width() * second.height() - intersection
        return if (union > 0f) intersection / union else 0f
    }

    private companion object {
        const val MAX_OBJECTS = 100
        const val MAX_TRACKS = 1024
        const val DEFAULT_FRAME_INTERVAL_MS = 100L
        const val POSSIBLE_SWITCH_DISTANCE = 1.5f
        val TRACKED_CLASSES = setOf(0, 1, 2, 3, 5, 7)
    }
}
