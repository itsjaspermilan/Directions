package dev.directions.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.DateTimeWithZone
import androidx.car.app.model.Distance
import androidx.car.app.model.Template
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.navigation.model.Destination
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.car.app.navigation.model.Trip
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import dev.directions.AppModel
import dev.directions.data.Geo
import dev.directions.data.Turn
import dev.directions.data.Units
import dev.directions.routing.Guidance
import dev.directions.routing.NavState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.TimeZone
import kotlin.math.roundToInt

/** Turn-by-turn guidance on the car display, driven by the same route and tracker as the phone's navigation screen. */
class CarNavigationScreen(carContext: CarContext, private val model: AppModel) : Screen(carContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val nav = carContext.getCarService(NavigationManager::class.java)
    private var state: NavState? = null
    private var lastReroute = 0L
    private var ended = false
    private var shown: List<Any>? = null

    init {
        nav.setNavigationManagerCallback(object : NavigationManagerCallback {
            override fun onStopNavigation() = end()
            override fun onAutoDriveEnabled() {}
        })
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                nav.navigationStarted()
                scope.launch {
                    while (true) {
                        tick()
                        delay(1000)
                    }
                }
            }

            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
                if (!ended) nav.navigationEnded()
                nav.clearNavigationManagerCallback()
            }
        })
    }

    private fun end() {
        if (ended) return
        ended = true
        model.popTo(dev.directions.Screen.Home)
        nav.navigationEnded()
        screenManager.popToRoot()
    }

    private suspend fun tick() {
        val route = model.route
        if (route == null || model.current !is dev.directions.Screen.Navigating) return end()
        val loc = model.tracker.location ?: return
        val s = Guidance.update(route, loc, model.tracker.accuracy)
        state = s
        model.stops.removeAll { Geo.distance(it.pos, loc) < 60 }
        if (s.arrived) return end()
        // The host rate-limits template updates, so only send one when something visible changes.
        val key = listOf(System.identityHashCode(route), route.steps.indexOf(s.step), (s.distanceToStepM / 10).roundToInt(), (s.remainingM / 100).roundToInt(), (System.currentTimeMillis() / 1000 + etaSeconds(s)) / 60)
        if (key != shown) {
            shown = key
            invalidate()
        }
        updateTrip(route, s)
        if (s.offRoute && System.currentTimeMillis() - lastReroute > 8000) {
            lastReroute = System.currentTimeMillis()
            model.computeRoute(keepOnError = true)
        }
    }

    private fun distance(metres: Double): Distance {
        val m = metres.coerceAtLeast(0.0)
        return when (model.store.units) {
        Units.Metric -> if (m < 1000) Distance.create(m.roundToInt().toDouble(), Distance.UNIT_METERS)
        else Distance.create(m / 1000, Distance.UNIT_KILOMETERS)
        Units.Imperial -> if (m * 3.28084 < 900) Distance.create((m * 3.28084).roundToInt().toDouble(), Distance.UNIT_FEET)
        else Distance.create(m / 1609.344, Distance.UNIT_MILES)
        }
    }

    private fun maneuver(t: Turn): Maneuver = Maneuver.Builder(
        when (t) {
            Turn.Start -> Maneuver.TYPE_DEPART
            Turn.Straight -> Maneuver.TYPE_STRAIGHT
            Turn.SlightLeft -> Maneuver.TYPE_TURN_SLIGHT_LEFT
            Turn.Left -> Maneuver.TYPE_TURN_NORMAL_LEFT
            Turn.SharpLeft -> Maneuver.TYPE_TURN_SHARP_LEFT
            Turn.SlightRight -> Maneuver.TYPE_TURN_SLIGHT_RIGHT
            Turn.Right -> Maneuver.TYPE_TURN_NORMAL_RIGHT
            Turn.SharpRight -> Maneuver.TYPE_TURN_SHARP_RIGHT
            Turn.UTurn -> Maneuver.TYPE_U_TURN_LEFT
            Turn.Roundabout -> Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW
            Turn.ExitLeft -> Maneuver.TYPE_OFF_RAMP_NORMAL_LEFT
            Turn.ExitRight -> Maneuver.TYPE_OFF_RAMP_NORMAL_RIGHT
            Turn.Arrive -> Maneuver.TYPE_DESTINATION
        },
    ).setIcon(TurnIcons.of(t)).apply { if (t == Turn.Roundabout) setRoundaboutExitNumber(1) }.build()

    private fun step(s: dev.directions.data.Step): Step =
        Step.Builder(s.text).setManeuver(maneuver(s.turn)).apply { s.street?.let { setRoad(it) } }.build()

    private fun etaSeconds(s: NavState) = s.etaS.toLong().coerceAtLeast(0)

    private fun arrival(s: NavState) = DateTimeWithZone.create(System.currentTimeMillis() + etaSeconds(s) * 1000, TimeZone.getDefault())

    private fun estimate(s: NavState) =
        TravelEstimate.Builder(distance(s.remainingM), arrival(s)).setRemainingTimeSeconds(etaSeconds(s)).build()

    private fun updateTrip(route: dev.directions.data.Route, s: NavState) {
        val dest = model.destination ?: return
        nav.updateTrip(
            Trip.Builder()
                .addDestination(Destination.Builder().setName(dest.name).setAddress(dest.subtitle).build(), estimate(s))
                .addStep(step(s.step), TravelEstimate.Builder(distance(s.distanceToStepM), arrival(s)).build())
                .setLoading(false)
                .build(),
        )
    }

    override fun onGetTemplate(): Template {
        val route = model.route
        val s = state
        val routing = if (route == null || s == null) RoutingInfo.Builder().setLoading(true).build()
        else {
            val b = RoutingInfo.Builder().setCurrentStep(step(s.step), distance(s.distanceToStepM))
            val following = route.steps.getOrNull(route.steps.indexOf(s.step) + 1)
            if (following != null) b.setNextStep(step(following))
            b.build()
        }
        return NavigationTemplate.Builder()
            .setNavigationInfo(routing)
            .apply { s?.let { setDestinationTravelEstimate(estimate(it)) } }
            .setActionStrip(ActionStrip.Builder().addAction(Action.Builder().setTitle("End").setOnClickListener { end() }.build()).build())
            .setBackgroundColor(CarColor.SECONDARY)
            .build()
    }
}
