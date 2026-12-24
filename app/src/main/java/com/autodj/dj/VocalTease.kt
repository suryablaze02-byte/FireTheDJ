package com.autodj.dj

import com.autodj.analysis.Camelot
import com.autodj.dj.fx.FxEvent
import com.autodj.dj.fx.FxPlan
import com.autodj.dj.fx.FxType
import com.autodj.dj.fx.Lane
import com.autodj.dj.fx.LOOP_CAPTURE_SEC
import com.autodj.dj.fx.Ramp
import com.autodj.lyrics.LyricWord
import com.autodj.lyrics.TimedLyrics
import com.autodj.lyrics.WordKey
import com.autodj.model.TrackInfo
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The vocal tease: a line of A's singing loops alone over 4 beats, twice; the third time it is halved
 * to 2 beats; then A is cut and B comes in on the same instant, two beats ahead of its kick, so its
 * pickup is heard bare and the kick lands on the one.
 *
 * ```
 * beat   0        4        8     10     12
 * A      | line   | line   | li- |
 * B                              | pick-up | KICK
 * ```
 *
 * A's voice comes from its stems where the phone has separated them in time, otherwise from the
 * middle of the stereo picture, which leaves some of the band in. B needs no trigger of its own: it
 * has been running silently in step with A, and its fader opens as A's closes.
 */
object VocalTease {
    /** Mixes before another tease. */
    const val GAP = 6

    /** Beats into the tease: the loop halves, A cuts to B, B's kick lands. */
    const val HALVE = 8

    /** B has to be running in step by here; the sound is prepared ahead, so the loop's end can still be moved. */
    const val CHECK = 6
    const val CUT = 10
    const val KICK = 12

    const val MAX_GAP = 0.06
    const val SMOOTH_GAP = 0.03

    /** A lyric must start within this much of a beat of where it is needed. */
    const val OFF_GRID = 0.25

    private const val CUT_SEC = 0.012
    private const val SUNG = 0.5
    private const val QUIET_VOICE = 0.45
    private const val MAX_ENTRY_SHARE = 0.4
    private const val KEEP_B_SEC = 90.0

    /** [transition] is null when a gate failed; [gates] say which. */
    class Result(val transition: Transition?, val gates: List<Gate>, val score: Double)

    internal class Tease(val word: LyricWord, val beat: Int, val kickBar: Int)
    internal class Drop(val bar: Int, val word: LyricWord?, val shared: Boolean)

    fun plan(
        a: TrackInfo,
        aEntryBar: Int,
        nowSec: Double,
        b: TrackInfo,
        aLyrics: TimedLyrics?,
        bLyrics: TimedLyrics?,
        mode: MixMode,
        aPitchSemis: Int = 0,
        history: List<Recipe> = emptyList(),
        /** Asked for by name: how lately one played, and by whom, doesn't matter. */
        asked: Boolean = false,
        easeBars: Int = 8,
    ): Result {
        val gates = mutableListOf<Gate>()
        fun gate(name: String, ok: Boolean, detail: String): Boolean { gates += Gate(name, ok, detail); return ok }
        fun no() = Result(null, gates, 0.0)
        val smooth = mode == MixMode.SMOOTH

        if (!asked) {
            if (!gate("not used lately", Recipe.VOCAL_TEASE !in history.takeLast(GAP), "once in $GAP mixes")) return no()
            val same = a.artist.isNotBlank() && a.artist.equals(b.artist, ignoreCase = true)
            if (!gate("different artists", !same, "${a.artist} → ${b.artist}")) return no()
        }
        val speed = TransitionPlanner.speedFor(a.bpm, b.bpm)
        val limit = if (smooth) SMOOTH_GAP else MAX_GAP
        // Half and double time would put B's kick on the wrong beat of A's loop.
        val oneToOne = TransitionPlanner.tempoMultiple(a.bpm, b.bpm) == 1.0
        gate("tempo", oneToOne && abs(speed - 1) <= limit, "%+.1f%%, up to %.0f%%".format((speed - 1) * 100, limit * 100))
        gate("beat grids sure", !a.tempoUnsure && !b.tempoUnsure, "%.1f and %.1f BPM".format(a.bpm, b.bpm))
        gate("keys fit", TransitionPlanner.keysFit(a, aPitchSemis, b), "${Camelot.code(a.keyPc + aPitchSemis, a.keyMinor)} → ${Camelot.code(b.keyPc, b.keyMinor)}")
        gate("timed lyrics for the playing song", aLyrics != null, aLyrics?.let { "${it.words.size} words" } ?: "none")
        gate("loop fits the deck", 4 * a.beatSec < LOOP_CAPTURE_SEC, "%.1f s".format(4 * a.beatSec))
        if (gates.any { !it.ok }) return no()

        val drops = drops(b, bLyrics)
        gate("a drop to land on, with a clean or sung pickup", drops.isNotEmpty(), "${drops.size} in the first ${(MAX_ENTRY_SHARE * 100).toInt()}%")
        val teases = teases(a, aEntryBar, nowSec, aLyrics!!, smooth)
        gate("a sung line starting on the beat, 3 bars before a phrase", teases.isNotEmpty(), "${teases.size} lines")
        if (drops.isEmpty() || teases.isEmpty()) return no()

        var best: Triple<Tease, Drop, Double>? = null
        for (t in teases) for (d in drops) {
            val shared = d.word != null && sameWord(t.word, d.word)
            val drop = Drop(d.bar, d.word, shared)
            val played = a.barTime(t.kickBar) - a.barTime(aEntryBar)
            var s = if (shared) SHARED else HOOK
            if ((aLyrics.counts[t.word.key] ?: 0) >= 3) s += 0.5
            s -= abs(played - TransitionPlanner.TARGET_PLAY_SEC) / 45
            s -= 0.4 * (b.barTime(d.bar) - b.barTime(b.firstPhraseBar)) / 60
            if (s > (best?.third ?: Double.NEGATIVE_INFINITY)) best = Triple(t, drop, s)
        }
        val (tease, drop, score) = best!!
        val word = tease.word.text
        val linked = gate("shared word", drop.shared, if (drop.shared) "“$word” in both" else "none; teases A's own line “$word”")
        // A Smooth set only stops the music for the perfect pair.
        if (smooth && !linked) return no()
        // Not a condition in Trickster: a tease of A's own line is allowed, only never called a shared word.
        if (!linked) gates[gates.lastIndex] = Gate("shared word (optional)", true, gates.last().detail)
        return Result(build(a, b, tease, drop, speed, nowSec, mode, easeBars), gates, score)
    }

