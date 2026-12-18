package dev.directions.offline

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.directions.data.LatLon
import dev.directions.data.Place
import org.json.JSONObject
import kotlin.math.cos

/** Local store of Overture Places for downloaded areas; searched when offline or to supplement OSM results. */
class PoiDb(context: Context) : SQLiteOpenHelper(context, "poi.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE poi(id INTEGER PRIMARY KEY, region TEXT NOT NULL, name TEXT NOT NULL, name_lc TEXT NOT NULL, " +
                "cat TEXT, cat_lc TEXT, addr TEXT, lat REAL NOT NULL, lon REAL NOT NULL)"
        )
        db.execSQL("CREATE INDEX poi_region ON poi(region)")
        db.execSQL("CREATE INDEX poi_lat ON poi(lat)")
    }

    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) = Unit

    fun count(region: String): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM poi WHERE region=?", arrayOf(region)).use { it.moveToFirst(); it.getInt(0) }

    fun deleteRegion(region: String) {
        writableDatabase.delete("poi", "region=?", arrayOf(region))
    }

    /** Decodes an Overture places tile and inserts qualifying places. Returns the number inserted. */
    fun insertTile(region: String, tileX: Int, tileY: Int, z: Int, mvt: ByteArray): Int {
        val layer = Mvt.decode(mvt, "place").firstOrNull() ?: return 0
        var n = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (f in layer.features) {
                val p = f.props
                val status = p["operating_status"] as? String
                if (status != null && status != "open") continue
                val conf = (p["confidence"] as? Double) ?: 0.0
                if (conf < MIN_CONFIDENCE) continue
                val name = (p["@name"] as? String)
                    ?: runCatching { JSONObject(p["names"] as String).getString("primary") }.getOrNull()
                    ?: continue
                val cat = runCatching { JSONObject(p["taxonomy"] as String).getString("primary") }.getOrNull()
                    ?: (p["basic_category"] as? String)
                val addr = runCatching {
                    val a = org.json.JSONArray(p["addresses"] as String).getJSONObject(0)
                    listOf(a.optString("freeform"), a.optString("locality"), a.optString("region"))
                        .filter { it.isNotBlank() }.joinToString(", ")
                }.getOrNull()
                val lon = Pmtiles.xToLon(tileX + f.x.toDouble() / layer.extent, z)
                val lat = Pmtiles.yToLat(tileY + f.y.toDouble() / layer.extent, z)
                val v = ContentValues().apply {
                    put("region", region); put("name", name); put("name_lc", name.lowercase())
                    put("cat", cat); put("cat_lc", cat?.replace('_', ' ')); put("addr", addr)
                    put("lat", lat); put("lon", lon)
                }
                db.insert("poi", null, v)
                n++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return n
    }

    fun search(query: String, near: LatLon, limit: Int = 8): List<Place> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        val like = "%${q.replace("%", "").replace("_", "")}%"
        val kx = cos(Math.toRadians(near.lat))
        val sql = "SELECT name, cat, addr, lat, lon FROM poi WHERE name_lc LIKE ? OR cat_lc LIKE ? OR addr LIKE ? " +
            "ORDER BY (lat-?)*(lat-?) + (lon-?)*(lon-?)*$kx*$kx LIMIT $limit"
        val a = arrayOf(like, like, like, near.lat.toString(), near.lat.toString(), near.lon.toString(), near.lon.toString())
        return readableDatabase.rawQuery(sql, a).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(Place(c.getString(0), c.getString(2).orEmpty().replace(Regex("-?(CA|US)-(?=[A-Z]{2}$)"), ""), LatLon(c.getDouble(3), c.getDouble(4)),
                        c.getString(1)?.replace('_', ' ')))
                }
            }
        }
    }

    companion object {
        const val MIN_CONFIDENCE = 0.5
    }
}
