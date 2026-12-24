package com.autodj.analysis

import org.junit.Assert.assertEquals
import org.junit.Test

class ArtworkTitleTest {
    @Test
    fun videoTitlesComeDownToTheSongName() {
        assertEquals("Shape of You", ArtworkRepository.cleanTitle("Ed Sheeran - Shape of You (Official Music Video)", "Ed Sheeran"))
        assertEquals("Truth Hurts", ArtworkRepository.cleanTitle("Truth Hurts [Lyrics]", "Lizzo"))
        assertEquals("Work from Home", ArtworkRepository.cleanTitle("Work from Home ft. Ty Dolla \$ign", "Fifth Harmony"))
        assertEquals("Tauba Tauba", ArtworkRepository.cleanTitle("Tauba Tauba", "Karan Aujla"))
        // A dash that isn't "Artist - " stays.
        assertEquals("Love Me Now - Remix", ArtworkRepository.cleanTitle("Love Me Now - Remix", "Kygo"))
    }

    @Test
    fun coversAreAskedForAtFullSize() {
        assertEquals("https://is1-ssl.mzstatic.com/a/b.jpg/1200x1200bb.jpg", ArtworkRepository.large("https://is1-ssl.mzstatic.com/a/b.jpg/100x100bb.jpg"))
        assertEquals("https://is1-ssl.mzstatic.com/a/b.jpg/1200x1200bb.jpg", ArtworkRepository.large("https://is1-ssl.mzstatic.com/a/b.jpg/600x600bb.jpg"))
        assertEquals("https://lh3.googleusercontent.com/id=w1200-h1200-l90-rj", ArtworkRepository.large("https://lh3.googleusercontent.com/id=w544-h544-l90-rj"))
        // Servers with fixed sizes are left alone.
        assertEquals("https://i.ytimg.com/vi/x/hq720.jpg", ArtworkRepository.large("https://i.ytimg.com/vi/x/hq720.jpg"))
    }

    @Test
    fun aSavedCoverIsOnlyReplacedByABetterOne() {
        assertEquals(true, ArtworkRepository.better(1200 to 1200, 600 to 600))
        assertEquals(false, ArtworkRepository.better(600 to 600, 600 to 600))
        assertEquals("a wide video still is no cover", false, ArtworkRepository.better(1280 to 720, 600 to 600))
        assertEquals(true, ArtworkRepository.better(1200 to 1200, 1280 to 720))
        assertEquals("unreadable", false, ArtworkRepository.better(-1 to -1, 600 to 600))
    }
}
