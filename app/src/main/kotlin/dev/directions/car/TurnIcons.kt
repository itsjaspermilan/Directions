package dev.directions.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.car.app.model.CarIcon
import androidx.core.graphics.drawable.IconCompat
import dev.directions.data.Turn
import dev.directions.ui.Fmt

/** Maneuver icons for the car's turn card: the phone's rotated "up" arrow, or a dot for arrival. Android Auto hides the card without one. */
object TurnIcons {
    private const val SIZE = 128
    private val cache = HashMap<Turn, CarIcon>()

    fun of(t: Turn): CarIcon = cache.getOrPut(t) { CarIcon.Builder(IconCompat.createWithBitmap(draw(t))).build() }

    private fun draw(t: Turn): Bitmap {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val mid = SIZE / 2f
        if (t == Turn.Arrive) {
            c.drawCircle(mid, mid, SIZE * 0.3f, paint)
            return bmp
        }
        c.rotate(Fmt.rotation(t), mid, mid)
        val s = SIZE / 128f
        val arrow = Path().apply {
            moveTo(64 * s, 12 * s)
            lineTo(108 * s, 60 * s)
            lineTo(78 * s, 60 * s)
            lineTo(78 * s, 116 * s)
            lineTo(50 * s, 116 * s)
            lineTo(50 * s, 60 * s)
            lineTo(20 * s, 60 * s)
            close()
        }
        c.drawPath(arrow, paint)
        return bmp
    }
}
