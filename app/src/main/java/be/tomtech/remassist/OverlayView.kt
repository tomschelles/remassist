package be.tomtech.remassist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import be.tomtech.remassist.core.Lead
import be.tomtech.remassist.core.Level
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class Hud(
    val lead: Lead?, val level: Level, val egoSpeed: Double?, val imageW: Int, val imageH: Int,
    val aimX: Float, val aimY: Float, val fps: Double, val plate: String? = null,
)

/** Kader rond de voorligger, grote cijfers en de waarschuwing. */
class OverlayView(context: Context) : View(context) {
    private var hud: Hud? = null
    private var problem: String? = null
    private val d = resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint()
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    fun show(h: Hud) { hud = h; invalidate() }
    fun problem(p: String?) { if (p != problem) { problem = p; invalidate() } }

    /** Rechthoek waarin het staande beeld getoond wordt (PreviewView met FIT_START). */
    fun imageRect(iw: Int = 9, ih: Int = 16): RectF {
        val s = min(width.toFloat() / iw, height.toFloat() / ih)
        return RectF(0f, 0f, iw * s, ih * s)
    }

    override fun onDraw(c: Canvas) {
        val h = hud
        val level = if (problem != null) Level.NONE else h?.level ?: Level.NONE
        val color = when (level) {
            Level.CRITICAL -> Color.rgb(255, 45, 45)
            Level.CAUTION -> Color.rgb(255, 179, 0)
            Level.FOLLOW -> Color.rgb(255, 225, 120)
            Level.NONE -> Color.rgb(90, 220, 140)
        }
        if (level == Level.CRITICAL) { fill.color = Color.argb(150, 220, 0, 0); c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill) }

        if (h != null && problem == null) {
            val r = imageRect(h.imageW, h.imageH); val s = r.width() / h.imageW
            stroke.color = Color.argb(110, 255, 255, 255); stroke.strokeWidth = 1 * d
            val ax = r.left + h.aimX * s
            val ay = r.top + h.aimY * s
            c.drawLine(ax, ay - 14 * d, ax, ay + 14 * d, stroke)
            c.drawLine(ax - 14 * d, ay, ax + 14 * d, ay, stroke)
            h.lead?.let {
                stroke.color = color; stroke.strokeWidth = 4 * d
                c.drawRoundRect(r.left + it.box.x1 * s, r.top + it.box.y1 * s, r.left + it.box.x2 * s, r.top + it.box.y2 * s, 6 * d, 6 * d, stroke)
                h.plate?.let { p ->
                    text.textAlign = Paint.Align.CENTER; text.textSize = 26 * d
                    val half = text.measureText(p) / 2 + 10 * d
                    val px = (r.left + it.box.cx * s).coerceIn(half, max(half, width - half))
                    val py = max(40 * d, r.top + it.box.y1 * s - 14 * d)
                    fill.color = Color.WHITE; c.drawRect(px - half, py - 27 * d, px + half, py + 8 * d, fill)
                    text.color = Color.rgb(150, 20, 30); c.drawText(p, px, py, text)
                }
            }
        }

        // Paneel onderaan met cijfers, twee op twee
        val ph = 160 * d; val top = height - ph
        fill.color = Color.argb(190, 12, 14, 17); c.drawRect(0f, top, width.toFloat(), height.toFloat(), fill)
        val lead = if (problem == null) h?.lead else null
        fun block(i: Int, label: String, value: String, col: Int) {
            text.textAlign = Paint.Align.LEFT
            val x = 24 * d + (i % 2) * width / 2f; val y = top + 22 * d + (i / 2) * 72 * d
            text.color = Color.rgb(170, 176, 184); text.textSize = 14 * d
            c.drawText(label, x, y, text)
            text.color = col; text.textSize = 38 * d
            c.drawText(value, x, y + 38 * d, text)
        }
        block(0, "Afstand (m)", lead?.distance?.roundToInt()?.toString() ?: "–", color)
        block(1, "Voorligger (km/u)", lead?.speed?.let { (it * 3.6).roundToInt().toString() } ?: "–", Color.WHITE)
        val braking = lead != null && lead.accel + 0.5 * lead.sigmaAccel < -1.0
        block(2, "Vertraging (m/s²)", if (braking) "%.1f".format(-lead!!.accel) else "–", if (braking) Color.rgb(255, 120, 90) else Color.WHITE)
        block(3, "Jij (km/u)", h?.egoSpeed?.let { (it * 3.6).roundToInt().toString() } ?: "gps…", Color.WHITE)

        val msg = problem ?: when (level) {
            Level.CRITICAL -> "REM!"
            Level.CAUTION -> "LET OP"
            Level.FOLLOW -> "HOU AFSTAND"
            Level.NONE -> null
        }
        if (msg != null) {
            text.textAlign = Paint.Align.LEFT
            text.textSize = (if (level == Level.CRITICAL) 110 else if (problem != null) 26 else 56) * d
            text.color = if (problem != null) Color.rgb(255, 179, 0) else if (level == Level.CRITICAL) Color.WHITE else color
            // Lange meldingen lopen door op een volgende regel.
            val box = StaticLayout.Builder.obtain(msg, 0, msg.length, text, (width - 32 * d).toInt())
                .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            val y = if (level == Level.CRITICAL) (top - box.height) / 2 else height * 0.12f
            fill.color = Color.argb(200, 12, 14, 17)
            c.drawRect(0f, y - 8 * d, width.toFloat(), y + box.height + 8 * d, fill)
            c.save(); c.translate(16 * d, y); box.draw(c); c.restore()
        }
        if (h != null) {
            text.textAlign = Paint.Align.RIGHT; text.textSize = 12 * d; text.color = Color.argb(170, 255, 255, 255)
            c.drawText("%.0f beelden/s".format(h.fps), width - 24 * d, top - 10 * d, text)
        }
    }
}
