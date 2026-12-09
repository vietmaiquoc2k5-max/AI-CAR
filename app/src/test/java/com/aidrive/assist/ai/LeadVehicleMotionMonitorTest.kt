package com.aidrive.assist.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LeadVehicleMotionMonitorTest {
    @Test
    fun needsStableLeadVehicleBeforeReportingMovement() {
        val monitor = LeadVehicleMotionMonitor()
        var result = monitor.update(listOf(car(trackId = 1, area = 0.02f)), 0)

        for (timeMs in 150L..1_350L step 150L) {
            result = monitor.update(listOf(car(trackId = 1, area = 0.02f)), timeMs)
        }
        assertEquals(LeadVehicleMotionState.STATIONARY, result.state)

        result = monitor.update(listOf(car(trackId = 1, area = 0.0194f)), 1_500)
        assertFalse(result.movementStarted)
        result = monitor.update(listOf(car(trackId = 1, area = 0.0188f)), 1_650)
        assertFalse(result.movementStarted)
        result = monitor.update(listOf(car(trackId = 1, area = 0.0182f)), 1_800)
        assertFalse(result.movementStarted)
        result = monitor.update(listOf(car(trackId = 1, area = 0.0176f)), 1_950)
        assertFalse(result.movementStarted)
        result = monitor.update(listOf(car(trackId = 1, area = 0.017f)), 2_100)

        assertTrue(result.movementStarted)
        assertEquals(LeadVehicleMotionState.MOVING, result.state)
    }

    @Test
    fun ignoresPeopleAndVehiclesOutsideForwardRegion() {
        val monitor = LeadVehicleMotionMonitor()
        val result = monitor.update(
            listOf(
                VehicleImageSample(trackId = 8, classId = 0, centerX = 0.5f, centerY = 0.7f, areaFraction = 0.1f),
                VehicleImageSample(trackId = 9, classId = 2, centerX = 0.95f, centerY = 0.7f, areaFraction = 0.1f),
            ),
            0,
        )

        assertEquals(LeadVehicleMotionState.SEARCHING, result.state)
        assertEquals(null, result.trackId)
        assertFalse(result.movementStarted)
    }

    private fun car(trackId: Int, area: Float) = VehicleImageSample(
        trackId = trackId,
        classId = 2,
        centerX = 0.5f,
        centerY = 0.72f,
        areaFraction = area,
    )
}
