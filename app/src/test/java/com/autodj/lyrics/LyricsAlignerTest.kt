package com.autodj.lyrics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsAlignerTest {
    @Test
    fun onlyLyricsTimedToARecordingOfOurLengthAreUsed() {
        // Bodak Yellow's 234 s video: the catalogue has it, and the 224 s single.
        assertTrue(LyricsAligner.fits(233.6, 234.0))
        assertTrue(LyricsAligner.fits(233.6, 233.0))
        assertFalse(LyricsAligner.fits(233.6, 224.0))
        // Without a length there is no telling which recording it was.
        assertFalse(LyricsAligner.fits(233.6, null))
    }
}
