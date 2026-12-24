package com.autodj.lab

import com.autodj.dj.Gate
import com.autodj.dj.MixMode
import com.autodj.dj.OneBeatCut
import com.autodj.dj.Performance
import com.autodj.dj.Recipe
import com.autodj.dj.Transition
import com.autodj.dj.TransitionPlanner
import com.autodj.dj.Trick
import com.autodj.dj.VocalTease
import com.autodj.dj.fx.FxEvent
import com.autodj.dj.fx.FxPlan
import com.autodj.dj.fx.Lane
import com.autodj.dj.fx.Ramp
import com.autodj.lyrics.LyricWord
import com.autodj.lyrics.TimedLyrics
import com.autodj.model.TrackInfo
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** What the Lab can play: the one-beat cut, or any way of mixing two songs. */
sealed interface LabMove {
    val label: String
    val needsB: Boolean

    data object Cut : LabMove { override val label = "One-beat cut"; override val needsB = false }
    data class Mix(val recipe: Recipe) : LabMove { override val label get() = recipe.label; override val needsB get() = true }

    companion object {
        /** Word play and the Double start are timed by their own planners, so they can't be asked for on any pair. */
        val ALL = listOf(Cut, Mix(Recipe.VOCAL_TEASE)) + (Recipe.entries - setOf(Recipe.VOCAL_TEASE, Recipe.WORD_PLAY, Recipe.DOUBLE_START)).map(::Mix)
    }
}

data class LabAsk(val move: LabMove, val mode: MixMode, val seed: Int, val ignoreGates: Boolean, val bypass: Boolean)

/** A moment ready for the decks. Times are in A's seconds. [note] says anything that isn't as asked. */
class LabMoment(
    val a: TrackInfo, val b: TrackInfo?, val performance: Performance, val transition: Transition?,
    val fromSec: Double, val triggerSec: Double, val endSec: Double, val note: String?,
) {
    /** B's seconds for one of A's. */
    private val rate = transition?.let { if (it.beatmatched) a.bpm * it.tempoMultiple / b!!.bpm else 1.0 } ?: 1.0

    fun aTimeOf(bSec: Double) = transition!!.exitSec + (bSec - transition.entrySec) / rate

    class Bar(val label: String, val deck: String, val from: Double, val to: Double)

    /** Everything scheduled, in A's time, first to last. */
    val bars: List<Bar> = (performance.events.map { bar(it, "A") { s -> s } } +
        transition?.aPlan?.events.orEmpty().map { bar(it, "A") { s -> s } } +
        transition?.bPlan?.events.orEmpty().map { bar(it, "B", ::aTimeOf) })
        .filter { it.to > fromSec && it.from < endSec }.sortedBy { it.from }

    private fun bar(e: FxEvent, deck: String, at: (Double) -> Double) =
        Bar(e.type.label + if (e.type.name == "LOOP_ROLL") " ${"%.3g".format(e.p1)}" else "", deck, at(e.start), at(e.end))
}

class LabResult(val moment: LabMoment?, val gates: List<Gate>)

/** Turns a move and its songs into the exact moment to play. The same request always gives the same one. */
object LabPlan {
    private const val RUN_UP_BARS = 4
    private const val AFTER_BARS = 8
    private val NONE = Performance(emptyList(), Lane(emptyList(), 1f), null, emptyList(), 1.0)

    fun prepare(ask: LabAsk, a: TrackInfo, b: TrackInfo?, lyrics: (TrackInfo) -> TimedLyrics?): LabResult = when (val m = ask.move) {
        LabMove.Cut -> cut(ask, a)
        is LabMove.Mix -> if (b == null) LabResult(null, emptyList()) else mix(ask, m.recipe, a, b, lyrics)
    }

    private fun cut(ask: LabAsk, a: TrackInfo): LabResult {
        val phrases = (max(16, a.introEndBar + 8) until a.outroStartBar - 8).filter(a::isPhraseStart)
        val good = OneBeatCut.plan(a, 0, ask.mode)
        // Nothing passes: show the phrase that came closest.
        val near = phrases.maxByOrNull { d -> OneBeatCut.gates(a, d).count { it.ok } }
        val bar = good?.bar ?: near ?: return LabResult(null, listOf(Gate("long enough", false, "no phrase to try")))
        val gates = OneBeatCut.gates(a, bar)
        if (good == null && !ask.ignoreGates) return LabResult(null, gates)
        val c = OneBeatCut.at(a, bar, ask.mode)
        val perf = if (ask.bypass) NONE else Performance(listOf(c.event), Lane(emptyList(), 1f), null, listOf(c.trick), 1.0)
        return LabResult(
            LabMoment(a, null, perf, null, max(0.0, a.barTime(bar - RUN_UP_BARS)), c.event.start, a.barTime(bar + 4), "gates ignored".takeIf { good == null }), gates,
        )
    }

