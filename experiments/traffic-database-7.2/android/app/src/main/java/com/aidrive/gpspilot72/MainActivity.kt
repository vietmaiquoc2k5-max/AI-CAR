package com.aidrive.gpspilot72

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : Activity(), LocationListener {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var locationManager: LocationManager
    private lateinit var trips: TripLogger
    private lateinit var diagnosticFolder: File
    private var database: RoadDatabase? = null
    private var databaseInfo = JSONObject()
    private var databaseState = "loading"
    private var resumed = false
    private var destroyed = false
    private var subscribed = false
    private var lastLocation: Location? = null
    private var sequence = 0L
    private var lastRoad = RoadResult()
    private var actualFixes = 0L
    private var lastQueryMillis: Double? = null
    private var lastPssKb = 0L
    private var lastMemorySample = 0L
    private var frameWindowStart = 0L
    private var frameCallbacks = 0
    private var drawCallbacks = 0
    private var cadenceHz = 0.0
    private var drawFps = 0.0
    private var logMessage = "Chưa ghi hành trình"
    private var diagnosticsVisible = false
    private var switchingPackage = false
    private val fpsSamples = ArrayList<Double>()
    private val drawSamples = ArrayList<Double>()
    private val memorySamples = ArrayList<Long>()

    private lateinit var speedView: TextView
    private lateinit var packageView: TextView
    private lateinit var gpsView: TextView
    private lateinit var coordinatesView: TextView
    private lateinit var accuracyView: TextView
    private lateinit var bearingView: TextView
    private lateinit var roadView: TextView
    private lateinit var limitView: TextView
    private lateinit var matchView: TextView
    private lateinit var logView: TextView
    private lateinit var diagnosticView: TextView
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private lateinit var exportButton: Button
    private lateinit var permissionButton: Button
    private lateinit var hybridMap: HybridMapPanel
    private lateinit var mapSummary: TextView

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!resumed || destroyed) return
            frameCallbacks++
            Choreographer.getInstance().postFrameCallback(this)
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!resumed || destroyed) return
            val now = SystemClock.elapsedRealtime()
            val elapsed = now - frameWindowStart
            if (elapsed >= 900) {
                cadenceHz = frameCallbacks * 1000.0 / elapsed
                drawFps = drawCallbacks * 1000.0 / elapsed
                fpsSamples.add(cadenceHz); drawSamples.add(drawFps)
                if (fpsSamples.size > 300) { fpsSamples.removeAt(0); drawSamples.removeAt(0) }
                frameCallbacks = 0; drawCallbacks = 0; frameWindowStart = now
            }
            render()
            val technical = technicalStatus()
            val measureMemory = now - lastMemorySample >= 5_000
            if (measureMemory) lastMemorySample = now
            worker.execute {
                if (measureMemory) {
                    val pss = Debug.getPss()
                    main.post {
                        if (!destroyed) {
                            lastPssKb = pss; memorySamples.add(pss)
                            if (memorySamples.size > 300) memorySamples.removeAt(0)
                        }
                    }
                }
                writeDiagnostic("technical_status.json", technical)
            }
            main.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        diagnosticFolder = getExternalFilesDir(null) ?: filesDir
        trips = TripLogger(File(filesDir, "trips"))
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        hybridMap = HybridMapPanel(this, savedInstanceState)
        buildUi()
        worker.execute {
            try {
                val opened = RoadDatabase.open(applicationContext)
                PackageStore.remember(applicationContext, opened.metadata)
                database = opened
                main.post {
                    if (!destroyed) {
                        databaseInfo = opened.startup; databaseState = "ready"; render()
                        maybeBenchmark(intent)
                    }
                }
            } catch (error: Throwable) {
                android.util.Log.e("GpsPilot72", "Database initialization failed", error)
                main.post { databaseState = "error"; render() }
                writeDiagnostic("database_error.json", JSONObject().put("status", "error").put("error", error.toString()))
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        maybeBenchmark(intent)
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).toInt()

    private fun text(value: String, size: Float, muted: Boolean = false): TextView = TextView(this).apply {
        text = value; textSize = size
        setTextColor(if (muted) Color.rgb(164, 182, 196) else Color.rgb(238, 245, 250))
        setPadding(0, dp(3), 0, dp(3))
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.rgb(10, 18, 28)); isFillViewport = true }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(16), dp(18), dp(20)) }
        scroll.addView(root)
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            root.setPadding(dp(18) + insets.systemWindowInsetLeft, dp(12) + insets.systemWindowInsetTop,
                dp(18) + insets.systemWindowInsetRight, dp(16) + insets.systemWindowInsetBottom)
            insets
        }
        root.addView(text("AI-CAR  /  NAVIGATION 7.4", 22f).apply { setTypeface(null, Typeface.BOLD) })
        packageView = text("Đang tải gói dữ liệu • Offline • Không có cảnh báo tự động", 12f, true)
        root.addView(packageView)
        fun card(title: String): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(Color.rgb(23, 37, 51)) }
            root.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            addView(text(title, 12f, true))
        }
        card("TỐC ĐỘ GPS").apply {
            speedView = text(PilotPolicy.unknown, 48f).apply { setTypeface(null, Typeface.BOLD); setTextColor(Color.rgb(94, 220, 229)) }
            addView(speedView); gpsView = text("Chờ quyền vị trí", 13f, true); addView(gpsView)
        }
        card("ĐƯỜNG ĐANG ĐI • THEO OSM").apply {
            roadView = text(PilotPolicy.unknown, 22f); addView(roadView)
            matchView = text("Đang chuẩn bị database…", 12f, true); addView(matchView)
        }
        card("GIỚI HẠN TỐC ĐỘ TRONG OSM").apply {
            limitView = text(PilotPolicy.unknown, 30f); addView(limitView)
            addView(text("Chưa xác minh biển thực địa • Không suy luận giới hạn", 11f, true))
        }
        card("VỊ TRÍ & CHẤT LƯỢNG GPS").apply {
            coordinatesView = text(PilotPolicy.unknown, 17f); addView(coordinatesView)
            accuracyView = text("Độ chính xác: ${PilotPolicy.unknown}", 15f); addView(accuracyView)
            bearingView = text("Hướng di chuyển: ${PilotPolicy.unknown}", 15f); addView(bearingView)
        }
        permissionButton = Button(this).apply {
            text = "Cho phép GPS chính xác"
            setOnClickListener {
                if (!finePermission()) requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 72)
                else startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
        }
        root.addView(permissionButton)
        val controls = LinearLayout(this)
        startButton = Button(this).apply { text = "Bắt đầu ghi"; setOnClickListener { startRecording() } }
        stopButton = Button(this).apply { text = "Dừng ghi"; setOnClickListener { stopRecording("user_stop") } }
        controls.addView(startButton, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(stopButton, LinearLayout.LayoutParams(0, -2, 1f)); root.addView(controls)
        logView = text(logMessage, 13f); root.addView(logView)
        root.addView(text("Chỉ ghi khi bạn bấm bắt đầu và app đang mở. Rời app sẽ dừng ghi.", 11f, true))
        exportButton = Button(this).apply {
            text = "Xuất CSV của hành trình gần nhất"
            setOnClickListener {
                val file = trips.lastFile ?: return@setOnClickListener
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "text/csv"; putExtra(Intent.EXTRA_TITLE, file.name)
                }, 73)
            }
        }
        root.addView(exportButton)
        root.addView(Button(this).apply {
            text = "Thông số kiểm thử"
            setOnClickListener { diagnosticsVisible = !diagnosticsVisible; render() }
        })
        root.addView(Button(this).apply { text = "Đổi gói dữ liệu"; setOnClickListener { choosePackage() } })
        diagnosticView = text("", 11f, true); root.addView(diagnosticView)
        root.addView(text("Nguồn dữ liệu 13/12/2026 • © OpenStreetMap contributors • ODbL 1.0", 10f, true))
        root.addView(text("openstreetmap.org/copyright\nopendatacommons.org/licenses/odbl/1-0/\nSQLite: public domain • sqlite.org/copyright.html", 10f, true))
        val home = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(10,18,28)) }
        mapSummary = text("GPS đang chờ tín hiệu vệ tinh", 19f).apply { setPadding(dp(12),dp(6),dp(12),dp(6)) }
        home.addView(mapSummary)
        home.addView(hybridMap.view, LinearLayout.LayoutParams(-1,0,1f))
        val navigation = LinearLayout(this)
        val host = android.widget.FrameLayout(this)
        fun nav(label: String, action: () -> Unit) {
            navigation.addView(Button(this).apply { text = label; textSize = 12f; setOnClickListener { action() } },LinearLayout.LayoutParams(0,-2,1f))
        }
        nav("Tìm điểm") { hybridMap.showSearch() }
        nav("GPS / Hành trình") { home.visibility = View.GONE; scroll.visibility = View.VISIBLE }
        nav("Cài đặt") {
            AlertDialog.Builder(this).setTitle("Cài đặt").setItems(arrayOf("Quyền GPS", "Nguồn và quyền riêng tư")) { _, index ->
                if (index == 0) {
                    if (!finePermission()) requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION),72)
                    else startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                } else AlertDialog.Builder(this).setMessage("Bản đồ online: OpenFreeMap/OSM. Dịch vụ nhận vùng bản đồ đang xem. GPS và CSV lưu cục bộ. OFFLINE bản đồ chặn HTTP bản đồ; chỉ vùng có gói đã cài mới hiển thị. Định tuyến/tìm online có nguồn riêng và yêu cầu đồng ý gửi dữ liệu.").setPositiveButton("Đóng",null).show()
            }.setNegativeButton("Đóng",null).show()
        }
        home.addView(navigation)
        root.addView(Button(this).apply { text = "Quay về bản đồ"; setOnClickListener { scroll.visibility = View.GONE; home.visibility = View.VISIBLE } },0)
        scroll.visibility = View.GONE
        host.addView(home); host.addView(scroll)
        host.setOnApplyWindowInsetsListener { _, insets ->
            host.setPadding(insets.systemWindowInsetLeft,insets.systemWindowInsetTop,insets.systemWindowInsetRight,insets.systemWindowInsetBottom); insets
        }
        setContentView(host)
        scroll.viewTreeObserver.addOnDrawListener { drawCallbacks++ }
        render()
    }

    override fun onResume() {
        super.onResume(); resumed = true
        hybridMap.onResume()
        frameWindowStart = SystemClock.elapsedRealtime(); frameCallbacks = 0; drawCallbacks = 0
        Choreographer.getInstance().postFrameCallback(frameCallback)
        main.removeCallbacks(tick); main.post(tick)
        subscribe()
    }

    override fun onPause() {
        hybridMap.onPause()
        resumed = false; sequence++
        locationManager.removeUpdates(this); subscribed = false
        main.removeCallbacks(tick); Choreographer.getInstance().removeFrameCallback(frameCallback)
        stopRecording("app_background")
        super.onPause()
    }

    override fun onDestroy() {
        destroyed = true
        hybridMap.onDestroy()
        worker.execute { trips.stop("activity_destroyed"); database?.close() }
        worker.shutdown(); super.onDestroy()
    }

    override fun onStart() { super.onStart(); hybridMap.onStart() }
    override fun onStop() { hybridMap.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); hybridMap.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) { hybridMap.save(outState); super.onSaveInstanceState(outState) }

    private fun finePermission() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun gpsEnabled(): Boolean = try { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) } catch (_: Exception) { false }
    private fun emulatorEnvironment(): Boolean = Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone")

    @SuppressLint("MissingPermission")
    private fun subscribe() {
        if (!resumed || subscribed || !finePermission() || !gpsEnabled()) return
        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
            subscribed = true
        } catch (_: SecurityException) { subscribed = false }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        subscribe(); render()
    }

    @Suppress("DEPRECATION")
    private fun quality(location: Location): FixQuality = FixQuality(
        (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000,
        if (location.hasAccuracy()) location.accuracy else null,
        if (location.hasSpeed()) location.speed else null,
        if (location.hasBearing()) location.bearing else null,
        if (location.hasBearingAccuracy()) location.bearingAccuracyDegrees else null,
        if (Build.VERSION.SDK_INT >= 31) location.isMock else location.isFromMockProvider,
        location.provider.orEmpty()
    )

    override fun onLocationChanged(location: Location) {
        if (!resumed) return
        val copy = Location(location); val id = ++sequence
        lastLocation = copy; lastRoad = RoadResult(reason = "Đang kiểm tra đoạn đường"); actualFixes++
        render()
        worker.execute {
            val fix = quality(copy)
            val result = try { database?.match(copy.longitude, copy.latitude, fix) ?: RoadResult(reason = "Database chưa sẵn sàng") }
            catch (error: Exception) { android.util.Log.e("GpsPilot72", "Lookup failed", error); RoadResult(reason = "Không đọc được dữ liệu đường") }
            try {
                trips.record(mapOf(
                    "utc" to Instant.ofEpochMilli(copy.time).toString(), "elapsed_realtime_ns" to copy.elapsedRealtimeNanos.toString(),
                    "latitude" to copy.latitude.toString(), "longitude" to copy.longitude.toString(),
                    "accuracy_m" to fix.accuracyMeters?.toString().orEmpty(), "speed_mps" to fix.speedMetersPerSecond?.toString().orEmpty(),
                    "speed_accuracy_mps" to if (copy.hasSpeedAccuracy()) copy.speedAccuracyMetersPerSecond.toString() else "",
                    "bearing_deg" to fix.bearingDegrees?.toString().orEmpty(), "bearing_accuracy_deg" to fix.bearingAccuracyDegrees?.toString().orEmpty(),
                    "provider" to fix.provider, "is_mock" to fix.mock.toString(), "fix_age_ms" to fix.ageMillis.toString(),
                    "road_id" to result.hit?.id?.toString().orEmpty(), "road_name" to result.hit?.name.orEmpty(), "match_status" to result.reason,
                    "osm_maxspeed_kmh" to result.limit?.first?.toString().orEmpty(), "osm_tag_key" to result.limit?.second.orEmpty(),
                    "osm_snapshot_utc" to database?.metadata?.optString("source_snapshot_utc").orEmpty(), "query_ms" to result.queryMillis?.toString().orEmpty()
                ))
            } catch (error: Exception) {
                try { trips.stop("io_error") } catch (_: Exception) { }
                main.post { logMessage = "Không ghi được tệp hành trình" }
            }
            main.post {
                if (!destroyed && resumed && id == sequence) {
                    lastRoad = result; lastQueryMillis = result.queryMillis; render()
                }
            }
        }
    }

    override fun onProviderDisabled(provider: String) { lastLocation = null; lastRoad = RoadResult(reason = "GPS đang tắt"); render() }
    override fun onProviderEnabled(provider: String) { subscribe(); render() }
    @Deprecated("Legacy provider callback")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    private fun render() {
        if (!::speedView.isInitialized || destroyed) return
        packageView.text = databaseInfo.optString("display_name", "Đang tải gói") + " • Offline • Không có cảnh báo tự động"
        val location = lastLocation
        val fix = location?.let { quality(it) }
        val fresh = fix != null && PilotPolicy.fixIsFresh(fix) && finePermission() && gpsEnabled()
        val speed = if (fresh) PilotPolicy.speedKmh(fix!!) else null
        speedView.text = speed?.let { String.format(Locale.US, "%.1f km/h", it) } ?: PilotPolicy.unknown
        coordinatesView.text = if (fresh && location!!.latitude.isFinite() && location.longitude.isFinite())
            String.format(Locale.US, "%.6f, %.6f", location.latitude, location.longitude) else PilotPolicy.unknown
        accuracyView.text = "Độ chính xác: " + if (fresh && fix!!.accuracyMeters != null)
            String.format(Locale.US, "± %.1f m", fix.accuracyMeters) else PilotPolicy.unknown
        bearingView.text = "Hướng di chuyển: " + if (fresh && fix!!.bearingDegrees != null && (fix.speedMetersPerSecond ?: 0f) >= 2f)
            String.format(Locale.US, "%.0f°", fix.bearingDegrees) else PilotPolicy.unknown
        gpsView.text = when {
            !finePermission() -> "Cần quyền vị trí chính xác khi dùng app"
            !gpsEnabled() -> "GPS đang tắt"
            location == null -> "GPS đang chờ tín hiệu vệ tinh"
            fix!!.mock -> "Vị trí giả lập • không dùng để kiểm chứng thực địa"
            emulatorEnvironment() -> "GPS từ emulator • không là kiểm chứng thực địa"
            !fresh -> "GPS cũ hoặc chưa đủ dữ liệu • chờ fix mới"
            else -> "GPS trực tiếp • %.1f giây trước".format(Locale.US, fix.ageMillis / 1000.0)
        }
        val result = if (fresh) lastRoad else RoadResult(reason = "Chờ vị trí GPS mới")
        roadView.text = result.hit?.name?.takeIf { it.isNotBlank() } ?: result.hit?.ref?.takeIf { it.isNotBlank() } ?: PilotPolicy.unknown
        limitView.text = result.limit?.let { String.format(Locale.US, "%s km/h", if (it.first % 1.0 == 0.0) it.first.toInt().toString() else it.first.toString()) } ?: PilotPolicy.unknown
        matchView.text = when (databaseState) { "loading" -> "Đang chuẩn bị database offline…"; "error" -> "Database chưa sẵn sàng • không hiển thị kết luận"; else -> result.reason }
        permissionButton.visibility = if (finePermission() && gpsEnabled()) View.GONE else View.VISIBLE
        permissionButton.text = if (finePermission()) "Mở cài đặt vị trí" else "Cho phép GPS chính xác"
        startButton.isEnabled = !trips.active && finePermission()
        stopButton.isEnabled = trips.active
        exportButton.isEnabled = !trips.active && trips.lastFile?.exists() == true
        logView.text = if (trips.active) "Đang ghi • ${trips.fixCount} mẫu GPS nhận được" else logMessage
        diagnosticView.visibility = if (diagnosticsVisible) View.VISIBLE else View.GONE
        diagnosticView.text = "RTree: ${databaseInfo.optBoolean("rtree_loaded")}  •  RAM PSS: %.1f MiB\n".format(Locale.US, lastPssKb / 1024.0) +
            "Nhịp UI: %.1f Hz • Vẽ giao diện: %.1f FPS\n".format(Locale.US, cadenceHz, drawFps) +
            "Truy vấn live: ${lastQueryMillis?.let { "%.2f ms".format(Locale.US, it) } ?: PilotPolicy.unknown}"
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val summary = if (landscape) "${speedView.text} • ${roadView.text} • ${gpsView.text}"
            else "${speedView.text}   •   ${roadView.text}\n${gpsView.text} • ${accuracyView.text} • Giới hạn OSM: ${limitView.text}"
        mapSummary.textSize = 13f
        mapSummary.maxLines = if (landscape) 2 else 4
        mapSummary.text = android.text.SpannableString(summary).apply {
            setSpan(android.text.style.RelativeSizeSpan(if (landscape) 1.4f else 2.3f),0,speedView.text.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        hybridMap.updateLocation(if (fresh) location else null)
    }

    private fun startRecording() {
        if (!finePermission()) return
        startButton.isEnabled = false
        worker.execute {
            try { trips.start(); main.post { logMessage = "Đang ghi"; render() } }
            catch (_: Exception) { main.post { logMessage = "Không bắt đầu được tệp log"; render() } }
        }
    }

    private fun stopRecording(reason: String) {
        worker.execute {
            try { trips.stop(reason) } catch (_: Exception) { }
            main.post { if (!destroyed) { logMessage = "Đã dừng • ${trips.fixCount} mẫu GPS"; render() } }
        }
    }

    @Deprecated("SAF result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 75 && resultCode == RESULT_OK && data?.data != null) {
            hybridMap.importPackage(data.data!!); return
        }
        if (requestCode == 74 && resultCode == RESULT_OK && data?.data != null) {
            switchPackage(uri = data.data); return
        }
        if (requestCode != 73 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val file = trips.lastFile ?: return
        worker.execute {
            val message = try {
                contentResolver.openOutputStream(uri, "w")?.use { output -> file.inputStream().use { it.copyTo(output) } } ?: error("No output stream")
                "Đã xuất CSV"
            } catch (_: Exception) { "Không xuất được tệp" }
            main.post { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
        }
    }

    private fun choosePackage() {
        if (switchingPackage) return
        val packages = PackageStore.available(this)
        val labels = packages.map { it.getString("display_name") + " • " + it.getString("source_snapshot_utc").take(10) } + "Nhập gói ZIP từ máy…"
        AlertDialog.Builder(this).setTitle("Gói giao thông offline").setItems(labels.toTypedArray()) { _, index ->
            if (index < packages.size) switchPackage(packages[index])
            else startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            }, 74)
        }.setNegativeButton("Đóng", null).show()
    }

    private fun switchPackage(meta: JSONObject? = null, uri: android.net.Uri? = null) {
        if (switchingPackage) return
        switchingPackage = true; sequence++; lastRoad = RoadResult()
        databaseState = "loading"; stopRecording("package_changed"); render()
        worker.execute {
            var opened: RoadDatabase? = null
            try {
                opened = if (uri != null) contentResolver.openInputStream(uri)?.use { PackageStore.importZip(applicationContext, it) }
                    ?: error("No package stream") else RoadDatabase.open(applicationContext, requireNotNull(meta))
                PackageStore.remember(applicationContext, opened.metadata)
                val previous = database; database = opened
                runCatching { previous?.close() }
                val info = opened.startup
                main.post { if (!destroyed) { databaseInfo = info; databaseState = "ready"; switchingPackage = false; render() } }
            } catch (error: Exception) {
                runCatching { opened?.close() }
                android.util.Log.e("GpsPilot72", "Package activation rejected; previous package preserved", error)
                main.post { if (!destroyed) {
                    switchingPackage = false; databaseState = if (database != null) "ready" else "error"
                    Toast.makeText(this, "Không đổi được gói. Giữ nguyên gói trước.", Toast.LENGTH_LONG).show(); render()
                } }
            }
        }
    }

    private fun technicalStatus(): JSONObject {
        val fix = lastLocation?.let { quality(it) }
        val fresh = fix?.let { PilotPolicy.fixIsFresh(it) } == true && finePermission() && gpsEnabled()
        fun average(values: List<Double>): Double = if (values.isEmpty()) 0.0 else values.average()
        return JSONObject().put("app_version", "7.4-navigation").put("hybrid_map", hybridMap.diagnostics()).put("abi", Build.SUPPORTED_ABIS.first()).put("api", Build.VERSION.SDK_INT)
            .put("database_state", databaseState).put("database", JSONObject(databaseInfo.toString()))
            .put("fine_location_permission", finePermission()).put("gps_provider_enabled", gpsEnabled())
            .put("gps_subscribed", subscribed).put("gps_callback_count", actualFixes)
            .put("fresh_nonmock_gps_fix", fix?.let { PilotPolicy.fixIsFresh(it) } ?: false)
            .put("emulator_environment", emulatorEnvironment()).put("gps_field_drive_validated", false)
            .put("last_fix_age_ms", fix?.ageMillis ?: JSONObject.NULL).put("accuracy_m", fix?.accuracyMeters ?: JSONObject.NULL)
            .put("has_speed", fix?.speedMetersPerSecond != null).put("has_bearing", fix?.bearingDegrees != null)
            .put("has_bearing_accuracy", fix?.bearingAccuracyDegrees != null).put("is_mock", fix?.mock ?: false)
            .put("road_known", fresh && lastRoad.hit != null).put("osm_limit_known", fresh && lastRoad.limit != null)
            .put("live_query_ms", lastQueryMillis ?: JSONObject.NULL)
            .put("ui_choreographer_hz", cadenceHz).put("ui_draw_fps", drawFps)
            .put("cadence_samples", fpsSamples.size).put("cadence_mean_hz", average(fpsSamples)).put("draw_mean_fps", average(drawSamples))
            .put("ram_pss_kb", lastPssKb).put("ram_pss_peak_kb", memorySamples.maxOrNull() ?: 0)
            .put("logging_active", trips.active).put("recorded_fix_count", trips.fixCount)
            .put("alerts_enabled", false).put("automatic_voice_enabled", false).put("foreground", resumed)
            .put("private_coordinates_excluded", true).put("captured_utc", Instant.now().toString())
    }

    private fun writeDiagnostic(name: String, report: JSONObject) {
        try { File(diagnosticFolder, name).writeText(report.toString(2), Charsets.UTF_8) }
        catch (error: Exception) { android.util.Log.e("GpsPilot72", "Diagnostic write failed", error) }
    }

    private fun maybeBenchmark(request: Intent) {
        if (!request.getBooleanExtra("run_benchmark", false) || databaseState != "ready") return
        request.removeExtra("run_benchmark")
        val runId = request.getStringExtra("benchmark_run_id") ?: UUID.randomUUID().toString()
        worker.execute {
            val db = database ?: return@execute
            val output = JSONObject().put("run_id", runId).put("evidence", "OSM geometry replay; not GNSS field validation")
            try {
                require(db.metadata.getString("sha256") == PackageStore.bundled(applicationContext).getString("sha256")) {
                    "Rebuild benchmark points for the selected region/version"
                }
                val points = JSONObject(assets.open("benchmark_points.json").bufferedReader().use { it.readText() }).getJSONArray("points")
                val boxTimes = ArrayList<Double>(); val matchTimes = ArrayList<Double>(); var recall = 0
                val groups = linkedMapOf<String, Int>(); val groupRecall = linkedMapOf<String, Int>()
                for (repeat in 0..2) for (i in 0 until points.length()) {
                    val p = points.getJSONObject(i); val x = p.getDouble("lon"); val y = p.getDouble("lat")
                    var start = System.nanoTime(); db.nearby(x, y, 200.0, "feature"); boxTimes.add((System.nanoTime() - start) / 1e6)
                    start = System.nanoTime(); val hits = db.candidates(x, y, p.getDouble("course")); matchTimes.add((System.nanoTime() - start) / 1e6)
                    if (repeat == 0) {
                        val group = p.getString("group"); groups[group] = (groups[group] ?: 0) + 1
                        if (hits.any { it.id == p.getLong("road_id") && it.headingError <= 45 }) {
                            recall++; groupRecall[group] = (groupRecall[group] ?: 0) + 1
                        }
                    }
                }
                fun timing(values: List<Double>): JSONObject {
                    val sorted = values.sorted(); val n = sorted.size
                    return JSONObject().put("queries", n).put("p50_ms", sorted[(n - 1) / 2])
                        .put("p95_ms", sorted[(.95 * (n - 1)).toInt()]).put("p99_ms", sorted[(.99 * (n - 1)).toInt()]).put("max_ms", sorted.last())
                }
                output.put("status", "completed").put("geometry_points", points.length()).put("source_way_in_candidates", recall)
                    .put("points_by_group", JSONObject(groups as Map<*, *>)).put("source_way_recall_by_group", JSONObject(groupRecall as Map<*, *>))
                    .put("bbox_200m", timing(boxTimes)).put("map_matching_50m", timing(matchTimes))
                    .put("database", JSONObject(db.startup.toString())).put("abi", Build.SUPPORTED_ABIS.first()).put("api", Build.VERSION.SDK_INT)
                    .put("alerts_enabled", false).put("automatic_voice_enabled", false)
            } catch (error: Throwable) { output.put("status", "error").put("error", error.toString()) }
            writeDiagnostic("benchmark.json", output)
        }
    }
}
