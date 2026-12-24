package com.autodj.dj

import com.autodj.analysis.AudioFeatures
import com.autodj.analysis.Genres
import com.autodj.dj.fx.FxChain
import com.autodj.dj.fx.FxEvent
import com.autodj.dj.fx.FxPlan
import com.autodj.dj.fx.FxType
import com.autodj.dj.fx.Lane
import com.autodj.lyrics.LyricWord
import com.autodj.lyrics.TimedLyrics
import com.autodj.lyrics.WordKey
import com.autodj.model.TrackInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class MovesTest {
    private val features = AudioFeatures(0.35, 2000.0, 0.95, 0.2, 1.6, 4.0, 0.2)

    /** Loud all through but for its intro and outro, unless [quiet]; sung on [sung]. */
    private fun track(
        name: String, bpm: Double = 120.0, quiet: IntRange = IntRange.EMPTY, sung: Set<Int> = emptySet(), artist: String = name,
        keyPc: Int = 0, hook: Int = -1, tempoMap: FloatArray = FloatArray(0), bars: Int = 120,
    ) = TrackInfo(
        uri = name, title = name, artist = artist, genre = Genres.POP, genreFamily = Genres.POP,
        genreConfidence = 0.9f, genreSource = "tag",
        durationSec = bars * 240.0 / bpm + 1.0, bpm = bpm, downbeatSec = 0.0, phraseOffsetBars = 0,
        barEnergy = FloatArray(bars) { if (it < 8 || it >= bars - 8 || it in quiet) 0.4f else 1f },
        introEndBar = 8, outroStartBar = bars - 8, dropBars = intArrayOf(),
        loudnessDb = -10.0, features = features,
        vocalness = FloatArray(bars) { if (it in sung) 0.9f else 0.1f },
        keyPc = keyPc, keyMinor = false, keyConfidence = 0.8f, hookBar = hook, tempoMap = tempoMap,
    )

    private fun line(text: String, at: Double) = LyricWord(WordKey.of(text), text, at, at + 0.4, lineStart = true, lineEnd = false, line = at.toInt())
    private fun lyrics(vararg words: LyricWord) = TimedLyrics(words.toList(), "test")

    @After
    fun on() {
        Moves.oneBeatCut = true
        Moves.vocalTease = true
    }

    @Test
    fun bothMovesAreOnUnlessTurnedOff() {
        assertTrue(Moves.oneBeatCut)
        assertTrue(Moves.vocalTease)
    }

    // One-beat cut

    @Test
    fun aOneBeatCutTakesBeatFourAndLetsGoTenMsEarly() {
        val t = track("a", hook = 48)
        val c = OneBeatCut.plan(t, 0, MixMode.TRICKSTER)!!
        assertEquals("the hook is the best place", 48, c.bar)
        assertEquals(t.barTime(48) - t.beatSec, c.event.start, 1e-9)
        assertEquals(t.barTime(48) - 0.010, c.event.end, 1e-9)
        assertEquals(1f, c.event.amount(c.event.start + 0.1), 0f)
        assertEquals("One-beat cut", c.trick.label)
        assertEquals("Smooth only ducks", 0.75f, OneBeatCut.plan(t, 0, MixMode.SMOOTH)!!.event.amount(c.event.start + 0.1), 0f)
    }

    @Test
    fun aOneBeatCutIsLeftOutWhereItCouldGoWrong() {
        assertNull("a gap of its own before every phrase", OneBeatCut.plan(track("a").let { t -> track("a", quiet = 0..119) }, 0, MixMode.TRICKSTER))
        assertNull("unsure tempo", OneBeatCut.plan(track("a", tempoMap = FloatArray(40) { if (it % 3 == 0) 93f else 120f }), 0, MixMode.TRICKSTER))
        assertFalse("quiet bar before", OneBeatCut.gates(track("a", quiet = 47..47), 48).all { it.ok })
        val free = OneBeatCut.plan(track("a", hook = 48), 0, MixMode.TRICKSTER, taken = (46..49).toList())
        assertTrue("another move's bars", free!!.bar != 48)
        Moves.oneBeatCut = false
        assertNull("turned off", OneBeatCut.plan(track("a", hook = 48), 0, MixMode.TRICKSTER))
    }

    @Test
    fun aSongGetsAtMostOneCutAndNothingElseInItsBars() {
        val t = track("b", hook = 48, sung = (20..90).toSet())
        for (mode in MixMode.entries) {
            val p = Performer.plan(t, 0, 1.0, 120.0, mode = mode, allowCut = true)
            val cuts = p.tricks.filter { it.label == "One-beat cut" }
            assertTrue("$mode", cuts.size <= 1)
            val cut = cuts.firstOrNull() ?: continue
            val taking = setOf(FxType.LOOP_ROLL, FxType.MUTE, FxType.BASS_KILL, FxType.BRAKE, FxType.SCRATCH, FxType.GATE, FxType.SLIP_REVERSE)
            assertEquals("$mode", 1, p.events.count { it.type in taking && it.end > cut.startSec && it.start < cut.endSec })
        }
        assertTrue(Performer.plan(t, 0, 1.0, 120.0, mode = MixMode.TRICKSTER, allowCut = false).tricks.none { it.label == "One-beat cut" })
    }

    // Vocal tease

    /** A sings "Fire" on bar 37 (three bars before the phrase at 40); B sings it two beats before its drop at 16. */
    private val a = track("a", sung = (30..45).toSet())
    private val aWords = lyrics(line("Fire", a.barTime(37)))
    private val b = track("b", bpm = 122.0)
    private val bWords = lyrics(line("fire", b.barTime(16) - 2 * b.beatSec))

    private fun tease(
        a: TrackInfo = this.a, b: TrackInfo = this.b, al: TimedLyrics? = aWords, bl: TimedLyrics? = bWords,
        mode: MixMode = MixMode.TRICKSTER, history: List<Recipe> = emptyList(), asked: Boolean = false,
    ) = VocalTease.plan(a, 0, 0.0, b, al, bl, mode, history = history, asked = asked)

    @Test
    fun theTeaseLoopsTwiceHalvesAndHandsOverTwoBeatsBeforeTheKick() {
        val t = tease().transition!!
        val t0 = a.barTime(37)
        val beat = a.beatSec
        val rolls = t.aPlan.events.filter { it.type == FxType.LOOP_ROLL }.sortedBy { it.start }
        assertEquals(listOf(4f, 2f), rolls.map { it.p1 })
        assertEquals(t0, rolls[0].start, 1e-9)
        assertEquals(t0 + 8 * beat, rolls[0].end, 1e-9)
        assertEquals(rolls[0].end, rolls[1].start, 1e-9)
        assertEquals(t0 + 10 * beat, rolls[1].end, 1e-9)
        assertEquals("A cut and B in at the same instant", t0 + 10 * beat, t.exitSec, 1e-9)
        assertEquals("B's kick on the phrase", b.barTime(16), t.entrySec + 2 * b.beatSec, 1e-9)
        assertEquals(1f, t.aPlan.gain.at(t.exitSec - 0.001), 1e-3f)
        assertEquals(0f, t.aPlan.gain.at(t.exitSec + 0.02), 1e-3f)
        assertEquals(0f, t.bPlan.gain.at(t.entrySec - 0.001), 1e-3f)
        assertEquals(1f, t.bPlan.gain.at(t.entrySec + 0.02), 1e-3f)
        assertTrue("A at B's tempo before the loop", t.aSpeedRamp!!.end <= rolls[0].start)
        assertTrue(t.description, t.description.startsWith("Vocal tease “Fire” in both songs"))
    }

    @Test
    fun theTeaseIsLeftOutWhereItCouldGoWrong() {
        fun failed(r: VocalTease.Result) = r.gates.firstOrNull { !it.ok }?.name.also { assertNull(r.transition) }
        assertEquals("tempo", failed(tease(b = track("b", bpm = 130.0))))
        assertEquals("tempo", failed(tease(b = track("b", bpm = 125.0), mode = MixMode.SMOOTH)))
        assertEquals("tempo", failed(tease(b = track("b", bpm = 60.0))))
        assertEquals("keys fit", failed(tease(b = track("b", bpm = 122.0, keyPc = 6))))
        assertEquals("timed lyrics for the playing song", failed(tease(al = null)))
        assertEquals("not used lately", failed(tease(history = listOf(Recipe.VOCAL_TEASE, Recipe.HARD_CUT))))
        assertEquals("different artists", failed(tease(b = track("b", bpm = 122.0, artist = "A"))))
        assertNotNull("asked for by name", tease(history = listOf(Recipe.VOCAL_TEASE), asked = true).transition)
        val offBeat = lyrics(line("Fire", a.barTime(37) + 0.4 * a.beatSec))
        assertTrue(failed(tease(al = offBeat))!!.startsWith("a sung line"))
        val busyPickup = track("b", bpm = 122.0, sung = (0..119).toSet())
        assertTrue(failed(tease(b = busyPickup, bl = null))!!.startsWith("a drop to land on"))
    }

    @Test
    fun withoutASharedWordItNeverClaimsOne() {
        val t = tease(bl = null).transition!!
        assertFalse(t.description, "both songs" in t.description)
        assertNull("Smooth waits for the perfect pair", tease(bl = null, mode = MixMode.SMOOTH).transition)
    }

    @Test
    fun givingUpKeepsTheSongsInStepAndLandsOnTheKick() {
        val t = tease().transition!!
        val late = VocalTease.giveUp(t, a, b)
        assertEquals(t.exitSec + 2 * a.beatSec, late.exitSec, 1e-9)
        assertEquals(b.barTime(16), late.entrySec, 1e-9)
        assertTrue("no loop past the halving", late.aPlan.events.none { it.end > t.exitSec - 2 * a.beatSec + 1e-6 })
        assertEquals("A in full until B's kick", 1f, late.aPlan.gain.at(late.exitSec - 0.01), 0f)
    }

    @Test
    fun thePlannerNeverForcesATeaseOnceItIsTurnedOff() {
        val both = { t: TrackInfo -> if (t.uri == "a") aWords else bWords }
        fun plan() = TransitionPlanner.plan(a, 0, 0.0, b, forced = Recipe.VOCAL_TEASE, mode = MixMode.TRICKSTER, random = Random(1), lyrics = both)
        assertEquals(Recipe.VOCAL_TEASE, plan().recipe)
        Moves.vocalTease = false
        assertEquals(Recipe.HARD_CUT, plan().recipe)
    }

    @Test
    fun lyricsFollowTheLoopNotTheDeck() {
        val beat = 0.5
        val p = FxPlan(beat, 0.0, Lane(emptyList(), 1f), Lane(emptyList(), 1f), listOf(
            FxEvent(FxType.LOOP_ROLL, 10.0, 14.0, p1 = 4f), FxEvent(FxType.LOOP_ROLL, 14.0, 15.0, p1 = 2f), FxEvent(FxType.LOOP_ROLL, 20.0, 21.0, p1 = 0.5f),
        ))
        assertEquals(9.0, p.heardSec(9.0), 1e-9)
        assertEquals(10.5, p.heardSec(12.5), 1e-9)
        assertEquals("the halved loop is the line's start again", 10.5, p.heardSec(14.5), 1e-9)
        assertEquals("short rolls are left alone", 20.7, p.heardSec(20.7), 1e-9)
    }

    @Test
    fun halvingTheLoopRepeatsTheSameAudioWithoutAClick() {
        val sr = 44100
        val beat = 0.25
        val rnd = Random(3)
        val noise = FloatArray(sr * 4) { (rnd.nextFloat() - 0.5f) * 0.5f }
        val tone = FloatArray(sr * 4) { (0.4 * sin(2 * PI * 220 * it / sr)).toFloat() }
        val events = listOf(FxEvent(FxType.LOOP_ROLL, 0.5, 2.5, p1 = 4f), FxEvent(FxType.LOOP_ROLL, 2.5, 3.0, p1 = 2f))
        fun run(x: FloatArray): FloatArray {
            val chain = FxChain(sr, 1)
            chain.plan = FxPlan(beat, 0.0, Lane(emptyList(), 1f), Lane(emptyList(), 1f), events)
            chain.reset(0.0)
            return x.toList().chunked(1024).flatMap { b -> b.toFloatArray().also { chain.process(it, it.size) }.toList() }.toFloatArray()
        }
        val out = run(noise)
        fun at(sec: Double) = (sec * sr).toInt()
        // Second pass and the halved pass both replay the line from its first beat.
        for (i in 500 until 15_000) {
            assertEquals(out[at(0.5) + i], out[at(1.5) + i], 2e-2f)
            assertEquals(out[at(0.5) + i], out[at(2.5) + i], 2e-2f)
        }
        val smooth = run(tone)
        for (edge in listOf(0.5, 1.5, 2.5, 3.0)) for (i in at(edge) - 100 until at(edge) + 100) {
            assertTrue("click at $edge", abs(smooth[i] - smooth[i - 1]) < 0.05f)
        }
    }
}
