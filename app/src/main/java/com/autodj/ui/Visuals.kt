package com.autodj.ui

import androidx.compose.runtime.ReadOnlyComposable

import com.autodj.lyrics.LyricsSources
import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.autodj.model.TrackInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * A song title as the screen shows it, without upload clutter: "Kushi Movie Video Songs | ..." →
 * "Kushi Movie". The name of its [artist] in front goes too. A remix or rework keeps its bracketed name, only losing what follows a "|".
 */
fun displayTitle(raw: String, artist: String = ""): String {
    val song = LyricsSources.withoutArtist(raw, artist)
    return if (LyricsSources.versionOf(song) != null) song.split('|', '｜').first().trim().ifEmpty { raw.trim() }
    else LyricsSources.cleanTitle(song).replace(FULL_SONG, "").trim().ifEmpty { raw.trim() }
}

/** "Song Full Song …" and the "Song With" left of "Song With Lyrics": the lyrics cleaner keeps them, the screen doesn't need them. */
private val FULL_SONG = Regex("""\s+full\s+songs?\b.*$|\s+song\s+with\s*$""", RegexOption.IGNORE_CASE)

/** The club palette, on the same plum ground and orange accent as the glass. */
object Dj {
    val Bg: Color @Composable @ReadOnlyComposable get() = if (LocalGlassDark.current) DarkGround else LightGround
    val Surface: Color @Composable @ReadOnlyComposable get() = if (LocalGlassDark.current) Color(0xFF1C1C1F) else Color(0xFFF2F2F6)
    val Border: Color @Composable @ReadOnlyComposable get() = if (LocalGlassDark.current) Color(0xFF2E2E33) else Color(0xFFE2E2E8)
    val Divider: Color @Composable @ReadOnlyComposable get() = if (LocalGlassDark.current) Color(0xFF1A1A1D) else Color(0xFFECECF0)
    val Text: Color @Composable @ReadOnlyComposable get() = if (LocalGlassDark.current) Color(0xFFF2F2F5) else Color(0xFF1C1C1E)
    val Muted: Color @Composable @ReadOnlyComposable get() = if (LocalGlassDark.current) Color(0xFFC4C0CC) else Color(0xFF5E5E66)
    val Accent = Color(0xFFFF9F0A)
    val AccentBg: Color @Composable @ReadOnlyComposable get() = if (LocalGlassDark.current) Color(0xFF3A2414) else Color(0xFFFFE8C7)
    val Blue = Color(0xFF64B5FF)
    val BlueText: Color @Composable @ReadOnlyComposable get() = if (LocalGlassDark.current) Color(0xFF8EC5FF) else Color(0xFF1F6FC2)
    val BlueDim = Color(0xFF2F5E8F)
    val PhaseIdle: Color @Composable @ReadOnlyComposable get() = if (LocalGlassDark.current) Color(0xFF1F2A3A) else Color(0x141C1C1E)
    val BarIdle = Color(0xFF34343C)
    val LightIdle: Color @Composable @ReadOnlyComposable get() = if (LocalGlassDark.current) Color(0xFF3A3A42) else Color(0xFFC7C7CC)
    val Warn: Color @Composable @ReadOnlyComposable get() = if (LocalGlassDark.current) Color(0xFFFFB08F) else Color(0xFFC62828)
    val Groove = Color(0xFF1C1C21)
    val Platter = Color(0xFF111114)
}

@Composable
fun rememberArtwork(path: String?, px: Int = 512): ImageBitmap? {
    val image by produceState<ImageBitmap?>(null, path, px) {
        value = path?.let { withContext(Dispatchers.IO) { decode(it, px) } }
    }
    return image
}

private fun decode(path: String, maxPx: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
}

/**
 * The ground behind a playing song, as Apple Music tints its player: one deep shade of the
 * cover's main colour, fading from song to song. Plum when there's no cover or it has no colour
 * to speak of (black and white, grey).
 */
