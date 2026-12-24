@file:Suppress("PackageDirectoryMismatch")

package androidx.compose.ui.graphics

import android.graphics.Bitmap
import android.graphics.RuntimeShader

internal object Unwrap { fun Canvas.sk(): org.jetbrains.skia.Canvas = nativeCanvas }

fun Bitmap.asImageBitmap(): ImageBitmap = compose().sk.asComposeImageBitmap()

fun ImageBitmap.asAndroidBitmap(): Bitmap = Bitmap(asSkiaBitmap(), still = true)

fun ShaderBrush(shader: RuntimeShader): ShaderBrush = ShaderBrush(shader.make())
