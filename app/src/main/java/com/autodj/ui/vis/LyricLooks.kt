package com.autodj.ui.vis

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autodj.BuildConfig
import com.autodj.lyrics.LyricsStore
import com.autodj.ui.coverHue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** What the lyric looks show of a song besides its words. */
class SongFace(val uri: String, val title: String, val artist: String, val cover: String?)

/** A song's cover, sharp and far out of focus, with its strongest hue (null: none to speak of). */
private class Cover(val sharp: Bitmap, val soft: Bitmap, val hue: Float?)

/** One word drawn once, then only moved and scaled. [px] is the text size it was drawn at. */
private class WordArt(val bitmap: Bitmap, val width: Float, val px: Float)

/**
 * The two looks that show the song's words over its cover.
 *
 * Starlight flies through the words: the next ones wait small in the distance, the sung one is
 * right in front, then it rushes past. Constellation gives each word a star and joins them up
 * into a map that stays for a line or two. Both have stars and a light running round the edge.
 *
 * [LyricFeed] hands it the song: words, cover, name. Everything is drawn from the song's
 * position, so loops and jumps in the mix need no special care.
 */
class LyricScene(private val constellation: Boolean) : Scene {
    /** The song heard now, and a word-play mix about to happen: read by [LyricFeed]. */
    internal var uri by mutableStateOf("")
        private set
    internal var cue by mutableStateOf<String?>(null)
        private set

    private var words: SungWords? = null
    private var cover: Cover? = null
    private var before: Cover? = null
    private var fade = 1f
    private var title = ""
    private var artist = ""
    private var next: String? = null

    /** Pixels at the bottom that an open panel covers. */
    private var clear = 0f

    private var titleShown = 0f
    private var infoShown = 1f
    private var travel = 0f
    private var hit = 0f
    private var sinceHit = 9f

    /** 1 = every blur copy and star; less when frames come slowly. */
    private var quality = if (TV) 0.6f else 1f
    private var pace = 0.016f

    // What LyricFeed hands over ---------------------------------------------------------------------

    internal fun sing(words: SungWords?) {
        this.words = words
        art.clear()
        maps.clear()
    }

    /** Loads the cover at [path] off the main thread and fades to it. */
    internal suspend fun wear(path: String?) {
        val c = withContext(Dispatchers.IO) { path?.let { runCatching { decode(it) }.getOrNull() } }
        if (c == null && cover == null) return
        before = cover
        cover = c
        fade = 0f
        tint(c)
    }

    internal fun name(song: SongFace?, next: SongFace?, clear: Float) {
        if (title != song?.title.orEmpty() || artist != song?.artist.orEmpty() || this.next != next?.title) {
            title = song?.title.orEmpty()
            artist = song?.artist.orEmpty()
            this.next = next?.title
            line = null
        }
        this.clear = clear
    }

    /** The song's time for the words: a little early, as a word has to be there when it is sung, not after. */
    private var sungAt = 0.0

    override fun step(s: VisualState) {
        sungAt = s.songPos + LEAD
        if (uri != s.songUri) uri = s.songUri
        if (cue != s.cue) cue = s.cue
        val dt = s.dt
        fade = min(1f, fade + dt / 1.6f)
        if (fade >= 1f) before = null
        // The bass coming back after a build: the drop.
        sinceHit += dt
        if (sinceHit > 4f && s.bass > s.slowBass + 0.25f) {
            hit = 1f
            sinceHit = 0f
        }
        hit *= exp(-dt * 1.5f)
        val l = words
        val quiet = l == null || sungAt < l.at[0] - 2.6
        titleShown += ((if (quiet) 1f else 0f) - titleShown) * min(1f, dt * 4)
        infoShown += ((if (clear > 0f || titleShown > 0.5f) 0f else 1f) - infoShown) * min(1f, dt * 5)
        if (!s.paused) travel += dt * (0.35f + speed(l, sungAt) * 0.5f + hit * 6f)
        pace += (dt - pace) * 0.05f
        if (pace > 0.024f) quality = max(0.35f, quality - dt * 0.3f) else if (pace < 0.018f && !TV) quality = min(1f, quality + dt * 0.05f)
    }

    /** Words a second the viewer flies past. */
    private fun speed(l: SungWords?, t: Double) = if (l == null) 1.5f else abs(l.camera(t) - l.camera(t - SHUTTER)) / SHUTTER.toFloat()

