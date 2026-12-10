package `is`.xyz.mpv.ui

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.provider.OpenableColumns
import `is`.xyz.mpv.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors

internal data class LibraryVideo(
    val path: String,
    val title: String,
    val folder: String? = null,
    val durationMs: Long = 0,
    val thumbnailUri: Uri? = null,
    val folderKey: String? = folder
)

internal object VideoLibrary {
    fun rename(context: Context, uri: Uri, name: String): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply { put(MediaColumns.DISPLAY_NAME, name) }
        if (Build.VERSION.SDK_INT >= 29) return resolver.update(uri, values, null, null) > 0

        @Suppress("DEPRECATION")
        val path = resolver.query(uri, arrayOf(MediaColumns.DATA), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: return false
        val original = File(path)
        val renamed = File(original.parentFile ?: return false, name)
        Files.move(original.toPath(), renamed.toPath())
        var updated = false
        try {
            @Suppress("DEPRECATION")
            values.put(MediaColumns.DATA, renamed.path)
            updated = resolver.update(uri, values, null, null) > 0
            return updated
        } finally {
            if (!updated) Files.move(renamed.toPath(), original.toPath())
        }
    }

    fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    fun read(context: Context, signal: CancellationSignal): List<LibraryVideo> {
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val rules = VideoFileRules(context)
        val folderColumn = if (Build.VERSION.SDK_INT >= 29) "relative_path" else "bucket_display_name"
        val volumeColumn = "volume_name"
        val projection = arrayOf("_id", "_display_name", "duration", folderColumn, "bucket_id")
        val selection = if (Build.VERSION.SDK_INT >= 29) projection + volumeColumn else projection
        return context.contentResolver.query(
            collection, selection, null, null, "date_added DESC, _id DESC", signal
        )?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    signal.throwIfCanceled()
                    val itemCollection = if (Build.VERSION.SDK_INT >= 29) {
                        cursor.getString(5)?.let { MediaStore.Video.Media.getContentUri(it) } ?: collection
                    } else collection
                    val uri = ContentUris.withAppendedId(itemCollection, cursor.getLong(0))
                    val directory = cursor.getString(3)?.trimEnd('/')
                    val folder = directory?.substringAfterLast('/')?.takeIf(String::isNotBlank)
                    val title = cursor.getString(1)?.takeIf(String::isNotBlank)
                        ?: context.getString(R.string.retina_all_videos)
                    if (!rules.allows(title, "${directory.orEmpty()}/$title")) continue
                    val folderKey = "${itemCollection}:${cursor.getString(4) ?: directory.orEmpty()}"
                    add(LibraryVideo(uri.toString(), title, folder, cursor.getLong(2), uri, folderKey))
                }
            }
        } ?: emptyList()
    }
}

internal object WatchHistory {
    private const val KEY = "recent_videos"
    private const val LIMIT = 40
    private val writer = Executors.newSingleThreadExecutor()

    private fun prefs(context: Context) = context.getSharedPreferences("watch_history", Context.MODE_PRIVATE)

    @Synchronized
    fun read(context: Context): List<LibraryVideo> {
        val records = runCatching { JSONArray(prefs(context).getString(KEY, "[]")) }.getOrElse { JSONArray() }
        return buildList {
            for (index in 0 until records.length()) {
                val entry = records.optJSONObject(index) ?: continue
                val path = entry.optString("path")
                val title = entry.optString("title")
                if (path.isNotEmpty() && title.isNotEmpty()) {
                    val uri = Uri.parse(path).takeIf { it.scheme == "content" }
                    add(LibraryVideo(path, title, durationMs = entry.optLong("duration"), thumbnailUri = uri))
                }
            }
        }
    }

    fun record(context: Context, path: String, original: Uri?, durationMs: Long) {
        val app = context.applicationContext
        val uri = original ?: Uri.parse(path)
        // Transient playlists and URL credentials cannot be reopened from the history.
        val source = when {
            uri.scheme == "content" -> uri.toString()
            uri.scheme == "file" -> uri.path ?: return
            uri.scheme == null && path.startsWith('/') -> path
            uri.isHierarchical && uri.host != null && uri.userInfo == null && uri.query == null &&
                uri.scheme in setOf("http", "https", "rtsp", "rtmp", "rtmps", "ftp") -> uri.toString()
            else -> return
        }
        writer.execute {
            val title = when (uri.scheme) {
                "content" -> VideoLibrary.displayName(app, uri)
                null, "file" -> File(source).name
                else -> uri.lastPathSegment?.takeIf(String::isNotBlank) ?: uri.host
            } ?: return@execute
            put(app, LibraryVideo(source, title, durationMs = durationMs))
        }
    }

    @Synchronized
    fun remove(context: Context, path: String) {
        write(context, read(context).filterNot { it.path == path })
    }

    @Synchronized
    fun rename(context: Context, path: String, name: String) {
        val videos = read(context)
        if (videos.any { it.path == path && it.title != name }) {
            write(context, videos.map { if (it.path == path) it.copy(title = name) else it })
        }
    }

    @Synchronized
    private fun put(context: Context, video: LibraryVideo) {
        write(context, (listOf(video) + read(context).filterNot { it.path == video.path }).take(LIMIT))
    }

    private fun write(context: Context, videos: List<LibraryVideo>) {
        val entries = JSONArray()
        for (video in videos) {
            entries.put(JSONObject().put("path", video.path).put("title", video.title)
                .put("duration", video.durationMs))
        }
        prefs(context).edit().putString(KEY, entries.toString()).apply()
    }

    fun observe(context: Context, listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs(context).registerOnSharedPreferenceChangeListener(listener)
    }

    fun stopObserving(context: Context, listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs(context).unregisterOnSharedPreferenceChangeListener(listener)
    }
}
