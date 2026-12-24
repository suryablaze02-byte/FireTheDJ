package com.autodj.desktop

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import com.autodj.dj.FxProcessor
import sonic.Sonic
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The one sound output: both decks rendered block by block on a single thread and summed, so they
 * stay in step to the sample. What each deck is *heard* playing comes from the sound card's own
 * clock, which is what the engine beat-matches by.
 */
object Mixer {
    const val RATE = 44100
    private const val BLOCK = 441
    /** Sound queued ahead of the speaker: enough to ride out a busy PC, short enough for skips to feel instant. */
    private const val AHEAD = RATE * 12 / 100
    private const val IDLE_CLOSE_MS = 10_000L
    private val FORMAT = AudioFormat(RATE.toFloat(), 16, 2, true, false)

    /** Everything sent to the speaker, for tests. */
    internal var tap: ((ByteArray) -> Unit)? = null

    /** For tests on a PC someone is using: the output runs as ever, so its clock is real, but nothing is heard. */
    private val silent = System.getProperty("firethedj.silent") != null

    /** The sound outputs Windows offers, by name. */
    fun outputs(): List<String> = AudioSystem.getMixerInfo().filter { opens(it) }.map { it.name }.filterNot { it.startsWith("Primary Sound") }.distinct()

    private fun opens(m: javax.sound.sampled.Mixer.Info) = AudioSystem.getMixer(m).isLineSupported(javax.sound.sampled.DataLine.Info(SourceDataLine::class.java, FORMAT))

    private val decks = CopyOnWriteArrayList<DeckPlayer>()
    private val wake = Object()

    /** Frames written since the app started, across reopened outputs. */
    @Volatile private var written = 0L
    // The heard position: an estimate at a moment, nudged towards what the sound card reports.
    private class Clock(val frame: Double, val nanos: Long)
    @Volatile private var clock: Clock? = null

    fun add(d: DeckPlayer) {
        decks += d
        if (decks.size == 1) Thread(::loop, "mixer").apply { isDaemon = true; priority = Thread.MAX_PRIORITY }.start()
    }

    fun poke() = synchronized(wake) { wake.notifyAll() }

    /** The output frame coming out of the speaker now. */
    fun heard(): Double {
        val c = clock ?: return written.toDouble()
        return min(written.toDouble(), c.frame + (System.nanoTime() - c.nanos) * 1e-9 * RATE)
    }

    /** The volume slider as a gain: squared, so its lower half isn't all loud. */
    private fun level() = Prefs.volume.let { it * it }

    private fun headroom(b: FloatArray): Float {
        var peak = 1f
        for (x in b) peak = max(peak, abs(x))
        return 1f / peak
    }

    private fun loop() {
        while (true) {
            synchronized(wake) { while (decks.none { it.wantsToPlay }) wake.wait(1000) }
            try {
                // The one picked in Settings, or Windows' own choice when there's none or it's unplugged.
                val picked = Prefs.output
                val device = if (picked.isEmpty()) null else AudioSystem.getMixerInfo().firstOrNull { it.name == picked && opens(it) }
                (if (device == null) AudioSystem.getSourceDataLine(FORMAT) else AudioSystem.getSourceDataLine(FORMAT, device)).use { line ->
                    line.open(FORMAT, AHEAD * 4)
                    line.start()
                    play(line, picked)
                }
            } catch (e: Exception) {
                // No speakers, or the ones in use were unplugged: try again shortly, with whatever there is.
                Log.w("AutoDJ", "sound output: ${e.message}; trying again")
                Thread.sleep(700)
            }
            clock = null
        }
    }

