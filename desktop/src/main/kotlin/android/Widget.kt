@file:Suppress("unused", "UNUSED_PARAMETER", "PackageDirectoryMismatch")

package android.widget

class Toast {
    fun show() = Unit
    companion object {
        const val LENGTH_SHORT = 0
        fun makeText(c: android.content.Context, text: String, length: Int) = Toast()
    }
}
