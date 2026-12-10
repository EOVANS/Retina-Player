package `is`.xyz.mpv.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.Layout
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import `is`.xyz.mpv.R
import kotlin.math.roundToInt

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

internal fun Context.rounded(@ColorRes fill: Int, radius: Int, @ColorRes stroke: Int = 0) =
    GradientDrawable().apply {
        setColor(uiColor(fill))
        cornerRadius = dp(radius).toFloat()
        if (stroke != 0) setStroke(dp(1), uiColor(stroke))
    }

internal fun Context.feedback(@ColorRes fill: Int, radius: Int, @ColorRes stroke: Int = 0) =
    RippleDrawable(
        ColorStateList.valueOf(uiColor(R.color.retina_feedback)),
        rounded(fill, radius, stroke),
        rounded(android.R.color.white, radius)
    )

internal fun Context.label(text: CharSequence, size: Int, medium: Boolean = false) =
    TextView(this).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(context.uiColor(R.color.retina_text))
        if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        applyCjkLineBreaking()
    }

// 中文排版：高质量断行，句末标点尽量不落到行首，词语不会被拆到两行
private fun TextView.applyCjkLineBreaking() {
    breakStrategy = Layout.BREAK_STRATEGY_HIGH_QUALITY
}

internal fun Context.heading(text: CharSequence, size: Int) = label(text, size, true).apply {
    ViewCompat.setAccessibilityHeading(this, true)
}

internal fun Context.icon(icon: Int, @ColorRes tint: Int = R.color.retina_text) =
    ImageView(this).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(context.uiColor(tint))
        scaleType = ImageView.ScaleType.CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

internal fun Context.circleButton(icon: Int, title: Int, action: () -> Unit) =
    ImageButton(this).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(context.uiColor(R.color.retina_accent))
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = context.getText(title)
        tooltipText = contentDescription
        background = context.feedback(R.color.retina_field, 100)
        setOnClickListener { action() }
    }

internal fun Context.pill(title: Int, primary: Boolean = false, action: () -> Unit) =
    label(getText(title), 14, true).apply {
        gravity = Gravity.CENTER
        minimumHeight = context.dp(48)
        setPaddingRelative(context.dp(16), context.dp(8), context.dp(16), context.dp(8))
        val color = if (primary) R.color.retina_accent else R.color.retina_field
        background = context.feedback(color, 100)
        if (primary) setTextColor(context.uiColor(R.color.retina_on_accent))
        isFocusable = true
        setOnClickListener { action() }
    }

internal class RetinaSearchField(
    context: Context,
    title: Int,
    value: String,
    onEdit: (String) -> Unit
) : LinearLayout(context) {
    val input = EditText(context).apply {
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        setHint(title)
        setText(value)
        setTextColor(context.uiColor(R.color.retina_text))
        setHintTextColor(context.uiColor(R.color.retina_secondary))
        textSize = 16f
        setPadding(0, 0, 0, 0)
        background = null
        setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            ViewCompat.getWindowInsetsController(this)?.hide(WindowInsetsCompat.Type.ime())
            true
        }
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        background = context.rounded(R.color.retina_field, 100)
        minimumHeight = context.dp(52)
        addView(context.icon(R.drawable.ic_retina_search, R.color.retina_secondary),
            LayoutParams(context.dp(46), context.dp(48)))
        addView(input, LayoutParams(0, context.dp(48), 1f))
        val clear = context.circleButton(R.drawable.ic_retina_close, R.string.retina_clear) {
            input.text.clear()
        }
        clear.background = context.feedback(android.R.color.transparent, 100)
        addView(clear, LayoutParams(context.dp(48), context.dp(48)))
        clear.isVisible = value.isNotEmpty()
        input.doAfterTextChanged {
            clear.isVisible = !it.isNullOrEmpty()
            onEdit(it.toString())
        }
    }
}

internal fun TextView.limitLines(lines: Int) {
    maxLines = lines
    ellipsize = TextUtils.TruncateAt.END
}