    private const val SHARED = 6.5
    private const val HOOK = 4.6

    private fun sameWord(x: LyricWord, y: LyricWord) =
        WordKey.linkable(x.key) && (x.key == y.key || WordKey.sound(x.text) == WordKey.sound(y.text))

    /** The beat of [t] nearest [sec], and how far off it that is in beats. */
    private fun beatAt(t: TrackInfo, sec: Double): Pair<Int, Double> {
        val x = (sec - t.downbeatSec) / t.beatSec
        val n = x.roundToInt()
        return n to abs(x - n)
    }

    /** Lines of A that start on beat 1, three bars before a phrase (8 bars; Trickster also takes 4). */
    private fun teases(a: TrackInfo, aEntryBar: Int, nowSec: Double, l: TimedLyrics, smooth: Boolean): List<Tease> {
        val from = a.barTime(aEntryBar)
        val minPlay = min(TransitionPlanner.MIN_PLAY_SEC, 0.6 * (a.musicEndSec - from))
        return l.words.filter { it.lineStart }.mapNotNull { w ->
            val (beat, off) = beatAt(a, w.startSec)
            if (off > OFF_GRID || beat < 4 || beat % 4 != 0) return@mapNotNull null
            val bar = beat / 4
            val kick = bar + KICK / 4
            val phrase = a.isPhraseStart(kick) || (!smooth && a.isPhraseStart(kick + 4))
            val start = a.barTime(bar - 1)
            val fits = start >= nowSec + 2 && a.barTime(kick) - from >= minPlay && a.barTime(kick) + a.barSec < a.musicEndSec
            if (phrase && fits && a.vocalIn(bar, bar + 1) >= SUNG && a.steadyIn(start, a.barTime(kick))) Tease(w, beat, kick) else null
        }
    }

    /** Phrases of B that kick in hard, and whose two beats before are either sung from the first or empty. */
    private fun drops(b: TrackInfo, l: TimedLyrics?): List<Drop> =
        (max(1, b.musicStartBar + 1) until (b.barCount * MAX_ENTRY_SHARE).toInt()).filter { k ->
            b.isPhraseStart(k) && b.energyIn(k, k + 4) >= 0.8 && b.steadyIn(b.barTime(k - 1), b.barTime(k + 8)) &&
                b.musicEndSec - b.barTime(k) >= KEEP_B_SEC
        }.mapNotNull { k ->
            val pickup = b.barTime(k) - 2 * b.beatSec
            val word = l?.words?.firstOrNull { abs(it.startSec - pickup) <= OFF_GRID * b.beatSec }
            if (word != null || b.vocalIn(k - 1, k) < QUIET_VOICE) Drop(k, word, false) else null
        }

