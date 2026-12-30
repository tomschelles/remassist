package be.tomtech.remassist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import be.tomtech.remassist.core.Hazard
import be.tomtech.remassist.core.Lead
import be.tomtech.remassist.core.Level
import be.tomtech.remassist.core.Limit
import be.tomtech.remassist.core.Notice
import be.tomtech.remassist.core.RoadFit
import be.tomtech.remassist.core.RoadModel
import be.tomtech.remassist.core.RoadRow
import be.tomtech.remassist.core.Sign
import be.tomtech.remassist.core.SignType
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class Hud(
    val lead: Lead?, val level: Level, val egoSpeed: Double?, val imageW: Int, val imageH: Int,
    val aimX: Float, val aimY: Float, val fps: Double, val plate: String? = null,
    val limit: Limit? = null, val passed: Sign? = null,
    val road: List<RoadRow> = emptyList(), val fit: RoadFit? = null, val focal: Double = 0.0,
    val notices: List<Notice> = emptyList(), val urge: Hazard? = null, val engine: String = "",
)

/** Kader rond de voorligger, grote cijfers en de waarschuwing. */
class OverlayView(context: Context) : View(context) {
    private var hud: Hud? = null
    private var problem: String? = null
    private val d = resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint()
    private val signs = SignPainter(context)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    fun show(h: Hud) { hud = h; invalidate() }
    fun problem(p: String?) { if (p != problem) { problem = p; invalidate() } }

    /** Rechthoek waarin het staande beeld getoond wordt (PreviewView met FIT_START). */
    fun imageRect(iw: Int = 9, ih: Int = 16): RectF {
        val s = min(width.toFloat() / iw, height.toFloat() / ih)
        return RectF(0f, 0f, iw * s, ih * s)
    }

    private val shape = Path()

    /** Groen vlak = wat de app als rijweg ziet; witte lijnen = de baan die ze voor jou verwacht. */
    private fun drawRoad(c: Canvas, h: Hud, r: RectF, s: Float) {
        if (h.road.size > 2) {
            shape.rewind()
            h.road.forEachIndexed { i, q -> val x = r.left + q.x2 * s; val y = r.top + q.y * s; if (i == 0) shape.moveTo(x, y) else shape.lineTo(x, y) }
            for (q in h.road.asReversed()) shape.lineTo(r.left + q.x1 * s, r.top + q.y * s)
            shape.close()
            fill.isAntiAlias = true; fill.color = Color.argb(70, 60, 220, 130); c.drawPath(shape, fill)
        }
        val f = h.fit ?: return; val from = h.road.firstOrNull()?.y ?: return
        stroke.color = Color.argb(200, 255, 255, 255); stroke.strokeWidth = 2 * d
        for (side in listOf(-0.95, 0.95)) {
            shape.rewind(); var first = true
            var y = from
            while (y > h.aimY + 6) {
                val z = RoadModel.HEIGHT * h.focal / (y - h.aimY)
                if (z > 60) break
                val x = r.left + (h.aimX + ((f.path(z) + side) / z * h.focal).toFloat()) * s
                if (first) shape.moveTo(x, r.top + y * s) else shape.lineTo(x, r.top + y * s)
                first = false; y -= 6f
            }
            c.drawPath(shape, stroke)
        }
    }

    /** Lichten en borden links bovenaan, met de afstand eronder. */
    private fun drawNotices(c: Canvas, list: List<Notice>) {
        var y = 14 * d
        for (n in list.take(3)) {
            val box = RectF(14 * d, y, 102 * d, y + 88 * d)
            fill.color = Color.argb(170, 12, 14, 17); c.drawRoundRect(8 * d, y - 6 * d, 108 * d, y + 118 * d, 10 * d, 10 * d, fill)
            signs.hazard(c, n.hazard, box)
            text.textAlign = Paint.Align.CENTER; text.textSize = 18 * d; text.color = Color.WHITE
            c.drawText(n.distance?.let { "${(it / 5).roundToInt() * 5} m" } ?: "hier", 58 * d, y + 109 * d, text)
            y += 132 * d
        }
    }

    private fun tooFast(h: Hud?): Boolean {
        val v = h?.egoSpeed ?: return false; val l = h.limit ?: return false
        return l.sure && v * 3.6 > l.kmh + 3
    }

