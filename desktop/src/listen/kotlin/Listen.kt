package com.autodj.desktop

import android.net.Uri
import com.autodj.analysis.AnalysisJobs
import com.autodj.dj.EngineHolder
import com.autodj.dj.MixMode
import com.autodj.dj.SetEnergy
import com.autodj.dj.Taste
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
import kotlin.system.exitProcess

/** Plays a real set from a folder and records it: folder, songs, seconds, wav file. Skips a third of the way in, for a mix; with "stems" last, waits for a planned one instead. */
fun main(args: Array<String>): Unit = App.prepare().run { runBlocking { play(args) } }

private suspend fun play(args: Array<String>) {
    val (folder, songs, seconds, wav) = args
    val stems = args.getOrNull(4) == "stems"
    Taste.init(App)
    AnalysisJobs.init(App)
    if (stems) com.autodj.dj.stems.Stems.setOn(App, true)
    val files = File(folder).walkTopDown().filter { it.extension == "mp3" }.sorted().take(songs.toInt()).toList()
    val t0 = System.currentTimeMillis()
    files.forEach { AnalysisJobs.enqueue(Uri.fromFile(it).toString(), null) }
    while (AnalysisJobs.results.value.values.count { it.info != null || it.error != null } < files.size) delay(100)
    println("ANALYSED ${files.size} songs in ${(System.currentTimeMillis() - t0) / 1000.0} s")
    AnalysisJobs.results.value.values.forEach { r -> println(r.error ?: r.info!!.run { "%-40s %.1f BPM key %d %s %s %.1f s".format(title, bpm, keyPc, keyMinor, genreFamily, durationSec) }) }
    val tracks = AnalysisJobs.results.value.values.mapNotNull { it.info }
    val sound = ByteArrayOutputStream()
    Mixer.tap = { sound.write(it) }
    val engine = EngineHolder.get(App)
    withContext(Dispatchers.Main) { engine.start(tracks, "Test", MixMode.entries.last(), SetEnergy.PLANNED) }
    val end = System.currentTimeMillis() + seconds.toLong() * 1000
    var skipped = false
    while (System.currentTimeMillis() < end) {
        delay(2000)
        val s = engine.state.value
        println("STATE ${s.current?.title} %.2f · in ${s.incoming?.title} %.2f · next ${s.next?.title} in ${s.secondsToMix?.toInt()} · ${s.recipe} · mem ${(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1_000_000}".format(s.current?.positionSec, s.incoming?.positionSec))
        if (!stems && !skipped && System.currentTimeMillis() > end - seconds.toLong() * 667) { skipped = true; withContext(Dispatchers.Main) { engine.skip() } }
    }
    val pcm = sound.toByteArray()
    AudioSystem.write(AudioInputStream(ByteArrayInputStream(pcm), AudioFormat(44100f, 16, 2, true, false), pcm.size / 4L), AudioFileFormat.Type.WAVE, File(wav))
    exitProcess(0)
}
