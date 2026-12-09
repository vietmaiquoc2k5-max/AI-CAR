package com.aidrive.vtsrtest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoloXDecoderTest {
    private val classes = listOf("speed_40", "speed_50", "speed_60", "speed_80", "stop", "no_entry")

    @Test
    fun combinesObjectnessAndClassScoreAndMapsLetterboxedCoordinates() {
        val raw = Array(YoloXDecoder.EXPECTED_PREDICTIONS) { FloatArray(YoloXDecoder.EXPECTED_COLUMNS) }
        raw[0] = row(centerX = 200f, centerY = 150f, width = 100f, height = 60f, objectness = .9f, classId = 4, classScore = .8f)

        val result = YoloXDecoder.decode(raw, classes, mapOf("stop" to "Dừng"), 1_280, 960, .5f, .5f)

        assertEquals(1, result.size)
        assertEquals("stop", result.single().code)
        assertEquals(.72f, result.single().confidence, .001f)
        assertEquals(300f, result.single().x1, .01f)
        assertEquals(240f, result.single().y1, .01f)
        assertEquals(500f, result.single().x2, .01f)
        assertEquals(360f, result.single().y2, .01f)
    }

    @Test
    fun appliesClassAwareNmsAndKeepsDistinctSigns() {
        val raw = Array(YoloXDecoder.EXPECTED_PREDICTIONS) { FloatArray(YoloXDecoder.EXPECTED_COLUMNS) }
        raw[0] = row(320f, 320f, 100f, 100f, .9f, 0, .9f)
        raw[1] = row(322f, 320f, 100f, 100f, .8f, 0, .9f)
        raw[2] = row(321f, 320f, 100f, 100f, .8f, 4, .95f)

        val result = YoloXDecoder.decode(raw, classes, emptyMap(), 640, 640, 1f)

        assertEquals(2, result.size)
        assertTrue(result.any { it.code == "speed_40" && it.confidence > .8f })
        assertTrue(result.any { it.code == "stop" })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnexpectedOutputContract() {
        YoloXDecoder.decode(Array(1) { FloatArray(11) }, classes, emptyMap(), 640, 640, 1f)
    }

    private fun row(
        centerX: Float,
        centerY: Float,
        width: Float,
        height: Float,
        objectness: Float,
        classId: Int,
        classScore: Float,
    ) = FloatArray(11).apply {
        this[0] = centerX
        this[1] = centerY
        this[2] = width
        this[3] = height
        this[4] = objectness
        this[5 + classId] = classScore
    }
}
