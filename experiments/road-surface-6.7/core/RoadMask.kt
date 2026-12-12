package com.aidrive.assist.road

import kotlin.math.*

data class MaskCrop(val x: Int,val y: Int,val width: Int,val height: Int)
data class MaskGeometry(val inputWidth: Int,val inputHeight: Int,val crop: MaskCrop,val outputWidth: Int,val outputHeight: Int) {
    init {
        require(inputWidth>0 && inputHeight>0 && outputWidth>0 && outputHeight>0)
        require(crop.x>=0 && crop.y>=0 && crop.width>0 && crop.height>0 && crop.x+crop.width<=inputWidth && crop.y+crop.height<=inputHeight)
    }
}

/** Bilinear resize logits before argmax, matching semantic segmentation semantics. No lane inference. */
object RoadMaskDecoder {
    fun decode(logits: FloatArray,classes: Int,roadClass: Int,g: MaskGeometry,reuse: ByteArray?=null): ByteArray? {
        if(classes<2 || roadClass !in 0 until classes || logits.size!=classes*g.inputWidth*g.inputHeight || logits.any {!it.isFinite()}) return null
        val mask=reuse?.also {require(it.size==g.outputWidth*g.outputHeight)} ?: ByteArray(g.outputWidth*g.outputHeight)
        val plane=g.inputWidth*g.inputHeight
        for(y in 0 until g.outputHeight) {
            val sy=(y+.5f)*g.crop.height/g.outputHeight-.5f
            val iy=floor(sy).toInt();val fy=sy-iy
            val y0=iy.coerceIn(0,g.crop.height-1)+g.crop.y;val y1=(iy+1).coerceIn(0,g.crop.height-1)+g.crop.y
            for(x in 0 until g.outputWidth) {
                val sx=(x+.5f)*g.crop.width/g.outputWidth-.5f
                val ix=floor(sx).toInt();val fx=sx-ix
                val x0=ix.coerceIn(0,g.crop.width-1)+g.crop.x;val x1=(ix+1).coerceIn(0,g.crop.width-1)+g.crop.x
                var best=Float.NEGATIVE_INFINITY;var label=0
                for(c in 0 until classes) {
                    val base=c*plane
                    val a=logits[base+y0*g.inputWidth+x0];val b=logits[base+y0*g.inputWidth+x1]
                    val d=logits[base+y1*g.inputWidth+x0];val e=logits[base+y1*g.inputWidth+x1]
                    val top=a+(b-a)*fx;val bottom=d+(e-d)*fx;val v=top+(bottom-top)*fy
                    if(!v.isFinite())return null
                    if(v>best) {best=v;label=c}
                }
                mask[y*g.outputWidth+x]=if(label==roadClass) 1 else 0
            }
        }
        return mask
    }
}

data class MaskStamp(val source: String,val session: Long,val sourceMs: Long,val acquiredElapsedMs: Long)
class MaskPublicationGate(private val ttlMs: Long=1500) {
    private var source: String?=null
    private var session=0L
    private var lastSourceMs=Long.MIN_VALUE
    @Synchronized fun reset(newSource: String,newSession: Long) { source=newSource;session=newSession;lastSourceMs=Long.MIN_VALUE }
    @Synchronized fun accept(stamp: MaskStamp,nowMs: Long): Boolean {
        if(stamp.source!=source || stamp.session!=session || nowMs-stamp.acquiredElapsedMs !in 0..ttlMs || stamp.sourceMs<=lastSourceMs) return false
        lastSourceMs=stamp.sourceMs;return true
    }
}
class RoadFrameGate(private val periodMs: Long=1000) {
    private var busy=false;private var last=Long.MIN_VALUE
    @Synchronized fun ready(nowMs: Long): Boolean = !busy && (last==Long.MIN_VALUE || nowMs-last>=periodMs)
    @Synchronized fun acquire(nowMs: Long): Boolean {
        if(!ready(nowMs)) return false
        busy=true;last=nowMs;return true
    }
    @Synchronized fun release() {busy=false}
}