@Composable
fun songGround(path: String?): Color {
    val target by produceState(DarkGround, path) {
        value = path?.let { withContext(Dispatchers.Default) { runCatching { deepCoverColour(it) }.getOrNull() } } ?: DarkGround
    }
    return animateColorAsState(target, tween(900), label = "ground").value
}

/** The cover's strongest hue in degrees, worked out off the main thread; null for no cover or a colourless one. */
@Composable
fun rememberCoverHue(path: String?): Float? {
    val hue by produceState<Float?>(null, path) {
        value = path?.let { withContext(Dispatchers.Default) { runCatching { coverHue(it) }.getOrNull() } }
    }
    return hue
}

/**
 * The playing song's backdrop, in both modes: a deep shade of the cover's colour fading into
 * near-black when dark, a pale tint of it fading into the soft grey when light. Top to bottom
 * upright, from the top-left corner sideways ([diagonal]). Colours fade from song to song.
 */
@Composable
fun SongBackdrop(path: String?, modifier: Modifier, diagonal: Boolean = false) {
    val hue = rememberCoverHue(path)
    val dark = LocalGlassDark.current
    val ground = if (dark) DarkGround else LightGround
    val fade = tween<Color>(900)
    val top by animateColorAsState(
        when {
            hue == null -> ground
            dark -> Color.hsl(hue, 0.55f, 0.22f)
            else -> Color.hsl(hue, 0.70f, 0.88f)
        }, fade, label = "top",
    )
    val middle by animateColorAsState(
        when {
            hue == null -> ground
            dark -> Color.hsl(hue, 0.45f, 0.12f)
            else -> Color.hsl(hue, 0.45f, 0.93f)
        }, fade, label = "middle",
    )
    val stops = arrayOf(0f to top, 0.45f to middle, 0.9f to ground)
    Box(
        modifier.background(
            if (diagonal) Brush.linearGradient(*stops, start = Offset.Zero, end = Offset.Infinite) else Brush.verticalGradient(*stops),
        ),
    )
}

/** A soft, bright glow in the cover's strongest hue (a crate's corner light); null for a colourless or missing cover. */
@Composable
fun coverGlow(path: String?): Color? {
    val glow by produceState<Color?>(null, path) {
        value = path?.let { withContext(Dispatchers.Default) { runCatching { coverHue(it) }.getOrNull() } }
            ?.let { Color(android.graphics.Color.HSVToColor(floatArrayOf(it, 0.7f, 0.95f))) }
    }
    return glow
}

/** The cover's strongest hue, as a shade deep enough for white text on it; null for a colourless cover. */
private fun deepCoverColour(path: String): Color? =
    coverHue(path)?.let { Color(android.graphics.Color.HSVToColor(floatArrayOf(it, 0.72f, 0.24f))) }

/** The cover's strongest hue in degrees, weighted by how vivid each pixel is; null for a colourless cover. */
internal fun coverHue(path: String): Float? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 64) sample *= 2
    val full = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val small = android.graphics.Bitmap.createScaledBitmap(full, 24, 24, true)
    // Twelve hue buckets, each pixel weighted by how vivid it is; grey, black and white count for nothing.
    val weight = FloatArray(12)
    val sinSum = FloatArray(12)
    val cosSum = FloatArray(12)
    val hsv = FloatArray(3)
    for (y in 0 until small.height) for (x in 0 until small.width) {
        android.graphics.Color.colorToHSV(small.getPixel(x, y), hsv)
        // Soft, muted colours count too (a pastel cover still has a colour); only grey, black and white are skipped.
        if (hsv[1] < 0.15f || hsv[2] < 0.15f) continue
        val w = hsv[1] * hsv[2]
        val b = (hsv[0] / 30f).toInt().coerceIn(0, 11)
        val rad = Math.toRadians(hsv[0].toDouble())
        weight[b] += w; sinSum[b] += (sin(rad) * w).toFloat(); cosSum[b] += (cos(rad) * w).toFloat()
    }
    val best = weight.indices.maxBy { weight[it] }
    // Too little colour (under about a tenth of the cover, vividly): keep plum.
    if (weight[best] < small.width * small.height * 0.03f) return null
    return ((Math.toDegrees(atan2(sinSum[best].toDouble(), cosSum[best].toDouble())) + 360) % 360).toFloat()
}

