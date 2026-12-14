package com.aidrive.gpspilot72

import android.content.Context
import android.util.LruCache
import org.json.JSONObject
import org.sqlite.database.sqlite.SQLiteDatabase
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.InflaterInputStream
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

class RoadDatabase private constructor(
    private val db: SQLiteDatabase,
    val metadata: JSONObject,
    val startup: JSONObject
) : AutoCloseable {
    private data class Road(
        val id: Long,
        val name: String?,
        val ref: String?,
        val oneway: String?,
        val level: String,
        val core: Boolean,
        val coordinates: DoubleArray,
        val tags: Map<String, String>
    )

    private val cache = LruCache<Long, Road>(256)

    fun nearby(lon: Double, lat: Double, radius: Double, table: String): List<Long> {
        require(table == "road" || table == "feature")
        val dy = radius / 111320
        val dx = dy / cos(Math.toRadians(lat))
        val args = arrayOf(lon + dx, lon - dx, lat + dy, lat - dy).map { it.toString() }.toTypedArray()
        return db.rawQuery(
            "SELECT id FROM ${table}_index WHERE min_lon<=? AND max_lon>=? AND min_lat<=? AND max_lat>=?",
            args
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) }
        }
    }

    private fun road(id: Long): Road? {
        cache.get(id)?.let { return it }
        return db.rawQuery(
            "SELECT name,ref,oneway,layer,bridge,tunnel,core,geom,rules FROM roads WHERE id=?",
            arrayOf(id.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            fun text(column: Int): String? = if (cursor.isNull(column)) null else cursor.getString(column)
            val raw = ByteBuffer.wrap(inflate(cursor.getBlob(7))).order(ByteOrder.LITTLE_ENDIAN)
            val count = raw.int
            require(count in 2..100_000 && raw.remaining() == count * 16) { "Invalid geometry payload" }
            val xy = DoubleArray(count * 2) { raw.double }
            val objectTags = JSONObject(inflate(cursor.getBlob(8)).toString(Charsets.UTF_8))
            val tags = objectTags.keys().asSequence().associateWith { objectTags.getString(it) }
            val bridge = text(4)?.takeUnless { it == "no" } != null
            val tunnel = text(5)?.takeUnless { it == "no" } != null
            Road(
                id, text(0), text(1), text(2),
                "${text(3) ?: "0"}|bridge=$bridge|tunnel=$tunnel",
                cursor.getInt(6) == 1, xy, tags
            ).also { cache.put(id, it) }
        }
    }

    fun candidates(lon: Double, lat: Double, course: Double): List<RoadHit> {
        require(lon.isFinite() && lat.isFinite() && course.isFinite())
        require(lon in -180.0..180.0 && lat in -90.0..90.0)
        val scale = cos(Math.toRadians(lat))
        return nearby(lon, lat, 50.0, "road").mapNotNull { id ->
            val road = road(id) ?: return@mapNotNull null
            var distance = Double.POSITIVE_INFINITY
            var bearing = 0.0
            val xy = road.coordinates
            for (i in 0 until xy.size - 2 step 2) {
                val ax = (xy[i] - lon) * 111320 * scale
                val ay = (xy[i + 1] - lat) * 111320
                val bx = (xy[i + 2] - lon) * 111320 * scale
                val by = (xy[i + 3] - lat) * 111320
                val dx = bx - ax
                val dy = by - ay
                val denominator = dx * dx + dy * dy
                if (denominator == 0.0) continue
                val t = (-(ax * dx + ay * dy) / denominator).coerceIn(0.0, 1.0)
                val d = hypot(ax + t * dx, ay + t * dy)
                if (d < distance) {
                    distance = d
                    bearing = (Math.toDegrees(atan2(
                        (xy[i + 2] - xy[i]) * cos(Math.toRadians((xy[i + 1] + xy[i + 3]) / 2)),
                        xy[i + 3] - xy[i + 1]
                    )) + 360) % 360
                }
            }
            if (distance > 50) return@mapNotNull null
            val conditional = "oneway:conditional" in road.tags ||
                (road.oneway != null && road.oneway !in setOf("yes", "1", "true", "-1", "no", "0", "false"))
            val forwardError = PilotPolicy.headingDifference(course, bearing)
            val backwardError = PilotPolicy.headingDifference(course, (bearing + 180) % 360)
            val oneForward = road.oneway in setOf("yes", "1", "true") ||
                (road.oneway == null && road.tags["junction"] == "roundabout")
            val error = when {
                conditional -> minOf(forwardError, backwardError)
                road.oneway == "-1" -> backwardError
                oneForward -> forwardError
                else -> minOf(forwardError, backwardError)
            }
            RoadHit(id, road.name, road.ref, distance, error, forwardError <= backwardError,
                road.core, road.level, conditional, road.tags)
        }.sortedWith(compareBy<RoadHit> { it.distanceMeters + .2 * it.headingError }.thenBy { it.id })
    }

    fun match(lon: Double, lat: Double, fix: FixQuality): RoadResult {
        PilotPolicy.matchingBlocker(fix)?.let { return RoadResult(reason = it) }
        val start = System.nanoTime()
        val all = candidates(lon, lat, fix.bearingDegrees!!.toDouble())
        val best = all.firstOrNull { it.headingError <= 45 }
        val millis = (System.nanoTime() - start) / 1e6
        if (best == null) return RoadResult(reason = "Không có đoạn đường phù hợp trong gói", queryMillis = millis)
        if (PilotPolicy.ambiguous(best, all, fix.accuracyMeters!!)) {
            return RoadResult(reason = "Đoạn đường hoặc hướng lưu thông còn mơ hồ", queryMillis = millis, candidateCount = all.size)
        }
        val limit = PilotPolicy.osmLimit(best.tags, best.forward)
        return RoadResult(best, limit,
            if (limit == null) "Khớp đường; chưa có giới hạn OSM áp dụng rõ ràng" else "Khớp đường • giới hạn từ tag OSM",
            millis, all.size)
    }

    override fun close() { cache.evictAll(); db.close() }

    companion object {
        private fun inflate(bytes: ByteArray): ByteArray =
            InflaterInputStream(ByteArrayInputStream(bytes)).use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(output.size() + n <= 8 * 1024 * 1024) { "Unexpected expanded payload" }
                    output.write(buffer, 0, n)
                }
                output.toByteArray()
            }

        fun sha(file: File): String = file.inputStream().use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(1024 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
            digest.digest().joinToString("") { "%02x".format(it) }
        }

        @Synchronized fun open(context: Context, requested: JSONObject? = null): RoadDatabase {
            System.loadLibrary("sqliteX")
            val metadata = requested ?: PackageStore.selected(context)
            PackageStore.validate(metadata)
            val expected = metadata.getString("sha256")
            val target = PackageStore.databaseFile(context, metadata)
            val folder = target.parentFile!!
            require(!target.exists() || sha(target) == expected) { "Existing damaged package preserved; choose another version" }
            if (!target.exists()) {
                require(expected == PackageStore.bundled(context).getString("sha256")) { "Selected package missing" }
                val pending = File.createTempFile("database-", ".pending", folder)
                FileOutputStream(pending).use { out ->
                    context.assets.open("traffic.sqlite").use { it.copyTo(out, 1024 * 1024) }
                    out.fd.sync()
                }
                require(pending.length() == metadata.getLong("bytes") && sha(pending) == expected) { "Database checksum mismatch" }
                require(pending.renameTo(target)) { "Cannot activate database copy" }
            }
            require(sha(target) == expected)
            val db = SQLiteDatabase.openDatabase(target.absolutePath, null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
            val info = JSONObject().put("region", metadata.getString("region")).put("display_name", metadata.getString("display_name"))
                .put("database_sha256", expected).put("database_bytes", target.length())
            try {
                db.rawQuery("SELECT sqlite_version(),sqlite_compileoption_used('ENABLE_RTREE')", null).use {
                    require(it.moveToFirst() && it.getInt(1) == 1) { "RTree unavailable" }
                    info.put("sqlite_version", it.getString(0)).put("rtree_compile_option", it.getInt(1))
                }
                db.rawQuery("PRAGMA quick_check", null).use { require(it.moveToFirst() && it.getString(0) == "ok") }
                db.rawQuery("PRAGMA user_version", null).use { require(it.moveToFirst() && it.getInt(0) == 71) }
                db.rawQuery("SELECT value FROM metadata WHERE key='region'", null).use {
                    require(it.moveToFirst() && org.json.JSONTokener(it.getString(0)).nextValue() == metadata.getString("region"))
                }
                db.rawQuery("SELECT count(*) FROM road_index", null).use { it.moveToFirst(); info.put("roads_indexed", it.getLong(0)); require(it.getLong(0) == metadata.getLong("roads")) }
                info.put("rtree_loaded", true).put("read_only", true)
                return RoadDatabase(db, metadata, info)
            } catch (error: Throwable) { db.close(); throw error }
        }
    }
}
