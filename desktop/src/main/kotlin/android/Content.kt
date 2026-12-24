@file:Suppress("unused", "UNUSED_PARAMETER", "PackageDirectoryMismatch")

package android.content

import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// Windows stand-ins for the parts of android.content the shared code uses. Files live in %APPDATA%\FireTheDJ.

open class Context {
    val filesDir: File get() = home
    val cacheDir: File get() = File(home, "cache").apply { mkdirs() }
    val applicationContext: Context get() = this
    val packageName = "com.autodj"
    val packageManager = android.content.pm.PackageManager()
    val contentResolver = ContentResolver()
    val resources = Resources()

    fun getExternalFilesDir(type: String?): File? = File(home, type ?: "").apply { mkdirs() }
    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = SharedPreferences.named(name)
    fun startService(i: Intent) = Unit

    fun getSystemService(name: String): Any = when (name) {
        CLIPBOARD_SERVICE -> ClipboardManager()
        ACTIVITY_SERVICE -> android.app.ActivityManager()
        CONNECTIVITY_SERVICE -> android.net.ConnectivityManager()
        else -> error("no $name on Windows")
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> getSystemService(type: Class<T>): T = when (type) {
        ClipboardManager::class.java -> ClipboardManager() as T
        android.app.ActivityManager::class.java -> android.app.ActivityManager() as T
        else -> error("no ${type.simpleName} on Windows")
    }

    /** Opens a web page in the browser, or shows shared files in their folder. */
    fun startActivity(i: Intent) {
        val what = i.wrapped ?: i
        val files = what.streams.mapNotNull { it.file }
        if (files.isNotEmpty()) {
            ProcessBuilder("explorer.exe", "/select,${files.first().absolutePath}").start()
        } else {
            val link = what.data?.toString() ?: throw ActivityNotFoundException()
            // Only the web: nothing else in the app opens things by address.
            if (!link.startsWith("https://")) throw ActivityNotFoundException()
            java.awt.Desktop.getDesktop().browse(java.net.URI(link))
        }
    }

    companion object {
        const val MODE_PRIVATE = 0
        const val CLIPBOARD_SERVICE = "clipboard"
        const val ACTIVITY_SERVICE = "activity"
        const val CONNECTIVITY_SERVICE = "connectivity"

        /** Where the app keeps everything. `-Dfirethedj.home=…` moves it, for tests. */
        val home: File by lazy {
            File(System.getProperty("firethedj.home") ?: File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "FireTheDJ").path)
                .apply { mkdirs() }
        }
    }
}

class Resources {
    fun getIdentifier(name: String, type: String, pkg: String): Int = names.indexOf(name).takeIf { it >= 0 } ?: names.let { it += name; it.size - 1 }
    fun openRawResource(id: Int): InputStream = Resources::class.java.getResourceAsStream("/raw/${names[id]}.wav") ?: error("no clip ${names[id]}")
    private companion object { val names = java.util.concurrent.CopyOnWriteArrayList<String>() }
}

