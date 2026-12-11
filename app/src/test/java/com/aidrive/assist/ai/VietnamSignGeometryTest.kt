package com.aidrive.assist.ai

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class VietnamSignGeometryTest {
    private fun put(raw: FloatArray, anchor: Int, id: Int, score: Float = 0.9f) {
        raw[anchor] = 320f; raw[8400+anchor] = 320f
        raw[16800+anchor] = 100f; raw[25200+anchor] = 100f
        raw[(4+id)*8400+anchor] = score
    }

    @Test fun decoderPreservesAll82ClassIdsWithoutObjectnessChannel() {
        val tensor = FloatArray(86*8400)
        for (id in 0 until 82) put(tensor,id,id)
        val boxes = VietnamSignGeometry.decode(tensor,SignLetterbox(640,640),0.25f,0.45f)
        assertEquals((0 until 82).toSet(),boxes.map {it.classId}.toSet())
    }

    @Test fun nmsSuppressesOnlySameClassAndConfidenceIsConfigurable() {
        val tensor = FloatArray(86*8400)
        put(tensor,0,64); put(tensor,1,64,0.8f); put(tensor,2,0,0.7f)
        assertEquals(2,VietnamSignGeometry.decode(tensor,SignLetterbox(640,640),0.25f,0.45f).size)
        assertEquals(1,VietnamSignGeometry.decode(tensor,SignLetterbox(640,640),0.85f,0.45f).size)
    }

    @Test fun emptyNonfiniteAndMalformedCandidatesDoNotBecomeBoxes() {
        val tensor = FloatArray(86*8400)
        assertTrue(VietnamSignGeometry.decode(tensor,SignLetterbox(1920,1080),0.25f,0.45f).isEmpty())
        put(tensor,0,0,Float.NaN); put(tensor,1,64); tensor[1]=Float.POSITIVE_INFINITY
        put(tensor,2,2); tensor[16800+2]=-1f
        assertTrue(VietnamSignGeometry.decode(tensor,SignLetterbox(1920,1080),0.25f,0.45f).isEmpty())
    }

    @Test fun letterboxRestoresWideFrameCoordinates() {
        val tensor = FloatArray(86*8400)
        put(tensor,0,64)
        val box = VietnamSignGeometry.decode(tensor,SignLetterbox(1920,1080),0.25f,0.45f).single()
        assertEquals(810f,box.left,0.001f); assertEquals(390f,box.top,0.001f)
        assertEquals(1110f,box.right,0.001f); assertEquals(690f,box.bottom,0.001f)
    }

    @Test fun inverseRotationsPreserveSourceCoordinates() {
        assertEquals(20f to 30f,VietnamSignGeometry.rawPoint(20f,30f,640,480,0))
        assertEquals(30f to 460f,VietnamSignGeometry.rawPoint(20f,30f,640,480,90))
        assertEquals(620f to 450f,VietnamSignGeometry.rawPoint(20f,30f,640,480,180))
        assertEquals(610f to 20f,VietnamSignGeometry.rawPoint(20f,30f,640,480,270))
    }

    @Test fun freshnessRejectsExpiredFutureSeekAndPreviousSessionResults() {
        assertTrue(VietnamSignFreshness.accepts(100,1600,1,1,1000,2500))
        assertFalse(VietnamSignFreshness.accepts(100,1601,1,1))
        assertFalse(VietnamSignFreshness.accepts(100,99,1,1))
        assertFalse(VietnamSignFreshness.accepts(100,101,1,2))
        assertFalse(VietnamSignFreshness.accepts(100,101,1,1,1000,999))
        assertFalse(VietnamSignFreshness.accepts(100,101,1,1,1000,2501))
    }

    @Test fun bundledMetadataMatchesReviewed82ClassBytes() {
        val bytes = File(System.getProperty("vietnam.sign.metadata")).readBytes()
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {"%02x".format(it)}
        assertEquals("f3c073d88d6c8845a8c797cedb1197f129cf1bb114e8d710f6f9d39d74a219ae",sha)
        val ids = Regex("\"id\"\\s*:\\s*(\\d+)").findAll(bytes.toString(Charsets.UTF_8)).map {it.groupValues[1].toInt()}.toList()
        assertEquals((0 until 82).toList(),ids)
    }
}
