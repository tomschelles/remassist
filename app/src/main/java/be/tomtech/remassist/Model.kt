package be.tomtech.remassist

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.system.Os
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * De NPU (Hexagon) van Snapdragon-toestellen, via ONNX Runtime QNN.
 * Crasht het opstarten van de NPU twee keer na elkaar, dan blijft ze uit tot de gebruiker ze weer aanzet.
 */
class Npu(context: Context, private val settings: Settings) : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "npu").apply { priority = Thread.MIN_PRIORITY } }
    val wanted: Boolean
    /** Per model waar het rekent en hoe snel, voor het scherm Instellingen. */
    val status = ConcurrentHashMap<String, String>()

    init {
        if (settings.npuTries >= 2) { settings.npu = false; settings.npuTries = 0; Log.w(TAG, "NPU uitgezet na mislukte starts") }
        wanted = settings.npu
        // Hier zoekt de NPU haar eigen deel van de software.
        if (wanted) try { Os.setenv("ADSP_LIBRARY_PATH", context.applicationInfo.nativeLibraryDir, true) } catch (e: Exception) { Log.w(TAG, "ADSP-pad", e) }
    }

    fun options(whole: Boolean): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
        if (whole) addConfigEntry("session.disable_cpu_ep_fallback", "1")
        addQnn(
            mapOf(
                "backend_path" to "libQnnHtp.so", "enable_htp_fp16_precision" to "1",
                "htp_performance_mode" to "sustained_high_performance", "htp_graph_finalization_optimization_mode" to "3",
            ),
        )
    }

    /** Voert het klaarzetten apart uit. De teller blijft enkel staan als de app daarbij crasht. */
    fun prepare(job: () -> Unit) {
        if (!worker.isShutdown) worker.execute {
            settings.npuTries += 1
            try { job() } finally { settings.npuTries = 0 }
        }
    }

    override fun close() = worker.shutdown()

    companion object { const val TAG = "RemAssist" }
}

/**
 * Eén model met vaste invoer. Start op de processor; intussen wordt de NPU klaargezet.
 * Pas als die op een echt beeld hetzelfde uitrekent, schakelt het model over. Faalt ze later, dan keert het terug.
 */
class Model(context: Context, name: String, threads: Int, private val shape: LongArray, private val npu: Npu?) : AutoCloseable {
    private val label = name
    private val env = OrtEnvironment.getEnvironment()
    private val bytes = context.assets.open(name).use { it.readBytes() }
    private val cpu = OrtSession.SessionOptions().use { o -> o.setIntraOpNumThreads(threads); env.createSession(bytes, o) }
    private val inputName = cpu.inputNames.first()
    private val size = shape.fold(1L) { a, b -> a * b }.toInt()
    @Volatile private var fast: OrtSession? = null
    @Volatile private var closed = false
    private var runs = 0
    private val lock = Any()
    val onNpu get() = fast != null

    fun buffer(): FloatBuffer = ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    /** Vult de arrays in [out] met de uitvoer van die naam. Altijd vanuit dezelfde thread oproepen. */
    fun run(input: FloatBuffer, out: Map<String, FloatArray>) {
        input.rewind()
        // Niet het allereerste beeld: dat is vaak nog zwart en zegt niets.
        if (runs < CHECK_AT && ++runs == CHECK_AT && npu?.wanted == true) {
            val sample = buffer().also { it.put(input); it.rewind() }; input.rewind()
            npu.prepare { prepare(sample, out.mapValues { it.value.size }) }
        }
        val s = fast
        if (s != null) {
            try { exec(s, input, out); return } catch (e: Exception) {
                Log.w(Npu.TAG, "$label: NPU valt weg, verder op de processor", e)
                fast = null; npu?.status?.set(label, "processor – NPU viel weg tijdens het rijden"); try { s.close() } catch (_: Exception) { }
                input.rewind()
            }
        }
        exec(cpu, input, out)
    }

    private fun exec(s: OrtSession, input: FloatBuffer, out: Map<String, FloatArray>) =
        OnnxTensor.createTensor(env, input, shape).use { t ->
            s.run(mapOf(inputName to t)).use { r -> for ((k, v) in out) (r.get(k).get() as OnnxTensor).floatBuffer.get(v) }
        }

    private fun prepare(sample: FloatBuffer, sizes: Map<String, Int>) = synchronized(lock) {
        if (closed) return@synchronized
        npu!!.status[label] = "wordt klaargezet"
        // Eerst volledig op de NPU; lukt dat niet, dan gedeeltelijk, als dat nog altijd sneller is.
        for (whole in listOf(true, false)) {
            var s: OrtSession? = null
            try {
                s = npu.options(whole).use { env.createSession(bytes, it) }
                val a = sizes.mapValues { FloatArray(it.value) }; val b = sizes.mapValues { FloatArray(it.value) }
                fun time(q: OrtSession, out: Map<String, FloatArray>) = (1..5).map {
                    sample.rewind(); val t = System.nanoTime(); exec(q, sample, out); (System.nanoTime() - t) / 1e6
                }.sorted()[2]
                val slow = time(cpu, a); val quick = time(s, b)
                val worst = sizes.keys.maxOf { difference(a.getValue(it), b.getValue(it)) }
                // In simulatie geeft de 16-bits afronding tot 4 % op alle ruwe getallen samen, en onder 1 % op de breedte van voertuigen.
                check(worst < 0.08) { "andere uitkomst dan de processor (%.3f)".format(worst) }
                check(quick < slow) { "niet sneller: %.0f ms tegen %.0f ms".format(quick, slow) }
                fast = s
                npu.status[label] = (if (whole) "NPU" else "deels NPU") + ", %.1f ms (processor %.1f ms)".format(quick, slow)
                Log.i(Npu.TAG, "$label: ${npu.status[label]}, afwijking $worst")
                return@synchronized
            } catch (e: Throwable) {
                // Geen Snapdragon, te oud, of een andere uitkomst: gewoon op de processor blijven.
                npu.status[label] = "processor – ${e.message?.take(160)}"
                Log.w(Npu.TAG, "$label: ${npu.status[label]}")
                try { s?.close() } catch (_: Exception) { }
            }
        }
    }

    override fun close() {
        closed = true
        synchronized(lock) { fast?.close(); fast = null; cpu.close() }
    }

    companion object {
        private const val CHECK_AT = 10

        /** Gemiddelde afwijking tegenover de gemiddelde grootte van de juiste uitkomst; oneindig bij NaN. */
        fun difference(good: FloatArray, test: FloatArray): Double {
            var d = 0.0; var m = 0.0
            for (i in good.indices) { d += abs(good[i] - test[i]); m += abs(good[i]) }
            return if (d.isNaN()) Double.POSITIVE_INFINITY else d / (m + 1e-3 * good.size)
        }
    }
}
