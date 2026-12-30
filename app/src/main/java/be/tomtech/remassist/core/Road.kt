package be.tomtech.remassist.core

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.tan

/** Beeldrij van de horizon. [upZ] = deel van de zwaartekracht langs de schermas (naar de bestuurder toe). */
fun horizonRow(h: Int, focalPx: Double, upZ: Double) = h / 2.0 - focalPx * tan(asin(upZ.coerceIn(-0.6, 0.6)))

/**
 * Vorm van de weg, in meter op het wegdek. De baan die wij volgen ligt op afstand z op
 * [slope]·z + [curve]·z²/2 naast het richtpunt; de wegranden lopen er evenwijdig mee.
 */
data class RoadFit(val slope: Double, val curve: Double, val left: Double?, val right: Double?) {
    fun path(z: Double) = slope * z + curve * z * z / 2
}

/** Eén beeldrij van het gevonden wegdek, in beeldpixels. */
data class RoadRow(val y: Float, val x1: Float, val x2: Float)

/** Haalt uit het wegmasker ([N] x [N] kansen over de vierkante uitsnede) de rijweg en haar verloop. */
class RoadModel {
    private val p = FloatArray(N * N)
    private var key = 0f
    private var frames = 0
    private var bad = 0
    var rows: List<RoadRow> = emptyList(); private set
    var fit: RoadFit? = null; private set

    private class Edge(val z: Double, val x: Double, val right: Boolean)

    /** [gyroCurve] = kromming van de eigen baan (positief = naar rechts), null als we (bijna) stilstaan. */
    fun update(mask: FloatArray, cam: Camera, cropY: Float, horizon: Double, vehicles: List<Detection>, gyroCurve: Double?) {
        val cell = (cam.right - cam.left) / N
        // Schuift de uitsnede, dan past het oude masker niet meer.
        if (abs(cropY - key) > cell || frames == 0) { key = cropY; frames = 0 }
        val k = if (frames++ == 0) 1f else 0.4f
        for (i in p.indices) p[i] += k * (mask[i] - p[i])

        val found = ArrayList<RoadRow>(); val edges = ArrayList<Edge>()
        var a = -1; var b = -1
        for (j in N - 1 downTo 0) {
            val y = cropY + (j + 0.5f) * cell
            if (y < horizon + 4) break
            // Voertuigen bedekken de weg: daar loopt ze door, maar ze leggen de rand niet vast.
            val hidden = vehicles.filter { y > it.y1 && y < it.y2 + cell }
            fun road(i: Int) = p[j * N + i] > 0.5f
            fun covered(i: Int): Boolean { val x = cam.left + (i + 0.5f) * cell; return hidden.any { x > it.x1 && x < it.x2 } }
            var best = -1; var bestTo = -1; var bestScore = 0
            var i = 0
            while (i < N) {
                if (!road(i) && !covered(i)) { i++; continue }
                val from = i
                while (i < N && (road(i) || covered(i))) i++
                var l = from; var r = i - 1
                while (l <= r && !road(l)) l++
                while (r >= l && !road(r)) r--
                if (r - l < 2) continue
                val mid = ((cam.aimX - cam.left) / cell).toInt()
                val score = if (a < 0) (r - l) + (if (mid in l..r) N else 0) else minOf(r, b) - maxOf(l, a) + 1
                if (score > bestScore) { bestScore = score; best = l; bestTo = r }
            }
            if (best < 0) { if (a >= 0) break else continue }
            a = best; b = bestTo
            val x1 = cam.left + a * cell; val x2 = cam.left + (b + 1) * cell
            found += RoadRow(y, x1, x2)
            val z = HEIGHT * cam.focalPx / (y - horizon)
            if (z > 70) continue
            // Raakt de weg de rand van het beeld of een voertuig, dan is dat geen wegrand.
            if (a > 0 && !covered(a - 1)) edges += Edge(z, (x1 - cam.aimX) / cam.focalPx * z, false)
            if (b < N - 1 && !covered(b + 1)) edges += Edge(z, (x2 - cam.aimX) / cam.focalPx * z, true)
        }
        rows = found
        val new = solve(edges, gyroCurve)
        if (new == null) { if (++bad > 5) fit = null; return }
        bad = 0
        val old = fit
        fit = if (old == null) new else RoadFit(
            mix(old.slope, new.slope), mix(old.curve, new.curve), mixN(old.left, new.left), mixN(old.right, new.right),
        )
    }

