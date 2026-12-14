package com.aidrive.gpspilot72

/** Foundation only: no routing engine or automatic voice is enabled in Phase 7.3. */
data class RoutePoint(val latitude: Double, val longitude: Double)
data class TurnInstruction(val distanceMeters: Double, val text: String, val maneuver: String)
data class NavigationInstruction(val routeId: String, val turn: TurnInstruction, val verified: Boolean)
data class RouteResult(
    val id: String,
    val geometry: List<RoutePoint>,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val turns: List<TurnInstruction>,
    val provider: String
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
            if (result is RoutingOutcome.Available || mode == MapMode.ONLINE) return result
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
