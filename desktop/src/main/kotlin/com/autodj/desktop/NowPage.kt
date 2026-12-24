package com.autodj.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autodj.analysis.Camelot
import com.autodj.dj.Deck
import com.autodj.dj.EngineState
import com.autodj.dj.SetEnergy
import com.autodj.dj.VisualFrame
import com.autodj.dj.fx.FxType
import com.autodj.dj.stems.StemJobs
import com.autodj.dj.stems.StemWindows
import com.autodj.dj.stems.Stems
import com.autodj.model.TrackInfo
import com.autodj.ui.Artwork
import com.autodj.ui.DjVisualizer
import com.autodj.ui.Glass
import com.autodj.ui.GlassRecord
import com.autodj.ui.PauseIcon
import com.autodj.ui.PlayFill
import com.autodj.ui.PlayIcon
import com.autodj.ui.PlayInk
import com.autodj.ui.StopIcon
import com.autodj.ui.displayTitle
import com.autodj.ui.formatTime
import com.autodj.ui.showsFullSong
import com.autodj.ui.vis.EffectLayer
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val DeckFill = Color(0xFF17171A)

/** Now Playing: both decks, and between them the mix, its stems, the effects and the controls. */
@Composable
fun NowPage(
    state: EngineState, artwork: Map<String, String>, visual: () -> VisualFrame?, resting: Boolean, languageOf: (String) -> String?,
    liked: Boolean, onLike: () -> Unit, onDislike: () -> Unit,
    onToggle: () -> Unit, onStop: () -> Unit, onSkip: () -> Unit, onFullSong: () -> Unit, onVibe: () -> Unit, onEffects: () -> Unit,
) {
    val deck = state.current ?: return
    val track = state.set.getOrNull(state.index) ?: return
    val next = state.next
    val incoming = state.incoming
    val mixing = state.mixing || incoming != null
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // A short window gives up the queue first; the decks and controls always fit.
        val queue = maxHeight >= 640.dp
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                DeckPanel(
                    "Deck A", Glass.Ember, if (mixing) "Playing out" else "Playing", displayTitle(deck.title, deck.artist),
                    listOfNotNull(deck.artist.ifBlank { null }, "${"%.1f".format(deck.bpm)} BPM", deck.key, languageOf(deck.uri)),
                    track, deck.positionSec, state.exitSec, state.exitSec?.let { "Mix out ${formatTime(it)}" }, artwork[deck.uri], visual, live = true, incoming = false, resting,
                ) {
                    RoundButton(if (liked) "Liked. Click to take the like back" else "Like this song", 36.dp, onClick = onLike) {
                        Icon(if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null, tint = if (liked) Glass.Ember else Glass.Text, modifier = Modifier.size(20.dp))
                    }
                    RoundButton("Dislike: never play this song again", 36.dp, onClick = onDislike) {
                        Icon(Icons.Outlined.ThumbUp, null, tint = Glass.Text, modifier = Modifier.size(19.dp).rotate(180f))
                    }
                }
                Column(Modifier.width(304.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MixBox(state, mixing)
                    StemsBox(state, visual, mixing)
                    EffectsBox(state, visual, resting, onEffects, Modifier.weight(1f))
                    if (state.canChangeVibe || state.showsFullSong) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.canChangeVibe) Pill(if (state.energy == SetEnergy.PLANNED) "Change the vibe" else state.energy.label, Modifier.weight(1f), height = 40.dp, onClick = onVibe)
                        if (state.showsFullSong) Pill("Play full song", Modifier.weight(1f), on = state.fullSong, enabled = state.canFullSong || state.fullSong, height = 40.dp, onClick = onFullSong)
                    }
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(26.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                        RoundButton("Stop the set", 48.dp, onClick = onStop) { StopIcon(Glass.Text, Modifier.size(20.dp)) }
                        RoundButton(if (state.paused) "Resume the set" else "Pause the set", 72.dp, fill = PlayFill, onClick = onToggle) {
                            if (state.paused) PlayIcon(PlayInk, Modifier.size(30.dp)) else PauseIcon(PlayInk, Modifier.size(30.dp))
                        }
                        SkipButton(state, 48, onSkip)
                    }
                }
                if (next != null) DeckPanel(
                    "Deck B", Ui.DeckB, if (incoming != null) "Coming in" else state.secondsToMix?.let { "Cued, in ${formatTime(it)}" } ?: "Cued", displayTitle(next.title, next.artist),
                    listOfNotNull(next.artist.ifBlank { null }, state.tempoChange ?: "${next.bpm.roundToInt()} BPM", incoming?.key ?: Camelot.code(next.keyPc, next.keyMinor), languageOf(next.uri)),
                    next, incoming?.positionSec ?: state.entrySec ?: 0.0, state.entrySec, state.entrySec?.let { "In at ${formatTime(it)}" }, artwork[next.uri], visual, live = incoming != null, incoming = true, resting,
                ) else Box(Modifier.weight(1f).fillMaxHeight().panel(RoundedCornerShape(26.dp), DeckFill), Alignment.Center) {
                    Line(if (state.set.size > state.index + 1) "Picking the next song…" else "Last song of the set", color = Ui.Muted)
                }
            }
            if (queue) ComingUp(state, artwork)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.DeckPanel(
    label: String, color: Color, status: String, title: String, details: List<String>, track: TrackInfo, positionSec: Double, markSec: Double?, mark: String?,
    art: String?, visual: () -> VisualFrame?, live: Boolean, incoming: Boolean, resting: Boolean, actions: @Composable () -> Unit = {},
) {
    Column(Modifier.weight(1f).fillMaxHeight().panel(RoundedCornerShape(26.dp), DeckFill, if (live) color else color.copy(alpha = 0.45f)).padding(horizontal = 18.dp, vertical = 16.dp)) {
        Row(Modifier.height(36.dp), verticalAlignment = Alignment.CenterVertically) {
            Line(label, Modifier.background(color, RoundedCornerShape(11.dp)).padding(horizontal = 13.dp, vertical = 7.dp), Color.Black, 14, FontWeight.Bold)
            Line(status, Modifier.weight(1f).padding(start = 12.dp), Ui.Muted, 14, FontWeight.SemiBold)
            actions()
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp), Alignment.Center) {
            Box(Modifier.sizeIn(maxWidth = 330.dp, maxHeight = 330.dp).aspectRatio(1f), Alignment.Center) {
                val at = if (track.durationSec > 0) (positionSec / track.durationSec).toFloat().coerceIn(0f, 1f) else 0f
                val rail = Ui.Edge
                Canvas(Modifier.fillMaxSize()) {
                    val w = 4.dp.toPx()
                    val from = Offset(w / 2, w / 2)
                    val box = Size(size.width - w, size.height - w)
                    drawArc(rail, 0f, 360f, false, from, box, style = Stroke(w * 0.75f))
                    if (live) drawArc(color, -90f, 360f * at, false, from, box, style = Stroke(w, cap = StrokeCap.Round))
                }
                if (live && !resting) DjVisualizer(visual, art, track.uri, title, Modifier.fillMaxSize().padding(8.dp), only = incoming, showLabels = false, glass = true)
                else {
                    // Cued, its bars low until it comes in.
                    Canvas(Modifier.fillMaxSize().padding(8.dp)) {
                        val r0 = size.minDimension * 0.36f
                        for (i in 0 until 48) {
                            val t = i / 48f * 2f * PI.toFloat() - PI.toFloat() / 2f
                            val len = (3f + 3f * abs(sin(i * 0.61f) * cos(i * 0.23f))) * density
                            val way = Offset(cos(t), sin(t))
                            drawLine(color.copy(alpha = 0.7f), center + way * r0, center + way * (r0 + len), 2.4f * density, StrokeCap.Round)
                        }
                    }
                    Box(Modifier.fillMaxSize(0.68f)) { GlassRecord(art, track.uri, title) }
                }
            }
        }
        Text(title, Modifier.fillMaxWidth(), Glass.Text, 24.sp, fontWeight = FontWeight.Bold, lineHeight = 29.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Line(details.joinToString(" · "), Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp), Ui.Muted, align = TextAlign.Center)
        Wave(track, positionSec, markSec, color, live)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Line(formatTime(positionSec), size = 14)
            Line(mark.orEmpty(), Modifier.weight(1f), Ui.DeckB, 14, align = TextAlign.Center)
            Line(formatTime(track.durationSec), color = Ui.Muted, size = 14)
        }
    }
}

