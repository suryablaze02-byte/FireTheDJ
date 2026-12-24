package com.autodj.desktop

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autodj.analysis.FolderScanner
import com.autodj.analysis.Genres
import com.autodj.dj.DeckState
import com.autodj.dj.Taste
import com.autodj.remote.YouTubeStreams
import com.autodj.ui.ALL
import com.autodj.ui.ALL_SOURCES
import com.autodj.ui.BuildSetScreen
import com.autodj.ui.BuildState
import com.autodj.ui.DarkGround
import com.autodj.ui.DjViewModel
import com.autodj.ui.FullscreenVisualizer
import com.autodj.ui.Glass
import com.autodj.ui.LightGround
import com.autodj.ui.LocalGlassDark
import com.autodj.ui.MADE_FOR_YOU
import com.autodj.ui.MixingScreenLandscape
import com.autodj.ui.StatsScreen
import com.autodj.ui.StreamScreen
import com.autodj.ui.TasteSurvey
import com.autodj.ui.UpdateBanner
import com.autodj.ui.VibeFullScreen
import com.autodj.ui.floatingGlass
import com.autodj.update.UpdateState
import com.autodj.update.Updates
import kotlinx.coroutines.delay
import java.io.File
import java.net.URI

private const val MIX = 0
private const val MUSIC = 1
private const val NOW_PLAYING = 2

/** A page over the tabs; the rail stays, and picking a tab leaves it. */
private enum class Page { STREAM, STATS, SETTINGS, TASTE, BUILD_SET }

/** What the window tells the screens, and hears from its keyboard. */
class Shell(val handle: () -> Long = { 0L }) {
    var effects by mutableStateOf(false)
    /** Minimised, or closed with the set playing on: nothing is drawn that nobody sees. */
    var resting by mutableStateOf(false)
}

