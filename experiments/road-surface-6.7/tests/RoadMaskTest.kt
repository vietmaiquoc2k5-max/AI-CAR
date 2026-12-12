package com.aidrive.assist.road

import org.junit.Assert.*
import org.junit.Test

/** Synthetic logic contracts, never segmentation accuracy evidence. */
class RoadMaskTest {
    @Test fun reusableMaskIsCompletelyOverwrittenAndWrongSizeRejected() {
        val g=MaskGeometry(2,1,MaskCrop(0,0,2,1),2,1)
        val reuse=byteArrayOf(9,9)
        assertSame(reuse,RoadMaskDecoder.decode(floatArrayOf(2f,0f,0f,3f),2,1,g,reuse))
        assertArrayEquals(byteArrayOf(0,1),reuse)
        RoadMaskDecoder.decode(floatArrayOf(0f,4f,1f,0f),2,1,g,reuse)
        assertArrayEquals(byteArrayOf(1,0),reuse)
        assertThrows(IllegalArgumentException::class.java) {
            RoadMaskDecoder.decode(floatArrayOf(0f,0f,0f,0f),2,1,g,ByteArray(1))
        }
    }
    @Test fun binaryRoadAndBackgroundRemainDistinct() {
        val raw=floatArrayOf(2f,0f,2f,0f,0f,3f,0f,3f)
        assertArrayEquals(byteArrayOf(0,1,0,1),RoadMaskDecoder.decode(raw,2,1,MaskGeometry(2,2,MaskCrop(0,0,2,2),2,2)))
    }
    @Test fun semanticRoadIsClassZeroNotEveryForegroundClass() {
        val raw=floatArrayOf(3f,0f,0f,1f,0f,2f)
        assertArrayEquals(byteArrayOf(1,0),RoadMaskDecoder.decode(raw,3,0,MaskGeometry(2,1,MaskCrop(0,0,2,1),2,1)))
    }
    @Test fun nonFiniteAndWrongShapeReturnUnknownNotEmptyPrediction() {
        val g=MaskGeometry(2,1,MaskCrop(0,0,2,1),2,1)
        assertNull(RoadMaskDecoder.decode(floatArrayOf(0f),2,1,g))
        assertNull(RoadMaskDecoder.decode(floatArrayOf(0f,0f,Float.NaN,1f),2,1,g))
    }
    @Test fun letterboxPaddingIsDiscarded() {
        val raw=floatArrayOf(0f,5f,5f,0f,9f,0f,0f,9f)
        assertArrayEquals(byteArrayOf(0,0),RoadMaskDecoder.decode(raw,2,1,MaskGeometry(1,4,MaskCrop(0,1,1,2),1,2)))
    }
    @Test fun logitsAreResizedBeforeArgmaxAndTiePrefersLowerClass() {
        val g=MaskGeometry(2,1,MaskCrop(0,0,2,1),3,1)
        val raw=floatArrayOf(1f,0f,0f,1f)
        assertArrayEquals(byteArrayOf(0,0,1),RoadMaskDecoder.decode(raw,2,1,g))
    }
    @Test fun malformedGeometryCannotPublish() {
        assertThrows(IllegalArgumentException::class.java) {MaskGeometry(10,10,MaskCrop(-1,0,10,10),10,10)}
    }
    @Test fun sourceSessionSeekAndAgeAreRequired() {
        val gate=MaskPublicationGate();gate.reset("video:hash",1)
        val s=MaskStamp("video:hash",1,100,0)
        assertTrue(gate.accept(s,1500));assertFalse(gate.accept(s.copy(sourceMs=101),1501))
        assertFalse(gate.accept(s.copy(source="camera"),1));assertFalse(gate.accept(s.copy(session=2),1))
        assertFalse(gate.accept(s.copy(sourceMs=99),1))
        gate.reset("video:hash",2);assertTrue(gate.accept(s.copy(session=2,sourceMs=0),1))
    }
    @Test fun futureTimestampRejected() {
        val gate=MaskPublicationGate();gate.reset("camera",1)
        assertFalse(gate.accept(MaskStamp("camera",1,1,2),1))
    }
    @Test fun workerBusyAndRatePreventUnboundedQueue() {
        val gate=RoadFrameGate();assertTrue(gate.acquire(0));assertFalse(gate.acquire(1000));gate.release()
        assertFalse(gate.acquire(999));assertTrue(gate.acquire(1000));gate.release()
    }
}
