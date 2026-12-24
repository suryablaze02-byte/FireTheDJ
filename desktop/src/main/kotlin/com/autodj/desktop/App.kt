package com.autodj.desktop

import android.app.Application
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avformat
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.ffmpeg.global.swresample
import org.bytedeco.javacpp.Loader
import java.io.File

/** The one "app context": where files and settings live. */
object App : Application() {
    /** Where the stem helper's DLLs are. */
    val stemFiles get() = File(System.getProperty("compose.application.resources.dir") ?: ".", "stems")

    /** First thing in any program using the shared code. */
    fun prepare() {
        // Coroutines take our android.os.Build for a phone and would look for its main thread, not ours.
        System.setProperty("kotlinx.coroutines.fast.service.loader", "false")
        // FFmpeg takes seconds to load the first time: done now, so the first song starts at once.
        Thread({
            listOf(avutil::class, swresample::class, avcodec::class, avformat::class).forEach { runCatching { Loader.load(it.java) } }
        }, "ffmpeg").apply { isDaemon = true; start() }
    }
}