/** Cover art, or a generated cover (stable per track) when there is none. [px]: how large it is shown, where that's more than a list's. */
@Composable
fun Artwork(path: String?, seed: String, title: String, modifier: Modifier, shape: Shape, px: Int = 512) {
    val image = rememberArtwork(path, px)
    val described = modifier.clip(shape).semantics { contentDescription = "Album artwork for $title" }
    if (image != null) {
        Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = described)
    } else {
        GeneratedArt(seed, described)
    }
}

private val artPalette = listOf(
    Color(0xFF1E2A44), Color(0xFFFF7A45), Color(0xFF5AA8FF), Color(0xFFF2C14E),
    Color(0xFF123B3A), Color(0xFF9BE7D8), Color(0xFF3B1F2B), Color(0xFF2B2440),
)

@Composable
private fun GeneratedArt(seed: String, modifier: Modifier) {
    val h = abs(seed.hashCode())
    val bg = artPalette[h % artPalette.size]
    val c1 = artPalette[(h / 8 + 1) % artPalette.size].let { if (it == bg) Dj.Accent else it }
    val c2 = artPalette[(h / 64 + 2) % artPalette.size].let { if (it == bg) Dj.Blue else it }
    val cx = 0.3f + (h % 40) / 100f
    Canvas(modifier) {
        drawRect(bg)
        drawCircle(c1, radius = size.minDimension * 0.24f, center = Offset(size.width * cx, size.height * 0.38f))
        drawRect(c2, topLeft = Offset(size.width * 0.6f, size.height * 0.56f), size = Size(size.width * 0.24f, size.height * 0.24f))
        val wave = Path().apply {
            moveTo(0f, size.height * 0.74f)
            var x = 0f
            val step = size.width / 4
            while (x < size.width) {
                quadraticBezierTo(x + step / 2, size.height * 0.6f, x + step, size.height * 0.74f)
                x += step
            }
        }
        drawPath(wave, Color(0xFFF2F2F5), style = Stroke(width = size.minDimension * 0.03f))
    }
}

/**
 * A record on the platter with the cover art as its centre label. Spins at 33⅓ rpm while
 * [spinning]; [reverse] spins it backwards fast (backspin).
 */
@Composable
fun Vinyl(
    artPath: String?,
    seed: String,
    title: String,
    diameter: Dp,
    spinning: Boolean,
    reverse: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val angle = remember { Animatable(0f) }
    val still = rememberReduceMotion()
    LaunchedEffect(spinning, reverse) {
        if (!spinning || still) return@LaunchedEffect
        val dir = if (reverse) -1f else 1f
        val period = if (reverse) 600 else 1800
        while (true) {
            angle.animateTo(angle.value + 360f * dir, tween(period, easing = LinearEasing))
            angle.snapTo(angle.value % 360f)
        }
    }
    Box(
        modifier
            .size(diameter)
            .border(6.dp, Dj.Surface, CircleShape)
            .graphicsLayer { rotationZ = angle.value }
            .clip(CircleShape),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Dj.Platter)
            val step = 3.dp.toPx()
            var r = size.minDimension * 0.24f
            while (r < size.minDimension / 2 - step) {
                drawCircle(Dj.Groove, radius = r, style = Stroke(width = 1f))
                r += step
            }
        }
        Artwork(artPath, seed, title, Modifier.align(Alignment.Center).size(diameter * 0.44f), CircleShape)
        Box(Modifier.align(Alignment.Center).size(diameter * 0.036f).background(Dj.Bg, CircleShape))
    }
}

