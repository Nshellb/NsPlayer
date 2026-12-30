package com.nshell.nsplayer.ui.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SubtitleReplacementTest {
    private val video = MediaItem.Builder()
        .setMediaId("video-1")
        .setUri("content://media/video/1")
        .build()

    @Test
    fun resolvingDisplayNameOrReenablingSameTrackDoesNotReplaceVideo() {
        val attached = requireNotNull(video.subtitleReplacement(subtitle(label = "document-1")))
        assertNull(attached.subtitleReplacement(subtitle(label = "Movie.ko.srt")))
        assertNull(attached.subtitleReplacement(subtitle(label = "document-1")))
    }

    @Test
    fun changedEncodingReplacesOnlyTheExternalTrackAndPreservesVideoIdentity() {
        val attached = requireNotNull(video.subtitleReplacement(subtitle()))
        val converted = subtitle(uri = "file:///cache/converted.srt")
        val changed = requireNotNull(attached.subtitleReplacement(converted))
        assertEquals(video.mediaId, changed.mediaId)
        assertEquals(video.localConfiguration?.uri, changed.localConfiguration?.uri)
        assertEquals(listOf(converted), changed.localConfiguration?.subtitleConfigurations)
        assertNull(changed.subtitleReplacement(converted))
    }

    @Test
    fun removingExternalTrackIsIdempotent() {
        val attached = requireNotNull(video.subtitleReplacement(subtitle()))
        val cleared = requireNotNull(attached.subtitleReplacement(null))
        assertEquals(video, cleared)
        assertNull(cleared.subtitleReplacement(null))
    }

    private fun subtitle(
        uri: String = "content://subtitles/1",
        label: String = "Movie.srt"
    ) = MediaItem.SubtitleConfiguration.Builder(Uri.parse(uri))
        .setLabel(label)
        .setLanguage("ko")
        .setMimeType(MimeTypes.APPLICATION_SUBRIP)
        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
        .build()
}
