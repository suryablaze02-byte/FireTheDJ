@file:Suppress("PackageDirectoryMismatch")

package androidx.compose.ui.platform

import android.content.Context
import android.content.res.Configuration
import android.view.View
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf

val LocalContext = staticCompositionLocalOf<Context> { com.autodj.desktop.App }
val LocalView = staticCompositionLocalOf { View(com.autodj.desktop.App) }

/** The window's size, as shared layouts ask for it. */
val LocalConfiguration = compositionLocalOf { Configuration(1280, 800) }
