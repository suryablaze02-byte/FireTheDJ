package com.autodj.desktop

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autodj.analysis.AnalysisJobs
import com.autodj.dj.Taste
import com.autodj.dj.stems.StemModel
import com.autodj.dj.stems.Stems
import com.autodj.stems.Gpu
import com.autodj.ui.AboutRow
import com.autodj.ui.Appearance
import com.autodj.ui.AutoCheckRow
import com.autodj.ui.DarkGround
import com.autodj.ui.Dj
import com.autodj.ui.Glass
import com.autodj.ui.LightGround
import com.autodj.ui.SupportSheet
import com.autodj.ui.UpdateCard
import com.autodj.ui.WhatsNew
import com.autodj.ui.YourTaste
import com.autodj.ui.songs
import com.autodj.update.UpdateState
import com.autodj.update.Updates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Settings, in two columns. */
@Composable
fun SettingsPage(songCount: Int, onBack: () -> Unit, onEditTaste: () -> Unit, onUnhide: (Taste.Song) -> Unit, onClear: () -> Unit) {
    BackHandler(onBack = onBack)
    var support by remember { mutableStateOf(false) }
    if (support) SupportSheet { support = false }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Title("Settings")
        Row(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Section("Mixing and stems") { StemRows() }
                Section("Appearance") { Themes() }
                Column { YourTaste(onEditTaste, onUnhide) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Section("Sound") {
                    Setting("Play through", if (Prefs.output.isEmpty()) "Whatever Windows is using" else "Only this one, while it's plugged in") { Outputs() }
                    Setting("Match song loudness", "Quiet and loud songs play at the same level", last = true) { Toggle("Match song loudness", Prefs.matchLoudness) { Prefs.matchLoudness = it } }
                }
                Section("This PC") { PcRows(songCount, onClear) }
                Section("Keyboard") { Keys() }
                UpdateRows()
                Section("About") {
                    Setting("Support FireTheDJ", "It keeps the app free") { Action("Open") { support = true } }
                    AboutRow("Source code on GitHub", "›") { open("https://github.com/suryablaze02-byte/FireTheDJ") }
                    AboutRow("License", "GPL-3.0", null)
                    AboutRow("Non-music skips", "SponsorBlock ›") { open("https://sponsor.ajay.app") }
                    AboutRow("Version", Updates.current, null)
                }
            }
        }
    }
}

private fun open(url: String) { runCatching { App.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

@Composable
private fun Section(heading: String, content: @Composable ColumnScope.() -> Unit) = Column {
    Line(heading, Modifier.padding(start = 4.dp, bottom = 8.dp), Ui.Muted, 15, FontWeight.SemiBold)
    Column(Modifier.fillMaxWidth().panel(RoundedCornerShape(26.dp)).padding(horizontal = 20.dp, vertical = 4.dp), content = content)
}

@Composable
private fun Setting(title: String, detail: String, last: Boolean = false, end: @Composable () -> Unit) = Column {
    Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) {
            Line(title, weight = FontWeight.Bold)
            Text(detail, color = Ui.Muted, fontSize = 14.sp, lineHeight = 19.sp)
        }
        end()
    }
    if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(Ui.Edge))
}

@Composable
private fun Action(label: String, color: Color = Ui.Ember, onClick: () -> Unit) =
    Line(label, Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp), color, weight = FontWeight.SemiBold)

internal val SIZE = "${(StemModel.SIZE / 1_048_576.0).roundToInt()} MB"

@Composable
private fun StemRows() {
    if (!Gpu.fits) return Setting("Full stem separation", Gpu.why, last = true) {}
    val state by StemModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { StemModel.refresh(App) }
    var on by remember { mutableStateOf(Stems.isOn(App)) }
    var tricks by remember { mutableStateOf(Stems.tricksOn(App)) }
    var sure by remember { mutableStateOf(false) }
    // A finished download turns stems on: it was asked for.
    LaunchedEffect(state) { on = Stems.isOn(App) }
    if (sure) Confirm("Delete the stem model?", "Mixes go back to EQ until you download its $SIZE again.", "Delete", { sure = false }) { StemModel.delete(App); on = false }
    val have = state == StemModel.State.Ready
    if (have) {
        Setting("Full stem separation", "Drums, bass, vocals and the rest, with the full model") { Toggle("Full stem separation", on) { on = it; Stems.setOn(App, it) } }
        if (on) Setting("Stems for tricks", "Bass-kill drops and word loops use stems too") { Toggle("Stems for tricks", tricks) { tricks = it; Stems.setTricksOn(App, it) } }
    }
    Setting("Runs on", if (Prefs.stemSpeed > 0) "Separates ${"%.1f".format(Prefs.stemSpeed)}× as fast as the music plays" else "Its speed shows here after the first mix") { Line(Gpu.label, color = Ui.Ember, weight = FontWeight.SemiBold) }
    if (have) Setting("Close the stem engine when idle", "Gives its memory back to Windows after 5 minutes") { Toggle("Close the stem engine when idle", Prefs.closeStemsWhenIdle) { Prefs.closeStemsWhenIdle = it } }
    when (val s = state) {
        StemModel.State.Ready -> Setting("Stem model", "$SIZE on disk", last = true) { Action("Delete") { sure = true } }
        is StemModel.State.Downloading -> Setting("Stem model", "Downloading: ${s.bytes / 1_048_576} of $SIZE", last = true) { Action("Cancel") { StemModel.cancel() } }
        is StemModel.State.Failed -> Setting("Stem model", "Download failed: ${s.reason}", last = true) { Action("Try again") { StemModel.download(App) } }
        StemModel.State.Absent -> Setting("Stem model", "Splits songs into drums, bass, vocals and the rest", last = true) { Action("Download $SIZE") { StemModel.download(App) } }
    }
}

