package com.aidrive.gpspilot72

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.time.Instant
import java.util.zip.ZipInputStream

/** Local user-selected packages. Checksums detect corruption, not publisher identity. */
object PackageStore {
    private const val maximumBytes = 500L * 1024 * 1024
    private fun manifests(context: Context) = File(context.filesDir, "packages").apply { mkdirs() }
    fun bundled(context: Context) = JSONObject(context.assets.open("database.json").bufferedReader().use { it.readText() })
    fun validate(meta: JSONObject) {
        require(meta.getString("region").matches(Regex("[a-z0-9_-]{1,40}")))
        require(meta.getString("sha256").matches(Regex("[a-f0-9]{64}")))
        require(meta.getString("display_name").length in 1..80)
        require(meta.getInt("schema_version") == 71 && meta.getLong("roads") in 1..5_000_000)
        require(meta.getLong("bytes") in 4096..maximumBytes)
        require(meta.getString("license").contains("ODbL"))
        Instant.parse(meta.getString("source_snapshot_utc"))
    }
    private fun key(meta: JSONObject) = meta.getString("region") + "-" + meta.getString("sha256")
    fun databaseFile(context: Context, meta: JSONObject): File {
        validate(meta)
        return File(File(context.filesDir, "databases").apply { mkdirs() }, key(meta) + ".sqlite")
    }
    fun available(context: Context): List<JSONObject> {
        val local = manifests(context).listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull {
            runCatching { JSONObject(it.readText(Charsets.UTF_8)).also(::validate) }.getOrNull()
        }
        return (listOf(bundled(context)) + local).distinctBy { key(it) }
    }
    fun selected(context: Context): JSONObject {
        val selected = context.getSharedPreferences("packages", Context.MODE_PRIVATE).getString("active", null)
        return available(context).firstOrNull { key(it) == selected } ?: bundled(context)
    }
    fun remember(context: Context, meta: JSONObject) {
        validate(meta)
        val target = File(manifests(context), key(meta) + ".json")
        if (!target.exists()) {
            val pending = File.createTempFile("manifest-", ".pending", manifests(context))
            FileOutputStream(pending).use { it.write(meta.toString().toByteArray(Charsets.UTF_8)); it.fd.sync() }
            require(pending.renameTo(target))
        }
        check(context.getSharedPreferences("packages", Context.MODE_PRIVATE).edit().putString("active", key(meta)).commit())
    }
    fun importZip(context: Context, input: InputStream): RoadDatabase {
        val pending = File.createTempFile("package-", ".pending", File(context.filesDir, "databases").apply { mkdirs() })
        try {
            var meta: JSONObject? = null
            var gotDatabase = false
            var count = 0
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(++count <= 2 && !entry.isDirectory) { "Only manifest.json and traffic.sqlite accepted" }
                    when (entry.name) {
                        "manifest.json" -> {
                            require(meta == null)
                            val bytes = java.io.ByteArrayOutputStream(); val buffer = ByteArray(4096)
                            while (true) {
                                val n = zip.read(buffer); if (n < 0) break
                                require(bytes.size() + n <= 65536) { "Manifest too large" }; bytes.write(buffer, 0, n)
                            }
                            meta = JSONObject(bytes.toByteArray().toString(Charsets.UTF_8)).also(::validate)
                        }
                        "traffic.sqlite" -> {
                            require(!gotDatabase); gotDatabase = true
                            FileOutputStream(pending).use { out ->
                                val buffer = ByteArray(1024 * 1024); var total = 0L
                                while (true) {
                                    val n = zip.read(buffer); if (n < 0) break
                                    total += n; require(total <= maximumBytes) { "Package too large" }; out.write(buffer, 0, n)
                                }
                                out.fd.sync()
                            }
                        }
                        else -> error("Unexpected ZIP entry")
                    }
                    zip.closeEntry()
                }
            }
            val manifest = requireNotNull(meta)
            require(gotDatabase && pending.length() == manifest.getLong("bytes"))
            require(RoadDatabase.sha(pending) == manifest.getString("sha256")) { "Checksum mismatch" }
            val target = databaseFile(context, manifest)
            if (target.exists()) {
                require(RoadDatabase.sha(target) == manifest.getString("sha256")) { "Existing file differs; preserved" }
            } else require(pending.renameTo(target))
            return RoadDatabase.open(context, manifest)
        } finally {
            // Only this call's temporary file is removed; installed DBs/trips are preserved.
            if (pending.exists()) pending.delete()
        }
    }
}
