package com.aidrive.gpspilot72

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/** Separate map storage: never writes to traffic databases or trips. Call only on a worker. */
class MapPackageStore(private val context: Context) {
    private val root = File(context.filesDir, "map-packages").apply { mkdirs() }
    data class Installed(val folder: File, val meta: JSONObject) {
        val name: String get() = meta.getString("display_name")
        val key: String get() = folder.name
        fun contains(lon: Double, lat: Double): Boolean {
            val b = meta.getJSONArray("bbox")
            return lon in b.getDouble(0)..b.getDouble(2) && lat in b.getDouble(1)..b.getDouble(3)
        }
    }
    fun available(): List<Installed> = root.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith("pending-") }.mapNotNull { folder ->
        runCatching { Installed(folder, JSONObject(File(folder, "manifest.json").readText()).also(::validate)) }.getOrNull()
    }
    fun selected(): Installed? {
        val key = context.getSharedPreferences("hybrid", 0).getString("map_package", null)
        val all = available()
        return all.firstOrNull { it.key == key } ?: all.firstOrNull()
    }
    fun activate(pack: Installed) {
        writeSelection(pack, true)
    }
    private fun writeSelection(pack: Installed, userSelected: Boolean) {
        check(pack.folder.parentFile == root && pack.folder.isDirectory)
        check(context.getSharedPreferences("hybrid", 0).edit().putString("map_package", pack.key).putBoolean("map_package_user_selected",userSelected).commit())
    }
    fun remove(pack: Installed) {
        require(pack.folder.canonicalFile.parentFile == root.canonicalFile)
        check(pack.folder.deleteRecursively())
    }
    private fun validate(meta: JSONObject) {
        require(meta.getInt("schema_version") == 73 && meta.getString("type") == "map")
        require(meta.getString("region").matches(Regex("[a-z0-9_-]{1,40}")))
        require(meta.getString("version").matches(Regex("[a-zA-Z0-9_.-]{1,60}")))
        require(meta.getString("display_name").length in 1..120)
        require(meta.getString("license").contains("ODbL"))
        java.time.Instant.parse(meta.getString("updated_utc"))
        java.time.Instant.parse(meta.getString("source_snapshot_utc"))
        if (meta.has("admin_code")) require(meta.getString("admin_code") in RegionCatalogue.provinces)
        require(meta.getString("source").isNotBlank())
        val box = meta.getJSONArray("bbox")
        require(box.length() == 4 && box.getDouble(0) < box.getDouble(2) && box.getDouble(1) < box.getDouble(3))
        require(box.getDouble(0) >= -180 && box.getDouble(2) <= 180 && box.getDouble(1) >= -85 && box.getDouble(3) <= 85)
        require(meta.getInt("minzoom") in 0..16 && meta.getInt("maxzoom") in meta.getInt("minzoom")..16)
        require(meta.getLong("bytes") in 1..500L * 1024 * 1024)
        require(meta.getJSONObject("files").length() in 1..20_000)
        if (meta.getJSONObject("files").has("search.sqlite")) {
            require(meta.getInt("search_schema_version") == 1 && meta.getLong("search_rows") in 1..5_000_000)
        }
    }
    fun importZip(input: InputStream): Installed {
        val staging = File(root, "pending-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val seen = mutableSetOf<String>(); var total = 0L
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    require(!entry.isDirectory && seen.add(name) && seen.size <= 20_001)
                    require(name == "manifest.json" || name == "LICENSE-Noto.txt" || name == "search.sqlite" || name.matches(Regex("tiles/[0-9]{1,2}/[0-9]+/[0-9]+\\.pbf")) || name.matches(Regex("glyphs/Noto Sans Regular/[0-9]+-[0-9]+\\.pbf")))
                    val target = File(staging, name)
                    require(target.canonicalPath.startsWith(staging.canonicalPath + File.separator))
                    target.parentFile!!.mkdirs()
                    FileOutputStream(target).use { output ->
                        val buffer = ByteArray(64 * 1024); var fileBytes = 0L
                        while (true) {
                            val n = zip.read(buffer); if (n < 0) break
                            total += n; fileBytes += n
                            val limit = when (name) { "manifest.json" -> 4L * 1024 * 1024; "search.sqlite" -> 128L * 1024 * 1024; else -> 8L * 1024 * 1024 }
                            require(total <= 505L * 1024 * 1024 && fileBytes <= limit)
                            output.write(buffer, 0, n)
                        }
                        output.fd.sync()
                    }
                }
            }
            val meta = JSONObject(File(staging, "manifest.json").readText()).also(::validate)
            val files = meta.getJSONObject("files")
            require(seen == files.keys().asSequence().toSet() + "manifest.json")
            var bytes = 0L
            for (name in files.keys()) {
                val expected = files.getJSONObject(name); val file = File(staging, name)
                require(file.length() == expected.getLong("bytes"))
                require(expected.getString("sha256").matches(Regex("[a-f0-9]{64}")))
                require(RoadDatabase.sha(file) == expected.getString("sha256")) { "Checksum mismatch" }
                bytes += file.length()
            }
            require(bytes == meta.getLong("bytes"))
            if (files.has("search.sqlite")) OfflinePlaceSearch.verify(File(staging,"search.sqlite"),meta.getLong("search_rows"))
            val digest = RoadDatabase.sha(File(staging, "manifest.json")).take(16)
            val target = File(root, "${meta.getString("region")}-${meta.getString("version")}-$digest")
            if (target.exists()) {
                // Revalidate old copy before accepting an identical reimport.
                for (name in files.keys()) require(RoadDatabase.sha(File(target, name)) == files.getJSONObject(name).getString("sha256"))
            } else check(staging.renameTo(target))
            return Installed(target, meta)
        } finally { if (staging.exists()) staging.deleteRecursively() }
    }
    fun installBundled(): Installed? {
        val previous = selected()
        val userSelected = context.getSharedPreferences("hybrid",0).getBoolean("map_package_user_selected",false)
        val bundled = context.assets.open("map-pilot.zip").use { importZip(it) }
        return if (previous == null || !userSelected) bundled.also { writeSelection(it,false) } else previous
    }
}
