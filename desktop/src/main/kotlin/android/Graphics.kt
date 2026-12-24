@file:Suppress("unused", "UNUSED_PARAMETER", "PackageDirectoryMismatch")

package android.graphics

import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontSlant
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontWidth
import org.jetbrains.skia.GradientStyle
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.Paragraph
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.Shadow
import org.jetbrains.skia.paragraph.TextStyle
import java.io.File
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.jetbrains.skia.Bitmap as SkBitmap
import org.jetbrains.skia.Canvas as SkCanvas
import org.jetbrains.skia.Paint as SkPaint
import org.jetbrains.skia.Path as SkPath
import org.jetbrains.skia.Shader as SkShader
import org.jetbrains.skia.Typeface as SkTypeface

// android.graphics over Skia, which is what Android draws with too: the visualizers' own drawing
// code runs unchanged. Only what they call is here.

object Color {
    const val BLACK = 0xFF000000.toInt()
    const val WHITE = -1
    const val TRANSPARENT = 0
    fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b
    fun rgb(r: Int, g: Int, b: Int) = argb(255, r, g, b)
    fun alpha(c: Int) = c ushr 24
    fun red(c: Int) = c shr 16 and 255
    fun green(c: Int) = c shr 8 and 255
    fun blue(c: Int) = c and 255

    fun HSVToColor(hsv: FloatArray) = HSVToColor(255, hsv)
    fun HSVToColor(alpha: Int, hsv: FloatArray): Int {
        val h = hsv[0].let { if (it < 0f || it >= 360f) 0f else it } / 60f
        val s = hsv[1].coerceIn(0f, 1f)
        val v = hsv[2].coerceIn(0f, 1f)
        val i = h.toInt()
        val f = h - i
        val p = v * (1 - s)
        val q = v * (1 - s * f)
        val t = v * (1 - s * (1 - f))
        val (r, g, b) = when (i) {
            0 -> Triple(v, t, p); 1 -> Triple(q, v, p); 2 -> Triple(p, v, t)
            3 -> Triple(p, q, v); 4 -> Triple(t, p, v); else -> Triple(v, p, q)
        }
        return argb(alpha, (r * 255).roundToInt(), (g * 255).roundToInt(), (b * 255).roundToInt())
    }

    fun colorToHSV(c: Int, out: FloatArray) {
        val r = red(c) / 255f
        val g = green(c) / 255f
        val b = blue(c) / 255f
        val hi = max(r, max(g, b))
        val d = hi - min(r, min(g, b))
        out[2] = hi
        out[1] = if (hi == 0f) 0f else d / hi
        out[0] = if (d == 0f) 0f else 60f * when (hi) {
            r -> ((g - b) / d).let { if (it < 0) it + 6 else it }
            g -> (b - r) / d + 2
            else -> (r - g) / d + 4
        }
    }
}

class RectF(@JvmField var left: Float = 0f, @JvmField var top: Float = 0f, @JvmField var right: Float = 0f, @JvmField var bottom: Float = 0f) {
    fun set(l: Float, t: Float, r: Float, b: Float) { left = l; top = t; right = r; bottom = b }
    internal val sk get() = Rect(left, top, right, bottom)
}

class Matrix {
    internal var m = Matrix33.IDENTITY
    fun setRotate(deg: Float) { m = Matrix33.makeRotate(deg) }
    fun postTranslate(x: Float, y: Float) { m = Matrix33.makeTranslate(x, y).makeConcat(m) }
}

class Path {
    internal val sk = SkPath()
    fun moveTo(x: Float, y: Float) { sk.moveTo(x, y) }
    fun lineTo(x: Float, y: Float) { sk.lineTo(x, y) }
    fun quadTo(a: Float, b: Float, c: Float, d: Float) { sk.quadTo(a, b, c, d) }
    fun cubicTo(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float) { sk.cubicTo(a, b, c, d, e, f) }
    fun close() { sk.closePath() }
    fun rewind() { sk.rewind() }
    fun reset() { sk.reset() }
}

