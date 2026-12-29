package be.tomtech.remassist

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import be.tomtech.remassist.core.Detection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer

/** Draait de modellen op het toestel zelf, op een foto met een verzonnen Belgische plaat. */
@RunWith(AndroidJUnit4::class)
class ModelTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val bmp = inst.context.assets.open("wagen.png").use { BitmapFactory.decodeStream(it) }
    private val px = ByteBuffer.allocate(bmp.byteCount).also { bmp.copyPixelsToBuffer(it) }.array()

    @Test fun wagenEnPlaat() {
        val side = minOf(bmp.width, bmp.height)
        val cars = Detector(inst.targetContext).use { it.detect(px, bmp.rowBytes, (bmp.width - side) / 2, 0, side) }
        assertTrue("geen auto gevonden: $cars", cars.any { it.label == "auto" })
        val car = Detection(25f, 30f, 540f, 330f, 0.9f, "auto", 1.8)
        assertEquals("1DZP728", PlateReader(inst.targetContext).use { it.read(px, bmp.rowBytes, bmp.width, bmp.height, car) })
    }
}
