package com.autodj.dj

import kotlin.math.abs
import kotlin.math.sign

/**
 * Closes the gap between two decks with as few speed changes as it can. Each change makes ExoPlayer
 * drain and restart its time stretcher, which loses a few milliseconds and takes a moment to be
 * heard: correcting all the time chased its own losses and settled 30-40 ms late (Moto G64).
 * So: measure with the speed left alone, correct the whole gap with one nudge held for exactly as
 * long as it needs, let it settle, and measure what the nudge itself cost to allow for it next time.
 */
class PhaseLock(private val log: (String) -> Unit = {}) {
    /** What one nudge (its two speed changes) moves the deck by, learned from each one. */
    private var costSec = -0.015

    private var factor = 1.0
    private var nudgeEndsMs = 0L
    private var quietUntilMs = 0L
    private var measureSinceMs = 0L
    private var sum = 0.0
    private var count = 0
    private var nudged = false

    /** Starts over: the deck has just started or jumped. What a nudge costs is kept. */
    fun reset(nowMs: Long) {
        factor = 1.0
        nudged = false
        settle(nowMs)
    }

    /**
     * The speed factor for now, given B is [offSec] ahead of its place. Corrects gaps over
     * [toleranceSec] by at most [most], and only if the nudge is over and settled by [byMs].
     */
    fun step(nowMs: Long, offSec: Double, toleranceSec: Double, most: Double, byMs: Long = Long.MAX_VALUE): Double {
        if (factor != 1.0) {
            if (nowMs < nudgeEndsMs) return factor
            factor = 1.0
            nudged = true
            settle(nowMs)
            return factor
        }
        if (nowMs < quietUntilMs) return 1.0
        if (count == 0) measureSinceMs = nowMs
        sum += offSec
        count++
        if (nowMs - measureSinceMs < MEASURE_MS) return 1.0
        val off = sum / count
        sum = 0.0
        count = 0
        if (nudged) {
            nudged = false
            // What is left over is what the nudge cost beyond the estimate (a big miss is something else).
            if (abs(off) < MAX_COST_SEC) costSec = (costSec + LEARN * off).coerceIn(-MAX_COST_SEC, MAX_COST_SEC)
        }
        if (abs(off) <= toleranceSec) return 1.0
        val move = -off - costSec
        if (abs(move) < MIN_MOVE_SEC) return 1.0
        val rate = (abs(move) / NUDGE_SEC).coerceIn(MIN_RATE, most)
        val lastsMs = (abs(move) / rate * 1000).toLong()
        if (byMs != Long.MAX_VALUE && nowMs + lastsMs + SETTLE_MS > byMs) return 1.0
        log("lock: ${"%+.0f".format(off * 1000)} ms off, nudging ${"%+.1f".format(sign(move) * rate * 100)}% for $lastsMs ms (a nudge costs ${"%+.0f".format(costSec * 1000)} ms)")
        nudgeEndsMs = nowMs + lastsMs
        factor = 1 + sign(move) * rate
        return factor
    }

    private fun settle(nowMs: Long) {
        quietUntilMs = nowMs + SETTLE_MS
        sum = 0.0
        count = 0
    }

    private companion object {
        /** A speed change is heard, and shows in the position, only after what is already buffered. */
        const val SETTLE_MS = 700L
        const val MEASURE_MS = 200L
        const val NUDGE_SEC = 0.8
        const val MIN_RATE = 0.01
        const val MIN_MOVE_SEC = 0.003
        const val MAX_COST_SEC = 0.05
        const val LEARN = 0.7
    }
}
