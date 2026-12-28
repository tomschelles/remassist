package be.tomtech.remassist

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import be.tomtech.remassist.core.Detection
import be.tomtech.remassist.core.Preprocessor
import be.tomtech.remassist.core.YoloxDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** YOLOX-tiny via ONNX Runtime, op de processor. */
class Detector(context: Context) : AutoCloseable {
    private val size = 416
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(4)
        env.createSession(context.assets.open("yolox_tiny.onnx").use { it.readBytes() }, o)
    }
    private val inputName = session.inputNames.first()
    private val input: FloatBuffer =
        ByteBuffer.allocateDirect(3 * size * size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val output = FloatArray(3549 * 85)
    private val pre = Preprocessor(size)
    private val decoder = YoloxDecoder(size)

    fun detect(rgba: ByteArray, rowStride: Int, cropX: Int, cropY: Int, crop: Int): List<Detection> {
        pre.run(rgba, rowStride, cropX, cropY, crop, input)
        input.rewind()
        val shape = longArrayOf(1, 3, size.toLong(), size.toLong())
        OnnxTensor.createTensor(env, input, shape).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { result ->
                (result.get(0) as OnnxTensor).floatBuffer.get(output)
            }
        }
        return decoder.decode(output, crop.toFloat() / size, cropX.toFloat(), cropY.toFloat())
    }

    override fun close() = session.close()
}