@Composable
fun Tonearm(modifier: Modifier) {
    val border = Dj.Border
    val muted = Dj.Muted
    Canvas(modifier.size(110.dp, 230.dp)) {
        val s = size.width / 110f
        drawCircle(border, radius = 18 * s, center = Offset(86 * s, 26 * s))
        drawCircle(Color(0xFF5C5C66), radius = 7 * s, center = Offset(86 * s, 26 * s))
        drawLine(muted, Offset(86 * s, 26 * s), Offset(44 * s, 190 * s), strokeWidth = 5 * s, cap = StrokeCap.Round)
        rotate(14f, pivot = Offset(42 * s, 200 * s)) {
            drawRoundRect(muted, topLeft = Offset(30 * s, 186 * s), size = Size(24 * s, 30 * s), cornerRadius = CornerRadius(4 * s))
        }
    }
}

/** Bar-by-bar loudness of the track, played part lit, AI mix-out zone and marker in blue. */
@Composable
fun EnergyMap(track: TrackInfo, positionSec: Double, exitSec: Double?, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(56.dp)) {
        val n = 56
        val gap = 2.dp.toPx()
        val bw = (size.width - gap * (n - 1)) / n
        for (i in 0 until n) {
            val sec = (i + 0.5) / n * track.durationSec
            val bar = track.barAt(sec)
            val e = track.barEnergy.getOrElse(bar) { 0.3f }
            val h = 8.dp.toPx() + e * 46.dp.toPx()
            val color = when {
                sec <= positionSec -> Dj.Accent
                exitSec != null && sec >= exitSec -> Dj.BlueDim
                else -> Dj.BarIdle
            }
            drawRoundRect(color, topLeft = Offset(i * (bw + gap), size.height - h), size = Size(bw, h), cornerRadius = CornerRadius(2.dp.toPx()))
        }
        if (exitSec != null) {
            val x = (exitSec / track.durationSec * size.width).toFloat()
            drawRect(Dj.Blue, topLeft = Offset(x, 0f), size = Size(2.dp.toPx(), size.height))
        }
    }
}

@Composable
fun PlayIcon(color: Color, modifier: Modifier = Modifier.size(26.dp)) {
    Canvas(modifier) {
        val p = Path().apply {
            moveTo(size.width * 0.29f, size.height * 0.17f)
            lineTo(size.width * 0.83f, size.height * 0.5f)
            lineTo(size.width * 0.29f, size.height * 0.83f)
            close()
        }
        drawPath(p, color)
    }
}

@Composable
fun PauseIcon(color: Color, modifier: Modifier = Modifier.size(26.dp)) {
    Canvas(modifier) {
        val w = size.width * 0.21f
        val r = CornerRadius(2f)
        drawRoundRect(color, Offset(size.width * 0.21f, size.height * 0.17f), Size(w, size.height * 0.66f), r)
        drawRoundRect(color, Offset(size.width * 0.58f, size.height * 0.17f), Size(w, size.height * 0.66f), r)
    }
}

/** Skip to the next song: a play triangle against a bar. */
@Composable
fun SkipIcon(color: Color, modifier: Modifier = Modifier.size(22.dp)) {
    Canvas(modifier) {
        val p = Path().apply {
            moveTo(size.width * 0.21f, size.height * 0.23f)
            lineTo(size.width * 0.6f, size.height * 0.5f)
            lineTo(size.width * 0.21f, size.height * 0.77f)
            close()
        }
        drawPath(p, color)
        drawRoundRect(color, Offset(size.width * 0.69f, size.height * 0.23f), Size(size.width * 0.1f, size.height * 0.54f), CornerRadius(2f))
    }
}

@Composable
fun StopIcon(color: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier) {
        drawRoundRect(color, Offset(size.width * 0.2f, size.height * 0.2f), Size(size.width * 0.6f, size.height * 0.6f), CornerRadius(3f))
    }
}

fun formatTime(sec: Double): String {
    val s = max(0, sec.toInt())
    return "%d:%02d".format(s / 60, s % 60)
}
