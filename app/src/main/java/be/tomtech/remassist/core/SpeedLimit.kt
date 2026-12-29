package be.tomtech.remassist.core

import kotlin.math.abs

/** Volgorde gelijk aan de uitvoer van het leesmodel. [end] = beëindigt iets. */
enum class SignType(val valued: Boolean = false) {
    NONE, C43(true), C45(true), C46, ZONE(true), ENDZONE(true),
    F1, F3, F5, F7, F9, F11, F12A, F12B, F111, F113,
}

data class Sign(val type: SignType, val value: Int? = null)
data class SignSeen(val sign: Sign, val score: Float, val box: Detection)

/** Algemene limieten zonder borden, per gewest (toestand eind 2026). */
enum class Region(val label: String, val town: Int, val outside: Int) {
    VLAANDEREN("Vlaanderen", 50, 70), BRUSSEL("Brussel", 30, 70), WALLONIE("Wallonië", 50, 90),
}

/**
 * Aanvaardt een bord pas na meerdere lezingen. Grotere (dichtere) borden wegen zwaarder,
 * en bij tegenstrijdige lezingen moet er een duidelijke winnaar zijn.
 */
class SignVote {
    private class Vote(val t: Long, val sign: Sign, val weight: Double)
    private val votes = ArrayDeque<Vote>()
    private var last: Sign? = null
    private var lastAt = 0L

    /** Geeft een bord terug op het moment dat het aanvaard wordt. */
    fun add(t: Long, seen: List<SignSeen>): List<Sign> {
        while (votes.isNotEmpty() && (t - votes.first().t > WINDOW || t < votes.first().t)) votes.removeFirst()
        for (s in seen) votes.addLast(Vote(t, s.sign, s.score * (maxOf(s.box.w, s.box.h) / 32.0).coerceIn(0.5, 2.0)))
        if (seen.isEmpty()) return emptyList()
        val sums = votes.groupBy { it.sign }.mapValues { (_, v) -> v.sumOf { it.weight } to v.size }
        val out = ArrayList<Sign>()
        for ((sign, s) in sums) {
            if (seen.none { it.sign == sign } || s.first < 2.4 || s.second < 3) continue
            // Zelfde soort bord met een andere waarde, of begin/einde van hetzelfde: dat kan niet allebei kloppen.
            val rival = sums.filter { it.key != sign && family(it.key) == family(sign) }.maxOfOrNull { it.value.first } ?: 0.0
            if (s.first < 1.6 * rival) continue
            if (sign == last && t - lastAt < 4_000_000_000L) { lastAt = t; continue }
            last = sign; lastAt = t
            out += sign
        }
        return out
    }

    private fun family(s: Sign) = when (s.type) {
        SignType.C43, SignType.C45, SignType.C46 -> 1
        SignType.ZONE, SignType.ENDZONE -> 2
        SignType.F1, SignType.F3 -> 3
        else -> 4
    }

    private companion object { const val WINDOW = 2_000_000_000L }
}

/** [sure] = false: waarschijnlijk voorbij een kruispunt, dus misschien niet meer geldig. */
data class Limit(val kmh: Int, val context: Sign?, val sure: Boolean)

/**
 * Houdt bij welke snelheidslimiet geldt.
 * - C43 geldt tot het volgende kruispunt. Kruispunten ziet de app niet: na een bocht vervalt de limiet,
 *   en na een tijd rechtdoor zonder herhaling wordt ze onzeker en vervalt ze daarna.
 * - Een zone geldt tot het bord "einde zone", ook na het afslaan.
 * - Bebouwde kom, autosnelweg, autoweg, woonerf en fietsstraat geven hun eigen limiet.
 */
class SpeedLimit(var region: Region = Region.VLAANDEREN) {
    private enum class Env { UNKNOWN, OUTSIDE, TOWN, MOTORWAY, CARROAD }
    private var env = Env.UNKNOWN
    private var townValue: Int? = null
    private var zone: Int? = null
    private var livingStreet = false
    private var cycleStreet = false
    private var local: Int? = null
    private var localMeters = 0.0
    private var localAt = 0L
    private var townAt = 0L
    private var turned = 0.0

    /** Laatst gezien bord, om even te tonen. */
    var lastSign: Sign? = null; private set
    var lastSignAt = 0L; private set

