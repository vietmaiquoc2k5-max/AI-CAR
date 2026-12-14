package com.aidrive.assist.ai

import kotlin.math.max
import kotlin.math.min

data class ConfirmedSign(val trackId: Long, val box: VietnamSignBox, val capturedMs: Long)

/** Separate sign identity domain; never associates signs with vehicle tracks or lanes. */
class VietnamSignTracks(
    private val minimumConfidence: Float = 0.55f,
    private val requiredHits: Int = 3,
    private val minimumSpanMs: Long = 350,
) {
    private data class Track(
        val id: Long, var box: VietnamSignBox, var firstMs: Long,
        var lastMs: Long, var hits: Int,
    )
    private val tracks = mutableListOf<Track>()
    private var nextId = 1L
    private var generation = -1
    private var lastSource = Long.MIN_VALUE

    fun reset(session: Int) {
        tracks.clear(); generation = session; lastSource = Long.MIN_VALUE
        // IDs do not restart on seek, avoiding accidental reuse by UI/speech clients.
    }

    fun update(boxes: List<VietnamSignBox>, capturedMs: Long, nowMs: Long,
               session: Int, sourceTimestamp: Long): List<ConfirmedSign> {
        if (session < generation) return emptyList()
        if (session != generation) reset(session)
        if (nowMs - capturedMs !in 0..VietnamSignFreshness.MAX_AGE_MS || sourceTimestamp <= lastSource) return emptyList()
        lastSource = sourceTimestamp
        tracks.removeAll { capturedMs - it.lastMs !in 0..VietnamSignFreshness.MAX_AGE_MS }
        val candidates = boxes.filter {
            it.classId in 0 until 82 && it.confidence.isFinite() && it.confidence in minimumConfidence..1f &&
                listOf(it.left,it.top,it.right,it.bottom).all(Float::isFinite) && it.right > it.left && it.bottom > it.top
        }.sortedByDescending { it.confidence }.fold(mutableListOf<VietnamSignBox>()) { kept, box ->
            if (kept.none { overlap(it,box) >= if (it.classId == box.classId) 0.55f else 0.85f }) kept.add(box)
            kept
        }.take(64)
        val remaining = tracks.toMutableList()
        val observed = mutableListOf<Track>()
        // Global greedy association: a detection and a track can each be used only once.
        val pending = candidates.toMutableList()
        while (pending.isNotEmpty()) {
            var best = 0.15f
            var matchedTrack: Track? = null
            var matchedBox: VietnamSignBox? = null
            for (track in remaining) for (box in pending) {
                val score = overlap(track.box, box)
                if (score > best) { best=score; matchedTrack=track; matchedBox=box }
            }
            if (matchedTrack == null) break
            val track = matchedTrack
            val box = checkNotNull(matchedBox)
            remaining.remove(track); pending.remove(box)
            if (track.box.classId != box.classId) {track.hits=0;track.firstMs=capturedMs}
            track.box=box;track.lastMs=capturedMs;track.hits++
            observed.add(track)
        }
        for (box in pending) {
            val track=Track(nextId++,box,capturedMs,capturedMs,1)
            tracks.add(track);observed.add(track)
        }
        // Missing frames break confirmation; never publish extrapolated/unobserved boxes.
        remaining.forEach {it.hits=0;it.firstMs=capturedMs}
        return observed.filter {it.hits >= requiredHits && capturedMs-it.firstMs >= minimumSpanMs}
            .map {ConfirmedSign(it.id,it.box,capturedMs)}
    }

    private fun overlap(a: VietnamSignBox,b: VietnamSignBox): Float {
        val intersection=max(0f,min(a.right,b.right)-max(a.left,b.left))*max(0f,min(a.bottom,b.bottom)-max(a.top,b.top))
        return intersection/((a.right-a.left)*(a.bottom-a.top)+(b.right-b.left)*(b.bottom-b.top)-intersection).coerceAtLeast(1e-9f)
    }
}

data class SignAnnouncement(val trackId: Long,val classId: Int,val name: String,val session: Int,val capturedMs: Long)

/** Bounded latest-event queue. Cooldown is marked on real engine onStart, not on detection. */
class SignAnnouncementQueue(private val cooldownMs: Long = 60_000, private val gapMs: Long = 2500) {
    private val pending = linkedMapOf<Long,SignAnnouncement>()
    private val spokenTracks = linkedSetOf<Long>()
    private val classSpokenAt = mutableMapOf<Int,Long>()
    private var lastStarted = Long.MIN_VALUE
    private var session = -1
    fun reset(newSession: Int) {pending.clear();spokenTracks.clear();session=newSession}
    fun clearPending() {pending.clear()}
    fun offer(signs: List<SignAnnouncement>,nowMs: Long) {
        val visible=signs.map {it.trackId}.toSet()
        pending.keys.retainAll(visible)
        pending.entries.removeAll {classSpokenAt[it.value.classId]?.let {at->nowMs-at<cooldownMs} == true}
        for (sign in signs.sortedByDescending {it.capturedMs}) {
            // Classes 54/55 are traffic-light states in the 82-class model, deferred in this phase.
            if (sign.session!=session || sign.trackId in spokenTracks || sign.classId in setOf(54,55) ||
                sign.classId !in 0..81 || sign.name.isBlank() || nowMs-sign.capturedMs !in 0..1500) continue
            if (classSpokenAt[sign.classId]?.let {nowMs-it<cooldownMs} == true) continue
            if (pending.size<3 || pending.containsKey(sign.trackId)) pending[sign.trackId]=sign
        }
    }
    fun next(nowMs: Long): SignAnnouncement? {
        pending.entries.removeAll {nowMs-it.value.capturedMs !in 0..1500 || it.value.session!=session}
        if (lastStarted!=Long.MIN_VALUE && nowMs-lastStarted<gapMs) return null
        return pending.values.firstOrNull {classSpokenAt[it.classId]?.let {t->nowMs-t<cooldownMs} != true}
            ?.also {pending.remove(it.trackId)}
    }
    fun started(sign: SignAnnouncement, nowMs: Long): Boolean {
        if (sign.session!=session || nowMs-sign.capturedMs !in 0..1500) return false
        spokenTracks.add(sign.trackId)
        while(spokenTracks.size>128) spokenTracks.remove(spokenTracks.first())
        classSpokenAt[sign.classId]=nowMs;lastStarted=nowMs
        return true
    }
}
