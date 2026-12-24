package com.autodj.desktop

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autodj.dj.DeckState
import com.autodj.dj.Taste
import com.autodj.remote.YouTubeStreams
import com.autodj.ui.ALL
import com.autodj.ui.ALL_SOURCES
import com.autodj.ui.AmbientLight
import com.autodj.ui.BarsGlyph
import com.autodj.ui.BuildSetScreen
import com.autodj.ui.BuildState
import com.autodj.ui.DarkGlass
import com.autodj.ui.DjViewModel
import com.autodj.ui.ExpandGlyph
import com.autodj.ui.FlameGlyph
import com.autodj.ui.FullscreenVisualizer
import com.autodj.ui.Glass
import com.autodj.ui.GlassIconButton
import com.autodj.ui.GlassTab
import com.autodj.ui.GlassTabRail
import com.autodj.ui.MADE_FOR_YOU
import com.autodj.ui.MiniPlayer
import com.autodj.ui.MixScreen
import com.autodj.ui.MusicScreen
import com.autodj.ui.NoteGlyph
import com.autodj.ui.NowPlayingScreen
import com.autodj.ui.SettingsScreen
import com.autodj.ui.SongBackdrop
import com.autodj.ui.StatsScreen
import com.autodj.ui.StreamScreen
import com.autodj.ui.TasteSurvey
import com.autodj.ui.TwoDeckScreen
import com.autodj.ui.VibeFullScreen
import com.autodj.ui.floatingGlass
import com.autodj.update.UpdateState
import com.autodj.update.Updates
import kotlinx.coroutines.delay

private const val MIX = 0
private const val MUSIC = 1
private const val NOW_PLAYING = 2

/** A page over the tabs; the rail stays, and picking a tab leaves it. */
private enum class Page { STREAM, STATS, SETTINGS, TASTE, BUILD_SET }