class PorterDuff { enum class Mode(internal val sk: BlendMode) { ADD(BlendMode.PLUS), DST_IN(BlendMode.DST_IN) } }
class PorterDuffXfermode(internal val mode: PorterDuff.Mode)

abstract class Shader {
    enum class TileMode(internal val sk: FilterTileMode) { CLAMP(FilterTileMode.CLAMP) }

    protected abstract fun make(style: GradientStyle): SkShader
    private var made: SkShader? = null
    private var local = Matrix33.IDENTITY
    fun setLocalMatrix(m: Matrix) { local = m.m; made = null }
    internal val sk: SkShader get() = made ?: make(GradientStyle(FilterTileMode.CLAMP, true, local)).also { made = it }
}

class LinearGradient(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val colors: IntArray, val at: FloatArray?, val tile: TileMode) : Shader() {
    constructor(x0: Float, y0: Float, x1: Float, y1: Float, a: Int, b: Int, tile: TileMode) : this(x0, y0, x1, y1, intArrayOf(a, b), null, tile)
    override fun make(style: GradientStyle) = SkShader.makeLinearGradient(x0, y0, x1, y1, colors, at, style)
}

class RadialGradient(val x: Float, val y: Float, val r: Float, val colors: IntArray, val at: FloatArray?, val tile: TileMode) : Shader() {
    override fun make(style: GradientStyle) = SkShader.makeRadialGradient(x, y, r, colors, at, style)
}

class SweepGradient(val x: Float, val y: Float, val colors: IntArray, val at: FloatArray?) : Shader() {
    override fun make(style: GradientStyle) = SkShader.makeSweepGradient(x, y, 0f, 360f, colors, at, style)
}

/** AGSL is Skia's own shader language, so the phone's shaders compile as they are. */
class RuntimeShader(code: String) {
    private val effect = RuntimeEffect.makeForShader(code)
    private val builder = RuntimeShaderBuilder(effect)
    fun setFloatUniform(name: String, a: Float) = builder.uniform(name, a)
    fun setFloatUniform(name: String, a: Float, b: Float) = builder.uniform(name, a, b)
    fun make(): SkShader = builder.makeShader()
}

class Typeface private constructor(internal val style: FontStyle) {
    companion object {
        const val NORMAL = 0
        val DEFAULT = Typeface(FontStyle.NORMAL)
        fun create(family: Typeface, weight: Int, italic: Boolean) =
            Typeface(FontStyle(weight, FontWidth.NORMAL, if (italic) FontSlant.ITALIC else FontSlant.UPRIGHT))
        fun create(family: String, style: Int) = DEFAULT
        internal val fonts = FontCollection().setDefaultFontManager(FontMgr.default)
    }
}

open class Paint(flags: Int = 0) {
    enum class Style(internal val sk: PaintMode) { FILL(PaintMode.FILL), STROKE(PaintMode.STROKE) }
    enum class Cap(internal val sk: PaintStrokeCap) { ROUND(PaintStrokeCap.ROUND), BUTT(PaintStrokeCap.BUTT) }
    class FontMetrics(@JvmField val ascent: Float, @JvmField val descent: Float)

    internal val sk = SkPaint().apply { isAntiAlias = flags and ANTI_ALIAS_FLAG != 0 }
    var isFilterBitmap = flags and FILTER_BITMAP_FLAG != 0
    internal val sampling: SamplingMode get() = if (isFilterBitmap) SamplingMode.LINEAR else SamplingMode.DEFAULT

    var isAntiAlias by sk::isAntiAlias
    var color by sk::color
    var alpha: Int
        get() = sk.alpha
        set(v) { sk.alpha = v.coerceIn(0, 255) }
    var strokeWidth by sk::strokeWidth
    var strokeCap = Cap.BUTT
        set(v) { field = v; sk.strokeCap = v.sk }
    var style = Style.FILL
        set(v) { field = v; sk.mode = v.sk }
    var shader: Shader? = null
        set(v) { field = v; sk.shader = v?.sk }
    var xfermode: PorterDuffXfermode? = null
        set(v) { field = v; sk.blendMode = v?.mode?.sk ?: BlendMode.SRC_OVER }

