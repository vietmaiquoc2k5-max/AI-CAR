package com.aidrive.yolo11sexperiment

data class ImageTransform(val scale: Float, val padLeft: Float, val padTop: Float)

data class Detection(
    val classId: Int,
    val code: String,
    val label: String,
    val confidence: Float,
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
)

object Yolo11Decoder {
    fun decode(
        channelMajor: Array<FloatArray>, classNames: List<String>, labels: Map<String, String>,
        sourceWidth: Int, sourceHeight: Int, transform: ImageTransform,
        confidenceThreshold: Float = 0.25f, iouThreshold: Float = 0.45f,
    ): List<Detection> {
        require(channelMajor.size == classNames.size + 4) {
            "Expected 4 box channels + ${classNames.size} classes; got ${channelMajor.size}"
        }
        val predictionCount = channelMajor[0].size
        require(channelMajor.all { it.size == predictionCount }) { "Output channels have inconsistent lengths" }
        val candidates = ArrayList<Detection>()
        for (index in 0 until predictionCount) {
            var bestClass = -1
            var bestScore = confidenceThreshold
            for (classId in classNames.indices) {
                val score = channelMajor[classId + 4][index]
                if (score > bestScore) { bestScore = score; bestClass = classId }
            }
            if (bestClass < 0 || !bestScore.isFinite()) continue
            val cx = channelMajor[0][index]; val cy = channelMajor[1][index]
            val width = channelMajor[2][index]; val height = channelMajor[3][index]
            if (!cx.isFinite() || !cy.isFinite() || !width.isFinite() || !height.isFinite()) continue
            val x1 = ((cx - width / 2f - transform.padLeft) / transform.scale).coerceIn(0f, sourceWidth.toFloat())
            val y1 = ((cy - height / 2f - transform.padTop) / transform.scale).coerceIn(0f, sourceHeight.toFloat())
            val x2 = ((cx + width / 2f - transform.padLeft) / transform.scale).coerceIn(0f, sourceWidth.toFloat())
            val y2 = ((cy + height / 2f - transform.padTop) / transform.scale).coerceIn(0f, sourceHeight.toFloat())
            if (x2 <= x1 || y2 <= y1) continue
            val code = classNames[bestClass]
            candidates += Detection(bestClass, code, labels[code] ?: code, bestScore, x1, y1, x2, y2)
        }
        val kept = ArrayList<Detection>()
        for (group in candidates.groupBy { it.classId }.values) {
            val classKept = ArrayList<Detection>()
            for (detection in group.sortedByDescending { it.confidence }.take(MAX_CANDIDATES_PER_CLASS)) {
                if (classKept.none { iou(it, detection) > iouThreshold }) classKept += detection
            }
            kept += classKept
        }
        return kept.sortedByDescending { it.confidence }.take(MAX_DETECTIONS)
    }

    private fun iou(a: Detection, b: Detection): Float {
        val width = (minOf(a.x2, b.x2) - maxOf(a.x1, b.x1)).coerceAtLeast(0f)
        val height = (minOf(a.y2, b.y2) - maxOf(a.y1, b.y1)).coerceAtLeast(0f)
        val intersection = width * height
        val areaA = (a.x2 - a.x1).coerceAtLeast(0f) * (a.y2 - a.y1).coerceAtLeast(0f)
        val areaB = (b.x2 - b.x1).coerceAtLeast(0f) * (b.y2 - b.y1).coerceAtLeast(0f)
        return intersection / (areaA + areaB - intersection).coerceAtLeast(1e-9f)
    }

    private const val MAX_CANDIDATES_PER_CLASS = 3000
    private const val MAX_DETECTIONS = 300
}
