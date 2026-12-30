package be.tomtech.remassist

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import be.tomtech.remassist.core.Detection
import be.tomtech.remassist.core.Preprocessor
import be.tomtech.remassist.core.RoadModel
import be.tomtech.remassist.core.YoloxDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Wat er in één beeld gevonden is. [road] = kans op wegdek per vakje van de uitsnede. */
class Scene(val vehicles: List<Detection>, val lights: List<Detection>, val stops: List<Detection>, val road: FloatArray, val colors: FloatArray)

/** YOLOX-tiny met een eigen uitgang voor het wegdek, via ONNX Runtime, op de processor. */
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
    private val road = FloatArray(RoadModel.N * RoadModel.N)
    private val pre = Preprocessor(size)
    private val decoder = YoloxDecoder(size)

    fun detect(rgba: ByteArray, rowStride: Int, cropX: Int, cropY: Int, crop: Int): Scene {
        pre.run(rgba, rowStride, cropX, cropY, crop, input)
        input.rewind()
        val shape = longArrayOf(1, 3, size.toLong(), size.toLong())
        OnnxTensor.createTensor(env, input, shape).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { result ->
                (result.get("output").get() as OnnxTensor).floatBuffer.get(output)
                (result.get("road").get() as OnnxTensor).floatBuffer.get(road)
            }
        }
        val s = crop.toFloat() / size; val x = cropX.toFloat(); val y = cropY.toFloat()
        return Scene(
            decoder.decode(output, s, x, y), decoder.decodeClass(output, 9, "licht", 0.3f, s, x, y),
            decoder.decodeClass(output, 11, "stop", 0.5f, s, x, y), road.copyOf(), pre.colors(size / RoadModel.N),
        )
    }

    override fun close() = session.close()
}
