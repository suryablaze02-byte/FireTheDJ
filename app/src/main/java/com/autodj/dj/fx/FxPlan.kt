package com.autodj.dj.fx

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** How much audio a deck can capture for a loop: a loop mix's 4 bars at 104 BPM or faster. */
const val LOOP_CAPTURE_SEC = 9.5

/** Crossfade gain laws. */
enum class Law {
    LINEAR,
    /** sin/cos: two decks crossing keep the same total power. */
    CONSTANT_POWER,
    /** x²: slow start, fast finish. */
    POWER,
}

/** One automation move from [from] to [to] between [start] and [end] (track seconds). */
class Ramp(val start: Double, val end: Double, val from: Float, val to: Float, val law: Law = Law.LINEAR) {
    fun value(t: Double): Float {
        if (t <= start) return from
        if (t >= end) return to
        val x = ((t - start) / (end - start)).toFloat()
        val shaped = when (law) {
            Law.LINEAR -> x
            Law.CONSTANT_POWER -> if (to >= from) sin(x * PI / 2).toFloat() else (1 - cos(x * PI / 2)).toFloat()
            Law.POWER -> x * x
        }
        return from + (to - from) * shaped
    }
}

/** A parameter over time: holds the first ramp's start value before it, then follows the ramps. */
class Lane(ramps: List<Ramp>, private val default: Float) {
    private val ramps = ramps.sortedBy { it.start }

    fun at(t: Double): Float {
        if (ramps.isEmpty()) return default
        if (t < ramps[0].start) return ramps[0].from
        var current = ramps[0]
        for (r in ramps) if (r.start <= t) current = r else break
        return current.value(t)
    }

    fun movingAt(t: Double) = ramps.any { t >= it.start && t < it.end && it.from != it.to }

    val hasRamps get() = ramps.isNotEmpty()

    /** This lane without the ramps that start after [t]: it holds where it gets to by then. */
    fun until(t: Double) = Lane(ramps.filter { it.start <= t }, default)
}

enum class FxType(val label: String) {
    HIGH_PASS("Filter"),
    LOW_PASS("Filter"),
    ECHO("Echo"),
    REVERB("Reverb"),
    LOOP_ROLL("Loop roll"),
    SCRATCH("Scratch"),
    BACKSPIN("Backspin"),

    /** The last few beats heard backwards while the song moves on underneath, so letting go lands where it would have been. */
    SLIP_REVERSE("Slip reverse"),
    GATE("Gate"),
    TREMOLO("Tremolo"),
    FLANGER("Flanger"),
    PHASER("Phaser"),
    LOFI("Lo-fi"),
    VOCAL_CUT("Vocal cut"),
    VOCAL_ISOLATE("Vocal isolate"),

    /** Turntable stop: the platter slows to a halt (pitch falls with it). */
    BRAKE("Brake"),

    /**
     * Silence: the music (and effects) drop out, the gap before a drop. Echo and reverb tails ring on.
     * Its amount is how far down (1 = silent, the default), so a ramp fades the music out or back.
     */
    MUTE("Gap"),

    /** More low end to lift a chorus or drop (amount × [FxEvent.p1] dB), the rest eased down to make room. */
    BASS_BOOST("Bass boost"),

    /** The bass taken out (amount 1 = gone), to slam back on the drop. */
    BASS_KILL("Bass kill"),

    /** The mids (voice, melody) cut, leaving the beat (amount 1 = −18 dB). */
    MID_CUT("Mid cut"),

    /** The treble cut, muffled as if from the next room (amount 1 = −18 dB). */
    TREBLE_CUT("Treble cut"),

    /**
     * Only the vocals, where the deck plays from stems (a word loop then loops just the word);
     * without stems it does nothing, so the trick sounds as it always has.
     */
    STEM_ACAPELLA("A cappella"),

    // Synthesised DJ sound effects, mixed on top of the deck.
    SIREN("Siren"),
    HORN("Air horn"),
    LASER("Laser"),
    RISER("Riser"),
    IMPACT("Impact"),
    SNARE_ROLL("Snare roll"),
    REVERSE_CYMBAL("Reverse cymbal"),
    CRASH("Crash"),
    SUB_DROP("Sub drop"),
    DOWNLIFTER("Downlifter"),
    WHOOSH("Whoosh"),
    GUNSHOT("Gunshot"),

    // Indian regional percussion and reed (see [SfxSynth]).
    DAPPU("Dappu"),
    MARFA("Marfa"),
    DHOL("Dhol"),
    THAVIL("Thavil"),
    NADASWARAM("Nadaswaram"),

    // Latin and Arabic percussion, the samba whistle and the mizmar reed (see [SfxSynth]).
    WHISTLE("Whistle"),
    TIMBALES("Timbales"),
    COWBELL("Cowbell"),
    GUIRA("Güira"),
    SHAKER("Shaker"),
    CLAPS("Claps"),
    DARBUKA("Darbuka"),
    MIZMAR("Mizmar"),

    // More synthesised hits (see [SfxSynth]).
    RELOAD("Gun reload"),
    FIREWORK("Firework"),
    WHIP("Whip crack"),

    // Kerala and Tamil drums, on the same beat patterns.
    CHENDA("Chenda"),
    URUMI("Urumi"),

