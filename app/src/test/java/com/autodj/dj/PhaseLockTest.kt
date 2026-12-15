package com.autodj.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PhaseLockTest {
    /** A deck whose speed changes are heard [delayMs] late and lose [lossSec] each, as on the phone. */
    private class FakeDeck(var off: Double, val lossSec: Double, val delayMs: Long) {
        var changes = 0
        private var asked = 1.0
        private var heard = 1.0
        private val pending = ArrayDeque<Pair<Long, Double>>()

        fun ask(now: Long, s: Double) {
            if (s == asked) return
            asked = s
            changes++
            pending += (now + delayMs) to s
        }

        fun tick(now: Long) {
            while (pending.isNotEmpty() && pending.first().first <= now) {
                heard = pending.removeFirst().second
                off -= lossSec
            }
            off += (heard - 1) * 0.015
        }
    }

    /** One silent six-second run-up; returns the deck at the moment it is heard. */
    private fun runUp(lock: PhaseLock, start: Double, loss: Double, delay: Long): FakeDeck {
        val deck = FakeDeck(start, loss, delay)
        lock.reset(0)
        for (now in 0L until 6000L step 15) {
            deck.tick(now)
            deck.ask(now, lock.step(now, deck.off, 0.008, 0.1, byMs = 6000))
        }
        return deck
    }

    @Test
    fun theNextSongIsInStepWhenItIsHeard() {
        for (loss in listOf(0.0, 0.004, 0.008, 0.012)) for (delay in listOf(150L, 300L, 500L)) {
            val lock = PhaseLock()
            for (start in listOf(-0.15, -0.06, 0.05, -0.03, 0.12)) {
                val deck = runUp(lock, start, loss, delay)
                assertTrue("from $start, loss $loss, delay $delay: ${deck.off}", abs(deck.off) <= 0.0105)
            }
        }
    }

    @Test
    fun aDeckInStepIsLeftAlone() {
        val deck = runUp(PhaseLock(), 0.005, 0.008, 300)
        assertEquals(0, deck.changes)
    }

    @Test
    fun itTakesAFewChangesNotAStream() {
        assertTrue(runUp(PhaseLock(), -0.1, 0.008, 300).changes <= 6)
    }
}
