package com.autodj.desktop

import android.content.res.Configuration
import androidx.activity.compose.BackStack
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.window.Tray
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
import kotlinx.coroutines.delay
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.SystemTray
import java.io.File
import java.io.RandomAccessFile

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--stems") stemHelper(args)
    if (alreadyOpen()) return
    App.prepare()
    Thread.setDefaultUncaughtExceptionHandler { t, e -> android.util.Log.e("AutoDJ", "crash on ${t.name}", e) }
    Appearance.load(App)
    application {
        val vm = remember { DjViewModel(App) }
        val room = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
        val window = rememberWindowState(size = DpSize(minOf(1280, room.width - 24).dp, minOf(800, room.height - 24).dp), position = WindowPosition(Alignment.Center))
        val icon = rememberVectorPainter(AppMark.icon)
        /** Closed with a set playing: the music goes on, with an icon by the clock to come back to. */
        var closed by remember { mutableStateOf(false) }
        val handle = remember { mutableStateOf(0L) }
        val shell = remember { Shell { handle.value } }
        val toggleFull = {
            window.placement = if (window.placement == WindowPlacement.Fullscreen) WindowPlacement.Floating else WindowPlacement.Fullscreen
        }
        val show = { closed = false; window.isMinimized = false }
        // Opening the app again brings this window back.
        LaunchedEffect(Unit) { while (true) { delay(400); if (OPEN.exists() && OPEN.delete()) show() } }
        SideEffect { shell.resting = Prefs.restWhenMinimised && (closed || window.isMinimized) }
        if (closed) Tray(icon, tooltip = "FireTheDJ is playing", onAction = show) {
            Item("Open FireTheDJ", onClick = show)
            Item("Pause or play", onClick = vm::togglePause)
            Item("Skip song", onClick = vm::skip)
            Item("Quit", onClick = ::exitApplication)
        }
        Window(
            onCloseRequest = { if (Prefs.keepPlaying && vm.engine.state.value.running && SystemTray.isSupported()) closed = true else exitApplication() },
            visible = !closed,
            state = window,
            title = "FireTheDJ",
            icon = icon,
            onKeyEvent = {
                // Letters count only as typed text nobody took, so writing in a search box never skips a song.
                if (it.type == KeyEventType.Unknown && vm.engine.state.value.running) when (it.utf16CodePoint.toChar()) {
                    ' ' -> { vm.togglePause(); true }
                    'n', 'N' -> { vm.skip(); true }
                    'e', 'E' -> { shell.effects = !shell.effects; true }
                    else -> false
                } else if (it.type != KeyEventType.KeyDown) false
                else when (it.key) {
                    Key.Escape -> BackStack.back() || window.placement == WindowPlacement.Fullscreen && run { toggleFull(); true }
                    Key.F11 -> { toggleFull(); true }
                    else -> false
                }
            },
        ) {
            LaunchedEffect(closed) {
                this@Window.window.minimumSize = Dimension(980, 600)
                handle.value = this@Window.window.windowHandle
                if (!closed) this@Window.window.toFront()
            }
            AppContent(vm, shell)
        }
    }
}

private val OPEN get() = File(App.filesDir, "open")

/** Kept for as long as the app runs: letting go of it would unlock it. */
private var held: java.nio.channels.FileLock? = null

/** One FireTheDJ at a time: a second start asks the first to show itself. */
private fun alreadyOpen(): Boolean {
    App.filesDir.mkdirs()
    val mine = runCatching { held = RandomAccessFile(File(App.filesDir, "running"), "rw").channel.tryLock(); held != null }.getOrDefault(true)
    if (mine) OPEN.delete() else OPEN.createNewFile()
    return !mine
}

/** Keeps what a page has loaded (searches, playlists) for as long as the app runs. */
private object Models : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
}

/** Everything inside the window's frame. */
@Composable
internal fun AppContent(vm: DjViewModel, shell: Shell) {
    Look(dark = !Appearance.isLight()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalConfiguration provides Configuration(maxWidth.value.toInt(), maxHeight.value.toInt()), LocalViewModelStoreOwner provides Models) {
                DesktopScreen(vm, shell)
            }
        }
    }
}
