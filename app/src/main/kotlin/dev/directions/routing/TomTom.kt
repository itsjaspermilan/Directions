package dev.directions.routing

import android.content.Context
import dev.directions.BuildConfig
import dev.directions.data.Lane
import dev.directions.data.LaneInfo
import dev.directions.data.LatLon
import dev.directions.data.Place
import dev.directions.data.Route
import dev.directions.data.Step
import dev.directions.data.Turn
import dev.directions.net.Http
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * TomTom routing, traffic and search. Every call is counted against a daily budget (free tier: 2,500/day) and
 * identical requests are answered from short-lived caches, so the quota goes a long way.
 */
object TomTom {
    private const val BASE = "https://api.tomtom.com"
    const val REFERER = "https://directions.jasper.app/"
    private const val DAILY_BUDGET = 2200
    private const val ROUTE_TTL_MS = 5 * 60_000L

    val key: String get() = BuildConfig.TOMTOM_KEY
    val enabled: Boolean get() = key.isNotBlank()

    private var prefs: android.content.SharedPreferences? = null
    fun init(context: Context) { if (prefs == null) prefs = context.applicationContext.getSharedPreferences("tomtom-usage", Context.MODE_PRIVATE) }

    private fun today() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    /** Requests made today. */
    val usedToday: Int get() = prefs?.let { if (it.getString("day", "") == today()) it.getInt("n", 0) else 0 } ?: 0
    val budgetLeft: Boolean get() = usedToday < DAILY_BUDGET

    @Synchronized
    private fun count() {
        val p = prefs ?: return
        val n = usedToday + 1
        p.edit().putString("day", today()).putInt("n", n).apply()
    }

    private class Cached<T>(val time: Long, val value: T)

