@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package dev.directions.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.draggable
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import dev.directions.AppModel
import dev.directions.Purpose
import kotlin.math.roundToInt
import dev.directions.Screen
import dev.directions.data.Mode
import dev.directions.data.Place
import dev.directions.data.Turn
import dev.directions.routing.Guidance
import dev.directions.routing.TomTom
import dev.directions.data.Geo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(app: AppModel, onNeedLocation: () -> Unit) {
    app.settingsVersion
    val pinned = pinsOf(app).mapNotNull { it.place?.pos }
    val favourites = app.store.favourites.filter { it.pos !in pinned }.take(4)
    val recents = app.store.recents.filter { r -> r.pos !in pinned && favourites.none { it.pos == r.pos } }.take(5)
    // The map sits behind this screen. A bottom sheet holds the search bar; dragging it up reveals saved and recent places.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val scope = rememberCoroutineScope()
    val contentPx = with(density) { (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.5f).dp.toPx() }
    val progress = remember { androidx.compose.animation.core.Animatable(0f) }
    var expanded by remember { mutableStateOf(false) }
    var headerPx by remember { mutableStateOf(0) }
    fun settle(open: Boolean) {
        expanded = open
        app.sheetPx = headerPx + if (open) contentPx.toInt() else 0
        scope.launch { progress.animateTo(if (open) 1f else 0f, androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 400f)) }
    }
    androidx.activity.compose.BackHandler(expanded) { settle(false) }
    Box(Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge.copy(bottomStart = androidx.compose.foundation.shape.CornerSize(0.dp), bottomEnd = androidx.compose.foundation.shape.CornerSize(0.dp)),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shadowElevation = 8.dp,
        ) {
          Column(Modifier.navigationBarsPadding()) {
            Column(
                Modifier.onSizeChanged { headerPx = it.height; if (!expanded) app.sheetPx = it.height }
                    .sheetDrag(
                        onDelta = { dy -> scope.launch { progress.snapTo((progress.value - dy / contentPx).coerceIn(0f, 1f)) } },
                        onStop = { v -> settle(if (v < -700f) true else if (v > 700f) false else progress.value > 0.5f) },
                    ),
            ) {
                Box(
                    Modifier.align(Alignment.CenterHorizontally).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { settle(!expanded) }
                        .padding(vertical = 12.dp, horizontal = 24.dp),
                ) { Box(Modifier.size(32.dp, 4.dp).background(MaterialTheme.colorScheme.outlineVariant, CircleShape)) }
                Surface(
                    onClick = { app.push(Screen.Search(Purpose.Destination)) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).fillMaxWidth().height(60.dp),
                ) {
                    Row(Modifier.padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Search, null)
                        Spacer(Modifier.width(14.dp))
                        Text(
                            if (app.tracker.location == null) "Finding your location…" else "Search places or addresses",
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        IconButton({ app.push(Screen.Settings) }) { Icon(Icons.Filled.Settings, "Settings") }
                    }
                }
                PinGrid(app)
            }
            Column(
                Modifier.fillMaxWidth().clipToBounds().layout { m, c ->
                    val p = m.measure(c.copy(minHeight = contentPx.toInt(), maxHeight = contentPx.toInt()))
                    layout(p.width, (contentPx * progress.value).toInt().coerceAtLeast(0)) { p.place(0, 0) }
                },
            ) {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (favourites.isNotEmpty()) {
                    item { SectionLabel("Saved") }
                    itemsIndexed(favourites, key = { _, it -> "f${it.pos.lat},${it.pos.lon}" }) { i, p -> PlaceRow(p, "Favourite", Modifier.animateItem(), groupedShape(i, favourites.size)) { go(app, p) } }
                }
                if (recents.isNotEmpty()) {
                    item { SectionLabel("Recent") }
                    itemsIndexed(recents, key = { _, it -> "r${it.pos.lat},${it.pos.lon}" }) { i, p -> PlaceRow(p, null, Modifier.animateItem(), groupedShape(i, recents.size)) { go(app, p) } }
                }
                if (favourites.isEmpty() && recents.isEmpty()) item {
                    Text("Places you search for and save will show up here.", Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            }
          }
        }
    }
    LaunchedEffect(Unit) { onNeedLocation() }
}


