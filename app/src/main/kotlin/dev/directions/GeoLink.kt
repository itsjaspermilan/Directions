package dev.directions

import android.net.Uri
import dev.directions.data.LatLon

/** A parsed geo: link: coordinates, a free-text query (address or label), or both. */
class GeoLink(val pos: LatLon?, val query: String?) {
    companion object {
        fun parse(uri: Uri): GeoLink? {
            if (uri.scheme != "geo") return null
            val ssp = uri.schemeSpecificPart.orEmpty()
            val nums = ssp.substringBefore('?').split(',').mapNotNull { it.trim().toDoubleOrNull() }
            var pos = nums.takeIf { it.size == 2 && !(it[0] == 0.0 && it[1] == 0.0) }?.let { LatLon(it[0], it[1]) }
            var query = ssp.substringAfter('?', "").split('&').firstOrNull { it.startsWith("q=") }
                ?.substring(2)?.let { Uri.decode(it.replace('+', ' ')) }?.trim()
            // q=lat,lon(label) is how many apps send a labelled pin.
            Regex("^(-?\\d+(?:\\.\\d+)?),\\s*(-?\\d+(?:\\.\\d+)?)\\s*(?:\\((.*)\\))?$").matchEntire(query.orEmpty())?.let {
                pos = pos ?: LatLon(it.groupValues[1].toDouble(), it.groupValues[2].toDouble())
                query = it.groupValues[3].ifBlank { null }
            }
            query = query?.takeIf { it.isNotBlank() }
            return if (pos == null && query == null) null else GeoLink(pos, query)
        }
    }
}
