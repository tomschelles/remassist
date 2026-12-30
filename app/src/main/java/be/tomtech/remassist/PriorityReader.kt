package be.tomtech.remassist

import android.content.Context
import be.tomtech.remassist.core.Detection
import be.tomtech.remassist.core.Hazard
import be.tomtech.remassist.core.decodePriority

/** Zoekt stopborden, borden "voorrang van rechts" (B17) en overwegkruisen. Eigen model, alles op het toestel. */
class PriorityReader(context: Context, npu: Npu? = null) : AutoCloseable {
    private val model = Model(context, "prio_detect.onnx", 2, longArrayOf(1, 3, H.toLong(), W.toLong()), npu)
    private val input = model.buffer()
    private val cells = FloatArray(7 * (W / 8) * (H / 8))
    private val outputs = mapOf("cells" to cells)
    private val pix = FloatArray(3 * W * H)

    fun read(rgba: ByteArray, rowStride: Int, w: Int, h: Int, centerX: Float, horizon: Float): List<Pair<Hazard, Detection>> {
        val x0 = (centerX - W / 2f).toInt().coerceIn(0, maxOf(0, w - W))
        val y0 = (horizon - H + 96).toInt().coerceIn(0, maxOf(0, h - H))
        for (y in 0 until H) for (x in 0 until W) {
            val o = (y0 + y) * rowStride + (x0 + x) * 4; val i = y * W + x; val inside = x0 + x < w && y0 + y < h
            for (c in 0..2) pix[c * W * H + i] = if (inside) (rgba[o + c].toInt() and 255).toFloat() else 114f
        }
        input.rewind(); input.put(pix)
        model.run(input, outputs)
        return decodePriority(cells, W / 8, H / 8, x0.toFloat(), y0.toFloat())
    }

    override fun close() = model.close()

    private companion object { const val W = 720; const val H = 416 }
}
