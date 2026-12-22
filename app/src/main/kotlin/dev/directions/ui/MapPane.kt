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

private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

/** A translucent blue beam pointing up from the centre of the bitmap; the symbol layer rotates it to the heading. */
private fun headingCone(): android.graphics.Bitmap {
    val size = 240
    val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
    val c = size / 2f
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.RadialGradient(c, c, c, intArrayOf(0xCC1A73E8.toInt(), 0x001A73E8), floatArrayOf(0.1f, 1f), android.graphics.Shader.TileMode.CLAMP)
    }
    android.graphics.Canvas(bmp).drawArc(android.graphics.RectF(0f, 0f, size.toFloat(), size.toFloat()), -90f - 32f, 64f, true, paint)
    return bmp
}

/** MapLibre map with a route line, the user's location and an optional destination marker. */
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
        val builder = if (isDark) {
            val json = withContext(Dispatchers.IO) { MapStyle.darkJson(context) }
            if (json != null) Style.Builder().fromJson(json) else Style.Builder().fromUri(STYLE_URL)
        } else Style.Builder().fromUri(STYLE_URL)
        run {
            m.setStyle(builder) { s ->
                if (dev.directions.routing.TomTom.enabled) addTrafficLayers(s, isDark)
                s.addSource(GeoJsonSource("alts"))
                s.addSource(GeoJsonSource("route"))
                s.addSource(GeoJsonSource("route-names"))
                s.addSource(GeoJsonSource("route-traffic"))
                s.addSource(GeoJsonSource("me"))
                s.addSource(GeoJsonSource("dest"))
                s.addSource(GeoJsonSource("stops"))
                s.addLayer(LineLayer("alts-casing", "alts").withProperties(
                    lineColor(0xFFFFFFFF.toInt()), lineWidth(9f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(LineLayer("alts-line", "alts").withProperties(
                    lineColor(0xFF8E99A8.toInt()), lineWidth(5f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
                // Vivid blue line with a soft glow and a contrasting casing so it stands out from either map theme.
                val lineBlue = if (isDark) 0xFF4D94FF.toInt() else 0xFF1A66E0.toInt()
                s.addLayer(LineLayer("route-glow", "route").withProperties(
                    lineColor(lineBlue), lineOpacity(0.28f), lineWidth(18f), lineBlur(6f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(LineLayer("route-casing", "route").withProperties(
                    lineColor(if (isDark) 0xFF0A1226.toInt() else 0xFFFFFFFF.toInt()), lineWidth(11f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(LineLayer("route-line", "route").withProperties(
                    lineColor(lineBlue), lineWidth(7f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(LineLayer("route-traffic", "route-traffic").withProperties(
                    lineColor(org.maplibre.android.style.expressions.Expression.match(
                        org.maplibre.android.style.expressions.Expression.get("lvl"),
                        org.maplibre.android.style.expressions.Expression.rgb(249, 168, 37),
                        org.maplibre.android.style.expressions.Expression.stop(2, org.maplibre.android.style.expressions.Expression.rgb(245, 124, 0)),
                        org.maplibre.android.style.expressions.Expression.stop(3, org.maplibre.android.style.expressions.Expression.rgb(211, 47, 47)),
                        org.maplibre.android.style.expressions.Expression.stop(4, org.maplibre.android.style.expressions.Expression.rgb(120, 0, 20)))),
                    lineWidth(7f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(SymbolLayer("route-names", "route-names").withProperties(
                    symbolPlacement(Property.SYMBOL_PLACEMENT_LINE), textField(get("name")),
                    textFont(arrayOf("Noto Sans Bold")), textSize(13f), textOffset(arrayOf(0f, -1.1f)),
                    textMaxAngle(40f), symbolSpacing(300f), textPadding(4f),
                    textColor(if (isDark) 0xFFFFFFFF.toInt() else 0xFF0B2B5C.toInt()),
                    textHaloColor(if (isDark) 0xFF101820.toInt() else 0xFFFFFFFF.toInt()), textHaloWidth(2f)))
                s.addLayer(CircleLayer("dest-halo", "dest").withProperties(
                    circleRadius(24f), circleColor(0xFFEA4335.toInt()), circleOpacity(0.25f)))
                s.addLayer(CircleLayer("dest-dot", "dest").withProperties(
                    circleRadius(11f), circleColor(0xFFEA4335.toInt()), circleStrokeColor(0xFFFFFFFF.toInt()), circleStrokeWidth(4f)))
                s.addLayer(CircleLayer("stop-dot", "stops").withProperties(
                    circleRadius(8f), circleColor(0xFFF9A825.toInt()), circleStrokeColor(0xFFFFFFFF.toInt()), circleStrokeWidth(3f)))
                s.addImage("heading-cone", headingCone())
                s.addLayer(SymbolLayer("me-heading", "me").withFilter(has("hdg")).withProperties(
                    iconImage("heading-cone"), iconRotate(get("hdg")), iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                    iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP), iconAllowOverlap(true), iconIgnorePlacement(true), iconSize(1f)))
                s.addLayer(CircleLayer("me-dot", "me").withProperties(
                    circleRadius(8f), circleColor(0xFF1A73E8.toInt()), circleStrokeColor(0xFFFFFFFF.toInt()), circleStrokeWidth(3f)))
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

/** Adds the TomTom flow raster under the map labels. 512px tiles cost a quarter of the requests of 256px ones. */
private fun addTrafficLayers(s: Style, dark: Boolean) {
    val key = dev.directions.routing.TomTom.key
    val flow = if (dark) "relative0-dark" else "relative0"
    s.addSource(org.maplibre.android.style.sources.RasterSource("tt-flow",
        org.maplibre.android.style.sources.TileSet("2.2.0", "https://api.tomtom.com/traffic/map/4/tile/flow/$flow/{z}/{x}/{y}.png?key=$key&tileSize=512"), 512))
    val above = s.layers.firstOrNull { it is SymbolLayer }?.id
    val flowLayer = org.maplibre.android.style.layers.RasterLayer("tt-flow", "tt-flow").withProperties(org.maplibre.android.style.layers.PropertyFactory.rasterOpacity(0.9f))
    flowLayer.minZoom = 6f
    if (above != null) s.addLayerBelow(flowLayer, above) else s.addLayer(flowLayer)
}
