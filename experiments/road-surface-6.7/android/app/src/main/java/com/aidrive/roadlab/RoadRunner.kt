package com.aidrive.roadlab

import android.content.Context
import android.graphics.*
import ai.onnxruntime.*
import com.aidrive.assist.road.*
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.*

data class RoadResult(val mask: ByteArray,val width: Int,val height: Int,val inferenceMs: Double,val pipelineMs: Double,val outputShape: List<Long>)

/** One selected ONNX model on one owner worker. No lane/detection outputs or steering decisions. */
class RoadRunner(context: Context,val mode: String): Closeable {
    private val env=OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inputWidth=if(mode=="segformer-b0") 512 else 640
    private val inputHeight=if(mode=="segformer-b0") 512 else 384
    private val input=FloatArray(3*inputWidth*inputHeight)
    private val pixels=IntArray(inputWidth*inputHeight)
    private val target=Bitmap.createBitmap(inputWidth,inputHeight,Bitmap.Config.ARGB_8888)
    private val canvas=Canvas(target)
    private val paint=Paint(Paint.FILTER_BITMAP_FLAG)
    init {
        require(mode in listOf("segformer-b0","yolopv2-legacy","yolopv2-letterbox"))
        val asset=if(mode=="segformer-b0") "segformer.onnx" else "yolopv2.onnx"
        val file=File(context.filesDir,asset)
        context.assets.open(asset).use {src->file.outputStream().use {src.copyTo(it)}}
        val opts=OrtSession.SessionOptions().apply {setIntraOpNumThreads(2)}
        session=try {env.createSession(file.path,opts)} finally {opts.close()}
    }
    fun infer(source: Bitmap): RoadResult {
        val start=System.nanoTime()
        var crop=MaskCrop(0,0,inputWidth,inputHeight)
        canvas.drawColor(Color.rgb(114,114,114))
        when(mode) {
            "segformer-b0" -> canvas.drawBitmap(source,null,Rect(0,0,512,512),paint)
            "yolopv2-legacy" -> {
                // Reproduce the legacy two-stage resize explicitly; evaluation distinguishes its distortion.
                val stretched=Bitmap.createScaledBitmap(source,1280,720,true)
                try {canvas.drawBitmap(stretched,null,Rect(0,12,640,372),paint)} finally {if(stretched!==source) stretched.recycle()}
                crop=MaskCrop(0,12,640,360)
            }
            else -> {
                val scale=min(640f/source.width,384f/source.height)
                val w=max(1,(source.width*scale).roundToInt());val h=max(1,(source.height*scale).roundToInt())
                val dx=(640-w)/2;val dy=(384-h)/2
                canvas.drawBitmap(source,null,Rect(dx,dy,dx+w,dy+h),paint);crop=MaskCrop(dx,dy,w,h)
            }
        }
        target.getPixels(pixels,0,inputWidth,0,0,inputWidth,inputHeight)
        for(i in pixels.indices) {
            val red=Color.red(pixels[i])/255f;val green=Color.green(pixels[i])/255f;val blue=Color.blue(pixels[i])/255f
            input[i]=if(mode=="segformer-b0") (red-.485f)/.229f else red
            input[pixels.size+i]=if(mode=="segformer-b0") (green-.456f)/.224f else green
            input[2*pixels.size+i]=if(mode=="segformer-b0") (blue-.406f)/.225f else blue
        }
        OnnxTensor.createTensor(env,FloatBuffer.wrap(input),longArrayOf(1,3,inputHeight.toLong(),inputWidth.toLong())).use { tensor ->
            val ready=System.nanoTime()
            session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                val inferred=System.nanoTime();val out=result[0] as OnnxTensor;val shape=out.info.shape.toList()
                val values=out.floatBuffer.let {buffer->FloatArray(buffer.remaining()).also {buffer.get(it)}}
                val classes=if(mode=="segformer-b0") 19 else 2
                val w=if(mode=="segformer-b0") 128 else 640;val h=if(mode=="segformer-b0") 128 else 384
                check(shape==listOf(1L,classes.toLong(),h.toLong(),w.toLong()))
                val g=MaskGeometry(w,h,if(mode=="segformer-b0") MaskCrop(0,0,128,128) else crop,source.width,source.height)
                val mask=RoadMaskDecoder.decode(values,classes,if(mode=="segformer-b0") 0 else 1,g) ?: error("Invalid model output: no mask")
                return RoadResult(mask,source.width,source.height,(inferred-ready)/1e6,(System.nanoTime()-start)/1e6,shape)
            }
        }
    }
    override fun close() {session.close();target.recycle()}
}
