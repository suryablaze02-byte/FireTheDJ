package com.autodj.dj

import com.autodj.analysis.Genres
import com.autodj.dj.fx.Drum
import com.autodj.dj.fx.FxEvent
import com.autodj.dj.fx.FxPlan
import com.autodj.dj.fx.FxType
import com.autodj.dj.fx.Lane
import com.autodj.dj.fx.LOOP_CAPTURE_SEC
import com.autodj.dj.fx.Law
import com.autodj.dj.fx.Ramp
import com.autodj.model.TrackInfo
import kotlin.math.abs
import kotlin.math.ln

/**
 * The transition styles AutoDJ can perform. Blends overlap the two tracks from the exit
 * point; cuts play effects on A *before* the exit, drop B in on it, and let A's tail ring out.
 */
enum class Recipe(
    val label: String,
    val cut: Boolean,
    val preBars: Int = 0,
    val tailBars: Int = 0,
    /** Plays continuously into B with no audible break: a blend, or a loop ramping into B. */
    val smooth: Boolean = !cut,
) {
    BASS_SWAP_BLEND("Bass-swap blend", cut = false),
    PHASER_BLEND("Phaser blend", cut = false),
    FLANGER_BLEND("Flanger blend", cut = false),
    FILTER_FADE("Filter fade", cut = false),
    LOFI_FADE("Lo-fi fade", cut = false),
    ECHO_OUT("Echo-out", cut = true, preBars = 2, tailBars = 4),
    GATE_BUILD("Gate build & drop", cut = true, preBars = 2, tailBars = 2),
    BACKSPIN_DROP("Backspin drop", cut = true, preBars = 1, tailBars = 1),
    SCRATCH_CUT("Scratch cut", cut = true, preBars = 1, tailBars = 1),

    /** Cross-tempo: loop A's last bars and speed the loop up (or down) to B's tempo, then drop B. */
    LOOP_RAMP("Loop & ramp", cut = true, preBars = 4, tailBars = 1, smooth = true),

    /** A's vocal is cut while B's vocal phrase sings over A's beat; then the beats swap. */
    VOCAL_SWAP("Vocal swap", cut = false),

    /** B's intro rises over A with its bass held back; one bar of no bass; B's drop lands with full bass. */
    BASS_DROP("Bass drop", cut = false),

    /** Straight cut on the one: A stops, B starts, nothing added. */
    HARD_CUT("Hard cut", cut = true, preBars = 0, tailBars = 1),

    /** A plays its own build-up, half a beat of silence, and B's drop lands where A's would have. */
    DROP_SWAP("Drop swap", cut = true, preBars = 2, tailBars = 1),

    /** A's platter brakes to a stop, a moment of silence, B on the one. */
    BRAKE_STOP("Brake stop", cut = true, preBars = 1, tailBars = 1),

    /** Indian roadshow cut: a dappu, marfa or dhol fill over A's last bar, B on the one under the drum's accents. */
    DRUM_FILL_CUT("Drum fill cut", cut = true, preBars = 1, tailBars = 1),

    /** B's beat comes in under A's breakdown (8+ open bars), and the breakdown fades away over it. */
    BREAKDOWN_SWAP("Breakdown swap", cut = false),

    /** A loops the start of a line and B finishes it, from a cue mark on its own words; planned from lyrics by [WordPlay]. */
    WORD_PLAY("Word play", cut = true, preBars = 0, tailBars = 1),

    /**
     * A soaks in a long reverb over its last bars until only the wash is left; B comes in under it.
     * The music never stops, so a Smooth set plays it as one of its own.
     */
    REVERB_WASH("Reverb wash", cut = true, preBars = 2, tailBars = 4, smooth = true),

    /** A's last full bars loop through the blend, so a song that fades out still gets a full overlap. */
    LOOP_MIX("Loop mix", cut = false),

    /** B's vocal alone sings over A's instrumental, then B's beat comes in under its own voice. */
    ACAPELLA_MASHUP("A cappella mashup", cut = false),

    /** A's vocal alone carries over B's bass-less intro, then B's bass and full song come in under it. */
    VOCAL_CARRY("Vocal carry", cut = false),

    /** A stops dead mid-phrase, a beat of silence, and B's drop lands on the one. */
    POWER_CUT("Power cut", cut = true, preBars = 1, tailBars = 1),

    /**
     * Trickster only: B plays over A at full level (no bass, no vocal), cutting out on the last bar
     * of every 4; after the last gap B lands with everything on the one and A is gone.
     */
    WEAVE("Weave", cut = false, smooth = false),

    /** A line of A's voice loops, halves, and cuts to B's pickup two beats before its kick; planned by [VocalTease]. */
    VOCAL_TEASE("Vocal tease", cut = true, preBars = 4, tailBars = 1),

    /** The set opener only: one song's beat under another's voice, then that song's own beat (see [DoubleStart]). */
    DOUBLE_START("Double start", cut = false),

    /** B at twice A's tempo, on its beat, each at its own speed; planned by [OctaveMix]. */
    DOUBLE_TIME("Double-Time Mix", cut = false),

    /** The same into a song at half A's tempo. */
    HALF_TIME("Half-Time Mix", cut = false),
}

/** The loop a [Recipe.LOOP_MIX] repeats: 4 bars when the deck can hold them, else 2. */
object LoopMix {
    fun bars(t: TrackInfo) = if (16 * t.beatSec <= LOOP_CAPTURE_SEC - 0.1) 4 else 2
}

/** The two ways AutoDJ can play a set. */
enum class MixMode(val label: String) {
    /** Long crossfades, bass-drop mixes and speed ramp-ups; no tricks inside tracks. */
    SMOOTH("Smooth"),

    /** Trick-heavy: scratches, rolls, brakes, echo throws and DJ sound effects throughout. */
    TRICKSTER("Trickster"),
}

/**
 * How long a genre's blends run, the way DJs of that music mix it: techno over 64 bars (a couple
 * of minutes of patient EQ work), house and trance over 32 (so the bass swap, halfway, lands on
 * the 16-bar line), pop and Latin over 16, drum & bass, dubstep, hip-hop and rock short and on the
 * phrase. [options] are the lengths to try, longest first; the planner takes the one nearest
 * [target] that both songs have room for.
 */
class BlendLength(val target: Int, val options: List<Int>) {
    companion object {
        fun of(family: String, mode: MixMode): BlendLength {
            val (target, options) = when (family) {
                Genres.TECHNO -> 64 to listOf(64, 32, 16)
                Genres.HOUSE, Genres.TRANCE -> 32 to listOf(32, 16, 8)
                Genres.DNB, Genres.BASS, Genres.HIPHOP, Genres.ROCK -> 8 to listOf(8, 4)
                else -> 16 to listOf(16, 8)
            }
            // Trickster's tricks are the show, not the overlap: its blends run half as long.
            if (mode == MixMode.TRICKSTER) {
                val t = maxOf(8, target / 2)
                return BlendLength(t, options.filter { it <= maxOf(16, t) })
            }
            return BlendLength(target, options)
        }
    }
}

