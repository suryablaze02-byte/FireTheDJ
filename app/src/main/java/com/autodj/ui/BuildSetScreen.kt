package com.autodj.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.autodj.analysis.Camelot
import com.autodj.analysis.Genres
import com.autodj.dj.SetBuilder
import com.autodj.dj.SetLength
import com.autodj.dj.SetPart
import com.autodj.model.TrackInfo
import com.autodj.remote.YouTubeStreams
import kotlin.math.roundToInt

/** The Mix tab's way in to Build me a set. */
@Composable
fun BuildSetCard(building: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).floatingGlass(shape, Glass.FillStrong)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).background(Glass.Ember, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { WandGlyph(Glass.OnAccent) }
        Text(if (building) "Building your set" else "Build me a set", color = Glass.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (building) CircularProgressIndicator(Modifier.size(20.dp), color = Glass.Ember, trackColor = Glass.FillStrong, strokeWidth = 2.5.dp)
        else Icon(Icons.Filled.KeyboardArrowRight, null, tint = Glass.Muted)
    }
}

/**
 * Build me a set, from choosing to playing. [onStart] plays what there is: the finished set, or the
 * first songs of one still being built. [playing] is true while that early start plays.
 */
@UnstableApi
@Composable
fun BuildSetScreen(
    maker: SetMaker,
    artwork: Map<String, String>,
    playing: Boolean,
    onBuild: (SetAsk) -> Unit,
    onStart: () -> Unit,
    onBack: () -> Unit,
) {
    val state by maker.state.collectAsStateWithLifecycle()
    var genre by rememberSaveable { mutableStateOf(Genres.POP) }
    var length by rememberSaveable { mutableStateOf(SetLength.ONE_HOUR) }
    var language by rememberSaveable { mutableStateOf<String?>(null) }
    when (val s = state) {
        is BuildState.Idle -> {
            BackHandler(onBack = onBack)
            val ask = SetAsk(genre, length, language)
            Setup(ask, maker, { genre = it }, { length = it }, { language = it }, { onBuild(ask) }, onBack)
        }
        is BuildState.Building -> {
            // Back leaves it building; the X stops it.
            BackHandler(onBack = onBack)
            Building(s, maker.covers, artwork, playing, onCancel = maker::cancel, onStart)
        }
        is BuildState.Ready -> {
            BackHandler(onBack = maker::cancel)
            ReadySet(s, maker, artwork, onStart)
        }
        is BuildState.Failed -> {
            BackHandler(onBack = maker::cancel)
            Page("Not enough songs", back = maker::cancel, button = "Change the choices", onButton = maker::cancel) {
                item { Text(s.reason, color = Glass.Text, fontSize = 16.sp, lineHeight = 23.sp) }
            }
        }
    }
}

/** A title bar, a list that scrolls, and the main button fixed under it. */
@Composable
private fun Page(
    title: String,
    back: () -> Unit,
    backLabel: String = "Back",
    note: String? = null,
    button: String? = null,
    play: Boolean = false,
    onButton: () -> Unit = {},
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.padding(top = 12.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassIconButton(backLabel, size = 48.dp, onClick = back) {
                    Icon(if (backLabel == "Cancel") Icons.Filled.Close else Icons.Filled.KeyboardArrowLeft, null, tint = Glass.Text)
                }
                Text(title, color = Glass.Text, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
            if (note != null) Text(note, color = Glass.Muted, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            if (button != null) StartButton(button, true, false, Modifier.padding(top = 10.dp, bottom = 12.dp), onButton, play)
        }
    }
}

@UnstableApi
@Composable
private fun Setup(
    ask: SetAsk, maker: SetMaker,
    onGenre: (String) -> Unit, onLength: (SetLength) -> Unit, onLanguage: (String?) -> Unit, onBuild: () -> Unit, onBack: () -> Unit,
) {
    val online = remember { YouTubeStreams.supported() }
    val note = if (online) "Uses about ${maker.megabytes(ask)} MB of data.\nSearches YouTube Music and your songs." else "Uses your songs. Finding more needs Android 13."
    Page("Build me a set", onBack, note = note, button = "Build my set", onButton = onBuild) {
        item { Choices("Genre", SetMaker.GENRES, ask.genre, { it }, onGenre) }
        item {
            Section("Length") {
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SetLength.entries.forEach { l -> Chip(l.label, l.spoken, l == ask.length, Modifier.weight(1f), side = 0) { onLength(l) } }
                }
            }
        }
        item { Choices("Language", SetMaker.LANGUAGES, ask.language, { it ?: "Any" }, onLanguage) }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, color = Glass.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(title: String, options: List<T>, picked: T, label: (T) -> String, onPick: (T) -> Unit) = Section(title) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> Chip(label(o), label(o), o == picked) { onPick(o) } }
    }
}

