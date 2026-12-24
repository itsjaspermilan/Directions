package dev.directions.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import dev.directions.AppModel
import dev.directions.DirectionsApp
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Android Auto entry point: pick a saved or searched destination, then follow turn-by-turn guidance on the car display. */
class DirectionsCarService : CarAppService() {
    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(applicationContext).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()

    override fun onCreateSession(): Session = object : Session() {
        private var destinations: DestinationScreen? = null

        override fun onCreateScreen(intent: Intent): Screen {
            val model = (application as DirectionsApp).model
            val map = CarMap(carContext, model)
            carContext.getCarService(AppManager::class.java).setSurfaceCallback(map)
            lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) = map.destroy()
            })
            val root = DestinationScreen(carContext, model, intent).also { destinations = it }
            val screens = carContext.getCarService(ScreenManager::class.java)
            // Navigation started on the phone (or still running from before a reconnect) shows up on the car too.
            val follow = MainScope()
            lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onCreate(owner: LifecycleOwner) {
                    follow.launch {
                        while (true) {
                            delay(1000)
                            if (navigating(model) && screens.top !is CarNavigationScreen) screens.push(CarNavigationScreen(carContext, model))
                        }
                    }
                }
                override fun onDestroy(owner: LifecycleOwner) = follow.cancel()
            })
            if (!navigating(model)) return root
            screens.push(root)
            return CarNavigationScreen(carContext, model)
        }

        private fun navigating(model: AppModel) = model.current is dev.directions.Screen.Navigating && model.route != null

        // Other apps (e.g. Calendar) send CarContext.ACTION_NAVIGATE with a geo: address.
        override fun onNewIntent(intent: Intent) {
            destinations?.navigate(intent)
        }
    }
}