    private fun mix(ask: LabAsk, recipe: Recipe, a: TrackInfo, b: TrackInfo, lyrics: (TrackInfo) -> TimedLyrics?): LabResult {
        val gates: List<Gate>
        val t: Transition
        if (recipe == Recipe.VOCAL_TEASE) {
            val r = VocalTease.plan(a, 0, 0.0, b, lyrics(a), lyrics(b), ask.mode, asked = true)
            gates = r.gates
            t = r.transition ?: if (ask.ignoreGates) forcedTease(a, b, lyrics(a), ask.mode) else return LabResult(null, gates)
        } else {
            t = TransitionPlanner.plan(a, 0, 0.0, b, forced = recipe, mode = ask.mode, random = Random(ask.seed), lyrics = lyrics)
            val speed = TransitionPlanner.speedFor(a.bpm, b.bpm)
            gates = listOf(
                Gate("beat-matched", t.beatmatched, "%+.1f%%".format((speed - 1) * 100)),
                Gate("keys fit", TransitionPlanner.keysFit(a, 0, b), "${t.bPitchSemis} semitone shift"),
                Gate("plays the move asked for", t.recipe == recipe, t.recipe.label),
            )
            if (t.recipe != recipe && !ask.ignoreGates) return LabResult(null, gates)
        }
        val from = max(0.0, min(t.startSec, t.exitSec) - RUN_UP_BARS * a.barSec)
        val end = max(t.handoverSec, t.exitSec) + AFTER_BARS * a.barSec
        val note = listOfNotNull("gates ignored".takeIf { gates.any { !it.ok } }, "plain cut (bypass)".takeIf { ask.bypass }).joinToString(" · ").ifEmpty { null }
        return LabResult(LabMoment(a, b, NONE, if (ask.bypass) plainCut(t, a, b) else t, from, min(t.startSec, t.exitSec), end, note), gates)
    }

    /** The same songs meeting at the same moment with nothing done to either. */
    private fun plainCut(t: Transition, a: TrackInfo, b: TrackInfo) = Transition(
        t.recipe, t.startSec, t.exitBar, t.exitSec, t.exitSec + a.barSec, t.entryBar, t.entrySec, t.tempoMultiple, t.beatmatched,
        FxPlan(a.beatSec, a.downbeatSec, Lane(listOf(Ramp(t.exitSec, t.exitSec + 0.012, 1f, 0f)), 1f), Lane(emptyList(), 1f), emptyList()),
        FxPlan(b.beatSec, b.downbeatSec, Lane(listOf(Ramp(t.entrySec, t.entrySec + 0.012, 0f, 1f)), 1f), Lane(emptyList(), 1f), emptyList()),
        t.aSpeedRamp, t.exitSec + 0.012, t.bPitchSemis, emptyList(), "Plain cut",
    )

    /** A tease on whatever is there: the sung line, or failing that the most sung bar, nearest the middle of A. */
    private fun forcedTease(a: TrackInfo, b: TrackInfo, l: TimedLyrics?, mode: MixMode): Transition {
        val range = 12..max(12, a.barCount - 8)
        val line = l?.words?.filter { it.lineStart && a.barAt(it.startSec) in range }?.minByOrNull { kotlin.math.abs(it.startSec - a.durationSec / 2) }
        val bar = line?.let { a.barAt(it.startSec + a.beatSec) } ?: range.maxBy { a.vocalness.getOrElse(it) { 0f } }
        val word = line ?: LyricWord("", "?", a.barTime(bar), a.barTime(bar) + 1, lineStart = true, lineEnd = false, line = 0)
        val drop = (max(1, b.musicStartBar + 1)..max(1, b.barCount / 3)).filter(b::isPhraseStart).maxByOrNull { b.energyIn(it, it + 4) - b.energyIn(it - 2, it) } ?: 1
        val speed = if (TransitionPlanner.tempoMultiple(a.bpm, b.bpm) == 1.0) a.bpm / b.bpm else 1.0
        return VocalTease.build(a, b, VocalTease.Tease(word, bar * 4, bar + VocalTease.KICK / 4), VocalTease.Drop(drop, null, false), speed, 0.0, mode, 8)
    }

    /** Songs from [pool] the move works on without ignoring anything, tried in an order [seed] decides. */
    fun find(ask: LabAsk, pool: List<TrackInfo>, lyrics: (TrackInfo) -> TimedLyrics?, stop: () -> Boolean): Pair<TrackInfo, TrackInfo?>? {
        val strict = ask.copy(ignoreGates = false)
        val songs = pool.shuffled(Random(ask.seed))
        if (!ask.move.needsB) return songs.firstOrNull { !stop() && prepare(strict, it, null, lyrics).moment != null }?.let { it to null }
        var second: Pair<TrackInfo, TrackInfo>? = null
        for (a in songs) for (b in songs) {
            if (stop()) return second
            if (a.uri == b.uri || (a.artist.isNotBlank() && a.artist.equals(b.artist, true))) continue
            if (kotlin.math.abs(TransitionPlanner.speedFor(a.bpm, b.bpm) - 1) > 0.06) continue
            val m = prepare(strict, a, b, lyrics).moment ?: continue
            // For a tease, a shared word is worth looking on for.
            if (ask.move != LabMove.Mix(Recipe.VOCAL_TEASE) || "in both songs" in m.transition!!.description) return a to b
            if (second == null) second = a to b
        }
        return second
    }
}
