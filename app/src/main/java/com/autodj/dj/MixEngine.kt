package com.autodj.dj

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.autodj.analysis.Camelot
import com.autodj.analysis.Genres
import com.autodj.dj.fx.FxEvent
import com.autodj.BuildConfig
import com.autodj.lyrics.LyricsStore
import com.autodj.lyrics.TimedLyrics
import com.autodj.dj.fx.FxPlan
import com.autodj.dj.fx.FxType
import com.autodj.dj.stems.StemJobs
import com.autodj.dj.stems.Stems
import com.autodj.dj.fx.Lane
import com.autodj.dj.fx.Law
import com.autodj.dj.fx.Ramp
import com.autodj.model.TrackInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

data class DeckState(
    val uri: String,
    val title: String,
    val artist: String,
    val genre: String,
    val bpm: Double,
    val positionSec: Double,
    val durationSec: Double,
    val gain: Float,
    /** The platter is turning backwards (backspin, slip reverse). */
    val reversing: Boolean,
    /** Camelot code of the key as heard (including any key shift), e.g. "8A". */
    val key: String,
    val pitchSemis: Int,
)

/** An effect sounding on a deck right now: [amount] as automated, [progress] 0..1 through it. */
class ActiveFx(val type: FxType, val amount: Float, val progress: Float, val p1: Float)

/** One deck for the visualizer: see [MixEngine.visual]. */
class DeckVisual(
    /** [SpectrumTap.BANDS] levels, 0..1, low to high. */
    val bands: FloatArray,
    /** Output RMS. */
    val level: Float,
    /** Crossfade gain, 0..1. */
    val gain: Float,
    /** Beats since the track's first downbeat (fractional). */
    val beat: Float,
    /** 0..7: which bar of the 8-bar phrase. */
    val barInPhrase: Int,
    val fx: List<ActiveFx>,
    /** The deck being mixed in (or the hook replay), not the one carrying the set. */
    val incoming: Boolean,
    /** The track on this deck and where it is, for the lyric looks. */
    val uri: String = "",
    val positionSec: Double = 0.0,
    val beatSec: Double = 0.5,
    val downbeatSec: Double = 0.0,
)

/** [cue]: a word-play mix about to happen ("Word play “party”"), for the lyric looks to announce. */
class VisualFrame(val decks: List<DeckVisual>, val paused: Boolean, val cue: String? = null)

/**
 * One card in the effects rack. While [active]: [deck] it plays on ("A"/"B", null for the bass
 * swap), [progress] 0..1 through it and [beatsLeft] until it ends.
 */
data class FxStatus(
    val name: String,
    val active: Boolean,
    val detail: String,
    val deck: String? = null,
    val progress: Float = 0f,
    val beatsLeft: Double = 0.0,
)

/** One segment of the transition timeline, as fractions of the whole transition. */
data class PhaseUi(val label: String, val start: Float, val end: Float)

data class EngineState(
    val running: Boolean = false,
    val paused: Boolean = false,
    val crate: String? = null,
    val mode: MixMode = MixMode.SMOOTH,
    val index: Int = 0,
    val set: List<TrackInfo> = emptyList(),
    val current: DeckState? = null,
    val incoming: DeckState? = null,
    val next: TrackInfo? = null,
    val recipe: String? = null,
    val transition: String? = null,
    /** Seconds until the transition's first effect. */
    val secondsToMix: Double? = null,
    val mixing: Boolean = false,
    val mixProgress: Float = 0f,
    val mixBar: Int = 0,
    val mixBars: Int = 0,
    /** A track time where B comes in, for the energy map marker. */
    val exitSec: Double? = null,
    /** Where in B the mix brings it in (B's own time). */
    val entrySec: Double? = null,
    val rate: Double = 1.0,
    val pitchSemitones: Double = 0.0,
    val phaseErrMs: Double = 0.0,
    val fx: List<FxStatus> = emptyList(),
    val phases: List<PhaseUi> = emptyList(),
    /** The set's master tempo. */
    val masterBpm: Double = 0.0,
    /** Trick playing right now inside the track, if any. */
    val trickNow: String? = null,
    /** Next trick inside the track and seconds until it. */
    val trickNext: String? = null,
    val secondsToTrick: Double? = null,
    /** Key shift B will be played with in the coming transition. */
    val nextPitchSemis: Int = 0,
    /** How the coming transition handles tempo, e.g. "+1.3%" or "128 → 113 BPM". */
    val tempoChange: String? = null,
    /** Skip taps on the playing song: 1 = mixing out at the next phrase, 2 = at the next bar. */
    val skipping: Int = 0,
    /** Whether a skip tap would still do something (a next song, the mix not yet begun, not already at the next bar). */
    val canSkip: Boolean = false,
    /** The two tempos of a double-time or half-time mix ("87 → 174 BPM · ×2"), else null. */
    val octaveTempo: String? = null,
    /** The listener asked to hear this song to its end. */
    val fullSong: Boolean = false,
    /** Whether Play full song can still change this song's mix (there's a next song and it hasn't begun). */
    val canFullSong: Boolean = false,
    /** The energy asked for in Only bangers or Change the vibe. */
    val energy: SetEnergy = SetEnergy.PLANNED,
    /** Whether there are songs left that Change the vibe could re-pick. */
    val canChangeVibe: Boolean = false,
    /** During a Double start: where it is ("B's beat in 0:26"), else null. */
    val doubleCue: String? = null,
    /** During a Double start: where the second song's own beat lands, in the playing song's time. */
    val doubleDropSec: Double? = null,
    /** During a Double start: when the first song is gone, in its own time. */
    val doubleEndSec: Double? = null,
)

/** What a Change the vibe choice would make: the [songs] that fit of [total] left, and the song it would play [next]. */
class VibePreview(val songs: List<TrackInfo>, val total: Int, val next: TrackInfo?)

/**
 * Plays a crate (or every genre) through two decks with no user control over the mixing.
 *
 * When a track starts, [Performer] plans what happens inside it (glide to the master tempo,
 * tempo push, loop-roll builds, hook replay). A hook replay loads the same track on the spare
 * deck at the hook and crossfades onto it on the beat. Once that is done the engine picks the
 * next track, [TransitionPlanner] decides the transition, and both decks get their automation.
 * A control loop starts decks on the planned bar, keeps beats locked by nudging speed, and
 * swaps decks when tails have rung out. The master tempo climbs a little with each track.
 */
@UnstableApi
class MixEngine(context: Context, private val scope: CoroutineScope) {
    private enum class ReplayState { PENDING, LOADED, PLAYING, DONE }

    private val appContext = context.applicationContext
    private val plays = PlayHistory(appContext)
    private var setStartedAt = 0L
    /** How long the song on the main deck has been heard, leaving out pauses. A mix's overlap counts once, for the outgoing song. */
    private var heardMs = 0L

    private val decks = arrayOf(Deck(context), Deck(context))

    init {
        // The TV has lyrics for word play only: a vocal tease leans on stems, which a TV can't separate.
        if (ON_TV) Moves.vocalTease = false
    }

    private var main = 0
    private val played = mutableListOf<TrackInfo>()
    private val remaining = mutableListOf<TrackInfo>()

    /**
     * The running order of a set built as a whole (see [SetBuilder]): followed song by song instead
     * of picking as it goes. Empty for every other set, and once the listener changes its course.
     */
    private var planned: List<TrackInfo> = emptyList()
    private var setSize = 0

    /** The set's energy arc (calm opening, build, peak, release, finale); null for a set too short for one. */
    private var shape: SetShape? = null

    /** Songs skipped one after another, most recent last: three in a row change the set's course. */
    private val skippedRun = mutableListOf<TrackInfo>()

    /** Songs of the set the vibe left out; a later vibe can bring them back. */
    private val sidelined = mutableListOf<TrackInfo>()
    private var energy = SetEnergy.PLANNED
    private var vibeKeep: (TrackInfo) -> Boolean = { true }

    /** A Change the vibe waiting for the control loop, which owns the decks and the plan. */
    private class AskedVibe(val energy: SetEnergy, val mode: MixMode, val keep: (TrackInfo) -> Boolean, val next: TrackInfo?)
    private var queueJob: Job? = null
    private var vibeAsked: AskedVibe? = null
    private var next: TrackInfo? = null
    /** Played + now + the order the rest would play in; recomputed only when the queue moves. */
    private var queue: List<TrackInfo> = emptyList()
    private var crate: String? = null
    private var styleFamily: String? = null
    private var mode = MixMode.SMOOTH
    private var mainEntryBar = 0
    private var perf: Performance? = null
    /** The last song had a one-beat cut, so the next goes without. */
    private var hadCut = false

    /** The vocal tease under way has been checked for a ready B (see [VocalTease.giveUp]). */
    private var teaseChecked: Transition? = null

    /** The double-time or half-time mix under way has been checked for a ready B. */
    private var octaveChecked: Transition? = null

    /** The playing song's double-time or half-time mix was called off: it gets another kind. */
    private var octaveRefused = false

    /** Calling one off after it was heard: when (in A's time) B is gone. */
    private var backOutAt: Double? = null
    private val drift = OctaveMix.Drift()

    /** Whether the next song gets a roll build into its drop; flips each song. */
    private var showpieceNext = false

    /** Waits for both decks of a Double start to be ready, then starts them together. */
    private var doubleJob: Job? = null
    private var replayState = ReplayState.DONE

    /** The current track's key lift has happened (or it has none). */
    private var lifted = true

    /** Skip taps on the playing song (1 = out at the next phrase, 2 = at the next bar), and how many have been planned. */
    private var skipAsked = 0
    private var skipDone = 0
    private var fullSong = false
    private var fullSongAsked = false

