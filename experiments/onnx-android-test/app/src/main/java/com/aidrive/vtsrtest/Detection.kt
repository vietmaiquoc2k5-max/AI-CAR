package com.aidrive.vtsrtest

data class Detection(val classId: Int, val code: String, val label: String, val confidence: Float, val x1: Float, val y1: Float, val x2: Float, val y2: Float)

object YoloPostprocessor {
    fun decode(channelMajor: Array<FloatArray>, classCodes: List<String>, labels: Map<String, String>, sourceWidth: Int, sourceHeight: Int, confidenceThreshold: Float = 0.25f, iouThreshold: Float = 0.45f): List<Detection> {
        require(channelMajor.size == classCodes.size + 4) { "Expected 4 box channels + ${classCodes.size} classes; got ${channelMajor.size}" }
        val predictions = channelMajor[0].size
        require(channelMajor.all { it.size == predictions }) { "Output channels have inconsistent lengths" }
        val candidates = mutableListOf<Detection>()
        for (i in 0 until predictions) {
            var bestClass = -1
            var bestScore = confidenceThreshold
            for (c in classCodes.indices) {
                val score = channelMajor[c + 4][i]
                if (score > bestScore) { bestScore = score; bestClass = c }
            }
            if (bestClass < 0) continue
            val cx = channelMajor[0][i]; val cy = channelMajor[1][i]
            val w = channelMajor[2][i]; val h = channelMajor[3][i]
            val code = classCodes[bestClass]
            candidates += Detection(bestClass, code, labels[code] ?: code, bestScore,
                ((cx - w / 2f) * sourceWidth / 640f).coerceIn(0f, sourceWidth.toFloat()),
                ((cy - h / 2f) * sourceHeight / 640f).coerceIn(0f, sourceHeight.toFloat()),
                ((cx + w / 2f) * sourceWidth / 640f).coerceIn(0f, sourceWidth.toFloat()),
                ((cy + h / 2f) * sourceHeight / 640f).coerceIn(0f, sourceHeight.toFloat()))
        }
        return candidates.groupBy { it.classId }.values.flatMap { group ->
            val kept = mutableListOf<Detection>()
            for (d in group.sortedByDescending { it.confidence }) {
                if (kept.none { iou(it, d) > iouThreshold }) kept += d
            }
            kept
        }.sortedByDescending { it.confidence }
    }

    fun iou(a: Detection, b: Detection): Float {
        val iw = (minOf(a.x2, b.x2) - maxOf(a.x1, b.x1)).coerceAtLeast(0f)
        val ih = (minOf(a.y2, b.y2) - maxOf(a.y1, b.y1)).coerceAtLeast(0f)
        val intersection = iw * ih
        val areaA = (a.x2 - a.x1).coerceAtLeast(0f) * (a.y2 - a.y1).coerceAtLeast(0f)
        val areaB = (b.x2 - b.x1).coerceAtLeast(0f) * (b.y2 - b.y1).coerceAtLeast(0f)
        return intersection / (areaA + areaB - intersection).coerceAtLeast(1e-9f)
    }
}