/** The song from end to end, its played part in the deck's colour, the mix point in blue. */
@Composable
private fun Wave(t: TrackInfo, positionSec: Double, markSec: Double?, color: Color, live: Boolean) {
    Canvas(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = "Waveform of ${t.title}, ${formatTime(positionSec)} of ${formatTime(t.durationSec)}" }) {
        val energy = t.barEnergy
        if (energy.isEmpty() || t.durationSec <= 0) return@Canvas
        val step = 5.dp.toPx()
        val n = (size.width / step).toInt()
        val head = (positionSec / t.durationSec).toFloat().coerceIn(0f, 1f) * size.width
        for (i in 0 until n) {
            // The loudest of the bars that fall in this stripe.
            val from = i * energy.size / n
            val to = ((i + 1) * energy.size / n).coerceAtLeast(from + 1)
            var e = 0f
            for (k in from until to.coerceAtMost(energy.size)) e = maxOf(e, energy[k])
            val h = (0.12f + 0.88f * e.coerceIn(0f, 1f)) * size.height
            drawRoundRect(if (live && i * step < head) color else Color(0xFF66666C), Offset(i * step, (size.height - h) / 2), Size(step * 0.68f, h), CornerRadius(1.dp.toPx()))
        }
        val line = Size(3.dp.toPx(), size.height)
        markSec?.let { drawRect(Ui.DeckB, Offset((it / t.durationSec).toFloat().coerceIn(0f, 1f) * (size.width - line.width), 0f), line) }
        drawRect(Color.White, Offset((head - line.width / 2).coerceIn(0f, size.width - line.width), 0f), line)
    }
}

