package com.aidrive.assist.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class TrafficLightDecisionFilterTest {
    @Test
    fun requiresThreeConsistentHighQualityModelFrames() {
        val filter = TrafficLightDecisionFilter()
        val red = TrafficLightEvidence(0.93f, 0.03f, 0.04f, 0.95f, isGlared = false, isOccluded = false)

        assertEquals(TrafficLightState.UNKNOWN, filter.update(red))
        assertEquals(TrafficLightState.UNKNOWN, filter.update(red))
        assertEquals(TrafficLightState.RED, filter.update(red))
    }

    @Test
    fun glareAndOcclusionForceUnknownAndResetStability() {
        val filter = TrafficLightDecisionFilter()
        val green = TrafficLightEvidence(0.02f, 0.03f, 0.95f, 0.9f, isGlared = false, isOccluded = false)
        filter.update(green)
        filter.update(green)

        val glared = green.copy(isGlared = true)
        assertEquals(TrafficLightState.UNKNOWN, filter.update(glared))
        assertEquals(TrafficLightState.UNKNOWN, filter.update(green))
        assertEquals(TrafficLightState.UNKNOWN, filter.update(green))
        assertEquals(TrafficLightState.GREEN, filter.update(green))

        assertEquals(TrafficLightState.UNKNOWN, filter.update(green.copy(isOccluded = true)))
    }

    @Test
    fun weakOrAmbiguousScoresStayUnknown() {
        val filter = TrafficLightDecisionFilter()
        assertEquals(
            TrafficLightState.UNKNOWN,
            filter.update(TrafficLightEvidence(0.48f, 0.45f, 0.07f, 0.95f, isGlared = false, isOccluded = false)),
        )
        assertEquals(
            TrafficLightState.UNKNOWN,
            filter.update(TrafficLightEvidence(0.92f, 0.02f, 0.06f, 0.30f, isGlared = false, isOccluded = false)),
        )
    }
}
