package com.autodj.lab

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.autodj.dj.CrateLibrary
import com.autodj.dj.EngineHolder
import com.autodj.dj.Gate
import com.autodj.dj.MixMode
import com.autodj.dj.Moves
import com.autodj.dj.Recipe
import com.autodj.dj.stems.StemJobs
import com.autodj.dj.stems.StemWindows
import com.autodj.dj.stems.Stems
import com.autodj.lyrics.LyricsStore
import com.autodj.model.TrackInfo
import com.autodj.ui.DarkGlass
import com.autodj.ui.Glass
import com.autodj.ui.glass
import com.autodj.ui.remoteFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil
import kotlin.math.max

/** DJ Lab: plays one move at a time, on chosen songs, as often as wanted. Debug builds only. */
@UnstableApi
class LabActivity : ComponentActivity() {
    private val lab by viewModels<LabModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { DarkGlass { LabScreen(lab, onExit = ::finish) } }
    }

    // Leaving the Lab in any way ends what it plays: nothing carries on behind the app.
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) lab.stop()
    }
}

@UnstableApi
class LabModel(app: Application) : AndroidViewModel(app) {
    private val engine = EngineHolder.get(app)
    private val loops = LabLoops(File(app.cacheDir, "lab"))
    private val madeA = loops.a()
    private val madeB = loops.b()

    var songs by mutableStateOf(listOf(madeA.track, madeB.track)); private set
    var a by mutableStateOf(madeA.track); private set
    var b by mutableStateOf(madeB.track); private set
    var move by mutableStateOf<LabMove>(LabMove.Mix(Recipe.VOCAL_TEASE)); private set
    var mode by mutableStateOf(MixMode.TRICKSTER); private set
    var seed by mutableStateOf(1); private set
    var ignoreGates by mutableStateOf(false); private set
    var bypass by mutableStateOf(false); private set
    var loop by mutableStateOf(true)
    var cutOn by mutableStateOf(Moves.oneBeatCut); private set
    var teaseOn by mutableStateOf(Moves.vocalTease); private set

    var moment by mutableStateOf<LabMoment?>(null); private set
    var gates by mutableStateOf<List<Gate>>(emptyList()); private set
    var playing by mutableStateOf(false); private set
    var status by mutableStateOf("Making the loops…"); private set
    var ready by mutableStateOf(false); private set
    val log = mutableStateListOf<String>()

    private var pass = 0
    private var watch: Job? = null
    private var work: Job? = null

