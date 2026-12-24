package com.autodj.desktop

import android.content.res.Configuration
import androidx.activity.compose.BackStack
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.autodj.stems.stemHelper
import com.autodj.ui.Appearance
import com.autodj.ui.DjViewModel
import com.autodj.ui.GlassTheme

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--stems") stemHelper(args)
    App.prepare()
    Thread.setDefaultUncaughtExceptionHandler { t, e -> android.util.Log.e("AutoDJ", "crash on ${t.name}", e) }
    Appearance.load(App)
    application {
        val vm = remember { DjViewModel(App) }
        val window = rememberWindowState(size = DpSize(1280.dp, 800.dp), position = WindowPosition(Alignment.Center))
        val toggleFull = {
            window.placement = if (window.placement == WindowPlacement.Fullscreen) WindowPlacement.Floating else WindowPlacement.Fullscreen
        }
        Window(
            onCloseRequest = ::exitApplication,
            state = window,
            title = "FireTheDJ",
            icon = rememberVectorPainter(AppMark.icon),
            onKeyEvent = {
                // Letters count only as typed text nobody took, so writing in a search box never skips a song.
                if (it.type == KeyEventType.Unknown && vm.engine.state.value.running) when (it.utf16CodePoint.toChar()) {
                    ' ' -> { vm.togglePause(); true }
                    'n', 'N' -> { vm.skip(); true }
                    else -> false
                } else if (it.type != KeyEventType.KeyDown) false
                else when (it.key) {
                    Key.Escape -> BackStack.back() || window.placement == WindowPlacement.Fullscreen && run { toggleFull(); true }
                    Key.F11 -> { toggleFull(); true }
                    else -> false
                }
            },
        ) {
            AppContent(vm) { this@Window.window.windowHandle }
        }
    }
}

/** Keeps what a page has loaded (searches, playlists) for as long as the app runs. */
private object Models : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
}

/** Everything inside the window's frame. */
@Composable
internal fun AppContent(vm: DjViewModel, windowHandle: () -> Long) {
    val light = Appearance.isLight()
    MaterialTheme(if (light) lightColorScheme() else darkColorScheme()) {
        GlassTheme(dark = !light) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalConfiguration provides Configuration(maxWidth.value.toInt(), maxHeight.value.toInt()), LocalViewModelStoreOwner provides Models) {
                    DesktopScreen(vm, windowHandle)
                }
            }
        }
    }
}
