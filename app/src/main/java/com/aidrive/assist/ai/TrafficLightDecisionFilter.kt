package com.aidrive.assist.ai

/** Per-ROI evidence produced by a trained classifier, never by a single sampled pixel. */
data class TrafficLightEvidence(
    val redScore: Float,
    val yellowScore: Float,
    val greenScore: Float,
    val quality: Float,
    val isGlared: Boolean,
    val isOccluded: Boolean,
)

data class TrafficLightFilterConfig(
    val minimumScore: Float = 0.70f,
    val minimumMargin: Float = 0.20f,
    val minimumQuality: Float = 0.65f,
    val stableFrames: Int = 3,
)

/** Conservative temporal gate. Until stable model evidence exists, callers must display UNKNOWN. */
class TrafficLightDecisionFilter(private val config: TrafficLightFilterConfig = TrafficLightFilterConfig()) {
    private var candidate = TrafficLightState.UNKNOWN
    private var candidateFrames = 0

    init {
        require(config.minimumScore in 0f..1f)
        require(config.minimumMargin in 0f..1f)
        require(config.minimumQuality in 0f..1f)
        require(config.stableFrames > 0)
    }

    fun update(evidence: TrafficLightEvidence): TrafficLightState {
        if (evidence.isGlared || evidence.isOccluded || !evidence.quality.isFinite() || evidence.quality < config.minimumQuality) {
            reset()
            return TrafficLightState.UNKNOWN
        }
        val scores = listOf(evidence.redScore, evidence.yellowScore, evidence.greenScore)
        if (scores.any { !it.isFinite() || it !in 0f..1f }) {
            reset()
            return TrafficLightState.UNKNOWN
        }
        val ranked = scores.withIndex().sortedByDescending { it.value }
        if (ranked[0].value < config.minimumScore || ranked[0].value - ranked[1].value < config.minimumMargin) {
            reset()
            return TrafficLightState.UNKNOWN
        }
        val next = when (ranked[0].index) {
            0 -> TrafficLightState.RED
            1 -> TrafficLightState.YELLOW
            else -> TrafficLightState.GREEN
        }
        if (next == candidate) {
            candidateFrames++
        } else {
            candidate = next
            candidateFrames = 1
        }
        return if (candidateFrames >= config.stableFrames) candidate else TrafficLightState.UNKNOWN
    }

    fun reset() {
        candidate = TrafficLightState.UNKNOWN
        candidateFrames = 0
    }
}
