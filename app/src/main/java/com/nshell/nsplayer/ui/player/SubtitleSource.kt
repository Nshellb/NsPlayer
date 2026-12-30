package com.nshell.nsplayer.ui.player

import android.net.Uri
import androidx.media3.common.MediaItem

internal data class SubtitleSource(
    val uri: Uri,
    val label: String,
    val mimeType: String,
    val extension: String,
    val nameMatch: SubtitleNameMatch? = null
)

/** A null result means the current source can keep playing, including after a label change. */
internal fun MediaItem.subtitleReplacement(
    desired: MediaItem.SubtitleConfiguration?
): MediaItem? {
    val attached = localConfiguration?.subtitleConfigurations ?: return null
    if (desired == null && attached.isEmpty()) return null
    val current = attached.singleOrNull()
    // Each converted encoding has a distinct temporary URI.
    if (current != null && desired != null &&
        current.uri == desired.uri && current.mimeType == desired.mimeType &&
        current.language == desired.language && current.selectionFlags == desired.selectionFlags
    ) return null
    return buildUpon().setSubtitleConfigurations(listOfNotNull(desired)).build()
}
