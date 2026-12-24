package dev.directions.routing

import dev.directions.data.Geo
import dev.directions.data.LatLon
import dev.directions.data.Mode
import dev.directions.data.Route
import dev.directions.data.Step
import dev.directions.data.Turn
import dev.directions.data.Units
import dev.directions.net.Http
import org.json.JSONObject
import java.net.URLEncoder

/** Online routing through the public OpenStreetMap-hosted Valhalla instance. */
object ValhallaClient {
    private const val ENDPOINT = "https://valhalla1.openstreetmap.de/route"

    /** Returns the best route first, followed by up to [alternates] alternatives. */
    fun routes(from: LatLon, to: LatLon, mode: Mode, avoidTolls: Boolean, units: Units, alternates: Int = 2): List<Route> {
        val req = JSONObject()
            .put("locations", org.json.JSONArray()
                .put(JSONObject().put("lat", from.lat).put("lon", from.lon))
                .put(JSONObject().put("lat", to.lat).put("lon", to.lon)))
            .put("costing", mode.valhalla)
            .put("directions_options", JSONObject()
                .put("units", if (units == Units.Imperial) "miles" else "kilometers")
                .put("language", "en-US"))
            .put("alternates", alternates)
        if (mode == Mode.Drive) {
            req.put("costing_options", JSONObject().put("auto",
                JSONObject().put("use_tolls", if (avoidTolls) 0.0 else 0.5)))
        }
        val body = Http.getString("$ENDPOINT?json=" + URLEncoder.encode(req.toString(), "UTF-8"))
        val json = JSONObject(body)
        val out = mutableListOf(parse(json.getJSONObject("trip")))
        json.optJSONArray("alternates")?.let { alts ->
            for (i in 0 until alts.length()) out += parse(alts.getJSONObject(i).getJSONObject("trip"))
        }
        return out
    }

    private fun parse(trip: JSONObject): Route {
        val leg = trip.getJSONArray("legs").getJSONObject(0)
        val points = Geo.decodePolyline(leg.getString("shape"), 6)
        val maneuvers = leg.getJSONArray("maneuvers")
        val steps = List(maneuvers.length()) {
            val m = maneuvers.getJSONObject(it)
            val street = m.optJSONArray("street_names")?.let { a -> if (a.length() > 0) a.getString(0) else null }
            val sign = m.optJSONObject("sign")
            Step(
                turn(m.getInt("type")), m.getString("instruction"), m.getInt("begin_shape_index"), street,
                exit = sign?.let { signText(it, "exit_number_elements") },
                sign = sign?.let { signText(it, "exit_toward_elements") ?: signText(it, "exit_branch_elements") ?: signText(it, "exit_name_elements") },
                roundaboutExit = m.optInt("roundabout_exit_count").takeIf { it > 0 },
            )
        }
        val metres = HashMap<String, Double>()
        for (i in 0 until maneuvers.length()) {
            val m = maneuvers.getJSONObject(i)
            val n = m.optJSONArray("street_names")?.takeIf { it.length() > 0 }?.getString(0) ?: continue
            metres[n] = (metres[n] ?: 0.0) + m.optDouble("length") 
        }
        val summary = trip.getJSONObject("summary")
        return Route(
            points = points,
            steps = steps,
            distanceM = summary.getDouble("length") * 1000.0,
            durationS = summary.getDouble("time"),
            hasTolls = summary.optBoolean("has_toll"),
            offline = false,
            via = metres.maxByOrNull { it.value }?.key,
        )
    }

    private fun signText(sign: JSONObject, key: String): String? {
        val a = sign.optJSONArray(key) ?: return null
        return List(a.length()) { a.getJSONObject(it).optString("text") }.filter { it.isNotBlank() }.joinToString(" / ").ifBlank { null }
    }

    private fun turn(type: Int) = when (type) {
        1, 2, 3 -> Turn.Start
        4, 5, 6 -> Turn.Arrive
        9 -> Turn.SlightRight
        18 -> Turn.RampRight
        19 -> Turn.RampLeft
        23 -> Turn.KeepRight
        24 -> Turn.KeepLeft
        25 -> Turn.Merge
        37 -> Turn.MergeRight
        38 -> Turn.MergeLeft
        10 -> Turn.Right
        11 -> Turn.SharpRight
        12, 13 -> Turn.UTurn
        14 -> Turn.SharpLeft
        15 -> Turn.Left
        16 -> Turn.SlightLeft
        20 -> Turn.ExitRight
        21 -> Turn.ExitLeft
        26, 27 -> Turn.Roundabout
        else -> Turn.Straight
    }
}
