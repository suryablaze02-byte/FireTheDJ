package com.autodj.dj

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@UnstableApi
class FxProcessorTest {
    private val rate = 44100

    private fun feed(p: FxProcessor, frames: Int) {
        val buf = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        repeat(frames * 2) { buf.putShort(0) }
        buf.flip()
        p.queueInput(buf)
        p.getOutput()
    }

    /** The loudest sample out of a deck set to [trim], fed a steady [level]. */
    private fun out(trim: Float, level: Float): Float {
        val p = FxProcessor()
        p.trim = trim
        p.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        val buf = ByteBuffer.allocateDirect(4000).order(ByteOrder.nativeOrder())
        repeat(2000) { buf.putShort((level * 32767).toInt().toShort()) }
        buf.flip()
        p.queueInput(buf)
        val o = p.output
        var peak = 0f
        while (o.hasRemaining()) peak = maxOf(peak, o.getShort() / 32767f)
        return peak
    }

    @Test
    fun theSongsLevelIsAppliedToTheDecksOutput() {
        assertEquals(out(1f, 0.5f) / 2, out(0.5f, 0.5f), 1e-3f)
        assertEquals(out(1f, 0.4f) * 1.5f, out(1.5f, 0.4f), 1e-3f)
        // Turned up past full scale, peaks ease off instead of clipping flat.
        assertTrue(out(1.5f, 0.6f) < 1f)
    }

    @Test
    fun speedChangeFlushKeepsTheEffectsClockRunning() {
        val p = FxProcessor()
        p.seekTo(30.0)
        p.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        feed(p, rate) // one second
        assertEquals(31.0, p.timeSec, 1e-6)

        // What ExoPlayer does on setPlaybackParameters: drain, then flush.
        p.queueEndOfStream()
        p.flush()
        feed(p, rate / 2)
        assertEquals(31.5, p.timeSec, 1e-6)

        // A real seek still starts over at the new position.
        p.seekTo(10.0)
        p.flush()
        assertEquals(10.0, p.timeSec, 1e-6)
    }
}
