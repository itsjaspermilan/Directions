package dev.directions

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/** Foreground service that keeps location updates flowing while turn-by-turn navigation is in the background. */
class NavigationService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val model = (application as DirectionsApp).model
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Navigation", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentTitle("Navigating")
            .setContentText(model.destination?.name?.let { "To $it" } ?: "Directions in progress")
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        startForeground(2, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        model.tracker.start()
        return START_NOT_STICKY
    }

    companion object {
        const val CHANNEL = "navigation"

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, NavigationService::class.java))
            } catch (_: Exception) {
                // Starting from the background can be refused; navigation still works while the app is visible.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, NavigationService::class.java))
        }
    }
}
