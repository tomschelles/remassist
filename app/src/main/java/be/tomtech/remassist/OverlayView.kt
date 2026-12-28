package be.tomtech.remassist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import be.tomtech.remassist.core.Lead
import be.tomtech.remassist.core.Level
import kotlin.math.min
import kotlin.math.roundToInt

data class Hud(
    val lead: Lead?, val level: Level, val egoSpeed: Double?, val imageW: Int, val imageH: Int,
    val aimX: Float, val cropY: Int, val crop: Int, val fps: Double,
)

/** Kader rond de voorligger, grote cijfers en de waarschuwing. */
class OverlayView(context: Context) : View(context) {
    private var hud: Hud? = null
    private var problem: String? = null
    private val d = resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    fun show(h: Hud) { hud = h; invalidate() }
    fun problem(p: String?) { if (p != problem) { problem = p; invalidate() } }

    /** Rechthoek waarin het 9:16-beeld getoond wordt (PreviewView met FIT_CENTER). */
    fun imageRect(iw: Int = 9, ih: Int = 16): RectF {
        val s = min(width.toFloat() / iw, height.toFloat() / ih)
        val w = iw * s; val h = ih * s
        return RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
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
            val top = r.top + h.cropY * s; val bottom = top + h.crop * s
            c.drawLine(ax, (top + bottom) / 2 - 14 * d, ax, (top + bottom) / 2 + 14 * d, stroke)
            // Het gebied dat de app bekijkt
            stroke.color = Color.argb(60, 255, 255, 255)
            c.drawLine(r.left, top, r.right, top, stroke); c.drawLine(r.left, bottom, r.right, bottom, stroke)
            h.lead?.let {
                stroke.color = color; stroke.strokeWidth = 4 * d
                c.drawRoundRect(r.left + it.box.x1 * s, r.top + it.box.y1 * s, r.left + it.box.x2 * s, r.top + it.box.y2 * s, 6 * d, 6 * d, stroke)
            }
        }

        // Paneel onderaan met cijfers, twee op twee
        val ph = 208 * d; val pt = height - ph
        fill.color = Color.argb(205, 12, 14, 17); c.drawRect(0f, pt, width.toFloat(), height.toFloat(), fill)
        val lead = if (problem == null) h?.lead else null
        fun block(i: Int, label: String, value: String, col: Int) {
            val x = 24 * d + (i % 2) * width / 2f; val y = pt + 28 * d + (i / 2) * 88 * d
            text.textAlign = Paint.Align.LEFT
            text.color = Color.rgb(170, 176, 184); text.textSize = 15 * d
            c.drawText(label, x, y, text)
            text.color = col; text.textSize = 48 * d
            c.drawText(value, x, y + 48 * d, text)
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
            val lines = msg.split(" – ")
            text.textAlign = Paint.Align.CENTER
            text.textSize = (if (level == Level.CRITICAL) 130 else if (problem != null) 28 else 56) * d
            // Nooit breder dan het scherm.
            val widest = lines.maxOf { text.measureText(it) }; val room = width - 56 * d
            if (widest > room) text.textSize *= room / widest
            val size = text.textSize; val tw = min(widest, room)
            val y0 = if (level == Level.CRITICAL) pt / 2 + size * 0.35f else 170 * d
            fill.color = Color.argb(200, 12, 14, 17)
            c.drawRect(width / 2f - tw / 2 - 16 * d, y0 - size, width / 2f + tw / 2 + 16 * d, y0 + (lines.size - 1) * size * 1.25f + size * 0.35f, fill)
            text.color = if (problem != null) Color.rgb(255, 179, 0) else if (level == Level.CRITICAL) Color.WHITE else color
            lines.forEachIndexed { i, l -> c.drawText(l, width / 2f, y0 + i * size * 1.25f, text) }
        }
        if (h != null) {
            text.textAlign = Paint.Align.RIGHT; text.textSize = 12 * d; text.color = Color.argb(170, 255, 255, 255)
            c.drawText("%.0f beelden/s".format(h.fps), width - 16 * d, pt - 10 * d, text)
        }
    }
}
