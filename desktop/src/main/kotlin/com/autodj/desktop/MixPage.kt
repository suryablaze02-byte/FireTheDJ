package com.autodj.desktop

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autodj.analysis.Genres
import com.autodj.dj.CRATE_SEP
import com.autodj.dj.MixMode
import com.autodj.dj.SetEnergy
import com.autodj.dj.SetShape
import com.autodj.dj.Taste
import com.autodj.dj.stems.StemModel
import com.autodj.dj.stems.Stems
import com.autodj.model.TrackInfo
import com.autodj.stems.Gpu
import com.autodj.ui.WandGlyph
import com.autodj.ui.ALL
import com.autodj.ui.ALL_SOURCES
import com.autodj.ui.CoverFan
import com.autodj.ui.Glass
import com.autodj.ui.LIKED
import com.autodj.ui.LibraryItem
import com.autodj.ui.MusicFolder
import com.autodj.ui.PlayIcon
import com.autodj.ui.SetNumbers
import com.autodj.ui.coversFor
import com.autodj.ui.crateLabel
import com.autodj.ui.inCrate
import com.autodj.ui.songs

/** The Mix tab: your set and Start on the left, the crates to pick from on the right. */
@Composable
fun MixPage(
    library: List<LibraryItem>, artwork: Map<String, String>, folders: List<MusicFolder>,
    mode: MixMode, onMode: (MixMode) -> Unit, bangers: Boolean, onBangers: (Boolean) -> Unit,
    pickedSource: String, onSource: (String) -> Unit, pickedCrate: String?, onCrate: (String) -> Unit,
    several: Boolean, onSeveral: (Boolean) -> Unit,
    onAddMusic: () -> Unit, onUnsorted: () -> Unit, onSettings: () -> Unit, onBuildSet: () -> Unit, building: Boolean,
    onStart: (crate: String, source: String) -> Unit,
) {
    val folder = folders.firstOrNull { it.uri == pickedSource }
    val source = folder?.uri ?: ALL_SOURCES
    val ready = remember(library, folder) { (if (folder == null) library else library.filter { it.uri in folder.tracks }).mapNotNull { it.info } }
    val counts = ready.groupingBy { it.genreFamily }.eachCount()
    val crates = Genres.families.filter { (counts[it] ?: 0) > 0 && it != Genres.UNCLASSIFIED }.sortedByDescending { counts[it] ?: 0 }
    val unsorted = counts[Genres.UNCLASSIFIED] ?: 0
    val liked = ready.count { Taste.isLiked(it) }
    // As on the phone: a picked crate that's gone falls back to the biggest.
    val picks = pickedCrate?.split(CRATE_SEP).orEmpty()
    val picked = when {
        ALL in picks -> listOf(ALL)
        LIKED in picks && liked > 0 -> listOf(LIKED)
        else -> crates.filter { it in picks }.ifEmpty { listOf(crates.firstOrNull() ?: ALL) }
    }
    val crate = picked.joinToString(CRATE_SEP)
    fun tracksOf(c: String) = ready.filter { inCrate(it, c) }
    fun tap(c: String) {
        if (!several || c == ALL || c == LIKED) return onCrate(c)
        val others = picked - ALL - LIKED
        val next = if (c in others) others - c else others + c
        if (next.isNotEmpty()) onCrate(next.joinToString(CRATE_SEP))
    }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        val tracks = tracksOf(crate).let { if (bangers) SetShape.bangersOf(it) else it }
        SetPanel(if (tracks.isEmpty()) null else crateLabel(crate), tracks, artwork, mode, onMode, bangers, onBangers, building, onBuildSet, onSettings) { onStart(crate, source) }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Title("Crates", Modifier.weight(1f))
                if (crates.size > 1) Pill("Pick several", on = several) {
                    if (several) onCrate(picked.first())
                    onSeveral(!several)
                }
                var open by remember { mutableStateOf(false) }
                Box {
                    Pill(
                        if (folder == null) "All music · ${library.size}" else "${folder.name} · ${folder.tracks.size}", Modifier.widthIn(max = 240.dp), enabled = folders.isNotEmpty(),
                        icon = { if (folders.isNotEmpty()) Icon(Icons.Filled.KeyboardArrowDown, null, tint = Glass.Text, modifier = Modifier.size(18.dp)) },
                    ) { open = true }
                    DropdownMenu(open, { open = false }) {
                        DropdownMenuItem({ Text("All music · ${library.size}") }, { open = false; onSource(ALL_SOURCES) })
                        folders.forEach { f -> DropdownMenuItem({ Text("${f.name} · ${f.tracks.size}") }, { open = false; onSource(f.uri) }) }
                    }
                }
            }
            if (library.isEmpty()) NoMusic(onAddMusic)
            else BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                // Nine crates fill the page exactly; more scroll.
                val columns = if (maxWidth < 560.dp) 2 else 3
                val height = ((maxHeight - 28.dp) / 3).coerceAtLeast(168.dp)
                val scroll = rememberScrollState()
                val cells = buildList<@Composable (Modifier) -> Unit> {
                    if (liked > 0) add { CrateCard(LIKED, songs(liked), LIKED in picked, emptyList(), artwork, height, it, heart = true) { tap(LIKED) } }
                    add { CrateCard(crateLabel(ALL), songs(ready.size - unsorted), ALL in picked, coversFor(tracksOf(ALL), artwork), artwork, height, it) { tap(ALL) } }
                    crates.forEach { c -> add { CrateCard(c, songs(counts[c] ?: 0), c in picked, coversFor(tracksOf(c), artwork), artwork, height, it, choice = several) { tap(c) } } }
                    // Never mixed, since their genre isn't known: this opens them on Music instead.
                    if (unsorted > 0) add { m ->
                        CrateCard("Unsorted", "${songs(unsorted)} · left out of mixes", false, coversFor(ready.filter { it.genreFamily == Genres.UNCLASSIFIED }, artwork), artwork, height, m, onClick = onUnsorted)
                    }
                }
                Column(Modifier.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    cells.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            row.forEach { it(Modifier.weight(1f)) }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                if (scroll.maxValue > 0) VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().offset(x = 13.dp))
            }
        }
    }
}

