package `is`.xyz.mpv.ui

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.text.format.DateUtils
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import `is`.xyz.mpv.R
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal sealed interface LibraryTile {
    data class Folder(val key: String, val title: String, val count: Int) : LibraryTile
    data class Video(val item: LibraryVideo, val recent: Boolean = false, val allowsActions: Boolean = false) : LibraryTile
}

internal class VideoCardsAdapter(
    private val onOpen: (LibraryTile) -> Unit,
    private val onHistoryAction: (LibraryVideo, View) -> Unit,
    private val onLibraryAction: (LibraryVideo) -> Unit
) : ListAdapter<Pair<LibraryTile, Boolean>, VideoCardsAdapter.Card>(Diff) {
    override fun getItemViewType(position: Int) = if (getItem(position).second) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Card =
        Card(parent.context, viewType == 1)

    override fun onBindViewHolder(holder: Card, position: Int) = holder.bind(getItem(position).first)

    override fun onViewRecycled(holder: Card) {
        holder.cancelThumbnail()
        super.onViewRecycled(holder)
    }

    internal inner class Card(private val context: Context, private val list: Boolean) :
        RecyclerView.ViewHolder(CardLayout(context, list)) {
        private val root = itemView as CardLayout
        private val cover = root.cover
        private val fallback = context.icon(R.drawable.ic_retina_video, android.R.color.white)
        private val image = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val details = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        private val title = context.label("", 16, true).apply { limitLines(2) }
        private val detail = context.label("", 13).apply {
            setTextColor(context.getColor(R.color.retina_secondary))
            limitLines(1)
        }
        private val durationBadge = context.label("", 11, true).apply {
            setTextColor(context.getColor(android.R.color.white))
            setPadding(context.dp(7), context.dp(4), context.dp(7), context.dp(4))
            background = context.rounded(R.color.retina_player_panel, 9)
        }
        private var signal: CancellationSignal? = null
        private var job: Future<*>? = null
        private var boundVideo: LibraryVideo? = null
        private val more = context.circleButton(R.drawable.ic_retina_more, R.string.retina_video_actions) {}.apply {
            background = context.feedback(android.R.color.transparent, 100)
            setOnClickListener { anchor -> boundVideo?.let { onHistoryAction(it, anchor) } }
        }

        init {
            root.orientation = if (list) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            root.gravity = if (list) Gravity.CENTER_VERTICAL else Gravity.TOP
            root.background = context.feedback(R.color.retina_surface, 22)
            root.clipToOutline = true
            root.isFocusable = true
            root.layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(context.dp(5), context.dp(5), context.dp(5), context.dp(5)) }
            cover.addView(fallback, FrameLayout.LayoutParams(-1, -1))
            cover.addView(image, FrameLayout.LayoutParams(-1, -1))
            cover.addView(durationBadge, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = context.dp(8)
                bottomMargin = context.dp(8)
            })
            val coverParams = if (list) {
                LinearLayout.LayoutParams(context.dp(112), context.dp(70)).apply {
                    marginStart = context.dp(8)
                    topMargin = context.dp(8)
                    bottomMargin = context.dp(8)
                }
            } else {
                LinearLayout.LayoutParams(-1, context.dp(120))
            }
            root.addView(cover, coverParams)
            cover.clipToOutline = list

            val text = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(context.dp(13), context.dp(10), context.dp(6), context.dp(12))
                addView(title, LinearLayout.LayoutParams(-1, -2))
                addView(detail, LinearLayout.LayoutParams(-1, -2))
            }
            details.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
            details.addView(more, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
            root.addView(details, if (list) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-1, -2))
        }

        fun bind(tile: LibraryTile) {
            cancelThumbnail()
            image.setImageDrawable(null)
            root.setOnClickListener { onOpen(tile) }
            val video = tile as? LibraryTile.Video
            boundVideo = video?.item
            more.isVisible = video?.recent == true
            root.setOnLongClickListener(if (video?.allowsActions == true) View.OnLongClickListener {
                onLibraryAction(video.item)
                true
            } else null)
            root.isLongClickable = video?.allowsActions == true
            durationBadge.isVisible = false
            when (tile) {
                is LibraryTile.Folder -> {
                    cover.background = context.rounded(R.color.retina_accent_surface, if (list) 14 else 0)
                    fallback.setImageResource(R.drawable.ic_retina_folder)
                    fallback.setColorFilter(context.uiColor(R.color.retina_accent))
                    title.text = tile.title
                    detail.text = context.resources.getQuantityString(R.plurals.retina_video_count, tile.count, tile.count)
                }
                is LibraryTile.Video -> {
                    cover.background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR, intArrayOf(
                            context.getColor(R.color.retina_cover_top), context.getColor(R.color.retina_cover_bottom)
                        )
                    ).apply { cornerRadius = if (list) context.dp(14).toFloat() else 0f }
                    fallback.setImageResource(R.drawable.ic_retina_video)
                    fallback.setColorFilter(context.getColor(android.R.color.white))
                    title.text = tile.item.title
                    detail.text = tile.item.folder
                    if (tile.item.durationMs > 0L) {
                        durationBadge.text = DateUtils.formatElapsedTime(tile.item.durationMs / 1000)
                        durationBadge.isVisible = true
                    }
                    loadThumbnail(tile.item)
                }
            }
            detail.isVisible = !detail.text.isNullOrEmpty()
        }

        fun cancelThumbnail() {
            signal?.cancel()
            job?.cancel(false)
            signal = null
            job = null
        }

        private fun loadThumbnail(video: LibraryVideo) {
            val uri = video.thumbnailUri
            val file = if (uri == null && video.path.startsWith('/')) File(video.path) else null
            if (file == null && uri == null) return
            val size = if (list) Size(256, 144) else Size(640, 360)
            val key = "${size.width}:${video.path}"
            cache.get(key)?.let {
                image.setImageBitmap(it)
                return
            }
            val request = CancellationSignal()
            signal = request
            job = workers.submit {
                if (request.isCanceled) return@submit
                val resolver = context.applicationContext.contentResolver
                @Suppress("DEPRECATION")
                val bitmap = runCatching {
                    when {
                        file != null && Build.VERSION.SDK_INT >= 29 ->
                            ThumbnailUtils.createVideoThumbnail(file, size, request)
                        file != null -> ThumbnailUtils.createVideoThumbnail(file.path, MediaStore.Video.Thumbnails.MINI_KIND)
                        uri != null && Build.VERSION.SDK_INT >= 29 -> resolver.loadThumbnail(uri, size, request)
                        uri?.authority == "media" -> MediaStore.Video.Thumbnails.getThumbnail(
                            resolver, ContentUris.parseId(uri), MediaStore.Video.Thumbnails.MINI_KIND, null
                        )
                        else -> null
                    }
                }.getOrNull() ?: if (uri != null && uri.authority != "media" && !request.isCanceled &&
                    Build.VERSION.SDK_INT >= 27) {
                    runCatching {
                        val retriever = MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(context.applicationContext, uri)
                            retriever.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, size.width, size.height)
                        } finally {
                            retriever.release()
                        }
                    }.getOrNull()
                } else null
                if (bitmap == null) return@submit
                if (request.isCanceled) return@submit
                cache.put(key, bitmap)
                image.post { if (signal === request) image.setImageBitmap(bitmap) }
            }
        }
    }

    private class CardLayout(context: Context, private val list: Boolean) : LinearLayout(context) {
        val cover = FrameLayout(context)

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (!list && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
                val width = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
                cover.layoutParams.height = (width * 9 / 16).coerceIn(context.dp(78), context.dp(340))
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private object Diff : DiffUtil.ItemCallback<Pair<LibraryTile, Boolean>>() {
        override fun areItemsTheSame(old: Pair<LibraryTile, Boolean>, new: Pair<LibraryTile, Boolean>): Boolean {
            if (old.second != new.second) return false
            return when {
                old.first is LibraryTile.Folder && new.first is LibraryTile.Folder ->
                    (old.first as LibraryTile.Folder).key == (new.first as LibraryTile.Folder).key
                old.first is LibraryTile.Video && new.first is LibraryTile.Video ->
                    (old.first as LibraryTile.Video).item.path == (new.first as LibraryTile.Video).item.path
                else -> false
            }
        }

        override fun areContentsTheSame(old: Pair<LibraryTile, Boolean>, new: Pair<LibraryTile, Boolean>) = old == new
    }

    private companion object {
        val workers = Executors.newFixedThreadPool(2)
        val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
        }
    }
}
