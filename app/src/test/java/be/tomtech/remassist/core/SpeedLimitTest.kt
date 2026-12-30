package be.tomtech.remassist.core

import be.tomtech.remassist.core.SignType.*
import org.junit.Assert.*
import org.junit.Test

class SpeedLimitTest {
    private val s = SpeedLimit(); private var t = 1_000_000_000L
    private fun see(type: SignType, v: Int? = null, wait: Double = 10.0) { t += (wait * 1e9).toLong(); s.onSign(t, Sign(type, v)) }
    private fun drive(m: Double, v: Double = 14.0) { var d = 0.0; while (d < m) { s.drive(0.07, v, 0.0); d += 0.07 * v } }
    private fun turn() = repeat(60) { s.drive(0.07, 6.0, 0.4) }
    private val now get() = s.current()?.kmh

    @Test fun `zonder borden weten we niets`() = assertNull(now)

    @Test fun `bebouwde kom en einde`() { see(F1); assertEquals(50, now); see(F3); assertEquals(70, now) }

    @Test fun `gewest bepaalt de algemene limiet`() {
        s.region = Region.WALLONIE; see(F3); assertEquals(90, now)
        s.region = Region.BRUSSEL; see(F1); assertEquals(30, now)
    }

    @Test fun `zone blijft gelden na afslaan, tot einde zone`() {
        see(F1); see(ZONE, 30); assertEquals(30, now); drive(3000.0); turn(); assertEquals(30, now)
        see(ENDZONE, 30); assertEquals(50, now)
    }

    @Test fun `C43 vervalt na afslaan, met C45 of bij een nieuw bord`() {
        see(F3); see(C43, 50); assertEquals(50, now); turn(); assertEquals(70, now)
        see(C43, 50); see(C45, 50); assertEquals(70, now)
        see(C43, 90); see(C43, 70); assertEquals(70, now)
        see(C43, 50); see(C46); assertEquals(70, now)
    }

    @Test fun `C43 wordt onzeker zonder herhaling`() {
        see(F3); see(C43, 50); drive(500.0); assertTrue(s.current()!!.sure)
        drive(1000.0); assertFalse(s.current()!!.sure); assertEquals(50, now)
        see(C43, 50); assertTrue(s.current()!!.sure)
        drive(4000.0); assertEquals(70, now)
    }

    @Test fun `C43 in zone 30 en daarna terug naar de zone`() { see(ZONE, 30); see(C43, 50); assertEquals(50, now); turn(); assertEquals(30, now) }

    @Test fun `C43 aan dezelfde paal als bebouwde kom geldt overal in de kom`() {
        see(C43, 30); see(F1, wait = 0.3); assertEquals(30, now); turn(); drive(2000.0); assertEquals(30, now)
        see(F3); assertEquals(70, now)
        see(F1); see(C43, 30, wait = 0.3); turn(); assertEquals(30, now)
    }

    @Test fun `autosnelweg, woonerf en fietsstraat`() {
        see(F5); assertEquals(120, now); see(C43, 100); assertEquals(100, now); see(F7); assertEquals(70, now)
        see(F1); see(F12A); assertEquals(20, now); see(F12B); assertEquals(50, now)
        see(F111); assertEquals(30, now); see(F113); assertEquals(50, now)
    }

    @Test fun `flauwe bocht op hoge snelheid is geen afslag`() {
        see(F3); see(C43, 50); repeat(200) { s.drive(0.07, 20.0, 0.15) }; assertEquals(50, now)
    }

    @Test fun `losse treffers op andere plaatsen geven geen bord`() {
        fun got(n: Int = 8, place: (Int) -> Float) = SignVote().let { v -> (0 until n).sumOf { i ->
            val x = place(i); val p = 40f + 2 * i
            v.add(1_000_000_000L + i * 150_000_000L, listOf(SignSeen(Sign(SignType.ENDZONE), 0.95f, Detection(x, 300f, x + p, 300f + p, 0.9f, "", 0.0)))).size
        } }
        assertEquals(0, got { (it * 263 % 600).toFloat() })
        assertEquals(1, got { 400f + 12 * it })
        assertEquals("te kort in beeld", 0, got(5) { 400f + 12 * it })
    }

    private fun seen(type: SignType, v: Int?, px: Float, score: Float = 0.9f) = SignSeen(Sign(type, v), score, Detection(0f, 0f, px, px, score, "", 0.0))

    @Test fun `bord pas na meerdere lezingen, en een misleesbeurt wint niet`() {
        val v = SignVote(); var t = 1_000_000_000L; val got = ArrayList<Sign>()
        fun f(vararg x: SignSeen) { t += 130_000_000L; got += v.add(t, x.toList()) }
        f(seen(C43, 70, 40f)); f(seen(C43, 70, 42f)); assertTrue(got.isEmpty())
        f(seen(C43, 70, 45f)); assertEquals(listOf(Sign(C43, 70)), got)
        f(seen(C43, 70, 50f)); f(seen(C43, 70, 60f)); assertEquals(1, got.size)
        t += 5_000_000_000L; got.clear()
        f(seen(C43, 50, 25f)); f(seen(C43, 60, 25f)); f(seen(C43, 50, 27f)); f(seen(C43, 60, 27f)); f(seen(C43, 60, 27f)); assertTrue("$got", got.isEmpty())
        f(seen(C43, 50, 40f)); f(seen(C43, 50, 45f)); f(seen(C43, 50, 50f)); f(seen(C43, 50, 60f)); assertEquals(listOf(Sign(C43, 50)), got)
    }
}
