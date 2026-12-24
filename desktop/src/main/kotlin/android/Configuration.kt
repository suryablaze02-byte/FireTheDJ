@file:Suppress("unused", "PackageDirectoryMismatch")

package android.content.res

class Configuration(val screenWidthDp: Int, val screenHeightDp: Int) {
    val orientation get() = if (screenWidthDp > screenHeightDp) ORIENTATION_LANDSCAPE else ORIENTATION_PORTRAIT
    companion object {
        const val ORIENTATION_PORTRAIT = 1
        const val ORIENTATION_LANDSCAPE = 2
    }
}
