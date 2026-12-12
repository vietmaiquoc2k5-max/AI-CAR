package com.aidrive.assist.distance

import kotlin.math.*

enum class SourceKind { CAMERA, VIDEO, FIXTURE }
data class SourceKey(val kind: SourceKind, val identity: String, val session: Long)
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right-left
    val height get() = bottom-top
    val area get() = max(0f,width)*max(0f,height)
    fun intersection(other: Box): Float = max(0f,min(right,other.right)-max(left,other.left))*max(0f,min(bottom,other.bottom)-max(top,other.top))
}

/** Intrinsics refer to this exact decoded/upright image, never another camera/video. */
data class CameraCalibrationProfile(
    val id: String, val sourceKind: SourceKind, val sourceIdentity: String,
    val width: Int, val height: Int, val fx: Double?, val fy: Double?, val cx: Double?, val cy: Double?,
    val distortionCorrected: Boolean = false, val calibrationEvidence: String? = null,
    val mountingHeightM: Double? = null, val pitchRadians: Double? = null, val rollRadians: Double? = null,
) {
    fun matches(key: SourceKey, w: Int, h: Int): Boolean = sourceKind==key.kind && sourceIdentity==key.identity && width==w && height==h
    val usableIntrinsics: Boolean get() = width>0 && height>0 && listOf(fx,fy,cx,cy).all { it!=null && it.isFinite() } &&
        fx!!>0 && fy!!>0 && cx!! in 0.0..width.toDouble() && cy!! in 0.0..height.toDouble() &&
        distortionCorrected && !calibrationEvidence.isNullOrBlank()

    /** Ground-contact axial z; a flat road and measured pose/contact are required. No vehicle-size prior. */
    fun groundContactZ(u: Double,v: Double,contactVerified: Boolean): Double? {
        if(!usableIntrinsics || !contactVerified) return null
        val h=mountingHeightM ?: return null; val pitch=pitchRadians ?: return null; val roll=rollRadians ?: return null
        if(!h.isFinite() || h<=0 || !pitch.isFinite() || !roll.isFinite()) return null
        val denominator=-(u-cx!!)/fx!!*sin(roll)*cos(pitch)+(v-cy!!)/fy!!*cos(roll)*cos(pitch)+sin(pitch)
        return (h/denominator).takeIf { denominator>.02 && it.isFinite() && it in .1..150.0 }
    }
}

data class MetricApproval(val profileId: String, val modelSha256: String, val evidenceId: String)

/** Crop in upright/source pixel coordinates; no extrapolation into discarded margins. */
data class DepthGeometry(val sourceWidth: Int,val sourceHeight: Int,val crop: Box,val mapWidth: Int,val mapHeight: Int) {
    init {
        require(sourceWidth>0 && sourceHeight>0 && mapWidth>0 && mapHeight>0)
        require(listOf(crop.left,crop.top,crop.right,crop.bottom).all {it.isFinite()})
        require(crop.width>0 && crop.height>0 && crop.left>=0 && crop.top>=0 && crop.right<=sourceWidth && crop.bottom<=sourceHeight)
    }
    fun point(x: Float,y: Float): Pair<Float,Float> = Pair((x-crop.left)*mapWidth/crop.width,(y-crop.top)*mapHeight/crop.height)
    companion object {
        fun centerSquare(w: Int,h: Int,size: Int): DepthGeometry {
            val side=min(w,h); val left=(w-side)/2; val top=(h-side)/2
            return DepthGeometry(w,h,Box(left.toFloat(),top.toFloat(),(left+side).toFloat(),(top+side).toFloat()),size,size)
        }
        /** Apply camera rotation before both detector and depth. Pixel-center convention. */
        fun rotate(x: Float,y: Float,w: Int,h: Int,degrees: Int): Pair<Float,Float> = when(degrees) {
            0 -> Pair(x,y); 90 -> Pair(h-1f-y,x); 180 -> Pair(w-1f-x,h-1f-y); 270 -> Pair(y,w-1f-x)
            else -> error("Invalid rotation")
        }
        fun undoLetterbox(x: Float,y: Float,scale: Float,padX: Int,padY: Int): Pair<Float,Float> {
            require(scale.isFinite() && scale>0); return Pair((x-padX)/scale,(y-padY)/scale)
        }
    }
}

data class DepthFrame(val key: SourceKey,val sourceMs: Long,val capturedElapsedMs: Long,val geometry: DepthGeometry,val values: FloatArray,val modelSha256: String)
data class VehicleSample(val trackId: Int,val classId: Int,val box: Box,val confidence: Float,val missedFrames: Int=0)
data class DistanceResult(val trackId: Int,val axialMeters: Float?,val researchRawDepth: Float?,val quality: Float,val status: String)

/** Synchronous single-worker sampler/filter. Never emits alerts or metre values without source-bound evidence. */
class VehicleDistanceEstimator(private val ttlMs: Long=1500) {
    private data class History(val classId: Int,val stamp: Long,val raw: Float,val box: Box)
    private var active: SourceKey?=null
    private var lastSourceMs=Long.MIN_VALUE
    private var lastModel: String?=null
    private val history=mutableMapOf<Int,History>()
    fun reset(key: SourceKey?) { active=key; lastSourceMs=Long.MIN_VALUE; lastModel=null; history.clear() }

