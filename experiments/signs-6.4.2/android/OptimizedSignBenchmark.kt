package com.aidrive.yolo11sexperiment

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.aidrive.assist.ai.Yolo26nDetector
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.ceil

private data class VideoFrame(val index: Int, val ptsUs: Long, val dueMs: Long, val bitmap: Bitmap)

private fun encode(detections: List<Detection>) = JSONArray().apply {
    detections.forEach { d ->
        put(JSONObject().put("id", d.classId).put("vi", d.label).put("score", d.confidence.toDouble())
            .put("xyxy_px", JSONArray(listOf(d.x1, d.y1, d.x2, d.y2))))
    }
}

private fun timings(values: List<Double>, durationMs: Long): JSONObject {
    require(values.isNotEmpty())
    val sorted = values.sorted()
    fun percentile(q: Double) = sorted[(ceil(q * sorted.size).toInt() - 1).coerceAtLeast(0)]
    return JSONObject().put("calls", values.size).put("calls_per_second", 1000.0 * values.size / durationMs)
        .put("p50_ms", percentile(0.5)).put("p95_ms", percentile(0.95))
}

/** MP4 presentation order, including streams whose decode order contains B frames. */
private fun presentationTimes(file: File): List<Long> {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.path)
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString("mime")?.startsWith("video/") == true
        }
        extractor.selectTrack(track)
        val times = ArrayList<Long>()
        while (extractor.sampleTime >= 0) {
            times += extractor.sampleTime
            extractor.advance()
        }
        return times.sorted()
    } finally {
        extractor.release()
    }
}

