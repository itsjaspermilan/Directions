package dev.directions.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/** Colours and icon used to tint a place by its type; chosen to stay legible in light and dark themes. */
data class CatStyle(val icon: ImageVector, val container: Color, val content: Color)

private class Palette(val icon: ImageVector, val lightBg: Long, val lightFg: Long, val darkBg: Long, val darkFg: Long)

private val food = Palette(Icons.Filled.Place, 0xFFFFE0B2, 0xFF7A3E00, 0xFF5A3300, 0xFFFFD6A5)
private val shop = Palette(Icons.Filled.ShoppingCart, 0xFFE8DDFF, 0xFF4A2C8A, 0xFF3C2A6E, 0xFFD9C8FF)
private val transit = Palette(Icons.Filled.Place, 0xFFD3E4FF, 0xFF0B3B73, 0xFF0F3560, 0xFFBBD6FF)
private val health = Palette(Icons.Filled.Favorite, 0xFFFFD9DC, 0xFF7A1020, 0xFF6B1A26, 0xFFFFC2C8)
private val lodging = Palette(Icons.Filled.Home, 0xFFC5F0EA, 0xFF00504A, 0xFF0B4642, 0xFFA8E6DF)
private val nature = Palette(Icons.Filled.Place, 0xFFD3F0C9, 0xFF1D4D12, 0xFF1E4318, 0xFFBDE8B0)
private val auto = Palette(Icons.Filled.Build, 0xFFFFF0B3, 0xFF5A4600, 0xFF4F4000, 0xFFFFE680)
private val saved = Palette(Icons.Filled.Star, 0xFFFFD9E8, 0xFF7A1048, 0xFF661A40, 0xFFFFC2DC)
private val person = Palette(Icons.Filled.Person, 0xFFCFE5FF, 0xFF0D3C6E, 0xFF12365C, 0xFFB4D6FF)
private val other = Palette(Icons.Filled.Place, 0xFFDDE3EA, 0xFF2F3942, 0xFF38414B, 0xFFD3DAE2)

private fun palette(cat: String?): Palette {
    val c = cat?.lowercase().orEmpty()
    fun has(vararg k: String) = k.any { c.contains(it) }
    return when {
        c == "favourite" -> saved
        c == "home" || c == "work" -> person
        has("restaurant", "cafe", "coffee", "bar", "pub", "food", "bakery", "pizza", "burger", "fast", "ice cream", "diner", "brewery", "eat") -> food
        has("shop", "store", "market", "mall", "supermarket", "grocery", "boutique", "retail", "clothing") -> shop
        has("station", "airport", "bus", "train", "subway", "transit", "ferry", "stop", "terminal", "parking") -> transit
        has("hospital", "clinic", "pharmacy", "doctor", "dentist", "health", "medical", "veterinar") -> health
        has("hotel", "motel", "hostel", "lodging", "guest", "apartment", "house", "residential", "resort", "camp") -> lodging
        has("park", "forest", "beach", "garden", "trail", "lake", "nature", "peak", "campground", "playground") -> nature
        has("fuel", "gas", "car", "auto", "repair", "charging", "garage") -> auto
        else -> other
    }
}

@Composable
fun catStyle(cat: String?): CatStyle {
    val p = palette(cat)
    return if (isSystemInDarkTheme()) CatStyle(p.icon, Color(p.darkBg), Color(p.darkFg)) else CatStyle(p.icon, Color(p.lightBg), Color(p.lightFg))
}

fun prettyCategory(cat: String?): String? =
    cat?.replace('_', ' ')?.trim()?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() }
