package dev.directions.data

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double)

data class Place(
    val name: String,
    val subtitle: String,
    val pos: LatLon,
    val category: String? = null,
)

enum class Mode(val label: String, val valhalla: String, val brouterProfile: String) {
    Drive("Drive", "auto", "car-vario.brf"),
    Bike("Bike", "bicycle", "trekking.brf"),
    Walk("Walk", "pedestrian", "hiking-mountain.brf"),
}

enum class Turn {
    Start, Straight, SlightLeft, Left, SharpLeft, SlightRight, Right, SharpRight,
    UTurn, Roundabout, ExitLeft, ExitRight, Arrive,
    KeepLeft, KeepRight, Merge, MergeLeft, MergeRight, RampLeft, RampRight,
}

data class Step(
    val turn: Turn,
    val text: String,
    val shapeIndex: Int,
    val street: String? = null,
    /** Exit number, e.g. "77" for "Exit 77". */
    val exit: String? = null,
    /** Signposted destination, e.g. "Hwy 404 N / Toronto". */
    val sign: String? = null,
    /** Which roundabout exit to take, counting from 1. */
    val roundaboutExit: Int? = null,
) {
    /** The short name of where this step goes: the street, or the exit and its sign. */
    val label: String
        get() {
            val toward = street ?: sign
            return when {
                exit != null -> "Exit $exit" + (toward?.let { " · $it" } ?: "")
                toward != null -> toward
                else -> text
            }
        }
}

/** One lane: the directions it allows, and which one the route follows (null if the lane isn't used). */
data class Lane(val directions: List<String>, val follow: String?)

data class LaneInfo(val startIndex: Int, val endIndex: Int, val lanes: List<Lane>)

class Route(
    val points: List<LatLon>,
    val steps: List<Step>,
    val distanceM: Double,
    val durationS: Double,
    val hasTolls: Boolean,
    val offline: Boolean,
    /** The road that carries most of the route, used to tell alternatives apart. */
    val via: String? = null,
    /** Extra seconds caused by current traffic (0 when unknown). */
    val trafficDelayS: Double = 0.0,
    /** Speed-limit spans over point indices: (start, end, km/h). */
    val speedLimits: List<IntArray> = emptyList(),
    /** Lane layouts at upcoming junctions. */
    val lanes: List<LaneInfo> = emptyList(),
    /** True when the time includes live traffic. */
    val live: Boolean = false,
    /** Congested spans over point indices: (start, end, level 1 slow .. 4 closed). */
    val traffic: List<IntArray> = emptyList(),
) {
    fun speedLimitAt(index: Int): Int? = speedLimits.firstOrNull { index >= it[0] && index <= it[1] }?.get(2)
    fun lanesNear(index: Int): LaneInfo? = lanes.firstOrNull { index <= it.endIndex && it.startIndex - index < 40 }

    /** cumulative[i] = metres from the start to points[i]. */
    val cumulative: DoubleArray = DoubleArray(points.size).also {
        for (i in 1 until points.size) it[i] = it[i - 1] + Geo.distance(points[i - 1], points[i])
    }
    val totalM: Double get() = cumulative.lastOrNull() ?: 0.0
}

/** Where a location sits relative to a route. */
data class Projection(val alongM: Double, val offsetM: Double)

object Geo {
    private const val R = 6371008.8

    fun distance(a: LatLon, b: LatLon): Double {
        val p1 = Math.toRadians(a.lat)
        val p2 = Math.toRadians(b.lat)
        val dp = p2 - p1
        val dl = Math.toRadians(b.lon - a.lon)
        val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * R * atan2(sqrt(h), sqrt(1 - h))
    }

    /** Projects [p] onto the closest part of the route, searching from [fromIndex] onwards. */
    fun project(route: Route, p: LatLon, fromIndex: Int = 0): Projection {
        val pts = route.points
        if (pts.size < 2) return Projection(0.0, Double.MAX_VALUE)
        val kx = cos(Math.toRadians(p.lat)) * PI / 180 * R
        val ky = PI / 180 * R
        var best = Double.MAX_VALUE
        var bestAlong = 0.0
        for (i in max(0, fromIndex) until pts.size - 1) {
            val ax = (pts[i].lon - p.lon) * kx
            val ay = (pts[i].lat - p.lat) * ky
            val bx = (pts[i + 1].lon - p.lon) * kx
            val by = (pts[i + 1].lat - p.lat) * ky
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else min(1.0, max(0.0, -(ax * dx + ay * dy) / len2))
            val cx = ax + t * dx
            val cy = ay + t * dy
            val d = sqrt(cx * cx + cy * cy)
            if (d < best) {
                best = d
                bestAlong = route.cumulative[i] + t * (route.cumulative[i + 1] - route.cumulative[i])
            }
        }
        return Projection(bestAlong, best)
    }

    fun decodePolyline(encoded: String, precision: Int): List<LatLon> {
        val factor = Math.pow(10.0, precision.toDouble())
        val out = ArrayList<LatLon>()
        var i = 0
        var lat = 0
        var lon = 0
        while (i < encoded.length) {
            var shift = 0
            var result = 0
            var b: Int
            do {
                b = encoded[i++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20)
            lat += if (result and 1 != 0) (result shr 1).inv() else result shr 1
            shift = 0
            result = 0
            do {
                b = encoded[i++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20)
            lon += if (result and 1 != 0) (result shr 1).inv() else result shr 1
            out += LatLon(lat / factor, lon / factor)
        }
        return out
    }
}