    /** Het bord blijft staan zolang het geldt. Een einde-bord verschijnt enkele seconden mee. */
    private fun drawLimit(c: Canvas, h: Hud, r: RectF) {
        val l = h.limit; val passed = h.passed
        if (l == null) { passed?.let { signs.draw(c, it, r) }; return }
        val alpha = if (l.sure) 255 else 120
        val zoneRules = l.context?.type == SignType.ZONE && l.context.value == l.kmh
        val small = passed ?: if (zoneRules) null else l.context
        val main = if (zoneRules) l.context!! else Sign(SignType.C43, l.kmh)
        val split = if (small == null) r.bottom else r.top + r.height() * 0.62f
        signs.draw(c, main, RectF(r.left, r.top, r.right, split), alpha)
        if (small != null) signs.draw(c, small, RectF(r.left, split + 6 * d, r.right, r.bottom))
        if (!l.sure) {
            text.textAlign = Paint.Align.RIGHT; text.textSize = 34 * d; text.color = Color.rgb(255, 179, 0)
            c.drawText("?", r.right, r.top + 30 * d, text)
        }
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
            drawRoad(c, h, r, s)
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

        if (h != null && problem == null) drawNotices(c, h.notices)

        // Paneel onderaan met cijfers, twee op twee, en rechts het geldende bord
        val ph = 176 * d; val signLeft = width - 132 * d; val top = height - ph
        fill.color = Color.argb(190, 12, 14, 17); c.drawRect(0f, top, width.toFloat(), height.toFloat(), fill)
        val lead = if (problem == null) h?.lead else null
        fun block(i: Int, label: String, value: String, col: Int) {
            text.textAlign = Paint.Align.LEFT
            val x = 16 * d + (i % 2) * (signLeft - 8 * d) / 2; val y = top + 24 * d + (i / 2) * 78 * d
            text.color = Color.rgb(170, 176, 184); text.textSize = 13 * d
            c.drawText(label, x, y, text)
            text.color = col; text.textSize = 38 * d
            c.drawText(value, x, y + 38 * d, text)
        }
        block(0, "Afstand (m)", lead?.distance?.roundToInt()?.toString() ?: "–", color)
        block(1, "Voorligger (km/u)", lead?.speed?.let { (it * 3.6).roundToInt().toString() } ?: "–", Color.WHITE)
        val braking = lead != null && lead.accel + 0.5 * lead.sigmaAccel < -1.0
        block(2, "Vertraging (m/s²)", if (braking) "%.1f".format(-lead!!.accel) else "–", if (braking) Color.rgb(255, 120, 90) else Color.WHITE)
        block(3, "Jij (km/u)", h?.egoSpeed?.let { (it * 3.6).roundToInt().toString() } ?: "gps…",
            if (tooFast(h)) Color.rgb(255, 120, 90) else Color.WHITE)
        if (h != null && problem == null) drawLimit(c, h, RectF(signLeft, top + 8 * d, width - 12 * d, height - 10 * d))

        val msg = problem ?: when (level) {
            Level.CRITICAL -> "REM!"
            Level.CAUTION -> "LET OP"
            else -> when (h?.urge) {
                Hazard.RED_LIGHT -> "ROOD LICHT"
                Hazard.CROSSING_RED -> "OVERWEG DICHT"
                else -> if (level == Level.FOLLOW) "HOU AFSTAND" else null
            }
        }
        if (msg != null) {
            text.textAlign = Paint.Align.LEFT
            text.textSize = (if (level == Level.CRITICAL) 110 else if (problem != null) 26 else 56) * d
            text.color = if (problem != null) Color.rgb(255, 179, 0) else if (level == Level.CRITICAL) Color.WHITE else if (h?.urge != null && level < Level.CAUTION) Color.rgb(255, 90, 80) else color
            // Lange meldingen lopen door op een volgende regel.
            val box = StaticLayout.Builder.obtain(msg, 0, msg.length, text, (width - 32 * d).toInt())
                .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            val y = if (level == Level.CRITICAL) (top - box.height) / 2 else if (problem == null && h?.notices?.isNotEmpty() == true) height * 0.36f else height * 0.12f
            fill.color = Color.argb(200, 12, 14, 17)
            c.drawRect(0f, y - 8 * d, width.toFloat(), y + box.height + 8 * d, fill)
            c.save(); c.translate(16 * d, y); box.draw(c); c.restore()
        }
        if (h != null) {
            text.textAlign = Paint.Align.RIGHT; text.textSize = 12 * d; 
            val slow = h.fps < 7
            text.color = if (slow) Color.rgb(255, 179, 0) else Color.argb(170, 255, 255, 255)
            if (slow) text.textSize = 16 * d
            c.drawText((if (slow) "Te traag: %.0f beelden/s" else "%.0f beelden/s").format(h.fps) + if (h.engine.isEmpty()) "" else " · ${h.engine}", width - 24 * d, top - 10 * d, text)
        }
    }
}
