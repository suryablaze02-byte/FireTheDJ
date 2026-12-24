package com.autodj.analysis

import android.content.Context
import android.net.Uri
import com.autodj.desktop.AudioFile
import java.io.IOException
import java.util.concurrent.Semaphore
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The Windows decoder, on FFmpeg: the same answers as the phone's, from [AudioFile]. */
object PcmDecoder {
    private const val TARGET_RATE = 11025.0

    /** Longer files (whole albums, DJ mixes) aren't mixable songs, and would fill the memory. */
    const val MAX_SEC = 20 * 60

    private val decodes = Semaphore(4)

    class Pcm(val samples: FloatArray, val sampleRate: Double) {
        val durationSec get() = samples.size / sampleRate
    }

    class Stereo(val left: FloatArray, val right: FloatArray, val sampleRate: Int, val startSec: Double, val channels: Int) {
        val frames get() = left.size
    }

    class TooLong(sec: Long) : IllegalStateException("Longer than ${MAX_SEC / 60} minutes (${sec / 60} min), too long to mix")

    class StoppedShort(reachedSec: Double, statedSec: Double, why: String?) : IOException(
        "The audio stopped at ${reachedSec.toInt()} s" + (if (statedSec > 0) " of ${statedSec.toInt()} s" else "") + (why?.let { " ($it)" } ?: ""),
    )

    /** The whole song, mono, box-averaged down to about 11 kHz exactly as on the phone. */
    fun decodeMono(context: Context, uri: Uri): Pcm = limited {
        AudioFile(uri).use { f ->
            if (f.durationSec > MAX_SEC) throw TooLong(f.durationSec.toLong())
            val factor = max(1, (f.rate / TARGET_RATE).roundToInt())
            var out = FloatArray((f.durationSec * f.rate / factor).toInt() + 4096)
            var n = 0
            var acc = 0f
            var count = 0
            while (true) {
                val b = f.read() ?: break
                for (i in b.indices step 2) {
                    acc += (b[i] + b[i + 1]) / 65536f
                    if (++count == factor) {
                        if (n == out.size) out = out.copyOf(n + n / 2)
                        out[n++] = acc / factor
                        acc = 0f
                        count = 0
                    }
                }
                if (f.timeSec > MAX_SEC) throw TooLong(f.timeSec.toLong())
            }
            f.failure?.let { throw StoppedShort(f.timeSec, f.durationSec, it) }
            if (n == 0) error("No sound in this file")
            Pcm(if (n == out.size) out else out.copyOf(n), f.rate.toDouble() / factor)
        }
    }

    /** [fromSec]..[toSec] at the decks' own rate, so stems line up with them to the sample. */
    fun decodeStereo(context: Context, uri: Uri, fromSec: Double, toSec: Double): Stereo = limited {
        AudioFile(uri, com.autodj.desktop.Mixer.RATE).use { f ->
            f.seek(fromSec)
            val room = ((toSec - fromSec) * f.rate).toInt()
            val l = FloatArray(room)
            val r = FloatArray(room)
            var n = 0
            var start = fromSec
            while (n < room) {
                val b = f.read() ?: break
                if (n == 0) start = f.timeSec - b.size / 2 / f.rate.toDouble()
                val k = min(b.size / 2, room - n)
                for (i in 0 until k) { l[n + i] = b[2 * i] / 32768f; r[n + i] = b[2 * i + 1] / 32768f }
                n += k
            }
            f.failure?.let { throw StoppedShort(f.timeSec, f.durationSec, it) }
            if (n == 0) error("Nothing decoded between ${fromSec.toInt()} and ${toSec.toInt()} s")
            Stereo(l.copyOf(n), r.copyOf(n), f.rate, start, f.channels)
        }
    }

    /** At most four decodes at once; one that stops short is tried once more, from a fresh connection. */
    private fun <T> limited(decode: () -> T): T {
        decodes.acquire()
        try {
            return try { decode() } catch (e: StoppedShort) { decode() }
        } finally {
            decodes.release()
        }
    }
}
