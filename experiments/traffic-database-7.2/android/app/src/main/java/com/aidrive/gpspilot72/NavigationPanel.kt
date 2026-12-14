package com.aidrive.gpspilot72

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Route state is independent of map style/source. No background guidance or automatic speech. */
class NavigationPanel(private val activity: Activity,private val map: HybridMapPanel) {
    private val prefs=activity.getSharedPreferences("navigation74",0)
    private val handler=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    private val services=OnlineNavigationServices(activity.cacheDir)
    private val manager=HybridRoutingManager(services,null)
    private var mode=runCatching { MapMode.valueOf(prefs.getString("mode","AUTO")!!) }.getOrDefault(MapMode.AUTO)
    private var origin: RoutePoint? = null
    private var target: RoutePoint? = null
    private var fix: Location? = null
    private var route: RouteResult? = null
    private var tracker: NavigationProgress? = null
    private var active=false
    @Volatile private var destroyed=false
    @Volatile private var generation=0
    private var inFlight=false
    private var lastReroute=Long.MIN_VALUE/2
    private val session=File(activity.filesDir,"navigation74/session.json")
    private val banner=TextView(activity).apply {
        textSize=17f; setTextColor(Color.WHITE); setBackgroundColor(0xEE142C3C.toInt()); setPadding(dp(12),dp(8),dp(12),dp(8))
        text="Chọn điểm đến để xem tuyến ô tô"
    }
    private val start=Button(activity).apply { text="Bắt đầu thử"; isEnabled=false; setOnClickListener { begin() } }
    private val details=Button(activity).apply { text="Tuyến / cài đặt"; setOnClickListener { showMenu() } }
    private var lastProgress: NavigationProgress.State? = null
    private var lastFixNanos = -1L
    var lastRouteMillis: Long? = null
        private set
    private var completed=0
    private var reroutes=0
    private var voiceTest: VietnameseVoiceTest? = null
    private val stale=object : Runnable {
        override fun run() {
            if (destroyed) return
            if (active && (fix == null || SystemClock.elapsedRealtimeNanos()-fix!!.elapsedRealtimeNanos > 10_000_000_000L)) {
                lastProgress=null; banner.text="GPS yếu/mất GPS • tạm dừng hướng dẫn rẽ\nTuyến đang được giữ"
            }
            handler.postDelayed(this,1000)
        }
    }
    init {
        services.routingEndpoint=prefs.getString("routing",OnlineNavigationServices.DEFAULT_ROUTING)!!
        services.searchEndpoint=prefs.getString("search",OnlineNavigationServices.DEFAULT_SEARCH)!!
        services.allowed.set(mode != MapMode.OFFLINE)
        val box=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL; addView(banner) }
        val row=LinearLayout(activity).apply { addView(start,LinearLayout.LayoutParams(0,-2,1f)); addView(details,LinearLayout.LayoutParams(0,-2,1f)) }
        box.addView(row)
        map.view.addView(box,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM).apply { bottomMargin=dp(42); rightMargin=dp(6); leftMargin=dp(6) })
        map.view.addOnLayoutChangeListener { _,left,top,right,bottom,_,_,_,_ ->
            val params=box.layoutParams as FrameLayout.LayoutParams
            val margin=if (right-left > bottom-top) dp(142) else dp(6)
            if (params.rightMargin!=margin) { params.rightMargin=margin; box.layoutParams=params }
        }
        handler.post(stale)
        worker.execute {
            val restored=runCatching { val data=JSONObject(session.readText()); check(System.currentTimeMillis()-data.getLong("time") in 0..604800000); RouteSession.decode(data) }.getOrNull()
            handler.post { if (!destroyed && route == null && target == null && restored != null) accept(restored,false) }
        }
    }
    private fun dp(n: Int)=(n*activity.resources.displayMetrics.density).toInt()
    fun select(point: RoutePoint,label: String) {
        AlertDialog.Builder(activity).setTitle(label.take(120)).setMessage("Điểm OSM có thể đại diện đường/khu vực. Kiểm tra điểm dừng và lối vào.")
            .setPositiveButton("Đến đây") { _,_ -> cancelPending(); active=false; start.text="Bắt đầu thử"; target=point; map.markDestination(point); showPlan() }
            .setNeutralButton("Xuất phát từ đây") { _,_ -> cancelPending(); active=false; start.text="Bắt đầu thử"; origin=point; banner.text="Đã chọn điểm xuất phát • chọn đích" }
            .setNegativeButton("Đóng",null).show()
    }
    fun showPlan() {
        if (target==null) { map.showSearch(); return }
        val gps=freshFix()
        AlertDialog.Builder(activity).setTitle("Tuyến ô tô • $mode")
            .setMessage("${if (origin != null) "Xuất phát: điểm đã chọn" else if (gps != null) "Xuất phát: GPS hiện tại" else "Chưa có GPS đủ mới; chọn điểm xuất phát trên bản đồ/tìm kiếm"}\nĐích: điểm đã chọn\nETA theo mô hình tốc độ, không có giao thông thời gian thực.")
            .setPositiveButton("Tính tuyến") { _,_ -> request(false) }
            .setNeutralButton("Dùng GPS xuất phát") { _,_ -> origin=null; showPlan() }
            .setNegativeButton("Đóng",null).show()
    }
    private fun freshFix(): Location? = fix?.takeIf { it.hasAccuracy() && it.accuracy <= 25 && SystemClock.elapsedRealtimeNanos()-it.elapsedRealtimeNanos in 0..10_000_000_000L }
    private fun consent(action: () -> Unit) {
        val endpoint=services.routingEndpoint
        if (prefs.getString("consent_route",null)==endpoint) { action(); return }
        AlertDialog.Builder(activity).setTitle("Cho phép tính tuyến online?")
            .setMessage("Gửi tọa độ điểm xuất phát (có thể là GPS) và đích tới $endpoint. Khi bạn bắt đầu theo tuyến thử nghiệm, xác nhận lệch tuyến có thể tự gửi GPS mới và đích để tính lại, cách nhau tối thiểu 30 giây. Nhà cung cấp có thể lưu request trong log. Không gửi lịch sử/CSV. Endpoint thử nghiệm không có SLA; ETA không gồm giao thông trực tiếp.\nOSM © contributors / ODbL; FOSSGIS OSRM. Chỉ gửi khi bạn đồng ý. Có thể đổi hoặc thu hồi tại Tuyến / cài đặt.")
            .setPositiveButton("Đồng ý gửi hai điểm") { _,_ -> prefs.edit().putString("consent_route",endpoint).apply(); action() }
            .setNegativeButton("Hủy",null).show()
    }
    private fun request(reroute: Boolean) {
        val end=target ?: return
        val location=freshFix()
        val from=if (reroute) location?.let { RoutePoint(it.latitude,it.longitude) } else origin ?: location?.let { RoutePoint(it.latitude,it.longitude) }
        if (from==null) { banner.text="Chưa có GPS đủ mới • chọn điểm xuất phát"; return }
        if (mode==MapMode.OFFLINE) { banner.text="Chưa có engine/graph ô tô offline đạt kiểm chứng. Giữ tuyến hiện tại."; return }
        if (prefs.getString("consent_route",null)!=services.routingEndpoint) { if (!reroute) consent { request(false) }; return }
        generation++; val token=generation; manager.cancel(); services.allowed.set(true); inFlight=true
        val requestManager=HybridRoutingManager(services.scopedProvider(),null)
        val routingMode=mode
        banner.text=if (reroute) "Đang tính lại tuyến đường • giữ tuyến cũ" else "Đang tính tuyến ô tô…"
        worker.execute {
            if (destroyed || token!=generation) return@execute
            val started=SystemClock.elapsedRealtime()
            val outcome=requestManager.route(from,end,routingMode,true)
            val elapsed=SystemClock.elapsedRealtime()-started
            handler.post {
                if (destroyed || token!=generation) return@post
                inFlight=false; lastRouteMillis=elapsed
                if (outcome is RoutingOutcome.Available) {
                    completed++; if (reroute) reroutes++
                    accept(outcome.route,reroute)
                } else banner.text=(outcome as RoutingOutcome.Unavailable).reason
            }
        }
    }
    private fun accept(value: RouteResult,resume: Boolean) {
        route=value; target=value.geometry.last(); tracker=NavigationProgress(value); lastProgress=null
        active=resume; start.isEnabled=true; start.text=if (active) "Kết thúc" else "Bắt đầu thử"
        map.displayRoute(value,!resume)
        preview()
        val encoded=RouteSession.encode(value).toString()
        worker.execute { session.parentFile?.mkdirs(); val tmp=File(session.parentFile,"session.pending"); tmp.writeText(encoded); tmp.renameTo(session) }
    }
    private fun preview() {
        val r=route ?: return
        val shortSource=r.provider.split(" • ").take(2).joinToString(" • ")
        banner.text="${"%.1f".format(r.distanceMeters/1000)} km • ${kotlin.math.ceil(r.durationSeconds/60).toInt()} phút • $shortSource\nETA mô hình • không có traffic trực tiếp"
    }
    private fun begin() {
        if (active) { active=false; tracker=null; lastProgress=null; start.text="Bắt đầu thử"; preview(); return }
        if (route==null) return
        AlertDialog.Builder(activity).setTitle("Theo tuyến thử nghiệm")
            .setMessage("Maneuver từ engine OSRM; chưa kiểm chứng lái xe thực địa hoặc phân biệt đường khác tầng/đường song song. Chỉ theo dõi khi GPS được xác nhận. TTS tự động đang tắt. Tuân thủ biển báo thực tế.")
            .setPositiveButton("Bắt đầu thử") { _,_ ->
                active=true; origin=null; tracker=NavigationProgress(route!!); start.text="Kết thúc"
                lastFixNanos=-1L
                banner.text="Chờ GPS mới để xác nhận vị trí trên tuyến"; map.navigationFollow(true)
            }.setNegativeButton("Hủy",null).show()
    }
    fun updateLocation(value: Location?) {
        fix=value
        if (!active || value==null) return
        if (value.elapsedRealtimeNanos == lastFixNanos) return
        lastFixNanos=value.elapsedRealtimeNanos
        val state=tracker?.update(NavigationProgress.Fix(RoutePoint(value.latitude,value.longitude),if (value.hasAccuracy()) value.accuracy.toDouble() else 999.0,
            value.elapsedRealtimeNanos/1_000_000,(SystemClock.elapsedRealtimeNanos()-value.elapsedRealtimeNanos)/1_000_000,
            if (value.hasBearing()) value.bearing.toDouble() else null,if (value.hasSpeed()) value.speed.toDouble() else null)) ?: return
        lastProgress=state
        if (!state.confirmed) banner.text=state.message else {
            val arrival=java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(java.util.Date(System.currentTimeMillis()+(state.seconds*1000).toLong()))
            banner.text="${state.turn?.text ?: state.message} • ${state.toTurn.toInt()} m\n${state.turn?.roadName.orEmpty()}\n${"%.1f".format(state.remaining/1000)} km • ${kotlin.math.ceil(state.seconds/60).toInt()} phút • đến ~$arrival\nETA mô hình • TTS tắt"
        }
        if (state.reroute && !inFlight && SystemClock.elapsedRealtime()-lastReroute >= 30_000) {
            lastReroute=SystemClock.elapsedRealtime(); request(true)
        }
    }
    fun showMenu() {
        val labels=arrayOf("Chọn đích / tính tuyến","Nguồn định tuyến: $mode","Các bước và tuyến khác","Cấu hình endpoint HTTPS","Thu hồi đồng ý online","Hủy tuyến","Thử giọng Việt (không tự dẫn đường)")
        AlertDialog.Builder(activity).setTitle("Định tuyến • độc lập nguồn bản đồ").setItems(labels) { _,i -> when(i) {
            0 -> showPlan()
            1 -> AlertDialog.Builder(activity).setTitle("Nguồn định tuyến").setSingleChoiceItems(MapMode.entries.map { it.name }.toTypedArray(),mode.ordinal) { d,n -> setMode(MapMode.entries[n]); d.dismiss() }.show()
            2 -> showSteps()
            3 -> endpoints()
            4 -> { prefs.edit().remove("consent_route").remove("consent_search").apply(); cancelPending(); banner.text="Đã thu hồi đồng ý; tuyến được giữ tại máy" }
            5 -> clear()
            6 -> { voiceTest?.close(); voiceTest=VietnameseVoiceTest(activity).also { it.show() } }
        } }.setNegativeButton("Đóng",null).show()
    }
    fun setMode(value: MapMode) {
        mode=value; prefs.edit().putString("mode",value.name).apply(); cancelPending(); services.allowed.set(value!=MapMode.OFFLINE)
        if (value==MapMode.OFFLINE) banner.text="Định tuyến OFFLINE • chưa có graph đạt kiểm chứng\nTuyến đã tính vẫn hiển thị tại máy"
    }
    private fun showSteps() {
        val r=route ?: return
        val all=listOf(r)+r.alternatives
        AlertDialog.Builder(activity).setTitle("Tuyến OSRM • không có traffic trực tiếp").setItems(all.mapIndexed { i,v -> "Tuyến ${i+1} • ${"%.1f".format(v.distanceMeters/1000)} km • ${kotlin.math.ceil(v.durationSeconds/60).toInt()} phút" }.toTypedArray()) { _,i ->
            val chosen=all[i]
            AlertDialog.Builder(activity).setTitle("Maneuver do engine trả về").setItems(chosen.turns.map { "${it.text} • ${it.roadName} • ${it.distanceMeters.toInt()} m" }.toTypedArray(),null)
                .setPositiveButton("Chọn tuyến này") { _,_ -> accept(chosen,false) }.setNegativeButton("Đóng",null).show()
        }.setNegativeButton("Đóng",null).show()
    }
    private fun endpoints() {
        val box=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
        val routing=EditText(activity).apply { setText(services.routingEndpoint); hint="OSRM base HTTPS" }; box.addView(routing)
        val search=EditText(activity).apply { setText(services.searchEndpoint); hint="Nominatim base HTTPS" }; box.addView(search)
        AlertDialog.Builder(activity).setTitle("Endpoint tự host / thử nghiệm").setView(box).setPositiveButton("Lưu") { _,_ ->
            runCatching {
                val r=OnlineNavigationServices.validatedEndpoint(routing.text.toString()); val s=OnlineNavigationServices.validatedEndpoint(search.text.toString())
                cancelPending(); services.routingEndpoint=r; services.searchEndpoint=s
                prefs.edit().putString("routing",r).putString("search",s).remove("consent_route").remove("consent_search").apply()
            }.onFailure { banner.text="Endpoint cần HTTPS, không chứa token/tài khoản/query" }
        }.setNegativeButton("Hủy",null).show()
    }
    fun onlineSearch() {
        if (mode==MapMode.OFFLINE) { banner.text="Định tuyến/tìm kiếm OFFLINE • dùng chỉ mục cục bộ"; return }
        val input=EditText(activity).apply { hint="Tên đường, POI hoặc địa chỉ ở Việt Nam"; setSingleLine() }
        AlertDialog.Builder(activity).setTitle("Tìm online • bấm để gửi").setMessage("Nominatim/OSM © contributors • ODbL. Chỉ gửi từ khóa, không gửi GPS làm bias. Kết quả có thể là điểm đại diện. Không nhập địa chỉ/dữ liệu riêng tư. Không autocomplete; cache 7 ngày, tối đa 1 yêu cầu/1,5 giây trên ứng dụng thử nghiệm một thiết bị.")
            .setView(input).setPositiveButton("Tìm online") { _,_ ->
                val query=input.text.toString().trim().take(160)
                if (query.length<2) return@setPositiveButton
                val searchAction={ executeSearch(query) }
                if (prefs.getString("consent_search",null)==services.searchEndpoint) searchAction() else
                    AlertDialog.Builder(activity).setTitle("Cho phép gửi từ khóa?").setMessage("Gửi từ khóa tới ${services.searchEndpoint}; nhà cung cấp thấy IP và có thể lưu truy vấn. Không gửi GPS, CSV hoặc lịch sử. Chính sách: https://operations.osmfoundation.org/policies/nominatim/")
                        .setPositiveButton("Đồng ý tìm online") { _,_ -> prefs.edit().putString("consent_search",services.searchEndpoint).apply(); searchAction() }.setNegativeButton("Hủy",null).show()
            }.setNegativeButton("Hủy",null).show()
    }
    private fun executeSearch(query: String) {
        cancelPending(); services.allowed.set(mode!=MapMode.OFFLINE); val token=generation
        val serviceToken=services.ticket()
        banner.text="Đang tìm online…"
        worker.execute {
            if (destroyed || token!=generation) return@execute
            val found=runCatching { services.search(query,serviceToken) }
            handler.post {
                if (destroyed || token!=generation) return@post
                val hits=found.getOrNull()
                if (hits.isNullOrEmpty()) { banner.text=if (found.isFailure) "Tìm online thất bại • có thể dùng tìm offline" else "Không tìm thấy kết quả online"; return@post }
                AlertDialog.Builder(activity).setTitle("Nominatim / OSM • điểm đại diện").setItems(hits.map { it.label }.toTypedArray()) { _,i ->
                    val hit=hits[i]; map.rememberOnlinePlace(hit.point,hit.label,query); select(hit.point,hit.label)
                }.setNegativeButton("Đóng",null).show()
            }
        }
    }
    private fun cancelPending() { generation++; services.allowed.set(false); manager.cancel(); inFlight=false }
    fun clear() { cancelPending(); active=false; route=null; target=null; origin=null; tracker=null; lastProgress=null; map.displayRoute(null,false); start.isEnabled=false; start.text="Bắt đầu thử"; banner.text="Đã hủy tuyến"; worker.execute { session.delete() } }
    fun onStop() { voiceTest?.close(); voiceTest=null; cancelPending(); if (active) { active=false; start.text="Bắt đầu thử"; banner.text="Đã tạm dừng theo tuyến • bấm Bắt đầu thử để tiếp tục" } }
    fun onDestroy() { destroyed=true; voiceTest?.close(); services.close(); handler.removeCallbacksAndMessages(null); worker.shutdown() }
    fun diagnostics(): JSONObject = JSONObject().put("routing_mode",mode.name).put("route_present",route!=null).put("active",active)
        .put("last_route_ms",lastRouteMillis ?: JSONObject.NULL).put("completed_routes",completed).put("reroutes",reroutes)
        .put("routing_search_http_requests",services.requests).put("progress_confirmed",lastProgress?.confirmed==true).put("automatic_tts",false)
}