/** A labelled stretch of the transition timeline, in A's track seconds. */
class Phase(val label: String, val startSec: Double, val endSec: Double)

/**
 * The "AI" choice of transition: every recipe gets a score from how well it suits the genre,
 * the tempo match, the shape of both tracks' arrangements, and what was used recently.
 */
object DecisionEngine {
    private val byFamily: Map<String, Map<Recipe, Double>> = mapOf(
        Genres.HOUSE to mapOf(
            Recipe.BASS_SWAP_BLEND to 3.0, Recipe.PHASER_BLEND to 2.2, Recipe.BREAKDOWN_SWAP to 2.0, Recipe.LOOP_MIX to 2.0,
            Recipe.REVERB_WASH to 1.8, Recipe.ECHO_OUT to 1.6, Recipe.DROP_SWAP to 1.4, Recipe.FLANGER_BLEND to 1.2,
        ),
        Genres.TECHNO to mapOf(
            Recipe.BASS_SWAP_BLEND to 2.6, Recipe.BREAKDOWN_SWAP to 2.4, Recipe.FLANGER_BLEND to 2.2, Recipe.GATE_BUILD to 2.2,
            Recipe.LOOP_MIX to 2.0, Recipe.ECHO_OUT to 1.4, Recipe.REVERB_WASH to 1.4, Recipe.DROP_SWAP to 1.2,
        ),
        Genres.TRANCE to mapOf(
            Recipe.GATE_BUILD to 2.6, Recipe.BREAKDOWN_SWAP to 2.4, Recipe.BASS_SWAP_BLEND to 2.2, Recipe.ECHO_OUT to 2.0,
            Recipe.REVERB_WASH to 2.0, Recipe.DROP_SWAP to 2.0, Recipe.FLANGER_BLEND to 1.2,
        ),
        Genres.DNB to mapOf(
            Recipe.ECHO_OUT to 2.6, Recipe.DROP_SWAP to 2.4, Recipe.BACKSPIN_DROP to 2.2, Recipe.POWER_CUT to 2.0,
            Recipe.BASS_SWAP_BLEND to 1.6, Recipe.HARD_CUT to 1.4, Recipe.GATE_BUILD to 1.2,
        ),
        Genres.BASS to mapOf(
            Recipe.DROP_SWAP to 2.8, Recipe.BACKSPIN_DROP to 2.6, Recipe.POWER_CUT to 2.2, Recipe.ECHO_OUT to 2.2,
            Recipe.GATE_BUILD to 1.8, Recipe.HARD_CUT to 1.4, Recipe.SCRATCH_CUT to 1.2,
        ),
        Genres.HIPHOP to mapOf(
            Recipe.SCRATCH_CUT to 2.6, Recipe.HARD_CUT to 2.4, Recipe.BACKSPIN_DROP to 2.2, Recipe.BRAKE_STOP to 2.0,
            Recipe.POWER_CUT to 1.8, Recipe.ECHO_OUT to 1.6, Recipe.LOFI_FADE to 1.6,
        ),
        Genres.LATIN to mapOf(
            Recipe.ECHO_OUT to 2.2, Recipe.REVERB_WASH to 2.2, Recipe.BASS_SWAP_BLEND to 2.0, Recipe.HARD_CUT to 2.0,
            Recipe.BACKSPIN_DROP to 1.6, Recipe.LOOP_MIX to 1.6, Recipe.BRAKE_STOP to 1.4, Recipe.POWER_CUT to 1.2,
        ),
        Genres.POP to mapOf(
            Recipe.ECHO_OUT to 2.2, Recipe.BASS_SWAP_BLEND to 2.0, Recipe.DROP_SWAP to 1.8, Recipe.HARD_CUT to 1.6,
            Recipe.LOOP_MIX to 1.6, Recipe.BACKSPIN_DROP to 1.4, Recipe.BRAKE_STOP to 1.4, Recipe.FILTER_FADE to 1.2,
            Recipe.REVERB_WASH to 1.2, Recipe.POWER_CUT to 1.2,
        ),
        Genres.CHILL to mapOf(
            Recipe.PHASER_BLEND to 2.6, Recipe.LOFI_FADE to 2.2, Recipe.REVERB_WASH to 2.2, Recipe.FILTER_FADE to 1.6, Recipe.BREAKDOWN_SWAP to 1.4,
        ),
        Genres.ROCK to mapOf(
            Recipe.ECHO_OUT to 2.2, Recipe.FILTER_FADE to 2.0, Recipe.HARD_CUT to 1.8, Recipe.BRAKE_STOP to 1.6,
            Recipe.BACKSPIN_DROP to 1.2,
        ),
    )

    private val default = mapOf(Recipe.BASS_SWAP_BLEND to 2.0, Recipe.ECHO_OUT to 2.0, Recipe.FILTER_FADE to 1.5, Recipe.HARD_CUT to 1.4)

    /**
     * Indian party sets cut more than they blend: a drum fill into a hard cut is the signature,
     * then plain cuts, drop swaps and brakes.
     */
    private val indianCuts = mapOf(
        Recipe.DRUM_FILL_CUT to 3.2, Recipe.HARD_CUT to 2.4, Recipe.DROP_SWAP to 2.2, Recipe.BRAKE_STOP to 1.6, Recipe.ECHO_OUT to 1.6,
    )

    /** Blends that need the beats locked for their whole length. */
    private val needsBeatmatch = setOf(
        Recipe.BASS_SWAP_BLEND, Recipe.PHASER_BLEND, Recipe.FLANGER_BLEND, Recipe.BASS_DROP, Recipe.BREAKDOWN_SWAP, Recipe.LOOP_MIX, Recipe.ACAPELLA_MASHUP, Recipe.VOCAL_CARRY,
        Recipe.WEAVE,
    )

    private val vocalGenres = setOf(Genres.POP, Genres.HOUSE, Genres.HIPHOP, Genres.LATIN)

    /** Smooth mode: continuous blends; a cut is a rare exception, never twice running. */
    private const val SMOOTH_BLEND_BIAS = 1.5
    private const val SMOOTH_CUT_BIAS = -3.0
    private const val CUT_AFTER_CUT = -3.0

    /**
     * Trickster mode: cuts and tricks lead, but a run of cuts in a row stops flowing, so a blend
     * comes back after two.
     */
    private const val TRICK_CUT_BIAS = 1.0
    private const val TRICK_BLEND_BIAS = -1.0
    private const val THIRD_CUT = -6.0
    private const val BLEND_AFTER_BLEND = -1.5

    /** How strongly a genre's own moves are preferred over the mode's general leaning. */
    private const val GENRE_WEIGHT = 1.6

    /** A move that isn't one of the genre's own. */
    private const val OFF_STYLE = 0.0

    /** Smooth mode's cut penalty, partly given back for the Indian drum-fill cut: a rare accent among blends. */
    private const val INDIAN_SMOOTH_CUT = 1.0

