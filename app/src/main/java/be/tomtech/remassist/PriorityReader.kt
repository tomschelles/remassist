package be.tomtech.remassist

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import be.tomtech.remassist.core.Detection
import be.tomtech.remassist.core.Hazard
import be.tomtech.remassist.core.decodePriority
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Zoekt stopborden, borden "voorrang van rechts" (B17) en overwegkruisen. Eigen model, alles op het toestel. */
class PriorityReader(context: Context) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(2)
        env.createSession(context.assets.open("prio_detect.onnx").use { it.readBytes() }, o)
    }
    private val input = ByteBuffer.allocateDirect(3 * W * H * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val pix = FloatArray(3 * W * H)

    fun read(rgba: ByteArray, rowStride: Int, w: Int, h: Int, centerX: Float, horizon: Float): List<Pair<Hazard, Detection>> {
        val x0 = (centerX - W / 2f).toInt().coerceIn(0, maxOf(0, w - W))
        val y0 = (horizon - H + 96).toInt().coerceIn(0, maxOf(0, h - H))
        for (y in 0 until H) for (x in 0 until W) {
            val o = (y0 + y) * rowStride + (x0 + x) * 4; val i = y * W + x; val inside = x0 + x < w && y0 + y < h
            for (c in 0..2) pix[c * W * H + i] = if (inside) (rgba[o + c].toInt() and 255).toFloat() else 114f
        }
        input.rewind(); input.put(pix); input.rewind()
        return OnnxTensor.createTensor(env, input, longArrayOf(1, 3, H.toLong(), W.toLong())).use { t ->
            session.run(mapOf("image" to t)).use { r ->
                val b = (r.get(0) as OnnxTensor).floatBuffer
                decodePriority(FloatArray(b.remaining()).also { b.get(it) }, W / 8, H / 8, x0.toFloat(), y0.toFloat())
            }
        }
    }

    override fun close() = session.close()

    private companion object { const val W = 720; const val H = 416 }
}
