package be.tomtech.remassist

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import be.tomtech.remassist.core.Detection
import be.tomtech.remassist.core.decodePlate
import be.tomtech.remassist.core.sampleRgb
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Zoekt en leest de nummerplaat op één voertuig. Alles op het toestel, niets wordt bewaard. */
class PlateReader(context: Context) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val find = open(context, "plate_detect.onnx")
    private val read = open(context, "plate_ocr.onnx")
    private val findIn = ByteBuffer.allocateDirect(3 * S * S * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val readIn = ByteBuffer.allocateDirect(OW * OH * 3).order(ByteOrder.nativeOrder())

    private fun open(context: Context, name: String): OrtSession = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(2)
        env.createSession(context.assets.open(name).use { it.readBytes() }, o)
    }

    fun read(rgba: ByteArray, rowStride: Int, w: Int, h: Int, car: Detection): String? {
        // Vierkant rond het voertuig, zodat de verhoudingen kloppen.
        val side = maxOf(car.w, car.h) * 1.1f
        val x0 = car.cx - side / 2; val y0 = (car.y1 + car.y2) / 2 - side / 2
        sampleRgb(rgba, rowStride, w, h, x0, y0, x0 + side, y0 + side, S, S) { x, y, c, v -> findIn.put(c * S * S + y * S + x, v / 255f) }
        findIn.rewind()
        var best: FloatArray? = null
        OnnxTensor.createTensor(env, findIn, longArrayOf(1, 3, S.toLong(), S.toLong())).use { t ->
            find.run(mapOf(find.inputNames.first() to t)).use { r ->
                // Rijen van 7: beeld, x1, y1, x2, y2, klasse, score
                val b = (r.get(0) as OnnxTensor).floatBuffer
                val rows = FloatArray(b.remaining()).also { b.get(it) }
                for (i in 0 until rows.size / 7) {
                    val row = rows.copyOfRange(i * 7, i * 7 + 7)
                    if (row[6] > 0.4f && row[6] > (best?.get(6) ?: 0f)) best = row
                }
            }
        }
        val p = best ?: return null
        val k = side / S; val e = 0.03f * (p[3] - p[1]) * k
        // Te kleine platen worden vaak fout gelezen: dan liever niets tonen.
        if ((p[3] - p[1]) * k < MIN_WIDTH) return null
        sampleRgb(rgba, rowStride, w, h, x0 + p[1] * k - e, y0 + p[2] * k - e, x0 + p[3] * k + e, y0 + p[4] * k + e, OW, OH) { x, y, c, v ->
            readIn.put((y * OW + x) * 3 + c, (v + 0.5f).toInt().toByte())
        }
        readIn.rewind()
        OnnxTensor.createTensor(env, readIn, longArrayOf(1, OH.toLong(), OW.toLong(), 3), OnnxJavaType.UINT8).use { t ->
            read.run(mapOf(read.inputNames.first() to t), setOf("plate")).use { r ->
                val b = (r.get(0) as OnnxTensor).floatBuffer
                return decodePlate(FloatArray(b.remaining()).also { b.get(it) })
            }
        }
    }

    override fun close() { find.close(); read.close() }

    private companion object {
        const val S = 256
        const val OW = 128
        const val OH = 64
        const val MIN_WIDTH = 55f
    }
}
