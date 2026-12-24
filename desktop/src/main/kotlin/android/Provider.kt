@file:Suppress("unused", "UNUSED_PARAMETER", "PackageDirectoryMismatch")

package android.provider

object OpenableColumns { const val DISPLAY_NAME = "name" }

object DocumentsContract {
    fun buildDocumentUri(authority: String, id: String): android.net.Uri = android.net.Uri.parse(id)
}

object Settings {
    object Global {
        const val ANIMATOR_DURATION_SCALE = "animations"
        /** Windows' "Animation effects" switch (Settings › Accessibility › Visual effects): 0 when it's off. */
        fun getFloat(c: android.content.ContentResolver, k: String, d: Float): Float =
            if (java.awt.Toolkit.getDefaultToolkit().getDesktopProperty("win.menu.animation.on") == false) 0f else d
    }
}
