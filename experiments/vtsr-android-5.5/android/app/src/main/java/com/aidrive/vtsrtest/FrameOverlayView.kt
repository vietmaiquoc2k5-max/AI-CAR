package com.aidrive.vtsrtest

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import java.util.Locale

class FrameOverlayView(context: Context) : View(context) {
    private var frame: Bitmap? = null
    private var detections: List<Detection> = emptyList()
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val cyanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(44, 239, 255)
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f }
    private val iconTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 20f
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 15f
    }

    fun setResult(bitmap: Bitmap, found: List<Detection>) {
        frame = bitmap
        detections = found
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val image = frame ?: return
        val scale = minOf(width.toFloat() / image.width, height.toFloat() / image.height)
        val left = (width - image.width * scale) / 2f
        val top = (height - image.height * scale) / 2f
        canvas.drawBitmap(image, null, RectF(left, top, left + image.width * scale, top + image.height * scale), framePaint)

        detections.forEach { detection ->
            val rect = RectF(
                left + detection.x1 * scale,
                top + detection.y1 * scale,
                left + detection.x2 * scale,
                top + detection.y2 * scale,
            )
            drawCorners(canvas, rect)
            drawBadge(canvas, rect, detection)
        }
    }

    private fun drawCorners(canvas: Canvas, rect: RectF) {
        val corner = minOf(18f, rect.width() * 0.22f, rect.height() * 0.22f).coerceAtLeast(5f)
        val path = Path().apply {
            moveTo(rect.left, rect.top + corner); lineTo(rect.left, rect.top); lineTo(rect.left + corner, rect.top)
            moveTo(rect.right - corner, rect.top); lineTo(rect.right, rect.top); lineTo(rect.right, rect.top + corner)
            moveTo(rect.right, rect.bottom - corner); lineTo(rect.right, rect.bottom); lineTo(rect.right - corner, rect.bottom)
            moveTo(rect.left + corner, rect.bottom); lineTo(rect.left, rect.bottom); lineTo(rect.left, rect.bottom - corner)
        }
        canvas.drawPath(path, cyanPaint)
    }

    private fun drawBadge(canvas: Canvas, rect: RectF, detection: Detection) {
        val icon = when (detection.code) {
            "stop" -> "STOP"
            "no_entry" -> "P-102"
            "speed_40" -> "40"
            "speed_50" -> "50"
            "speed_60" -> "60"
            "speed_80" -> "80"
            else -> return
        }
        val caption = String.format(Locale.US, "%.0f%%", detection.confidence * 100f)
        val width = 34f + textPaint.measureText(caption) + 18f
        val height = 32f
        val x = rect.left.coerceIn(0f, (this.width - width).coerceAtLeast(0f))
        val y = (rect.top - height - 5f).coerceAtLeast(2f)
        badgePaint.color = when (detection.code) {
            "stop" -> Color.rgb(198, 31, 40)
            "no_entry" -> Color.rgb(157, 30, 40)
            else -> Color.rgb(0, 93, 124)
        }
        canvas.drawRoundRect(RectF(x, y, x + width, y + height), 9f, 9f, badgePaint)
        drawSignIcon(canvas, detection.code, icon, x + 17f, y + 16f)
        canvas.drawText(caption, x + 34f, y + 22f, textPaint)
        canvas.drawText(detection.label, x, rect.top + 19f, detailPaint)
    }

    private fun drawSignIcon(canvas: Canvas, code: String, glyph: String, centerX: Float, centerY: Float) {
        val radius = 11f
        when (code) {
            "stop" -> {
                val path = Path()
                for (index in 0 until 8) {
                    val angle = Math.toRadians(22.5 + index * 45.0)
                    val px = centerX + (radius * kotlin.math.cos(angle)).toFloat()
                    val py = centerY + (radius * kotlin.math.sin(angle)).toFloat()
                    if (index == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                iconFillPaint.color = Color.rgb(208, 28, 40)
                canvas.drawPath(path, iconFillPaint)
                iconTextPaint.color = Color.WHITE
                iconTextPaint.textSize = 10f
                canvas.drawText("S", centerX, centerY + 3.5f, iconTextPaint)
            }
            "no_entry" -> {
                iconFillPaint.color = Color.rgb(208, 28, 40)
                canvas.drawCircle(centerX, centerY, radius, iconFillPaint)
                iconFillPaint.color = Color.WHITE
                canvas.drawRoundRect(RectF(centerX - 8f, centerY - 2.4f, centerX + 8f, centerY + 2.4f), 2f, 2f, iconFillPaint)
            }
            else -> {
                iconFillPaint.color = Color.WHITE
                canvas.drawCircle(centerX, centerY, radius, iconFillPaint)
                iconStrokePaint.color = Color.rgb(208, 28, 40)
                canvas.drawCircle(centerX, centerY, radius, iconStrokePaint)
                iconTextPaint.color = Color.rgb(185, 22, 34)
                iconTextPaint.textSize = 10f
                canvas.drawText(glyph, centerX, centerY + 3.5f, iconTextPaint)
            }
        }
    }
}
