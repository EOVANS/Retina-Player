package `is`.xyz.mpv.ui

import android.app.Activity
import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import `is`.xyz.mpv.R
import java.text.NumberFormat
import java.text.ParsePosition
import kotlin.math.roundToInt

internal class PlayerSheet(activity: Activity, title: Int, private val restore: () -> Unit) {
    private val dialog = BottomSheetDialog(activity, R.style.RetinaBottomSheet)
    val context: Context get() = dialog.context
    val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var afterDismiss: (() -> Unit)? = null
    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(12))
        addView(View(context).apply { background = context.rounded(R.color.retina_outline, 100) },
            LinearLayout.LayoutParams(context.dp(32), context.dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        addView(context.heading(context.getText(title), 22).apply {
            setPadding(context.dp(8), context.dp(12), context.dp(8), context.dp(10))
        }, LinearLayout.LayoutParams(-1, -2))
    }

    init {
        dialog.behavior.maxWidth = context.dp(600)
        dialog.behavior.maxHeight = (activity.window.decorView.height * 0.88f).toInt().coerceAtLeast(context.dp(160))
        dialog.setOnShowListener { dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED }
        dialog.setOnDismissListener {
            if (!activity.isFinishing && !activity.isDestroyed) {
                restore()
                afterDismiss?.invoke()
            }
        }
    }

    fun show(scroll: Boolean = true) {
        val content = if (scroll) ScrollView(context).apply { addView(body) } else body
        panel.addView(content, LinearLayout.LayoutParams(-1, -2))
        dialog.setContentView(panel)
        dialog.show()
    }

    fun dismiss(then: (() -> Unit)? = null) {
        afterDismiss = then
        dialog.dismiss()
    }

    fun choice(label: CharSequence, selected: Boolean = false, action: () -> Unit) {
        body.addView(context.label(label, 16, true).apply {
            minimumHeight = context.dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(context.dp(14), context.dp(9), context.dp(14), context.dp(9))
            isFocusable = true
            isSelected = selected
            background = context.feedback(if (selected) R.color.retina_accent_surface else android.R.color.transparent, 16)
            if (selected) {
                val mark = AppCompatResources.getDrawable(context, R.drawable.ic_retina_check)?.mutate()
                mark?.setTint(context.uiColor(R.color.retina_accent))
                setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, mark, null)
                compoundDrawablePadding = context.dp(12)
            }
            setOnClickListener { dismiss(action) }
        }, LinearLayout.LayoutParams(-1, -2))
    }

    fun buttons(confirm: () -> Unit) {
        body.addView(LinearLayout(context).apply {
            gravity = Gravity.END
            addView(context.pill(R.string.dialog_cancel) { dismiss() })
            addView(context.pill(R.string.dialog_ok, true) {
                confirm()
                dismiss()
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(10) })
    }
}

internal data class PlayerTool(val label: CharSequence, val icon: Int, val run: () -> Unit)

internal fun PlayerSheet.tools(items: List<PlayerTool>) {
    val columns = if (context.resources.configuration.screenWidthDp >= 360) 4 else 3
    items.chunked(columns).forEach { group ->
        val row = LinearLayout(context).apply {
            isBaselineAligned = false
            weightSum = columns.toFloat()
        }
        group.forEach { tool ->
            row.addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER
                orientation = LinearLayout.VERTICAL
                minimumHeight = context.dp(76)
                setPadding(context.dp(4), context.dp(10), context.dp(4), context.dp(10))
                background = context.feedback(R.color.retina_field, 18)
                isFocusable = true
                contentDescription = tool.label
                addView(context.icon(tool.icon), LinearLayout.LayoutParams(context.dp(24), context.dp(24)))
                addView(context.label(tool.label, 13, true).apply {
                    gravity = Gravity.CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(6) })
                setOnClickListener { dismiss(tool.run) }
            }, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(context.dp(3), 0, context.dp(3), 0) })
        }
        body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(6) })
    }
}

internal fun formatPlaybackSpeed(speed: Double): String = NumberFormat.getNumberInstance().apply {
    maximumFractionDigits = 2
}.format(speed) + "×"

