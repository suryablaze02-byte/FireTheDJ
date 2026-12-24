package com.autodj.lyrics

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * One sung word, timed in the track's own seconds. [key] is the spelling-proof form used for
 * matching (see [WordKey]); [text] is how the lyrics wrote it, for showing.
 */
class LyricWord(
    val key: String,
    val text: String,
    val startSec: Double,
    val endSec: Double,
    /** First word of its line. */
    val lineStart: Boolean,
    /** Last word of its line. */
    val lineEnd: Boolean,
    /** Index of the line, to tell lines apart. */
    val line: Int,
)

/** A track's timed words, in its own seconds. */
class TimedLyrics(
    val words: List<LyricWord>,
    val source: String,
    /** The language they're sung in (see [com.autodj.analysis.Languages]), or null when unsure. */
    val language: String? = null,
) {
    /** How often each key is sung in the whole track: hooks and chants repeat. */
    val counts: Map<String, Int> = words.groupingBy { it.key }.eachCount()

    /** The words line by line, and how each word sounds (see [WordKey.sound]): word play looks at them for many pairs of songs. */
    val lines: List<List<LyricWord>> by lazy { words.groupBy { it.line }.values.sortedBy { it.first().startSec } }
    val sounds: Map<String, String> by lazy { words.mapTo(HashSet()) { it.text }.associateWith(WordKey::sound) }
}

/**
 * Turns any spelling of a word into one key, so the same word matches across songs whether it
 * was written in English, transliterated Telugu ("nuvvu", "nuvu") or a script converted to
 * Latin letters: lower case, letters only, long vowels shortened ("aa" → "a", "ee" → "i",
 * "oo" → "u"), aspirates dropped ("th" → "t", "dh" → "d"), doubled letters single, "w" → "v".
 */
object WordKey {
    fun of(word: String): String {
        var s = word.lowercase().filter { it in 'a'..'z' }
        if (s.isEmpty()) return s
        s = s.replace("ee", "i").replace("oo", "u").replace("ph", "f").replace('w', 'v').replace('z', 'j')
        s = s.replace(Regex("([bcdgjkpt])h"), "$1")
        val out = StringBuilder()
        for (c in s) if (out.isEmpty() || out.last() != c) out.append(c)
        return out.toString()
    }

    /**
     * Words too common, or too short, to make a link on their own: filler a crowd wouldn't notice
     * repeated. Written as sung and turned into keys like every lyric word ("what" → "vhat").
     */
    private val STOP = setOf(
        // English
        "the", "and", "you", "your", "yor", "me", "my", "it", "its", "is", "in", "on", "to", "of", "we", "us", "oh", "yeah",
        "hey", "baby", "uh", "ah", "ohh", "ya", "yea", "but", "for", "with", "that", "this", "all", "are", "was", "be", "so",
        "do", "dont", "can", "cant", "get", "got", "just", "like", "now", "she", "he", "her", "him", "they", "them", "what",
        "when", "go", "na", "la", "da", "ho", "ye", "no", "not", "one", "out", "up", "down", "im", "ive", "let", "make",
        "aint", "since", "know", "gonna", "wanna", "gotta", "cause", "cos", "bout", "would", "could", "should", "been",
        "there", "here", "from", "have", "will", "these", "those", "then", "than", "into", "about", "said", "say", "says",
        "some", "still", "yes", "ooh", "woah", "whoa", "only", "ever", "even", "really", "where", "who", "why", "how",
        "were", "did", "does", "has", "had", "way", "too", "more", "much", "very", "said", "youre", "thats", "theres",
        // Telugu, Tamil and Hindi fillers and particles
        "ra", "ga", "re", "ani", "idi", "adi", "ne", "nu", "na", "nan", "e", "o", "a", "le", "lo", "ki", "ke", "ka", "ko",
        "hai", "hain", "mein", "main", "tu", "tum", "ham", "hum", "se", "ki", "ke", "ka", "de", "di", "ra", "ri", "ro",
        "ena", "enna", "inka", "ika", "ante", "kada", "kani", "mari", "ela", "ila", "ala", "aye", "oye", "hoy",
    ).map(::of).toSet()

    /** True when [key] can carry a word-play link. */
    fun linkable(key: String) = key.length >= 3 && key !in STOP

    /**
     * How a word sounds rather than how it's spelled, roughly: silent letters dropped ("knight"
     * → "nit"), "igh" said as "i" ("night", "nite" and "tonight", "tonite" meet), "ph" as "f",
     * "c" as "k" or "s", vowel pairs that sound alike merged ("pray", "prey"), a silent final
     * "e" dropped and a final "y" said as "i". Spelling rules only: "lose" and "loose" still differ.
     */
    fun sound(word: String): String {
        var s = word.lowercase().filter { it in 'a'..'z' }
        if (s.isEmpty()) return s
        for ((from, to) in LEADING) if (s.startsWith(from)) { s = to + s.drop(from.length); break }
        for ((from, to) in SOUNDS) s = s.replace(from, to)
        s = s.replace(Regex("c(?=[eiy])"), "s").replace('c', 'k').replace('q', 'k').replace("x", "ks").replace('z', 's').replace('w', 'v')
        // A silent final "e" after a consonant ("fire", "nite"), and a final "y" said as "i".
        if (s.length > 3 && s.endsWith("e") && s[s.length - 2] !in VOWELS) s = s.dropLast(1)
        if (s.length > 2 && s.endsWith("y")) s = s.dropLast(1) + "i"
        val out = StringBuilder()
        for (c in s) if (out.isEmpty() || out.last() != c) out.append(c)
        return out.toString()
    }

