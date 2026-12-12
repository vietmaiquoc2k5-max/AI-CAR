package com.aidrive.assist

import android.app.Activity
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.widget.TextView
import com.aidrive.assist.ai.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Real local-model fixture regression. Repeated still inputs do not establish motion-video accuracy. */
class Signs69CheckActivity : Activity() {
    private val worker=Executors.newSingleThreadExecutor()
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val text=TextView(this).apply {text="Phase 6.9: local sign model checks"};setContentView(text)
        worker.execute {
            try {
                val labels=VietnamTrafficSignDetector.verifiedLabels(this)
                val report=JSONObject().put("labels",JSONArray(labels.map {JSONObject().put("id",it.id).put("name",it.name).put("vi",it.vietnamese)}))
                    .put("abi",android.os.Build.SUPPORTED_ABIS[0]).put("models",JSONArray())
                for(variant in listOf("fp32","fp16","onnx")) {
                    val detector:VietnamSignModel=if(variant=="onnx") OnnxVietnamSignDetector(this)
                        else VietnamTrafficSignDetector.create(this,variant,"auto")
                    detector.use {model->
                        val rows=JSONArray();val sequences=JSONArray()
                        for(name in assets.list("sign_checks").orEmpty().filter {it.endsWith(".jpg")}.sorted()) {
                            val image=assets.open("sign_checks/$name").use {BitmapFactory.decodeStream(it)} ?: error(name)
                            try {
                                val tracks=VietnamSignTracks();val sequence=JSONArray()
                                repeat(3) {index->
                                    val captured=SystemClock.elapsedRealtime()
                                    val result=model.detect(image)
                                    val confirmed=tracks.update(result.detections,captured,SystemClock.elapsedRealtime(),1,index.toLong())
                                    if(index==2) rows.put(JSONObject().put("image",name).put("width",image.width).put("height",image.height)
                                        .put("inference_ms",result.inferenceMs).put("detections",JSONArray(result.detections.map {box->
                                            JSONObject().put("id",box.classId).put("vi",labels[box.classId].vietnamese).put("score",box.confidence)
                                                .put("xyxy_px",JSONArray(listOf(box.left,box.top,box.right,box.bottom)))
                                        })))
                                    sequence.put(JSONObject().put("observation",index+1).put("raw_count",result.detections.size)
                                        .put("confirmed_count",confirmed.size).put("track_ids",JSONArray(confirmed.map {it.trackId})))
                                    // Ensure the fixture sequence spans real elapsed time, not invented timestamps.
                                    if(index<2) Thread.sleep(200)
                                }
                                sequences.put(JSONObject().put("image",name).put("observations",sequence))
                            } finally {image.recycle()}
                        }
                        report.getJSONArray("models").put(JSONObject().put("variant",variant).put("backend",model.backend)
                            .put("labeled_images",rows).put("still_sequence_checks",sequences))
                    }
                }
                report.put("ort_native_maps",JSONArray(File("/proc/self/maps").readLines().filter {"libonnxruntime" in it}))
                File(filesDir,"signs69-check.json").writeText(report.toString(2))
                Log.i("Signs69Check","COMPLETE signs69-check.json")
                runOnUiThread {text.text="Phase 6.9 checks completed: three variants, seven real fixtures each"}
            } catch(e:Throwable) {Log.e("Signs69Check","FAILED",e);runOnUiThread {text.text="Failed: ${e.message}"}}
        }
    }
    override fun onDestroy() {worker.shutdown();super.onDestroy()}
}
