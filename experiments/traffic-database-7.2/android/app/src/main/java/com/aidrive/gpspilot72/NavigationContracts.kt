package com.aidrive.gpspilot72

data class RoutePoint(val latitude: Double, val longitude: Double) {
    init { require(latitude.isFinite() && longitude.isFinite() && latitude in -90.0..90.0 && longitude in -180.0..180.0) }
}
data class TurnInstruction(
    val distanceMeters: Double, val text: String, val maneuver: String,
    val offsetMeters: Double = 0.0, val roadName: String = "", val exit: Int? = null,
    val point: RoutePoint? = null, val geometryIndex: Int = 0
)
data class NavigationInstruction(val routeId: String, val turn: TurnInstruction, val verified: Boolean)
data class RouteResult(
    val id: String,
    val geometry: List<RoutePoint>,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val turns: List<TurnInstruction>,
    val provider: String,
    val alternatives: List<RouteResult> = emptyList(),
    val stepDurations: List<Pair<Double, Double>> = emptyList()
)
sealed class RoutingOutcome {
    data class Available(val route: RouteResult) : RoutingOutcome()
    data class Unavailable(val reason: String) : RoutingOutcome()
}
interface RoutingProvider {
    fun route(start: RoutePoint, end: RoutePoint): RoutingOutcome
    fun cancel()
}
interface OnlineRoutingProvider : RoutingProvider
interface OfflineRoutingProvider : RoutingProvider
class HybridRoutingManager(private val online: OnlineRoutingProvider?, private val offline: OfflineRoutingProvider?) {
    /** Caller must run off the main thread and obtain disclosure consent before online use. */
    fun route(start: RoutePoint, end: RoutePoint, mode: MapMode, onlineConsented: Boolean): RoutingOutcome {
        if (mode == MapMode.OFFLINE) return offline?.route(start,end) ?: RoutingOutcome.Unavailable("Chưa cài engine và graph offline")
        if (onlineConsented && online != null) {
            val result = online.route(start,end)
            if (result is RoutingOutcome.Available || mode == MapMode.ONLINE || offline == null) return result
        }
        return if (mode == MapMode.AUTO) offline?.route(start,end) ?: RoutingOutcome.Unavailable("Chưa cấu hình dịch vụ định tuyến")
        else RoutingOutcome.Unavailable("Cần cấu hình và đồng ý sử dụng dịch vụ online")
    }
    fun cancel() { online?.cancel(); offline?.cancel() }
}
interface VoiceNavigationManager : AutoCloseable {
    var enabled: Boolean
    var volume: Float
    /** Implementation must require verified maneuvers and manage Android audio focus. */
    fun speak(instruction: NavigationInstruction)
    fun stop()
}