    /** Skia's paint, with the shader as it stands now (its matrix may have moved since it was set). */
    internal fun ready(): SkPaint { shader?.let { sk.shader = it.sk }; return sk }

    // Text.
    var textSize = 12f
    var letterSpacing = 0f
    var textSkewX = 0f
    var typeface: Typeface? = null
    private var shadow: Shadow? = null
    fun setShadowLayer(r: Float, dx: Float, dy: Float, c: Int) { shadow = if (r > 0) Shadow(c, dx, dy, r * 0.57735 + 0.5) else null }
    fun clearShadowLayer() { shadow = null }

    /** [s] laid out on one line, with fallback fonts for scripts Segoe UI lacks. */
    internal fun line(s: String): Paragraph {
        val style = TextStyle().setFontSize(textSize).setFontStyle((typeface ?: Typeface.DEFAULT).style)
            .setFontFamilies(FAMILIES).setLetterSpacing(letterSpacing * textSize).setForeground(sk)
        shadow?.let { style.addShadow(it) }
        return ParagraphBuilder(ParagraphStyle(), Typeface.fonts).use { it.pushStyle(style).addText(s).build() }.layout(Float.POSITIVE_INFINITY)
    }

    fun measureText(s: String): Float = line(s).use { it.maxIntrinsicWidth }
    val fontMetrics: FontMetrics get() = line("X").use { p -> p.lineMetrics.first().let { FontMetrics(-it.ascent.toFloat(), it.descent.toFloat()) } }

    companion object {
        const val ANTI_ALIAS_FLAG = 1
        const val FILTER_BITMAP_FLAG = 2
        private val FAMILIES = arrayOf("Segoe UI Variable Display", "Segoe UI")
    }
}

class Bitmap internal constructor(internal val sk: SkBitmap, private val still: Boolean) {
    enum class Config { ARGB_8888, ALPHA_8 }
    enum class CompressFormat { PNG }

    val width get() = sk.width
    val height get() = sk.height

    private var shot: Image? = null

    /** The pixels as an image to draw, made again only when they have changed. */
    internal val image: Image get() = shot ?: Image.makeFromBitmap(sk).also { shot = it }
    internal fun changed() { shot?.close(); shot = null; sk.notifyPixelsChanged() }

    fun setPixels(px: IntArray, offset: Int, stride: Int, x: Int, y: Int, w: Int, h: Int) {
        if (stride == w && offset == 0 && x == 0 && y == 0 && w == width && h == height) {
            sk.installPixels(bytes(px))
        } else {
            val all = IntArray(width * height).also { getPixels(it) }
            for (r in 0 until h) System.arraycopy(px, offset + r * stride, all, (y + r) * width + x, w)
            sk.installPixels(bytes(all))
        }
        changed()
    }

    fun getPixel(x: Int, y: Int): Int = sk.getColor(x, y)
    private fun getPixels(out: IntArray) { for (y in 0 until height) for (x in 0 until width) out[y * width + x] = getPixel(x, y) }
    fun compress(f: CompressFormat, q: Int, out: OutputStream): Boolean {
        out.write(image.encodeToData(EncodedImageFormat.PNG)?.bytes ?: return false)
        return true
    }
    fun recycle() = Unit

    internal fun compose() = apply { if (still) sk.setImmutable() }