    // Drawing ---------------------------------------------------------------------------------------

    private var w = 0f
    private var h = 0f
    private var k = 1f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val mask = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val vignette = Paint()
    private val blank = Paint()
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val star = Path().apply {
        moveTo(0f, -1f)
        quadTo(0.12f, -0.12f, 1f, 0f)
        quadTo(0.12f, 0.12f, 0f, 1f)
        quadTo(-0.12f, 0.12f, -1f, 0f)
        quadTo(-0.12f, -0.12f, 0f, -1f)
        close()
    }
    private val rect = RectF()
    private val turn = Matrix()
    private var sweep: SweepGradient? = null
    private var tint = Color.WHITE
    private var halo: Bitmap? = null

    /** The stars: direction, distance from the middle, depth, brightness. */
    private val sa = FloatArray(STARS)
    private val sr = FloatArray(STARS)
    private val sz = FloatArray(STARS)
    private val sb = FloatArray(STARS)

    /** The words drawn so far, the least used dropped first. */
    private val art = object : LinkedHashMap<Int, WordArt>(40, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, WordArt>) = size > 32
    }
    private val maps = HashMap<Int, StarMap>()

    /** The corner's texts, cut to fit; null when they have to be worked out again. */
    private var line: String? = null
    private var nextLine: String? = null

    init {
        val r = Random(7)
        for (i in 0 until STARS) {
            sa[i] = r.nextFloat() * 2 * PI.toFloat()
            sr[i] = 0.12f + r.nextFloat() * 0.9f
            sz[i] = r.nextFloat()
            sb[i] = 0.4f + r.nextFloat() * 0.6f
        }
        tint(null)
    }

    /** The edge light's and the stars' colours, from the cover; fire for a song without one. */
    private fun tint(c: Cover?) {
        val hue = if (c == null) 16f else c.hue
        fun hsv(h: Float, s: Float) = Color.HSVToColor(floatArrayOf((h + 360) % 360, s, 1f))
        val a = if (hue == null) Color.WHITE else if (constellation) hsv(hue + 14, 0.62f) else hsv(hue, 0.1f)
        val b = if (hue == null) Color.rgb(223, 233, 255) else if (constellation) hsv(hue - 10, 0.75f) else hsv(hue, 0.28f)
        tint = if (hue == null) Color.rgb(255, 196, 206) else hsv(hue, 0.3f)
        fun at(color: Int, alpha: Float) = Color.argb((alpha * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color))
        sweep = SweepGradient(
            0f, 0f,
            intArrayOf(at(a, 0f), at(b, 0f), at(a, 0.75f), at(a, 1f), at(a, 0.7f), at(b, 0.12f), at(a, 0f), at(a, 0.3f), at(a, 0.5f), at(b, 0.1f), at(a, 0f)),
            floatArrayOf(0f, 0.06f, 0.16f, 0.3f, 0.46f, 0.56f, 0.62f, 0.72f, 0.8f, 0.9f, 1f),
        )
    }

    private fun resize(width: Float, height: Float) {
        if (width == w && height == h) return
        w = width
        h = height
        k = if (w > h) min(w / 900f, h / 480f) else min(w / 390f, h / 760f)
        art.clear()
        maps.clear()
        halo = null
        line = null
        mask.shader = LinearGradient(
            0f, 0f, 0f, h * SHARP, intArrayOf(Color.argb(225, 0, 0, 0), Color.argb(178, 0, 0, 0), 0), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
        )
        vignette.shader = RadialGradient(
            w / 2, h * 0.47f, hypot(w, h) * 0.55f,
            intArrayOf(Color.argb(30, 4, 4, 10), Color.argb(45, 4, 4, 10), Color.argb(if (constellation) 150 else 205, 4, 4, 10)),
            floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP,
        )
        blank.shader = LinearGradient(0f, 0f, w, h, intArrayOf(Color.rgb(96, 30, 8), Color.rgb(44, 10, 14), Color.rgb(14, 6, 12)), null, Shader.TileMode.CLAMP)
    }

    override fun draw(ds: DrawScope, s: VisualState) {
        if (ds.size.width <= 0 || ds.size.height <= 0) return
        resize(ds.size.width, ds.size.height)
        val c = ds.drawContext.canvas.nativeCanvas
        c.drawColor(Color.rgb(7, 6, 11))
        if (fade < 1f) ground(c, before, 1f, s.time)
        ground(c, cover, smooth(fade), s.time)
        c.drawRect(0f, 0f, w, h, vignette)
        val l = words
        if (constellation) farStars(c, s.time) else {
            wisps(c, s.time)
            streaks(c, (if (s.paused) 0f else speed(l, sungAt)) + hit * 9f)
        }
        // Words and title move up, and shrink a little, clear of an open panel.
        val room = (1 - clear / h).coerceIn(0.5f, 1f)
        c.save()
        c.scale(room, room, w / 2, 0f)
        if (l != null && titleShown < 0.98f) if (constellation) constellation(c, l, s) else fly(c, l, sungAt)
        if (titleShown > 0.02f) title(c, titleShown)
        c.restore()
        edgeLight(c, s)
        corner(c)
    }

    private fun ground(c: Canvas, cover: Cover?, alpha: Float, t: Float) {
        val a = (alpha * 255).toInt()
        if (cover == null) {
            blank.alpha = a
            c.drawRect(0f, 0f, w, h, blank)
            return
        }
        paint.alpha = a
        if (constellation) {
            val m = max(w, h) * (1.1f + 0.04f * sin(t * 0.06f))
            val x = (w - m) / 2 + sin(t * 0.05f) * m * 0.025f
            val y = -(m - h) * (if (w > h) 0.36f else 0.5f) + cos(t * 0.043f) * m * 0.015f
            rect.set(x, y, x + m, y + m)
            c.drawBitmap(cover.sharp, null, rect, paint)
            c.drawColor(Color.argb((107 * alpha).toInt(), 8, 6, 12))
            return
        }
        val m = max(w * 1.05f, h * 1.02f) * (1.06f + 0.03f * sin(t * 0.11f))
        val x = (w - m) / 2 + sin(t * 0.09f) * m * 0.015f
        val y = -(m - h) * if (w > h) 0.24f + 0.2f * sin(t * 0.16f) else 0.5f
        rect.set(x, y, x + m, y + m)
        c.drawBitmap(cover.soft, null, rect, paint)
        // Sharp along the top, melting into the blur: the words fly over colour, not detail.
        val layer = c.saveLayerAlpha(0f, 0f, w, h * SHARP, a)
        paint.alpha = 255
        c.drawBitmap(cover.sharp, null, rect, paint)
        c.drawRect(0f, 0f, w, h * SHARP, mask)
        c.restoreToCount(layer)
    }

    // Starlight -------------------------------------------------------------------------------------

    private fun fly(c: Canvas, l: SungWords, t: Double) {
        val u = l.camera(t)
        val v = abs(u - l.camera(t - SHUTTER))
        for (i in min(l.size - 1, u.toInt() + 5) downTo max(0, u.toInt() - 1)) {
            val d = i - u
            var a = if (d < 0) (1 + d * 1.15f).coerceIn(0f, 1f) else if (d < 0.6f) 1f else (1.12f - d * 0.27f).coerceIn(0f, 1f) * 0.8f
            if (d > 0.15f) a *= ((2.4 - (l.at[i] - t)) / 0.5).toFloat().coerceIn(0f, 1f)
            a *= 1 - titleShown
            if (a <= 0.01f) continue
            val smear = v * if (d < -0.05f) 1.5f else 1f
            if (smear < 0.012f) {
                word(c, l, i, u, a)
                continue
            }
            // Motion blur: the word as it was over the last moments, laid over itself.
            val n = ((if (d < 0) 26 else 10) * quality).toInt().coerceAtLeast(5)
            for (j in 0 until n) word(c, l, i, u - smear * 1.5f * j / n, a * 2.3f / n)
        }
    }

    /** Word [i] seen from [u]: its size and its distance from the vanishing point both follow its depth. */
    private fun word(c: Canvas, l: SungWords, i: Int, u: Float, alpha: Float) {
        val d = i - u
        val scale = if (d >= 0) 1 / (1 + d * 0.62f + d * d * 0.06f) else 1 / max(0.06f, 1 + d * 1.02f)
        if (scale > 9f) return
        val wide = w > h
        val a = artOf(l, i).bitmap
        c.save()
        c.translate(
            w / 2 + (if (i % 2 == 1) 1 else -1) * w * (if (wide) 0.075f else 0.085f) * scale,
            vanishY() + h * (if (wide) 0.4f else 0.3f) * scale,
        )
        c.scale(scale, scale)
        paint.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        c.drawBitmap(a, -a.width / 2f, -a.height / 2f, paint)
        c.restore()
    }

    private fun vanishY() = h * if (w > h) 0.21f else 0.27f

    private fun streaks(c: Canvas, v: Float) {
        val vx = w / 2
        val vy = vanishY()
        val reach = hypot(w, h) * 0.17f
        stroke.color = Color.WHITE
        for (i in 0 until (STARS * quality).toInt()) {
            val raw = sz[i] - travel * 0.22f
            val z = raw - floor(raw)
            val near = 0.1f + z * z * 1.5f
            val far = near + 0.004f + min(0.5f, v * 0.028f) * (0.25f + z)
            val x = cos(sa[i]) * sr[i] * reach
            val y = sin(sa[i]) * sr[i] * reach
            val x1 = vx + x / near
            val y1 = vy + y / near
            if (x1 < -40 || x1 > w + 40 || y1 < -40 || y1 > h + 40) continue
            val a = min(1f, (1 - z) * 1.6f) * min(1f, z * 9) * sb[i] * (0.5f + 0.35f * min(1f, v / 6) + hit * 0.4f)
            stroke.alpha = (a * 255).toInt().coerceIn(0, 255)
            stroke.strokeWidth = (0.5f / near).coerceIn(0.5f, 1.9f) * k
            c.drawLine(x1, y1, vx + x / far, vy + y / far, stroke)
        }
    }

    /** Three faint curls of light, like smoke. */
    private fun wisps(c: Canvas, t: Float) {
        stroke.color = Color.WHITE
        val l = min(w, h) * 0.42f
        for (j in 0 until 3) {
            val u = t * 0.1f + j * 2.1f
            val x = w * (0.2f + 0.3f * j + 0.08f * sin(u))
            val y = h * (0.3f + 0.26f * j + 0.05f * cos(u * 1.3f))
            path.rewind()
            path.moveTo(x - l / 2, y + l * 0.15f * sin(u))
            path.cubicTo(x - l * 0.1f, y - l * 0.5f * cos(u), x + l * 0.1f, y + l / 2, x + l / 2, y - l * 0.2f * sin(u * 1.4f))
            stroke.alpha = (4.6f * (0.6f + 0.4f * sin(u * 2))).toInt()
            for (width in WISP) {
                stroke.strokeWidth = width * k
                c.drawPath(path, stroke)
            }
        }
    }

    // Constellation ---------------------------------------------------------------------------------

    private fun constellation(c: Canvas, l: SungWords, s: VisualState) {
        val t = sungAt
        val i = l.indexAt(t + 0.12)
        if (i < 0) return
        val g = l.groupOf(i)
        if (g > 0) {
            val last = l.groups[g] - 1
            map(c, l, g - 1, s, 1 - smooth(((t - l.at[last + 1] + 0.1) / 0.5).toFloat()) - left(l, last, t))
        }
        map(c, l, g, s, 1 - left(l, l.groups[g + 1] - 1, t))
    }

    /** 0..1: how far a map whose last word is [last] has faded because the singing stopped. */
    private fun left(l: SungWords, last: Int, t: Double) =
        if (!l.stops[last]) 0f else smooth(((t - l.at[last] - l.held[last] - 0.9) / 0.8).toFloat())

    private fun map(c: Canvas, l: SungWords, g: Int, s: VisualState, shown: Float) {
        val alpha = shown * (1 - titleShown)
        if (alpha <= 0.01f) return
        val t = sungAt
        val from = l.groups[g]
        val n = l.groups[g + 1] - from
        val m = maps[g] ?: starMap(
            FloatArray(n) { artOf(l, from + it).width }, FloatArray(n) { artOf(l, from + it).px * 1.15f }, w, h, 12 * k, 97 * g + l.size,
        ).also { maps[g] = it }
        for (j in 1 until n) {
            val age = (t - l.at[from + j]).toFloat()
            val grown = eased((age + 0.16f) / 0.34f)
            if (grown <= 0f) break
            val on = (1 - (age - l.held[from + j]) / 0.5f).coerceIn(0f, 1f)
            val x0 = m.x[j - 1] + driftX(s.time, j - 1)
            val y0 = m.y[j - 1] + driftY(s.time, j - 1)
            stroke.color = LINE
            stroke.alpha = (255 * alpha * (0.38f + 0.45f * on)).toInt()
            stroke.strokeWidth = (1 + 0.5f * on) * k
            c.drawLine(x0, y0, x0 + (m.x[j] + driftX(s.time, j) - x0) * grown, y0 + (m.y[j] + driftY(s.time, j) - y0) * grown, stroke)
        }
        for (j in 0 until n) {
            val age = (t - l.at[from + j]).toFloat()
            if (age < -0.08f) break
            val big = l.big[from + j]
            val on = 1 - smooth((age - l.held[from + j]) / 0.45f)
            val born = eased((age + 0.08f) / 0.2f)
            val x = m.x[j] + driftX(s.time, j)
            val y = m.y[j] + driftY(s.time, j)
            val r = (if (big) 9f else 6.5f) * k * (1 + 0.75f * on)
            if (on > 0.01f) {
                // A ring spreading from the star while its word is sung, over a soft glow.
                fill.color = tint
                fill.alpha = (255 * alpha * on * 0.1f).toInt()
                for (q in 3 downTo 1) c.drawCircle(x, y, r * q * 0.9f, fill)
                val ring = (max(0f, age) % 0.95f) / 0.95f
                stroke.color = tint
                stroke.strokeWidth = 1.3f * k
                stroke.alpha = (255 * alpha * on * (1 - ring) * 0.9f).toInt()
                c.drawCircle(x, y, r * (0.9f + 1.5f * ring), stroke)
            }
            fill.color = if (on > 0.5f) tint else RESTING
            fill.alpha = (255 * alpha * (0.75f + 0.25f * on)).toInt()
            val size = r * born * (1 + 0.12f * s.kick * on + 0.3f * hit)
            c.save()
            c.translate(x, y)
            c.scale(size, size)
            c.drawPath(star, fill)
            c.restore()

            val a = artOf(l, from + j)
            val rest = if (big) 0.6f else 0.65f
            val scale = (rest + (1 - rest) * on) * (0.8f + 0.2f * born)
            val off = r + a.px * scale * 0.62f + 3 * k
            c.save()
            c.translate(x, if (m.above[j]) y - off else y + off)
            c.scale(scale, scale)
            paint.alpha = (255 * alpha * born * (0.78f + 0.22f * on)).toInt()
            c.drawBitmap(a.bitmap, -a.bitmap.width / 2f, -a.bitmap.height / 2f, paint)
            c.restore()
        }
    }

    private fun eased(x: Float) = 1 - (1 - x.coerceIn(0f, 1f)).pow(3)
    private fun driftX(t: Float, i: Int) = sin(t * 0.35f + i * 1.7f) * 2.5f * k
    private fun driftY(t: Float, i: Int) = cos(t * 0.31f + i) * 2.5f * k

    /** A few tiny stars, and a shooting one now and then. */
    private fun farStars(c: Canvas, t: Float) {
        fill.color = Color.WHITE
        for (i in 0 until 22) {
            fill.alpha = (255 * (0.27f + 0.15f * sin(t * sb[i] * 2 + i) + 0.4f * hit)).toInt().coerceIn(0, 255)
            c.drawCircle((sz[i] * 7.3f + t * 0.002f) % 1f * w, sa[i] * 1.7f % 1f * h, 0.9f * k, fill)
        }
        val p = t % 6.5f / 0.55f
        if (p >= 1f) return
        val n = (t / 6.5f).toInt() % STARS
        val x = w * (0.1f + 0.6f * sz[n]) + 90 * k * p
        val y = h * (0.1f + 0.3f * sb[n]) + 60 * k * p
        stroke.color = Color.WHITE
        stroke.alpha = (180 * sin(p * PI.toFloat())).toInt().coerceIn(0, 255)
        stroke.strokeWidth = 1.2f * k
        c.drawLine(x, y, x + 34 * k, y + 23 * k, stroke)
    }

    // Both ------------------------------------------------------------------------------------------

    /** A light running round the screen's edge, brighter on the kick and on a drop. */
    private fun edgeLight(c: Canvas, s: VisualState) {
        val g = sweep ?: return
        turn.setRotate(s.time * 43f % 360f)
        turn.postTranslate(w / 2, h / 2)
        g.setLocalMatrix(turn)
        edge.shader = g
        edge.alpha = (255 * (0.65f + 0.1f * s.kick + 0.3f * hit)).toInt().coerceIn(0, 255)
        rect.set(0f, 0f, w, h)
        val halo = halo ?: haloOf().also { halo = it }
        c.drawBitmap(halo, null, rect, edge)
    }

    /** The edge light's shape, drawn once: a bright rim and its glow fading inwards. The light's colours shine through it. */
    private fun haloOf(): Bitmap {
        val b = Bitmap.createBitmap((w / 3).toInt().coerceAtLeast(1), (h / 3).toInt().coerceAtLeast(1), Bitmap.Config.ALPHA_8)
        val c = Canvas(b)
        c.scale(b.width / w, b.height / h)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val r = if (TV) 0f else 24 * k
        for (i in 0 until 26) {
            p.strokeWidth = (84 * (1 - i / 26f).pow(1.5f) + 5) * k
            p.alpha = (255 * (0.02f + 0.03f * i / 26)).toInt()
            c.drawRoundRect(0f, 0f, w, h, r, r, p)
        }
        p.strokeWidth = 6 * k
        p.alpha = 255
        c.drawRoundRect(0f, 0f, w, h, r, r, p)
        return b
    }

    /** The song in the corner, small; while the next one mixes in, that too. */
    private fun corner(c: Canvas) {
        if (infoShown < 0.02f || title.isEmpty()) return
        val wide = w > h
        text.typeface = MEDIUM
        text.textSize = (if (wide) 14 else 13) * k
        text.textSkewX = 0f
        val x = w * if (wide) 0.05f else 0.07f
        if (line == null) {
            val room = w * if (wide) 0.42f else 0.86f
            line = TextUtils.ellipsize(if (artist.isBlank()) title else "$title · $artist", text, room, TextUtils.TruncateAt.END).toString()
            nextLine = next?.let { TextUtils.ellipsize("Next: $it", text, room, TextUtils.TruncateAt.END).toString() }
        }
        text.setShadowLayer(4 * k, 0f, 0f, Color.BLACK)
        text.color = Color.WHITE
        text.alpha = (255 * 0.6f * infoShown).toInt()
        val y = h * if (wide) 0.94f else 0.965f
        c.drawText(line.orEmpty(), x, y, text)
        nextLine?.let { if (wide) c.drawText(it, w - x - text.measureText(it), y, text) else c.drawText(it, x, y - 20 * k, text) }
        text.clearShadowLayer()
    }

    /** The song's name in the middle: for songs without timed words, and before the first one. */
    private fun title(c: Canvas, alpha: Float) {
        if (title.isEmpty()) return
        text.textSkewX = 0f
        text.setShadowLayer(8 * k, 0f, 0f, Color.argb(160, 0, 0, 0))
        centred(c, title, 50 * k, BLACK, h * 0.5f, 0.95f * alpha)
        if (artist.isNotBlank()) centred(c, artist, 20 * k, MEDIUM, h * 0.5f + 34 * k, 0.7f * alpha)
        text.clearShadowLayer()
    }

    /** One line in the middle at [y], smaller if it is long, cut if it is very long. */
    private fun centred(c: Canvas, what: String, size: Float, face: Typeface, y: Float, alpha: Float) {
        text.typeface = face
        text.textSize = size
        val room = w * 0.84f
        val full = text.measureText(what)
        if (full > room) text.textSize = size * max(0.45f, room / full * 0.99f)
        val cut = if (text.measureText(what) > room) TextUtils.ellipsize(what, text, room, TextUtils.TruncateAt.END).toString() else what
        text.color = Color.WHITE
        text.alpha = (255 * alpha).toInt()
        c.drawText(cut, (w - text.measureText(cut)) / 2, y, text)
    }

    /** Word [i], drawn once at the largest size it is shown sharp. */
    private fun artOf(l: SungWords, i: Int): WordArt {
        art[i]?.let { return it }
        val wide = w > h
        text.typeface = if (constellation) BOLD else BLACK
        text.textSkewX = if (constellation) 0f else -0.1f
        text.letterSpacing = if (constellation) -0.01f else -0.035f
        var px = k * if (constellation) (if (wide) 25f else 21f) * (if (l.big[i]) 1.75f else 1.12f) else if (wide) 112f else 98f
        text.textSize = px
        val room = w * if (constellation) 0.6f else if (wide) 0.5f else 0.76f
        val full = text.measureText(l.text[i])
        if (full > room) px *= room / full
        text.textSize = px
        val width = text.measureText(l.text[i])
        val pad = px * 0.3f
        val b = Bitmap.createBitmap((width + 2 * pad).toInt() + 1, (px * 1.5f).toInt() + 1, Bitmap.Config.ARGB_8888)
        text.color = if (constellation) SUNG else Color.WHITE
        text.setShadowLayer(px * 0.14f, 0f, 0f, Color.argb(if (constellation) 190 else 90, 0, 0, 0))
        val m = text.fontMetrics
        Canvas(b).drawText(l.text[i], pad, b.height / 2f - (m.ascent + m.descent) / 2, text)
        text.clearShadowLayer()
        text.letterSpacing = 0f
        return WordArt(b, width, px).also { art[i] = it }
    }

    private companion object {
        const val STARS = 90

        /** Seconds the words run ahead of the song's clock: drawing a frame and reading a word both take time. */
        const val LEAD = 0.15

        /** How far down the screen Starlight's cover is still partly sharp. */
        const val SHARP = 0.4f

        /** Seconds one frame's motion blur covers. */
        const val SHUTTER = 0.022
        val WISP = floatArrayOf(34f, 24f, 15f, 8f, 3f)
        val LINE = Color.rgb(242, 244, 255)
        val SUNG = Color.rgb(234, 241, 255)
        val RESTING = Color.rgb(201, 206, 222)
        val TV = BuildConfig.FLAVOR_device == "tv"

        val BLACK = face(900, "sans-serif-black")
        val BOLD = face(650, "sans-serif-medium")
        val MEDIUM = face(600, "sans-serif-medium")

        fun face(weight: Int, old: String): Typeface =
            if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, weight, false) else Typeface.create(old, Typeface.NORMAL)

        fun decode(path: String): Cover? {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, size)
            var sample = 1
            while (max(size.outWidth, size.outHeight) / (sample * 2) >= 900) sample *= 2
            val full = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            // The middle square: some covers are wide video stills.
            val side = min(full.width, full.height)
            val sharp = Bitmap.createBitmap(full, (full.width - side) / 2, (full.height - side) / 2, side, side)
            // Down to a few pixels in halves, then up again in doubles: a deep, even blur for next to nothing.
            var soft = sharp
            while (soft.width > 20) soft = Bitmap.createScaledBitmap(soft, max(10, soft.width / 2), max(10, soft.height / 2), true)
            while (soft.width < 160) soft = Bitmap.createScaledBitmap(soft, soft.width * 2, soft.height * 2, true)
            return Cover(sharp, soft, coverHue(path))
        }
    }
}

