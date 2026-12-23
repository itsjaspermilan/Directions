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
import dev.directions.DirectionsApp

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
            // Reconnecting mid-trip resumes guidance, with the destination list underneath for when it ends.
            if (model.current !is dev.directions.Screen.Navigating || model.route == null) return root
            carContext.getCarService(ScreenManager::class.java).push(root)
            return CarNavigationScreen(carContext, model)
        }

        // Other apps (e.g. Calendar) send CarContext.ACTION_NAVIGATE with a geo: address.
        override fun onNewIntent(intent: Intent) {
            destinations?.navigate(intent)
        }
    }
}
