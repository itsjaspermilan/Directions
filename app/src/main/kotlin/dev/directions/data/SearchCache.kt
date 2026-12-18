package dev.directions.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Small LRU cache of online search results, kept in memory and persisted to disk so repeat searches are instant. */
class SearchCache(context: Context, private val maxEntries: Int = 200, private val ttlMs: Long = 7L * 24 * 3600 * 1000, fileName: String = "search-cache.json") {
    private class Entry(val time: Long, val places: List<Place>)

    private val file = File(context.filesDir, fileName)
    private val map = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Entry>) = size > maxEntries
    }
    private var dirty = 0

    init { load() }

    @Synchronized
    fun get(key: String): List<Place>? {
        val e = map[key] ?: return null
        return if (System.currentTimeMillis() - e.time > ttlMs) { map.remove(key); null } else e.places
    }

    @Synchronized
    fun put(key: String, places: List<Place>) {
        if (places.isEmpty()) return
        map[key] = Entry(System.currentTimeMillis(), places)
        if (++dirty >= 1) save()
    }

    /** Every cached place whose name/subtitle contains all words of [query]; works with no network. */
    @Synchronized
    fun lookup(query: String, limit: Int = 6): List<Place> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        return map.values.flatMap { it.places }.distinctBy { it.name to it.subtitle }
            .filter { p -> val t = "${p.name} ${p.subtitle}".lowercase(); words.all { it in t } }.take(limit)
    }

    private fun load() {
        runCatching {
            val arr = JSONArray(file.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val ps = o.getJSONArray("p")
                map[o.getString("k")] = Entry(o.getLong("t"), List(ps.length()) { Store.placeFromJson(ps.getJSONObject(it)) })
            }
        }
    }

    @Synchronized
    fun save() {
        dirty = 0
        runCatching {
            val arr = JSONArray()
            for ((k, e) in map) arr.put(JSONObject().put("k", k).put("t", e.time).put("p", JSONArray(e.places.map(Store::placeToJson))))
            file.writeText(arr.toString())
        }
    }
}
