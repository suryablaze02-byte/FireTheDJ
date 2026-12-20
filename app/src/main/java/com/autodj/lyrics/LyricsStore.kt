package com.autodj.lyrics

import android.content.Context
import android.icu.text.Transliterator
import android.os.Build
import android.util.Log
import com.autodj.analysis.Languages
import com.autodj.model.TrackInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Each track's timed words, fetched once from [LyricsSources] after the track is analysed,
 * kept on the phone when they were timed to the same recording ([LyricsAligner]). A track with no usable
 * lyrics is remembered too, and asked about again after a week.
 */
object LyricsStore {
    private const val RETRY_MS = 7L * 24 * 60 * 60 * 1000

    /** Bumped when lookup or alignment improves, so earlier results are redone. */
    private const val MATCHER_VERSION = 8

    /** The last version whose lookup (not alignment) is still good: its lyrics are lined up again rather than fetched again. */
    private const val LOOKUP_VERSION = 6

    private var dir: File? = null
    private val memory = ConcurrentHashMap<String, TimedLyrics>()
    private val missing = ConcurrentHashMap.newKeySet<String>()

    fun init(context: Context) {
        if (dir == null) dir = File(context.filesDir, "lyrics").apply { mkdirs() }
    }

    private fun file(uri: String) = dir?.let { File(it, "${uri.hashCode().toUInt()}_${uri.length}.json") }

    /** Forgets a track's lyrics (or its miss), so they are looked up again: its audio changed. */
    fun forget(uri: String) {
        memory -= uri
        missing -= uri
        file(uri)?.delete()
    }

    /** The track's lyrics on its own audio, or null when there are none (or not fetched yet). */
    fun get(t: TrackInfo): TimedLyrics? = get(t.uri)

    fun get(uri: String): TimedLyrics? {
        memory[uri]?.let { return it }
        if (uri in missing) return null
        val f = file(uri) ?: return null
        if (!f.exists()) return null
        val loaded = runCatching { read(JSONObject(f.readText())) }.getOrNull()
        if (loaded != null) memory[uri] = loaded else missing += uri
        return loaded
    }

    /**
     * Fetches and stores the track's lyrics unless already known. False when the catalogue
     * couldn't be reached: ask again later. Blocking (network): call off the main thread.
     */
    fun fetch(t: TrackInfo): Boolean {
        val f = file(t.uri) ?: return true
        val old = if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrNull() else null
        val v = old?.optInt("v") ?: 0
        // Known lyrics stay; a miss is retried after a week, when the catalogue may have the song.
        // Misses saved without a reason date from when a failed request counted as one: try those again.
        val freshMiss = old != null && old.has("why") && System.currentTimeMillis() - f.lastModified() < RETRY_MS
        // Lyrics a remix was given before remixes needed their own are looked up again.
        val version = LyricsSources.versionOf(t.title)
        val rightVersion = version == null || old?.optString("ver") == version
        if (old != null && v == MATCHER_VERSION && ((!old.optBoolean("none") && rightVersion) || freshMiss)) return true
        // Lyrics found by a lookup that is still good are judged again from their original times.
        val kept = old?.takeIf { v >= LOOKUP_VERSION && !it.optBoolean("none") && rightVersion }?.let(::original)
        val found = try {
            kept ?: LyricsSources.find(t.title, t.artist, t.durationSec)?.let {
                // The script, before it's turned into English letters, says the language best.
                val words = Lrc.parse(it.lrc, ::toLatin)
                Original(words, it.source, it.durationSec, Languages.fromScript(it.lrc) ?: Languages.fromWords(words.map { w -> w.text }))
            }
        } catch (e: LyricsSources.LookupFailed) {
            // Nothing saved: the song is asked about again next time.
            Log.i("AutoDJ", "lyrics for \"${t.title}\": couldn't reach the catalogue (${e.message}), will try again")
            return false
        }
        val fits = found?.takeIf { LyricsAligner.fits(t.durationSec, it.durationSec) }?.let { TimedLyrics(it.words, it.source, it.language) }
        if (fits != null) {
            memory[t.uri] = fits
            missing -= t.uri
            f.writeText(write(fits, found.durationSec).putOpt("ver", version).toString())
            Log.i("AutoDJ", "lyrics for \"${t.title}\": ${fits.words.size} words from ${fits.source}${if (kept != null) " (kept)" else ""}")
        } else {
            memory -= t.uri
            missing += t.uri
            val why = if (found == null) "none" else "misaligned"
            f.writeText(JSONObject().put("none", true).put("why", why).put("v", MATCHER_VERSION).toString())
            Log.i(
                "AutoDJ",
                "lyrics for \"${t.title}\" (${t.artist}, ${t.durationSec.toInt()} s): " +
                    if (found == null) "none found" else "found (${found.durationSec?.toInt()} s version), timed to another recording",
            )
        }
        return true
    }

    private class Original(val words: List<LyricWord>, val source: String, val durationSec: Double?, val language: String?)

    /** The words as the catalogue timed them, from a stored result (any shift an older version gave them taken back off). */
    private fun original(o: JSONObject): Original? {
        val a = o.optJSONArray("words") ?: return null
        val off = o.optDouble("offset", 0.0)
        val words = (0 until a.length()).map {
            val w = a.getJSONArray(it)
            LyricWord(w.getString(0), w.getString(1), w.getDouble(2) - off, w.getDouble(3) - off, w.getBoolean(4), w.getBoolean(5), w.getInt(6))
        }
        return Original(words, o.optString("source", "LRCLIB"), o.optDouble("dur").takeIf { !it.isNaN() }, language(o, words))
    }

    private val latin: Transliterator? by lazy {
        if (Build.VERSION.SDK_INT >= 29) runCatching { Transliterator.getInstance("Any-Latin; Latin-ASCII") }.getOrNull() else null
    }

    /** Telugu, Tamil, Devanagari… written in Latin letters, so words match whatever script the lyrics used. */
    private fun toLatin(word: String): String =
        if (word.all { it.code < 128 }) word else latin?.transliterate(word) ?: word

    private fun write(l: TimedLyrics, durationSec: Double?) = JSONObject()
        .put("v", MATCHER_VERSION)
        .put("source", l.source)
        .putOpt("lang", l.language)
        .apply { if (durationSec != null) put("dur", durationSec) }
        .put("words", JSONArray().apply {
            l.words.forEach {
                put(JSONArray().put(it.key).put(it.text).put(it.startSec).put(it.endSec).put(it.lineStart).put(it.lineEnd).put(it.line))
            }
        })

    /** The language saved with the lyrics, or (for lyrics saved before it was) a guess from their words. */
    private fun language(o: JSONObject, words: List<LyricWord>): String? =
        o.optString("lang").ifBlank { null } ?: Languages.fromWords(words.map { it.text })

    private fun read(o: JSONObject): TimedLyrics? {
        if (o.optBoolean("none") || o.optInt("v") != MATCHER_VERSION) return null
        val a = o.getJSONArray("words")
        val words = (0 until a.length()).map {
            val w = a.getJSONArray(it)
            LyricWord(w.getString(0), w.getString(1), w.getDouble(2), w.getDouble(3), w.getBoolean(4), w.getBoolean(5), w.getInt(6))
        }
        return TimedLyrics(words, o.getString("source"), language(o, words))
    }
}
