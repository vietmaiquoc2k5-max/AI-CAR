package com.aidrive.assist.ai

import ai.onnxruntime.*
import android.content.Context
import android.graphics.*
import androidx.camera.core.ImageProxy
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Internal 640 reference: XNNPACK with CPU fallback nodes, no reduced-resolution model. */
class OnnxVietnamSignDetector(context: Context) : VietnamSignModel {
    override val labels=VietnamTrafficSignDetector.verifiedLabels(context)
    override val backend="ONNX_XNNPACK_CPU_FALLBACK"
    private val owner=Thread.currentThread().id
    private val env=OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val input=ByteBuffer.allocateDirect(3*640*640*4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val output=ByteBuffer.allocateDirect(86*8400*4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val inputTensor=OnnxTensor.createTensor(env,input,longArrayOf(1,3,640,640))
    private val outputTensor=OnnxTensor.createTensor(env,output,longArrayOf(1,86,8400))
    private val raw=FloatArray(86*8400)
    private val pixels=IntArray(640*640)
    private val bitmap=Bitmap.createBitmap(640,640,Bitmap.Config.ARGB_8888)
    private val canvas=Canvas(bitmap)
    private val paint=Paint(Paint.FILTER_BITMAP_FLAG)
    private var closed=false
    init {
        check(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
        val model=File(context.filesDir,"vietnam_sign_reference.onnx")
        synchronized(OnnxVietnamSignDetector::class.java) {
            // Camera/video sessions can coexist. Never truncate a live session's model file.
            val expected="9c171487bc80e00ba6a8dadaaec0914b0760b92511bc58f13328ef7f7f7a8063"
            if(!model.isFile || modelHash(model)!=expected) {
                val temporary=File(context.filesDir,"${model.name}.pending")
                context.assets.open(model.name).use {source->temporary.outputStream().use {source.copyTo(it)}}
                check(modelHash(temporary)==expected)
                check(temporary.renameTo(model))
            }
        }
        val options=OrtSession.SessionOptions()
        session=try {
            options.setIntraOpNumThreads(1)
            options.addConfigEntry("session.intra_op.allow_spinning","0")
            options.addConfigEntry("session.inter_op.allow_spinning","0")
            options.addXnnpack(mapOf("intra_op_num_threads" to "2"))
            env.createSession(model.path,options)
        } finally {options.close()}
        check((session.inputInfo["images"]!!.info as TensorInfo).shape.contentEquals(longArrayOf(1,3,640,640)))
        check((session.outputInfo["output0"]!!.info as TensorInfo).shape.contentEquals(longArrayOf(1,86,8400)))
        android.util.Log.i("VietnamSigns","MODEL_LOADED backend=$backend classes=${labels.size}")
    }
    private fun modelHash(file: File): String {
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val bytes=ByteArray(65536)
            while(true) {val count=stream.read(bytes);if(count<0)break;digest.update(bytes,0,count)}
        }
        return digest.digest().joinToString("") {"%02x".format(it)}
    }
    override fun detect(source: Bitmap, confidence: Float, nms: Float): VietnamSignFrame {
        check(!closed && owner==Thread.currentThread().id)
        val start=System.nanoTime();val t=SignLetterbox(source.width,source.height)
        canvas.drawColor(Color.rgb(114,114,114))
        canvas.drawBitmap(source,null,Rect(t.padX,t.padY,t.padX+t.resizedWidth,t.padY+t.resizedHeight),paint)
        bitmap.getPixels(pixels,0,640,0,0,640,640)
        for(i in pixels.indices) {
            input.put(i,Color.red(pixels[i])/255f)
            input.put(pixels.size+i,Color.green(pixels[i])/255f)
            input.put(2*pixels.size+i,Color.blue(pixels[i])/255f)
        }
        val ready=System.nanoTime()
        session.run(mapOf("images" to inputTensor),mapOf("output0" to outputTensor)).use { }
        val inferred=System.nanoTime()
        output.rewind();output.get(raw);output.rewind()
        // Decoder rejects nonfinite scores/coordinates while walking the tensor once.
        val detections=VietnamSignGeometry.decode(raw,t,confidence,nms)
        return VietnamSignFrame(detections,(ready-start)/1e6,(inferred-ready)/1e6,(System.nanoTime()-inferred)/1e6)
    }
    override fun detect(image: ImageProxy, confidence: Float, nms: Float): VietnamSignFrame {
        val start=System.nanoTime()
        val raw=image.toBitmap();val rotation=image.imageInfo.rotationDegrees
        val upright=if(rotation==0)raw else Bitmap.createBitmap(raw,0,0,raw.width,raw.height,Matrix().apply {postRotate(rotation.toFloat())},true)
        try {
            val conversionMs=(System.nanoTime()-start)/1e6
            val result=detect(upright,confidence,nms)
            return result.copy(preprocessingMs=result.preprocessingMs+conversionMs,
                detections=result.detections.map {box->
                    val a=VietnamSignGeometry.rawPoint(box.left,box.top,image.width,image.height,rotation)
                    val b=VietnamSignGeometry.rawPoint(box.right,box.bottom,image.width,image.height,rotation)
                    box.copy(left=minOf(a.first,b.first),top=minOf(a.second,b.second),right=maxOf(a.first,b.first),bottom=maxOf(a.second,b.second))
                })
        } finally {if(upright!==raw)upright.recycle();raw.recycle()}
    }
    override fun close() {
        check(owner==Thread.currentThread().id)
        if(closed)return
        closed=true;session.close();inputTensor.close();outputTensor.close();bitmap.recycle()
    }
}
