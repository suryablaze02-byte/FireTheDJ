package com.autodj.desktop

import com.autodj.dj.stems.DemucsDsp
import com.autodj.stems.Gpu
import com.autodj.stems.OnnxStemEngine
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10

/** The app's own separator against the original Demucs: <model> then songs, each <song>.f32 (stereo) with its <song>.ref.f32 from PyTorch. */
fun main(args: Array<String>) {
    fun floats(f: File): FloatArray {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(b.remaining()).also { b.get(it) }
    }
    Windows.graphicsCards().forEach { println("card: ${it.name}, ${it.memory / 1_000_000} MB of its own") }
    println("fits: ${Gpu.fits}")
    var t = System.nanoTime()
    fun lap() = ((System.nanoTime() - t) / 1e9).also { t = System.nanoTime() }
    OnnxStemEngine().open(File(args[0])).use { session ->
        println("helper ready in %.1f s".format(lap()))
        for (song in args.drop(1)) {
            val x = floats(File("$song.f32"))
            val n = x.size / 2
            lap()
            val out = DemucsDsp.separate(FloatArray(n) { x[2 * it] }, FloatArray(n) { x[2 * it + 1] }, n, session::run)
            val sec = lap()
            println("${File(song).name}: %.0f s in %.1f s, %.1fx real time".format(n / 44100.0, sec, n / 44100.0 / sec))
            val ref = File("$song.ref.f32")
            // Nothing to compare with: its vocals are written out instead, mono.
            if (!ref.exists()) {
                val b = ByteBuffer.allocate(4 * n).order(ByteOrder.LITTLE_ENDIAN)
                for (k in 0 until n) b.putFloat((out[3][0][k] + out[3][1][k]) / 2)
                File("$song.vocals.f32").writeBytes(b.array())
                continue
            }
            val y = floats(ref)
            for (i in 0 until DemucsDsp.STEMS) {
                var sig = 0.0
                var err = 0.0
                for (c in 0..1) for (k in 0 until n) { val g = y[(i * 2 + c) * n + k].toDouble(); val d = out[i][c][k] - g; sig += g * g; err += d * d }
                println("  ${DemucsDsp.NAMES[i]}: %.0f dB from PyTorch's".format(10 * log10(sig / err)))
            }
        }
        lap()
    }
    println("helper closed in %.1f s".format(lap()))
}
