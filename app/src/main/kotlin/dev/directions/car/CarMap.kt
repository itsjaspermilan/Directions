package dev.directions.car

import android.app.Presentation
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.location.Location
import android.os.SystemClock
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import dev.directions.AppModel
import dev.directions.data.Geo
import dev.directions.data.LatLon
import dev.directions.data.Route
import dev.directions.data.Turn
import dev.directions.data.Units
import dev.directions.routing.Guidance
import dev.directions.routing.RouteSignals
import dev.directions.routing.Signal
import dev.directions.routing.SignalIcons
import dev.directions.routing.SignalKind
import dev.directions.ui.Fmt
import dev.directions.ui.TomTomHttp
import dev.directions.ui.addOverlayLayers
import dev.directions.ui.mapStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Draws the map on the car display. The host hands over a surface; a virtual display is created on it and a
 * MapLibre view is shown there in a [Presentation], styled like the phone's map, with the current road, speed limit
 * and the next stop sign or traffic light drawn over it.
 *
 * GPS only updates once a second, so every frame the puck is moved on from the last fix at the current speed: along
 * the route while navigating, otherwise along the course. New fixes are eased in rather than jumped to.
 */
class CarMap(private val carContext: CarContext, private val model: AppModel) : SurfaceCallback {
    private val scope = MainScope()
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var view: MapView? = null
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var overlay: Overlay? = null
    private var ticker: Job? = null
    private var width = 0
    private var height = 0
    private var visible = Rect()
    private var shownRoute: Route? = null
    private var signals: List<Signal> = emptyList()
    private var signalsJob: Job? = null

