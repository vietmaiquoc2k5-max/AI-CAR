package com.aidrive.assist.ai

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.PointF
import androidx.camera.core.ImageProxy
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class LaneRoiProfile(val title: String, val topY: Float, val topLeft: Float, val topRight: Float, val bottomY: Float, val bottomLeft: Float, val bottomRight: Float) {
    // Keep the analysis region in the road image. The bottom edge deliberately stops
    // above the lower frame where a hood/dashboard commonly enters video recordings.
    ROAD("ROAD", 0.54f, 0.34f, 0.66f, 0.86f, 0.18f, 0.82f),
    LOW("LOW", 0.64f, 0.40f, 0.60f, 0.90f, 0.22f, 0.78f),
    WIDE("WIDE", 0.46f, 0.27f, 0.73f, 0.84f, 0.12f, 0.88f),
}

enum class LaneStatus(val label: String) {
    DETECTED("LANE DETECTED"),
    PARTIAL("PARTIAL"),
    UNKNOWN("UNKNOWN"),
    DISABLED("DISABLED"),
    ERROR("ERROR"),
}

data class LaneLineSegment(val start: PointF, val end: PointF)

data class LaneFrame(
    /** Candidate marking polylines in upright, normalized image coordinates. */
    val leftCandidate: List<PointF>?,
    val rightCandidate: List<PointF>?,
    val statusCode: LaneStatus,
    val reason: String,
    val visualSupport: Float,
    val leftCandidateCount: Int,
    val rightCandidateCount: Int,
    val processingMs: Double,
    val roi: List<PointF>,
    val houghSegments: List<LaneLineSegment>,
    /** Sparse upright normalized Canny points, populated only in debug mode. */
    val cannyPoints: List<PointF>,
) {
    val status: String get() = if (statusCode == LaneStatus.UNKNOWN) "UNKNOWN · $reason" else statusCode.label
    val reliablePair: Boolean get() = statusCode == LaneStatus.DETECTED

    companion object {
        fun disabled() = LaneFrame(null, null, LaneStatus.DISABLED, "", 0f, 0, 0, 0.0, emptyList(), emptyList(), emptyList())
        fun error(reason: String, processingMs: Double = 0.0) =
            LaneFrame(null, null, LaneStatus.ERROR, reason, 0f, 0, 0, processingMs, emptyList(), emptyList(), emptyList())
    }
}

/** On-device grayscale -> 3x3 Gaussian -> Canny hysteresis -> ROI Hough segment candidates. */
class LightweightLaneDetector {
    @Volatile
    var roiProfile: LaneRoiProfile = LaneRoiProfile.ROAD

    private val maxPixels = MAX_DIMENSION * MAX_DIMENSION
    private val gray = ByteArray(maxPixels)
    private val blurred = ByteArray(maxPixels)
    private val magnitude = ShortArray(maxPixels)
    private val suppressed = ShortArray(maxPixels)
    private val edgeState = ByteArray(maxPixels)
    private val hysteresisStack = IntArray(maxPixels)
    private val roiEdgeIndices = IntArray(maxPixels)
    private val houghVotes = IntArray(THETA_BINS * (2 * MAX_HOUGH_DIAGONAL + 1))
    private var sampleWidth = 0
    private var sampleHeight = 0
    private var rowPixels = IntArray(0)

    @Synchronized
    fun detect(bitmap: Bitmap, debug: Boolean = false): LaneFrame {
        val started = System.nanoTime()
        if (bitmap.isRecycled || bitmap.width < 32 || bitmap.height < 32) return LaneFrame.error("FRAME TOO SMALL")
        prepareDimensions(bitmap.width, bitmap.height)
        if (rowPixels.size < bitmap.width) rowPixels = IntArray(bitmap.width)
        for (y in 0 until sampleHeight) {
            val sourceY = y * bitmap.height / sampleHeight
            bitmap.getPixels(rowPixels, 0, bitmap.width, 0, sourceY, bitmap.width, 1)
            val rowOffset = y * sampleWidth
            for (x in 0 until sampleWidth) {
                val color = rowPixels[x * bitmap.width / sampleWidth]
                gray[rowOffset + x] = ((android.graphics.Color.red(color) * 77 + android.graphics.Color.green(color) * 150 + android.graphics.Color.blue(color) * 29) shr 8).toByte()
            }
        }
        return detectPrepared(bitmap.width, bitmap.height, debug, started)
    }

