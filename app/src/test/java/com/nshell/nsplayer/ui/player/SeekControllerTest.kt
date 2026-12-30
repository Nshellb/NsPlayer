package com.nshell.nsplayer.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekControllerTest {
    private var nowMs = 0L
    private val controller = SeekController { nowMs }

    @Test
    fun repeatedRelativeSeekAccumulatesFromPendingTarget() {
        val snapshot = snapshot(positionMs = 20_000L, durationMs = 120_000L)

        val first = controller.seekBy(10_000L, SeekSource.DOUBLE_TAP, snapshot)
        val second = controller.seekBy(10_000L, SeekSource.DOUBLE_TAP, snapshot)

        assertEquals(30_000L, first.targetMs)
        assertEquals(40_000L, second.targetMs)
        assertEquals(SeekAccuracy.CLOSEST_SYNC, second.accuracy)
    }

    @Test
    fun oneFrameUsesOnlyLatestTargetAndSkipsRoundTripsToLastRequest() {
        val initial = snapshot(positionMs = 20_000L, durationMs = 120_000L)
        for (source in listOf(SeekSource.SEEK_BAR, SeekSource.SWIPE)) {
            val controller = SeekController { nowMs }
            controller.startPreview(source, initial)
            controller.updatePreview(30_000L, initial)
            controller.updatePreview(50_000L, initial)
            val latest = controller.updatePreview(48_350L, initial)
            assertEquals(48_350L, latest.displayedPositionMs)
            assertEquals(48_350L, controller.takePreviewTarget(initial))
            assertNull(controller.takePreviewTarget(initial))

            val keyframe = initial.copy(positionMs = 48_000L)
            controller.updatePreview(55_000L, keyframe)
            controller.updatePreview(48_350L, keyframe)
            assertNull(controller.takePreviewTarget(keyframe))
            val finalSeek = controller.finishPreview(keyframe, canceled = false)
            assertEquals(48_350L, finalSeek?.targetMs)
            assertEquals(SeekAccuracy.EXACT, finalSeek?.accuracy)
        }
    }

    @Test
    fun releaseBeforeFirstFrameCommitsImmediatelyButCancelNeedsNoRollback() {
        val initial = snapshot(positionMs = 20_000L, durationMs = 120_000L)
        controller.startPreview(SeekSource.SWIPE, initial)
        controller.updatePreview(80_000L, initial)
        assertNull(controller.finishPreview(initial, canceled = true))
        assertNull(controller.takePreviewTarget(initial))
        assertEquals(20_000L, controller.interactivePosition(initial))

        controller.startPreview(SeekSource.SEEK_BAR, initial)
        controller.updatePreview(42_000L, initial)
        controller.updatePreview(42_500L, initial)
        val command = controller.finishPreview(initial, canceled = false)
        assertEquals(42_500L, command?.targetMs)
        assertEquals(SeekAccuracy.EXACT, command?.accuracy)
        assertNull(controller.takePreviewTarget(initial))
    }

    @Test
    fun swipeCommitsLatestPositionEvenWhenPlayerShowsEarlierKeyframe() {
        val snapshot = snapshot(positionMs = 20_000L, durationMs = 120_000L)

        controller.startPreview(SeekSource.SWIPE, snapshot)
        controller.updatePreview(80_000L, snapshot)
        assertEquals(80_000L, controller.takePreviewTarget(snapshot))
        val moved = snapshot.copy(positionMs = 78_000L)
        val preview = controller.updatePreview(65_000L, moved)

        assertEquals(65_000L, preview.displayedPositionMs)
        assertTrue(preview.isPreviewing)
        assertFalse(controller.isSeeking())

        val command = controller.finishPreview(moved, canceled = false)
        assertEquals(65_000L, command?.targetMs)
        assertEquals(SeekAccuracy.EXACT, command?.accuracy)
        assertTrue(controller.isSeeking())
    }

    @Test
    fun latePreviewFrameDoesNotMoveThumbOrChangeFinalSeek() {
        val initial = snapshot(positionMs = 20_000L, durationMs = 120_000L)
        controller.startPreview(SeekSource.SEEK_BAR, initial)
        controller.updatePreview(40_000L, initial)
        assertEquals(40_000L, controller.takePreviewTarget(initial))
        controller.updatePreview(65_350L, initial)

        val earlierFrame = initial.copy(positionMs = 39_900L)
        val preview = controller.onPositionDiscontinuity(earlierFrame)
        assertEquals(65_350L, preview.displayedPositionMs)
        assertTrue(preview.isPreviewing)

        val command = controller.finishPreview(earlierFrame, canceled = false)
        assertEquals(65_350L, command?.targetMs)
        assertEquals(SeekAccuracy.EXACT, command?.accuracy)
    }

    @Test
    fun canceledScrubRestoresOriginalPositionOnlyOnce() {
        val initial = snapshot(positionMs = 20_000L, durationMs = 120_000L)
        controller.startPreview(SeekSource.SEEK_BAR, initial)
        controller.updatePreview(40_000L, initial)
        assertEquals(40_000L, controller.takePreviewTarget(initial))
        val moved = initial.copy(positionMs = 39_000L)
        controller.updatePreview(70_000L, moved)

        assertEquals(20_000L, controller.positionForSave(moved))
        val rollback = controller.finishPreview(moved, canceled = true)
        assertEquals(20_000L, rollback?.targetMs)
        assertEquals(SeekAccuracy.EXACT, rollback?.accuracy)
        assertNull(controller.takePreviewTarget(moved))
        assertNull(controller.finishPreview(moved, canceled = false))
        assertFalse(controller.updatePreview(75_000L, moved).isPreviewing)
        assertEquals(20_000L, controller.interactivePosition(moved))
    }

    @Test
    fun cancelWithoutMovingPlayerDoesNotSeek() {
        val initial = snapshot(positionMs = 20_000L, durationMs = 120_000L)
        for (source in listOf(SeekSource.SEEK_BAR, SeekSource.SWIPE)) {
            controller.startPreview(source, initial)
            assertNull(controller.finishPreview(initial, canceled = true))
        }
    }

    @Test
    fun canceledSwipeRestoresAndSavesTheSamePositionAfterHittingVideoBoundary() {
        val initial = snapshot(positionMs = 20_000L, durationMs = 120_000L)
        controller.seekBy(10_000L, SeekSource.DOUBLE_TAP, initial)
        val anchor = controller.startPreview(SeekSource.SWIPE, initial)
        assertEquals(30_000L, anchor)
        val preview = controller.updatePreview(anchor - 60_000L, initial)
        assertEquals(0L, preview.displayedPositionMs)
        assertEquals(0L, controller.takePreviewTarget(initial))

        val moved = initial.copy(positionMs = 0L)
        assertEquals(anchor, controller.positionForSave(moved))
        val rollback = controller.finishPreview(moved, canceled = true)
        assertEquals(anchor, rollback?.targetMs)
        assertEquals(SeekAccuracy.EXACT, rollback?.accuracy)
        assertNull(controller.finishPreview(moved, canceled = false))
    }

    @Test
    fun interruptedPreviewCannotSeekOrSaveIntoAnotherItemOrSession() {
        val initial = snapshot(positionMs = 20_000L, durationMs = 120_000L)
        for (next in listOf(initial.copy(mediaItemIndex = 1), initial.copy(sessionId = 2L))) {
            val changed = next.copy(positionMs = 1_000L)
            controller.startPreview(SeekSource.SEEK_BAR, initial)
            controller.updatePreview(70_000L, initial)
            assertEquals(1_000L, controller.positionForSave(changed))
            assertNull(controller.takePreviewTarget(changed))
            assertNull(controller.finishPreview(changed, canceled = true))

            controller.startPreview(SeekSource.SWIPE, initial)
            assertFalse(controller.updatePreview(80_000L, changed).isPreviewing)
            assertNull(controller.finishPreview(changed, canceled = false))
        }
    }

    @Test
    fun leavingDuringScrubUsesOldItemsCommittedPositionEvenAfterPlayerIndexChanges() {
        val original = snapshot(positionMs = 45_000L, durationMs = 120_000L, mediaItemIndex = 2)
        controller.startPreview(SeekSource.SWIPE, original)
        controller.updatePreview(90_000L, original)
        assertEquals(90_000L, controller.takePreviewTarget(original))

        // Media3's current position is already for the new item. The outgoing
        // PositionInfo still points at the temporary frame from the old item.
        assertEquals(45_000L, controller.positionForSave(original.sessionId, 2, 90_000L))
        assertEquals(0L, controller.positionForSave(original.sessionId, 3, 0L))
        assertEquals(6_000L, controller.positionForSave(original.sessionId + 1, 2, 6_000L))
    }

    @Test
    fun pendingSeekCompletesAfterDiscontinuityWhenReady() {
        val initial = snapshot(positionMs = 20_000L, durationMs = 120_000L)
        controller.seekTo(70_000L, SeekSource.SEEK_BAR, initial)

        val result = controller.onPositionDiscontinuity(
            initial.copy(positionMs = 70_000L, isReady = true)
        )

        assertFalse(result.isSeeking)
        assertEquals(70_000L, result.displayedPositionMs)
    }

    @Test
    fun mediaTransitionInvalidatesPendingSeek() {
        val initial = snapshot(positionMs = 20_000L, durationMs = 120_000L)
        controller.seekTo(70_000L, SeekSource.SEEK_BAR, initial)

        val transitioned = controller.onPlayerProgress(
            initial.copy(mediaItemIndex = 1, positionMs = 0L)
        )

        assertFalse(transitioned.isSeeking)
        assertEquals(0L, transitioned.displayedPositionMs)
    }

    @Test
    fun fallbackSettlesWithoutProgressPollingOrDiscontinuity() {
        val initial = snapshot(positionMs = 20_000L, durationMs = 120_000L)
        controller.seekTo(70_000L, SeekSource.SEEK_BAR, initial)
        assertEquals(750L, controller.nextCheckDelayMs())
        nowMs = 750L
        assertEquals(0L, controller.nextCheckDelayMs())
        assertFalse(controller.onPlayerProgress(initial.copy(positionMs = 70_000L)).isSeeking)
        assertNull(controller.nextCheckDelayMs())
    }

    @Test
    fun replacingAStalledSeekResetsBothDeadlines() {
        val initial = snapshot(positionMs = 20_000L, durationMs = 120_000L)
        controller.seekTo(70_000L, SeekSource.SEEK_BAR, initial)
        nowMs = 800L
        assertTrue(controller.onPlayerProgress(initial).isSeeking)
        assertEquals(2_200L, controller.nextCheckDelayMs())

        controller.seekTo(40_000L, SeekSource.SWIPE, initial)
        assertEquals(750L, controller.nextCheckDelayMs())
        nowMs = 1_550L
        assertTrue(controller.onPlayerProgress(initial).isSeeking)
        nowMs = 3_000L
        assertEquals(800L, controller.nextCheckDelayMs())
        nowMs = 3_800L
        assertFalse(controller.onPlayerProgress(initial).isSeeking)
        assertNull(controller.nextCheckDelayMs())
    }

    @Test
    fun bufferingAfterDiscontinuityOnlyNeedsTimeoutUntilReadyOrCanceled() {
        val initial = snapshot(positionMs = 20_000L, durationMs = 120_000L)
        controller.seekTo(70_000L, SeekSource.SEEK_BAR, initial)
        nowMs = 100L
        controller.onPositionDiscontinuity(initial.copy(isReady = false))
        assertEquals(2_900L, controller.nextCheckDelayMs())
        controller.cancel()
        assertNull(controller.nextCheckDelayMs())
    }

    @Test
    fun stalledSeekTimesOutToActualPosition() {
        val initial = snapshot(positionMs = 20_000L, durationMs = 120_000L)
        controller.seekTo(70_000L, SeekSource.SEEK_BAR, initial)
        nowMs = 3_001L

        val result = controller.onPlayerProgress(initial.copy(positionMs = 22_000L))

        assertFalse(result.isSeeking)
        assertEquals(22_000L, result.displayedPositionMs)
    }

    private fun snapshot(
        positionMs: Long,
        durationMs: Long?,
        mediaItemIndex: Int = 0
    ) = PlaybackSnapshot(
        sessionId = 1L,
        mediaItemIndex = mediaItemIndex,
        positionMs = positionMs,
        durationMs = durationMs,
        isReady = true
    )
}