@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 6.dp))
}

/** Grouped-list corners: large on the outer ends of a run of rows, small between them. */
fun groupedShape(i: Int, n: Int): androidx.compose.ui.graphics.Shape {
    val big = 24.dp; val small = 6.dp
    return androidx.compose.foundation.shape.RoundedCornerShape(
        topStart = if (i == 0) big else small, topEnd = if (i == 0) big else small,
        bottomStart = if (i == n - 1) big else small, bottomEnd = if (i == n - 1) big else small,
    )
}

fun go(app: AppModel, p: Place) {
    app.store.addRecent(p)
    app.destination = p
    app.route = null
    app.stops.clear(); app.departAt = null; app.arriveAt = null; app.previewExpanded = false
    app.push(Screen.Preview)
}


/** Place row: name, then a colour-coded type, then the address and city. */
@Composable
private fun PlaceRow(
    p: Place, categoryOverride: String? = null, modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = MaterialTheme.shapes.large, onClick: () -> Unit,
) {
    val cat = categoryOverride ?: p.category
    val style = catStyle(cat)
    Surface(onClick = onClick, modifier = modifier, shape = shape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).background(style.container, CircleShape), contentAlignment = Alignment.Center) {
                Icon(style.icon, null, tint = style.content)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                prettyCategory(cat)?.let {
                    Text(it, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        color = style.content, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (p.subtitle.isNotBlank()) Text(p.subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun SearchScreen(app: AppModel, purpose: Purpose) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query) {
        if (query.trim().length < 2) { results = emptyList(); return@LaunchedEffect }
        loading = true
        delay(if (dev.directions.search.NominatimClient.looksLikeAddress(query)) 700 else 120)
        results = app.search(query) { results = it }
        loading = false
    }
    val title = when (purpose) {
        Purpose.Destination -> "Where to?"
        Purpose.Home -> "Set Home"
        Purpose.Work -> "Set Work"
        Purpose.AreaCenter -> "Centre of offline area"
        Purpose.Stop -> "Add a stop"
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
            IconButton({ app.pop() }) { Icon(Icons.Filled.ArrowBack, "Back") }
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        androidx.compose.material3.TextField(
            value = query, onValueChange = { query = it },
            placeholder = { Text("Search places or addresses") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Filled.Close, "Clear") } },
            singleLine = true, shape = CircleShape,
            colors = androidx.compose.material3.TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent, unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth().height(60.dp).focusRequester(focus),
        )
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxSize()) {
            val idle = query.trim().length < 2
            val shown = if (idle) app.store.recents.take(8) else results
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (idle && shown.isNotEmpty()) item(key = "recent-header") {
                    Text("Recent", Modifier.animateItem().padding(start = 12.dp, bottom = 6.dp),
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                itemsIndexed(shown, key = { _, it -> "${it.pos.lat},${it.pos.lon},${it.name}" }) { i, p ->
                    PlaceRow(p, modifier = Modifier.animateItem(), shape = groupedShape(i, shown.size)) {
                        when (purpose) {
                            Purpose.Destination -> { app.pop(); go(app, p) }
                            Purpose.Home -> { app.store.home = p; app.touchSettings(); app.pop() }
                            Purpose.Work -> { app.store.work = p; app.touchSettings(); app.pop() }
                            Purpose.AreaCenter -> { app.areaCenter = p; app.pop() }
                            Purpose.Stop -> { app.stops += p; app.previewExpanded = true; app.pop() }
                        }
                    }
                }
            }
            if (loading && results.isEmpty()) LoadingIndicator(Modifier.align(Alignment.TopCenter).size(48.dp))
            if (!loading && query.trim().length >= 2 && results.isEmpty()) {
                Text("No results", Modifier.align(Alignment.TopCenter).padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun PreviewScreen(app: AppModel) {
    app.settingsVersion
    val dest = app.destination ?: return
    val units = app.store.units
    val loc = app.tracker.location
    val expanded = app.previewExpanded
    val drive = app.mode == Mode.Drive
    var showSteps by remember { mutableStateOf(false) }
    LaunchedEffect(expanded) { if (!expanded) showSteps = false }
    val maxExtra = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * (if (showSteps) 0.45f else 0.34f)).dp
    // Recompute when the destination, mode, toll preference, stops, timing or first location fix changes.
    LaunchedEffect(dest, app.mode, app.settingsVersion, loc == null, app.stops.toList(), app.departAt, app.arriveAt) { app.computeRoute() }
    androidx.activity.compose.BackHandler(expanded) { app.previewExpanded = false }
    Box(Modifier.fillMaxSize()) {
        FilledTonalIconButton(
            { app.pop() }, Modifier.statusBarsPadding().padding(16.dp),
        ) { Icon(Icons.Filled.ArrowBack, "Back") }
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { app.sheetPx = it.height },
            shape = MaterialTheme.shapes.extraLarge.copy(bottomStart = androidx.compose.foundation.shape.CornerSize(0.dp), bottomEnd = androidx.compose.foundation.shape.CornerSize(0.dp)),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shadowElevation = 8.dp,
        ) {
            Column(Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.sheetDrag({}, { v -> if (v < -600f) app.previewExpanded = true else if (v > 600f) app.previewExpanded = false })) {
                    Box(
                        Modifier.align(Alignment.CenterHorizontally)
                            .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { app.previewExpanded = !expanded }
                            .padding(vertical = 12.dp, horizontal = 24.dp),
                    ) { Box(Modifier.size(32.dp, 4.dp).background(MaterialTheme.colorScheme.outlineVariant, CircleShape)) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(dest.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (expanded && dest.subtitle.isNotBlank()) Text(dest.subtitle, style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val saved = app.store.favourites.any { it.pos == dest.pos }
                        IconButton({
                            if (saved) app.store.removeFavourite(dest) else app.store.addFavourite(dest)
                            app.touchSettings()
                        }) {
                            Icon(Icons.Filled.Star, if (saved) "Remove from saved" else "Save",
                                tint = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                        }
                    }
                }
                val r = app.route
                AnimatedVisibility(expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    Column(Modifier.heightIn(max = maxExtra).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (showSteps && r != null) {
                            TextButton({ showSteps = false }) { Icon(Icons.Filled.ArrowBack, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Route details") }
                            StepList(r, units)
                        } else {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Mode.entries.forEachIndexed { i, m ->
                        SegmentedButton(
                            selected = app.mode == m, onClick = { app.chooseMode(m) },
                            shape = SegmentedButtonDefaults.itemShape(i, Mode.entries.size),
                        ) { Text(m.label) }
                    }
                }
                        if (app.routes.size > 1 && !app.routing) {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                app.routes.forEachIndexed { i, alt ->
                                    androidx.compose.material3.FilterChip(
                                        selected = app.routeIndex == i, onClick = { app.routeIndex = i },
                                        label = {
                                            Column(Modifier.padding(vertical = 4.dp)) {
                                                Text("${Fmt.duration(alt.durationS)} · ${Fmt.distance(alt.distanceM, units)}", fontWeight = FontWeight.SemiBold)
                                                Text(alt.via?.let { "via $it" } ?: if (i == 0) "Fastest" else "Option ${i + 1}", style = MaterialTheme.typography.labelSmall)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        if (r != null) OutlinedButton({ showSteps = true }, Modifier.fillMaxWidth()) { Text("Step-by-step directions · ${r.steps.size} steps") }
                        if (drive) Itinerary(app)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            if (drive) TimePlanChip(app)
                            if (drive) androidx.compose.material3.FilterChip(
                                selected = app.store.avoidTolls, onClick = { app.store.avoidTolls = !app.store.avoidTolls; app.touchSettings() },
                                label = { Text("Avoid tolls") },
                                leadingIcon = if (app.store.avoidTolls) ({ Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) }) else null,
                            )
                        }
                        if (drive && r != null) {
                            Text("Find along the route", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            AlongRoute(app, r)
                        }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        when {
                            app.routing -> LoadingIndicator(Modifier.size(44.dp))
                            r != null -> {
                                Text(Fmt.duration(r.durationS), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                                Row {
                                    Text(Fmt.distance(r.distanceM, units) + if (r.hasTolls) " · tolls" else "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (r.trafficDelayS >= 60) Text("  ·  +${(r.trafficDelayS / 60).roundToInt()} min", style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                                    else if (r.live) Text("  ·  clear", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
                                    else if (r.offline) Text("  ·  offline", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (!expanded && app.routes.size > 1) Text("Tap a grey route to switch", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            else -> Text(app.routeError ?: "", color = MaterialTheme.colorScheme.error, maxLines = 2)
                        }
                    }
                    Button(
                        onClick = { app.freeCamera = false; app.push(Screen.Navigating) },
                        enabled = app.route != null && !app.routing,
                        modifier = Modifier.height(72.dp),
                        contentPadding = PaddingValues(horizontal = 44.dp),
                        shape = CircleShape,
                    ) { Text("Start", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

@Composable
fun NavigationScreen(app: AppModel) {
    val route = app.route ?: run { app.pop(); return }
    val dest = app.destination
    val units = app.store.units
    val view = LocalView.current
    androidx.compose.runtime.DisposableEffect(Unit) {
        view.keepScreenOn = true
        app.tracker.setNavigating(true)
        onDispose { view.keepScreenOn = false; app.tracker.setNavigating(false) }
    }
    val loc = app.tracker.location
    val state = loc?.let { Guidance.update(route, it, app.tracker.accuracy) }
    var rerouting by remember { mutableStateOf(false) }
    var lastReroute by remember { mutableStateOf(0L) }
    val free = app.freeCamera
    var showSteps by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
    LaunchedEffect(confirmEnd) { if (confirmEnd) { kotlinx.coroutines.delay(3000); confirmEnd = false } }
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }

    val latest = androidx.compose.runtime.rememberUpdatedState(state)
    var faster by remember { mutableStateOf<dev.directions.data.Route?>(null) }
    // Every 5 minutes, look for a quicker route in current traffic (a handful of requests per trip).
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(5 * 60_000L)
            val here = app.tracker.location ?: continue
            val d = app.destination ?: continue
            if (app.mode != Mode.Drive || !TomTom.enabled || !TomTom.budgetLeft || !app.router.isOnline()) continue
            val r = runCatching { withContext(Dispatchers.IO) { app.router.route(here, d.pos, app.mode, 0, app.stops.map { it.pos }) } }.getOrNull()?.firstOrNull() ?: continue
            val eta = latest.value?.etaS ?: continue
            faster = if (r.live && r.durationS + 120 < eta) r else null
        }
    }
    // Stops are done once reached, so a later reroute doesn't send the driver back to them.
    LaunchedEffect(loc) { if (loc != null) app.stops.removeAll { Geo.distance(it.pos, loc) < 60 } }
    val alongIdx = state?.let { s -> route.cumulative.indexOfFirst { it >= s.alongM }.coerceAtLeast(0) } ?: 0

    LaunchedEffect(state?.offRoute) {
        if (state?.offRoute == true && System.currentTimeMillis() - lastReroute > 8000) {
            lastReroute = System.currentTimeMillis()
            rerouting = true
            app.computeRoute(keepOnError = true)
            rerouting = false
        }
    }
    if (state?.arrived == true) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { app.popTo(Screen.Home) },
            title = { Text("You've arrived") },
            text = { Text(dest?.name ?: "") },
            confirmButton = { TextButton({ app.popTo(Screen.Home) }) { Text("Done") } },
        )
    }

    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(shown, enter = slideInVertically(tween(450)) { -it } + fadeIn(tween(450))) {
        Column(Modifier.statusBarsPadding().padding(12.dp)) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    val step = state?.step ?: route.steps.getOrNull(1) ?: route.steps.first()
                    Icon(
                        if (step.turn == Turn.Arrive) Icons.Filled.Place else Icons.Filled.ArrowBack, null,
                        Modifier.size(88.dp).rotate(Fmt.rotation(step.turn) + 90f),
                    )
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(Fmt.distance(state?.distanceToStepM ?: route.distanceM, units),
                            fontSize = 52.sp, fontWeight = FontWeight.Bold)
                        Text(step.text, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            route.lanesNear(alongIdx)?.let { LaneStrip(it, Modifier.padding(top = 8.dp)) }
            faster?.let { f ->
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.padding(top = 8.dp).fillMaxWidth()) {
                    Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val saves = (((latest.value?.etaS ?: f.durationS) - f.durationS) / 60).roundToInt()
                        Text("Faster route · saves $saves min", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        TextButton({ faster = null }) { Text("Dismiss") }
                        TextButton({ app.route = f; faster = null }) { Text("Switch") }
                    }
                }
            }
            AnimatedVisibility(rerouting || loc == null) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.padding(top = 8.dp)) {
                    Text(if (loc == null) "Waiting for GPS…" else "Rerouting…", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        }
        AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(450)) { it } + fadeIn(tween(450))) {
        Column(
            Modifier.navigationBarsPadding().padding(12.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(free && !showSteps) {
                androidx.compose.material3.ExtendedFloatingActionButton(
                    onClick = { app.freeCamera = false },
                    icon = { Icon(Icons.Filled.Place, null) },
                    text = { Text("Re-centre") },
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            route.speedLimitAt(alongIdx)?.let { SpeedSign(it, units) }
            if (state != null && TomTom.enabled && !showSteps) {
                if (!showMore) androidx.compose.material3.SmallFloatingActionButton({ showMore = true }) { Icon(Icons.Filled.Search, "Find along route") }
                else AlongRoute(app, route, alongIdx) {
                showMore = false
                scope.launch { app.computeRoute(keepOnError = true) }
            }
            }
            Surface(
                onClick = { showSteps = !showSteps },
                modifier = Modifier.fillMaxWidth().animateContentSize(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 3.dp,
            ) {
                Column {
                    if (showSteps) {
                        val currentIdx = route.steps.indexOf(state?.step).coerceAtLeast(0)
                        LazyColumn(Modifier.heightIn(max = 380.dp).padding(top = 8.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                            itemsIndexed(route.steps.drop(currentIdx)) { i, st ->
                                val idx = currentIdx + i
                                val segM = if (st.turn == Turn.Arrive) 0.0 else {
                                    val end = route.steps.getOrNull(idx + 1)?.shapeIndex ?: route.points.lastIndex
                                    route.cumulative[end.coerceIn(0, route.points.lastIndex)] - route.cumulative[st.shapeIndex.coerceIn(0, route.points.lastIndex)]
                                }
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val tint = if (i == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    Icon(
                                        if (st.turn == Turn.Arrive) Icons.Filled.Place else Icons.Filled.ArrowBack, null,
                                        Modifier.size(32.dp).rotate(Fmt.rotation(st.turn) + 90f), tint = tint,
                                    )
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(st.text, style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = if (i == 0) FontWeight.SemiBold else FontWeight.Normal)
                                        if (segM > 0) Text("Then ${Fmt.distance(segM, units)}", style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        androidx.compose.material3.HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    }
                    Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val rem = state?.remainingM ?: route.distanceM
                            val eta = state?.etaS ?: route.durationS
                            Text(Fmt.duration(eta), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                            Text("${Fmt.distance(rem, units)} · arrive ${Fmt.clock(eta)}", style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(if (showSteps) "Tap to hide directions" else "Tap for directions", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary)
                        }
                        Button(
                            onClick = { if (confirmEnd) app.pop() else confirmEnd = true },
                            modifier = Modifier.height(64.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = if (confirmEnd) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.errorContainer,
                                contentColor = if (confirmEnd) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onErrorContainer),
                        ) { Text(if (confirmEnd) "Tap to end" else "End", style = MaterialTheme.typography.titleMedium) }
                    }
                }
            }
        }
        }
    }
}

/** Vertical drag on the sheet header: reports each delta, then the fling velocity when released. */
private fun Modifier.sheetDrag(onDelta: (Float) -> Unit, onStop: (Float) -> Unit): Modifier = composed {
    val state = androidx.compose.foundation.gestures.rememberDraggableState { onDelta(it) }
    draggable(state, androidx.compose.foundation.gestures.Orientation.Vertical, onDragStopped = { onStop(it) })
}
