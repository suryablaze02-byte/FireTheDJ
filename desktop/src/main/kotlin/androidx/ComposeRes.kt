@file:Suppress("PackageDirectoryMismatch")

package androidx.compose.ui.res

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.autodj.desktop.AppMark

/** The two layers of the app icon are the only pictures shared code asks for by number. */
@Composable
fun painterResource(id: Int): Painter = rememberVectorPainter(if (id == com.autodj.R.drawable.ic_launcher_background) AppMark.ground else AppMark.flame)