    companion object {
        /** An ALPHA_8 one is a stencil: drawing it paints the paint's own colours through it. */
        internal fun blank(w: Int, h: Int, type: ColorType = ColorType.BGRA_8888) = SkBitmap().apply {
            allocPixels(ImageInfo(w, h, type, ColorAlphaType.PREMUL))
            erase(0)
        }

        private fun bytes(px: IntArray): ByteArray {
            val out = ByteArray(px.size * 4)
            var k = 0
            for (c in px) {
                val a = c ushr 24
                // Colours arrive plain; Skia keeps them multiplied by their alpha.
                out[k++] = ((c and 255) * a / 255).toByte()
                out[k++] = ((c shr 8 and 255) * a / 255).toByte()
                out[k++] = ((c shr 16 and 255) * a / 255).toByte()
                out[k++] = a.toByte()
            }
            return out
        }

        fun createBitmap(w: Int, h: Int, c: Config) = Bitmap(blank(w, h, if (c == Config.ALPHA_8) ColorType.ALPHA_8 else ColorType.BGRA_8888), still = false)
        fun createBitmap(px: IntArray, w: Int, h: Int, c: Config) = Bitmap(blank(w, h).apply { installPixels(bytes(px)) }, still = true)
        fun createBitmap(src: Bitmap, x: Int, y: Int, w: Int, h: Int) =
            of(src.image, Rect.makeXYWH(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat()), w, h, SamplingMode.DEFAULT)
        fun createScaledBitmap(src: Bitmap, w: Int, h: Int, filter: Boolean) =
            of(src.image, Rect.makeWH(src.width.toFloat(), src.height.toFloat()), w, h, if (filter) FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR) else SamplingMode.DEFAULT)

        internal fun of(i: Image, part: Rect, w: Int, h: Int, sampling: SamplingMode): Bitmap {
            val b = blank(w, h)
            SkCanvas(b).use { it.drawImageRect(i, part, Rect.makeWH(w.toFloat(), h.toFloat()), sampling, null, true) }
            return Bitmap(b, still = true)
        }
    }
}

object BitmapFactory {
    class Options {
        var inJustDecodeBounds = false
        var inSampleSize = 1
        var outWidth = -1
        var outHeight = -1
    }

    fun decodeFile(path: String, o: Options? = null): Bitmap? =
        runCatching { File(path).readBytes() }.getOrNull()?.let { decodeByteArray(it, 0, it.size, o) }

    fun decodeStream(s: java.io.InputStream?): Bitmap? = s?.readBytes()?.let { decodeByteArray(it, 0, it.size) }

    fun decodeByteArray(b: ByteArray, from: Int, n: Int, o: Options? = null): Bitmap? = runCatching {
        if (o?.inJustDecodeBounds == true) {
            Data.makeFromBytes(b, from, n).use { d -> org.jetbrains.skia.Codec.makeFromData(d).use { o.outWidth = it.width; o.outHeight = it.height } }
            return null
        }
        val k = max(1, o?.inSampleSize ?: 1)
        Image.makeFromEncoded(if (from == 0 && n == b.size) b else b.copyOfRange(from, from + n)).use { i ->
            Bitmap.of(i, Rect.makeWH(i.width.toFloat(), i.height.toFloat()), max(1, i.width / k), max(1, i.height / k), FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR))
        }
    }.getOrNull()
}

class Canvas internal constructor(private val sk: SkCanvas, private val target: Bitmap?) {
    constructor(b: Bitmap) : this(SkCanvas(b.sk), b)

    enum class VertexMode(internal val sk: org.jetbrains.skia.VertexMode) {
        TRIANGLES(org.jetbrains.skia.VertexMode.TRIANGLES), TRIANGLE_STRIP(org.jetbrains.skia.VertexMode.TRIANGLE_STRIP)
    }

    private inline fun draw(what: () -> Unit) { what(); target?.changed() }

    fun save() = sk.save()
    fun restore() { sk.restore() }
    fun restoreToCount(n: Int) { sk.restoreToCount(n) }
    fun saveLayerAlpha(l: Float, t: Float, r: Float, b: Float, alpha: Int): Int =
        SkPaint().use { p -> p.alpha = alpha; sk.saveLayer(Rect(l, t, r, b), p) }
    fun translate(x: Float, y: Float) { sk.translate(x, y) }
    fun rotate(deg: Float) { sk.rotate(deg) }
    fun scale(x: Float, y: Float) { sk.scale(x, y) }
    fun scale(x: Float, y: Float, px: Float, py: Float) { sk.translate(px, py); sk.scale(x, y); sk.translate(-px, -py) }

