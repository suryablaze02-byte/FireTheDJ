package com.autodj.dj

import com.autodj.analysis.Camelot
import com.autodj.dj.fx.FxEvent
import com.autodj.dj.fx.FxPlan
import com.autodj.dj.fx.FxType
import com.autodj.dj.fx.Lane
import com.autodj.dj.fx.Law
import com.autodj.dj.fx.Ramp
import com.autodj.model.TrackInfo
import kotlin.math.abs
import kotlin.random.Random

/**
 * The Double start, a set opener built the way a mashup is: one song brings the beat, the other the
 * voice. A plays a stretch of its own where nobody sings; 16 bars in (the time it takes to separate that voice), B's singer comes in alone over
 * it; 16 bars later B's own beat and bass drop in under that voice, A's have gone, and what is left
 * of A fades over 8 bars. B is then the set's second song, and the set carries on.
 */
object DoubleStart {
    /** B is stretched to A's tempo (key-locked) by this much at most. */
    const val MAX_TEMPO_GAP = 0.04

    /** Bars A's beat plays alone, bars B's voice sings over it, and bars A then takes to fade. */
    const val ALONE_BARS = 16
    const val VOICE_BARS = 16
    const val OUT_BARS = 8

    /** Trickster: a riser on B over this many bars before the drop. */
    const val TRICK_RISE_BARS = 4

    /** Vocalness that counts as sung, and the most A may have under B's voice. */
    private const val SUNG = 0.55
    private const val WORDLESS = 0.45

    /** Energy of a full beat, for A's groove and for B's drop. */
    private const val FULL_BEAT = 0.75
    private const val FULL_DROP = 0.8

    /** Below this a key is a guess, and a voice over the wrong chords is heard at once. */
    private const val KEY_CONFIDENT = 0.25f

    /** B must have this many bars left once A is gone. */
    private const val MIN_B_LEFT = 32

    /** Pairs scoring this close to the best are as good: one is picked at random, so sets differ. */
    private const val VARIETY = 0.5

    /** The voice and beat levels while they share the floor: the voice on top. */
    private const val VOICE_GAIN = 0.9f
    private const val BED_GAIN = 0.8f

    /** A pair that can open together: the bar of A the set starts on, and the bar of B its voice comes in on. */
    class Pair(val a: TrackInfo, val b: TrackInfo, val aStartBar: Int, val bStartBar: Int, val score: Double = 0.0) {
        /** A's bar where B's voice joins. */
        val joinBar get() = aStartBar + ALONE_BARS
        val aDropBar get() = joinBar + VOICE_BARS
        val bDropBar get() = bStartBar + VOICE_BARS
    }

    /** A bar to start from, and how well it suits its part. */
    private class Spot(val bar: Int, val score: Double)

    /** Where [t] has a full beat with nobody singing, long enough to carry the whole opening; null if nowhere. */
    private fun beatSpot(t: TrackInfo): Spot? {
        val bars = ALONE_BARS + VOICE_BARS
        return (t.musicStartBar..t.musicEndBar - bars - OUT_BARS)
            .filter { s ->
                t.isPhraseStart(s) && t.energyIn(s, s + bars) >= FULL_BEAT &&
                    t.vocalIn(s + ALONE_BARS, s + bars) < WORDLESS && steady(t, s, s + bars + OUT_BARS)
            }
            .map { s -> Spot(s, t.energyIn(s, s + bars) - t.vocalIn(s, s + bars)) }
            .maxByOrNull { it.score }
    }

    /** Where [t] sings for 16 bars that lead into its own full beat, its hook if it can be; null if nowhere. */
    private fun voiceSpot(t: TrackInfo): Spot? =
        (t.musicStartBar..t.musicEndBar - VOICE_BARS - OUT_BARS - MIN_B_LEFT)
            .filter { e ->
                val drop = e + VOICE_BARS
                // The voice has to be there from its first phrase to its last: it is all that's heard of B.
                t.isPhraseStart(e) && t.vocalIn(e, e + 8) >= SUNG && t.vocalIn(e + 8, drop) >= WORDLESS &&
                    t.energyIn(drop, drop + 4) >= FULL_DROP && steady(t, e, drop + OUT_BARS)
            }
            .map { e ->
                val drop = e + VOICE_BARS
                val hook = if (t.hookBar == e || t.hookBar == drop) 1.0 else 0.0
                // A drop that rises out of a quieter run-up lands hardest.
                val rise = t.energyIn(drop, drop + 4) - t.energyIn(drop - 4, drop)
                Spot(e, hook + t.vocalIn(e, drop) + rise - 0.2 * (t.barTime(e) / 60))
            }
            .maxByOrNull { it.score }

    private fun steady(t: TrackInfo, from: Int, to: Int) = t.steadyIn(t.barTime(from), t.barTime(to))

    /** Each song's two spots, looked for once however many pairs it is tried in. */
    private class Spots {
        private val beats = HashMap<TrackInfo, Spot?>()
        private val voices = HashMap<TrackInfo, Spot?>()
        fun beat(t: TrackInfo) = beats.getOrPut(t) { beatSpot(t) }
        fun voice(t: TrackInfo) = voices.getOrPut(t) { voiceSpot(t) }
    }

    /** [a]'s beat under [b]'s voice as a Double start, or null when they don't fit. */
    fun pair(a: TrackInfo, b: TrackInfo): Pair? = check(a, b, Spots()) as? Pair