    /** The song's tricks as planned, to put back if Play full song is tapped off. */
    private var keptPerf: Performance? = null
    private var masterBpm = 0.0
    private var plan: Transition? = null
    private val history = mutableListOf<Recipe>()

    /**
     * Timed words for planning word-play mixes. A TV's storage and chip are slow, so there the set's
     * lyrics are read in the background first ([readLyrics]); until then its mixes go without.
     */
    private val wordPlayLyrics: (TrackInfo) -> TimedLyrics? = { if (ON_TV && !lyricsRead) null else LyricsStore.get(it) }
    @Volatile
    private var lyricsRead = false
    private var loaded = false
    private var started = false
    private var paused = false
    private var baseSpeedB = 1.0

    /** How far before its entry B was loaded, in its own seconds: the silent run-up of [cueIn]. */
    private var leadSec = 0.0
    private var cuedAt = 0L

    /** How long a deck takes from play() to sound, learnt from each start. */
    private var startLagSec = 0.1
    private var phaseErrSec = 0.0
    private val lock = PhaseLock { Log.i(TAG, it) }
    private var lastResync = 0L
    private var lastSpeedSet = 0L
    private var ticks = 0
    private var lastLoggedBeat = -1
    private var loop: Job? = null
    /** Paused because another app took the audio for a moment; plays again when it's back. */
    private var resumeOnFocus = false

    private val focus = MixFocus(context, object : MixFocus.Listener {
        override fun onFocusLost(transient: Boolean) {
            if (loop == null || paused) return
            setPaused(true)
            resumeOnFocus = transient
        }

        override fun onFocusRegained() {
            if (loop != null && paused && resumeOnFocus) setPaused(false)
            resumeOnFocus = false
        }
    })

    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state

    /** Live position of the playing track, for the media session (state is only published per tick). */
    val positionSec: Double get() = decks[main].positionSec

    /**
     * What the visualizer draws this frame: each playing deck's spectrum at the moment being
     * heard, its crossfade gain, where it is in the beat and phrase, and every effect active
     * on it right now. Main thread (it reads the players); cheap enough for every frame.
     */
    fun visual(): VisualFrame? {
        if (_state.value.running.not()) return null
        val bPlaying = started || replayState == ReplayState.PLAYING
        val out = ArrayList<DeckVisual>(2)
        decks[main].visual(incoming = false)?.let { out += it }
        if (bPlaying) decks[1 - main].visual(incoming = true)?.let { out += it }
        // Announce a word-play mix in the 8 seconds before its cut.
        val p = plan
        val posA = decks[main].positionSec
        val cue = if (p != null && p.recipe in NAMES_ITS_WORD && posA >= p.exitSec - WORD_CUE_SEC && posA < p.exitSec) {
            p.description.substringBefore(" · ")
        } else {
            null
        }
        return if (out.isEmpty()) null else VisualFrame(out, paused, cue)
    }

    private fun Deck.visual(incoming: Boolean): DeckVisual? {
        val t = track ?: return null
        val pos = positionSec
        val bands = FloatArray(SpectrumTap.BANDS)
        val level = fx.spectrum.frameAt(pos, bands)
        val beats = (pos - t.downbeatSec) / t.beatSec
        val bar = floor(beats / 4).toInt()
        // The a cappella marker only steers stems; the visualizers have nothing to show for it. A gap
        // that fades the music (an Afro echo) isn't a blackout: the music plays on under its echo.
        val active = plan.events.filter { it.isActive(pos) && it.type != FxType.STEM_ACAPELLA && !(it.type == FxType.MUTE && it.from < 1f) }.map {
            ActiveFx(it.type, it.amount(pos), ((pos - it.start) / (it.end - it.start)).toFloat().coerceIn(0f, 1f), it.p1)
        }
        return DeckVisual(
            bands = bands,
            level = if (level < 0) 0f else level,
            gain = plan.gain.at(pos),
            beat = beats.toFloat(),
            barInPhrase = Math.floorMod(bar - t.phraseOffsetBars, 8),
            fx = active,
            incoming = incoming,
            uri = t.uri,
            positionSec = plan.heardSec(pos),
            beatSec = t.beatSec,
            downbeatSec = t.downbeatSec,
        )
    }

    /**
     * Plays [tracks] in an order the engine decides as it goes, or exactly as listed when [inOrder].
     * [crate] is a label for the UI.
     */
    fun start(tracks: List<TrackInfo>, crate: String, mode: MixMode = MixMode.SMOOTH, energy: SetEnergy = SetEnergy.PLANNED, inOrder: Boolean = false) {
        stop()
        StemJobs.newSet()
        if (tracks.isEmpty()) return
        this.crate = crate
        setStartedAt = System.currentTimeMillis()
        // A one-genre set is styled by its genre; "All genres" styles each mix by the incoming song.
        styleFamily = crate.substringAfterLast(" · ").takeIf { it in Genres.families }
        this.mode = mode
        shape = SetShape.forSet(tracks)
        skippedRun.clear()
        this.energy = energy
        // Ranked against the whole crate, so the left-out songs can return with a later vibe.
        val playing = if (energy == SetEnergy.BANGERS) SetShape.bangersOf(tracks) else tracks
        sidelined.addAll(tracks - playing.toSet())
        setSize = playing.size
        // Two songs at the same tempo open together when a pair fits (the Double start).
        if (inOrder) planned = playing
        val double = if (playing.size < 2) null else if (inOrder) DoubleStart.pair(playing[0], playing[1]) else DoubleStart.find(playing, playing)
        if (double == null && !inOrder && playing.size >= 2) Log.i(TAG, "double start: no pair · ${DoubleStart.whyNot(playing, playing)}")
        val opener = double?.a ?: planned.firstOrNull() ?: SetPlanner.opener(playing, shape = shape)
        remaining.addAll(playing - opener)
        main = 0
        masterBpm = opener.bpm
        if (double != null) {
            startDouble(double)
        } else {
            mainEntryBar = opener.musicStartBar
            decks[0].load(opener, musicStart(opener), 1.0, FxPlan.EMPTY)
            beginTrack(decks[0], opener, opener.musicStartBar)
            refreshQueue(opener)
            // During a call the set is ready but waits, paused, instead of playing over it.
            if (focus.request()) decks[0].player.play() else paused = true
        }
        runLoop()
        readLyrics(tracks)
    }

