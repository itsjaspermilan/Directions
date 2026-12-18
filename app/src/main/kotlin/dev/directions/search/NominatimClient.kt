package dev.directions.search

import dev.directions.data.LatLon
import dev.directions.data.Place
import dev.directions.net.Http
import org.json.JSONObject
import java.net.URLEncoder

/** OSM Nominatim, used only for street-address queries where Photon is weak. Callers must debounce (policy: 1 req/s). */
object NominatimClient {
    private val gate = Any()
    private var last = 0L
    private var blockedUntil = 0L

    /** Serialises requests to at most one per 1.1 s and backs off for 5 minutes after an HTTP error such as 429. */
    private fun <T> throttled(block: () -> T): T = synchronized(gate) {
        val now = System.currentTimeMillis()
        if (now < blockedUntil) throw java.io.IOException("Nominatim backoff")
        val wait = last + 1100 - now
        if (wait > 0) Thread.sleep(wait)
        try { block() } catch (e: Exception) { blockedUntil = System.currentTimeMillis() + 300_000; throw e } finally { last = System.currentTimeMillis() }
    }

    /** Lowercase, expand/shrink street suffixes so "8763 Bayview Avenue" and "8763 bayview ave." share a cache entry. */
    fun normalize(q: String): String {
        val abbr = mapOf("avenue" to "ave", "street" to "st", "road" to "rd", "drive" to "dr", "boulevard" to "blvd", "lane" to "ln", "court" to "ct", "crescent" to "cres", "highway" to "hwy")
        return q.lowercase().replace(Regex("[.,]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString(" ") { abbr[it] ?: it }
    }

    fun search(query: String, near: LatLon?, limit: Int = 5): List<Place> {
        val view = near?.let { "&viewbox=${it.lon - 1},${it.lat + 1},${it.lon + 1},${it.lat - 1}" }.orEmpty()
        val url = "https://nominatim.openstreetmap.org/search?q=${URLEncoder.encode(query, "UTF-8")}" +
            "&format=jsonv2&addressdetails=1&limit=$limit&countrycodes=us,ca&accept-language=en$view"
        val arr = org.json.JSONArray(throttled { Http.getString(url) })
        return List(arr.length()) {
            val o = arr.getJSONObject(it)
            val a = o.optJSONObject("address") ?: JSONObject()
            val street = listOf(a.optString("house_number"), a.optString("road")).filter { s -> s.isNotBlank() }.joinToString(" ")
            val city = listOf("city", "town", "village", "municipality", "hamlet").firstNotNullOfOrNull { k -> a.optString(k).ifBlank { null } }
            val region = a.optString("state").ifBlank { null }
            val title = o.optString("name").ifBlank { null }
            val name = title ?: street.ifBlank { o.optString("display_name").substringBefore(",") }
            val sub = listOfNotNull(street.takeIf { s -> s.isNotBlank() && s != name }, city, region).distinct().joinToString(", ")
            val type = o.optString("type")
            val cat = if (title == null || type in setOf("yes", "house", "residential", "apartments")) "Address" else type
            Place(name, sub, LatLon(o.getDouble("lat"), o.getDouble("lon")), cat)
        }
    }

    /** Street-address style: a number plus at least one more word. */
    fun looksLikeAddress(q: String): Boolean = Regex("""^\s*\d+[a-zA-Z]?\s+\S+""").containsMatchIn(q)
}
