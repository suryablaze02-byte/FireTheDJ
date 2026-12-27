package com.autodj.dj

import com.autodj.analysis.Camelot
import com.autodj.analysis.Genres
import com.autodj.dj.fx.FxPlan
import com.autodj.dj.fx.Lane
import com.autodj.dj.fx.Law
import com.autodj.dj.fx.Ramp
import com.autodj.model.TrackInfo
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The double-time and half-time mixes: two songs at about twice each other's tempo play together on
 * one beat, each at its own speed. Every beat of the slow one lands on every second beat of the fast one.
 *
 * ```
 * slow song's bars   0                8        10
 * A                  | with its bass  | fades  |
 * B  from its drop   | bass down      | bass up, alone
 * ```
 *
 * The outgoing song eases the last few percent to an exact 2:1, its key locked; the incoming one never
 * leaves its own tempo. Nothing else (no loop, echo or sound effect) plays in the overlap.
 */
object OctaveMix {
    val RECIPES = setOf(Recipe.DOUBLE_TIME, Recipe.HALF_TIME)

    /** How far from exactly double or half the tempos may be, and the mixes before another one. */
    const val SMOOTH_TOLERANCE = 0.02
    const val TRICKSTER_TOLERANCE = 0.04
    const val SMOOTH_GAP = 6
    const val TRICKSTER_GAP = 3

    /** Bars of the slower song: both together, then the outgoing one fading. */
    const val TOGETHER_BARS = 8
    const val FADE_BARS = 2

    /** Beats further apart than this are heard as two: the mix is called off. */
    const val MAX_OFF_SEC = 0.04

    /** Both songs at this level add up to one at full. */
    private const val SHARED = 0.707f

    /** A plan needs this long before it, for the incoming deck to load and get in step. */
    private const val AHEAD_SEC = 14.0

    /** The outgoing song is at its new speed this long before the mix, so B lines up with a steady beat. */
    private const val SETTLED_SEC = 8.0
    private const val EASE_BARS = 8

    /** Mean vocalness over a stretch that counts as sung. */
    private const val SUNG_SMOOTH = 0.35
    private const val SUNG_TRICKSTER = 0.45
    private const val DRUMS = 0.6
    private const val BIG = 0.8
    private const val RISE = 0.15
    private const val MAX_ENTRY_SHARE = 0.4
    private const val KEEP_B_SEC = 90.0
    private const val SMOOTH_SCORE = 6.0

    /** Pairs that qualify are rare, and Trickster's cuts score higher than Smooth's blends do. */
    private const val TRICKSTER_SCORE = 9.0
    private const val LIFT_WEIGHT = 2.0

    /** [transition] is null when a gate failed; [gates] say which. */
    class Result(val transition: Transition?, val gates: List<Gate>, val score: Double)

    /**
     * The tempo a dancer hears. Two-step drum & bass has a kick on every second beat or fewer, so it is
     * often measured at half its speed.
     */
    fun heardBpm(t: TrackInfo) = if (t.genreFamily == Genres.DNB && t.bpm in 84.0..92.0) t.bpm * 2 else t.bpm

    /** Double-time, half-time, or neither: within [tolerance] of exactly 2 or 0.5. */
    fun kind(a: TrackInfo, b: TrackInfo, tolerance: Double): Recipe? {
        val ratio = heardBpm(b) / heardBpm(a)
        return when {
            abs(ratio / 2 - 1) <= tolerance + 1e-9 -> Recipe.DOUBLE_TIME
            abs(ratio * 2 - 1) <= tolerance + 1e-9 -> Recipe.HALF_TIME
            else -> null
        }
    }

    fun times(recipe: Recipe) = if (recipe == Recipe.DOUBLE_TIME) "×2" else "×½"

    fun tempoText(a: TrackInfo, b: TrackInfo, recipe: Recipe) =
        "${heardBpm(a).roundToInt()} → ${heardBpm(b).roundToInt()} BPM · ${times(recipe)}"

