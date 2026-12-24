package com.autodj.desktop

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.io.File
import java.util.UUID
import java.util.concurrent.FutureTask

/** The few things only Windows itself can do. */
object Windows {
    private val ole by lazy { NativeLibrary.getInstance("ole32") }

    /** Windows' own "Select folder" window over [owner]; null when it's closed without choosing. Blocks. */
    fun pickFolder(owner: Long, title: String): File? {
        // The dialog wants a thread set up its way; the caller's may not be.
        val job = FutureTask {
            ole.getFunction("CoInitializeEx").invokeInt(arrayOf(null, 2))
            try { choose(owner, title) } finally { ole.getFunction("CoUninitialize").invokeVoid(emptyArray()) }
        }
        Thread(job, "folder").apply { isDaemon = true; start() }
        return job.get()
    }

    private fun choose(owner: Long, title: String): File? {
        val out = PointerByReference()
        ok(ole.getFunction("CoCreateInstance").invokeInt(arrayOf(guid("DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7"), null, 1, guid("D57C7288-D4AD-4768-BE02-9D969532D960"), out)))
        val dialog = out.value
        try {
            val options = IntByReference()
            ok(dialog.call(10, options))
            ok(dialog.call(9, options.value or 0x20 or 0x40)) // folders, and only ones on a disk
            dialog.call(17, WString(title))
            if (dialog.call(3, Pointer.createConstant(owner)) != 0) return null
            ok(dialog.call(20, out))
            val item = out.value
            try {
                ok(item.call(5, 0x80058000.toInt(), out))
                return File(out.value.getWideString(0)).also { ole.getFunction("CoTaskMemFree").invokeVoid(arrayOf(out.value)) }
            } finally {
                item.call(2)
            }
        } finally {
            dialog.call(2)
        }
    }

    /** Method [n] of a COM object. */
    private fun Pointer.call(n: Int, vararg args: Any?): Int =
        Function.getFunction(getPointer(0).getPointer(n * 8L)).invokeInt(arrayOf(this, *args))

    private fun ok(code: Int) = check(code >= 0) { "Windows error 0x%08x".format(code) }

    private fun guid(s: String) = Memory(16).apply {
        val u = UUID.fromString(s)
        setInt(0, (u.mostSignificantBits ushr 32).toInt())
        setShort(4, (u.mostSignificantBits ushr 16).toShort())
        setShort(6, u.mostSignificantBits.toShort())
        for (i in 0..7) setByte(8L + i, (u.leastSignificantBits ushr (56 - 8 * i)).toByte())
    }
}
