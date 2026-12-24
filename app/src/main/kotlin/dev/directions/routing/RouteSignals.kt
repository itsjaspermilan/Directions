package dev.directions.routing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import dev.directions.data.Geo
import dev.directions.data.LatLon
import dev.directions.data.Route
import dev.directions.net.Http
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class SignalKind { Stop, Lights }

data class Signal(val pos: LatLon, val kind: SignalKind, val alongM: Double)

/** Stop signs and traffic lights along a route, from OpenStreetMap via the Overpass API. */
object RouteSignals {
    private const val ENDPOINT = "https://overpass-api.de/api/interpreter"
    private const val TIMEOUT_MS = 20_000
    private const val MAX_LENGTH_M = 150_000.0
    // A polyline around: query times out on long routes; small boxes hit Overpass's spatial index and return in under a second.
    private const val BOX_LENGTH_M = 1500.0
    private const val BOX_MARGIN_M = 30.0
    private const val MAX_OFFSET_M = 20.0
    // Cross streets' stop signs sit a few metres off our line, before the junction; ours sit on it.
    private const val MAX_STOP_OFFSET_M = 6.0
    private const val DEDUPE_M = 25.0
    private const val METRES_PER_DEGREE = 6371008.8 * PI / 180

    // Route has identity equality, so entries live exactly as long as their route.
    private val cache = WeakHashMap<Route, List<Signal>>()

    /** Blocking; call on Dispatchers.IO. Returns signals on or beside the route, sorted by alongM. Empty list on any failure. */
    fun along(route: Route): List<Signal> {
        synchronized(cache) { cache[route] }?.let { return it }
        return try {
            fetch(route).also { synchronized(cache) { cache[route] = it } }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun fetch(route: Route): List<Signal> {
        val points = route.points.filterIndexed { i, _ -> route.cumulative[i] <= MAX_LENGTH_M }
        if (points.size < 2) return emptyList()

        val boxes = StringBuilder()
        var from = 0
        while (from < points.lastIndex) {
            var to = from + 1
            while (to < points.lastIndex && route.cumulative[to] - route.cumulative[from] < BOX_LENGTH_M) to++
            val part = points.subList(from, to + 1)
            val dLat = BOX_MARGIN_M / METRES_PER_DEGREE
            val dLon = dLat / cos(Math.toRadians(part[0].lat))
            boxes.append(String.format(Locale.US, "node[highway~\"^(traffic_signals|stop)$\"](%.5f,%.5f,%.5f,%.5f);",
                part.minOf { it.lat } - dLat, part.minOf { it.lon } - dLon, part.maxOf { it.lat } + dLat, part.maxOf { it.lon } + dLon))
            from = to
        }
        val query = "[out:json][timeout:25];($boxes);out;"

        return dedupe(parse(post(query), route).sortedBy { it.alongM })
    }

    private fun post(query: String): String {
        val c = Http.open(ENDPOINT, mapOf("Content-Type" to "application/x-www-form-urlencoded"), TIMEOUT_MS)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.outputStream.use { it.write("data=${URLEncoder.encode(query, "UTF-8")}".toByteArray()) }
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun parse(json: String, route: Route): List<Signal> {
        val root = JSONObject(json)
        // Overpass reports server-side timeouts as a 200 with partial data and a remark.
        if (root.optString("remark").contains("error", ignoreCase = true)) throw IOException("Overpass query failed")
        val elements = root.getJSONArray("elements")
        return (0 until elements.length()).mapNotNull { i ->
            val node = elements.getJSONObject(i)
            val kind = when (node.optJSONObject("tags")?.optString("highway")) {
                "stop" -> SignalKind.Stop
                "traffic_signals" -> SignalKind.Lights
                else -> return@mapNotNull null
            }
            val pos = LatLon(node.getDouble("lat"), node.getDouble("lon"))
            val projection = Geo.project(route, pos)
            if (projection.offsetM > (if (kind == SignalKind.Stop) MAX_STOP_OFFSET_M else MAX_OFFSET_M)) null else Signal(pos, kind, projection.alongM)
        }
    }

    /** Keeps one signal of each kind per [DEDUPE_M] of route, e.g. for multi-node junctions. */
    private fun dedupe(sorted: List<Signal>): List<Signal> {
        val last = HashMap<SignalKind, Double>()
        return sorted.filter { signal ->
            val previous = last[signal.kind]
            val keep = previous == null || signal.alongM - previous > DEDUPE_M
            if (keep) last[signal.kind] = signal.alongM
            keep
        }
    }
}

/** Map icons for [SignalKind], square with a transparent background. */
object SignalIcons {
    fun stop(sizePx: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val centre = sizePx / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        paint.color = Color.WHITE
        canvas.drawPath(octagon(centre, centre), paint)
        paint.color = Color.rgb(0xC6, 0x28, 0x28)
        canvas.drawPath(octagon(centre, centre * 0.85f), paint)

        paint.color = Color.WHITE
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = sizePx * 0.3f
        val width = paint.measureText("STOP")
        if (width > sizePx * 0.72f) paint.textSize *= sizePx * 0.72f / width
        canvas.drawText("STOP", centre, centre - (paint.ascent() + paint.descent()) / 2, paint)
        return bitmap
    }

    fun lights(sizePx: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val size = sizePx.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val body = RectF(size * 0.27f, size * 0.02f, size * 0.73f, size * 0.98f)
        val corner = size * 0.14f

        paint.color = Color.rgb(0x21, 0x21, 0x21)
        canvas.drawRoundRect(body, corner, corner, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = size * 0.04f
        paint.color = Color.WHITE
        body.inset(paint.strokeWidth / 2, paint.strokeWidth / 2)
        canvas.drawRoundRect(body, corner, corner, paint)

        paint.style = Paint.Style.FILL
        val lamps = intArrayOf(Color.rgb(0xF4, 0x43, 0x36), Color.rgb(0xFF, 0xB3, 0x00), Color.rgb(0x43, 0xC0, 0x47))
        lamps.forEachIndexed { i, color ->
            paint.color = color
            canvas.drawCircle(size / 2, size * (0.22f + 0.28f * i), size * 0.12f, paint)
        }
        return bitmap
    }

    private fun octagon(centre: Float, radius: Float) = Path().apply {
        for (i in 0 until 8) {
            val angle = PI / 8 + i * PI / 4
            val x = centre + radius * cos(angle).toFloat()
            val y = centre + radius * sin(angle).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
}
