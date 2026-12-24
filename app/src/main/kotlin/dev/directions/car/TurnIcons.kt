package dev.directions.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.car.app.model.CarIcon
import androidx.core.graphics.drawable.IconCompat
import dev.directions.data.Lane
import dev.directions.data.Turn
import kotlin.math.cos
import kotlin.math.sin

/**
 * Maneuver and lane glyphs for the car's turn card, drawn as road-sign style strokes: the path to take in white, the
 * road being left in grey. Android Auto hides the card when a step has no icon. The phone uses them too.
 */
object TurnIcons {
    private const val SIZE = 128
    private const val DIM = 0x73FFFFFF
    private val cache = HashMap<Pair<Turn, Int?>, CarIcon>()
    private val bitmaps = HashMap<Pair<Turn, Int?>, Bitmap>()

    fun of(t: Turn, roundaboutExit: Int? = null): CarIcon = cache.getOrPut(t to roundaboutExit) {
        CarIcon.Builder(IconCompat.createWithBitmap(bitmap(t, roundaboutExit))).build()
    }

    /** The same glyph as a white bitmap, for the phone's turn card and step lists (tinted there). */
    fun bitmap(t: Turn, roundaboutExit: Int? = null): Bitmap = synchronized(bitmaps) {
        bitmaps.getOrPut(t to roundaboutExit) { draw(t, roundaboutExit) }
    }

