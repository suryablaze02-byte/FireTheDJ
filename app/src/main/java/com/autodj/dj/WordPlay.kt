package com.autodj.dj

import com.autodj.lyrics.LyricWord
import com.autodj.lyrics.TimedLyrics
import com.autodj.lyrics.WordKey
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A line of A that B finishes: both sing [phrase], A after a few words of its own, B to open a line. */
class WordLink(
    /** A's line, whose first word starts the loop. */
    val aLine: List<LyricWord>,
    /** Where in [aLine] the shared phrase starts; the words before it are the ones A repeats. */
    val at: Int,
    /** The first word of B's line: where its cue mark goes. */
    val bWord: LyricWord,
    /** The shared words, as A sings them. */
    val phrase: List<LyricWord>,
    val kind: Kind,
    /** A's loop for the whole line, in its beats; the first half of it holds the words before the phrase. */
    val lineBeats: Int,
    val score: Double,
) {
    /** "“one more time”". */
    val label get() = phrase.joinToString(" ", "“", "”") { it.text }

    /** How long A loops before B: the line twice, then its first part four times. */
    val loopBeats get() = WordPlay.LINE_TIMES * lineBeats + WordPlay.HALF_TIMES * halfBeats
    val halfBeats get() = lineBeats / 2
}

/** How B's words answer A's, strongest first: [base] is where the score starts. */
enum class Kind(val base: Double) {
    SAME(3.0),

    /** Spelled differently, sounds the same ("night", "knight"; "tonight", "tonite"). */
    SOUNDS_ALIKE(2.7),
}

/**
 * Word play, the way DJs link songs through their lyrics: B finishes A's sentence. A sings a line
 * twice ("hit me baby one more time"), its first part loops four times ("hit me baby"), and B
 * comes in on its cue mark, on a line that opens with the rest ("one more time").
 *
 * Lyrics are timed by the line, and the words inside one are only spread over it, so both ends
 * hang on a line's start: A's loop and B's cue mark.
 */
object WordPlay {
    /** A link worth a transition. */
    const val MIN_SCORE = 3.0

    /** Trickster takes a looser link than [MIN_SCORE]: word play is one of its tricks. */
    const val TRICKSTER_MIN_SCORE = 2.5

    const val LINE_TIMES = 2
    const val HALF_TIMES = 4

    private const val TITLE_BONUS = 1.0

    /** Each shared word after the first makes the link this much plainer to hear. */
    private const val PHRASE_BONUS = 0.7

    /** Whole-line loops are one, two or four bars. */
    private val LINE_BEATS = listOf(4, 8, 16)

    /** The longest loop, a little under what the effects can hold ([com.autodj.dj.fx.LOOP_CAPTURE_SEC]). */
    private const val MAX_LINE_SEC = 9.4

    /** B may be entered anywhere in its first half. */
    const val MAX_ENTRY_SHARE = 0.5

    /** The linkable words of a song title, as keys: "If I Lose Myself (Alesso vs OneRepublic)" → lose, myself. */
    fun titleKeys(title: String): Set<String> =
        title.substringBefore(" (").substringBefore(" - ").split(Regex("""[^\p{L}\p{N}']+"""))
            .map(WordKey::of).filter(WordKey::linkable).toSet()

    /**
     * What a search found, good enough or not, for saying why a mix did or didn't use word play:
     * the best link, how many lines A could loop, and how many of B's could answer.
     */
    class Search(val link: WordLink?, val aLines: Int, val bLines: Int)

