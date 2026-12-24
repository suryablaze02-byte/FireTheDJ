package com.autodj.dj

import com.autodj.dj.fx.FxEvent
import com.autodj.dj.fx.FxType
import com.autodj.model.TrackInfo

/**
 * One beat of silence before the song slams back: the music drops out for beat 4 of the bar before a
 * big section and returns on beat 1. For loud run-ups only; a song that already goes quiet there has
 * its own gap. Smooth sets duck the beat instead of silencing it.
 *
 * It only turns the sound down, in the track's own time: the song plays on underneath, so nothing
 * shifts, and it always comes back by itself, whatever else happens to the set.
 */
object OneBeatCut {
    class Cut(val bar: Int, val event: FxEvent, val trick: Trick)

    /** How long before the downbeat the sound is let back in, so the first hit is never clipped. */
    const val LEAD_SEC = 0.010

    /** How far down a Smooth set takes the beat (about −12 dB). */
    const val SMOOTH_DEPTH = 0.75f

    private const val LOUD_BEFORE = 0.7
    private const val LOUD_AFTER = 0.85

    /** What bar [d] of [t] needs for the beat before it to be cut. */
    fun gates(t: TrackInfo, d: Int): List<Gate> {
        val before = t.energyIn(d - 1, d)
        val after = t.energyIn(d, d + 4)
        val at = t.barTime(d)
        return listOf(
            Gate("phrase start", t.isPhraseStart(d), "bar ${d + 1}"),
            Gate("loud run-up, no gap of its own", before >= LOUD_BEFORE, "energy %.2f, needs %.2f".format(before, LOUD_BEFORE)),
            Gate("big section after", after >= LOUD_AFTER, "energy %.2f, needs %.2f".format(after, LOUD_AFTER)),
            Gate("beat grid sure", !t.tempoUnsure && t.steadyIn(at - t.barSec, at + t.barSec), "%.1f BPM".format(t.bpm)),
        )
    }

    fun at(t: TrackInfo, d: Int, mode: MixMode): Cut {
        val drop = t.barTime(d)
        val depth = if (mode == MixMode.SMOOTH) SMOOTH_DEPTH else 1f
        val event = FxEvent(FxType.MUTE, drop - t.beatSec, drop - LEAD_SEC, depth, depth)
        return Cut(d, event, Trick("One-beat cut", event.start, drop + t.beatSec))
    }

    /**
     * The song's one cut, at the phrase where it tells most: the hook, a rise in energy, and nobody
     * singing over the beat that goes. Null where nothing passes [gates]. Bars in [taken] belong to
     * another move.
     */
    fun plan(t: TrackInfo, entryBar: Int, mode: MixMode, taken: Collection<Int> = emptyList()): Cut? {
        if (!Moves.oneBeatCut) return null
        val best = (maxOf(entryBar + 16, t.introEndBar + 8) until t.outroStartBar - 8)
            .filter { d -> (d - 2..d + 1).none { it in taken } && gates(t, d).all { it.ok } }
            .maxByOrNull { d ->
                t.energyIn(d, d + 4) - t.energyIn(d - 4, d) - 0.4 * t.vocalIn(d - 1, d) + if (d == t.hookBar) 0.3 else 0.0
            } ?: return null
        return at(t, best, mode)
    }
}