    fun onSign(t: Long, s: Sign) {
        lastSign = s; lastSignAt = t
        fun clearLocal() { local = null; localMeters = 0.0 }
        when (s.type) {
            SignType.NONE -> Unit
            SignType.C43 -> {
                // Aan dezelfde paal als het bord bebouwde kom: geldt in de hele bebouwde kom.
                if (env == Env.TOWN && t - townAt < SAME_POST) townValue = s.value
                else { local = s.value; localMeters = 0.0; localAt = t }
            }
            SignType.C45, SignType.C46 -> clearLocal()
            SignType.ZONE -> { zone = s.value; clearLocal() }
            SignType.ENDZONE -> { zone = null; clearLocal() }
            SignType.F1 -> {
                townValue = if (local != null && t - localAt < SAME_POST) local else null
                env = Env.TOWN; townAt = t; clearLocal()
            }
            SignType.F3 -> { env = Env.OUTSIDE; townValue = null; clearLocal() }
            SignType.F5 -> { env = Env.MOTORWAY; zone = null; cycleStreet = false; livingStreet = false; clearLocal() }
            SignType.F9 -> { env = Env.CARROAD; zone = null; cycleStreet = false; livingStreet = false; clearLocal() }
            SignType.F7, SignType.F11 -> { env = Env.OUTSIDE; clearLocal() }
            SignType.F12A -> { livingStreet = true; clearLocal() }
            SignType.F12B -> { livingStreet = false; clearLocal() }
            SignType.F111 -> { cycleStreet = true; clearLocal() }
            SignType.F113 -> { cycleStreet = false; clearLocal() }
        }
    }

    /** Oproepen bij elk beeld, met de tijd sinds het vorige. */
    fun drive(dt: Double, speed: Double, yawRate: Double) {
        if (dt <= 0 || dt > 2) return
        localMeters += speed * dt
        // Een echte afslag: samen meer dan 55 graden draaien bij lage snelheid.
        if (speed in 1.0..14.0 && abs(yawRate) > 0.08) turned += yawRate * dt else turned *= (1 - dt / 1.5).coerceAtLeast(0.0)
        if (abs(turned) > 0.96) {
            turned = 0.0
            local = null; cycleStreet = false
            if (env == Env.MOTORWAY || env == Env.CARROAD) env = Env.OUTSIDE
        }
        if (local != null && localMeters > 3 * reach()) local = null
    }

    private fun reach() = when (env) { Env.TOWN -> 400.0; Env.MOTORWAY -> 4000.0; else -> 1200.0 }

    fun current(): Limit? {
        val ctx = when {
            livingStreet -> Sign(SignType.F12A)
            cycleStreet -> Sign(SignType.F111)
            zone != null -> Sign(SignType.ZONE, zone)
            env == Env.TOWN -> Sign(SignType.F1)
            env == Env.MOTORWAY -> Sign(SignType.F5)
            env == Env.CARROAD -> Sign(SignType.F9)
            else -> null
        }
        local?.let { return Limit(it, ctx, localMeters < reach()) }
        val v = when {
            livingStreet -> 20
            cycleStreet -> 30
            zone != null -> zone
            env == Env.TOWN -> townValue ?: region.town
            env == Env.MOTORWAY -> 120
            env == Env.OUTSIDE || env == Env.CARROAD -> region.outside
            else -> null
        } ?: return null
        return Limit(v, ctx, true)
    }

    private companion object { const val SAME_POST = 2_500_000_000L }
}

/** Uitvoer van het zoekmodel: 5 kanalen van [gw] x [gh] vakjes van 8 pixels (score, links, boven, rechts, onder). */
fun decodeSigns(out: FloatArray, gw: Int, gh: Int, offX: Float, offY: Float, minScore: Float = 0.4f): List<Detection> {
    val n = gw * gh; val found = ArrayList<Detection>()
    for (i in 0 until n) {
        if (out[i] < minScore) continue
        val x = (i % gw + 0.5f) * 8 + offX; val y = (i / gw + 0.5f) * 8 + offY
        val d = Detection(x - out[n + i], y - out[2 * n + i], x + out[3 * n + i], y + out[4 * n + i], out[i], "bord", 0.0)
        if (d.w >= 9 && d.h >= 14) found += d
    }
    found.sortByDescending { it.score }
    val keep = ArrayList<Detection>()
    for (d in found) {
        if (keep.none { it.iou(d) > 0.35f }) keep += d
        if (keep.size == 6) break
    }
    return keep
}

private val signValues = intArrayOf(10, 20, 30, 40, 50, 60, 70, 80, 90, 100, 110, 120)

/** Kansen van het leesmodel naar een bord; null als het iets anders is of te onzeker. */
fun readSign(type: FloatArray, value: FloatArray, minType: Float = 0.7f, minValue: Float = 0.6f): Pair<Sign, Float>? {
    val t = type.indices.maxByOrNull { type[it] }!!; val v = value.indices.maxByOrNull { value[it] }!!
    val st = SignType.entries[t]
    if (st == SignType.NONE || type[t] < minType) return null
    // Zonder getal als extra controle zijn we strenger, zeker bij borden die een limiet opheffen.
    val plain = !st.valued || st == SignType.ENDZONE || st == SignType.C45
    if (plain) return if (type[t] < 0.85f) null else Sign(st) to type[t]
    return if (value[v] < minValue) null else Sign(st, signValues[v]) to type[t] * value[v]
}
