package be.tomtech.remassist

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.Base64
import android.util.Log
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import be.tomtech.remassist.core.Detection
import be.tomtech.remassist.core.Hazard
import be.tomtech.remassist.core.Level
import be.tomtech.remassist.core.Limit
import be.tomtech.remassist.core.Notice
import be.tomtech.remassist.core.RoadFit
import be.tomtech.remassist.core.RoadModel
import be.tomtech.remassist.core.RoadRow
import be.tomtech.remassist.core.Sign
import be.tomtech.remassist.core.SignType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** Draait de modellen op het toestel zelf, op een foto met een verzonnen Belgische plaat. */
@RunWith(AndroidJUnit4::class)
class ModelTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private fun bitmap(name: String) = inst.context.assets.open(name).use { BitmapFactory.decodeStream(it) }
    private fun bytes(b: Bitmap) = ByteBuffer.allocate(b.byteCount).also { b.copyPixelsToBuffer(it) }.array()
    private val bmp = inst.context.assets.open("wagen.png").use { BitmapFactory.decodeStream(it) }
    private val px = ByteBuffer.allocate(bmp.byteCount).also { bmp.copyPixelsToBuffer(it) }.array()

    @Test fun wagenEnPlaat() {
        val side = minOf(bmp.width, bmp.height)
        val cars = Detector(inst.targetContext).use { it.detect(px, bmp.rowBytes, (bmp.width - side) / 2, 0, side).vehicles }
        assertTrue("geen auto gevonden: $cars", cars.any { it.label == "auto" })
        val car = Detection(25f, 30f, 540f, 330f, 0.9f, "auto", 1.8)
        assertEquals("1DZP728", PlateReader(inst.targetContext).use { it.read(px, bmp.rowBytes, bmp.width, bmp.height, car) })
    }

    @Test fun borden() {
        val b = bitmap("borden.png")
        val seen = SignReader(inst.targetContext).use { it.read(bytes(b), b.rowBytes, b.width, b.height, b.width / 2f, b.height - 96f) }
        assertEquals(setOf(Sign(SignType.C43, 70), Sign(SignType.ZONE, 30), Sign(SignType.F1)), seen.map { it.sign }.toSet())
    }

    /** Nagetekende borden op een echte foto, en het wegdek met een wagen erop. */
    @Test fun wegEnVoorrang() {
        val b = bitmap("voorrang.png"); val a = bytes(b)
        val found = PriorityReader(inst.targetContext).use { it.read(a, b.rowBytes, b.width, b.height, b.width / 2f, 320f) }.map { it.first }.toSet()
        assertEquals(setOf(Hazard.STOP, Hazard.RIGHT, Hazard.CROSSING), found)
        val seen = Detector(inst.targetContext).use { it.detect(a, b.rowBytes, (b.width - b.height) / 2, 0, b.height) }
        val n = RoadModel.N
        assertTrue("onderaan ligt de weg", seen.road[(n - 6) * n + n / 2] > 0.5f)
        assertTrue("bovenaan is lucht", seen.road[6 * n + n / 2] < 0.5f)
    }

    /** Zonder NPU (emulator) moet alles gewoon op de processor blijven werken. */
    @Test fun zonderNpu() {
        val settings = Settings(inst.targetContext); settings.npu = true
        Npu(inst.targetContext, settings).use { npu ->
            Detector(inst.targetContext, npu).use { d ->
                repeat(12) { assertTrue(d.detect(px, bmp.rowBytes, 0, 0, minOf(bmp.width, bmp.height)).road.any { p -> p > 0f }) }
                Thread.sleep(3000)
                assertEquals(false, d.onNpu)
            }
        }
        assertEquals(0, settings.npuTries)
        assertTrue(Model.difference(floatArrayOf(1f, 2f), floatArrayOf(1f, Float.NaN)) > 1)
    }

    /** Tekent het scherm in enkele situaties; de afbeelding komt in het testlogboek. */
    @Test fun schermen() {
        val cases = listOf(
            Limit(50, Sign(SignType.F1), true) to null, Limit(30, Sign(SignType.ZONE, 30), true) to null,
            Limit(70, null, false) to null, Limit(70, null, true) to Sign(SignType.F3),
            Limit(120, Sign(SignType.F5), true) to null, Limit(20, Sign(SignType.F12A), true) to null,
        )
        val notices = listOf(
            listOf(Notice(Hazard.RED_LIGHT, 40.0)), listOf(Notice(Hazard.STOP, 25.0)), listOf(Notice(Hazard.RIGHT, null)),
            listOf(Notice(Hazard.CROSSING_RED, 30.0)), listOf(Notice(Hazard.CROSSING, 60.0), Notice(Hazard.AMBER_LIGHT, 60.0)), emptyList(),
        )
        val road = (0..20).map { RoadRow(585f - it * 8, 360f - (620 - it * 31), 360f + (260 - it * 11)) }
        val d = inst.targetContext.resources.displayMetrics.density
        val w = (412 * d).toInt(); val h = (800 * d).toInt()
        val out = Bitmap.createBitmap(w * 3, h * 2, Bitmap.Config.ARGB_8888)
        inst.runOnMainSync {
            cases.forEachIndexed { i, (l, passed) ->
                val v = OverlayView(inst.targetContext)
                v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                v.layout(0, 0, w, h)
                v.show(Hud(null, Level.NONE, 15.0, 720, 1280, 360f, 416f, 15.0, null, l, passed, road, RoadFit(0.0, 0.004, -4.0, 1.8), 1777.0, notices[i], if (i == 0) Hazard.RED_LIGHT else if (i == 3) Hazard.CROSSING_RED else null))
                val c = Canvas(out); c.translate((i % 3) * w.toFloat(), (i / 3) * h.toFloat()); c.clipRect(0, 0, w, h); c.drawColor(0xFF405060.toInt()); v.draw(c)
            }
        }
        val s = Bitmap.createScaledBitmap(out, 1236, 1600, true)
        val png = ByteArrayOutputStream().also { s.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        Base64.encodeToString(png, Base64.NO_WRAP).chunked(3000).forEach { Log.i("HUDJPG", it) }
    }
}
