package dev.directions.ui

import android.content.Context
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconPitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.lineBlur
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.symbolPlacement
import org.maplibre.android.style.layers.PropertyFactory.symbolSpacing
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textMaxAngle
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textPadding
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource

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

/** The driving puck: a blue chevron with a white rim, pointing up; the symbol layer rotates it to the course. */
private fun navArrow(): android.graphics.Bitmap {
    val size = 112
    val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
    val path = android.graphics.Path().apply {
        moveTo(56f, 10f); lineTo(96f, 100f); lineTo(56f, 80f); lineTo(16f, 100f); close()
    }
    val c = android.graphics.Canvas(bmp)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeWidth = 12f; strokeJoin = android.graphics.Paint.Join.ROUND
        color = 0xFFFFFFFF.toInt(); setShadowLayer(6f, 0f, 2f, 0x66000000)
    }
    c.drawPath(path, paint)
    paint.style = android.graphics.Paint.Style.FILL; paint.clearShadowLayer(); paint.color = 0xFF1A73E8.toInt()
    c.drawPath(path, paint)
    return bmp
}

/** Loads the base map: OpenFreeMap Liberty, recoloured for dark mode. Call off the main thread. */
fun mapStyle(context: Context, dark: Boolean): Style.Builder {
    val json = if (dark) MapStyle.darkJson(context) else null
    return if (json != null) Style.Builder().fromJson(json) else Style.Builder().fromUri(STYLE_URL)
}

/** Route, alternatives, traffic, destination, stops and location layers, shared by the phone and car maps. */
fun addOverlayLayers(s: Style, isDark: Boolean) {
    if (dev.directions.routing.TomTom.enabled) addTrafficLayers(s, isDark)
    s.addSource(GeoJsonSource("alts"))
    s.addSource(GeoJsonSource("route"))
    s.addSource(GeoJsonSource("route-names"))
    s.addSource(GeoJsonSource("route-traffic"))
    s.addSource(GeoJsonSource("me"))
    s.addSource(GeoJsonSource("dest"))
    s.addSource(GeoJsonSource("stops"))
    s.addSource(GeoJsonSource("signals"))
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
    s.addImage("sig-stop", dev.directions.routing.SignalIcons.stop(56))
    s.addImage("sig-lights", dev.directions.routing.SignalIcons.lights(56))
    s.addLayer(SymbolLayer("signals", "signals").withProperties(
        iconImage(get("icon")), iconSize(0.85f), iconAllowOverlap(true), iconIgnorePlacement(true)).also { it.minZoom = 13f })
    s.addImage("heading-cone", headingCone())
    s.addImage("nav-arrow", navArrow())
    // While driving the puck is a chevron lying flat on the map; otherwise a dot with a heading beam.
    val driving = has("nav")
    s.addLayer(SymbolLayer("me-heading", "me").withFilter(org.maplibre.android.style.expressions.Expression.all(has("hdg"), org.maplibre.android.style.expressions.Expression.not(driving))).withProperties(
        iconImage("heading-cone"), iconRotate(get("hdg")), iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
        iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP), iconAllowOverlap(true), iconIgnorePlacement(true), iconSize(1f)))
    s.addLayer(CircleLayer("me-dot", "me").withFilter(org.maplibre.android.style.expressions.Expression.not(driving)).withProperties(
        circleRadius(8f), circleColor(0xFF1A73E8.toInt()), circleStrokeColor(0xFFFFFFFF.toInt()), circleStrokeWidth(3f)))
    s.addLayer(SymbolLayer("me-arrow", "me").withFilter(driving).withProperties(
        iconImage("nav-arrow"), iconRotate(get("hdg")), iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
        iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP), iconAllowOverlap(true), iconIgnorePlacement(true), iconSize(0.8f)))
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
