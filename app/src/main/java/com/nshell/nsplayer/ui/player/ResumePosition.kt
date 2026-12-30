package com.nshell.nsplayer.ui.player

private const val RESUME_MIN_SAVE_MS = 2_000L
private const val RESUME_END_THRESHOLD_MS = 2_000L
private const val RESUME_BACK_MS = 1_500L

/** Store the unmodified position. Only rewind when opening the video again. */
internal fun resumeStartMs(positionMs: Long, durationMs: Long): Long {
    if (positionMs < RESUME_MIN_SAVE_MS) return 0L
    if (durationMs > 0L && positionMs >= durationMs - RESUME_END_THRESHOLD_MS) return 0L
    return positionMs - RESUME_BACK_MS
}

/** Leaving during the replayed lead-in must not move the bookmark back on each visit. */
internal fun positionAfterResume(positionMs: Long, anchorMs: Long): Long {
    return if (anchorMs > 0 && positionMs in (anchorMs - RESUME_BACK_MS) until anchorMs) {
        anchorMs
    } else {
        positionMs
    }
}
