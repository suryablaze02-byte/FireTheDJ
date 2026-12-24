@file:Suppress("unused", "PackageDirectoryMismatch")

package android.view

class Window {
    var statusBarColor = 0
    var navigationBarColor = 0
    var isNavigationBarContrastEnforced = false
}

class View(val context: android.content.Context) {
    val isInEditMode = true
    var keepScreenOn = false
}
