package com.autodj.dj

import android.content.Context

/** Windows programs share the speakers: the mix may always play. */
class MixFocus(context: Context, private val listener: Listener) {
    interface Listener {
        fun onFocusLost(transient: Boolean)
        fun onFocusRegained()
    }

    fun request() = true
    fun abandon() = Unit
}

/** The phone keeps a set alive in the background with this; here the program itself does. */
class MixService