    fun plan(
        a: TrackInfo,
        aEntryBar: Int,
        nowSec: Double,
        b: TrackInfo,
        mode: MixMode,
        aPitchSemis: Int = 0,
        history: List<Recipe> = emptyList(),
        /** How much more energy the set wants than A has, -1..1: a lift favours double-time, a rest half-time. */
        lift: Double = 0.0,
        /** Asked for by name: how lately one played doesn't matter. */
        asked: Recipe? = null,
    ): Result {
        val gates = mutableListOf<Gate>()
        fun gate(name: String, ok: Boolean, detail: String): Boolean { gates += Gate(name, ok, detail); return ok }
        fun no() = Result(null, gates, 0.0)
        val smooth = mode == MixMode.SMOOTH

        val tolerance = if (smooth) SMOOTH_TOLERANCE else TRICKSTER_TOLERANCE
        val recipe = kind(a, b, tolerance)
        val tempo = "%.1f → %.1f BPM, within %.0f%%".format(heardBpm(a), heardBpm(b), tolerance * 100)
        if (!gate("double or half the tempo", recipe != null && (asked == null || asked == recipe), tempo)) return no()
        recipe!!
        val gap = if (smooth) SMOOTH_GAP else TRICKSTER_GAP
        if (asked == null && !gate("not used lately", history.takeLast(gap).none { it in RECIPES }, "once in $gap mixes")) return no()
        gate("beat grids sure", !a.tempoUnsure && !b.tempoUnsure, "%.1f and %.1f measured".format(a.bpm, b.bpm))
        val keys = "${Camelot.code(a.keyPc + aPitchSemis, a.keyMinor)} → ${Camelot.code(b.keyPc, b.keyMinor)}"
        // Two songs play over each other for a long while: Smooth wants to know the keys, not guess them.
        val known = !smooth || min(a.keyConfidence, b.keyConfidence) >= TransitionPlanner.KEY_CONFIDENT
        gate("keys fit", known && TransitionPlanner.keysFit(a, aPitchSemis, b), if (known) keys else "$keys, unclear")
        if (gates.any { !it.ok }) return no()

        val multiple = TransitionPlanner.tempoMultiple(a.bpm, b.bpm)
        val speed = a.bpm * multiple / b.bpm
        // In bars as measured: the fast song's are half as long, unless it was read at half its speed.
        val aTogether = if (multiple == 0.5) 2 * TOGETHER_BARS else TOGETHER_BARS
        val aFade = if (multiple == 0.5) 2 * FADE_BARS else FADE_BARS
        val bTogether = (aTogether * multiple).roundToInt()

        val from = a.barTime(aEntryBar)
        val minPlay = min(TransitionPlanner.MIN_PLAY_SEC, 0.6 * (a.musicEndSec - from))
        val exits = (max(0, a.barAt(nowSec + AHEAD_SEC) + 1)..TransitionPlanner.lastMixBar(a) - aTogether - aFade).filter { bar ->
            a.isPhraseStart(bar) && a.barTime(bar) - from >= minPlay &&
                a.steadyIn(a.barTime(bar), a.barTime(bar + aTogether + aFade)) && a.energyIn(bar, bar + aTogether) >= DRUMS
        }
        gate("a phrase of the playing song with its beat running", exits.isNotEmpty(), "${exits.size}")
        val entries = (b.musicStartBar until (b.barCount * MAX_ENTRY_SHARE).toInt()).filter { bar ->
            b.isPhraseStart(bar) && kicksIn(b, bar) && b.energyIn(bar, bar + bTogether) >= DRUMS &&
                b.steadyIn(b.barTime(bar), b.barTime(bar + bTogether)) && b.musicEndSec - b.barTime(bar + bTogether) >= KEEP_B_SEC
        }
        gate("a big section of the next song to start on", entries.isNotEmpty(), "${entries.size}")
        if (exits.isEmpty() || entries.isEmpty()) return no()

        val sung = if (smooth) SUNG_SMOOTH else SUNG_TRICKSTER
        var best: Triple<Int, Int, Double>? = null
        for (x in exits) for (e in entries) {
            // Side by side, a quarter of the overlap at a time: never two singers at once.
            val clash = (0 until 4).any { q ->
                a.vocalIn(x + q * aTogether / 4, x + (q + 1) * aTogether / 4) >= sung && b.vocalIn(e + q * bTogether / 4, e + (q + 1) * bTogether / 4) >= sung
            }
            if (clash) continue
            var s = (if (smooth) SMOOTH_SCORE else TRICKSTER_SCORE) - abs(a.barTime(x + aTogether) - from - TransitionPlanner.TARGET_PLAY_SEC) / 45
            if (x == a.outroStartBar || x in a.dropBars) s += 1.2
            s -= 0.4 * (b.barTime(e) - b.barTime(b.firstPhraseBar)) / 60
            if (s > (best?.third ?: Double.NEGATIVE_INFINITY)) best = Triple(x, e, s)
        }
        gate("one singer at a time", best != null, "${exits.size * entries.size} places tried")
        val (exit, entry, score) = best ?: return no()
        val wanted = LIFT_WEIGHT * lift.coerceIn(-1.0, 1.0) * if (recipe == Recipe.DOUBLE_TIME) 1 else -1
        return Result(build(recipe, a, b, exit, entry, multiple, speed, aTogether, aFade, nowSec), gates, score + wanted)
    }

