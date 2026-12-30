package be.tomtech.remassist.core

import java.nio.FloatBuffer

/** Schaalt een vierkante uitsnede van een RGBA-beeld naar [size]² en zet ze om naar BGR, kanaal per kanaal. */
class Preprocessor(private val size: Int = 416) {
    private val x0 = IntArray(size); private val fx = FloatArray(size)
    private val buf = FloatArray(3 * size * size)

    /** Gemiddelde kleur (R, G, B) per vakje van [cell] pixels van het laatst verwerkte beeld. */
    fun colors(cell: Int): FloatArray {
        val m = size / cell; val out = FloatArray(m * m * 3); val k = 1f / (cell * cell)
        for (y in 0 until m * cell) for (x in 0 until m * cell) {
            val o = (y / cell * m + x / cell) * 3; val i = y * size + x
            for (c in 0..2) out[o + 2 - c] += buf[c * size * size + i] * k
        }
        return out
    }

    fun run(rgba: ByteArray, rowStride: Int, cropX: Int, cropY: Int, crop: Int, out: FloatBuffer) {
        val s = crop.toFloat() / size; val n = size * size
        for (i in 0 until size) {
            val p = ((i + 0.5f) * s - 0.5f).coerceIn(0f, crop - 1.001f)
            x0[i] = p.toInt(); fx[i] = p - p.toInt()
        }
        for (y in 0 until size) {
            val r0 = (cropY + x0[y]) * rowStride + cropX * 4; val r1 = r0 + rowStride; val wy = fx[y]
            for (x in 0 until size) {
                val a = x0[x] * 4; val wx = fx[x]; val o = y * size + x
                for (c in 0..2) {
                    val k = 2 - c // kanaal 0 = blauw
                    val t0 = rgba[r0 + a + k].toInt() and 255; val t1 = rgba[r0 + a + 4 + k].toInt() and 255
                    val b0 = rgba[r1 + a + k].toInt() and 255; val b1 = rgba[r1 + a + 4 + k].toInt() and 255
                    val t = t0 + (t1 - t0) * wx; val b = b0 + (b1 - b0) * wx
                    buf[c * n + o] = t + (b - t) * wy
                }
            }
        }
        // In één keer: per getal in de buffer schrijven is veel trager.
        out.rewind(); out.put(buf)
    }
}
