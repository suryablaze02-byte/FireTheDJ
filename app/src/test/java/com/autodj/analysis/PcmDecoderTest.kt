package com.autodj.analysis

import android.media.AudioFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PcmDecoderTest {
    private fun buf(size: Int, fill: ByteBuffer.() -> Unit) =
        ByteBuffer.allocate(size).order(ByteOrder.nativeOrder()).apply(fill).also { it.flip() }

    private fun read(b: ByteBuffer, encoding: Int): FloatArray {
        val (n, out) = PcmDecoder.readSamples(b, encoding, FloatArray(0))
        return out.copyOf(n)
    }

    @Test
    fun sixteenBit() {
        val b = buf(6) { putShort(16384); putShort(-32768); putShort(0) }
        assertArrayEquals(floatArrayOf(0.5f, -1f, 0f), read(b, AudioFormat.ENCODING_PCM_16BIT), 1e-6f)
    }

    @Test
    fun hiResFlacAs24BitPacked() {
        // 0x400000 = half scale; 0xC00000 = minus half (sign from the top byte).
        val b = buf(6) { put(0); put(0); put(0x40); put(0); put(0); put(0xC0.toByte()) }
        assertArrayEquals(floatArrayOf(0.5f, -0.5f), read(b, AudioFormat.ENCODING_PCM_24BIT_PACKED), 1e-6f)
    }

    @Test
    fun hiResFlacAs32BitAndFloat() {
        val i = buf(8) { putInt(Int.MIN_VALUE / 2); putInt(Int.MAX_VALUE / 4) }
        assertArrayEquals(floatArrayOf(-0.5f, 0.25f), read(i, AudioFormat.ENCODING_PCM_32BIT), 1e-6f)
        val f = buf(8) { putFloat(0.75f); putFloat(-0.125f) }
        assertArrayEquals(floatArrayOf(0.75f, -0.125f), read(f, AudioFormat.ENCODING_PCM_FLOAT), 0f)
    }

    @Test
    fun theScratchArrayIsReusedWhenBigEnough() {
        val scratch = FloatArray(16)
        val (n, out) = PcmDecoder.readSamples(buf(4) { putShort(1); putShort(2) }, AudioFormat.ENCODING_PCM_16BIT, scratch)
        assertEquals(2, n)
        assertEquals(scratch, out)
    }

    @Test
    fun aDecodeThatStopsWellBeforeTheEndIsShort() {
        assertTrue(PcmDecoder.stoppedShort(100.0, 240.0))
        assertTrue(PcmDecoder.stoppedShort(0.0, 240.0))
        assertTrue(PcmDecoder.stoppedShort(220.0, 240.0))
    }

    @Test
    fun aSlightlyWrongLengthIsFine() {
        assertFalse(PcmDecoder.stoppedShort(240.0, 240.0))
        assertFalse(PcmDecoder.stoppedShort(232.0, 240.0))
        assertFalse(PcmDecoder.stoppedShort(250.0, 240.0))
        assertFalse(PcmDecoder.stoppedShort(6.0, 10.0))
    }

    @Test
    fun anUnknownLengthIsOnlyShortWhenAReadFailed() {
        assertFalse(PcmDecoder.stoppedShort(100.0, 0.0))
        assertTrue(PcmDecoder.stoppedShort(100.0, 0.0, readFailed = true))
    }

    @Test
    fun aFailedReadLeavesNoSlack() {
        assertTrue(PcmDecoder.stoppedShort(232.0, 240.0, readFailed = true))
        assertFalse(PcmDecoder.stoppedShort(239.9, 240.0, readFailed = true))
    }

    @Test
    fun aWindowOnlyHasToReachItsOwnEnd() {
        assertFalse(PcmDecoder.stoppedShort(89.9, 240.0, neededSec = 90.0))
        assertFalse(PcmDecoder.stoppedShort(89.9, 240.0, neededSec = 90.0, readFailed = true))
        assertTrue(PcmDecoder.stoppedShort(75.0, 240.0, neededSec = 90.0))
        // Past the end of the song, or near it with the length a little out.
        assertFalse(PcmDecoder.stoppedShort(236.0, 240.0, neededSec = 260.0))
    }
}
