package com.nshell.nsplayer.ui.player

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class PlaybackLoadControlTest {
    private val control = createPlaybackLoadControl()
    private val playerId = PlayerId("test")
    private val local = "content://media/external/video/media/1"
    private val stream = "https://example.org/video.mp4"

    @Before
    fun prepare() = control.onPrepared(playerId)

    @After
    fun release() = control.onReleased(playerId)

    @Test
    fun localLoadingRestartsBelowTwoSecondsAndContinuesUntilFull() {
        assertFalse(control.shouldContinueLoading(parameters(local, 2_000)))
        assertTrue(control.shouldContinueLoading(parameters(local, 1_999)))
        assertTrue(control.shouldContinueLoading(parameters(local, 49_999)))
        assertFalse(control.shouldContinueLoading(parameters(local, 50_000)))
        assertFalse(control.shouldContinueLoading(parameters(local, 49_999)))
    }

    @Test
    fun samePlayerSwitchesBetweenStreamingAndLocalThresholds() {
        assertTrue(control.shouldContinueLoading(parameters(stream, 49_999)))
        assertFalse(control.shouldContinueLoading(parameters(stream, 50_000)))
        assertFalse(control.shouldContinueLoading(parameters("file:///video.mp4", 10_000)))
        assertTrue(control.shouldContinueLoading(parameters(stream, 10_000)))
    }

    @Test
    fun atFourTimesSpeedTwoSecondsOfPlaybackNeedEightSecondsOfVideo() {
        assertFalse(control.shouldContinueLoading(parameters(local, 8_000, speed = 4f)))
        assertTrue(control.shouldContinueLoading(parameters(local, 7_999, speed = 4f)))
    }

    @Test
    fun startupRebufferAndBackwardSeekSettingsStayUnchanged() {
        for (uri in listOf(local, stream)) {
            assertFalse(control.shouldStartPlayback(parameters(uri, 349)))
            assertTrue(control.shouldStartPlayback(parameters(uri, 350)))
            assertFalse(control.shouldStartPlayback(parameters(uri, 1_999, rebuffering = true)))
            assertTrue(control.shouldStartPlayback(parameters(uri, 2_000, rebuffering = true)))
        }
        assertEquals(15_000_000L, control.getBackBufferDurationUs(playerId))
        assertTrue(control.retainBackBufferFromKeyframe(playerId))
    }

    private fun parameters(
        uri: String,
        bufferedMs: Long,
        speed: Float = 1f,
        rebuffering: Boolean = false
    ): LoadControl.Parameters {
        val timeline = SinglePeriodTimeline(
            120_000_000L, true, false, false, null, MediaItem.fromUri(uri)
        )
        return LoadControl.Parameters(
            playerId, timeline, MediaPeriodId(timeline.getUidOfPeriod(0)),
            0L, bufferedMs * 1_000L, speed, true, rebuffering, C.TIME_UNSET, C.TIME_UNSET
        )
    }
}
