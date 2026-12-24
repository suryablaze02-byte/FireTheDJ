@file:Suppress("unused", "UNUSED_PARAMETER", "PackageDirectoryMismatch")

package androidx.core.view

import android.view.View
import android.view.Window

// Phone status and navigation bars: there are none, and none of this is reached.
object WindowCompat { fun getInsetsController(w: Window, v: View) = WindowInsetsControllerCompat() }

class WindowInsetsControllerCompat {
    var systemBarsBehavior = 0
    var isAppearanceLightStatusBars = false
    var isAppearanceLightNavigationBars = false
    fun hide(t: Int) = Unit
    fun show(t: Int) = Unit
    companion object { const val BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE = 2 }
}

object WindowInsetsCompat { object Type { fun systemBars() = 0 } }
