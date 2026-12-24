package com.autodj.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.SystemFont
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autodj.ui.Glass
import com.autodj.ui.GlassTheme
import com.autodj.ui.LocalGlassDark

/** The window's flat colours: solid, one-pixel edges, no light effects. */
object Ui {
    private val dark: Boolean @Composable @ReadOnlyComposable get() = LocalGlassDark.current
    val Fill: Color @Composable @ReadOnlyComposable get() = if (dark) Color(0xFF1D1D20) else Color(0xFFE5E5EA)
    val Strong: Color @Composable @ReadOnlyComposable get() = if (dark) Color(0xFF2B2B2F) else Color(0xFFDADAE0)
    val Selected: Color @Composable @ReadOnlyComposable get() = if (dark) Color(0xFF444449) else Color.White
    val Over: Color @Composable @ReadOnlyComposable get() = if (dark) Color(0xFF1C1C1F) else Color.White
    val Edge: Color @Composable @ReadOnlyComposable get() = if (dark) Color(0xFF3A3A40) else Color(0xFFD3D3DA)
    val Muted: Color @Composable @ReadOnlyComposable get() = if (dark) Color(0xFFC6C6CB) else Color(0xFF56565E)
    val Ember: Color @Composable @ReadOnlyComposable get() = if (dark) Color(0xFFFFB340) else Color(0xFF8F4A00)
    val Picked: Color @Composable @ReadOnlyComposable get() = if (dark) Color(0xFF3A2608) else Color(0xFFF6DFBC)
    val DeckB = Color(0xFF64B5FF)
}

@OptIn(ExperimentalTextApi::class)
private val segoe: FontFamily by lazy {
    // Windows 11's own lettering; Windows 10 has only the older Segoe UI, which is the default.
    val name = "Segoe UI Variable Display"
    if (org.jetbrains.skia.FontMgr.default.matchFamily(name).count() == 0) FontFamily.Default
    else FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold).map { SystemFont(name, it) })
}

/** Everything under it in light or dark. */
@Composable
fun Look(dark: Boolean, content: @Composable () -> Unit) {
    val accent = if (dark) darkColorScheme(primary = Glass.Ember, surfaceContainer = Color(0xFF2B2B2F)) else lightColorScheme(primary = Color(0xFF8F4A00), surfaceContainer = Color.White)
    MaterialTheme(accent) {
        GlassTheme(dark) {
            CompositionLocalProvider(LocalTextStyle provides TextStyle(fontFamily = segoe), content = content)
        }
    }
}

@Composable
fun Modifier.panel(shape: androidx.compose.ui.graphics.Shape, fill: Color = Ui.Fill, edge: Color = Ui.Edge, width: Dp = 1.dp) =
    clip(shape).background(fill).border(width, edge, shape)

@Composable
fun Title(text: String, modifier: Modifier = Modifier) = Text(text, color = Glass.Text, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, modifier = modifier)

/** One line, cut with dots. */
@Composable
fun Line(text: String, modifier: Modifier = Modifier, color: Color = Glass.Text, size: Int = 15, weight: FontWeight = FontWeight.Normal, align: androidx.compose.ui.text.style.TextAlign? = null) =
    Text(text, modifier, color, size.sp, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = align)

/** A 44-high rounded button beside a heading. */
@Composable
fun Pill(label: String, modifier: Modifier = Modifier, on: Boolean = false, enabled: Boolean = true, height: Dp = 44.dp, icon: (@Composable RowScope.() -> Unit)? = null, onClick: () -> Unit) {
    Row(
        modifier.widthIn(max = 400.dp).height(height).panel(CircleShape, if (on) Ui.Picked else Ui.Fill, if (on) Glass.Ember else Ui.Edge, if (on) 2.dp else 1.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = if (height < 44.dp) 14.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Line(label, Modifier.weight(1f, fill = false), if (enabled) Glass.Text else Ui.Muted, if (height < 44.dp) 14 else 15, FontWeight.SemiBold)
        icon?.invoke(this)
    }
}

@Composable
fun RoundButton(description: String, size: Dp, modifier: Modifier = Modifier, fill: Color = Color.Transparent, enabled: Boolean = true, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Box(
        modifier.size(size).clip(CircleShape).background(fill).clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { icon() }
}

@Composable
fun Toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Box(
        Modifier.size(54.dp, 32.dp).clip(CircleShape).background(if (on) Glass.Ember else Ui.Strong)
            .border(1.dp, if (on) Glass.Ember else Ui.Edge, CircleShape)
            .toggleable(on, role = Role.Switch, onValueChange = onChange).semantics { contentDescription = label }.padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.size(26.dp).background(Color.White, CircleShape)) }
}

/** One of a few, side by side. */
@Composable
fun <T> Segments(options: List<T>, picked: T, label: (T) -> String, onPick: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().height(52.dp).background(Ui.Strong, RoundedCornerShape(16.dp)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { o ->
            val on = o == picked
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(if (on) Ui.Selected else Color.Transparent).selectable(on, role = Role.RadioButton) { onPick(o) },
                contentAlignment = Alignment.Center,
            ) { Line(label(o), color = if (on) Glass.Text else Ui.Muted, weight = if (on) FontWeight.Bold else FontWeight.SemiBold) }
        }
    }
}

/** Line icons, 24 units square. */
object Icons24 {
    private fun lines(d: String) = ImageVector.Builder("line", 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(d), stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()

    val folder = lines("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z")
    val stream = lines("M5 6v12l8-6zM16 9a4 4 0 0 1 0 6M19 6a9 9 0 0 1 0 12")
    val link = lines("M10 14a4 4 0 0 0 6 0l3-3a4 4 0 0 0-6-6l-1 1M14 10a4 4 0 0 0-6 0l-3 3a4 4 0 0 0 6 6l1-1")
    val search = lines("M17 11a6 6 0 1 1-12 0a6 6 0 1 1 12 0M16 16l4 4")
    val volume = lines("M4 10v4h4l5 4V6L8 10zM17 9a4 4 0 0 1 0 6")
    val muted = lines("M4 10v4h4l5 4V6L8 10zM17 10l4 4M21 10l-4 4")
    val gear = lines("M14.8 12a2.8 2.8 0 1 1-5.6 0a2.8 2.8 0 1 1 5.6 0M18.8 12a6.8 6.8 0 1 1-13.6 0a6.8 6.8 0 1 1 13.6 0M19.40 12.00L21.60 12.00M17.23 17.23L18.79 18.79M12.00 19.40L12.00 21.60M6.77 17.23L5.21 18.79M4.60 12.00L2.40 12.00M6.77 6.77L5.21 5.21M12.00 4.60L12.00 2.40M17.23 6.77L18.79 5.21")
    val chip = lines("M8 6h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2zM9 3v3M15 3v3M9 18v3M15 18v3M3 9h3M3 15h3M18 9h3M18 15h3")
}

@Composable
fun LineIcon(icon: ImageVector, size: Dp, tint: Color = Glass.Text) = Icon(icon, null, tint = tint, modifier = Modifier.size(size))

/** The one orange control on a screen. */
@Composable
fun FireButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: (@Composable (Color) -> Unit)? = null, onClick: () -> Unit) {
    val ink = if (enabled) Glass.OnAccent else Ui.Muted
    Row(
        modifier.height(56.dp).clip(RoundedCornerShape(28.dp)).background(if (enabled) Glass.Ember else Ui.Strong).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    ) {
        icon?.invoke(ink)
        Line(label, color = ink, size = 17, weight = FontWeight.Bold)
    }
}
