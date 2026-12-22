package dev.directions.car

import android.Manifest
import android.content.Intent
import dev.directions.GeoLink
import android.content.pm.PackageManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import dev.directions.AppModel
import dev.directions.data.Place
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Home, work, favourites and recent places; choosing one starts navigation. */
class DestinationScreen(carContext: CarContext, private val model: AppModel, private val launchIntent: Intent? = null) : Screen(carContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var busy = false

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                if (carContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                    carContext.requestPermissions(listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) { granted, _ ->
                        if (granted.isNotEmpty()) model.tracker.start()
                    }
                } else model.tracker.start()
            }

            override fun onStart(owner: LifecycleOwner) {
                launchIntent?.let { navigate(it) }
            }

            override fun onDestroy(owner: LifecycleOwner) = scope.cancel()
        })
    }

    private fun places(): List<Place> {
        val s = model.store
        return (listOfNotNull(s.home?.copy(category = "Home"), s.work?.copy(category = "Work")) + s.favourites + s.recents)
            .distinctBy { it.pos }.take(MAX_ITEMS)
    }

    fun navigate(intent: Intent) {
        val link = intent.data?.let { GeoLink.parse(it) } ?: return
        if (intent.action != CarContext.ACTION_NAVIGATE) return
        scope.launch {
            val place = link.pos?.let { Place(link.query ?: "Destination", "", it) } ?: link.query?.let { model.search(it).firstOrNull() }
            if (place != null) start(place)
            else CarToast.makeText(carContext, "Couldn't find that address", CarToast.LENGTH_LONG).show()
        }
    }

    fun start(place: Place) {
        if (busy) return
        busy = true
        CarToast.makeText(carContext, "Finding route to ${place.name}…", CarToast.LENGTH_SHORT).show()
        scope.launch {
            model.destination = place
            model.stops.clear()
            model.departAt = null
            model.arriveAt = null
            model.computeRoute()
            busy = false
            if (model.route != null) {
                model.store.addRecent(place)
                model.freeCamera = false
                model.push(dev.directions.Screen.Navigating)
                screenManager.push(CarNavigationScreen(carContext, model))
            } else {
                CarToast.makeText(carContext, model.routeError ?: "Couldn't find a route", CarToast.LENGTH_LONG).show()
            }
        }
    }

    private fun row(p: Place) = Row.Builder()
        .setTitle(p.category?.takeIf { it == "Home" || it == "Work" }?.let { "$it · ${p.name}" } ?: p.name)
        .apply { if (p.subtitle.isNotBlank()) addText(p.subtitle) }
        .setOnClickListener { start(p) }
        .build()

    override fun onGetTemplate(): Template {
        val list = ItemList.Builder().apply {
            places().forEach { addItem(row(it)) }
            setNoItemsMessage("Search for a destination, or save places on your phone.")
        }.build()
        return ListTemplate.Builder()
            .setTitle("Directions")
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(
                androidx.car.app.model.ActionStrip.Builder()
                    .addAction(Action.Builder().setTitle("Search").setOnClickListener { screenManager.push(SearchScreen(carContext, model, this)) }.build())
                    .build(),
            )
            .setSingleList(list)
            .build()
    }

    companion object { const val MAX_ITEMS = 12 }
}

private class SearchScreen(carContext: CarContext, private val model: AppModel, private val parent: DestinationScreen) : Screen(carContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var results: List<Place> = emptyList()
    private var loading = false

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) = scope.cancel()
        })
    }

    private fun search(q: String) {
        if (q.isBlank()) return
        loading = true
        invalidate()
        scope.launch {
            results = runCatching { model.search(q) }.getOrDefault(emptyList()).take(DestinationScreen.MAX_ITEMS)
            loading = false
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val items = ItemList.Builder().apply {
            results.forEach { p ->
                addItem(
                    Row.Builder().setTitle(p.name).apply { if (p.subtitle.isNotBlank()) addText(p.subtitle) }
                        .setOnClickListener { finish(); parent.start(p) }.build(),
                )
            }
        }.build()
        return SearchTemplate.Builder(object : SearchTemplate.SearchCallback {
            override fun onSearchTextChanged(searchText: String) {}
            override fun onSearchSubmitted(searchTerm: String) = search(searchTerm)
        })
            .setHeaderAction(Action.BACK)
            .setSearchHint("Where to?")
            .setShowKeyboardByDefault(true)
            .setLoading(loading)
            .apply { if (!loading) setItemList(items) }
            .build()
    }
}
