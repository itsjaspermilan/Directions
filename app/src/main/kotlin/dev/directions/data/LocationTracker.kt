package dev.directions.data

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Tracks the device location with the platform LocationManager (no Play Services needed). */
class LocationTracker(context: Context) {
    private val lm = context.getSystemService(LocationManager::class.java)
    private val sm = context.getSystemService(SensorManager::class.java)
    private val rotationSensor = sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    /** The latest fix as delivered, with its timestamp, speed and course. */
    var rawLocation: Location? = null
        private set
    private var smoothed: Float? = null
    /** Compass direction the phone is pointing (degrees from true north), or null without a sensor. */
    var heading by mutableStateOf<Float?>(null)
        private set
    var location by mutableStateOf<LatLon?>(null)
        private set
    var bearing by mutableStateOf(0f)
        private set
    var speed by mutableStateOf(0f)
        private set
    var accuracy by mutableStateOf(Float.MAX_VALUE)
        private set

    private val sensorListener = object : SensorEventListener {
        private val rot = FloatArray(9)
        private val adj = FloatArray(9)
        private val ori = FloatArray(3)
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        override fun onSensorChanged(e: SensorEvent) {
            SensorManager.getRotationMatrixFromVector(rot, e.values)
            // Use the top edge of the phone when held flat, the camera direction when held upright.
            if (rot[8] > 0.7f || rot[8] < -0.7f) SensorManager.remapCoordinateSystem(rot, SensorManager.AXIS_X, SensorManager.AXIS_Z, adj)
            else System.arraycopy(rot, 0, adj, 0, 9)
            SensorManager.getOrientation(adj, ori)
            var deg = Math.toDegrees(ori[0].toDouble()).toFloat()
            rawLocation?.let { l ->
                deg += GeomagneticField(l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), System.currentTimeMillis()).declination
            }
            deg = (deg + 360) % 360
            val prev = smoothed
            val next = if (prev == null) deg else {
                val d = ((deg - prev + 540) % 360) - 180
                (prev + d * 0.25f + 360) % 360
            }
            smoothed = next
            val shown = heading
            if (shown == null || Math.abs(((next - shown + 540) % 360) - 180) > 2f) heading = next
        }
    }

    private var lastBearingLoc: LatLon? = null
    private var active = false
    private var gpsFixed = false

    /** While navigating, the map follows the GPS course, so the compass sensor is switched off to save power. */
    fun setNavigating(on: Boolean) {
        if (on == navigating) return
        navigating = on
        if (!active) return
        if (on) { sm?.unregisterListener(sensorListener); smoothed = null; heading = null }
        else rotationSensor?.let { sm?.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_UI) }
    }
    private var navigating = false

    private val networkListener: LocationListener = LocationListener { l: Location -> onFix(l) }
    private val listener: LocationListener = LocationListener { l: Location -> onFix(l) }

    private fun onFix(l: Location) {
        // Don't let a coarse network fix override a fresh GPS fix.
        if (l.provider == LocationManager.NETWORK_PROVIDER && accuracy < 50f && l.accuracy > accuracy) return
        // Once GPS is locked the network provider only costs power, so stop it.
        if (l.provider == LocationManager.GPS_PROVIDER && !gpsFixed) { gpsFixed = true; lm.removeUpdates(networkListener) }
        val p = LatLon(l.latitude, l.longitude)
        rawLocation = l
        if (l.hasBearing() && l.speed > 1f) bearing = l.bearing
        else lastBearingLoc?.let { prev ->
            if (Geo.distance(prev, p) > 8) bearing = bearingTo(prev, p)
        }
        if (lastBearingLoc == null || Geo.distance(lastBearingLoc!!, p) > 8) lastBearingLoc = p
        speed = l.speed
        accuracy = l.accuracy
        location = p
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (active) return
        active = true
        gpsFixed = false
        if (!navigating) rotationSensor?.let { sm.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_UI) }
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (lm.isProviderEnabled(provider)) {
                lm.getLastKnownLocation(provider)?.let { if (location == null) listener.onLocationChanged(it) }
                lm.requestLocationUpdates(provider, 1000L, 0f, if (provider == LocationManager.GPS_PROVIDER) listener else networkListener)
            }
        }
    }

    fun stop() {
        if (!active) return
        active = false
        sm?.unregisterListener(sensorListener)
        lm.removeUpdates(listener)
        lm.removeUpdates(networkListener)
    }

    private fun bearingTo(a: LatLon, b: LatLon): Float {
        val r = Math.toRadians(b.lon - a.lon)
        val y = Math.sin(r) * Math.cos(Math.toRadians(b.lat))
        val x = Math.cos(Math.toRadians(a.lat)) * Math.sin(Math.toRadians(b.lat)) -
            Math.sin(Math.toRadians(a.lat)) * Math.cos(Math.toRadians(b.lat)) * Math.cos(r)
        return ((Math.toDegrees(Math.atan2(y, x)) + 360) % 360).toFloat()
    }
}
