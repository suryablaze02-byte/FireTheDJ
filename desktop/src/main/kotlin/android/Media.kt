@file:Suppress("unused", "UNUSED_PARAMETER", "PackageDirectoryMismatch")

package android.media

import android.content.Context
import android.net.Uri
import com.autodj.desktop.AudioFile
import java.io.Closeable

abstract class MediaDataSource : Closeable {
    abstract fun getSize(): Long
    abstract fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int
}

/** A file's tags and embedded cover, read with FFmpeg. */
class MediaMetadataRetriever {
    private var tags: AudioFile.Tags? = null
    fun setDataSource(c: Context, u: Uri) { tags = AudioFile.tags(u) }
    fun extractMetadata(k: Int): String? = when (k) {
        METADATA_KEY_TITLE -> tags?.title
        METADATA_KEY_ARTIST -> tags?.artist
        else -> tags?.genre
    }
    val embeddedPicture: ByteArray? get() = tags?.cover
    fun release() = Unit

    companion object {
        const val METADATA_KEY_ARTIST = 2
        const val METADATA_KEY_GENRE = 6
        const val METADATA_KEY_TITLE = 7
    }
}
