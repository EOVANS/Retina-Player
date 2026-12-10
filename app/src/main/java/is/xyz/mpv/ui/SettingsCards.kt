package `is`.xyz.mpv.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.recyclerview.widget.RecyclerView
import `is`.xyz.mpv.R
import `is`.xyz.mpv.preferences.HeroPreference

/** Draws a single rounded surface behind the visible rows of each preference category. */
internal class SettingsCards(
    context: Context,
    private val screen: PreferenceGroup,
    private val adapter: RecyclerView.Adapter<*>,
    private val positions: PreferenceGroup.PreferencePositionCallback
) : RecyclerView.ItemDecoration() {
    private val spacing = context.dp(12)
    private val endPadding = context.dp(6)
    private val nestedInset = context.dp(12)
    private val bounds = Rect()
    private var rows: List<Preference?>? = null
    private val dataObserver = object : RecyclerView.AdapterDataObserver() {
        override fun onChanged() { rows = null }
        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = onChanged()
        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = onChanged()
        override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) = onChanged()
    }
    private val backgrounds = List(4) { ends ->
        val radius = context.dp(22).toFloat()
        val top = if (ends and FIRST != 0) radius else 0f
        val bottom = if (ends and LAST != 0) radius else 0f
        GradientDrawable().apply {
            setColor(context.uiColor(R.color.retina_surface))
            cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
        }
    }

    init {
        adapter.registerAdapterDataObserver(dataObserver)
    }

    fun detach() {
        adapter.unregisterAdapterDataObserver(dataObserver)
    }

    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        val position = parent.getChildAdapterPosition(view)
        val visibleRows = visibleRows()
        val preference = visibleRows.getOrNull(position) ?: return
        if (preference is HeroPreference) {
            outRect.set(0, 0, 0, 0)
            return
        }
        val inset = if (preference is AppearancePreference || preference is PreferenceCategory) nestedInset else 0
        val last = group(preference) != group(visibleRows.getOrNull(position + 1))
        outRect.set(inset, 0, inset, if (last) endPadding + spacing else 0)
    }

    override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val visibleRows = visibleRows()
        for (index in 0 until parent.childCount) {
            val child = parent.getChildAt(index)
            val position = parent.getChildAdapterPosition(child)
            val preference = visibleRows.getOrNull(position)
            if (preference is HeroPreference) continue
            val currentGroup = group(preference) ?: continue
            val first = currentGroup != group(visibleRows.getOrNull(position - 1))
            val last = currentGroup != group(visibleRows.getOrNull(position + 1))
            val ends = (if (first) FIRST else 0) or (if (last) LAST else 0)
            parent.getDecoratedBoundsWithMargins(child, bounds)
            val offset = child.translationY.toInt()
            val background = backgrounds[ends]
            background.setBounds(bounds.left, bounds.top + offset,
                bounds.right, bounds.bottom + offset - if (last) spacing else 0)
            background.draw(canvas)
        }
    }

    private fun group(preference: Preference?) =
        (preference?.parent as? PreferenceCategory) ?: preference

    private fun visibleRows(): List<Preference?> = rows ?: MutableList<Preference?>(adapter.itemCount) { null }.also {
        collectRows(screen, it)
        rows = it
    }

    private fun collectRows(group: PreferenceGroup, visibleRows: MutableList<Preference?>) {
        for (index in 0 until group.preferenceCount) {
            val preference = group.getPreference(index)
            val position = positions.getPreferenceAdapterPosition(preference)
            if (position !in visibleRows.indices) continue
            visibleRows[position] = preference
            if (preference is PreferenceCategory) collectRows(preference, visibleRows)
        }
    }

    private companion object {
        const val FIRST = 1
        const val LAST = 2
    }
}