    init {
        LyricsStore.init(app)
        // A set playing in the app would share the decks.
        engine.stop()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { loops.make() }
            val mine = withContext(Dispatchers.IO) { CrateLibrary(app).crates().firstOrNull { it.family == null }?.tracks.orEmpty() }
            songs = listOf(madeA.track, madeB.track) + mine.sortedBy { it.title.lowercase() }
            ready = true
            plan()
        }
    }

    private fun lyrics(t: TrackInfo) = when (t.uri) {
        madeA.track.uri -> madeA.lyrics
        madeB.track.uri -> madeB.lyrics
        else -> LyricsStore.get(t)
    }

    private fun ask() = LabAsk(move, mode, seed, ignoreGates, bypass)

    /** Works out the moment afresh; anything playing stops, since it no longer matches the screen. */
    private fun plan(keepPlaying: Boolean = false) {
        val was = playing && keepPlaying
        halt()
        work?.cancel()
        val (ask, a, b) = Triple(ask(), a, b)
        work = viewModelScope.launch {
            val r = withContext(Dispatchers.Default) { runCatching { LabPlan.prepare(ask, a, b.takeIf { ask.move.needsB }, ::lyrics) } }
            r.onFailure { status = "Planning failed: $it"; moment = null; gates = emptyList(); note(status) }
            r.onSuccess {
                moment = it.moment
                gates = it.gates
                status = it.moment?.let { m -> listOfNotNull(m.transition?.description ?: "One-beat cut", m.note).joinToString(" · ") }
                    ?: "Won't play: ${it.gates.filter { g -> !g.ok }.joinToString { g -> g.name }}"
                note("${ask.move.label} · ${ask.mode.name} · seed ${ask.seed} · ${a.title}${if (ask.move.needsB) " → ${b.title}" else ""}")
                it.gates.forEach { g -> note("  $g") }
                note("  = $status")
                if (was && it.moment != null) play()
            }
        }
    }

    fun pick(m: LabMove) { move = m; plan() }
    fun pickMode(m: MixMode) { mode = m; plan() }
    fun pickA(t: TrackInfo) { a = t; plan() }
    fun pickB(t: TrackInfo) { b = t; plan() }
    fun useLoops() { a = madeA.track; b = madeB.track; plan() }
    fun nextSeed() { seed++; plan() }
    fun toggleGates() { ignoreGates = !ignoreGates; plan() }

    /** With and without the move, from the same place, without stopping to ask again. */
    fun toggleBypass() { bypass = !bypass; plan(keepPlaying = true) }

    fun toggleCut() { Moves.oneBeatCut = !Moves.oneBeatCut; cutOn = Moves.oneBeatCut; plan() }
    fun toggleTease() { Moves.vocalTease = !Moves.vocalTease; teaseOn = Moves.vocalTease; plan() }

    /** Songs of the listener's own that the move works on. */
    fun find() {
        halt()
        work?.cancel()
        val ask = ask()
        val pool = songs.filter { it.uri != madeA.track.uri && it.uri != madeB.track.uri }
        status = "Looking through ${pool.size} songs…"
        work = viewModelScope.launch {
            val until = System.currentTimeMillis() + 20_000
            val found = withContext(Dispatchers.Default) { LabPlan.find(ask, pool, ::lyrics) { !isActive || System.currentTimeMillis() > until } }
            if (found == null) { status = "None of your songs fit this move"; note(status); return@launch }
            a = found.first
            found.second?.let { b = it }
            plan()
        }
    }

    fun play(fromSec: Double? = null) {
        val m = moment ?: return
        pass++
        playing = true
        val from = fromSec ?: m.fromSec
        note("▶ pass $pass from ${sec(from)}, trigger ${sec(m.triggerSec)}" + if (stemsReady(m)) ", stems ready" else "")
        engine.rehearse(m.a, m.performance, from, m.b, m.transition, "Lab", mode)
        watch?.cancel()
        watch = viewModelScope.launch {
            var last = from
            while (isActive) {
                delay(15)
                val now = position() ?: continue
                for (x in m.bars) {
                    if (x.from > last && x.from <= now) note("  ${beats(m, x.from)} ${x.deck} ${x.label} on")
                    if (x.to > last && x.to <= now) note("  ${beats(m, x.to)} ${x.deck} ${x.label} off")
                }
                m.transition?.let {
                    if (it.exitSec > last && it.exitSec <= now) note("  ${beats(m, it.exitSec)} B in")
                    // The decks' distance is only measured once both are heard.
                    val measured = it.exitSec + m.a.beatSec
                    if (it.beatmatched && measured > last && measured <= now) note("  ${beats(m, measured)} decks ${"%+.0f".format(phaseMs())} ms apart")
                }
                last = max(last, now)
                if (now >= m.endSec || !engine.state.value.running && engine.state.value.current == null && now > m.triggerSec) break
            }
            if (loop) play() else halt()
        }
    }

    fun jump() { moment?.let { play(it.triggerSec - it.a.barSec) } }

    fun stop() = halt()

    private fun halt() {
        watch?.cancel()
        watch = null
        if (playing) engine.stop()
        playing = false
    }

    /** Where it is, in A's seconds, whichever deck leads; null until the sound starts. */
    fun position(): Double? {
        val m = moment ?: return null
        val uri = engine.state.value.current?.uri ?: return null
        return if (m.b != null && uri == m.b.uri) m.aTimeOf(engine.positionSec) else engine.positionSec
    }

    fun phaseMs() = engine.state.value.phaseErrMs

    /** The stretches a move needs the voice of, separated beforehand so the first pass already has them. */
    fun separate() {
        val m = moment ?: return
        val app = getApplication<Application>()
        val spans = spans(m)
        note("separating ${spans.size} stretch${if (spans.size == 1) "" else "es"}")
        spans.forEach { (t, from, to) -> StemJobs.request(app, t.uri, t.title, from, to, 600.0) }
        status = "Separating the voice…"
        viewModelScope.launch {
            val until = System.currentTimeMillis() + 180_000
            while (isActive && moment === m && !stemsReady(m) && System.currentTimeMillis() < until) delay(500)
            if (moment === m) status = if (stemsReady(m)) "Voice separated: plays from stems now" else "Not separated: plays the middle of the sound instead"
            note(status)
        }
    }

    fun canSeparate() = Stems.active(getApplication()) && moment?.transition != null && a.uri != madeA.track.uri && b.uri != madeB.track.uri

    private fun spans(m: LabMoment): List<Triple<TrackInfo, Double, Double>> {
        val t = m.transition ?: return emptyList()
        // From just before the run-up, so the deck lines them up before the move begins.
        return listOf(
            Triple(m.a, max(0.0, m.fromSec - 0.5), t.handoverSec + 1.0),
            Triple(m.b!!, max(0.0, t.entrySec - 1.0), t.entrySec + t.handoverSec - t.exitSec + 8.0),
        ).map { (s, from, to) -> Triple(s, from, minOf(to, from + StemJobs.MAX_SEC)) }
    }

    private fun stemsReady(m: LabMoment) = m.transition != null && spans(m).all { (t, from, to) -> StemWindows.has(t.uri, from, to) }

    private fun note(s: String) {
        log += s
        while (log.size > 400) log.removeAt(0)
    }

    private fun sec(s: Double) = "%d:%05.2f".format((s / 60).toInt(), s % 60)
    private fun beats(m: LabMoment, s: Double) = "%+.2f beats".format((s - m.triggerSec) / m.a.beatSec)

    fun report() = log.joinToString("\n")

    override fun onCleared() {
        halt()
        Moves.oneBeatCut = true
        Moves.vocalTease = true
        loops.delete()
    }
}

