package com.aidrive.assist.road

import org.junit.Assert.*
import org.junit.Test

class PlaybackEpochTest {
    @Test fun decoderBacklogCountsAgainstOriginalDeadline() {
        val clock=PlaybackEpoch(1000)
        val gate=MaskPublicationGate();gate.reset("mp4",1)
        val stamp=MaskStamp("mp4",1,500,clock.deadline(500))
        assertTrue(gate.accept(stamp,3000))
        assertFalse(gate.accept(stamp.copy(sourceMs=501),3001))
    }
    @Test fun seekAndLoopKeepSourceTimeSeparateFromWallTime() {
        val seek=PlaybackEpoch(9000,20000)
        assertEquals(9100L,seek.deadline(20100))
        assertTrue(seek.isBeforeSeek(19999))
        assertFalse(seek.isBeforeSeek(20000))
        val loop=PlaybackEpoch(30000)
        assertEquals(30100L,loop.deadline(100))
    }
}
