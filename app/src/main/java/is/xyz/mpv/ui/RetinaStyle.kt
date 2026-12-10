package `is`.xyz.mpv.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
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
    const val AMOLED = "retina_amoled"
    private const val LEGACY_DYNAMIC = "material_you_theming"

    private fun prefs(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)

    fun migrate(context: Context) {
        val prefs = prefs(context)
        if (!prefs.contains(STYLE) && prefs.getBoolean(LEGACY_DYNAMIC, false))
            prefs.edit { putString(STYLE, "dynamic") }
    }

    fun mode(context: Context): String = prefs(context).getString(STYLE, "default") ?: "default"

    fun supportedDynamic(): Boolean = Build.VERSION.SDK_INT >= 31 && DynamicColors.isDynamicColorAvailable()

    fun amoled(context: Context): Boolean = prefs(context).getBoolean(AMOLED, false)

    fun night(context: Context): Boolean =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

    fun amoledActive(context: Context): Boolean = amoled(context) && night(context)

    fun pageColor(context: Context): Int =
        if (amoledActive(context)) Color.BLACK else context.getColor(R.color.retina_page)

    fun videoAreaColor(context: Context): Int =
        if (amoledActive(context)) Color.BLACK else context.getColor(R.color.retina_video_area)

    fun identity(context: Context): String = buildString {
        when (val mode = mode(context)) {
            "custom" -> append("custom:${prefs(context).getString(CUSTOM_COLOR, "indigo")}")
            else -> append(mode)
        }
        if (amoledActive(context)) append(":amoled")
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
        if (amoledActive(activity)) {
            activity.theme.applyStyle(R.style.RetinaAmoled, true)
            activity.window.setBackgroundDrawableResource(android.R.color.black)
        }
    }
}

internal fun Context.uiColor(@ColorRes resource: Int): Int {
    val attribute = when (resource) {
        R.color.retina_accent, R.color.retina_feedback -> androidx.appcompat.R.attr.colorPrimary
        R.color.retina_accent_surface -> MaterialR.attr.colorPrimaryContainer
        R.color.retina_on_accent -> MaterialR.attr.colorOnPrimary
        R.color.retina_field -> MaterialR.attr.colorSurfaceContainerHighest
        R.color.retina_surface -> MaterialR.attr.colorSurface
        R.color.retina_text -> MaterialR.attr.colorOnSurface
        R.color.retina_secondary -> MaterialR.attr.colorOnSurfaceVariant
        R.color.retina_outline -> MaterialR.attr.colorOutline
        else -> return getColor(resource)
    }
    val value = TypedValue()
    if (!theme.resolveAttribute(attribute, value, true)) return getColor(resource)
    val color = if (value.resourceId != 0) getColor(value.resourceId) else value.data
    return when {
        resource == R.color.retina_feedback -> ColorUtils.setAlphaComponent(color, Color.alpha(getColor(resource)))
        resource == R.color.retina_field && RetinaStyle.mode(this) == "custom" ->
            ColorUtils.blendARGB(color, uiColor(R.color.retina_accent), 0.09f)
        else -> color
    }
}
