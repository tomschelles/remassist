package be.tomtech.remassist.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.sin

/** Nagetekende wegen in beeld, met gekende randen en bochten. */
class RoadTest {
    private val f = 1777.0; private val hor = 416.0; private val cropY = 56f
    private val cam = Camera(f, 360.0, 0f, 720f, 720 / 416.0)

    /** Rijweg van [l] tot [r] meter naast ons; dashboard vanaf rij [dash]. */
    private fun mask(l: Double, r: Double, curve: Double, side: ClosedFloatingPointRange<Double>? = null, dash: Double = 590.0, noise: Random? = null, slope: Double = 0.0): FloatArray {
        val n = RoadModel.N; val cell = 720.0 / n
        return FloatArray(n * n) { i ->
            val y = cropY + (i / n + 0.5) * cell; val x = (i % n + 0.5) * cell
            if (y <= hor + 2 || y > dash) return@FloatArray 0.02f
            val z = RoadModel.HEIGHT * f / (y - hor); val m = (x - 360) / f * z - slope * z - curve * z * z / 2
            val wobble = (noise?.nextGaussian() ?: 0.0) * 0.15
            if (m > l + wobble && (m < r + wobble || (side != null && z in side && m > l))) 0.95f else 0.05f
        }
    }
    private fun fit(m: FloatArray, gyro: Double? = 0.0, cars: List<Detection> = emptyList()) = RoadModel().also { q -> repeat(6) { q.update(m, cam, cropY, hor, cars, gyro) } }

    private fun box(x: Double, z: Double): Detection {
        val w = f * 1.8 / z; val cx = 360 + x / z * f; val y = hor + RoadModel.HEIGHT * f / z
        return Detection((cx - w / 2).toFloat(), (y - w * .8).toFloat(), (cx + w / 2).toFloat(), y.toFloat(), 0.8f, "auto", 1.8)
    }

    @Test fun `rechte weg en bochten`() {
        for (c in listOf(0.0, 0.004, -0.006)) {
            val q = fit(mask(-4.5, 1.8, c, noise = Random(1))).fit
            assertNotNull("c=$c", q)
            for (z in listOf(20.0, 35.0)) assertEquals("c=$c z=$z $q", c * z * z / 2, q!!.path(z), 0.6)
            assertEquals(1.8, q!!.right!!, 0.5)
        }
    }

    @Test fun `zijstraat rechts trekt de baan niet mee`() {
        val q = fit(mask(-3.5, 1.8, 0.0, side = 24.0..32.0)).fit!!
        assertEquals("$q", 0.0, q.path(35.0), 0.7)
    }

    @Test fun `zonder zichtbare weg geen uitspraak`() {
        assertNull(fit(FloatArray(RoadModel.N * RoadModel.N) { 0.1f }).fit)
        assertNull(fit(FloatArray(RoadModel.N * RoadModel.N) { 0.9f }).fit)
    }

    private fun track(x: (Double) -> Double, road: RoadFit?, z0: Double = 60.0, seconds: Double = 2.5, fps: Int = 15, v: Double = 14.0, own: Double? = null): Pair<Boolean, Level> {
        val tr = LeadTracker(); val w = CollisionWarning(); var lead = false; var max = Level.NONE
        for (i in 0 until (seconds * fps).toInt()) {
            val z = z0 - (if (own == null) v else own - v) * i / fps; if (z < 12) break
            val t = 1_000_000_000L + i * 1_000_000_000L / fps
            val l = tr.update(t, listOf(box(x(z), z)), cam, own ?: v, 0.0, 0.0, road); if (l != null) lead = true
            w.update(t, l, own ?: v, 0.0).let { if (it > max) max = it }
        }
        return lead to max
    }

    @Test fun `geparkeerde wagen in de buitenbocht vooraan geeft geen alarm`() {
        // De weg buigt naar links; de wagen staat rechtdoor naast de weg. Zonder wegbeeld is dat vals alarm.
        val road = RoadFit(0.0, -0.008, -4.0, 1.8)
        // Zolang zijn snelheid onbekend is mag hij even meetellen, maar er mag geen alarm komen.
        assertTrue(track({ 0.3 }, null, z0 = 75.0, seconds = 3.6).second >= Level.CAUTION)
        assertEquals(Level.NONE, track({ 0.3 }, road, z0 = 75.0, seconds = 3.6).second)
    }

