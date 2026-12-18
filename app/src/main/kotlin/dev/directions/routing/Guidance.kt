package dev.directions.routing

import dev.directions.data.Geo
import dev.directions.data.LatLon
import dev.directions.data.Route
import dev.directions.data.Step
import dev.directions.data.Turn

data class NavState(
    val step: Step,
    val distanceToStepM: Double,
    val remainingM: Double,
    val etaS: Double,
    val offRoute: Boolean,
    val arrived: Boolean,
    val alongM: Double,
)

object Guidance {
    private const val OFF_ROUTE_M = 45.0
    private const val ARRIVE_M = 30.0

    fun update(route: Route, loc: LatLon, accuracyM: Float): NavState {
        val proj = Geo.project(route, loc)
        val along = proj.alongM
        val remaining = (route.totalM - along).coerceAtLeast(0.0)
        val eta = if (route.totalM > 0) route.durationS * remaining / route.totalM else 0.0
        val next = route.steps.firstOrNull { it.turn != Turn.Start && route.cumulative[it.shapeIndex.coerceIn(0, route.points.lastIndex)] > along + 3 }
            ?: route.steps.last()
        val toStep = (route.cumulative[next.shapeIndex.coerceIn(0, route.points.lastIndex)] - along).coerceAtLeast(0.0)
        val tolerance = maxOf(OFF_ROUTE_M, accuracyM.toDouble() * 1.5)
        return NavState(
            step = next,
            distanceToStepM = toStep,
            remainingM = remaining,
            etaS = eta,
            offRoute = proj.offsetM > tolerance,
            arrived = remaining < ARRIVE_M || Geo.distance(loc, route.points.last()) < ARRIVE_M,
            alongM = along,
        )
    }
}
