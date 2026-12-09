package `is`.xyz.mpv.ui

import android.os.Environment
import androidx.preference.ListPreference
import androidx.preference.PreferenceFragmentCompat
import `is`.xyz.mpv.R
import `is`.xyz.mpv.Utils
import java.io.File
import java.text.Collator
import java.util.Locale

internal fun PreferenceFragmentCompat.bindGeneralChoices() {
    val context = requireContext()
    findPreference<ListPreference>("default_file_manager_path")?.apply {
        val choices = linkedMapOf<String, String>()
        val root = Environment.getExternalStorageDirectory()
        choices[root.path] = context.getString(R.string.retina_default_storage)
        for (directory in listOf(Environment.DIRECTORY_MOVIES, Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_DCIM)) {
            val folder = File(root, directory)
            choices[folder.path] = directory
        }
        runCatching { Utils.getStorageVolumes(context) }.getOrDefault(emptyList()).forEach {
            choices.putIfAbsent(it.path.path, it.description)
        }
        val current = value
        if (current == "/sdcard" && root.path != current) {
            choices.putIfAbsent(current, context.getString(R.string.retina_default_storage))
        } else if (!current.isNullOrBlank()) {
            choices.putIfAbsent(current, current)
        }
        entryValues = choices.keys.toTypedArray()
        entries = choices.values.toTypedArray()
        if (current == "/sdcard" && root.path != current) value = root.path
    }

    val locale = context.resources.configuration.locales[0]
    val collator = Collator.getInstance(locale)
    val languages = Locale.getISOLanguages().mapNotNull { code ->
        val language = Locale.forLanguageTag(code)
        val tag = runCatching { language.isO3Language }.getOrNull() ?: return@mapNotNull null
        tag to language.getDisplayLanguage(locale)
    }.distinctBy { it.first }.sortedWith(compareBy(collator) { it.second })
    val default = "" to context.getString(R.string.retina_language_auto)
    for (key in listOf("default_audio_language", "default_subtitle_language")) {
        findPreference<ListPreference>(key)?.apply {
            val current = value
            val choices = listOf(default) + languages +
                if (!current.isNullOrEmpty() && languages.none { it.first == current }) listOf(current to current)
                else emptyList()
            entryValues = choices.map { it.first }.toTypedArray()
            entries = choices.map { it.second }.toTypedArray()
        }
    }
    findPreference<ListPreference>("auto_rotation")?.apply {
        if (value != "portrait" && value != "landscape" && value != "sensor") value = "sensor"
    }
}