    /** [a] and [b] as a [Pair], or the reason they don't fit (for the log). */
    private fun check(a: TrackInfo, b: TrackInfo, spots: Spots): Any {
        if (a === b || a.bpm <= 0 || b.bpm <= 0) return "no tempo"
        val gap = abs(b.bpm / a.bpm - 1)
        if (gap > MAX_TEMPO_GAP) return "tempo"
        if (a.tempoUnsure || b.tempoUnsure) return "unsure tempo"
        if (a.genreFamily != b.genreFamily) return "genre"
        if (a.keyConfidence < KEY_CONFIDENT || b.keyConfidence < KEY_CONFIDENT) return "unsure key"
        val keys = Camelot.distance(a.keyPc, a.keyMinor, b.keyPc, b.keyMinor)
        if (keys > 1) return "key"
        val beat = spots.beat(a) ?: return "no beat without singing"
        val voice = spots.voice(b) ?: return "no voice into a drop"
        return Pair(a, b, beat.bar, voice.bar, beat.score + voice.score - 0.5 * keys - 10 * gap)
    }

    /**
     * Why no Double start was found among [openers] and [tracks]: how many pairs each rule
     * stopped (the first rule a pair fails), and how many songs could play each part, for the log.
     */
    fun whyNot(openers: List<TrackInfo>, tracks: List<TrackInfo>): String {
        val spots = Spots()
        val reasons = openers.flatMap { a -> tracks.filter { it !== a }.map { b -> check(a, b, spots) } }
            .filterIsInstance<String>().groupingBy { it }.eachCount()
        return "${openers.size} openers × ${tracks.size} songs · " +
            reasons.entries.sortedByDescending { it.value }.joinToString { "${it.key} ${it.value}" } +
            " · ${openers.count { spots.beat(it) != null }} songs with a beat to sing over, ${tracks.count { spots.voice(it) != null }} with a voice into a drop"
    }

    /**
     * A Double start with its beat from [openers] (the songs the set may open with) and its voice
     * from [tracks], or null when no two fit: one of the best pairs, at random.
     */
    fun find(openers: List<TrackInfo>, tracks: List<TrackInfo>, random: Random = Random.Default): Pair? {
        val pairs = pairs(openers, tracks)
        val best = pairs.maxOfOrNull { it.score } ?: return null
        return pairs.filter { it.score >= best - VARIETY }.random(random)
    }

    /** Every two songs that can open together. */
    fun pairs(openers: List<TrackInfo>, tracks: List<TrackInfo> = openers): List<Pair> {
        val spots = Spots()
        return openers.flatMap { a -> tracks.mapNotNull { b -> check(a, b, spots) as? Pair } }
    }

    /** The opener as a [Transition] the engine runs like any other mix: A is the song playing, B the one coming in. */
    fun plan(p: Pair, mode: MixMode): Transition {
        val a = p.a
        val b = p.b
        val bar = a.barSec
        val start = a.barTime(p.aStartBar)
        val join = a.barTime(p.joinBar)
        val drop = a.barTime(p.aDropBar)
        val end = drop + OUT_BARS * bar
        val entry = b.barTime(p.bStartBar)
        val bDrop = b.barTime(p.bDropBar)
        val click = 0.03

        val aPlan = FxPlan(
            a.beatSec, a.downbeatSec,
            Lane(
                listOf(
                    Ramp(start, start + click, 0f, 1f),
                    // A makes room for the voice over the beat it comes in on.
                    Ramp(join - a.beatSec, join, 1f, BED_GAIN),
                    Ramp(drop - click, drop, BED_GAIN, OUT_GAIN),
                    Ramp(drop, end, OUT_GAIN, 0f, Law.CONSTANT_POWER),
                ),
                1f,
            ),
            // The floor loses its bass for a bar, so B's landing is felt.
            Lane(listOf(Ramp(drop - bar, drop - bar + a.beatSec / 2, 1f, 0f)), 1f),
            listOf(
                FxEvent(FxType.HIGH_PASS, drop - 2 * bar, drop, 0f, 0.5f),
                FxEvent(FxType.HIGH_PASS, drop, end, 0.5f, 0.8f),
            ),
        )
        val bPlan = FxPlan(
            b.beatSec, b.downbeatSec,
            Lane(listOf(Ramp(entry, entry + click, 0f, VOICE_GAIN), Ramp(bDrop - click, bDrop, VOICE_GAIN, 1f)), 1f),
            Lane(listOf(Ramp(bDrop - click, bDrop, 0f, 1f)), 1f),
            buildList {
                // Only B's voice until its own beat lands under it.
                add(FxEvent(FxType.VOCAL_ISOLATE, entry, bDrop, 1f, 1f))
                if (mode == MixMode.TRICKSTER) add(FxEvent(FxType.RISER, bDrop - TRICK_RISE_BARS * b.barSec, bDrop, 0.8f, 0.8f))
            },
        )
        return Transition(
            recipe = Recipe.DOUBLE_START,
            startSec = join,
            exitBar = p.joinBar,
            exitSec = join,
            endSec = end,
            // B is the main song from here: its own tricks are planned from where it is at the swap.
            entryBar = p.bDropBar + OUT_BARS,
            entrySec = entry,
            tempoMultiple = 1.0,
            beatmatched = true,
            aPlan = aPlan,
            bPlan = bPlan,
            aSpeedRamp = null,
            handoverSec = end,
            bPitchSemis = 0,
            phases = listOf(Phase("B's voice over A's beat", join, drop), Phase("B's beat in · A out", drop, end)),
            description = "Double start · B's voice over A's beat for $VOICE_BARS bars, then B's own beat",
        )
    }

    /** What is left of A once B's beat is in. */
    private const val OUT_GAIN = 0.6f
}
