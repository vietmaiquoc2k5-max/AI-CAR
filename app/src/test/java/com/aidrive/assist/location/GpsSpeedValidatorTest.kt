package com.aidrive.assist.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GpsSpeedValidatorTest {
    @Test
    fun convertsMetersPerSecondToKilometersPerHour() {
        val reading = GpsSpeedValidator.validate(sample(speed = 10f), NOW_NANOS)

        assertEquals(36.0, reading.speedKmh!!, 0.001)
        assertEquals(3.6, reading.speedAccuracyKmh!!, 0.001)
        assertNull(reading.issue)
    }

    @Test
    fun rejectsMissingSpeed() {
        val reading = GpsSpeedValidator.validate(sample(speed = null), NOW_NANOS)

        assertNull(reading.speedKmh)
        assertEquals(GpsSpeedIssue.NO_SPEED, reading.issue)
    }

    @Test
    fun rejectsStaleFix() {
        val stale = sample(speed = 10f, timestamp = NOW_NANOS - 6_000_000_000L)

        assertEquals(GpsSpeedIssue.STALE, GpsSpeedValidator.validate(stale, NOW_NANOS).issue)
    }

    @Test
    fun rejectsFixWithPoorHorizontalOrSpeedAccuracy() {
        val poorPosition = sample(speed = 10f, horizontalAccuracy = 51f)
        val poorSpeed = sample(speed = 10f, speedAccuracy = 5.1f)

        assertEquals(GpsSpeedIssue.POOR_ACCURACY, GpsSpeedValidator.validate(poorPosition, NOW_NANOS).issue)
        assertEquals(GpsSpeedIssue.POOR_ACCURACY, GpsSpeedValidator.validate(poorSpeed, NOW_NANOS).issue)
    }

    @Test
    fun rejectsFutureFixAndMissingSignal() {
        val future = sample(speed = 10f, timestamp = NOW_NANOS + 1L)

        assertEquals(GpsSpeedIssue.STALE, GpsSpeedValidator.validate(future, NOW_NANOS).issue)
        assertEquals(GpsSpeedIssue.NO_SIGNAL, GpsSpeedValidator.validate(null, NOW_NANOS).issue)
    }

    private fun sample(
        speed: Float?,
        horizontalAccuracy: Float? = 8f,
        speedAccuracy: Float? = 1f,
        timestamp: Long = NOW_NANOS - 1_000_000_000L,
    ) = GpsSpeedSample(speed, horizontalAccuracy, speedAccuracy, timestamp)

    private companion object {
        const val NOW_NANOS = 10_000_000_000L
    }
}
