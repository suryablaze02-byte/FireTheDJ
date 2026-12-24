package com.autodj.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.autodj.dj.EngineState
import com.autodj.ui.Artwork
import com.autodj.ui.BarsGlyph
import com.autodj.ui.ExpandGlyph
import com.autodj.ui.FlameGlyph
import com.autodj.ui.Glass
import com.autodj.ui.GlassTab
import com.autodj.ui.LiquidTabs
import com.autodj.ui.NoteGlyph
import com.autodj.ui.PauseIcon
import com.autodj.ui.PlayFill
import com.autodj.ui.PlayIcon
import com.autodj.ui.PlayInk
import com.autodj.ui.SkipIcon
import com.autodj.ui.displayTitle
import com.autodj.ui.formatTime

/** The tabs down the side, with the visualizer and Settings at its foot. */
@Composable
fun Rail(tab: Int, onTab: (Int) -> Unit, visualizer: Boolean, onVisualizer: () -> Unit, settings: Boolean, onSettings: () -> Unit, update: Boolean) {
    Column(Modifier.width(104.dp).fillMaxHeight().panel(RoundedCornerShape(34.dp)).padding(top = 8.dp, bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(88.dp, 264.dp)) {
            LiquidTabs(
                listOf(GlassTab("Mix") { FlameGlyph(it, 26.dp) }, GlassTab("Music") { NoteGlyph(it, 26.dp) }, GlassTab("Now Playing") { BarsGlyph(it, 26.dp) }),
                tab, onTab, vertical = true, lensShape = RoundedCornerShape(24.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.padding(bottom = 14.dp).size(64.dp, 1.dp).background(Ui.Edge))
        RoundButton("Open the full-screen visualizer", 52.dp, Modifier.border(1.dp, Ui.Edge, CircleShape), Ui.Strong, visualizer, onVisualizer) {
            ExpandGlyph(if (visualizer) Glass.Text else Ui.Muted.copy(alpha = 0.5f))
        }
        Box(Modifier.padding(top = 16.dp)) {
            RoundButton(if (update) "Settings, an update is available" else "Settings", 52.dp, Modifier.border(1.dp, Ui.Edge, CircleShape), if (settings) Ui.Selected else Ui.Strong, onClick = onSettings) {
                LineIcon(Icons24.gear, 22.dp, if (settings) Ui.Ember else Glass.Text)
            }
            if (update) Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(9.dp).background(Glass.Ember, CircleShape))
        }
    }
}

/** What's playing, on every page but its own. */
@Composable
fun PlayerBar(state: EngineState, artwork: Map<String, String>, onOpen: () -> Unit, onToggle: () -> Unit, onSkip: () -> Unit) {
    val deck = state.current ?: return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth > 900.dp
        Row(
            Modifier.fillMaxWidth().height(72.dp).panel(RoundedCornerShape(36.dp), Ui.Over).padding(start = 12.dp, end = 18.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.width(272.dp).clickable(role = Role.Button, onClickLabel = "Open Now Playing", onClick = onOpen),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Artwork(artwork[deck.uri], deck.uri, deck.title, Modifier.size(48.dp), CircleShape)
                Column {
                    Line(displayTitle(deck.title, deck.artist), weight = FontWeight.Bold)
                    Line(deck.artist, color = Ui.Muted, size = 13)
                }
            }
            Line(formatTime(deck.positionSec), color = Ui.Muted, size = 13)
            BoxWithConstraints(Modifier.weight(1f).height(16.dp).semantics {
                contentDescription = "${formatTime(deck.positionSec)} of ${formatTime(deck.durationSec)}" + (state.exitSec?.let { ", mixes out at ${formatTime(it)}" } ?: "")
            }, contentAlignment = Alignment.CenterStart) {
                fun along(sec: Double) = if (deck.durationSec > 0) (sec / deck.durationSec).toFloat().coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(6.dp).background(Ui.Strong, CircleShape))
                Box(Modifier.fillMaxWidth(along(deck.positionSec)).height(6.dp).background(Glass.Ember, CircleShape))
                state.exitSec?.let { Box(Modifier.offset(x = (maxWidth - 3.dp) * along(it)).size(3.dp, 16.dp).background(Ui.Ember, CircleShape)) }
            }
            Line(formatTime(deck.durationSec), color = Ui.Muted, size = 13)
            if (wide) state.next?.let {
                val title = displayTitle(it.title, it.artist)
                // The time stays readable however long the title is.
                Row(Modifier.width(190.dp)) {
                    Line(if (state.mixing || state.incoming != null) "Mixing in $title" else "Next: $title", Modifier.weight(1f, fill = false), Ui.Ember, 13, FontWeight.SemiBold)
                    if (!state.mixing && state.secondsToMix != null) Line(" in ${formatTime(state.secondsToMix)}", color = Ui.Ember, size = 13, weight = FontWeight.SemiBold)
                }
            }
            RoundButton(if (state.paused) "Resume the set" else "Pause the set", 48.dp, fill = PlayFill, onClick = onToggle) {
                if (state.paused) PlayIcon(PlayInk, Modifier.size(20.dp)) else PauseIcon(PlayInk, Modifier.size(20.dp))
            }
            SkipButton(state, 44, onSkip)
            Volume()
        }
    }
}

/** Skip: out at the next phrase; again, at the next bar. Ringed while skipping. */
@Composable
fun SkipButton(state: EngineState, size: Int, onSkip: () -> Unit) {
    val skipping = state.skipping > 0
    RoundButton(
        when { state.skipping == 1 -> "Skip sooner, at the next bar"; skipping -> "Skipping at the next bar"; else -> "Skip to the next song" },
        size.dp, if (skipping) Modifier.border(2.dp, Ui.Ember, CircleShape) else Modifier, enabled = state.canSkip, onClick = onSkip,
    ) { SkipIcon(if (state.canSkip || skipping) Glass.Text else Ui.Muted.copy(alpha = 0.5f), Modifier.size((size * 0.46f).dp)) }
}

/** The app's volume: drag or click along it; the speaker mutes and brings it back. */
@Composable
private fun Volume() {
    var before by remember { mutableStateOf(1f) }
    val now = Prefs.volume
    Row(verticalAlignment = Alignment.CenterVertically) {
        RoundButton(if (now > 0) "Mute" else "Unmute", 36.dp, onClick = { if (now > 0) { before = now; Prefs.volume = 0f } else Prefs.volume = before }) {
            LineIcon(if (now > 0) Icons24.volume else Icons24.muted, 20.dp, Ui.Muted)
        }
        Box(
            Modifier.size(80.dp, 44.dp).semantics {
                contentDescription = "Volume"
                progressBarRangeInfo = ProgressBarRangeInfo(now, 0f..1f)
                setProgress { Prefs.volume = it.coerceIn(0f, 1f); true }
            }.pointerInput(Unit) {
                val pad = 4.dp.toPx()
                fun set(x: Float) { Prefs.volume = ((x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f) }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    set(down.position.x)
                    drag(down.id) { it.consume(); set(it.position.x) }
                }
            }.padding(horizontal = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(4.dp).background(Ui.Strong, CircleShape))
            Box(Modifier.fillMaxWidth(now).height(4.dp).background(Glass.Text, CircleShape))
            Box(Modifier.offset(x = 62.dp * now).size(10.dp).background(Glass.Text, CircleShape))
        }
    }
}
