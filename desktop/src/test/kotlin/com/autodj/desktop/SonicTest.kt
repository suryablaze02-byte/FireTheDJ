package com.autodj.desktop

import org.junit.Assert.assertEquals
import org.junit.Test
import sonic.Sonic
import kotlin.math.PI
import kotlin.math.sin

class SonicTest {
    /** Seconds of sound that come out of [sec] seconds of a tone fed in with [speed] set block by block. */
    private fun play(sonic: Sonic, sec: Double, from: Int, speed: (Double) -> Float): Double {
        val block = ShortArray(2 * BLOCK)
        val out = ShortArray(8 * BLOCK)
        var heard = 0
        for (b in 0 until (sec * RATE / BLOCK).toInt()) {
            for (i in 0 until BLOCK) { val v = (9000 * sin(2 * PI * 220 * (from + b * BLOCK + i) / RATE)).toInt().toShort(); block[2 * i] = v; block[2 * i + 1] = v }
            sonic.speed = speed(b * BLOCK / RATE.toDouble())
            sonic.writeShortToStream(block, BLOCK)
            while (true) { val n = sonic.readShortFromStream(out, out.size / 2); if (n == 0) break; heard += n }
        }
        return heard / RATE.toDouble()
    }

    @Test
    fun aHairOffNormalSpeedDoesntHoldUpARealChange() {
        val sonic = Sonic(RATE, 2)
        play(sonic, 1.0, 0) { 1.0003f }
        assertEquals(10 / 1.32, play(sonic, 10.0, RATE) { 1.32f }, 0.15)
        play(sonic, 1.0, 0) { 0.9997f }
        assertEquals(10 / 0.8, play(sonic, 10.0, RATE) { 0.8f }, 0.15)
    }

    @Test
    fun aSlowClimbKeepsUpAllTheWay() {
        // 1 to 1.32 over 20 s: the sound lasts the integral of 1 / speed.
        val want = 20 * kotlin.math.ln(1.32) / 0.32
        assertEquals(want, play(Sonic(RATE, 2), 20.0, 0) { (1 + 0.32 * it / 20).toFloat() }, 0.15)
    }

    private companion object { const val RATE = 44100; const val BLOCK = 512 }
}