    /** Mixes a Smooth set plays after a drum-fill cut before it may use another. */
    private const val DRUM_FILL_GAP = 4

    /**
     * [speed] is the rate B would need to match A (B's beats per A beat already folded in), so
     * A's loop must reach 1/[speed] to land on B's tempo. [keysFit]: the two keys are
     * compatible (after any pitch shift the planner may apply).
     */
    fun scores(
        a: TrackInfo,
        b: TrackInfo,
        beatmatched: Boolean,
        speed: Double,
        history: List<Recipe>,
        keysFit: Boolean = true,
        mode: MixMode = MixMode.SMOOTH,
        /** The genre whose moves the mix uses: the set's crate, or the incoming song's. */
        family: String = a.genreFamily,
    ): Map<Recipe, Double> {
        val base = (byFamily[family] ?: default).toMutableMap()
        // Every other style stays possible at a low score so a set never gets stuck on one.
        Recipe.entries.forEach { base.putIfAbsent(it, OFF_STYLE) }
        // Scratching is hip-hop's: anywhere else it breaks the flow.
        if (family != Genres.HIPHOP) base[Recipe.SCRATCH_CUT] = Double.NEGATIVE_INFINITY
        val rampTo = 1 / speed
        base[Recipe.LOOP_RAMP] = when {
            beatmatched || abs(rampTo - 1) > TransitionPlanner.MAX_RAMP -> Double.NEGATIVE_INFINITY
            // The new song keeps its tempo: the old one's loop speeds up like a build, or winds down to it.
            else -> 2.8
        }
        base[Recipe.VOCAL_SWAP] = when {
            !beatmatched || !keysFit -> Double.NEGATIVE_INFINITY // two vocals must share tempo and key
            family in vocalGenres -> 3.0
            else -> 2.3
        }
        // The mashup is the vocal swap's bolder cousin: a little rarer, under the same rules.
        base[Recipe.ACAPELLA_MASHUP] = when {
            !beatmatched || !keysFit -> Double.NEGATIVE_INFINITY
            family in vocalGenres -> 2.4
            else -> 1.6
        }
        // A voice riding into the next song is a Smooth move: Trickster's blends are too short for it.
        base[Recipe.VOCAL_CARRY] = when {
            !beatmatched || !keysFit || mode != MixMode.SMOOTH -> Double.NEGATIVE_INFINITY
            family in vocalGenres -> 2.4
            else -> 1.6
        }
        // Whether B has a drop to land on is checked by the planner when it picks B's entry.
        base[Recipe.BASS_DROP] = if (mode == MixMode.SMOOTH) 3.4 else 1.8
        // The weave is a trick: Trickster only.
        base[Recipe.WEAVE] = if (mode == MixMode.TRICKSTER) 2.4 else Double.NEGATIVE_INFINITY
        // Word play needs a word both songs sing; the planner finds that itself, from their lyrics.
        base[Recipe.WORD_PLAY] = Double.NEGATIVE_INFINITY
        // So is the vocal tease: the planner scores the line it finds against these.
        base[Recipe.VOCAL_TEASE] = Double.NEGATIVE_INFINITY
        // The double-time and half-time mixes too: it takes two tempos an octave apart.
        OctaveMix.RECIPES.forEach { base[it] = Double.NEGATIVE_INFINITY }
        // The Double start opens a set; it is never a mix between two songs.
        base[Recipe.DOUBLE_START] = Double.NEGATIVE_INFINITY
        // The regional drums are for music with a regional flavour (Indian, Latin, Arabic) only.
        val indian = SfxDressing.regional(a) || SfxDressing.regional(b)
        if (indian) indianCuts.forEach { (r, s) -> base[r] = maxOf(base[r] ?: 0.0, s) }
        else base[Recipe.DRUM_FILL_CUT] = Double.NEGATIVE_INFINITY
        val crossGenre = a.genreFamily != b.genreFamily
        val entryBar = b.firstPhraseBar
        val bIntroBars = b.introEndBar - entryBar
        val aOutroBars = a.musicEndBar - a.outroStartBar
        val aOutroEnergy = a.barEnergy.getOrElse(a.outroStartBar - 1) { 1f }
        // The genre's own moves (and the special ones set above) count most, so a techno set
        // sounds like techno even in Trickster: their scores outweigh the mode's general leaning.
        return base.mapValues { (r, raw) ->
            val s = raw * GENRE_WEIGHT
            var score = s
            if (!beatmatched && r in needsBeatmatch) score = Double.NEGATIVE_INFINITY
            // Long overlaps in clashing keys sound out of tune.
            if (!keysFit && !r.cut) score -= 1.2
            if (!beatmatched && r == Recipe.FILTER_FADE) score += 1.5
            // Two different grooves overlapping clash; switch cleanly instead.
            if (crossGenre) score += if (r.cut) 0.8 else if (r == Recipe.FILTER_FADE) -0.5 else -1.0
            // B comes in loud: there is no intro to blend over, so cut instead.
            if (bIntroBars < 8) score += if (r.cut) 1.0 else -1.5
            // A long, gentle outro is made for blending.
            if (aOutroBars >= 16) score += if (r.cut) -0.3 else 0.8
            // A is still pumping right up to the outro: a dramatic cut lands better.
            if (aOutroEnergy >= 0.85f && r.cut) score += 0.5
            if (history.lastOrNull() == r) score -= 2.5
            else if (r in history.takeLast(4)) score -= 1.5 // a set should keep changing moves
            if (indian && !r.cut) score -= 0.5
            when (mode) {
                MixMode.SMOOTH -> {
                    score += if (r.smooth) SMOOTH_BLEND_BIAS else SMOOTH_CUT_BIAS
                    // Even a smooth Indian set keeps its drum-fill cuts.
                    if (r == Recipe.DRUM_FILL_CUT) score = if (r in history.takeLast(DRUM_FILL_GAP)) Double.NEGATIVE_INFINITY else score + INDIAN_SMOOTH_CUT
                    if (!r.smooth && history.lastOrNull()?.smooth == false) score += CUT_AFTER_CUT
                }
                MixMode.TRICKSTER -> {
                    val blend = r.smooth && r != Recipe.LOOP_RAMP
                    score += if (blend) TRICK_BLEND_BIAS else TRICK_CUT_BIAS
                    val lastWasBlend = history.lastOrNull()?.let { it.smooth && it != Recipe.LOOP_RAMP } == true
                    if (blend && lastWasBlend) score += BLEND_AFTER_BLEND
                    if (!blend && history.size >= 2 && history.takeLast(2).none { it.smooth && it != Recipe.LOOP_RAMP }) score += THIRD_CUT
                }
            }
            score + jitter(a, b, r)
        }
    }


    /** Small, repeatable variety: the same pair always gets the same choice. */
    private fun jitter(a: TrackInfo, b: TrackInfo, r: Recipe): Double =
        ((a.uri + b.uri + r.name).hashCode() and 0xffff) / 65535.0 * 0.3
}