    private fun play(line: SourceDataLine, picked: String) {
        val base = written
        // One block is held back, so the limiter sees a peak coming and eases down before it.
        var next = FloatArray(BLOCK * 2)
        var mix = FloatArray(BLOCK * 2)
        var gain = 1f
        var volume = level()
        val out = ByteArray(BLOCK * 4)
        var idleSince = 0L
        var stalledSince = 0L
        var lastPos = -1L
        while (Prefs.output == picked) {
            mix = next.also { next = mix }
            next.fill(0f)
            var any = false
            for (d in decks) if (d.render(next, BLOCK, written + BLOCK)) any = true
            // Only two loud decks together ever pass full level: then the sum is turned down, never clipped.
            val to = min(min(headroom(mix), headroom(next)), gain + BLOCK / (0.3f * RATE))
            val loud = level()
            for (f in 0 until BLOCK) {
                val g = (gain + (to - gain) * f / BLOCK) * (volume + (loud - volume) * f / BLOCK)
                for (i in 2 * f..2 * f + 1) {
                    val v = (mix[i] * g * 32767f).toInt().coerceIn(-32768, 32767)
                    out[2 * i] = v.toByte()
                    out[2 * i + 1] = (v shr 8).toByte()
                }
            }
            gain = to
            volume = loud
            tap?.invoke(out)
            if (silent) out.fill(0)
            var sent = 0
            // Every bit of sound queued has been played: the listener just heard a gap.
            if (any && written - base > AHEAD && line.available() >= line.bufferSize) Log.w("AutoDJ", "sound: ran dry")
            while (sent < out.size) {
                val n = line.write(out, sent, out.size - sent)
                if (n <= 0) error("the output closed")
                sent += n
            }
            written += BLOCK
            val now = System.nanoTime()
            val pos = line.longFramePosition
            val real = (base + pos).toDouble()
            val c = clock
            val guess = if (c == null) real else c.frame + (now - c.nanos) * 1e-9 * RATE
            clock = Clock(if (c == null || abs(real - guess) > RATE / 10) real else guess + 0.05 * (real - guess), now)
            // A device that vanished can go on swallowing sound with its clock stopped.
            if (pos != lastPos) { lastPos = pos; stalledSince = now } else if (now - stalledSince > 2_000_000_000L) error("the output stopped")
            if (any) idleSince = 0 else {
                if (idleSince == 0L) idleSince = now
                if (now - idleSince > IDLE_CLOSE_MS * 1_000_000) return
            }
        }
    }
}

/**
 * One deck's player: decoding ahead on its own thread, then (on the mixer's) the deck's effects at the
 * song's own speed, then tempo and key by Sonic, the same stretcher the phone's player uses.
 */
class DeckPlayer(private val fx: FxProcessor) {
    /** A decoded block; [end] marks the song's last. */
    private class Block(val turn: Int, val pcm: ShortArray, val end: Boolean = false)
    private class Heard(val from: Long, val frames: Int, val sec: Double, val perFrame: Double)

    private val lock = Any()
    private var source: Uri? = null
    private var feeder: Thread? = null
    private var queue = ArrayBlockingQueue<Block>(1)
    @Volatile private var turn = 0
    @Volatile private var seekTo = 0.0

    private var sonic = Sonic(Mixer.RATE, 2)
    private var block: ShortArray? = null
    private var blockAt = 0
    private var fed = 0.0
    private var clockSec = 0.0
    private var ended = false
    private val history = ArrayDeque<Heard>()
    private var target = 0.0
    private val pcm = ByteBuffer.allocateDirect(CHUNK * 4).order(ByteOrder.nativeOrder())
    private var shorts = ShortArray(0)
    private var gainNow = 1f

    @Volatile private var speedSet = 1f
    @Volatile private var pitchSet = 1f
    val speed get() = speedSet
    @Volatile var volume = 1f

    var onError: (String) -> Unit = {}

    @Volatile var playWhenReady = false
        set(v) { field = v; if (v) Mixer.poke() }

    @Volatile var playbackState = Player.STATE_IDLE
        private set

    val isPlaying get() = playWhenReady && playbackState == Player.STATE_READY
    internal val wantsToPlay get() = playWhenReady && source != null && playbackState != Player.STATE_ENDED

    init {
        fx.configure(AudioProcessor.AudioFormat(Mixer.RATE, 2, C.ENCODING_PCM_16BIT))
        Mixer.add(this)
    }

    fun play() { playWhenReady = true }
    fun pause() { playWhenReady = false }

    fun setParameters(speed: Float, pitch: Float) { speedSet = speed; pitchSet = pitch }

    /** Opens [uri] at [sec], paused. The deck has already told its effects where they start. */
    fun open(uri: Uri, sec: Double) {
        stop()
        synchronized(lock) {
            source = uri
            restart(sec)
            val q = ArrayBlockingQueue<Block>(QUEUE)
            queue = q
            feeder = Thread({ feed(uri, q) }, "deck").apply { isDaemon = true; start() }
        }
    }

    fun seek(sec: Double) = synchronized(lock) {
        if (source == null) return
        restart(sec)
        queue.clear()
    }

    /** Opens the source again from [sec], after a failure. */
    fun reopen(sec: Double) = source?.let { val go = playWhenReady; open(it, sec); playWhenReady = go }

    private fun restart(sec: Double) {
        seekTo = sec
        turn++
        target = sec
        fed = sec
        clockSec = sec
        ended = false
        block = null
        sonic = Sonic(Mixer.RATE, 2)
        history.clear()
        fx.flush()
        playbackState = Player.STATE_BUFFERING
    }