    internal fun build(a: TrackInfo, b: TrackInfo, tease: Tease, drop: Drop, speed: Double, nowSec: Double, mode: MixMode, easeBars: Int): Transition {
        val beat = a.beatSec
        val t0 = a.downbeatSec + tease.beat * beat
        val lead = t0 - a.barSec
        val halve = t0 + HALVE * beat
        val cut = t0 + CUT * beat
        val kick = t0 + KICK * beat
        val entry = b.barTime(drop.bar) - (KICK - CUT) * b.beatSec
        val events = buildList {
            // The band thins out over the bar before, so the line loops as a voice alone.
            add(FxEvent(FxType.VOCAL_ISOLATE, lead, t0, 0f, 1f))
            add(FxEvent(FxType.VOCAL_ISOLATE, t0, cut + 2 * beat, 1f, 1f))
            add(FxEvent(FxType.LOOP_ROLL, t0, halve, p1 = 4f))
            add(FxEvent(FxType.LOOP_ROLL, halve, cut, p1 = 2f))
            if (mode == MixMode.TRICKSTER) {
                add(FxEvent(FxType.HIGH_PASS, t0 + 4 * beat, halve, 0f, 0.3f))
                add(FxEvent(FxType.ECHO, cut - beat / 2, cut, 0.6f, 0.6f, p1 = 0.5f, p2 = 0.3f))
            }
        }
        val word = tease.word.text
        val tempo = if (abs(speed - 1) < 0.0005) "same tempo" else "ease ${a.bpm.roundToInt()} → ${(a.bpm / speed).roundToInt()} BPM"
        return Transition(
            recipe = Recipe.VOCAL_TEASE,
            startSec = lead,
            exitBar = a.barAt(cut),
            exitSec = cut,
            endSec = min(cut + a.barSec, a.durationSec - 0.1),
            entryBar = drop.bar,
            entrySec = entry,
            tempoMultiple = 1.0,
            beatmatched = true,
            aPlan = FxPlan(a.beatSec, a.downbeatSec, Lane(listOf(Ramp(cut, cut + CUT_SEC, 1f, 0f)), 1f), Lane(emptyList(), 1f), events),
            bPlan = FxPlan(b.beatSec, b.downbeatSec, Lane(listOf(Ramp(entry, entry + CUT_SEC, 0f, 1f)), 1f), Lane(emptyList(), 1f), emptyList()),
            aSpeedRamp = if (abs(speed - 1) >= 0.0005) Ramp(max(nowSec, lead - easeBars * a.barSec), lead, 1f, (1 / speed).toFloat()) else null,
            handoverSec = cut + CUT_SEC,
            bPitchSemis = 0,
            phases = listOf(
                Phase("Voice alone", lead, t0), Phase("“$word” × 2", t0, halve), Phase("Halved", halve, cut),
                Phase("Pickup", cut, kick),
            ),
            description = "Vocal tease “$word”${if (drop.shared) " in both songs" else ""} · $tempo",
        )
    }

    /**
     * B isn't ready in time (a slow stream, or out of step): the tease is given up. The loop lets go
     * where it would have halved, A plays on in full, and B comes in two beats later than planned, on its kick.
     */
    fun giveUp(p: Transition, a: TrackInfo, b: TrackInfo): Transition {
        val release = p.exitSec - (CUT - HALVE) * a.beatSec
        val exit = p.exitSec + (KICK - CUT) * a.beatSec
        val entry = p.entrySec + (KICK - CUT) * b.beatSec
        val events = p.aPlan.events.filter { it.start < release - 1e-6 }
            .map { if (it.end > release) FxEvent(it.type, it.start, release, it.from, it.amount(release), it.p1, it.p2) else it }
        return Transition(
            p.recipe, p.startSec, a.barAt(exit), exit, min(exit + a.barSec, a.durationSec - 0.1), p.entryBar, entry, p.tempoMultiple, p.beatmatched,
            FxPlan(a.beatSec, a.downbeatSec, Lane(listOf(Ramp(exit, exit + CUT_SEC, 1f, 0f)), 1f), Lane(emptyList(), 1f), events),
            FxPlan(b.beatSec, b.downbeatSec, Lane(listOf(Ramp(entry, entry + CUT_SEC, 0f, 1f)), 1f), Lane(emptyList(), 1f), emptyList()),
            p.aSpeedRamp, exit + CUT_SEC, p.bPitchSemis, p.phases, p.description,
        )
    }
}
