package dev.directions.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.directions.data.LatLon
import dev.directions.data.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.PropertyFactory.iconPitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.PropertyFactory.symbolPlacement
import org.maplibre.android.style.layers.PropertyFactory.symbolSpacing
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textMaxAngle
import org.maplibre.android.style.layers.PropertyFactory.textPadding
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineBlur
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

@Composable
fun MapPane(
    route: Route?,
    alternatives: List<Route>,
    location: LatLon?,
    destination: LatLon?,
    bearing: Float,
    heading: Float? = null,
    follow: Boolean,
    freeCamera: Boolean = false,
    bottomInsetPx: Int = 520,
    onUserPan: () -> Unit = {},
    traffic: Boolean = false,
    onPickRoute: (Int) -> Unit = {},
    stops: List<LatLon> = emptyList(),
    modifier: Modifier = Modifier.fillMaxSize(),
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val routeColor = MaterialTheme.colorScheme.primary.toArgb()
    val onPrimary = MaterialTheme.colorScheme.onPrimary.toArgb()
    val pickCallback by androidx.compose.runtime.rememberUpdatedState(onPickRoute)
    val panCallback by androidx.compose.runtime.rememberUpdatedState(onUserPan)
    val isDark = androidx.compose.foundation.isSystemInDarkTheme()
    val mapView = remember { MapLibre.getInstance(context); TomTomHttp.install(); MapView(context) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val lastPad = remember { mutableStateOf(-1) }
    val lastCam = remember { mutableStateOf<Pair<LatLon, Float>?>(null) }
    LaunchedEffect(mapView, follow) { mapView.setMaximumFps(if (follow) 30 else 60) }
    var fitted by remember(alternatives, bottomInsetPx / 40, follow) { mutableStateOf(false) }

    DisposableEffect(owner, mapView) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(obs)
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStart()
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onResume()
        onDispose {
            owner.lifecycle.removeObserver(obs)
            mapView.onPause(); mapView.onStop(); mapView.onDestroy()
        }
    }

    // Keep the compass clear of the status bar and the navigation banner: top-right normally, bottom-right while navigating.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val statusTop = androidx.compose.foundation.layout.WindowInsets.statusBars.getTop(density)
    LaunchedEffect(map, follow, statusTop) {
        val ui = map?.uiSettings ?: return@LaunchedEffect
        val margin = with(density) { 16.dp.roundToPx() }
        if (follow) {
            ui.compassGravity = android.view.Gravity.BOTTOM or android.view.Gravity.END
            ui.setCompassMargins(0, 0, margin, with(density) { 170.dp.roundToPx() })
        } else {
            ui.compassGravity = android.view.Gravity.TOP or android.view.Gravity.END
            ui.setCompassMargins(0, statusTop + margin, margin, 0)
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.isAttributionEnabled = true
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isRotateGesturesEnabled = true
            // Tapping a grey alternative on the map selects it.
            m.addOnMapClickListener { ll ->
                val pt = m.projection.toScreenLocation(ll)
                val hit = m.queryRenderedFeatures(android.graphics.RectF(pt.x - 36, pt.y - 36, pt.x + 36, pt.y + 36), "alts-line").firstOrNull()
                val idx = hit?.getNumberProperty("i")?.toInt()
                if (idx != null) { pickCallback(idx); true } else false
            }
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) panCallback()
            }
        }
    }

    // (Re)load the style whenever the theme flips; dark mode recolours the same OpenFreeMap tiles.
    LaunchedEffect(map, isDark) {
        val m = map ?: return@LaunchedEffect
        style = null
        val builder = withContext(Dispatchers.IO) { mapStyle(context, isDark) }
        run {
            m.setStyle(builder) { s ->
                addOverlayLayers(s, isDark)
                style = s
            }
        }
    }

    LaunchedEffect(style, route) {
        val s = style ?: return@LaunchedEffect
        val src = s.getSourceAs<GeoJsonSource>("route") ?: return@LaunchedEffect
        if (route == null) {
            src.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
        } else {
            src.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(route.points.map { Point.fromLngLat(it.lon, it.lat) })))
        }
    }

    // Slow stretches are painted over the blue line: amber, orange, red, dark red for closures.
    LaunchedEffect(style, route) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("route-traffic")?.setGeoJson(FeatureCollection.fromFeatures(
            route?.traffic.orEmpty().filter { it[1] > it[0] && it[1] <= route!!.points.lastIndex }.map { t ->
                Feature.fromGeometry(LineString.fromLngLats(route!!.points.subList(t[0], t[1] + 1).map { Point.fromLngLat(it.lon, it.lat) }))
                    .also { it.addNumberProperty("lvl", t[2]) }
            }))
    }

    LaunchedEffect(style, alternatives, route) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("alts")?.setGeoJson(FeatureCollection.fromFeatures(
            alternatives.withIndex().filter { it.value !== route }.map { (i, r) ->
                Feature.fromGeometry(LineString.fromLngLats(r.points.map { Point.fromLngLat(it.lon, it.lat) })).also { it.addNumberProperty("i", i) }
            }))
    }

    // Road names along the selected route, one labelled line per named step.
    LaunchedEffect(style, route) {
        val s = style ?: return@LaunchedEffect
        val feats = ArrayList<Feature>()
        route?.let { r ->
            r.steps.forEachIndexed { i, st ->
                val name = st.street ?: return@forEachIndexed
                val end = r.steps.getOrNull(i + 1)?.shapeIndex ?: r.points.lastIndex
                if (end - st.shapeIndex < 1) return@forEachIndexed
                val pts = r.points.subList(st.shapeIndex, end + 1).map { Point.fromLngLat(it.lon, it.lat) }
                feats += Feature.fromGeometry(LineString.fromLngLats(pts)).also { it.addStringProperty("name", name) }
            }
        }
        s.getSourceAs<GeoJsonSource>("route-names")?.setGeoJson(FeatureCollection.fromFeatures(feats))
    }

    LaunchedEffect(style, location, heading) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("me")?.setGeoJson(
            location?.let {
                FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)).also { f ->
                    heading?.let { h -> f.addNumberProperty("hdg", h) }
                })
            } ?: FeatureCollection.fromFeatures(emptyList<Feature>())
        )
    }

    LaunchedEffect(style, traffic) {
        val s = style ?: return@LaunchedEffect
        val v = if (traffic) Property.VISIBLE else Property.NONE
        listOf("tt-flow").forEach { s.getLayer(it)?.setProperties(visibility(v)) }
    }

    LaunchedEffect(style, stops) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("stops")?.setGeoJson(FeatureCollection.fromFeatures(stops.map { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) }))
    }

    LaunchedEffect(style, destination) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("dest")?.setGeoJson(
            destination?.let { FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat))) } ?: FeatureCollection.fromFeatures(emptyList<Feature>())
        )
    }

    // Fit the whole route once when it appears (preview), or follow the user while navigating.
    LaunchedEffect(map, style, route, follow, freeCamera, location, bearing, bottomInsetPx / 40) {
        val m = map ?: return@LaunchedEffect
        if (style == null || freeCamera) return@LaunchedEffect
        // On the home screen the sheet covers the lower part of the map; shift the centre up so the user's dot stays visible.
        val pad = if (!follow && route == null) bottomInsetPx else 0
        if (lastPad.value < 0) { m.setPadding(0, 0, 0, pad); lastPad.value = pad }
        else if (pad != lastPad.value) {
            // Animate the padding so the map glides as the sheet opens and closes instead of jumping.
            androidx.compose.animation.core.animate(
                lastPad.value.toFloat(), pad.toFloat(),
                animationSpec = androidx.compose.animation.core.tween(380, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            ) { v, _ -> lastPad.value = v.toInt(); m.moveCamera(CameraUpdateFactory.paddingTo(0.0, 0.0, 0.0, v.toDouble())) }
            lastPad.value = pad
        }
        if (follow && location != null) {
            // Skip tiny moves: re-rendering the tilted map every second is the biggest GPU cost.
            val last = lastCam.value
            if (last != null && dev.directions.data.Geo.distance(last.first, location) < 4.0 && Math.abs(((bearing - last.second + 540f) % 360f) - 180f) < 5f) return@LaunchedEffect
            lastCam.value = location to bearing
            m.animateCamera(CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder().target(LatLng(location.lat, location.lon)).zoom(16.5).bearing(bearing.toDouble()).tilt(45.0).build()), 900)
        } else if (!follow && route != null && !fitted && route.points.size > 1) {
            // Let the sheet finish resizing so we fit once instead of twice.
            kotlinx.coroutines.delay(150)
            fitted = true
            val b = LatLngBounds.Builder().apply {
                (alternatives + route).forEach { r -> r.points.forEach { include(LatLng(it.lat, it.lon)) } }
                location?.let { include(LatLng(it.lat, it.lon)) }
            }.build()
            m.animateCamera(CameraUpdateFactory.newLatLngBounds(b, 90, 230, 90, bottomInsetPx + 60), 700)
        } else if (!follow && route == null && location != null && !fitted) {
            fitted = true
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(location.lat, location.lon), 14.0))
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

/** The one map shared by the Preview and Navigation screens, so the camera animates between them. */
@Composable
fun RouteMap(app: dev.directions.AppModel) {
    val nav = app.current is dev.directions.Screen.Navigating
    val showRoute = nav || app.current is dev.directions.Screen.Preview
    MapPane(
        route = app.route.takeIf { showRoute }, alternatives = if (!showRoute) emptyList() else if (nav) listOfNotNull(app.route) else app.routes, location = app.tracker.location,
        destination = app.destination?.pos.takeIf { showRoute }, bearing = app.tracker.bearing, heading = app.tracker.heading,
        follow = nav, freeCamera = nav && app.freeCamera, bottomInsetPx = app.sheetPx,
        onUserPan = { if (nav) app.freeCamera = true },
        onPickRoute = { if (!nav) app.routeIndex = it },
        traffic = app.showTraffic,
        stops = if (showRoute) app.stops.map { it.pos } else emptyList(),
    )
}