    /** One lane per cell, each with its allowed directions; the lanes the route follows are white, the rest grey. */
    fun lanes(lanes: List<Lane>): CarIcon {
        val cell = 96
        val bmp = Bitmap.createBitmap(cell * lanes.size, cell, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        lanes.forEachIndexed { i, lane ->
            c.save()
            c.translate(i * cell.toFloat(), 0f)
            c.scale(cell / SIZE.toFloat(), cell / SIZE.toFloat())
            val followed = lane.follow
            // Draw the grey directions first so the followed one sits on top.
            lane.directions.sortedBy { it == followed }.forEach { d ->
                val p = stroke(if (followed != null && d == followed) Color.WHITE else DIM)
                val a = laneAngle(d)
                if (d.endsWith("U_TURN")) uTurn(c, p, left = d.startsWith("LEFT")) else arrow(c, p, a, stemX = 64f)
            }
            c.restore()
        }
        return CarIcon.Builder(IconCompat.createWithBitmap(bmp)).build()
    }

    fun laneAngle(d: String): Float = when (d) {
        "SLIGHT_LEFT" -> -45f
        "LEFT" -> -90f
        "SHARP_LEFT" -> -135f
        "SLIGHT_RIGHT" -> 45f
        "RIGHT" -> 90f
        "SHARP_RIGHT" -> 135f
        else -> 0f
    }

    private fun stroke(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = 14f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun draw(t: Turn, roundaboutExit: Int?): Bitmap {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val on = stroke(Color.WHITE)
        val off = stroke(DIM)
        when (t) {
            Turn.Arrive -> pin(c)
            Turn.UTurn -> uTurn(c, on, left = true)
            Turn.Roundabout -> roundabout(c, on, roundaboutExit)
            Turn.KeepLeft, Turn.KeepRight -> {
                val s = if (t == Turn.KeepLeft) -1 else 1
                c.drawLine(64f, 118f, 64f, 74f, on)
                c.drawPath(Path().apply { moveTo(64f, 74f); lineTo(64f - s * 26f, 30f) }, off)
                arrowFrom(c, on, 64f, 74f, s * 30f, 50f)
            }
            Turn.ExitLeft, Turn.ExitRight, Turn.RampLeft, Turn.RampRight -> {
                val s = if (t == Turn.ExitLeft || t == Turn.RampLeft) -1 else 1
                c.drawLine(64f - s * 14f, 118f, 64f - s * 14f, 14f, off)
                c.drawLine(64f - s * 14f, 118f, 64f - s * 14f, 84f, on)
                arrowFrom(c, on, 64f - s * 14f, 84f, s * 45f, 60f)
            }
            Turn.Merge, Turn.MergeLeft, Turn.MergeRight -> {
                // The road being joined in grey, our ramp sweeping into it from the side we enter on.
                val s = if (t == Turn.MergeRight) -1 else 1
                c.drawLine(52f, 118f, 52f, 64f, off)
                val p = Path().apply { moveTo(52f + s * 40f, 118f); cubicTo(52f + s * 40f, 92f, 52f, 86f, 52f, 64f) }
                c.drawPath(p, on)
                arrowFrom(c, on, 52f, 64f, 0f, 40f)
            }
            else -> arrow(c, on, when (t) {
                Turn.SlightLeft -> -45f
                Turn.Left -> -90f
                Turn.SharpLeft -> -135f
                Turn.SlightRight -> 45f
                Turn.Right -> 90f
                Turn.SharpRight -> 135f
                else -> 0f
            }, stemX = 64f)
        }
        return bmp
    }

    /** A stem up from the bottom that bends by [angle] degrees (0 = straight on) into an arrow. */
    private fun arrow(c: Canvas, p: Paint, angle: Float, stemX: Float) {
        // Shift the stem away from the turn so the whole glyph stays centred.
        val x = stemX - (sin(Math.toRadians(angle.toDouble())) * 22).toFloat()
        val bend = if (angle == 0f) 40f else 66f
        c.drawLine(x, 118f, x, bend, p)
        arrowFrom(c, p, x, bend, angle, if (angle == 0f) 26f else 40f)
    }

    /** A segment from (x, y) heading [angle] degrees from north, finished with a filled arrowhead. */
    private fun arrowFrom(c: Canvas, p: Paint, x: Float, y: Float, angle: Float, length: Float) {
        val r = Math.toRadians(angle.toDouble())
        val dx = sin(r).toFloat()
        val dy = -cos(r).toFloat()
        val ex = x + dx * length
        val ey = y + dy * length
        c.drawLine(x, y, ex, ey, p)
        head(c, p.color, ex, ey, dx, dy)
    }

    private fun head(c: Canvas, color: Int, x: Float, y: Float, dx: Float, dy: Float) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
        val len = 28f
        val half = 22f
        // Tip ahead of the line end, base centred on it.
        val tx = x + dx * len * 0.75f
        val ty = y + dy * len * 0.75f
        val bx = x - dx * len * 0.25f
        val by = y - dy * len * 0.25f
        c.drawPath(Path().apply {
            moveTo(tx, ty)
            lineTo(bx - dy * half, by + dx * half)
            lineTo(bx + dy * half, by - dx * half)
            close()
        }, fill)
    }

    private fun uTurn(c: Canvas, p: Paint, left: Boolean) {
        val s = if (left) 1 else -1
        val right = 64f + s * 20f
        val back = 64f - s * 20f
        c.drawLine(right, 118f, right, 54f, p)
        c.drawArc(RectF(44f, 34f, 84f, 74f), 0f, -180f * s, false, p)
        c.drawLine(back, 54f, back, 80f, p)
        head(c, p.color, back, 80f, 0f, 1f)
    }

    private fun roundabout(c: Canvas, p: Paint, exit: Int?) {
        c.drawCircle(64f, 56f, 26f, p)
        c.drawLine(64f, 118f, 64f, 82f, p)
        if (exit != null) {
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 34f
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
            }
            c.drawText(exit.toString(), 64f, 56f - (text.ascent() + text.descent()) / 2, text)
        } else arrowFrom(c, p, 64f, 30f, 0f, 2f)
    }

    private fun pin(c: Canvas) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        c.drawPath(Path().apply {
            moveTo(64f, 120f)
            cubicTo(40f, 86f, 28f, 70f, 28f, 50f)
            arcTo(RectF(28f, 14f, 100f, 86f), 180f, 180f)
            cubicTo(100f, 70f, 88f, 86f, 64f, 120f)
            close()
        }, fill)
        c.drawCircle(64f, 50f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.TRANSPARENT; xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR) })
    }
}