    private fun runLoop() {
        loop = scope.launch {
            var last = android.os.SystemClock.elapsedRealtime()
            while (isActive) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (!paused) heardMs += now - last
                last = now
                tick()
                delay(TICK_MS)
            }
        }
    }

    /**
     * Reads the set's lyrics, and logs how much word play it can have: songs with lyrics, and pairs
     * where one can finish a line the other sings. Once per set, off the main thread.
     */
    private fun readLyrics(tracks: List<TrackInfo>) {
        lyricsRead = false
        scope.launch(Dispatchers.Default) {
            val withLyrics = tracks.mapNotNull { t -> LyricsStore.get(t)?.let { t to it } }
            lyricsRead = true
            // Every pair of a big set would keep a TV's chip busy for minutes, only for the log.
            if (ON_TV) {
                Log.i(TAG, "word play: lyrics for ${withLyrics.size} of ${tracks.size} songs")
                return@launch
            }
            var pairs = 0
            for ((a, la) in withLyrics) for ((b, lb) in withLyrics) {
                if (a !== b && WordPlay.sharedWords(la, a.beatSec, lb, b.durationSec) > 0) pairs++
            }
            Log.i(TAG, "word play: lyrics for ${withLyrics.size} of ${tracks.size} songs; $pairs song pairs where one can finish the other's line")
        }
    }

    fun togglePause() {
        if (loop == null) return
        // Resuming takes the audio back, e.g. after another app had it.
        if (paused && !focus.request()) return
        resumeOnFocus = false
        setPaused(!paused)
    }

    /**
     * Skip: the playing song mixes out at its next phrase (tapped again: its next bar) into the
     * song already lined up, with whichever of the style's moves has room. The song's queued
     * tricks are dropped; the mix and the next song stay. Media "next" buttons come here too.
     */
    fun skip() {
        if (loop == null || next == null || started || skipAsked >= 2) return
        skipAsked++
        publish()
    }

    /** Play full song, or back to the DJ's plan: this song only, applied on the next tick. */
    fun toggleFullSong() {
        if (loop == null || next == null || started) return
        fullSongAsked = true
    }

    private fun setPaused(p: Boolean) {
        if (p == paused) return
        paused = p
        val a = decks[main]
        val b = decks[1 - main]
        if (paused) {
            a.player.pause()
            b.player.pause()
        } else {
            a.player.play()
            if (started || replayState == ReplayState.PLAYING) b.player.play()
        }
        publish()
    }

    fun stop() {
        logHeard(decks[main].track)
        loop?.cancel()
        loop = null
        doubleJob?.cancel()
        doubleJob = null
        decks.forEach { it.unload() }
        plan = null
        perf = null
        replayState = ReplayState.DONE
        skipAsked = 0
        skipDone = 0
        fullSong = false
        fullSongAsked = false
        keptPerf = null
        hadCut = false
        octaveRefused = false
        backOutAt = null
        history.clear()
        played.clear()
        remaining.clear()
        planned = emptyList()
        next = null
        queue = emptyList()
        loaded = false
        started = false
        paused = false
        resumeOnFocus = false
        focus.abandon()
        sidelined.clear()
        energy = SetEnergy.PLANNED
        vibeKeep = { true }
        vibeAsked = null
        queueJob?.cancel()
        _state.value = EngineState()
    }

    fun release() {
        stop()
        decks.forEach { it.release() }
    }

    /**
     * Opens the set with [d]: both decks load and wait until both are ready, then A starts alone and
     * B comes in on its bar like any mix (see [cueIn]). B is the next song and takes over when A is out.
     */
    private fun startDouble(d: DoubleStart.Pair) {
        val tr = DoubleStart.plan(d, mode)
        val a = decks[0]
        val b = decks[1]
        mainEntryBar = d.aStartBar
        heardMs = 0
        perf = null
        replayState = ReplayState.DONE
        lifted = true
        a.load(d.a, d.a.barTime(d.aStartBar), 1.0, tr.aPlan)
        baseSpeedB = tr.speedForB(d.a, d.b, 1.0)
        leadSec = silentLead(tr.bPlan, tr.entrySec)
        b.load(d.b, tr.entrySec - leadSec, baseSpeedB, tr.bPlan)
        next = d.b
        plan = tr
        loaded = true
        started = false
        Log.i(
            TAG,
            "double start: \"${d.a.title}\" from bar ${d.aStartBar} + \"${d.b.title}\" from bar ${d.bStartBar}, " +
                "voice in ${formatSec(tr.exitSec)}, B's beat in ${formatSec(d.a.barTime(d.aDropBar))}, done ${formatSec(tr.endSec)}",
        )
        // Separating takes about as long as the music: too slow for B's first sung phrase, which the
        // voice filter plays, but in time for its second, if it is asked for before the decks are ready.
        val half = DoubleStart.VOICE_BARS / 2
        val from = d.b.barTime(d.bStartBar + half) - DOUBLE_STEM_RUN_UP_SEC
        StemJobs.request(
            appContext, d.b.uri, d.b.title, from, d.b.barTime(d.bDropBar) + 0.5,
            (DoubleStart.ALONE_BARS + half) * d.a.barSec - DOUBLE_STEM_RUN_UP_SEC + DOUBLE_OPEN_SEC,
        )
        refreshQueue(d.a)
        playWhenBothReady(a, b, tr)
    }

    /** Starts A alone once both decks have their songs open. */
    private fun playWhenBothReady(a: Deck, b: Deck, tr: Transition?) {
        doubleJob = scope.launch {
            // A stream can be slow or fail once and be reopened (see rescue): wait for both, so
            // neither song joins late.
            val until = SystemClock.uptimeMillis() + DOUBLE_READY_MS
            while (SystemClock.uptimeMillis() < until && plan === tr && b.track != null &&
                listOf(a, b).any { it.player.playbackState != Player.STATE_READY }
            ) delay(20)
            doubleJob = null
            // During a call the set is ready but waits, paused, instead of playing over it.
            if (focus.request()) {
                a.player.play()
            } else {
                paused = true
            }
            publish()
        }
    }

    /** Plans the tricks inside a track that has just become the main deck. */
    private fun beginTrack(deck: Deck, t: TrackInfo, entryBar: Int) {
        heardMs = 0
        // A hook replay is a treat: never on two tracks in a row.
        // A roll build into a drop on every other song only: on every song it soon sounds like a habit.
        showpieceNext = !showpieceNext
        val p = Performer.plan(t, entryBar, deck.speed, masterBpm, allowReplay = perf?.replay == null, mode = mode, lyrics = wordPlayLyrics(t), showpiece = showpieceNext, allowCut = !hadCut)
        hadCut = p.tricks.any { it.label == "One-beat cut" }
        perf = p
        Log.i(TAG, "track \"${t.title}\" from bar $entryBar · tricks: ${p.tricks.joinToString { "${it.label} @${formatSec(it.startSec)}" }.ifEmpty { "none" }}")
        replayState = if (p.replay != null) ReplayState.PENDING else ReplayState.DONE
        lifted = p.keyLiftSec == null
        octaveRefused = false
        backOutAt = null
        skipAsked = 0
        skipDone = 0
        fullSong = false
        fullSongAsked = false
        keptPerf = null
        deck.plan = performancePlan(t, p)
        // The last song has no mix to wait for; the others ask once their mix is planned (tricks after it never play).
        if (remaining.isEmpty()) separateTricks(deck, t, p, Double.MAX_VALUE)
    }

    /**
     * Asks for the bass-kill drops and word loops in this song before [beforeSec] (where its mix
     * begins) to be separated, so their bass goes and the kick stays, and the word loops sing
     * alone. Only ones far enough ahead to be ready; StemJobs puts nearly-due mixes first.
     */
    private fun separateTricks(deck: Deck, t: TrackInfo, p: Performance, beforeSec: Double) {
        if (!Stems.active(appContext) || !Stems.tricksOn(appContext)) return
        val pos = deck.positionSec
        // Each moment, with a run-up to line the stems up, merged where they touch (a word loop and its bass kill).
        val spans = p.events.filter { it.type in TRICK_STEM_MOVES && it.end <= beforeSec }
            .map { (it.start - STEM_TRICK_RUN_UP_SEC) to (it.end + 1.5) }
            .sortedBy { it.first }
            .fold(mutableListOf<Pair<Double, Double>>()) { acc, s ->
                val last = acc.lastOrNull()
                if (last != null && s.first <= last.second + 1.0) acc[acc.lastIndex] = last.first to maxOf(last.second, s.second) else acc += s
                acc
            }
        for ((from, to) in spans) {
            val neededIn = (from - pos) / deck.speed
            if (neededIn < STEM_TRICK_MIN_LEAD_SEC) continue
            StemJobs.request(appContext, t.uri, t.title, from, to, neededIn, mix = false)
        }
    }

    private fun performancePlan(t: TrackInfo, p: Performance, gain: List<Ramp> = emptyList()) =
        FxPlan(t.beatSec, t.downbeatSec, Lane(gain + musicEndFade(t), 1f), Lane(emptyList(), 1f), p.events)

    /** Where a song starts when nothing mixes it in: the top of the file, or past a talking intro (SponsorBlock). */
    private fun musicStart(t: TrackInfo) = if (t.musicStartBar == 0) 0.0 else t.barTime(t.musicStartBar)

    /** A song whose music stops before its file does (a talking outro) fades out over its last bar of music, if no mix has taken over by then. */
    private fun musicEndFade(t: TrackInfo) =
        if (t.musicEndSec < t.durationSec) listOf(Ramp(t.musicEndSec - t.barSec, t.musicEndSec, 1f, 0f)) else emptyList()

    /** The track's own tricks, ending [CLEAR_BARS] before the transition starts so the run-up to a mix stays clean, plus the transition. */
    private fun mergedPlan(t: TrackInfo, p: Performance?, tr: Transition) = FxPlan(
        t.beatSec, t.downbeatSec, tr.aPlan.gain, tr.aPlan.bass,
        p?.events.orEmpty().filter { it.end <= tr.startSec - CLEAR_BARS * t.barSec } + tr.aPlan.events,
    )

    private fun tick() {
        val a = decks[main]
        val b = decks[1 - main]
        val ta = a.track ?: return
        // A Double start waits until both decks can start on the same beat.
        if (doubleJob != null) return publish()
        if (paused) return publish()
        if (rescue(a, b, ta)) return publish()

        val posA = a.positionSec
        val aEnded = a.player.playbackState == Player.STATE_ENDED

        // 0. Decide what plays next as soon as a track starts, so the listener can see it; the
        //    transition itself is planned once the track's own tricks (a hook replay) are done.
        vibeAsked?.let { if (replayState != ReplayState.PLAYING) applyVibe(it, a, b, ta, posA) }
        if (next == null && remaining.isNotEmpty()) {
            // The next track plays this far through the set (the opener is the first of setSize).
            val progress = (played.size + 1).toDouble() / maxOf(1, setSize - 1)
            val avoid = skippedRun.takeIf { it.size >= SetPlanner.SKIPS_TO_CHANGE }.orEmpty().toList()
            // Three skips in a row: the plan isn't working for the room either.
            if (avoid.isNotEmpty()) planned = emptyList()
            next = planned.firstOrNull { it in remaining } ?: SetPlanner.pickNext(ta, remaining, Random.Default, wordPlayLyrics, shape, progress, java.time.LocalTime.now().hour, avoid, energy)
            if (avoid.isNotEmpty()) {
                Log.i(TAG, "${avoid.size} skips in a row: changing course to \"${next?.title}\"")
                skippedRun.clear()
            }
            next?.let { nx ->
                val mine = wordPlayLyrics(ta)
                val theirs = wordPlayLyrics(nx)
                Log.i(TAG, "next \"${nx.title}\": " + when {
                    mine == null -> "no lyrics for the playing song"
                    theirs == null -> "no lyrics for it"
                    WordPlay.sharedWords(mine, ta.beatSec, theirs, nx.durationSec) > 0 -> "can finish a line of the playing song"
                    else -> "no line to finish"
                })
            }
            refreshQueue(ta)
        }

        // A skip tap: once a hook replay under way has finished, the mix out is moved up.
        if (skipAsked > skipDone && replayState != ReplayState.PLAYING) {
            applySkip(a, b, ta, posA)
            return publish()
        }
        if (fullSongAsked && replayState != ReplayState.PLAYING) {
            applyFullSong(a, b, ta, posA)
            return publish()
        }

        // 1. Hook replay, before any transition is planned for this track.
        if (replayState != ReplayState.DONE && plan == null) {
            val before = replayState
            runReplay(a, b, ta, posA)
            // Still replaying, or the decks just swapped (a/b above are stale): wait for the next tick.
            if (replayState != ReplayState.DONE || before == ReplayState.PLAYING) {
                followPerformanceSpeed(a, posA)
                if (++ticks % PUBLISH_EVERY == 0) publish()
                return
            }
        }

        // 2. As soon as the track's own tricks allow, decide what follows it and how.
        if (plan == null && remaining.isNotEmpty()) {
            val chosen = next!!
            plan = TransitionPlanner.plan(
                ta, mainEntryBar, posA, chosen, history, aPitchSemis = a.pitchSemis + if (lifted) 0 else 1, mode = mode, random = Random.Default, lyrics = wordPlayLyrics, styleFamily = styleFamily,
                lift = energyWanted(ta), octave = !octaveRefused,
            )
                .also {
                    a.plan = mergedPlan(ta, perf, it)
                    // The line B finishes is heard in A's own key: no lift on the way there.
                    if (it.recipe == Recipe.WORD_PLAY) lifted = true
                    Log.i(
                        TAG,
                        "plan \"${ta.title}\" → \"${chosen.title}\": ${it.description} · effects ${formatSec(it.startSec)}, " +
                            "B in ${formatSec(it.exitSec)} (B from ${formatSec(it.entrySec)}), done ${formatSec(it.endSec)}",
                    )
                    Log.i(TAG, "word play: ${TransitionPlanner.wordPlayNote}")
                    if (BuildConfig.FLAVOR_device == "phone") Log.i(TAG, "vocal tease: ${TransitionPlanner.teaseGates.joinToString(" · ").ifEmpty { "not looked at" }}")
                    if (TransitionPlanner.octaveGates.firstOrNull()?.ok == true) Log.i(TAG, "double/half time: ${TransitionPlanner.octaveGates.joinToString(" · ")}")
                    separateFor(ta, chosen, it)
                    perf?.let { p -> separateTricks(a, ta, p, min(it.startSec, it.exitSec)) }
                }
            refreshQueue(ta)
        }
        val p = plan
        val next = next
        if (p != null && next != null) {
            if (!loaded && posA >= min(p.startSec, p.exitSec) - PRELOAD_SEC) {
                val speedB = p.speedForB(ta, next, a.speed)
                // A mix planned late (a skip) gets the run-up there is still time for.
                val time = ((p.exitSec - posA) / a.speed - LOAD_SEC).coerceAtLeast(0.0) * speedB
                leadSec = min(silentLead(p.bPlan, p.entrySec), time)
                b.load(next, p.entrySec - leadSec, speedB, p.bPlan, p.bPitchSemis)
                loaded = true
            }
            p.aSpeedRamp?.let { ramp ->
                if (posA >= ramp.start && !started) {
                    val s = ramp.value(posA).toDouble()
                    if (abs(s - a.speed) > 0.002 || (posA >= ramp.end && s != a.speed)) a.setSpeed(s)
                }
            }
            if (p.recipe == Recipe.VOCAL_TEASE && !started && teaseChecked !== p && posA >= p.exitSec - (VocalTease.CUT - VocalTease.CHECK) * ta.beatSec) {
                val untilIn = (p.exitSec - posA) / a.speed
                val off = b.positionSec - (p.entrySec - untilIn * p.speedForB(ta, next, a.speed))
                teaseChecked = p
                if (!loaded || !b.player.isPlaying || abs(off) > MAX_TEASE_OFF_SEC) {
                    val late = VocalTease.giveUp(p, ta, next)
                    Log.w(TAG, "vocal tease given up: ${if (!loaded || !b.player.isPlaying) "\"${next.title}\" isn't ready" else "%+.0f ms out of step".format(off * 1000)}")
                    teaseChecked = late
                    plan = late
                    a.plan = mergedPlan(ta, perf, late)
                    if (loaded) b.plan = late.bPlan
                    return publish()
                }
            }
            if (p.recipe in OctaveMix.RECIPES && !started && octaveChecked !== p && posA >= OctaveMix.checkSec(p, ta)) {
                octaveChecked = p
                val speedB = p.speedForB(ta, next, a.speed)
                val off = (b.positionSec - (p.entrySec - (p.exitSec - posA) / a.speed * speedB)) / speedB
                val why = when {
                    !loaded || !b.player.isPlaying -> "\"${next.title}\" isn't ready"
                    posA > p.exitSec -> "the phrase was missed"
                    abs(off) > OctaveMix.MAX_OFF_SEC -> "%+.0f ms out of step".format(off * 1000)
                    else -> null
                }
                if (why != null) {
                    callOffOctave(a, b, ta, why)
                    return publish()
                }
                drift.reset()
            }
            if (loaded && !started && doubleJob == null &&
                cueIn(a, b, posA, p.exitSec, p.entrySec, p.speedForB(ta, next, a.speed), aEnded)
            ) started = true
            if (started) {
                if (p.recipe == Recipe.DOUBLE_START) keepDoubleInStep(a, b, p, posA)
                val leaving = backOutAt
                if (leaving != null) {
                    if (posA >= leaving || aEnded) callOffOctave(a, b, ta, "B is out")
                    if (++ticks % PUBLISH_EVERY == 0) publish()
                    return
                }
                if (p.beatmatched) lockPhase(a, b, p.tempoMultiple)
                if (p.recipe in OctaveMix.RECIPES && b.player.isPlaying && drift.lost(SystemClock.uptimeMillis(), phaseErrSec)) {
                    OctaveMix.backOut(p, ta, next, posA, b.positionSec)?.let {
                        Log.w(TAG, "${p.recipe.label}: beats %+.0f ms apart, taking \"${next.title}\" back out".format(phaseErrSec * 1000))
                        a.plan = it.aPlan
                        b.plan = it.bPlan
                        backOutAt = it.endSec
                        return publish()
                    }
                }
                if (posA >= p.endSec || aEnded) {
                    finishTransition(p)
                    return publish()
                }
            }
            liftKey(a, posA, p.startSec)
            // While A eases to B's tempo the ramp owns A's speed, not the performance lane.
            if (posA < p.startSec && posA < (p.aSpeedRamp?.start ?: Double.MAX_VALUE)) followPerformanceSpeed(a, posA)
            else if (posA >= p.startSec) logCrossfade(a, b, p, posA)
        } else if (aEnded || (ta.musicEndSec < ta.durationSec && posA >= ta.musicEndSec)) {
            // The set's last song is over, or only its talking outro is left.
            stop()
            return
        } else {
            liftKey(a, posA, Double.MAX_VALUE)
            followPerformanceSpeed(a, posA)
        }
        if (++ticks % PUBLISH_EVERY == 0) publish()
    }

    /** How much more energy the set wants next than [t] has, -1..1; 0 for a set with no arc. */
    private fun energyWanted(t: TrackInfo): Double {
        val ranks = shape ?: return 0.0
        val progress = (played.size + 1).toDouble() / maxOf(1, setSize - 1)
        return SetShape.target(progress, java.time.LocalTime.now().hour, energy) - ranks.energyOf(t)
    }

    /** No double-time or half-time mix after all: A plays on as it was, and the next tick plans another way to the same song. */
    private fun callOffOctave(a: Deck, b: Deck, ta: TrackInfo, why: String) {
        Log.w(TAG, "${plan?.recipe?.label} called off: $why")
        b.unload()
        perf?.let { a.plan = performancePlan(ta, it) }
        plan = null
        loaded = false
        started = false
        octaveRefused = true
        backOutAt = null
        phaseErrSec = 0.0
        lastLoggedBeat = -1
        refreshQueue(ta)
    }

    /**
     * A deck that failed (a source or decoder error) or stopped moving while it should play
     * would otherwise leave the set "playing" in silence for good. It is opened again where it
     * was, once; if it fails again the set moves on: past a broken incoming track (the playing
     * one carries on), or out of a broken playing track straight into the next one.
     * True when it changed the decks, so this tick stops there.
     */
    private fun rescue(a: Deck, b: Deck, ta: TrackInfo): Boolean {
        val now = SystemClock.uptimeMillis()
        val bLive = started || replayState == ReplayState.PLAYING
        val bWhy = b.error ?: if (bLive && b.stuckMs(now) > STALL_MS) "stuck at ${formatSec(b.positionSec)}" else null
        if (b.track != null && bWhy != null && (loaded || replayState != ReplayState.DONE)) {
            Log.w(TAG, "incoming \"${b.track?.title}\" failed: $bWhy")
            if (b.retries < 1) {
                b.retry()
                return false
            }
            dropIncoming(a, b, ta)
            return true
        }
        val aWhy = a.error ?: if (a.stuckMs(now) > STALL_MS) "stuck at ${formatSec(a.positionSec)}" else null
        if (aWhy == null) return false
        Log.w(TAG, "playing \"${ta.title}\" failed: $aWhy")
        if (a.retries < 1) {
            a.retry()
            return false
        }
        val p = plan
        if (p != null && started && b.error == null) {
            // The next track is already in: let it take over now.
            finishTransition(p)
            return true
        }
        skipAhead(a, b, ta)
        return true
    }

    /**
     * Plans the mix out of [ta] to land on its next phrase (second tap: its next bar), at least a
     * beat ahead so the move can be set up. The tricks still queued in the song go (one playing
     * now finishes, and a half-time bar gets back to speed), with its hook replay and key lift;
     * the next song stays. Nothing changes once the mix has begun, or when it already lands as soon.
     */
    private fun applySkip(a: Deck, b: Deck, ta: TrackInfo, posA: Double) {
        skipDone = skipAsked
        val nx = next ?: return
        val old = plan
        if (started || (old != null && (posA >= old.startSec || old.recipe == Recipe.DOUBLE_START))) return
        val bar = ta.barAt(posA)
        val ahead = { j: Int -> ta.barTime(j) - posA >= ta.beatSec }
        val exit = if (skipAsked >= 2) {
            (bar + 1..bar + 2).first(ahead)
        } else {
            (bar + 1..bar + 9).firstOrNull { ta.isPhraseStart(it) && ahead(it) } ?: (bar + 1..bar + 2).first(ahead)
        }
        if (old != null && old.exitBar <= exit) return
        if (replayState == ReplayState.LOADED || loaded) b.unload()
        fullSong = false
        keptPerf = null
        dropTricksAhead(ta, posA)
        val tr = TransitionPlanner.plan(
            ta, mainEntryBar, posA, nx, history, aPitchSemis = a.pitchSemis, mode = mode, random = Random.Default,
            lyrics = wordPlayLyrics, styleFamily = styleFamily, exitAt = exit,
        )
        adoptPlan(a, ta, nx, posA, tr)
        Log.i(
            TAG,
            "skip at the next ${if (skipAsked >= 2) "bar" else "phrase"}: \"${ta.title}\" → \"${nx.title}\": ${tr.description} · " +
                "B in ${formatSec(tr.exitSec)} (bar ${tr.exitBar}, B from ${formatSec(tr.entrySec)})",
        )
    }

    /** Takes the song's tricks still to come off the plan; the one playing now finishes. */
    private fun dropTricksAhead(ta: TrackInfo, posA: Double) {
        replayState = ReplayState.DONE
        loaded = false
        lifted = true
        perf = perf?.let { p ->
            Performance(
                p.events.filter { it.start <= posA }, p.speed.until(posA + ta.barSec), null,
                p.tricks.filter { it.startSec <= posA }, p.targetSpeed, null,
            )
        }
    }

    /** Whether a song passes the vibe in force: its language, and big enough for Only bangers. */
    private fun fits(t: TrackInfo, energy: SetEnergy, keep: (TrackInfo) -> Boolean, shape: SetShape? = this.shape) =
        keep(t) && (energy != SetEnergy.BANGERS || shape?.isBanger(t) != false)

    /** The next song is settled: the blend is under way, or the listener already steered this mix. */
    private fun nextIsSettled(): Boolean {
        val p = plan
        return started || fullSong || skipAsked > 0 || (p != null && decks[main].positionSec >= min(p.startSec, p.exitSec))
    }

    /**
     * What [energy] and [keep] would make of the songs still to come. Called on the main thread;
     * the search through them, with its word links, runs off it so the set and the screen don't stall.
     */
    suspend fun vibePreview(energy: SetEnergy, keep: (TrackInfo) -> Boolean): VibePreview {
        val pool = remaining + sidelined
        val ta = decks[main].track
        val settled = next.takeIf { nextIsSettled() }
        val heard = played.size
        val ranks = shape
        val hour = java.time.LocalTime.now().hour
        return withContext(Dispatchers.Default) {
            val songs = pool.filter { fits(it, energy, keep, ranks) }
            val progress = (heard + 1).toDouble() / maxOf(1, heard + songs.size)
            val next = settled ?: ta?.let { SetPlanner.pickNext(it, songs, null, wordPlayLyrics, ranks, progress, hour, energy = energy) }
            VibePreview(songs, pool.size, next)
        }
    }

    /** The songs still to come, for the choices Change the vibe offers. Main thread. */
    fun vibePool(): List<TrackInfo> = remaining + sidelined

    /**
     * Picks every song after the playing one again. A blend already running finishes first. False
     * (and nothing changes) when too few songs fit.
     */
    fun changeVibe(energy: SetEnergy, mode: MixMode, keep: (TrackInfo) -> Boolean, preview: VibePreview): Boolean {
        if (loop == null || preview.songs.size < SetPlanner.MIN_VIBE_SONGS) return false
        vibeAsked = AskedVibe(energy, mode, keep, preview.next)
        return true
    }

    private fun applyVibe(asked: AskedVibe, a: Deck, b: Deck, ta: TrackInfo, posA: Double) {
        vibeAsked = null
        planned = emptyList()
        energy = asked.energy
        mode = asked.mode
        vibeKeep = asked.keep
        skippedRun.clear()
        val settled = nextIsSettled()
        val held = next.takeIf { settled }
        val pool = remaining + sidelined
        val songs = pool.filter { it == held || fits(it, energy, vibeKeep) }
        remaining.clear()
        remaining.addAll(songs)
        sidelined.clear()
        sidelined.addAll(pool - songs.toSet())
        setSize = played.size + 1 + remaining.size
        if (!settled) {
            if (loaded) {
                b.unload()
                loaded = false
            }
            plan = null
            perf?.let { a.plan = performancePlan(ta, it) }
            // The song the panel promised; if the queue moved on since, the next tick picks one.
            next = asked.next?.takeIf { it in remaining }
        }
        Log.i(TAG, "vibe: ${energy.label}, ${mode.label}, ${remaining.size} songs, at ${formatSec(posA)}; next \"${next?.title}\"")
        refreshQueueOffMain(ta)
    }

    /** Like [refreshQueue], for a whole re-pick: the list fills in at once and sorts itself a moment later. */
    private fun refreshQueueOffMain(current: TrackInfo) {
        queueJob?.cancel()
        val n = next
        val rest = if (n != null) remaining - n else remaining.toList()
        val before = played + current + listOfNotNull(n)
        queue = before + rest
        val from = n ?: current
        val at = played.size + if (n != null) 1 else 0
        val ranks = shape
        val size = setSize
        val wanted = energy
        val hour = java.time.LocalTime.now().hour
        queueJob = scope.launch {
            val order = withContext(Dispatchers.Default) { SetPlanner.upcoming(from, rest, ranks, at, size, hour, wanted) }
            queue = before + order
            publish()
        }
    }

    /** The mix replanned mid-song: its effects that would have started before now are left out. */
    private fun adoptPlan(a: Deck, ta: TrackInfo, nx: TrackInfo, posA: Double, tr: Transition) {
        plan = tr
        separateFor(ta, nx, tr)
        a.plan = FxPlan(ta.beatSec, ta.downbeatSec, tr.aPlan.gain, tr.aPlan.bass, perf?.events.orEmpty() + tr.aPlan.events.filter { it.start >= posA })
        refreshQueue(ta)
    }

    /**
     * Play full song: the rest of the song plays without tricks and B blends in over its last
     * bars. Asked again, the tricks come back and the DJ plans the mix afresh.
     */
    private fun applyFullSong(a: Deck, b: Deck, ta: TrackInfo, posA: Double) {
        fullSongAsked = false
        val nx = next ?: return
        val old = plan
        if (started || skipAsked > 0 || (old != null && (posA >= old.startSec || old.recipe == Recipe.DOUBLE_START))) return
        if (replayState == ReplayState.LOADED || loaded) b.unload()
        if (fullSong) {
            fullSong = false
            loaded = false
            // A hook replay already given up doesn't come back.
            perf = keptPerf?.let { Performance(it.events, it.speed, null, it.tricks, it.targetSpeed, null) }
            keptPerf = null
            plan = null
            perf?.let { a.plan = performancePlan(ta, it) }
            refreshQueue(ta)
            return
        }
        fullSong = true
        keptPerf = perf
        dropTricksAhead(ta, posA)
        val tr = TransitionPlanner.planFullSong(
            ta, mainEntryBar, posA, nx, history, aPitchSemis = a.pitchSemis, mode = mode, random = Random.Default,
            lyrics = wordPlayLyrics, styleFamily = styleFamily,
        )
        adoptPlan(a, ta, nx, posA, if (old != null && old.exitBar >= tr.exitBar) old else tr)
        Log.i(TAG, "full song: \"${ta.title}\" → \"${nx.title}\": ${plan?.description}")
    }

    /**
     * Asks for the stretches of both songs this mix plays over to be separated into stems, when
     * the mix moves their bass or vocals (that's what stems do better than EQ) and stems are on.
     */
    private fun separateFor(ta: TrackInfo, tb: TrackInfo, t: Transition) {
        if (!Stems.active(appContext)) return
        fun usesStems(p: FxPlan) = p.bass.hasRamps || p.events.any { it.type in STEM_MOVES }
        val a = decks[main]
        val posA = a.positionSec
        // Seconds of real time until A reaches an A-time moment.
        fun untilA(sec: Double) = ((sec - posA) / a.speed).coerceAtLeast(0.0)
        if (usesStems(t.aPlan)) {
            val from = min(t.startSec, t.exitSec) - STEM_RUN_UP_SEC
            StemJobs.request(appContext, ta.uri, ta.title, from, t.handoverSec + 1.0, untilA(from))
        }
        if (usesStems(t.bPlan)) {
            // B's seconds per A second while they overlap.
            val rate = if (t.beatmatched) ta.bpm * t.tempoMultiple / tb.bpm else 1.0
            StemJobs.request(appContext, tb.uri, tb.title, t.entrySec - 1.0, t.entrySec + (t.handoverSec - t.exitSec) * rate + 2.0, untilA(t.exitSec))
        }
    }

    /** Gives up on the incoming track (or the hook replay): the playing one carries on at full volume. */
    private fun dropIncoming(a: Deck, b: Deck, ta: TrackInfo) {
        Log.w(TAG, "skipping \"${b.track?.title}\"; \"${ta.title}\" plays on")
        if (replayState == ReplayState.DONE) next?.let { remaining.remove(it) }
        b.unload()
        perf?.let { a.plan = performancePlan(ta, it) }
        plan = null
        next = null
        loaded = false
        started = false
        backOutAt = null
        replayState = ReplayState.DONE
        lastLoggedBeat = -1
        refreshQueue(ta)
    }

    /** The playing track can't be played: cut straight to the next one from its start. */
    private fun skipAhead(a: Deck, b: Deck, ta: TrackInfo) {
        logHeard(ta)
        val t = next ?: remaining.firstOrNull()
        played += ta
        a.unload()
        b.unload()
        if (t == null) {
            stop()
            return
        }
        Log.w(TAG, "skipping \"${ta.title}\": straight into \"${t.title}\"")
        remaining.remove(t)
        next = null
        plan = null
        loaded = false
        started = false
        replayState = ReplayState.DONE
        lastLoggedBeat = -1
        phaseErrSec = 0.0
        main = 1 - main
        masterBpm = t.bpm
        mainEntryBar = t.musicStartBar
        b.load(t, musicStart(t), 1.0, FxPlan.EMPTY)
        beginTrack(b, t, t.musicStartBar)
        b.player.play()
        refreshQueue(t)
    }

    /** Loads the hook on the spare deck, starts it on the jump bar, crossfades, then swaps decks. */
    private fun runReplay(a: Deck, b: Deck, t: TrackInfo, posA: Double) {
        val p = perf ?: return
        val r = p.replay ?: return
        val at = t.barTime(r.atBar)
        val to = t.barTime(r.toBar)
        when (replayState) {
            ReplayState.PENDING -> if (posA >= at - REPLAY_PRELOAD_SEC) {
                if (posA > at - 0.5) {
                    replayState = ReplayState.DONE // too late to set up cleanly; skip it
                } else {
                    // Equal-power crossfade over two beats: both decks play the same track in sync.
                    // A rewind cuts instead, straight out of its spinback.
                    val fade = if (r.cut) 0.012 else 2 * t.beatSec
                    a.plan = performancePlan(t, p, gain = listOf(Ramp(at, at + fade, 1f, 0f, Law.CONSTANT_POWER)))
                    val bPlan = performancePlan(t, p, gain = listOf(Ramp(to, to + fade, 0f, 1f, Law.CONSTANT_POWER)))
                    leadSec = min(silentLead(bPlan, to), ((at - posA) / a.speed - LOAD_SEC).coerceAtLeast(0.0) * a.speed)
                    b.load(t, to - leadSec, a.speed, bPlan, a.pitchSemis)
                    replayState = ReplayState.LOADED
                }
            }
            ReplayState.LOADED -> if (cueIn(a, b, posA, at, to, a.speed, aEnded = false)) {
                replayState = ReplayState.PLAYING
                Log.i(TAG, "${if (r.cut) "rewind" else "hook replay"} in \"${t.title}\": ${formatSec(at)} → back to ${formatSec(to)}")
            }
            ReplayState.PLAYING -> {
                lockPhase(a, b, 1.0)
                if (posA >= at + t.barSec) {
                    a.fadeOutThenUnload(scope)
                    main = 1 - main
                    // The hook played twice: count those bars as played for pacing the exit.
                    mainEntryBar -= r.atBar - r.toBar
                    // The rewind's spinback is a one-off: the second pass plays through.
                    val after = if (r.cut) {
                        Performance(p.events.filterNot { it.type == FxType.BACKSPIN && it.end == at }, p.speed, p.replay, p.tricks, p.targetSpeed, p.keyLiftSec)
                    } else {
                        p
                    }
                    perf = after
                    decks[main].plan = performancePlan(t, after)
                    phaseErrSec = 0.0
                    replayState = ReplayState.DONE
                }
            }
            ReplayState.DONE -> Unit
        }
    }

    /**
     * Steps the playing track up a key for its last chorus. The mix out of it was planned for the
     * lifted key, so if the mix starts first, the lift happens on the mix's first beat instead.
     */
    private fun liftKey(a: Deck, posA: Double, mixStartSec: Double) {
        if (lifted) return
        val at = perf?.keyLiftSec ?: return
        if (posA >= minOf(at, mixStartSec)) {
            a.setPitch(a.pitchSemis + 1)
            lifted = true
            Log.i(TAG, "key lift +1 on \"${a.track?.title}\" at ${formatSec(posA)}")
        }
    }

    /**
     * While a Double start's second voice sings, puts B back where it should be against A when it is off by
     * more than phase lock can fix (it joined late after a slow or failed stream), so the drops
     * still land together. Never in the bar before the drop, where a jump would be heard.
     */
    private fun keepDoubleInStep(a: Deck, b: Deck, p: Transition, posA: Double) {
        val ta = a.track ?: return
        val tb = b.track ?: return
        val drop = p.phases.firstOrNull()?.endSec ?: return
        if (posA >= drop - ta.barSec || !b.player.isPlaying || !a.player.isPlaying) return
        val now = SystemClock.uptimeMillis()
        if (now - lastResync < RESYNC_MS) return
        val want = p.entrySec + (posA - p.startSec) * (tb.beatSec / ta.beatSec)
        val off = b.positionSec - want
        if (abs(off) < RESYNC_SEC) return
        lastResync = now
        Log.i(TAG, "double start: B off by %.2f s, back in step".format(off))
        b.seek(want)
        b.setSpeed(baseSpeedB)
        lock.reset(now)
    }

    /** Applies the performance's speed lane (master-tempo glide, tempo push), rate-limited. */
    private fun followPerformanceSpeed(deck: Deck, pos: Double) {
        val p = perf ?: return
        val now = SystemClock.uptimeMillis()
        val s = p.speed.at(pos).toDouble()
        // A big jump is a trick (a half-time bar) and must land on its beat: no waiting.
        val jump = abs(s - deck.speed) > 0.1
        if (!jump && now - lastSpeedSet < ADJUST_MS) return
        if (abs(s - deck.speed) > 0.0015) {
            deck.setSpeed(s)
            lastSpeedSet = now
        }
    }

    /**
     * How long B can play before [entrySec] without being heard: as far as its song goes back, if
     * its plan keeps it at zero there and no effect is running (their tails would be heard).
     */
    private fun silentLead(plan: FxPlan, entrySec: Double): Double {
        val lead = min(SILENT_LEAD_SEC, entrySec)
        val quiet = plan.gain.at(entrySec - 0.001) == 0f &&
            plan.events.none { it.start < entrySec - 0.001 && it.end > entrySec - lead - LEAD_CLEAR_SEC }
        return if (quiet) lead else 0.0
    }

    /**
     * Brings B in so it is at [entrySec] exactly when A is at [exitSec], the way a DJ lines the
     * next record up in the headphones: B starts [leadSec] early, silent (its plan opens the fader
     * at its entry), and is put in step before anyone hears it. A song that enters on its very
     * first beat has nothing to play early; it starts ahead by the deck's own start-up time.
     * True once B is in.
     */
    private fun cueIn(a: Deck, b: Deck, posA: Double, exitSec: Double, entrySec: Double, speedB: Double, aEnded: Boolean): Boolean {
        val now = SystemClock.uptimeMillis()
        val untilIn = if (aEnded) 0.0 else (exitSec - posA) / a.speed
        val due = untilIn <= 0
        if (!b.player.playWhenReady) {
            if (!due && untilIn > leadSec / speedB + startLagSec) return false
            b.setSpeed(speedB)
            b.player.play()
            cuedAt = now
            lock.reset(now)
        }
        val posB = b.positionSec
        val moved = posB - (entrySec - leadSec)
        if (cuedAt != 0L && moved > 0.03) {
            val lag = (now - cuedAt) / 1000.0 - moved / b.speed
            if (lag in 0.0..MAX_START_LAG_SEC) startLagSec = (startLagSec + lag) / 2
            cuedAt = 0L
        }
        val off = (posB - (entrySec - untilIn * speedB)) / speedB
        if (due) {
            // Not there (the stream was late, or A ended early): in from its entry now, not silence.
            if (off < -MAX_CUE_OFF_SEC) b.seek(entrySec)
            Log.i(TAG, "cue: \"${b.track?.title}\" in ${"%+.0f".format(off * 1000)} ms off, after ${"%.1f".format(leadSec)} s silent (start-up ${"%.0f".format(startLagSec * 1000)} ms)")
            baseSpeedB = speedB
            b.setSpeed(speedB)
            lock.reset(now)
            return true
        }
        if (!b.player.isPlaying) return false
        if (abs(off) > MAX_CUE_OFF_SEC && untilIn > 2 && now - lastResync > RESYNC_MS) {
            lastResync = now
            b.seek(entrySec - (untilIn - startLagSec) * speedB)
            b.setSpeed(speedB)
            lock.reset(now)
            return false
        }
        // Any nudge is over, and B at its own speed, before it is heard.
        b.setSpeed(speedB * lock.step(now, off, LOCKED_SEC, 0.1, byMs = now + (untilIn * 1000).toLong()))
        return false
    }

    /**
     * Compares where each deck is within its beat and nudges B's speed to close the gap. B comes
     * in already lined up ([cueIn]); this holds it there, and is quicker while B is barely audible.
     */
    private fun lockPhase(a: Deck, b: Deck, multiple: Double) {
        val now = SystemClock.uptimeMillis()
        if (!a.player.isPlaying || !b.player.isPlaying) return
        val ta = a.track ?: return
        val tb = b.track ?: return
        val errSec = phaseOff(ta, a.positionSec, tb, b.positionSec, multiple) / a.speed
        phaseErrSec = errSec
        val faint = b.plan.gain.at(b.positionSec) < 0.15f
        b.setSpeed(baseSpeedB * if (faint) lock.step(now, errSec, LOCKED_SEC, 0.1) else lock.step(now, errSec, HEARD_OFF_SEC, 0.03))
    }

    private fun formatSec(sec: Double): String {
        val s = max(0, sec.roundToInt())
        return "%d:%02d".format(s / 60, s % 60)
    }

    /** One log line per beat of a transition: both decks' volume, so the crossfade can be checked on the phone. */
    private fun logCrossfade(a: Deck, b: Deck, p: Transition, posA: Double) {
        val ta = a.track ?: return
        val beatNo = floor((posA - p.startSec) / ta.beatSec).toInt()
        if (beatNo == lastLoggedBeat || posA > p.handoverSec + ta.barSec) return
        lastLoggedBeat = beatNo
        val gainA = a.plan.gain.at(posA)
        val gainB = if (started) b.plan.gain.at(b.positionSec) else 0f
        Log.i(TAG, "xfade ${p.recipe.label} beat $beatNo: A ${(gainA * 100).roundToInt()}% · B ${(gainB * 100).roundToInt()}%")
    }

    /** Saves the song that just stopped being the main one, for the listening stats. */
    private fun logHeard(t: TrackInfo?) {
        val sec = (heardMs / 1000).toInt()
        heardMs = 0
        if (t == null || sec < 1) return
        val play = Play(
            System.currentTimeMillis(), setStartedAt, t.uri, t.title, t.artist, t.genreFamily,
            runCatching { SfxDressing.languageOf(t) }.getOrNull(), crate.orEmpty(), sec,
        )
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { plays.add(play) }
    }

    private fun finishTransition(p: Transition) {
        lastLoggedBeat = -1
        Log.i(TAG, "done ${p.recipe.label}: \"${decks[main].track?.title}\" → \"${decks[1 - main].track?.title}\"")
        logHeard(decks[main].track)
        decks[main].track?.let { played += it }
        // A song the listener skipped extends the run of skips; one played out ends it.
        decks[main].track?.let { if (skipAsked > 0) skippedRun += it else skippedRun.clear() }
        decks[main].fadeOutThenUnload(scope)
        main = 1 - main
        next?.let { remaining.remove(it) }
        next = null
        history += p.recipe
        plan = null
        loaded = false
        started = false
        phaseErrSec = 0.0
        val deck = decks[main]
        deck.setSpeed(baseSpeedB)
        val t = deck.track ?: return
        // Every song settles at its own tempo; the next mix eases this one to the song after.
        masterBpm = t.bpm
        mainEntryBar = p.entryBar
        beginTrack(deck, t, p.entryBar)
        refreshQueue(t)
    }

    /**
     * Adds songs that finished analysing after the set started (and belong to it) to what's left
     * to play: they become candidates for every pick from now on. A next track already chosen
     * stays chosen. Main thread, like the rest of the engine.
     */
    fun addTracks(tracks: List<TrackInfo>) {
        if (loop == null) return
        val known = (played + remaining + sidelined).mapTo(HashSet()) { it.uri }
        decks.forEach { d -> d.track?.let { known += it.uri } }
        next?.let { known += it.uri }
        val fresh = tracks.filter { it.uri !in known }
        if (fresh.isEmpty()) return
        // The newcomers' energies are ranked against the rest of the set.
        shape = SetShape.forSet(played + remaining + sidelined + fresh + listOfNotNull(decks[main].track))
        val (joining, left) = fresh.partition { fits(it, energy, vibeKeep) }
        remaining.addAll(joining)
        sidelined.addAll(left)
        setSize += joining.size
        decks[main].track?.let(::refreshQueue)
        publish()
    }

    /**
     * Gives a set that is playing in order the rest of its order: [order] is the whole set, what has
     * played included. The song playing and one already lined up stay. False, with nothing changed,
     * when the set is no longer playing in order (stopped, or the listener changed its course).
     */
    fun followOrder(order: List<TrackInfo>): Boolean {
        if (loop == null || planned.isEmpty()) return false
        val current = decks[main].track ?: return false
        val heard = (played + current + listOfNotNull(next)).mapTo(HashSet()) { it.uri }
        val ahead = order.filter { it.uri !in heard }
        planned = ahead
        remaining.clear()
        next?.let { remaining += it }
        remaining.addAll(ahead)
        setSize = played.size + 1 + remaining.size
        shape = SetShape.forSet(played + current + remaining)
        refreshQueue(current)
        publish()
        return true
    }

    /** What a set has played and can no longer change: the songs heard, the one playing, the one lined up. */
    fun settled(): List<TrackInfo> = played + listOfNotNull(decks[main].track, next)

    /**
     * Takes the songs [drop] picks out of the songs still to come (a hidden song). The song
     * playing and the one already lined up stay: the playing one leaves by [skip].
     */
    fun dropTracks(drop: (TrackInfo) -> Boolean) {
        if (loop == null) return
        val gone = remaining.filter { it != next && drop(it) }
        remaining.removeAll(gone.toSet())
        val side = sidelined.removeAll(drop)
        if (gone.isEmpty() && !side) return
        setSize -= gone.size
        decks[main].track?.let(::refreshQueue)
        publish()
    }

    private fun refreshQueue(current: TrackInfo) {
        queueJob?.cancel()
        val n = next
        val hour = java.time.LocalTime.now().hour
        val ahead = if (planned.isNotEmpty()) {
            val order = planned.filter { it in remaining && it != n }
            val rest = remaining.filter { it != n && it !in order }
            val last = order.lastOrNull() ?: n ?: current
            listOfNotNull(n) + order + SetPlanner.upcoming(last, rest, shape, played.size + order.size + 1, setSize, hour, energy)
        } else if (n != null) {
            listOf(n) + SetPlanner.upcoming(n, remaining - n, shape, played.size + 1, setSize, hour, energy)
        } else {
            SetPlanner.upcoming(current, remaining, shape, played.size, setSize, hour, energy)
        }
        queue = played + current + ahead
    }

    private fun publish() {
        val a = decks[main]
        val b = decks[1 - main]
        val ta = a.track ?: return
        val p = plan
        val next = next
        val posA = a.positionSec
        val bPlaying = started || replayState == ReplayState.PLAYING
        val posB = if (bPlaying) b.positionSec else null
        val bPlan = if (started) b.plan else null
        // "Mixing" runs until B has fully taken over; A may keep ringing (echo tails) after that.
        val span = p?.let { it.handoverSec - it.startSec } ?: 1.0
        val mixing = p != null && posA >= p.startSec && posA < p.handoverSec
        val mixBars = p?.let { (span / ta.barSec).roundToInt() } ?: 0
        val rate = when {
            started -> b.speed
            p != null && next != null -> p.speedForB(ta, next, a.speed)
            else -> a.speed
        }
        val tricks = perf?.tricks.orEmpty()
        val now = tricks.firstOrNull { posA >= it.startSec && posA < it.endSec }
            ?: if (replayState == ReplayState.PLAYING) tricks.firstOrNull { it.label == "Hook replay" } else null
        val upcoming = tricks.filter { it.startSec > posA && (p == null || it.endSec <= p.startSec - CLEAR_BARS * ta.barSec) }.minByOrNull { it.startSec }
        _state.value = EngineState(
            running = true,
            paused = paused,
            crate = crate,
            mode = mode,
            index = played.size,
            set = queue,
            current = a.toState(posA, a.plan),
            incoming = if (started && posB != null) b.toState(posB, b.plan) else null,
            next = next,
            recipe = p?.let {
                when (it.recipe) {
                    // Name the word, and the drum, rather than the move in general.
                    Recipe.WORD_PLAY, Recipe.VOCAL_TEASE -> it.description.substringBefore(" · ")
                    Recipe.DRUM_FILL_CUT -> it.description.substringBefore(" at ")
                    else -> it.recipe.label
                }
            },
            transition = p?.description,
            secondsToMix = if (p != null && posA < p.startSec) (p.startSec - posA) / a.speed else null,
            mixing = mixing,
            mixProgress = if (p != null) ((posA - p.startSec) / span).coerceIn(0.0, 1.0).toFloat() else 0f,
            mixBar = if (mixing) min(mixBars, floor((posA - p!!.startSec) / ta.barSec).toInt() + 1) else 0,
            mixBars = mixBars,
            exitSec = p?.exitSec,
            entrySec = p?.entrySec,
            rate = rate,
            pitchSemitones = 12 * log2(rate),
            phaseErrMs = phaseErrSec * 1000,
            fx = fxRack(a.plan, posA, bPlan, posB),
            phases = p?.phases?.map {
                PhaseUi(it.label, ((it.startSec - p.startSec) / span).toFloat(), ((it.endSec - p.startSec) / span).toFloat())
            }.orEmpty(),
            masterBpm = masterBpm,
            trickNow = now?.label,
            trickNext = upcoming?.label,
            secondsToTrick = upcoming?.let { (it.startSec - posA) / a.speed },
            nextPitchSemis = p?.bPitchSemis ?: 0,
            tempoChange = if (p != null && next != null) tempoChange(p, ta, a.speed, next) else null,
            octaveTempo = if (p != null && next != null && p.recipe in OctaveMix.RECIPES) OctaveMix.tempoText(ta, next, p.recipe) else null,
            skipping = skipAsked,
            canSkip = next != null && !started && (p == null || posA < p.startSec) && skipAsked < 2,
            fullSong = fullSong,
            canFullSong = next != null && !started && (p == null || posA < p.startSec) && skipAsked == 0,
            energy = energy,
            canChangeVibe = remaining.size + sidelined.size > 0,
            doubleCue = p?.takeIf { it.recipe == Recipe.DOUBLE_START && mixing }?.let { doubleCue(it, posA, a.speed) },
            doubleDropSec = p?.takeIf { it.recipe == Recipe.DOUBLE_START && mixing }?.phases?.getOrNull(1)?.startSec,
            doubleEndSec = p?.takeIf { it.recipe == Recipe.DOUBLE_START && mixing }?.endSec,
        )
    }

    /** Where a Double start is: counting down to the drop, then to A's way out. */
    private fun doubleCue(p: Transition, posA: Double, speed: Double): String {
        val drop = p.phases.getOrNull(1)?.startSec ?: p.startSec
        return if (posA < drop) "B's beat in ${formatSec((drop - posA) / speed)}" else "A fading out"
    }

    /** The two tempos as heard ("128 → 113 BPM"): B plays at its own, and A eases or ramps to it. */
    private fun tempoChange(p: Transition, a: TrackInfo, aSpeed: Double, b: TrackInfo): String {
        if (p.recipe in OctaveMix.RECIPES) return OctaveMix.tempoText(a, b, p.recipe)
        val from = (a.bpm * aSpeed).roundToInt()
        val to = (b.bpm * p.speedForB(a, b, aSpeed)).roundToInt()
        if (from == to && p.aSpeedRamp == null) return "same tempo"
        return when {
            p.recipe == Recipe.LOOP_RAMP -> "ramp $from → $to BPM"
            p.aSpeedRamp != null -> "ease $from → ${b.bpm.roundToInt()} BPM"
            else -> "$from → $to BPM"
        }
    }

    private fun Deck.toState(pos: Double, plan: FxPlan): DeckState? {
        val t = track ?: return null
        return DeckState(
            uri = t.uri,
            title = t.title,
            artist = t.artist,
            genre = t.genre,
            bpm = t.bpm * speed,
            positionSec = pos,
            durationSec = t.durationSec,
            gain = plan.gain.at(pos),
            reversing = (plan.active(FxType.BACKSPIN, pos) ?: plan.active(FxType.SLIP_REVERSE, pos)) != null,
            key = Camelot.code(t.keyPc + pitchSemis, t.keyMinor),
            pitchSemis = pitchSemis,
        )
    }

    internal companion object {
        private fun frac(x: Double) = x - floor(x)

        /**
         * How far B at [posB] is ahead of A's beat at [posA], in A's seconds. With B's beats [multiple] to
         * one of A's, a whole beat of the slower song is compared, so every second fast beat must meet a slow one.
         */
        fun phaseOff(a: TrackInfo, posA: Double, b: TrackInfo, posB: Double, multiple: Double): Double {
            val unitA = max(1.0, 1 / multiple)
            val unitB = max(1.0, multiple)
            var diff = frac((posB - b.downbeatSec) / b.beatSec / unitB) - frac((posA - a.downbeatSec) / a.beatSec / unitA)
            if (diff >= 0.5) diff -= 1 else if (diff < -0.5) diff += 1
            return diff * unitA * a.beatSec
        }

        /** Mixes shown by the word they turn on. */
        val NAMES_ITS_WORD = setOf(Recipe.WORD_PLAY, Recipe.VOCAL_TEASE)

        /** B further out of step than this just before a tease's loop halves: the tease is given up. */
        const val MAX_TEASE_OFF_SEC = 0.06

        /** The moves stems play on the real parts: a bass kill and the vocal cut and isolate (and any bass swap). */
        val STEM_MOVES = setOf(FxType.BASS_KILL, FxType.VOCAL_CUT, FxType.VOCAL_ISOLATE)

        /** Seconds of the outgoing song separated before its first effect, so the stems are lined up in time. */
        const val STEM_RUN_UP_SEC = 4.0

        /** The tricks stems improve: the bass kill before a drop (the kick stays) and the word loop (sung alone). */
        val TRICK_STEM_MOVES = setOf(FxType.BASS_KILL, FxType.STEM_ACAPELLA)

        /** A trick's window starts this long before it, to line the stems up. */
        const val STEM_TRICK_RUN_UP_SEC = 2.5

        /** Tricks sooner than this (a song's first minute or so) wouldn't be ready: not asked for. */
        const val STEM_TRICK_MIN_LEAD_SEC = 45.0

        const val TAG = "AutoDJ"

        /** How long before a word-play cut the visualizer announces it. */
        const val WORD_CUE_SEC = 8.0
        const val TICK_MS = 15L
        val ON_TV = BuildConfig.FLAVOR_device == "tv"
        const val ADJUST_MS = 150L
        const val PRELOAD_SEC = 14.0

        /** B plays silently for up to this long before it is heard, to get in step with A. */
        const val SILENT_LEAD_SEC = 6.0

        /** No effect may run this long before that run-up: its tail would be heard. */
        const val LEAD_CLEAR_SEC = 3.0

        /** Time kept for a deck to open its song, before its run-up. */
        const val LOAD_SEC = 1.5

        /** Two kicks this close are one; once B is heard, only a gap past [HEARD_OFF_SEC] is worth a nudge. */
        const val LOCKED_SEC = 0.008
        const val HEARD_OFF_SEC = 0.015

        /** B further out than this is moved, not nudged. */
        const val MAX_CUE_OFF_SEC = 0.35
        const val MAX_START_LAG_SEC = 0.6

        /** B's separated voice in a Double start: the run-up to line it up, and about how long the decks take to open. */
        const val DOUBLE_STEM_RUN_UP_SEC = 1.5
        const val DOUBLE_OPEN_SEC = 2.0

        /** How long a Double start waits for both decks to be ready before starting anyway. */
        const val DOUBLE_READY_MS = 15000L

        /** B further than this from its place in a Double start is put back (phase lock covers less). */
        const val RESYNC_SEC = 0.12
        const val RESYNC_MS = 2000L
        const val REPLAY_PRELOAD_SEC = 10.0
        const val PUBLISH_EVERY = 3

        /** A deck meant to be playing whose position hasn't moved for this long has stalled. */
        const val STALL_MS = 4000L

        /** Bars kept clear of the track's own tricks before a mix starts. */
        const val CLEAR_BARS = 8


        /** Rack cards in display order, each covering one or more effect types. */
        val RACK = listOf(
            "Filter" to listOf(FxType.HIGH_PASS, FxType.LOW_PASS),
            "Echo" to listOf(FxType.ECHO),
            "Reverb" to listOf(FxType.REVERB),
            "Loop roll" to listOf(FxType.LOOP_ROLL),
            "Scratch" to listOf(FxType.SCRATCH),
            "Spin / brake" to listOf(FxType.BACKSPIN, FxType.SLIP_REVERSE, FxType.BRAKE),
            "Gate" to listOf(FxType.GATE),
            "Tremolo" to listOf(FxType.TREMOLO),
            "Flanger" to listOf(FxType.FLANGER),
            "Phaser" to listOf(FxType.PHASER),
            "Lo-fi" to listOf(FxType.LOFI),
            "Vocals" to listOf(FxType.VOCAL_CUT, FxType.VOCAL_ISOLATE),
            "EQ" to listOf(FxType.BASS_BOOST, FxType.BASS_KILL, FxType.MID_CUT, FxType.TREBLE_CUT),
            "Sound FX" to FxType.entries.filter { it.isSfx },
        )

        fun fxRack(aPlan: FxPlan, posA: Double, bPlan: FxPlan?, posB: Double?): List<FxStatus> {
            val cards = RACK.map { (name, types) ->
                val onA = types.firstNotNullOfOrNull { aPlan.active(it, posA) }
                val onB = if (bPlan != null && posB != null) types.firstNotNullOfOrNull { bPlan.active(it, posB) } else null
                val uses = types.any { aPlan.uses(it) || bPlan?.uses(it) == true }
                when {
                    onA != null -> FxStatus(name, true, describe(onA, "A", posA), "A", onA.progress(posA), (onA.end - posA) / aPlan.beatSec)
                    onB != null -> FxStatus(name, true, describe(onB, "B", posB!!), "B", onB.progress(posB), (onB.end - posB) / bPlan!!.beatSec)
                    else -> FxStatus(name, false, if (uses) "Planned" else "Standby")
                }
            }
            val swapping = aPlan.bass.movingAt(posA) || (bPlan != null && posB != null && bPlan.bass.movingAt(posB))
            val swapUsed = aPlan.bass.hasRamps || bPlan?.bass?.hasRamps == true
            return cards + FxStatus("Bass EQ", swapping, if (swapping) "Low-shelf swap" else if (swapUsed) "Planned" else "Standby", progress = 1f - aPlan.bass.at(posA))
        }

        private fun describe(e: FxEvent, deck: String, t: Double): String {
            val amount = e.amount(t)
            return when (e.type) {
                FxType.HIGH_PASS -> "$deck high-pass ${hz(FxPlan.highPassHz(amount))}"
                FxType.LOW_PASS -> "$deck low-pass ${hz(FxPlan.lowPassHz(amount))}"
                FxType.ECHO -> "$deck ${beats(e.p1)} beat · g ${"%.2f".format(e.p2)}"
                FxType.REVERB -> "$deck RT60 ${"%.1f".format(e.p1)} s"
                FxType.LOOP_ROLL -> "$deck ${beats(e.p1)} beat roll"
                FxType.SCRATCH -> "$deck baby scratch"
                FxType.BACKSPIN -> "$deck spin-back"
                FxType.SLIP_REVERSE -> "$deck slip reverse"
                FxType.GATE -> "$deck ${note(e.p1)} square"
                FxType.TREMOLO -> "$deck sine AM ${note(e.p1)}"
                FxType.FLANGER -> "$deck ${e.p1} Hz sweep"
                FxType.PHASER -> "$deck 4-stage ${e.p1} Hz"
                FxType.LOFI -> {
                    val bits = (16 - amount * (16 - e.p1)).roundToInt()
                    val factor = 1 + (amount * (e.p2 - 1)).roundToInt()
                    "$deck $bits-bit ÷$factor"
                }
                FxType.VOCAL_CUT -> "$deck vocal out ${(amount * 100).roundToInt()}%"
                FxType.VOCAL_ISOLATE -> "$deck vocal up ${(amount * 100).roundToInt()}%"
                FxType.BRAKE -> "$deck turntable stop"
                else -> if (e.type.isSfx) "$deck ${e.type.label.lowercase()}" else e.type.label
            }
        }

        private fun hz(f: Double) = if (f >= 1000) "%.1f kHz".format(f / 1000) else "${f.roundToInt()} Hz"

        private fun beats(b: Float) = when (b) {
            0.125f -> "1/8"
            0.25f -> "1/4"
            0.5f -> "1/2"
            0.75f -> "3/4"
            else -> if (b == b.roundToInt().toFloat()) "${b.roundToInt()}" else "%.2f".format(b)
        }

        /** A period in beats as a note value: 0.5 beat = 1/8 note. */
        private fun note(b: Float) = "1/${(4 / b).roundToInt()}"
    }
}
