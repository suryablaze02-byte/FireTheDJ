package com.autodj.desktop

import android.net.Uri
import com.autodj.analysis.AnalysisJobs
import com.autodj.analysis.PcmDecoder
import com.autodj.dj.Deck
import com.autodj.dj.EngineHolder
import com.autodj.dj.MixMode
import com.autodj.dj.Recipe
import com.autodj.dj.SetEnergy
import com.autodj.dj.SetPlanner
import com.autodj.dj.Taste
import com.autodj.dj.TransitionPlanner
import com.autodj.lyrics.LyricsStore
import com.autodj.model.TrackInfo
import com.autodj.remote.RemoteTrack
import com.autodj.remote.SpotifySong
import com.autodj.remote.YouTubeSongMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import kotlin.random.Random
import kotlin.system.exitProcess

/**
 * How often word play happens, and one played for real: <folder, or @title|artist|seconds;… to stream> <songs> [out.wav [title of A, title of B]].
 * Plans every pair and twenty sets; with a wav file, plays the best pair (or the one named) and records its mix.
 */
fun main(args: Array<String>): Unit = App.prepare().run { runBlocking { check(args) } }

private suspend fun check(args: Array<String>) {
    Taste.init(App)
    AnalysisJobs.init(App)
    val wanted: List<Pair<String, RemoteTrack?>> = if (args[0].startsWith("@")) {
        val list = args[0].drop(1).split(";").map { it.split("|") }.map { (title, artist, sec) -> SpotifySong(title, artist, sec.toDouble()) }
        list.zip(YouTubeSongMatcher().matchAll(list) {}).mapNotNull { (song, m) ->
            println("${song.title}: ${m?.videoId} ${m?.durationSec}")
            m?.let { "https://music.youtube.com/watch?v=${it.videoId}" to RemoteTrack(song.title, song.artists, "https://music.youtube.com/watch?v=${it.videoId}", "youtube", it.videoId, it.thumbnailUrl, it.durationSec, storable = false) }
        }
    } else File(args[0]).walkTopDown().filter { it.extension == "mp3" }.sorted().take(args[1].toInt()).map { Uri.fromFile(it).toString() to null }.toList()
    wanted.forEach { (uri, remote) -> AnalysisJobs.enqueue(uri, remote) }
    while (AnalysisJobs.results.value.values.count { it.info != null || it.error != null } < wanted.size) delay(200)
    AnalysisJobs.results.value.values.forEach { r -> r.error?.let { println("ERROR $it") } }
    val songs = AnalysisJobs.results.value.values.mapNotNull { it.info }
    // Lyrics come a moment after the beats.
    withContext(Dispatchers.IO) { songs.forEach { LyricsStore.fetch(it) } }
    println("SONGS ${songs.size}, with lyrics ${songs.count { LyricsStore.get(it) != null }}")
    if (songs.size == 2) songs.forEach { t -> println("${t.title} ${t.bpm} BPM ${t.durationSec}"); LyricsStore.get(t)?.lines?.filter { l -> l.any { it.key == com.autodj.lyrics.WordKey.of("time") } }?.forEach { l -> println("   %.2f %s".format(l.first().startSec, l.joinToString(" ") { it.text })) } }
    // "dump:<title>:<from>:<to>:<file>" writes a few seconds of a song as raw stereo, for measuring, and stops.
    if (args[1].startsWith("dump:")) {
        for (d in args.drop(1)) {
            val (_, title, from, to, out) = d.split(":", limit = 5)
            val pcm = PcmDecoder.decodeStereo(App, Uri.parse(songs.first { it.title.startsWith(title) }.uri), from.toDouble(), to.toDouble())
            val b = java.nio.ByteBuffer.allocate(8 * pcm.frames).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until pcm.frames) { b.putFloat(pcm.left[i]); b.putFloat(pcm.right[i]) }
            File(out).writeBytes(b.array())
            println("DUMPED $title from ${pcm.startSec} at ${pcm.sampleRate}")
        }
        exitProcess(0)
    }
    for (mode in MixMode.entries) {
        val found = songs.flatMap { a -> songs.filter { it !== a }.mapNotNull { b ->
            TransitionPlanner.plan(a, 0, 5.0, b, mode = mode, lyrics = LyricsStore::get).takeIf { it.recipe == Recipe.WORD_PLAY }?.let { Triple(a, b, it) }
        } }
        println("PAIRS $mode: ${found.size} of ${songs.size * (songs.size - 1)}")
        if (mode == MixMode.TRICKSTER) found.forEach { (a, b, t) -> println("  ${a.title} -> ${b.title}: ${t.description} · A ${"%.2f".format(t.startSec)}..${"%.2f".format(t.exitSec)} cue ${"%.2f".format(t.entrySec)}") }
        var mixes = 0
        var played = 0
        val t0 = System.nanoTime()
        repeat(20) { n ->
            val random = Random(n)
            var now: TrackInfo = songs[random.nextInt(songs.size)]
            val left = (songs - now).toMutableList()
            val history = mutableListOf<Recipe>()
            repeat(minOf(12, songs.size - 1)) {
                val next = SetPlanner.pickNext(now, left, random, LyricsStore::get)!!
                val t = TransitionPlanner.plan(now, 0, 5.0, next, history, mode = mode, random = random, lyrics = LyricsStore::get)
                history += t.recipe
                mixes++
                if (t.recipe == Recipe.WORD_PLAY) played++
                left -= next
                now = next
            }
        }
        println("SETS $mode: $played of $mixes mixes were word play (${(System.nanoTime() - t0) / 1_000_000 / mixes} ms a mix)")
    }
    val wav = args.getOrNull(2) ?: exitProcess(0)
    fun named(s: String) = songs.first { it.title.startsWith(s) }
    val pair = listOf(named(args[3]), named(args[4]))
    val engine = EngineHolder.get(App)
    val sound = ByteArrayOutputStream()
    // The set picks its own opener: asked again until it's A.
    while (engine.state.value.current?.uri != pair[0].uri) {
        withContext(Dispatchers.Main) { engine.stop(); engine.start(pair, "Test", MixMode.TRICKSTER, SetEnergy.PLANNED) }
        delay(1500)
    }
    var from = -1.0
    var jumps = 0
    while (true) {
        // No need to hear the whole song: on to its hook replay, then to just before the mix.
        val at = engine.state.value.current?.positionSec ?: 0.0
        val to = engine.state.value.exitSec?.let { it - 45 } ?: 48.0
        if (at > 1 && at < to - 2 && jumps < if (engine.state.value.exitSec == null) 1 else 2) {
            jumps = if (engine.state.value.exitSec == null) 1 else 2
            withContext(Dispatchers.Main) { Deck.jump(pair[0].uri, to) }
            println("JUMPED from $at to $to")
        }
        delay(100)
        val s = engine.state.value
        val start = s.exitSec
        // Only the mix is recorded, from 40 s before B.
        if (from < 0 && start != null && (s.current?.positionSec ?: 0.0) > start - 40) { from = s.current!!.positionSec; Mixer.tap = { sound.write(it) }; println("RECORDED from ${s.current!!.title} $from, B due $start") }
        if (from >= 0 && sound.size() > 44100 * 4 * 48) break
    }
    val pcm = sound.toByteArray()
    AudioSystem.write(AudioInputStream(ByteArrayInputStream(pcm), AudioFormat(44100f, 16, 2, true, false), pcm.size / 4L), AudioFileFormat.Type.WAVE, File(wav))
    exitProcess(0)
}
