package dev.directions.ui

import dev.directions.data.Turn
import dev.directions.data.Units
import kotlin.math.roundToInt

object Fmt {
    fun distance(m: Double, units: Units): String = when (units) {
        Units.Metric -> when {
            m < 100 -> "${m.roundToInt()} m"
            m < 950 -> "${(m / 10).roundToInt() * 10} m"
            else -> "%.1f km".format(m / 1000).replace(".0 km", " km")
        }
        Units.Imperial -> {
            val ft = m * 3.28084
            if (ft < 900) "${(ft / 50).roundToInt() * 50} ft" else "%.1f mi".format(m / 1609.344)
        }
    }

    fun duration(s: Double): String {
        val min = (s / 60).roundToInt()
        return if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
    }

    fun clock(etaS: Double): String {
        val c = java.util.Calendar.getInstance().apply { add(java.util.Calendar.SECOND, etaS.roundToInt()) }
        return java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(c.time)
    }

    /** Rotation of an "up" arrow for each manoeuvre. */
    fun rotation(t: Turn): Float = when (t) {
        Turn.SlightLeft, Turn.KeepLeft, Turn.RampLeft -> -45f
        Turn.MergeLeft -> -20f
        Turn.MergeRight -> 20f
        Turn.Left, Turn.ExitLeft -> -90f
        Turn.SharpLeft -> -135f
        Turn.SlightRight, Turn.KeepRight, Turn.RampRight -> 45f
        Turn.Right, Turn.ExitRight -> 90f
        Turn.SharpRight -> 135f
        Turn.UTurn -> 180f
        else -> 0f
    }
}
