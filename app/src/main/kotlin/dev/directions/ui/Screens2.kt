@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package dev.directions.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.directions.AppModel
import dev.directions.Purpose
import dev.directions.Screen
import dev.directions.data.Place
import dev.directions.data.Units
import dev.directions.offline.Area
import dev.directions.offline.AreaStatus
import dev.directions.offline.Coverage
import dev.directions.offline.DownloadService
import dev.directions.offline.DownloadState
import dev.directions.offline.Estimate
import dev.directions.offline.Estimator
import dev.directions.routing.BRouterEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
private fun SubScreen(title: String, onBack: () -> Unit, fab: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.Filled.ArrowBack, "Back") } },
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = fab,
        content = content,
    )
}

@Composable
private fun GroupLabel(text: String) {
    Text(text, Modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

/** One row in a grouped settings list; pass [onClick] for tappable rows and [trailing] for a switch or similar. */
@Composable
private fun SettingRow(
    i: Int, n: Int, title: String, subtitle: String? = null, onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    val content = @Composable {
        ListItem(
            headlineContent = { Text(title) },
            supportingContent = subtitle?.let { { Text(it) } },
            trailingContent = trailing,
            colors = colors,
        )
    }
    if (onClick != null) Surface(onClick, shape = groupedShape(i, n), color = MaterialTheme.colorScheme.surfaceContainer) { content() }
    else Surface(shape = groupedShape(i, n), color = MaterialTheme.colorScheme.surfaceContainer) { content() }
}

@Composable
private fun SwitchRow(i: Int, n: Int, title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) =
    SettingRow(i, n, title, subtitle, onClick = { onChange(!checked) }) { Switch(checked, onChange) }

@Composable
fun SettingsScreen(app: AppModel) {
    app.settingsVersion
    SubScreen("Settings", { app.pop() }) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item { GroupLabel("Units") }
            item {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
                    Units.entries.forEachIndexed { i, u ->
                        SegmentedButton(
                            selected = app.store.units == u,
                            onClick = { app.store.units = u; app.touchSettings() },
                            shape = SegmentedButtonDefaults.itemShape(i, Units.entries.size),
                        ) { Text(u.label) }
                    }
                }
            }
            item { GroupLabel("Routing") }
            item { SwitchRow(0, 3, "Avoid tolls", "Prefer routes without toll roads when driving", app.store.avoidTolls) { app.store.avoidTolls = it; app.touchSettings() } }
            item { SwitchRow(1, 3, "Prefer offline routing", "Use downloaded areas even when you have signal", app.store.offlineFirst) { app.store.offlineFirst = it; app.touchSettings() } }
            item { SwitchRow(2, 3, "Live traffic", "Show traffic on the map (uses TomTom)", app.showTraffic) { app.showTraffic = it; app.store.showTraffic = it } }
            item { GroupLabel("Home screen") }
            item { SwitchRow(0, 2, "Home shortcut", "Show Home as one of the shortcuts under the search bar", app.store.showHome) { app.store.showHome = it; app.touchSettings() } }
            item { SwitchRow(1, 2, "Work shortcut", "Show Work as one of the shortcuts under the search bar", app.store.showWork) { app.store.showWork = it; app.touchSettings() } }
            item { GroupLabel("Shortcuts") }
            item { PinSettings(app) }
            item { GroupLabel("Data") }
            item {
                SettingRow(0, 3, "Offline maps", "${app.areas.all().count { it.status == AreaStatus.Ready }} downloaded", onClick = { app.push(Screen.Offline) })
            }
            item { SettingRow(1, 3, "Clear Home & Work", "Remove both saved shortcuts", onClick = { app.store.home = null; app.store.work = null; app.touchSettings() }) }
            item { SettingRow(2, 3, "Clear recent places", null, onClick = { app.store.recents = emptyList(); app.touchSettings() }) }
            item {
                Text(
                    "Map data © OpenStreetMap contributors. Places © Overture Maps Foundation (CDLA-Permissive-2.0). " +
                        "Tiles by OpenFreeMap. Online routing by Valhalla (openstreetmap.de), search by Photon (Komoot). " +
                        "Offline routing by BRouter.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(8.dp),
                )
            }
        }
    }
}

