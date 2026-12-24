package com.autodj.analysis

import android.content.Context
import android.net.Uri

/** Lists the audio files in a folder and its subfolders. */
object FolderScanner {
    private val AUDIO = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "aiff", "aif", "alac", "webm", "mka")

    fun audioFiles(context: Context, tree: Uri): List<Uri> =
        tree.file?.walkTopDown()?.onFail { _, _ -> }?.filter { it.isFile && it.extension.lowercase() in AUDIO && !it.name.startsWith("._") }
            ?.map(Uri::fromFile)?.toList().orEmpty()

    fun name(context: Context, tree: Uri): String = tree.file?.let { it.name.ifEmpty { it.path } } ?: "Folder"
}

/** The phone analyses on in the background with this; here the program itself does. */
object AnalysisService {
    fun start(context: Context) = Unit
}
