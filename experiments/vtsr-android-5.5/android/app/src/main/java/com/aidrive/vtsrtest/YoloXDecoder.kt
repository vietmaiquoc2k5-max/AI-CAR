package com.aidrive.vtsrtest

object YoloXDecoder {
    const val INPUT_SIZE = 640
    const val EXPECTED_PREDICTIONS = 8_400
    const val EXPECTED_COLUMNS = 11 // decoded xywh, objectness, six class probabilities

    fun decode(
        rows: Array<FloatArray>,
        classCodes: List<String>,
        labels: Map<String, String>,
        sourceWidth: Int,
        sourceHeight: Int,
        scale: Float,
        confidenceThreshold: Float = 0.25f,
        iouThreshold: Float = 0.45f,
    ): List<Detection> {
        require(classCodes.size == 6) { "Expected six trained sign classes, found ${classCodes.size}" }
        require(rows.size == EXPECTED_PREDICTIONS) { "Expected $EXPECTED_PREDICTIONS predictions, got ${rows.size}" }
        require(rows.all { it.size == EXPECTED_COLUMNS }) { "Expected $EXPECTED_COLUMNS columns per prediction" }
        require(sourceWidth > 0 && sourceHeight > 0 && scale > 0f)

        val candidates = mutableListOf<Detection>()
        rows.forEach { row ->
            val objectness = row[4]
            if (!objectness.isFinite() || objectness <= 0f) return@forEach
            var classId = -1
            var classScore = 0f
            for (id in classCodes.indices) {
                val score = row[5 + id]
                if (score.isFinite() && score > classScore) {
                    classScore = score
                    classId = id
                }
            }
            val confidence = objectness * classScore
            if (classId < 0 || confidence < confidenceThreshold) return@forEach

            val centerX = row[0] / scale
            val centerY = row[1] / scale
            val boxWidth = row[2] / scale
            val boxHeight = row[3] / scale
            if (!centerX.isFinite() || !centerY.isFinite() || !boxWidth.isFinite() || !boxHeight.isFinite()) return@forEach
            val code = classCodes[classId]
            candidates += Detection(
                classId = classId,
                code = code,
                label = labels[code] ?: code,
                confidence = confidence,
                x1 = (centerX - boxWidth / 2f).coerceIn(0f, sourceWidth.toFloat()),
                y1 = (centerY - boxHeight / 2f).coerceIn(0f, sourceHeight.toFloat()),
                x2 = (centerX + boxWidth / 2f).coerceIn(0f, sourceWidth.toFloat()),
                y2 = (centerY + boxHeight / 2f).coerceIn(0f, sourceHeight.toFloat()),
            )
        }

        return candidates.groupBy { it.classId }.values.flatMap { group ->
            val kept = mutableListOf<Detection>()
            for (detection in group.sortedByDescending { it.confidence }) {
                if (kept.none { intersectionOverUnion(it, detection) > iouThreshold }) kept += detection
            }
            kept
        }.sortedByDescending { it.confidence }
    }

    fun intersectionOverUnion(a: Detection, b: Detection): Float {
        val intersectionWidth = (minOf(a.x2, b.x2) - maxOf(a.x1, b.x1)).coerceAtLeast(0f)
        val intersectionHeight = (minOf(a.y2, b.y2) - maxOf(a.y1, b.y1)).coerceAtLeast(0f)
        val intersection = intersectionWidth * intersectionHeight
        val areaA = (a.x2 - a.x1).coerceAtLeast(0f) * (a.y2 - a.y1).coerceAtLeast(0f)
        val areaB = (b.x2 - b.x1).coerceAtLeast(0f) * (b.y2 - b.y1).coerceAtLeast(0f)
        return intersection / (areaA + areaB - intersection).coerceAtLeast(1e-9f)
    }
}
