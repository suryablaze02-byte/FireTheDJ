package com.autodj.model

import com.autodj.analysis.AudioFeatures
import com.autodj.analysis.BeatAnalyzer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Everything the DJ needs to know about one track. Bars are counted from [downbeatSec]
 * on a constant-tempo grid, so bar `n` starts at `downbeatSec + n * barSec`.
 */
class TrackInfo(
    val uri: String,
    val title: String,
    val artist: String,
    /** Genre as shown: the tag text when there is one, else the detected family. */
    val genre: String,
    /** The crate this track is mixed in (see [com.autodj.analysis.Genres]). */
    val genreFamily: String,
    val genreConfidence: Float,
    /** "tag", "audio", "tag+audio", "online" or "online+audio". */
    val genreSource: String,
    val durationSec: Double,
    val bpm: Double,
    val downbeatSec: Double,
    /** Bar index (0..7) where 8-bar phrases start. */
    val phraseOffsetBars: Int,
    /** Loudness of each bar, normalised so the loud sections sit near 1.0. */
    val barEnergy: FloatArray,
    /** First bar of the main (loud) section; everything before it is intro. */
    val introEndBar: Int,
    /** First bar after the last loud section; everything from here is outro. */
    val outroStartBar: Int,
    /** Phrase starts where the energy drops (breakdowns): natural places to cut. */
    val dropBars: IntArray,
    val loudnessDb: Double,
    val features: AudioFeatures,
    /** Per bar, 0..1: how vocal the bar sounds. */
    val vocalness: FloatArray,
    /** Tonic pitch class (0 = C) and mode. */
    val keyPc: Int,
    val keyMinor: Boolean,
    val keyConfidence: Float,
    /** Start bar of the hook (most-repeated loud phrase), or -1. */
    val hookBar: Int,
    /** Local tempo every 12 s (0 = unknown); see [com.autodj.analysis.BeatAnalysis.tempoMap]. */
    val tempoMap: FloatArray,
    /**
     * Parts that aren't music (a talking intro, a skit, an outro), in seconds: from SponsorBlock
     * for YouTube uploads, empty otherwise. Mixes stay out of them; see [musicStartSec].
     */
    val nonMusic: List<ClosedFloatingPointRange<Double>> = emptyList(),
) {
    /** The same track, filed under another genre. */
    fun withGenre(g: com.autodj.analysis.GenreResult) = TrackInfo(
        uri, title, artist, g.label, g.family, g.confidence, g.source, durationSec, bpm, downbeatSec, phraseOffsetBars,
        barEnergy, introEndBar, outroStartBar, dropBars, loudnessDb, features, vocalness, keyPc, keyMinor, keyConfidence,
        hookBar, tempoMap, nonMusic,
    )

    /**
     * The same track with its non-music [parts] known: its intro ends no earlier than the music
     * starts, and its outro starts no later than the music ends, so nothing is planned in them.
     */
    fun withNonMusic(parts: List<ClosedFloatingPointRange<Double>>): TrackInfo {
        val known = TrackInfo(
            uri, title, artist, genre, genreFamily, genreConfidence, genreSource, durationSec, bpm, downbeatSec, phraseOffsetBars,
            barEnergy, introEndBar, outroStartBar, dropBars, loudnessDb, features, vocalness, keyPc, keyMinor, keyConfidence,
            hookBar, tempoMap, parts,
        )
        val intro = max(introEndBar, known.musicStartBar)
        val outro = min(outroStartBar, known.musicEndBar).coerceAtLeast(intro)
        return TrackInfo(
            uri, title, artist, genre, genreFamily, genreConfidence, genreSource, durationSec, bpm, downbeatSec, phraseOffsetBars,
            barEnergy, intro, outro, dropBars, loudnessDb, features, vocalness, keyPc, keyMinor, keyConfidence,
            hookBar, tempoMap, parts,
        )
    }

    private val window by lazy { musicWindow(durationSec, nonMusic) }

    /** Where the song's music starts and ends: the longest stretch with no [nonMusic] part in it. */
    val musicStartSec get() = window.start
    val musicEndSec get() = window.endInclusive

    /** The first bar that starts in the music. */
    val musicStartBar get() = if (window.start <= 0.0) 0 else max(0, ceil((window.start - downbeatSec) / barSec - 1e-6).toInt())

    /** The bar the music ends in: a mix out must be over by its start. [barCount] when the music runs to the end. */
    val musicEndBar get() = if (window.endInclusive >= durationSec) barCount else min(barCount, barAt(window.endInclusive))

    /** The first phrase start in the music: where the song comes in unless a mix picks another bar. */
    val firstPhraseBar get() = (musicStartBar until musicStartBar + 8).first { isPhraseStart(it) }

    private fun knownTempos(fromSec: Double, toSec: Double): List<Float> {
        val hop = BeatAnalyzer.TEMPO_HOP_SEC
        // A window covers [i·hop, i·hop + 2·hop); take those overlapping the span.
        return tempoMap.indices
            .filter { i -> i * hop < toSec && i * hop + 2 * hop > fromSec && tempoMap[i] > 0f }
            .map { tempoMap[it] }
    }

    /** The tempo heard over [fromSec, toSec): the median local tempo, or the main tempo if unknown. */
    fun tempoIn(fromSec: Double, toSec: Double): Double {
        val t = knownTempos(fromSec, toSec).sorted()
        return if (t.isEmpty()) bpm else t[t.size / 2].toDouble()
    }

    /** True when every measured stretch of [fromSec, toSec) runs at the main tempo (±3%). */
    fun steadyIn(fromSec: Double, toSec: Double) =
        knownTempos(fromSec, toSec).all { kotlin.math.abs(it / bpm - 1) <= 0.03 }

    /**
     * True when the tempo map often disagrees with the main tempo (not counting double or half
     * time) and keeps flipping back and forth: the beat finder wavered between readings, such
     * as 93 and 124 BPM, and the main tempo can't be trusted for matching beats. One different
     * stretch (a slow intro) is a real tempo change, not doubt.
     */
    val tempoUnsure: Boolean get() {
        val known = tempoMap.filter { it > 0f }
        if (known.size < 4 || bpm <= 0) return false
        val agrees = known.map { t -> listOf(1.0, 2.0, 0.5).any { m -> kotlin.math.abs(t * m / bpm - 1) <= UNSURE_TOLERANCE } }
        val off = agrees.count { !it }
        val flips = agrees.zipWithNext().count { (x, y) -> x != y }
        return off >= UNSURE_SHARE * known.size && flips >= UNSURE_FLIPS
    }

    /** Tempo where the next track would come in: its first minute. */
    val startBpm get() = tempoIn(0.0, 60.0)

    /** Tempo where this track hands over: around its last third. */
    val endBpm get() = tempoIn(durationSec * 0.6, durationSec)

    /** Mean vocalness over [from, to). */
    fun vocalIn(from: Int, to: Int): Double {
        val lo = from.coerceIn(0, barCount)
        val hi = to.coerceIn(lo, barCount)
        return if (hi == lo) 0.0 else (lo until hi).sumOf { vocalness[it].toDouble() } / (hi - lo)
    }

    fun energyIn(from: Int, to: Int): Double {
        val lo = from.coerceIn(0, barCount)
        val hi = to.coerceIn(lo, barCount)
        return if (hi == lo) 0.0 else (lo until hi).sumOf { barEnergy[it].toDouble() } / (hi - lo)
    }

    val beatSec get() = 60.0 / bpm
    val barSec get() = 240.0 / bpm
    val barCount get() = barEnergy.size

    fun barTime(bar: Int) = downbeatSec + bar * barSec
    fun barAt(sec: Double) = floor((sec - downbeatSec) / barSec).toInt()
    fun isPhraseStart(bar: Int) = Math.floorMod(bar - phraseOffsetBars, 8) == 0

    /**
     * How far the deck turns this song up or down, in dB, so every song plays at about the same
     * level: a DJ's gain knob. A quiet song is only turned up a little, to keep its peaks clean.
     */
    val levelTrimDb: Double get() = (LEVEL_DB - loudnessDb).coerceIn(-MAX_TRIM_DOWN_DB, MAX_TRIM_UP_DB)

    companion object {
        /** The level songs are brought to, on [loudnessDb]'s scale. */
        private const val LEVEL_DB = -16.0
        private const val MAX_TRIM_DOWN_DB = 12.0
        private const val MAX_TRIM_UP_DB = 4.0

        /** How far a local tempo may stray from the main one (or its double or half) and still agree. */
        private const val UNSURE_TOLERANCE = 0.06

        /** The share of the tempo map that must disagree for the main tempo to be doubted. */
        private const val UNSURE_SHARE = 0.2

        /** Switches between agreeing and not in the tempo map that make it wavering, not a section change. */
        private const val UNSURE_FLIPS = 3

        /** Marked parts shorter than this are ignored: a breath of talk isn't worth losing music over. */
        private const val MIN_PART_SEC = 1.5

        /** If the longest stretch of music is shorter than this, the marks are doubted and the whole track counts. */
        private const val MIN_MUSIC_SEC = 45.0

        /** The longest stretch of [durationSec] seconds with none of [parts] in it. */
        fun musicWindow(durationSec: Double, parts: List<ClosedFloatingPointRange<Double>>): ClosedFloatingPointRange<Double> {
            val whole = 0.0..durationSec
            val marked = parts
                .map { it.start.coerceIn(0.0, durationSec)..it.endInclusive.coerceIn(0.0, durationSec) }
                .filter { it.endInclusive - it.start >= MIN_PART_SEC }
                .sortedBy { it.start }
            if (marked.isEmpty()) return whole
            val stretches = mutableListOf<ClosedFloatingPointRange<Double>>()
            var from = 0.0
            for (m in marked) {
                if (m.start > from) stretches += from..m.start
                from = max(from, m.endInclusive)
            }
            if (durationSec > from) stretches += from..durationSec
            val longest = stretches.maxByOrNull { it.endInclusive - it.start } ?: return whole
            return if (longest.endInclusive - longest.start < MIN_MUSIC_SEC) whole else longest
        }
    }
}