    @Synchronized
    fun detect(image: ImageProxy, debug: Boolean = false): LaneFrame {
        val started = System.nanoTime()
        if (image.format != ImageFormat.YUV_420_888 || image.width < 32 || image.height < 32) return LaneFrame.error("UNSUPPORTED FRAME")
        val rotation = image.imageInfo.rotationDegrees
        val rawWidth = image.width
        val rawHeight = image.height
        val uprightWidth = if (rotation == 90 || rotation == 270) rawHeight else rawWidth
        val uprightHeight = if (rotation == 90 || rotation == 270) rawWidth else rawHeight
        prepareDimensions(uprightWidth, uprightHeight)
        val plane = image.planes[0]
        val buffer = plane.buffer
        for (y in 0 until sampleHeight) {
            val uprightY = y * uprightHeight / sampleHeight
            val rowOffset = y * sampleWidth
            for (x in 0 until sampleWidth) {
                val uprightX = x * uprightWidth / sampleWidth
                val rawX: Int
                val rawY: Int
                when (rotation) {
                    90 -> { rawX = uprightY; rawY = rawHeight - 1 - uprightX }
                    180 -> { rawX = rawWidth - 1 - uprightX; rawY = rawHeight - 1 - uprightY }
                    270 -> { rawX = rawWidth - 1 - uprightY; rawY = uprightX }
                    else -> { rawX = uprightX; rawY = uprightY }
                }
                val index = rawY * plane.rowStride + rawX * plane.pixelStride
                gray[rowOffset + x] = buffer.get(index)
            }
        }
        return detectPrepared(uprightWidth, uprightHeight, debug, started)
    }

    private fun prepareDimensions(sourceWidth: Int, sourceHeight: Int) {
        val scale = min(MAX_DIMENSION.toFloat() / sourceWidth, MAX_DIMENSION.toFloat() / sourceHeight)
        sampleWidth = (sourceWidth * scale).roundToInt().coerceIn(MIN_DIMENSION, MAX_DIMENSION)
        sampleHeight = (sourceHeight * scale).roundToInt().coerceIn(MIN_DIMENSION, MAX_DIMENSION)
    }

    private fun detectPrepared(sourceWidth: Int, sourceHeight: Int, debug: Boolean, started: Long): LaneFrame {
        val roi = roiPolygon()
        gaussianBlur()
        cannyEdges()
        val edgeCount = collectRoiEdges(roi)
        val segments = houghSegments(edgeCount)
        val left = ArrayList<ScoredSegment>()
        val right = ArrayList<ScoredSegment>()
        segments.forEach { segment ->
            val side = classify(segment, roi)
            if (side != 0) {
                val scored = segment.copy(side = side)
                if (side < 0) left += scored else right += scored
            }
        }
        left.sortByDescending { it.score }
        right.sortByDescending { it.score }
        val leftLine = left.firstOrNull()?.toNormalizedPolyline()
        val rightLine = right.firstOrNull()?.toNormalizedPolyline()
        val statusCode = when {
            leftLine != null && rightLine != null -> LaneStatus.DETECTED
            leftLine != null || rightLine != null -> LaneStatus.PARTIAL
            else -> LaneStatus.UNKNOWN
        }
        val reason = when {
            statusCode == LaneStatus.DETECTED -> "two supported sides"
            statusCode == LaneStatus.PARTIAL -> if (leftLine != null) "right side lacks support" else "left side lacks support"
            edgeCount == 0 -> "no Canny edges inside ROI"
            segments.isEmpty() -> "no continuous Hough segments"
            left.isEmpty() && right.isEmpty() -> "segments failed lane geometry/brightness checks"
            else -> "insufficient paired evidence"
        }
        val debugPoints = if (debug) (0 until min(edgeCount, MAX_DEBUG_EDGE_POINTS)).map { edgeIndex ->
            val index = roiEdgeIndices[edgeIndex]
            PointF((index % sampleWidth + 0.5f) / sampleWidth, (index / sampleWidth + 0.5f) / sampleHeight)
        } else emptyList()
        val supportedSides = listOfNotNull(left.firstOrNull()?.score, right.firstOrNull()?.score)
        val meanSupport = if (supportedSides.isEmpty()) 0f else supportedSides.average().toFloat().coerceIn(0f, 1f)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000.0
        // Keep dimensions part of the contract to guard invalid source geometry.
        if (sourceWidth <= 0 || sourceHeight <= 0) return LaneFrame.error("INVALID SOURCE GEOMETRY", elapsedMs)
        return LaneFrame(
            leftCandidate = leftLine,
            rightCandidate = rightLine,
            statusCode = statusCode,
            reason = reason,
            visualSupport = meanSupport,
            leftCandidateCount = left.size,
            rightCandidateCount = right.size,
            processingMs = elapsedMs,
            roi = roi,
            houghSegments = segments.take(MAX_DEBUG_HOUGH_SEGMENTS).map { it.toPublicSegment() },
            cannyPoints = debugPoints,
        )
    }