    fun estimate(frame: DepthFrame,vehicles: List<VehicleSample>,nowElapsedMs: Long,
                 profile: CameraCalibrationProfile?=null,approval: MetricApproval?=null): List<DistanceResult> {
        if(active==null) reset(frame.key)
        fun unavailable(reason: String)=vehicles.map { DistanceResult(it.trackId,null,null,0f,reason) }
        if(frame.key!=active) return unavailable("SOURCE_SESSION_MISMATCH")
        if(frame.sourceMs<=lastSourceMs) { history.clear(); return unavailable("OUT_OF_ORDER") }
        lastSourceMs=frame.sourceMs
        val age=nowElapsedMs-frame.capturedElapsedMs
        if(age !in 0..ttlMs) { history.clear(); return unavailable("STALE") }
        val g=frame.geometry
        if(frame.values.size!=g.mapWidth*g.mapHeight) { history.clear(); return unavailable("MODEL_FAILURE") }
        if(lastModel!=frame.modelSha256) history.clear()
        lastModel=frame.modelSha256
        history.keys.retainAll(vehicles.map {it.trackId}.toSet())
        val duplicateIds=vehicles.groupingBy {it.trackId}.eachCount().filterValues {it>1}.keys
        val metricAllowed=profile!=null && profile.matches(frame.key,g.sourceWidth,g.sourceHeight) && profile.usableIntrinsics &&
            approval!=null && approval.profileId==profile.id && approval.modelSha256==frame.modelSha256 && approval.evidenceId.isNotBlank()
        return vehicles.map { vehicle ->
            fun unknown(reason: String): DistanceResult { history.remove(vehicle.trackId); return DistanceResult(vehicle.trackId,null,null,0f,reason) }
            val box=vehicle.box
            if(vehicle.trackId in duplicateIds || vehicle.classId !in setOf(2,3,5,7) || !vehicle.confidence.isFinite() || vehicle.confidence<.35f ||
                !listOf(box.left,box.top,box.right,box.bottom).all {it.isFinite()} || min(box.width,box.height)<8f) return@map unknown("INVALID_OR_SMALL_BOX")
            val roi=Box(box.left+.25f*box.width,box.top+.20f*box.height,box.right-.25f*box.width,box.top+.65f*box.height)
            if(roi.left<0 || roi.top<0 || roi.right>g.sourceWidth || roi.bottom>g.sourceHeight || roi.intersection(g.crop)<roi.area*.999f) return@map unknown("OUTSIDE_DEPTH_CROP")
            if(vehicles.any {it.trackId!=vehicle.trackId && roi.intersection(it.box)>.20f*roi.area}) return@map unknown("OVERLAPPING_VEHICLES")
            val (l,t)=g.point(roi.left,roi.top); val (r,b)=g.point(roi.right,roi.bottom)
            if(min(r-l,b-t)<3) return@map unknown("SMALL_DEPTH_ROI")
            val values=ArrayList<Float>(441); var total=0
            val sx=max(1,ceil((r-l)/21).toInt()); val sy=max(1,ceil((b-t)/21).toInt())
            for(y in ceil(t).toInt() until floor(b).toInt() step sy) for(x in ceil(l).toInt() until floor(r).toInt() step sx) {
                total++
                val v=frame.values[y.coerceIn(0,g.mapHeight-1)*g.mapWidth+x.coerceIn(0,g.mapWidth-1)]
                if(v.isFinite() && v>.1f && v<=80f) values.add(v)
            }
            if(values.size<9 || values.size<total*.8f) return@map unknown("INSUFFICIENT_VALID_DEPTH")
            values.sort(); val median=values[values.size/2]
            val deviation=values.map {abs(it-median)}.sorted()[values.size/2]
            if(deviation/median>.25f) return@map unknown("INCONSISTENT_DEPTH")
            val old=history[vehicle.trackId]
            val continuous=old!=null && old.classId==vehicle.classId && vehicle.missedFrames==0 &&
                frame.sourceMs-old.stamp in 1..ttlMs && box.intersection(old.box)>0
            if(continuous && abs(median-old!!.raw)>max(3f,old.raw*.35f)) return@map unknown("TEMPORAL_OUTLIER")
            val filtered=if(continuous) .5f*median+.5f*old!!.raw else median
            history[vehicle.trackId]=History(vehicle.classId,frame.sourceMs,filtered,box)
            val quality=(values.size.toFloat()/total*(1-deviation/median)).coerceIn(0f,1f)
            DistanceResult(vehicle.trackId,filtered.takeIf {metricAllowed},filtered,quality,if(metricAllowed) "VALIDATED_AXIAL_SURFACE_Z" else "UNVALIDATED_SCALE")
        }
    }
}

/** No frame queue: caller drops offered frames while inference is busy, with explicit rate cap. */
class LatestFrameGate(private val periodMs: Long=1000) {
    private var busy=false
    private var lastAccepted=Long.MIN_VALUE
    @Synchronized fun tryAcquire(nowMs: Long): Boolean {
        if(busy || (lastAccepted!=Long.MIN_VALUE && nowMs-lastAccepted<periodMs)) return false
        busy=true; lastAccepted=nowMs; return true
    }
    @Synchronized fun release() { busy=false }
    @Synchronized fun reset() { check(!busy); lastAccepted=Long.MIN_VALUE }
}
