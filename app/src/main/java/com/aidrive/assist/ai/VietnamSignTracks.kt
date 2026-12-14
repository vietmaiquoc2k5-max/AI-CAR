package com.aidrive.assist.ai

import kotlin.math.max
import kotlin.math.min

data class ConfirmedSign(val trackId: Long, val box: VietnamSignBox, val capturedMs: Long,
                         val firstSeenMs: Long = capturedMs, val confirmedMs: Long = capturedMs)

data class SignTrackingMetrics(
    val raw: Int = 0, val confidenceRejected: Int = 0, val invalidRejected: Int = 0,
    val duplicateRejected: Int = 0, val newTracks: Int = 0, val matched: Int = 0,
    val waitingConfirmation: Int = 0, val confirmed: Int = 0, val expired: Int = 0,
    val frameRejected: Boolean = false,
    val consensusRejected: Int = 0,
)

/** Separate sign identity domain; never associates signs with vehicle tracks or lanes. */
class VietnamSignTracks(
    private val minimumConfidence: Float = 0.55f,
    private val requiredHits: Int = 2,
    private val minimumSpanMs: Long = 200,
    private val minimumMeanConfidence: Float = 0.70f,
    private val minimumPeakConfidence: Float = 0f,
) {
    var metrics = SignTrackingMetrics(); private set
    private data class Track(
        val id: Long, var box: VietnamSignBox, var firstMs: Long,
        var lastMs: Long, var hits: Int, var confirmedMs: Long? = null,
        var velocityX: Float = 0f, var velocityY: Float = 0f,
        val scores: ArrayDeque<Float> = ArrayDeque(),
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
        metrics = SignTrackingMetrics(raw = boxes.size)
        if (session < generation) { metrics = metrics.copy(frameRejected = true); return emptyList() }
        if (session != generation) reset(session)
        if (nowMs - capturedMs !in 0..VietnamSignFreshness.MAX_AGE_MS || sourceTimestamp <= lastSource) {
            metrics = metrics.copy(frameRejected = true); return emptyList()
        }
        lastSource = sourceTimestamp
        // Retain identity through a short occlusion, but require fresh evidence again after 1.5s.
        val expired = tracks.count { capturedMs - it.lastMs !in 0..3000L }
        tracks.removeAll { capturedMs - it.lastMs !in 0..3000L }
        val candidates = boxes.filter {
            it.classId in 0 until 82 && it.confidence.isFinite() && it.confidence in minimumConfidence..1f &&
                listOf(it.left,it.top,it.right,it.bottom).all(Float::isFinite) && it.right > it.left && it.bottom > it.top
        }.sortedByDescending { it.confidence }
        val confidenceRejected = boxes.count { it.confidence.isFinite() && it.confidence < minimumConfidence }
        val validCount = candidates.size
        val unique = candidates.fold(mutableListOf<VietnamSignBox>()) { kept, box ->
            if (kept.none { overlap(it,box) >= if (it.classId == box.classId) 0.55f else 0.85f }) kept.add(box)
            kept
        }.take(64)
        val remaining = tracks.toMutableList()
        val observed = mutableListOf<Track>()
        // Global greedy association: a detection and a track can each be used only once.
        val pending = unique.toMutableList()
        var matched = 0
        while (pending.isNotEmpty()) {
            var best = 0f
            var matchedTrack: Track? = null
            var matchedBox: VietnamSignBox? = null
            for (track in remaining) for (box in pending) {
                val gap=capturedMs-track.lastMs
                val predicted=if(track.hits>=2 && gap in 1..800) track.box.copy(
                    left=track.box.left+track.velocityX*gap, right=track.box.right+track.velocityX*gap,
                    top=track.box.top+track.velocityY*gap, bottom=track.box.bottom+track.velocityY*gap,
                ) else track.box
                val score = if(gap>1500 && overlap(track.box,box)<=0.15f) 0f else association(predicted, box)
                if (score > best) { best=score; matchedTrack=track; matchedBox=box }
            }
            if (matchedTrack == null) break
            val track = matchedTrack
            val box = checkNotNull(matchedBox)
            remaining.remove(track); pending.remove(box)
            val gap=capturedMs-track.lastMs
            // At target 3Hz, 750ms tolerates one missing sample. Isolated strong
            // detections a second apart must not accumulate into a new confirmation.
            if (gap>1500 || track.confirmedMs==null && gap>750) {
                track.hits=0;track.firstMs=capturedMs;track.confirmedMs=null;track.velocityX=0f;track.velocityY=0f
                track.scores.clear()
            }
            else if(gap>0) {
                track.velocityX=(box.left+box.right-track.box.left-track.box.right)/(2*gap)
                track.velocityY=(box.top+box.bottom-track.box.top-track.box.bottom)/(2*gap)
            }
            track.box=box;track.lastMs=capturedMs;track.hits++
            track.scores.addLast(box.confidence)
            while(track.scores.size>requiredHits) track.scores.removeFirst()
            observed.add(track)
            matched++
        }
        for (box in pending) {
            val track=Track(nextId++,box,capturedMs,capturedMs,1)
            track.scores.addLast(box.confidence)
            tracks.add(track);observed.add(track)
        }
        // A missed observation keeps identity/evidence until TTL. Only observed boxes are published.
        remaining.filter { track -> unique.any {it.classId!=track.box.classId && overlap(it,track.box)>0.15f} }
            .forEach {it.hits=0;it.firstMs=capturedMs;it.confirmedMs=null;it.scores.clear()}
        val eligible = observed.filter {it.hits >= requiredHits && capturedMs-it.firstMs >= minimumSpanMs}
        val confirmed = eligible.filter {
            it.scores.average() >= minimumMeanConfidence && (it.scores.maxOrNull() ?: 0f) >= minimumPeakConfidence
        }
            .map {
                if(it.confirmedMs==null) it.confirmedMs=nowMs
                ConfirmedSign(it.id,it.box,capturedMs,it.firstMs,checkNotNull(it.confirmedMs))
            }
        metrics = SignTrackingMetrics(boxes.size, confidenceRejected,
            (boxes.size - validCount - confidenceRejected).coerceAtLeast(0), validCount - unique.size,
            pending.size, matched, observed.size-confirmed.size, confirmed.size, expired,
            consensusRejected=eligible.size-confirmed.size)
        return confirmed
    }

    private fun association(a: VietnamSignBox, b: VietnamSignBox): Float {
        if (a.classId != b.classId) return 0f
        val iou = overlap(a,b)
        if (iou > 0.15f) return 1f+iou
        // Camera motion can move a small sign by its own width between samples.
        // Bound both displacement and scale; never associate across classes or extrapolate output.
        val aw=a.right-a.left; val ah=a.bottom-a.top
        val bw=b.right-b.left; val bh=b.bottom-b.top
        if (bw/aw !in 0.4f..2.5f || bh/ah !in 0.4f..2.5f) return 0f
        val dx=kotlin.math.abs((a.left+a.right-b.left-b.right)/2)/max(aw,bw)
        val dy=kotlin.math.abs((a.top+a.bottom-b.top-b.bottom)/2)/max(ah,bh)
        return if (dx*dx+dy*dy <= 6.25f) 0.5f/(1f+dx+dy) else 0f
    }

    private fun overlap(a: VietnamSignBox,b: VietnamSignBox): Float {
        val intersection=max(0f,min(a.right,b.right)-max(a.left,b.left))*max(0f,min(a.bottom,b.bottom)-max(a.top,b.top))
        return intersection/((a.right-a.left)*(a.bottom-a.top)+(b.right-b.left)*(b.bottom-b.top)-intersection).coerceAtLeast(1e-9f)
    }
}

