package com.aidrive.roadlab

import android.content.Context
import android.graphics.*
import ai.onnxruntime.*
import com.aidrive.assist.road.*
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import ai.onnxruntime.providers.NNAPIFlags
import java.util.EnumSet
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

data class RoadResult(val mask: ByteArray,val width: Int,val height: Int,val inferenceMs: Double,val pipelineMs: Double,val outputShape: List<Long>)

/** One selected ONNX model on one owner worker. No lane/detection outputs or steering decisions. */
class RoadRunner(context: Context,val mode: String, private val hardware: Boolean = false): Closeable {
    private val env=OrtEnvironment.getEnvironment()
    private var session: OrtSession
    private val profilePrefix=File(context.filesDir,"ort-road-profile").path
    var backend="CPU"; private set
    var fallbackReason: String?=null; private set
    var providerProfile=JSONObject(); private set
    private val inputWidth=if(mode=="segformer-b0") 512 else 640
    private val inputHeight=if(mode=="segformer-b0") 512 else 384
    private val input=ByteBuffer.allocateDirect(4*3*inputWidth*inputHeight).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val tensor=OnnxTensor.createTensor(env,input,longArrayOf(1,3,inputHeight.toLong(),inputWidth.toLong()))
    private var logits=FloatArray(0)
    private var maskBuffer=ByteArray(0)
    private var profiled=false
    private val pixels=IntArray(inputWidth*inputHeight)
    private val target=Bitmap.createBitmap(inputWidth,inputHeight,Bitmap.Config.ARGB_8888)
    private val canvas=Canvas(target)
    private val paint=Paint(Paint.FILTER_BITMAP_FLAG)
    private val modelFile: File
    init {
        require(mode in listOf("segformer-b0","yolopv2-legacy","yolopv2-letterbox"))
        val asset=if(mode=="segformer-b0") "segformer.onnx" else "yolopv2.onnx"
        val file=File(context.filesDir,asset)
        context.assets.open(asset).use {src->file.outputStream().use {src.copyTo(it)}}
        fun create(useHardware: Boolean): OrtSession {
            val opts=OrtSession.SessionOptions()
            return try {
                opts.setIntraOpNumThreads(2)
                opts.enableProfiling(profilePrefix)
                if(useHardware) opts.addNnapi(EnumSet.of(NNAPIFlags.CPU_DISABLED))
                env.createSession(file.path,opts)
            } finally {opts.close()}
        }
        session=if(hardware) try {
            create(true).also {backend="NNAPI_HARDWARE_REQUESTED"}
        } catch(e: Exception) {
            fallbackReason=e.toString(); create(false)
        } else create(false)
        modelFile=file
    }
    private fun run(): OrtSession.Result {
        return try {session.run(mapOf(session.inputNames.first() to tensor))} catch(e: OrtException) {
            if(!backend.startsWith("NNAPI")) throw e
            fallbackReason=e.toString()
            session.close()
            val opts=OrtSession.SessionOptions().apply {setIntraOpNumThreads(2);enableProfiling(profilePrefix+"-fallback")}
            session=try {env.createSession(modelFile.path,opts)} finally {opts.close()}
            backend="CPU_RUNTIME_FALLBACK"
            session.run(mapOf(session.inputNames.first() to tensor))
        }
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
            input.put(i,if(mode=="segformer-b0") (red-.485f)/.229f else red)
            input.put(pixels.size+i,if(mode=="segformer-b0") (green-.456f)/.224f else green)
            input.put(2*pixels.size+i,if(mode=="segformer-b0") (blue-.406f)/.225f else blue)
        }
        run {
            val ready=System.nanoTime()
            run().use { result ->
                val inferred=System.nanoTime();if(!profiled) captureProfile();val out=result[0] as OnnxTensor;val shape=out.info.shape.toList()
                val values=out.floatBuffer.let {buffer->
                    if(logits.size!=buffer.remaining()) logits=FloatArray(buffer.remaining())
                    buffer.get(logits);logits
                }
                val classes=if(mode=="segformer-b0") 19 else 2
                val w=if(mode=="segformer-b0") 128 else 640;val h=if(mode=="segformer-b0") 128 else 384
                check(shape==listOf(1L,classes.toLong(),h.toLong(),w.toLong()))
                val g=MaskGeometry(w,h,if(mode=="segformer-b0") MaskCrop(0,0,128,128) else crop,source.width,source.height)
                if(maskBuffer.size!=source.width*source.height) maskBuffer=ByteArray(source.width*source.height)
                val mask=RoadMaskDecoder.decode(values,classes,if(mode=="segformer-b0") 0 else 1,g,maskBuffer) ?: error("Invalid model output: no mask")
                return RoadResult(mask,source.width,source.height,(inferred-ready)/1e6,(System.nanoTime()-start)/1e6,shape)
            }
        }
    }
    private fun captureProfile() {
            val profile=File(session.endProfiling())
            val entries=JSONArray(profile.readText())
            for(i in 0 until entries.length()) {
                val provider=entries.getJSONObject(i).optJSONObject("args")?.optString("provider", "") ?: ""
                if(provider.isNotEmpty()) providerProfile.put(provider,providerProfile.optInt(provider)+1)
            }
            profiled=true
    }
    override fun close() {
        try {if(!profiled) captureProfile()} finally {session.close();tensor.close();target.recycle()}
    }
}
