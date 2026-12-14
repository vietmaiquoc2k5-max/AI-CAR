package com.aidrive.gpspilot72

import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.time.Instant
import java.util.UUID

/** Called only by the serial worker; no automatic start or background collection. */
class TripLogger(private val folder: File) {
    private var stream: FileOutputStream? = null
    @Volatile private var writer: BufferedWriter? = null
    @Volatile var lastFile: File? = folder.listFiles()?.filter { it.extension == "csv" }?.maxByOrNull { it.lastModified() }
        private set
    @Volatile var fixCount = 0
        private set
    val active: Boolean get() = writer != null

    fun start(): File {
        check(!active) { "Recording already active" }
        check(folder.exists() || folder.mkdirs())
        val file = File(folder, "trip-${Instant.now().toString().replace(':', '-')}-${UUID.randomUUID().toString().take(8)}.csv")
        check(file.createNewFile()) { "Refusing to overwrite a trip" }
        stream = FileOutputStream(file, true)
        writer = BufferedWriter(OutputStreamWriter(stream!!, Charsets.UTF_8))
        lastFile = file
        fixCount = 0
        writer!!.write(header.joinToString(",")); writer!!.newLine()
        write(mapOf("event" to "start", "utc" to Instant.now().toString()))
        return file
    }

    fun record(fields: Map<String, String>) {
        if (!active) return
        write(fields + ("event" to "fix"))
        fixCount++
    }

    fun stop(reason: String) {
        if (!active) return
        val closing = writer
        try {
            write(mapOf("event" to "stop", "utc" to Instant.now().toString(), "match_status" to reason))
            writer!!.flush(); stream!!.fd.sync()
        } finally {
            writer = null; stream = null; closing?.close()
        }
    }

    private fun write(fields: Map<String, String>) {
        val out = writer ?: return
        out.write(header.joinToString(",") { quote(fields[it].orEmpty()) })
        out.newLine(); out.flush()
    }

    companion object {
        val header = listOf("event", "utc", "elapsed_realtime_ns", "latitude", "longitude", "accuracy_m",
            "speed_mps", "speed_accuracy_mps", "bearing_deg", "bearing_accuracy_deg", "provider", "is_mock",
            "fix_age_ms", "road_id", "road_name", "match_status", "osm_maxspeed_kmh", "osm_tag_key",
            "osm_snapshot_utc", "query_ms")
        fun quote(text: String): String = "\"${text.replace("\"", "\"\"")}\""
    }
}
