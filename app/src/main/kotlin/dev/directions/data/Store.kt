package dev.directions.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class Units(val label: String) { Metric("Kilometres"), Imperial("Miles") }

/** Small SharedPreferences-backed store for settings and saved places. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("directions", Context.MODE_PRIVATE)

    var avoidTolls: Boolean
        get() = prefs.getBoolean("avoidTolls", false)
        set(v) = prefs.edit().putBoolean("avoidTolls", v).apply()

    var offlineFirst: Boolean
        get() = prefs.getBoolean("offlineFirst", false)
        set(v) = prefs.edit().putBoolean("offlineFirst", v).apply()

    var units: Units
        get() = Units.entries.firstOrNull { it.name == prefs.getString("units", null) } ?: defaultUnits()
        set(v) = prefs.edit().putString("units", v.name).apply()

    var mode: Mode
        get() = Mode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: Mode.Drive
        set(v) = prefs.edit().putString("mode", v.name).apply()

    var home: Place?
        get() = readPlace("home")
        set(v) = writePlace("home", v)

    var work: Place?
        get() = readPlace("work")
        set(v) = writePlace("work", v)

    var favourites: List<Place>
        get() = runCatching {
            val arr = JSONArray(prefs.getString("favourites", "[]"))
            List(arr.length()) { placeFromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
        set(v) = prefs.edit().putString("favourites", JSONArray(v.map(::placeToJson)).toString()).apply()

    var showTraffic: Boolean
        get() = prefs.getBoolean("showTraffic", true)
        set(v) = prefs.edit().putBoolean("showTraffic", v).apply()

    var showHome: Boolean
        get() = prefs.getBoolean("showHome", true)
        set(v) = prefs.edit().putBoolean("showHome", v).apply()

    var showWork: Boolean
        get() = prefs.getBoolean("showWork", true)
        set(v) = prefs.edit().putBoolean("showWork", v).apply()

    var recents: List<Place>
        get() = runCatching {
            val arr = JSONArray(prefs.getString("recents", "[]"))
            List(arr.length()) { placeFromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
        set(v) = prefs.edit().putString("recents", JSONArray(v.map(::placeToJson)).toString()).apply()

    fun addRecent(p: Place) {
        recents = (listOf(p) + recents.filterNot { it.pos == p.pos }).take(10)
    }

    fun addFavourite(p: Place) {
        favourites = (listOf(p) + favourites.filterNot { it.pos == p.pos }).take(50)
    }

    fun removeFavourite(p: Place) {
        favourites = favourites.filterNot { it.pos == p.pos }
    }

    private fun pinMeta(): JSONObject = runCatching { JSONObject(prefs.getString("pinMeta", "{}")!!) }.getOrDefault(JSONObject())

    fun pinLabel(key: String): String? = pinMeta().optJSONObject(key)?.optString("l")?.takeIf { it.isNotBlank() }

    fun pinIconName(key: String): String? = pinMeta().optJSONObject(key)?.optString("i")?.takeIf { it.isNotBlank() }

    fun setPin(key: String, label: String?, icon: String?) {
        val m = pinMeta().put(key, JSONObject().put("l", label ?: "").put("i", icon ?: ""))
        prefs.edit().putString("pinMeta", m.toString()).apply()
    }

    private fun readPlace(key: String): Place? =
        prefs.getString(key, null)?.let { runCatching { placeFromJson(JSONObject(it)) }.getOrNull() }

    private fun writePlace(key: String, p: Place?) {
        prefs.edit().apply { if (p == null) remove(key) else putString(key, placeToJson(p).toString()) }.apply()
    }

    private fun defaultUnits(): Units =
        if (java.util.Locale.getDefault().country in setOf("US", "GB", "LR", "MM")) Units.Imperial else Units.Metric

    companion object {
        fun placeToJson(p: Place) = JSONObject()
            .put("n", p.name).put("s", p.subtitle).put("la", p.pos.lat).put("lo", p.pos.lon)
            .put("c", p.category ?: JSONObject.NULL)

        fun placeFromJson(o: JSONObject) = Place(
            o.getString("n"), o.optString("s"), LatLon(o.getDouble("la"), o.getDouble("lo")),
            if (o.isNull("c")) null else o.optString("c"),
        )
    }
}
