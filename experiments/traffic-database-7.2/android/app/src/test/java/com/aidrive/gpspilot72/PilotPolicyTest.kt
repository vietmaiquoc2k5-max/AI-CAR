package com.aidrive.gpspilot72

import org.junit.Assert.*
import org.junit.Test

/** Synthetic unit fixtures test rejection rules; they are not field evidence. */
class PilotPolicyTest {
    private val good = FixQuality(100, 3f, 10f, 90f, 5f, false, "gps")
    private val road = RoadHit(1, "fixture", null, 1.0, 0.0, true, true, "0", false, emptyMap())

    @Test fun freshSatelliteFixIsRequired() {
        assertNull(PilotPolicy.matchingBlocker(good))
        for (fix in listOf(good.copy(ageMillis = 8001), good.copy(ageMillis = -1), good.copy(mock = true), good.copy(provider = "network"))) {
            assertNotNull(PilotPolicy.matchingBlocker(fix))
            assertNull(PilotPolicy.speedKmh(fix))
        }
    }

    @Test fun absentSpeedDoesNotBecomeZero() {
        assertNull(PilotPolicy.speedKmh(good.copy(speedMetersPerSecond = null)))
        assertEquals(0.0, PilotPolicy.speedKmh(good.copy(speedMetersPerSecond = 0f))!!, .0001)
        assertEquals(36.0, PilotPolicy.speedKmh(good)!!, .0001)
    }

    @Test fun weakAccuracyOrHeadingCannotMatchRoad() {
        for (fix in listOf(good.copy(accuracyMeters = 21f), good.copy(accuracyMeters = Float.NaN),
            good.copy(speedMetersPerSecond = 0f), good.copy(bearingDegrees = null),
            good.copy(bearingAccuracyDegrees = null), good.copy(bearingAccuracyDegrees = 26f))) {
            assertNotNull(PilotPolicy.matchingBlocker(fix))
        }
    }

    @Test fun onlyExplicitApplicableNumericSpeedIsAccepted() {
        assertNull(PilotPolicy.osmLimit(mapOf("highway" to "motorway"), true))
        assertEquals(60.0, PilotPolicy.osmLimit(mapOf("maxspeed" to "60"), true)!!.first, 0.0)
        val tags = mapOf("maxspeed" to "60", "maxspeed:forward" to "50", "maxspeed:backward" to "40")
        assertEquals(50.0, PilotPolicy.osmLimit(tags, true)!!.first, 0.0)
        assertEquals(40.0, PilotPolicy.osmLimit(tags, false)!!.first, 0.0)
        for (value in listOf("signals", "none", "VN:urban", "50 mph", "50;60", "0", "130")) {
            assertNull(PilotPolicy.osmLimit(mapOf("maxspeed" to value), true))
        }
    }

    @Test fun unresolvedConditionsAndVehicleLanesBlockGenericLimit() {
        for (key in listOf("maxspeed:conditional", "maxspeed:hgv", "maxspeed:lanes", "maxspeed:forward:conditional")) {
            assertNull(PilotPolicy.osmLimit(mapOf("maxspeed" to "60", key to "50"), true))
        }
    }

    @Test fun parallelRoadAndGradeCrossingRemainUnknown() {
        assertFalse(PilotPolicy.ambiguous(road, listOf(road), 3f))
        assertTrue(PilotPolicy.ambiguous(road, listOf(road, road.copy(id = 2, distanceMeters = 6.0)), 3f))
        assertTrue(PilotPolicy.ambiguous(road, listOf(road, road.copy(id = 2, distanceMeters = 4.0, headingError = 90.0, level = "bridge")), 3f))
        assertTrue(PilotPolicy.ambiguous(road.copy(core = false), emptyList(), 3f))
        assertTrue(PilotPolicy.ambiguous(road.copy(conditionalDirection = true), emptyList(), 3f))
        assertTrue(PilotPolicy.ambiguous(road.copy(headingError = 26.0), emptyList(), 3f))
    }

    @Test fun headingWrapsAcrossNorth() {
        assertEquals(2.0, PilotPolicy.headingDifference(359.0, 1.0), .0001)
        assertEquals(180.0, PilotPolicy.headingDifference(0.0, 180.0), .0001)
    }
}
