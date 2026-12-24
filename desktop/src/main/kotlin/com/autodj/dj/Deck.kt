package com.autodj.dj

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import com.autodj.desktop.DeckPlayer
import com.autodj.desktop.Prefs
import com.autodj.dj.stems.StemMix
import com.autodj.dj.stems.StemWindow
import com.autodj.dj.stems.StemWindows
import com.autodj.dj.fx.FxPlan
import com.autodj.model.TrackInfo
import com.autodj.remote.StreamStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.pow

/** One turntable, as the phone's Deck, on the Windows [DeckPlayer]. */
class Deck(context: Context) {
    val fx = FxProcessor()
    private val streams = StreamStore.get(context)
    val player = DeckPlayer(fx).apply { onError = { error = it } }

    var track: TrackInfo? = null
        private set
    var speed = 1.0
        private set

    /** Key shift in semitones, independent of tempo. */
    var pitchSemis = 0
        private set
    var plan: FxPlan
        get() = fx.plan
        set(value) {
            fx.plan = value
        }

    val positionSec: Double get() = player.positionSec

    private var retiring: Job? = null

    init { all += this }

    /** Why the player stopped producing audio, or null while it is fine. */
    @Volatile
    var error: String? = null
        private set
    var retries = 0
        private set

    private var lastPos = -1.0
    private var lastMove = 0L

    /** How long the deck has been meant to play without its position moving, in ms. */
    fun stuckMs(now: Long): Long {
        val pos = positionSec
        if (pos != lastPos || !player.playWhenReady || player.playbackState == Player.STATE_ENDED || track == null) {
            lastPos = pos
            lastMove = now
        }
        return now - lastMove
    }

    /** Jumps to [sec], taking the effects' clock along: without that the plan would run out of step with the sound. */
    fun seek(sec: Double) {
        fx.seekTo(sec)
        player.seek(sec)
    }

    /** Opens the track again where it was, after a failure or a stall. */
    fun retry() {
        val pos = positionSec
        retries++
        error = null
        fx.seekTo(pos)
        player.reopen(pos)
        lastMove = SystemClock.uptimeMillis()
    }

    /** Fades the deck out over [FADE_MS] before stopping it, so a stop is never heard as a cut. */
    fun fadeOutThenUnload(scope: CoroutineScope) {
        retiring?.cancel()
        retiring = scope.launch {
            for (i in 1..FADE_STEPS) {
                player.volume = 1f - i.toFloat() / FADE_STEPS
                delay(FADE_MS / FADE_STEPS)
            }
            unload()
        }
    }

    fun load(t: TrackInfo, startSec: Double, speed: Double, plan: FxPlan, pitchSemis: Int = 0) {
        retiring?.cancel()
        retiring = null
        player.pause()
        player.volume = 1f
        track = t
        error = null
        retries = 0
        lastPos = -1.0
        fx.seekTo(startSec)
        fx.plan = plan
        fx.trackUri = t.uri
        val trim = if (Prefs.matchLoudness) t.levelTrimDb else 0.0
        fx.trim = 10.0.pow(trim / 20).toFloat()
        Log.i("AutoDJ", "level \"${t.title}\": ${"%.1f".format(t.loudnessDb)} dB, turned ${"%+.1f".format(trim)} dB")
        this.pitchSemis = pitchSemis
        this.speed = speed
        applyParameters()
        // A streamed track plays from its downloaded copy when there is one.
        player.open(streams.fileFor(t.uri)?.let { Uri.fromFile(it) } ?: Uri.parse(t.uri), startSec)
    }

    fun setSpeed(s: Double) {
        if (s == speed) return
        speed = s
        applyParameters()
    }

    fun setPitch(semis: Int) {
        if (semis == pitchSemis) return
        pitchSemis = semis
        applyParameters()
    }

    private fun applyParameters() = player.setParameters(speed.toFloat(), 2.0.pow(pitchSemis / 12.0).toFloat())

    fun unload() {
        player.pause()
        player.stop()
        player.volume = 1f
        track = null
        error = null
        fx.trackUri = null
        fx.plan = FxPlan.EMPTY
        pitchSemis = 0
        speed = 1.0
        applyParameters()
    }

    fun release() = player.stop()

    /** How loud each part of a song is in the mix (drums, bass, other, vocals), and whether that's done with its real stems. */
    class Parts(val gains: FloatArray, val stems: Boolean)

    companion object {
        private const val FADE_MS = 250L
        private const val FADE_STEPS = 10
        private val all = java.util.concurrent.CopyOnWriteArrayList<Deck>()

        /** Moves on to [sec] in a song that is playing: only for test runs, which needn't sit through it. */
        internal fun jump(uri: String, sec: Double) = all.filter { it.track?.uri == uri && it.player.isPlaying }.forEach { it.seek(sec) }

        /** What [v]'s song sounds like now, by its deck's plan and crossfade. */
        internal fun parts(v: DeckVisual): Parts? {
            val deck = all.filter { it.track?.uri == v.uri }.minByOrNull { kotlin.math.abs(it.positionSec - v.positionSec) } ?: return null
            val gains = StemMix.gains(deck.plan, v.positionSec)
            for (i in gains.indices) gains[i] *= v.gain
            return Parts(gains, StemWindows.at(v.uri, v.positionSec)?.state == StemWindow.State.READY)
        }
    }
}
