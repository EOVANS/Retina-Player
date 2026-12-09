package `is`.xyz.mpv.ui

import android.content.Context
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.view.Gravity
import android.widget.CheckedTextView
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentActivity
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceViewHolder
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import `is`.xyz.mpv.R

class AppearancePreference(context: Context, attrs: AttributeSet?) : Preference(context, attrs) {
    internal var currentValue: String = ""
        set(value) {
            if (field == value) return
            field = value
            notifyChanged()
        }
    internal var optionLabels = emptyList<String>()

    init {
        layoutResource = R.layout.retina_appearance_preference
        isPersistent = false
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.itemView.background = context.feedback(R.color.retina_field, 16)
        val value = holder.findViewById(R.id.appearance_value) as TextView
        value.text = currentValue
        value.setTextColor(context.uiColor(R.color.retina_accent))
        value.background = context.rounded(R.color.retina_accent_surface, 100)
        (holder.findViewById(android.R.id.icon) as? ImageView)?.imageTintList =
            ColorStateList.valueOf(context.uiColor(R.color.retina_accent))
    }
}

/** Frequentum's appearance cards and checked choice sheets, using Retina's Views. */
internal fun PreferenceFragmentCompat.bindAppearancePreferences() {
    val activity = requireActivity()
    val languages = AppearanceSettings.languages(activity)
    findPreference<AppearancePreference>(AppearanceSettings.LANGUAGE_KEY)?.apply {
        optionLabels = languages.map { it.label }
        currentValue = AppearanceSettings.currentLanguage(languages).label
        setOnPreferenceClickListener {
            val selected = AppearanceSettings.currentLanguage(languages)
            showAppearanceChoices(
                activity, activity.getText(R.string.settings_language), languages, selected, LanguageOption::label
            ) { choice ->
                if (choice.tag != selected.tag) {
                    currentValue = choice.label
                    AppearanceSettings.setLanguage(choice)
                }
            }
            true
        }
    }
    val themes = listOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.SYSTEM)
    findPreference<AppearancePreference>(AppearanceSettings.THEME_KEY)?.apply {
        optionLabels = themes.map { activity.getString(it.label) }
        currentValue = activity.getString(AppearanceSettings.themeMode(activity).label)
        setOnPreferenceClickListener {
            showAppearanceChoices(
                activity, activity.getText(R.string.settings_theme_mode), themes, AppearanceSettings.themeMode(activity),
                { activity.getString(it.label) }
            ) { choice ->
                currentValue = activity.getString(choice.label)
                AppearanceSettings.setThemeMode(activity, choice)
            }
            true
        }
    }
}

private fun <T> showAppearanceChoices(
    activity: FragmentActivity,
    title: CharSequence,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    choose: (T) -> Unit,
) {
    WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        .hide(WindowInsetsCompat.Type.ime())
    (activity.currentFocus as? EditText)?.clearFocus()
    val dialog = BottomSheetDialog(activity, R.style.RetinaBottomSheet)
    val context = dialog.context
    val rows = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPaddingRelative(context.dp(16), context.dp(16), context.dp(16), context.dp(24))
        addView(context.heading(title, 25).apply {
            setPaddingRelative(context.dp(8), 0, context.dp(8), context.dp(8))
        }, LinearLayout.LayoutParams(-1, -2))
    }
    var selectedRow: CheckedTextView? = null
    for (option in options) {
        val checked = option == selected
        val row = CheckedTextView(context).apply {
            text = label(option)
            textSize = 17f
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(64)
            setPaddingRelative(context.dp(20), context.dp(8), context.dp(20), context.dp(8))
            setTextColor(context.getColor(R.color.retina_text))
            background = context.feedback(
                if (checked) R.color.retina_accent_surface else R.color.retina_surface, 28
            )
            isChecked = checked
            if (checked) {
                setCheckMarkDrawable(R.drawable.ic_retina_check)
                checkMarkTintList = ColorStateList.valueOf(context.uiColor(R.color.retina_accent))
            }
            isFocusable = true
            setOnClickListener {
                dialog.dismiss()
                choose(option)
            }
        }
        if (checked) selectedRow = row
        rows.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
    }
    val scroll = ScrollView(context).apply { addView(rows) }
    dialog.setContentView(scroll)
    dialog.behavior.maxHeight = (activity.window.decorView.height * 0.88f).toInt().coerceAtLeast(context.dp(170))
    dialog.behavior.maxWidth = context.dp(640)
    dialog.setOnShowListener {
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        scroll.post {
            val bottom = selectedRow?.bottom ?: 0
            if (bottom > scroll.height) scroll.scrollTo(0, bottom - scroll.height)
        }
    }
    dialog.show()
}
