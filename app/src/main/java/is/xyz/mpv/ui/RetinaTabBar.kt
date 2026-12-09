package `is`.xyz.mpv.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.TransitionDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.content.res.AppCompatResources
import `is`.xyz.mpv.R
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class RetinaTab(val title: Int, val icon: Int, val activeIcon: Int = icon) {
    HOME(R.string.retina_home, R.drawable.ic_retina_home, R.drawable.ic_retina_home_filled),
    LIBRARY(R.string.retina_library, R.drawable.ic_retina_library, R.drawable.ic_retina_library_filled),
    SEARCH(R.string.retina_search, R.drawable.ic_retina_search)
}

/** INTENT's two-slot floating track and separate search button, adapted to Views. */
internal class RetinaTabBar(
    context: Context,
    private val choose: (RetinaTab) -> Unit
) : FrameLayout(context) {
    private val tabs = arrayOf(RetinaTab.HOME, RetinaTab.LIBRARY)
    private val track = Track(context)
    private val thumb = View(context).apply { background = context.rounded(R.color.retina_tab_active_surface, 100) }
    private val buttons = tabs.map(::TabButton)
    private val search = TabButton(RetinaTab.SEARCH)
    private var selected = RetinaTab.HOME

    init {
        clipChildren = false
        track.background = glass()
        track.elevation = context.dp(4).toFloat()
        addView(track, LayoutParams(context.dp(284), context.dp(64), Gravity.BOTTOM or Gravity.START))
        track.addView(thumb, LayoutParams(0, context.dp(56), Gravity.TOP or Gravity.START).apply {
            topMargin = context.dp(4)
        })
        val row = LinearLayout(context).apply { setPadding(context.dp(4), 0, context.dp(4), 0) }
        track.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        buttons.forEach { row.addView(it, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)) }
        search.elevation = context.dp(4).toFloat()
        addView(search, LayoutParams(context.dp(64), context.dp(64), Gravity.BOTTOM or Gravity.END))
        track.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateThumb(false) }
        select(selected, false)
    }

    fun select(tab: RetinaTab, animate: Boolean = true) {
        val leavingSearch = selected == RetinaTab.SEARCH && tab != selected
        selected = tab
        buttons.zip(tabs).forEach { (button, page) -> button.showSelection(page == tab, animate) }
        search.showSelection(tab == RetinaTab.SEARCH, animate)
        search.background = if (tab == RetinaTab.SEARCH) {
            context.feedback(R.color.retina_tab_active_surface, 100)
        } else glass()
        if (leavingSearch) {
            updateThumb(false)
            if (animate) thumb.alpha = 0f
        }
        updateThumb(animate)
    }

    fun setWide(wide: Boolean, contentWidth: Int) {
        val width = if (wide) context.dp(284) else
            (contentWidth - context.dp(76)).coerceAtLeast(context.dp(100))
        if (track.layoutParams.width == width) return
        track.layoutParams = track.layoutParams.apply { this.width = width }
    }

    private fun glass(): GradientDrawable =
        context.rounded(R.color.retina_tab_track, 100)

    private inner class TabButton(private val tab: RetinaTab) : FrameLayout(this@RetinaTabBar.context) {
        private val glyph = context.icon(tab.icon)
        private val caption = context.label(context.getText(tab.title), 11, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        init {
            background = context.feedback(android.R.color.transparent, 100)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            caption.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            contentDescription = context.getText(tab.title)
            isFocusable = true
            setOnClickListener { choose(tab) }
            addView(glyph, LayoutParams(context.dp(24), context.dp(24), Gravity.CENTER))
            addView(caption, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
                marginStart = context.dp(3)
                marginEnd = context.dp(3)
            })
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.RadioButton"
                    info.isCheckable = true
                    info.isChecked = host.isSelected
                }
            }
        }

        fun showSelection(active: Boolean, animate: Boolean) {
            if (animate && isSelected == active) return
            val old = iconFor(isSelected)
            val new = iconFor(active)
            isSelected = active
            caption.setTextColor(context.uiColor(R.color.retina_tab_active_icon))
            glyph.imageTintList = null
            if (animate && old != null && new != null) {
                val crossfade = TransitionDrawable(arrayOf(old, new)).apply { isCrossFadeEnabled = true }
                glyph.setImageDrawable(crossfade)
                crossfade.startTransition(160)
            } else glyph.setImageDrawable(new)

            val lift = context.dp(if (active) -8 else 0).toFloat()
            val labelOffset = context.dp(if (active) 13 else 17).toFloat()
            val opacity = if (active) 1f else 0f
            glyph.animate().cancel()
            caption.animate().cancel()
            if (animate) {
                val easing = DecelerateInterpolator()
                glyph.animate().translationY(lift).setDuration(160).setInterpolator(easing).start()
                caption.animate().translationY(labelOffset).alpha(opacity).setDuration(160).setInterpolator(easing).start()
            } else {
                glyph.translationY = lift
                caption.translationY = labelOffset
                caption.alpha = opacity
            }
        }

        private fun iconFor(active: Boolean): Drawable? =
            AppCompatResources.getDrawable(context, if (active) tab.activeIcon else tab.icon)?.mutate()?.apply {
                setTint(context.uiColor(if (active) R.color.retina_tab_active_icon else R.color.retina_tab_inactive))
            }
    }

    private fun updateThumb(animate: Boolean) {
        val slot = (track.width - context.dp(8)) / tabs.size
        if (slot <= 0) return
        if (thumb.layoutParams.width != slot) thumb.layoutParams = thumb.layoutParams.apply { width = slot }
        val index = tabs.indexOf(selected)
        thumb.animate().cancel()
        if (index >= 0 && !animate) thumb.translationX = offset(index.toFloat(), slot)
        if (animate) {
            val animation = thumb.animate().alpha(if (index >= 0) 1f else 0f).setDuration(180)
            if (index >= 0) animation.translationX(offset(index.toFloat(), slot))
            animation.start()
        } else thumb.alpha = if (index >= 0) 1f else 0f
    }

    private fun offset(position: Float, slot: Int) = (context.dp(4) + position * slot) *
        if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1

    private inner class Track(context: Context) : FrameLayout(context) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var dragging = false

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                }
                MotionEvent.ACTION_MOVE -> {
                    val distance = abs(event.x - downX)
                    if (distance > slop && distance > abs(event.y - downY)) {
                        parent.requestDisallowInterceptTouchEvent(true)
                        dragging = true
                        placeThumb(event.x)
                        return true
                    }
                }
            }
            return super.onInterceptTouchEvent(event)
        }

        // The child tabs remain independently clickable for accessibility and keyboards.
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!dragging) return super.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> placeThumb(event.x)
                MotionEvent.ACTION_UP -> {
                    dragging = false
                    choose(tabs[placeThumb(event.x).roundToInt()])
                    updateThumb(true)
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    updateThumb(true)
                }
            }
            return true
        }

        private fun placeThumb(x: Float): Float {
            val slot = thumb.width.coerceAtLeast(1)
            val logicalX = if (layoutDirection == LAYOUT_DIRECTION_RTL) width - x else x
            val position = ((logicalX - context.dp(4)) / slot - 0.5f).coerceIn(0f, 1f)
            thumb.animate().cancel()
            thumb.translationX = offset(position, slot)
            thumb.alpha = 1f
            return position
        }
    }
}
