package dev.directions.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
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
            return if (model.current is dev.directions.Screen.Navigating && model.route != null) CarNavigationScreen(carContext, model)
            else DestinationScreen(carContext, model, intent).also { destinations = it }
        }

        // Other apps (e.g. Calendar) send CarContext.ACTION_NAVIGATE with a geo: address.
        override fun onNewIntent(intent: Intent) {
            destinations?.navigate(intent)
        }
    }
}