    fun stop() {
        synchronized(lock) {
            source = null
            turn++
            feeder?.interrupt()
            feeder = null
            queue.clear()
            history.clear()
            block = null
            playbackState = Player.STATE_IDLE
        }
    }

    private fun feed(uri: Uri, q: ArrayBlockingQueue<Block>) {
        var on = -1
        try {
            AudioFile(uri, Mixer.RATE).use { f ->
                while (q === queue && source != null) {
                    val now = turn
                    if (on != now) { on = now; f.seek(seekTo) }
                    val pcm = f.read()
                    f.failure?.let { error(it) }
                    val b = Block(now, pcm ?: ShortArray(0), end = pcm == null)
                    while (turn == now && !q.offer(b, 100, TimeUnit.MILLISECONDS)) Unit
                    // At the end: wait here in case of a jump back.
                    if (pcm == null) while (turn == now && q === queue) Thread.sleep(20)
                }
            }
        } catch (_: InterruptedException) {
        } catch (e: Throwable) {
            if (q === queue && source != null) {
                playbackState = Player.STATE_IDLE
                onError(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Song time coming out of the speaker now. */
    val positionSec: Double
        get() = synchronized(lock) {
            val at = Mixer.heard()
            val h = history.lastOrNull { it.from <= at } ?: return target
            h.sec + min(at - h.from, h.frames.toDouble()) * h.perFrame
        }

    /** Mixer thread: adds this deck's next [frames] to [mix]. False when it has nothing to play. */
    internal fun render(mix: FloatArray, frames: Int, outFrame: Long): Boolean = synchronized(lock) {
        // Ready means enough decoded to start; also while paused, so a cued deck reports it.
        if (playbackState == Player.STATE_BUFFERING && (queue.size >= READY || queue.any { it.end })) playbackState = Player.STATE_READY
        if (!playWhenReady || playbackState != Player.STATE_READY) return false
        sonic.speed = speedSet
        sonic.pitch = pitchSet
        while (sonic.samplesAvailable() < frames && !ended) if (!pull()) break
        if (shorts.size < frames * 2) shorts = ShortArray(frames * 2)
        val n = sonic.readShortFromStream(shorts, frames)
        if (n == 0) {
            // Finished only once the last of it has been heard.
            if (!ended) playbackState = Player.STATE_BUFFERING
            else if (history.lastOrNull()?.let { Mixer.heard() >= it.from + it.frames } != false) playbackState = Player.STATE_ENDED
            return !ended
        }
        val v = volume
        for (i in 0 until n) {
            val g = gainNow + (v - gainNow) * (i + 1) / n
            mix[2 * i] += shorts[2 * i] / 32768f * g
            mix[2 * i + 1] += shorts[2 * i + 1] / 32768f * g
        }
        gainNow = v
        val step = speedSet / Mixer.RATE.toDouble()
        history.addLast(Heard(outFrame, n, clockSec, step))
        while (history.size > KEEP) history.removeFirst()
        clockSec += n * step
        // Sonic works a wave cycle at a time, so where it has got to wobbles; the clock runs smoothly and leans towards it.
        clockSec += 0.02 * (fed - (sonic.inputPending() + sonic.samplesAvailable() * speedSet) / Mixer.RATE - clockSec)
        true
    }

    /** One chunk of the song through the effects and into the stretcher. */
    private fun pull(): Boolean {
        var b = block
        if (b == null) {
            val next = queue.poll() ?: return false
            if (next.turn != turn) return true
            if (next.end) { ended = true; sonic.flushStream(); return true }
            b = next.pcm
            block = b
            blockAt = 0
        }
        val n = min(CHUNK, b.size / 2 - blockAt)
        pcm.clear()
        for (i in 0 until n * 2) pcm.putShort(b[blockAt * 2 + i])
        pcm.flip()
        blockAt += n
        if (blockAt * 2 >= b.size) block = null
        fx.queueInput(pcm)
        val done = fx.output
        if (chunk.size < n * 2) chunk = ShortArray(CHUNK * 2)
        done.asShortBuffer().get(chunk, 0, n * 2)
        sonic.writeShortToStream(chunk, n)
        fed += n / Mixer.RATE.toDouble()
        return true
    }

    private var chunk = ShortArray(CHUNK * 2)

    private companion object {
        const val CHUNK = 512
        /** Decoded blocks kept ahead: about 3 s of an MP3's 1,152-sample ones. */
        const val QUEUE = 120
        const val READY = 12
        const val KEEP = 64
    }
}
