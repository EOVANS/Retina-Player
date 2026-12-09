package `is`.xyz.mpv.ui

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.util.TypedValue
import androidx.annotation.ColorRes
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import androidx.preference.PreferenceManager
import com.google.android.material.color.DynamicColors
import `is`.xyz.mpv.R
import com.google.android.material.R as MaterialR

internal object RetinaStyle {
    const val STYLE = "retina_style"
    const val CUSTOM_COLOR = "retina_md_color"
    private const val LEGACY_DYNAMIC = "material_you_theming"

    private fun prefs(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)

    fun migrate(context: Context) {
        val prefs = prefs(context)
        if (!prefs.contains(STYLE) && prefs.getBoolean(LEGACY_DYNAMIC, false))
            prefs.edit { putString(STYLE, "dynamic") }
    }

    fun mode(context: Context): String = prefs(context).getString(STYLE, "default") ?: "default"

    fun supportedDynamic(): Boolean = Build.VERSION.SDK_INT >= 31 && DynamicColors.isDynamicColorAvailable()

    fun identity(context: Context): String = when (val mode = mode(context)) {
        "custom" -> "custom:${prefs(context).getString(CUSTOM_COLOR, "indigo")}"
        else -> mode
    }

    fun apply(activity: Activity) {
        when (mode(activity)) {
            "dynamic" -> if (supportedDynamic()) DynamicColors.applyToActivityIfAvailable(activity)
            "custom" -> {
                val overlay = when (prefs(activity).getString(CUSTOM_COLOR, "indigo")) {
                    "ocean" -> R.style.RetinaColorOcean
                    "teal" -> R.style.RetinaColorTeal
                    "violet" -> R.style.RetinaColorViolet
                    "rose" -> R.style.RetinaColorRose
                    "amber" -> R.style.RetinaColorAmber
                    else -> R.style.RetinaColorIndigo
                }
                activity.theme.applyStyle(overlay, true)
            }
        }
    }
}

internal fun Context.uiColor(@ColorRes resource: Int): Int {
    val attribute = when (resource) {
        R.color.retina_accent, R.color.retina_feedback -> androidx.appcompat.R.attr.colorPrimary
        R.color.retina_accent_surface -> MaterialR.attr.colorPrimaryContainer
        R.color.retina_on_accent -> MaterialR.attr.colorOnPrimary
        else -> return getColor(resource)
    }
    val value = TypedValue()
    if (!theme.resolveAttribute(attribute, value, true)) return getColor(resource)
    val color = if (value.resourceId != 0) getColor(value.resourceId) else value.data
    return if (resource == R.color.retina_feedback)
        ColorUtils.setAlphaComponent(color, Color.alpha(getColor(resource))) else color
}
