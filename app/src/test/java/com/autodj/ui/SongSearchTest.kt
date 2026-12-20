package com.autodj.ui

import com.autodj.analysis.Genres
import com.autodj.remote.RemoteTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One ranked list out of a search per genre and language. */
class SongSearchTest {
    private fun found(id: String, score: Double, genre: String, hit: Boolean = false, listed: Boolean = false) = SongSearch.Found(
        RemoteTrack(
            title = id, artist = "Artist of $id", streamUrl = id, providerId = "youtube", providerTrackId = id,
            artworkUrl = null, durationSec = 200.0, storable = false,
        ),
        score, setOf(genre), if (listed) setOf(genre) else emptySet(), hit,
    )

    private fun ids(list: List<SongSearch.Found>) = list.map { it.track.streamUrl }

    @Test
    fun everyGenreGetsItsTurn() {
        // House scores lower throughout, and still comes up as often.
        val pop = List(5) { found("pop$it", 1.0 - it * 0.05, Genres.POP) }
        val house = List(5) { found("house$it", 0.5 - it * 0.05, Genres.HOUSE) }
        val first = ids(SongSearch.together(listOf(pop, house), bangers = false, enough = 10)).take(6)
        assertEquals(listOf("pop0", "house0", "pop1", "house1", "pop2", "house2"), first)
    }

    @Test
    fun aSongFoundForTwoGenresIsOneSongThatCountsForBoth() {
        val all = SongSearch.together(
            listOf(listOf(found("both", 0.4, Genres.POP, listed = true)), listOf(found("other", 1.0, Genres.HOUSE), found("both", 0.9, Genres.HOUSE, hit = true))),
            bangers = false, enough = 10,
        )
        assertEquals(2, all.size)
        val both = all.single { it.track.streamUrl == "both" }
        assertEquals(setOf(Genres.POP, Genres.HOUSE), both.genres)
        assertEquals(setOf(Genres.POP), both.listed)
        assertEquals(0.9, both.score, 0.0)
        assertTrue(both.hit)
    }

    @Test
    fun onlyBangersKeepsTheHitsAndFillsUpOnlyWhenTheyAreFew() {
        val songs = List(10) { found("s$it", 1.0 - it * 0.05, Genres.POP, hit = it % 2 == 1) }
        assertEquals(listOf("s1", "s3", "s5", "s7", "s9"), ids(SongSearch.together(listOf(songs), bangers = true, enough = 4)))
        assertEquals(listOf("s1", "s3", "s5", "s7", "s9", "s0", "s2"), ids(SongSearch.together(listOf(songs), bangers = true, enough = 7)))
    }
}
