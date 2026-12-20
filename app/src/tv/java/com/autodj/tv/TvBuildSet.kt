package com.autodj.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.autodj.analysis.Genres
import com.autodj.dj.EngineState
import com.autodj.dj.SetBuilder
import com.autodj.dj.SetLength
import com.autodj.model.TrackInfo
import com.autodj.remote.YouTubeStreams
import com.autodj.ui.AmbientLight
import com.autodj.ui.Artwork
import com.autodj.ui.BuildState
import com.autodj.ui.BuildSteps
import com.autodj.ui.DjViewModel
import com.autodj.ui.Glass
import com.autodj.ui.PauseIcon
import com.autodj.ui.PlayIcon
import com.autodj.ui.SetAsk
import com.autodj.ui.SetMaker
import com.autodj.ui.SongCover
import com.autodj.ui.Summary
import com.autodj.ui.SwapGlyph
import com.autodj.ui.displayTitle
import com.autodj.ui.formatTime
import com.autodj.ui.glass
import com.autodj.ui.tempoAndKey

/**
 * Build me a set for the remote: choose, watch it being built, swap songs, start. Back while it
 * builds goes home and lets it carry on; Back from a finished set goes back to the choices.
 */
@UnstableApi
@Composable
fun TvBuildSet(vm: DjViewModel, onHome: () -> Unit, onDecks: () -> Unit) {
    val maker = vm.setMaker
    val build by maker.state.collectAsStateWithLifecycle()
    val state by vm.engine.state.collectAsStateWithLifecycle()
    val artwork by vm.artwork.collectAsStateWithLifecycle()
    val startedEarly by vm.startedEarly.collectAsStateWithLifecycle()
    var genre by rememberSaveable { mutableStateOf(Genres.POP) }
    var length by rememberSaveable { mutableStateOf(SetLength.ONE_HOUR) }
    var language by rememberSaveable { mutableStateOf<String?>(null) }
    KeepScreenOn()

    Box(Modifier.fillMaxSize()) {
        AmbientLight(Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().padding(horizontal = 48.dp).padding(top = 24.dp)) {
            when (val s = build) {
                is BuildState.Idle -> {
                    BackHandler(onBack = onHome)
                    val ask = SetAsk(listOf(genre), length, listOfNotNull(language))
                    Choose(ask, maker, { genre = it }, { length = it }, { language = it }) { vm.buildSet(ask) }
                }
                is BuildState.Building -> {
                    BackHandler(onBack = onHome)
                    val playing = startedEarly != null && state.running && state.crate == startedEarly
                    Building(s, maker, artwork, state, playing, onStart = { vm.startBuilt(onDecks) }, onDecks, vm::togglePause)
                }
                is BuildState.Ready -> {
                    BackHandler(onBack = maker::cancel)
                    ReadySet(s, maker, artwork) { vm.startBuilt(onDecks) }
                }
                is BuildState.Failed -> {
                    BackHandler(onBack = maker::cancel)
                    val first = remember { FocusRequester() }
                    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
                    Title("Not enough songs")
                    Text(s.reason, color = Glass.Text, fontSize = 20.sp, lineHeight = 28.sp, modifier = Modifier.padding(top = 14.dp, bottom = 28.dp).width(620.dp))
                    Pill("Change the choices", Modifier.focusRequester(first), main = true, onClick = maker::cancel)
                }
            }
        }
    }
}

@Composable
private fun Title(text: String) =
    Text(text, color = Glass.Text, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp, modifier = Modifier.semantics { heading() })

