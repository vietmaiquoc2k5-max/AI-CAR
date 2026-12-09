package com.aidrive.assist.ai

import kotlin.math.abs
import kotlin.math.hypot

enum class LeadVehicleMotionState { SEARCHING, STATIONARY, MOVING }

data class VehicleImageSample(
    val trackId: Int,
    val classId: Int,
    val centerX: Float,
    val centerY: Float,
    val areaFraction: Float,
)

data class LeadVehicleMotionUpdate(
    val state: LeadVehicleMotionState,
    val trackId: Int? = null,
    val movementStarted: Boolean = false,
)

/**
 * Detects a likely leading vehicle beginning to move using only its tracked image position
 * and box area. This is an experimental visual cue, not physical speed or distance.
 */
class LeadVehicleMotionMonitor(
    private val stationaryWindowMs: Long = 1_200,
    private val maxObservationGapMs: Long = 650,
    private val movementConfirmations: Int = 2,
    private val movementThreshold: Float = 0.025f,
    private val areaChangeThreshold: Float = 0.12f,
) {
    private data class TrackState(
        var lastSample: VehicleImageSample,
        var lastSeenMs: Long,
        var stationarySinceMs: Long? = null,
        var stationaryAnchor: VehicleImageSample? = null,
        var movementCandidateCount: Int = 0,
        var state: LeadVehicleMotionState = LeadVehicleMotionState.SEARCHING,
    )

    private val tracks = HashMap<Int, TrackState>()
    private var currentLeadTrackId: Int? = null

    @Synchronized
    fun update(samples: List<VehicleImageSample>, timestampMs: Long): LeadVehicleMotionUpdate {
        val candidates = samples.filter(::isForwardVehicle)
        val current = currentLeadTrackId?.let { id -> candidates.firstOrNull { it.trackId == id } }
        val lead = current ?: candidates.maxByOrNull(::leadScore)

        if (lead == null) {
            val previous = currentLeadTrackId?.let(tracks::get)
            if (previous != null && timestampMs - previous.lastSeenMs <= maxObservationGapMs) {
                return LeadVehicleMotionUpdate(previous.state, currentLeadTrackId)
            }
            currentLeadTrackId = null
            tracks.entries.removeAll { timestampMs - it.value.lastSeenMs > maxObservationGapMs * 3 }
            return LeadVehicleMotionUpdate(LeadVehicleMotionState.SEARCHING)
        }

        currentLeadTrackId = lead.trackId
        val previous = tracks[lead.trackId]
        if (previous == null) {
            tracks[lead.trackId] = TrackState(lead, timestampMs)
            return LeadVehicleMotionUpdate(LeadVehicleMotionState.SEARCHING, lead.trackId)
        }

        val elapsedMs = timestampMs - previous.lastSeenMs
        if (elapsedMs <= 0 || elapsedMs > maxObservationGapMs || previous.lastSample.classId != lead.classId) {
            previous.lastSample = lead
            previous.lastSeenMs = timestampMs
            previous.stationarySinceMs = null
            previous.stationaryAnchor = null
            previous.movementCandidateCount = 0
            previous.state = LeadVehicleMotionState.SEARCHING
            return LeadVehicleMotionUpdate(previous.state, lead.trackId)
        }

        val centerShift = hypot(lead.centerX - previous.lastSample.centerX, lead.centerY - previous.lastSample.centerY)
        val areaChange = (lead.areaFraction - previous.lastSample.areaFraction) /
            previous.lastSample.areaFraction.coerceAtLeast(MIN_AREA_FRACTION)
        val stableSample = centerShift <= STABLE_CENTER_DELTA && abs(areaChange) <= STABLE_AREA_DELTA
        var movementStarted = false

        if (previous.state == LeadVehicleMotionState.STATIONARY) {
            val anchor = previous.stationaryAnchor ?: previous.lastSample
            val accumulatedCenterShift = hypot(lead.centerX - anchor.centerX, lead.centerY - anchor.centerY)
            val accumulatedAreaChange = (lead.areaFraction - anchor.areaFraction) /
                anchor.areaFraction.coerceAtLeast(MIN_AREA_FRACTION)
            // Box geometry is stored as Float; tolerate only representational rounding at a threshold boundary.
            val movedEnough = accumulatedCenterShift + THRESHOLD_COMPARISON_EPSILON >= movementThreshold ||
                abs(accumulatedAreaChange) + THRESHOLD_COMPARISON_EPSILON >= areaChangeThreshold
            previous.movementCandidateCount = if (movedEnough) previous.movementCandidateCount + 1 else 0
            if (previous.movementCandidateCount >= movementConfirmations) {
                previous.state = LeadVehicleMotionState.MOVING
                previous.stationarySinceMs = null
                previous.stationaryAnchor = null
                previous.movementCandidateCount = 0
                movementStarted = true
            }
        } else if (stableSample) {
            if (previous.stationarySinceMs == null) previous.stationarySinceMs = timestampMs
            previous.movementCandidateCount = 0
            if (timestampMs - previous.stationarySinceMs!! >= stationaryWindowMs) {
                previous.state = LeadVehicleMotionState.STATIONARY
                previous.stationaryAnchor = lead
            } else if (previous.state == LeadVehicleMotionState.MOVING) {
                previous.state = LeadVehicleMotionState.SEARCHING
            }
        } else {
            previous.stationarySinceMs = null
            previous.stationaryAnchor = null
            previous.movementCandidateCount = 0
        }

        previous.lastSample = lead
        previous.lastSeenMs = timestampMs
        tracks.entries.removeAll { it.key != lead.trackId && timestampMs - it.value.lastSeenMs > maxObservationGapMs * 3 }
        return LeadVehicleMotionUpdate(previous.state, lead.trackId, movementStarted)
    }

    @Synchronized
    fun reset() {
        tracks.clear()
        currentLeadTrackId = null
    }

    private fun isForwardVehicle(sample: VehicleImageSample): Boolean =
        sample.classId in VEHICLE_CLASSES &&
            sample.centerX in FORWARD_HORIZONTAL_RANGE &&
            sample.centerY >= MIN_FORWARD_VERTICAL &&
            sample.areaFraction >= MIN_AREA_FRACTION &&
            sample.areaFraction.isFinite()

    private fun leadScore(sample: VehicleImageSample): Float =
        sample.areaFraction * (1f - CENTER_BIAS * abs(sample.centerX - 0.5f))

    private companion object {
        val VEHICLE_CLASSES = setOf(2, 3, 5, 7)
        val FORWARD_HORIZONTAL_RANGE = 0.20f..0.80f
        const val MIN_FORWARD_VERTICAL = 0.28f
        const val MIN_AREA_FRACTION = 0.0005f
        const val CENTER_BIAS = 0.6f
        const val STABLE_CENTER_DELTA = 0.006f
        const val STABLE_AREA_DELTA = 0.045f
        const val THRESHOLD_COMPARISON_EPSILON = 0.000001f
    }
}