private enum class Picking { NONE, MOVE, A, B }

@UnstableApi
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LabScreen(lab: LabModel, onExit: () -> Unit) {
    var picking by remember { mutableStateOf(Picking.NONE) }
    val context = LocalContext.current
    Box(Modifier.fillMaxSize().background(Color(0xFF0E0E11)).systemBarsPadding(), contentAlignment = Alignment.TopCenter) {
        if (picking != Picking.NONE) {
            BackHandler { picking = Picking.NONE }
            when (picking) {
                Picking.MOVE -> Picker("Which move?", LabMove.ALL, { it.label }, { picking = Picking.NONE }) { lab.pick(it); picking = Picking.NONE }
                else -> Picker(if (picking == Picking.A) "Song A, playing" else "Song B, coming in", lab.songs, { "${it.title} · ${it.artist} · ${"%.0f".format(it.bpm)} BPM" }, { picking = Picking.NONE }) {
                    if (picking == Picking.A) lab.pickA(it) else lab.pickB(it)
                    picking = Picking.NONE
                }
            }
            return@Box
        }
        Column(
            Modifier.widthIn(max = 900.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("DJ Lab", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black)
                    Text("Debug build only", color = Glass.Muted, fontSize = 13.sp)
                }
                Btn("Exit", onClick = onExit)
            }
            Btn("Move: ${lab.move.label}", Modifier.fillMaxWidth()) { picking = Picking.MOVE }
            Btn("A: ${lab.a.title}", Modifier.fillMaxWidth()) { picking = Picking.A }
            if (lab.move.needsB) Btn("B: ${lab.b.title}", Modifier.fillMaxWidth()) { picking = Picking.B }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("Find songs that fit", enabled = lab.ready, onClick = lab::find)
                Btn("Test loops", onClick = lab::useLoops)
                MixMode.entries.forEach { m -> Btn(m.name.lowercase().replaceFirstChar { it.uppercase() }, on = lab.mode == m) { lab.pickMode(m) } }
            }
            Text(lab.status, color = Color.White, fontSize = 16.sp, lineHeight = 21.sp)
            Timeline(lab)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val can = lab.ready && lab.moment != null
                Btn(if (lab.playing) "Stop" else "Play", enabled = can, on = true) { if (lab.playing) lab.stop() else lab.play() }
                Btn("Jump to the move", enabled = can, onClick = lab::jump)
                Btn("Bypass (hear it without)", on = lab.bypass, onClick = lab::toggleBypass)
                Btn("Loop", on = lab.loop) { lab.loop = !lab.loop }
                Btn("Seed ${lab.seed}: next", onClick = lab::nextSeed)
                if (lab.canSeparate()) Btn("Separate the voice first", onClick = lab::separate)
            }
            Head("Conditions")
            if (lab.gates.isEmpty()) Text("None for this move", color = Glass.Muted, fontSize = 14.sp)
            lab.gates.forEach { Text("$it", color = if (it.ok) Color(0xFF9BE7A8) else Color(0xFFFF9C85), fontSize = 14.sp, lineHeight = 19.sp) }
            Head("Switches")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("One-beat cut ${if (lab.cutOn) "on" else "off"}", on = lab.cutOn, onClick = lab::toggleCut)
                Btn("Vocal tease ${if (lab.teaseOn) "on" else "off"}", on = lab.teaseOn, onClick = lab::toggleTease)
                Btn("Ignore conditions (unsafe) ${if (lab.ignoreGates) "on" else "off"}", on = lab.ignoreGates, onClick = lab::toggleGates)
            }
            Head("Log")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("Copy") { (context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(ClipData.newPlainText("DJ Lab", lab.report())) }
                Btn("Share") { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, lab.report()), null)) }
                Btn("Clear") { lab.log.clear() }
            }
            Text(lab.log.takeLast(60).asReversed().joinToString("\n"), color = Glass.Muted, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun Head(text: String) = Text(text, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))

