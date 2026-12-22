package dev.directions.ui

import android.content.Context
import dev.directions.net.Http
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Dark map theme. OpenFreeMap has no dark style, so the Liberty style JSON is fetched (and cached for offline use)
 * and its colours are remapped in HSL, with a true-black ground and very dark surfaces so OLED screens leave most pixels off. The tiles are unchanged, so downloaded offline maps keep working.
 */
object MapStyle {
    private const val URL = "https://tiles.openfreemap.org/styles/liberty"
    private const val CACHE = "liberty-style.json"
    private const val VERSION = "v2"

    private enum class Kind { Surface, Line, Text, Halo }

    private val kinds = mapOf(
        "background-color" to Kind.Surface, "fill-color" to Kind.Surface, "fill-extrusion-color" to Kind.Surface,
        "fill-outline-color" to Kind.Line, "line-color" to Kind.Line,
        "text-color" to Kind.Text, "text-halo-color" to Kind.Halo,
    )

    fun darkJson(context: Context): String? {
        val file = File(context.filesDir, "$VERSION-$CACHE")
        val raw = runCatching { Http.getString(URL).also { file.writeText(it) } }.getOrNull()
            ?: file.takeIf { it.exists() }?.readText()
            ?: return null
        return runCatching { darken(JSONObject(raw)).toString() }.getOrNull()
    }

    private fun darken(style: JSONObject): JSONObject {
        val layers = style.getJSONArray("layers")
        for (i in 0 until layers.length()) {
            val layer = layers.getJSONObject(i)
            val paint = layer.optJSONObject("paint") ?: continue
            // Pure black ground: OLED pixels that are off draw no power.
            if (layer.optString("type") == "background") { paint.put("background-color", "#000000"); continue }
            for (key in paint.keys().asSequence().toList()) {
                val kind = kinds[key] ?: continue
                paint.put(key, walk(paint.get(key), kind))
            }
        }
        return style
    }

    private fun walk(v: Any, kind: Kind): Any = when (v) {
        is String -> parse(v)?.let { remap(it, kind) } ?: v
        is JSONArray -> JSONArray().also { out -> for (i in 0 until v.length()) out.put(walk(v.get(i), kind)) }
        is JSONObject -> JSONObject().also { out -> v.keys().forEach { k -> out.put(k, walk(v.get(k), kind)) } }
        else -> v
    }

    private class Hsla(val h: Double, val s: Double, val l: Double, val a: Double)

    // Liberty's land and roads are warm tan/orange, which reads as brown once darkened. Warm hues are moved to a cool blue-grey;
    // water, parks and other hues are left alone.
    private fun remap(c: Hsla, kind: Kind): String {
        val warm = c.s > 0.02 && (c.h < 75 || c.h > 335)
        val h = if (warm) 218.0 else c.h
        val (s, l) = when (kind) {
            Kind.Surface -> (if (warm) minOf(c.s, 0.5) * 0.25 else c.s * 0.4) to 0.008 + 0.075 * c.l
            Kind.Line -> (if (warm) minOf(c.s, 0.5) * 0.2 else c.s * 0.3) to 0.13 + 0.40 * c.l
            Kind.Text -> (if (warm) 0.1 else c.s * 0.6) to 0.95 - 0.7 * c.l
            Kind.Halo -> (if (warm) 0.1 else c.s * 0.5) to 0.06 + 0.08 * c.l
        }
        return "hsla(${"%.1f".format(h)},${"%.1f".format(s * 100)}%,${"%.1f".format(l * 100)}%,${"%.3f".format(c.a)})"
    }

    private val func = Regex("""^(rgba?|hsla?)\(\s*([^)]*)\)$""")

    private fun parse(str: String): Hsla? {
        val t = str.trim().lowercase()
        if (t.startsWith("#")) {
            val hex = t.drop(1).let { if (it.length <= 4) it.map { ch -> "$ch$ch" }.joinToString("") else it }
            if (hex.length != 6 && hex.length != 8) return null
            val n = hex.chunked(2).map { it.toIntOrNull(16) ?: return null }
            return fromRgb(n[0], n[1], n[2], if (n.size == 4) n[3] / 255.0 else 1.0)
        }
        val m = func.matchEntire(t) ?: return null
        val parts = m.groupValues[2].split(',', ' ', '/').filter { it.isNotBlank() }
        fun num(s: String, pct: Double = 1.0) = s.removeSuffix("%").toDoubleOrNull()?.let { if (s.endsWith("%")) it / 100 * pct else it }
        return if (m.groupValues[1].startsWith("rgb")) {
            if (parts.size < 3) return null
            fromRgb(num(parts[0], 255.0)!!.toInt(), num(parts[1], 255.0)!!.toInt(), num(parts[2], 255.0)!!.toInt(),
                parts.getOrNull(3)?.let { num(it) } ?: 1.0)
        } else {
            if (parts.size < 3) return null
            Hsla(parts[0].removeSuffix("deg").toDoubleOrNull() ?: return null,
                num(parts[1]) ?: return null, num(parts[2]) ?: return null,
                parts.getOrNull(3)?.let { num(it) } ?: 1.0)
        }
    }

    private fun fromRgb(r: Int, g: Int, b: Int, a: Double): Hsla {
        val rf = r / 255.0; val gf = g / 255.0; val bf = b / 255.0
        val mx = max(rf, max(gf, bf)); val mn = min(rf, min(gf, bf))
        val l = (mx + mn) / 2
        val d = mx - mn
        if (d == 0.0) return Hsla(0.0, 0.0, l, a)
        val s = d / (1 - abs(2 * l - 1))
        val h = when (mx) {
            rf -> ((gf - bf) / d).mod(6.0)
            gf -> (bf - rf) / d + 2
            else -> (rf - gf) / d + 4
        } * 60
        return Hsla(h, s, l, a)
    }
}
