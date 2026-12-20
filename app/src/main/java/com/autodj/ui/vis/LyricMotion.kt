package com.autodj.ui.vis

import com.autodj.lyrics.TimedLyrics
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

internal fun smooth(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

/** A song's words in the order they are sung, laid out for drawing: flat arrays, so a frame makes no garbage. */
internal class SungWords(val text: Array<String>, val at: DoubleArray, end: DoubleArray) {
    val size = text.size

    /** Seconds each word is held. */
    val held = FloatArray(size) { (end[it] - at[it]).toFloat().coerceIn(0.08f, 6f) }

    /** Words held clearly longer than the song's others: they get more room. */
    val big = BooleanArray(size).also { big ->
        val usual = held.sorted()[size / 2]
        for (i in big.indices) big[i] = held[i] >= 0.6f && held[i] >= 1.5f * usual
    }

    /** The singing stops for a while after this word. */
    val stops = BooleanArray(size) { it == size - 1 || at[it + 1] - (at[it] + held[it]) > 1.5 }

    /** First word of each group that shares one star map, and one past the last word. */
    val groups: IntArray = run {
        val starts = arrayListOf(0)
        for (i in 0 until size - 1) {
            val n = i + 1 - starts.last()
            if (stops[i] || n >= GROUP_MAX || (big[i] && n >= GROUP_BIG)) starts += i + 1
        }
        (starts + size).toIntArray()
    }

    /** The last word begun by [t], or -1. */
    fun indexAt(t: Double): Int {
        var lo = 0
        var hi = size
        while (lo < hi) {
            val m = (lo + hi) / 2
            if (at[m] <= t) lo = m + 1 else hi = m
        }
        return lo - 1
    }

    fun groupOf(word: Int): Int {
        var g = 0
        while (g < groups.size - 2 && groups[g + 1] <= word) g++
        return g
    }

    /**
     * How far the viewer has flown through the words at [t]: at a whole number i, word i is right in
     * front. It creeps on while a word is held, then rushes to arrive as the next one is sung. After
     * the last word before a pause it flies on past, and waits in the open for the next.
     */
    fun camera(t: Double): Float {
        val i = indexAt(t)
        if (i < 0) return -1 + smooth(((t - at[0] + 0.5) / 0.5).toFloat())
        val on = (t - at[i]).toFloat()
        val toNext = if (i < size - 1) (at[i + 1] - t).toFloat() else Float.MAX_VALUE
        if (stops[i]) {
            val gone = i + 0.06f * (on / held[i]).coerceIn(0f, 1f) + 0.7f * smooth((on - held[i] - 0.5f) / 0.4f)
            return if (toNext > RUSH) gone else max(gone, i + 0.76f + 0.24f * smooth(1 - toNext / RUSH))
        }
        val gap = max(0.01f, on + toNext)
        val rush = min(0.3f, gap)
        val creep = 0.09f * (on / gap).coerceIn(0f, 1f)
        return i + creep + (1 - creep) * (1 - toNext / rush).coerceIn(0f, 1f).pow(2.2f)
    }

    companion object {
        private const val GROUP_MAX = 13
        private const val GROUP_BIG = 9
        private const val RUSH = 0.4f

        fun of(l: TimedLyrics): SungWords? {
            val words = l.words.filter { it.text.isNotBlank() }.sortedBy { it.startSec }
            if (words.isEmpty()) return null
            return SungWords(
                Array(words.size) { words[it].text.trim() },
                DoubleArray(words.size) { words[it].startSec },
                DoubleArray(words.size) { words[it].endSec },
            )
        }
    }
}

/** Where each word of a group has its star, and whether the word stands above it or below. */
internal class StarMap(val x: FloatArray, val y: FloatArray, val above: BooleanArray)

/**
 * Scatters one group's words over a [w] x [h] screen: each within reach of the one before, clear of
 * the others, inside the margins, sweeping from the left edge to the right and back again. The same [seed] always gives the same map. [width] and [height]
 * are each word's size, [gap] the room between a star and its word.
 */
internal fun starMap(width: FloatArray, height: FloatArray, w: Float, h: Float, gap: Float, seed: Int): StarMap {
    val n = width.size
    val r = Random(seed)
    val map = StarMap(FloatArray(n), FloatArray(n), BooleanArray(n))
    val left = FloatArray(n)
    val right = FloatArray(n)
    val top = FloatArray(n)
    val bottom = FloatArray(n)
    val reach = min(w, h)
    // Words it takes to cross the screen once.
    val cross = max(2f, w * 0.8f / (reach * 0.4f))
    for (i in 0 until n) {
        var best = Float.MAX_VALUE
        val turn = i / cross % 2
        val across = w * (0.12f + 0.76f * if (turn <= 1) turn else 2 - turn)
        repeat(TRIES) {
            val x = w * (0.1f + 0.8f * r.nextFloat())
            val y = h * (0.17f + 0.64f * r.nextFloat())
            val up = r.nextBoolean()
            val word = if (up) y - gap - height[i] / 2 else y + gap + height[i] / 2
            val l = x - width[i] / 2
            val t = min(word - height[i] / 2, y - gap)
            val b = max(word + height[i] / 2, y + gap)
            var cost = r.nextFloat() * reach * 0.05f
            if (l < w * 0.05f || l + width[i] > w * 0.95f || t < h * 0.11f || b > h * 0.87f) cost += reach * 10
            for (j in 0 until i) {
                val ox = min(l + width[i], right[j]) - max(l, left[j]) + gap
                val oy = min(b, bottom[j]) - max(t, top[j]) + gap * 0.7f
                if (ox > 0 && oy > 0) cost += reach * 1.5f + ox * oy / reach
            }
            if (i > 0) {
                val dx = x - map.x[i - 1]
                cost += abs(hypot(dx, y - map.y[i - 1]) - reach * (0.3f + 0.16f * r.nextFloat())) * 0.9f
                cost += abs(x - across) * 0.7f
            } else {
                cost += abs(x - across) * 0.7f + abs(y - h * 0.4f) * 0.3f
            }
            if (cost < best) {
                best = cost
                map.x[i] = x
                map.y[i] = y
                map.above[i] = up
                left[i] = l
                right[i] = l + width[i]
                top[i] = t
                bottom[i] = b
            }
        }
    }
    return map
}

private const val TRIES = 160