@Composable
private fun Btn(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, on: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier.remoteFocus(shape).heightIn(min = 48.dp).glass(shape, if (on && enabled) Glass.FireSelected else Glass.Fill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(label, color = if (enabled) Color.White else Glass.Muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun <T> Picker(title: String, items: List<T>, label: (T) -> String, onBack: () -> Unit, onPick: (T) -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = remember(query, items) { items.filter { label(it).contains(query.trim(), ignoreCase = true) } }
    Column(Modifier.widthIn(max = 900.dp).fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
            Btn("Back", onClick = onBack)
        }
        if (items.size > 30) Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(16.dp)).padding(14.dp)) {
            if (query.isEmpty()) Text("Search ${items.size} songs", color = Glass.Muted, fontSize = 15.sp)
            BasicTextField(query, { query = it }, Modifier.fillMaxWidth(), textStyle = TextStyle(Color.White, 15.sp), cursorBrush = SolidColor(Color.White), singleLine = true)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) { items(shown) { Btn(label(it), Modifier.fillMaxWidth()) { onPick(it) } } }
    }
}

/** What is scheduled on both decks, beat by beat, with where it is now. */
@UnstableApi
@Composable
private fun Timeline(lab: LabModel) {
    val m = lab.moment ?: return
    var now by remember(m) { mutableDoubleStateOf(m.fromSec) }
    LaunchedEffect(m, lab.playing) { while (lab.playing) withFrameNanos { lab.position()?.let { now = it } } }
    val measurer = rememberTextMeasurer()
    val rows = m.bars.map { "${it.deck} ${it.label}" }.distinct()
    val left = ceil((m.triggerSec - now) / m.a.beatSec).toInt()
    Text(
        when {
            !lab.playing -> "Stopped"
            left > 0 -> "Move in $left beat${if (left == 1) "" else "s"}"
            else -> "%.1f beats in".format((now - m.triggerSec) / m.a.beatSec) + if (m.transition != null && m.transition.beatmatched && now >= m.transition.exitSec + m.a.beatSec) " · decks %+.0f ms apart".format(lab.phaseMs()) else ""
        },
        color = Glass.EmberText, fontSize = 18.sp, fontWeight = FontWeight.Bold,
    )
    Canvas(Modifier.fillMaxWidth().height((24 + 22 * max(1, rows.size)).dp)) {
        fun x(sec: Double) = ((sec - m.fromSec) / (m.endSec - m.fromSec) * size.width).toFloat()
        val first = ceil((m.fromSec - m.a.downbeatSec) / m.a.beatSec).toInt()
        var n = first
        while (m.a.downbeatSec + n * m.a.beatSec < m.endSec) {
            drawLine(Color.White.copy(alpha = if (n % 4 == 0) 0.3f else 0.1f), Offset(x(m.a.downbeatSec + n * m.a.beatSec), 0f), Offset(x(m.a.downbeatSec + n * m.a.beatSec), size.height))
            n++
        }
        m.bars.forEach { b ->
            val y = (20 + 22 * rows.indexOf("${b.deck} ${b.label}")).dp.toPx()
            val from = x(b.from).coerceAtLeast(0f)
            drawRoundRect(
                if (b.deck == "A") Color(0xFFFF9F0A) else Color(0xFF64B5FF), Offset(from, y),
                Size((x(b.to) - from).coerceIn(3f, size.width - from), 18.dp.toPx()), CornerRadius(6f),
            )
        }
        rows.forEachIndexed { i, r ->
            drawText(measurer, r, Offset(4f, (20 + 22 * i).dp.toPx()), TextStyle(Color.White, 11.sp, background = Color(0xB0000000)), softWrap = false)
        }
        m.transition?.let {
            drawLine(Color(0xFF64B5FF), Offset(x(it.exitSec), 0f), Offset(x(it.exitSec), size.height), 3f)
            drawText(measurer, "B in", Offset((x(it.exitSec) + 6f).coerceAtMost(size.width - 80f), 0f), TextStyle(Color(0xFF64B5FF), 11.sp), softWrap = false)
        }
        drawLine(Color.White, Offset(x(now).coerceIn(0f, size.width), 0f), Offset(x(now).coerceIn(0f, size.width), size.height), 5f)
    }
}