    @Test fun `wagen op de parkeerstrook telt niet, stilstaande wagen op onze baan wel`() {
        val road = RoadFit(0.0, 0.0, -4.0, 1.1)
        assertTrue(track({ 1.2 }, null, seconds = 4.0).second >= Level.CAUTION)
        assertEquals(Level.NONE, track({ 1.2 }, road, seconds = 4.0).second)
        assertTrue(track({ 0.1 }, road).second >= Level.CAUTION)
        // Ook als de weg fout gezien wordt, blijft een wagen recht voor ons meetellen.
        assertTrue(track({ 0.3 }, RoadFit(0.0, 0.0, -4.0, 0.2)).second >= Level.CAUTION)
    }

    @Test fun `rijdende voorligger verdwijnt niet door een fout wegbeeld`() {
        val wrong = RoadFit(0.0, -0.0057, -4.0, 1.9)
        assertTrue(track({ 0.2 }, wrong, z0 = 40.0, v = 14.0, own = 15.0, seconds = 3.0).first)
    }

    @Test fun `voorligger in de bocht wordt gevolgd`() {
        val c = 0.006
        assertTrue(track({ c * it * it / 2 }, RoadFit(0.0, c, -4.0, 1.8), z0 = 45.0, v = 6.0).first)
    }

    @Test fun `trage beelden verliezen de voorligger niet`() = assertTrue(track({ 0.0 }, null, z0 = 40.0, fps = 2, v = 5.0, seconds = 4.0).first)

    @Test fun `horizon uit de helling en richtpunt leren`() {
        // Camera 7,2 graden naar beneden: horizon boven het midden, zoals op de foto's uit de wagen.
        assertEquals(416.0, horizonRow(1280, 1777.0, sin(Math.toRadians(7.18))), 1.0)
        assertEquals(640.0, horizonRow(1280, 1777.0, 0.0), 0.01)
        val a = AimLearner(0.5)
        val tr = LeadTracker()
        // Voorligger op 40 m staat op kolom 320; een tegenligger en een geparkeerde wagen mogen niets veranderen.
        for (i in 0 until 3000) {
            val now = cam.copy(aimX = a.aim * 720); val z = 90.0 - i % 60
            tr.update(1_000_000_000L + i * 66_666_667L, listOf(box((320 - 360) / f * 40, 40.0), box(-3.0, z)), now, 15.0, 0.0, 0.0)
            a.update(tr.tracks, now, 720, 15.0, 0.0, 0.0667)
        }
        assertEquals(320.0 / 720, a.aim, 0.005)
    }

    @Test fun `voetpad met andere kleur valt weg`() {
        val n = RoadModel.N
        val rgb = FloatArray(n * n * 3) { i -> val x = i / 3 % n; val c = i % 3; if (x < 70) 110f + c else floatArrayOf(140f, 105f, 100f)[c] }
        val m = RoadColor().refine(FloatArray(n * n) { if (it % n < 60) 0.95f else 0.7f }, rgb, 50)
        assertTrue(m[80 * n + 65] > 0.5f); assertTrue(m[80 * n + 75] < 0.5f)
    }

    private val s = 1_000_000_000L
    private fun sign(z: Double, x: Double, size: Double = 0.85): Detection { val w = f * size / z; val cx = 360 + x / z * f; return Detection((cx - w / 2).toFloat(), 300f, (cx + w / 2).toFloat(), (300 + w).toFloat(), .9f, "", 0.0) }

    @Test fun `stopbord verschijnt na enkele beelden en verdwijnt als we voorbij zijn`() {
        val h = HazardTracker(); var t = s
        h.sign(t, Hazard.STOP, sign(40.0, 2.5), cam, null); assertTrue(h.current(t).isEmpty())
        repeat(3) { t += s / 10; h.sign(t, Hazard.STOP, sign(40.0, 2.5), cam, null) }
        assertEquals(40.0, h.current(t).single().distance!!, 1.0)
        repeat(20) { h.drive(0.1, 10.0) }; assertEquals(20.0, h.current(t).single().distance!!, 1.0)
        repeat(30) { h.drive(0.1, 10.0) }; assertTrue(h.current(t).isEmpty())
        repeat(5) { h.sign(t, Hazard.STOP, sign(40.0, -3.0), cam, null) }; assertTrue("bord links", h.current(t).isEmpty())
    }

