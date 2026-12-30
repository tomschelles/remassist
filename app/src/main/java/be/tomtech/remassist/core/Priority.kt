package be.tomtech.remassist.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Dingen waarvoor je moet stoppen of voorrang geven. [size] = echte hoogte (m), voor de afstand. */
enum class Hazard(val size: Double) {
    RED_LIGHT(0.95), AMBER_LIGHT(0.95), STOP(0.85), RIGHT(0.80), CROSSING(0.80), CROSSING_RED(0.80),
}

/** [distance] in meter, null als het voorbij of onbekend is. */
data class Notice(val hazard: Hazard, val distance: Double?)

enum class Lamp { RED, AMBER, GREEN }

private inline fun eachPixel(rgba: ByteArray, stride: Int, w: Int, h: Int, x1: Float, y1: Float, x2: Float, y2: Float, f: (Int, Int, Int, Int, Int) -> Unit) {
    val a = max(0, x1.toInt()); val b = min(w - 1, x2.toInt()); val c = max(0, y1.toInt()); val d = min(h - 1, y2.toInt())
    val step = max(1, (y2 - y1).toInt() / 48)
    var y = c
    while (y <= d) {
        var x = a
        while (x <= b) {
            val o = y * stride + x * 4
            f(x, y, rgba[o].toInt() and 255, rgba[o + 1].toInt() and 255, rgba[o + 2].toInt() and 255)
            x += step
        }
        y += step
    }
}

/** Kleur van een lichtpunt; null als het niet fel of niet gekleurd genoeg is. */
private fun lampColor(r: Int, g: Int, b: Int): Lamp? {
    val hi = max(r, max(g, b)); val lo = min(r, min(g, b))
    if (hi < 130 || hi - lo < 0.4 * hi) return null
    val d = (hi - lo).toFloat()
    val hue = when (hi) { r -> 60 * (g - b) / d; g -> 120 + 60 * (b - r) / d; else -> 240 + 60 * (r - g) / d }
    return when { hue > -25 && hue < 20 -> Lamp.RED; hue in 25f..58f -> Lamp.AMBER; hue in 95f..200f -> Lamp.GREEN; else -> null }
}

/** Welke lamp brandt er in het kader van een verkeerslicht? Kleur en plaats (rood boven, groen onder) moeten kloppen. */
fun readLight(rgba: ByteArray, stride: Int, w: Int, h: Int, box: Detection): Lamp? {
    if (box.w < 5 || box.h < 12 || box.h < 1.3f * box.w) return null
    val sum = FloatArray(3); var n = 0; var yellow = 0
    eachPixel(rgba, stride, w, h, box.x1 + box.w * .1f, box.y1, box.x2 - box.w * .1f, box.y2) { _, y, r, g, b ->
        n++
        val c = lampColor(r, g, b)
        if (c == Lamp.AMBER) yellow++
        if (c != null) {
            val v = (y - box.y1) / box.h
            val here = when (c) { Lamp.RED -> v < 0.45f; Lamp.AMBER -> v in 0.25f..0.75f; Lamp.GREEN -> v > 0.5f }
            if (here) sum[c.ordinal] += max(r, max(g, b)) / 255f
        }
    }
    // Zoveel geel is de kast of de achtergrond, geen lamp.
    if (yellow > 0.25f * n) sum[Lamp.AMBER.ordinal] = 0f
    val best = sum.indices.maxByOrNull { sum[it] }!!
    val second = sum.indices.filter { it != best }.maxOf { sum[it] }
    return if (n > 0 && sum[best] > 0.02f * n && sum[best] > 1.8f * second) Lamp.entries[best] else null
}

