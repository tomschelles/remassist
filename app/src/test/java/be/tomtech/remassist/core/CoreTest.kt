package be.tomtech.remassist.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

/** Gesimuleerde ritten met gekende afstand, snelheid en vertraging, en ruis op de kaders. */
class CoreTest {
    private val cam = Camera(1777.0, 640.0, 280f, 1000f, 720.0 / 416)
    private val fps = 15
    private class Out(
        val firstCaution: Double?, val firstCritical: Double?, val ttcAtCaution: Double?, val gapAtCritical: Double?,
        val speedRms: Double, val distRms: Double, val leadAccelEnd: Double, val egoAtCritical: Double, val any: Level,
    )

    private fun run(
        z0: Double, ego0: Double, lead0: Double, brakeAt: Double, decel: Double, seconds: Double,
        lateral: Double = 0.0, seed: Long = 1, yaw: Double = 0.0, realWidth: Double = 1.8, dropout: Double = 0.03,
    ): Out {
        val rnd = Random(seed); val tracker = LeadTracker(); val warn = CollisionWarning()
        var z = z0; var vl = lead0; var noise = 0.0
        var fc: Double? = null; var fk: Double? = null; var tc: Double? = null; var gk: Double? = null
        var se = 0.0; var de = 0.0; var n = 0; var aEnd = 0.0; var max = Level.NONE
        for (i in 0 until (seconds * fps).toInt()) {
            val s = i / fps.toDouble(); val dt = 1.0 / fps
            val a = if (s >= brakeAt && vl > 0) -decel else 0.0
            vl = maxOf(0.0, vl + a * dt); z += (vl - ego0) * dt
            if (z < 3) break
            // Gecorreleerde ruis: detectorfouten springen niet elk beeld willekeurig.
            noise = 0.6 * noise + 0.8 * rnd.nextGaussian()
            val w = cam.focalPx * realWidth / z + noise * 1.0 * cam.pxPerModelPx
            val cx = cam.aimX + lateral / z * cam.focalPx
            val d = Detection((cx - w / 2).toFloat(), 300f, (cx + w / 2).toFloat(), (300 + w * .8).toFloat(), .8f, "auto", 1.8)
            val t = 1_000_000_000L + (s * 1e9).toLong()
            val l = tracker.update(t, if (rnd.nextDouble() < dropout) emptyList() else listOf(d), cam, ego0, 0.0, yaw)
            val lev = warn.update(t, l, ego0, 0.0)
            if (lev > max) max = lev
            if (lev >= Level.CAUTION && fc == null) { fc = s; tc = z / (ego0 - vl) }
            if (lev == Level.CRITICAL && fk == null) { fk = s; gk = z }
            if (l != null && s > 1.5) { se += (l.relSpeed - (vl - ego0)).let { it * it }; de += (l.distance / z - 1).let { it * it }; n++; aEnd = l.accel }
        }
        return Out(fc, fk, tc, gk, sqrt(se / maxOf(1, n)), sqrt(de / maxOf(1, n)), aEnd, ego0, max)
    }

    @Test fun `rustig volgen geeft geen alarm`() {
        for (seed in 1L..200) for ((z, v) in listOf(25.0 to 14.0, 45.0 to 25.0, 60.0 to 33.0)) {
            val o = run(z, v, v, 99.0, 0.0, 20.0, seed = seed)
            assertTrue("vals alarm seed=$seed z=$z caution=${o.firstCaution}", o.firstCaution == null)
        }
    }

    @Test fun `stilstaande wagen bij 50 en 70 kmh - op tijd`() {
        var late = 0
        for (kmh in listOf(50.0, 70.0)) for (seed in 1L..500) {
            val v = kmh / 3.6; val o = run(100.0, v, 0.0, 0.0, 0.0, 12.0, seed = seed)
            assertNotNull("geen kritiek alarm $kmh/$seed", o.gapAtCritical)
            // Na 1 s reactie met 8 m/s2 nog kunnen stoppen.
            val stop = v * 1.0 + v * v / 16
            if (o.gapAtCritical!! < stop) late++
            assertTrue("veel te laat $kmh/$seed gap=${o.gapAtCritical} stop=$stop", o.gapAtCritical > stop * 0.8)
        }
        println("te laat om volledig te stoppen: $late van 1000")
        assertTrue("$late", late <= 30)
    }

    @Test fun `voorligger remt hard op autosnelweg`() {
        for (seed in 1L..100) {
            val o = run(40.0, 27.8, 27.8, 3.0, 7.0, 12.0, seed = seed)
            assertNotNull(o.firstCaution)
            assertTrue("te traag seed=$seed ${o.firstCaution}", o.firstCaution!! in 3.0..5.0)
        }
    }

    @Test fun `nauwkeurigheid bij volgen op 20 tot 30 m`() {
        val o = run(25.0, 20.0, 20.0, 99.0, 0.0, 20.0)
        assertTrue("afstand ${o.distRms}", o.distRms < 0.06); assertTrue("snelheid ${o.speedRms}", o.speedRms < 1.2)
    }

