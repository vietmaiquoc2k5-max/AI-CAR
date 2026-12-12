package com.aidrive.assist.road

import org.junit.Assert.*
import org.junit.Test

class LatestFrameSlotTest {
    @Test fun replacesPendingButNeverDisposesFrameInUse() {
        val released = mutableListOf<Int>()
        val slot = LatestFrameSlot<Int> { released.add(it) }
        slot.offer(1)
        val owned = slot.take()
        slot.offer(2); slot.offer(3)
        assertEquals(listOf(2), released)
        assertEquals(1L, slot.replaced)
        assertEquals(1, owned)
        assertEquals(3, slot.take())
        assertNull(slot.take())
    }

    @Test fun closeDrainsAndRejectsFutureFramesExactlyOnce() {
        val released = mutableListOf<Int>()
        val slot = LatestFrameSlot<Int> { released.add(it) }
        slot.offer(1); slot.close(); slot.close(); slot.offer(2)
        assertEquals(listOf(1,2), released)
        assertNull(slot.take())
    }
}