    private fun mix(o: Double, n: Double) = o + 0.35 * (n - o)
    private fun mixN(o: Double?, n: Double?) = if (o == null || n == null) n else mix(o, n)

    /** Kleinste kwadraten: linker- en rechterrand hebben dezelfde richting en kromming. Zijstraten wegen niet door. */
    private fun solve(e: List<Edge>, gyro: Double?): RoadFit? {
        val nl = e.count { !it.right }; val nr = e.size - nl
        val useL = nl >= 5; val useR = nr >= 5
        val pts = e.filter { if (it.right) useR else useL }
        if (pts.isEmpty() || pts.maxOf { it.z } < 1.5 * pts.minOf { it.z }) return null
        // Onbekenden: linkerrand, rechterrand, richting, kromming (geschaald zodat ze vergelijkbaar zijn).
        val u = DoubleArray(4); val w = DoubleArray(pts.size) { 1.0 }
        fun row(q: Edge) = doubleArrayOf(if (q.right) 0.0 else 1.0, if (q.right) 1.0 else 0.0, q.z / 20, q.z * q.z / 800)
        repeat(8) {
            val m = Array(4) { DoubleArray(5) }
            pts.forEachIndexed { i, q ->
                val r = row(q); val s = w[i] / sq(0.1 + 0.008 * q.z)
                for (x in 0..3) { for (y in 0..3) m[x][y] += s * r[x] * r[y]; m[x][4] += s * r[x] * q.x }
            }
            // Voorkennis: de weg loopt ongeveer recht vooruit, en de gyroscoop kent de huidige bocht.
            m[0][0] += 1e-3; m[1][1] += 1e-3; m[2][2] += 1 / sq(0.35)
            val sc = 1 / sq(if (gyro != null) 1.2 else 2.5); m[3][3] += sc; m[3][4] += sc * (gyro ?: 0.0) * 400
            gauss(m, u)
            pts.forEachIndexed { i, q -> val r = row(q); val d = (0..3).sumOf { r[it] * u[it] } - q.x; w[i] = 1 / (1 + sq(d / (0.25 + 0.008 * q.z))) }
        }
        val good = w.count { it > 0.4 }
        if (good < 6 || good < 0.55 * pts.size) return null
        val left = if (useL) u[0] else null; val right = if (useR) u[1] else null
        // Wij moeten zelf op de weg rijden, en een weg heeft een geloofwaardige breedte.
        if ((left ?: -3.0) > -1.2 || (right ?: 3.0) < 0.9 || (left != null && right != null && right - left !in 2.8..30.0)) return null
        val f = RoadFit(u[2] / 20, u[3] / 400, left, right)
        return f.takeIf { abs(it.slope) < 0.15 && abs(it.curve) < 0.03 }
    }

    private fun gauss(m: Array<DoubleArray>, u: DoubleArray) {
        for (i in 0..3) {
            val piv = (i..3).maxByOrNull { abs(m[it][i]) }!!; val t = m[i]; m[i] = m[piv]; m[piv] = t
            for (j in 0..3) if (j != i) { val f = m[j][i] / m[i][i]; for (k in i..4) m[j][k] -= f * m[i][k] }
        }
        for (i in 0..3) u[i] = m[i][4] / m[i][i]
    }

    private fun sq(x: Double) = x * x

    companion object {
        const val N = 104
        /** Aangenomen hoogte van de camera boven het wegdek (m). */
        const val HEIGHT = 1.25
    }
}