@Composable
private fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().panel(RoundedCornerShape(22.dp), DeckFill).padding(horizontal = 16.dp, vertical = 14.dp), content = content)

@Composable
private fun MixBox(state: EngineState, mixing: Boolean) = Panel {
    Row {
        Line(if (state.skipping > 0) "Skipping" else if (mixing) "Mixing now" else "Next mix", Modifier.weight(1f), Ui.Ember, 14, FontWeight.Bold)
        val where = when {
            mixing && state.mixBars <= 1 -> "on the cut"
            mixing -> "bar ${state.mixBar} of ${state.mixBars}"
            else -> state.secondsToMix?.let { "in ${formatTime(it)}" }.orEmpty()
        }
        Line(where, color = Ui.Ember, size = 14, weight = FontWeight.Bold)
    }
    Line(state.recipe ?: "Planned after this song's tricks", Modifier.padding(top = 6.dp), size = 18, weight = FontWeight.Bold)
    val beats = if (state.incoming != null) "beats locked, ${abs(state.phaseErrMs).roundToInt()} ms" else "beats lock on entry"
    Line(state.doubleCue ?: listOfNotNull(state.tempoChange, beats).joinToString(" · "), color = Ui.Muted, size = 14)
}

/** Drums, bass, vocals, other: how much of each comes from deck A and deck B, as the decks play it. */
private class Share(val a: FloatArray, val b: FloatArray, val stems: Boolean)

private val PARTS = listOf("Drums" to 0, "Bass" to 1, "Vocals" to 3, "Other" to 2)

@Composable
private fun StemsBox(state: EngineState, visual: () -> VisualFrame?, mixing: Boolean) {
    var share by remember { mutableStateOf<Share?>(null) }
    var status by remember { mutableStateOf("") }
    val now by rememberUpdatedState(state)
    LaunchedEffect(Unit) {
        while (true) {
            val decks = visual()?.decks.orEmpty()
            val a = decks.firstOrNull { !it.incoming }?.let(Deck::parts)
            val b = decks.firstOrNull { it.incoming }?.let(Deck::parts)
            share = Share(a?.gains ?: FloatArray(4), b?.gains ?: FloatArray(4), a?.stems == true || b?.stems == true)
            val next = now.next
            status = when {
                !Stems.active(App) -> "off, using EQ"
                next != null && now.entrySec?.let { StemWindows.at(next.uri, it + 1) } != null || now.exitSec?.let { StemWindows.at(now.current?.uri, it) } != null -> "ready for the mix"
                StemJobs.busy -> "separating…"
                else -> "waiting for the mix"
            }
            delay(100)
        }
    }
    val s = share
    Panel {
        Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Line("Stems", Modifier.weight(1f), weight = FontWeight.Bold)
            if (mixing && s?.stems == true) {
                Line("A", color = Glass.Ember, size = 13); Line(" to ", color = Ui.Muted, size = 13); Line("B", color = Ui.DeckB, size = 13)
            } else Line(if (s?.stems == true) "playing" else if (mixing) "EQ for this mix" else status, color = Ui.Muted, size = 13)
        }
        PARTS.forEachIndexed { row, (name, i) ->
            val a = s?.a?.get(i) ?: 0f
            val b = s?.b?.get(i) ?: 0f
            Row(
                Modifier.padding(top = if (row == 0) 0.dp else 8.dp).semantics(mergeDescendants = true) { contentDescription = "$name: deck A ${(a * 100).roundToInt()}%, deck B ${(b * 100).roundToInt()}%" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Line(name, Modifier.width(68.dp), size = 14)
                val empty = Ui.Strong
                Canvas(Modifier.weight(1f).height(12.dp)) {
                    // Together they fill the bar; a part turned down on both decks leaves it short.
                    val gap = 3.dp.toPx()
                    val round = CornerRadius(size.height / 2)
                    val sum = (a + b).coerceAtLeast(1f)
                    drawRoundRect(empty, cornerRadius = round)
                    val wa = size.width * a / sum
                    val wb = size.width * b / sum
                    if (wa > 1f) drawRoundRect(Color(0xFFFF9F0A), size = Size((wa - if (wb > 1f) gap / 2 else 0f).coerceAtLeast(1f), size.height), cornerRadius = round)
                    if (wb > 1f) drawRoundRect(Ui.DeckB, Offset(size.width - wb + if (wa > 1f) gap / 2 else 0f, 0f), Size((wb - if (wa > 1f) gap / 2 else 0f).coerceAtLeast(1f), size.height), round)
                }
            }
        }
    }
}

