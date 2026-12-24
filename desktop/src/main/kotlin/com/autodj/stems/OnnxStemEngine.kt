package com.autodj.stems

import android.util.Log
import com.autodj.desktop.App
import com.autodj.desktop.Prefs
import com.autodj.desktop.Windows
import com.autodj.dj.stems.DemucsDsp
import com.autodj.dj.stems.StemEngine
import com.autodj.dj.stems.StemSession
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The desktop's separator: the full Demucs model on the graphics card, in a helper process of its
 * own. It holds about 1 GB (and 3 GB on the card), all given back the moment it closes, and a
 * graphics driver that hangs or crashes takes the helper with it, never the music.
 */
class OnnxStemEngine : StemEngine {
    override fun open(model: File): StemSession {
        val process = ProcessBuilder(command() + listOf("--stems", model.path, App.stemFiles.path)).start()
        thread(name = "stems-log", isDaemon = true) {
            process.errorStream.bufferedReader().useLines { lines -> lines.forEach { Log.i("AutoDJ", "stem helper: $it") } }
        }
        val pipe = Pipe(process.inputStream, process.outputStream)
        try {
            limit(process, 90) { pipe.answer() }
        } catch (e: Throwable) {
            process.destroyForcibly()
            throw e
        }
        return object : StemSession {
            private var chunks = 0

            override fun run(mix: FloatArray, spec: FloatArray): DemucsDsp.ChunkOutput = limit(process, 30) {
                val t0 = System.nanoTime()
                pipe.write(mix)
                pipe.write(spec)
                pipe.flush()
                pipe.answer()
                DemucsDsp.ChunkOutput(pipe.read(FREQ), pipe.read(TIME)).also {
                    // Chunks overlap by a quarter. The first ones also warm the card up, so a later one is timed.
                    if (chunks++ == 3) Prefs.stemSpeed = 0.75f * DemucsDsp.CHUNK / DemucsDsp.SAMPLE_RATE / ((System.nanoTime() - t0) * 1e-9f)
                }
            }

            override fun close() {
                // Its input ending is its cue to leave.
                runCatching { process.outputStream.close() }
                if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
            }
        }
    }

    /** This same program: its .exe once installed, or Java with these classes in development. */
    private fun command(): List<String> = System.getProperty("jpackage.app-path")?.let { listOf(it) } ?: listOf(
        File(System.getProperty("java.home"), "bin/java.exe").path, "-Xmx512m", "-XX:+UseSerialGC",
        "-cp", System.getProperty("java.class.path"), "com.autodj.desktop.MainKt",
    )

    /** [work], with the helper killed if it takes longer than [sec]: that ends the pipe, and so the wait. */
    private fun <T> limit(process: Process, sec: Long, work: () -> T): T {
        val done = java.util.concurrent.CountDownLatch(1)
        thread(name = "stems-limit", isDaemon = true) { if (!done.await(sec, TimeUnit.SECONDS)) process.destroyForcibly() }
        try {
            return work()
        } catch (e: EOFException) {
            throw IOException("the stem helper stopped", e)
        } finally {
            done.countDown()
        }
    }

    internal companion object {
        val FREQ = DemucsDsp.STEMS * 4 * DemucsDsp.BINS * DemucsDsp.CHUNK_FRAMES
        val TIME = DemucsDsp.STEMS * 2 * DemucsDsp.CHUNK
    }
}

/** The graphics card stems run on. Shared memory is no good: the model needs about 3 GB, all of it fast. */
object Gpu {
    private const val MIN_BYTES = 3_500_000_000L
    private val cards by lazy { runCatching { Windows.graphicsCards() }.onFailure { Log.w("AutoDJ", "graphics cards: $it") }.getOrDefault(emptyList()) }

    val best: Windows.Card? get() = cards.maxByOrNull { it.memory }
    val fits get() = (best?.memory ?: 0) >= MIN_BYTES

    /** "GTX 1650" for "NVIDIA GeForce GTX 1650". */
    val label get() = best?.name?.replace(Regex("""NVIDIA |GeForce |AMD |Radeon |Intel|\([RTM]+\) ?"""), "")?.trim().orEmpty()

    /** Why this PC can't; shown in Settings in place of the switch. */
    val why: String
        get() = "Off on this PC: it needs a graphics card with 4 GB of its own memory" +
            (best?.let { ", and the ${it.name} has ${"%.1f".format(it.memory / 1e9)} GB" } ?: "") + ". Mixes use EQ instead."
}

/** Floats between the app and its helper, little-endian, each answer led by a 1, or a 0 and what went wrong. */
internal class Pipe(input: InputStream, private val out: OutputStream) {
    private val input = DataInputStream(input)
    private val bytes = ByteBuffer.allocate(1 shl 18).order(ByteOrder.LITTLE_ENDIAN)
    private val floats = bytes.asFloatBuffer()

    fun write(x: FloatArray) {
        var at = 0
        while (at < x.size) {
            val n = minOf(floats.capacity(), x.size - at)
            floats.clear()
            floats.put(x, at, n)
            out.write(bytes.array(), 0, n * 4)
            at += n
        }
    }

    fun read(count: Int, into: FloatArray = FloatArray(count)): FloatArray {
        var at = 0
        while (at < count) {
            val n = minOf(floats.capacity(), count - at)
            input.readFully(bytes.array(), 0, n * 4)
            floats.clear()
            floats.get(into, at, n)
            at += n
        }
        return into
    }

    fun ok() { out.write(1); out.flush() }

    fun failed(why: String) {
        out.write(0)
        java.io.DataOutputStream(out).writeUTF(why.take(2000))
        out.flush()
    }

    fun answer() {
        when (input.read()) {
            1 -> Unit
            0 -> throw IOException(input.readUTF())
            else -> throw EOFException()
        }
    }

    fun flush() = out.flush()
}
