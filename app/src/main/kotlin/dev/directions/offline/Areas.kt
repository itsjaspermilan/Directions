package dev.directions.offline

import android.content.Context
import dev.directions.data.LatLon
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos

enum class AreaStatus { Downloading, Ready, Failed }

data class Area(
    val id: String,
    val name: String,
    val center: LatLon,
    val radiusKm: Int,
    val status: AreaStatus,
    val poiCount: Int = 0,
    val mapRegionId: Long = -1,
    val message: String? = null,
) {
    val south get() = center.lat - radiusKm / 111.0
    val north get() = center.lat + radiusKm / 111.0
    val west get() = center.lon - radiusKm / (111.0 * cos(Math.toRadians(center.lat)))
    val east get() = center.lon + radiusKm / (111.0 * cos(Math.toRadians(center.lat)))
}

/** Live progress of the active download, observed by the UI. */
data class Progress(val areaId: String, val stage: String, val fraction: Float)

object DownloadState {
    val progress: MutableStateFlow<Progress?> = MutableStateFlow(null)
    val areasVersion: MutableStateFlow<Int> = MutableStateFlow(0)

    @Volatile var cancelRequested = false
}

object Coverage {
    // Offline areas are limited to the United States and Canada for now.
    const val SOUTH = 24.0
    const val NORTH = 72.0
    const val WEST = -170.0
    const val EAST = -50.0

    fun contains(p: LatLon) = p.lat in SOUTH..NORTH && p.lon in WEST..EAST
}

class AreaStore(context: Context) {
    private val prefs = context.getSharedPreferences("areas", Context.MODE_PRIVATE)

    fun all(): List<Area> = runCatching {
        val arr = JSONArray(prefs.getString("areas", "[]"))
        List(arr.length()) {
            val o = arr.getJSONObject(it)
            Area(
                o.getString("id"), o.getString("name"), LatLon(o.getDouble("la"), o.getDouble("lo")),
                o.getInt("r"), AreaStatus.valueOf(o.getString("st")), o.optInt("poi"),
                o.optLong("mr", -1), o.optString("msg").ifBlank { null },
            )
        }
    }.getOrDefault(emptyList())

    fun get(id: String) = all().firstOrNull { it.id == id }

    fun put(a: Area) {
        val list = all().filterNot { it.id == a.id } + a
        prefs.edit().putString("areas", JSONArray(list.map {
            JSONObject().put("id", it.id).put("name", it.name).put("la", it.center.lat).put("lo", it.center.lon)
                .put("r", it.radiusKm).put("st", it.status.name).put("poi", it.poiCount)
                .put("mr", it.mapRegionId).put("msg", it.message ?: "")
        }).toString()).apply()
        DownloadState.areasVersion.value++
    }

    fun remove(id: String) {
        val list = all().filterNot { it.id == id }
        prefs.edit().putString("areas", JSONArray(list.map {
            JSONObject().put("id", it.id).put("name", it.name).put("la", it.center.lat).put("lo", it.center.lon)
                .put("r", it.radiusKm).put("st", it.status.name).put("poi", it.poiCount)
                .put("mr", it.mapRegionId).put("msg", it.message ?: "")
        }).toString()).apply()
        DownloadState.areasVersion.value++
    }
}
