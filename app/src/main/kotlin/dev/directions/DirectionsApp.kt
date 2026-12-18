package dev.directions

import android.app.Application

/** Owns the app model so navigation state survives the activity being destroyed and recreated. */
class DirectionsApp : Application() {
    val model: AppModel by lazy { AppModel(this) }
}
