package com.autodj.dj.fx

import android.content.Context
import java.io.InputStream

/**
 * The recorded sound effects: CC0 clips from freesound.org (see `docs/SOUND_CREDITS.md`),
 * stored in `res/raw` as 16-bit mono WAV at [RATE]. Loaded once; until then they play silent.
 */
object SfxSamples {
    const val RATE = 32000

    /** Each recorded effect's takes, by resource name. Slide whistle: take 0 slides up, take 1 down. */
    val NAMES: Map<FxType, List<String>> = mapOf(
        FxType.SHOUT to (0..9).map { "sfx_shout_$it" },
        FxType.CROWD to listOf("sfx_crowd_0", "sfx_crowd_1"),
        FxType.KACHING to listOf("sfx_kaching"),
        FxType.SLIDE_WHISTLE to listOf("sfx_slide_up", "sfx_slide_down"),
        FxType.WOLF_WHISTLE to listOf("sfx_wolf_whistle"),
        FxType.CLOWN_HORN to listOf("sfx_clown_horn"),
        FxType.HORN to listOf("sfx_horn"),
    )

    @Volatile
    var bank: Map<FxType, List<FloatArray>> = emptyMap()
        private set

    /** [open] returns a clip's WAV by resource name. */
    fun load(open: (String) -> InputStream) {
        if (bank.isNotEmpty()) return
        bank = NAMES.mapValues { (_, names) -> names.map { n -> open(n).use { parseWav(it.readBytes()) } } }
    }

    // No resource shrinking in this app, so looking the clips up by name is safe.
    fun load(context: Context) = load { name ->
        context.resources.openRawResource(context.resources.getIdentifier(name, "raw", context.packageName))
    }

    /** The samples of a 16-bit mono PCM WAV, -1..1. */
    fun parseWav(b: ByteArray): FloatArray {
        fun u32(i: Int) = (b[i].toInt() and 0xff) or (b[i + 1].toInt() and 0xff shl 8) or
            (b[i + 2].toInt() and 0xff shl 16) or (b[i + 3].toInt() and 0xff shl 24)
        require(String(b, 0, 4) == "RIFF" && String(b, 8, 4) == "WAVE") { "not a WAV" }
        var i = 12
        while (i + 8 <= b.size) {
            val size = u32(i + 4)
            if (String(b, i, 4) == "data") {
                val n = minOf(size, b.size - i - 8) / 2
                return FloatArray(n) { k ->
                    val lo = b[i + 8 + 2 * k].toInt() and 0xff
                    val hi = b[i + 9 + 2 * k].toInt()
                    ((hi shl 8) or lo) / 32768f
                }
            }
            i += 8 + size + (size and 1)
        }
        error("WAV has no data")
    }
}