internal fun PlayerSheet.speed(current: Double, change: (Double) -> Unit) {
    val presets = listOf(0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0, 2.5, 3.0, 3.5, 4.0)
    var selected = current
    val options = mutableListOf<Pair<Double, TextView>>()
    val value = context.label("", 22, true).apply {
        minimumHeight = context.dp(48)
        gravity = Gravity.CENTER
        isFocusable = true
        contentDescription = context.getText(R.string.retina_speed_edit)
        background = context.feedback(R.color.retina_field, 100)
        val edit = AppCompatResources.getDrawable(context, R.drawable.ic_retina_rename)?.mutate()
        edit?.setTint(context.uiColor(R.color.retina_secondary))
        edit?.setBounds(0, 0, context.dp(18), context.dp(18))
        setPaddingRelative(context.dp(12), 0, context.dp(12), 0)
        setCompoundDrawablesRelative(null, null, edit, null)
    }
    val slider = SeekBar(context).apply {
        max = 75
        contentDescription = context.getText(R.string.title_speed_dialog)
    }
    fun update(next: Double, apply: Boolean = true) {
        selected = next
        value.text = formatPlaybackSpeed(next)
        slider.progress = ((next - 0.25) * 20).roundToInt().coerceIn(0, slider.max)
        for ((speed, button) in options) {
            val active = speed == next
            button.isSelected = active
            button.background = context.feedback(if (active) R.color.retina_accent_surface else R.color.retina_field, 100)
        }
        if (apply) change(next)
    }
    fun stepButton(label: String, description: Int, step: Int) = context.label(label, 22, true).apply {
        gravity = Gravity.CENTER
        contentDescription = context.getText(description)
        background = context.feedback(R.color.retina_field, 100)
        isFocusable = true
        setOnClickListener { update(((selected * 20).roundToInt() + step).coerceIn(4, 120) / 20.0) }
    }
    value.setOnClickListener {
        val format = NumberFormat.getNumberInstance().apply {
            maximumFractionDigits = 2
            isGroupingUsed = false
        }
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(format.format(selected))
            selectAll()
        }
        val editor = LinearLayout(context).apply {
            setPadding(context.dp(24), context.dp(8), context.dp(24), 0)
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        val entry = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.retina_speed_edit)
            .setView(editor)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_ok, null)
            .create()
        entry.setOnShowListener {
            input.requestFocus()
            entry.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val text = input.text.toString().trim()
                val position = ParsePosition(0)
                val speed = text.toDoubleOrNull() ?: format.parse(text, position)?.toDouble()?.takeIf { position.index == text.length }
                if (speed == null || speed !in 0.2..6.0) {
                    input.error = context.getText(R.string.retina_speed_invalid)
                } else {
                    update(speed)
                    entry.dismiss()
                }
            }
        }
        entry.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        entry.show()
    }
    body.addView(LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(stepButton("−", R.string.retina_speed_slower, -1), LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        addView(value, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dp(20); marginEnd = context.dp(20) })
        addView(stepButton("+", R.string.retina_speed_faster, 1), LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
    }, LinearLayout.LayoutParams(-1, -2))
    body.addView(LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(context.label(formatPlaybackSpeed(0.25), 12))
        addView(slider, LinearLayout.LayoutParams(0, context.dp(48), 1f))
        addView(context.label(formatPlaybackSpeed(4.0), 12))
    }, LinearLayout.LayoutParams(-1, -2))
    slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
            if (fromUser) update((progress + 5) / 20.0)
        }
        override fun onStartTrackingTouch(bar: SeekBar) = Unit
        override fun onStopTrackingTouch(bar: SeekBar) = Unit
    })
    presets.chunked(4).forEach { group ->
        val row = LinearLayout(context)
        for (preset in group) {
            val chip = context.label(formatPlaybackSpeed(preset), 14, true).apply {
                minimumHeight = context.dp(48)
                gravity = Gravity.CENTER
                isFocusable = true
                setOnClickListener { update(preset) }
            }
            options += preset to chip
            row.addView(chip, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dp(3); marginEnd = context.dp(3) })
        }
        body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(6) })
    }
    update(current, apply = false)
}
