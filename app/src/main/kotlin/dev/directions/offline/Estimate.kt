package dev.directions.offline

import android.content.Context
import dev.directions.net.Http
import dev.directions.routing.BRouterEngine
import java.io.File

data class Estimate(val roadsBytes: Long, val placesBytes: Long, val mapBytes: Long, val z14Tiles: Int) {
    val total get() = roadsBytes + placesBytes + mapBytes
}

object Estimator {
    /** Sizes are exact for road data and places (from HEAD / PMTiles directory), approximate for map tiles. */
    fun estimate(context: Context, area: Area): Estimate {
        val segDir = File(context.filesDir, "brouter/segments4")
        var roads = 0L
        for (name in BRouterEngine.tilesForBox(area.south, area.west, area.north, area.east)) {
            if (File(segDir, name).length() > 0) continue
            val c = Http.open("${DownloadService.SEGMENT_URL}$name")
            try {
                c.requestMethod = "HEAD"
                if (c.responseCode == 200) roads += c.contentLengthLong
            } finally {
                c.disconnect()
            }
        }
        val pm = Pmtiles(DownloadService.PLACES_URL)
        pm.open()
        val located = pm.locate(area.south, area.west, area.north, area.east)
        val places = located.sumOf { it.length.toLong() }
        val x0 = Pmtiles.lonToX(area.west, 14)
        val x1 = Pmtiles.lonToX(area.east, 14)
        val y0 = Pmtiles.latToY(area.north, 14)
        val y1 = Pmtiles.latToY(area.south, 14)
        val tiles = (x1 - x0 + 1) * (y1 - y0 + 1)
        val top = if (area.radiusKm <= 50) tiles else tiles / 4
        val map = (top * MAP_BYTES_PER_TILE * 1.34).toLong()
        return Estimate(roads, places, map, tiles)
    }

    private const val MAP_BYTES_PER_TILE = 20_000L
}