/** Plaats (0..1) van een fel rood licht onder het kruis van een overweg, of null. */
fun crossingLamp(rgba: ByteArray, stride: Int, w: Int, h: Int, cross: Detection): Float? {
    val x1 = cross.x1 - 0.6f * cross.w; val x2 = cross.x2 + 0.6f * cross.w
    var n = 0; var sx = 0f; var total = 0
    eachPixel(rgba, stride, w, h, x1, cross.y2 + 0.05f * cross.h, x2, cross.y2 + 2.2f * cross.h) { x, _, r, g, b ->
        total++
        if (r > 215 && lampColor(r, g, b) == Lamp.RED) { n++; sx += x }
    }
    return if (n >= 4 && n > 0.003f * total) (sx / n - x1) / (x2 - x1) else null
}

/**
 * Beslist wat er getoond wordt. Alles moet meermaals gezien zijn voor het verschijnt.
 * Een bord blijft staan tot we er voorbij zijn, gemeten met de eigen snelheid.
 */
class HazardTracker {
    private class See(val t: Long, val box: Detection)
    private val seen = HashMap<Hazard, ArrayDeque<See>>()
    /** Nog af te leggen afstand tot het bord; negatief = voorbij. */
    private val ahead = HashMap<Hazard, Double>()
    /** Seconden dat we stilstaan zonder het bord nog te zien. */
    private val idle = HashMap<Hazard, Double>()
    private var speedSigns: List<Detection> = emptyList()
    private var speedSignsAt = 0L
    private val lamps = ArrayDeque<Pair<Long, Float>>()
    private var light: Notice? = null
    private var lightAt = 0L
    private var lastRed = 0L

    fun drive(dt: Double, speed: Double) {
        if (dt <= 0 || dt > 2) return
        for (k in ahead.keys.toList()) {
            val d = ahead.getValue(k) - speed * dt
            // Voorrang van rechts geldt aan het kruispunt ná het bord.
            // Sta je stil en zie je een bord verderop niet meer, dan klopt de melding niet (of ontbreekt de gps).
            val still = if (speed < 1.5) (idle[k] ?: 0.0) + dt else 0.0
            idle[k] = still
            val lost = still > if (d > 12) 5.0 else 60.0
            if (lost || d < if (k == Hazard.RIGHT) -40.0 else -6.0) ahead.remove(k) else ahead[k] = d
        }
        light?.let { l -> light = l.copy(distance = l.distance?.minus(speed * dt)) }
    }

    /** Borden die als snelheidsbord gelezen zijn: de rode ring daarvan lijkt soms op een stopbord. */
    fun speedSigns(t: Long, boxes: List<Detection>) {
        if (boxes.isEmpty()) return
        speedSigns = boxes; speedSignsAt = t
        val q = seen[Hazard.STOP] ?: return
        if (q.removeAll { t - it.t < SAME && isSpeedSign(it.box) } && q.size < 3) ahead.remove(Hazard.STOP)
    }

    private fun isSpeedSign(b: Detection) = speedSigns.any {
        abs(b.cx - it.cx) < 0.6f * it.w + 0.5f * b.w && abs(b.y1 + b.y2 - it.y1 - it.y2) / 2 < 0.6f * it.h + 0.5f * b.h && max(b.w, b.h) < 1.6f * max(it.w, it.h)
    }

    /** Naast de weg staat een bord voor ons rechts; links staan de borden voor anderen. */
    fun sign(t: Long, h: Hazard, box: Detection, cam: Camera, fit: RoadFit?) {
        val z = h.size * cam.focalPx / max(box.w, box.h)
        val x = (box.cx - cam.aimX) / cam.focalPx * z - (fit?.path(z) ?: 0.0)
        val range = if (h == Hazard.CROSSING) -7.0..9.0 else 0.3..9.0
        if (z > 80 || x !in range) return
        if (h == Hazard.STOP && abs(t - speedSignsAt) < SAME && isSpeedSign(box)) return
        val q = seen.getOrPut(h) { ArrayDeque() }
        q.addLast(See(t, box))
        while (t - q.first().t > 1_800_000_000L) q.removeFirst()
        if (q.size >= 3) { ahead[h] = z; idle[h] = 0.0 }
    }

