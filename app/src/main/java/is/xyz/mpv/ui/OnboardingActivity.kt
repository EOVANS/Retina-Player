package `is`.xyz.mpv.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.preference.PreferenceManager
import `is`.xyz.mpv.R

/** One-time welcome flow, shown before the home screen on first launch. */
class OnboardingActivity : AppCompatActivity() {
    companion object {
        private const val PREF_DONE = "retina_onboarding_done"

        fun completed(context: Context): Boolean =
            PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_DONE, false)
    }

    private data class Page(val title: Int, val body: Int, val note: Int)

    private val pages = listOf(
        Page(R.string.onboarding_welcome_title, R.string.onboarding_welcome_body, R.string.onboarding_welcome_note),
        Page(R.string.onboarding_picture_title, R.string.onboarding_picture_body, R.string.onboarding_picture_note),
        Page(R.string.onboarding_motion_title, R.string.onboarding_motion_body, R.string.onboarding_motion_note)
    )

    private var index = 0
    private lateinit var stage: FrameLayout
    private lateinit var dots: LinearLayout
    private lateinit var skip: TextView
    private lateinit var next: TextView

    private val bgColor = Color.rgb(11, 15, 22)
    private val primary = Color.WHITE
    private val body = Color.rgb(179, 193, 215)
    private val muted = Color.rgb(120, 137, 163)
    private val track = Color.rgb(58, 70, 88)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), 0, dp(28), 0)
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_retina_foreground)
            contentDescription = getString(R.string.app_name)
        }
        column.addView(logo, LinearLayout.LayoutParams(dp(72), dp(72)).apply { topMargin = dp(36) })
        stage = FrameLayout(this)
        column.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        dots = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
        }
        column.addView(dots, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(22) })
        val actions = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        skip = TextView(this).apply {
            setText(R.string.onboarding_skip)
            setTextColor(muted)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(14), dp(18), dp(14))
            setOnClickListener { finishOnboarding() }
        }
        next = TextView(this).apply {
            setTextColor(Color.rgb(11, 15, 22))
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(dp(26), dp(15), dp(26), dp(15))
            background = GradientDrawable().apply {
                setColor(primary)
                cornerRadius = dp(100).toFloat()
            }
            setOnClickListener {
                if (index == pages.lastIndex) finishOnboarding() else show(index + 1, forward = true)
            }
        }
        actions.addView(skip, LinearLayout.LayoutParams(-2, -2))
        actions.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        actions.addView(next, LinearLayout.LayoutParams(-2, -2))
        column.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })

        val width = minOf(resources.displayMetrics.widthPixels, dp(640))
        val root = FrameLayout(this).apply {
            setBackgroundColor(bgColor)
            addView(column, FrameLayout.LayoutParams(width, -1, Gravity.CENTER_HORIZONTAL))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            column.updatePadding(top = safe.top, bottom = safe.bottom)
            view.setPadding(0, 0, 0, insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            insets
        }
        setContentView(root)
        show(0, forward = true)
    }

    private fun show(step: Int, forward: Boolean) {
        index = step
        val page = pages[step]
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(28), 0, dp(20))
            addView(TextView(this@OnboardingActivity).apply {
                setText(page.title)
                setTextColor(primary)
                textSize = 32f
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                setLineSpacing(0f, 1.12f)
            }, LinearLayout.LayoutParams(-1, -2))
            addView(TextView(this@OnboardingActivity).apply {
                setText(page.body)
                setTextColor(body)
                textSize = 16f
                setLineSpacing(dp(5).toFloat(), 1f)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
            addView(TextView(this@OnboardingActivity).apply {
                setText(page.note)
                setTextColor(muted)
                textSize = 13f
                setLineSpacing(dp(3).toFloat(), 1f)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        }

        val previous = stage.getChildAt(0)
        stage.addView(content, FrameLayout.LayoutParams(-1, -1))
        content.alpha = 0f
        content.translationX = dp(if (forward) 26 else -26).toFloat()
        content.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(240)
            .setInterpolator(DecelerateInterpolator())
            .start()
        if (previous != null) {
            previous.animate()
                .alpha(0f)
                .translationX(dp(if (forward) -22 else 22).toFloat())
                .setDuration(180)
                .withEndAction { stage.removeView(previous) }
                .start()
        }

        skip.visibility = if (step == pages.lastIndex) View.INVISIBLE else View.VISIBLE
        next.setText(if (step == pages.lastIndex) R.string.onboarding_start else R.string.onboarding_next)
        dots.removeAllViews()
        pages.indices.forEach { position ->
            val active = position == step
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    setColor(if (active) primary else track)
                    cornerRadius = dp(100).toFloat()
                }
            }
            dots.addView(dot, LinearLayout.LayoutParams(dp(if (active) 20 else 7), dp(7)).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            })
        }
    }

    private fun finishOnboarding() {
        PreferenceManager.getDefaultSharedPreferences(this).edit { putBoolean(PREF_DONE, true) }
        finish()
    }
}