/** The main button in orange, others in glass; the remote grows it and rings it. */
@Composable
private fun Pill(label: String, modifier: Modifier = Modifier, main: Boolean = false, play: Boolean = false, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, label = "focus")
    val ink = if (main) Glass.OnAccent else Glass.Text
    Row(
        modifier.height(56.dp).scale(scale)
            .then(if (main) Modifier.background(Glass.Ember, CircleShape) else Modifier.glass(CircleShape, if (focused) Glass.FillSelected else Glass.Fill))
            .border(3.dp, if (focused) Glass.Text else Color.Transparent, CircleShape)
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick).padding(horizontal = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    ) {
        if (play) PlayIcon(ink, Modifier.size(20.dp))
        Text(label, color = ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@UnstableApi
@Composable
private fun Choose(ask: SetAsk, maker: SetMaker, onGenre: (String) -> Unit, onLength: (SetLength) -> Unit, onLanguage: (String?) -> Unit, onBuild: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    val online = remember { YouTubeStreams.supported() }
    Title("Build me a set")
    Choices("Genre", SetMaker.GENRES, ask.genres.single(), { it }, { it }, first, onGenre)
    Choices("Length", SetLength.entries, ask.length, { it.label }, { it.spoken }, null, onLength)
    Choices("Language", listOf(null) + SetMaker.LANGUAGES, ask.languages.singleOrNull(), { it ?: "Any" }, { it ?: "Any" }, null, onLanguage)
    Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(26.dp)) {
        Pill("Build my set", Modifier.width(260.dp), main = true, onClick = onBuild)
        Text(if (online) "Uses about ${maker.megabytes(ask)} MB of data" else "Uses your songs. Finding more needs Android 13.", color = Glass.Muted, fontSize = 16.sp)
    }
}

/** One question and its answers; [first] goes to the answer chosen now. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(title: String, options: List<T>, picked: T, label: (T) -> String, spoken: (T) -> String, first: FocusRequester?, onPick: (T) -> Unit) {
    Text(title, color = Glass.Text, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp).semantics { heading() })
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { o ->
            val on = o == picked
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            Box(
                Modifier.then(if (on && first != null) Modifier.focusRequester(first) else Modifier).height(48.dp).scale(if (focused) 1.05f else 1f)
                    .glass(CircleShape, if (on) Glass.FireSelected else if (focused) Glass.FillSelected else Glass.Fill)
                    .border(if (focused) 3.dp else 2.dp, if (focused) Glass.Text else if (on) Glass.Ember else Color.Transparent, CircleShape)
                    .selectable(on, interaction, indication = null, role = Role.RadioButton) { onPick(o) }
                    .semantics { contentDescription = spoken(o) }.padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label(o), color = Glass.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
        }
    }
}

/** The phone's panels, larger: read from the sofa. */
@Composable
private fun Larger(content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density * 1.12f, d.fontScale), content = content)
}

@UnstableApi
@Composable
private fun Building(
    s: BuildState.Building, maker: SetMaker, artwork: Map<String, String>, state: EngineState, playing: Boolean,
    onStart: () -> Unit, onDecks: () -> Unit, onToggle: () -> Unit,
) {
    val canStart = s.enough && !s.choosing && !playing
    val startFocus = remember { FocusRequester() }
    val deckFocus = remember { FocusRequester() }
    // The remote goes to the playing set, else to Start now once there is enough to begin.
    LaunchedEffect(state.running) { if (state.running) runCatching { deckFocus.requestFocus() } }
    LaunchedEffect(canStart) { if (canStart && !state.running) runCatching { startFocus.requestFocus() } }
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        Title("Building your set")
        Text(s.ask.summary, color = Glass.Muted, fontSize = 18.sp, lineHeight = 24.sp)
        Row(Modifier.weight(1f).padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            Column(Modifier.width(420.dp)) {
                Larger { BuildSteps(s) }
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (canStart) Pill("Start now", Modifier.focusRequester(startFocus).width(200.dp), main = true, play = true, onClick = onStart)
                    Pill(if (playing) "Stop building" else "Cancel", onClick = maker::cancel)
                }
                if (canStart && !state.running) Text("Enough to begin. The rest join as you listen.", color = Glass.Muted, fontSize = 16.sp, modifier = Modifier.padding(top = 12.dp))
            }
            if (s.good.isNotEmpty()) Column(Modifier.weight(1f)) {
                Text("Good fits so far", color = Glass.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
                val covers = maker.covers
                // Only to look at: nothing here for the remote to press.
                s.good.take(5).forEach { t ->
                    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        // Its own picture moves down with it as new fits come in above.
                        key(t.uri) { Song(t, t.tempoAndKey, covers[t.uri], artwork[t.uri], Modifier.weight(1f)) }
                    }
                }
            }
        }
        if (state.running) MiniNowPlaying(state, artwork, deckFocus, onDecks, onToggle)
    }
}

