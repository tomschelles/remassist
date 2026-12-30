package be.tomtech.remassist

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import be.tomtech.remassist.core.Level
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Vooraf klaargezette pieptonen, zodat er geen vertraging op het alarm zit. Volgt het alarmvolume. */
class Alarm {
    private val rate = 48000
    private val caution = build(880.0, listOf(120 to 80, 120 to 0))
    private val critical = build(1760.0, List(6) { 90 to 50 })
    private val notice = build(620.0, listOf(220 to 0))
    private var last = Level.NONE
    private var lastPlayed = 0L

    private fun build(freq: Double, pattern: List<Pair<Int, Int>>): AudioTrack {
        val pcm = ArrayList<Short>()
        for ((on, off) in pattern) {
            val n = rate * on / 1000
            for (i in 0 until n) {
                val env = min(1.0, min(i, n - i) / 200.0)
                val s = sin(2 * PI * freq * i / rate) + 0.4 * sin(6 * PI * freq * i / rate)
                pcm.add((s / 1.4 * env * 32000).toInt().toShort())
            }
            repeat(rate * off / 1000) { pcm.add(0) }
        }
        val data = pcm.toShortArray()
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(data.size * 2)
            .build().apply { write(data, 0, data.size) }
    }

    /** Oproepen bij elk beeld, altijd vanuit dezelfde thread. */
    fun update(level: Level, now: Long) {
        val repeatAfter = if (level == Level.CRITICAL) 900_000_000L else Long.MAX_VALUE
        if (level > last || (level == last && now - lastPlayed > repeatAfter)) {
            // Niet opnieuw piepen als "let op" kort wegviel.
            if (level == Level.CRITICAL || (level == Level.CAUTION && now - lastPlayed > 2_500_000_000L)) {
                play(level); lastPlayed = now
            }
        }
        last = level
    }

    fun play(level: Level) {
        val t = if (level == Level.CRITICAL) critical else caution
        if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop()
        t.reloadStaticData()
        t.play()
    }

    /** Zachte enkele toon voor een licht of bord; nooit door een remalarm heen. */
    fun playNotice() {
        if (last >= Level.CAUTION) return
        if (notice.playState == AudioTrack.PLAYSTATE_PLAYING) notice.stop()
        notice.reloadStaticData(); notice.play()
    }

    fun release() { notice.release(); caution.release(); critical.release() }
}
