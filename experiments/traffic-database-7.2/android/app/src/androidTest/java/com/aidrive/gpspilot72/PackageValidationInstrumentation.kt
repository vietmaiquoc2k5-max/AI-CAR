package com.aidrive.gpspilot72

import android.app.Activity
import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Real SQLite/import I/O on emulator; no synthetic position or road evidence. */
class PackageValidationInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val result = JSONObject().put("evidence", "Emulator package I/O; not GNSS field validation")
        try {
            check(Build.SUPPORTED_ABIS.first() == "x86_64") { "Emulator test only" }
            val ctx = targetContext
            val original = PackageStore.bundled(ctx)
            check(original.getString("region") == "hcm")
            val trips = File(ctx.filesDir, "trips")
            val before = trips.listFiles().orEmpty().associate { it.name to RoadDatabase.sha(it) }
            RoadDatabase.open(ctx, original).use { check(it.startup.getBoolean("rtree_loaded")) }
            val originalFile = PackageStore.databaseFile(ctx, original)
            val originalHash = RoadDatabase.sha(originalFile)
            fun malformed(meta: JSONObject): ByteArrayInputStream {
                val bytes = ByteArrayOutputStream()
                ZipOutputStream(bytes).use {
                    it.putNextEntry(ZipEntry("manifest.json")); it.write(meta.toString().toByteArray()); it.closeEntry()
                    it.putNextEntry(ZipEntry("traffic.sqlite")); it.write(ByteArray(4096)); it.closeEntry()
                }
                return ByteArrayInputStream(bytes.toByteArray())
            }
            val badHash = JSONObject(original.toString()).put("bytes", 4096).put("sha256", "0".repeat(64))
            check(runCatching { PackageStore.importZip(ctx, malformed(badHash)).close() }.isFailure)
            result.put("invalid_checksum_rejected", true)
            val badSchema = JSONObject(badHash.toString()).put("schema_version", 999)
            check(runCatching { PackageStore.importZip(ctx, malformed(badSchema)).close() }.isFailure)
            result.put("invalid_schema_rejected", true)
            val alternate = File(ctx.getExternalFilesDir(null), "khanhhoa-pilot72.zip")
            alternate.inputStream().use { input ->
                PackageStore.importZip(ctx, input).use { db ->
                    check(db.metadata.getString("region") == "khanhhoa" && db.startup.getLong("roads_indexed") == 40451L)
                    PackageStore.remember(ctx, db.metadata)
                }
            }
            RoadDatabase.open(ctx).use { check(it.metadata.getString("region") == "khanhhoa") }
            RoadDatabase.open(ctx, original).use { PackageStore.remember(ctx, it.metadata) }
            RoadDatabase.open(ctx).use { check(it.metadata.getString("region") == "hcm") }
            check(RoadDatabase.sha(originalFile) == originalHash)
            check(trips.listFiles().orEmpty().associate { it.name to RoadDatabase.sha(it) } == before)
            result.put("hcm_khanhhoa_hcm_roundtrip", true).put("original_database_preserved", true)
                .put("existing_trip_files_preserved", true).put("rtree_on_both_packages", true)
                .put("status", "passed").put("assertion_groups", 6)
            File(ctx.getExternalFilesDir(null), "package-tests.json").writeText(result.toString(2))
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", result.toString(2)) })
        } catch (error: Throwable) {
            result.put("status", "failed").put("error", error.toString())
            File(targetContext.getExternalFilesDir(null), "package-tests.json").writeText(result.toString(2))
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", result.toString(2)) })
        }
    }
}
