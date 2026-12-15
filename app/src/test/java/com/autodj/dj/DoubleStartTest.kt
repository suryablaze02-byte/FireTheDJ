package com.autodj.dj

import com.autodj.analysis.AudioFeatures
import com.autodj.analysis.Genres
import com.autodj.dj.fx.FxType
import com.autodj.model.TrackInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubleStartTest {
    private val features = AudioFeatures(0.35, 2000.0, 0.95, 0.2, 1.6, 4.0, 0.2)

    /** 112 bars: loud from bar 16 to 96 except a build in bars 44 to 48. Sung in [sung], else wordless. */
    private fun track(
        name: String,
        bpm: Double = 124.0,
        sung: IntRange = IntRange.EMPTY,
        family: String = Genres.HOUSE,
        keyPc: Int = 0,
        keyConfidence: Float = 0.8f,
        bars: Int = 112,
    ) = TrackInfo(
        uri = name, title = name, artist = "", genre = family, genreFamily = family,
        genreConfidence = 0.9f, genreSource = "tag",
        durationSec = 0.2 + bars * 240.0 / bpm + 1.0, bpm = bpm, downbeatSec = 0.2, phraseOffsetBars = 0,
        barEnergy = FloatArray(bars) { if (it < 16 || it >= 96 || it in 44 until 48) 0.4f else 1f },
        introEndBar = 16, outroStartBar = 96, dropBars = intArrayOf(),
        loudnessDb = -10.0, features = features,
        vocalness = FloatArray(bars) { if (it in sung) 0.9f else 0.1f },
        keyPc = keyPc, keyMinor = false, keyConfidence = keyConfidence, hookBar = -1,
        tempoMap = FloatArray(0),
    )

    private val beat = track("beat")
    private val singer = track("singer", 126.0, sung = 32 until 80)

    @Test
    fun theBeatIsWordlessAndTheVoiceLeadsIntoItsOwnDrop() {
        val p = DoubleStart.pair(beat, singer)!!
        assertTrue(beat.isPhraseStart(p.aStartBar) && singer.isPhraseStart(p.bStartBar))
        assertTrue(beat.energyIn(p.aStartBar, p.aDropBar) >= 0.75)
        // B sings from its first bar to its drop, which rises out of the build at bar 48.
        assertEquals(32, p.bStartBar)
        assertEquals(48, p.bDropBar)
        assertNull("a song that sings throughout can't be the beat", DoubleStart.pair(track("x", sung = 0 until 112), singer))
        assertNull("a song nobody sings on can't be the voice", DoubleStart.pair(singer, beat))
    }

    @Test
    fun aPlaysAloneThenUnderBsVoiceThenBsBeatLands() {
        val p = DoubleStart.pair(beat, singer)!!
        for (mode in MixMode.entries) {
            val t = DoubleStart.plan(p, mode)
            val a0 = beat.barTime(p.aStartBar)
            assertEquals(Recipe.DOUBLE_START, t.recipe)
            // 16 bars alone, 16 with the voice, 8 to leave.
            assertEquals(a0 + 16 * beat.barSec, t.exitSec, 1e-9)
            assertEquals(a0 + 40 * beat.barSec, t.endSec, 1e-9)
            val aDrop = a0 + 32 * beat.barSec
            val bDrop = singer.barTime(p.bDropBar)
            // At A's tempo, B reaches its drop exactly when A reaches that bar.
            assertEquals(bDrop, t.entrySec + (aDrop - t.exitSec) * singer.beatSec / beat.beatSec, 1e-9)
            assertEquals(1f, t.aPlan.gain.at(a0 + beat.barSec), 1e-6f)
            // B is silent until it joins, so it can be lined up unheard, then only its voice.
            assertEquals(0f, t.bPlan.gain.at(t.entrySec - 0.01), 1e-6f)
            assertEquals(1f, t.bPlan.active(FxType.VOCAL_ISOLATE, t.entrySec + 0.01)!!.amount(t.entrySec + 0.01), 1e-6f)
            assertNotNull(t.bPlan.active(FxType.VOCAL_ISOLATE, bDrop - 0.01))
            // On the drop all of B is there, and A has no bass and is on its way out.
            assertNull(t.bPlan.active(FxType.VOCAL_ISOLATE, bDrop))
            assertEquals(1f, t.bPlan.gain.at(bDrop), 1e-6f)
            assertEquals(1f, t.bPlan.bass.at(bDrop), 1e-6f)
            assertEquals(0f, t.aPlan.bass.at(aDrop), 1e-6f)
            assertEquals(0f, t.aPlan.gain.at(t.endSec), 1e-6f)
        }
    }

    @Test
    fun oneBassAndNeverTwoFullSongs() {
        val p = DoubleStart.pair(beat, singer)!!
        val t = DoubleStart.plan(p, MixMode.SMOOTH)
        var x = t.exitSec
        while (x < t.endSec) {
            val y = t.entrySec + (x - t.exitSec) * singer.beatSec / beat.beatSec
            val bAll = t.bPlan.active(FxType.VOCAL_ISOLATE, y) == null
            assertTrue("two basslines at $x", !(t.aPlan.bass.at(x) > 0.5f && bAll && t.bPlan.bass.at(y) > 0.5f))
            assertTrue("two full songs at $x", !(bAll && t.aPlan.gain.at(x) > 0.75f && t.bPlan.gain.at(y) > 0.75f))
            x += 0.05
        }
    }

    @Test
    fun pairsThatWouldClashAreLeftOut() {
        fun voice(bpm: Double = 124.0, family: String = Genres.HOUSE, keyPc: Int = 0, confidence: Float = 0.8f) =
            track("v", bpm, 32 until 80, family, keyPc, confidence)
        assertNotNull(DoubleStart.pair(beat, voice()))
        assertNotNull("a neighbour key fits", DoubleStart.pair(beat, voice(keyPc = 7)))
        assertNull("tempo 5% apart", DoubleStart.pair(beat, voice(bpm = 130.2)))
        assertNull("keys a tritone apart", DoubleStart.pair(beat, voice(keyPc = 6)))
        assertNull("a key that is only a guess", DoubleStart.pair(beat, voice(confidence = 0.1f)))
        assertNull("another genre", DoubleStart.pair(beat, voice(family = Genres.HIPHOP)))
        assertNull("a song can't pair with itself", DoubleStart.pair(beat, beat))
    }

    @Test
    fun findTakesTheBestPairWhicheverWayRound() {
        val far = track("far", 128.5, sung = 32 until 80, keyPc = 7)
        repeat(10) {
            val p = DoubleStart.find(listOf(singer, far, beat), listOf(singer, far, beat))!!
            assertEquals("beat", p.a.title)
            assertEquals("singer", p.b.title)
        }
        assertNull(DoubleStart.find(listOf(beat), listOf(beat, track("slow", 100.0, sung = 32 until 80))))
    }

    @Test
    fun aMixBetweenTwoSongsIsNeverADoubleStart() {
        val a = track("a", 124.0)
        val b = track("b", 124.0)
        val scores = DecisionEngine.scores(a, b, beatmatched = true, speed = 1.0, history = emptyList())
        assertEquals(Double.NEGATIVE_INFINITY, scores[Recipe.DOUBLE_START]!!, 0.0)
        assertTrue(TransitionPlanner.plan(a, 0, 10.0, b).recipe != Recipe.DOUBLE_START)
    }
}
