package dev.directions.routing

import android.content.Context
import btools.router.OsmNodeNamed
import btools.router.RoutingContext
import btools.router.RoutingEngine
import btools.router.FormatJson
import dev.directions.data.LatLon
import dev.directions.data.Mode
import dev.directions.data.Route
import dev.directions.data.Step
import dev.directions.data.Turn
import org.json.JSONObject
import java.io.File
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Offline routing with BRouter, using the downloaded .rd5 segment files. */
class BRouterEngine(private val context: Context) {
    private val root = File(context.filesDir, "brouter")
    val segmentDir = File(root, "segments4")
    private val profileDir = File(root, "profiles")

    init {
        segmentDir.mkdirs()
        installProfiles()
    }

    private fun installProfiles() {
        profileDir.mkdirs()
        val marker = File(profileDir, ".v1")
        if (marker.exists()) return
        for (name in context.assets.list("brouter").orEmpty()) {
            context.assets.open("brouter/$name").use { input ->
                File(profileDir, name).outputStream().use { input.copyTo(it) }
            }
        }
        marker.writeText("1")
    }

    fun hasCoverage(a: LatLon, b: LatLon): Boolean = tilesFor(a, b).all { File(segmentDir, it).length() > 0 }

    fun route(from: LatLon, to: LatLon, mode: Mode, avoidTolls: Boolean): Route {
        val rc = RoutingContext()
        rc.memoryclass = 128
        rc.localFunction = File(profileDir, mode.brouterProfile).path
        rc.keyValues = hashMapOf<String, String>().apply {
            if (mode == Mode.Drive) {
                put("avoid_toll", if (avoidTolls) "1" else "0")
                put("vmax", "110")
            }
            put("turnInstructionMode", "2")
        }
        val engine = RoutingEngine(null, null, segmentDir, listOf(node(from), node(to)), rc)
        engine.quite = true
        engine.doRun(60_000)
        val track = engine.foundTrack ?: error(engine.errorMessage ?: "No offline route found")
        val json = JSONObject(FormatJson(rc).format(track))
        val feature = json.getJSONArray("features").getJSONObject(0)
        val props = feature.getJSONObject("properties")
        val coords = feature.getJSONObject("geometry").getJSONArray("coordinates")
        val points = List(coords.length()) {
            val c = coords.getJSONArray(it)
            LatLon(c.getDouble(1), c.getDouble(0))
        }
        val steps = mutableListOf(Step(Turn.Start, "Head out", 0))
        props.optJSONArray("voicehints")?.let { hints ->
            for (i in 0 until hints.length()) {
                val h = hints.getJSONArray(i)
                val (turn, text) = describe(h.getInt(1), h.getInt(2))
                steps += Step(turn, text, h.getInt(0), roundaboutExit = h.getInt(2).takeIf { turn == Turn.Roundabout && it > 0 })
            }
        }
        steps += Step(Turn.Arrive, "Arrive at your destination", points.lastIndex)
        return Route(
            points = points,
            steps = steps,
            distanceM = props.getString("track-length").toDouble(),
            durationS = props.getString("total-time").toDouble(),
            hasTolls = false,
            offline = true,
        )
    }

    private fun node(p: LatLon) = OsmNodeNamed().apply {
        ilon = ((p.lon + 180.0) * 1_000_000.0 + 0.5).toInt()
        ilat = ((p.lat + 90.0) * 1_000_000.0 + 0.5).toInt()
        name = "wp"
    }

    private fun describe(cmd: Int, exit: Int): Pair<Turn, String> = when (cmd) {
        1 -> Turn.Straight to "Continue straight"
        2, 17 -> Turn.Left to "Turn left"
        3 -> Turn.SlightLeft to "Turn slightly left"
        4 -> Turn.SharpLeft to "Turn sharp left"
        5, 18 -> Turn.Right to "Turn right"
        6 -> Turn.SlightRight to "Turn slightly right"
        7 -> Turn.SharpRight to "Turn sharp right"
        8, 16 -> Turn.KeepLeft to "Keep left"
        9 -> Turn.KeepRight to "Keep right"
        10, 11, 15 -> Turn.UTurn to "Make a U-turn"
        12 -> Turn.ExitRight to "Take the exit"
        13, 14 -> Turn.Roundabout to if (exit > 0) "At the roundabout, take exit $exit" else "Enter the roundabout"
        else -> Turn.Straight to "Continue"
    }

    companion object {
        fun tileName(lat: Double, lon: Double): String {
            val lo = floor(lon / 5.0).toInt() * 5
            val la = floor(lat / 5.0).toInt() * 5
            return "${if (lo < 0) "W" else "E"}${kotlin.math.abs(lo)}_${if (la < 0) "S" else "N"}${kotlin.math.abs(la)}.rd5"
        }

        /** All 5° segment files covering the bounding box of the given points. */
        fun tilesFor(a: LatLon, b: LatLon, marginDeg: Double = 0.0): List<String> =
            tilesForBox(min(a.lat, b.lat) - marginDeg, min(a.lon, b.lon) - marginDeg,
                max(a.lat, b.lat) + marginDeg, max(a.lon, b.lon) + marginDeg)

        fun tilesForBox(south: Double, west: Double, north: Double, east: Double): List<String> {
            val out = ArrayList<String>()
            var lat = floor(south / 5.0) * 5
            while (lat <= north) {
                var lon = floor(west / 5.0) * 5
                while (lon <= east) {
                    out += tileName(lat + 0.001, lon + 0.001)
                    lon += 5
                }
                lat += 5
            }
            return out
        }
    }
}
