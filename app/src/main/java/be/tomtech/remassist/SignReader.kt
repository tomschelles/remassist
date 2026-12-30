package be.tomtech.remassist

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import be.tomtech.remassist.core.Sign
import be.tomtech.remassist.core.SignSeen
import be.tomtech.remassist.core.decodeSigns
import be.tomtech.remassist.core.readSign
import be.tomtech.remassist.core.sampleRgb
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Zoekt snelheidsborden in de strook rond de horizon en leest ze. Eigen modellen, alles op het toestel. */
class SignReader(context: Context) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val find = open(context, "sign_detect.onnx", 3)
    private val read = open(context, "sign_read.onnx", 1)
    private val findIn = ByteBuffer.allocateDirect(3 * W * H * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val pix = FloatArray(3 * W * H)
    private val readIn = ByteBuffer.allocateDirect(3 * C * C * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private fun open(context: Context, name: String, threads: Int): OrtSession = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(threads)
        env.createSession(context.assets.open(name).use { it.readBytes() }, o)
    }

    /** [horizon] = beeldrij van de horizon: borden staan er vooral boven. */
    fun read(rgba: ByteArray, rowStride: Int, w: Int, h: Int, centerX: Float, horizon: Float): List<SignSeen> {
        val x0 = (centerX - W / 2f).toInt().coerceIn(0, maxOf(0, w - W))
        val y0 = (horizon - H + 96).toInt().coerceIn(0, maxOf(0, h - H))
        // Op ware grootte, zodat verre borden leesbaar blijven.
        for (y in 0 until H) for (x in 0 until W) {
            val o = (y0 + y) * rowStride + (x0 + x) * 4; val i = y * W + x; val inside = x0 + x < w && y0 + y < h
            for (c in 0..2) pix[c * W * H + i] = (if (inside) (rgba[o + c].toInt() and 255).toFloat() else 114f)
        }
        findIn.rewind(); findIn.put(pix); findIn.rewind()
        val boxes = OnnxTensor.createTensor(env, findIn, longArrayOf(1, 3, H.toLong(), W.toLong())).use { t ->
            find.run(mapOf(find.inputNames.first() to t)).use { r -> decodeSigns(floats(r.get(0) as OnnxTensor), W / 8, H / 8, x0.toFloat(), y0.toFloat()) }
        }
        val seen = ArrayList<SignSeen>()
        for (b in boxes) {
            val s = maxOf(b.w, b.h) * 0.625f; val cy = (b.y1 + b.y2) / 2
            sampleRgb(rgba, rowStride, w, h, b.cx - s, cy - s, b.cx + s, cy + s, C, C) { x, y, c, v -> readIn.put(c * C * C + y * C + x, v) }
            readIn.rewind()
            OnnxTensor.createTensor(env, readIn, longArrayOf(1, 3, C.toLong(), C.toLong())).use { t ->
                read.run(mapOf(read.inputNames.first() to t)).use { r ->
                    readSign(floats(r.get("type").get() as OnnxTensor), floats(r.get("value").get() as OnnxTensor))?.let { (sign, score) ->
                        seen += SignSeen(sign, score, b)
                    }
                }
            }
        }
        return seen
    }

    private fun floats(t: OnnxTensor): FloatArray { val b = t.floatBuffer; return FloatArray(b.remaining()).also { b.get(it) } }

    override fun close() { find.close(); read.close() }

    private companion object { const val W = 720; const val H = 416; const val C = 48 }
}
