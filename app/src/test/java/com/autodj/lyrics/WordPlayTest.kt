package com.autodj.lyrics

import com.autodj.analysis.AudioFeatures
import com.autodj.analysis.Genres
import com.autodj.dj.MixMode
import com.autodj.dj.Recipe
import com.autodj.dj.SetPlanner
import com.autodj.dj.TransitionPlanner
import com.autodj.dj.WordPlay
import com.autodj.model.TrackInfo
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class WordPlayTest {
    private val features = AudioFeatures(0.35, 2000.0, 0.95, 0.2, 1.6, 4.0, 0.2)

    /** 120 BPM (2 s bars), downbeat at 0, sung on [sungBars]. */
    private fun track(name: String, bars: Int = 120, sungBars: Set<Int> = emptySet(), bpm: Double = 120.0, breakdown: IntRange = IntRange.EMPTY) = TrackInfo(
        uri = name, title = name, artist = "", genre = Genres.POP, genreFamily = Genres.POP,
        genreConfidence = 0.9f, genreSource = "tag",
        durationSec = bars * 240.0 / bpm + 1.0, bpm = bpm, downbeatSec = 0.0, phraseOffsetBars = 0,
        barEnergy = FloatArray(bars) { if (it < 8 || it >= bars - 8 || it in breakdown) 0.4f else 1f },
        introEndBar = 8, outroStartBar = bars - 8, dropBars = intArrayOf(),
        loudnessDb = -10.0, features = features,
        vocalness = FloatArray(bars) { if (it in sungBars) 0.9f else 0.1f },
        keyPc = 0, keyMinor = false, keyConfidence = 0f, hookBar = -1, tempoMap = FloatArray(0),
    )

    private fun lrc(vararg lines: Pair<Double, String>) =
        lines.joinToString("\n") { (t, text) -> "[%02d:%05.2f] %s".format((t / 60).toInt(), t % 60, text) }

    @Test
    fun keysForgiveSpelling() {
        assertEquals(WordKey.of("nuvvu"), WordKey.of("nuvu"))
        assertEquals(WordKey.of("Party!"), WordKey.of("party"))
        assertEquals(WordKey.of("thalli"), WordKey.of("talli"))
        assertEquals(WordKey.of("Deewana"), WordKey.of("divana"))
        assertFalse(WordKey.linkable(WordKey.of("the")))
        assertFalse(WordKey.linkable(WordKey.of("ra")))
        assertTrue(WordKey.linkable(WordKey.of("party")))
    }

    @Test
    fun readsLrcWithAndWithoutWordStamps() {
        val words = Lrc.parse(lrc(10.0 to "It's time to party", 14.0 to "", 20.0 to "Kiss Kiss Kissik"))
        assertEquals(listOf("It's", "time", "to", "party", "Kiss", "Kiss", "Kissik"), words.map { it.text })
        assertEquals(10.0, words[0].startSec, 1e-9)
        assertTrue(words[3].lineEnd && words[4].lineStart)
        // About half a second a word.
        assertEquals(11.5, words[3].startSec, 1e-9)
        val stamped = Lrc.parse("[00:05.00] <00:05.00> Hello <00:06.20> world")
        assertEquals(6.2, stamped[1].startSec, 1e-9)
        // Another script goes through the transliterator; words it can't make Latin are dropped.
        assertEquals(listOf("cuttamalle"), Lrc.parse("[00:01.00] చుట్టమల్లె", toLatin = { "cuttamalle" }).map { it.text })
        assertTrue(Lrc.parse("[00:01.00] చుట్టమల్లె").isEmpty())
    }

    @Test
    fun cleansUploadTitles() {
        assertEquals("Time To Party", LyricsSources.cleanTitle("Time To Party Full Video Song | Attarintiki Daredi || Pawan Kalyan"))
        assertEquals("Chuttamalle", LyricsSources.cleanTitle("Chuttamalle Lyrical | Devara"))
        assertEquals("Kissik", LyricsSources.cleanTitle("Kissik (From \"Pushpa 2 The Rule\")"))
        assertEquals("", LyricsSources.cleanArtist("Aditya Music"))
        assertEquals("Sublahshini", LyricsSources.cleanArtist("Sublahshini - Topic"))
    }

    @Test
    fun picksTheTimedVersionClosestInLength() {
        val s = """"trackName":"Song","artistName":"Singer""""
        val results = JSONArray(
            """[{$s,"syncedLyrics":null,"duration":200},{$s,"syncedLyrics":"[00:01.00] a","duration":260},""" +
                """{$s,"syncedLyrics":"[00:02.00] b","duration":205},{$s,"syncedLyrics":"[00:03.00] c","duration":300}]""",
        )
        assertEquals("[00:02.00] b", Lrclib { null }.pick(results, 200.0, "Song", "Singer")?.lrc)
        assertNull(Lrclib { null }.pick(JSONArray("""[{$s,"syncedLyrics":"[00:01.00] a","duration":260}]"""), 200.0, "Song", "Singer"))
    }

    @Test
    fun onlyTakesLyricsOfTheSameSong() {
        // Several songs are called "Finesse": only Bruno Mars's will do, even if another is closer in length.
        val results = JSONArray(
            """[{"trackName":"Finesse","artistName":"Someone Else","syncedLyrics":"[00:01.00] wrong","duration":191},""" +
                """{"trackName":"Finesse (Remix) [feat. Cardi B]","artistName":"Bruno Mars & Cardi B","syncedLyrics":"[00:02.00] right","duration":200},""" +
                """{"trackName":"Finesse Freestyle","artistName":"Bruno Mars","syncedLyrics":"[00:03.00] other song","duration":190}]""",
        )
        val lrclib = Lrclib { null }
        assertEquals("[00:02.00] right", lrclib.pick(results, 190.0, "Finesse", "Bruno Mars, Cardi B")?.lrc)
        // With no artist to check (a label's upload), only a near-identical length vouches for a match.
        assertEquals("[00:01.00] wrong", lrclib.pick(results, 191.5, "Finesse", "")?.lrc)
        assertNull(lrclib.pick(results, 206.0, "Finesse", ""))
    }

    private fun timed(vararg lines: Pair<Double, String>) = TimedLyrics(Lrc.parse(lrc(*lines)), "test")

    private fun search(a: TimedLyrics, b: TimedLyrics, target: Double = 150.0, titleWords: Set<String> = emptySet()) =
        WordPlay.search(a, b, 80.0, 200.0, 0.0, 60.0, target, 0.5, titleWords = titleWords).link

    @Test
    fun findsALineTheNextSongCanFinish() {
        val a = timed(100.0 to "dance all night", 140.0 to "hit me baby one more time", 160.0 to "hands up")
        val b = timed(10.0 to "one more time we're gonna celebrate", 30.0 to "something else")
        val link = search(a, b)!!
        assertEquals("“one more time”", link.label)
        assertEquals("hit", link.aLine.first().key)
        assertEquals(10.0, link.bWord.startSec, 1e-9)
        // Six words over 3 s: a two-bar loop, and the three before the phrase in its first half.
        assertEquals(8, link.lineBeats)
        assertEquals(4, link.halfBeats)
        assertEquals(3, WordPlay.sharedWords(a, 0.5, b, 240.0))
        // Never into the next line: with 2.4 s to it, one bar holds this line.
        val tight = timed(140.0 to "hit me baby one more time", 142.4 to "my loneliness is killing me")
        assertEquals(4, search(tight, b)!!.lineBeats)
        // A clean line beats one with another run into it.
        val both = timed(138.0 to "give me a sign hit me baby one more time", 170.0 to "hit me baby one more time")
        assertEquals(170.0, search(both, b)!!.aLine.first().startSec, 1e-9)
        // B has to open its line with it, and A has to have something to sing before it.
        assertNull(search(a, timed(10.0 to "give me one more time")))
        assertNull(search(timed(140.0 to "one more time"), b))
        // Everyday words alone aren't noticed.
        assertNull(search(timed(140.0 to "all of you and me"), timed(10.0 to "and me too")))
        assertEquals(0, WordPlay.sharedWords(a, 0.5, timed(10.0 to "move your body"), 240.0))
        // A single word still links, below a phrase.
        val word = search(timed(140.0 to "we came to party"), timed(10.0 to "party people move"))!!
        assertTrue(word.score < link.score)
    }

    @Test
    fun aLoopsItsLineAndBFinishesItFromItsCueMark() {
        val a = track("a", sungBars = (0 until 120).toSet())
        val b = track("b", sungBars = (0 until 120).toSet())
        val aL = timed(140.0 to "hit me baby one more time", 160.0 to "on and on")
        val bL = timed(21.2 to "one more time we're gonna celebrate", 30.0 to "elsewhere entirely")
        val lyrics = { t: TrackInfo -> if (t.uri == "a") aL else bL }
        val tr = TransitionPlanner.plan(a, 0, 10.0, b, mode = MixMode.TRICKSTER, lyrics = lyrics)
        assertEquals(Recipe.WORD_PLAY, tr.recipe)
        assertTrue(tr.description, tr.description.startsWith("Word play “one more time”") && tr.description.contains("locked"))
        // The whole line twice (two bars each time), then its first half four times.
        val (line, half) = tr.aPlan.events.filter { it.type == com.autodj.dj.fx.FxType.LOOP_ROLL }
        assertTrue(line.start <= 140.0 && 140.0 - line.start < a.beatSec / 2)
        assertEquals(8f, line.p1, 0f)
        assertEquals(2 * 8 * a.beatSec, line.end - line.start, 1e-9)
        assertEquals(4f, half.p1, 0f)
        assertEquals(line.end, half.start, 1e-9)
        // Up to half a beat either way, so B's beats carry on from A's.
        assertEquals(4 * 4 * a.beatSec, half.end - half.start, a.beatSec / 2 + 1e-9)
        assertEquals(half.end, tr.exitSec, 1e-9)
        val gap = (tr.exitSec - tr.entrySec) / a.beatSec
        assertEquals(Math.rint(gap), gap, 1e-6)
        // B is silent up to its cue mark, on the half beat its line starts in, and full from there.
        assertEquals(21.0, tr.entrySec, 1e-9)
        assertEquals(0f, tr.bPlan.gain.at(tr.entrySec - 0.01), 0f)
        assertEquals(1f, tr.bPlan.gain.at(tr.entrySec + 0.05), 0f)
        // Never twice in a row, and nothing without lyrics.
        assertNotEquals(Recipe.WORD_PLAY, TransitionPlanner.plan(a, 0, 10.0, b, listOf(Recipe.WORD_PLAY), mode = MixMode.TRICKSTER, lyrics = lyrics).recipe)
        assertNotEquals(Recipe.WORD_PLAY, TransitionPlanner.plan(a, 0, 10.0, b, mode = MixMode.TRICKSTER).recipe)
        // The next-song choice prefers the song that can answer.
        val other = track("c", sungBars = (0 until 120).toSet())
        assertEquals("b", SetPlanner.pickNext(a, listOf(other, b), lyrics = { t -> when (t.uri) { "a" -> aL; "b" -> bL; else -> null } })?.uri)
    }

    @Test
    fun theTempoGapDecidesHowTheWordBridges() {
        val aL = timed(140.0 to "time to party", 160.0 to "on and on")
        val bL = timed(21.1 to "party people", 30.0 to "elsewhere entirely")
        val a = track("a", sungBars = (0 until 120).toSet())
        fun planInto(bpm: Double): com.autodj.dj.Transition {
            val b = track("b", sungBars = (0 until 160).toSet(), bars = 160, bpm = bpm)
            return TransitionPlanner.plan(a, 0, 10.0, b, mode = MixMode.TRICKSTER, lyrics = { t -> if (t.uri == "a") aL else bL })
        }
        // 120 → 124: locked to A's tempo.
        val near = planInto(124.0)
        assertTrue(near.description, near.description.contains("locked") && near.beatmatched)
        // Further apart: A climbs to B's tempo before its line, and is there when the loops start.
        for (bpm in listOf(140.0, 170.0)) {
            val far = planInto(bpm)
            assertTrue(far.description, far.description.contains("locked") && far.beatmatched)
            assertEquals(bpm / 120, far.aSpeedRamp!!.to.toDouble(), 1e-4)
            assertEquals(far.startSec, far.aSpeedRamp!!.end, 1e-9)
            assertTrue(far.entrySec <= 21.1 && 21.1 - far.entrySec <= 30.0 / bpm)
        }
        // Too far to climb: straight from B's cue mark, under A's echo and a reverb wash.
        val echo = planInto(178.0)
        assertTrue(echo.description, echo.description.contains("echo bridge") && !echo.beatmatched)
        assertTrue(echo.aPlan.uses(com.autodj.dj.fx.FxType.REVERB))
    }

    @Test
    fun aWordBeforeTheDropLoopsIntoIt() {
        // After a breakdown the drop lands at bar 32 (64 s), with "Kissik" opening a line a beat-and-a-bit before the last bar.
        val t = track("k", sungBars = (0 until 120).toSet(), breakdown = 24 until 32)
        val l = timed(61.5 to "Kissik Kissik", 90.0 to "Kissik again", 100.0 to "Kissik more", 110.0 to "and the rest")
        val p = com.autodj.dj.Performer.plan(t, 0, 1.0, 120.0, mode = MixMode.TRICKSTER, lyrics = l)
        val drop = 64.0
        val rolls = p.events.filter { it.type == com.autodj.dj.fx.FxType.LOOP_ROLL && it.end <= drop + 1e-9 && it.end > drop - 2 * t.barSec }
        // (A tape stop into the drop ends the loop two beats early.)
        // Starts where the word does, at the word's own loop length, and tightens into the drop.
        assertEquals(61.5, rolls.minOf { it.start }, 1e-9)
        assertEquals(0.125f, rolls.maxBy { it.end }.p1, 1e-6f)
        assertTrue(p.tricks.any { it.label.startsWith("Word loop “Kissik”") })
        // Without lyrics, the plain roll.
        assertTrue(com.autodj.dj.Performer.plan(t, 0, 1.0, 120.0, mode = MixMode.TRICKSTER).tricks.none { it.label.startsWith("Word loop") })
    }

    @Test
    fun fillerWordsNeverLinkWhateverTheirSpelling() {
        // Keys turn "w" into "v": the list must match them all the same.
        for (w in listOf("what", "with", "when", "now", "down", "ain't", "since", "know", "gonna")) {
            assertFalse(w, WordKey.linkable(WordKey.of(w)))
        }
        assertTrue(WordKey.linkable(WordKey.of("lose")))
        assertTrue(WordKey.linkable(WordKey.of("fire")))
    }

    @Test
    fun aTitleWordScoresHigher() {
        assertEquals(setOf(WordKey.of("lose"), WordKey.of("myself")), WordPlay.titleKeys("If I Lose Myself (Alesso vs OneRepublic)"))
        val a = timed(100.0 to "I don't want to lose")
        val b = timed(10.0 to "lose myself tonight")
        val plain = search(a, b)!!
        val titled = search(a, b, titleWords = WordPlay.titleKeys("If I Lose Myself"))!!
        assertEquals(1.0, titled.score - plain.score, 1e-9)
    }

    @Test
    fun tricksterTakesALooserLinkThanSmooth() {
        assertTrue(WordPlay.TRICKSTER_MIN_SCORE < WordPlay.MIN_SCORE)
        val a = track("a", sungBars = (0 until 120).toSet())
        val b = track("b", sungBars = (0 until 120).toSet())
        // One plain word, some way into B.
        val aL = timed(160.0 to "I see the fire")
        val bL = timed(40.0 to "fire in the sky")
        fun recipe(mode: MixMode) = TransitionPlanner.plan(a, 0, 10.0, b, mode = mode, lyrics = { t -> if (t.uri == "a") aL else bL }).recipe
        assertEquals(Recipe.WORD_PLAY, recipe(MixMode.TRICKSTER))
        assertNotEquals(Recipe.WORD_PLAY, recipe(MixMode.SMOOTH))
    }

    @Test
    fun wordsThatSoundAlikeMatchAndRhymesFollowTheSound() {
        assertEquals(WordKey.sound("night"), WordKey.sound("knight"))
        assertEquals(WordKey.sound("tonight"), WordKey.sound("tonite"))
        assertEquals(WordKey.sound("high"), WordKey.sound("hi"))
        assertEquals(WordKey.sound("pray"), WordKey.sound("prey"))
        assertNotEquals(WordKey.sound("love"), WordKey.sound("live"))
        // Rhymes by sound, not by the last letters.
        assertEquals(WordKey.rhyme(WordKey.sound("fire")), WordKey.rhyme(WordKey.sound("higher")))
        assertEquals(WordKey.rhyme(WordKey.sound("body")), WordKey.rhyme(WordKey.sound("nobody")))
        assertNotEquals(WordKey.rhyme(WordKey.sound("party")), WordKey.rhyme(WordKey.sound("body")))
    }

    @Test
    fun aSoundAlikeLinksBelowTheSameWord() {
        val a = timed(100.0 to "dancing through the night")
        val same = search(a, timed(10.0 to "night is young"))!!
        val alike = search(a, timed(10.0 to "knight in shining armour"))!!
        assertEquals(com.autodj.dj.Kind.SAME, same.kind)
        assertEquals(com.autodj.dj.Kind.SOUNDS_ALIKE, alike.kind)
        assertTrue(same.score > alike.score)
        // A rhyme can't finish the line.
        assertNull(search(a, timed(10.0 to "light it up")))
    }

    @Test
    fun aRemixOnlyTakesLyricsTimedToThatRemix() {
        assertEquals("gaullin", LyricsSources.versionOf("Sweater Weather (Gaullin Remix)"))
        assertEquals("guetta", LyricsSources.versionOf("Titanium (feat. Sia) (David Guetta & MORTEN Future Rave Remix)"))
        assertNull(LyricsSources.versionOf("Cheerleader (Felix Jaehn Remix Radio Edit)"))
        assertNull(LyricsSources.versionOf("Reload (Radio Edit)"))
        assertNull(LyricsSources.versionOf("Waiting For Love"))
        val s = """"trackName":"Sweater Weather","artistName":"The Neighbourhood""""
        val original = JSONArray("""[{$s,"syncedLyrics":"[00:01.00] original","duration":240}]""")
        val lrclib = Lrclib { null }
        // The original's timing doesn't fit the remix: no lyrics rather than wrong ones.
        assertNull(lrclib.pick(original, 230.0, "Sweater Weather", "The Neighbourhood", version = "gaullin"))
        val remix = JSONArray("""[{"trackName":"Sweater Weather (Gaullin Remix)","artistName":"The Neighbourhood","syncedLyrics":"[00:01.00] remix","duration":230}]""")
        assertEquals("[00:01.00] remix", lrclib.pick(remix, 230.0, "Sweater Weather", "The Neighbourhood", version = "gaullin")?.lrc)
    }

    @Test
    fun aSlowSongsWordLoopIsShortAndTight() {
        val t = track("k", sungBars = (0 until 120).toSet(), bpm = 70.0, breakdown = 24 until 32)
        val drop = t.barTime(32)
        val l = timed(drop - 2.0 to "Kissik Kissik", drop + 30.0 to "Kissik again", drop + 40.0 to "Kissik more", drop + 50.0 to "and the rest")
        val rolls = com.autodj.dj.Performer.plan(t, 0, 1.0, 70.0, mode = MixMode.TRICKSTER, lyrics = l)
            .events.filter { it.type == com.autodj.dj.fx.FxType.LOOP_ROLL && it.end <= drop + 1e-9 && it.end > drop - 2 * t.barSec }
        assertTrue(rolls.isNotEmpty())
        assertTrue(rolls.minOf { it.start } >= drop - t.barSec)
        assertTrue(rolls.all { it.p1 <= 0.5f })
        assertEquals(0.0625f, rolls.maxBy { it.end }.p1, 1e-6f)
    }

    @Test
    fun aLeadingArtistIsNotTheTitle() {
        assertEquals("Azure", LyricsSources.withoutArtist("Paul Kalkbrenner - Azure", "Paul Kalkbrenner"))
        assertEquals("Jamaican (Bam Bam)", LyricsSources.withoutArtist("HUGEL, SOLTO - Jamaican (Bam Bam)", "HUGEL"))
        // The song first, or no artist in front: left as it is.
        assertEquals("One Kiss - Radio Edit", LyricsSources.withoutArtist("One Kiss - Radio Edit", "Dua Lipa"))
        assertEquals("Latch", LyricsSources.withoutArtist("Latch", "Disclosure"))
    }
}
