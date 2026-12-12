package com.aidrive.assist.ai

import android.graphics.Bitmap
import androidx.camera.core.ImageProxy
import java.io.Closeable

interface VietnamSignModel : Closeable {
    val labels: List<VietnamSignLabel>
    val backend: String
    fun detect(source: Bitmap, confidence: Float=0.25f, nms: Float=0.45f): VietnamSignFrame
    fun detect(image: ImageProxy, confidence: Float=0.25f, nms: Float=0.45f): VietnamSignFrame
}