@Composable
private fun Song(t: TrackInfo, sub: String, coverUrl: String?, coverPath: String?, modifier: Modifier) {
    SongCover(t, coverUrl, coverPath)
    Column(modifier) {
        Text(displayTitle(t.title, t.artist), color = Glass.Text, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, color = Glass.Muted, fontSize = 15.sp, lineHeight = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The set playing meanwhile, along the bottom: OK opens the decks, and pause is beside it. */
@Composable
private fun MiniNowPlaying(state: EngineState, artwork: Map<String, String>, focus: FocusRequester, onOpen: () -> Unit, onToggle: () -> Unit) {
    val deck = state.current ?: return
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.focusRequester(focus).weight(1f).height(68.dp).clip(CircleShape).glass(CircleShape, if (focused) Glass.FillSelected else Glass.FillStrong)
                .border(3.dp, if (focused) Glass.Text else Color.Transparent, CircleShape)
                .clickable(interaction, indication = null, role = Role.Button, onClickLabel = "Open the decks", onClick = onOpen),
        ) {
            Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 26.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Artwork(artwork[deck.uri], deck.uri, deck.title, Modifier.size(46.dp), CircleShape)
                Column(Modifier.weight(1f)) {
                    Text(
                        listOf(displayTitle(deck.title, deck.artist), deck.artist).filter { it.isNotBlank() }.joinToString(" · "),
                        color = Glass.Text, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    val line = when {
                        state.paused -> "Paused"
                        state.mixing -> "Mixing into ${state.next?.let { displayTitle(it.title, it.artist) } ?: "the next song"}"
                        state.recipe != null && state.secondsToMix != null -> "Next: ${state.recipe} in ${formatTime(state.secondsToMix)}"
                        else -> "AI in control"
                    }
                    Text(line, color = Glass.EmberText, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("Open the decks ›", color = Glass.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            val progress = if (deck.durationSec > 0) (deck.positionSec / deck.durationSec).toFloat().coerceIn(0f, 1f) else 0f
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress).height(4.dp).background(Glass.Ember))
        }
        TvRoundButton(52.dp, Glass.Text, if (state.paused) "Resume the set" else "Pause the set", onClick = onToggle) {
            if (state.paused) PlayIcon(Glass.Ground, Modifier.size(22.dp)) else PauseIcon(Glass.Ground, Modifier.size(22.dp))
        }
    }
}

@UnstableApi
@Composable
private fun ReadySet(s: BuildState.Ready, maker: SetMaker, artwork: Map<String, String>, onStart: () -> Unit) {
    val first = remember { FocusRequester() }
    var swapping by remember { mutableStateOf<Int?>(null) }
    val covers = remember(s.ask) { maker.covers }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Title("Your set is ready")
    Row(Modifier.fillMaxSize().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
        Column(Modifier.width(380.dp)) {
            Larger { Summary(s) }
            Spacer(Modifier.height(24.dp))
            Pill("Start mix", Modifier.fillMaxWidth().focusRequester(first), main = true, play = true, onClick = onStart)
            Spacer(Modifier.height(14.dp))
            Pill("Build again", Modifier.fillMaxWidth(), onClick = maker::again)
        }
        // Keyed by place, so the remote stays on the row when its song is swapped.
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(s.picks) { i, p ->
                val interaction = remember { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                val shape = RoundedCornerShape(20.dp)
                Row(
                    Modifier.fillMaxWidth().height(62.dp).glass(shape, if (focused) Glass.FillSelected else Glass.Fill)
                        .border(3.dp, if (focused) Glass.Text else Color.Transparent, shape)
                        .clickable(interaction, indication = null, role = Role.Button, onClickLabel = "Swap this song") { swapping = i }
                        .padding(start = 12.dp, end = 20.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("${i + 1}", color = Glass.Muted, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.width(24.dp))
                    Song(p.track, p.why, covers[p.track.uri], artwork[p.track.uri], Modifier.weight(1f))
                    SwapGlyph(if (focused) Glass.Text else Glass.Muted, 22.dp)
                }
            }
        }
    }
    swapping?.takeIf { it < s.picks.size }?.let { at -> Swap(s, at, maker, covers, artwork) { swapping = null } }
}

/** Other songs for place [at], in a panel at the side. Back closes it. */
@UnstableApi
@Composable
private fun Swap(s: BuildState.Ready, at: Int, maker: SetMaker, covers: Map<String, String>, artwork: Map<String, String>, onDismiss: () -> Unit) {
    val out = s.picks[at].track
    val first = remember { FocusRequester() }
    val swaps by produceState<List<SetBuilder.Pick>?>(null, at, s.picks) { value = maker.swapsFor(at) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LaunchedEffect(swaps != null) { runCatching { first.requestFocus() } }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
            Column(
                Modifier.padding(20.dp).fillMaxHeight().width(440.dp)
                    .background(Glass.Sheet, RoundedCornerShape(32.dp)).glass(RoundedCornerShape(32.dp), Glass.Fill)
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    "Swap ${displayTitle(out.title, out.artist)}",
                    color = Glass.Text, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                val found = swaps
                if (found == null) CircularProgressIndicator(Modifier.size(32.dp).align(Alignment.CenterHorizontally), color = Glass.Ember)
                else if (found.isEmpty()) Text("No other song fits here.", color = Glass.Muted, fontSize = 18.sp)
                found?.forEachIndexed { i, p ->
                    TvCard(
                        displayTitle(p.track.title, p.track.artist), p.why, Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier), subtitleLines = 1,
                        icon = { SongCover(p.track, covers[p.track.uri], artwork[p.track.uri]) },
                    ) { maker.replace(at, p.track); onDismiss() }
                }
                Spacer(Modifier.weight(1f))
                if (s.picks.size > SetBuilder.MIN_SONGS) {
                    Pill("Just remove it", Modifier.fillMaxWidth().then(if (found?.isEmpty() == true) Modifier.focusRequester(first) else Modifier)) { maker.replace(at, null); onDismiss() }
                }
            }
        }
    }
}
