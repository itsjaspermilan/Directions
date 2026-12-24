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
import androidx.car.app.navigation.model.Lane
import androidx.car.app.navigation.model.LaneDirection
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
import dev.directions.data.LaneInfo
import dev.directions.data.Route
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
    private val voice = Voice(carContext)
    private var state: NavState? = null
    private var lastReroute = 0L
    private var ended = false
    private var shown: List<Any?>? = null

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
                voice.shutdown()
                if (!ended) nav.navigationEnded()
                nav.clearNavigationManagerCallback()
            }
        })
    }

    private fun end() {
        if (ended) return
        ended = true
        // When the phone ended the trip it has already moved on; don't pull it back to the home screen.
        if (model.current is dev.directions.Screen.Navigating) model.popTo(dev.directions.Screen.Home)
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
        voice.update(route, s, model.tracker.speed, model.store.units, model.destination?.name)
        if (s.arrived) return end()
        // The host rate-limits template updates, so only send one when something visible changes.
        val key = listOf(
            System.identityHashCode(route), s.stepIndex, (s.distanceToStepM / 10).roundToInt(), (s.remainingM / 100).roundToInt(),
            (System.currentTimeMillis() / 1000 + etaSeconds(s)) / 60, lanesFor(route, s) != null, Voice.muted,
        )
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

    private fun maneuver(s: dev.directions.data.Step): Maneuver {
        val exit = s.roundaboutExit
        val type = when (s.turn) {
            Turn.Start -> Maneuver.TYPE_DEPART
            Turn.Straight -> Maneuver.TYPE_STRAIGHT
            Turn.SlightLeft -> Maneuver.TYPE_TURN_SLIGHT_LEFT
            Turn.Left -> Maneuver.TYPE_TURN_NORMAL_LEFT
            Turn.SharpLeft -> Maneuver.TYPE_TURN_SHARP_LEFT
            Turn.SlightRight -> Maneuver.TYPE_TURN_SLIGHT_RIGHT
            Turn.Right -> Maneuver.TYPE_TURN_NORMAL_RIGHT
            Turn.SharpRight -> Maneuver.TYPE_TURN_SHARP_RIGHT
            Turn.UTurn -> Maneuver.TYPE_U_TURN_LEFT
            // Counter-clockwise: right-hand traffic. The exit number is required for ENTER_AND_EXIT.
            Turn.Roundabout -> if (exit != null) Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW else Maneuver.TYPE_ROUNDABOUT_ENTER_CCW
            Turn.ExitLeft -> Maneuver.TYPE_OFF_RAMP_NORMAL_LEFT
            Turn.ExitRight -> Maneuver.TYPE_OFF_RAMP_NORMAL_RIGHT
            Turn.KeepLeft -> Maneuver.TYPE_KEEP_LEFT
            Turn.KeepRight -> Maneuver.TYPE_KEEP_RIGHT
            Turn.Merge -> Maneuver.TYPE_MERGE_SIDE_UNSPECIFIED
            Turn.MergeLeft -> Maneuver.TYPE_MERGE_LEFT
            Turn.MergeRight -> Maneuver.TYPE_MERGE_RIGHT
            Turn.RampLeft -> Maneuver.TYPE_ON_RAMP_SLIGHT_LEFT
            Turn.RampRight -> Maneuver.TYPE_ON_RAMP_SLIGHT_RIGHT
            Turn.Arrive -> Maneuver.TYPE_DESTINATION
        }
        return Maneuver.Builder(type).setIcon(TurnIcons.of(s.turn, exit))
            .apply { if (s.turn == Turn.Roundabout && exit != null) setRoundaboutExitNumber(exit) }.build()
    }

    /** The card shows only where to go: the street, the exit, or the destination's name. */
    private fun cue(s: dev.directions.data.Step): String =
        if (s.turn == Turn.Arrive) model.destination?.name ?: s.label else s.label

    private fun step(s: dev.directions.data.Step, lanes: LaneInfo? = null): Step =
        Step.Builder(cue(s)).setManeuver(maneuver(s)).apply {
            s.street?.let { setRoad(it) }
            if (lanes != null) {
                lanes.lanes.forEach { l ->
                    addLane(Lane.Builder().apply {
                        l.directions.forEach { d -> addDirection(LaneDirection.create(laneShape(d), d == l.follow)) }
                    }.build())
                }
                setLanesImage(TurnIcons.lanes(lanes.lanes))
            }
        }.build()

    private fun laneShape(d: String) = when (d) {
        "STRAIGHT" -> LaneDirection.SHAPE_STRAIGHT
        "SLIGHT_LEFT" -> LaneDirection.SHAPE_SLIGHT_LEFT
        "LEFT" -> LaneDirection.SHAPE_NORMAL_LEFT
        "SHARP_LEFT" -> LaneDirection.SHAPE_SHARP_LEFT
        "LEFT_U_TURN" -> LaneDirection.SHAPE_U_TURN_LEFT
        "SLIGHT_RIGHT" -> LaneDirection.SHAPE_SLIGHT_RIGHT
        "RIGHT" -> LaneDirection.SHAPE_NORMAL_RIGHT
        "SHARP_RIGHT" -> LaneDirection.SHAPE_SHARP_RIGHT
        "RIGHT_U_TURN" -> LaneDirection.SHAPE_U_TURN_RIGHT
        else -> LaneDirection.SHAPE_UNKNOWN
    }

    /**
     * The lane layout for the coming manoeuvre: a lane section between here and the turn that ends close to it.
     * Phone GPS can't tell which lane the car is in, so this shows the lanes to be in rather than the current one.
     */
    private fun lanesFor(route: Route, s: NavState): LaneInfo? {
        if (s.distanceToStepM > 1500 || s.step.turn == Turn.Arrive) return null
        val last = route.points.lastIndex
        val stepAt = route.cumulative[s.step.shapeIndex.coerceIn(0, last)]
        return route.lanes.firstOrNull { l ->
            route.cumulative[l.endIndex.coerceIn(0, last)] >= s.alongM &&
                stepAt - route.cumulative[l.endIndex.coerceIn(0, last)] in -50.0..200.0 &&
                l.lanes.size >= 2 && l.lanes.any { it.follow != null }
        }
    }

    private fun etaSeconds(s: NavState) = s.etaS.toLong().coerceAtLeast(0)

    private fun arrival(s: NavState) = DateTimeWithZone.create(System.currentTimeMillis() + etaSeconds(s) * 1000, TimeZone.getDefault())

    private fun estimate(s: NavState) =
        TravelEstimate.Builder(distance(s.remainingM), arrival(s)).setRemainingTimeSeconds(etaSeconds(s)).build()

    private fun updateTrip(route: Route, s: NavState) {
        val dest = model.destination ?: return
        nav.updateTrip(
            Trip.Builder()
                .addDestination(Destination.Builder().setName(dest.name).setAddress(dest.subtitle).build(), estimate(s))
                .addStep(step(s.step), TravelEstimate.Builder(distance(s.distanceToStepM), arrival(s)).build())
                .apply { s.road?.let { setCurrentRoad(it) } }
                .setLoading(false)
                .build(),
        )
    }

    override fun onGetTemplate(): Template {
        val route = model.route
        val s = state
        val routing = if (route == null || s == null) RoutingInfo.Builder().setLoading(true).build()
        else {
            val b = RoutingInfo.Builder().setCurrentStep(step(s.step, lanesFor(route, s)), distance(s.distanceToStepM))
            route.steps.getOrNull(s.stepIndex + 1)?.let { b.setNextStep(step(it)) }
            b.build()
        }
        val actions = ActionStrip.Builder()
            .addAction(Action.Builder().setTitle(if (Voice.muted) "Unmute" else "Mute").setOnClickListener {
                Voice.muted = !Voice.muted
                invalidate()
            }.build())
            .addAction(Action.Builder().setTitle("End").setOnClickListener { end() }.build())
            .build()
        return NavigationTemplate.Builder()
            .setNavigationInfo(routing)
            .apply { s?.let { setDestinationTravelEstimate(estimate(it)) } }
            .setActionStrip(actions)
            .setBackgroundColor(CarColor.SECONDARY)
            .build()
    }
}
