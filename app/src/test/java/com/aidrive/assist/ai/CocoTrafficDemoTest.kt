package com.aidrive.assist.ai

import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CocoTrafficDemoTest {
    private fun detection(id: Int) = Detection(RectF(0f, 0f, 10f, 10f), id, Yolo26nDetector.LABELS.getValue(id), .81f)

    @Test fun mapsTrafficClasses() {
        assertEquals("Traffic Light", Yolo26nDetector.LABELS[9])
        assertEquals("Stop Sign", Yolo26nDetector.LABELS[11])
    }

    @Test fun demoGateAndCounts() {
        val values = listOf(detection(9), detection(11))
        assertTrue(CocoTrafficDemo.visible(values, false).isEmpty())
        assertEquals(listOf(1, 1), CocoTrafficDemo.counts(values, true).toList())
    }

    @Test fun preservesVehicleClassesAndDoesNotInventDetections() {
        assertEquals("Car", Yolo26nDetector.LABELS[2])
        assertEquals("Person", Yolo26nDetector.LABELS[0])
        assertTrue(CocoTrafficDemo.visible(emptyList(), true).isEmpty())
    }
}
