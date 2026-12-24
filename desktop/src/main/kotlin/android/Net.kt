@file:Suppress("unused", "PackageDirectoryMismatch")

package android.net

import java.io.File
import java.net.URI
import java.net.URLDecoder

/** An address as text: `file:///C:/Music/a%20b.mp3`, or a web link. */
class Uri private constructor(private val text: String) {
    private val uri by lazy { runCatching { URI(text) }.getOrNull() }
    val scheme: String? get() = uri?.scheme
    val host: String? get() = uri?.host
    val path: String? get() = uri?.path
    val lastPathSegment: String? get() = path?.trimEnd('/')?.substringAfterLast('/')?.ifEmpty { null }
    /** The file this names, if it is one. */
    val file: File? get() = if (scheme == "file") runCatching { File(uri!!) }.getOrNull() else null

    fun getQueryParameter(k: String): String? =
        uri?.rawQuery?.split('&')?.firstOrNull { it.substringBefore('=') == k }?.let { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }

    override fun toString() = text
    override fun equals(other: Any?) = other is Uri && other.text == text
    override fun hashCode() = text.hashCode()

    class Builder {
        private var scheme = ""
        private var authority = ""
        private val query = mutableListOf<String>()
        fun scheme(s: String) = apply { scheme = s }
        fun authority(s: String) = apply { authority = s }
        fun appendQueryParameter(k: String, v: String) = apply { query += "$k=" + java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20") }
        fun build() = Uri("$scheme://$authority?" + query.joinToString("&"))
    }

    companion object {
        fun parse(s: String) = Uri(s)
        // toURI gives file:/C:/…; three slashes is the usual form, and what other programs hand over.
        fun fromFile(f: File) = Uri(f.absoluteFile.toURI().toString().replaceFirst("file:/", "file:///").replace("file://///", "file:////").trimEnd('/'))
    }
}

class ConnectivityManager { val isActiveNetworkMetered = false }
