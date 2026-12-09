package com.aidrive.vtsrtest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoloPostprocessorTest {
    @Test fun decodesScalesAndClipsBoxes() {
        val raw = Array(5) { FloatArray(1) }
        raw[0][0] = 320f; raw[1][0] = 320f; raw[2][0] = 200f; raw[3][0] = 200f; raw[4][0] = .9f
        val result = YoloPostprocessor.decode(raw, listOf("P-102"), mapOf("P-102" to "Cấm vào"), 320, 240)
        assertEquals(1, result.size); assertEquals("P-102", result[0].code)
        assertEquals(110f, result[0].x1, .01f); assertEquals(82.5f, result[0].y1, .01f)
        assertEquals(210f, result[0].x2, .01f); assertEquals(157.5f, result[0].y2, .01f)
    }

    @Test fun suppressesOverlappingSameClassButKeepsOtherClass() {
        val raw = Array(6) { FloatArray(3) }
        for (i in 0..2) { raw[0][i] = 300f + i * 2f; raw[1][i] = 300f; raw[2][i] = 100f; raw[3][i] = 100f }
        raw[4][0] = .9f; raw[4][1] = .8f; raw[5][2] = .95f
        val out = YoloPostprocessor.decode(raw, listOf("P-102", "P-103a"), emptyMap(), 640, 640)
        assertEquals(2, out.size)
        assertTrue(out.any { it.code == "P-102" && it.confidence == .9f })
        assertTrue(out.any { it.code == "P-103a" })
    }
}
