package dev.directions

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.directions.data.LatLon
import dev.directions.data.LocationTracker
import dev.directions.data.Mode
import dev.directions.data.Place
import dev.directions.data.Route
import dev.directions.data.Store
import dev.directions.offline.AreaStore
import dev.directions.offline.PoiDb
import dev.directions.routing.Router
import dev.directions.routing.TomTom
import dev.directions.search.NominatimClient
import dev.directions.search.PhotonClient
import dev.directions.data.SearchCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Home : Screen
    data class Search(val purpose: Purpose) : Screen
    data object Preview : Screen
    data object Navigating : Screen
    data object Offline : Screen
    data object AddArea : Screen
    data object Settings : Screen
}

enum class Purpose { Destination, Home, Work, AreaCenter, Stop }

class AppModel(context: Context) {
    val appContext: Context = context.applicationContext
    val store = Store(appContext)
    val router = Router(appContext, store)
    val poi = PoiDb(appContext)
    val areas = AreaStore(appContext)
    val tracker = LocationTracker(appContext)

    val stack = mutableStateListOf<Screen>(Screen.Home)
    val current: Screen get() = stack.last()

    var destination by mutableStateOf<Place?>(null)
    var mode by mutableStateOf(store.mode)
    var routes by mutableStateOf<List<Route>>(emptyList())
    var routeIndex by mutableStateOf(0)
    var route: Route?
        get() = routes.getOrNull(routeIndex)
        set(v) { routes = listOfNotNull(v); routeIndex = 0 }
    /** Intermediate stops between the user and [destination]. */
    val stops = mutableStateListOf<Place>()
    var previewExpanded by mutableStateOf(false)
    var departAt by mutableStateOf<Long?>(null)
    var arriveAt by mutableStateOf<Long?>(null)
    var showTraffic by mutableStateOf(store.showTraffic)
    var routing by mutableStateOf(false)
    var routeError by mutableStateOf<String?>(null)
    // Shared by the persistent route map and the Preview/Navigation overlays.
    var freeCamera by mutableStateOf(false)
    var sheetPx by mutableStateOf(0)
    var areaCenter by mutableStateOf<Place?>(null)

    // Bumped when settings change so composables re-read the store.
    var settingsVersion by mutableStateOf(0)

    fun push(s: Screen) { stack += s; syncNavigationService() }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex); syncNavigationService() }
    fun popTo(s: Screen) { while (stack.size > 1 && stack.last() != s) stack.removeAt(stack.lastIndex); syncNavigationService() }

    private fun syncNavigationService() {
        if (current is Screen.Navigating) NavigationService.start(appContext) else NavigationService.stop(appContext)
    }

    fun touchSettings() { settingsVersion++ }

    fun chooseMode(m: Mode) { mode = m; store.mode = m }

    suspend fun computeRoute(keepOnError: Boolean = false) {
        val dest = destination ?: return
        val from = tracker.location
        routing = true
        routeError = null
        if (from == null) {
            routing = false
            routeError = "Waiting for your location…"
            return
        }
        try {
            // While navigating, a reroute only needs the best route.
            val found = withContext(Dispatchers.IO) { router.route(from, dest.pos, mode, if (keepOnError) 0 else 2, stops.map { it.pos },
                if (keepOnError) null else departAt, if (keepOnError) null else arriveAt) }
            routes = found; routeIndex = 0
        } catch (e: Exception) {
            if (!keepOnError) route = null
            routeError = e.message ?: "Couldn't find a route"
        } finally {
            routing = false
        }
    }

    private val searchCache = SearchCache(appContext)
    // Geocoded addresses never move, so keep them for a year and reuse them across queries and offline.
    private val addressCache = SearchCache(appContext, 3000, 365L * 24 * 3600 * 1000, "address-cache.json")

    private fun key(query: String, near: LatLon) =
        "${query.trim().lowercase()}|${"%.1f".format(near.lat)}|${"%.1f".format(near.lon)}"

    /**
     * Saved places, downloaded Overture places and online OSM results. [onPartial] fires as soon as the fast local
     * results are ready; the returned list adds online results, which are cached on disk.
     */
    suspend fun search(query: String, onPartial: (List<Place>) -> Unit = {}): List<Place> = coroutineScope {
        val q = query.trim().lowercase()
        val near = tracker.location ?: LatLon(39.8283, -98.5795)
        val saved = (listOfNotNull(store.home?.copy(category = "Home"), store.work?.copy(category = "Work")) + store.favourites)
            .filter { it.name.lowercase().contains(q) || it.category?.lowercase() == q }
        val k = key(query, near)
        val isAddr = NominatimClient.looksLikeAddress(query)
        val ak = NominatimClient.normalize(query)
        val cachedAddr = if (isAddr) addressCache.get(ak) else null
        val cached = searchCache.get(k)
        val known = if (isAddr) addressCache.lookup(q) else emptyList()
        val onlineJob = async(Dispatchers.IO) {
            if (isAddr && cachedAddr != null) return@async cachedAddr
            (if (isAddr) null else cached) ?: if (router.isOnline()) {
                val addr = if (isAddr) runCatching { NominatimClient.search(query, near).also { addressCache.put(ak, it) } }.getOrDefault(emptyList()) else emptyList()
                val photon = runCatching { PhotonClient.search(query, near) }.getOrNull()
                // TomTom only when the free geocoders came up empty; results are cached like the rest.
                val found = photon.orEmpty().ifEmpty {
                    if (TomTom.enabled && TomTom.budgetLeft) runCatching { TomTom.search(query, near) }.getOrDefault(emptyList()) else emptyList()
                }
                if (photon == null && addr.isEmpty() && found.isEmpty()) null else (addr + found).also { searchCache.put(k, it) }
            } else null
        }
        val local = withContext(Dispatchers.IO) { runCatching { poi.search(q, near, 6) }.getOrDefault(emptyList()) }
        onPartial(if (isAddr) merge(saved, cachedAddr ?: known, local) else merge(saved, local, cached.orEmpty()))
        val online = onlineJob.await().orEmpty().ifEmpty { known }
        // Street addresses: the geocoded address first, then businesses located there.
        if (NominatimClient.looksLikeAddress(query)) merge(saved, online, local) else merge(saved, local, online)
    }

    private fun merge(vararg lists: List<Place>): List<Place> {
        val merged = ArrayList<Place>()
        for (p in lists.flatMap { it }) {
            if (merged.none { it.name.equals(p.name, true) && dev.directions.data.Geo.distance(it.pos, p.pos) < 150 }) merged += p
        }
        return merged
    }
}
