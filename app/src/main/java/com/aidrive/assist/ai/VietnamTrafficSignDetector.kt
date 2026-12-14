package com.aidrive.assist.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import com.google.ai.edge.litert.TensorType
import org.json.JSONArray
import java.io.Closeable
import java.io.File
import java.security.MessageDigest

data class VietnamSignLabel(val id: Int, val name: String, val vietnamese: String)
data class VietnamSignFrame(
    val detections: List<VietnamSignBox>, val preprocessingMs: Double,
    val inferenceMs: Double, val postprocessingMs: Double,
)

/** Thread-confined, synchronous, offline 82-class detector. Never sends driving alerts. */
class VietnamTrafficSignDetector private constructor(
    override val labels: List<VietnamSignLabel>, override val backend: String,
    private val environment: Environment, private val model: CompiledModel,
    private val inputs: List<TensorBuffer>, private val outputs: List<TensorBuffer>,
) : VietnamSignModel {
    private val owner = Thread.currentThread().id
    private var closed = false
    private val directCameraSnapshot = SignYuvSnapshotCache()
    private val input = FloatArray(640*640*3)
    private val pixels = IntArray(640*640)
    private val bitmap = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun checkOwner() { check(!closed && Thread.currentThread().id == owner) }

    override fun detect(source: Bitmap, confidence: Float, nms: Float): VietnamSignFrame {
        checkOwner()
        val start = System.nanoTime()
        val t = SignLetterbox(source.width, source.height)
        canvas.drawColor(Color.rgb(114,114,114))
        canvas.drawBitmap(source, null, Rect(t.padX,t.padY,t.padX+t.resizedWidth,t.padY+t.resizedHeight), paint)
        bitmap.getPixels(pixels,0,640,0,0,640,640)
        for (i in pixels.indices) {
            input[3*i] = Color.red(pixels[i])/255f
            input[3*i+1] = Color.green(pixels[i])/255f
            input[3*i+2] = Color.blue(pixels[i])/255f
        }
        return infer(t, start, confidence, nms)
    }

    /** Synchronous compatibility path; no ImageProxy storage is retained. */
    override fun detect(image: ImageProxy, confidence: Float, nms: Float): VietnamSignFrame {
        checkOwner()
        return detect(directCameraSnapshot.copy(image),confidence,nms)
    }

    /** Normalizes owned YUV bytes on the sign worker, preserving the original nearest sampling. */
    fun detect(image: SignYuvSnapshot, confidence: Float=0.25f, nms: Float=0.45f): VietnamSignFrame {
        checkOwner()
        val start = System.nanoTime()
        val rotation = image.rotation
        require(rotation in listOf(0,90,180,270))
        val swapped = rotation == 90 || rotation == 270
        val t = SignLetterbox(if(swapped) image.height else image.width, if(swapped) image.width else image.height)
        input.fill(114f/255f)
        val yp=image.y; val up=image.u; val vp=image.v
        val yb=yp.bytes; val ub=up.bytes; val vb=vp.bytes
        for (dy in 0 until t.resizedHeight) for (dx in 0 until t.resizedWidth) {
            val ux = (dx/t.scale).toInt().coerceAtMost(t.width-1)
            val uy = (dy/t.scale).toInt().coerceAtMost(t.height-1)
            val x: Int; val y: Int
            when(rotation) {
                90 -> {x=uy; y=image.height-1-ux}
                180 -> {x=image.width-1-ux; y=image.height-1-uy}
                270 -> {x=image.width-1-uy; y=ux}
                else -> {x=ux; y=uy}
            }
            val luminance = ((yb[y*yp.rowStride+x*yp.pixelStride].toInt() and 255)-16).coerceAtLeast(0)
            val u=(ub[(y/2)*up.rowStride+(x/2)*up.pixelStride].toInt() and 255)-128
            val v=(vb[(y/2)*vp.rowStride+(x/2)*vp.pixelStride].toInt() and 255)-128
            val i=3*((dy+t.padY)*640+dx+t.padX)
            input[i]=((1192*luminance+1634*v) shr 10).coerceIn(0,255)/255f
            input[i+1]=((1192*luminance-833*v-400*u) shr 10).coerceIn(0,255)/255f
            input[i+2]=((1192*luminance+2066*u) shr 10).coerceIn(0,255)/255f
        }
        val result = infer(t,start,confidence,nms)
        return result.copy(detections = result.detections.map { box ->
            val corners = listOf(
                VietnamSignGeometry.rawPoint(box.left,box.top,image.width,image.height,rotation),
                VietnamSignGeometry.rawPoint(box.right,box.bottom,image.width,image.height,rotation),
            )
            box.copy(left=corners.minOf {it.first},top=corners.minOf {it.second},
                right=corners.maxOf {it.first},bottom=corners.maxOf {it.second})
        })
    }

    private fun infer(t: SignLetterbox, start: Long, confidence: Float, nms: Float): VietnamSignFrame {
        inputs.single().writeFloat(input)
        val ready=System.nanoTime()
        model.run(inputs,outputs)
        val inferred=System.nanoTime()
        val raw=outputs.single().readFloat()
        // Decode validates scores and candidate geometry; avoid a duplicate 722,400-value scan.
        check(raw.size == 86*8400)
        val found=VietnamSignGeometry.decode(raw,t,confidence,nms)
        return VietnamSignFrame(found,(ready-start)/1e6,(inferred-ready)/1e6,(System.nanoTime()-inferred)/1e6)
    }

    override fun close() {
        if(closed) return
        checkOwner(); closed=true
        outputs.forEach {it.close()}; inputs.forEach {it.close()}
        model.close(); environment.close(); bitmap.recycle()
    }

    companion object {
        const val MODEL_ASSET="vietnam_signs_fp32.tflite"
        const val MODEL_SHA256="27f008b93b5a4048cc4a6b541423753ad0039048e3407c57783c1998c4fb6734"
        const val LABEL_SHA256="f3c073d88d6c8845a8c797cedb1197f129cf1bb114e8d710f6f9d39d74a219ae"
        private fun sha(bytes: ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {"%02x".format(it)}
        private fun sha(file: File): String = file.inputStream().use { stream ->
            val digest=MessageDigest.getInstance("SHA-256"); val chunk=ByteArray(65536)
            while(true) {val n=stream.read(chunk); if(n<0) break; digest.update(chunk,0,n)}
            digest.digest().joinToString("") {"%02x".format(it)}
        }
        fun verifiedLabels(context: Context): List<VietnamSignLabel> {
            val bytes=context.assets.open("vietnam_sign_classes.json").use {it.readBytes()}
            require(sha(bytes)==LABEL_SHA256) {"Sign metadata hash mismatch"}
            val rows=JSONArray(bytes.toString(Charsets.UTF_8))
            require(rows.length()==82)
            return (0 until 82).map { i ->
                val r=rows.getJSONObject(i)
                require(r.getInt("id")==i && r.getString("name").isNotBlank() && r.getString("vi").isNotBlank())
                VietnamSignLabel(i,r.getString("name"),r.getString("vi"))
            }.also { require(it.map {r->r.name}.toSet().size==82) }
        }
        fun create(context: Context, variant: String="fp32", backend: String="auto", cpuThreads: Int=4): VietnamTrafficSignDetector {
            require(variant in listOf("fp32","fp16") && backend in listOf("auto","cpu","gpu"))
            require(cpuThreads in listOf(1,2,4))
            val asset=if(variant=="fp16") "vietnam_signs_fp16.tflite" else MODEL_ASSET
            val expectedSha=if(variant=="fp16") "9a55d960c4f3334448cebd35cee00d6ac1e0fa7596bdad7c71d1bc3bfba16e00" else MODEL_SHA256
            check(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {"Internal debug only"}
            val labels=verifiedLabels(context)
            val file=File(context.filesDir,asset)
            if(!file.exists() || sha(file)!=expectedSha) {
                val temporary=File(context.filesDir,"$asset.pending")
                context.assets.open(asset).use {src -> temporary.outputStream().use {src.copyTo(it)}}
                require(sha(temporary)==expectedSha) {"Sign model hash mismatch"}
                check(temporary.renameTo(file)) {"Cannot install private sign weights"}
            }
            val env=Environment.create(context.applicationContext)
            fun load(accelerator: Accelerator): VietnamTrafficSignDetector {
                var compiled: CompiledModel?=null
                var ins=emptyList<TensorBuffer>(); var outs=emptyList<TensorBuffer>()
                try {
                    val options=CompiledModel.Options(accelerator).apply {
                        cpuOptions=CompiledModel.CpuOptions(numThreads=cpuThreads)
                    }
                    val m=CompiledModel.create(file.path,options,env); compiled=m
                    require(m.getInputTensorType("images").layout!!.dimensions==listOf(1,640,640,3))
                    require(m.getOutputTensorType("output0").layout!!.dimensions==listOf(1,86,8400))
                    require(m.getInputTensorType("images").elementType==TensorType.ElementType.FLOAT)
                    require(m.getOutputTensorType("output0").elementType==TensorType.ElementType.FLOAT)
                    ins=m.createInputBuffers(); outs=m.createOutputBuffers()
                    require(ins.size==1 && outs.size==1)
                    ins.single().writeFloat(FloatArray(640*640*3)); m.run(ins,outs)
                    require(outs.single().readFloat().let {it.size==86*8400 && it.all {v->v.isFinite()}})
                    Log.i("VietnamSigns","MODEL_LOADED sha256=$expectedSha variant=$variant backend=$accelerator cpu_threads=$cpuThreads classes=${labels.size}")
                    return VietnamTrafficSignDetector(labels,accelerator.toString(),env,m,ins,outs)
                } catch(e: Exception) {
                    outs.forEach {runCatching {it.close()}}; ins.forEach {runCatching {it.close()}}
                    runCatching {compiled?.close()}; throw e
                }
            }
            try { return if(backend=="cpu") load(Accelerator.CPU) else try {load(Accelerator.GPU)} catch(e: Exception) {
                if(backend=="gpu") throw e
                Log.w("VietnamSigns","GPU failed; using CPU",e); load(Accelerator.CPU)
            } } catch(e: Exception) {env.close(); throw e}
        }
    }
}