    @Test fun `melding blijft niet hangen als we stilstaan en het bord weg is`() {
        fun at(z: Double) = HazardTracker().also { h -> repeat(4) { h.sign(s + it * s / 10, Hazard.RIGHT, sign(z, 2.5), cam, null) } }
        val far = at(55.0); repeat(40) { far.drive(0.1, 0.0) }; assertEquals(1, far.current(s).size)
        repeat(20) { far.drive(0.1, 0.0) }; assertTrue(far.current(s).isEmpty())
        val near = at(8.0); repeat(300) { near.drive(0.1, 0.0) }; assertEquals("wachten aan het kruispunt", 1, near.current(s).size)
    }

    @Test fun `snelheidsbord is geen stopbord`() {
        val b = sign(30.0, 3.0)
        val h = HazardTracker(); repeat(8) { val t = s + it * s / 10; h.speedSigns(t, listOf(b)); h.sign(t, Hazard.STOP, b, cam, null) }
        assertTrue(h.current(s).isEmpty())
        val late = HazardTracker(); repeat(3) { late.sign(s + it * s / 10, Hazard.STOP, b, cam, null) }
        late.speedSigns(s + s / 4, listOf(b)); assertTrue(late.current(s).isEmpty())
        val other = HazardTracker(); repeat(4) { val t = s + it * s / 10; other.speedSigns(t, listOf(sign(30.0, 6.0))); other.sign(t, Hazard.STOP, b, cam, null) }
        assertEquals("ander bord ernaast", 1, other.current(s).size)
    }

    private fun light(z: Double, x: Double): Detection { val hh = f * .95 / z; val cx = 360 + x / z * f; return Detection((cx - hh * .2).toFloat(), 200f, (cx + hh * .2).toFloat(), (200 + hh).toFloat(), .8f, "licht", 0.0) }

    @Test fun `rood licht, daarna groen`() {
        val h = HazardTracker(); var t = s
        repeat(4) { t += s / 15; h.lights(t, listOf(light(40.0, 2.5) to Lamp.RED, light(40.0, 14.0) to Lamp.GREEN), cam, null) }
        assertEquals(Hazard.RED_LIGHT, h.current(t).single().hazard)
        repeat(20) { t += s / 15; h.lights(t, listOf(light(40.0, 2.5) to Lamp.GREEN), cam, null) }
        assertTrue(h.current(t).isEmpty())
        repeat(8) { t += s / 15; h.lights(t, listOf(light(40.0, 15.0) to Lamp.RED), cam, null) }
        assertTrue("licht van een andere weg", h.current(t).isEmpty())
    }

    @Test fun `overweg is pas dicht als de lichten om beurt knipperen`() {
        val h = HazardTracker(); var t = s
        repeat(4) { t += s / 10; h.sign(t, Hazard.CROSSING, sign(30.0, 3.0), cam, null) }
        repeat(20) { t += s / 10; h.crossingLamp(t, 0.3f) }
        assertEquals(Hazard.CROSSING, h.current(t).single().hazard)
        repeat(20) { t += s / 10; h.crossingLamp(t, if (it / 5 % 2 == 0) 0.3f else 0.7f) }
        assertEquals(Hazard.CROSSING_RED, h.current(t).single().hazard)
    }

    @Test fun `kleur van een licht`() {
        val w = 60; val hh = 100
        fun img(lamp: Int, r: Int, g: Int, b: Int) = ByteArray(w * hh * 4).also { a ->
            for (y in 0 until hh) for (x in 0 until w) {
                val on = (x - 30) * (x - 30) + (y - (22 + lamp * 28)) * (y - (22 + lamp * 28)) < 100
                val v = if (on) intArrayOf(r, g, b) else intArrayOf(25, 25, 28); for (c in 0..2) a[(y * w + x) * 4 + c] = v[c].toByte()
            }
        }
        val box = Detection(12f, 5f, 48f, 95f, .9f, "licht", 0.0)
        assertEquals(Lamp.RED, readLight(img(0, 255, 50, 40), w * 4, w, hh, box))
        assertEquals(Lamp.AMBER, readLight(img(1, 255, 180, 30), w * 4, w, hh, box))
        assertEquals(Lamp.GREEN, readLight(img(2, 40, 240, 180), w * 4, w, hh, box))
        assertNull(readLight(img(2, 255, 50, 40), w * 4, w, hh, box))
        assertNull(readLight(img(0, 30, 30, 30), w * 4, w, hh, box))
    }

    @Test fun `remvertraging tot de stopstreep`() {
        assertTrue(stopDecel(60.0, 14.0, 1.2) < 2.6); assertTrue(stopDecel(25.0, 14.0, 1.2) > 10)
        assertTrue(abs(stopDecel(1.0, 0.0, 1.2)) < 1e-9)
    }
}
