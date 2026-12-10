package com.aidrive.assist.ai

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** A packed ARGB crop. This type is platform independent so the color rules are JVM-testable. */
data class TrafficLightRgbCrop(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(width > 0 && height > 0)
        require(argb.size == width * height)
    }
}

/** Conservative HSV and bright-region heuristic for a crop already produced from a detector box. */
class TrafficLightClassifier(
    private val config: Config = Config(),
) {
    data class Config(
        val minSidePixels: Int = 4,
        val minSaturation: Float = 0.38f,
        val minValue: Float = 0.30f,
        val minimumColorShare: Float = 0.68f,
        val minimumColorMargin: Float = 0.24f,
        val glareAreaFraction: Float = 0.40f,
    ) {
        init {
            require(minSidePixels >= 2)
            require(minSaturation in 0f..1f)
            require(minValue in 0f..1f)
            require(minimumColorShare in 0f..1f)
            require(minimumColorMargin in 0f..1f)
            require(glareAreaFraction in 0f..1f)
        }
    }

    fun classify(crop: TrafficLightRgbCrop): TrafficLightEvidence {
        val area = crop.width * crop.height
        val colorMass = FloatArray(COLOR_COUNT)
        val colorPixels = IntArray(COLOR_COUNT)
        var brightAchromatic = 0
        var clippedWhite = 0
        var opaque = 0

        crop.argb.forEach { pixel ->
            val alpha = pixel ushr 24 and 0xff
            if (alpha < MIN_ALPHA) return@forEach
            opaque++
            val red = (pixel ushr 16 and 0xff) / 255f
            val green = (pixel ushr 8 and 0xff) / 255f
            val blue = (pixel and 0xff) / 255f
            val value = max(red, max(green, blue))
            val minimum = min(red, min(green, blue))
            val saturation = if (value <= 0f) 0f else (value - minimum) / value

            if (red >= CLIPPED_CHANNEL && green >= CLIPPED_CHANNEL && blue >= CLIPPED_CHANNEL) clippedWhite++
            if (value >= BRIGHT_VALUE && saturation <= ACHROMATIC_SATURATION) brightAchromatic++

            if (value < config.minValue || saturation < config.minSaturation) return@forEach
            val hue = hueDegrees(red, green, blue, value, minimum)
            val color = when {
                hue <= RED_MAX_HUE || hue >= RED_MIN_HUE -> RED_INDEX
                hue in YELLOW_MIN_HUE..YELLOW_MAX_HUE -> YELLOW_INDEX
                hue in GREEN_MIN_HUE..GREEN_MAX_HUE -> GREEN_INDEX
                else -> -1
            }
            if (color >= 0) {
                // Favor clearly illuminated, saturated pixels while keeping dim night LEDs usable.
                val weight = saturation * (0.35f + 0.65f * value)
                colorMass[color] += weight
                colorPixels[color]++
            }
        }

        val whiteFraction = if (opaque == 0) 1f else clippedWhite.toFloat() / opaque
        val brightNeutralFraction = if (opaque == 0) 1f else brightAchromatic.toFloat() / opaque
        val isGlared = whiteFraction >= config.glareAreaFraction || brightNeutralFraction >= config.glareAreaFraction
        val allMass = colorMass.sum()
        val dimensionsQuality = min(crop.width, crop.height).toFloat() / (config.minSidePixels * 2f)
        val coloredPixels = colorPixels.sum()
        val pixelQuality = min(1f, coloredPixels / max(MIN_COLOR_PIXELS.toFloat(), ceil(area * MIN_COLOR_AREA_FRACTION).toFloat()))
        val quality = (min(1f, dimensionsQuality) * pixelQuality).coerceIn(0f, 1f)

        if (isGlared || min(crop.width, crop.height) < config.minSidePixels || allMass <= 0f || opaque == 0) {
            return unknownEvidence(quality, isGlared)
        }

        val scores = FloatArray(COLOR_COUNT) { colorMass[it] / allMass }
        val ranked = scores.withIndex().sortedByDescending { it.value }
        val best = ranked[0]
        val runnerUp = ranked[1]
        val minimumPixels = max(MIN_COLOR_PIXELS, ceil(area * MIN_COLOR_AREA_FRACTION).toInt())
        val state = when {
            best.value < config.minimumColorShare -> TrafficLightState.UNKNOWN
            best.value - runnerUp.value < config.minimumColorMargin -> TrafficLightState.UNKNOWN
            colorPixels[best.index] < minimumPixels -> TrafficLightState.UNKNOWN
            min(crop.width, crop.height) < config.minSidePixels -> TrafficLightState.UNKNOWN
            else -> when (best.index) {
                RED_INDEX -> TrafficLightState.RED
                YELLOW_INDEX -> TrafficLightState.YELLOW
                else -> TrafficLightState.GREEN
            }
        }

        return when (state) {
            TrafficLightState.RED -> TrafficLightEvidence(scores[RED_INDEX], scores[YELLOW_INDEX], scores[GREEN_INDEX], quality, false, false)
            TrafficLightState.YELLOW -> TrafficLightEvidence(scores[RED_INDEX], scores[YELLOW_INDEX], scores[GREEN_INDEX], quality, false, false)
            TrafficLightState.GREEN -> TrafficLightEvidence(scores[RED_INDEX], scores[YELLOW_INDEX], scores[GREEN_INDEX], quality, false, false)
            TrafficLightState.UNKNOWN -> unknownEvidence(quality, false)
        }
    }

    private fun unknownEvidence(quality: Float, isGlared: Boolean) =
        TrafficLightEvidence(0f, 0f, 0f, quality, isGlared, false)

    private fun hueDegrees(red: Float, green: Float, blue: Float, maximum: Float, minimum: Float): Float {
        val delta = maximum - minimum
        if (delta <= 0f) return 0f
        val hue = when (maximum) {
            red -> 60f * (((green - blue) / delta) % 6f)
            green -> 60f * ((blue - red) / delta + 2f)
            else -> 60f * ((red - green) / delta + 4f)
        }
        return if (hue < 0f) hue + 360f else hue
    }

    private companion object {
        const val COLOR_COUNT = 3
        const val RED_INDEX = 0
        const val YELLOW_INDEX = 1
        const val GREEN_INDEX = 2
        const val RED_MAX_HUE = 14f
        const val RED_MIN_HUE = 346f
        const val YELLOW_MIN_HUE = 30f
        const val YELLOW_MAX_HUE = 68f
        const val GREEN_MIN_HUE = 78f
        const val GREEN_MAX_HUE = 165f
        const val MIN_ALPHA = 128
        const val MIN_COLOR_PIXELS = 2
        const val MIN_COLOR_AREA_FRACTION = 0.0125f
        const val BRIGHT_VALUE = 0.82f
        const val ACHROMATIC_SATURATION = 0.18f
        const val CLIPPED_CHANNEL = 0.97f
    }
}