    private fun gaussianBlur() {
        for (y in 1 until sampleHeight - 1) for (x in 1 until sampleWidth - 1) {
            val i = y * sampleWidth + x
            val sum = (gray[i - sampleWidth - 1].u() + 2 * gray[i - sampleWidth].u() + gray[i - sampleWidth + 1].u() +
                2 * gray[i - 1].u() + 4 * gray[i].u() + 2 * gray[i + 1].u() +
                gray[i + sampleWidth - 1].u() + 2 * gray[i + sampleWidth].u() + gray[i + sampleWidth + 1].u())
            blurred[i] = (sum shr 4).toByte()
        }
    }

    private fun cannyEdges() {
        java.util.Arrays.fill(magnitude, 0)
        java.util.Arrays.fill(suppressed, 0)
        java.util.Arrays.fill(edgeState, 0)
        val top = (roiProfile.topY * sampleHeight).roundToInt().coerceIn(2, sampleHeight - 3)
        var maxMagnitude = 0
        for (y in top until sampleHeight - 1) for (x in 1 until sampleWidth - 1) {
            if (!insideRoi(x.toFloat() / sampleWidth, y.toFloat() / sampleHeight)) continue
            val i = y * sampleWidth + x
            val gx = -blurred[i - sampleWidth - 1].u() + blurred[i - sampleWidth + 1].u() -
                2 * blurred[i - 1].u() + 2 * blurred[i + 1].u() -
                blurred[i + sampleWidth - 1].u() + blurred[i + sampleWidth + 1].u()
            val gy = -blurred[i - sampleWidth - 1].u() - 2 * blurred[i - sampleWidth].u() - blurred[i - sampleWidth + 1].u() +
                blurred[i + sampleWidth - 1].u() + 2 * blurred[i + sampleWidth].u() + blurred[i + sampleWidth + 1].u()
            val value = abs(gx) + abs(gy)
            magnitude[i] = value.coerceAtMost(Short.MAX_VALUE.toInt()).toShort()
            if (value > maxMagnitude) maxMagnitude = value
        }
        if (maxMagnitude < MIN_EDGE_MAGNITUDE) return
        val high = max(CANNY_HIGH_THRESHOLD, (maxMagnitude * CANNY_HIGH_RATIO).roundToInt())
        val low = max(CANNY_LOW_THRESHOLD, (high * CANNY_LOW_RATIO).roundToInt())
        for (y in top until sampleHeight - 1) for (x in 1 until sampleWidth - 1) {
            val i = y * sampleWidth + x
            val m = magnitude[i].toInt() and 0xffff
            if (m < low) continue
            val angle = Math.toDegrees(atan2(
                (-blurred[i - sampleWidth - 1].u() - 2 * blurred[i - sampleWidth].u() - blurred[i - sampleWidth + 1].u() + blurred[i + sampleWidth - 1].u() + 2 * blurred[i + sampleWidth].u() + blurred[i + sampleWidth + 1].u()).toDouble(),
                (-blurred[i - sampleWidth - 1].u() + blurred[i - sampleWidth + 1].u() - 2 * blurred[i - 1].u() + 2 * blurred[i + 1].u() - blurred[i + sampleWidth - 1].u() + blurred[i + sampleWidth + 1].u()).toDouble(),
            ))
            val (dx, dy) = when {
                angle >= -22.5 && angle < 22.5 || angle >= 157.5 || angle < -157.5 -> 1 to 0
                angle >= 22.5 && angle < 67.5 || angle < -112.5 && angle >= -157.5 -> 1 to 1
                angle >= 67.5 && angle < 112.5 || angle < -67.5 && angle >= -112.5 -> 0 to 1
                else -> -1 to 1
            }
            if (m >= (magnitude[(y + dy) * sampleWidth + x + dx].toInt() and 0xffff) &&
                m >= (magnitude[(y - dy) * sampleWidth + x - dx].toInt() and 0xffff)) suppressed[i] = m.toShort()
        }
        var stackSize = 0
        for (y in top until sampleHeight - 1) for (x in 1 until sampleWidth - 1) {
            val i = y * sampleWidth + x
            val m = suppressed[i].toInt() and 0xffff
            if (m >= high) {
                edgeState[i] = EDGE_STRONG
                hysteresisStack[stackSize++] = i
            } else if (m >= low) edgeState[i] = EDGE_WEAK
        }
        while (stackSize > 0) {
            val i = hysteresisStack[--stackSize]
            val x = i % sampleWidth
            val y = i / sampleWidth
            for (dy in -1..1) for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val nx = x + dx
                val ny = y + dy
                if (nx !in 1 until sampleWidth - 1 || ny !in top until sampleHeight - 1) continue
                val next = ny * sampleWidth + nx
                if (edgeState[next] == EDGE_WEAK) {
                    edgeState[next] = EDGE_STRONG
                    hysteresisStack[stackSize++] = next
                }
            }
        }
    }

    private fun collectRoiEdges(roi: List<PointF>): Int {
        var count = 0
        for (y in 1 until sampleHeight - 1) for (x in 1 until sampleWidth - 1) {
            val i = y * sampleWidth + x
            if (edgeState[i] == EDGE_STRONG && insidePolygon(x + 0.5f, y + 0.5f, roi)) roiEdgeIndices[count++] = i
        }
        return count
    }

    private fun houghSegments(edgeCount: Int): List<ScoredSegment> {
        if (edgeCount < MIN_HOUGH_POINTS) return emptyList()
        val diagonal = hypot(sampleWidth.toDouble(), sampleHeight.toDouble()).roundToInt()
        val rhoCount = diagonal * 2 + 1
        java.util.Arrays.fill(houghVotes, 0)
        for (theta in 0 until THETA_BINS) {
            val cosTheta = COS_TABLE[theta]
            val sinTheta = SIN_TABLE[theta]
            val base = theta * rhoCount
            for (pointIndex in 0 until edgeCount) {
                val index = roiEdgeIndices[pointIndex]
                val x = index % sampleWidth
                val y = index / sampleWidth
                val rho = (x * cosTheta + y * sinTheta).roundToInt() + diagonal
                if (rho in 0 until rhoCount) houghVotes[base + rho]++
            }
        }
        val peaks = ArrayList<Pair<Int, Int>>()
        for (theta in 0 until THETA_BINS) for (rho in 1 until rhoCount - 1) {
            val vote = houghVotes[theta * rhoCount + rho]
            if (vote < MIN_HOUGH_VOTES) continue
            var maximum = true
            for (dt in -2..2) for (dr in -4..4) {
                if (dt == 0 && dr == 0) continue
                val nt = theta + dt
                val nr = rho + dr
                if (nt in 0 until THETA_BINS && nr in 0 until rhoCount && houghVotes[nt * rhoCount + nr] > vote) maximum = false
            }
            if (maximum) peaks += theta to (rho - diagonal)
        }
        peaks.sortByDescending { (theta, rho) -> houghVotes[theta * rhoCount + rho + diagonal] }
        val found = ArrayList<ScoredSegment>()
        for ((thetaIndex, rho) in peaks.take(MAX_HOUGH_PEAKS)) {
            val theta = THETA_MIN_DEGREES + thetaIndex * THETA_STEP_DEGREES
            val radians = Math.toRadians(theta.toDouble())
            val nx = cos(radians).toFloat()
            val ny = sin(radians).toFloat()
            val dirX = -ny
            val dirY = nx
            val supports = ArrayList<Pair<Float, Int>>()
            for (pointIndex in 0 until edgeCount) {
                val index = roiEdgeIndices[pointIndex]
                val x = index % sampleWidth
                val y = index / sampleWidth
                if (abs(x * nx + y * ny - rho) <= HOUGH_LINE_TOLERANCE_PX) {
                    supports += (x * dirX + y * dirY) to index
                }
            }
            if (supports.size < MIN_HOUGH_VOTES) continue
            supports.sortBy { it.first }
            var bestStart = 0
            var bestEnd = 0
            var segmentStart = 0
            for (index in 1..supports.size) {
                if (index == supports.size || supports[index].first - supports[index - 1].first > MAX_HOUGH_GAP_PX) {
                    if (supports[index - 1].first - supports[segmentStart].first > supports[bestEnd].first - supports[bestStart].first) {
                        bestStart = segmentStart
                        bestEnd = index - 1
                    }
                    segmentStart = index
                }
            }
            val length = supports[bestEnd].first - supports[bestStart].first
            if (length < sampleHeight * MIN_SEGMENT_HEIGHT_RATIO) continue
            val startIndex = supports[bestStart].second
            val endIndex = supports[bestEnd].second
            val start = PointF((startIndex % sampleWidth).toFloat(), (startIndex / sampleWidth).toFloat())
            val end = PointF((endIndex % sampleWidth).toFloat(), (endIndex / sampleWidth).toFloat())
            val meanBrightness = supports.subList(bestStart, bestEnd + 1).map { (_, idx) -> blurred[idx].u() }.average().toFloat() / 255f
            val score = (supports.size.toFloat() / (sampleHeight * .28f)).coerceAtMost(1f) * .65f + meanBrightness * .35f
            val candidate = ScoredSegment(start, end, score, supports.size, meanBrightness)
            if (found.none { areDuplicate(it, candidate) }) found += candidate
        }
        return found
    }

    private fun classify(segment: ScoredSegment, roi: List<PointF>): Int {
        val dx = segment.end.x - segment.start.x
        val dy = segment.end.y - segment.start.y
        if (abs(dy) < sampleHeight * MIN_SEGMENT_HEIGHT_RATIO || abs(dx) / abs(dy) !in MIN_ABS_DX_DY..MAX_ABS_DX_DY) return 0
        if (segment.brightness < MIN_MARKING_BRIGHTNESS) return 0
        val bottomY = (roi[2].y + roi[3].y) * sampleHeight * .5f
        val topY = roi[0].y * sampleHeight
        val xBottom = xAtY(segment, bottomY) / sampleWidth
        val xTop = xAtY(segment, topY) / sampleWidth
        val leftValid = xBottom in LEFT_BOTTOM_RANGE && xTop in LEFT_TOP_RANGE && dx / dy < 0
        val rightValid = xBottom in RIGHT_BOTTOM_RANGE && xTop in RIGHT_TOP_RANGE && dx / dy > 0
        return when {
            leftValid -> -1
            rightValid -> 1
            else -> 0
        }
    }

    private fun xAtY(segment: ScoredSegment, y: Float): Float {
        val dy = segment.end.y - segment.start.y
        if (abs(dy) < .001f) return (segment.start.x + segment.end.x) * .5f
        return segment.start.x + (y - segment.start.y) * (segment.end.x - segment.start.x) / dy
    }

    private fun areDuplicate(first: ScoredSegment, second: ScoredSegment): Boolean {
        val firstMidX = (first.start.x + first.end.x) * .5f
        val secondMidX = (second.start.x + second.end.x) * .5f
        val firstMidY = (first.start.y + first.end.y) * .5f
        val secondMidY = (second.start.y + second.end.y) * .5f
        return hypot(firstMidX - secondMidX, firstMidY - secondMidY) < DUPLICATE_DISTANCE_PX
    }

    private fun roiPolygon(): List<PointF> {
        val profile = roiProfile
        return listOf(
            PointF(profile.topLeft, profile.topY), PointF(profile.topRight, profile.topY),
            PointF(profile.bottomRight, profile.bottomY), PointF(profile.bottomLeft, profile.bottomY),
        )
    }

    private fun insideRoi(x: Float, y: Float): Boolean {
        val profile = roiProfile
        if (y < profile.topY || y > profile.bottomY) return false
        val progress = (y - profile.topY) / (profile.bottomY - profile.topY)
        val left = profile.topLeft + (profile.bottomLeft - profile.topLeft) * progress
        val right = profile.topRight + (profile.bottomRight - profile.topRight) * progress
        return x in left..right
    }

    private fun insidePolygon(x: Float, y: Float, polygon: List<PointF>): Boolean {
        var inside = false
        var previous = polygon.last()
        polygon.forEach { current ->
            if ((current.y > y) != (previous.y > y) &&
                x < (previous.x - current.x) * (y - current.y) / (previous.y - current.y) + current.x) inside = !inside
            previous = current
        }
        return inside
    }

    private fun ScoredSegment.toNormalizedPolyline(): List<PointF> = listOf(
        PointF((start.x + .5f) / sampleWidth, (start.y + .5f) / sampleHeight),
        PointF((end.x + .5f) / sampleWidth, (end.y + .5f) / sampleHeight),
    )

    private fun ScoredSegment.toPublicSegment() = LaneLineSegment(
        PointF((start.x + .5f) / sampleWidth, (start.y + .5f) / sampleHeight),
        PointF((end.x + .5f) / sampleWidth, (end.y + .5f) / sampleHeight),
    )

    private fun Byte.u() = toInt() and 0xff

    private data class ScoredSegment(
        val start: PointF,
        val end: PointF,
        val score: Float,
        val votes: Int,
        val brightness: Float,
        val side: Int = 0,
    )

    private companion object {
        const val MAX_DIMENSION = 320
        const val MAX_HOUGH_DIAGONAL = 453
        const val MIN_DIMENSION = 64
        const val CANNY_HIGH_THRESHOLD = 170
        const val CANNY_LOW_THRESHOLD = 65
        const val CANNY_HIGH_RATIO = .18f
        const val CANNY_LOW_RATIO = .42f
        const val MIN_EDGE_MAGNITUDE = 95
        const val EDGE_STRONG: Byte = 2
        const val EDGE_WEAK: Byte = 1
        const val THETA_MIN_DEGREES = -90
        const val THETA_STEP_DEGREES = 2
        const val THETA_BINS = 91
        const val MIN_HOUGH_POINTS = 12
        const val MIN_HOUGH_VOTES = 10
        const val MAX_HOUGH_PEAKS = 64
        const val HOUGH_LINE_TOLERANCE_PX = 2.2f
        const val MAX_HOUGH_GAP_PX = 12f
        const val MIN_SEGMENT_HEIGHT_RATIO = .14f
        const val MIN_ABS_DX_DY = .12f
        const val MAX_ABS_DX_DY = 2.2f
        const val MIN_MARKING_BRIGHTNESS = .32f
        const val DUPLICATE_DISTANCE_PX = 15f
        const val MAX_DEBUG_EDGE_POINTS = 3500
        const val MAX_DEBUG_HOUGH_SEGMENTS = 48
        val LEFT_BOTTOM_RANGE = .04f.. .49f
        val RIGHT_BOTTOM_RANGE = .51f.. .96f
        val LEFT_TOP_RANGE = .18f.. .51f
        val RIGHT_TOP_RANGE = .49f.. .82f
        val COS_TABLE = FloatArray(THETA_BINS) { cos(Math.toRadians((THETA_MIN_DEGREES + it * THETA_STEP_DEGREES).toDouble())).toFloat() }
        val SIN_TABLE = FloatArray(THETA_BINS) { sin(Math.toRadians((THETA_MIN_DEGREES + it * THETA_STEP_DEGREES).toDouble())).toFloat() }
    }
}