@Composable
private fun NoMusic(onAddMusic: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(bottom = 60.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Line("No music yet", size = 22, weight = FontWeight.Bold)
        Text("Each song is analysed once, then sorted into crates here.", color = Ui.Muted, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp, bottom = 18.dp))
        Pill("Add music", onClick = onAddMusic)
    }
}

@Composable
private fun SetPanel(
    name: String?, tracks: List<TrackInfo>, artwork: Map<String, String>, mode: MixMode, onMode: (MixMode) -> Unit,
    bangers: Boolean, onBangers: (Boolean) -> Unit, building: Boolean, onBuildSet: () -> Unit, onSettings: () -> Unit, onStart: () -> Unit,
) {
    Column(Modifier.width(372.dp).fillMaxHeight().panel(RoundedCornerShape(26.dp)).padding(22.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row {
                Column(Modifier.weight(1f)) {
                    Line("Your set", color = Ui.Ember, size = 13, weight = FontWeight.Bold)
                    Text(name ?: "Pick a crate", color = Glass.Text, fontSize = 26.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp))
                }
                if (tracks.isNotEmpty()) CoverFan(coversFor(tracks, artwork), artwork, 46.dp, Modifier.padding(start = 8.dp))
            }
            if (name != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val n = remember(tracks) { SetNumbers(tracks) }
                listOf("${n.songs}" to "songs", n.length to "of music", n.bpm to "BPM").forEach { (value, what) ->
                    Column { Line(value, size = 21, weight = FontWeight.Bold); Line(what, color = Ui.Muted, size = 13) }
                }
            }
            Segments(MixMode.entries, mode, { it.label }, onMode)
            Text(
                if (mode == MixMode.TRICKSTER) "A trick about every 30 seconds: drops, rolls, tape stops and key lifts." else "Long blends and bass swaps, with no tricks inside the songs.",
                color = Ui.Muted, fontSize = 15.sp, lineHeight = 20.sp,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Line(SetEnergy.BANGERS.label, weight = FontWeight.Bold)
                    Line(SetEnergy.BANGERS.hint, color = Ui.Muted, size = 13)
                }
                Toggle(SetEnergy.BANGERS.label, bangers, onBangers)
            }
            BuildSetRow(building, onBuildSet)
            StemsNote(onSettings)
        }
        FireButton(if (name != null) "Start mix" else "Pick a crate to mix", Modifier.fillMaxWidth(), name != null, { if (name != null) PlayIcon(it, Modifier.size(18.dp)) }, onStart)
    }
}