    fun crossingLamp(t: Long, at: Float?) {
        while (lamps.isNotEmpty() && t - lamps.first().first > 2_500_000_000L) lamps.removeFirst()
        if (at == null) return
        lamps.addLast(t to at)
        // De twee rode lichten knipperen om beurt: ze moeten op twee plaatsen gezien zijn.
        if (lamps.size >= 4 && lamps.maxOf { it.second } - lamps.minOf { it.second } > 0.2f) lastRed = t
    }

    /** Verkeerslichten in dit beeld. Enkel lichten bij onze eigen baan tellen, het dichtste beslist. */
    fun lights(t: Long, all: List<Pair<Detection, Lamp?>>, cam: Camera, fit: RoadFit?) {
        val ours = all.filter { it.second != null }.map { (b, c) ->
            val z = Hazard.RED_LIGHT.size * cam.focalPx / b.h
            Triple(z, (b.cx - cam.aimX) / cam.focalPx * z - (fit?.path(z) ?: 0.0), c!!)
        }.filter { it.first < 110 && it.second in -4.5..6.0 }
        val near = ours.minByOrNull { it.first }
        if (near != null) {
            // Lichten van dezelfde rij: tegenstrijdige kleuren (bv. aparte strook) dan het dichtste bij onze baan.
            val z = near.first; val pick = ours.filter { it.first < 1.35 * z }.minByOrNull { abs(it.second - 1.5) }!!
            votes.addLast(t to pick.third)
            while (t - votes.first().first > 900_000_000L) votes.removeFirst()
            val top = votes.groupingBy { it.second }.eachCount().maxByOrNull { it.value }!!
            if (top.value >= 3 && top.value > 0.6 * votes.size) {
                lightAt = t
                light = when (top.key) { Lamp.RED -> Notice(Hazard.RED_LIGHT, z); Lamp.AMBER -> Notice(Hazard.AMBER_LIGHT, z); Lamp.GREEN -> null }
            }
        }
        if (t - lightAt > 1_500_000_000L) light = null
    }
    private val votes = ArrayDeque<Pair<Long, Lamp>>()

    private companion object { const val SAME = 500_000_000L }

    fun current(t: Long): List<Notice> {
        val out = ArrayList<Notice>()
        val cross = ahead[Hazard.CROSSING]
        if (cross != null) out += Notice(if (lastRed != 0L && t - lastRed < 2_000_000_000L) Hazard.CROSSING_RED else Hazard.CROSSING, cross.takeIf { it > 0 })
        light?.let { out += it.copy(distance = it.distance?.takeIf { d -> d > 0 }) }
        for (h in listOf(Hazard.STOP, Hazard.RIGHT)) ahead[h]?.let { d -> out += Notice(h, d.takeIf { it > 0 }) }
        return out
    }
}

/** Uitvoer van het voorrangsmodel: drie klassen (stop, voorrang van rechts, overweg) en vier zijden per vakje van 8 pixels. */
fun decodePriority(out: FloatArray, gw: Int, gh: Int, offX: Float, offY: Float, minScore: Float = 0.7f): List<Pair<Hazard, Detection>> {
    val n = gw * gh; val found = ArrayList<Pair<Hazard, Detection>>()
    val kinds = listOf(Hazard.STOP, Hazard.RIGHT, Hazard.CROSSING)
    for (c in kinds.indices) for (i in 0 until n) {
        val s = out[c * n + i]
        if (s < minScore) continue
        val x = (i % gw + 0.5f) * 8 + offX; val y = (i / gw + 0.5f) * 8 + offY
        fun side(k: Int) = out[(kinds.size + k) * n + i]
        val d = Detection(x - side(0), y - side(1), x + side(2), y + side(3), s, "bord", 0.0)
        if (d.w >= 10 && d.h >= 10) found += kinds[c] to d
    }
    found.sortByDescending { it.second.score }
    val keep = ArrayList<Pair<Hazard, Detection>>()
    for (f in found) if (keep.size < 6 && keep.none { it.second.iou(f.second) > 0.35f }) keep += f
    return keep
}
