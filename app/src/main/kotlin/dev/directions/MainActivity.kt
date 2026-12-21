package dev.directions

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import dev.directions.data.Place
import dev.directions.ui.go
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import dev.directions.ui.RouteMap
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import dev.directions.ui.AddAreaScreen
import dev.directions.ui.DirectionsTheme
import dev.directions.ui.HomeScreen
import dev.directions.ui.NavigationScreen
import dev.directions.ui.OfflineScreen
import dev.directions.ui.PreviewScreen
import dev.directions.ui.SearchScreen
import dev.directions.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    private lateinit var app: AppModel
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app = (application as DirectionsApp).model
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            DirectionsTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { Root(app) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    // geo:lat,lon?q=address links (e.g. from Calendar) open a route preview to that place.
    private fun handleIntent(intent: Intent) {
        val uri = intent.data?.takeIf { intent.action == Intent.ACTION_VIEW && it.scheme == "geo" } ?: return
        intent.data = null
        val link = GeoLink.parse(uri) ?: return
        val coords = link.pos
        val query = link.query
        if (app.current is Screen.Navigating) return
        scope.launch {
            val place = when {
                coords != null -> Place(query ?: "Dropped pin", "", coords)
                query != null -> {
                    Toast.makeText(this@MainActivity, "Finding $query…", Toast.LENGTH_SHORT).show()
                    app.search(query).firstOrNull()
                }
                else -> null
            }
            if (place == null) {
                Toast.makeText(this@MainActivity, "Couldn't find that address", Toast.LENGTH_LONG).show()
                return@launch
            }
            app.popTo(Screen.Home)
            go(app, place)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    override fun onStart() {
        super.onStart()
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) app.tracker.start()
    }

    override fun onStop() {
        super.onStop()
        if (app.current !is Screen.Navigating) app.tracker.stop()
    }
}

@Composable
private fun opaque(content: @Composable () -> Unit) = Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { content() }

@Composable
private fun Root(app: AppModel) {
    val context = LocalContext.current
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it.values.any { granted -> granted }) app.tracker.start()
    }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val needLocation = {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        } else app.tracker.start()
    }
    val needNotifications = {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Predictive back: the screen shrinks, rounds and drifts toward the swipe edge while the gesture is in progress.
    val backProgress = remember { androidx.compose.animation.core.Animatable(0f) }
    var backEdge by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    PredictiveBackHandler(enabled = app.stack.size > 1) { events ->
        try {
            events.collect { e -> backEdge = e.swipeEdge; backProgress.snapTo(e.progress) }
            app.pop()
            backProgress.animateTo(0f, tween(220))
        } catch (c: kotlin.coroutines.cancellation.CancellationException) {
            backProgress.animateTo(0f, androidx.compose.animation.core.spring())
            throw c
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current

    val onMap = app.current.let { it is Screen.Home || it is Screen.Preview || it is Screen.Navigating }
    Box(Modifier.fillMaxSize()) {
    // Composed from the start (invisible off the map screens) so the style and tiles are loaded before the first route.
    val mapAlpha by androidx.compose.animation.core.animateFloatAsState(if (onMap) 1f else 0f, tween(if (onMap) 300 else 200), label = "mapAlpha")
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = mapAlpha }) { RouteMap(app) }
    Box(Modifier.fillMaxSize().graphicsLayer {
        val p = backProgress.value
        scaleX = 1f - 0.1f * p; scaleY = scaleX
        translationX = (if (backEdge == androidx.activity.BackEventCompat.EDGE_LEFT) 1 else -1) * p * 32.dp.toPx()
        shape = androidx.compose.foundation.shape.RoundedCornerShape((28 * p).dp)
        clip = p > 0f
    }) {
    AnimatedContent(
        targetState = app.current,
        transitionSpec = {
            val mapPair = (initialState is Screen.Preview || initialState is Screen.Navigating) &&
                (targetState is Screen.Preview || targetState is Screen.Navigating)
            if (mapPair) return@AnimatedContent fadeIn(tween(350)) togetherWith fadeOut(tween(250))
            val toMap = targetState is Screen.Preview || targetState is Screen.Navigating
            val fromMap = initialState is Screen.Preview || initialState is Screen.Navigating
            // Sheets rise from the bottom over the fading-in map instead of sliding sideways across it.
            if (toMap) return@AnimatedContent (slideInVertically(tween(380, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it / 3 } + fadeIn(tween(300))) togetherWith fadeOut(tween(150))
            if (fromMap) return@AnimatedContent fadeIn(tween(250, 80)) togetherWith (slideOutVertically(tween(300)) { it / 3 } + fadeOut(tween(200)))
            val forward = app.stack.size >= 2 && targetState == app.stack.last() &&
                app.stack.indexOf(initialState) in 0 until app.stack.lastIndex
            if (forward) {
                (slideInHorizontally(tween(350)) { it / 4 } + fadeIn(tween(250))) togetherWith fadeOut(tween(150))
            } else {
                fadeIn(tween(250)) togetherWith (slideOutHorizontally(tween(350)) { it / 4 } + fadeOut(tween(200)))
            }
        },
        label = "screen",
    ) { screen ->
        when (screen) {
            Screen.Home -> HomeScreen(app, needLocation)
            is Screen.Search -> opaque { SearchScreen(app, screen.purpose) }
            Screen.Preview -> PreviewScreen(app)
            Screen.Navigating -> NavigationScreen(app)
            Screen.Offline -> opaque { OfflineScreen(app, needNotifications) }
            Screen.AddArea -> opaque { AddAreaScreen(app, needLocation) }
            Screen.Settings -> opaque { SettingsScreen(app) }
        }
    }
    }
    }
}