class OptimizedSignBenchmark : Activity() {
    private lateinit var detectionView: DetectionView
    private lateinit var status: TextView
    @Volatile private var active = true
    private val frames = AtomicReference<VideoFrame?>()
    private val epoch = AtomicLong()
    private val peak = AtomicLong()
    private val decodeTimes = ArrayList<Double>()
    private val decodeAges = ArrayList<Double>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        detectionView = DetectionView(this)
        status = TextView(this).apply { text = "6.4.2 · Đang kiểm thử hai model" }
        setContentView(FrameLayout(this).apply {
            addView(detectionView)
            addView(status, FrameLayout.LayoutParams(-1, -2))
        })
        Thread({
            try {
                runExperiment()
            } catch (error: Throwable) {
                Log.e(TAG, "Benchmark failed", error)
                runOnUiThread { status.text = error.toString() }
            }
        }, "signs641-ort").start()
    }

    private fun runExperiment() {
        require(Build.VERSION.SDK_INT >= 28) { "Video frame indexing requires Android API 28" }
        val video = File(getExternalFilesDir(null), "phase641.mp4")
        require(video.isFile) { "Missing test MP4 at " + video.path }
        val timestamps = presentationTimes(video)
        require(timestamps.size >= 2)
        val baseline = Debug.getPss()
        val report = JSONObject().put("abi", Build.SUPPORTED_ABIS.first()).put("api", Build.VERSION.SDK_INT)
            .put("sign_model_sha256", OptimizedTrafficSignDetector.MODEL_SHA256)
            .put("video_bytes", video.length()).put("video_frames", timestamps.size)
            .put("baseline_pss_kib", baseline)
            .put("threads", intent.getIntExtra("threads", 2))
            .put("nnapi_requested", intent.getBooleanExtra("nnapi", false))
        val labeled = JSONArray()
        OptimizedTrafficSignDetector(this, intent.getIntExtra("threads", 2),
            intent.getBooleanExtra("nnapi", false)).use { sign ->
            val libraries = File("/proc/self/maps").useLines { lines ->
                lines.filter { "libonnxruntime" in it }.map { it.substringAfterLast('/') }.distinct().toList()
            }
            require(libraries.isNotEmpty()) { "ORT native libraries missing from process maps" }
            report.put("ort_libraries", JSONArray(libraries))
            val images = assets.open("benchmark/manifest.json").bufferedReader().use {
                JSONObject(it.readText()).getJSONArray("test_images")
            }
            for (i in 0 until images.length()) {
                check(active)
                val name = images.getJSONObject(i).getString("image")
                val bitmap = assets.open("benchmark/" + name).use(BitmapFactory::decodeStream)
                val found = sign.detect(bitmap)
                labeled.put(JSONObject().put("image", name).put("width", bitmap.width)
                    .put("height", bitmap.height).put("detections", encode(found)))
                if (i == 3) runOnUiThread { detectionView.setResult(bitmap, found) } else bitmap.recycle()
            }
            report.put("labeled_images", labeled)
            for (mode in listOf("sign_only", "vehicle_only", "both")) {
                val measurement = JSONObject()
                concurrent(sign, video, timestamps, measurement, mode)
                report.put(mode, measurement)
            }
        }
        check(active)
        val target = File(filesDir, "report-" + System.currentTimeMillis() + ".json")
        val pending = File(filesDir, target.name + ".tmp")
        pending.writeText(report.toString(2))
        check(pending.renameTo(target))
        Log.i(TAG, "COMPLETE " + target.name)
        runOnUiThread { status.text = "6.4.2 · Đã đo xong hai model · 7 ảnh và video" }
    }

    private fun concurrent(sign: OptimizedTrafficSignDetector, video: File, pts: List<Long>, report: JSONObject, mode: String) {
        decodeTimes.clear()
        decodeAges.clear()
        frames.set(null)
        val workers = Executors.newFixedThreadPool(2)
        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val vehicleTimes = ArrayList<Double>()
        val signTimes = ArrayList<Double>()
        val signFrames = JSONArray()
        val stages = JSONArray()
        var backend = ""
        var published = 0
        var stale = 0
        val failure = AtomicReference<Throwable?>()
        fun worker(body: () -> Unit) = workers.submit {
            try {
                body()
            } catch (error: Throwable) {
                failure.compareAndSet(null, error)
                ready.countDown()
                throw error
            }
        }
        fun running() = active && failure.get() == null && now() - epoch.get() < DURATION_MS
        fun awaitStart() {
            ready.countDown()
            check(go.await(90, TimeUnit.SECONDS))
        }
        try {
            val source = worker {
                val decoder = MediaMetadataRetriever()
                try {
                    decoder.setDataSource(video.path)
                    require(decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toInt() == pts.size)
                    awaitStart()
                    var last = -1
                    while (running()) {
                        val playbackUs = pts.first() + (now() - epoch.get()) * 1000
                        val search = pts.binarySearch(playbackUs)
                        val index = if (search >= 0) search else (-search - 2).coerceIn(0, pts.lastIndex)
                        if (last != index) {
                            val decodeStart = System.nanoTime()
                            val bitmap = checkNotNull(decoder.getScaledFrameAtTime(
                                pts[index], MediaMetadataRetriever.OPTION_CLOSEST, 640, 360))
                            decodeTimes += (System.nanoTime() - decodeStart) / 1e6
                            decodeAges += (now() - epoch.get() - (pts[index]-pts.first())/1000).toDouble()
                            frames.set(VideoFrame(index, pts[index], epoch.get() + (pts[index]-pts.first())/1000, bitmap))
                            last = index
                            published++
                        }
                        Thread.sleep(35)
                    }
                } finally {
                    decoder.release()
                }
            }
            val vehicles = worker {
                Yolo26nDetector.create(applicationContext).use { detector ->
                    backend = detector.accelerator
                    awaitStart()
                    var last = -1
                    while (running()) {
                        if (mode == "sign_only") { Thread.sleep(10); continue }
                        val frame = frames.get()
                        if (frame == null || frame.index == last) {
                            Thread.sleep(5)
                            continue
                        }
                        last = frame.index
                        val started = System.nanoTime()
                        detector.detect(frame.bitmap, collectDiagnostics = false)
                        vehicleTimes += (System.nanoTime() - started) / 1e6
                    }
                }
            }
            check(ready.await(90, TimeUnit.SECONDS)) { "Worker load timeout" }
            failure.get()?.let { throw it }
            val loaded = Debug.getPss()
            peak.set(loaded)
            report.put("both_models_pss_kib", loaded)
            epoch.set(now())
            go.countDown()
            var next = epoch.get()
            var last = -1
            while (running()) {
                if (mode == "vehicle_only") { Thread.sleep(10); continue }
                val frame = frames.get()
                if (frame == null || frame.index == last || now() < next) {
                    Thread.sleep(5)
                    continue
                }
                last = frame.index
                next = now() + SIGN_PERIOD_MS
                val start = System.nanoTime()
                val detections = sign.detect(frame.bitmap)
                signTimes += (System.nanoTime() - start) / 1e6
                stages.put(sign.lastTiming)
                val age = now() - frame.dueMs
                val row = JSONObject().put("index", frame.index).put("pts_us", frame.ptsUs)
                    .put("age_ms", age).put("width", frame.bitmap.width).put("height", frame.bitmap.height)
                if (age <= MAX_AGE_MS) row.put("detections", encode(detections)) else stale++
                signFrames.put(row)
                peak.updateAndGet { maxOf(it, Debug.getPss()) }
            }
            source.get(45, TimeUnit.SECONDS)
            vehicles.get(45, TimeUnit.SECONDS)
            failure.get()?.let { throw it }
            check(active)
            val duration = now() - epoch.get()
            report.put("elapsed_ms", duration).put("decoder_frames_published", published)
                .put("sign_period_ms", SIGN_PERIOD_MS).put("max_age_ms", MAX_AGE_MS)
                .put("stale_results_discarded", stale).put("sign_samples", signFrames)
                .put("sign", if (signTimes.isEmpty()) JSONObject.NULL else timings(signTimes, duration))
                .put("vehicles", if (vehicleTimes.isEmpty()) JSONObject.NULL else timings(vehicleTimes, duration))
                .put("decode", timings(decodeTimes, duration))
                .put("decode_age", timings(decodeAges, duration)).put("sign_stages", stages)
                .put("render", "disabled during timed video inference")
                .put("vehicle_backend", backend).put("peak_sampled_pss_kib", peak.get())
        } finally {
            active = active && failure.get() == null
            go.countDown()
            workers.shutdownNow()
            workers.awaitTermination(45, TimeUnit.SECONDS)
            frames.set(null)
        }
    }

    override fun onStop() {
        active = false
        super.onStop()
    }

    private fun now() = SystemClock.elapsedRealtime()

    companion object {
        private const val TAG = "Signs642"
        private const val DURATION_MS = 20_000L
        private const val SIGN_PERIOD_MS = 1_000L
        private const val MAX_AGE_MS = 1_500L
    }
}
