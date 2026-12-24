@file:Suppress("unused", "UNUSED_PARAMETER", "PackageDirectoryMismatch")

package android.os

object SystemClock {
    fun uptimeMillis() = System.nanoTime() / 1_000_000
    fun elapsedRealtime() = System.nanoTime() / 1_000_000
}

/** Stands in for a recent Android, so shared code takes its newest path (shaders, streaming). */
object Build {
    val SUPPORTED_64_BIT_ABIS = arrayOf("x86_64")
    object VERSION { val SDK_INT = 35 }
    object VERSION_CODES { const val TIRAMISU = 33 }
}

object Process {
    const val THREAD_PRIORITY_BACKGROUND = 10
    fun setThreadPriority(p: Int) { Thread.currentThread().priority = Thread.MIN_PRIORITY }
}
