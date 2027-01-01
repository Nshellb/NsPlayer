package com.nshell.nsplayer.data.cache

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ActivityListStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun largePlaylistCanBeRestoredFromDisk() {
        val entries = List(12_000) { index ->
            "content://media/external/video/media/$index" to "영상 $index ${"a".repeat(80)}"
        }
        val id = requireNotNull(ActivityListStore.savePlaylist(context, entries))
        val file = File(context.noBackupFilesDir, "activity_lists/playlists/$id.json")
        try {
            assertTrue(file.length() > 1024 * 1024)
            assertEquals(entries, ActivityListStore.loadPlaylist(context, id))
            // The first load consumes the memory cache. The second reads the stored snapshot.
            assertEquals(entries, ActivityListStore.loadPlaylist(context, id))
        } finally {
            file.delete()
        }
    }

    @Test
    fun largeSelectionCanBeRestoredAndMissingSnapshotsAreHandled() {
        val keys = List(12_000) { index -> "video:content://media/external/video/media/$index" }
        val id = requireNotNull(ActivityListStore.saveSelection(context, keys))
        val file = File(context.noBackupFilesDir, "activity_lists/selections/$id.json")
        try {
            assertEquals(keys, ActivityListStore.loadSelection(context, id))
        } finally {
            file.delete()
        }
        assertNull(ActivityListStore.loadSelection(context, id))
        assertNull(ActivityListStore.loadPlaylist(context, "../invalid"))
    }
}
