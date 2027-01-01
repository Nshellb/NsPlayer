package com.nshell.nsplayer.data.cache

import android.content.Context
import android.util.JsonReader
import android.util.JsonWriter
import android.util.Log
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.UUID

/** Keeps large Activity arguments and saved state out of Binder transactions. */
internal object ActivityListStore {
    private const val TAG = "ActivityListStore"
    private const val MAX_UNUSED_AGE_MS = 7L * 24 * 60 * 60 * 1000
    private val idPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private var latestPlaylist: Pair<String, WeakReference<List<Pair<String, String>>>>? = null

    @Synchronized
    fun savePlaylist(context: Context, entries: List<Pair<String, String>>): String? {
        val id = write(context, "playlists") { writer ->
            writer.beginArray()
            entries.forEach { (uri, title) ->
                writer.beginArray()
                writer.value(uri)
                writer.value(title)
                writer.endArray()
            }
            writer.endArray()
        } ?: return null
        latestPlaylist = id to WeakReference(entries)
        return id
    }

    @Synchronized
    fun loadPlaylist(context: Context, id: String): List<Pair<String, String>>? {
        val cached = latestPlaylist
        if (cached?.first == id) {
            latestPlaylist = null
            cached.second.get()?.let { return it }
        }
        return read(context, "playlists", id) { reader ->
            buildList {
                reader.beginArray()
                while (reader.hasNext()) {
                    reader.beginArray()
                    add(reader.nextString() to reader.nextString())
                    reader.endArray()
                }
                reader.endArray()
            }
        }
    }

    fun saveSelection(context: Context, keys: List<String>): String? =
        write(context, "selections") { writer ->
            writer.beginArray()
            keys.forEach { writer.value(it) }
            writer.endArray()
        }

    fun loadSelection(context: Context, id: String): ArrayList<String>? =
        read(context, "selections", id) { reader ->
            val keys = ArrayList<String>()
            reader.beginArray()
            while (reader.hasNext()) keys.add(reader.nextString())
            reader.endArray()
            keys
        }

    private fun write(context: Context, kind: String, encode: (JsonWriter) -> Unit): String? {
        val id = UUID.randomUUID().toString()
        var incompleteFile: File? = null
        return try {
            val directory = directory(context, kind)
            if (!directory.isDirectory && !directory.mkdirs()) {
                throw IOException("Could not create snapshot directory")
            }
            val file = File(directory, "$id.json")
            incompleteFile = file
            JsonWriter(file.writer(Charsets.UTF_8).buffered()).use(encode)
            incompleteFile = null
            try {
                pruneOldSnapshots(directory, file)
            } catch (error: RuntimeException) {
                Log.w(TAG, "Could not prune $kind snapshots", error)
            }
            id
        } catch (error: Exception) {
            try {
                incompleteFile?.delete()
            } catch (cleanupError: RuntimeException) {
                Log.w(TAG, "Could not remove incomplete $kind snapshot", cleanupError)
            }
            Log.w(TAG, "Could not save $kind snapshot", error)
            null
        }
    }

    private fun <T> read(
        context: Context,
        kind: String,
        id: String,
        decode: (JsonReader) -> T
    ): T? {
        if (!idPattern.matches(id)) return null
        return try {
            val file = File(directory(context, kind), "$id.json")
            val result = JsonReader(file.reader(Charsets.UTF_8).buffered()).use(decode)
            file.setLastModified(System.currentTimeMillis())
            result
        } catch (error: Exception) {
            Log.w(TAG, "Could not read $kind snapshot", error)
            null
        }
    }

    private fun directory(context: Context, kind: String): File =
        File(context.noBackupFilesDir, "activity_lists/$kind")

    private fun pruneOldSnapshots(directory: File, current: File) {
        val cutoff = System.currentTimeMillis() - MAX_UNUSED_AGE_MS
        directory.listFiles()?.forEach { file ->
            if (file != current && file.extension == "json" && file.lastModified() in 1L until cutoff) {
                file.delete()
            }
        }
    }
}
