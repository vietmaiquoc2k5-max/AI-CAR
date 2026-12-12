package com.aidrive.assist.road

import org.junit.Assert.*
import org.junit.Test

class FrameDemandTest {
    @Test fun pollingWhileConversionRunsDoesNotQueueAnOldSecondFrame() {
        val demand=FrameDemand()
        demand.request();assertTrue(demand.begin())
        repeat(100) {demand.request()}
        demand.complete()
        assertFalse(demand.begin())
        demand.request();assertTrue(demand.begin())
        assertFalse(demand.begin())
    }
}