    // Motion state for the per-frame camera.
    private var fix: Location? = null
    private var fixAt = 0L
    private var fixSpeed = 0.0
    private var fixAlong: Double? = null
    private var along: Double? = null
    private var pos: LatLon? = null
    private var bearing = 0f
    private var zoom = 16.5
    private var lastFrame = 0L
    private var drawn: List<Any>? = null
    private var framing = false

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!framing) return
            val now = frameTimeNanos / 1_000_000
            // Thirty frames a second is smooth on a head unit and halves the work of sixty.
            if (now - lastFrame >= 30) {
                val dt = if (lastFrame == 0L) 0.0 else (now - lastFrame).coerceAtMost(200) / 1000.0
                lastFrame = now
                step(dt)
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        val surface = container.surface ?: return
        release()
        width = container.width
        height = container.height
        if (visible.isEmpty) visible = Rect(0, 0, width, height)
        val vd = carContext.getSystemService(DisplayManager::class.java).createVirtualDisplay(
            "DirectionsCarMap", width, height, container.dpi, surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
        )
        display = vd
        MapLibre.getInstance(carContext.applicationContext)
        TomTomHttp.install()
        val p = Presentation(carContext, vd.display)
        val root = FrameLayout(p.context)
        // A TextureView map composes with the overlay views drawn above it; a SurfaceView would sit on its own layer.
        val v = MapView(p.context, org.maplibre.android.maps.MapLibreMapOptions.createFromAttributes(p.context).textureMode(true))
        root.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        overlay = Overlay(root).also { it.place(visible) }
        p.setContentView(root)
        p.show()
        presentation = p
        view = v
        v.onCreate(null)
        v.onStart()
        v.onResume()
        v.setMaximumFps(30)
        v.getMapAsync { m ->
            map = m
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isAttributionEnabled = false
            m.uiSettings.isCompassEnabled = false
            m.uiSettings.setAllGesturesEnabled(false)
            val dark = carContext.isDarkMode
            scope.launch {
                val builder = withContext(Dispatchers.IO) { mapStyle(carContext, dark) }
                if (map !== m) return@launch
                m.setStyle(builder) { s ->
                    addOverlayLayers(s, dark)
                    style = s
                    shownRoute = null
                    drawn = null
                    update()
                    framing = true
                    lastFrame = 0L
                    Choreographer.getInstance().postFrameCallback(frame)
                }
            }
        }
        ticker = scope.launch {
            while (isActive) {
                update()
                delay(1000)
            }
        }
    }

    // The part of the surface not covered by the template's cards; the camera keeps the user inside it.
    override fun onVisibleAreaChanged(visibleArea: Rect) {
        visible = Rect(visibleArea)
        overlay?.place(visible)
        drawn = null
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) = release()

    fun destroy() {
        release()
        scope.cancel()
    }

    private fun release() {
        framing = false
        Choreographer.getInstance().removeFrameCallback(frame)
        ticker?.cancel()
        ticker = null
        signalsJob?.cancel()
        view?.run { onPause(); onStop(); onDestroy() }
        presentation?.dismiss()
        display?.release()
        view = null
        presentation = null
        display = null
        overlay = null
        map = null
        style = null
    }

    private val navigating get() = model.current is dev.directions.Screen.Navigating && model.route != null

    private fun lineOf(points: List<LatLon>) =
        FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(points.map { Point.fromLngLat(it.lon, it.lat) })))

    private fun pointsOf(points: List<LatLon>) = FeatureCollection.fromFeatures(points.map { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) })

    /** Once a second: route, stops and the overlay's road name, speed limit and next signal. */
    private fun update() {
        val s = style ?: return
        val route = model.route.takeIf { navigating }
        if (route !== shownRoute) {
            shownRoute = route
            s.getSourceAs<GeoJsonSource>("route")?.setGeoJson(route?.let { lineOf(it.points) } ?: FeatureCollection.fromFeatures(emptyList<Feature>()))
            s.getSourceAs<GeoJsonSource>("dest")?.setGeoJson(pointsOf(listOfNotNull(model.destination?.pos.takeIf { route != null })))
            showSignals(s, emptyList())
            signalsJob?.cancel()
            if (route != null) signalsJob = scope.launch {
                val found = withContext(Dispatchers.IO) { RouteSignals.along(route) }
                if (shownRoute === route) style?.let { showSignals(it, found) }
            }
        }
        s.getSourceAs<GeoJsonSource>("stops")?.setGeoJson(pointsOf(if (route != null) model.stops.map { it.pos } else emptyList()))
        overlay?.show(route)
    }

    private fun showSignals(s: Style, list: List<Signal>) {
        signals = list
        s.getSourceAs<GeoJsonSource>("signals")?.setGeoJson(FeatureCollection.fromFeatures(list.map {
            Feature.fromGeometry(Point.fromLngLat(it.pos.lon, it.pos.lat)).apply {
                addStringProperty("icon", if (it.kind == SignalKind.Stop) "sig-stop" else "sig-lights")
            }
        }))
    }

    /** Advances the puck and camera by [dt] seconds. */
    private fun step(dt: Double) {
        val m = map ?: return
        val s = style ?: return
        val route = model.route.takeIf { navigating }
        val raw = model.tracker.rawLocation
        if (raw == null) {
            s.getSourceAs<GeoJsonSource>("me")?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (raw !== fix) onFix(raw, route, now)

        // Dead-reckon from the last fix, at most a couple of seconds ahead if fixes stop coming.
        val ahead = fixSpeed * ((now - fixAt).coerceAtMost(2000) / 1000.0)
        val ease = 1 - exp(-dt / 0.35)
        val fa = fixAlong
        val target: LatLon
        val course: Float
        if (route != null && fa != null) {
            val goal = (fa + ahead).coerceAtMost(route.totalM)
            val a = along
            val next = if (a == null || abs(goal - a) > 150) goal else a + (goal - a) * ease
            along = next
            target = pointAt(route, next)
            // Look a little ahead so the view turns with the road rather than snapping at each vertex.
            course = bearingOf(pointAt(route, next - 8), pointAt(route, next + 30))
            pos = target
        } else {
            along = null
            val f = LatLon(raw.latitude, raw.longitude)
            course = model.tracker.bearing
            target = offset(f, course, ahead)
            val p = pos
            pos = if (p == null || Geo.distance(p, target) > 200) target
            else LatLon(p.lat + (target.lat - p.lat) * ease, p.lon + (target.lon - p.lon) * ease)
        }
        val nav = route != null
        val wanted = if (nav || fixSpeed > 1) course else bearing
        bearing = (bearing + delta(bearing, wanted) * (1 - exp(-dt / 0.5)).toFloat() + 360f) % 360f
        // Zoom out with speed so there's more road ahead on highways.
        val zoomTarget = if (nav) 17.2 - ((fixSpeed - 8) / 22).coerceIn(0.0, 1.0) * 1.7 else 14.0
        zoom += (zoomTarget - zoom) * (1 - exp(-dt / 2.0))

        val p = pos ?: return
        val key = listOf((p.lat * 2e6).roundToInt(), (p.lon * 2e6).roundToInt(), (bearing * 5).roundToInt(), (zoom * 100).roundToInt(), nav, visible)
        if (key == drawn) return
        drawn = key
        s.getSourceAs<GeoJsonSource>("me")?.setGeoJson(Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply {
            if (nav) { addBooleanProperty("nav", true); addNumberProperty("hdg", bearing) }
            else if (fixSpeed > 1) addNumberProperty("hdg", course)
        })
        // While driving, the puck sits low in the visible area so more of the road ahead shows.
        val top = visible.top + if (nav) visible.height() * 2 / 5 else 0
        val camera = CameraPosition.Builder()
            .target(LatLng(p.lat, p.lon))
            .zoom(zoom)
            .bearing(if (nav) bearing.toDouble() else 0.0)
            .tilt(if (nav) 50.0 else 0.0)
            .padding(visible.left.toDouble(), top.toDouble(), (width - visible.right).toDouble(), (height - visible.bottom).toDouble())
            .build()
        m.moveCamera(CameraUpdateFactory.newCameraPosition(camera))
    }

    private fun onFix(l: Location, route: Route?, now: Long) {
        val prev = fix
        val p = LatLon(l.latitude, l.longitude)
        fixSpeed = when {
            l.hasSpeed() && l.speed > 0.3f -> l.speed.toDouble()
            // Without a reported speed (some providers), derive it from the last two fixes.
            prev != null && l.time > prev.time -> (Geo.distance(LatLon(prev.latitude, prev.longitude), p) / ((l.time - prev.time) / 1000.0)).coerceAtMost(70.0)
            else -> 0.0
        }
        if (fixSpeed < 0.5) fixSpeed = 0.0
        fix = l
        fixAt = now
        fixAlong = route?.let { r -> Geo.project(r, p).takeIf { it.offsetM < 35 }?.alongM }
    }

    private fun pointAt(r: Route, along: Double): LatLon {
        val c = r.cumulative
        if (r.points.size < 2 || along <= 0) return r.points.first()
        if (along >= c.last()) return r.points.last()
        var lo = 0
        var hi = c.lastIndex
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (c[mid] <= along) lo = mid else hi = mid
        }
        val span = c[hi] - c[lo]
        val t = if (span <= 0) 0.0 else (along - c[lo]) / span
        val a = r.points[lo]
        val b = r.points[hi]
        return LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
    }

    private fun bearingOf(a: LatLon, b: LatLon): Float {
        val y = sin(Math.toRadians(b.lon - a.lon)) * cos(Math.toRadians(b.lat))
        val x = cos(Math.toRadians(a.lat)) * sin(Math.toRadians(b.lat)) - sin(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * cos(Math.toRadians(b.lon - a.lon))
        return ((Math.toDegrees(atan2(y, x)) + 360) % 360).toFloat()
    }

    private fun offset(p: LatLon, course: Float, metres: Double): LatLon {
        if (metres <= 0) return p
        val r = Math.toRadians(course.toDouble())
        return LatLon(p.lat + metres * cos(r) / 111_320.0, p.lon + metres * sin(r) / (111_320.0 * cos(Math.toRadians(p.lat))))
    }

    private fun delta(from: Float, to: Float) = ((to - from + 540f) % 360f) - 180f

    /** Plain views over the map: the road being driven (bottom), the speed limit (bottom right) and the next signal (top). */
    private inner class Overlay(private val root: FrameLayout) {
        private val ctx = root.context
        private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics)
        private fun pill(fill: Int, stroke: Int = 0) = GradientDrawable().apply {
            cornerRadius = dp(14f)
            setColor(fill)
            if (stroke != 0) setStroke(dp(3f).toInt(), stroke)
        }

        private val road = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            background = pill(0xE6202124.toInt())
            setPadding(dp(16f).toInt(), dp(6f).toInt(), dp(16f).toInt(), dp(6f).toInt())
            visibility = View.GONE
        }
        private val limit = TextView(ctx).apply {
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22f)
            // Same round sign as on the phone.
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE); setStroke(dp(5f).toInt(), 0xFFD32F2F.toInt()) }
            visibility = View.GONE
        }
        private val signalIcon = ImageView(ctx)
        private val signalText = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f).toInt(), 0, 0, 0)
        }
        private val signal = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pill(0xE6202124.toInt())
            setPadding(dp(10f).toInt(), dp(6f).toInt(), dp(14f).toInt(), dp(6f).toInt())
            addView(signalIcon, LinearLayout.LayoutParams(dp(30f).toInt(), dp(30f).toInt()))
            addView(signalText)
            visibility = View.GONE
        }
        private val stopIcon = SignalIcons.stop(96)
        private val lightsIcon = SignalIcons.lights(96)

        // Sized to the visible area, so its children can simply sit in its corners.
        private val area = FrameLayout(ctx)

        init {
            root.addView(area, FrameLayout.LayoutParams(0, 0, Gravity.TOP or Gravity.START))
            val margin = dp(12f).toInt()
            fun add(v: View, gravity: Int, size: Int = FrameLayout.LayoutParams.WRAP_CONTENT) =
                area.addView(v, FrameLayout.LayoutParams(size, size, gravity).apply { setMargins(margin, margin, margin, margin) })
            add(road, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            add(limit, Gravity.BOTTOM or Gravity.END, dp(56f).toInt())
            add(signal, Gravity.TOP or Gravity.START)
        }

        fun place(rect: Rect) {
            (area.layoutParams as FrameLayout.LayoutParams).apply {
                width = rect.width()
                height = rect.height()
                leftMargin = rect.left
                topMargin = rect.top
            }
            area.requestLayout()
        }

        fun show(route: Route?) {
            val a = along
            if (route == null || a == null) {
                road.visibility = View.GONE
                limit.visibility = View.GONE
                signal.visibility = View.GONE
                return
            }
            val index = route.steps.indexOfFirst { it.turn != Turn.Start && route.cumulative[it.shapeIndex.coerceIn(0, route.points.lastIndex)] > a + 3 }
            val name = Guidance.roadBefore(route, if (index < 0) route.steps.size else index)
            road.text = name
            road.visibility = if (name != null) View.VISIBLE else View.GONE

            val units = model.store.units
            val point = route.cumulative.indexOfFirst { it >= a }.coerceAtLeast(0)
            val kmh = route.speedLimitAt(point)?.takeIf { it > 0 }
            if (kmh != null) {
                limit.text = (if (units == Units.Imperial) (kmh / 1.609344).roundToInt() else kmh).toString()
                limit.visibility = View.VISIBLE
            } else limit.visibility = View.GONE

            val next = signals.firstOrNull { it.alongM > a + 5 }?.takeIf { it.alongM - a < 500 }
            if (next != null) {
                signalIcon.setImageBitmap(if (next.kind == SignalKind.Stop) stopIcon else lightsIcon)
                signalText.text = Fmt.distance(next.alongM - a, units)
                signal.visibility = View.VISIBLE
            } else signal.visibility = View.GONE
        }
    }
}
