package `is`.xyz.mpv.ui

import android.content.Context
import android.graphics.Outline
import android.graphics.Rect
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import `is`.xyz.mpv.R
import java.text.Collator

internal enum class LibraryAccess { NONE, SELECTED, ALL }

internal class RetinaHomeView(
    context: Context,
    state: Bundle?,
    private val play: (LibraryVideo) -> Unit,
    private val openSettings: () -> Unit,
    private val openDebug: (() -> Unit)?,
    private val openStream: () -> Unit,
    private val openSources: (View) -> Unit,
    private val requestAccess: () -> Unit,
    private val retry: () -> Unit,
    private val removeHistory: (LibraryVideo) -> Unit,
    openVideoActions: (LibraryVideo) -> Unit
) : FrameLayout(context) {
    private val preferences = context.getSharedPreferences("retina_ui", Context.MODE_PRIVATE)
    private var tab = RetinaTab.entries.getOrNull(state?.getInt("tab") ?: 0) ?: RetinaTab.HOME
    private var folderMode = state?.getBoolean("folders") ?: false
    private var listMode = preferences.getBoolean("list_layout", false)
    private var sortByName = preferences.getBoolean("sort_by_name", false)
    private var query = state?.getString("query").orEmpty()
    private var selectedFolder = state?.getString("folder")
    private var folderTitle = state?.getString("folder_title")
    private var lastBrowseTab = RetinaTab.entries.getOrNull(state?.getInt("browse_tab") ?: 0) ?: RetinaTab.HOME
    private var restorePosition = state?.getInt("scroll") ?: 0
    private var restoreOffset = state?.getInt("scroll_offset") ?: 0
    private val positions = mutableMapOf<RetinaTab, Pair<Int, Int>>()
    private var search: RetinaSearchField? = null
    private var searchHeading: android.widget.TextView? = null
    private var library = emptyList<LibraryVideo>()
    private var history = emptyList<LibraryVideo>()
    private var folders = emptyList<LibraryTile.Folder>()
    private var access = LibraryAccess.NONE
    private var loading = false
    private var failed = false
    private var ime = false
    private var bottomInset = 0
    private var contentGutter = context.dp(14)
    private var wide = false
    private var columns = 2
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isFocusableInTouchMode = true
    }
    private val header = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val empty = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = context.rounded(R.color.retina_surface, 24)
        setPadding(context.dp(18), context.dp(24), context.dp(18), context.dp(22))
    }
    private val emptyScroll = ScrollView(context).apply {
        clipToPadding = false
        addView(empty, LayoutParams(-1, -2))
    }
    private val layout = GridLayoutManager(context, columns)
    private val cardAdapter = VideoCardsAdapter(::openTile, ::historyActions, openVideoActions)
    private val cards = RecyclerView(context).apply {
        layoutManager = layout
        adapter = cardAdapter
        itemAnimator = null
        clipToPadding = false
    }
    private val videoArea = FrameLayout(context).apply {
        setBackgroundColor(RetinaStyle.videoAreaColor(context))
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val radius = minOf(context.dp(32), view.width / 2)
                // Extend the outline so its bottom corners sit below the visible area.
                outline.setRoundRect(0, 0, view.width, view.height + radius, radius.toFloat())
            }
        }
        addView(emptyScroll, LayoutParams(-1, -1))
        addView(cards, LayoutParams(-1, -1))
    }
    private val navigation = RetinaTabBar(context, ::setTab)

    init {
        setBackgroundColor(RetinaStyle.pageColor(context))
        content.addView(header, LinearLayout.LayoutParams(-1, -2))
        content.addView(videoArea, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = context.dp(8)
        })
        addView(content, LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL))
        addView(navigation, LayoutParams(context.dp(360), context.dp(64), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            .apply { bottomMargin = context.dp(12) })
        navigation.select(tab, false)
        layout.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                if (cardAdapter.currentList.getOrNull(position)?.second == true) return columns
                val item = cardAdapter.currentList.getOrNull(position)?.first as? LibraryTile.Video
                return if (item?.recent == true && position == 0 && !wide) columns else 1
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bounds = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            val widthChanged = paddingLeft != bounds.left || paddingRight != bounds.right
            setPadding(bounds.left, bounds.top, bounds.right, keyboard.bottom)
            if (widthChanged) sizeLayout(width)
            ime = insets.isVisible(WindowInsetsCompat.Type.ime())
            bottomInset = bounds.bottom
            navigation.isVisible = !ime
            val navMargin = bottomInset + context.dp(12)
            if ((navigation.layoutParams as LayoutParams).bottomMargin != navMargin)
                navigation.updateLayoutParams<LayoutParams> { bottomMargin = navMargin }
            updateContentPadding()
            insets
        }
        addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) sizeLayout(right - left)
        }
        buildHeader()
        render()
    }

    fun captureState(out: Bundle) {
        val (position, offset) = scrollPosition()
        out.putInt("tab", tab.ordinal)
        out.putBoolean("folders", folderMode)
        out.putString("query", query)
        out.putString("folder", selectedFolder)
        out.putString("folder_title", folderTitle)
        out.putInt("browse_tab", lastBrowseTab.ordinal)
        out.putInt("scroll", position)
        out.putInt("scroll_offset", offset)
    }

    val handlesBack: Boolean get() = tab != RetinaTab.HOME
    var onBackAvailabilityChanged: ((Boolean) -> Unit)? = null

    fun previewBack(progress: Float, fromRight: Boolean) {
        content.animate().cancel()
        val scale = 1f - 0.06f * progress
        content.scaleX = scale
        content.scaleY = scale
        content.translationX = context.dp(16) * progress * if (fromRight) -1f else 1f
    }

    fun resetBackPreview(animate: Boolean) {
        if (animate) content.animate().scaleX(1f).scaleY(1f).translationX(0f).setDuration(150).start()
        else previewBack(0f, false)
    }

    fun handleBack(): Boolean {
        if (selectedFolder != null) {
            closeFolder()
            return true
        }
        if (tab == RetinaTab.SEARCH && query.isNotEmpty()) {
            search?.input?.text?.clear()
            return true
        }
        if (tab != RetinaTab.HOME) {
            setTab(if (tab == RetinaTab.SEARCH) lastBrowseTab else RetinaTab.HOME)
            return true
        }
        return false
    }

    fun setHistory(items: List<LibraryVideo>) {
        history = items
        if (tab != RetinaTab.LIBRARY) render()
    }

    fun setLibrary(mode: LibraryAccess, items: List<LibraryVideo>, loading: Boolean, failed: Boolean) {
        val accessChanged = access != mode
        access = mode
        this.loading = loading
        this.failed = failed
        if (library != items) {
            library = items
            folders = items.groupBy { it.folderKey.orEmpty() }.map { (key, group) ->
                LibraryTile.Folder(
                    key, group.first().folder ?: context.getString(R.string.retina_unknown_folder), group.size
                )
            }.sortedWith(compareBy(collator()) { it.title })
        }
        if (accessChanged && (tab == RetinaTab.LIBRARY || selectedFolder != null)) buildHeader()
        if (tab != RetinaTab.HOME) render()
    }

    private fun sizeLayout(fullWidth: Int) {
        val width = fullWidth - paddingLeft - paddingRight
        if (width <= 0) return
        wide = width >= context.dp(600)
        val contentWidth = width.coerceAtMost(context.dp(1240))
        contentGutter = context.dp(if (wide) 32 else 14)
        val gridWidth = contentWidth - (contentGutter * 2)
        val navWidth = if (wide) gridWidth else gridWidth.coerceAtMost(context.dp(360))
        content.layoutParams = content.layoutParams.apply { this.width = contentWidth }
        header.setPadding(contentGutter, 0, contentGutter, 0)
        updateContentPadding()
        navigation.layoutParams = navigation.layoutParams.apply { this.width = navWidth }
        navigation.setWide(wide, navWidth)
        columns = if (wide) (gridWidth / context.dp(210)).coerceIn(3, 5) else 2
        layout.spanCount = columns
        cards.invalidateItemDecorations()
    }

    private fun updateContentPadding() {
        val bottom = if (ime) context.dp(12) else context.dp(88) + bottomInset
        cards.setPadding(contentGutter, 0, contentGutter, bottom)
        emptyScroll.setPadding(contentGutter, 0, contentGutter, bottom)
    }

    private fun setTab(next: RetinaTab) {
        if (tab == next) return
        positions[tab] = scrollPosition()
        if (tab != RetinaTab.SEARCH) lastBrowseTab = tab
        tab = next
        onBackAvailabilityChanged?.invoke(handlesBack)
        selectedFolder = null
        folderTitle = null
        search?.let { ViewCompat.getWindowInsetsController(it)?.hide(WindowInsetsCompat.Type.ime()) }
        content.requestFocus()
        navigation.select(tab)
        buildHeader()
        // A tab change applies its own list before the next layout, without diffing across tabs.
        cardAdapter.submitList(null)
        val (position, offset) = positions[tab] ?: (0 to 0)
        showAt(position, offset)
    }

    private fun scrollPosition(): Pair<Int, Int> {
        val position = layout.findFirstVisibleItemPosition()
        val offset = layout.findViewByPosition(position)?.let { child ->
            val bounds = Rect()
            layout.getDecoratedBoundsWithMargins(child, bounds)
            bounds.top - cards.paddingTop
        } ?: 0
        return position.coerceAtLeast(0) to offset
    }

    private fun showAt(position: Int = 0, offset: Int = 0) {
        restorePosition = position
        restoreOffset = offset
        render()
    }

    private fun buildHeader() {
        header.removeAllViews()
        search = null
        searchHeading = null
        val top = row()
        val title = when {
            folderTitle != null -> folderTitle.orEmpty()
            tab == RetinaTab.HOME -> context.getString(R.string.app_name)
            else -> context.getString(tab.title)
        }
        if (folderTitle != null) {
            top.addView(action(R.drawable.ic_retina_back, R.string.retina_back, ::closeFolder))
        }
        if (tab == RetinaTab.SEARCH && selectedFolder == null) {
            search = RetinaSearchField(context, R.string.retina_search_videos, query) {
                query = it
                updateSearchHeading()
                showAt()
            }
            top.addView(search, LinearLayout.LayoutParams(0, -2, 1f))
        } else {
            top.addView(context.heading(title, if (folderTitle == null) 36 else 29).apply {
                limitLines(2)
                setPaddingRelative(context.dp(5), 0, context.dp(4), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        if (tab == RetinaTab.HOME && selectedFolder == null) {
            top.addView(action(R.drawable.ic_retina_stream, R.string.retina_stream, openStream))
        }
        if (selectedFolder == null) {
            top.addView(action(R.drawable.round_settings_24, R.string.title_activity_settings, openSettings).apply {
                openDebug?.let { open -> setOnLongClickListener { open(); true } }
            })
        }
        header.addView(top, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) })
        when {
            selectedFolder != null -> addFolderTools()
            tab == RetinaTab.HOME -> {
                val recent = row()
                recent.addView(context.heading(context.getText(R.string.retina_recent), 22).apply {
                    setPaddingRelative(context.dp(5), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                recent.addView(sourceButton())
                header.addView(recent, headerSpacing())
            }
            tab == RetinaTab.LIBRARY -> addFolderTools(showFilters = true)
            else -> {
                val browse = row()
                searchHeading = context.heading("", 21).apply {
                    setPaddingRelative(context.dp(5), 0, 0, context.dp(6))
                }
                browse.addView(searchHeading, LinearLayout.LayoutParams(0, -2, 1f))
                browse.addView(layoutButton())
                header.addView(browse, headerSpacing())
                updateSearchHeading()
            }
        }
    }

    private fun updateSearchHeading() {
        searchHeading?.setText(if (query.isBlank()) R.string.retina_browse_folders else R.string.retina_results)
    }

    private fun chooseMode(showFolders: Boolean) {
        if (folderMode == showFolders) return
        folderMode = showFolders
        buildHeader()
        showAt()
    }

    private fun addFolderTools(showFilters: Boolean = false) {
        val tools = row()
        if (showFilters) {
            tools.addView(filter(R.string.retina_all_videos, !folderMode) { chooseMode(false) })
            tools.addView(filter(R.string.retina_folders, folderMode) { chooseMode(true) })
            tools.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        }
        tools.addView(sourceButton())
        if (access == LibraryAccess.SELECTED) {
            tools.addView(action(R.drawable.ic_retina_more, R.string.retina_media_manage, requestAccess))
        }
        if (!showFilters) tools.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        tools.addView(layoutButton())
        val sort = action(R.drawable.ic_retina_sort, R.string.retina_sort) {}
        sort.setOnClickListener { showSort(sort) }
        tools.addView(sort)
        val toolbar = if (showFilters) HorizontalScrollView(context).apply {
            isFillViewport = true
            isHorizontalScrollBarEnabled = false
            addView(tools, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        } else tools
        header.addView(toolbar, headerSpacing())
    }

    private fun layoutButton() = action(R.drawable.ic_retina_list, R.string.retina_list) {}.apply {
        fun sync() {
            setImageResource(if (listMode) R.drawable.ic_retina_grid else R.drawable.ic_retina_list)
            contentDescription = context.getText(if (listMode) R.string.retina_grid else R.string.retina_list)
            tooltipText = contentDescription
        }
        sync()
        setOnClickListener {
            listMode = !listMode
            preferences.edit().putBoolean("list_layout", listMode).apply()
            sync()
            render()
        }
    }

    private fun sourceButton() = action(R.drawable.ic_retina_folder, R.string.retina_sources) {}.apply {
        setOnClickListener { openSources(it) }
    }

    private fun action(icon: Int, title: Int, click: () -> Unit) = context.circleButton(icon, title, click).apply {
        layoutParams = LinearLayout.LayoutParams(context.dp(48), context.dp(48)).apply { marginStart = context.dp(4) }
    }

    private fun filter(title: Int, selected: Boolean, click: () -> Unit) =
        context.pill(title, selected, click).apply {
            isSelected = selected
            setPaddingRelative(context.dp(10), paddingTop, context.dp(10), paddingBottom)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = context.dp(6) }
        }

    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun headerSpacing() = LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(8) }

    private fun showSort(anchor: View) {
        anchor.showRetinaMenu(
            listOf(R.string.retina_sort_recent, R.string.retina_sort_name),
            if (sortByName) R.string.retina_sort_name else R.string.retina_sort_recent
        ) { item ->
            sortByName = item == R.string.retina_sort_name
            preferences.edit().putBoolean("sort_by_name", sortByName).apply()
            showAt()
        }
    }

    private fun historyActions(video: LibraryVideo, anchor: View) {
        anchor.showRetinaMenu(listOf(R.string.retina_history_remove)) { removeHistory(video) }
    }

    private fun openTile(tile: LibraryTile) {
        when (tile) {
            is LibraryTile.Video -> play(tile.item)
            is LibraryTile.Folder -> {
                selectedFolder = tile.key
                folderTitle = tile.title
                buildHeader()
                showAt()
            }
        }
    }

    private fun closeFolder() {
        selectedFolder = null
        folderTitle = null
        buildHeader()
        showAt()
    }

    private fun collator(): Collator = Collator.getInstance(context.resources.configuration.locales[0])

    private fun render() {
        val tiles = when {
            selectedFolder != null -> videos(library.filter { it.folderKey.orEmpty() == selectedFolder })
            tab == RetinaTab.HOME -> history.map { LibraryTile.Video(it, recent = true) }
            tab == RetinaTab.LIBRARY && folderMode -> folders
            tab == RetinaTab.LIBRARY -> videos(library)
            query.isBlank() -> folders
            else -> videos((library + history).distinctBy { it.path }.filter {
                it.title.contains(query.trim(), ignoreCase = true) || it.folder?.contains(query.trim(), true) == true
            })
        }
        cardAdapter.submitList(tiles.map { it to (listMode && tab != RetinaTab.HOME) }) {
            if (tiles.isNotEmpty() && restorePosition >= 0) {
                layout.scrollToPositionWithOffset(restorePosition.coerceIn(0, tiles.lastIndex), restoreOffset)
                restorePosition = -1
            }
        }
        cards.isVisible = tiles.isNotEmpty()
        emptyScroll.isVisible = tiles.isEmpty()
        if (tiles.isEmpty()) updateEmpty()
        updateContentPadding()
    }

    private fun videos(items: List<LibraryVideo>): List<LibraryTile.Video> {
        val sorted = if (sortByName) items.sortedWith(compareBy(collator()) { it.title }) else items
        return sorted.map { LibraryTile.Video(it, allowsActions = tab == RetinaTab.LIBRARY) }
    }

    private fun updateEmpty() {
        empty.removeAllViews()
        val home = tab == RetinaTab.HOME
        val title = when {
            home -> R.string.retina_empty_history
            loading -> R.string.retina_loading
            failed -> R.string.retina_load_failed
            access == LibraryAccess.NONE && library.isEmpty() -> R.string.retina_media_permission
            tab == RetinaTab.SEARCH && query.isNotBlank() -> R.string.retina_empty_search
            else -> R.string.retina_empty_library
        }
        empty.addView(context.icon(
            if (home) R.drawable.ic_retina_clock else R.drawable.ic_retina_video, R.color.retina_accent
        ).apply { background = context.rounded(R.color.retina_accent_surface, 16) },
            LinearLayout.LayoutParams(context.dp(52), context.dp(52)))
        empty.addView(context.label(context.getText(title), 16).apply {
            gravity = Gravity.CENTER
            // 中文句末标点占满字宽、字形偏左，居中时重心会左移，向右补半个字宽
            if (context.resources.configuration.locales[0].language == "zh")
                setPaddingRelative(context.dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) })
        val cta = when {
            home -> context.pill(R.string.retina_sources, true) {}.apply { setOnClickListener { openSources(it) } }
            loading -> null
            failed -> context.pill(R.string.retina_retry, true, retry)
            access == LibraryAccess.NONE -> context.pill(R.string.retina_media_allow, true, requestAccess)
            access == LibraryAccess.SELECTED -> context.pill(R.string.retina_media_manage, false, requestAccess)
            else -> null
        }
        cta?.let { empty.addView(it, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(12) }) }
    }
}