    /** Whether [bar] is where [t] gets big, not a phrase in the middle of it. */
    private fun kicksIn(t: TrackInfo, bar: Int): Boolean {
        val after = t.energyIn(bar, bar + 4)
        return after >= BIG && (bar == t.introEndBar || bar == t.firstPhraseBar || after - t.energyIn(bar - 2, bar) >= RISE)
    }

    private fun build(
        recipe: Recipe, a: TrackInfo, b: TrackInfo, exitBar: Int, entryBar: Int, multiple: Double, speed: Double, together: Int, fade: Int, nowSec: Double,
    ): Transition {
        val exit = a.barTime(exitBar)
        val entry = b.barTime(entryBar)
        val swap = a.barTime(exitBar + together)
        val end = a.barTime(exitBar + together + fade)
        val beat = a.beatSec * together / TOGETHER_BARS // the slow song's
        val ratio = multiple * b.beatSec / a.beatSec
        fun toB(sec: Double) = entry + (sec - exit) * ratio
        val settled = exit - SETTLED_SEC
        return Transition(
            recipe = recipe,
            startSec = exit,
            exitBar = exitBar,
            exitSec = exit,
            endSec = end,
            entryBar = entryBar,
            entrySec = entry,
            tempoMultiple = multiple,
            beatmatched = true,
            aPlan = FxPlan(
                a.beatSec, a.downbeatSec,
                Lane(listOf(Ramp(exit, exit + beat, 1f, SHARED, Law.CONSTANT_POWER), Ramp(swap, end, SHARED, 0f, Law.CONSTANT_POWER)), 1f),
                Lane(listOf(Ramp(swap - beat / 2, swap + beat / 2, 1f, 0f)), 1f), emptyList(),
            ),
            bPlan = FxPlan(
                b.beatSec, b.downbeatSec,
                Lane(listOf(Ramp(entry, toB(exit + beat), 0f, SHARED, Law.CONSTANT_POWER), Ramp(toB(swap), toB(end), SHARED, 1f, Law.CONSTANT_POWER)), 1f),
                Lane(listOf(Ramp(toB(swap - beat / 2), toB(swap + beat / 2), 0f, 1f)), 1f), emptyList(),
            ),
            aSpeedRamp = if (abs(speed - 1) >= 0.0005) Ramp(max(nowSec, settled - EASE_BARS * a.barSec), settled, 1f, (1 / speed).toFloat()) else null,
            handoverSec = end,
            bPitchSemis = 0,
            phases = listOf(Phase("Two speeds, one beat", exit, swap), Phase("Bass swap", swap, swap + (end - swap) / 2), Phase("A out", swap + (end - swap) / 2, end)),
            description = "${recipe.label} at bar ${exitBar + 1} · ${tempoText(a, b, recipe)}",
        )
    }

    /** When the check that B is ready is made: a beat of A before anyone hears B. */
    fun checkSec(p: Transition, a: TrackInfo) = p.exitSec - a.beatSec

    /** Whether the bass swap is close or done: from here B carries the floor and the mix is seen through. */
    fun committed(p: Transition, a: TrackInfo, posA: Double) = posA >= p.phases.first().endSec - 2 * a.barSec

    /** Calling it off once B is heard: A back to full and B out over a bar, B's bass still down. Null once [committed]. */
    fun backOut(p: Transition, a: TrackInfo, b: TrackInfo, posA: Double, posB: Double): BackOut? {
        if (committed(p, a, posA)) return null
        val end = posA + a.barSec
        val bEnd = posB + a.barSec * p.tempoMultiple * b.beatSec / a.beatSec
        return BackOut(
            FxPlan(a.beatSec, a.downbeatSec, Lane(listOf(Ramp(posA, end, p.aPlan.gain.at(posA), 1f)), 1f), Lane(emptyList(), 1f), emptyList()),
            FxPlan(b.beatSec, b.downbeatSec, Lane(listOf(Ramp(posB, bEnd, p.bPlan.gain.at(posB), 0f)), 0f), Lane(emptyList(), 0f), emptyList()),
            end,
        )
    }

    class BackOut(val aPlan: FxPlan, val bPlan: FxPlan, val endSec: Double)

    /** Notices beats that stay apart: phase lock gets time to close a gap before the mix is called off. */
    class Drift {
        private var sinceMs = -1L

        fun lost(nowMs: Long, offSec: Double): Boolean {
            if (abs(offSec) <= MAX_OFF_SEC) {
                sinceMs = -1L
                return false
            }
            if (sinceMs < 0) sinceMs = nowMs
            return nowMs - sinceMs >= PATIENCE_MS
        }

        fun reset() { sinceMs = -1L }

        private companion object { const val PATIENCE_MS = 3000L }
    }
}
