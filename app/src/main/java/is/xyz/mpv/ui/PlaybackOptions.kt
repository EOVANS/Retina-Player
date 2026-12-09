package `is`.xyz.mpv.ui

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

internal object PlaybackOptions {
    private val screenshotSequence = AtomicInteger()
    private val timestamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)

    // Read the same watch-later entry that mpv uses. The file is still written by mpv.
    fun savedPosition(directory: File, path: String): Double? {
        if (path.isBlank()) return null
        val hash = MessageDigest.getInstance("MD5").digest(path.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
        val file = File(directory, hash).takeIf(File::isFile)
            ?: File(directory, hash.uppercase(Locale.ROOT)).takeIf(File::isFile)
            ?: return null
        return runCatching {
            file.useLines { lines ->
                lines.firstOrNull { it.startsWith("start=") }
                    ?.substringAfter('=')?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 1.0 }
            }
        }.getOrNull()
    }

    fun screenshotFormat(prefs: SharedPreferences): String =
        prefs.getString("screenshot_format", "png").takeIf { it in setOf("png", "jpg") } ?: "png"

    fun screenshotTemplate(prefs: SharedPreferences): String =
        prefs.getString("screenshot_name", null).orEmpty().replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "-")
            .take(100).trim('.', ' ').ifBlank { "retina-%n" }

    fun screenshotName(prefs: SharedPreferences, title: String, positionSeconds: Double): String {
        val name = screenshotTemplate(prefs).replace(
            Regex("%[nfp]"),
        ) {
            when (it.value) {
                "%n" -> "%04d".format(Locale.ROOT, screenshotSequence.incrementAndGet())
                "%f" -> title.substringBeforeLast('.', title)
                else -> (positionSeconds.coerceAtLeast(0.0).toLong() * 1000).toString()
            }
        }.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "-").take(100).trim('.', ' ').ifBlank { "retina" }
        val suffix = if (prefs.getBoolean("screenshot_timestamp", true)) "-${LocalDateTime.now().format(timestamp)}" else ""
        return "$name$suffix.${screenshotFormat(prefs)}"
    }

    fun publishScreenshot(context: Context, source: File, name: String) {
        val mime = if (name.endsWith(".jpg")) "image/jpeg" else "image/png"
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Retina Player")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            try {
                checkNotNull(resolver.openOutputStream(uri)).use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                check(resolver.update(uri, values, null, null) > 0)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val public = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val root = if (public.canWrite()) public else
                context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
            val directory = File(root, "Retina Player")
            directory.mkdirs()
            var target = File(directory, name)
            var index = 1
            while (!target.createNewFile()) {
                target = File(directory, "${name.substringBeforeLast('.')}-${index++}.${name.substringAfterLast('.')}")
            }
            try {
                source.copyTo(target, overwrite = true)
            } catch (e: Exception) {
                target.delete()
                throw e
            }
            MediaScannerConnection.scanFile(context, arrayOf(target.path), arrayOf(mime), null)
        }
    }
}
