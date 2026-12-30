package be.tomtech.remassist

import android.content.Context
import be.tomtech.remassist.core.Detection
import be.tomtech.remassist.core.Preprocessor
import be.tomtech.remassist.core.RoadModel
import be.tomtech.remassist.core.YoloxDecoder

/** Wat er in één beeld gevonden is. [road] = kans op wegdek per vakje van de uitsnede. */
class Scene(val vehicles: List<Detection>, val lights: List<Detection>, val stops: List<Detection>, val road: FloatArray, val colors: FloatArray)

/** YOLOX-tiny met een eigen uitgang voor het wegdek, via ONNX Runtime, op de NPU of de processor. */
class Detector(context: Context, npu: Npu? = null) : AutoCloseable {
    private val size = 416
    private val model = Model(context, "yolox_tiny.onnx", 4, longArrayOf(1, 3, size.toLong(), size.toLong()), npu)
    private val input = model.buffer()
    val onNpu get() = model.onNpu
    private val output = FloatArray(3549 * 85)
    private val road = FloatArray(RoadModel.N * RoadModel.N)
    private val outputs = mapOf("output" to output, "road" to road)
    private val pre = Preprocessor(size)
    private val decoder = YoloxDecoder(size)

    fun detect(rgba: ByteArray, rowStride: Int, cropX: Int, cropY: Int, crop: Int): Scene {
        pre.run(rgba, rowStride, cropX, cropY, crop, input)
        model.run(input, outputs)
        val s = crop.toFloat() / size; val x = cropX.toFloat(); val y = cropY.toFloat()
        return Scene(
            decoder.decode(output, s, x, y), decoder.decodeClass(output, 9, "licht", 0.3f, s, x, y),
            decoder.decodeClass(output, 11, "stop", 0.5f, s, x, y), road.copyOf(), pre.colors(size / RoadModel.N),
        )
    }

    override fun close() = model.close()
}
