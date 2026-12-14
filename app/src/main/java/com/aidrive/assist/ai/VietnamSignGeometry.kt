package com.aidrive.assist.ai

import kotlin.math.roundToInt

data class VietnamSignBox(
    val classId: Int, val confidence: Float,
    val left: Float, val top: Float, val right: Float, val bottom: Float,
)

data class SignLetterbox(val width: Int, val height: Int) {
    init { require(width > 0 && height > 0) }
    val scale = 640f / maxOf(width, height)
    val resizedWidth = (width * scale).roundToInt().coerceAtLeast(1)
    val resizedHeight = (height * scale).roundToInt().coerceAtLeast(1)
    val padX = (640 - resizedWidth) / 2
    val padY = (640 - resizedHeight) / 2
}

/** Channel-major xywh + 82 class scores, with no objectness channel. */
object VietnamSignGeometry {
    const val CLASSES = 82
    const val ANCHORS = 8400

    fun decode(raw: FloatArray, transform: SignLetterbox, confidence: Float, nms: Float): List<VietnamSignBox> {
        require(raw.size == 86 * ANCHORS)
        require(confidence.isFinite() && confidence in 0f..1f && nms.isFinite() && nms in 0f..1f)
        val candidates = ArrayList<VietnamSignBox>()
        // The output is channel-major. Walk contiguous scores instead of striding
        // 8400 floats for every class of every anchor (poor CPU cache locality).
        val scores = FloatArray(ANCHORS) { confidence }
        val ids = IntArray(ANCHORS) { -1 }
        for (c in 0 until CLASSES) {
            val offset = (c + 4) * ANCHORS
            for (i in 0 until ANCHORS) {
                val value = raw[offset+i]
                // Both comparisons reject NaN and infinities without per-element helper calls.
                if (value > scores[i] && value <= 1f) {
                    scores[i] = value; ids[i] = c
                }
            }
        }
        for (i in 0 until ANCHORS) {
            val score = scores[i]
            val id = ids[i]
            if (id < 0) continue
            val cx = raw[i]; val cy = raw[ANCHORS+i]
            val w = raw[2*ANCHORS+i]; val h = raw[3*ANCHORS+i]
            if (!cx.isFinite() || !cy.isFinite() || !w.isFinite() || !h.isFinite() || w <= 0 || h <= 0) continue
            val x1 = ((cx-w/2-transform.padX)/transform.scale).coerceIn(0f, transform.width.toFloat())
            val y1 = ((cy-h/2-transform.padY)/transform.scale).coerceIn(0f, transform.height.toFloat())
            val x2 = ((cx+w/2-transform.padX)/transform.scale).coerceIn(0f, transform.width.toFloat())
            val y2 = ((cy+h/2-transform.padY)/transform.scale).coerceIn(0f, transform.height.toFloat())
            if (x2 > x1 && y2 > y1) candidates += VietnamSignBox(id, score, x1, y1, x2, y2)
        }
        val result = ArrayList<VietnamSignBox>()
        for (group in candidates.groupBy { it.classId }.values) {
            val kept = ArrayList<VietnamSignBox>()
            for (box in group.sortedByDescending { it.confidence }.take(3000)) {
                if (kept.none { iou(it, box) > nms }) kept += box
            }
            result += kept
        }
        return result.sortedByDescending { it.confidence }.take(300)
    }

    private fun iou(a: VietnamSignBox, b: VietnamSignBox): Float {
        val area = (minOf(a.right,b.right)-maxOf(a.left,b.left)).coerceAtLeast(0f) *
            (minOf(a.bottom,b.bottom)-maxOf(a.top,b.top)).coerceAtLeast(0f)
        return area / ((a.right-a.left)*(a.bottom-a.top)+(b.right-b.left)*(b.bottom-b.top)-area).coerceAtLeast(1e-9f)
    }

    /** Inverse of Android's clockwise image rotation, in continuous pixel-edge coordinates. */
    fun rawPoint(x: Float, y: Float, width: Int, height: Int, rotation: Int): Pair<Float, Float> = when (rotation) {
        0 -> x to y
        90 -> y to height-x
        180 -> width-x to height-y
        270 -> width-y to x
        else -> error("Unsupported rotation $rotation")
    }
}

/** Pure age/session rules shared by UI publication and unit tests. */
object VietnamSignFreshness {
    const val MAX_AGE_MS = 1500L
    fun accepts(capturedMs: Long, nowMs: Long, frameSession: Int, activeSession: Int,
                videoPositionMs: Long? = null, displayedPositionMs: Long? = null): Boolean =
        frameSession == activeSession && nowMs-capturedMs in 0..MAX_AGE_MS &&
            (videoPositionMs == null || displayedPositionMs != null &&
                displayedPositionMs-videoPositionMs in 0..MAX_AGE_MS)
}
