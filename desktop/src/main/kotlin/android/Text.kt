@file:Suppress("unused", "PackageDirectoryMismatch")

package android.text

import android.graphics.Paint

class TextPaint(flags: Int = 0) : Paint(flags) { var density = 1f }

object TextUtils {
    enum class TruncateAt { END }
    fun ellipsize(s: CharSequence, p: TextPaint, room: Float, at: TruncateAt): CharSequence {
        if (p.measureText(s.toString()) <= room) return s
        var lo = 0
        var hi = s.length
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (p.measureText(s.substring(0, mid).trimEnd() + "…") <= room) lo = mid else hi = mid - 1
        }
        return s.substring(0, lo).trimEnd() + "…"
    }
}
