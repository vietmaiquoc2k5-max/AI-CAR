package com.aidrive.yolo11sexperiment

import android.app.Activity
import android.os.Bundle
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.widget.TextView
import android.util.Log
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

class LiteRtSignBenchmark : Activity() {
    @Volatile private var active = true
    override fun onStop() {
        active = false
        super.onStop()
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val status = TextView(this).apply { text = "6.4.2 LiteRT benchmark" }
        setContentView(status)
        Thread {
            try {
                val kind = intent.getStringExtra("format") ?: "float16"
                require(kind in listOf("float16","float32"))
                val file = File(getExternalFilesDir(null),"signs-640_$kind.tflite")
                require(file.isFile)
                val environment = Environment.create(applicationContext)
                try {
                    val report = JSONObject().put("format",kind)
                        .put("model_sha256", java.security.MessageDigest.getInstance("SHA-256")
                            .digest(file.readBytes()).joinToString("") { "%02x".format(it) })
                    val model = try {
                        val gpu = CompiledModel.create(file.path,CompiledModel.Options(Accelerator.GPU),environment)
                        try {
                            val inputs = gpu.createInputBuffers()
                            val outputs = gpu.createOutputBuffers()
                            try {
                                inputs.single().writeFloat(FloatArray(640*640*3))
                                gpu.run(inputs, outputs)
                            } finally { inputs.forEach { it.close() }; outputs.forEach { it.close() } }
                            report.put("backend","GPU")
                            gpu
                        } catch (error: Exception) { gpu.close(); throw error }
                    } catch (error: Exception) {
                        report.put("gpu_failure",error.toString()).put("backend","CPU")
                        CompiledModel.create(file.path,CompiledModel.Options(Accelerator.CPU),environment)
                    }
                    try {
                        require(model.getInputTensorType("images").layout!!.dimensions == listOf(1,640,640,3))
                        require(model.getOutputTensorType("output0").layout!!.dimensions == listOf(1,86,8400))
                        val inputs = model.createInputBuffers()
                        val outputs = model.createOutputBuffers()
                        val scaled = Bitmap.createBitmap(640,640,Bitmap.Config.ARGB_8888)
                        try {
                            val table = assets.open("classes.json").bufferedReader().use { JSONArray(it.readText()) }
                            val names = (0 until 82).map { table.getJSONObject(it).getString("name") }
                            val labels = names.mapIndexed { i,name -> name to table.getJSONObject(i).getString("vi") }.toMap()
                            val manifest = assets.open("benchmark/manifest.json").bufferedReader().use { JSONObject(it.readText()).getJSONArray("test_images") }
                            val input = FloatArray(640*640*3)
                            val pixels = IntArray(640*640)
                            val canvas = Canvas(scaled)
                            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                            val rows = JSONArray()
                            for (i in 0 until manifest.length()) {
                                check(active)
                                val name = manifest.getJSONObject(i).getString("image")
                                val image = assets.open("benchmark/$name").use { BitmapFactory.decodeStream(it) }
                                try {
                                    val started = System.nanoTime()
                                    val scale = 640f/maxOf(image.width,image.height)
                                    val w=(image.width*scale).roundToInt()
                                    val h=(image.height*scale).roundToInt()
                                    val x=(640-w)/2
                                    val y=(640-h)/2
                                    canvas.drawColor(Color.rgb(114,114,114))
                                    canvas.drawBitmap(image,null,Rect(x,y,x+w,y+h),paint)
                                    scaled.getPixels(pixels,0,640,0,0,640,640)
                                    for (j in pixels.indices) {
                                        input[3*j]=Color.red(pixels[j])/255f
                                        input[3*j+1]=Color.green(pixels[j])/255f
                                        input[3*j+2]=Color.blue(pixels[j])/255f
                                    }
                                    inputs.single().writeFloat(input)
                                    val preprocessed=System.nanoTime()
                                    model.run(inputs,outputs)
                                    val inferred=System.nanoTime()
                                    val flat=outputs.single().readFloat()
                                    val channels=Array(86) { c -> flat.copyOfRange(c*8400,(c+1)*8400) }
                                    val found=Yolo11Decoder.decode(channels,names,labels,image.width,image.height,ImageTransform(scale,x.toFloat(),y.toFloat()))
                                    val detections=JSONArray()
                                    found.forEach { d ->
                                        detections.put(JSONObject().put("id",d.classId).put("vi",d.label)
                                            .put("score",d.confidence.toDouble()).put("xyxy_px",JSONArray(listOf(d.x1,d.y1,d.x2,d.y2))))
                                    }
                                    rows.put(JSONObject().put("image",name).put("width",image.width).put("height",image.height)
                                        .put("detections",detections).put("preprocess_ms",(preprocessed-started)/1e6)
                                        .put("inference_ms",(inferred-preprocessed)/1e6)
                                        .put("postprocess_ms",(System.nanoTime()-inferred)/1e6))
                                } finally { image.recycle() }
                            }
                            check(active)
                            report.put("labeled_images",rows)
                            File(filesDir,"litert-$kind.json").writeText(report.toString(2))
                            Log.i("Signs642","LITERT COMPLETE $kind")
                            runOnUiThread { status.text = "LiteRT completed $kind" }
                        } finally {
                            scaled.recycle()
                            inputs.forEach { it.close() }
                            outputs.forEach { it.close() }
                        }
                    } finally { model.close() }
                } finally { environment.close() }
            } catch (error: Throwable) {
                Log.e("Signs642","LiteRT failed",error)
                runOnUiThread { status.text = error.toString() }
            }
        }.start()
    }
}
