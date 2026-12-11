package com.aidrive.yolo11sexperiment

import android.graphics.Bitmap
import org.json.JSONObject
import java.io.Closeable

internal interface SignDetector : Closeable {
    val modelSha256: String
    val backend: String
    val lastTiming: JSONObject
    fun detect(bitmap: Bitmap): List<Detection>
}