/** The window: the phone's screens beside a rail that is always there. */
@Composable
fun DesktopScreen(vm: DjViewModel, windowHandle: () -> Long) {
    val library by vm.library.collectAsStateWithLifecycle()
    val setLanguage by vm.setLanguage.collectAsStateWithLifecycle()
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

    var tab by remember { mutableStateOf(if (state.running) NOW_PLAYING else MIX) }
    var page by remember { mutableStateOf<Page?>(null) }
    var source by remember { mutableStateOf(ALL_SOURCES) }
    var crate by remember { mutableStateOf<String?>(null) }
    var several by remember { mutableStateOf(false) }
    var vibe by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(Updates.dismissed(App)) }
    /** The song just disliked, while its note (with Undo) shows. */
    var hidden by remember { mutableStateOf<DeckState?>(null) }
    LaunchedEffect(hidden) { if (hidden != null) { delay(6000); hidden = null } }
    LaunchedEffect(Unit) { Updates.autoCheck(App) }
    LaunchedEffect(state.running) {
        if (state.running) { tab = NOW_PLAYING; page = null } else { fullscreen = false; vibe = false }
    }
    fun go(to: Int) { tab = to; page = null }

    if (fullscreen && state.running) {
        BackHandler { fullscreen = false }
        DarkGlass {
            FullscreenVisualizer(
                state, artwork, vm.engine::visual, onToggle = vm::togglePause, onClose = { fullscreen = false }, onStop = vm::stop, onSkip = vm::skip,
                onFullSong = vm::toggleFullSong, style = style, onStyle = vm::setVisualizerStyle,
            )
        }
        return
    }
    if (vibe && state.running) return VibeFullScreen(vm, state) { vibe = false }

    val onSong = tab == NOW_PLAYING && page == null && state.running
    if (onSong) SongBackdrop(state.current?.uri?.let { artwork[it] }, Modifier.fillMaxSize(), diagonal = true) else AmbientLight(Modifier.fillMaxSize(), Glass.Ground)
    Row(Modifier.fillMaxSize()) {
        GlassTabRail(
            listOf(GlassTab("Mix") { FlameGlyph(it) }, GlassTab("Music") { NoteGlyph(it) }, GlassTab("Now Playing") { BarsGlyph(it) }),
            tab, ::go, Modifier.padding(8.dp), roomy = true,
        ) {
            if (state.running) GlassIconButton("Open the full-screen visualizer", size = 52.dp, onClick = { fullscreen = true }) { ExpandGlyph(Glass.Text) }
            Box {
                GlassIconButton(
                    if (update != null) "Settings, an update is available" else "Settings", size = 52.dp,
                    fill = if (page == Page.SETTINGS) Glass.FillSelected else Glass.FillStrong, onClick = { page = Page.SETTINGS },
                ) { Icon(Icons.Filled.Settings, null, tint = Glass.Text, modifier = Modifier.size(22.dp)) }
                if (update != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 7.dp, end = 7.dp).size(9.dp).background(Glass.Ember, CircleShape))
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (page) {
                    Page.STREAM -> StreamScreen(folders, importState, onImport = vm::importPlaylist, onImportClosed = vm::resetImport, onBack = { page = null })
                    Page.STATS -> StatsScreen(artwork, onBack = { page = null })
                    Page.SETTINGS -> SettingsScreen(onBack = { page = null }, onEditTaste = { page = Page.TASTE }, onUnhide = vm::unhide)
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
                        MIX -> MixScreen(
                            // A disliked song is left out of every crate.
                            remember(library, tasteVersion) { library.filterNot { it.info?.let(Taste::isHidden) == true } }, artwork, folders,
                            mode, vm::setMode, onlyBangers, vm::setOnlyBangers,
                            pickedSource = source, onPickSource = { source = it }, pickedCrate = crate, onPickCrate = { crate = it },
                            pickSeveral = several, onPickSeveral = { several = it }, onCast = {}, onAddMusic = { go(MUSIC) },
                            onStart = vm::startSet, onSettings = { page = Page.SETTINGS },
                            onBuildSet = { page = Page.BUILD_SET }, buildingSet = building is BuildState.Building,
                            update = update, showBanner = update != null && update.version != dismissed,
                            onDismissUpdate = {
                                update?.let { Updates.dismiss(App, it.version) }
                                dismissed = update?.version
                            },
                        )
                        MUSIC -> MusicScreen(
                            library, artwork, folders,
                            onAddFolder = { Windows.pickFolder(windowHandle(), "Choose a music folder")?.let { vm.addFolder(Uri.fromFile(it)) } },
                            onOpenYtMusic = { page = Page.STREAM }, onStats = { page = Page.STATS },
                            importState = importState, onImport = { vm.importPlaylist(it) }, onImportClosed = vm::resetImport,
                            onRemoveFolder = { if (source == it) source = ALL_SOURCES; vm.removeFolder(it) },
                            onClear = { source = ALL_SOURCES; vm.clearLibrary() },
                            onRemove = vm::remove,
                        )
                        else -> if (state.current != null && state.set.getOrNull(state.index) != null) TwoDeckScreen(
                            state, artwork, visual = vm.engine::visual, onToggle = vm::togglePause, onStop = vm::stop, onSkip = vm::skip, onFullSong = vm::toggleFullSong,
                            onOpenEffects = null, languageOf = { uri -> library.firstOrNull { it.uri == uri }?.language }, onVibe = { vibe = true },
                        ) else NowPlayingScreen(
                            state, artwork, onToggle = vm::togglePause, onStop = vm::stop, onSkip = vm::skip, onFullSong = vm::toggleFullSong, onVibe = { vibe = true },
                            visual = vm.engine::visual, onFullscreen = { fullscreen = true }, onCast = {}, setLanguage = setLanguage, onGoToMix = { go(MIX) },
                            languageOf = { uri -> library.firstOrNull { it.uri == uri }?.language },
                            liked = remember(state.current, tasteVersion) { state.current?.let { Taste.isLiked(it.uri, it.title, it.artist) } == true },
                            onLike = { state.current?.let { vm.toggleLike(it.uri, it.title, it.artist) } },
                            onDislike = { state.current?.let { vm.hide(it.uri, it.title, it.artist); hidden = it } },
                        )
                    }
                }
                hidden?.let { song ->
                    HiddenNote(Modifier.align(Alignment.BottomCenter).padding(16.dp).widthIn(max = 480.dp)) { vm.unhide(song.uri, song.title, song.artist); hidden = null }
                }
            }
            // The set stays in reach from every other page.
            if (state.running && !onSong) MiniPlayer(state, artwork, onOpen = { go(NOW_PLAYING) }, onToggle = vm::togglePause, modifier = Modifier.padding(8.dp))
        }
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
