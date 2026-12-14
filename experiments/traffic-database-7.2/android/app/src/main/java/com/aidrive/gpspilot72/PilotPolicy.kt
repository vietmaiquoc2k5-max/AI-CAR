package com.aidrive.gpspilot72

import kotlin.math.abs

data class FixQuality(
    val ageMillis: Long,
    val accuracyMeters: Float?,
    val speedMetersPerSecond: Float?,
    val bearingDegrees: Float?,
    val bearingAccuracyDegrees: Float?,
    val mock: Boolean,
    val provider: String
)

object PilotPolicy {
    const val unknown = "Chưa xác định"
    const val freshMillis = 8_000L

    fun fixIsFresh(fix: FixQuality): Boolean =
        fix.ageMillis in 0..freshMillis && !fix.mock && fix.provider == "gps"

    fun matchingBlocker(fix: FixQuality): String? {
        if (!fixIsFresh(fix)) return "Chờ vị trí GPS mới, không giả lập"
        val accuracy = fix.accuracyMeters
        if (accuracy == null || !accuracy.isFinite() || accuracy <= 0f || accuracy > 20f) {
            return "Độ chính xác GPS chưa đủ để khớp đường"
        }
        val speed = fix.speedMetersPerSecond
        if (speed == null || !speed.isFinite() || speed < 2f) return "Chờ hướng di chuyển ổn định"
        val bearing = fix.bearingDegrees
        val bearingAccuracy = fix.bearingAccuracyDegrees
        if (bearing == null || !bearing.isFinite() || bearingAccuracy == null ||
            !bearingAccuracy.isFinite() || bearingAccuracy < 0f || bearingAccuracy > 25f
        ) return "Hướng GPS chưa đủ chính xác"
        return null
    }

    fun speedKmh(fix: FixQuality): Double? {
        val speed = fix.speedMetersPerSecond
        return if (fixIsFresh(fix) && speed != null && speed.isFinite() && speed >= 0f) speed * 3.6 else null
    }

    fun osmLimit(tags: Map<String, String>, forward: Boolean): Pair<Double, String>? {
        val basic = setOf("maxspeed:forward", "maxspeed:backward", "maxspeed:type", "maxspeed:source")
        if (tags.keys.any { it.startsWith("maxspeed:") && it !in basic }) return null
        val directional = if (forward) "maxspeed:forward" else "maxspeed:backward"
        val key = if (directional in tags) directional else "maxspeed"
        val text = tags[key] ?: return null
        if (!text.matches(Regex("[0-9]+(?:\\.[0-9]+)?"))) return null
        val value = text.toDoubleOrNull() ?: return null
        return if (value > 0 && value <= 120) Pair(value, key) else null
    }

    fun ambiguous(best: RoadHit, candidates: List<RoadHit>, accuracy: Float): Boolean {
        if (!best.core || best.conditionalDirection || best.distanceMeters > 15 || best.headingError > 25) return true
        val margin = maxOf(6.0, accuracy.toDouble() * 2)
        return candidates.any { other ->
            other.id != best.id && (
                (other.headingError <= 45 && other.distanceMeters <= best.distanceMeters + margin) ||
                    (other.level != best.level && other.distanceMeters < maxOf(10.0, accuracy.toDouble() * 2))
                )
        }
    }

    fun headingDifference(a: Double, b: Double): Double = abs((a - b + 540) % 360 - 180)
}

data class RoadHit(
    val id: Long,
    val name: String?,
    val ref: String?,
    val distanceMeters: Double,
    val headingError: Double,
    val forward: Boolean,
    val core: Boolean,
    val level: String,
    val conditionalDirection: Boolean,
    val tags: Map<String, String>
)

data class RoadResult(
    val hit: RoadHit? = null,
    val limit: Pair<Double, String>? = null,
    val reason: String = "Chờ dữ liệu GPS",
    val queryMillis: Double? = null,
    val candidateCount: Int = 0
)
