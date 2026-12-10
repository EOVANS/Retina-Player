package `is`.xyz.mpv.ui

import android.graphics.Rect
import android.graphics.drawable.DrawableWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ListPopupWindow
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.ViewCompat
import `is`.xyz.mpv.R

internal fun View.showRetinaMenu(
    items: List<Int>,
    @StringRes checkedItem: Int? = null,
    onClick: (Int) -> Unit
) {
    val bounds = Rect()
    getWindowVisibleDisplayFrame(bounds)
    val popup = ListPopupWindow(context).apply {
        anchorView = this@showRetinaMenu
        isModal = true
        setDropDownGravity(Gravity.END)
        val panel = context.rounded(R.color.retina_surface, 20, R.color.retina_outline)
        setBackgroundDrawable(object : DrawableWrapper(panel) {
            override fun getPadding(padding: Rect): Boolean {
                val inset = context.dp(6)
                padding.set(inset, inset, inset, inset)
                return true
            }
        })
        setContentWidth((bounds.width() - context.dp(24)).coerceIn(context.dp(48), context.dp(256)))
        verticalOffset = context.dp(4)
        setAdapter(object : ArrayAdapter<Int>(context, android.R.layout.simple_list_item_1, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val item = items[position]
                val checked = item == checkedItem
                return ((convertView as? TextView) ?: context.label("", 15, true)).apply {
                    text = context.getText(item)
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = context.dp(48)
                    setPaddingRelative(context.dp(14), context.dp(8), context.dp(14), context.dp(8))
                    compoundDrawablePadding = context.dp(12)
                    val tint = context.uiColor(if (checked) R.color.retina_accent else R.color.retina_text)
                    setTextColor(tint)
                    val checkmark = if (checked) AppCompatResources.getDrawable(context, R.drawable.ic_retina_check)
                        ?.mutate()?.apply { setTint(tint) } else null
                    setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, checkmark, null)
                    ViewCompat.setStateDescription(this, if (checked) context.getText(R.string.retina_menu_selected) else null)
                    background = if (checked) context.rounded(R.color.retina_accent_surface, 12) else null
                }
            }
        })
        setOnItemClickListener { _, _, position, _ ->
            dismiss()
            onClick(items[position])
        }
    }
    popup.show()
}