    fun drawColor(c: Int) = draw { SkPaint().use { it.color = c; sk.drawPaint(it) } }
    fun drawRect(l: Float, t: Float, r: Float, b: Float, p: Paint) = draw { sk.drawRect(Rect(l, t, r, b), p.ready()) }
    fun drawRoundRect(l: Float, t: Float, r: Float, b: Float, rx: Float, ry: Float, p: Paint) = draw { sk.drawRRect(RRect.makeLTRB(l, t, r, b, rx, ry), p.ready()) }
    fun drawCircle(x: Float, y: Float, r: Float, p: Paint) = draw { sk.drawCircle(x, y, r, p.ready()) }
    fun drawLine(x0: Float, y0: Float, x1: Float, y1: Float, p: Paint) = draw { sk.drawLine(x0, y0, x1, y1, p.ready()) }
    fun drawPath(path: Path, p: Paint) = draw { sk.drawPath(path.sk, p.ready()) }

    fun drawBitmap(b: Bitmap, x: Float, y: Float, p: Paint?) = draw {
        val r = Rect.makeWH(b.width.toFloat(), b.height.toFloat())
        sk.drawImageRect(b.image, r, Rect.makeXYWH(x, y, r.width, r.height), p?.sampling ?: SamplingMode.DEFAULT, p?.ready(), true)
    }

    fun drawBitmap(b: Bitmap, src: RectF?, dst: RectF, p: Paint?) = draw {
        sk.drawImageRect(b.image, src?.sk ?: Rect.makeWH(b.width.toFloat(), b.height.toFloat()), dst.sk, p?.sampling ?: SamplingMode.DEFAULT, p?.ready(), true)
    }

    fun drawText(s: String, x: Float, y: Float, p: Paint) = draw { p.line(s).use {
        sk.save()
        sk.translate(x, y)
        if (p.textSkewX != 0f) sk.skew(p.textSkewX, 0f)
        it.paint(sk, 0f, -it.alphabeticBaseline)
        sk.restore()
    } }

    /** Colours, when given, are the picture (as on Android with a plain paint); otherwise the paint is. */
    fun drawVertices(
        mode: VertexMode, count: Int, verts: FloatArray, vertOffset: Int, texs: FloatArray?, texOffset: Int, colors: IntArray?, colorOffset: Int,
        indices: ShortArray?, indexOffset: Int, indexCount: Int, p: Paint,
    ) = draw {
        sk.drawVertices(
            mode.sk, verts.copyOfRange(vertOffset, vertOffset + count), colors?.copyOfRange(colorOffset, colorOffset + count / 2),
            texs?.copyOfRange(texOffset, texOffset + count), indices?.copyOfRange(indexOffset, indexOffset + indexCount),
            if (colors != null) BlendMode.DST else BlendMode.SRC, p.ready(),
        )
    }

    /** [b] stretched over a grid of [mw] by [mh] cells whose corners are [verts]. */
    fun drawBitmapMesh(b: Bitmap, mw: Int, mh: Int, verts: FloatArray, vertOffset: Int, colors: IntArray?, colorOffset: Int, p: Paint) = draw {
        val points = (mw + 1) * (mh + 1)
        val tex = FloatArray(points * 2) { k ->
            val i = k / 2
            if (k % 2 == 0) (i % (mw + 1)) * b.width / mw.toFloat() else (i / (mw + 1)) * b.height / mh.toFloat()
        }
        val index = ShortArray(mw * mh * 6)
        var n = 0
        for (y in 0 until mh) for (x in 0 until mw) {
            val a = y * (mw + 1) + x
            val c = a + mw + 1
            for (q in intArrayOf(a, a + 1, c, a + 1, c + 1, c)) index[n++] = q.toShort()
        }
        b.image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, p.sampling, null).use { s ->
            SkPaint().use { q ->
                q.shader = s
                sk.drawVertices(org.jetbrains.skia.VertexMode.TRIANGLES, verts.copyOfRange(vertOffset, vertOffset + points * 2), null, tex, index, BlendMode.SRC, q)
            }
        }
    }
}

val androidx.compose.ui.graphics.Canvas.nativeCanvas: Canvas get() = Canvas(with(androidx.compose.ui.graphics.Unwrap) { sk() }, null)