/** Settings kept as one small JSON file per name, written a moment after they change. */
class SharedPreferences private constructor(private val file: File) {
    private var values = runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject() }
    private var savePending = false

    @Synchronized fun getString(k: String, d: String?): String? = if (values.has(k)) values.optString(k) else d
    @Synchronized fun getBoolean(k: String, d: Boolean) = values.optBoolean(k, d)
    @Synchronized fun getInt(k: String, d: Int) = values.optInt(k, d)
    @Synchronized fun getLong(k: String, d: Long) = values.optLong(k, d)
    @Synchronized fun getFloat(k: String, d: Float) = values.optFloat(k, d)
    @Synchronized fun contains(k: String) = values.has(k)
    val all: Map<String, Any?> @Synchronized get() = values.toMap()
    fun edit() = Editor()

    inner class Editor {
        private val changes = mutableListOf<(JSONObject) -> Unit>()
        private fun put(k: String, v: Any?) = apply { changes += { if (v == null) it.remove(k) else it.put(k, v) } }
        fun putString(k: String, v: String?) = put(k, v)
        fun putBoolean(k: String, v: Boolean) = put(k, v)
        fun putInt(k: String, v: Int) = put(k, v)
        fun putLong(k: String, v: Long) = put(k, v)
        fun putFloat(k: String, v: Float) = put(k, v)
        fun remove(k: String) = put(k, null)
        fun clear() = apply { changes += { it.clear() } }
        fun commit(): Boolean { apply(); return true }
        fun apply() {
            synchronized(this@SharedPreferences) {
                changes.forEach { it(values) }
                if (!savePending) { savePending = true; saver.schedule(::save, 150, TimeUnit.MILLISECONDS) }
            }
        }
    }

    private fun save() {
        val text = synchronized(this) { if (!savePending) return; savePending = false; values.toString() }
        // Written beside and moved into place, so a crash halfway never leaves a broken file.
        runCatching {
            val part = File(file.path + ".part")
            part.writeText(text)
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.onFailure { android.util.Log.w("AutoDJ", "couldn't save ${file.name}: ${it.message}") }
    }

    companion object {
        private val open = HashMap<String, SharedPreferences>()
        private val saver = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "settings").apply { isDaemon = true } }
        init { Runtime.getRuntime().addShutdownHook(Thread { synchronized(open) { open.values.toList() }.forEach { it.save() } }) }

        fun named(name: String) = synchronized(open) {
            open.getOrPut(name) { SharedPreferences(File(Context.home, "settings").apply { mkdirs() }.resolve("$name.json")) }
        }
    }
}

class ActivityNotFoundException : RuntimeException("nothing on this PC opens that")

class Intent(val action: String? = null, val data: Uri? = null) {
    constructor(c: Context, type: Class<*>) : this()

    var wrapped: Intent? = null
    val streams = mutableListOf<Uri>()
    fun addFlags(f: Int) = this
    fun setType(t: String) = this
    fun setPackage(p: String) = this
    fun putExtra(k: String, v: Uri) = apply { streams += v }
    fun putParcelableArrayListExtra(k: String, v: ArrayList<Uri>) = apply { streams += v }
    /** No payment apps to hand an address to. */
    fun resolveActivity(p: android.content.pm.PackageManager): Any? = null

    companion object {
        const val ACTION_VIEW = "view"
        const val ACTION_SEND = "send"
        const val ACTION_SEND_MULTIPLE = "send_multiple"
        const val EXTRA_STREAM = "stream"
        const val FLAG_ACTIVITY_NEW_TASK = 1
        const val FLAG_GRANT_READ_URI_PERMISSION = 1
        fun createChooser(i: Intent, title: String) = Intent().apply { wrapped = i }
    }
}

/** Files need no permission grants here; the only thing ever asked for is a file's name. */
class ContentResolver {
    fun takePersistableUriPermission(u: Uri, f: Int) = Unit
    fun releasePersistableUriPermission(u: Uri, f: Int) = Unit
    fun query(u: Uri, columns: Array<String>, a: String?, b: Array<String>?, c: String?): Cursor? = u.file?.let { Cursor(it.name) }
    class Cursor(private val name: String) : AutoCloseable {
        fun moveToFirst() = true
        fun getString(i: Int) = name
        override fun close() = Unit
    }
}

class ClipData private constructor(val text: String) {
    class Item(private val text: String) { fun coerceToText(c: Context): CharSequence = text }
    fun getItemAt(i: Int): Item? = Item(text)
    companion object { fun newPlainText(label: String, text: String) = ClipData(text) }
}

class ClipboardManager {
    private val board get() = java.awt.Toolkit.getDefaultToolkit().systemClipboard
    val primaryClip: ClipData?
        get() = runCatching { ClipData.newPlainText("", board.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as String) }.getOrNull()
    val primaryClipDescription: ClipDescription?
        get() = if (runCatching { board.isDataFlavorAvailable(java.awt.datatransfer.DataFlavor.stringFlavor) }.getOrDefault(false)) ClipDescription() else null
    fun setPrimaryClip(c: ClipData) = board.setContents(java.awt.datatransfer.StringSelection(c.text), null)
}

class ClipDescription { fun hasMimeType(t: String) = true }
