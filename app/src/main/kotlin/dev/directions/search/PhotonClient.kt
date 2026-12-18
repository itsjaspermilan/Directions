package dev.directions.search

import dev.directions.data.LatLon
import dev.directions.data.Place
import dev.directions.net.Http
import org.json.JSONObject
import java.net.URLEncoder

/** Online place search via Komoot's public Photon geocoder (OpenStreetMap data). */
object PhotonClient {
    fun search(query: String, near: LatLon?, limit: Int = 8): List<Place> {
        val bias = near?.let { "&lat=${it.lat}&lon=${it.lon}" }.orEmpty()
        val url = "https://photon.komoot.io/api/?q=${URLEncoder.encode(query, "UTF-8")}&limit=$limit&lang=en$bias"
        val features = JSONObject(Http.getString(url)).getJSONArray("features")
        return List(features.length()) {
            val f = features.getJSONObject(it)
            val p = f.getJSONObject("properties")
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val street = listOfNotNull(
                p.optString("housenumber").ifBlank { null },
                p.optString("street").ifBlank { null },
            ).joinToString(" ")
            val name = p.optString("name").ifBlank { street }.ifBlank { p.optString("city") }
            val sub = listOf(
                street.takeIf { it.isNotBlank() && it != name },
                p.optString("city").ifBlank { null },
                p.optString("state").ifBlank { null },
            ).filterNotNull().distinct().joinToString(", ")
            val cat = p.optString("osm_value").ifBlank { null }?.takeIf { it != "yes" }
                ?: p.optString("type").ifBlank { null }
            Place(name, sub, LatLon(c.getDouble(1), c.getDouble(0)), cat)
        }
    }
}