data class SignAnnouncement(val trackId: Long,val classId: Int,val name: String,val session: Int,val capturedMs: Long,
                            val confirmedMs: Long = capturedMs, val firstSeenMs: Long = capturedMs)

/** Bounded latest-event queue. Cooldown is marked on real engine onStart, not on detection. */
class SignAnnouncementQueue(private val gapMs: Long = 750) {
    private val pending = linkedMapOf<Long,SignAnnouncement>()
    private val spokenTracks = linkedSetOf<Long>()
    private var lastFinished = Long.MIN_VALUE
    var cooldownRejected = 0; private set
    var staleRejected = 0; private set
    private var session = -1
    fun reset(newSession: Int) {pending.clear();spokenTracks.clear();session=newSession;lastFinished=Long.MIN_VALUE}
    fun finished(nowMs: Long) {lastFinished=nowMs}
    fun clearPending() {pending.clear()}
    fun offer(signs: List<SignAnnouncement>,nowMs: Long) {
        cooldownRejected=0;staleRejected=0
        pending.entries.removeAll {it.key in spokenTracks || nowMs-it.value.capturedMs !in 0..1500}
        for (sign in signs.sortedByDescending {it.capturedMs}) {
            // Classes 54/55 are traffic-light states in the 82-class model, deferred in this phase.
            if (sign.trackId in spokenTracks) {cooldownRejected++;continue}
            if (nowMs-sign.capturedMs !in 0..1500) {staleRejected++;continue}
            if (sign.session!=session || sign.classId in setOf(54,55) ||
                sign.classId !in 0..81 || sign.name.isBlank()) continue
            if (pending.size<3 || pending.containsKey(sign.trackId)) {
                val previous=pending[sign.trackId]
                pending[sign.trackId]=sign.copy(confirmedMs=previous?.confirmedMs ?: sign.confirmedMs)
            }
        }
    }
    fun next(nowMs: Long): SignAnnouncement? {
        pending.entries.removeAll {it.key in spokenTracks || nowMs-it.value.capturedMs !in 0..1500 || it.value.session!=session}
        if (lastFinished!=Long.MIN_VALUE && nowMs-lastFinished<gapMs) return null
        return pending.values.firstOrNull()
            ?.also {pending.remove(it.trackId)}
    }
    fun started(sign: SignAnnouncement, nowMs: Long): Boolean {
        if (sign.session!=session || sign.trackId in spokenTracks || nowMs-sign.capturedMs !in 0..1500) return false
        spokenTracks.add(sign.trackId)
        // Frames may re-offer this identity between REQUEST and the real onStart callback.
        pending.remove(sign.trackId)
        return true
    }
}
