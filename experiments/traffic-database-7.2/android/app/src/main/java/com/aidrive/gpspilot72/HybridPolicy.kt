package com.aidrive.gpspilot72

enum class MapMode { AUTO, ONLINE, OFFLINE }
enum class MapSource { ONLINE, OFFLINE, UNAVAILABLE }

/** Pure selection logic; service recovery must remain healthy for eight seconds. */
class HybridPolicy {
    var mode = MapMode.AUTO
    private var healthySince: Long? = null
    fun select(now: Long, network: Boolean, service: Boolean, offline: Boolean): MapSource {
        if (mode == MapMode.OFFLINE) { healthySince = null; return if (offline) MapSource.OFFLINE else MapSource.UNAVAILABLE }
        if (!network || !service) healthySince = null
        else if (healthySince == null) healthySince = now
        val online = network && service && (mode == MapMode.ONLINE || now - (healthySince ?: now) >= 8_000)
        return when {
            online -> MapSource.ONLINE
            mode == MapMode.AUTO && offline -> MapSource.OFFLINE
            else -> MapSource.UNAVAILABLE
        }
    }
}
