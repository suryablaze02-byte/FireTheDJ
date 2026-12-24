package com.autodj.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** The settings only the Windows app has, remembered across launches. */
object Prefs {
    private val file by lazy { App.getSharedPreferences("desktop", 0) }

    /** The app's own volume, 0..1. */
    var volume by saved(1f, { k, d -> file.getFloat(k, d) }, { k, v -> file.edit().putFloat(k, v).apply() })
    /** The sound output picked by name; empty follows Windows. */
    var output by saved("", { k, d -> file.getString(k, d) ?: d }, { k, v -> file.edit().putString(k, v).apply() })
    var matchLoudness by flag(true)
    var closeStemsWhenIdle by flag(true)
    var keepPlaying by flag(true)
    var restWhenMinimised by flag(true)
    var firstRunDone by flag(false)
    /** How many times faster than the music stems were separated last time; 0 until they have been. */
    var stemSpeed by saved(0f, { k, d -> file.getFloat(k, d) }, { k, v -> file.edit().putFloat(k, v).apply() })

    private fun flag(default: Boolean) = saved(default, { k, d -> file.getBoolean(k, d) }, { k, v -> file.edit().putBoolean(k, v).apply() })

    private fun <T> saved(default: T, read: (String, T) -> T, write: (String, T) -> Unit) = object : ReadWriteProperty<Any?, T> {
        private var loaded = false
        private var value by mutableStateOf(default)
        override fun getValue(thisRef: Any?, property: KProperty<*>): T {
            if (!loaded) synchronized(this) { if (!loaded) { value = read(property.name, default); loaded = true } }
            return value
        }
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            loaded = true
            this.value = value
            write(property.name, value)
        }
    }
}
