package com.autodj.lab

import com.autodj.analysis.AudioFeatures
import com.autodj.analysis.Genres
import com.autodj.lyrics.LyricWord
import com.autodj.lyrics.TimedLyrics
import com.autodj.lyrics.WordKey
import com.autodj.model.TrackInfo
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Two songs made in code, with every beat, line and drop exactly where the plan says, so a move can be
 * judged without wondering whether a real song was measured right. A (120 BPM) has a big section at bar
 * 25 and is sung from bar 33; B (122 BPM) sings the same word as its pickup and kicks in at bar 17.
 * The band sits at the sides and the voice in the middle, as in a real mix.
 */
class LabLoops(private val dir: File) {
    class Song(val track: TrackInfo, val lyrics: TimedLyrics)

    private enum class Bar { INTRO, MAIN, SUNG, PICKUP }

    fun a() = song("lab-a.wav", "Loop A", 120.0, 110.0, hook = 24) { if (it < 8) Bar.INTRO else if (it in 32..47) Bar.SUNG else Bar.MAIN }
    fun b() = song("lab-b.wav", "Loop B", 122.0, 110.0, hook = 16) { if (it < 15) Bar.INTRO else if (it == 15) Bar.PICKUP else Bar.MAIN }

    /** Blocking: writes the files. */
    fun make() {
        dir.mkdirs()
        listOf(a(), b()).forEach { write(it.track) }
    }

    fun delete() { dir.deleteRecursively() }

    private fun kindOf(t: TrackInfo): (Int) -> Bar = { bar ->
        when {
            t.vocalness[bar] > 0.5f -> Bar.SUNG
            t.title == "Loop B" && bar == 15 -> Bar.PICKUP
            t.barEnergy[bar] < 0.7f -> Bar.INTRO
            else -> Bar.MAIN
        }
    }

    private fun song(file: String, title: String, bpm: Double, root: Double, hook: Int, kind: (Int) -> Bar): Song {
        val barSec = 240 / bpm
        val beat = 60 / bpm
        val words = (0 until BARS).flatMap { bar ->
            val at = bar * barSec
            when (kind(bar)) {
                Bar.SUNG -> LINE.mapIndexed { i, w -> word(w, at + i * beat, beat, i == 0, i == LINE.lastIndex, bar) }
                Bar.PICKUP -> listOf(word(LINE[0], at + 2 * beat, beat, true, true, bar))
                else -> emptyList()
            }
        }
        val track = TrackInfo(
            uri = File(dir, file).toURI().toString().replace("file:/", "file:///").replace("file:////", "file:///"),
            title = title, artist = title, genre = Genres.HOUSE, genreFamily = Genres.HOUSE, genreConfidence = 1f, genreSource = "made",
            durationSec = BARS * barSec, bpm = bpm, downbeatSec = 0.0, phraseOffsetBars = 0,
            barEnergy = FloatArray(BARS) { if (kind(it) == Bar.INTRO || kind(it) == Bar.PICKUP) 0.4f else 1f },
            introEndBar = if (hook == 16) 16 else 8, outroStartBar = BARS - 8, dropBars = intArrayOf(),
            loudnessDb = -12.0, features = AudioFeatures(0.35, 2000.0, 0.95, 0.2, 1.6, 4.0, 0.2),
            vocalness = FloatArray(BARS) { if (kind(it) == Bar.SUNG) 0.9f else 0.1f },
            keyPc = (12 * kotlin.math.ln(root / 261.63) / kotlin.math.ln(2.0)).roundToInt().mod(12), keyMinor = true, keyConfidence = 1f,
            hookBar = hook, tempoMap = FloatArray(0),
        )
        return Song(track, TimedLyrics(words, "made"))
    }

    private fun word(text: String, at: Double, beat: Double, first: Boolean, last: Boolean, line: Int) =
        LyricWord(WordKey.of(text), text, at, at + beat * 0.8, first, last, line)

    private fun write(t: TrackInfo) {
        val frames = (RATE * t.barSec).roundToInt()
        val bars = HashMap<Bar, ByteArray>()
        val kind = kindOf(t)
        val size = frames * 4 * BARS
        File(java.net.URI(t.uri)).outputStream().buffered().use { out ->
            out.write(ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(36 + size); put("WAVEfmt ".toByteArray()); putInt(16)
                putShort(1); putShort(2); putInt(RATE); putInt(RATE * 4); putShort(4); putShort(16)
                put("data".toByteArray()); putInt(size)
            }.array())
            for (i in 0 until BARS) out.write(bars.getOrPut(kind(i)) { bar(kind(i), frames, i) })
        }
    }

    /** One bar: kick on every beat, hats between, a chord at the sides, bass, and the voice in the middle. */
    private fun bar(kind: Bar, frames: Int, seed: Int): ByteArray {
        val out = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        val rnd = Random(seed)
        val quiet = kind == Bar.INTRO || kind == Bar.PICKUP
        val beat = frames / 4.0
        for (i in 0 until frames) {
            val n = (i / beat).toInt().coerceAtMost(3)
            val x = (i - n * beat) / RATE
            val t = i.toDouble() / RATE
            val half = ((i / beat * 2) % 1) * beat / 2 / RATE
            fun tone(f: Double) = sin(2 * PI * f * t)
            val kick = sin(2 * PI * (48 * x + 9 * (1 - exp(-x * 30)))) * exp(-x * 9) * if (quiet) 0.25 else 0.55
            val hat = (rnd.nextDouble() * 2 - 1) * exp(-abs(half) * 70) * 0.09 * if ((i / beat * 2).toInt() % 2 == 1) 1.0 else 0.3
            val bass = if (quiet) 0.0 else (tone(55.0) + 0.4 * tone(110.0)) * 0.16 * (1 - exp(-x * 14))
            val chord = (tone(220.0) + tone(261.63) + tone(329.63) + 0.5 * tone(660.0)) * 0.05 * (if (quiet) 0.6 else 1.0) * (1 - exp(-x * 10))
            val sung = kind == Bar.SUNG || (kind == Bar.PICKUP && n >= 2)
            val voice = if (sung) voice(if (kind == Bar.PICKUP) n - 2 else n, x) else 0.0
            out.putShort(sample(kick + bass + hat + chord + voice))
            out.putShort(sample(kick + bass + hat - chord + voice))
        }
        return out.array()
    }

    /** A sung syllable: a buzz with two vowel peaks; the pitch and vowel say which word of the line it is. */
    private fun voice(word: Int, x: Double): Double {
        val f0 = VOICE_HZ[word] * (1 + 0.012 * sin(2 * PI * 5.5 * x))
        val (p, q) = VOWELS[word]
        var v = 0.0
        for (h in 1..10) {
            val f = f0 * h
            val gain = exp(-((f - p) / 160).let { it * it }) + 0.6 * exp(-((f - q) / 260).let { it * it }) + 0.05
            v += gain * sin(2 * PI * f * x)
        }
        val env = (1 - exp(-x * 60)) * if (x > 0.36) exp(-(x - 0.36) * 30) else 1.0
        return v * env * 0.22
    }

    private fun sample(v: Double) = (v.coerceIn(-0.98, 0.98) * 32767).toInt().toShort()

    companion object {
        const val BARS = 64
        const val RATE = 44100
        private val LINE = listOf("Fire", "in", "the", "night")
        private val VOICE_HZ = listOf(330.0, 294.0, 262.0, 392.0)
        private val VOWELS = listOf(750.0 to 1300.0, 330.0 to 2300.0, 520.0 to 1500.0, 850.0 to 1900.0)
    }
}
