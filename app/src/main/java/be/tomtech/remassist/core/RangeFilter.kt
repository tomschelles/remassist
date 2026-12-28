package be.tomtech.remassist.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Kalmanfilter op q = afstand / voertuigbreedte (= focale lengte / kaderbreedte).
 * Toestand: q, dq/dt, d²q/dt². De tijd tot botsing (q / -dq) hangt zo niet af van de
 * aangenomen voertuigbreedte; enkel afstanden en snelheden in meter doen dat.
 */
class RangeFilter(q0: Double, sigma0: Double) {
    var q = q0; private set
    var v = 0.0; private set
    var a = 0.0; private set
    private var p = arrayOf(
        doubleArrayOf(sigma0 * sigma0, 0.0, 0.0),
        doubleArrayOf(0.0, 12.0 * 12.0, 0.0),
        doubleArrayOf(0.0, 0.0, 1.0),
    )
    private var rejected = 0
    /** Loopt op als de metingen onrustiger zijn dan verwacht (kader verspringt, deels bedekt). */
    private var unrest = 1.0
    val sigmaV get() = sqrt(max(0.0, p[1][1]))
    val sigmaA get() = sqrt(max(0.0, p[2][2]))

    fun predict(dt: Double) {
        val h = dt * dt / 2
        val k = 1 - dt / TAU // versnelling dooft langzaam uit
        q += v * dt + a * h; v += a * dt; a *= k
        val f = arrayOf(doubleArrayOf(1.0, dt, h), doubleArrayOf(0.0, 1.0, dt), doubleArrayOf(0.0, 0.0, k))
        val n = Array(3) { DoubleArray(3) }
        for (i in 0..2) for (j in 0..2) {
            var s = 0.0
            for (m in 0..2) for (l in 0..2) s += f[i][m] * p[m][l] * f[j][l]
            n[i][j] = s
        }
        n[0][0] += JERK * dt * dt * dt * dt * dt / 20
        n[0][1] += JERK * dt * dt * dt * dt / 8; n[1][0] = n[0][1]
        n[0][2] += JERK * dt * dt * dt / 6; n[2][0] = n[0][2]
        n[1][1] += JERK * dt * dt * dt / 3
        n[1][2] += JERK * dt * dt / 2; n[2][1] = n[1][2]
        n[2][2] += JERK * dt
        p = n
    }

    /** Geen bruikbare meting: niet blijven doorrekenen naar 0. */
    fun hold(max: Double) {
        q = q.coerceIn(0.5 * max, max); v = 0.0; a = 0.0
    }

    /** Geeft false als de meting als uitschieter genegeerd is. */
    fun update(z: Double, sigma: Double): Boolean {
        val y = z - q
        unrest += 0.12 * (min(16.0, y * y / (p[0][0] + sigma * sigma)) - unrest)
        val s = p[0][0] + sigma * sigma * unrest.coerceIn(1.0, 9.0)
        if (abs(y) > 4 * sqrt(s)) {
            if (++rejected < 4) return false
            // Blijvend andere waarde: opnieuw beginnen.
            q = z; v = 0.0; a = 0.0
            p = arrayOf(doubleArrayOf(sigma * sigma, 0.0, 0.0), doubleArrayOf(0.0, 144.0, 0.0), doubleArrayOf(0.0, 0.0, 1.0))
            rejected = 0
            return true
        }
        rejected = 0
        val k = DoubleArray(3) { p[it][0] / s }
        q += k[0] * y; v += k[1] * y; a += k[2] * y
        val r0 = p[0].copyOf()
        for (i in 0..2) for (j in 0..2) p[i][j] -= k[i] * r0[j]
        return true
    }

    private companion object {
        const val TAU = 3.0
        const val JERK = 3.0
    }
}
