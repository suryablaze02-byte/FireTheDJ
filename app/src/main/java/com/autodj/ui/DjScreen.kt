package com.autodj.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import android.Manifest
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.autodj.cast.CastControl
import com.autodj.dj.DeckState
import com.autodj.dj.Taste
import com.autodj.remote.YouTubeStreams
import kotlinx.coroutines.delay
import com.autodj.update.UpdateState
import com.autodj.update.Updates
import com.autodj.cast.TvPresentation

@UnstableApi
@Composable
fun DjScreen(vm: DjViewModel, survey: Boolean = false, onSurveyDone: () -> Unit = {}) {
    val library by vm.library.collectAsStateWithLifecycle()
    val setLanguage by vm.setLanguage.collectAsStateWithLifecycle()
    val artwork by vm.artwork.collectAsStateWithLifecycle()
    val state by vm.engine.state.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val onlyBangers by vm.onlyBangers.collectAsStateWithLifecycle()
    var vibe by remember { mutableStateOf(false) }
    // Likes and dislikes: read again whenever one changes.
    val tasteVersion by Taste.version.collectAsStateWithLifecycle()
    /** The song just disliked, while its "won't play again" note (with Undo) shows. */
    var hiddenNote by remember { mutableStateOf<DeckState?>(null) }
    LaunchedEffect(hiddenNote) { if (hiddenNote != null) { delay(6000); hiddenNote = null } }
    var tab by rememberSaveable { mutableStateOf(if (state.running) Tab.NOW_PLAYING else Tab.MIX) }
    LaunchedEffect(state.running) { if (state.running) tab = Tab.NOW_PLAYING }
    // Full-screen visualizer: closes by itself when the set ends.
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.running) { if (!state.running) fullscreen = false }

    // The Stream page (YT Music or Spotify) opens over the Library, from its tile.
    var ytMusic by rememberSaveable { mutableStateOf(false) }

    // Casting: a wireless-display TV shows the visualizer; a Chromecast gets the mix streamed.
    var castDialog by remember { mutableStateOf(false) }
    val visualizerStyle by vm.visualizerStyle.collectAsStateWithLifecycle()
    TvPresentation(vm.engine, vm.visualizerStyle, vm.artwork)
    CastCapturePrompts(artworkFor = { uri -> vm.artwork.value[uri] })
    LaunchedEffect(visualizerStyle) { CastControl.style = visualizerStyle }
    if (castDialog) CastDialog(onClose = { castDialog = false })
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::addFolder) }
    val folders by vm.folders.collectAsStateWithLifecycle()
    val importState by vm.importState.collectAsStateWithLifecycle()
    var pendingStart by remember { mutableStateOf<(() -> Unit)?>(null) }
    // The playback notification needs this on Android 13+; the mix plays either way.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pendingStart?.invoke()
        pendingStart = null
    }
    val context = LocalContext.current
    val afterAsking = { play: () -> Unit ->
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingStart = play
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            play()
        }
    }
    val start = { crate: String, source: String -> afterAsking { vm.startSet(crate, source) } }

    if (fullscreen && state.running) {
        val style by vm.visualizerStyle.collectAsStateWithLifecycle()
        SystemBarIcons(darkGround = true)
        DarkGlass {
            FullscreenVisualizer(
                state, artwork, vm.engine::visual, onToggle = vm::togglePause, onClose = { fullscreen = false }, onStop = vm::stop, onSkip = vm::skip, onFullSong = vm::toggleFullSong,
                style = style, onStyle = vm::setVisualizerStyle,
            )
        }
        return
    }

    // Sideways the picker takes the whole screen, so the moving decks aren't drawn while choosing.
    if (vibe && state.running && LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) {
        VibeFullScreen(vm, state) { vibe = false }
        return
    }

    // What the Mix tab has picked; kept here so it survives switching tabs.
    var pickedSource by rememberSaveable { mutableStateOf(ALL_SOURCES) }
    var pickedCrate by rememberSaveable { mutableStateOf<String?>(null) }
    var pickSeveral by rememberSaveable { mutableStateOf(false) }

    // Settings (updates, support) opens over the tabs. Updates are looked for once a day on launch.
    var settings by rememberSaveable { mutableStateOf(false) }
    var stats by rememberSaveable { mutableStateOf(false) }
    // While a guided tour runs, the app shows the screen its step is about.
    val tour = LocalTour.current
    LaunchedEffect(tour?.active, tour?.screen) {
        if (tour?.active != true) return@LaunchedEffect
        when (tour.screen) {
            TourScreen.MIX -> { settings = false; ytMusic = false; tab = Tab.MIX }
            TourScreen.MUSIC -> { settings = false; ytMusic = false; tab = Tab.MUSIC }
            TourScreen.SETTINGS -> settings = true
        }
    }
    val updateState by Updates.state.collectAsStateWithLifecycle()
    val update = (updateState as? UpdateState.Available)?.release
    var dismissed by remember { mutableStateOf(Updates.dismissed(context)) }
    LaunchedEffect(Unit) { Updates.autoCheck(context) }
    if (stats) {
        SystemBarIcons(darkGround = LocalGlassDark.current)
        Box(Modifier.fillMaxSize()) {
            AmbientLight(Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().safeDrawingPadding()) { StatsScreen(artwork, onBack = { stats = false }) }
        }
        return
    }

    // The taste survey: once on a fresh install (after the tour), and from Settings › Your taste.
    var editTaste by rememberSaveable { mutableStateOf(false) }
    if (survey || editTaste) {
        SystemBarIcons(darkGround = LocalGlassDark.current)
        val close = { editTaste = false; onSurveyDone() }
        TasteSurvey(
            initial = remember { Taste.survey() },
            onSkip = { if (!Taste.surveyDone()) Taste.skipSurvey(); close() },
            onDone = { answers ->
                vm.buildMadeForYou(answers)
                // Straight to the set it builds, when this phone can stream it.
                if (YouTubeStreams.supported() && answers.let { it.artists.size + it.languages.size + it.genres.size } > 0) {
                    pickedSource = MADE_FOR_YOU
                    pickedCrate = ALL
                    settings = false
                    tab = Tab.MIX
                }
                close()
            },
        )
        return
    }

    // Build me a set opens over the tabs; leaving it while it works lets it carry on.
    var buildSet by rememberSaveable { mutableStateOf(false) }
    val building by vm.setMaker.state.collectAsStateWithLifecycle()
    val startedEarly by vm.startedEarly.collectAsStateWithLifecycle()
    if (buildSet) {
        SystemBarIcons(darkGround = LocalGlassDark.current)
        Box(Modifier.fillMaxSize()) {
            AmbientLight(Modifier.fillMaxSize())
            Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f)) {
                    BuildSetScreen(
                        vm.setMaker, artwork, playing = startedEarly != null && state.running && state.crate == startedEarly,
                        onBuild = vm::buildSet,
                        onStart = {
                            afterAsking {
                                vm.startBuilt {
                                    buildSet = false
                                    tab = Tab.NOW_PLAYING
                                }
                            }
                        },
                        onBack = { buildSet = false },
                    )
                }
                // A set playing meanwhile stays in reach.
                if (state.running) MiniPlayer(
                    state, artwork, onOpen = { buildSet = false; tab = Tab.NOW_PLAYING }, onToggle = vm::togglePause,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp).widthIn(max = 608.dp),
                )
            }
        }
        return
    }

    if (settings) {
        SystemBarIcons(darkGround = LocalGlassDark.current)
        Box(Modifier.fillMaxSize()) {
            AmbientLight(Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().safeDrawingPadding()) { SettingsScreen(onBack = { settings = false }, onEditTaste = { editTaste = true }, onUnhide = vm::unhide) }
        }
        return
    }

    // On Now Playing the ground takes the playing song's cover colour, as a soft gradient, in light and dark.
    val onSong = tab == Tab.NOW_PLAYING && state.running
    val darkGround = LocalGlassDark.current
    SystemBarIcons(darkGround)
    GlassTheme(dark = darkGround) {
    Box(Modifier.fillMaxSize()) {
        // Sideways, the tabs move to a rail down the left and Now Playing shows both decks.
        val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (onSong) SongBackdrop(state.current?.uri?.let { artwork[it] }, Modifier.fillMaxSize(), diagonal = landscape)
        else AmbientLight(Modifier.fillMaxSize(), Glass.Ground)
        val tabs = Tab.entries.map { GlassTab(it.label, it.tourKey, it.icon) }
        Row(Modifier.fillMaxSize().safeDrawingPadding()) {
            if (landscape) {
                val roomy = isRoomyLandscape()
                GlassTabRail(
                    tabs, tab.ordinal, onSelect = { tab = Tab.entries[it] }, modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
                    roomy = roomy,
                ) {
                    val button = if (roomy) 52.dp else 44.dp
                    // Cast from any tab; the visualizer only on Now Playing, while a set plays.
                    CastButton(rememberCasting(), diameter = button, onClick = { castDialog = true })
                    if (state.running && tab == Tab.NOW_PLAYING) GlassIconButton("Open the full-screen visualizer", size = button, onClick = { fullscreen = true }) { ExpandGlyph(Glass.Text) }
                    // Settings belongs with Mix: sideways it sits at the foot of the rail, on that tab only.
                    if (tab == Tab.MIX) Box(Modifier.tourTarget("settings")) {
                        GlassIconButton(if (update != null) "Settings, an update is available" else "Settings", size = button, onClick = { settings = true }) {
                            Icon(Icons.Filled.Settings, null, tint = Glass.Text, modifier = Modifier.size(22.dp))
                        }
                        if (update != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 7.dp, end = 7.dp).size(9.dp).background(Glass.Ember, CircleShape))
                    }
                }
            }
        // Upright, the tab bar floats over the bottom of the screen and the tab's content scrolls under it.
        Box(Modifier.weight(1f).fillMaxHeight()) {
            // Upright, while a set plays, Mix and Music get a mini player over the tab bar.
            val mini = !landscape && state.running && tab != Tab.NOW_PLAYING
            CompositionLocalProvider(LocalTabBarInset provides if (landscape) 0.dp else TAB_BAR_SPACE + if (mini) MINI_PLAYER_SPACE else 0.dp) {
                when (tab) {
                    Tab.MIX -> MixScreen(
                        // A disliked song is left out of every crate.
                        remember(library, tasteVersion) { library.filterNot { it.info?.let(Taste::isHidden) == true } }, artwork, folders,
                        mode = mode,
                        onMode = vm::setMode,
                        onlyBangers = onlyBangers,
                        onOnlyBangers = vm::setOnlyBangers,
                        pickedSource = pickedSource,
                        onPickSource = { pickedSource = it },
                        pickedCrate = pickedCrate,
                        onPickCrate = { pickedCrate = it },
                        pickSeveral = pickSeveral,
                        onPickSeveral = { pickSeveral = it },
                        onCast = { castDialog = true },
                        onAddMusic = { tab = Tab.MUSIC },
                        onStart = start,
                        onSettings = { settings = true },
                        onBuildSet = { buildSet = true },
                        buildingSet = building is BuildState.Building,
                        update = update,
                        showBanner = update != null && update.version != dismissed,
                        onDismissUpdate = {
                            update?.let { Updates.dismiss(context, it.version) }
                            dismissed = update?.version
                        },
                    )
                    Tab.MUSIC -> if (ytMusic) {
                        StreamScreen(folders, importState, onImport = vm::importPlaylist, onImportClosed = vm::resetImport, onBack = { ytMusic = false })
                    } else MusicScreen(
                        library, artwork,
                        folders = folders,
                        onAddFolder = { folderPicker.launch(it) },
                        onOpenYtMusic = { ytMusic = true },
                        onStats = { stats = true },
                        importState = importState,
                        onImport = { vm.importPlaylist(it) },
                        onImportClosed = vm::resetImport,
                        onRemoveFolder = { uri ->
                            if (pickedSource == uri) pickedSource = ALL_SOURCES
                            vm.removeFolder(uri)
                        },
                        onClear = {
                            pickedSource = ALL_SOURCES
                            vm.clearLibrary()
                        },
                        onRemove = vm::remove,
                    )
                    Tab.NOW_PLAYING -> {
                        if (vibe && state.running) VibeSheet(vm, state) { vibe = false }
                        // The mixing view is no longer shown: the mix runs the same, Now Playing tells the story.
                        if (landscape && state.current != null && state.set.getOrNull(state.index) != null) {
                            // With nothing playing, sideways shows the same "Go to Mix" screen as upright (below).
                            TwoDeckScreen(
                                state, artwork, visual = vm.engine::visual, onToggle = vm::togglePause, onStop = vm::stop, onSkip = vm::skip, onFullSong = vm::toggleFullSong,
                                onOpenEffects = null,
                                languageOf = { uri -> library.firstOrNull { it.uri == uri }?.language },
                                onVibe = { vibe = true },
                            )
                        } else {
                            NowPlayingScreen(state, artwork, onToggle = vm::togglePause, onStop = vm::stop, onSkip = vm::skip, onFullSong = vm::toggleFullSong, onVibe = { vibe = true }, visual = vm.engine::visual,
                                onFullscreen = { fullscreen = true },
                                onCast = { castDialog = true },
                                setLanguage = setLanguage,
                                onGoToMix = { tab = Tab.MIX },
                                languageOf = { uri -> library.firstOrNull { it.uri == uri }?.language },
                                liked = remember(state.current, tasteVersion) { state.current?.let { Taste.isLiked(it.uri, it.title, it.artist) } == true },
                                onLike = { state.current?.let { vm.toggleLike(it.uri, it.title, it.artist) } },
                                onDislike = {
                                    state.current?.let {
                                        vm.hide(it.uri, it.title, it.artist)
                                        hiddenNote = it
                                    }
                                },
                            )
                        }
                    }
                }
            }
            if (mini) {
                MiniPlayer(
                    state, artwork, onOpen = { tab = Tab.NOW_PLAYING }, onToggle = vm::togglePause,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = 10.dp + 64.dp + 8.dp),
                )
            }
            hiddenNote?.let { song ->
                HiddenNote(
                    onUndo = { vm.unhide(song.uri, song.title, song.artist); hiddenNote = null },
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(start = 16.dp, end = 16.dp, bottom = if (landscape) 16.dp else 10.dp + 64.dp + 10.dp),
                )
            }
            if (!landscape) {
                GlassTabBar(
                    tabs,
                    tab.ordinal,
                    onSelect = { tab = Tab.entries[it] },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = 10.dp).tourTarget("tabbar"),
                    // Nothing scrolls under it on Now Playing, so there it's clear glass over the song's colour.
                    fill = if (onSong) Glass.FillStrong else GlassOverContent,
                )
            }
        }
        }
    }
    }
}

/** The tabs; [tourKey] is what the guided tour spotlights. */
private enum class Tab(val label: String, val tourKey: String?, val icon: @Composable (Color) -> Unit) {
    MIX("Mix", null, { FlameGlyph(it) }),
    MUSIC("Music", "tab_music", { NoteGlyph(it) }),
    NOW_PLAYING("Now Playing", "tab_now", { BarsGlyph(it) }),
}

/** After a dislike: the song is mixing out and won't play in any set again. Undo only brings it back to the crates. */
@Composable
private fun HiddenNote(onUndo: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().floatingGlass(RoundedCornerShape(18.dp), Glass.Sheet)
            .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            .semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text("Mixing out now", color = Glass.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("This song won't play in any set again", color = Glass.Muted, fontSize = 13.sp)
        }
        Text(
            "Undo", color = Glass.EmberText, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onUndo)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        )
    }
}
