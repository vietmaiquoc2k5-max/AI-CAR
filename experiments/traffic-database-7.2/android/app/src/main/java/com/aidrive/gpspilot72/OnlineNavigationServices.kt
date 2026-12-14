package com.aidrive.gpspilot72

import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Single-device internal evaluation. Public endpoint budgets are per application, not per user. */
class OnlineNavigationServices(private val cacheDir: File) : OnlineRoutingProvider {
    data class Place(val label: String, val point: RoutePoint, val kind: String)
    var routingEndpoint = DEFAULT_ROUTING
    var searchEndpoint = DEFAULT_SEARCH
    val allowed = AtomicBoolean(false)
    @Volatile private var call: Call? = null
    @Volatile private var generation = 0L
    var lastMillis: Long? = null
        private set
    var requests = 0L
        private set
    private val http = OkHttpClient.Builder().connectTimeout(8,TimeUnit.SECONDS).readTimeout(18,TimeUnit.SECONDS)
        .callTimeout(25,TimeUnit.SECONDS).retryOnConnectionFailure(false).followRedirects(false).build()
    private val cache = File(cacheDir,"geocoder-cache-v1.json")
    private fun get(url: String, token: Long, route: Boolean): JSONObject {
        check(allowed.get() && token == generation) { "Yêu cầu đã hủy hoặc nguồn OFFLINE" }
        synchronized(budgetLock) {
            val next = if (route) routeNext else searchNext
            val delay=next-System.nanoTime()/1_000_000
            if (delay > 0) Thread.sleep(delay)
            val now=System.nanoTime()/1_000_000
            if (route) routeNext=now+1500 else searchNext=now+1500
        }
        check(allowed.get() && token == generation) { "Yêu cầu đã hủy" }
        val request = Request.Builder().url(url).header("User-Agent",USER_AGENT).header("Accept","application/json").build()
        val started=System.nanoTime()
        val pending=http.newCall(request); call=pending
        if (!allowed.get() || token != generation) { pending.cancel(); error("Yêu cầu đã hủy") }
        requests++
        return try {
            pending.execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}; không tự thử lại")
                val body=response.body ?: throw IOException("Phản hồi trống")
                val source=body.source(); source.request(MAX_RESPONSE+1)
                val bytes=source.buffer.readByteArray()
                check(bytes.size <= MAX_RESPONSE) { "Phản hồi quá lớn" }
                check(allowed.get() && token == generation) { "Kết quả đã hủy" }
                val text=bytes.toString(Charsets.UTF_8)
                if (text.trimStart().startsWith("[")) JSONObject().put("results",JSONArray(text)) else JSONObject(text)
            }
        } finally { lastMillis=(System.nanoTime()-started)/1_000_000; if (call === pending) call=null }
    }
    fun ticket(): Long = generation
    fun scopedProvider(): OnlineRoutingProvider {
        val token=generation
        return object: OnlineRoutingProvider {
            override fun route(start: RoutePoint,end: RoutePoint)=routeWithTicket(start,end,token)
            override fun cancel() { this@OnlineNavigationServices.cancel() }
        }
    }
    override fun route(start: RoutePoint,end: RoutePoint): RoutingOutcome = routeWithTicket(start,end,generation)
    private fun routeWithTicket(start: RoutePoint,end: RoutePoint,token: Long): RoutingOutcome = try {
        val base=validatedEndpoint(routingEndpoint)
        val pair="${start.longitude},${start.latitude};${end.longitude},${end.latitude}"
        val url=base.trimEnd('/')+"/route/v1/driving/$pair?steps=true&overview=full&geometries=geojson&alternatives=true&radiuses=75;75&generate_hints=false"
        val label="ONLINE • OSRM • "+base.toHttpUrl().host
        val parsed=parseRoutes(get(url,token,true),start,end)
        RoutingOutcome.Available(parsed.copy(provider=label,alternatives=parsed.alternatives.map { it.copy(provider=label) }))
    } catch (_: Exception) { RoutingOutcome.Unavailable("Không tính được tuyến online. Kiểm tra mạng/endpoint; tuyến hiện tại được giữ.") }
    fun search(query: String,token: Long = generation): List<Place> {
        check(allowed.get() && token==generation) { "Chưa đồng ý, đã hủy hoặc đang OFFLINE" }
        val q=query.trim().take(160); require(q.length >= 2)
        val endpoint=validatedEndpoint(searchEndpoint)
        val key=endpoint+"|"+q.lowercase()
        val now=System.currentTimeMillis()
        val data=runCatching { JSONObject(cache.readText()) }.getOrDefault(JSONObject())
        val old=data.optJSONObject(key)
        val result=if (old != null && now-old.optLong("time") in 0..604800000) old.getJSONArray("results") else {
            val url=(endpoint.trimEnd('/')+"/search").toHttpUrl().newBuilder().addQueryParameter("q",q)
                .addQueryParameter("format","jsonv2").addQueryParameter("countrycodes","vn")
                .addQueryParameter("addressdetails","1").addQueryParameter("limit","10").addQueryParameter("accept-language","vi,en").build()
            val values=get(url.toString(),token,false).getJSONArray("results")
            if (data.length() >= 50) data.remove(data.keys().next())
            data.put(key,JSONObject().put("time",now).put("results",values))
            cache.parentFile?.mkdirs(); cache.writeText(data.toString()); values
        }
        return (0 until result.length()).map { i ->
            val o=result.getJSONObject(i)
            Place(o.getString("display_name"),RoutePoint(o.getString("lat").toDouble(),o.getString("lon").toDouble()),o.optString("type","địa điểm"))
        }
    }
    override fun cancel() { generation++; call?.cancel() }
    fun close() { allowed.set(false); cancel(); http.dispatcher.cancelAll(); http.connectionPool.evictAll() }
    companion object {
        const val DEFAULT_ROUTING="https://routing.openstreetmap.de/routed-car"
        const val DEFAULT_SEARCH="https://nominatim.openstreetmap.org"
        const val USER_AGENT="AI-CAR-GPSPilot/7.4 (internal evaluation; https://github.com/vietmaiquoc2k5-max/AI-CAR)"
        private const val MAX_RESPONSE=8L*1024*1024
        private val budgetLock=Any()
        private var routeNext=0L
        private var searchNext=0L
        fun validatedEndpoint(value: String): String {
            val url=value.trim().toHttpUrl()
            require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null)
            return url.toString().trimEnd('/')
        }
        fun parseRoutes(data: JSONObject,start: RoutePoint,end: RoutePoint): RouteResult {
            require(data.optString("code") == "Ok")
            val waypoints=data.getJSONArray("waypoints")
            require(waypoints.length()==2)
            for ((i,p) in listOf(start,end).withIndex()) {
                val c=waypoints.getJSONObject(i).getJSONArray("location")
                require(NavigationProgress.distance(p,RoutePoint(c.getDouble(1),c.getDouble(0))) <= 100)
            }
            val routes=data.getJSONArray("routes"); require(routes.length() in 1..10)
            val parsed=(0 until routes.length()).map { i -> parseRoute(routes.getJSONObject(i)) }
            return parsed.first().copy(alternatives=parsed.drop(1))
        }
        private fun parseRoute(o: JSONObject): RouteResult {
            val distance=o.getDouble("distance"); val duration=o.getDouble("duration")
            require(distance.isFinite() && duration.isFinite() && distance > 1 && duration > 0)
            val raw=o.getJSONObject("geometry"); require(raw.getString("type")=="LineString")
            val c=raw.getJSONArray("coordinates"); require(c.length() in 2..150000)
            val geometry=(0 until c.length()).map { val p=c.getJSONArray(it); RoutePoint(p.getDouble(1),p.getDouble(0)) }
            val offsets=geometry.zipWithNext { a,b -> NavigationProgress.distance(a,b) }.runningFold(0.0) { a,b -> a+b }
            require(offsets.last() > 1 && kotlin.math.abs(offsets.last()-distance) < maxOf(100.0,distance*0.2))
            val instructions=mutableListOf<TurnInstruction>(); val durations=mutableListOf<Double>(); var previous=0
            val legs=o.getJSONArray("legs"); require(legs.length()==1)
            val steps=legs.getJSONObject(0).getJSONArray("steps"); require(steps.length() in 2..10000)
            for (i in 0 until steps.length()) {
                val s=steps.getJSONObject(i); val m=s.getJSONObject("maneuver"); val loc=m.getJSONArray("location")
                val point=RoutePoint(loc.getDouble(1),loc.getDouble(0))
                // Match to actual engine step geometry start, monotonically; never derive turns from shape.
                val index=(previous until geometry.size).minBy { NavigationProgress.distance(point,geometry[it]) }
                require(NavigationProgress.distance(point,geometry[index]) < 15)
                previous=index
                val type=m.getString("type"); val modifier=m.optString("modifier"); val road=s.optString("name")
                val exit=if (m.has("exit")) m.getInt("exit") else null
                val secs=s.getDouble("duration"); val meters=s.getDouble("distance")
                require(secs.isFinite() && meters.isFinite() && secs >= 0 && meters >= 0)
                instructions += TurnInstruction(meters,instruction(type,modifier,exit),"$type/$modifier",offsets[index],road,exit,point,index)
                durations+=secs
            }
            val segments=instructions.indices.map { i ->
                val next=instructions.getOrNull(i+1)?.offsetMeters ?: offsets.last()
                (next-instructions[i].offsetMeters).coerceAtLeast(0.0) to durations[i]
            }
            return RouteResult(UUID.randomUUID().toString(),geometry,distance,duration,instructions,"ONLINE • OSRM/FOSSGIS",stepDurations=segments)
        }
        fun instruction(type: String,modifier: String,exit: Int?): String {
            val direction=when (modifier) { "left" -> "trái"; "right" -> "phải"; "slight left" -> "chếch trái"; "slight right" -> "chếch phải"; "sharp left" -> "ngoặt trái"; "sharp right" -> "ngoặt phải"; "straight" -> "thẳng"; "uturn" -> "quay đầu theo tuyến"; else -> "" }
            return when (type) {
                "depart" -> "Bắt đầu theo tuyến"
                "arrive" -> "Đến điểm đích"
                "roundabout", "rotary" -> "Vào vòng xuyến"+if (exit != null) ", lối ra $exit" else ""
                "exit roundabout", "exit rotary" -> "Ra khỏi vòng xuyến $direction"
                "merge" -> "Nhập làn $direction"
                "on ramp" -> "Vào đường nhánh $direction"
                "off ramp" -> "Ra đường nhánh $direction"
                "fork" -> "Giữ nhánh $direction"
                "end of road", "turn" -> if (modifier=="uturn") "Quay đầu theo tuyến • kiểm tra biển báo" else "Rẽ $direction"
                "continue", "new name", "notification" -> "Tiếp tục $direction"
                else -> "Theo hướng tuyến • $type $direction"
            }
        }
    }
}
