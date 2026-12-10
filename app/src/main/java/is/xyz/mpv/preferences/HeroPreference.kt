package `is`.xyz.mpv.preferences

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import `is`.xyz.mpv.R
import `is`.xyz.mpv.ui.HeroView

/**
 * Banner at the top of the enhancement pages. The comparison variant reacts to the selected
 * super-resolution strength; the HDR variant decodes the bundled Ultra HDR gain map.
 */
class HeroPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : Preference(context, attrs) {

    private var heroKind = HeroView.Kind.COMPARISON
    private var imageRes = 0
    private var caption: CharSequence? = null
    private var level = 0
    private var bitmap: Bitmap? = null
    private var prepared = false
    private var gainMapLoaded = false

    init {
        isSelectable = false
        layoutResource = R.layout.retina_hero_preference
        // TypedArray 在 API 31+ 才实现 AutoCloseable，低版本不能用 use {} 自动回收
        val a = context.obtainStyledAttributes(attrs, R.styleable.HeroPreference)
        try {
            heroKind = when (a.getInt(R.styleable.HeroPreference_heroKind, 0)) {
                1 -> HeroView.Kind.MOTION
                2 -> HeroView.Kind.HDR
                else -> HeroView.Kind.COMPARISON
            }
            imageRes = a.getResourceId(R.styleable.HeroPreference_heroImage, 0)
            caption = a.getText(R.styleable.HeroPreference_heroCaption)
        } finally {
            a.recycle()
        }
    }

    fun setLevel(level: Int) {
        if (this.level == level) return
        this.level = level.coerceIn(0, 3)
        notifyChanged()
    }

    fun prepare(): Bitmap? {
        if (prepared) return bitmap
        prepared = true
        if (heroKind == HeroView.Kind.HDR) enableHdrWindow()
        if (imageRes == 0) return null
        bitmap = try {
            if (heroKind == HeroView.Kind.HDR && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                decodeHdr(imageRes)
            } else {
                BitmapFactory.decodeResource(context.resources, imageRes)
            }
        } catch (_: Exception) {
            null
        }
        if (bitmap != null && heroKind == HeroView.Kind.HDR &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        ) {
            gainMapLoaded = bitmap!!.gainmap != null
        }
        return bitmap
    }

    fun hasGainMap(): Boolean {
        prepare()
        return gainMapLoaded
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val view = holder.itemView
        val container = view.findViewById<FrameLayout>(R.id.hero_container)
        var hero = container.getChildAt(0) as? HeroView
        if (hero == null) {
            hero = HeroView(view.context)
            container.addView(
                hero,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val image = prepare()
        hero.kind = heroKind
        hero.aspectRatio = when (heroKind) {
            HeroView.Kind.COMPARISON -> image?.let { it.height.toFloat() / it.width } ?: 0.764f
            HeroView.Kind.HDR -> 0.62f
            HeroView.Kind.MOTION -> 0.52f
        }
        hero.setImage(image)
        hero.comparisonLevel = level
        hero.visibility = View.VISIBLE
        view.findViewById<TextView>(R.id.hero_caption).text = caption
    }

    private fun decodeHdr(resId: Int): Bitmap {
        val bytes = context.resources.openRawResource(resId).use { it.readBytes() }
        val source = ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
        return ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
        }
    }

    private fun enableHdrWindow() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val activity = context.findActivity() ?: return
        activity.window.attributes = activity.window.attributes.apply {
            colorMode = ActivityInfo.COLOR_MODE_HDR
        }
    }

    private fun Context.findActivity(): Activity? {
        var current: Context = this
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }
}
