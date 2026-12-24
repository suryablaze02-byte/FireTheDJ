package com.autodj.lab

import com.autodj.dj.MixMode
import com.autodj.dj.Recipe
import com.autodj.dj.fx.FxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LabPlanTest {
    private val loops = LabLoops(Files.createTempDirectory("lab").toFile())
    private val a = loops.a()
    private val b = loops.b()
    private val lyrics = { t: com.autodj.model.TrackInfo -> if (t.uri == a.track.uri) a.lyrics else b.lyrics }
    private fun ask(m: LabMove, bypass: Boolean = false, ignore: Boolean = false) = LabAsk(m, MixMode.TRICKSTER, 1, ignore, bypass)
    private val tease = LabMove.Mix(Recipe.VOCAL_TEASE)

    @Test
    fun theMadeLoopsPassEveryGateOfBothMoves() {
        val c = LabPlan.prepare(ask(LabMove.Cut), a.track, null, lyrics)
        assertTrue(c.gates.toString(), c.gates.all { it.ok })
        assertEquals(a.track.barTime(24) - a.track.beatSec, c.moment!!.triggerSec, 1e-9)
        val t = LabPlan.prepare(ask(tease), a.track, b.track, lyrics)
        assertTrue(t.gates.toString(), t.gates.all { it.ok })
        assertTrue(t.moment!!.transition!!.description, "“Fire” in both songs" in t.moment!!.transition!!.description)
        assertEquals("B's kick is its bar 17", b.track.barTime(16), t.moment!!.transition!!.entrySec + 2 * b.track.beatSec, 1e-9)
        assertNotNull(LabPlan.find(ask(tease), listOf(a.track, b.track), lyrics) { false })
    }

    @Test
    fun theSameRequestIsTheSameMoment() {
        for (m in LabMove.ALL) {
            fun key() = LabPlan.prepare(ask(m, ignore = true), a.track, b.track, lyrics).moment!!.let { x -> listOf(x.fromSec, x.triggerSec, x.endSec) + x.bars.flatMap { listOf(it.from, it.to) } }
            assertEquals(m.label, key(), key())
        }
    }

    @Test
    fun bypassKeepsTheMomentAndDropsTheMove() {
        val on = LabPlan.prepare(ask(tease), a.track, b.track, lyrics).moment!!
        val off = LabPlan.prepare(ask(tease, bypass = true), a.track, b.track, lyrics).moment!!
        assertEquals(on.fromSec, off.fromSec, 0.0)
        assertEquals(on.transition!!.exitSec, off.transition!!.exitSec, 0.0)
        assertTrue(on.bars.isNotEmpty() && off.bars.isEmpty())
    }

    @Test
    fun ignoringTheGatesPlaysSomethingWithoutLyrics() {
        assertNull(LabPlan.prepare(ask(tease), a.track, b.track) { null }.moment)
        val m = LabPlan.prepare(ask(tease, ignore = true), a.track, b.track) { null }.moment!!
        assertTrue(m.transition!!.aPlan.events.any { it.type == FxType.LOOP_ROLL })
        assertEquals("gates ignored", m.note)
    }

    @Test
    fun theLoopFilesAreAsLongAsTheirPlan() {
        loops.make()
        for (s in listOf(a, b)) {
            val f = File(java.net.URI(s.track.uri))
            assertEquals(s.track.durationSec, (f.length() - 44) / 4.0 / LabLoops.RATE, 0.001)
        }
        loops.delete()
    }
}