/** The effect playing now, or what comes next; a click opens them all. */
@Composable
private fun EffectsBox(state: EngineState, visual: () -> VisualFrame?, resting: Boolean, onOpen: () -> Unit, modifier: Modifier) {
    var playing by remember { mutableStateOf<FxType?>(null) }
    LaunchedEffect(visual, resting) {
        val since = LinkedHashMap<FxType, Long>()
        while (!resting) {
            val types = visual()?.decks.orEmpty().flatMap { d -> d.fx.filter { it.progress < 0.97f }.map { it.type } }.toSet()
            since.keys.retainAll(types)
            types.forEach { since.getOrPut(it) { System.nanoTime() } }
            playing = since.entries.maxByOrNull { it.value }?.key
            delay(50)
        }
    }
    val now = playing?.let { fx -> EffectLayer.label(fx).lowercase().replaceFirstChar { it.uppercase() } } ?: state.trickNow
    val trick = state.trickNext?.let { "${it.lowercase()} in ${formatTime(state.secondsToTrick ?: 0.0)}" }
    val mix = state.recipe?.takeIf { state.secondsToMix != null && !state.mixing }?.let { "${it.lowercase()} in ${formatTime(state.secondsToMix ?: 0.0)}" }
    Column(
        modifier.fillMaxWidth().panel(RoundedCornerShape(22.dp), if (now != null) Color(0xFF2A1A08) else DeckFill, if (now != null) Glass.Ember else Ui.Edge)
            .clickable(role = Role.Button, onClickLabel = "Show all effects", onClick = onOpen).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row {
            Line("Effects", Modifier.weight(1f), size = 14, weight = FontWeight.Bold)
            Line(if (state.fx.isEmpty()) "All" else "All ${state.fx.size}", color = Ui.Ember, size = 14, weight = FontWeight.Bold)
        }
        Text(now ?: "Clean", color = if (now != null) Ui.Ember else Ui.Muted, fontSize = 26.sp, lineHeight = 29.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Line((trick ?: mix)?.let { "Next: $it" } ?: "", color = Ui.Muted, size = 14)
    }
}

@Composable
private fun ComingUp(state: EngineState, artwork: Map<String, String>) {
    // The next song is on deck B already; these come after it.
    val ahead = state.set.drop(state.index + if (state.next != null) 2 else 1).take(4)
    Row(Modifier.fillMaxWidth().height(72.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.width(86.dp)) {
            Line("Coming up", weight = FontWeight.Bold)
            Line("${(state.set.size - state.index - 1).coerceAtLeast(0)} to go", color = Ui.Muted, size = 13)
        }
        repeat(4) { i ->
            val t = ahead.getOrNull(i)
            if (t == null) Box(Modifier.weight(1f))
            else Row(
                Modifier.weight(1f).fillMaxHeight().panel(RoundedCornerShape(22.dp), DeckFill).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Artwork(artwork[t.uri], t.uri, t.title, Modifier.size(46.dp), RoundedCornerShape(12.dp))
                Column { Line(displayTitle(t.title, t.artist), weight = FontWeight.Bold); Line(t.artist, color = Ui.Muted, size = 13) }
            }
        }
    }
}