@Composable
fun OfflineScreen(app: AppModel, onNeedNotifications: () -> Unit) {
    val context = LocalContext.current
    val version by DownloadState.areasVersion.collectAsState()
    val progress by DownloadState.progress.collectAsState()
    val areas = remember(version) { app.areas.all() }
    SubScreen(
        "Offline maps", { app.pop() },
        fab = {
            ExtendedFloatingActionButton(onClick = { onNeedNotifications(); app.areaCenter = null; app.push(Screen.AddArea) }) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.size(8.dp)); Text("Add area")
            }
        },
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (areas.isEmpty()) {
                item {
                    Text(
                        "No areas yet. Download a region of the US or Canada to get maps, turn-by-turn routing and nearby places without a connection.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp),
                    )
                }
            }
            items(areas, key = { it.id }) { a ->
                val p = progress?.takeIf { it.areaId == a.id }
                Card(shape = MaterialTheme.shapes.extraLarge, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(a.name, style = MaterialTheme.typography.titleMedium)
                                val detail = when (a.status) {
                                    AreaStatus.Ready -> "${a.radiusKm} km radius · ${a.poiCount} places"
                                    AreaStatus.Downloading -> p?.stage ?: "Starting…"
                                    AreaStatus.Failed -> "Failed: ${a.message ?: "unknown error"}"
                                }
                                Text(detail, style = MaterialTheme.typography.bodyMedium, color = if (a.status == AreaStatus.Failed)
                                    MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (a.status == AreaStatus.Downloading) {
                                OutlinedButton({ DownloadService.cancel(context) }) { Text("Cancel") }
                            } else {
                                if (a.status == AreaStatus.Failed) OutlinedButton({ DownloadService.start(context, a.id) }) { Text("Retry") }
                                IconButton({ deleteArea(app, a) }) { Icon(Icons.Filled.Delete, "Delete") }
                            }
                        }
                        if (a.status == AreaStatus.Downloading) {
                            LinearWavyProgressIndicator(progress = { p?.fraction ?: 0f }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

private fun deleteArea(app: AppModel, a: Area) {
    app.poi.deleteRegion(a.id)
    app.areas.remove(a.id)
    if (a.mapRegionId >= 0) {
        val mgr = org.maplibre.android.offline.OfflineManager.getInstance(app.appContext)
        mgr.listOfflineRegions(object : org.maplibre.android.offline.OfflineManager.ListOfflineRegionsCallback {
            override fun onList(regions: Array<org.maplibre.android.offline.OfflineRegion>?) {
                regions?.firstOrNull { it.id == a.mapRegionId }?.delete(object : org.maplibre.android.offline.OfflineRegion.OfflineRegionDeleteCallback {
                    override fun onDelete() = Unit
                    override fun onError(error: String) = Unit
                })
            }
            override fun onError(error: String) = Unit
        })
    }
    // Remove road segments no remaining area needs.
    val needed = app.areas.all().flatMap { BRouterEngine.tilesForBox(it.south, it.west, it.north, it.east) }.toSet()
    val dir = File(app.appContext.filesDir, "brouter/segments4")
    dir.listFiles()?.filter { it.name.endsWith(".rd5") && it.name !in needed }?.forEach { it.delete() }
}

@Composable
fun AddAreaScreen(app: AppModel, onNeedLocation: () -> Unit) {
    val context = LocalContext.current
    val center = app.areaCenter
    val me = app.tracker.location
    var radius by remember { mutableStateOf(25) }
    var useMe by remember { mutableStateOf(true) }
    var estimate by remember { mutableStateOf<Estimate?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val pos = if (center != null && !useMe) center.pos else me
    val name = if (center != null && !useMe) center.name else "Current location"
    val inCoverage = pos != null && Coverage.contains(pos)
    val draft = pos?.let { Area("draft", name, it, radius, AreaStatus.Downloading) }

    LaunchedEffect(center) { if (center != null) useMe = false }
    LaunchedEffect(pos, radius) {
        estimate = null; error = null
        val d = draft ?: return@LaunchedEffect
        if (!inCoverage) return@LaunchedEffect
        busy = true
        try {
            estimate = withContext(Dispatchers.IO) { Estimator.estimate(context, d) }
        } catch (e: Exception) {
            error = "Couldn't estimate size: ${e.message}"
        }
        busy = false
    }

    SubScreen("Add area", { app.pop() }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Centre", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(useMe, { useMe = true; onNeedLocation() }, { Text("My location") })
                FilterChip(!useMe, { app.push(Screen.Search(Purpose.AreaCenter)) }, { Text(center?.name ?: "Search a place") })
            }
            Text("Radius", style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(25, 50, 100).forEachIndexed { i, r ->
                    SegmentedButton(radius == r, { radius = r }, SegmentedButtonDefaults.itemShape(i, 3)) { Text("$r km") }
                }
            }
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when {
                        pos == null -> Text("Waiting for your location…")
                        !inCoverage -> Text("Offline areas are available in the United States and Canada only.",
                            color = MaterialTheme.colorScheme.error)
                        busy -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { LoadingIndicator() }
                        error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                        estimate != null -> {
                            val e = estimate!!
                            fun f(b: Long) = Formatter.formatShortFileSize(context, b)
                            Text("Download size ≈ ${f(e.total)}", style = MaterialTheme.typography.titleLarge)
                            Text("Roads & routing: ${f(e.roadsBytes)}\nPlaces: ${f(e.placesBytes)}\nMap tiles (approx.): ${f(e.mapBytes)}",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Road data is shared by nearby areas, so adding a neighbouring area later is cheaper.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Button(
                onClick = {
                    val d = draft ?: return@Button
                    val a = d.copy(id = System.currentTimeMillis().toString(), name = "$name · $radius km")
                    app.areas.put(a)
                    DownloadService.start(context, a.id)
                    app.pop()
                },
                enabled = draft != null && inCoverage && estimate != null,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("Download") }
        }
    }
}