@Composable
private fun Chip(label: String, spoken: String, on: Boolean, modifier: Modifier = Modifier, side: Int = 16, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier.height(48.dp).glass(shape, if (on) Glass.FireSelected else Glass.Fill)
            .then(if (on) Modifier.border(2.dp, Glass.Ember, shape) else Modifier)
            .selectable(on, role = Role.RadioButton, onClick = onClick).semantics { contentDescription = spoken }
            .padding(horizontal = side.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Glass.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.clearAndSetSemantics {}) }
}

@Composable
private fun Building(s: BuildState.Building, covers: Map<String, String>, artwork: Map<String, String>, playing: Boolean, onCancel: () -> Unit, onStart: () -> Unit) {
    val start = s.enough && !s.choosing && !playing
    Page(
        "Building your set", onCancel, "Cancel",
        note = if (start) "Enough to begin. The rest join as you listen." else if (playing) "Playing now. The rest join as you listen." else null,
        button = if (start) "Start now" else null, play = true, onButton = onStart,
    ) {
        item { Text(s.ask.summary, color = Glass.Muted, fontSize = 14.sp) }
        item { BuildSteps(s) }
        if (s.good.isNotEmpty()) item { Text("Good fits so far", color = Glass.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
        items(s.good.take(8), key = { it.uri }) { t ->
            SongRow(t, covers[t.uri], artwork[t.uri], t.tempoAndKey) {}
        }
    }
}

internal val TrackInfo.tempoAndKey get() = "${bpm.roundToInt()} BPM · key of ${Camelot.name(keyPc, keyMinor)}"

/** The three steps of building, and how many songs are checked. */
@Composable
internal fun BuildSteps(s: BuildState.Building) {
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), Glass.FillStrong).padding(18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Step(if (s.found == 0) "Finding songs" else "Found ${songs(s.found)}", if (s.found == 0) null else "${s.fresh} new, ${s.yours} from your music", done = s.found > 0 && s.found >= s.toCheck, now = true)
        Step("Listening to each song", "${s.heard} of ${s.toCheck}", done = s.choosing, now = s.found > 0)
        LinearProgressIndicator(
            progress = { if (s.choosing) 1f else s.heard.toFloat() / s.toCheck.coerceAtLeast(1) },
            Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).semantics { contentDescription = "Songs checked" },
            color = Glass.Ember, trackColor = Glass.Fill,
        )
        Step("Choosing the best ${s.ask.length.songs}", null, done = false, now = s.choosing)
    }
}

/** One step of building: a tick once done, a turning ring while it runs, an empty ring before. */
@Composable
private fun Step(title: String, sub: String?, done: Boolean, now: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        when {
            done -> Box(Modifier.size(32.dp).background(Glass.Ember, CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Check, "Done", tint = Glass.OnAccent, modifier = Modifier.size(18.dp)) }
            now -> CircularProgressIndicator(Modifier.size(32.dp), color = Glass.Ember, trackColor = Glass.Fill, strokeWidth = 3.dp)
            else -> Box(Modifier.size(32.dp).border(3.dp, Glass.Muted.copy(alpha = 0.4f), CircleShape))
        }
        Column {
            Text(title, color = Glass.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            if (sub != null) Text(sub, color = Glass.Muted, fontSize = 14.sp)
        }
    }
}

