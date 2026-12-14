package com.aidrive.assist

import android.app.Activity
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.widget.TextView
import com.aidrive.assist.ai.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Actual native model on changing driving-video frames. Media-time replay is not live FPS. */
class Signs691VideoCheckActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var stopped = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val view = TextView(this).apply { text = "6.9.1: native motion-video threshold matrix" }
        setContentView(view)
        worker.execute {
            try {
                val backend = intent.getStringExtra("backend") ?: "cpu"
                val trackers = listOf(0.35f,0.40f,0.45f,0.55f).flatMap { confidence ->
                    listOf(2,3).map { hits ->
                        Triple("$confidence-$hits", VietnamSignTracks(confidence,hits,if(hits==2) 200 else 350,0f),
                            LegacyVietnamSignTracks(confidence,hits,if(hits==2) 200 else 350))
                    }
                }
                val evaluated=trackers+Triple("production-0.55-2-mean0.70",VietnamSignTracks(),LegacyVietnamSignTracks())+
                    listOf(0.35f,0.40f,0.45f,0.55f).map { floor ->
                        Triple("hysteresis-$floor-2-peak0.75-mean0.60",VietnamSignTracks(floor,2,200,0.60f,0.75f),LegacyVietnamSignTracks())
                    }
                val report = JSONObject().put("scope","Native inference, fixed media-time replay; not live FPS or source-to-speech latency")
                    .put("abi",android.os.Build.SUPPORTED_ABIS[0])
                val rows = JSONArray()
                val referenceName=intent.getStringExtra("reference")
                if(referenceName!=null) {
                    require(referenceName=="reference-video.json")
                    val reference=JSONObject(File(getExternalFilesDir(null),referenceName).readText())
                    require(reference.getString("source_sha256")=="d967a3ca16e0da46a457c527dc5207242dbd0ea50b6a2ee4b2a18b090314a613")
                    report.put("scope","Production Kotlin trackers replay actual recorded predictions at source media times; not new inference or live FPS")
                    val input=reference.getJSONArray("rows")
                    for(index in 0 until input.length()) {
                        val row=input.getJSONObject(index);val ms=row.getLong("video_ms")
                        val detections=row.getJSONArray("detections")
                        val boxes=(0 until detections.length()).map { k ->
                            val b=detections.getJSONObject(k);val xy=b.getJSONArray("xyxy")
                            VietnamSignBox(b.getInt("class"),b.getDouble("confidence").toFloat(),
                                xy.getDouble(0).toFloat(),xy.getDouble(1).toFloat(),xy.getDouble(2).toFloat(),xy.getDouble(3).toFloat())
                        }
                        row.put("matrix",matrix(evaluated,boxes,ms));rows.put(row)
                    }
                    report.put("frames",rows)
                    File(filesDir,"signs691-replay.json").writeText(report.toString(2))
                    Log.i("Signs691Video","COMPLETE signs691-replay.json")
                    runOnUiThread {view.text="Actual prediction replay completed"}
                    return@execute
                }
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(File(getExternalFilesDir(null),"phase643.mp4").path)
                    VietnamTrafficSignDetector.create(this,"fp32",backend).use { model ->
                        report.put("backend",model.backend)
                        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                        val started = SystemClock.elapsedRealtime()
                        val samples=longArrayOf(0,6000,9000,16000,16800,17000,17200,75000,80000,
                            83000,83200,83400,83600,83800,84000,100600,100800,101000,115600,115800,116000)
                        report.put("sampling","21 selected changing frames including positive passages and negative controls; full-video reference replay is separate")
                        for(ms in samples) {
                            if(ms>=duration || stopped) break
                            val image = retriever.getFrameAtTime(ms*1000,MediaMetadataRetriever.OPTION_CLOSEST) ?: error("No frame at $ms")
                            try {
                                val result = model.detect(image)
                                val row = JSONObject().put("video_ms",ms).put("inference_ms",result.inferenceMs)
                                    .put("postprocess_ms",result.postprocessingMs)
                                    .put("detections",JSONArray(result.detections.map { b ->
                                        JSONObject().put("class",b.classId).put("confidence",b.confidence)
                                            .put("xyxy",JSONArray(listOf(b.left,b.top,b.right,b.bottom)))
                                    }))
                                row.put("matrix",matrix(evaluated,result.detections,ms));rows.put(row)
                            } finally { image.recycle() }
                            if(ms%10000==0L) Log.i("Signs691Video","PROGRESS media_ms=$ms")
                        }
                        report.put("wall_ms",SystemClock.elapsedRealtime()-started).put("frames",rows)
                    }
                } finally { retriever.release() }
                if(stopped) error("Interrupted, not completed")
                File(filesDir,"signs691-video.json").writeText(report.toString(2))
                Log.i("Signs691Video","COMPLETE signs691-video.json")
                runOnUiThread { view.text="Native video matrix completed" }
            } catch(error: Throwable) { Log.e("Signs691Video","FAILED",error) }
        }
    }

    private fun matrix(trackers: List<Triple<String,VietnamSignTracks,LegacyVietnamSignTracks>>,
                       detections: List<VietnamSignBox>, ms: Long): JSONObject {
        val matrix=JSONObject()
        fun boxes(items: List<ConfirmedSign>) = JSONArray(items.map { s ->
            JSONObject().put("track",s.trackId).put("class",s.box.classId)
                .put("xyxy",JSONArray(listOf(s.box.left,s.box.top,s.box.right,s.box.bottom)))
                .put("first_detection_to_confirmation_media_ms",ms-s.firstSeenMs)
        })
        for((name,current,legacy) in trackers) {
            matrix.put(name,JSONObject().put("before",boxes(legacy.update(detections,ms,ms,1,ms)))
                .put("after",boxes(current.update(detections,ms,ms,1,ms))))
        }
        return matrix
    }

    override fun onDestroy() { stopped=true;worker.shutdown();super.onDestroy() }
}