    @Test fun `geparkeerde en naburige wagens worden genegeerd`() {
        for (seed in 1L..100) {
            assertEquals(Level.NONE, run(80.0, 14.0, 0.0, 0.0, 0.0, 8.0, lateral = 2.6, seed = seed).any)
            assertEquals(Level.NONE, run(80.0, 14.0, 0.0, 0.0, 0.0, 8.0, lateral = -3.2, seed = seed).any)
        }
    }

    /** Kwam boven bij echte dashcambeelden: een wagen naast ons werd doorgerekend tot 0 m. */
    @Test fun `wagen naast ons die uit beeld schuift geeft geen alarm`() {
        for (side in listOf(-3.3, 3.3)) for (seed in 1L..50) {
            val rnd = Random(seed); val tracker = LeadTracker(); val warn = CollisionWarning(); var z = 45.0
            for (i in 0 until 200) {
                z -= 4.0 / fps
                val w = cam.focalPx * 1.8 / z; val cx = cam.aimX + side / z * cam.focalPx
                val x1 = maxOf(cx - w / 2 + rnd.nextGaussian(), 280.0); val x2 = minOf(cx + w / 2 + rnd.nextGaussian(), 1000.0)
                val t = 1_000_000_000L + i * 1_000_000_000L / fps
                val d = if (x2 - x1 > 12) listOf(Detection(x1.toFloat(), 300f, x2.toFloat(), (300 + w * .8).toFloat(), .8f, "auto", 1.8)) else emptyList()
                assertTrue("$side/$seed z=$z", warn.update(t, tracker.update(t, d, cam, 20.0, 0.0, 0.0), 20.0, 0.0) < Level.CAUTION)
            }
        }
    }

    @Test fun `nummerplaat - lezen, stemmen en wissen`() {
        val abc = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ_"
        fun out(s: String, score: Float) = FloatArray(370).also { o -> s.padEnd(10, '_').forEachIndexed { i, c -> o[i * 37 + abc.indexOf(c)] = score } }
        assertEquals("1ABC234", decodePlate(out("1ABC234", 0.9f)))
        assertNull(decodePlate(out("1ABC234", 0.5f)))
        val v = PlateVote(); v.follow(1)
        v.add("1ABC234"); assertNull(v.plate)
        v.add("1A8C234"); v.add(null); v.add("1ABC234"); assertEquals("1-ABC-234", v.plate)
        v.follow(1); assertNotNull(v.plate)
        v.follow(2); assertNull(v.plate)
        assertEquals("TXAA123", formatPlate("TXAA123"))
    }

    @Test fun `eigen snelheid - gps en versnellingsmeter`() {
        val e = EgoMotion(); var v = 20.0; val gps = ArrayDeque<Pair<Double, Double>>()
        for (i in 0..1000) {
            val s = i / 50.0; val t = 1_000_000_000L + (s * 1e9).toLong()
            val a = if (s in 10.0..13.0) -4.0 else 0.0
            v += a / 50
            if (i % 50 == 0) gps.addLast(s to v)
            // Fix komt 0,4 s te laat binnen.
            while (gps.isNotEmpty() && s - gps.first().first >= .4) gps.removeFirst().let { e.onGps(1_000_000_000L + (it.first * 1e9).toLong(), it.second) }
            e.onAccel(t, a + 0.3)
            if (s > 5) assertTrue("t=$s fout ${e.speed - v}", abs(e.speed - v) < 0.8)
        }
    }

    @Test fun overzicht() {
        for ((n, o) in listOf(
            "stilstaand 50 km/u" to run(100.0, 13.9, 0.0, 0.0, 0.0, 12.0),
            "stilstaand 70 km/u" to run(100.0, 19.4, 0.0, 0.0, 0.0, 12.0),
            "stilstaand 90 km/u" to run(120.0, 25.0, 0.0, 0.0, 0.0, 12.0),
            "remt 7 m/s2, 100 km/u, 40 m" to run(40.0, 27.8, 27.8, 3.0, 7.0, 12.0),
            "remt 3 m/s2, 100 km/u, 50 m" to run(50.0, 27.8, 27.8, 3.0, 3.0, 12.0),
            "volgen 25 m" to run(25.0, 20.0, 20.0, 99.0, 0.0, 20.0),
            "volgen 60 m" to run(60.0, 33.0, 33.0, 99.0, 0.0, 20.0),
        )) println("%-30s let op t=%s ttc=%s | rem t=%s gap=%s | fout v=%.2f m/s, afstand=%.1f%%".format(n, o.firstCaution, o.ttcAtCaution?.let { "%.1f".format(it) }, o.firstCritical, o.gapAtCritical?.let { "%.0f".format(it) }, o.speedRms, o.distRms * 100))
    }
}
