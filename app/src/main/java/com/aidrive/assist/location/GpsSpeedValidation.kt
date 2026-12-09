package com.aidrive.assist.location

data class GpsSpeedSample(
    val speedMetersPerSecond: Float?,
    val horizontalAccuracyMeters: Float?,
    val speedAccuracyMetersPerSecond: Float?,
    val elapsedRealtimeNanos: Long,
)

enum class GpsSpeedIssue {
    NO_SIGNAL,
    NO_SPEED,
    POOR_ACCURACY,
    STALE,
}

data class GpsSpeedReading(
    val speedKmh: Double?,
    val horizontalAccuracyMeters: Float?,
    val speedAccuracyKmh: Double?,
    val ageMillis: Long?,
    val issue: GpsSpeedIssue?,
)

object GpsSpeedValidator {
    const val MAX_AGE_MILLIS = 5_000L
    const val MAX_HORIZONTAL_ACCURACY_METERS = 50f
    const val MAX_SPEED_ACCURACY_METERS_PER_SECOND = 5f

    fun validate(sample: GpsSpeedSample?, nowElapsedRealtimeNanos: Long): GpsSpeedReading {
        if (sample == null) return GpsSpeedReading(null, null, null, null, GpsSpeedIssue.NO_SIGNAL)

        val ageNanos = nowElapsedRealtimeNanos - sample.elapsedRealtimeNanos
        if (sample.elapsedRealtimeNanos <= 0L || ageNanos < 0L) {
            return GpsSpeedReading(null, sample.horizontalAccuracyMeters, null, null, GpsSpeedIssue.STALE)
        }
        val ageMillis = ageNanos / NANOS_PER_MILLISECOND
        if (ageMillis > MAX_AGE_MILLIS) {
            return GpsSpeedReading(null, sample.horizontalAccuracyMeters, null, ageMillis, GpsSpeedIssue.STALE)
        }

        val accuracy = sample.horizontalAccuracyMeters
        val speedAccuracy = sample.speedAccuracyMetersPerSecond
        if (accuracy == null || !accuracy.isFinite() || accuracy < 0f || accuracy > MAX_HORIZONTAL_ACCURACY_METERS ||
            (speedAccuracy != null && (!speedAccuracy.isFinite() || speedAccuracy < 0f || speedAccuracy > MAX_SPEED_ACCURACY_METERS_PER_SECOND))
        ) {
            return GpsSpeedReading(null, accuracy, null, ageMillis, GpsSpeedIssue.POOR_ACCURACY)
        }

        val speed = sample.speedMetersPerSecond
        if (speed == null || !speed.isFinite() || speed < 0f) {
            return GpsSpeedReading(null, accuracy, null, ageMillis, GpsSpeedIssue.NO_SPEED)
        }

        return GpsSpeedReading(
            speedKmh = speed * METERS_PER_SECOND_TO_KMH,
            horizontalAccuracyMeters = accuracy,
            speedAccuracyKmh = speedAccuracy?.toDouble()?.times(METERS_PER_SECOND_TO_KMH),
            ageMillis = ageMillis,
            issue = null,
        )
    }

    private const val NANOS_PER_MILLISECOND = 1_000_000L
    private const val METERS_PER_SECOND_TO_KMH = 3.6
}
