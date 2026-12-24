package com.autodj.desktop

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autodj.ui.ALL_SOURCES
import com.autodj.ui.AmbientLight
import com.autodj.ui.DjViewModel
import com.autodj.ui.GlassTab
import com.autodj.ui.GlassTabRail
import com.autodj.ui.MixScreen
import com.autodj.ui.MusicScreen
import com.autodj.ui.TwoDeckScreen
import com.autodj.ui.FlameGlyph
import com.autodj.ui.NoteGlyph
import com.autodj.ui.BarsGlyph

@Composable
fun DesktopScreen(vm: DjViewModel, windowHandle: () -> Long) {
    val library by vm.library.collectAsStateWithLifecycle()
    val artwork by vm.artwork.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val state by vm.engine.state.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val importState by vm.importState.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(0) }
    var source by remember { mutableStateOf(ALL_SOURCES) }
    var crate by remember { mutableStateOf<String?>(null) }
    var several by remember { mutableStateOf(false) }
    LaunchedEffect(state.running) { if (state.running) tab = 2 }
    val addFolder = { Windows.pickFolder(windowHandle(), "Choose a music folder")?.let { vm.addFolder(Uri.fromFile(it)) }; Unit }
    AmbientLight(Modifier.fillMaxSize())
    Row(Modifier.fillMaxSize()) {
        GlassTabRail(
            listOf(GlassTab("Mix") { FlameGlyph(it) }, GlassTab("Music") { NoteGlyph(it) }, GlassTab("Now Playing") { BarsGlyph(it) }),
            tab, { tab = it }, Modifier.padding(8.dp), roomy = true,
        )
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when (tab) {
                0 -> MixScreen(
                    library, artwork, folders, mode, vm::setMode, pickedSource = source, onPickSource = { source = it }, pickedCrate = crate,
                    onPickCrate = { crate = it }, pickSeveral = several, onPickSeveral = { several = it }, onCast = {}, onAddMusic = { tab = 1 },
                    onStart = vm::startSet, onSettings = {},
                )
                1 -> MusicScreen(
                    library, artwork, folders, onAddFolder = { addFolder() }, onOpenYtMusic = {}, onStats = {}, importState = importState,
                    onImport = { vm.importPlaylist(it) }, onImportClosed = vm::resetImport, onRemoveFolder = vm::removeFolder, onClear = vm::clearLibrary, onRemove = vm::remove,
                )
                else -> TwoDeckScreen(
                    state, artwork, vm.engine::visual, vm::togglePause, vm::stop, vm::skip, vm::toggleFullSong, null,
                    languageOf = { uri -> library.firstOrNull { it.uri == uri }?.language },
                )
            }
        }
    }
}