/** The way in to Build me a set. The phone's glass card casts its shadow inside itself on a panel, so this one is flat. */
@Composable
private fun BuildSetRow(building: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Ui.Strong).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).background(Glass.Ember, RoundedCornerShape(12.dp)), Alignment.Center) { WandGlyph(Glass.OnAccent) }
        Box(Modifier.weight(1f)) { Line(if (building) "Building your set…" else "Build me a set", size = 18, weight = FontWeight.Bold) }
        Icon(Icons.Filled.KeyboardArrowRight, null, tint = Ui.Muted)
    }
}

/** Whether mixes will have stems, and why not; a click opens the settings for it. */
@Composable
private fun StemsNote(onSettings: () -> Unit) {
    val model by StemModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { StemModel.refresh(App) }
    val (title, detail) = when {
        !Gpu.fits -> "Stems off" to "They need a stronger graphics card"
        model is StemModel.State.Downloading -> "Getting full stems" to "Ready in a few minutes"
        model != StemModel.State.Ready -> "Full stems aren't set up" to "Get them in Settings"
        Stems.isOn(App) -> "Full stems on" to "Running on your ${Gpu.label}"
        else -> "Stems off" to "Turn them on in Settings"
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Ui.Strong).clickable(role = Role.Button, onClickLabel = "Stem settings", onClick = onSettings).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LineIcon(Icons24.chip, 22.dp, Ui.Ember)
        Column { Line(title, weight = FontWeight.Bold); Line(detail, color = Ui.Muted, size = 13) }
    }
}

@Composable
private fun CrateCard(
    name: String, sub: String, selected: Boolean, covers: List<TrackInfo>, artwork: Map<String, String>, height: Dp, modifier: Modifier,
    choice: Boolean = false, heart: Boolean = false, onClick: () -> Unit,
) {
    Box(
        modifier.height(height).panel(RoundedCornerShape(24.dp), Ui.Fill, if (selected) Glass.Ember else Ui.Edge, if (selected) 2.dp else 1.dp)
            .selectable(selected, role = if (choice) Role.Checkbox else Role.RadioButton, onClick = onClick).padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        if (heart) Box(Modifier.size(54.dp).background(Glass.Ember, RoundedCornerShape(12.dp)), Alignment.Center) { Icon(Icons.Filled.Favorite, null, tint = Glass.OnAccent, modifier = Modifier.size(28.dp)) }
        else CoverFan(covers, artwork, 54.dp)
        if (selected) Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-2).dp).size(30.dp).background(Glass.Ember, CircleShape), Alignment.Center) {
            Icon(Icons.Filled.Check, null, tint = Glass.OnAccent, modifier = Modifier.size(18.dp))
        } else if (choice) Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-2).dp).size(30.dp).border(2.dp, Ui.Muted, CircleShape))
        Column(Modifier.align(Alignment.BottomStart)) {
            Line(name, size = 18, weight = FontWeight.Bold)
            Line(sub, color = Ui.Muted, size = 14)
        }
    }
}
