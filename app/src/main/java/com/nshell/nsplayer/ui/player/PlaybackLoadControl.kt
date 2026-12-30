package com.nshell.nsplayer.ui.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl

private const val LOCAL_MIN_BUFFER_MS = 2_000
private const val START_OR_SEEK_BUFFER_MS = 350
private const val SEEK_BACK_BUFFER_MS = 15_000

@androidx.annotation.OptIn(UnstableApi::class)
internal fun createPlaybackLoadControl(): DefaultLoadControl =
    DefaultLoadControl.Builder()
        .setBackBuffer(SEEK_BACK_BUFFER_MS, true)
        .setBufferDurationsMsForStreaming(
            DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
            DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
            START_OR_SEEK_BUFFER_MS,
            DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
        )
        // Media3 selects the policy per item and scales the refill threshold for playback speed.
        .setBufferDurationsMsForLocalPlayback(
            LOCAL_MIN_BUFFER_MS,
            DefaultLoadControl.DEFAULT_MAX_BUFFER_FOR_LOCAL_PLAYBACK_MS,
            START_OR_SEEK_BUFFER_MS,
            DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
        )
        // The old shared configuration used the streaming size policy for both sources.
        .setPrioritizeTimeOverSizeThresholdsForLocalPlayback(
            DefaultLoadControl.DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS
        )
        .build()
