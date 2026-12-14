package com.aidrive.gpspilot72

import android.app.Activity
import android.app.AlertDialog
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Manual voice capability probe only. Automatic navigation speech is deliberately disabled. */
class VietnameseVoiceTest(private val activity: Activity) : VoiceNavigationManager {
    override var enabled: Boolean
        get()=false
        set(value) { require(!value) { "Automatic voice awaits verified navigation maneuvers" } }
    override var volume=0.7f
    private var muted=false
    private var lastId=""
    private var closed=false
    private var tts: TextToSpeech? = null
    private val audio=activity.getSystemService(AudioManager::class.java)
    private val attributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { if (it==AudioManager.AUDIOFOCUS_LOSS || it==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop() }.build()
    private val state=TextView(activity).apply { text="Đang kiểm tra voice vi-VN cục bộ…"; textSize=16f }
    fun show() {
        val box=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL; setPadding(24,16,24,16); addView(state) }
        box.addView(SeekBar(activity).apply { max=100; progress=70; setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?,p: Int,user: Boolean) { volume=p/100f }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        }) })
        val dialog=AlertDialog.Builder(activity).setTitle("Thử TTS • không phải chỉ dẫn tuyến").setView(box)
            .setPositiveButton("Đọc câu thử",null).setNeutralButton("Mute / unmute",null).setNegativeButton("Đóng",null).create()
        dialog.setOnDismissListener { close() }; dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val engine=tts
            if (engine?.voice == null || engine.voice.isNetworkConnectionRequired) { state.text="Chưa có voice Việt offline. TTS tự động vẫn tắt."; return@setOnClickListener }
            if (muted) { state.text="Đang mute"; return@setOnClickListener }
            if (audio.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return@setOnClickListener
            engine.speak("Đây là câu thử giọng tiếng Việt. Chưa bật hướng dẫn tự động.",TextToSpeech.QUEUE_FLUSH,Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME,volume) },"manual-test")
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { muted=!muted; stop(); state.text=if (muted) "Đã mute" else "Đã unmute • TTS tự động vẫn tắt" }
        tts=TextToSpeech(activity) { code ->
            if (closed) return@TextToSpeech
            val engine=tts ?: return@TextToSpeech
            val voice=engine.voices?.firstOrNull { it.locale.language=="vi" && !it.isNetworkConnectionRequired }
            if (code!=TextToSpeech.SUCCESS || voice==null) { state.text="Không tìm thấy voice Việt offline trên máy. Không tự tải voice."; return@TextToSpeech }
            engine.voice=voice; engine.setAudioAttributes(attributes)
            val output=File(activity.cacheDir,"vi-voice-test.wav")
            engine.setOnUtteranceProgressListener(object: UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) {
                    if (id=="offline-probe") {
                        val valid=output.length()>44
                        File(activity.filesDir,"voice74.json").writeText(JSONObject().put("voice_offline_declared",!voice.isNetworkConnectionRequired).put("synthesis_completed",valid).put("bytes",output.length()).toString())
                        activity.runOnUiThread { if (!closed) state.text=if (valid) "Voice Việt không yêu cầu mạng đã tổng hợp file âm thanh. Chưa kiểm chứng khi ngắt mạng. Bấm Đọc câu thử để nghe." else "Tổng hợp chưa tạo âm thanh hợp lệ" }
                    }
                    audio.abandonAudioFocusRequest(focus)
                }
                @Deprecated("Platform callback") override fun onError(id: String?) { activity.runOnUiThread { if (!closed) state.text="TTS báo lỗi; tự động vẫn tắt" }; audio.abandonAudioFocusRequest(focus) }
            })
            engine.synthesizeToFile("Kiểm tra giọng tiếng Việt cục bộ.",Bundle(),output,"offline-probe")
        }
    }
    override fun speak(instruction: NavigationInstruction) {
        // Capability preparation only; no automatic turn-by-turn speech in Phase 7.4.
        if (!enabled || muted || !instruction.verified || lastId==instruction.routeId+instruction.turn.toString()) return
        lastId=instruction.routeId+instruction.turn.toString()
    }
    override fun stop() { tts?.stop(); audio.abandonAudioFocusRequest(focus); lastId="" }
    override fun close() { closed=true; stop(); tts?.shutdown(); tts=null }
}