    private class Lru<T>(max: Int) {
        private val map = object : LinkedHashMap<String, Cached<T>>(16, 0.75f, true) {
            override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Cached<T>>) = size > max
        }
        @Synchronized fun get(k: String, ttl: Long): T? = map[k]?.takeIf { System.currentTimeMillis() - it.time < ttl }?.value
        @Synchronized fun put(k: String, v: T) { map[k] = Cached(System.currentTimeMillis(), v) }
        @Synchronized fun clear() = map.clear()
    }

    private val routeCache = Lru<List<Route>>(30)
    private val alongCache = Lru<List<Place>>(40)

    private fun call(url: String, body: String? = null): String {
        if (!budgetLeft) error("TomTom daily budget reached")
        count()
        val c = Http.open(url, mapOf("Referer" to REFERER, "Accept-Encoding" to "gzip"))
        try {
            if (body != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            if (c.responseCode !in 200..299) error("TomTom HTTP ${c.responseCode}")
            val raw = if (c.contentEncoding == "gzip") java.util.zip.GZIPInputStream(c.inputStream) else c.inputStream
            return raw.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    private fun ll(p: LatLon) = "%.5f,%.5f".format(Locale.US, p.lat, p.lon)
    private fun round(p: LatLon) = "%.4f,%.4f".format(Locale.US, p.lat, p.lon)

    /** Traffic-aware driving routes through [via] (in order) to [to]; alternatives only for direct trips. */
    fun routes(from: LatLon, to: LatLon, via: List<LatLon>, avoidTolls: Boolean, alternates: Int, departAt: Long? = null, arriveAt: Long? = null): List<Route> {
        val stops = listOf(from) + via + to
        val ck = stops.joinToString(":", transform = ::round) + "|$avoidTolls|$alternates|${departAt?.div(300_000)}|${arriveAt?.div(300_000)}"
        // Timed trips are keyed to the 5-minute slot; "now" trips expire quickly because traffic changes.
        routeCache.get(ck, if (departAt != null || arriveAt != null) 30 * 60_000L else ROUTE_TTL_MS)?.let { return it }
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        val q = StringBuilder("key=$key&traffic=true&routeRepresentation=polyline&instructionsType=text&language=en-US")
        q.append("&sectionType=speedLimit&sectionType=lanes&sectionType=traffic&sectionType=toll&computeTravelTimeFor=all")
        if (alternates > 0 && via.isEmpty()) q.append("&maxAlternatives=$alternates")
        if (avoidTolls) q.append("&avoid=tollRoads")
        if (departAt != null) q.append("&departAt=" + URLEncoder.encode(iso.format(Date(departAt)), "UTF-8"))
        if (arriveAt != null) q.append("&arriveAt=" + URLEncoder.encode(iso.format(Date(arriveAt)), "UTF-8"))
        val body = call("$BASE/routing/1/calculateRoute/${stops.joinToString(":", transform = ::ll)}/json?$q")
        val arr = JSONObject(body).getJSONArray("routes")
        val out = List(arr.length()) { parse(arr.getJSONObject(it)) }
        routeCache.put(ck, out)
        return out
    }

    /** Indices into [via] giving the quickest visiting order. */
    fun bestOrder(from: LatLon, to: LatLon, via: List<LatLon>): List<Int> {
        val stops = listOf(from) + via + to
        val res = call("$BASE/routing/1/calculateRoute/${stops.joinToString(":", transform = ::ll)}/json?key=$key&computeBestOrder=true&routeRepresentation=summaryOnly&traffic=false")
        val o = JSONObject(res).optJSONArray("optimizedWaypoints") ?: return via.indices.toList()
        return List(o.length()) { o.getJSONObject(it) }.sortedBy { it.getInt("optimizedIndex") }.map { it.getInt("providedIndex") }
    }

    /** Drops cached routes, e.g. when the user asks for a fresh traffic check. */
    fun clearRoutes() = routeCache.clear()

    private fun parse(r: JSONObject): Route {
        val summary = r.getJSONObject("summary")
        val legs = r.getJSONArray("legs")
        val points = ArrayList<LatLon>()
        for (i in 0 until legs.length()) {
            val pts = legs.getJSONObject(i).getJSONArray("points")
            // Each leg repeats the junction point of the previous one.
            for (j in (if (i == 0) 0 else 1) until pts.length()) pts.getJSONObject(j).let { points += LatLon(it.getDouble("latitude"), it.getDouble("longitude")) }
        }
        val ins = r.optJSONObject("guidance")?.optJSONArray("instructions") ?: JSONArray()
        val steps = ArrayList<Step>()
        val metres = HashMap<String, Double>()
        for (i in 0 until ins.length()) {
            val o = ins.getJSONObject(i)
            val type = o.optString("instructionType")
            val turn = when (type) {
                "LOCATION_DEPARTURE" -> Turn.Start
                "LOCATION_ARRIVAL" -> Turn.Arrive
                else -> turn(o.optString("maneuver"), o.optDouble("turnAngleInDecimalDegrees", 0.0))
            }
            val roadNumbers = o.optJSONArray("roadNumbers")?.let { a -> List(a.length()) { a.getString(it) }.joinToString(" / ") }?.ifBlank { null }
            val street = o.optString("street").ifBlank { null } ?: roadNumbers
            // Legs repeat their end point (waypoint arrival then departure); keep one instruction per place.
            if (turn == Turn.Start && steps.isNotEmpty()) continue
            if (type == "LOCATION_ARRIVAL" && i < ins.length() - 1) continue
            var idx = o.optInt("pointIndex")
            if (steps.isNotEmpty() && idx < steps.last().shapeIndex) idx = steps.last().shapeIndex
            steps += Step(
                turn, o.optString("message"), idx.coerceAtMost(points.lastIndex), street,
                exit = o.optString("exitNumber").ifBlank { null },
                sign = o.optString("signpostText").ifBlank { null },
                roundaboutExit = o.optInt("roundaboutExitNumber").takeIf { it > 0 },
            )
            val next = if (i + 1 < ins.length()) ins.getJSONObject(i + 1).optDouble("routeOffsetInMeters") else summary.getDouble("lengthInMeters")
            if (street != null) metres[street] = (metres[street] ?: 0.0) + (next - o.optDouble("routeOffsetInMeters"))
        }
        val limits = ArrayList<IntArray>()
        val lanes = ArrayList<LaneInfo>()
        val jams = ArrayList<IntArray>()
        val sections = r.optJSONArray("sections") ?: JSONArray()
        var tolls = false
        for (i in 0 until sections.length()) {
            val s = sections.getJSONObject(i)
            when (s.optString("sectionType")) {
                "SPEED_LIMIT" -> limits += intArrayOf(s.getInt("startPointIndex"), s.getInt("endPointIndex"), s.optInt("maxSpeedLimitInKmh"))
                "LANES" -> lanes += LaneInfo(s.getInt("startPointIndex"), s.getInt("endPointIndex"), s.getJSONArray("lanes").let { la ->
                    List(la.length()) { k ->
                        val l = la.getJSONObject(k)
                        Lane(l.getJSONArray("directions").let { d -> List(d.length()) { d.getString(it) } }, l.optString("follow").ifBlank { null })
                    }
                })
                "TOLL" -> tolls = true
                "TRAFFIC" -> {
                    val level = if (s.optString("simpleCategory") == "ROAD_CLOSURE") 4 else if (s.optString("simpleCategory") == "JAM") s.optInt("magnitudeOfDelay").coerceIn(1, 4) else 0
                    if (level > 0) jams += intArrayOf(s.getInt("startPointIndex"), s.getInt("endPointIndex"), level)
                }
            }
        }
        return Route(
            points = points, steps = steps,
            distanceM = summary.getDouble("lengthInMeters"),
            durationS = summary.getDouble("travelTimeInSeconds"),
            hasTolls = tolls, offline = false,
            via = metres.maxByOrNull { it.value }?.key,
            trafficDelayS = summary.optDouble("trafficDelayInSeconds", 0.0),
            speedLimits = limits, lanes = lanes, live = true, traffic = jams,
        )
    }

    /** [angle] is the turn angle in degrees, negative to the left; it gives merges, ramps and exits their side. */
    private fun turn(m: String, angle: Double) = when {
        m == "DEPART" -> Turn.Start
        m.startsWith("ARRIVE") -> Turn.Arrive
        m == "MAKE_UTURN" || m == "TRY_MAKE_UTURN" || m == "ROUNDABOUT_BACK" -> Turn.UTurn
        m.startsWith("ROUNDABOUT") -> Turn.Roundabout
        m == "MOTORWAY_EXIT_LEFT" -> Turn.ExitLeft
        m == "MOTORWAY_EXIT_RIGHT" -> Turn.ExitRight
        m == "TAKE_EXIT" -> if (angle < 0) Turn.ExitLeft else Turn.ExitRight
        m == "ENTER_MOTORWAY" || m == "ENTER_FREEWAY" || m == "ENTER_HIGHWAY" ->
            if (angle < -5) Turn.MergeLeft else if (angle > 5) Turn.MergeRight else Turn.Merge
        m == "ENTRANCE_RAMP" -> if (angle < 0) Turn.RampLeft else Turn.RampRight
        m == "SWITCH_PARALLEL_ROAD" || m == "SWITCH_MAIN_ROAD" -> if (angle < 0) Turn.KeepLeft else Turn.KeepRight
        m == "SHARP_LEFT" -> Turn.SharpLeft
        m == "SHARP_RIGHT" -> Turn.SharpRight
        m == "TURN_LEFT" || m == "WAYPOINT_LEFT" -> Turn.Left
        m == "TURN_RIGHT" || m == "WAYPOINT_RIGHT" -> Turn.Right
        m == "KEEP_LEFT" -> Turn.KeepLeft
        m == "KEEP_RIGHT" -> Turn.KeepRight
        m == "BEAR_LEFT" -> Turn.SlightLeft
        m == "BEAR_RIGHT" -> Turn.SlightRight
        else -> Turn.Straight
    }

    private fun place(r: JSONObject): Place {
        val poi = r.optJSONObject("poi")
        val addr = r.optJSONObject("address")
        val pos = r.getJSONObject("position")
        val free = addr?.optString("freeformAddress").orEmpty()
        val name = poi?.optString("name")?.ifBlank { null } ?: free.substringBefore(",")
        val cat = poi?.optJSONArray("categories")?.takeIf { it.length() > 0 }?.getString(0)
        return Place(name, if (poi != null) free else addr?.optString("country").orEmpty(), LatLon(pos.getDouble("lat"), pos.getDouble("lon")), cat)
    }

    /** Fuzzy search; used when the free OSM geocoder finds nothing. */
    fun search(query: String, near: LatLon, limit: Int = 8): List<Place> {
        val body = call("$BASE/search/2/search/${URLEncoder.encode(query, "UTF-8").replace("+", "%20")}.json?key=$key&lat=${near.lat}&lon=${near.lon}&limit=$limit&typeahead=true")
        val arr = JSONObject(body).getJSONArray("results")
        return List(arr.length()) { place(arr.getJSONObject(it)) }
    }

    /** Places of [query] (e.g. "gas station") that need the smallest detour from [route]. */
    fun alongRoute(query: String, route: Route, fromIndex: Int = 0): List<Place> {
        val step = (route.points.size / 40).coerceAtLeast(1)
        val pts = route.points.withIndex().filter { it.index >= fromIndex && (it.index % step == 0) }.map { it.value }
        if (pts.size < 2) return emptyList()
        val ck = "$query|${round(pts.first())}|${round(pts.last())}"
        alongCache.get(ck, 10 * 60_000L)?.let { return it }
        val body = JSONObject().put("route", JSONObject().put("points", JSONArray(pts.map { JSONObject().put("lat", it.lat).put("lon", it.lon) }))).toString()
        val res = call("$BASE/search/2/searchAlongRoute/${URLEncoder.encode(query, "UTF-8").replace("+", "%20")}.json?key=$key&maxDetourTime=600&limit=8&sortBy=detourTime", body)
        val arr = JSONObject(res).getJSONArray("results")
        val out = List(arr.length()) { place(arr.getJSONObject(it)) }
        alongCache.put(ck, out)
        return out
    }

}
