package com.aidrive.gpspilot72

import org.junit.Assert.assertEquals
import org.junit.Test

class HybridPolicyTest {
    @Test fun recoveryNeedsStableConnectionAndFailureResetsClock() {
        val p = HybridPolicy()
        assertEquals(MapSource.OFFLINE, p.select(0, true, true, true))
        assertEquals(MapSource.ONLINE, p.select(8_000, true, true, true))
        assertEquals(MapSource.OFFLINE, p.select(9_000, true, false, true))
        assertEquals(MapSource.OFFLINE, p.select(10_000, true, true, true))
        assertEquals(MapSource.OFFLINE, p.select(17_999, true, true, true))
        assertEquals(MapSource.ONLINE, p.select(18_000, true, true, true))
    }
    @Test fun explicitModesNeverSilentlyUseAnotherSource() {
        val p = HybridPolicy()
        p.mode = MapMode.ONLINE
        assertEquals(MapSource.UNAVAILABLE, p.select(0, false, true, true))
        assertEquals(MapSource.ONLINE, p.select(0, true, true, true))
        p.mode = MapMode.OFFLINE
        assertEquals(MapSource.OFFLINE, p.select(0, true, true, true))
        assertEquals(MapSource.UNAVAILABLE, p.select(0, true, true, false))
    }
}
