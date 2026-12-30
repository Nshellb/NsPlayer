package com.nshell.nsplayer.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class ResumePositionTest {
    @Test
    fun onlyTheMiddleOfTheVideoGetsAResumePoint() {
        assertEquals(0L, resumeStartMs(1_999L, 60_000L))
        assertEquals(500L, resumeStartMs(2_000L, 60_000L))
        assertEquals(56_499L, resumeStartMs(57_999L, 60_000L))
        assertEquals(0L, resumeStartMs(58_000L, 60_000L))
        assertEquals(0L, resumeStartMs(60_000L, 60_000L))
    }

    @Test
    fun returningToAPausedVideoDoesNotAccumulateRewind() {
        val saved = 30_000L
        val start = resumeStartMs(saved, 60_000L)
        assertEquals(saved, positionAfterResume(start, saved))
        assertEquals(saved, positionAfterResume(start + 600L, saved))
        assertEquals(34_000L, positionAfterResume(34_000L, saved))
        assertEquals(8_000L, positionAfterResume(8_000L, saved))
    }

    @Test
    fun unknownDurationDoesNotTreatAnIntermediatePositionAsCompleted() {
        assertEquals(43_500L, resumeStartMs(45_000L, 0L))
        assertEquals(43_500L, resumeStartMs(45_000L, -1L))
    }
}
