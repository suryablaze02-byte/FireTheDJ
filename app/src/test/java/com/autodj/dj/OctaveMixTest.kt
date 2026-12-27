package com.autodj.dj

import com.autodj.analysis.AudioFeatures
import com.autodj.analysis.Genres
import com.autodj.model.TrackInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OctaveMixTest {
    /** Big from bar 16 to its last 8; sung on [sung]. Fast songs get twice the bars, so all last about as long. */
    private fun track(
        name: String, bpm: Double, family: String = if (bpm > 130) Genres.DNB else Genres.HIPHOP, sung: IntRange = IntRange.EMPTY,
        keyPc: Int = 0, keyConfidence: Float = 0.8f, tempoMap: FloatArray = FloatArray(0), bars: Int = if (bpm > 130) 176 else 88, quiet: IntRange = IntRange.EMPTY,
    ) = TrackInfo(
        uri = name, title = name, artist = name, genre = family, genreFamily = family, genreConfidence = 0.9f, genreSource = "tag",
        durationSec = bars * 240.0 / bpm + 1.0, bpm = bpm, downbeatSec = 0.1, phraseOffsetBars = 0,
        barEnergy = FloatArray(bars) { if (it < 16 || it >= bars - 8 || it in quiet) 0.4f else 1f },
        introEndBar = 16, outroStartBar = bars - 8, dropBars = intArrayOf(), loudnessDb = -10.0,
        features = AudioFeatures(0.35, 2000.0, 0.95, 0.2, 1.6, 4.0, 0.2),
        vocalness = FloatArray(bars) { if (it in sung) 0.9f else 0.1f },
        keyPc = keyPc, keyMinor = false, keyConfidence = keyConfidence, hookBar = -1, tempoMap = tempoMap,
    )

    private val slow = track("slow", 87.0)
    private val fast = track("fast", 174.0)

    private fun plan(a: TrackInfo, b: TrackInfo, mode: MixMode = MixMode.SMOOTH, history: List<Recipe> = emptyList(), lift: Double = 0.0) =
        OctaveMix.plan(a, 0, 0.0, b, mode, history = history, lift = lift)

    private fun failed(r: OctaveMix.Result) = r.gates.firstOrNull { !it.ok }?.name.also { assertNull(r.transition) }

    @Test
    fun knowsDoubleAndHalfFromAnythingElse() {
        fun kind(from: Double, to: Double, tolerance: Double = OctaveMix.TRICKSTER_TOLERANCE) =
            OctaveMix.kind(track("a", from, Genres.POP), track("b", to, Genres.POP), tolerance)
        assertEquals(Recipe.DOUBLE_TIME, kind(87.0, 174.0))
        assertEquals(Recipe.DOUBLE_TIME, kind(70.0, 140.0))
        assertEquals(Recipe.HALF_TIME, kind(174.0, 87.0))
        assertNull(kind(87.0, 160.0))
        assertNull(kind(87.0, 87.0))
        assertNull(kind(124.0, 128.0))
        // Smooth takes 2% either way, Trickster 4%.
        val smooth = OctaveMix.SMOOTH_TOLERANCE
        assertEquals(Recipe.DOUBLE_TIME, kind(100.0, 204.0, smooth))
        assertEquals(Recipe.DOUBLE_TIME, kind(100.0, 196.0, smooth))
        assertNull(kind(100.0, 204.2, smooth))
        assertEquals(Recipe.DOUBLE_TIME, kind(100.0, 208.0))
        assertNull(kind(100.0, 208.2))
        assertEquals(Recipe.HALF_TIME, kind(204.0, 100.0 * 1.04))
        assertNull(kind(200.0, 104.2))
    }

    @Test
    fun drumAndBassReadAtHalfItsSpeedStillCountsAsDouble() {
        val misread = track("dnb", 87.0, Genres.DNB)
        assertEquals(Recipe.DOUBLE_TIME, OctaveMix.kind(slow, misread, OctaveMix.SMOOTH_TOLERANCE))
        assertNull(OctaveMix.kind(fast, misread, OctaveMix.SMOOTH_TOLERANCE))
        val t = plan(slow, misread).transition!!
        assertEquals("its measured grid runs one to one", 1.0, t.tempoMultiple, 0.0)
        assertTrue(t.description, "87 → 174 BPM · ×2" in t.description)
    }

    @Test
    fun startsOnAPhraseOnTheNextSongsBigSection() {
        for ((a, b, text) in listOf(Triple(slow, fast, "87 → 174 BPM · ×2"), Triple(fast, slow, "174 → 87 BPM · ×½"))) for (mode in MixMode.entries) {
            val r = plan(a, b, mode)
            val t = r.transition
            assertNotNull(r.gates.toString(), t)
            t!!
            assertEquals(if (a === slow) Recipe.DOUBLE_TIME else Recipe.HALF_TIME, t.recipe)
            assertTrue(t.description, t.recipe.label in t.description && text in t.description)
            assertTrue(a.isPhraseStart(t.exitBar))
            assertEquals(16, t.entryBar)
            // Every beat of the slow song falls on every second beat of the fast one.
            for (n in 0..31) {
                val sec = t.exitSec + n * slow.beatSec
                val beatA = (sec - a.downbeatSec) / a.beatSec
                val beatB = (t.entrySec + (sec - t.exitSec) - b.downbeatSec) / b.beatSec
                val fastBeat = if (a === fast) beatA else beatB
                assertEquals(0.0, abs(fastBeat - 2 * Math.rint(fastBeat / 2)), 1e-6)
            }
            assertNull("already exactly double: nobody changes speed", t.aSpeedRamp)
            assertEquals("B at its own tempo", 1.0, t.speedForB(a, b, 1.0), 1e-9)
        }
    }

    @Test
    fun theBassSwapsOnAPhraseWithNeverTwoBasslinesOrTwoFullSongs() {
        for ((a, b) in listOf(slow to fast, fast to slow)) {
            val t = plan(a, b).transition!!
            val swap = t.phases[1].startSec
            assertEquals("8 bars of the slow song together", 8 * slow.barSec, swap - t.exitSec, 1e-6)
            assertTrue(a.isPhraseStart(a.barAt(swap + 0.01)))
            assertTrue(b.isPhraseStart(b.barAt(t.entrySec + swap - t.exitSec + 0.01)))
            var before = 1.0
            var s = t.exitSec
            while (s <= t.endSec) {
                val y = t.entrySec + (s - t.exitSec)
                val (aG, bG) = t.aPlan.gain.at(s) to t.bPlan.gain.at(y)
                val (aB, bB) = t.aPlan.bass.at(s) to t.bPlan.bass.at(y)
                assertFalse("two basslines at $s", aB > 0.55f && bB > 0.55f)
                assertFalse("two full songs at $s", aG > 0.75f && bG > 0.75f)
                val power = (aG * aG + bG * bG).toDouble()
                assertTrue("level $power at $s", power in 0.95..1.15 && abs(power - before) < 0.06)
                before = power
                s += 0.02
            }
            assertEquals(1f, t.bPlan.gain.at(t.entrySec + (t.endSec - t.exitSec)), 1e-3f)
            assertEquals(1f, t.bPlan.bass.at(t.entrySec + (t.endSec - t.exitSec)), 1e-3f)
            assertTrue("nothing else plays in the overlap", t.aPlan.events.isEmpty() && t.bPlan.events.isEmpty())
        }
    }

    @Test
    fun theOutgoingSongEasesTheLastFewPercentAndTheNewOneNever() {
        val b = track("b", 172.0)
        val t = plan(slow, b).transition!!
        val ease = t.aSpeedRamp!!
        assertEquals(172.0 / 174.0, ease.to.toDouble(), 1e-5)
        assertTrue("steady before B lines up", ease.end <= t.exitSec - 6)
        assertEquals(1.0, t.speedForB(slow, b, ease.to.toDouble()), 1e-5)
        assertEquals("double or half the tempo", failed(plan(slow, track("b", 169.0))))
        assertNotNull(plan(slow, track("b", 169.0), MixMode.TRICKSTER).transition)
    }

    @Test
    fun isLeftOutWhereItCouldGoWrong() {
        assertEquals("double or half the tempo", failed(plan(slow, track("b", 160.0), MixMode.TRICKSTER)))
        assertEquals("keys fit", failed(plan(slow, track("b", 174.0, keyPc = 6))))
        val unclear = track("b", 174.0, keyConfidence = 0.1f)
        assertEquals("Smooth doesn't guess", "keys fit", failed(plan(slow, unclear)))
        assertNotNull(plan(slow, unclear, MixMode.TRICKSTER).transition)
        val wavering = track("b", 174.0, tempoMap = FloatArray(12) { if (it % 2 == 0) 174f else 128f })
        assertEquals("beat grids sure", failed(plan(slow, wavering)))
        val noDrop = track("b", 174.0, quiet = 0..100)
        assertEquals("a big section of the next song to start on", failed(plan(slow, noDrop)))
        val bothSing = plan(track("a", 87.0, sung = 0..87), track("b", 174.0, sung = 0..175), MixMode.TRICKSTER)
        assertEquals("one singer at a time", failed(bothSing))
        assertNotNull("one of them singing is fine", plan(track("a", 87.0, sung = 0..87), fast).transition)
    }

    @Test
    fun smoothPlaysItLessOften() {
        val ago = { n: Int -> listOf(Recipe.HALF_TIME) + List(n) { Recipe.PHASER_BLEND } }
        assertEquals("not used lately", failed(plan(slow, fast, history = ago(5))))
        assertNotNull(plan(slow, fast, history = ago(6)).transition)
        assertEquals("not used lately", failed(plan(slow, fast, MixMode.TRICKSTER, ago(2))))
        assertNotNull(plan(slow, fast, MixMode.TRICKSTER, ago(3)).transition)
    }

    @Test
    fun doubleTimeIsForALiftAndHalfTimeForARest() {
        assertTrue(plan(slow, fast, lift = 0.5).score > plan(slow, fast, lift = -0.5).score)
        assertTrue(plan(fast, slow, lift = -0.5).score > plan(fast, slow, lift = 0.5).score)
    }

    @Test
    fun thePlannerPicksItAndFallsBackOnceCalledOff() {
        for (mode in MixMode.entries) {
            val t = TransitionPlanner.plan(slow, 0, 0.0, fast, mode = mode, lift = 0.4)
            assertEquals("$mode", Recipe.DOUBLE_TIME, t.recipe)
            assertEquals("$mode", Recipe.HALF_TIME, TransitionPlanner.plan(fast, 0, 0.0, slow, mode = mode, lift = -0.4).recipe)
            val other = TransitionPlanner.plan(slow, 0, t.exitSec - 1, fast, mode = mode, lift = 0.4, octave = false)
            assertFalse(other.recipe in OctaveMix.RECIPES)
            assertTrue(other.exitSec > t.exitSec - 1)
        }
        for (b in listOf(track("b", 160.0), track("b", 87.0, Genres.HIPHOP))) {
            assertFalse(TransitionPlanner.plan(slow, 0, 0.0, b, mode = MixMode.TRICKSTER).recipe in OctaveMix.RECIPES)
        }
        assertEquals(Recipe.DOUBLE_TIME, TransitionPlanner.plan(slow, 0, 0.0, fast, forced = Recipe.DOUBLE_TIME).recipe)
        assertEquals("asked for on the wrong pair", Recipe.HARD_CUT, TransitionPlanner.plan(slow, 0, 0.0, fast, forced = Recipe.HALF_TIME).recipe)
    }

    @Test
    fun phaseIsMeasuredTwoToOneAndOneToTwo() {
        // A 10 s in on a beat of its own; B on the matching beat, 20 ms late or early.
        fun off(a: TrackInfo, b: TrackInfo, bBeats: Double, late: Double) =
            MixEngine.phaseOff(a, a.downbeatSec + 16 * a.beatSec, b, b.downbeatSec + bBeats * b.beatSec + late, TransitionPlanner.tempoMultiple(a.bpm, b.bpm))
        assertEquals(0.0, off(slow, fast, 32.0, 0.0), 1e-9)
        assertEquals(0.02, off(slow, fast, 32.0, 0.02), 1e-9)
        assertEquals(-0.02, off(slow, fast, 32.0, -0.02), 1e-9)
        assertEquals("a beat of the fast song out is the worst case, not in step", slow.beatSec / 2, abs(off(slow, fast, 33.0, 0.0)), 1e-9)
        assertEquals(0.0, off(fast, slow, 8.0, 0.0), 1e-9)
        assertEquals(0.02, off(fast, slow, 8.0, 0.02), 1e-9)
        assertEquals(slow.beatSec / 2, abs(off(fast, slow, 8.5, 0.0)), 1e-9)
    }

    @Test
    fun onlyBeatsThatStayApartEndTheMix() {
        val d = OctaveMix.Drift()
        assertFalse(d.lost(0, 0.06))
        assertFalse("phase lock is still closing it", d.lost(2900, 0.05))
        assertFalse("closed", d.lost(2950, 0.01))
        assertFalse(d.lost(3100, -0.06))
        assertTrue(d.lost(6200, -0.06))
    }

    @Test
    fun callingItOffLeavesThePlayingSongWholeAndNeverBringsTheBassIn() {
        for ((a, b) in listOf(slow to fast, fast to slow)) {
            val t = plan(a, b).transition!!
            val posA = t.exitSec + 6.0
            val out = OctaveMix.backOut(t, a, b, posA, t.entrySec + 6.0)!!
            assertEquals("no jump", t.aPlan.gain.at(posA), out.aPlan.gain.at(posA), 1e-6f)
            assertEquals("no jump", t.bPlan.gain.at(t.entrySec + 6.0), out.bPlan.gain.at(t.entrySec + 6.0), 1e-6f)
            assertEquals(1f, out.aPlan.gain.at(out.endSec), 0f)
            assertEquals(1f, out.aPlan.bass.at(out.endSec), 0f)
            assertEquals(0f, out.bPlan.gain.at(t.entrySec + 6.0 + out.endSec - posA), 1e-6f)
            assertEquals(0f, out.bPlan.bass.at(t.entrySec + 7.0), 0f)
            assertNull("once the basslines swap it is seen through", OctaveMix.backOut(t, a, b, t.phases[1].startSec, 0.0))
        }
    }
}
