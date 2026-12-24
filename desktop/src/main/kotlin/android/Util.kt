@file:Suppress("unused", "PackageDirectoryMismatch")

package android.util

import android.content.Context
import java.io.File
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** Log lines go to %APPDATA%\FireTheDJ\log.txt (started afresh past 2 MB, the last one kept) and the console. */
object Log {
    private val out by lazy {
        val f = File(Context.home, "log.txt")
        if (f.length() > 2_000_000) { File(Context.home, "log.old.txt").delete(); f.renameTo(File(Context.home, "log.old.txt")) }
        java.io.PrintWriter(java.io.FileWriter(f, Charsets.UTF_8, true), true)
    }

    @Synchronized
    private fun line(level: Char, tag: String, msg: String, e: Throwable?): Int {
        val s = "${LocalTime.now().truncatedTo(ChronoUnit.MILLIS)} $level/$tag: $msg"
        runCatching { out.println(s); e?.printStackTrace(out) }
        println(s)
        e?.printStackTrace()
        return 0
    }

    fun i(tag: String, msg: String) = line('I', tag, msg, null)
    fun d(tag: String, msg: String) = line('D', tag, msg, null)
    fun w(tag: String, msg: String, e: Throwable? = null) = line('W', tag, msg, e)
    fun e(tag: String, msg: String, e: Throwable? = null) = line('E', tag, msg, e)
}

class LruCache<K : Any, V : Any>(private val max: Int) {
    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<K, V>) = size > max
    }
    @Synchronized operator fun get(k: K): V? = map[k]
    @Synchronized fun put(k: K, v: V): V? = map.put(k, v)
}
