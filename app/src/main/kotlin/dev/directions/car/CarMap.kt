package dev.directions.car

import android.app.Presentation
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import dev.directions.AppModel
import dev.directions.data.Geo
import dev.directions.data.LatLon
import dev.directions.data.Route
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

/**
 * Draws the map on the car display. The host hands over a surface; a virtual display is created on it and a
 * MapLibre view is shown there in a [Presentation], styled exactly like the phone's map.
 */
class CarMap(private val carContext: CarContext, private val model: AppModel) : SurfaceCallback {
    private val scope = MainScope()
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var view: MapView? = null
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var ticker: Job? = null
    private var width = 0
    private var height = 0
    private var visible = Rect()
    private var shownRoute: Route? = null
    private var lastCam: Pair<LatLon, Float>? = null
    private var lastNav = false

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
        val v = MapView(p.context)
        p.setContentView(v)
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
                    lastCam = null
                    update()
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
        lastCam = null
        update()
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) = release()

    fun destroy() {
        release()
        scope.cancel()
    }

    private fun release() {
        ticker?.cancel()
        ticker = null
        view?.run { onPause(); onStop(); onDestroy() }
        presentation?.dismiss()
        display?.release()
        view = null
        presentation = null
        display = null
        map = null
        style = null
    }

    private fun lineOf(points: List<LatLon>) =
        FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(points.map { Point.fromLngLat(it.lon, it.lat) })))

    private fun pointsOf(points: List<LatLon>) = FeatureCollection.fromFeatures(points.map { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) })

    private fun update() {
        val m = map ?: return
        val s = style ?: return
        val nav = model.current is dev.directions.Screen.Navigating
        val route = model.route.takeIf { nav }
        if (route !== shownRoute) {
            shownRoute = route
            s.getSourceAs<GeoJsonSource>("route")?.setGeoJson(route?.let { lineOf(it.points) } ?: FeatureCollection.fromFeatures(emptyList<Feature>()))
            s.getSourceAs<GeoJsonSource>("dest")?.setGeoJson(pointsOf(listOfNotNull(model.destination?.pos.takeIf { route != null })))
        }
        s.getSourceAs<GeoJsonSource>("stops")?.setGeoJson(pointsOf(if (route != null) model.stops.map { it.pos } else emptyList()))
        val loc = model.tracker.location
        s.getSourceAs<GeoJsonSource>("me")?.setGeoJson(pointsOf(listOfNotNull(loc)))
        if (loc == null) return

        val bearing = if (nav) model.tracker.bearing else 0f
        val last = lastCam
        if (nav == lastNav && last != null && Geo.distance(last.first, loc) < (if (nav) 4.0 else 50.0) && abs(((bearing - last.second + 540f) % 360f) - 180f) < 5f) return
        lastCam = loc to bearing
        lastNav = nav
        // While driving, the user's dot sits low in the visible area so more of the road ahead shows.
        val top = visible.top + if (nav) visible.height() / 3 else 0
        val camera = CameraPosition.Builder()
            .target(LatLng(loc.lat, loc.lon))
            .zoom(if (nav) 16.5 else 14.0)
            .bearing(bearing.toDouble())
            .tilt(if (nav) 45.0 else 0.0)
            .padding(visible.left.toDouble(), top.toDouble(), (width - visible.right).toDouble(), (height - visible.bottom).toDouble())
            .build()
        m.animateCamera(CameraUpdateFactory.newCameraPosition(camera), 900)
    }
}
