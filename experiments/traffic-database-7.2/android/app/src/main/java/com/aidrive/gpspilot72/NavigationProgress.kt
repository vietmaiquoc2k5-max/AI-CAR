package com.aidrive.gpspilot72

import kotlin.math.*

/** Conservative geometric tracking, NOT lane/level map matching. All time inputs are monotonic. */
class NavigationProgress(private val route: RouteResult) {
    data class Fix(val point: RoutePoint, val accuracy: Double, val timeMillis: Long, val ageMillis: Long,
                   val bearing: Double? = null, val speed: Double? = null)
    data class State(val confirmed: Boolean, val message: String, val progress: Double = 0.0,
                     val remaining: Double = 0.0, val seconds: Double = 0.0,
                     val turn: TurnInstruction? = null, val toTurn: Double = 0.0, val reroute: Boolean = false)
    private val lengths = route.geometry.zipWithNext { a,b -> distance(a,b) }
    private val offsets = lengths.runningFold(0.0) { a,b -> a+b }
    private var lastTime = -1L
    private var progress = 0.0
    private var candidate = 0.0
    private var good = 0
    private var off = 0
    private var offSince = 0L
    private var lastOffPoint: RoutePoint? = null
    private var offTravel = 0.0
    private var cooldown = Long.MIN_VALUE/2
    private var acquired = false
    fun update(fix: Fix): State {
        if (fix.ageMillis !in 0..10_000 || !fix.accuracy.isFinite() || fix.accuracy !in 0.0..25.0 || fix.timeMillis <= lastTime) {
            good=0; off=0; offTravel=0.0; lastOffPoint=null
            return State(false,"GPS yếu/cũ • tạm dừng hướng dẫn",progress)
        }
        if (lastTime >= 0 && fix.timeMillis-lastTime > 8_000) {
            acquired=false; good=0; off=0; offTravel=0.0; lastOffPoint=null
        }
        val dt = if (lastTime < 0) 0.0 else (fix.timeMillis-lastTime)/1000.0
        lastTime = fix.timeMillis
        val projections = ArrayList<Projection>()
        val scale = cos(Math.toRadians(fix.point.latitude))
        val longitudeMargin=0.003/scale.coerceAtLeast(0.05)
        for (i in 0 until route.geometry.lastIndex) {
            val a=route.geometry[i]; val b=route.geometry[i+1]
            if (fix.point.latitude < min(a.latitude,b.latitude)-0.003 || fix.point.latitude > max(a.latitude,b.latitude)+0.003 ||
                fix.point.longitude < min(a.longitude,b.longitude)-longitudeMargin || fix.point.longitude > max(a.longitude,b.longitude)+longitudeMargin) continue
            val bx = Math.toRadians(b.longitude-a.longitude)*6371000*scale
            val by = Math.toRadians(b.latitude-a.latitude)*6371000
            val px = Math.toRadians(fix.point.longitude-a.longitude)*6371000*scale
            val py = Math.toRadians(fix.point.latitude-a.latitude)*6371000
            val t = if (bx*bx+by*by < 0.01) 0.0 else ((px*bx+py*by)/(bx*bx+by*by)).coerceIn(0.0,1.0)
            val heading = (Math.toDegrees(atan2(bx,by))+360)%360
            projections.add(Projection(hypot(px-bx*t,py-by*t),offsets[i]+lengths[i]*t,heading))
        }
        val near = projections.filter { it.distance <= max(15.0,fix.accuracy*1.5) }
        val compatible = near.filter { p ->
            (!acquired || p.offset in (progress-35.0)..(progress+max(80.0,dt*45))) &&
                (fix.bearing == null || (fix.speed ?: 0.0) < 2.0 || angle(p.heading,fix.bearing) < 65)
        }.sortedBy { it.distance }
        if (compatible.isNotEmpty()) {
            val p = compatible.first()
            if (compatible.any { abs(it.offset-p.offset) > 80 && it.distance <= p.distance+max(5.0,fix.accuracy) }) {
                good=0; off=0
                return State(false,"Vị trí tuyến chưa rõ • nút giao/đường song song",progress)
            }
            off=0; offTravel=0.0; lastOffPoint=null
            good = if (abs(candidate-p.offset) < max(70.0,dt*45)) good+1 else 1
            candidate=p.offset
            if (good < 2) return State(false,"Đang xác nhận vị trí trên tuyến",progress)
            acquired=true; progress=max(progress,p.offset)
            val fraction = if (offsets.last() > 0) (progress/offsets.last()).coerceIn(0.0,1.0) else 0.0
            val turn = route.turns.firstOrNull { it.offsetMeters >= progress+3 }
            val remaining = route.distanceMeters*(1-fraction)
            return State(true,if (remaining < 20 && distance(fix.point,route.geometry.last()) < 25) "Đã đến gần đích • kiểm tra điểm dừng" else "Theo tuyến • thử nghiệm",progress,
                remaining,remainingSeconds(progress),turn,max(0.0,(turn?.offsetMeters ?: progress)-progress))
        }
        good=0
        // A close parallel road / wrong heading alone is ambiguous, never enough to reroute.
        val minimum = projections.minOfOrNull { it.distance } ?: Double.POSITIVE_INFINITY
        if (minimum > max(40.0,fix.accuracy*2.5) && (fix.speed ?: 0.0) >= 2.0 && acquired) {
            if (off == 0) { offSince=fix.timeMillis; offTravel=0.0 }
            lastOffPoint?.let { offTravel += distance(it,fix.point) }; lastOffPoint=fix.point; off++
            if (off >= 3 && fix.timeMillis-offSince >= 8_000 && offTravel >= 20 && fix.timeMillis-cooldown >= 30_000) {
                cooldown=fix.timeMillis; off=0
                return State(false,"Đang tính lại tuyến đường",progress,reroute=true)
            }
        } else { off=0; offTravel=0.0; lastOffPoint=null }
        return State(false,"Chưa xác nhận vị trí trên tuyến • giữ tuyến hiện tại",progress)
    }
    private fun remainingSeconds(at: Double): Double {
        if (route.stepDurations.isEmpty()) return route.durationSeconds*(1-at/offsets.last().coerceAtLeast(1.0)).coerceIn(0.0,1.0)
        var sum=0.0
        route.stepDurations.forEachIndexed { i,(distance,duration) ->
            val from=route.turns.getOrNull(i)?.offsetMeters ?: 0.0
            sum += duration*(1-(at-from)/distance.coerceAtLeast(0.01)).coerceIn(0.0,1.0)
        }
        return sum
    }
    private data class Projection(val distance: Double,val offset: Double,val heading: Double)
    companion object {
        fun angle(a: Double,b: Double): Double = abs((a-b+540)%360-180)
        fun distance(a: RoutePoint,b: RoutePoint): Double {
            val x=sin(Math.toRadians(b.latitude-a.latitude)/2).pow(2)+cos(Math.toRadians(a.latitude))*cos(Math.toRadians(b.latitude))*sin(Math.toRadians(b.longitude-a.longitude)/2).pow(2)
            return 12742000*asin(sqrt(x.coerceIn(0.0,1.0)))
        }
    }
}
