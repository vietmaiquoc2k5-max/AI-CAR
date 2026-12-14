package com.aidrive.assist.ai

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class SignYuvSnapshotTest {
    @Test fun snapshotOwnsDirectBytesAndPreservesBufferPositionAndStride() {
        val source = ByteBuffer.allocateDirect(24)
        for (i in 0 until 24) source.put(i, i.toByte())
        source.position(3); source.limit(21)
        val plane = SignPlaneCache().copy(source, rowStride = 6, pixelStride = 2)
        assertEquals(3, source.position())
        assertEquals(21, source.limit())
        for (y in 0 until 2) for (x in 0 until 3) {
            val offset = y * 6 + x * 2
            assertEquals(source.get(3 + offset), plane.bytes[offset])
        }
        source.put(3, 99.toByte())
        assertEquals(3.toByte(), plane.bytes[0]) // ImageProxy storage can now be released/reused.
    }
}