    /** The best link between a line A starts and finishes looping inside [aFromSec]..[aToSec] and one B starts inside [bFromSec]..[bToSec]. */
    fun search(
        a: TimedLyrics,
        b: TimedLyrics,
        aFromSec: Double,
        aToSec: Double,
        bFromSec: Double,
        bToSec: Double,
        /** When A would ideally hand over. */
        targetSec: Double,
        aBeatSec: Double,
        /** B's energy at a time, 0..1: a line that comes in over light drums enters more gently. */
        bEnergyAt: (Double) -> Double = { 0.5 },
        /** Keys of the words in both songs' titles (see [titleKeys]). */
        titleWords: Set<String> = emptySet(),
    ): Search {
        val openers = b.lines.filter { it.first().startSec in bFromSec..bToSec }
        val byKey = openers.groupBy { it.first().key }
        val bySound = openers.groupBy { b.sounds[it.first().text] }
        var lines = 0
        var best: WordLink? = null
        for ((i, line) in a.lines.withIndex()) {
            if (line.first().startSec !in aFromSec..aToSec) continue
            lines++
            val nextLine = a.lines.getOrNull(i + 1)?.first()?.startSec ?: Double.MAX_VALUE
            for (at in 1 until line.size) {
                val w = line[at]
                val same = byKey[w.key].orEmpty().map { it to Kind.SAME }
                val alike = bySound[a.sounds[w.text]].orEmpty().filter { it.first().key != w.key }.map { it to Kind.SOUNDS_ALIKE }
                for ((bLine, kind) in same + alike) {
                    var n = 1
                    while (at + n < line.size && n < bLine.size && line[at + n].key == bLine[n].key) n++
                    val phrase = line.subList(at, at + n)
                    if (!worthHearing(phrase)) continue
                    val whole = lineBeats(line, at, n, nextLine, aBeatSec) ?: continue
                    val end = line.first().startSec + (LINE_TIMES + HALF_TIMES / 2) * whole * aBeatSec
                    if (end > aToSec) continue
                    var s = kind.base + PHRASE_BONUS * min(4, n - 1)
                    s += 0.1 * min(6, max(0, phrase.maxOf { it.key.length } - 3))
                    // Two lines written as one: where the phrase falls in it is anyone's guess.
                    s -= 0.4 * max(0, at - MAX_BEFORE)
                    if (at + n == line.size) s += 0.4
                    // A hook both songs keep coming back to is the one people recognise; one song's hook still helps.
                    val hook = phrase.filter { WordKey.linkable(it.key) }
                    val aHook = hook.any { (a.counts[it.key] ?: 0) >= 3 }
                    val bHook = hook.any { (b.counts[it.key] ?: 0) >= 3 }
                    if (aHook && bHook) s += 0.8 else if (aHook || bHook) s += 0.4
                    // A word from either song's title ("lose" into "If I Lose Myself") is the one the crowd knows.
                    if (phrase.any { it.key in titleWords }) s += TITLE_BONUS
                    s -= abs(end - targetSec) / 60
                    val cue = bLine.first()
                    s -= (cue.startSec - bFromSec) / 120
                    s += (0.7 - bEnergyAt(cue.startSec)) * 0.5
                    if (s > (best?.score ?: Double.NEGATIVE_INFINITY)) best = WordLink(line, at, cue, phrase, kind, whole, s)
                }
            }
        }
        return Search(best, lines, openers.size)
    }

    /** One word a crowd would notice, or a run of three everyday ones ("let me go"). */
    private fun worthHearing(phrase: List<LyricWord>) =
        phrase.any { WordKey.linkable(it.key) } || phrase.mapTo(HashSet()) { it.key }.size >= 3

    /**
     * The loop that holds the whole line, in beats: long enough for its words, short enough to stop
     * before the next line. Null when none does, or its first half isn't about the words before the phrase.
     */
    private fun lineBeats(line: List<LyricWord>, at: Int, n: Int, nextLineSec: Double, beatSec: Double): Int? {
        val start = line.first().startSec
        val before = (line[at].startSec - start) / beatSec
        val sung = (line[at + n - 1].endSec - start) / beatSec
        val room = (nextLineSec - start) / beatSec + 0.6
        return LINE_BEATS.firstOrNull { it >= 0.8 * sung && it <= room && it * beatSec <= MAX_LINE_SEC && abs(before - it / 2) <= it / 4.0 }
    }

    /** More words than this before the phrase is usually two lines run together. */
    private const val MAX_BEFORE = 4

    /**
     * The loop length for a word lasting [wordSec]: the shortest of a quarter, half, one or two
     * beats it fits in, so its repeats stay on the beat ("par-ty, par-ty") instead of drifting.
     */
    fun loopBeats(wordSec: Double, beatSec: Double): Double =
        LOOP_BEATS.firstOrNull { it * beatSec >= wordSec * 0.9 } ?: LOOP_BEATS.last()

    private val LOOP_BEATS = listOf(0.25, 0.5, 1.0, 2.0)

    /**
     * Quick check for choosing the next song: how many words of a line [a] could loop [b] could
     * finish, 0 for none. The planner then looks for the exact moment.
     */
    fun sharedWords(a: TimedLyrics?, aBeatSec: Double, b: TimedLyrics?, bDurationSec: Double): Int {
        if (a == null || b == null) return 0
        return search(a, b, TransitionPlanner.MIN_PLAY_SEC, Double.MAX_VALUE, 0.0, MAX_ENTRY_SHARE * bDurationSec, TransitionPlanner.TARGET_PLAY_SEC, aBeatSec).link?.phrase?.size ?: 0
    }
}
