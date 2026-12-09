package `is`.xyz.mpv.ui

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.core.os.LocaleListCompat
import androidx.preference.PreferenceManager
import `is`.xyz.mpv.R
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

/** Theme modes and leading language choices ported from Frequentum's settings. */
internal enum class ThemeMode(val delegateMode: Int, val label: Int) {
    SYSTEM(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, R.string.settings_theme_system),
    LIGHT(AppCompatDelegate.MODE_NIGHT_NO, R.string.settings_theme_light),
    DARK(AppCompatDelegate.MODE_NIGHT_YES, R.string.settings_theme_dark),
}

internal enum class AppLanguage(val tag: String, val label: Int) {
    SYSTEM("", R.string.settings_language_system),
    SIMPLIFIED_CHINESE("zh-CN", R.string.language_simplified_chinese),
    TRADITIONAL_CHINESE("zh-TW", R.string.language_traditional_chinese),
    ENGLISH("en", R.string.language_english),
    JAPANESE("ja", R.string.language_japanese),
}

internal data class LanguageOption(val tag: String, val label: String)

internal object AppearanceSettings {
    const val LANGUAGE_KEY = "app_language"
    const val THEME_KEY = "theme_mode"

    private fun preferences(context: Context) =
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext)

    fun themeMode(context: Context): ThemeMode {
        val saved = preferences(context).getString(THEME_KEY, null)
        return ThemeMode.entries.firstOrNull { it.name == saved } ?: ThemeMode.SYSTEM
    }

    fun applySavedTheme(context: Context) {
        AppCompatDelegate.setDefaultNightMode(themeMode(context).delegateMode)
    }

    fun setThemeMode(context: Context, mode: ThemeMode) {
        if (mode == themeMode(context)) return
        preferences(context).edit { putString(THEME_KEY, mode.name) }
        AppCompatDelegate.setDefaultNightMode(mode.delegateMode)
    }

    fun languages(context: Context): List<LanguageOption> = buildList {
        for (language in AppLanguage.entries) {
            add(LanguageOption(language.tag, context.getString(language.label)))
        }
        context.resources.getXml(R.xml.locales_config).use { xml ->
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG || xml.name != "locale") continue
                val tag = xml.getAttributeValue("http://schemas.android.com/apk/res/android", "name")
                if (tag == null || any { it.tag.equals(tag, ignoreCase = true) }) continue
                val locale = Locale.forLanguageTag(tag)
                add(LanguageOption(tag, locale.getDisplayName(locale)))
            }
        }
    }

    fun currentLanguage(choices: List<LanguageOption>): LanguageOption {
        val tag = AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore(',')
        choices.firstOrNull { it.tag.equals(tag, ignoreCase = true) }?.let { return it }
        val locale = Locale.forLanguageTag(tag)
        val canonicalTag = if (locale.language == "zh") {
            if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
        } else {
            choices.firstOrNull { Locale.forLanguageTag(it.tag).language == locale.language }?.tag
        }
        return choices.firstOrNull { it.tag == canonicalTag }
            ?: LanguageOption(tag, locale.getDisplayName(locale))
    }

    fun setLanguage(option: LanguageOption) {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(option.tag))
    }
}
