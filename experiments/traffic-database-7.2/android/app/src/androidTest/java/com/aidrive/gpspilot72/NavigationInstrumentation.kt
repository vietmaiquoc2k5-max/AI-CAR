package com.aidrive.gpspilot72

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import btools.router.OsmNodeNamed
import btools.router.RoutingContext
import btools.router.RoutingEngine
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.style.sources.GeoJsonSource
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Real provider + engine routes on public fixtures only. No GPS injection or driving claim. */
class NavigationInstrumentation : Instrumentation() {
    private var count=3
    private var publicAllowed=false
    private var networkToggle=false
    private fun field(o: Any,name: String): Any?=o.javaClass.getDeclaredField(name).apply { isAccessible=true }.get(o)
    private fun shell(s: String)=android.os.ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(s)).bufferedReader().use { it.readText() }
    private fun screenshot(name: String): Boolean {
        fun pilotForeground()=shell("dumpsys activity activities").lineSequence()
            .filter { "topResumedActivity" in it || "mResumedActivity" in it }.any { targetContext.packageName in it }
        if(!pilotForeground()) return false
        val bitmap=uiAutomation.takeScreenshot() ?: return false
        if(!pilotForeground() || (name=="landscape" && bitmap.width<=bitmap.height)) { bitmap.recycle(); return false }
        File(targetContext.getExternalFilesDir(null),"navigation74-$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
        return true
    }
    private fun probeVoice(networkDisabled: Boolean): JSONObject {
        val result=JSONObject().put("network_disabled_during_probe",networkDisabled).put("automatic_guidance_enabled",false)
        val initialized=CountDownLatch(1); val synthesized=CountDownLatch(1)
        var tts: android.speech.tts.TextToSpeech?=null; var initCode=-1; var done=false
        runOnMainSync { tts=android.speech.tts.TextToSpeech(targetContext) { initCode=it; initialized.countDown() } }
        try {
            if(!initialized.await(20,TimeUnit.SECONDS) || initCode!=android.speech.tts.TextToSpeech.SUCCESS) return result.put("available",false).put("reason","TTS initialization unavailable")
            val engine=tts!!
            val voice=engine.voices?.firstOrNull { it.locale.language=="vi" && !it.isNetworkConnectionRequired }
            if(voice==null) return result.put("available",false).put("reason","No installed offline Vietnamese voice; no voice downloaded")
            val file=File(targetContext.cacheDir,"vi74-probe.wav")
            engine.voice=voice
            engine.setOnUtteranceProgressListener(object: android.speech.tts.UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { done=true; synthesized.countDown() }
                @Deprecated("Platform callback") override fun onError(id: String?) { synthesized.countDown() }
            })
            val status=engine.synthesizeToFile("Kiểm tra tổng hợp tiếng Việt trên thiết bị.",Bundle(),file,"probe74")
            synthesized.await(20,TimeUnit.SECONDS)
            return result.put("available",true).put("voice_requires_network",voice.isNetworkConnectionRequired)
                .put("synthesis_completed",status==android.speech.tts.TextToSpeech.SUCCESS && done && file.length()>44).put("audio_bytes",file.length())
        } finally { runOnMainSync { tts?.stop(); tts?.shutdown() } }
    }
    private fun waitFor(seconds: Int,action: () -> Boolean) {
        val end=SystemClock.elapsedRealtime()+seconds*1000
        while(SystemClock.elapsedRealtime()<end) { var done=false; runOnMainSync { done=action() }; if(done) return; Thread.sleep(300) }
        error("Timed out waiting for UI state")
    }
    override fun onCreate(arguments: Bundle?) {
        publicAllowed=arguments?.getString("allow_public_fixture_requests")=="true"
        networkToggle=arguments?.getString("allow_emulator_network_toggle")=="true"
        count=arguments?.getString("count")?.toInt()?.coerceIn(1,30) ?: 3
        super.onCreate(arguments); start()
    }
    override fun onStart() {
        val report=JSONObject().put("abi",Build.SUPPORTED_ABIS.first()).put("evidence","Real network/native Android routes using PUBLIC OSM planning fixtures; no injected GPS; no field-drive or legal-restriction accuracy claim")
        var activity: Activity?=null
        var service: OnlineNavigationServices?=null
        val preferences=targetContext.getSharedPreferences("hybrid",0)
        val previousMode=preferences.getString("mode","AUTO")!!
        val session=File(targetContext.filesDir,"navigation74/session.json")
        val previousSession=if(session.exists()) session.readBytes() else null
        var wifi: Boolean?=null; var mobile: Boolean?=null
        try {
            check(publicAllowed) { "Explicit public fixture request authorization required" }
            check(!networkToggle || Build.SUPPORTED_ABIS.first()=="x86_64")
            val before=listOf("databases","trips").flatMap { File(targetContext.filesDir,it).walkTopDown().filter(File::isFile).toList() }.associate { it.absolutePath to RoadDatabase.sha(it) }
            val fixtures=JSONArray(context.assets.open("route-fixtures.json").bufferedReader().use { it.readText() })
            service=OnlineNavigationServices(targetContext.cacheDir).apply { allowed.set(true) }
            val routes=mutableListOf<RouteResult>(); val online=JSONArray()
            for(i in 0 until count) {
                val test=fixtures.getJSONObject(if(count<30 && i==count-1) 29 else i)
                fun point(key: String): RoutePoint { val p=test.getJSONArray(key); return RoutePoint(p.getDouble(0),p.getDouble(1)) }
                val outcome=service.route(point("start"),point("end"))
                val row=JSONObject().put("id",test.getString("id")).put("elapsed_ms",service.lastMillis ?: JSONObject.NULL)
                if(outcome is RoutingOutcome.Available) {
                    val route=outcome.route; routes+=route
                    row.put("available",true).put("distance_m",route.distanceMeters).put("duration_s",route.durationSeconds).put("geometry_points",route.geometry.size).put("maneuvers",route.turns.size).put("alternatives",route.alternatives.size)
                    check(route.turns.all { it.maneuver.isNotEmpty() && it.point!=null })
                    check(RouteSession.decode(RouteSession.encode(route)).geometry==route.geometry)
                } else row.put("available",false)
                online.put(row)
            }
            report.put("online_routes",online).put("online_requests",count).put("online_available",routes.size)
            check(routes.isNotEmpty()) { "No actual online route available" }
            val original=routes.first()
            val moved=original.geometry[original.geometry.size/3]
            val recalculated=service.route(moved,original.geometry.last())
            report.put("public_fixture_recalculation_available",recalculated is RoutingOutcome.Available)
                .put("public_fixture_recalculation_ms",service.lastMillis ?: JSONObject.NULL)
                .put("gps_triggered_reroute_field_validated",false)
            val search=JSONArray()
            for(query in listOf("Ben Thanh Market Ho Chi Minh City","Hoan Kiem Hanoi","Nha Trang Vietnam")) {
                val hits=runCatching { service.search(query) }
                val requestsAfter=service.requests
                if(hits.isSuccess) { service.search(query); check(service.requests==requestsAfter) }
                search.put(JSONObject().put("query",query).put("available",hits.isSuccess).put("results",hits.getOrNull()?.size ?: 0).put("repeat_cached",hits.isSuccess))
            }
            report.put("public_geocoder_queries",search)
            check(runCatching { OnlineNavigationServices.parseRoutes(JSONObject().put("code","NoRoute"),RoutePoint(10.0,106.0),RoutePoint(11.0,106.0)) }.isFailure)
            report.put("no_route_response_rejected",true)
            val requests=service.requests
            val queued=service.scopedProvider(); val staleTicket=service.ticket()
            service.cancel(); service.allowed.set(true)
            check(queued.route(RoutePoint(10.77,106.7),RoutePoint(10.78,106.71)) is RoutingOutcome.Unavailable)
            check(runCatching { service.search("Ben Thanh Market Ho Chi Minh City",staleTicket) }.isFailure)
            check(service.requests==requests)
            report.put("cancelled_queued_generation_zero_http",true)
            service.allowed.set(false)
            val manager=HybridRoutingManager(service,null)
            check(manager.route(RoutePoint(10.77,106.7),RoutePoint(10.78,106.71),MapMode.OFFLINE,false) is RoutingOutcome.Unavailable)
            check(service.requests==requests)
            report.put("offline_routing_mode_zero_http",true)
            // BRouter test-only Java engine. It is NOT registered as an operational OfflineRoutingProvider.
            val root=File(targetContext.cacheDir,"brouter74").apply { mkdirs() }
            for(name in listOf("E105_N10.rd5","car-vario.brf","lookups.dat","LICENSE")) {
                context.assets.open(name).use { input -> File(root,name).outputStream().use { input.copyTo(it) } }
            }
            val offline=JSONArray()
            for(i in 0 until count) {
                val test=fixtures.getJSONObject(i%25)
                val points=listOf("start","end").mapIndexed { n,key -> val p=test.getJSONArray(key); OsmNodeNamed().apply {
                    ilon=((p.getDouble(1)+180)*1000000).roundToInt(); ilat=((p.getDouble(0)+90)*1000000).roundToInt(); name="fixture-$n"
                } }
                val rc=RoutingContext().apply { localFunction=File(root,"car-vario.brf").absolutePath; memoryclass=128; turnInstructionMode=3 }
                val started=SystemClock.elapsedRealtime()
                val engine=RoutingEngine(null,null,root,points,rc).apply { quite=true }
                engine.doRun(20000)
                val track=engine.foundTrack
                val ok=engine.errorMessage==null && track!=null && track.nodes.size>2 && track.distance>1
                offline.put(JSONObject().put("id",test.getString("id")+if(i>=25) "-repeat" else "").put("available",ok)
                    .put("elapsed_ms",SystemClock.elapsedRealtime()-started).put("pss_kb_after",Debug.getPss())
                    .put("distance_m",if(ok) track.distance else JSONObject.NULL).put("geometry_points",if(ok) track.nodes.size else 0)
                    .put("car_mode",rc.carMode).put("turn_restrictions_enabled",rc.considerTurnRestrictions)
                    .put("error",if(ok) JSONObject.NULL else engine.errorMessage?.take(180)))
                engine.terminate()
            }
            report.put("offline_feasibility_routes",offline).put("offline_graph_bytes",File(root,"E105_N10.rd5").length())
                .put("offline_operational_enabled",false).put("conditional_restrictions_validated",false)
            // Render an actual accepted network route on the existing OFFLINE basemap.
            activity=startActivitySync(Intent(targetContext,MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            val panel=field(activity,"hybridMap") as HybridMapPanel
            runOnMainSync { panel.setMode(MapMode.OFFLINE) }
            waitFor(90) { panel.diagnostics().optBoolean("style_loaded") }
            val nav=panel.navigation
            val accept=nav.javaClass.getDeclaredMethod("accept",RouteResult::class.java,Boolean::class.javaPrimitiveType).apply { isAccessible=true }
            runOnMainSync { accept.invoke(nav,routes.first(),false) }
            waitFor(20) { val m=field(panel,"map") as MapLibreMap; m.style?.getSourceAs<GeoJsonSource>("route74")?.querySourceFeatures(null)?.isNotEmpty()==true }
            report.put("actual_online_route_on_offline_map",true)
            Thread.sleep(1200); val portraitCaptured=screenshot("portrait")
            val originalGeometry=routes.first().geometry
            runOnMainSync { panel.displayRoute(routes.first(),true); activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            Thread.sleep(1500)
            val landscapeCaptured=screenshot("landscape")
            report.put("private_route_screenshots_saved",portraitCaptured && landscapeCaptured)
                .put("portrait_capture_verified_foreground",portraitCaptured).put("landscape_capture_verified_foreground",landscapeCaptured)
            check((field(nav,"route") as RouteResult).geometry==originalGeometry)
            runOnMainSync { activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            report.put("orientation_retains_route",true)
            if(networkToggle) {
                val validatedBefore=panel.diagnostics().getBoolean("network_validated")
                wifi=shell("settings get global wifi_on").trim()=="1"; mobile=shell("settings get global mobile_data").trim()=="1"
                shell("svc wifi disable"); shell("svc data disable"); Thread.sleep(5000)
                waitFor(20) { !panel.diagnostics().getBoolean("network_validated") }
                check(shell("settings get global wifi_on").trim()=="0" && shell("settings get global mobile_data").trim()=="0")
                report.put("network_validated_during_loss",false).put("both_emulator_radios_disabled",true)
                check((field(nav,"route") as RouteResult).geometry==originalGeometry)
                check(panel.diagnostics().getString("source")=="OFFLINE")
                report.put("route_retained_during_real_network_loss",true)
                report.put("vietnamese_voice",probeVoice(true))
                shell("svc wifi "+if(wifi==true) "enable" else "disable"); shell("svc data "+if(mobile==true) "enable" else "disable")
                Thread.sleep(4000)
                if(validatedBefore) waitFor(30) { panel.diagnostics().getBoolean("network_validated") }
                report.put("network_validated_after_restore",panel.diagnostics().getBoolean("network_validated"))
                report.put("network_settings_restored",(shell("settings get global wifi_on").trim()=="1")==wifi && (shell("settings get global mobile_data").trim()=="1")==mobile)
            }
            if(!networkToggle) report.put("vietnamese_voice",probeVoice(false))
            val serialized=RouteSession.encode(routes.first()); check(RouteSession.decode(serialized).turns.size==routes.first().turns.size)
            report.put("route_session_roundtrip",true)
            // Fixture replay exercises tracking on actual engine geometry; explicitly NOT GPS field evidence.
            val tracker=NavigationProgress(routes.first()); val p=routes.first().geometry.first()
            val sample=NavigationProgress.Fix(p,5.0,1000,0)
            check(!tracker.update(sample).confirmed)
            check(tracker.update(sample.copy(timeMillis=2000)).confirmed)
            check(!tracker.update(sample.copy(timeMillis=3000,ageMillis=11000)).confirmed)
            report.put("public_route_replay_fresh_then_weak_gps",true)
            runOnMainSync { nav.clear() }
            check(!nav.diagnostics().getBoolean("route_present"))
            report.put("cancel_clears_route",true)
            val after=before.all { (name,hash) -> File(name).isFile && RoadDatabase.sha(File(name))==hash }
            check(after); report.put("old_database_trip_hashes_preserved",true).put("old_files_hashed",before.size)
            report.put("status","PASS")
        } catch(t: Throwable) {
            report.put("status","FAIL").put("error_type",t.javaClass.simpleName).put("error",t.message?.take(240))
            android.util.Log.e("Navigation74Test","Validation failed",t)
        } finally {
            if(wifi!=null) shell("svc wifi "+if(wifi==true) "enable" else "disable")
            if(mobile!=null) shell("svc data "+if(mobile==true) "enable" else "disable")
            service?.close()
            if(activity!=null) { runOnMainSync { activity.finish() }; Thread.sleep(1500) }
            preferences.edit().putString("mode",previousMode).commit()
            if(previousSession!=null) { session.parentFile?.mkdirs(); session.writeBytes(previousSession) } else session.delete()
            File(targetContext.getExternalFilesDir(null),"navigation74-tests.json").writeText(report.toString(2))
            finish(if(report.optString("status")=="PASS") Activity.RESULT_OK else Activity.RESULT_CANCELED,Bundle().apply { putString("report",report.toString()) })
        }
    }
}
