package com.autodj.dj

import com.autodj.analysis.AudioFeatures
import com.autodj.analysis.GenreResult
import com.autodj.analysis.Genres
import com.autodj.model.TrackInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class SetBuilderTest {
    private fun track(
        name: String, bpm: Double = 124.0, artist: String = "artist $name", db: Double = -10.0, keyPc: Int = 0,
        keyConfidence: Float = 0.6f, tempoMap: FloatArray = FloatArray(0), bars: Int = 112,
    ) = TrackInfo(
        uri = "uri:$name by $artist", title = name, artist = artist, genre = Genres.HOUSE, genreFamily = Genres.HOUSE,
        genreConfidence = 0.9f, genreSource = "tag",
        durationSec = 0.2 + bars * 240.0 / bpm, bpm = bpm, downbeatSec = 0.2, phraseOffsetBars = 0,
        barEnergy = FloatArray(bars) { 1f }, introEndBar = 16, outroStartBar = bars - 16, dropBars = intArrayOf(),
        loudnessDb = db, features = AudioFeatures(0.35, 2000.0, 0.95, 0.2, 1.6, 4.0, 0.2), vocalness = FloatArray(bars) { 0.1f },
        keyPc = keyPc, keyMinor = false, keyConfidence = keyConfidence, hookBar = -1, tempoMap = tempoMap,
    )

    /** A varied crate: tempos 100..134, every key, every level, [artists] names shared round. */
    private fun crate(size: Int, artists: Int = size, seed: Int = 1): List<SetBuilder.Song> {
        val r = Random(seed)
        return List(size) { i ->
            SetBuilder.Song(track("Song number $i", r.nextDouble(100.0, 134.0), "Singer ${i % artists}", r.nextDouble(-16.0, -7.0), r.nextInt(12)), r.nextDouble())
        }
    }

    private fun check(order: List<TrackInfo>) {
        assertEquals("a song twice", order.size, order.map { SetBuilder.songKey(it.title, it.artist) }.distinct().size)
        order.zipWithNext { a, b ->
            assertTrue("tempo jump ${a.bpm} to ${b.bpm}", abs(TransitionPlanner.speedFor(a.bpm, b.bpm) - 1) <= TransitionPlanner.MAX_STRETCH)
        }
        for (i in order.indices) for (who in SetBuilder.artistsOf(order[i].artist)) {
            assertFalse("$who back to back", i > 0 && who in SetBuilder.artistsOf(order[i - 1].artist))
            val hour = order.subList(i, minOf(order.size, i + SetBuilder.SONGS_PER_HOUR))
            assertTrue("$who too often in an hour", hour.count { who in SetBuilder.artistsOf(it.artist) } <= 2)
        }
    }

    @Test
    fun everyLengthIsFilledWithinTheRules() {
        for (length in SetLength.entries) {
            val order = SetBuilder(crate(length.checks, artists = length.checks / 3)).build(length.songs, random = Random(3))
            assertEquals(length.label, length.songs, order.size)
            check(order)
        }
    }

    @Test
    fun aPoorCrateGivesAShorterSetNotABadOne() {
        // Three singers only, and one song no other can be beat-matched to.
        val few = crate(40, artists = 3) + SetBuilder.Song(track("Far off", 83.0))
        val order = SetBuilder(few).build(18, random = Random(5))
        assertTrue("${order.size} songs", order.size in 1..8)
        check(order)
        assertTrue(SetBuilder(emptyList()).build(18).isEmpty())
        assertEquals(1, SetBuilder(crate(1)).build(18).size)
    }

    @Test
    fun unsureSongsAndOtherVersionsStayOut() {
        val wavering = floatArrayOf(124f, 93f, 124f, 93f, 124f, 93f, 124f, 93f)
        val songs = listOf(
            track("Doubted", tempoMap = wavering), track("No key", keyConfidence = 0.1f), track("Jingle", bars = 20),
            track("Faded", artist = "Alan Walker"), track("Faded (Tiësto Remix)", artist = "Alan Walker, Tiësto"),
            track("Alan Walker - Faded [Official Video]", artist = "Alan Walker"), track("Faded - Live", artist = "Alan Walker"),
            track("Kesariya (From \"Brahmastra\")", artist = "Pritam"), track("Kesariya", artist = "Arijit Singh"),
            track("Closer feat. Halsey", artist = "The Chainsmokers"),
        ).map { SetBuilder.Song(it) }
        val kept = SetBuilder(songs).pool.map { it.track.title }
        assertEquals(listOf("Faded", "Kesariya (From \"Brahmastra\")", "Closer feat. Halsey"), kept)
    }

    @Test
    fun theArcPeaksEveryHourAndEndsBig() {
        fun peaks(n: Int) = SetBuilder.arcOf(n).parts.let { p -> p.indices.count { it > 0 && p[it] == SetPart.PEAK && p[it - 1] != SetPart.PEAK } }
        assertEquals(listOf(1, 1, 2, 3, 4), SetLength.entries.map { peaks(it.songs) })
        for (n in 6..72) {
            val parts = SetBuilder.arcOf(n).parts
            assertEquals(SetPart.WARM_UP, parts.first())
            assertEquals(SetPart.FINISH, parts.last())
        }
        val builder = SetBuilder(crate(60))
        val picks = builder.describe(builder.build(18, random = Random(2)))
        fun mean(p: SetPart) = picks.filter { it.part == p }.map { it.energy }.average()
        assertTrue(mean(SetPart.FINISH) > mean(SetPart.REST) && mean(SetPart.PEAK) > mean(SetPart.WARM_UP) + 0.3)
    }

    @Test
    fun theWholeOrderMixesBetterThanPickingOneSongAtATime() {
        val builder = SetBuilder(crate(60))
        val tracks = builder.pool.map { it.track }
        fun cost(o: List<TrackInfo>) = o.zipWithNext { a, b -> SetPlanner.transitionCost(a, b) }.average()
        val whole = cost(builder.build(18, random = Random(4)))
        val greedy = (0 until 10).map { seed ->
            val shape = SetShape.forSet(tracks)
            val first = SetPlanner.opener(tracks, Random(seed), shape)
            cost(listOf(first) + SetPlanner.upcoming(first, tracks - first, shape, 0, 18).take(17))
        }.average()
        assertTrue("whole $whole, one at a time $greedy", whole < greedy)
    }

    @Test
    fun whatHasPlayedStaysAndTheRestFollows() {
        val all = crate(60)
        val started = SetBuilder(all.take(12)).build(18, count = 6, random = Random(1))
        val order = SetBuilder(all).build(18, prefix = started.take(3), random = Random(1))
        assertEquals(started.take(3), order.take(3))
        assertEquals(18, order.size)
        check(order)
    }

    @Test
    fun buildingAgainGivesAnotherSetAndSwapsKeepTheRules() {
        val builder = SetBuilder(crate(60, artists = 20))
        val first = builder.build(18, random = Random(1))
        val second = builder.build(18, avoid = first.map { it.uri }.toSet(), random = Random(2))
        assertNotEquals(first, second)
        assertTrue("shares ${first.intersect(second.toSet()).size}", first.intersect(second.toSet()).size <= 12)
        val swaps = builder.swapsFor(first, 4)
        assertEquals(3, swaps.size)
        swaps.forEach { s ->
            assertFalse(s.track in first)
            check(first.toMutableList().also { it[4] = s.track })
        }
    }

    /** Store genres as they came back for songs found by searching, 2026-12. */
    @Test
    fun theStoresGenreDecidesWhatASongIsFiledUnder() {
        // Analysed by sound alone as [sounds].
        fun song(sounds: String) = track("x").withGenre(GenreResult(sounds, sounds, 0.7f, "audio"))
        fun fits(genre: String, store: String?, listed: Boolean, sounds: String = Genres.UNCLASSIFIED) =
            SetBuilder.filedUnder(song(sounds), genre, store, searched = true, listed = listed)?.genreFamily == genre

        assertTrue(fits(Genres.HIPHOP, "Hip-Hop/Rap", listed = false))
        assertFalse("rap that sounds like house", fits(Genres.HOUSE, "Hip-Hop/Rap", listed = true, sounds = Genres.HOUSE))
        assertFalse("pop that sounds like house", fits(Genres.HOUSE, "Pop", listed = true, sounds = Genres.HOUSE))
        assertFalse("country that sounds like hip-hop", fits(Genres.HIPHOP, "Country", listed = true, sounds = Genres.HIPHOP))
        assertFalse("country in a rock set", fits(Genres.ROCK, "Country", listed = true, sounds = Genres.ROCK))
        assertTrue(fits(Genres.HOUSE, "Dance", listed = true))
        assertFalse("only the store's word Dance", fits(Genres.HOUSE, "Dance", listed = false))
        // Punjabi rap and pop the store files under nothing useful.
        for (store in listOf("New Age", "Worldwide", null)) {
            assertTrue(fits(Genres.HIPHOP, store, listed = true))
            assertTrue(fits(Genres.POP, store, listed = true))
            assertFalse(fits(Genres.HIPHOP, store, listed = false))
        }
        assertTrue(fits(Genres.HIPHOP, "Punjabi", listed = true))
        assertFalse("a film song that sounds like hip-hop", fits(Genres.HIPHOP, "Bollywood", listed = false, sounds = Genres.HIPHOP))
        assertTrue(fits(Genres.POP, "Telugu", listed = false))
        assertTrue(fits(Genres.CHILL, "Electronic", listed = true))
        assertFalse(fits(Genres.CHILL, "Hard Rock", listed = true))
    }

    @Test
    fun aSetOfSeveralGenresTakesASongThatFitsAnyOfThem() {
        fun song(sounds: String) = track("x").withGenre(GenreResult(sounds, sounds, 0.7f, "audio"))
        val both = listOf(Genres.POP, Genres.HIPHOP)
        fun filed(sounds: String, store: String?, found: Set<String>) =
            SetBuilder.filedUnderAny(song(sounds), both, store, searched = found, listed = found)?.genreFamily

        assertEquals(Genres.HIPHOP, filed(Genres.UNCLASSIFIED, "Hip-Hop/Rap", setOf(Genres.HIPHOP)))
        // Found for both: the one it sounds like wins.
        assertEquals(Genres.HIPHOP, filed(Genres.HIPHOP, null, both.toSet()))
        assertEquals(Genres.POP, filed(Genres.POP, null, both.toSet()))
        assertEquals("country fits neither", null, filed(Genres.UNCLASSIFIED, "Country", both.toSet()))
    }

    @Test
    fun everyLanguageAndGenreAskedForIsHeard() {
        // Hindi pop has far more songs, and bigger ones; English and rap still get their part.
        val songs = crate(60).mapIndexed { i, s ->
            val few = i % 6 == 0
            SetBuilder.Song(
                s.track.withGenre(GenreResult("x", if (i % 6 == 1) Genres.HIPHOP else Genres.POP, 0.9f, "tag")),
                if (few || i % 6 == 1) 0.3 else 1.0, language = if (few) "English" else "Hindi",
            )
        }
        val language = songs.associate { it.track.uri to it.language }
        for (length in listOf(SetLength.HALF_HOUR, SetLength.ONE_HOUR)) {
            val order = SetBuilder(songs).build(length.songs, random = Random(5))
            check(order)
            val part = length.songs / 3
            assertTrue("English", order.count { language[it.uri] == "English" } >= part)
            assertTrue("Hip-hop", order.count { it.genreFamily == Genres.HIPHOP } >= part)
        }
    }
}
