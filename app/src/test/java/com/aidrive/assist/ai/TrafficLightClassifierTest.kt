package com.aidrive.assist.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficLightClassifierTest {
    private val classifier = TrafficLightClassifier()

    @Test
    fun classifiesSaturatedLampColorsInHorizontalAndVerticalCrops() {
        listOf(
            TrafficLightState.RED to intArrayOf(255, 0, 0),
            TrafficLightState.YELLOW to intArrayOf(255, 220, 0),
            TrafficLightState.GREEN to intArrayOf(0, 255, 0),
        ).forEach { (expected, rgb) ->
            val horizontal = classifier.classify(lampCrop(30, 12, rgb, horizontal = true))
            val vertical = classifier.classify(lampCrop(12, 30, rgb, horizontal = false))
            assertEquals(expected, dominantState(horizontal))
            assertEquals(expected, dominantState(vertical))
        }
    }

    @Test
    fun rejectsTinyGlaredDarkBlurredAndAmbiguousCrops() {
        val tiny = classifier.classify(lampCrop(3, 3, intArrayOf(255, 0, 0), horizontal = false))
        assertEquals(TrafficLightState.UNKNOWN, dominantState(tiny))

        val glare = TrafficLightRgbCrop(12, 12, IntArray(144) { rgb(255, 255, 255) })
        val glared = classifier.classify(glare)
        assertTrue(glared.isGlared)
        assertEquals(TrafficLightState.UNKNOWN, dominantState(glared))

        val dark = TrafficLightRgbCrop(12, 12, IntArray(144) { index ->
            if (index % 12 in 3..8 && index / 12 in 3..8) rgb(44, 0, 0) else rgb(0, 0, 0)
        })
        assertEquals(TrafficLightState.UNKNOWN, dominantState(classifier.classify(dark)))

        val ambiguous = TrafficLightRgbCrop(12, 12, IntArray(144) { index ->
            when {
                index / 12 in 3..8 && index % 12 in 2..4 -> rgb(255, 0, 0)
                index / 12 in 3..8 && index % 12 in 7..9 -> rgb(0, 255, 0)
                else -> rgb(0, 0, 0)
            }
        })
        assertEquals(TrafficLightState.UNKNOWN, dominantState(classifier.classify(ambiguous)))

        val blurred = TrafficLightRgbCrop(12, 12, IntArray(144) { index ->
            if (index / 12 in 3..8 && index % 12 in 3..8) rgb(170, 140, 140) else rgb(15, 15, 15)
        })
        assertEquals(TrafficLightState.UNKNOWN, dominantState(classifier.classify(blurred)))
    }

    @Test
    fun independentTracksStabilizeAndChangeWithoutChangingNeighbor() {
        val tracker = TrafficLightStateTracker()
        val redBox = TrafficLightBox(0f, 0f, 10f, 20f)
        val greenBox = TrafficLightBox(30f, 0f, 40f, 20f)
        val red = classifier.classify(lampCrop(12, 20, intArrayOf(255, 0, 0), horizontal = false))
        val yellow = classifier.classify(lampCrop(12, 20, intArrayOf(255, 220, 0), horizontal = false))
        val green = classifier.classify(lampCrop(12, 20, intArrayOf(0, 255, 0), horizontal = false))

        assertEquals(listOf(TrafficLightState.UNKNOWN, TrafficLightState.UNKNOWN), states(tracker.update(listOf(
            TrafficLightObservation(redBox, red), TrafficLightObservation(greenBox, green),
        ), 0L)))
        val second = tracker.update(listOf(TrafficLightObservation(redBox, red), TrafficLightObservation(greenBox, green)), 100L)
        assertEquals(listOf(TrafficLightState.UNKNOWN, TrafficLightState.UNKNOWN), states(second))
        val third = tracker.update(listOf(TrafficLightObservation(redBox, red), TrafficLightObservation(greenBox, green)), 200L)
        assertEquals(listOf(TrafficLightState.RED, TrafficLightState.GREEN), states(third))
        val changed = tracker.update(listOf(TrafficLightObservation(redBox, yellow), TrafficLightObservation(greenBox, green)), 300L)
        assertEquals(listOf(TrafficLightState.UNKNOWN, TrafficLightState.GREEN), states(changed))
        val changedAgain = tracker.update(listOf(TrafficLightObservation(redBox, yellow), TrafficLightObservation(greenBox, green)), 400L)
        assertEquals(listOf(TrafficLightState.UNKNOWN, TrafficLightState.GREEN), states(changedAgain))
        val stableChange = tracker.update(listOf(TrafficLightObservation(redBox, yellow), TrafficLightObservation(greenBox, green)), 500L)
        assertEquals(listOf(TrafficLightState.YELLOW, TrafficLightState.GREEN), states(stableChange))
        assertFalse(third[0].trackId == third[1].trackId)
    }

    @Test
    fun resetsEvidenceAfterGapsAndExpiresTracksAndSourceState() {
        val tracker = TrafficLightStateTracker()
        val box = TrafficLightBox(0f, 0f, 10f, 20f)
        val red = classifier.classify(lampCrop(12, 20, intArrayOf(255, 0, 0), horizontal = false))
        repeat(3) { frame -> tracker.update(listOf(TrafficLightObservation(box, red)), frame * 100L) }
        assertEquals(TrafficLightState.RED, tracker.update(listOf(TrafficLightObservation(box, red)), 300L).single().state)

        assertTrue(tracker.update(emptyList(), 400L).isEmpty())
        assertEquals(TrafficLightState.UNKNOWN, tracker.update(listOf(TrafficLightObservation(box, red)), 700L).single().state)
        tracker.reset() // Caller invokes this for a camera/video source change or seek.
        val afterReset = tracker.update(listOf(TrafficLightObservation(box, red)), 800L).single()
        assertEquals(TrafficLightState.UNKNOWN, afterReset.state)
        assertEquals(1L, afterReset.trackId)
    }

    private fun dominantState(evidence: TrafficLightEvidence): TrafficLightState {
        val filter = TrafficLightDecisionFilter()
        var state = TrafficLightState.UNKNOWN
        repeat(3) { state = filter.update(evidence) }
        return state
    }

    private fun states(values: List<TrackedTrafficLight>) = values.map { it.state }

    private fun lampCrop(width: Int, height: Int, lampColor: IntArray, horizontal: Boolean): TrafficLightRgbCrop {
        val pixels = IntArray(width * height) { rgb(6, 6, 6) }
        val lampLength = maxOf(2, minOf(6, if (horizontal) width / 3 else height / 3))
        val lampWidth = maxOf(2, minOf(6, if (horizontal) height / 2 else width / 2))
        val left = if (horizontal) width / 5 else (width - lampWidth) / 2
        val top = if (horizontal) (height - lampWidth) / 2 else height / 5
        for (y in top until (top + lampWidth).coerceAtMost(height)) {
            for (x in left until (left + lampLength).coerceAtMost(width)) pixels[y * width + x] = rgb(lampColor[0], lampColor[1], lampColor[2])
        }
        return TrafficLightRgbCrop(width, height, pixels)
    }

    private fun rgb(red: Int, green: Int, blue: Int) =
        (0xff shl 24) or (red shl 16) or (green shl 8) or blue
}
