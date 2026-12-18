package dev.directions.routing

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.directions.data.LatLon
import dev.directions.data.Mode
import dev.directions.data.Route
import dev.directions.data.Store

/** Picks Valhalla (online) or BRouter (offline) and falls back to the other if one fails. */
class Router(private val context: Context, private val store: Store) {
    val offline = BRouterEngine(context)

    init { TomTom.init(context) }

    fun isOnline(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Best route first; online routing may add alternatives. */
    fun route(from: LatLon, to: LatLon, mode: Mode, alternates: Int = 0, via: List<LatLon> = emptyList(), departAt: Long? = null, arriveAt: Long? = null): List<Route> {
        val avoid = store.avoidTolls
        val canOffline = offline.hasCoverage(from, to)
        val online = isOnline()
        val offlineFirst = canOffline && (store.offlineFirst || !online)
        val attempts = buildList<() -> List<Route>> {
            val tom = { TomTom.routes(from, to, via, avoid, alternates, departAt, arriveAt) }
            val on = { ValhallaClient.routes(from, to, mode, avoid, store.units, alternates) }
            val off = { listOf(offline.route(from, to, mode, avoid)) }
            if (offlineFirst) {
                add(off); if (online) add(on)
            } else {
                if (online && mode == Mode.Drive && TomTom.enabled && TomTom.budgetLeft) add(tom)
                if (online) add(on); if (canOffline) add(off)
            }
        }
        if (attempts.isEmpty()) error("You're offline and no downloaded area covers this trip.")
        var last: Throwable? = null
        for (a in attempts) {
            try { return a() } catch (e: Exception) { android.util.Log.w("Router", "route attempt failed", e); last = e }
        }
        throw last!!
    }
}
