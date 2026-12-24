@file:Suppress("PackageDirectoryMismatch")

package androidx.activity.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState

/** Open pages that go back, newest last: the window's Esc key calls the newest. */
object BackStack {
    private val handlers = ArrayList<() -> Unit>()
    fun add(h: () -> Unit) { handlers += h }
    fun remove(h: () -> Unit) { handlers -= h }
    fun back(): Boolean = handlers.lastOrNull()?.let { it(); true } ?: false
}

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val current = rememberUpdatedState(onBack)
    if (enabled) DisposableEffect(Unit) {
        val h = { current.value() }
        BackStack.add(h)
        onDispose { BackStack.remove(h) }
    }
}
