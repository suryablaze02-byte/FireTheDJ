package com.autodj.desktop

import android.media.MediaDataSource
import android.net.Uri
import com.autodj.remote.YouTubeAudioSource
import com.autodj.remote.YouTubeLinks
import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avformat.AVIOContext
import org.bytedeco.ffmpeg.avformat.AVStream
import org.bytedeco.ffmpeg.avformat.Read_packet_Pointer_BytePointer_int
import org.bytedeco.ffmpeg.avformat.Seek_Pointer_long_int
import org.bytedeco.ffmpeg.avutil.AVChannelLayout
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avformat
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.ffmpeg.global.swresample
import org.bytedeco.ffmpeg.swresample.SwrContext
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.Pointer
import org.bytedeco.javacpp.PointerPointer
import java.io.Closeable
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A song being decoded: 16-bit stereo from any file FFmpeg reads, a web address, or a YouTube track
 * (read in ranges, never stored). One thread at a time.
 */
class AudioFile(
    uri: Uri, outRate: Int = 0,
    private val source: MediaDataSource? = YouTubeLinks.videoId(uri.toString())?.let { YouTubeAudioSource(it) },
) : Closeable {
    private val format: AVFormatContext = avformat.avformat_alloc_context()
    private var io: AVIOContext? = null
    // Kept while the file is open: FFmpeg calls back into them.
    private val callbacks = mutableListOf<Pointer>()
    private lateinit var stream: AVStream
    private var codec: AVCodecContext? = null
    private var swr: SwrContext? = null
    private val packet = avcodec.av_packet_alloc()
    private val frame = avutil.av_frame_alloc()
    private var out = BytePointer()
    private val outPlanes = PointerPointer<BytePointer>(1)

    /** Samples a second of what [read] returns. */
    var rate = outRate
        private set
    var channels = 2
        private set
    val durationSec: Double get() = if (format.duration() > 0) format.duration() / 1e6 else 0.0

    /** Song time just past the last block [read] returned. */
    var timeSec = 0.0
        private set
    /** Why the sound stopped early, if a read failed. */
    var failure: String? = null
        private set
    private var dropUntil = 0.0
    private var draining = false
    private var fresh = true

    init {
        try {
            open(uri)
            rate = if (outRate > 0) outRate else codec!!.sample_rate()
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    private fun open(uri: Uri) {
        val where = uri.file?.path ?: uri.toString()
        if (source != null) {
            val position = longArrayOf(0)
            class Read : Read_packet_Pointer_BytePointer_int() {
                private var copy = ByteArray(0)
                override fun call(opaque: Pointer?, buf: BytePointer, size: Int): Int = guarded {
                    if (copy.size < size) copy = ByteArray(size)
                    val n = source.readAt(position[0], copy, 0, size)
                    if (n <= 0) return avutil.AVERROR_EOF
                    buf.put(copy, 0, n)
                    position[0] += n
                    n
                } ?: avutil.AVERROR_EXTERNAL()
            }
            class Seek : Seek_Pointer_long_int() {
                override fun call(opaque: Pointer?, offset: Long, whence: Int): Long = guarded {
                    if (whence and avformat.AVSEEK_SIZE != 0) return source.getSize()
                    position[0] = when (whence and 3) { 1 -> position[0] + offset; 2 -> source.getSize() + offset; else -> offset }
                    position[0]
                } ?: avutil.AVERROR_EXTERNAL().toLong()
            }
            val (read, seek) = synchronized(SLOTS) { Read().also { callbacks += it } to Seek().also { callbacks += it } }
            val size = 64 * 1024
            io = avformat.avio_alloc_context(BytePointer(avutil.av_malloc(size.toLong())), size, 0, null, read, null, seek)
            format.pb(io)
        }
        val opened = avformat.avformat_open_input(format, if (source != null) null as String? else where, null, null)
        if (opened < 0) throw IOException(failure ?: "Can't read this file (${text(opened)})")
        check(avformat.avformat_find_stream_info(format, null as PointerPointer<*>?))
        val i = avformat.av_find_best_stream(format, avutil.AVMEDIA_TYPE_AUDIO, -1, -1, null as PointerPointer<*>?, 0)
        if (i < 0) error("No audio track found")
        for (k in 0 until format.nb_streams()) if (k != i) format.streams(k).discard(avcodec.AVDISCARD_ALL)
        stream = format.streams(i)
        val decoder = avcodec.avcodec_find_decoder(stream.codecpar().codec_id()) ?: error("No decoder for this kind of file")
        codec = avcodec.avcodec_alloc_context3(decoder).also {
            check(avcodec.avcodec_parameters_to_context(it, stream.codecpar()))
            it.pkt_timebase(stream.time_base())
            check(avcodec.avcodec_open2(it, decoder, null as AVDictionary?))
        }
        channels = codec!!.ch_layout().nb_channels()
    }

    /** Nothing may be thrown into FFmpeg, which would take the whole app down: it's told the read failed instead. */
    private inline fun <T> guarded(work: () -> T): T? = try { work() } catch (e: Throwable) {
        failure = e.message ?: e.javaClass.simpleName
        null
    }

    private val startSec: Double
        get() = stream.start_time().let { if (it == avutil.AV_NOPTS_VALUE) 0.0 else it * avutil.av_q2d(stream.time_base()) }

    /** The next [read] starts exactly at [sec]. */
    fun seek(sec: Double) {
        // From a little before: an MP3's first frames after a jump lean on ones that weren't read.
        val at = ((max(0.0, sec - 0.3) + startSec) / avutil.av_q2d(stream.time_base())).toLong()
        check(avformat.av_seek_frame(format, stream.index(), at, avformat.AVSEEK_FLAG_BACKWARD))
        avcodec.avcodec_flush_buffers(codec)
        swr?.let { swresample.swr_free(it) }
        swr = null
        dropUntil = sec
        timeSec = sec
        draining = false
        fresh = true
    }

    /** The next block, left and right by turns, or null at the end. */
    fun read(): ShortArray? {
        val c = codec!!
        while (true) {
            val got = avcodec.avcodec_receive_frame(c, frame)
            if (got == avutil.AVERROR_EOF()) return null
            if (got >= 0) {
                val block = convert()
                avutil.av_frame_unref(frame)
                if (block != null) return block
                continue
            }
            if (draining) return null
            val n = avformat.av_read_frame(format, packet)
            if (n < 0) {
                if (n != avutil.AVERROR_EOF() && failure == null) failure = text(n)
                draining = true
                avcodec.avcodec_send_packet(c, null)
            } else {
                // A damaged packet is skipped, as players do.
                if (packet.stream_index() == stream.index()) avcodec.avcodec_send_packet(c, packet)
                avcodec.av_packet_unref(packet)
            }
        }
    }

    private fun convert(): ShortArray? {
        val inRate = frame.sample_rate()
        val n = frame.nb_samples()
        var skip = 0
        if (fresh) {
            val pts = frame.best_effort_timestamp()
            val at = if (pts == avutil.AV_NOPTS_VALUE) timeSec else pts * avutil.av_q2d(stream.time_base()) - startSec
            skip = max(0, ((dropUntil - at) * inRate).roundToInt())
            if (skip >= n) return null
            fresh = false
            timeSec = at + skip / inRate.toDouble()
        }
        val s = swr ?: SwrContext().also {
            val stereo = AVChannelLayout()
            avutil.av_channel_layout_default(stereo, 2)
            val layout = if (frame.ch_layout().nb_channels() > 0) frame.ch_layout() else codec!!.ch_layout()
            check(swresample.swr_alloc_set_opts2(it, stereo, avutil.AV_SAMPLE_FMT_S16, rate, layout, frame.format(), inRate, 0, null))
            check(swresample.swr_init(it))
            swr = it
        }
        val room = avutil.av_rescale_rnd(swresample.swr_get_delay(s, inRate.toLong()) + n, rate.toLong(), inRate.toLong(), avutil.AV_ROUND_UP).toInt() + 32
        if (out.capacity() < room * 4L) { out.deallocate(); out = BytePointer(room * 4L); outPlanes.put(0L, out) }
        val made = check(swresample.swr_convert(s, outPlanes, room, frame.extended_data(), n))
        val drop = min(made, (skip.toLong() * rate / inRate).toInt())
        if (made - drop <= 0) return null
        val block = ShortArray((made - drop) * 2)
        out.position(drop * 4L).asByteBuffer().order(java.nio.ByteOrder.nativeOrder()).asShortBuffer().get(block)
        out.position(0)
        timeSec += (made - drop) / rate.toDouble()
        return block
    }

    override fun close() {
        swr?.let { swresample.swr_free(it) }
        codec?.let { avcodec.avcodec_free_context(it) }
        avformat.avformat_close_input(format)
        io?.let { avutil.av_freep(it.buffer().let { b -> PointerPointer<Pointer>(1).put(0L, b) }); avformat.avio_context_free(it) }
        avcodec.av_packet_free(packet)
        avutil.av_frame_free(frame)
        out.deallocate()
        outPlanes.deallocate()
        synchronized(SLOTS) { callbacks.forEach { it.deallocate() } }
        source?.close()
        swr = null; codec = null; io = null
    }

    class Tags(val title: String?, val artist: String?, val genre: String?, val cover: ByteArray?)

    companion object {
        /**
         * JavaCPP hands out its few callback slots without a lock: two songs opened at the same instant could get
         * the same one, and closing either crashed the app through the other.
         */
        private val SLOTS = Any()

        init { avutil.av_log_set_level(avutil.AV_LOG_FATAL) }

        private fun check(code: Int): Int = if (code >= 0) code else throw IOException(text(code))

        private fun text(code: Int): String {
            val b = BytePointer(256L)
            avutil.av_strerror(code, b, 256)
            return b.string.also { b.deallocate() }
        }

        /** A file's title, artist, genre and embedded cover. Throws when it can't be read. */
        fun tags(uri: Uri): Tags {
            val file = uri.file ?: throw IllegalArgumentException("not a file")
            val f = avformat.avformat_alloc_context()
            check(avformat.avformat_open_input(f, file.path, null, null))
            try {
                check(avformat.avformat_find_stream_info(f, null as PointerPointer<*>?))
                fun tag(k: String): String? {
                    val dicts = listOf(f.metadata()) + (0 until f.nb_streams()).map { f.streams(it).metadata() }
                    return dicts.firstNotNullOfOrNull { d -> d?.let { avutil.av_dict_get(it, k, null, 0) }?.value()?.getString(Charsets.UTF_8)?.ifBlank { null } }
                }
                val art = (0 until f.nb_streams()).map { f.streams(it) }.firstOrNull { it.disposition() and avformat.AV_DISPOSITION_ATTACHED_PIC != 0 }
                    ?.attached_pic()?.takeIf { it.size() > 0 }?.let { p -> ByteArray(p.size()).also { p.data().get(it) } }
                return Tags(tag("title"), tag("artist") ?: tag("album_artist"), tag("genre"), art)
            } finally {
                avformat.avformat_close_input(f)
            }
        }
    }
}