/** Builds both decks' automation for a recipe. A's times are A track seconds, B's are B's. */
internal class RecipeBuilder(
    private val a: TrackInfo,
    private val b: TrackInfo,
    /** A time at which B starts playing. */
    private val exitSec: Double,
    private val entrySec: Double,
    tempoMultiple: Double,
    beatmatched: Boolean,
) {
    class Built(
        val aPlan: FxPlan,
        val bPlan: FxPlan,
        val startSec: Double,
        val endSec: Double,
        val phases: List<Phase>,
        /** Deck A playback speed over A time, for tempo ramps. */
        val speedRamp: Ramp? = null,
        /** A time when B is fully in and A's dry signal is gone (effect tails may ring on). */
        val handoverSec: Double = endSec,
    )

    private val bar = a.barSec
    private val beat = a.beatSec
    private val ratio = if (beatmatched) tempoMultiple * b.beatSec / a.beatSec else 1.0

    /**
     * How long A and B both sound when B drops in: a bar when the beats are locked, two beats
     * when they aren't. The crossfade is equal-power, so the two are never both near full volume,
     * and B's bass only comes up as A fades (one bassline at a time). The
     * echo and reverb tails ring on after A's dry signal has gone.
     */
    private val overlapSec = if (beatmatched) a.barSec else 2 * a.beatSec

    /** The B track time that plays alongside A track time [aSec]. */
    private fun toB(aSec: Double) = entrySec + (aSec - exitSec) * ratio

    private fun aPlan(gain: List<Ramp>, bass: List<Ramp>, events: List<FxEvent>) =
        FxPlan(a.beatSec, a.downbeatSec, Lane(gain, 1f), Lane(bass, 1f), events)

    private fun bPlan(gain: List<Ramp>, bass: List<Ramp>, events: List<FxEvent>) =
        FxPlan(b.beatSec, b.downbeatSec, Lane(gain, 1f), Lane(bass, 1f), events)

    /** B comes in on the exit point and crossfades up while A's dry signal fades out ([overlapSec]). */
    private fun bDropIn(extra: List<FxEvent> = emptyList()) =
        bPlan(
            listOf(Ramp(entrySec, entrySec + overlapSec * ratio, 0f, 1f, Law.CONSTANT_POWER)),
            // B's bass stays low while A still sounds, then rises as A goes.
            listOf(Ramp(entrySec, entrySec + overlapSec * ratio, 0f, 1f, Law.POWER)),
            extra,
        )

    /** A's dry signal crossfades out over [overlapSec] from [at] (effect tails keep ringing). */
    private fun aOutAt(at: Double) = listOf(Ramp(at, at + overlapSec, 1f, 0f, Law.CONSTANT_POWER))

    /** A cut that doesn't click: 12 ms. */
    private fun aCutAt(at: Double) = listOf(Ramp(at, at + CUT_SEC, 1f, 0f))

    private fun bCutIn(extra: List<FxEvent> = emptyList()) =
        bPlan(listOf(Ramp(entrySec, entrySec + CUT_SEC, 0f, 1f)), emptyList(), extra)

    /** [drum]: the regional drum for a [Recipe.DRUM_FILL_CUT]. */
    fun build(recipe: Recipe, mixBars: Int, rampBars: Int = 8, rampTo: Double = 1.0, drum: FxType = FxType.DHOL, short: Boolean = false): Built {
        val built = recipeFor(recipe, mixBars, rampBars, rampTo, drum, short)
        // Keep A running (silent, dry) until its echo and reverb tails have died away, so the
        // deck never stops mid-tail. A track that ends sooner simply ends the transition then.
        val tailEnd = built.aPlan.events.maxOfOrNull { e ->
            when (e.type) {
                FxType.ECHO -> e.end + e.p1 * beat * ln(0.001) / ln(e.p2.coerceIn(0.05f, 0.95f).toDouble())
                FxType.REVERB -> e.end + e.p1
                else -> e.end
            }
        } ?: built.endSec
        val end = maxOf(built.endSec, minOf(tailEnd, a.durationSec - 0.1))
        return Built(built.aPlan, built.bPlan, built.startSec, end, built.phases, built.speedRamp, handoverSec = built.handoverSec)
    }

    private fun recipeFor(recipe: Recipe, mixBars: Int, rampBars: Int, rampTo: Double, drum: FxType, short: Boolean): Built = when (recipe) {
        // Word play is timed by the planner, the vocal tease by [VocalTease], the Double start by [DoubleStart] and the octave mixes by [OctaveMix]; here they are a clean cut.
        Recipe.HARD_CUT, Recipe.WORD_PLAY, Recipe.VOCAL_TEASE, Recipe.DOUBLE_START, Recipe.DOUBLE_TIME, Recipe.HALF_TIME -> hardCut()
        Recipe.DROP_SWAP -> dropSwap()
        Recipe.BRAKE_STOP -> brakeStop()
        Recipe.DRUM_FILL_CUT -> drumFillCut(drum)
        Recipe.BREAKDOWN_SWAP -> breakdownSwap()
        Recipe.LOOP_RAMP -> loopRamp(rampBars, rampTo)
        Recipe.VOCAL_SWAP -> vocalSwap(short)
        Recipe.BASS_DROP -> bassDrop(mixBars - 1)
        Recipe.WEAVE -> weave(mixBars)
        Recipe.BASS_SWAP_BLEND, Recipe.PHASER_BLEND, Recipe.FLANGER_BLEND -> blend(recipe, mixBars)
        Recipe.FILTER_FADE -> filterFade(mixBars)
        Recipe.LOFI_FADE -> lofiFade(mixBars)
        Recipe.ECHO_OUT -> echoOut()
        Recipe.REVERB_WASH -> reverbWash()
        Recipe.LOOP_MIX -> loopMix(mixBars)
        Recipe.ACAPELLA_MASHUP -> acapellaMashup()
        Recipe.VOCAL_CARRY -> vocalCarry()
        Recipe.POWER_CUT -> powerCut()
        Recipe.GATE_BUILD -> gateBuild()
        Recipe.BACKSPIN_DROP -> backspin()
        Recipe.SCRATCH_CUT -> scratch()
    }

    /**
     * The crossfade under every blend: across exactly [e, end], A goes 100% → 0% while B goes
     * 0% → 100% on matching equal-power curves (both ~71% at the midpoint), so one song hands
     * over to the other steadily with no dip, jump or wait. Effects only decorate this.
     */
    private fun crossfade(e: Double, end: Double): Pair<List<Ramp>, List<Ramp>> =
        listOf(Ramp(e, end, 1f, 0f, Law.CONSTANT_POWER)) to listOf(Ramp(toB(e), toB(end), 0f, 1f, Law.CONSTANT_POWER))

    /** Crossfade with B's lows trimmed for the first quarter, and the basslines swapped at the midpoint. */
    private fun blend(recipe: Recipe, mixBars: Int): Built {
        val e = exitSec
        val mid = e + mixBars / 2 * bar
        val end = e + mixBars * bar
        val (aGain, bGain) = crossfade(e, end)
        val aEvents = when (recipe) {
            Recipe.PHASER_BLEND -> listOf(
                FxEvent(FxType.PHASER, mid, end, 0f, 0.8f, p1 = 0.3f),
                FxEvent(FxType.TREMOLO, end - 2 * bar, end, 0f, 0.4f, p1 = 0.5f),
            )
            Recipe.FLANGER_BLEND -> listOf(FxEvent(FxType.FLANGER, mid, end, 0f, 0.7f, p1 = 0.25f))
            else -> emptyList()
        }
        // Three-band EQ, as a DJ rides it: one song's mids in front at a time (A's until the bass
        // swap, then B's), and A's highs eased down after the swap to make room for B's.
        val aEq = listOf(
            FxEvent(FxType.MID_CUT, mid, end, 0f, BLEND_MID_CUT),
            FxEvent(FxType.TREBLE_CUT, mid, end, 0f, BLEND_TREBLE_CUT),
        )
        val aOut = aPlan(
            gain = aGain,
            bass = listOf(Ramp(mid - beat / 2, mid + beat / 2, 1f, 0f)),
            events = aEvents + aEq,
        )
        // B's lows are trimmed only at first, so its music is heard straight away; its mids wait
        // behind A's until the swap.
        val bIn = bPlan(
            gain = bGain,
            bass = listOf(Ramp(toB(mid - beat / 2), toB(mid + beat / 2), 0f, 1f)),
            events = listOf(
                FxEvent(FxType.HIGH_PASS, toB(e), toB(e + (mid - e) / 2), 0.4f, 0f),
                FxEvent(FxType.MID_CUT, toB(e), toB(mid), BLEND_MID_CUT, 0f),
            ),
        )
        val outLabel = when (recipe) {
            Recipe.PHASER_BLEND -> "Phaser out"
            Recipe.FLANGER_BLEND -> "Flanger out"
            else -> "Fade out"
        }
        return Built(
            aOut, bIn, e, end,
            listOf(
                Phase("Filter in", e, mid),
                Phase("Bass swap", mid, mid + 2 * bar),
                Phase(outLabel, mid + 2 * bar, end),
            ),
        )
    }

    /** Different tempos: A sinks under a low-pass into reverb while B opens up from a high-pass. */
    private fun filterFade(mixBars: Int): Built {
        val e = exitSec
        val mid = e + mixBars / 2.0 * bar
        val end = e + mixBars * bar
        val (aGain, bGain) = crossfade(e, end)
        val aOut = aPlan(
            gain = aGain,
            // The low-pass keeps A's bass: swap it out where B's high-pass opens, one bassline at a time.
            bass = listOf(Ramp(mid - beat, mid, 1f, 0f)),
            events = listOf(
                FxEvent(FxType.LOW_PASS, e, end, 0f, 0.85f),
                FxEvent(FxType.REVERB, mid, end, 0f, 0.6f, p1 = 3.0f),
            ),
        )
        val bIn = bPlan(
            gain = bGain,
            bass = listOf(Ramp(toB(mid - beat), toB(mid), 0f, 1f)),
            events = listOf(FxEvent(FxType.HIGH_PASS, toB(e), toB(mid), 0.45f, 0f)),
        )
        return Built(aOut, bIn, e, end, listOf(Phase("Filters cross", e, mid), Phase("Reverb wash", mid, end)))
    }

    /** A degrades into a crushed, darker version of itself as B comes in. */
    private fun lofiFade(mixBars: Int): Built {
        val e = exitSec
        val mid = e + mixBars / 2.0 * bar
        val end = e + mixBars * bar
        val (aGain, bGain) = crossfade(e, end)
        val aOut = aPlan(
            gain = aGain,
            // One bassline at a time: A's goes as B's comes in, halfway.
            bass = listOf(Ramp(mid - beat, mid, 1f, 0f)),
            events = listOf(
                FxEvent(FxType.LOFI, e, end, 0f, 1f, p1 = 6f, p2 = 8f),
                FxEvent(FxType.LOW_PASS, mid, end, 0f, 0.6f),
            ),
        )
        val bIn = bPlan(
            gain = bGain,
            bass = listOf(Ramp(toB(mid - beat), toB(mid), 0f, 1f)),
            events = listOf(FxEvent(FxType.HIGH_PASS, toB(e), toB(e + (mid - e) / 2), 0.4f, 0f)),
        )
        return Built(aOut, bIn, e, end, listOf(Phase("Lo-fi crush", e, mid), Phase("Fade out", mid, end)))
    }

    /** A's last bar rolls tighter while echoes build; A drops out on the one, B slams in, echoes ring on. */
    private fun echoOut(): Built {
        val p = exitSec
        val aOut = aPlan(
            gain = aOutAt(p),
            bass = listOf(Ramp(p - bar, p - bar + beat, 1f, 0f)),
            events = listOf(
                FxEvent(FxType.ECHO, p - 2 * bar, p, 0f, 1f, p1 = 0.75f, p2 = 0.55f),
                FxEvent(FxType.LOOP_ROLL, p - bar, p - bar / 2, p1 = 1f),
                FxEvent(FxType.LOOP_ROLL, p - bar / 2, p, p1 = 0.5f),
                FxEvent(FxType.REVERB, p - bar, p, 0f, 0.5f, p1 = 2.4f),
            ),
        )
        val bIn = bDropIn(listOf(FxEvent(FxType.HIGH_PASS, entrySec, toB(p + bar), 0.5f, 0f)))
        return Built(
            aOut, bIn, p - 2 * bar, p + 4 * bar,
            listOf(Phase("Echo", p - 2 * bar, p - bar), Phase("Roll", p - bar, p), Phase("Crossfade · echo tail", p, p + bar)),
            handoverSec = p + bar,
        )
    }

    /**
     * A soaks in a long reverb that swells over its last two bars (its top end dulling a little), its
     * dry sound gone on the one, so only the wash rings on while B comes in under it.
     */
    private fun reverbWash(): Built {
        val p = exitSec
        val aOut = aPlan(
            gain = aOutAt(p),
            bass = listOf(Ramp(p - bar, p - bar + beat, 1f, 0f)),
            events = listOf(
                FxEvent(FxType.REVERB, p - 2 * bar, p, 0.2f, 1f, p1 = WASH_SEC),
                FxEvent(FxType.LOW_PASS, p - bar, p, 0f, 0.35f),
            ),
        )
        val bIn = bDropIn(listOf(FxEvent(FxType.HIGH_PASS, entrySec, toB(p + 2 * bar), 0.5f, 0f)))
        return Built(
            aOut, bIn, p - 2 * bar, p + 4 * bar,
            listOf(Phase("Reverb swells", p - 2 * bar, p), Phase("Wash · B in", p, p + 2 * bar)),
            handoverSec = p + bar,
        )
    }

    /**
     * A's bars from the exit, looped ([LoopMix.bars]) for the whole blend, so a song that fades out
     * still has a full groove for B to ride in over. Otherwise it is a bass-swap blend: the same
     * crossfade, EQ and bass swap.
     */
    private fun loopMix(mixBars: Int): Built {
        val base = blend(Recipe.BASS_SWAP_BLEND, mixBars)
        val loop = FxEvent(FxType.LOOP_ROLL, exitSec, base.endSec, p1 = LoopMix.bars(a) * 4f)
        return Built(
            base.aPlan.withEvents(listOf(loop)), base.bPlan, base.startSec, base.endSec,
            listOf(Phase("Loop · B in", exitSec, exitSec + mixBars / 2 * bar)) + base.phases.drop(1),
            handoverSec = base.handoverSec,
        )
    }

    /**
     * B's vocal alone (its stems, or the centre of a stereo mix) sings over A's instrumental for 8
     * bars: a live mashup. Both stay up, since A is only its music and B only its voice. Then B's
     * own beat comes in under its singer, the basslines swap, and A eases out over 8 bars.
     */
    private fun acapellaMashup(): Built {
        val e = exitSec
        val swap = e + 8 * bar
        val end = e + 16 * bar
        val aOut = aPlan(
            // Never both near full: A dips under B's voice as B's beat arrives, then fades out.
            gain = listOf(Ramp(swap, swap + bar, 1f, MASHUP_VOICE), Ramp(swap + bar, end, MASHUP_VOICE, 0f, Law.CONSTANT_POWER)),
            bass = listOf(Ramp(swap - beat / 2, swap + beat / 2, 1f, 0f)),
            events = listOf(
                FxEvent(FxType.VOCAL_CUT, e, e + bar, 0f, 1f),
                FxEvent(FxType.VOCAL_CUT, e + bar, end, 1f, 1f),
            ),
        )
        val bIn = bPlan(
            gain = listOf(
                Ramp(toB(e), toB(e + bar), 0f, MASHUP_VOICE, Law.CONSTANT_POWER),
                // B rises past A only once A has dipped.
                Ramp(toB(swap + bar), toB(swap + 2 * bar), MASHUP_VOICE, 1f),
            ),
            bass = listOf(Ramp(toB(swap - beat / 2), toB(swap + beat / 2), 0f, 1f)),
            events = listOf(
                FxEvent(FxType.VOCAL_ISOLATE, toB(e), toB(swap), 1f, 1f),
                FxEvent(FxType.VOCAL_ISOLATE, toB(swap), toB(swap + bar), 1f, 0f),
            ),
        )
        return Built(
            aOut, bIn, e, end,
            listOf(Phase("A cappella over A", e, swap), Phase("Beat swap", swap, swap + 2 * bar), Phase("A out", swap + 2 * bar, end)),
        )
    }

    /**
     * The mashup the other way round: A's vocal alone sings over B's intro for 8 bars, with B's bass
     * held back. Then B's bass and full song come in under the voice as it fades over 8 more.
     */
    private fun vocalCarry(): Built {
        val e = exitSec
        val swap = e + 8 * bar
        val end = e + 16 * bar
        val aOut = aPlan(
            gain = listOf(Ramp(e, e + bar, 1f, MASHUP_VOICE), Ramp(swap, end, MASHUP_VOICE, 0f, Law.CONSTANT_POWER)),
            bass = listOf(Ramp(e, e + bar, 1f, 0f)),
            events = listOf(
                FxEvent(FxType.VOCAL_ISOLATE, e, e + bar, 0f, 1f),
                FxEvent(FxType.VOCAL_ISOLATE, e + bar, end, 1f, 1f),
            ),
        )
        val bIn = bPlan(
            gain = listOf(
                Ramp(toB(e), toB(e + bar), 0f, MASHUP_VOICE, Law.CONSTANT_POWER),
                Ramp(toB(swap), toB(swap + bar), MASHUP_VOICE, 1f),
            ),
            bass = listOf(Ramp(toB(swap - beat / 2), toB(swap + beat / 2), 0f, 1f)),
            events = emptyList(),
        )
        return Built(
            aOut, bIn, e, end,
            listOf(Phase("A's vocal over B", e, swap), Phase("B's beat in", swap, swap + 2 * bar), Phase("Vocal fades", swap + 2 * bar, end)),
        )
    }

    /** A stops dead a beat before the bar line, with no brake or effect: a beat of silence, then B's drop on the one. */
    private fun powerCut(): Built {
        val p = exitSec
        val stop = p - beat
        val aOut = aPlan(gain = aCutAt(stop), bass = emptyList(), events = listOf(FxEvent(FxType.MUTE, stop, p + GAP_HOLD_SEC)))
        return Built(
            aOut, bCutIn(), stop, p + bar,
            listOf(Phase("Dead stop", stop, p), Phase("B's drop", p, p + bar)),
            handoverSec = p,
        )
    }

    /** Two bars of tightening gate and rising high-pass build tension, then B crossfades in. */
    private fun gateBuild(): Built {
        val p = exitSec
        val aOut = aPlan(
            gain = aOutAt(p),
            bass = emptyList(),
            events = listOf(
                FxEvent(FxType.GATE, p - 2 * bar, p - bar, 0.4f, 1f, p1 = 0.5f),
                FxEvent(FxType.GATE, p - bar, p, 1f, 1f, p1 = 0.25f),
                FxEvent(FxType.HIGH_PASS, p - 2 * bar, p, 0f, 0.7f),
                FxEvent(FxType.REVERB, p - bar, p, 0f, 0.8f, p1 = 3.0f),
            ),
        )
        return Built(
            aOut, bDropIn(), p - 2 * bar, p + 2 * bar,
            listOf(Phase("Gate 1/8", p - 2 * bar, p - bar), Phase("Gate 1/16", p - bar, p), Phase("Crossfade", p, p + bar)),
            handoverSec = p + bar,
        )
    }

    /** A's platter is spun backwards to a stop; B drops on the downbeat. */
    private fun backspin(): Built {
        val p = exitSec
        // The spun-back record has stopped: A doesn't resume, and B lands on the one at full.
        val aOut = aPlan(
            gain = aCutAt(p),
            bass = emptyList(),
            events = listOf(
                FxEvent(FxType.BACKSPIN, p - 2 * beat, p, p1 = 3f),
                FxEvent(FxType.REVERB, p - 2 * beat, p, 0.3f, 0.6f, p1 = 1.8f),
            ),
        )
        return Built(
            aOut, bCutIn(), p - 2 * beat, p + bar,
            listOf(Phase("Backspin", p - 2 * beat, p), Phase("B drops", p, p + bar)),
            handoverSec = p,
        )
    }

    /**
     * Captures A's bar before the ramp and loops it while the deck's speed ramps to B's tempo
     * (key-locked). The loop halves as it goes (1 bar → 2 → 1 → ½ beat) under a rising high-pass,
     * so the stretch sounds like a build; B drops on the loop's downbeat at its own tempo.
     */
    private fun loopRamp(rampBars: Int, rampTo: Double): Built {
        val p = exitSec
        val s = p - rampBars * bar
        val half = p - rampBars / 2.0 * bar
        val aOut = aPlan(
            gain = aOutAt(p),
            bass = listOf(Ramp(p - bar, p - bar + beat, 1f, 0.2f)),
            events = listOf(
                FxEvent(FxType.LOOP_ROLL, s, half, p1 = 4f),
                FxEvent(FxType.LOOP_ROLL, half, p - bar, p1 = 2f),
                FxEvent(FxType.LOOP_ROLL, p - bar, p - bar / 2, p1 = 1f),
                FxEvent(FxType.LOOP_ROLL, p - bar / 2, p, p1 = 0.5f),
                FxEvent(FxType.HIGH_PASS, s, p, 0f, 0.75f),
                FxEvent(FxType.REVERB, p - bar, p, 0f, 0.6f, p1 = 2.0f),
            ),
        )
        val bIn = bDropIn(listOf(FxEvent(FxType.HIGH_PASS, entrySec, entrySec + bar, 0.4f, 0f)))
        // The ramp finishes a bar early so the last bar already runs at B's tempo.
        val speed = Ramp(s + bar, p - bar, 1f, rampTo.toFloat())
        return Built(
            aOut, bIn, s, p + bar,
            listOf(Phase("Loop", s, s + bar), Phase("Ramp → B tempo", s + bar, p - bar), Phase("Roll", p - bar, p), Phase("Crossfade", p, p + bar)),
            speedRamp = speed,
            handoverSec = p + bar,
        )
    }

    /**
     * 8 bars of B's vocal (centre, vocal band only) over A's beat with A's own vocal cut out,
     * then the beats swap: bass lines change over and B opens to full range. It is still one
     * continuous crossfade: B is heard (vocal-forward, music underneath) from the first beat and
     * rises, while A, its own vocal cut, eases down across the whole 16 bars.
     */
    private fun vocalSwap(short: Boolean): Built {
        if (short) return shortVocalSwap()
        val e = exitSec
        val swap = e + 6 * bar
        val end = e + 12 * bar
        val (aGain, bGain) = crossfade(e, end)
        val aOut = aPlan(
            gain = aGain,
            bass = listOf(Ramp(swap - beat / 2, swap + beat / 2, 1f, 0f)),
            events = listOf(
                FxEvent(FxType.VOCAL_CUT, e, e + 2 * bar, 0f, 1f),
                FxEvent(FxType.VOCAL_CUT, e + 2 * bar, end, 1f, 1f),
            ),
        )
        // Vocal emphasised, not isolated: B's own music stays audible underneath its singer.
        val bIn = bPlan(
            gain = bGain,
            bass = listOf(Ramp(toB(swap - beat / 2), toB(swap + beat / 2), 0f, 1f)),
            events = listOf(
                FxEvent(FxType.VOCAL_ISOLATE, toB(e), toB(e + 4 * bar), 0.5f, 0.5f),
                FxEvent(FxType.VOCAL_ISOLATE, toB(e + 4 * bar), toB(swap), 0.5f, 0f),
            ),
        )
        return Built(
            aOut, bIn, e, end,
            listOf(Phase("A vocal out · B vocal in", e, swap), Phase("Beat swap", swap, swap + 2 * bar), Phase("A out", swap + 2 * bar, end)),
        )
    }

    /**
     * Trickster's vocal swap: B comes in clean (no vocal-only filtering) with just its bass held
     * back for [SHORT_SWAP_BARS] while A's vocal drops out, long enough to notice the new singer on the
     * old beat; then the beats swap and A is gone 2 bars later. Longer than that sounds muffled.
     */
    private fun shortVocalSwap(): Built {
        val e = exitSec
        val swap = e + SHORT_SWAP_BARS * bar
        val end = swap + 2 * bar
        val (aGain, bGain) = crossfade(e, end)
        val aOut = aPlan(
            gain = aGain,
            bass = listOf(Ramp(swap - beat / 2, swap + beat / 2, 1f, 0f)),
            events = listOf(FxEvent(FxType.VOCAL_CUT, e, e + bar, 0f, 1f), FxEvent(FxType.VOCAL_CUT, e + bar, end, 1f, 1f)),
        )
        val bIn = bPlan(gain = bGain, bass = listOf(Ramp(toB(swap - beat / 2), toB(swap + beat / 2), 0f, 1f)), events = emptyList())
        return Built(
            aOut, bIn, e, end,
            listOf(Phase("A vocal out · B in", e, swap), Phase("Beat swap", swap, swap + bar), Phase("A out", swap + bar, end)),
        )
    }

    /**
     * [lead] bars of B's intro (lows filtered off) rise over A while A eases down under a rising
     * high-pass; in the last bar both basslines are gone (tension); B's drop lands on [exitSec] +
     * [lead] bars with its full bass.
     */
    private fun bassDrop(lead: Int): Built {
        val e = exitSec
        val d = e + lead * bar
        val end = d + bar
        // Plain crossfade over the lead-in, landing exactly on B's drop.
        val (aGain, bGain) = crossfade(e, d)
        val aOut = aPlan(
            gain = aGain,
            bass = listOf(Ramp(d - bar, d - bar + beat / 2, 1f, 0f)),
            events = listOf(FxEvent(FxType.HIGH_PASS, d - 4 * bar, d, 0f, 0.5f)),
        )
        // B's lows trimmed only for the first half of the lead-in; its bass proper lands on the drop.
        val bIn = bPlan(
            gain = bGain,
            bass = listOf(Ramp(toB(d) - 0.01, toB(d), 0f, 1f)),
            events = listOf(FxEvent(FxType.HIGH_PASS, toB(e), toB(e + lead / 2.0 * bar), 0.4f, 0f)),
        )
        return Built(
            aOut, bIn, e, end,
            listOf(Phase("Crossfade", e, d - bar), Phase("No bass", d - bar, d), Phase("Drop", d, end)),
            handoverSec = d,
        )
    }

    /**
     * B over A at full level from the first beat, with no bass and no vocal, cutting out on the
     * last bar of every [WEAVE_EVERY] (so [mixBars] = 8 gives two gaps). On the bar line after the
     * last gap B lands with its bass and voice, and A stops.
     */
    private fun weave(mixBars: Int): Built {
        val e = exitSec
        val end = e + mixBars * bar
        val click = 0.03
        val bGain = buildList {
            add(Ramp(toB(e), toB(e) + click, 0f, 1f))
            for (k in WEAVE_EVERY - 1 until mixBars step WEAVE_EVERY) {
                val out = toB(e + k * bar)
                val back = toB(e + (k + 1) * bar)
                add(Ramp(out, out + click, 1f, 0f))
                add(Ramp(back, back + click, 0f, 1f))
            }
        }
        val aOut = aPlan(gain = aCutAt(end), bass = emptyList(), events = emptyList())
        val bIn = bPlan(
            gain = bGain,
            bass = listOf(Ramp(toB(end) - 0.01, toB(end), 0f, 1f)),
            events = listOf(FxEvent(FxType.VOCAL_CUT, toB(e), toB(end), 1f, 1f)),
        )
        return Built(
            aOut, bIn, e, end + beat,
            listOf(Phase("Weave", e, end), Phase("B lands", end, end + beat)),
            handoverSec = end,
        )
    }

    /** A stops dead on the bar line and B starts on it. */
    private fun hardCut(): Built {
        val p = exitSec
        return Built(
            aPlan(aCutAt(p), emptyList(), emptyList()), bCutIn(), p, p + beat,
            listOf(Phase("Cut", p, p + beat)),
            handoverSec = p + CUT_SEC,
        )
    }

    /**
     * A builds as if into its own drop (a rising high-pass, the roll tightening), half a beat of
     * silence, and B's drop lands where A's would have.
     */
    private fun dropSwap(): Built {
        val p = exitSec
        val gap = p - beat / 2
        val aOut = aPlan(
            gain = aCutAt(p),
            bass = listOf(Ramp(p - bar, p - bar + beat / 2, 1f, 0.4f)),
            events = listOf(
                FxEvent(FxType.HIGH_PASS, p - 2 * bar, gap, 0f, 0.5f),
                FxEvent(FxType.LOOP_ROLL, p - bar / 2, p - bar / 4, p1 = 0.5f),
                FxEvent(FxType.LOOP_ROLL, p - bar / 4, gap, p1 = 0.25f),
                FxEvent(FxType.MUTE, gap, p + GAP_HOLD_SEC),
            ),
        )
        return Built(
            aOut, bCutIn(), p - 2 * bar, p + bar,
            listOf(Phase("A builds", p - 2 * bar, p - bar / 2), Phase("Roll", p - bar / 2, gap), Phase("Gap", gap, p), Phase("B's drop", p, p + bar)),
            handoverSec = p,
        )
    }

    /** A's platter brakes to a stop, half a beat of silence, then B on the one. */
    private fun brakeStop(): Built {
        val p = exitSec
        val stop = p - beat / 2
        val aOut = aPlan(
            gain = aCutAt(p),
            bass = emptyList(),
            events = listOf(
                FxEvent(FxType.BRAKE, p - 2 * beat, stop),
                FxEvent(FxType.REVERB, p - 2 * beat, stop, 0.2f, 0.5f, p1 = 1.6f),
                FxEvent(FxType.MUTE, stop, p + GAP_HOLD_SEC),
            ),
        )
        return Built(
            aOut, bCutIn(), p - 2 * beat, p + bar,
            listOf(Phase("Brake", p - 2 * beat, stop), Phase("Gap", stop, p), Phase("B on the one", p, p + bar)),
            handoverSec = p,
        )
    }

    /**
     * The roadshow cut: A's bass eases off under a [drum] fill over its last bar; B comes in on
     * the one under the drum's accents (the dappu's "teen maar", a unison dhol or marfa hit).
     */
    private fun drumFillCut(drum: FxType): Built {
        val p = exitSec
        val aOut = aPlan(
            gain = aCutAt(p),
            bass = listOf(Ramp(p - bar, p - bar + beat / 2, 1f, 0.3f)),
            events = listOf(
                FxEvent(FxType.HIGH_PASS, p - bar, p, 0.05f, 0.4f),
                FxEvent(drum, p - bar, p, 0.7f, 0.95f, p1 = Drum.FILL),
            ),
        )
        // The accents ride on B, so they land on B's own beats.
        val bIn = bCutIn(listOf(FxEvent(drum, entrySec, entrySec + b.barSec, 0.95f, 0.95f, p1 = Drum.HIT)))
        return Built(
            aOut, bIn, p - bar, p + bar,
            listOf(Phase("${drum.label} fill", p - bar, p), Phase("Cut · ${drum.label} hits", p, p + bar)),
            handoverSec = p,
        )
    }

    /**
     * Over A's breakdown (no beat, little bass), B's beat comes in within two bars and carries
     * the floor while the breakdown drops back as it does, then fades out under a rising
     * high-pass across the eight bars.
     */
    private fun breakdownSwap(): Built {
        val e = exitSec
        val end = e + 8 * bar
        val aOut = aPlan(
            // Down as B's beat comes up over two bars (never both near full), then a quiet fade under B.
            gain = listOf(Ramp(e, e + 2 * bar, 1f, 0.2f, Law.CONSTANT_POWER), Ramp(e + 2 * bar, end, 0.2f, 0f)),
            bass = listOf(Ramp(e, e + beat, 1f, 0f)),
            events = listOf(FxEvent(FxType.HIGH_PASS, e + 4 * bar, end, 0f, 0.5f)),
        )
        val bIn = bPlan(listOf(Ramp(toB(e), toB(e + 2 * bar), 0f, 1f, Law.CONSTANT_POWER)), emptyList(), emptyList())
        return Built(
            aOut, bIn, e, end,
            listOf(Phase("B's beat under A's breakdown", e, e + 4 * bar), Phase("Breakdown fades", e + 4 * bar, end)),
            handoverSec = e + 2 * bar,
        )
    }

    companion object {
        private const val CUT_SEC = 0.012

        /** Bars B sings over A's beat in Trickster's vocal swap. */
        const val SHORT_SWAP_BARS = 4

        /** A weave cuts B out on the last bar of every this many. */
        private const val WEAVE_EVERY = 4

        /** In a blend, the mids of the song not in front sit this far down (1 = −18 dB): about −11 dB. */
        private const val BLEND_MID_CUT = 0.6f

        /** And the outgoing song's highs ease down to this by the end (about −14 dB). */
        private const val BLEND_TREBLE_CUT = 0.8f

        /** How long a reverb wash rings on, in seconds. */
        private const val WASH_SEC = 6.0f

        /**
         * B's voice alone over A's instrumental: a voice on its own carries over a band, and no mix
         * may have both decks near full (above 0.75).
         */
        private const val MASHUP_VOICE = 0.72f

        /** The gap before a cut holds until A has faded out, so no blip of A plays as B comes in. */
        private const val GAP_HOLD_SEC = 2 * CUT_SEC
    }

    /** Grab a beat of A, scratch it back and forth for the rest of the bar, then cut to B. */
    private fun scratch(): Built {
        val p = exitSec
        val aOut = aPlan(
            gain = aOutAt(p),
            bass = listOf(Ramp(p - bar, p - bar + beat / 2, 1f, 0.3f)),
            events = listOf(FxEvent(FxType.SCRATCH, p - bar, p, p1 = 1f, p2 = 0.5f)),
        )
        return Built(
            aOut, bDropIn(), p - bar, p + bar,
            listOf(Phase("Catch", p - bar, p - bar + beat), Phase("Scratch", p - bar + beat, p), Phase("Crossfade", p, p + bar)),
            handoverSec = p + bar,
        )
    }
}
