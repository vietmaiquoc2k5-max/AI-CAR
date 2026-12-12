package com.aidrive.assist

import android.app.Activity
import android.graphics.BitmapFactory
import android.os.*
import android.util.Log
import android.widget.TextView
import com.aidrive.assist.ai.*
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Actual detector + Android TTS on a repeated real fixture; never injects detections. */
class Signs69SpeechCheckActivity : Activity() {
    private val worker=Executors.newSingleThreadExecutor()
    private val ui=Handler(Looper.getMainLooper())
    private lateinit var speech:OfflineSignSpeech
    @Volatile private var stopped=false
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        val text=TextView(this).apply {text="Offline voice check: repeated real STOP fixture"};setContentView(text)
        speech=OfflineSignSpeech(this) {text.text=it}
        speech.reset(1);speech.setEnabled(true)
        worker.execute {
            try {
                VietnamTrafficSignDetector.create(this,"fp32","cpu").use {model->
                    val image=assets.open("sign_checks/STOP_3478.jpg").use {BitmapFactory.decodeStream(it)} ?: error("fixture")
                    try {
                        val tracks=VietnamSignTracks();val start=SystemClock.elapsedRealtime()
                        var session=1;var observations=0;var confirmedFrames=0
                        var disabled=false;var enabledAgain=false
                        while(!stopped && SystemClock.elapsedRealtime()-start<30_000) {
                            val elapsed=SystemClock.elapsedRealtime()-start
                            if(elapsed>=14_000 && !disabled) {disabled=true;ui.post {speech.setEnabled(false)}}
                            if(elapsed>=16_000 && !enabledAgain) {enabledAgain=true;ui.post {speech.setEnabled(true)}}
                            if(elapsed>=22_000 && session==1) {session=2;tracks.reset(session);ui.post {speech.reset(2)}}
                            val acquired=SystemClock.elapsedRealtime()
                            val result=model.detect(image)
                            val confirmed=tracks.update(result.detections,acquired,SystemClock.elapsedRealtime(),session,acquired)
                            observations++;if(confirmed.isNotEmpty())confirmedFrames++
                            val activeSession=session
                            ui.post {if(!stopped)speech.update(confirmed,model.labels,activeSession)}
                            Thread.sleep(200)
                        }
                        val report=JSONObject().put("source","real STOP_3478.jpg repeated inference, not motion-video GT")
                            .put("observations",observations).put("confirmed_frames",confirmedFrames).put("sessions",session)
                            .put("duration_ms",SystemClock.elapsedRealtime()-start).put("backend",model.backend)
                        ui.post {
                            report.put("voice_status",speech.status)
                            speech.setEnabled(false)
                            File(filesDir,"signs69-voice-check.json").writeText(report.toString(2))
                            text.text="Voice check completed: ${speech.status}"
                            Log.i("Signs69Voice","COMPLETE signs69-voice-check.json")
                        }
                    } finally {image.recycle()}
                }
            } catch(e:Throwable) {Log.e("Signs69Voice","FAILED",e)}
        }
    }
    override fun onDestroy() {stopped=true;ui.removeCallbacksAndMessages(null);speech.close();worker.shutdown();super.onDestroy()}
}
