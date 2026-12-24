package com.autodj.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autodj.analysis.AnalysisJobs
import com.autodj.analysis.Genres
import com.autodj.analysis.Camelot
import com.autodj.ui.AnalysisStatus
import com.autodj.ui.Artwork
import com.autodj.ui.Dj
import com.autodj.ui.Glass
import com.autodj.ui.ImportDialog
import com.autodj.ui.ImportState
import com.autodj.ui.LibraryItem
import com.autodj.ui.LocalGlassDark
import com.autodj.ui.MusicFolder
import com.autodj.ui.displayTitle
import com.autodj.ui.formatTime
import com.autodj.ui.songs
import kotlin.math.roundToInt

/** The Music tab: ways to add music, then every song in a table. */
@Composable
fun MusicPage(
    library: List<LibraryItem>, artwork: Map<String, String>, folders: List<MusicFolder>, playing: String?,
    /** Which songs show: a source's uri, [Genres.UNCLASSIFIED], or null for all. */
    only: String?, onOnly: (String?) -> Unit,
    onAddFolder: () -> Unit, onStream: () -> Unit, onStats: () -> Unit,
    importState: ImportState, onImport: (String) -> Unit, onImportClosed: () -> Unit,
    onRemoveFolder: (String) -> Unit, onRemove: (String) -> Unit,
) {
    var pasting by remember { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    val progress by AnalysisJobs.progress.collectAsStateWithLifecycle()
    if (pasting) ImportDialog(youTube = false, importState, onImport) { pasting = false; onImportClosed() }

    val folder = folders.firstOrNull { it.uri == only }
    val unsorted = only == Genres.UNCLASSIFIED
    val shown = remember(library, folder, unsorted, search) {
        library.filter { item ->
            (folder == null || item.uri in folder.tracks) && (!unsorted || item.info?.genreFamily == Genres.UNCLASSIFIED) &&
                (search.isBlank() || search.trim().split(" ").all { word ->
                    listOf(item.info?.title ?: item.name, item.info?.artist, item.info?.genre, item.info?.genreFamily, item.language).any { it?.contains(word, ignoreCase = true) == true }
                })
        }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Title("Music", Modifier.weight(1f))
            Pill("Your stats", onClick = onStats)
            SearchField(search, "Search ${songs(library.size)}") { search = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val dark = LocalGlassDark.current
            AddCard(Icons24.folder, Ui.Ember, "Add a folder", "Or drop songs anywhere in this window", onAddFolder)
            AddCard(Icons24.stream, if (dark) Color(0xFFFF7A6E) else Color(0xFFC93A2E), "Stream", "YouTube Music and free libraries", onStream)
            AddCard(Icons24.link, if (dark) Ui.DeckB else Color(0xFF1F6FC4), "Paste a link", "A playlist, album or song") {
                if (importState != ImportState.Working) onImportClosed()
                pasting = true
            }
        }
        if (progress.busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Line("Analysing ${minOf(progress.done + 1, progress.total)} of ${songs(progress.total)}", size = 14, weight = FontWeight.SemiBold)
            Box(Modifier.weight(1f).height(6.dp).background(Ui.Strong, CircleShape)) {
                Box(Modifier.fillMaxWidth(progress.done / progress.total.coerceAtLeast(1).toFloat()).height(6.dp).background(Glass.Ember, CircleShape))
            }
            if (library.any { it.info != null }) Line("You can start a mix now", color = Ui.Muted, size = 14)
        }
        if (folders.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("All songs", on = folder == null && !unsorted, height = 36.dp) { onOnly(null) }
            if (unsorted) Pill("Unsorted", on = true, height = 36.dp) { onOnly(null) }
            folders.forEach { f -> SourceChip(f, f == folder, { onOnly(if (f == folder) null else f.uri) }) { if (f == folder) onOnly(null); onRemoveFolder(f.uri) } }
        }
        Table(shown, library.isEmpty(), artwork, playing, onRemove)
    }
}

@Composable
private fun SearchField(text: String, hint: String, onText: (String) -> Unit) {
    Row(Modifier.size(300.dp, 44.dp).panel(CircleShape).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LineIcon(Icons24.search, 18.dp, Ui.Muted)
        BasicTextField(text, onText, Modifier.weight(1f), singleLine = true, textStyle = LocalTextStyle.current.copy(color = Glass.Text, fontSize = 15.sp), cursorBrush = SolidColor(Glass.Ember)) { field ->
            Box { if (text.isEmpty()) Line(hint, color = Ui.Muted); field() }
        }
    }
}

@Composable
private fun RowScope.AddCard(icon: ImageVector, tint: Color, title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.weight(1f).height(76.dp).panel(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LineIcon(icon, 28.dp, tint)
        Column { Line(title, size = 16, weight = FontWeight.Bold); Line(detail, color = Ui.Muted, size = 13) }
    }
}

/** A folder or playlist: a click shows only its songs, a right click can remove it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SourceChip(f: MusicFolder, on: Boolean, onPick: () -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.onClick(matcher = PointerMatcher.mouse(PointerButton.Secondary)) { menu = true }) {
        Pill("${f.name} · ${f.tracks.size}", Modifier.widthIn(max = 260.dp), on, height = 36.dp, onClick = onPick)
        DropdownMenu(menu, { menu = false }) { DropdownMenuItem({ Text("Remove from FireTheDJ") }, { menu = false; onRemove() }) }
    }
}

@Composable
private fun Cells(modifier: Modifier, cover: @Composable () -> Unit, song: @Composable (Modifier) -> Unit, rest: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.width(44.dp)) { cover() }
        song(Modifier.weight(2.2f))
        rest()
    }
}

@Composable
private fun Table(items: List<LibraryItem>, empty: Boolean, artwork: Map<String, String>, playing: String?, onRemove: (String) -> Unit) {
    Column(Modifier.fillMaxSize().panel(RoundedCornerShape(26.dp))) {
        @Composable fun Head(t: String, m: Modifier, right: Boolean = false) = Line(t, m, Ui.Muted, 13, FontWeight.SemiBold, if (right) TextAlign.End else null)
        Cells(Modifier.height(38.dp), {}, { Head("Song", it) }) {
            Head("Artist", Modifier.weight(1.8f))
            Head("Genre", Modifier.weight(1.2f))
            Head("Language", Modifier.width(86.dp))
            Head("Key", Modifier.width(60.dp))
            Head("BPM", Modifier.width(60.dp), right = true)
            Head("Length", Modifier.width(56.dp), right = true)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ui.Edge))
        if (items.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) {
            Line(if (empty) "Add music above. Each song is analysed once for its beat, key and genre." else "No songs match", color = Ui.Muted)
        } else Box(Modifier.fillMaxSize()) {
            val list = rememberLazyListState()
            LazyColumn(Modifier.fillMaxSize(), list) {
                items(items, key = { it.uri }) { SongRow(it, artwork[it.uri], it.uri == playing, onRemove) }
            }
            VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 8.dp, horizontal = 4.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongRow(item: LibraryItem, art: String?, playing: Boolean, onRemove: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val t = item.info
    Box(Modifier.background(if (playing || menu) Ui.Strong else Color.Transparent).onClick(matcher = PointerMatcher.mouse(PointerButton.Secondary)) { menu = true }) {
        Cells(
            Modifier.height(54.dp),
            { if (t != null) Artwork(art, t.uri, t.title, Modifier.size(40.dp), RoundedCornerShape(10.dp)) else Spacer(Modifier.size(40.dp).background(Ui.Strong, RoundedCornerShape(10.dp))) },
            { Line(t?.let { i -> displayTitle(i.title, i.artist) } ?: item.name, it, weight = FontWeight.Bold) },
        ) {
            if (t == null) Line(
                when (item.status) {
                    AnalysisStatus.FAILED -> "Couldn't analyse: ${item.error}"
                    AnalysisStatus.ANALYZING -> "Analysing beats, key and genre…"
                    else -> "Waiting to analyse"
                }, Modifier.weight(3f), if (item.status == AnalysisStatus.FAILED) Dj.Warn else Ui.Muted,
            ) else {
                Line(t.artist, Modifier.weight(1.8f), Ui.Muted)
                Line(if (t.genreFamily == Genres.UNCLASSIFIED) "Unsorted" else t.genreFamily, Modifier.weight(1.2f), Ui.Muted)
                Line(item.language.orEmpty(), Modifier.width(86.dp), Ui.Muted)
                Line(Camelot.code(t.keyPc, t.keyMinor), Modifier.width(60.dp))
                Line("${t.bpm.roundToInt()}", Modifier.width(60.dp), align = TextAlign.End)
                Line(formatTime(t.durationSec), Modifier.width(56.dp), Ui.Muted, align = TextAlign.End)
            }
        }
        DropdownMenu(menu, { menu = false }) { DropdownMenuItem({ Text("Remove from library") }, { menu = false; onRemove(item.uri) }) }
    }
}
