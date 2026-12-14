package com.aidrive.gpspilot72

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import org.json.JSONObject
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Emulator-only: real tile rendering and package I/O. No mock GPS or synthetic roads. */
class HybridMapInstrumentation : Instrumentation() {
    private var allowWifiToggle = false
    private fun shell(command: String): String = android.os.ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }
    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(instance)
    private fun waitFor(seconds: Int, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime()+seconds*1000
        while (SystemClock.elapsedRealtime() < deadline) {
            var done = false
            runOnMainSync { done = condition() }
            if (done) return
            Thread.sleep(500)
        }
        error("Timed out waiting for map state")
    }
    override fun onCreate(arguments: Bundle?) {
        allowWifiToggle = arguments?.getString("allow_emulator_wifi_toggle") == "true"
        super.onCreate(arguments); start()
    }
    override fun onStart() {
        val report = JSONObject().put("evidence","Emulator real OSM map tiles; viewport coordinates are not GPS field evidence")
        var activity: Activity? = null
        var testPanel: HybridMapPanel? = null
        try {
            check(Build.SUPPORTED_ABIS.first() == "x86_64")
            val ctx = targetContext
            val trafficBefore = File(ctx.filesDir,"databases").listFiles().orEmpty().associate { it.name to RoadDatabase.sha(it) }
            val tripsBefore = File(ctx.filesDir,"trips").listFiles().orEmpty().associate { it.name to RoadDatabase.sha(it) }
            ctx.getSharedPreferences("hybrid",0).edit().putBoolean("privacy_seen",true).putString("mode","OFFLINE").commit()
            val store = MapPackageStore(ctx)
            val pack = requireNotNull(store.installBundled())
            report.put("bundled_map_verified",true).put("map_files",pack.meta.getJSONObject("files").length())
            if (File(pack.folder,"search.sqlite").isFile) {
                OfflinePlaceSearch.verify(File(pack.folder,"search.sqlite"),pack.meta.getLong("search_rows"))
                val accented = OfflinePlaceSearch.search(pack.folder,"Nguyễn Huệ")
                val plain = OfflinePlaceSearch.search(pack.folder,"nguyen hue")
                check(accented.isNotEmpty() && accented == plain)
                report.put("native_fts5_verified",true).put("search_rows",pack.meta.getLong("search_rows"))
                    .put("accented_unaccented_search_equivalent",true).put("search_probe_results",plain.size)
            }
            val selectedBefore = store.selected()!!.key
            fun badZip(name: String, content: ByteArray): ByteArrayInputStream {
                val bytes = ByteArrayOutputStream()
                ZipOutputStream(bytes).use { z -> z.putNextEntry(ZipEntry(name)); z.write(content); z.closeEntry() }
                return ByteArrayInputStream(bytes.toByteArray())
            }
            check(runCatching { store.importZip(badZip("../escape",byteArrayOf(1))) }.isFailure)
            check(runCatching { store.importZip(badZip("manifest.json",pack.meta.toString().replace("\"schema_version\":73","\"schema_version\":999").toByteArray())) }.isFailure)
            check(store.selected()!!.key == selectedBefore)
            report.put("invalid_package_preserves_selection",true).put("path_traversal_rejected",true)
            val corrupt = File(ctx.cacheDir,"checksum-test.zip")
            try {
                val meta = JSONObject(pack.meta.toString())
                val files = meta.getJSONObject("files")
                files.getJSONObject(files.keys().next()).put("sha256","0".repeat(64))
                ZipOutputStream(corrupt.outputStream()).use { z ->
                    for (name in files.keys()) {
                        z.putNextEntry(ZipEntry(name)); File(pack.folder,name).inputStream().use { it.copyTo(z) }; z.closeEntry()
                    }
                    z.putNextEntry(ZipEntry("manifest.json")); z.write(meta.toString().toByteArray()); z.closeEntry()
                }
                check(runCatching { corrupt.inputStream().use(store::importZip) }.isFailure)
                check(store.selected()!!.key == selectedBefore)
                report.put("checksum_failure_preserves_active_map",true)
            } finally { corrupt.delete() }
            activity = startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val panel = field(activity!!,"hybridMap") as HybridMapPanel
            testPanel = panel
            runOnMainSync { (field(panel,"followButton") as Button).performClick() }
            waitFor(60) { panel.diagnostics().getBoolean("style_loaded") && panel.diagnostics().getString("source") == "OFFLINE" }
            val map = field(panel,"map") as MapLibreMap
            runOnMainSync { map.cameraPosition = CameraPosition.Builder().target(LatLng(10.775,106.7)).zoom(13.2).bearing(32.0).build() }
            fun roads(): Int = map.queryRenderedFeatures(RectF(0f,0f,panel.mapView.width.toFloat(),panel.mapView.height.toFloat()),"road").size
            report.put("stage","offline_roads")
            waitFor(45) { roads() > 0 }
            var roadCount = 0; runOnMainSync { roadCount = roads() }
            report.put("offline_rendered_road_features",roadCount)
            val before = panel.externalRequests.get(); Thread.sleep(8_000)
            check(panel.externalRequests.get() == before)
            report.put("offline_no_external_requests_8s",true)
            var original: CameraPosition? = null
            runOnMainSync { original = map.cameraPosition; panel.setMode(MapMode.ONLINE) }
            report.put("stage","online_hcm")
            waitFor(60) { panel.diagnostics().getBoolean("style_loaded") && panel.diagnostics().getString("source") == "ONLINE" }
            waitFor(45) { map.queryRenderedFeatures(RectF(0f,0f,panel.mapView.width.toFloat(),panel.mapView.height.toFloat())).any { it.hasProperty("class") } }
            report.put("online_hcm_rendered",true)
            runOnMainSync { panel.setMode(MapMode.OFFLINE) }
            waitFor(30) { panel.diagnostics().getBoolean("style_loaded") && panel.diagnostics().getString("source") == "OFFLINE" }
            runOnMainSync {
                val current = map.cameraPosition; val old = original!!
                check(kotlin.math.abs(current.zoom-old.zoom)<0.001 && kotlin.math.abs(current.bearing-old.bearing)<0.001)
                check(current.target!!.distanceTo(old.target!!) < 0.1)
            }
            report.put("camera_preserved_online_offline",true)
            val offlineCount = panel.externalRequests.get(); Thread.sleep(8_000)
            check(panel.externalRequests.get() == offlineCount)
            report.put("offline_no_external_requests_after_online_8s",true)
            fun findButton(view: View, text: String): Button? {
                if (view is Button && view.text.toString() == text) return view
                if (view is ViewGroup) for (i in 0 until view.childCount) findButton(view.getChildAt(i),text)?.let { return it }
                return null
            }
            runOnMainSync { requireNotNull(findButton(panel.view,"Sáng / Tối")).performClick() }
            waitFor(30) { panel.diagnostics().getBoolean("style_loaded") && roads()>0 }
            report.put("offline_dark_rendered",true)
            runOnMainSync { activity!!.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            Thread.sleep(2_000)
            runOnMainSync { check(panel.mapView.width > panel.mapView.height) }
            runOnMainSync { activity!!.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            Thread.sleep(2_000)
            report.put("orientation_no_crash",true)
            if (allowWifiToggle) {
                val wifiBefore = shell("settings get global wifi_on")
                try {
                    runOnMainSync { panel.setMode(MapMode.AUTO) }
                    waitFor(60) { panel.diagnostics().getString("source") == "ONLINE" && panel.diagnostics().getBoolean("style_loaded") }
                    shell("svc wifi disable")
                    Thread.sleep(12_000)
                    var networkLost = false
                    runOnMainSync { networkLost = !panel.diagnostics().getBoolean("network_validated") }
                    report.put("wifi_disabled_with_consent",true).put("validated_network_loss_observed",networkLost)
                    if (networkLost) {
                        waitFor(30) { panel.diagnostics().getString("source") == "OFFLINE" && panel.diagnostics().getBoolean("style_loaded") && roads()>0 }
                        report.put("auto_fallback_on_real_network_loss",true)
                    } else report.put("wifi_test_limit","Another validated transport remained; no complete loss-of-network claim")
                } finally {
                    shell(if (wifiBefore == "1") "svc wifi enable" else "svc wifi disable")
                    report.put("wifi_original_state_restored",shell("settings get global wifi_on") == wifiBefore)
                }
                waitFor(90) { panel.diagnostics().getString("source") == "ONLINE" && panel.diagnostics().getBoolean("style_loaded") }
                report.put("auto_online_after_wifi_restore",true)
            }
            runOnMainSync { panel.setMode(MapMode.ONLINE); map.cameraPosition = CameraPosition.Builder().target(LatLng(21.028,105.834)).zoom(12.5).build() }
            waitFor(60) { panel.diagnostics().getBoolean("style_loaded") && panel.diagnostics().getString("source") == "ONLINE" }
            waitFor(40) { map.queryRenderedFeatures(RectF(0f,0f,panel.mapView.width.toFloat(),panel.mapView.height.toFloat())).size>10 }
            report.put("online_hanoi_rendered",true)
            runOnMainSync { map.cameraPosition = CameraPosition.Builder().target(LatLng(12.245,109.194)).zoom(12.5).build() }
            Thread.sleep(2_000)
            waitFor(40) { map.queryRenderedFeatures(RectF(0f,0f,panel.mapView.width.toFloat(),panel.mapView.height.toFloat())).size>10 }
            report.put("online_khanhhoa_rendered",true)
            runOnMainSync { panel.setMode(MapMode.OFFLINE); map.cameraPosition = CameraPosition.Builder().target(LatLng(10.775,106.7)).zoom(13.2).build() }
            waitFor(30) { roads()>0 }
            val logger = field(activity!!,"trips") as TripLogger
            runOnMainSync { (field(activity!!,"startButton") as Button).performClick() }
            waitFor(10) { logger.active }
            Thread.sleep(3_000)
            runOnMainSync { (field(activity!!,"stopButton") as Button).performClick() }
            waitFor(10) { !logger.active }
            check(logger.fixCount > 0 && logger.lastFile?.isFile == true)
            report.put("explicit_trip_start_stop",true).put("emulator_recorded_fixes",logger.fixCount)
            // Exercise the real SAF launch/cancel path; do not export any private CSV.
            runOnMainSync { (field(activity!!,"exportButton") as Button).performClick() }
            waitFor(10) { field(activity!!,"resumed") == false }
            for (i in 0..3) {
                sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); Thread.sleep(500)
                var back = false; runOnMainSync { back = field(activity!!,"resumed") == true }
                if (back) break
            }
            waitFor(10) { field(activity!!,"resumed") == true }
            check(!logger.active)
            report.put("csv_export_saf_open_cancel",true).put("recording_not_auto_resumed",true)
            for ((name,hash) in trafficBefore) check(RoadDatabase.sha(File(ctx.filesDir,"databases/$name")) == hash)
            for ((name,hash) in tripsBefore) check(RoadDatabase.sha(File(ctx.filesDir,"trips/$name")) == hash)
            report.put("traffic_files_preserved",trafficBefore.size).put("trip_files_preserved",tripsBefore.size)
            report.put("status","completed")
        } catch (e: Throwable) {
            report.put("status","failed").put("error",e.toString())
            runCatching {
                runOnMainSync {
                    testPanel?.let { panel ->
                        report.put("diagnostics",panel.diagnostics())
                        val map = field(panel,"map") as? MapLibreMap
                        val point = map?.cameraPosition?.target
                        report.put("camera_in_pilot_bbox",point != null && point.latitude in 10.65..10.9 && point.longitude in 106.55..106.85)
                    }
                }
                uiAutomation.takeScreenshot()?.let { bitmap ->
                    File(targetContext.getExternalFilesDir(null),"hybrid-test-failure.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                }
            }
            android.util.Log.e("HybridMapTest","Validation failed",e)
        } finally {
            File(targetContext.getExternalFilesDir(null),"hybrid-validation.json").writeText(report.toString(2))
            finish(if (report.optString("status") == "completed") Activity.RESULT_OK else Activity.RESULT_CANCELED,Bundle().apply { putString("report",report.toString()) })
        }
    }
}
