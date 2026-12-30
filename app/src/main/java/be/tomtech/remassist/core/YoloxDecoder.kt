package be.tomtech.remassist.core

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Kader in beeldpixels. [realWidth] = aangenomen echte breedte (m) voor dit type voertuig. */
data class Detection(
    val x1: Float, val y1: Float, val x2: Float, val y2: Float,
    val score: Float, val label: String, val realWidth: Double,
) {
    val w get() = x2 - x1
    val h get() = y2 - y1
    val cx get() = (x1 + x2) / 2
    fun iou(o: Detection): Float {
        val iw = min(x2, o.x2) - max(x1, o.x1)
        val ih = min(y2, o.y2) - max(y1, o.y1)
        if (iw <= 0 || ih <= 0) return 0f
        val i = iw * ih
        return i / (w * h + o.w * o.h - i)
    }
}

/** Zet de ruwe YOLOX-uitvoer ([n, 85], strides 8/16/32) om naar voertuigen. */
class YoloxDecoder(private val size: Int = 416, private val minScore: Float = 0.35f) {
    private class Cls(val id: Int, val label: String, val width: Double)
    private val classes = listOf(
        Cls(2, "auto", 1.80), Cls(3, "motor", 0.80), Cls(5, "bus", 2.50), Cls(7, "vrachtwagen", 2.45),
    )

    /** Verkeerslichten (9), stopborden (11) en treinen (6): zelfde uitvoer, lagere drempel want klein. */
    fun decodeClass(out: FloatArray, cls: Int, label: String, min: Float, scale: Float, offX: Float, offY: Float): List<Detection> {
        val found = ArrayList<Detection>(); var i = 0
        for (stride in intArrayOf(8, 16, 32)) {
            val n = size / stride
            for (gy in 0 until n) for (gx in 0 until n) {
                val o = i++ * 85
                val score = out[o + 4] * out[o + 5 + cls]
                if (score < min) continue
                val cx = (out[o] + gx) * stride; val cy = (out[o + 1] + gy) * stride
                val w = exp(out[o + 2]) * stride / 2; val h = exp(out[o + 3]) * stride / 2
                found += Detection((cx - w) * scale + offX, (cy - h) * scale + offY, (cx + w) * scale + offX, (cy + h) * scale + offY, score, label, 0.0)
            }
        }
        found.sortByDescending { it.score }
        val keep = ArrayList<Detection>()
        for (d in found) if (keep.none { it.iou(d) > 0.45f }) keep += d
        return keep
    }

    /** [scale] = beeldpixels per modelpixel, [offX]/[offY] = linkerbovenhoek van de uitsnede. */
    fun decode(out: FloatArray, scale: Float, offX: Float, offY: Float): List<Detection> {
        val found = ArrayList<Detection>()
        var i = 0
        for (stride in intArrayOf(8, 16, 32)) {
            val n = size / stride
            for (gy in 0 until n) for (gx in 0 until n) {
                val o = i++ * 85
                val obj = out[o + 4]
                if (obj < minScore) continue
                var best = classes[0]; var sum = 0f; var widthSum = 0.0
                for (c in classes) {
                    val p = out[o + 5 + c.id]
                    sum += p; widthSum += p * c.width
                    if (p > out[o + 5 + best.id]) best = c
                }
                val score = obj * out[o + 5 + best.id]
                if (score < minScore) continue
                val cx = (out[o] + gx) * stride; val cy = (out[o + 1] + gy) * stride
                val w = exp(out[o + 2]) * stride; val h = exp(out[o + 3]) * stride
                // Bij twijfel auto/vrachtwagen (bestelwagen) een gewogen breedte.
                val rw = if (best.id == 3) best.width else widthSum / sum
                found += Detection(
                    (cx - w / 2) * scale + offX, (cy - h / 2) * scale + offY,
                    (cx + w / 2) * scale + offX, (cy + h / 2) * scale + offY, score, best.label, rw,
                )
            }
        }
        found.sortByDescending { it.score }
        val keep = ArrayList<Detection>()
        for (d in found) if (keep.none { it.iou(d) > 0.45f }) keep += d
        return keep
    }
}
