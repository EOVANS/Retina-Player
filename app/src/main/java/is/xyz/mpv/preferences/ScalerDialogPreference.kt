package `is`.xyz.mpv.preferences

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import androidx.preference.Preference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import `is`.xyz.mpv.R
import `is`.xyz.mpv.databinding.ScalerPrefBinding

class ScalerDialogPreference(
    context: Context,
    attrs: AttributeSet? = null
) : Preference(context, attrs) {
    private val entries: Array<String>

    init {
        isPersistent = false

        // read list of scalers from specified resource
        val styledAttrs = context.obtainStyledAttributes(attrs, R.styleable.ScalerPreferenceDialog)
        val res = styledAttrs.getResourceId(R.styleable.ScalerPreferenceDialog_entries, -1)
        entries = context.resources.getStringArray(res)

        styledAttrs.recycle()
    }

    override fun onClick() {
        val dialog = MaterialAlertDialogBuilder(context).setTitle(title)
        val binding = ScalerPrefBinding.inflate(LayoutInflater.from(dialog.context))
        val default = context.getString(R.string.retina_scaler_default)
        val prefs = sharedPreferences ?: return
        binding.scaler.setSimpleItems(arrayOf(default, *entries))
        binding.scaler.setText(prefs.getString(key, "").orEmpty().ifEmpty { default }, false)
        binding.param1.setText(prefs.getString("${key}_param1", ""))
        binding.param2.setText(prefs.getString("${key}_param2", ""))
        dialog.setView(binding.root)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_ok) { _, _ ->
                val selection = binding.scaler.text.toString()
                prefs.edit()
                    .putString(key, if (selection == default) "" else selection)
                    .putString("${key}_param1", binding.param1.text.toString())
                    .putString("${key}_param2", binding.param2.text.toString())
                    .apply()
            }
            .show()
    }
}
