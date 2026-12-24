package dev.directions.car

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dev.directions.data.Route
import dev.directions.data.Turn
import dev.directions.data.Units
import dev.directions.routing.NavState
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Spoken turn-by-turn prompts on the navigation audio stream, so Android Auto plays them through the car and ducks
 * music: one early "In 800 metres, turn left onto …" and one as the turn comes up.
 */
class Voice(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()
    private var ready = false
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) setUp()
    }
    private val said = HashSet<String>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var closing = false

    private fun setUp() {
        tts.setAudioAttributes(attributes)
        tts.language = Locale.getDefault()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) = release()
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) = release()
            override fun onError(id: String?, code: Int) = release()
        })
    }

    private fun release() {
        main.post {
            if (tts.isSpeaking) return@post
            audio.abandonAudioFocusRequest(focus)
            if (closing) close()
        }
    }

    fun say(text: String) {
        if (!ready || muted) return
        audio.requestAudioFocus(focus)
        tts.speak(text, TextToSpeech.QUEUE_ADD, null, text)
    }

    /** Speaks any prompt that [s] has just reached. [speed] is in m/s. */
    fun update(route: Route, s: NavState, speed: Float, units: Units, destination: String?) {
        // Until the engine is up nothing can be spoken; leave prompts unmarked so they're said once it is.
        if (!ready || closing) return
        val step = s.step
        // Keyed by place rather than step index, so a reroute doesn't repeat a prompt for the same manoeuvre.
        val at = route.points[step.shapeIndex.coerceIn(0, route.points.lastIndex)]
        val key = "%.4f,%.4f|%s".format(Locale.US, at.lat, at.lon, step.turn)
        val near = maxOf(speed * 7.0, 40.0)
        val far = when {
            speed > 22 -> 1600.0
            speed > 14 -> 800.0
            else -> 400.0
        }
        val instruction = phrase(route, s, destination)
        when {
            s.distanceToStepM <= near -> if (said.add("$key|near")) {
                said.add("$key|far")
                val then = route.steps.getOrNull(s.stepIndex + 1)
                    ?.takeIf { it.turn != Turn.Arrive && route.cumulative[it.shapeIndex.coerceIn(0, route.points.lastIndex)] - route.cumulative[step.shapeIndex.coerceIn(0, route.points.lastIndex)] < 150 }
                say(instruction + (then?.let { ", then " + lower(clean(it.text)) } ?: ""))
            }
            s.distanceToStepM <= far && s.distanceToStepM > near + 150 -> if (said.add("$key|far")) {
                say("In ${spoken(s.distanceToStepM, units)}, ${lower(instruction)}")
            }
        }
    }

    private fun phrase(route: Route, s: NavState, destination: String?): String =
        if (s.step.turn == Turn.Arrive) "You have arrived" + (destination?.let { " at $it" } ?: "") else clean(s.step.text)

    private fun clean(text: String) = text.trim().trimEnd('.')

    private fun lower(text: String) = text.replaceFirstChar { it.lowercase() }

    private fun spoken(m: Double, units: Units): String = when (units) {
        Units.Metric -> if (m < 950) "${((m / 100).roundToInt() * 100).coerceAtLeast(100)} metres"
        else "%.1f kilometres".format(Locale.US, m / 1000).replace(".0 ", " ")
        Units.Imperial -> {
            val mi = m / 1609.344
            when {
                mi < 0.2 -> "${((m * 3.28084 / 100).roundToInt() * 100).coerceAtLeast(100)} feet"
                mi < 0.4 -> "a quarter mile"
                mi < 0.75 -> "half a mile"
                mi < 1.25 -> "1 mile"
                else -> "%.0f miles".format(Locale.US, mi)
            }
        }
    }

    /** Lets a prompt that's being spoken (such as the arrival) finish, then releases the engine. */
    fun shutdown() {
        if (closing) return
        closing = true
        if (ready && tts.isSpeaking) main.postDelayed(::close, 8000) else close()
    }

    private var closed = false

    private fun close() {
        if (closed) return
        closed = true
        main.removeCallbacksAndMessages(null)
        tts.stop()
        tts.shutdown()
        audio.abandonAudioFocusRequest(focus)
    }

    companion object {
        /** Muting lasts for the app's lifetime, across car sessions. */
        var muted = false
    }
}
