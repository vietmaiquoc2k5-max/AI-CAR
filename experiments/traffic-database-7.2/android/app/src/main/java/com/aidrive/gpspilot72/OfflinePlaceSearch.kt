package com.aidrive.gpspilot72

import org.sqlite.database.sqlite.SQLiteDatabase
import java.io.File

data class PlaceResult(val name: String, val kind: String, val longitude: Double, val latitude: Double, val osmId: String)

/** Read-only optional index from real OSM map geometry. Always call off the UI thread. */
object OfflinePlaceSearch {
    private fun open(file: File): SQLiteDatabase {
        System.loadLibrary("sqliteX")
        return SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
    }
    fun verify(file: File, expectedRows: Long) {
        require(expectedRows in 1..5_000_000)
        open(file).use { db ->
            db.rawQuery("PRAGMA user_version", null).use { check(it.moveToFirst() && it.getInt(0) == 1) }
            db.rawQuery("PRAGMA quick_check", null).use { check(it.moveToFirst() && it.getString(0) == "ok") }
            db.rawQuery("SELECT count(*) FROM places", null).use { check(it.moveToFirst() && it.getLong(0) == expectedRows) }
            // Actually invokes native FTS5, beyond checking a build flag.
            db.rawQuery("SELECT name FROM places WHERE places MATCH ? LIMIT 1", arrayOf("\"nguyen\"*")).use { it.moveToFirst() }
        }
    }
    fun search(folder: File, query: String): List<PlaceResult> {
        val expression = SearchText.matchQuery(query)
        if (expression.isBlank()) return emptyList()
        return open(File(folder, "search.sqlite")).use { db ->
            db.rawQuery("SELECT name,kind,lon,lat,osm_id FROM places WHERE places MATCH ? ORDER BY rank LIMIT 200", arrayOf(expression)).use { cursor ->
                val seen = mutableSetOf<String>()
                buildList {
                    while (cursor.moveToNext() && size < 30) {
                        val name = cursor.getString(0); val kind = cursor.getString(1)
                        val lon = cursor.getDouble(2); val lat = cursor.getDouble(3)
                        if (!lon.isFinite() || !lat.isFinite() || lon !in -180.0..180.0 || lat !in -85.0..85.0) continue
                        val key = "$name|$kind|${(lon * 100).toInt()}|${(lat * 100).toInt()}"
                        if (seen.add(key)) add(PlaceResult(name, kind, lon, lat, cursor.getString(4)))
                    }
                }
            }
        }
    }
}