/** The window: a rail that is always there, the page beside it, and what's playing along the bottom. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun DesktopScreen(vm: DjViewModel, shell: Shell) {
    val library by vm.library.collectAsStateWithLifecycle()
    val artwork by vm.artwork.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val state by vm.engine.state.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val onlyBangers by vm.onlyBangers.collectAsStateWithLifecycle()
    val importState by vm.importState.collectAsStateWithLifecycle()
    val building by vm.setMaker.state.collectAsStateWithLifecycle()
    val startedEarly by vm.startedEarly.collectAsStateWithLifecycle()
    val style by vm.visualizerStyle.collectAsStateWithLifecycle()
    // Likes and dislikes: read again whenever one changes.
    val tasteVersion by Taste.version.collectAsStateWithLifecycle()
    val updateState by Updates.state.collectAsStateWithLifecycle()
    val update = (updateState as? UpdateState.Available)?.release

    var firstRun by remember { mutableStateOf(!Prefs.firstRunDone && vm.library.value.isEmpty()) }
    var tab by remember { mutableStateOf(if (state.running) NOW_PLAYING else MIX) }
    var page by remember { mutableStateOf<Page?>(null) }
    var source by remember { mutableStateOf(ALL_SOURCES) }
    var crate by remember { mutableStateOf<String?>(null) }
    var several by remember { mutableStateOf(false) }
    /** The songs Music shows: one source's, the unsorted ones, or all. */
    var only by remember { mutableStateOf<String?>(null) }
    var vibe by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(Updates.dismissed(App)) }
    /** The song just disliked, while its note (with Undo) shows. */
    var hidden by remember { mutableStateOf<DeckState?>(null) }
    LaunchedEffect(hidden) { if (hidden != null) { delay(6000); hidden = null } }
    LaunchedEffect(Unit) { Updates.autoCheck(App) }
    LaunchedEffect(state.running) {
        if (state.running) { tab = NOW_PLAYING; page = null } else { fullscreen = false; vibe = false; shell.effects = false }
    }
    LaunchedEffect(shell.effects) { if (shell.effects) { tab = NOW_PLAYING; page = null } }
    fun go(to: Int) { tab = to; page = null; shell.effects = false }
    fun addFolder() { Windows.pickFolder(shell.handle(), "Choose a music folder")?.let { vm.addFolder(Uri.fromFile(it)) } }

    val onSong = !firstRun && state.running && state.current != null && state.set.getOrNull(state.index) != null &&
        (shell.effects || fullscreen || tab == NOW_PLAYING && page == null)
    // The decks are always dark, in either look.
    val dark = onSong || LocalGlassDark.current
    val ground = (if (dark) DarkGround else LightGround).toArgb()
    LaunchedEffect(dark, shell.handle()) { Windows.titleBar(shell.handle(), ground, dark) }

    // Files and folders can be dropped anywhere.
    var dropping by remember { mutableStateOf(false) }
    val drop = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { dropping = true }
            override fun onExited(event: DragAndDropEvent) { dropping = false }
            override fun onEnded(event: DragAndDropEvent) { dropping = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                dropping = false
                val files = (event.dragData() as? DragData.FilesList)?.readFiles().orEmpty().mapNotNull { runCatching { File(URI(it)) }.getOrNull() }
                val (dirs, songs) = files.partition { it.isDirectory }
                dirs.forEach { vm.addFolder(Uri.fromFile(it)) }
                vm.addDeviceTracks(songs.flatMap { FolderScanner.audioFiles(App, Uri.fromFile(it)) })
                return files.isNotEmpty()
            }
        }
    }
    Look(dark) {
        Box(Modifier.fillMaxSize().background(if (dark) DarkGround else LightGround).dragAndDropTarget({ it.dragData() is DragData.FilesList }, drop)) {
            when {
                fullscreen && state.running -> {
                    BackHandler { fullscreen = false }
                    if (!shell.resting) FullscreenVisualizer(
                        state, artwork, vm.engine::visual, onToggle = vm::togglePause, onClose = { fullscreen = false }, onStop = vm::stop, onSkip = vm::skip,
                        onFullSong = vm::toggleFullSong, style = style, onStyle = vm::setVisualizerStyle,
                    )
                }
                vibe && state.running -> VibeFullScreen(vm, state) { vibe = false }
                firstRun -> FirstRun(library.size, ::addFolder) { Prefs.firstRunDone = true; firstRun = false }
                else -> Row(Modifier.fillMaxSize().padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Rail(tab, ::go, state.running, { fullscreen = true }, page == Page.SETTINGS, { page = Page.SETTINGS }, update != null)
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (update != null && update.version != dismissed && tab == MIX && page == null) UpdateBanner(update, { page = Page.SETTINGS }, { Updates.dismiss(App, update.version); dismissed = update.version })
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when (page) {
                                Page.STREAM -> StreamScreen(folders, importState, onImport = vm::importPlaylist, onImportClosed = vm::resetImport, onBack = { page = null })
                                Page.STATS -> StatsScreen(artwork, onBack = { page = null })
                                Page.SETTINGS -> SettingsPage(library.size, { page = null }, { page = Page.TASTE }, vm::unhide) { source = ALL_SOURCES; only = null; vm.clearLibrary() }
                                Page.TASTE -> TasteSurvey(
                                    initial = remember { Taste.survey() },
                                    onSkip = { if (!Taste.surveyDone()) Taste.skipSurvey(); page = Page.SETTINGS },
                                    onDone = { answers ->
                                        vm.buildMadeForYou(answers)
                                        if (YouTubeStreams.supported() && answers.artists.size + answers.languages.size + answers.genres.size > 0) {
                                            source = MADE_FOR_YOU
                                            crate = ALL
                                            go(MIX)
                                        } else page = Page.SETTINGS
                                    },
                                )
                                // Leaving it while it works lets it carry on.
                                Page.BUILD_SET -> BuildSetScreen(
                                    vm.setMaker, artwork, playing = startedEarly != null && state.running && state.crate == startedEarly,
                                    onBuild = vm::buildSet, onStart = { vm.startBuilt { go(NOW_PLAYING) } }, onBack = { page = null },
                                )
                                null -> when (tab) {
                                    MIX -> MixPage(
                                        // A disliked song is left out of every crate.
                                        remember(library, tasteVersion) { library.filterNot { it.info?.let(Taste::isHidden) == true } }, artwork, folders,
                                        mode, vm::setMode, onlyBangers, vm::setOnlyBangers, source, { source = it }, crate, { crate = it }, several, { several = it },
                                        onAddMusic = { go(MUSIC) }, onUnsorted = { only = Genres.UNCLASSIFIED; go(MUSIC) }, onSettings = { page = Page.SETTINGS },
                                        onBuildSet = { page = Page.BUILD_SET }, building = building is BuildState.Building, onStart = vm::startSet,
                                    )
                                    MUSIC -> MusicPage(
                                        library, artwork, folders, state.current?.uri, only, { only = it }, ::addFolder, { page = Page.STREAM }, { page = Page.STATS },
                                        importState, { vm.importPlaylist(it) }, vm::resetImport, { if (source == it) source = ALL_SOURCES; vm.removeFolder(it) }, vm::remove,
                                    )
                                    else -> if (!onSong) NothingPlaying { go(MIX) }
                                    else if (shell.effects) {
                                        BackHandler { shell.effects = false }
                                        MixingScreenLandscape(state) { shell.effects = false }
                                    } else NowPage(
                                        state, artwork, vm.engine::visual, shell.resting, { uri -> library.firstOrNull { it.uri == uri }?.language },
                                        liked = remember(state.current, tasteVersion) { state.current?.let { Taste.isLiked(it.uri, it.title, it.artist) } == true },
                                        onLike = { state.current?.let { vm.toggleLike(it.uri, it.title, it.artist) } },
                                        onDislike = { state.current?.let { vm.hide(it.uri, it.title, it.artist); hidden = it } },
                                        vm::togglePause, vm::stop, vm::skip, vm::toggleFullSong, { vibe = true }, { shell.effects = true },
                                    )
                                }
                            }
                            hidden?.let { song ->
                                HiddenNote(Modifier.align(Alignment.BottomCenter).padding(16.dp).widthIn(max = 480.dp)) { vm.unhide(song.uri, song.title, song.artist); hidden = null }
                            }
                        }
                        // The set stays in reach from every other page.
                        if (state.running && !onSong) PlayerBar(state, artwork, { go(NOW_PLAYING) }, vm::togglePause, vm::skip)
                    }
                }
            }
            if (dropping) Box(Modifier.fillMaxSize().background((if (dark) DarkGround else LightGround).copy(alpha = 0.92f)).padding(18.dp).border(3.dp, Glass.Ember, RoundedCornerShape(34.dp)), Alignment.Center) {
                Title("Drop to add")
            }
        }
    }
}

@Composable
private fun NothingPlaying(onMix: () -> Unit) {
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Line("Nothing playing yet", size = 22, weight = FontWeight.Bold)
        Line("Pick a crate and FireTheDJ takes it from there.", Modifier.padding(bottom = 16.dp), Ui.Muted)
        FireButton("Go to Mix", Modifier.width(220.dp), onClick = onMix)
    }
}

/** After a dislike: the song is mixing out and won't play in any set again. */
@Composable
private fun HiddenNote(modifier: Modifier, onUndo: () -> Unit) {
    Row(
        modifier.fillMaxWidth().floatingGlass(RoundedCornerShape(18.dp), Glass.Sheet).padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text("Mixing out now", color = Glass.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("This song won't play in any set again", color = Glass.Muted, fontSize = 13.sp)
        }
        Text(
            "Undo", color = Glass.EmberText, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onUndo).padding(horizontal = 14.dp, vertical = 12.dp),
        )
    }
}
