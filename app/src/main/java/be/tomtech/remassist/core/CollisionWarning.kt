package be.tomtech.remassist.core

import kotlin.math.abs
import kotlin.math.max

enum class Level { NONE, FOLLOW, CAUTION, CRITICAL }

/** Hoe vroeg er gewaarschuwd wordt: aangenomen reactietijd in seconden. */
enum class Sensitivity(val reaction: Double) { VROEG(1.7), NORMAAL(1.2), LAAT(0.8) }

/** Wat we weten over de voorligger. Snelheden in m/s, [relSpeed] negatief = we naderen. */
data class Lead(
    val distance: Double, val relSpeed: Double, val relAccel: Double,
    val sigmaSpeed: Double, val sigmaAccel: Double, val label: String, val box: Detection,
    val speed: Double?, val accel: Double, val trackId: Int = 0,
) {
    val ttc: Double? get() = if (relSpeed < -0.5) distance / -relSpeed else null
}

class CollisionWarning(var sensitivity: Sensitivity = Sensitivity.NORMAAL, var minSpeed: Double = 15 / 3.6) {
    private var cautionFrames = 0
    private var criticalFrames = 0
    private var followSince = 0L
    private var level = Level.NONE
    private var levelAt = 0L

    /** Remvertraging (m/s²) die nodig is om er niet op te rijden, na de reactietijd. */
    fun requiredDecel(l: Lead, ego: Double?): Double {
        val tr = sensitivity.reaction
        // Voorzichtig met ruis: reken met een iets kleinere naderingssnelheid.
        // Uitzondering: lijkt de voorligger stil te staan, dan is de eigen snelheid de beste schatting.
        val still = ego != null && ego > 4 && abs(ego + l.relSpeed) < (1.2 * l.sigmaSpeed).coerceIn(1.0, 2.5)
        val vr = if (still) -ego!! else minOf(0.0, l.relSpeed + 0.5 * l.sigmaSpeed)
        val gap = l.distance - MARGIN
        fun need(v: Double, room: Double) = if (room <= 0.1) 99.0 else v * v / (2 * room)
        var req = if (vr < -0.5) need(vr, gap + vr * tr) else 0.0
        val aLead = l.accel + 1.0 * l.sigmaAccel
        if (ego != null && aLead < -1.0) {
            val vLead = max(0.0, ego + vr)
            val stopLead = vLead * vLead / (2 * -max(-9.0, aLead))
            req = max(req, need(ego, gap + stopLead - ego * tr))
        }
        return req
    }

    fun update(t: Long, lead: Lead?, ego: Double?, egoAccel: Double): Level {
        val moving = ego == null || ego >= minSpeed
        var now = Level.NONE
        if (lead != null && moving && lead.sigmaSpeed < 4.5) {
            val req = requiredDecel(lead, ego)
            val ttc = lead.ttc ?: 99.0
            val sure = lead.relSpeed + lead.sigmaSpeed < -1.0
            val critical = req > 6.0 || (sure && ttc < 1.6)
            // Remt de bestuurder al duidelijk, dan is enkel de dringende melding nog nuttig.
            val caution = (req > 4.0 || (sure && ttc < 2.6)) && egoAccel > -2.0
            // Eén ruisig beeld mag de teller niet volledig terugzetten.
            criticalFrames = if (critical) minOf(5, criticalFrames + 1) else max(0, criticalFrames - 1)
            cautionFrames = if (critical || caution) minOf(6, cautionFrames + 1) else max(0, cautionFrames - 1)
            if (criticalFrames >= 3) now = Level.CRITICAL
            else if (cautionFrames >= 4) now = Level.CAUTION
            val close = ego != null && ego > 30 / 3.6 && lead.distance / ego < 1.0
            if (!close) followSince = 0L else if (followSince == 0L) followSince = t
            if (now == Level.NONE && close && t - followSince > 2_000_000_000L) now = Level.FOLLOW
        } else {
            criticalFrames = 0; cautionFrames = 0; followSince = 0L
        }
        // Een melding blijft minstens even staan, zodat ze niet flikkert.
        if (now >= level || t - levelAt > 800_000_000L) {
            level = now; levelAt = t
        }
        return level
    }

    private companion object { const val MARGIN = 2.0 }
}
