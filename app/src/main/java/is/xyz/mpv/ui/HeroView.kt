package `is`.xyz.mpv.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import `is`.xyz.mpv.R
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Illustration used at the top of the picture-enhancement settings pages.
 * The comparison variant progressively softens the left half, the motion variant draws a
 * stutter/smooth comparison, and the HDR variant draws the supplied Ultra HDR bitmap.
 */
class HeroView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Kind { COMPARISON, MOTION, HDR }

    var kind: Kind = Kind.COMPARISON
        set(value) {
            field = value
            invalidate()
        }

    /** 0 = softest left side, 3 = untouched image. */
    var comparisonLevel: Int = 0
        set(value) {
            val clamped = value.coerceIn(0, 3)
            if (field == clamped) return
            field = clamped
            dropLowRes()
            invalidate()
        }

    var aspectRatio: Float = 0.72f
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }

    private var bitmap: Bitmap? = null
    private var lowRes: Bitmap? = null
    private var lowResLevel = -1

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val corner = 22f * density
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        alpha = 210
        strokeWidth = 1.5f * density
    }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val lowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val dst = RectF()

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11f * scaledDensity
        isFakeBoldText = true
        setShadowLayer(3f * density, 0f, 1f * density, Color.BLACK)
    }
    private val labelBackground = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 0, 0, 0)
    }
    private val motionPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val motionTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11f * scaledDensity
        isFakeBoldText = true
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 0, 0, 0)
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 10f * scaledDensity
        isFakeBoldText = true
    }

    fun setImage(bitmap: Bitmap?) {
        this.bitmap = bitmap
        dropLowRes()
        invalidate()
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED)
            (320f * density).roundToInt()
        else MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(width, (width * aspectRatio).roundToInt())
    }

    override fun onDetachedFromWindow() {
        dropLowRes()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        clipPath.reset()
        clipPath.addRoundRect(0f, 0f, w, h, corner, corner, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawColor(context.getColor(R.color.retina_surface))

        when (kind) {
            Kind.COMPARISON, Kind.HDR -> drawPicture(canvas, w, h)
            Kind.MOTION -> drawMotion(canvas, w, h)
        }
        canvas.restoreToCount(save)

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
            color = context.getColor(R.color.retina_outline)
        }
        canvas.drawRoundRect(0f, 0f, w, h, corner, corner, border)
    }

    private fun drawPicture(canvas: Canvas, w: Float, h: Float) {
        val source = bitmap ?: return
        val scale = max(w / source.width, h / source.height)
        val dw = source.width * scale
        val dh = source.height * scale
        val left = (w - dw) / 2f
        val top = (h - dh) / 2f
        dst.set(left, top, left + dw, top + dh)
        canvas.drawBitmap(source, null, dst, bitmapPaint)

        if (kind == Kind.COMPARISON && comparisonLevel < 3) {
            val low = lowRes(source, comparisonLevel)
            if (low != null) {
                lowPaint.isFilterBitmap = comparisonLevel >= 2
                val inner = canvas.save()
                canvas.clipRect(0f, 0f, w / 2f, h)
                canvas.drawBitmap(low, null, dst, lowPaint)
                canvas.restoreToCount(inner)
            }
        }

        if (kind == Kind.COMPARISON) {
            canvas.drawLine(w / 2f, 0f, w / 2f, h, dividerPaint)
            drawPhotoLabel(canvas, context.getString(R.string.retina_hero_before), 14f * density, h)
            val after = context.getString(R.string.retina_hero_after)
            drawPhotoLabel(canvas, after, w / 2f + 14f * density, h)
        } else {
            drawBadge(canvas, "HDR", w, h)
        }
    }

    private fun drawPhotoLabel(canvas: Canvas, text: String, x: Float, h: Float) {
        val paddingH = 7f * density
        val paddingV = 4f * density
        val textWidth = labelPaint.measureText(text)
        val textHeight = labelPaint.descent() - labelPaint.ascent()
        val left = x
        val top = h - 12f * density - textHeight - paddingV * 2f
        canvas.drawRoundRect(
            left, top, left + textWidth + paddingH * 2f, top + textHeight + paddingV * 2f,
            8f * density, 8f * density, labelBackground
        )
        canvas.drawText(text, left + paddingH, top + paddingV - labelPaint.ascent(), labelPaint)
    }

    private fun drawBadge(canvas: Canvas, text: String, w: Float, h: Float) {
        val paddingH = 8f * density
        val paddingV = 4f * density
        val textWidth = badgeTextPaint.measureText(text)
        val textHeight = badgeTextPaint.descent() - badgeTextPaint.ascent()
        val right = w - 12f * density
        val top = 12f * density
        val left = right - textWidth - paddingH * 2f
        canvas.drawRoundRect(
            left, top, right, top + textHeight + paddingV * 2f,
            8f * density, 8f * density, badgePaint
        )
        canvas.drawText(text, left + paddingH, top + paddingV - badgeTextPaint.ascent(), badgeTextPaint)
    }

    private fun drawMotion(canvas: Canvas, w: Float, h: Float) {
        val accent = context.getColor(R.color.retina_accent)
        val secondary = context.getColor(R.color.retina_secondary)
        val midX = w / 2f
        canvas.drawLine(midX, h * 0.14f, midX, h * 0.78f, dividerPaint)

        val baseY = h * 0.46f
        val amplitude = h * 0.10f

        motionPaint.color = accent
        val leftDots = 5
        for (i in 0 until leftDots) {
            motionPaint.alpha = 90 + i * 35
            val x = w * 0.08f + i * (w * 0.34f / (leftDots - 1))
            val y = baseY + sin(i * 0.9f) * amplitude
            canvas.drawCircle(x, y, (6.2f - i * 0.5f) * density, motionPaint)
        }

        motionPaint.alpha = 60
        motionPaint.strokeWidth = 2f * density
        motionPaint.style = Paint.Style.STROKE
        canvas.drawLine(w * 0.56f, baseY, w * 0.92f, baseY, motionPaint)
        motionPaint.style = Paint.Style.FILL

        val rightDots = 26
        for (i in 0 until rightDots) {
            motionPaint.alpha = 40 + i * 8
            val x = w * 0.55f + i * (w * 0.37f / (rightDots - 1))
            val y = baseY + sin(i * 0.45f) * amplitude * 0.45f
            canvas.drawCircle(x, y, 2.6f * density, motionPaint)
        }

        motionTextPaint.color = secondary
        val labelY = h * 0.82f
        canvas.drawText(context.getString(R.string.retina_hero_motion_before), w * 0.08f, labelY, motionTextPaint)
        val smooth = context.getString(R.string.retina_hero_motion_after)
        canvas.drawText(smooth, w * 0.92f - motionTextPaint.measureText(smooth), labelY, motionTextPaint)
    }

    private fun lowRes(source: Bitmap, level: Int): Bitmap? {
        val factor = when (level) {
            0 -> 24f
            1 -> 12f
            2 -> 6f
            else -> 1f
        }
        if (factor <= 1f) return null
        if (lowResLevel == level) return lowRes
        dropLowRes()
        val width = max(1, (source.width / factor).roundToInt())
        val height = max(1, (source.height / factor).roundToInt())
        lowRes = Bitmap.createScaledBitmap(source, width, height, true)
        lowResLevel = level
        return lowRes
    }

    private fun dropLowRes() {
        lowRes?.recycle()
        lowRes = null
        lowResLevel = -1
    }
}
