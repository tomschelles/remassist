package be.tomtech.remassist

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.Path
import be.tomtech.remassist.core.Hazard
import be.tomtech.remassist.core.Sign
import be.tomtech.remassist.core.SignType
import kotlin.math.min

/** Tekent Belgische verkeersborden. De F-borden zijn de officiële afbeeldingen (publiek domein). */
class SignPainter(private val context: Context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val red = Color.rgb(204, 0, 20)
    private val digits = Typeface.create("sans-serif", Typeface.BOLD)
    private val bitmaps = HashMap<SignType, Bitmap>()

    private fun bitmap(t: SignType) = bitmaps.getOrPut(t) { context.assets.open("signs/${t.name}.png").use { BitmapFactory.decodeStream(it) } }

    /** Tekent het bord zo groot mogelijk, gecentreerd in [box]. */
    fun draw(c: Canvas, s: Sign, box: RectF, alpha: Int = 255) {
        p.alpha = alpha
        when (s.type) {
            SignType.NONE -> Unit
            SignType.C43 -> disc(c, box.centerX(), box.centerY(), min(box.width(), box.height()) / 2, s.value, false, alpha)
            SignType.C45, SignType.C46 -> disc(c, box.centerX(), box.centerY(), min(box.width(), box.height()) / 2, s.value, true, alpha)
            SignType.ZONE, SignType.ENDZONE -> zone(c, s, box, alpha)
            else -> {
                val b = bitmap(s.type); val k = min(box.width() / b.width, box.height() / b.height)
                val w = b.width * k / 2; val h = b.height * k / 2
                c.drawBitmap(b, null, RectF(box.centerX() - w, box.centerY() - h, box.centerX() + w, box.centerY() + h), p)
            }
        }
        p.alpha = 255
    }

    /** Pictogram voor een licht of voorrangsbord. */
    fun hazard(c: Canvas, h: Hazard, box: RectF) {
        val x = box.centerX(); val y = box.centerY(); val r = min(box.width(), box.height()) / 2
        when (h) {
            Hazard.RED_LIGHT, Hazard.AMBER_LIGHT -> {
                fill(Color.rgb(30, 30, 32), 255); c.drawRoundRect(x - r * .42f, y - r, x + r * .42f, y + r, r * .2f, r * .2f, p)
                val colors = listOf(if (h == Hazard.RED_LIGHT) Color.rgb(255, 40, 40) else Color.rgb(80, 30, 30), if (h == Hazard.AMBER_LIGHT) Color.rgb(255, 180, 0) else Color.rgb(75, 60, 20), Color.rgb(20, 65, 35))
                colors.forEachIndexed { i, col -> fill(col, 255); c.drawCircle(x, y + (i - 1) * r * .62f, r * .27f, p) }
            }
            Hazard.STOP -> {
                polygon(c, x, y, r, 8, 22.5, Color.WHITE); polygon(c, x, y, r * .92f, 8, 22.5, red)
                fill(Color.WHITE, 255); p.typeface = digits; p.textAlign = Paint.Align.CENTER; p.textSize = r * .62f
                c.drawText("STOP", x, y + p.textSize * .36f, p)
            }
            Hazard.RIGHT -> {
                val cy = y + r * .2f
                polygon(c, x, cy, r * 1.1f, 3, -90.0, red); polygon(c, x, cy, r * .7f, 3, -90.0, Color.WHITE)
                bars(c, x, cy + r * .06f, r * .22f, r * .24f, r * .12f, Color.BLACK)
            }
            Hazard.CROSSING, Hazard.CROSSING_RED -> {
                val cy = y - r * .25f
                bars(c, x, cy, r * .82f, r * .5f, r * .32f, red); bars(c, x, cy, r * .78f, r * .475f, r * .19f, Color.WHITE)
                for (s in listOf(-1, 1)) { fill(if (h == Hazard.CROSSING_RED) Color.rgb(255, 40, 40) else Color.rgb(80, 30, 30), 255); c.drawCircle(x + s * r * .42f, y + r * .7f, r * .24f, p) }
            }
        }
    }

    private fun polygon(c: Canvas, x: Float, y: Float, r: Float, n: Int, start: Double, color: Int) {
        val path = Path()
        for (i in 0 until n) {
            val a = Math.toRadians(start + i * 360.0 / n); val px = x + r * Math.cos(a).toFloat(); val py = y + r * Math.sin(a).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close(); fill(color, 255); c.drawPath(path, p)
    }

    private fun bars(c: Canvas, x: Float, y: Float, dx: Float, dy: Float, width: Float, color: Int) {
        p.style = Paint.Style.STROKE; p.color = color; p.alpha = 255; p.strokeWidth = width
        c.drawLine(x - dx, y - dy, x + dx, y + dy, p); c.drawLine(x - dx, y + dy, x + dx, y - dy, p)
        p.style = Paint.Style.FILL
    }

    private fun fill(color: Int, alpha: Int) { p.style = Paint.Style.FILL; p.color = color; p.alpha = alpha }

    private fun number(c: Canvas, x: Float, y: Float, r: Float, v: Int, color: Int, alpha: Int) {
        fill(color, alpha); p.typeface = digits; p.textAlign = Paint.Align.CENTER
        p.textSize = r * if (v >= 100) 0.86f else 1.1f
        c.drawText(v.toString(), x, y + p.textSize * 0.36f, p)
    }

    private fun disc(c: Canvas, x: Float, y: Float, r: Float, v: Int?, end: Boolean, alpha: Int) {
        fill(if (end) Color.BLACK else red, alpha); c.drawCircle(x, y, r, p)
        fill(Color.WHITE, alpha); c.drawCircle(x, y, r * if (end) 0.96f else 0.76f, p)
        if (v != null) number(c, x, y, r, v, if (end) Color.rgb(170, 170, 170) else Color.BLACK, alpha)
        if (end) { p.style = Paint.Style.STROKE; p.color = Color.BLACK; p.alpha = alpha; p.strokeWidth = r * 0.24f; val k = r * 0.68f; c.drawLine(x - k, y + k, x + k, y - k, p) }
        p.style = Paint.Style.FILL
    }

    private fun zone(c: Canvas, s: Sign, box: RectF, alpha: Int) {
        val end = s.type == SignType.ENDZONE
        val h = min(box.height(), box.width() * 1.4f); val w = h / 1.4f; val x = box.centerX(); val y = box.centerY()
        val r = RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        fill(Color.WHITE, alpha); c.drawRoundRect(r, w * 0.09f, w * 0.09f, p)
        p.style = Paint.Style.STROKE; p.color = Color.BLACK; p.alpha = alpha; p.strokeWidth = w * 0.025f
        r.inset(w * 0.035f, w * 0.035f); c.drawRoundRect(r, w * 0.07f, w * 0.07f, p)
        fill(if (end) Color.rgb(170, 170, 170) else Color.BLACK, alpha); p.typeface = digits; p.textAlign = Paint.Align.CENTER; p.textSize = w * 0.23f
        c.drawText("ZONE", x, r.top + w * 0.27f, p)
        val cy = y + h * 0.1f
        if (end) { if (s.value != null) number(c, x, cy, w * 0.4f, s.value, Color.rgb(170, 170, 170), alpha) } else disc(c, x, cy, w * 0.4f, s.value, false, alpha)
        if (end) { p.style = Paint.Style.STROKE; p.color = Color.BLACK; p.alpha = alpha; p.strokeWidth = w * 0.09f; c.drawLine(r.left + w * 0.04f, r.bottom - w * 0.04f, r.right - w * 0.04f, r.top + w * 0.04f, p); p.style = Paint.Style.FILL }
    }
}
