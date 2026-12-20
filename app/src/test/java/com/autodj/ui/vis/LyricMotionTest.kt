package com.autodj.ui.vis

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

/** The moving parts of the lyric looks that can go wrong without being seen. */
class LyricMotionTest {
    /** Words of [held] seconds each, one after the other from 10 s, with a 3 s pause after word [pauseAfter]. */
    private fun words(vararg held: Double, pauseAfter: Int = -1): SungWords {
        val at = DoubleArray(held.size)
        var t = 10.0
        for (i in held.indices) {
            at[i] = t
            t += held[i] + if (i == pauseAfter) 3.0 else 0.05
        }
        return SungWords(Array(held.size) { "word$it" }, at, DoubleArray(held.size) { at[it] + held[it] })
    }

    @Test
    fun eachWordIsInFrontAsItIsSungAndTheViewerNeverFliesBack() {
        val l = words(0.2, 0.3, 1.2, 0.15, 0.4, 0.9, pauseAfter = 2)
        for (i in 0 until l.size) assertEquals("word $i", i.toFloat(), l.camera(l.at[i]), 0.01f)
        var last = l.camera(8.0)
        var t = 8.0
        while (t < 22) {
            val u = l.camera(t)
            assertTrue("back at $t: $last to $u", u >= last - 0.001f)
            last = u
            t += 0.005
        }
    }

    @Test
    fun aPauseClearsTheScreenAndEndsTheStarMap() {
        val l = words(0.2, 0.3, 0.4, 0.2, pauseAfter = 1)
        // Well into the pause the last word has flown past, and the next is not here yet.
        assertEquals(1.76f, l.camera(l.at[1] + 2), 0.01f)
        assertArrayEquals(intArrayOf(0, 2, 4), l.groups)
        assertEquals(0, l.groupOf(1))
        assertEquals(1, l.groupOf(2))
    }

    @Test
    fun onlyWordsHeldLongerThanTheRestAreBig() {
        assertEquals(listOf(2), words(0.2, 0.3, 1.2, 0.3, 0.25).big.withIndex().filter { it.value }.map { it.index })
        assertTrue("a slow song has no big words", words(0.8, 0.8, 0.8, 0.8).big.none { it })
    }

    @Test
    fun starMapsStayOnScreenAndKeepWordsApart() {
        for ((w, h) in listOf(1080f to 2400f, 2400f to 1080f, 1920f to 1080f)) for (seed in 1..30) {
            val k = if (w > h) min(w / 900, h / 480) else min(w / 390, h / 760)
            val width = FloatArray(13) { (40 + it * 37 % 70) * k }
            val height = FloatArray(13) { 27 * k }
            val gap = 12 * k
            val m = starMap(width, height, w, h, gap, seed)
            assertArrayEquals("same seed, same map", m.x, starMap(width, height, w, h, gap, seed).x, 0f)
            for (n in 7..13) {
                val x = starMap(FloatArray(n) { width[it] }, FloatArray(n) { height[it] }, w, h, gap, seed).x
                assertTrue("left side empty, $n words, $w x $h seed $seed", x.count { it < w * 0.4f } >= 2)
                assertTrue("right side empty, $n words, $w x $h seed $seed", x.count { it > w * 0.6f } >= 2)
            }
            var touching = 0
            for (i in 0 until 13) {
                val y = if (m.above[i]) m.y[i] - gap - height[i] / 2 else m.y[i] + gap + height[i] / 2
                assertTrue("off the side", m.x[i] - width[i] / 2 >= 0 && m.x[i] + width[i] / 2 <= w)
                assertTrue("off the top or bottom", y - height[i] / 2 >= 0 && y + height[i] / 2 <= h)
                for (j in 0 until i) {
                    val yj = if (m.above[j]) m.y[j] - gap - height[j] / 2 else m.y[j] + gap + height[j] / 2
                    val ox = min(m.x[i] + width[i] / 2, m.x[j] + width[j] / 2) - max(m.x[i] - width[i] / 2, m.x[j] - width[j] / 2)
                    val oy = min(y, yj) + height[i] - max(y, yj)
                    if (ox > 0 && oy > 0) touching++
                }
            }
            assertEquals("words on top of each other, $w x $h seed $seed", 0, touching)
        }
    }
}