/**
 * Leert het richtpunt: wie ver genoeg voor ons met dezelfde snelheid rijdt terwijl wij rechtdoor rijden,
 * zit gemiddeld recht vooruit. Bochten verderop middelen zich uit.
 */
class AimLearner(var aim: Double) {
    fun update(tracks: List<Track>, cam: Camera, w: Int, ego: Double?, yawRate: Double, dt: Double) {
        if (ego == null || ego < 10 || abs(yawRate) > 0.02 || dt !in 0.0..1.0) return
        val x = tracks.filter {
            it.hits > 8 && !it.clipped && it.distance in 18.0..90.0 && abs(it.filter.v * it.realWidth) < 3 && it.filter.sigmaV * it.realWidth < 2.5 &&
                abs((it.box.cx - cam.aimX) / cam.focalPx * it.distance) < 3.5
        }.minByOrNull { abs(it.box.cx - cam.aimX) }?.box?.cx ?: return
        aim = (aim + dt / 30 * (x / w - aim)).coerceIn(0.25, 0.75)
    }
}

/**
 * Scherpt het masker aan met de kleur van dit wegdek: voetpad, goot en berm verschillen meestal van het asfalt
 * waar het model zeker van is. De kleur van het asfalt wordt over de beelden heen onthouden,
 * zodat een ruitenwisser of schaduw ze niet omgooit.
 */
class RoadColor {
  private val mid = FloatArray(3)
  private val dev = FloatArray(3)
  private var known = false

  /** [rgb] = gemiddelde kleur per vakje. */
  fun refine(mask: FloatArray, rgb: FloatArray, firstRow: Int): FloatArray {
    val f = Array(3) { FloatArray(mask.size) }
    for (i in mask.indices) {
        val r = rgb[i * 3]; val g = rgb[i * 3 + 1]; val b = rgb[i * 3 + 2]; val s = r + g + b + 30
        f[0][i] = (r - g) / s * 3; f[1][i] = (b - g) / s * 3; f[2][i] = ln(s)
    }
    val sure = (maxOf(0, firstRow) * RoadModel.N until mask.size).filter { mask[it] > 0.8f }
    if (sure.size < 150) return mask
    fun median(v: FloatArray): Float { v.sort(); return v[v.size / 2] }
    val m = FloatArray(3) { k -> median(FloatArray(sure.size) { f[k][sure[it]] }) }
    val low = floatArrayOf(0.012f, 0.012f, 0.10f); val high = floatArrayOf(0.03f, 0.03f, 0.25f)
    val v = FloatArray(3) { k -> (1.48f * median(FloatArray(sure.size) { abs(f[k][sure[it]] - m[k]) })).coerceIn(low[k], high[k]) * if (k == 2) 1.5f else 1f }
    val a = if (known) 0.06f else 1f; known = true
    for (k in 0..2) { mid[k] += a * (m[k] - mid[k]); dev[k] += a * (v[k] - dev[k]) }
    val n = RoadModel.N
    val q = FloatArray(mask.size) { i ->
        var d = 0f
        for (k in 0..2) { val e = (f[k][i] - mid[k]) / dev[k]; d += e * e }
        mask[i] * exp(-0.5f * max(0f, sqrt(d) - 2.2f))
    }
    // Weerspiegelingen en lijnen zijn smal: gaatjes tot 5 vakjes breed in een rij opvullen.
    for (y in 0 until n) {
        var last = -1
        for (x in 0 until n) if (q[y * n + x] > 0.5f) {
            if (last >= 0 && x - last in 2..6 && (last + 1 until x).all { mask[y * n + it] > 0.6f }) for (i in last + 1 until x) q[y * n + i] = 0.6f
            last = x
        }
    }
    return q
  }
}

/** Remvertraging om vóór een punt op [distance] meter te stoppen, na de reactietijd. */
fun stopDecel(distance: Double, ego: Double, reaction: Double) = ego * ego / (2 * max(0.5, distance - 2 - ego * reaction))