/** Hands a [LyricScene] the song it hears: its words (which can arrive while it plays), its cover and its name. */
@Composable
internal fun LyricFeed(scene: LyricScene, songs: List<SongFace>, clearBottom: Dp) {
    val uri = scene.uri
    val song = songs.firstOrNull { it.uri == uri }
    val clear = with(LocalDensity.current) { clearBottom.toPx() }
    // The song mixing in; once it is the one heard, the one on its way out is not worth a line.
    val next = songs.getOrNull(1)?.takeIf { it.uri != uri }
    SideEffect { scene.name(song, next, clear) }
    LaunchedEffect(scene, uri) {
        scene.sing(null)
        while (uri.isNotEmpty()) {
            val words = withContext(Dispatchers.IO) { LyricsStore.get(uri)?.let(SungWords::of) }
            if (words != null) {
                scene.sing(words)
                break
            }
            delay(4000)
        }
    }
    LaunchedEffect(scene, uri, song?.cover) { if (uri.isNotEmpty()) scene.wear(song?.cover) }
    Box(Modifier.fillMaxSize().padding(top = 28.dp), contentAlignment = Alignment.TopCenter) {
        // "Word play “party”", before a mix on a word two songs share.
        scene.cue?.let {
            Text(
                it, color = androidx.compose.ui.graphics.Color(0xFFFFD9B8), fontSize = 15.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.background(androidx.compose.ui.graphics.Color(0xFF2A1810), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}
