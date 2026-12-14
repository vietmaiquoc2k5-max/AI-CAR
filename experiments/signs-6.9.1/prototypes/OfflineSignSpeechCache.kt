package com.aidrive.assist.ai

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.io.Closeable
import java.io.File
import java.util.Locale

/** Selects only installed non-network vi-VN voices. No default/network voice fallback. */
class OfflineSignSpeech(context: Context, private val changed: (String) -> Unit) : Closeable {
    private val handler=Handler(Looper.getMainLooper())
    private val queue=SignAnnouncementQueue()
    private val probe=File(context.cacheDir,"sign-voice-local-probe.wav")
    private val audioCache=File(context.cacheDir,"sign-audio").apply {mkdirs()}
    private val cacheJobs=mutableMapOf<String,Pair<String,File>>()
    var cacheEnabled=false
    private var tts: TextToSpeech?=null
    private var ready=false
    private var initialized=false
    private var probing=false
    private var closed=false
    private var session=0
    private var sequence=0L
    private var active: SignAnnouncement?=null
    private var activeId: String?=null
    private var activeAt=0L
    var enabled=false; private set
    var volume=0.7f
        set(value) {field=value.coerceIn(0f,1f)}
    var rate=1f
        set(value) {field=value.coerceIn(0.5f,1.5f)}
    var status="Đang kiểm tra giọng vi-VN trên thiết bị"; private set
    private fun state(message: String) {
        status=message; changed(message);Log.i("SignVoice",message)
    }
    init {
        queue.reset(session)
        tts=TextToSpeech(context.applicationContext) {code->handler.post {
            if(!closed) initialize(code)
        }}
    }
    private fun initialize(code: Int) {
        val engine=tts ?: return
        if(code!=TextToSpeech.SUCCESS) {state("Không có bộ đọc tiếng Việt offline. Cần cài dữ liệu giọng trong Android.");return}
        initialized=true
        engine.setOnUtteranceProgressListener(object: UtteranceProgressListener() {
            override fun onStart(id: String) {handler.post {
                if(id==activeId && !closed) {
                    val sign=active
                    if(sign==null || !enabled || !queue.started(sign,SystemClock.elapsedRealtime())) cancelActive("invalid_start")
                    else Log.i("SignVoice","START session=${sign.session} track=${sign.trackId} class=${sign.classId} confirmation_to_start_ms=${SystemClock.elapsedRealtime()-sign.confirmedMs} first_detection_to_start_ms=${SystemClock.elapsedRealtime()-sign.firstSeenMs} request_to_start_ms=${SystemClock.elapsedRealtime()-activeAt}")
                }
            }}
            override fun onDone(id: String) {handler.post {
                if(closed) return@post
                cacheJobs.remove(id)?.let {(key,temporary)->
                    val file=File(audioCache,"$key.wav")
                    if(validWave(temporary) && temporary.renameTo(file) && engine.addSpeech(key,file)==TextToSpeech.SUCCESS)
                        Log.i("SignVoice","CACHE_READY bytes=${file.length()}")
                    else temporary.delete()
                    return@post
                }
                if(id=="offline-probe") {
                    val valid=probe.isFile && probe.length()>44 && probe.inputStream().use {input->
                        val header=ByteArray(12); input.read(header)==12 && String(header,0,4,Charsets.US_ASCII)=="RIFF" &&
                            String(header,8,4,Charsets.US_ASCII)=="WAVE"
                    }
                    probe.delete();probing=false
                    ready=valid
                    state(if(valid) "Giọng vi-VN không yêu cầu mạng; tổng hợp cục bộ thành công" else "Giọng offline chưa xác minh được; không phát âm")
                } else if(id==activeId) {
                    Log.i("SignVoice","DONE session=${active?.session} track=${active?.trackId}")
                    val completed=active
                    active=null;activeId=null
                    queue.finished(SystemClock.elapsedRealtime())
                    if(cacheEnabled && completed!=null) cache(completed.name)
                }
            }}
            override fun onStop(id: String, interrupted: Boolean) {handler.post {
                if(!closed) {
                    cacheJobs.remove(id)?.second?.delete()
                    Log.i("SignVoice","STOPPED id=$id interrupted=$interrupted")
                    if(id==activeId) {active=null;activeId=null}
                }
            }}
            @Deprecated("Platform callback") override fun onError(id: String) = error(id)
            override fun onError(id: String, code: Int) = error(id)
            private fun error(id: String) {handler.post {
                if(closed) return@post
                cacheJobs.remove(id)?.let {it.second.delete();Log.i("SignVoice","CACHE_FAILED id=$id");return@post}
                if(id=="offline-probe" || id==activeId) {
                    probing=false;ready=false;cancelActive("engine_error");queue.clearPending()
                    state("Không tổng hợp được giọng offline; kiểm tra dữ liệu tiếng Việt trong Android")
                }
            }}
        })
        val locale=Locale.forLanguageTag("vi-VN")
        val voice=engine.voices.orEmpty().filter {
            OfflineVoiceEligibility.accepts(it.locale.language,it.locale.country,it.isNetworkConnectionRequired,it.features.orEmpty())
        }.sortedWith(compareByDescending<android.speech.tts.Voice> {it.quality}.thenBy {it.name}).firstOrNull()
        if(voice==null || engine.isLanguageAvailable(locale)<TextToSpeech.LANG_AVAILABLE ||
            engine.setVoice(voice)!=TextToSpeech.SUCCESS ||
            engine.voice?.name!=voice.name || engine.voice?.isNetworkConnectionRequired!=false) {
            state("Thiếu giọng vi-VN offline đã cài. Mở cài đặt giọng nói Android; ứng dụng không dùng giọng mạng.")
            return
        }
        Log.i("SignVoice","SELECTED name=${voice.name} locale=${voice.locale.toLanguageTag()} network_required=${voice.isNetworkConnectionRequired} features=${voice.features}")
        probe.delete()
        val params=Bundle().apply {
            putString(TextToSpeech.Engine.KEY_FEATURE_EMBEDDED_SYNTHESIS,"true")
            putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS,"false")
        }
        probing=true
        if(engine.synthesizeToFile("Biển báo",params,probe,"offline-probe")!=TextToSpeech.SUCCESS) {
            probing=false;state("Chưa kiểm chứng được giọng offline; không phát âm");return
        }
        handler.postDelayed({if(!closed && !ready) {
            engine.stop();probing=false;probe.delete();state("Kiểm tra giọng offline chưa hoàn tất; kiểm tra dữ liệu giọng Android")
        }},10_000)
    }
    fun refreshIfUnavailable() {if(initialized && !ready && !probing && !closed) initialize(TextToSpeech.SUCCESS)}
    fun setEnabled(value: Boolean) {
        enabled=value
        handler.removeCallbacks(tick)
        if(!value) {cancelActive("disabled");queue.clearPending()}
        else {changed(status);handler.post(tick)}
        Log.i("SignVoice","TOGGLE enabled=$value ready=$ready")
    }
    fun reset(newSession: Int) {
        session=newSession;queue.reset(newSession);cancelActive("source_or_seek")
        Log.i("SignVoice","RESET session=$session")
    }
    fun update(signs: List<ConfirmedSign>, labels: List<VietnamSignLabel>, frameSession: Int) {
        if(!enabled || !ready || frameSession!=session) {
            Log.i("SignVoice","REJECT enabled=$enabled ready=$ready frame_session=$frameSession session=$session confirmed=${signs.size}")
            return
        }
        active?.let {current->
            val latest=signs.firstOrNull {it.trackId==current.trackId}
            if(latest!=null) active=current.copy(capturedMs=latest.capturedMs)
        }
        val now=SystemClock.elapsedRealtime()
        queue.offer(signs.map {SignAnnouncement(it.trackId,it.box.classId,labels[it.box.classId].vietnamese,frameSession,it.capturedMs,it.confirmedMs,it.firstSeenMs)},now)
        Log.i("SignVoice","QUEUE confirmed=${signs.size} cooldown_rejected=${queue.cooldownRejected} stale_rejected=${queue.staleRejected} ready=$ready")
    }
    private val tick=object: Runnable {
        override fun run() {
            if(!enabled || closed) return
            val now=SystemClock.elapsedRealtime()
            if(activeId!=null && now-activeAt>20_000) {cancelActive("engine_timeout");ready=false;state("Bộ đọc chưa hoàn tất; giọng nói đã dừng")}
            if(ready && activeId==null && volume>0f) queue.next(now)?.let {sign->
                val engine=tts ?: return@let
                if(engine.voice?.isNetworkConnectionRequired!=false) {ready=false;state("Giọng không còn ở chế độ offline; đã dừng");return@let}
                val id="sign-${session}-${++sequence}"
                active=sign;activeId=id;activeAt=now
                val params=Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME,volume)
                    putString(TextToSpeech.Engine.KEY_FEATURE_EMBEDDED_SYNTHESIS,"true")
                    putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS,"false")
                }
                engine.setSpeechRate(rate)
                Log.i("SignVoice","REQUEST track=${sign.trackId} class=${sign.classId} cache_enabled=$cacheEnabled confirmation_to_request_ms=${now-sign.confirmedMs}")
                val cacheKey=cacheKey(sign.name)
                val cached=File(audioCache,"$cacheKey.wav")
                val text=if(cacheEnabled && validWave(cached) && engine.addSpeech(cacheKey,cached)==TextToSpeech.SUCCESS) cacheKey else sign.name
                Log.i("SignVoice","CACHE_HIT hit=${text==cacheKey}")
                if(engine.speak(text,TextToSpeech.QUEUE_FLUSH,params,id)!=TextToSpeech.SUCCESS) {
                    cancelActive();ready=false;state("Bộ đọc offline từ chối phát âm; đã dừng")
                }
            }
            handler.postDelayed(this,100)
        }
    }
    private fun cache(name: String) {
        val engine=tts ?: return
        val key=cacheKey(name)
        val file=File(audioCache,"$key.wav")
        if(validWave(file)) {engine.addSpeech(key,file);return}
        // Bound storage. Cache is an opt-in experiment until measured on the target device.
        if(audioCache.listFiles().orEmpty().size>=82) return
        val id="cache-$key"
        val temporary=File(audioCache,"$key.pending")
        cacheJobs[id]=key to temporary
        val params=Bundle().apply {
            putString(TextToSpeech.Engine.KEY_FEATURE_EMBEDDED_SYNTHESIS,"true")
            putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS,"false")
        }
        if(engine.synthesizeToFile(name,params,temporary,id)!=TextToSpeech.SUCCESS) cacheJobs.remove(id)
    }
    private fun cacheKey(name: String) = "sign-audio-"+
        "${tts?.voice?.name}-$rate-$name".hashCode().toUInt().toString(16)
    private fun validWave(file: File): Boolean = file.isFile && file.length()>44 && file.inputStream().use {
        val header=ByteArray(12)
        it.read(header)==12 && String(header,0,4,Charsets.US_ASCII)=="RIFF" && String(header,8,4,Charsets.US_ASCII)=="WAVE"
    }
    private fun cancelActive(reason: String="engine_rejected") {
        val hadActive=activeId!=null
        if(hadActive) Log.i("SignVoice","CANCEL session=$session track=${active?.trackId} reason=$reason")
        active=null;activeId=null;if(hadActive)tts?.stop()
    }
    override fun close() {
        closed=true;enabled=false;handler.removeCallbacksAndMessages(null)
        cancelActive("closed");tts?.stop();tts?.shutdown();tts=null;probe.delete()
        cacheJobs.values.forEach {it.second.delete()};cacheJobs.clear()
    }
}
