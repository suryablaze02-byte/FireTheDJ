@file:Suppress("unused", "PackageDirectoryMismatch")

package android.app

import android.content.Context

open class Application : Context()

/** Never what the desktop's LocalContext is: phone-only window handling asks for one and stands down. */
abstract class Activity : Context() {
    abstract val window: android.view.Window?
    var requestedOrientation = -1
}

class ActivityManager {
    val isLowRamDevice = false
    class MemoryInfo { var totalMem = 0L }
    fun getMemoryInfo(m: MemoryInfo) {
        m.totalMem = (java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).totalMemorySize
    }
}
