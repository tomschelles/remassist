package be.tomtech.remassist.core

/** Neemt een rechthoek uit een RGBA-beeld en schaalt die bilineair; buiten het beeld is het grijs. */
fun sampleRgb(
    rgba: ByteArray, rowStride: Int, w: Int, h: Int,
    x0: Float, y0: Float, x1: Float, y1: Float, outW: Int, outH: Int,
    put: (x: Int, y: Int, channel: Int, value: Float) -> Unit,
) {
    val sx = (x1 - x0) / outW; val sy = (y1 - y0) / outH
    for (y in 0 until outH) {
        val fy = y0 + (y + 0.5f) * sy - 0.5f
        for (x in 0 until outW) {
            val fx = x0 + (x + 0.5f) * sx - 0.5f
            if (fx < 0 || fy < 0 || fx >= w - 1 || fy >= h - 1) {
                for (c in 0..2) put(x, y, c, 114f)
                continue
            }
            val ix = fx.toInt(); val iy = fy.toInt(); val ax = fx - ix; val ay = fy - iy
            val o = iy * rowStride + ix * 4
            for (c in 0..2) {
                fun p(i: Int) = (rgba[i + c].toInt() and 255).toFloat()
                val t = p(o) + (p(o + 4) - p(o)) * ax
                val b = p(o + rowStride) + (p(o + rowStride + 4) - p(o + rowStride)) * ax
                put(x, y, c, t + (b - t) * ay)
            }
        }
    }
}

/** Zet de uitvoer van het leesmodel (10 plaatsen x 37 tekens) om naar tekst; null bij twijfel. */
fun decodePlate(out: FloatArray, minScore: Float = 0.6f): String? {
    val sb = StringBuilder()
    for (slot in 0 until out.size / ALPHABET.length) {
        var best = 0
        for (i in ALPHABET.indices) if (out[slot * ALPHABET.length + i] > out[slot * ALPHABET.length + best]) best = i
        if (out[slot * ALPHABET.length + best] < minScore) return null
        sb.append(ALPHABET[best])
    }
    return sb.toString().trimEnd('_').takeIf { it.length in 4..9 && '_' !in it }
}

private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ_"
private val belgian = Regex("([1-9])([A-Z]{3})(\\d{3})")

fun formatPlate(s: String) = belgian.matchEntire(s)?.destructured?.let { (a, b, c) -> "$a-$b-$c" } ?: s

/**
 * Toont een plaat pas als twee van de laatste vijf lezingen gelijk zijn.
 * Houdt enkel de plaat van de huidige voorligger bij, in het geheugen; er wordt niets bewaard.
 */
class PlateVote {
    private var track = -1
    private val reads = ArrayDeque<String>()
    var plate: String? = null; private set

    /** Oproepen bij elk beeld: bij een andere of geen voorligger verdwijnt de plaat meteen. */
    fun follow(trackId: Int?) {
        if (trackId != track) { track = trackId ?: -1; reads.clear(); plate = null }
    }

    fun add(read: String?) {
        if (read == null) return
        reads.addLast(read)
        if (reads.size > 5) reads.removeFirst()
        reads.groupingBy { it }.eachCount().maxByOrNull { it.value }?.let { if (it.value >= 2) plate = formatPlate(it.key) }
    }
}
