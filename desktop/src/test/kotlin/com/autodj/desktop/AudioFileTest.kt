package com.autodj.desktop

import android.media.MediaDataSource
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

class AudioFileTest {
    /** Ten seconds of a tone as a WAV; reading past [breaksAt] throws, as a bug or a full heap would. */
    private class Song(private val breaksAt: Long = Long.MAX_VALUE) : MediaDataSource() {
        private val bytes = ByteBuffer.allocate(44 + SAMPLES * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + SAMPLES * 4).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
            putInt(44100).putInt(44100 * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(SAMPLES * 4)
            repeat(SAMPLES) { val v = (it % 100 * 200).toShort(); putShort(v); putShort(v) }
        }.array()

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= breaksAt) throw OutOfMemoryError("broken on purpose")
            val n = minOf(size.toLong(), bytes.size - position).toInt()
            if (n <= 0) return -1
            bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + n)
            return n
        }

        override fun getSize() = bytes.size.toLong()
        override fun close() {}
    }

    private fun decode(song: Song): Pair<Int, String?> = AudioFile(Uri.parse("test"), 0, song).use { f ->
        var n = 0
        while (true) n += (f.read() ?: break).size / 2
        n to f.failure
    }

    @Test fun `an error while reading ends the song, not the app`() {
        assertEquals("broken on purpose", decode(Song(breaksAt = 700_000)).second)
    }

    @Test fun `songs opened and closed at the same instant don't break each other`() {
        val wrong = java.util.concurrent.ConcurrentLinkedQueue<String>()
        (1..4).map { thread { repeat(150) { val (n, why) = decode(Song()); if (n != SAMPLES || why != null) wrong += "$n $why" } } }.forEach { it.join() }
        assertEquals(emptyList<String>(), wrong.toList())
    }

    private companion object { const val SAMPLES = 441_000 }
}
