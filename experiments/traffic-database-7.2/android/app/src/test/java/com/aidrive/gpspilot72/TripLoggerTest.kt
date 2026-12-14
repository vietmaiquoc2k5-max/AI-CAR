package com.aidrive.gpspilot72

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TripLoggerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun explicitStartAndStopPreserveExistingLogs() {
        val folder = temporary.newFolder()
        val previous = java.io.File(folder, "previous.csv").apply { writeText("preserve") }
        val logger = TripLogger(folder)
        logger.record(mapOf("road_name" to "unit fixture"))
        assertEquals(1, folder.listFiles()!!.size)
        assertFalse(logger.active)
        val first = logger.start()
        logger.record(mapOf("road_name" to "fixture, \"quoted\""))
        assertEquals(1, logger.fixCount)
        logger.stop("app_background")
        assertFalse(logger.active)
        assertEquals(4, first.readLines().size)
        assertTrue(first.readText().contains("\"fixture, \"\"quoted\"\"\""))
        assertTrue(first.readText().contains("app_background"))
        val bytes = first.readBytes()
        logger.record(emptyMap())
        val second = logger.start()
        logger.stop("user_stop")
        assertNotEquals(first, second)
        assertArrayEquals(bytes, first.readBytes())
        assertEquals("preserve", previous.readText())
        assertEquals(0, logger.fixCount)
    }

    @Test(expected = IllegalStateException::class) fun doubleStartIsRejected() {
        val logger = TripLogger(temporary.newFolder())
        try { logger.start(); logger.start() } finally { logger.stop("test_cleanup") }
    }
}
