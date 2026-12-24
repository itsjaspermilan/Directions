package dev.directions.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.filled.Place
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.directions.AppModel
import dev.directions.Purpose
import dev.directions.Screen
import dev.directions.data.LaneInfo
import dev.directions.data.Place
import dev.directions.data.Route
import dev.directions.data.Units
import dev.directions.routing.TomTom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.roundToInt

/** Leave now / leave at / arrive by, shown as a chip that opens a small picker. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePlanChip(app: AppModel) {
    var open by remember { mutableStateOf(false) }
    val fmt = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
    val label = when {
        app.departAt != null -> "Leave ${fmt.format(app.departAt)}"
        app.arriveAt != null -> "Arrive by ${fmt.format(app.arriveAt)}"
        else -> "Leave now"
    }
    FilterChip(app.departAt != null || app.arriveAt != null, { open = true }, { Text(label) })
    if (open) {
        var kind by remember { mutableStateOf(if (app.arriveAt != null) 2 else 1) }
        val now = Calendar.getInstance()
        val state = rememberTimePickerState(now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE))
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("When are you going?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(kind == 1, { kind = 1 }, { Text("Leave at") })
                        FilterChip(kind == 2, { kind = 2 }, { Text("Arrive by") })
                    }
                    TimePicker(state)
                }
            },
            confirmButton = {
                TextButton({
                    val c = Calendar.getInstance().apply {
                        set(Calendar.HOUR_OF_DAY, state.hour); set(Calendar.MINUTE, state.minute); set(Calendar.SECOND, 0)
                        if (timeInMillis < System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
                    }
                    app.departAt = if (kind == 1) c.timeInMillis else null
                    app.arriveAt = if (kind == 2) c.timeInMillis else null
                    open = false
                }) { Text("Set") }
            },
            dismissButton = { TextButton({ app.departAt = null; app.arriveAt = null; open = false }) { Text("Leave now") } },
        )
    }
}

/** Chips that search for gas, coffee, food or charging near the route and add the pick as a stop. */
@Composable
fun AlongRoute(app: AppModel, route: Route, fromIndex: Int = 0, onAdded: () -> Unit = {}) {
    if (!TomTom.enabled) return
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<Pair<String, List<Place>>?>(null) }
    var busy by remember { mutableStateOf(false) }
    val options = listOf("Gas" to "gas station", "Coffee" to "coffee", "Food" to "restaurant", "Charging" to "electric vehicle station")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (label, q) ->
            FilterChip(false, {
                if (busy) return@FilterChip
                busy = true
                scope.launch {
                    val found = withContext(Dispatchers.IO) { runCatching { TomTom.alongRoute(q, route, fromIndex) }.getOrDefault(emptyList()) }
                    results = label to found
                    busy = false
                }
            }, { Text(label) })
        }
    }
    results?.let { (label, list) ->
        AlertDialog(
            onDismissRequest = { results = null },
            title = { Text("$label along your route") },
            text = {
                if (list.isEmpty()) Text("Nothing found close to this route.")
                else Column {
                    list.take(6).forEach { p ->
                        ListItem(
                            headlineContent = { Text(p.name, maxLines = 1) },
                            supportingContent = { Text(p.subtitle, maxLines = 1) },
                            modifier = Modifier.clickable { app.stops += p; results = null; onAdded() },
                        )
                    }
                }
            },
            confirmButton = { TextButton({ results = null }) { Text("Close") } },
        )
    }
}

/** Where the trip goes, Google-style: your location, each stop (removable), an "Add stop" row, then the destination. */
@Composable
fun Itinerary(app: AppModel) {
    val dest = app.destination ?: return
    val scope = rememberCoroutineScope()
    val from = app.tracker.location
    @Composable
    fun row(dot: Color, title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
        Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).background(dot, CircleShape))
            Spacer(Modifier.width(16.dp))
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            trailing()
        }
    }
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column {
            row(Color(0xFF1A73E8), "Your location")
            app.stops.toList().forEach { p ->
                row(Color(0xFFF9A825), p.name) {
                    androidx.compose.material3.IconButton({ app.stops.remove(p) }, Modifier.size(32.dp)) { Icon(Icons.Filled.Close, "Remove stop", Modifier.size(18.dp)) }
                }
            }
            row(MaterialTheme.colorScheme.primary, "Add stop", Modifier.clickable { app.push(Screen.Search(Purpose.Stop)) }) {
                if (app.stops.size >= 2 && from != null) TextButton({
                    scope.launch {
                        val order = withContext(Dispatchers.IO) { runCatching { TomTom.bestOrder(from, dest.pos, app.stops.map { it.pos }) }.getOrNull() }
                        if (order != null && order.size == app.stops.size) {
                            val reordered = order.map { app.stops[it] }
                            app.stops.clear(); app.stops.addAll(reordered)
                        }
                    }
                }) { Text("Best order") }
            }
            row(Color(0xFFEA4335), dest.name)
        }
    }
}

/** Turn-by-turn preview with the distance of each leg. */
@Composable
fun StepList(route: Route, units: Units) {
    Column {
        route.steps.forEachIndexed { i, st ->
            val last = route.points.lastIndex
            val segM = if (st.turn == dev.directions.data.Turn.Arrive) 0.0 else
                route.cumulative[(route.steps.getOrNull(i + 1)?.shapeIndex ?: last).coerceIn(0, last)] - route.cumulative[st.shapeIndex.coerceIn(0, last)]
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TurnIcon(st, Modifier.size(26.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(14.dp))
                Text(st.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (segM > 0) Text(Fmt.distance(segM, units), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Road-sign style speed limit. */
@Composable
fun SpeedSign(kmh: Int, units: Units) {
    val v = if (units == Units.Imperial) (kmh / 1.609344).roundToInt() else kmh
    Surface(shape = CircleShape, color = Color.White, border = BorderStroke(5.dp, Color(0xFFD32F2F)), shadowElevation = 4.dp, modifier = Modifier.size(60.dp)) {
        Box(contentAlignment = Alignment.Center) { Text("$v", color = Color.Black, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
    }
}

private fun laneAngle(d: String) = when (d) {
    "SLIGHT_RIGHT" -> 45f; "RIGHT" -> 90f; "SHARP_RIGHT" -> 135f
    "SLIGHT_LEFT" -> -45f; "LEFT" -> -90f; "SHARP_LEFT" -> -135f
    "U_TURN" -> 180f; else -> 0f
}

/** Lane arrows for the next junction, with the lanes the route uses highlighted. */
@Composable
fun LaneStrip(info: LaneInfo, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            info.lanes.forEach { lane ->
                val active = lane.follow != null
                Box(
                    Modifier.size(36.dp, 40.dp).background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.ArrowBack, null, Modifier.size(26.dp).rotate(laneAngle(lane.follow ?: lane.directions.firstOrNull().orEmpty()) + 90f),
                        tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

/** The step's manoeuvre glyph (turn, keep, exit, merge, roundabout with its exit number, arrival), shared with the car. */
@Composable
fun TurnIcon(step: dev.directions.data.Step, modifier: Modifier, tint: Color = androidx.compose.material3.LocalContentColor.current) {
    val image = remember(step.turn, step.roundaboutExit) {
        dev.directions.car.TurnIcons.bitmap(step.turn, step.roundaboutExit).asImageBitmap()
    }
    Icon(image, null, modifier, tint = tint)
}
