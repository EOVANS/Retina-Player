package `is`.xyz.mpv.ui

import android.content.Context
import androidx.preference.PreferenceManager
import java.io.File
import java.util.Locale

internal class VideoFileRules(context: Context) {
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val showHidden = preferences.getBoolean("show_hidden_files", false)
    val showNomedia = preferences.getBoolean("show_nomedia", false)
    private val blacklist = preferences.getString("file_blacklist", "").orEmpty().lineSequence()
        .map { normalize(it.trim()) }.filter { it.isNotEmpty() }.toList()

    fun allows(name: String, path: String): Boolean {
        val parts = normalize(path).split('/').filter { it.isNotEmpty() }
        val normalized = "/${parts.joinToString("/")}/"
        if (blacklist.any { entry ->
                if ('/' in entry) normalized.contains("/$entry/")
                else entry in parts || name.equals(entry, ignoreCase = true)
            }) return false
        return if (name.equals(".nomedia", ignoreCase = true)) showNomedia else
            showHidden || (!name.startsWith('.') && parts.none { it.startsWith('.') })
    }

    fun allows(file: File): Boolean {
        if (!allows(file.name, file.path)) return false
        if (showNomedia) return true
        val directory = if (file.isDirectory) file else file.parentFile
        return directory == null || !File(directory, ".nomedia").isFile
    }

    private fun normalize(path: String) = path.replace('\\', '/').trim('/').lowercase(Locale.ROOT)
}