    /**
     * The part of a sound that rhymes: from its last vowel to the end ("fir" → "ir"), with a
     * final "er" after a vowel heard as "r" ("hier" → "ir": "fire" and "higher" rhyme). When the
     * word ends on its vowel ("bodi") the vowel before is taken too ("odi": "body", "nobody").
     * Null for a sound too short to rhyme on.
     */
    fun rhyme(sound: String): String? {
        val s = sound.replace(Regex("([aeiou])er$"), "$1r")
        val last = s.indexOfLast { it in VOWELS }
        if (last < 0) return null
        var start = last
        while (start > 0 && s[start - 1] in VOWELS) start--
        if (last == s.length - 1) {
            // Ends on a vowel: reach back to the vowel before it.
            var i = start - 1
            while (i >= 0 && s[i] !in VOWELS) i--
            if (i < 0) return null
            while (i > 0 && s[i - 1] in VOWELS) i--
            start = i
        }
        return s.substring(start).takeIf { it.length >= 2 }
    }

    private const val VOWELS = "aeiouy"

    /** Silent first letters. */
    private val LEADING = listOf("kn" to "n", "wr" to "r", "gn" to "n", "ps" to "s")

    /** Spellings of the same sound, longest first. */
    private val SOUNDS = listOf(
        "igh" to "i", "tch" to "ch", "ph" to "f", "ck" to "k", "qu" to "kv",
        "ay" to "e", "ai" to "e", "ey" to "e", "ei" to "e",
        "ee" to "i", "ea" to "i", "ie" to "i",
        "oo" to "u", "ou" to "u", "ue" to "u", "oa" to "o",
    )
}

/** Reads LRC lyrics ("[01:02.34] words", optionally with "<01:02.50>" word stamps). */
object Lrc {
    private val LINE_TAG = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val WORD_TAG = Regex("""<(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?>""")

    private fun sec(m: MatchResult): Double {
        val (mm, ss, frac) = m.destructured
        val f = if (frac.isEmpty()) 0.0 else frac.toDouble() / Math.pow(10.0, frac.length.toDouble())
        return mm.toInt() * 60 + ss.toInt() + f
    }

    /**
     * The words of [lrc] with their times. [toLatin] turns any script into Latin letters
     * (Telugu, Devanagari…); words still not in Latin letters after it are dropped.
     * Without word stamps, a line's words are spread over the time it is sung: about half a
     * second a word, never past the next line.
     */
    fun parse(lrc: String, toLatin: (String) -> String = { it }): List<LyricWord> {
        class Line(val start: Double, val text: String)
        val lines = mutableListOf<Line>()
        for (raw in lrc.lines()) {
            val tags = LINE_TAG.findAll(raw).toList()
            if (tags.isEmpty()) continue
            val text = raw.substring(tags.last().range.last + 1).trim()
            for (t in tags) lines += Line(sec(t), text)
        }
        lines.sortBy { it.start }
        val out = mutableListOf<LyricWord>()
        for ((i, line) in lines.withIndex()) {
            if (line.text.isBlank()) continue
            val next = lines.getOrNull(i + 1)?.start ?: (line.start + 6.0)
            val stamped = WORD_TAG.findAll(line.text).toList()
            // (start, word) pairs.
            val timed: List<Pair<Double?, String>> = if (stamped.isNotEmpty()) {
                stamped.mapIndexed { k, m ->
                    val end = stamped.getOrNull(k + 1)?.range?.first ?: line.text.length
                    sec(m) to line.text.substring(m.range.last + 1, end)
                }.flatMap { (t, chunk) -> chunk.trim().split(Regex("\\s+")).mapIndexed { j, w -> (if (j == 0) t else null) to w } }
            } else {
                line.text.split(Regex("\\s+")).map { null to it }
            }
            // Shown as sung: "no," and "(mhm)" lose their punctuation, "might've" keeps its apostrophe.
            val words = timed.map { (t, w) -> t to toLatin(w).trim { !it.isLetterOrDigit() } }.filter { (_, w) -> WordKey.of(w).isNotEmpty() }
            if (words.isEmpty()) continue
            val span = min(next - line.start, max(1.0, words.size * 0.5))
            val each = span / words.size
            for ((k, pair) in words.withIndex()) {
                val (t, w) = pair
                val start = t ?: (line.start + k * each)
                val end = words.getOrNull(k + 1)?.first ?: (line.start + (k + 1) * each)
                out += LyricWord(WordKey.of(w), w, start, max(start + 0.1, min(end, next)), k == 0, k == words.size - 1, i)
            }
        }
        return out
    }
}

/**
 * Says whether a catalogue's lyric times fit our audio. LRCLIB times lyrics to one recording, to
 * a fraction of a second, so a recording of the same length is used exactly as timed.
 *
 * A longer or shorter one (a video with an intro, an edit) has its extra seconds anywhere, and
 * the sound can't tell where: measured on nine songs, sliding the words over the singing chose a
 * wrong place more often than the right one, up to 17 s out. No lyrics beats wrong ones.
 */
object LyricsAligner {
    fun fits(ourSec: Double, theirSec: Double?): Boolean = theirSec != null && abs(ourSec - theirSec) <= SAME_VERSION_SEC

    /** Lengths this close are the same recording. */
    private const val SAME_VERSION_SEC = 2.5
}