data class TrafficLightBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    init {
        require(left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite())
        require(right > left && bottom > top)
    }

    internal val centerX get() = (left + right) * 0.5f
    internal val centerY get() = (top + bottom) * 0.5f
    internal val width get() = right - left
    internal val height get() = bottom - top

    internal fun iou(other: TrafficLightBox): Float {
        val intersectionWidth = max(0f, min(right, other.right) - max(left, other.left))
        val intersectionHeight = max(0f, min(bottom, other.bottom) - max(top, other.top))
        val intersection = intersectionWidth * intersectionHeight
        val union = width * height + other.width * other.height - intersection
        return if (union <= 0f) 0f else intersection / union
    }
}

data class TrafficLightObservation(val box: TrafficLightBox, val evidence: TrafficLightEvidence)
data class TrackedTrafficLight(val trackId: Long, val box: TrafficLightBox, val state: TrafficLightState)

/** Associates independent detector boxes and stabilizes their color without retaining expired output. */
class TrafficLightStateTracker(
    private val stableFrames: Int = 3,
    private val maxEvidenceGapMs: Long = 300L,
    private val trackExpiryMs: Long = 700L,
    private val resetGapMs: Long = 2_000L,
    private val minimumIou: Float = 0.12f,
) {
    private data class Track(
        val id: Long,
        var box: TrafficLightBox,
        var lastSeenMs: Long,
        var filter: TrafficLightDecisionFilter,
    )

    private val tracks = mutableListOf<Track>()
    private var nextId = 1L
    private var lastUpdateMs = Long.MIN_VALUE

    init {
        require(stableFrames > 0)
        require(maxEvidenceGapMs > 0L)
        require(trackExpiryMs >= maxEvidenceGapMs)
        require(resetGapMs > trackExpiryMs)
        require(minimumIou in 0f..1f)
    }

    fun update(observations: List<TrafficLightObservation>, timestampMs: Long): List<TrackedTrafficLight> {
        require(timestampMs >= 0L)
        if (lastUpdateMs != Long.MIN_VALUE && (timestampMs < lastUpdateMs || timestampMs - lastUpdateMs > resetGapMs)) reset()
        lastUpdateMs = timestampMs
        tracks.removeAll { timestampMs - it.lastSeenMs > trackExpiryMs }

        val unusedTracks = tracks.toMutableSet()
        val current = observations.mapNotNull { observation ->
            val match = unusedTracks
                .map { track -> track to associationScore(track.box, observation.box) }
                .filter { (_, score) -> score > 0f }
                .maxByOrNull { it.second }
                ?.first
            val track = match ?: Track(
                id = nextId++,
                box = observation.box,
                lastSeenMs = timestampMs,
                filter = TrafficLightDecisionFilter(TrafficLightFilterConfig(stableFrames = stableFrames)),
            ).also(tracks::add)
            if (match != null) {
                unusedTracks.remove(track)
                if (timestampMs - track.lastSeenMs > maxEvidenceGapMs) track.filter.reset()
                track.box = observation.box
                track.lastSeenMs = timestampMs
            }
            val state = track.filter.update(observation.evidence)
            TrackedTrafficLight(track.id, observation.box, state)
        }

        return current
    }

    fun reset() {
        tracks.clear()
        nextId = 1L
        lastUpdateMs = Long.MIN_VALUE
    }

    private fun associationScore(previous: TrafficLightBox, next: TrafficLightBox): Float {
        val overlap = previous.iou(next)
        if (overlap >= minimumIou) return overlap + 1f
        val scale = max(max(previous.width, previous.height), max(next.width, next.height)).coerceAtLeast(1f)
        val dx = previous.centerX - next.centerX
        val dy = previous.centerY - next.centerY
        val normalizedDistanceSquared = (dx * dx + dy * dy) / (scale * scale)
        return if (normalizedDistanceSquared <= MAX_CENTER_DISTANCE_SQUARED) 1f - normalizedDistanceSquared else 0f
    }

    private companion object {
        const val MAX_CENTER_DISTANCE_SQUARED = 0.36f
    }
}
