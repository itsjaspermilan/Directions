@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package dev.directions.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.directions.AppModel
import dev.directions.Purpose
import dev.directions.Screen
import dev.directions.data.Place

val PinIcons: List<Pair<String, ImageVector>> = listOf(
    "home" to Icons.Filled.Home, "person" to Icons.Filled.Person, "favorite" to Icons.Filled.Favorite,
    "star" to Icons.Filled.Star, "place" to Icons.Filled.Place, "cart" to Icons.Filled.ShoppingCart,
    "build" to Icons.Filled.Build, "face" to Icons.Filled.Face, "phone" to Icons.Filled.Phone,
    "mail" to Icons.Filled.Email, "calendar" to Icons.Filled.DateRange, "bell" to Icons.Filled.Notifications,
    "like" to Icons.Filled.ThumbUp, "lock" to Icons.Filled.Lock, "info" to Icons.Filled.Info,
    "account" to Icons.Filled.AccountCircle,
)

enum class PinKind { Home, Work, Favourite }

class Pin(val key: String, val kind: PinKind, val place: Place?, val label: String, val iconName: String, val icon: ImageVector)

private fun iconFor(name: String?, fallback: String) =
    PinIcons.firstOrNull { it.first == name } ?: PinIcons.first { it.first == fallback }

/** Home, Work and favourites, in that order, capped at the six slots on the home screen. */
fun pinsOf(app: AppModel): List<Pin> {
    val s = app.store
    val out = mutableListOf<Pin>()
    fun add(key: String, kind: PinKind, place: Place?, defLabel: String, defIcon: String) {
        val (iconName, icon) = iconFor(s.pinIconName(key), defIcon)
        out += Pin(key, kind, place, s.pinLabel(key) ?: defLabel, iconName, icon)
    }
    if (s.showHome) add("home", PinKind.Home, s.home, "Home", "home")
    if (s.showWork) add("work", PinKind.Work, s.work, "Work", "person")
    s.favourites.forEach { add("${it.pos.lat},${it.pos.lon}", PinKind.Favourite, it, it.name, "favorite") }
    return out.take(6)
}

fun openPin(app: AppModel, pin: Pin) {
    val p = pin.place
    when {
        p != null -> go(app, p)
        pin.kind == PinKind.Home -> app.push(Screen.Search(Purpose.Home))
        pin.kind == PinKind.Work -> app.push(Screen.Search(Purpose.Work))
    }
}

/** One row up to three wide, two rows beyond that; every row shares the full width equally. */
@Composable
fun PinGrid(app: AppModel) {
    val pins = pinsOf(app)
    if (pins.isEmpty()) return
    var editing by remember { mutableStateOf<Pin?>(null) }
    val rows = when (pins.size) {
        in 1..3 -> listOf(pins)
        4 -> pins.chunked(2)
        else -> listOf(pins.take(3), pins.drop(3))
    }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { PinTile(it, Modifier.weight(1f), onClick = { openPin(app, it) }, onLongClick = { editing = it }) }
            }
        }
    }
    editing?.let { PinEditDialog(app, it) { editing = null } }
}

@Composable
private fun PinTile(pin: Pin, modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
    val (container, content) = when (pin.kind) {
        PinKind.Home -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        PinKind.Work -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        PinKind.Favourite -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    }
    Surface(
        modifier = modifier.height(76.dp).combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = MaterialTheme.shapes.extraLarge, color = container, contentColor = content,
    ) {
        Column(Modifier.padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(pin.icon, null)
            Spacer(Modifier.height(4.dp))
            Text(pin.label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun PinEditDialog(app: AppModel, pin: Pin, onDismiss: () -> Unit) {
    var label by remember { mutableStateOf(pin.label) }
    var icon by remember { mutableStateOf(pin.iconName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit shortcut") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(label, { label = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                PinIcons.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        row.forEach { (name, vec) ->
                            IconButton(
                                { icon = name },
                                colors = IconButtonDefaults.iconButtonColors(
                                    containerColor = if (icon == name) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                    contentColor = if (icon == name) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                            ) { Icon(vec, name) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                app.store.setPin(pin.key, label.trim().ifEmpty { null }, icon)
                app.touchSettings(); onDismiss()
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                when (pin.kind) {
                    PinKind.Favourite -> TextButton({ pin.place?.let { app.store.removeFavourite(it) }; app.touchSettings(); onDismiss() }) { Text("Remove") }
                    else -> TextButton({
                        onDismiss()
                        app.push(Screen.Search(if (pin.kind == PinKind.Home) Purpose.Home else Purpose.Work))
                    }) { Text("Change place") }
                }
                TextButton(onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** Settings list of the shortcuts under the search bar, each tappable to rename or change its icon. */
@Composable
fun PinSettings(app: AppModel) {
    val pins = pinsOf(app)
    var editing by remember { mutableStateOf<Pin?>(null) }
    if (pins.isEmpty()) {
        Text(
            "Favourite a place from its directions screen to pin it here.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(8.dp),
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        pins.forEachIndexed { i, pin ->
            Surface(
                onClick = { editing = pin },
                shape = groupedShape(i, pins.size),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(pin.icon, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.size(16.dp))
                    Text(pin.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    editing?.let { PinEditDialog(app, it) { editing = null } }
}