@UnstableApi
@Composable
private fun ReadySet(s: BuildState.Ready, maker: SetMaker, artwork: Map<String, String>, onStart: () -> Unit) {
    var all by rememberSaveable { mutableStateOf(false) }
    var swapping by remember { mutableStateOf<Int?>(null) }
    val covers = remember(s.ask) { maker.covers }
    val shown = if (all) s.picks else s.picks.take(FIRST_SHOWN)
    Page("Your set is ready", maker::cancel, button = "Start mix", play = true, onButton = onStart) {
        item { Summary(s) }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Songs", color = Glass.Text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
                Box(Modifier.height(48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = maker::again).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                    Text("Build again", color = Glass.EmberText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        itemsIndexed(shown, key = { _, p -> p.track.uri }) { i, p ->
            SongRow(p.track, covers[p.track.uri], artwork[p.track.uri], p.why) {
                GlassIconButton("Swap ${displayTitle(p.track.title, p.track.artist)}", size = 48.dp, onClick = { swapping = i }) { SwapGlyph(Glass.Text) }
            }
        }
        if (shown.size < s.picks.size) item { PlainButton("Show ${s.picks.size - shown.size} more songs") { all = true } }
    }
    swapping?.takeIf { it < s.picks.size }?.let { at ->
        val out = s.picks[at].track
        val swaps by produceState<List<SetBuilder.Pick>?>(null, at, s.picks) { value = maker.swapsFor(at) }
        GlassSheet(onClose = { swapping = null }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Swap ${displayTitle(out.title, out.artist)}", color = Glass.Text, fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                GlassIconButton("Close", size = 48.dp, onClick = { swapping = null }) { Icon(Icons.Filled.Close, null, tint = Glass.Text) }
            }
            val found = swaps
            if (found == null) CircularProgressIndicator(Modifier.size(28.dp).align(Alignment.CenterHorizontally), color = Glass.Ember)
            else if (found.isEmpty()) Text("No other song fits here.", color = Glass.Muted, fontSize = 15.sp)
            found?.forEach { p ->
                SongRow(p.track, covers[p.track.uri], artwork[p.track.uri], p.why) {
                    Box(
                        Modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).background(Glass.Fire)
                            .clickable(role = Role.Button, onClickLabel = "Use ${displayTitle(p.track.title, p.track.artist)}") { maker.replace(at, p.track); swapping = null }.padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Use", color = Glass.OnAccent, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
                }
            }
            if (s.picks.size > SetBuilder.MIN_SONGS) PlainButton("Just remove it") { maker.replace(at, null); swapping = null }
        }
    }
}

/** The set's name, numbers and the shape of its energy; a set shorter than asked says why. */
@Composable
internal fun Summary(s: BuildState.Ready) {
    val bpms = s.picks.map { it.track.bpm.roundToInt() }
    val minutes = s.picks.size * 60 / SetBuilder.SONGS_PER_HOUR
    val asked = s.ask.length
    val length = when {
        s.picks.size >= asked.songs - 1 -> asked.spoken
        minutes >= 60 -> "${minutes / 60} h ${minutes % 60} min"
        else -> "$minutes minutes"
    }
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), Glass.FillStrong).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column {
            Text(listOfNotNull(s.ask.genre, s.ask.language).joinToString(" · "), color = Glass.Text, fontSize = 26.sp, lineHeight = 31.sp, fontWeight = FontWeight.ExtraBold)
            Text("${songs(s.picks.size)} · $length · ${bpms.min()}–${bpms.max()} BPM", color = Glass.Muted, fontSize = 14.sp)
            if (s.picks.size < asked.songs - 1) Text("Only this many fit without a bad mix.", color = Glass.EmberText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
        }
        val many = s.picks.size > 30
        val peaks = s.picks.indices.count { i -> s.picks[i].part == SetPart.PEAK && (i == 0 || s.picks[i - 1].part != SetPart.PEAK) }
        Row(
            Modifier.fillMaxWidth().height(56.dp).semantics { contentDescription = "Energy: a calm start, $peaks ${if (peaks == 1) "peak" else "peaks"} and a big finish" },
            verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(if (many) 1.5.dp else 4.dp),
        ) {
            s.picks.forEach { p ->
                val big = p.part == SetPart.PEAK || p.part == SetPart.FINISH
                Box(Modifier.weight(1f).fillMaxHeight((0.2 + 0.8 * p.energy).toFloat()).clip(RoundedCornerShape(if (many) 1.5.dp else 4.dp)).background(if (big) Glass.Ember else Glass.Muted.copy(alpha = 0.6f)))
            }
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.SpaceBetween) {
            (if (peaks > 1) listOf("Warm up", "$peaks peaks", "Finish") else SetPart.entries.map { it.label }).forEach {
                Text(it, color = Glass.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** A song's cover: from the library, else the picture online. */
@Composable
internal fun SongCover(t: TrackInfo, url: String?, path: String?) {
    val shape = RoundedCornerShape(10.dp)
    val online = if (path == null) rememberRemoteImage(url) else null
    if (online != null) Image(online, null, contentScale = ContentScale.Crop, modifier = Modifier.size(48.dp).clip(shape))
    else Artwork(path, t.uri, t.title, Modifier.size(48.dp).clearAndSetSemantics {}, shape)
}

@Composable
private fun SongRow(t: TrackInfo, coverUrl: String?, coverPath: String?, sub: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SongCover(t, coverUrl, coverPath)
        Column(Modifier.weight(1f)) {
            Text(displayTitle(t.title, t.artist), color = Glass.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = Glass.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        action()
    }
}

@Composable
private fun PlainButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(48.dp).glass(RoundedCornerShape(24.dp), Glass.FillStrong).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Glass.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
}

private const val FIRST_SHOWN = 8