    // Recorded sounds (CC0, see [SfxSamples]); [FxEvent.p1] picks the take, [FxEvent.p2] = 1 ends it on the event's end.
    CROWD("Crowd cheer"),
    SHOUT("Hype shout"),
    KACHING("Cash register"),
    SLIDE_WHISTLE("Slide whistle"),
    WOLF_WHISTLE("Wolf whistle"),
    CLOWN_HORN("Clown horn"),

    ;

    val isSfx get() = ordinal >= SIREN.ordinal
}

/**
 * One effect switched on between [start] and [end] (track seconds). [from]/[to] ramp its
 * main amount; [p1]/[p2] are effect-specific:
 *
 * | effect | amount | p1 | p2 |
 * |---|---|---|---|
 * | HIGH_PASS / LOW_PASS | cutoff position 0..1 (exponential) | | |
 * | ECHO | send | delay, beats | feedback g |
 * | REVERB | send | RT60, seconds | |
 * | LOOP_ROLL | | loop length, beats | |
 * | SCRATCH | | captured segment, beats | stroke period, beats |
 * | BACKSPIN | | initial reverse speed | |
 * | SLIP_REVERSE | | | |
 * | GATE / TREMOLO | depth | period, beats | |
 * | FLANGER / PHASER | wet mix | LFO rate, Hz | |
 * | LOFI | intensity | lowest bit depth | highest decimation |
 * | VOCAL_CUT | how much centre above ~180 Hz is removed | | |
 * | VOCAL_ISOLATE | blend to centre-only 250 Hz–5 kHz | | |
 * | BRAKE, MUTE | | | |
 * | BASS_BOOST | how much of the boost | boost, dB | |
 * | BASS_KILL, MID_CUT, TREBLE_CUT | how deep the cut (1 = full) | | |
 * | SIREN, HORN, LASER, RISER, IMPACT, SNARE_ROLL, … | level | rate (siren LFO Hz; laser zaps, gunshots: beats apart) | |
 * | DAPPU, MARFA, DHOL, THAVIL, WHISTLE, TIMBALES, COWBELL, GUIRA, SHAKER, CLAPS, DARBUKA | level | [Drum.FILL], [Drum.HIT] or [Drum.FILL_AND_HIT] | |
 * | NADASWARAM | level | tonic, Hz | 1 = minor key |
 * | MIZMAR | level | tonic, Hz | |
 */
class FxEvent(
    val type: FxType,
    val start: Double,
    val end: Double,
    val from: Float = 1f,
    val to: Float = 1f,
    val p1: Float = 0f,
    val p2: Float = 0f,
) {
    fun isActive(t: Double) = t >= start && t < end
    fun amount(t: Double) = from + (to - from) * progress(t)

    /** How far through the event [t] is, 0..1. */
    fun progress(t: Double) = ((t - start) / (end - start)).toFloat().coerceIn(0f, 1f)
}

/** What a percussion event ([FxType.DAPPU], [FxType.TIMBALES], [FxType.DARBUKA], …) plays, as its p1. */
object Drum {
    /** The groove, then a fill ending on the event's end (the bar line). */
    const val FILL = 0f

    /** Only the accents that land on the bar line: "teen maar" three hits, or one unison hit. */
    const val HIT = 1f

    /** Fill into the bar line, then the accents on it: one bar before, a bar after. */
    const val FILL_AND_HIT = 2f
}

/** Everything one deck does during a transition, timed against that deck's own track. */
class FxPlan(
    val beatSec: Double,
    val downbeatSec: Double,
    /** Deck output gain (the crossfade). */
    val gain: Lane,
    /** Bass EQ: 1 = full, 0 = killed. */
    val bass: Lane,
    val events: List<FxEvent>,
) {
    fun active(type: FxType, t: Double): FxEvent? = events.firstOrNull { it.type == type && it.isActive(t) }

    fun uses(type: FxType) = events.any { it.type == type }

    /**
     * The moment of the song being heard at [t]: inside a loop of two beats or more that is the loop's
     * own bars over and over, however far the deck has run on (for the lyrics on screen).
     */
    fun heardSec(t: Double): Double {
        val e = active(FxType.LOOP_ROLL, t)?.takeIf { it.p1 >= 2f } ?: return t
        // Loops that follow on from each other repeat the first one's audio.
        var from = e.start
        while (true) from = events.firstOrNull { it.type == FxType.LOOP_ROLL && it.start < from && it.end >= from - 1e-6 }?.start ?: break
        return from + (t - e.start) % (e.p1 * beatSec)
    }

    val hasSfx = events.any { it.type.isSfx }

    fun withEvents(extra: List<FxEvent>) = FxPlan(beatSec, downbeatSec, gain, bass, events + extra)

    companion object {
        val EMPTY = FxPlan(0.5, 0.0, Lane(emptyList(), 1f), Lane(emptyList(), 1f), emptyList())

        /** Exponential cutoff mapping: equal steps of the amount sound like equal steps in pitch. */
        fun highPassHz(amount: Float) = 20.0 * (2000.0 / 20.0).pow(amount.toDouble())
        fun lowPassHz(amount: Float) = 20000.0 * (250.0 / 20000.0).pow(amount.toDouble())
    }
}
