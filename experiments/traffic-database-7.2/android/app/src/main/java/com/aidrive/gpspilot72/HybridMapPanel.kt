package com.aidrive.gpspilot72

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.location.Location
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.LineString
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Map rendering and network state are independent of the GPS subscription and trip logger. */
class HybridMapPanel(private val activity: Activity, saved: Bundle?) {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val preferences = activity.getSharedPreferences("hybrid", Context.MODE_PRIVATE)
    private val policy = HybridPolicy().apply {
        mode = runCatching { MapMode.valueOf(preferences.getString("mode", "AUTO")!!) }.getOrDefault(MapMode.AUTO)
    }
    private val externalAllowed = AtomicBoolean(policy.mode != MapMode.OFFLINE)
    val externalRequests = AtomicLong(0)
    private val store = MapPackageStore(activity.applicationContext)
    private var packages: List<MapPackageStore.Installed> = emptyList()
    private var selected: MapPackageStore.Installed? = null
    private var loadedKey = ""
    private var map: MapLibreMap? = null
    private var source = MapSource.UNAVAILABLE
    private var serviceHealthy = false
    private var probing = false
    private var nextProbe = 0L
    private var failures = 0
    private var started = false
    private var destroyed = false
    private var dark = preferences.getBoolean("dark", false)
    private var follow = true
    private var headingUp = false
    private var location: Location? = null
    private var lastCenteredFix = -1L
    private var firstGpsCenter = true
    private var initialRegionView = saved == null
    private var styleReady = false
    private var renderedFrames = 0L
    private var mapLoadMillis: Long? = null
    private var loadStarted = 0L
    private var packageMessage = "Đang chuẩn bị bản đồ offline"
    private var destination: LatLng? = null
    private var currentRoute: RouteResult? = null
    val navigation: NavigationPanel
    private var searchGeneration = 0
    private var lastSearchMillis: Long? = null
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS).retryOnConnectionFailure(false).addInterceptor { chain ->
            if (!externalAllowed.get()) throw IOException("Offline mode blocks HTTP")
            externalRequests.incrementAndGet()
            try {
                val response = chain.proceed(chain.request().newBuilder().header("User-Agent", "AI-CAR-GPSPilot/7.3 (internal evaluation)").build())
                if (!response.isSuccessful && response.code >= 500) handler.post { failedService() }
                response
            } catch (e: IOException) {
                if (externalAllowed.get()) handler.post { failedService() }
                throw e
            }
        }.build()
    val view = FrameLayout(activity)
    val mapView: MapView
    private val status = TextView(activity)
    private val modeButton = Button(activity)
    private val followButton = Button(activity)
    private val headingButton = Button(activity)
    private val tick = object : Runnable {
        override fun run() {
            if (!started || destroyed) return
            evaluate(); handler.postDelayed(this, 1_000)
        }
    }
    private fun dp(n: Int) = (activity.resources.displayMetrics.density * n).toInt()
    init {
        MapLibre.getInstance(activity)
        HttpRequestUtil.setOkHttpClient(http)
        HttpRequestUtil.setLogEnabled(false)
        // A request interceptor enforces OFFLINE even if native connectivity changes.
        MapLibre.setConnected(externalAllowed.get())
        mapView = MapView(activity)
        mapView.onCreate(saved?.getBundle("map_state"))
        view.addView(mapView, FrameLayout.LayoutParams(-1, -1))
        status.setTextColor(Color.WHITE); status.textSize = 13f
        status.setBackgroundColor(0xDD142C3C.toInt()); status.setPadding(dp(12),dp(5),dp(12),dp(5))
        view.addView(status, FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        val controls = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun button(label: String, action: () -> Unit): Button = Button(activity).apply {
            text = label; textSize = 12f; minHeight = dp(48); setOnClickListener { action() }; controls.addView(this)
        }
        button("+ Zoom") { map?.animateCamera(CameraUpdateFactory.zoomIn()) }
        button("− Zoom") { map?.animateCamera(CameraUpdateFactory.zoomOut()) }
        followButton.text = "Theo xe: BẬT"; followButton.textSize = 12f
        followButton.setOnClickListener { follow = !follow; refreshFollow(); center() }; controls.addView(followButton)
        button("Về vị trí xe") { follow = true; refreshFollow(); center() }
        headingButton.text = "Bắc ở trên"; headingButton.textSize = 12f
        headingButton.setOnClickListener { headingUp = !headingUp; headingButton.text = if (headingUp) "Hướng xe ở trên" else "Bắc ở trên"; center() }; controls.addView(headingButton)
        button("Sáng / Tối") { dark = !dark; preferences.edit().putBoolean("dark", dark).apply(); loadedKey = ""; evaluate() }
        modeButton.textSize = 12f
        modeButton.setOnClickListener {
            AlertDialog.Builder(activity).setTitle("Nguồn bản đồ").setSingleChoiceItems(MapMode.entries.map { it.name }.toTypedArray(), policy.mode.ordinal) { dialog, index ->
                setMode(MapMode.entries[index]); dialog.dismiss()
            }.setNegativeButton("Đóng",null).show()
        }
        controls.addView(modeButton)
        button("Gói offline") { showPackages() }
        button("Tuyến ô tô") { navigation.showMenu() }
        button("34 tỉnh/thành") {
            val entries = RegionCatalogue.provinces.entries.toList()
            val labels = entries.map { (code,name) ->
                val count = packages.count { it.meta.optString("admin_code") == code }
                "$code • $name • " + if (count == 0) "chưa có gói" else "$count gói • xem phạm vi"
            }
            AlertDialog.Builder(activity).setTitle("Danh mục 34 tỉnh/thành").setItems(labels.toTypedArray()) { _, _ -> showPackages() }
                .setNegativeButton("Đóng",null).show()
        }
        val advanced = (4 until controls.childCount).map { controls.getChildAt(it) }
        advanced.forEach { it.visibility = android.view.View.GONE }
        var expanded = false
        button("Bản đồ / nguồn") {
            expanded = !expanded
            advanced.forEach { it.visibility = if (expanded) android.view.View.VISIBLE else android.view.View.GONE }
        }
        val controlScroll = android.widget.ScrollView(activity).apply { addView(controls) }
        view.addView(controlScroll, FrameLayout.LayoutParams(dp(138),-1,Gravity.END).apply { topMargin = dp(40); bottomMargin = dp(40) })
        status.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val params = controlScroll.layoutParams as FrameLayout.LayoutParams
            val margin = bottom-top+dp(8)
            if (params.topMargin != margin) { params.topMargin = margin; controlScroll.layoutParams = params }
        }
        val attribution = TextView(activity).apply {
            text = android.text.Html.fromHtml("<a href='https://www.openstreetmap.org/copyright'>© OpenStreetMap contributors</a> · <a href='https://openmaptiles.org/'>© OpenMapTiles</a> · <a href='https://openfreemap.org/'>OpenFreeMap</a><br><a href='https://opendatacommons.org/licenses/odbl/1-0/'>ODbL 1.0</a> · <a href='https://www.openstreetmap.org/fixthemap'>Sửa bản đồ</a> · <a href='https://routing.openstreetmap.de/about.html'>OSRM/FOSSGIS</a>",android.text.Html.FROM_HTML_MODE_LEGACY)
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
            setLinkTextColor(Color.WHITE)
            textSize = 10f; setTextColor(Color.WHITE); setBackgroundColor(0xDD142C3C.toInt())
        }
        view.addView(attribution, FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        navigation = NavigationPanel(activity,this)
        if (!preferences.getBoolean("privacy_seen", false)) {
            AlertDialog.Builder(activity).setTitle("Bản đồ Hybrid")
                .setMessage("AUTO dùng OpenFreeMap khi có mạng. Dịch vụ nhận vùng bản đồ bạn đang xem để trả tile, có thể trùng vị trí xe khi bật theo xe. GPS và hành trình được xử lý, lưu tại máy; không tải hành trình lên mạng. OFFLINE bản đồ chặn HTTP bản đồ và chỉ dùng gói đã cài. Định tuyến/tìm online có nguồn riêng và cần đồng ý trước khi gửi.")
                .setPositiveButton("Đã hiểu") { _, _ -> preferences.edit().putBoolean("privacy_seen",true).apply() }
                .setNegativeButton("Dùng OFFLINE") { _, _ -> preferences.edit().putBoolean("privacy_seen",true).apply(); setMode(MapMode.OFFLINE) }.show()
        }
        mapView.addOnDidFailLoadingMapListener { if (source == MapSource.ONLINE) failedService() }
        mapView.addOnDidFinishRenderingFrameListener { _, _, _ -> renderedFrames++ }
        mapView.getMapAsync { ready ->
            if (destroyed) return@getMapAsync
            map = ready
            ready.uiSettings.isAttributionEnabled = false
            ready.uiSettings.isLogoEnabled = false
            ready.addOnCameraIdleListener { evaluate() }
            ready.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) { follow = false; initialRegionView = false; refreshFollow() }
            }
            ready.addOnMapLongClickListener { point ->
                destination = point
                AlertDialog.Builder(activity).setTitle("Điểm đã chọn")
                    .setPositiveButton("Chọn cho tuyến") { _, _ -> navigation.select(RoutePoint(point.latitude,point.longitude),"Điểm trên bản đồ") }
                    .setNeutralButton("Lưu yêu thích") { _, _ -> savePlace(point) }.setNegativeButton("Đóng",null).show()
                true
            }
            if (saved == null) ready.cameraPosition = CameraPosition.Builder().target(LatLng(16.0,106.0)).zoom(4.5).build()
            evaluate()
        }
        worker.execute {
            runCatching { store.installBundled() }.onFailure { packageMessage = "Chưa có gói bản đồ offline • có thể nhập ZIP" }
            reloadPackages()
        }
    }
    private fun networkAvailable(): Boolean {
        val manager = activity.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork)
        return capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }
    private fun failedService() {
        if (destroyed || policy.mode == MapMode.OFFLINE) return
        serviceHealthy = false
        // Bounded retry rate, no immediate retry loop on every tile failure.
        nextProbe = maxOf(nextProbe, SystemClock.elapsedRealtime() + 30_000)
    }
    fun setMode(mode: MapMode) {
        policy.mode = mode; preferences.edit().putString("mode",mode.name).apply()
        externalAllowed.set(mode != MapMode.OFFLINE)
        if (mode == MapMode.OFFLINE) http.dispatcher.cancelAll()
        MapLibre.setConnected(mode != MapMode.OFFLINE)
        if (mode != MapMode.OFFLINE) nextProbe = 0
        evaluate()
    }
    private fun probe(now: Long) {
        if (probing || now < nextProbe || policy.mode == MapMode.OFFLINE || !networkAvailable()) return
        probing = true; nextProbe = now + 60_000
        worker.execute {
            val success = runCatching {
                http.newCall(Request.Builder().url("https://tiles.openfreemap.org/styles/liberty").build()).execute().use { response ->
                    response.isSuccessful && JSONObject(response.body!!.string()).getInt("version") == 8
                }
            }.getOrDefault(false)
            handler.post {
                probing = false
                if (!destroyed && policy.mode != MapMode.OFFLINE) {
                    serviceHealthy = success
                    failures = if (success) 0 else failures + 1
                    nextProbe = SystemClock.elapsedRealtime() + if (success) 60_000 else if (failures < 3) 30_000 else 120_000
                    evaluate()
                }
            }
        }
    }
    private fun evaluate() {
        if (destroyed) return
        val now = SystemClock.elapsedRealtime(); val network = networkAvailable()
        if (started) probe(now)
        val fix = location
        // Select installed map covering GPS; explicit package stays available for browsing.
        if (fix != null && selected?.contains(fix.longitude,fix.latitude) != true) {
            packages.firstOrNull { it.contains(fix.longitude,fix.latitude) }?.let { selected = it }
        }
        source = policy.select(now,network,serviceHealthy,selected != null)
        modeButton.text = policy.mode.name
        val target = map?.cameraPosition?.target
        val within = target == null || selected?.contains(target.longitude,target.latitude) == true
        status.text = when (source) {
            MapSource.ONLINE -> if (styleReady) "ONLINE • OpenFreeMap" else "ONLINE • đang tải bản đồ"
            MapSource.OFFLINE -> "OFFLINE" + when {
                policy.mode != MapMode.AUTO -> ""
                !network -> " • Mất mạng"
                !serviceHealthy -> " • Dịch vụ không phản hồi"
                else -> " • Chờ kết nối ổn định"
            } + "\n${selected?.name}" + if (!within) " • ngoài vùng gói" else ""
            MapSource.UNAVAILABLE -> when {
                policy.mode == MapMode.OFFLINE -> "OFFLINE • chưa có gói bản đồ"
                !network -> "Mất kết nối • $packageMessage"
                !serviceHealthy -> "Dịch vụ bản đồ chưa sẵn sàng • $packageMessage"
                else -> "Đang chờ kết nối ổn định • $packageMessage"
            }
        }
        val key = "$source/${if (source == MapSource.OFFLINE) selected?.key else ""}/$dark"
        if (key == loadedKey || map == null) return
        if (initialRegionView && selected != null && location == null) {
            val b = selected!!.meta.getJSONArray("bbox")
            map!!.cameraPosition = CameraPosition.Builder().target(LatLng((b.getDouble(1)+b.getDouble(3))/2,(b.getDouble(0)+b.getDouble(2))/2)).zoom(11.5).build()
            initialRegionView = false
        }
        loadedKey = key; styleReady = false; loadStarted = now
        val camera = map!!.cameraPosition
        val builder = when (source) {
            MapSource.ONLINE -> Style.Builder().fromUri("https://tiles.openfreemap.org/styles/${if (dark) "dark" else "liberty"}")
            MapSource.OFFLINE -> Style.Builder().fromJson(offlineStyle(requireNotNull(selected)))
            else -> Style.Builder().fromJson("""{"version":8,"sources":{},"layers":[{"id":"empty","type":"background","paint":{"background-color":"#172b38"}}]}""")
        }
        map!!.setStyle(builder) { style ->
            if (destroyed || loadedKey != key) return@setStyle
            styleReady = source != MapSource.UNAVAILABLE
            mapLoadMillis = SystemClock.elapsedRealtime()-loadStarted
            style.addImage("vehicle-arrow", arrow())
            style.addSource(GeoJsonSource("vehicle", FeatureCollection.fromFeatures(emptyArray<Feature>())))
            style.addLayer(SymbolLayer("vehicle-layer","vehicle").withProperties(iconImage("vehicle-arrow"),iconAllowOverlap(true),iconIgnorePlacement(true),iconRotationAlignment("map"),iconRotate(get("bearing"))))
            renderRoute()
            map!!.cameraPosition = camera
            updateLocation(location)
        }
    }
    private fun offlineStyle(pack: MapPackageStore.Installed): String {
        val base = android.net.Uri.fromFile(pack.folder).toString().trimEnd('/')
        val background = if (dark) "#172b38" else "#f1eee4"
        val road = if (dark) "#e7cc92" else "#ffffff"
        val name = listOf("get","name")
        val layers = JSONArray().put(JSONObject("""{"id":"background","type":"background","paint":{"background-color":"$background"}}"""))
        fun layer(id: String, source: String, type: String, paint: JSONObject, layout: JSONObject? = null, minzoom: Double = 0.0) {
            layers.put(JSONObject().put("id",id).put("type",type).put("source","local").put("source-layer",source).put("paint",paint).put("minzoom",minzoom).also { if (layout != null) it.put("layout",layout) })
        }
        layer("park","park","fill",JSONObject().put("fill-color",if (dark) "#274c3d" else "#bcdab2"))
        layer("water","water","fill",JSONObject().put("fill-color",if (dark) "#204b6b" else "#9bcee8"))
        layer("water-lines","water","line",JSONObject().put("line-color","#5dacce").put("line-width",2))
        layer("building","building","fill",JSONObject().put("fill-color",if (dark) "#3f4c56" else "#d2c9ba"))
        layer("road-casing","road","line",JSONObject().put("line-color",if (dark) "#536574" else "#c9bca7").put("line-width",6))
        layer("road","road","line",JSONObject().put("line-color",road).put("line-width",3))
        val layout = JSONObject().put("text-field",JSONArray(name)).put("text-font",JSONArray(listOf("Noto Sans Regular"))).put("text-size",12).put("symbol-placement","line")
        layer("road-label","road","symbol",JSONObject().put("text-color",if (dark) "#ffffff" else "#233441").put("text-halo-color",background).put("text-halo-width",1.5),layout)
        layer("place-label","place","symbol",JSONObject().put("text-color",if (dark) "#ffffff" else "#233441").put("text-halo-color",background).put("text-halo-width",1.5),JSONObject(layout.toString()).put("symbol-placement","point"),minzoom=15.0)
        val tiles = JSONObject().put("type","vector").put("tiles",JSONArray(listOf("$base/tiles/{z}/{x}/{y}.pbf")))
            .put("minzoom",pack.meta.getInt("minzoom")).put("maxzoom",pack.meta.getInt("maxzoom")).put("bounds",pack.meta.getJSONArray("bbox"))
        return JSONObject().put("version",8).put("glyphs","$base/glyphs/{fontstack}/{range}.pbf").put("sources",JSONObject().put("local",tiles)).put("layers",layers).toString()
    }
    private fun arrow(): Bitmap {
        val bitmap = Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawPath(Path().apply { moveTo(32f,3f); lineTo(55f,58f); lineTo(32f,45f); lineTo(9f,58f); close() },Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0,152,255); style = Paint.Style.FILL })
        return bitmap
    }
    fun updateLocation(fix: Location?) {
        location = fix
        navigation.updateLocation(fix)
        val features = if (fix == null) emptyArray() else arrayOf(Feature.fromGeometry(Point.fromLngLat(fix.longitude,fix.latitude)).apply {
            addNumberProperty("bearing",if (fix.hasBearing() && fix.hasSpeed() && fix.speed >= 2f) fix.bearing else 0)
        })
        map?.style?.getSourceAs<GeoJsonSource>("vehicle")?.setGeoJson(FeatureCollection.fromFeatures(features))
        if (fix != null && follow && fix.elapsedRealtimeNanos != lastCenteredFix) {
            lastCenteredFix = fix.elapsedRealtimeNanos
            center()
        }
    }
    private fun refreshFollow() { followButton.text = if (follow) "Theo xe: BẬT" else "Theo xe: TẮT" }
    private fun center() {
        val fix = location ?: return
        if (!follow) return
        val current = map?.cameraPosition ?: return
        val bearing = if (headingUp && fix.hasBearing() && fix.hasSpeed() && fix.speed >= 2f) fix.bearing.toDouble() else 0.0
        val zoom = if (firstGpsCenter) maxOf(14.0,current.zoom) else current.zoom
        firstGpsCenter = false
        map?.easeCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(current).target(LatLng(fix.latitude,fix.longitude)).bearing(bearing).zoom(zoom).build()),700)
    }
    private fun reloadPackages() {
        val all = store.available(); val active = store.selected()
        handler.post {
            if (!destroyed) { packages = all; selected = active; packageMessage = if (all.isEmpty()) "Chưa có gói offline" else "Đã có ${all.size} gói offline"; evaluate() }
        }
    }
    fun importPackage(uri: android.net.Uri) {
        status.text = "Đang kiểm tra gói bản đồ…"
        worker.execute {
            val success = runCatching { activity.contentResolver.openInputStream(uri)!!.use { store.importZip(it) }.also(store::activate) }.isSuccess
            reloadPackages()
            handler.post { if (!destroyed) AlertDialog.Builder(activity).setMessage(if (success) "Đã kiểm tra checksum và cài gói. Phiên bản cũ được giữ lại." else "Gói không hợp lệ. Giữ nguyên bản đồ trước.").setPositiveButton("Đóng",null).show() }
        }
    }
    private fun showPackages() {
        val labels = packages.map { "${it.name} • ${it.meta.getString("version")} • %.1f MiB".format(it.meta.getLong("bytes")/1048576.0) + if (it.meta.optLong("search_rows",0)>0) " • tìm tên" else "" } + "Nhập ZIP từ máy tính…"
        AlertDialog.Builder(activity).setTitle("Bản đồ offline • trống ${activity.filesDir.usableSpace / 1048576} MiB").setItems(labels.toTypedArray()) { _, index ->
            if (index == packages.size) {
                activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "application/zip" },75)
            } else {
                val pack = packages[index]
                AlertDialog.Builder(activity).setTitle(pack.name).setMessage("${pack.meta.optString("scope")}\nChưa có máy chủ tải gói; dùng nhập ZIP. Chọn bản cũ để rollback.")
                    .setPositiveButton("Dùng gói") { _, _ -> worker.execute { store.activate(pack); reloadPackages() } }
                    .setNeutralButton("Xem vùng") { _, _ ->
                        selected = pack; val b = pack.meta.getJSONArray("bbox"); follow = false; refreshFollow()
                        map?.cameraPosition = CameraPosition.Builder().target(LatLng((b.getDouble(1)+b.getDouble(3))/2,(b.getDouble(0)+b.getDouble(2))/2)).zoom(12.0).build(); evaluate()
                    }.setNegativeButton("Xóa…") { _, _ ->
                        AlertDialog.Builder(activity).setMessage("Xóa gói ${pack.name}? Database giao thông và hành trình được giữ lại.").setPositiveButton("Xóa") { _, _ ->
                            worker.execute { runCatching { store.remove(pack) }; reloadPackages() }
                        }.setNegativeButton("Hủy",null).show()
                    }.show()
            }
        }.setNegativeButton("Đóng",null).show()
    }
    private fun savePlace(point: LatLng) {
        rememberPlace(point,"Điểm đã chọn","",favorite=true)
    }
    fun markDestination(point: RoutePoint) { destination=LatLng(point.latitude,point.longitude); renderRoute() }
    fun displayRoute(route: RouteResult?, fit: Boolean) {
        currentRoute=route; if (route == null) destination=null
        renderRoute()
        if (fit && route != null) {
            follow=false; refreshFollow()
            val bounds=org.maplibre.android.geometry.LatLngBounds.Builder().includes(route.geometry.map { LatLng(it.latitude,it.longitude) }).build()
            map?.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds,dp(45),dp(60),dp(155),dp(180)))
        }
    }
    private fun renderRoute() {
        val style=map?.style ?: return
        if (style.getSource("route74")==null) {
            style.addSource(GeoJsonSource("route74",FeatureCollection.fromFeatures(emptyArray<Feature>())))
            style.addLayerBelow(LineLayer("route74-casing","route74").withProperties(lineColor("#ffffff"),lineWidth(9f),lineOpacity(0.95f)),"vehicle-layer")
            style.addLayerBelow(LineLayer("route74-line","route74").withProperties(lineColor("#1677ff"),lineWidth(6f)),"vehicle-layer")
            style.addSource(GeoJsonSource("route74-points",FeatureCollection.fromFeatures(emptyArray<Feature>())))
            style.addLayerBelow(CircleLayer("route74-endpoints","route74-points").withProperties(circleColor("#0b70ff"),circleRadius(7f),circleStrokeColor("#ffffff"),circleStrokeWidth(3f)),"vehicle-layer")
        }
        val r=currentRoute
        val lines=if (r==null) emptyArray() else arrayOf(Feature.fromGeometry(LineString.fromLngLats(r.geometry.map { Point.fromLngLat(it.longitude,it.latitude) })))
        style.getSourceAs<GeoJsonSource>("route74")?.setGeoJson(FeatureCollection.fromFeatures(lines))
        val points=if (r!=null) listOf(r.geometry.first(),r.geometry.last()) else destination?.let { listOf(RoutePoint(it.latitude,it.longitude)) }.orEmpty()
        style.getSourceAs<GeoJsonSource>("route74-points")?.setGeoJson(FeatureCollection.fromFeatures(points.map { Feature.fromGeometry(Point.fromLngLat(it.longitude,it.latitude)) }))
    }
    fun navigationFollow(enabled: Boolean) { follow=enabled; headingUp=enabled; firstGpsCenter=true; refreshFollow(); headingButton.text=if(enabled) "Hướng xe ở trên" else "Bắc ở trên"; center() }
    fun rememberOnlinePlace(point: RoutePoint,label: String,query: String) {
        val latLng=LatLng(point.latitude,point.longitude); follow=false; refreshFollow()
        map?.cameraPosition=CameraPosition.Builder().target(latLng).zoom(15.0).build()
        rememberPlace(latLng,label,query)
    }
    private fun rememberPlace(point: LatLng, label: String, query: String, favorite: Boolean = false) {
        val key = if (favorite) "favorites" else "history"
        val values = JSONArray(preferences.getString(key,"[]"))
        values.put(JSONArray(listOf(point.longitude,point.latitude,label,query)))
        if (!favorite) while (values.length() > 30) values.remove(0)
        preferences.edit().putString(key,values.toString()).apply()
    }
    private fun showSavedPlaces() {
        val all = JSONArray(preferences.getString("favorites","[]")); val favoriteCount = all.length()
        val history = JSONArray(preferences.getString("history","[]"))
        for (i in 0 until history.length()) all.put(history.getJSONArray(i))
        val labels = (0 until all.length()).map { i ->
            val p = all.getJSONArray(i)
            (if (i < favoriteCount) "★ " else "Gần đây • ") + p.optString(2,"Điểm ${i+1}")
        }
        AlertDialog.Builder(activity).setTitle("Yêu thích và lịch sử cục bộ").setItems(labels.toTypedArray()) { _, i ->
            val p = all.getJSONArray(i); follow = false; refreshFollow()
            map?.cameraPosition = CameraPosition.Builder().target(LatLng(p.getDouble(1),p.getDouble(0))).zoom(15.0).build()
            navigation.select(RoutePoint(p.getDouble(1),p.getDouble(0)),p.optString(2,"Điểm đã lưu"))
        }.setNegativeButton("Đóng",null).show()
    }
    fun showSearch() {
        AlertDialog.Builder(activity).setTitle("Tìm kiếm điểm đến").setItems(arrayOf("Tìm offline / tọa độ","Tìm online toàn Việt Nam","Lịch sử / yêu thích")) { _,i ->
            when(i) { 0 -> showLocalSearch(); 1 -> navigation.onlineSearch(); else -> showSavedPlaces() }
        }.setNegativeButton("Đóng",null).show()
    }
    fun showLocalSearch() {
        val request = ++searchGeneration
        val input = android.widget.EditText(activity).apply { hint = "Tên đường, địa điểm hoặc vĩ độ, kinh độ"; setSingleLine() }
        AlertDialog.Builder(activity).setTitle("Tìm điểm • trên máy").setMessage("Tìm tên trong gói offline đang chọn hoặc tọa độ ở mọi vùng. Điểm đại diện không phải địa chỉ số nhà đã xác minh. Không gửi truy vấn/vị trí lên mạng.")
            .setView(input).setPositiveButton("Tìm") { _, _ ->
                val query = input.text.toString().trim().take(120)
                val numbers = query.split(',').map { it.trim().toDoubleOrNull() }
                if (numbers.size == 2 && numbers[0] != null && numbers[1] != null) {
                    if (numbers[0]!! in -85.0..85.0 && numbers[1]!! in -180.0..180.0) {
                        val point = LatLng(numbers[0]!!,numbers[1]!!); follow = false; refreshFollow()
                        map?.cameraPosition = CameraPosition.Builder().target(point).zoom(13.0).build()
                        rememberPlace(point,"Tọa độ đã tìm",query)
                        navigation.select(RoutePoint(point.latitude,point.longitude),"Tọa độ đã chọn")
                    } else android.widget.Toast.makeText(activity,"Tọa độ không hợp lệ",android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    val pack = selected
                    if (pack == null || !java.io.File(pack.folder,"search.sqlite").isFile) {
                        AlertDialog.Builder(activity).setMessage("Gói đang chọn chưa có chỉ mục tên. Nhập gói hỗ trợ tìm kiếm hoặc tìm bằng tọa độ.").setPositiveButton("Đóng",null).show()
                    } else if (SearchText.matchQuery(query).isNotBlank()) {
                        android.widget.Toast.makeText(activity,"Đang tìm trong ${pack.name}…",android.widget.Toast.LENGTH_SHORT).show()
                        worker.execute {
                            val start = SystemClock.elapsedRealtime()
                            val outcome = runCatching { OfflinePlaceSearch.search(pack.folder,query) }
                            val elapsed = SystemClock.elapsedRealtime()-start
                            handler.post {
                                if (!destroyed && started && request == searchGeneration && selected?.key == pack.key) {
                                    lastSearchMillis = elapsed
                                    val results = outcome.getOrNull()
                                    if (results.isNullOrEmpty()) {
                                        AlertDialog.Builder(activity).setMessage(if (results == null) "Không đọc được chỉ mục tìm kiếm của gói." else "Không tìm thấy tên trong phạm vi gói ${pack.name}.").setPositiveButton("Đóng",null).show()
                                    } else {
                                        val labels = results.map { it.name + " • " + when (it.kind) { "road" -> "đường"; "building" -> "tòa nhà"; "park" -> "khu xanh"; "water" -> "mặt nước"; else -> "địa điểm" } }
                                        AlertDialog.Builder(activity).setTitle("Kết quả OSM trong gói").setItems(labels.toTypedArray()) { _, index ->
                                            val hit = results[index]; val point = LatLng(hit.latitude,hit.longitude)
                                            follow = false; refreshFollow()
                                            map?.cameraPosition = CameraPosition.Builder().target(point).zoom(15.0).build()
                                            rememberPlace(point,hit.name,query)
                                            navigation.select(RoutePoint(hit.latitude,hit.longitude),hit.name)
                                        }.setNegativeButton("Đóng",null).show()
                                    }
                                }
                            }
                        }
                    } else android.widget.Toast.makeText(activity,"Nhập tên hoặc tọa độ hợp lệ",android.widget.Toast.LENGTH_SHORT).show()
                }
            }.setNeutralButton("Đã lưu") { _, _ -> showSavedPlaces() }
            .setNegativeButton("Đóng") { _, _ -> searchGeneration++ }.setOnCancelListener { searchGeneration++ }.show()
    }
    fun diagnostics(): JSONObject = JSONObject().put("mode",policy.mode.name).put("source",source.name).put("style_loaded",styleReady)
        .put("network_validated",networkAvailable()).put("service_healthy",serviceHealthy).put("external_http_requests",externalRequests.get())
        .put("installed_map_packages",packages.size).put("map_package",selected?.key ?: JSONObject.NULL).put("rendered_frames",renderedFrames)
        .put("style_load_ms",mapLoadMillis ?: JSONObject.NULL).put("follow",follow).put("heading_up",headingUp).put("dark",dark)
        .put("last_local_search_ms",lastSearchMillis ?: JSONObject.NULL).put("search_rows",selected?.meta?.optLong("search_rows",0) ?: 0)
        .put("navigation",navigation.diagnostics())
    fun onStart() { mapView.onStart(); started = true; handler.post(tick) }
    fun onResume() { mapView.onResume() }
    fun onPause() { mapView.onPause() }
    fun onStop() { started = false; searchGeneration++; navigation.onStop(); handler.removeCallbacks(tick); mapView.onStop() }
    fun onLowMemory() { mapView.onLowMemory() }
    fun save(bundle: Bundle) { val state = Bundle(); mapView.onSaveInstanceState(state); bundle.putBundle("map_state",state) }
    fun onDestroy() {
        destroyed = true; started = false; handler.removeCallbacksAndMessages(null)
        navigation.onDestroy()
        externalAllowed.set(false)
        http.dispatcher.cancelAll(); worker.shutdown(); mapView.onDestroy(); HttpRequestUtil.setOkHttpClient(null)
    }
}
