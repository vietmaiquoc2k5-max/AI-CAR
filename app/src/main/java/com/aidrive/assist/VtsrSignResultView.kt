package com.aidrive.assist

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import com.aidrive.assist.ai.VtsrImageDetection
import java.util.Locale

/** Draws the selected image and only the boxes returned by the packaged VTSR model. */
class VtsrSignResultView(context: Context) : View(context) {
    private var bitmap: Bitmap? = null
    private var detections: List<VtsrImageDetection> = emptyList()
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(56, 189, 248)
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
    }
    private val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6172231.toInt()
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f * resources.displayMetrics.scaledDensity
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }
    private val imageRect = RectF()

    fun setResult(image: Bitmap, found: List<VtsrImageDetection>) {
        bitmap = image
        detections = found
        invalidate()
    }

    fun clearResult() {
        bitmap = null
        detections = emptyList()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(PANEL_COLOR)
        val image = bitmap ?: return
        if (width <= 0 || height <= 0) return

        val scale = minOf(width.toFloat() / image.width, height.toFloat() / image.height)
        val imageWidth = image.width * scale
        val imageHeight = image.height * scale
        val left = (width - imageWidth) / 2f
        val top = (height - imageHeight) / 2f
        imageRect.set(left, top, left + imageWidth, top + imageHeight)
        canvas.drawBitmap(image, null, imageRect, imagePaint)

        val density = resources.displayMetrics.density
        val horizontalPadding = 7f * density
        val verticalPadding = 5f * density
        val tagHeight = textPaint.textSize + verticalPadding * 2f
        for (detection in detections) {
            val bounds = RectF(
                left + detection.bounds.left * scale,
                top + detection.bounds.top * scale,
                left + detection.bounds.right * scale,
                top + detection.bounds.bottom * scale,
            )
            canvas.drawRect(bounds, boxPaint)
            val caption = String.format(Locale.forLanguageTag("vi-VN"), "%s · %.1f%%", detection.classCode, detection.confidence * 100f)
            val tagWidth = textPaint.measureText(caption) + horizontalPadding * 2f
            val tagLeft = bounds.left.coerceIn(left, (left + imageWidth - tagWidth).coerceAtLeast(left))
            val tagTop = if (bounds.top - tagHeight >= top) bounds.top - tagHeight else bounds.bottom.coerceAtMost(top + imageHeight - tagHeight)
            canvas.drawRoundRect(tagLeft, tagTop, tagLeft + tagWidth, tagTop + tagHeight, 5f * density, 5f * density, tagPaint)
            canvas.drawText(caption, tagLeft + horizontalPadding, tagTop + tagHeight - verticalPadding, textPaint)
        }
    }

    companion object {
        private val PANEL_COLOR = Color.rgb(23, 34, 49)
    }
}
