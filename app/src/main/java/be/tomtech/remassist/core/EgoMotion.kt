package be.tomtech.remassist.core

import kotlin.math.max

/**
 * Eigen snelheid: gps (traag, maar juist) aangevuld met de versnellingsmeter (snel, maar drijft af).
 * Alle tijden in ns op dezelfde klok (elapsedRealtimeNanos).
 */
class EgoMotion {
    private val history = ArrayDeque<Pair<Long, Double>>()
    private var lastT = 0L
    private var lastFix = 0L
    private var bias = 0.0
    var speed = 0.0; private set
    var accel = 0.0; private set

    /** Zonder gps-fix blijft de schatting 8 s bruikbaar (korte tunnel, brug). */
    fun valid(t: Long) = lastFix != 0L && t - lastFix < 8_000_000_000L

    fun onAccel(t: Long, forward: Double) {
        val dt = if (lastT == 0L) 0.0 else (t - lastT) / 1e9
        lastT = t
        if (dt <= 0 || dt > 0.5) return
        accel += (forward - bias - accel) * (dt / (0.15 + dt))
        if (lastFix == 0L) return
        speed = max(0.0, speed + (forward - bias) * dt)
        history.addLast(t to speed)
        while (history.isNotEmpty() && t - history.first().first > 3_000_000_000L) history.removeFirst()
    }

    fun onGps(t: Long, v: Double) {
        if (lastFix == 0L || t - lastFix > 8_000_000_000L) {
            speed = v; history.clear()
        } else {
            // Vergelijk met onze schatting op het moment van de fix, niet met nu.
            val then = history.lastOrNull { it.first <= t }?.second ?: speed
            val err = v - then
            val corr = 0.6 * err
            speed = max(0.0, speed + corr)
            for (i in history.indices) history[i] = history[i].first to history[i].second + corr
            bias = (bias - 0.05 * err).coerceIn(-0.8, 0.8)
        }
        if (v < 0.3) speed = v
        lastFix = t
    }
}
