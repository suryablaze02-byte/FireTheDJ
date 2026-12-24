@file:Suppress("PackageDirectoryMismatch")

package android.icu.text

import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference

/** The ICU that comes with Windows (10 version 1903 and later), as Android has its own. */
class Transliterator private constructor(private val handle: Pointer) {
    @Synchronized
    fun transliterate(s: String): String {
        val room = s.length * 8 + 64
        val text = Memory(room * 2L).apply { setWideString(0, s) }
        val length = IntByReference(s.length)
        val limit = IntByReference(s.length)
        val error = IntByReference(0)
        icu.getFunction("utrans_transUChars").invokeVoid(arrayOf(handle, text, length, room, 0, limit, error))
        return if (error.value > 0) s else String(text.getCharArray(0, length.value))
    }

    companion object {
        private val icu by lazy { NativeLibrary.getInstance("icu") }
        fun getInstance(id: String): Transliterator {
            val error = IntByReference(0)
            val h = icu.getFunction("utrans_openU").invokePointer(arrayOf(WString(id), -1, 0, null, 0, null, error))
            check(error.value <= 0 && h != null) { "no $id" }
            return Transliterator(h)
        }
    }
}