/** Private local route snapshot. Never included in diagnostics, reports, or git. Restore is preview-only. */
object RouteSession {
    fun encode(r: RouteResult): JSONObject = JSONObject().put("time",System.currentTimeMillis()).put("id",r.id).put("provider",r.provider)
        .put("distance",r.distanceMeters).put("duration",r.durationSeconds)
        .put("geometry",JSONArray(r.geometry.map { JSONArray(listOf(it.latitude,it.longitude)) }))
        .put("turns",JSONArray(r.turns.map { JSONObject().put("distance",it.distanceMeters).put("text",it.text).put("maneuver",it.maneuver).put("offset",it.offsetMeters).put("road",it.roadName).put("index",it.geometryIndex) }))
        .put("durations",JSONArray(r.stepDurations.map { JSONArray(listOf(it.first,it.second)) }))
    fun decode(o: JSONObject): RouteResult {
        val g=o.getJSONArray("geometry"); require(g.length() in 2..150000)
        val geometry=(0 until g.length()).map { val p=g.getJSONArray(it); RoutePoint(p.getDouble(0),p.getDouble(1)) }
        val raw=o.getJSONArray("turns"); val turns=(0 until raw.length()).map { val t=raw.getJSONObject(it); TurnInstruction(t.getDouble("distance"),t.getString("text"),t.getString("maneuver"),t.getDouble("offset"),t.getString("road"),geometryIndex=t.getInt("index")) }
        val d=o.getJSONArray("durations"); val durations=(0 until d.length()).map { val a=d.getJSONArray(it); a.getDouble(0) to a.getDouble(1) }
        val distance=o.getDouble("distance"); val duration=o.getDouble("duration"); require(distance.isFinite() && distance>0 && duration.isFinite() && duration>0)
        return RouteResult(o.getString("id"),geometry,distance,duration,turns,o.getString("provider"),stepDurations=durations)
    }
}
