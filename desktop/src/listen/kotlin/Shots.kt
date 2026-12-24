package com.autodj.desktop

import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.autodj.ui.Appearance
import com.autodj.ui.DjViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.system.exitProcess

/**
 * The real screens used without a window: <folder> <out dir> then steps: "add", "dark", "light", "x,y" to click, "wait:seconds", "mixing" (waits for one), "shot:name".
 */
@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>): Unit = App.prepare().run {
    runBlocking {
        val folder = File(args[0])
        val out = File(args[1]).apply { mkdirs() }
        withContext(Dispatchers.Main) {
            Appearance.load(App)
            val vm = DjViewModel(App)
            val owner = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry(this)
            }
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            val shell = Shell()
            val scene = ImageComposeScene(1280, 800, Density(1f), coroutineContext) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) { AppContent(vm, shell) }
            }
            val t0 = System.nanoTime()
            // By the clock, not by frames: without the graphics card a busy screen can take most of a second to draw.
            suspend fun run(sec: Double) {
                val end = System.nanoTime() + (sec * 1e9).toLong()
                do { scene.render(System.nanoTime() - t0).close(); delay(50) } while (System.nanoTime() < end)
            }
            run(1.0)
            for (step in args.drop(2)) when {
                step == "dark" || step == "light" -> { Appearance.setMatchPhone(App, false); Appearance.setLight(App, step == "light"); run(0.3) }
                step == "add" -> vm.addFolder(Uri.fromFile(folder))
                step == "mixing" -> { val end = System.nanoTime() + 240_000_000_000L; while (vm.engine.state.value.incoming == null && System.nanoTime() < end) run(0.5) }
                step.startsWith("wait:") -> run(step.drop(5).toDouble())
                step.startsWith("shot:") -> {
                    val image = scene.render(System.nanoTime() - t0)
                    File(out, step.drop(5) + ".png").writeBytes(image.encodeToData()!!.bytes)
                    val s = vm.engine.state.value
                    println("$step · library ${vm.library.value.size}, analysed ${vm.library.value.count { it.info != null }} · running ${s.running} · ${s.current?.title} at ${s.current?.positionSec}")
                }
                else -> {
                    val (x, y) = step.split(",").map { it.toFloat() }
                    scene.sendPointerEvent(PointerEventType.Move, Offset(x, y))
                    scene.sendPointerEvent(PointerEventType.Press, Offset(x, y))
                    run(0.1)
                    scene.sendPointerEvent(PointerEventType.Release, Offset(x, y))
                    run(0.5)
                }
            }
        }
        exitProcess(0)
    }
}