@Composable
private fun Themes() {
    val picked = if (Appearance.matchPhone) 0 else if (Appearance.light) 1 else 2
    Row(Modifier.padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf("Windows", "Light", "Dark").forEachIndexed { i, name ->
            val on = i == picked
            Column(
                Modifier.weight(1f).height(84.dp).panel(RoundedCornerShape(18.dp), if (on) Ui.Picked else Color.Transparent, if (on) Glass.Ember else Ui.Edge, if (on) 2.dp else 1.dp)
                    .selectable(on, role = Role.RadioButton) {
                        Appearance.setMatchPhone(App, i == 0)
                        if (i > 0) Appearance.setLight(App, i == 1)
                    },
                Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
            ) {
                val shape = RoundedCornerShape(8.dp)
                Row(Modifier.size(52.dp, 30.dp).clip(shape).border(1.dp, Color(0xFF8A8A90), shape)) {
                    if (i != 2) Box(Modifier.weight(1f).fillMaxHeight().background(LightGround))
                    if (i != 1) Box(Modifier.weight(1f).fillMaxHeight().background(DarkGround))
                }
                Line(name, weight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun Outputs() {
    var open by remember { mutableStateOf(false) }
    Box {
        Action(Prefs.output.ifEmpty { "Windows default" }.let { if (it.length > 26) it.take(25) + "…" else it }) { open = true }
        DropdownMenu(open, { open = false }) {
            val found by produceState(emptyList<String>()) { value = withContext(Dispatchers.IO) { Mixer.outputs() } }
            DropdownMenuItem({ Text("Windows default") }, { open = false; Prefs.output = "" })
            found.forEach { DropdownMenuItem({ Text(it, Modifier.widthIn(max = 380.dp)) }, { open = false; Prefs.output = it }) }
        }
    }
}

@Composable
private fun PcRows(songCount: Int, onClear: () -> Unit) {
    val analysis by AnalysisJobs.settings.collectAsStateWithLifecycle()
    var sure by remember { mutableStateOf(false) }
    if (sure) Confirm("Clear the library?", "Removes ${songs(songCount)} and every playlist from FireTheDJ, and stops any set. Your music files are not touched.", "Clear library", { sure = false }, onClear)
    Setting("Analyse songs in the background", if (analysis.background) "Slows down while a set plays" else "Waits while a set plays") { Toggle("Analyse songs in the background", analysis.background) { AnalysisJobs.setBackground(it) } }
    Setting("Songs at once", if (analysis.songsAtOnce == 0) "Picked for this PC: ${AnalysisJobs.autoSongsAtOnce}" else "Fewer leaves more for your other apps") {
        Action(if (analysis.songsAtOnce == 0) "Auto" else "${analysis.songsAtOnce}") { AnalysisJobs.setSongsAtOnce((analysis.songsAtOnce + 1) % (AnalysisJobs.MAX_AT_ONCE + 1)) }
    }
    Setting("Keep playing when the window closes", "Stays by the clock until you quit") { Toggle("Keep playing when the window closes", Prefs.keepPlaying) { Prefs.keepPlaying = it } }
    Setting("Pause visualizers when minimised", "Uses less power") { Toggle("Pause visualizers when minimised", Prefs.restWhenMinimised) { Prefs.restWhenMinimised = it } }
    Setting("Library", songs(songCount), last = true) { if (songCount > 0) Action("Clear", Dj.Warn) { sure = true } }
}

@Composable
private fun Keys() = Column(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
    listOf(listOf("Play or pause" to "Space", "Skip song" to "N"), listOf("Effects" to "E", "Full screen" to "F11")).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            row.forEach { (what, key) ->
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Line(what, Modifier.weight(1f))
                    Line(key, Modifier.background(Ui.Strong, RoundedCornerShape(8.dp)).border(1.dp, Ui.Edge, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp), size = 13, weight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun UpdateRows() {
    val state by Updates.state.collectAsStateWithLifecycle()
    val checked by Updates.lastChecked.collectAsStateWithLifecycle()
    var auto by remember { mutableStateOf(Updates.autoCheckEnabled(App)) }
    LaunchedEffect(Unit) { if (state == UpdateState.Idle) Updates.check(App) }
    Column {
        Line("Updates", Modifier.padding(start = 4.dp, bottom = 8.dp), Ui.Muted, 15, FontWeight.SemiBold)
        UpdateCard(state, checked)
        Column(Modifier.padding(top = 10.dp).fillMaxWidth().panel(RoundedCornerShape(20.dp))) { AutoCheckRow(auto) { auto = it; Updates.setAutoCheck(App, it) } }
        WhatsNew()
    }
}

@Composable
private fun Confirm(title: String, text: String, yes: String, onClose: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onClose, title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton({ onClose(); onYes() }) { Text(yes, color = Dj.Warn) } },
    dismissButton = { TextButton(onClose) { Text("Cancel") } },
)
