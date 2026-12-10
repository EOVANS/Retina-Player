package `is`.xyz.mpv.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.ColorUtils
import `is`.xyz.mpv.R
import `is`.xyz.mpv.databinding.PlayerBinding

internal class PlayerControlColors(private val context: Context) {
    private val accent = context.uiColor(R.color.retina_accent)
    private val onAccent = context.uiColor(R.color.retina_on_accent)
    private val surface = ColorUtils.blendARGB(0xff101318.toInt(), accent, 0.18f)
    private val progress = ColorUtils.blendARGB(accent, Color.WHITE, 0.48f)
    val foreground: Int = ColorUtils.blendARGB(Color.WHITE, accent, 0.15f)
    val inactive: Int = ColorUtils.blendARGB(surface, foreground, 0.40f)

    fun apply(binding: PlayerBinding) = with(binding) {
        controls.background = panel(19, 216)
        topButtons.background = panel(100, 228)
        enhancementStatusTextView.background = panel(100, 228)
        boostStatus.background = panel(100, 202)
        boostStatus.setTextColor(foreground)
        val forward = AppCompatResources.getDrawable(context, R.drawable.ic_retina_fast_forward)?.mutate()
        forward?.setTint(foreground)
        boostStatus.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, forward, null)

        val normalButtons = listOf(resizeBtn, nextBtn, prevBtn, cycleSubsBtn, cycleAudioBtn, topLockBtn,
            topPiPBtn, topMenuBtn, unlockBtn)
        for (view in normalButtons) {
            view.background = button()
            view.imageTintList = ColorStateList.valueOf(foreground)
        }
        for (view in listOf(playBtn, topEnhanceBtn)) {
            view.background = button(primary = true)
            view.imageTintList = ColorStateList.valueOf(onAccent)
        }
        for (view in listOf(cycleSpeedBtn, cycleDecoderBtn)) {
            view.backgroundTintList = null
            view.background = button()
            view.setTextColor(foreground)
        }
        for (view in listOf(playbackPositionTxt, playbackDurationTxt, enhancementStatusTextView)) {
            view.setTextColor(foreground)
        }
        playbackSeekbar.progressTintList = ColorStateList.valueOf(progress)
        playbackSeekbar.progressBackgroundTintList = ColorStateList.valueOf(inactive)
        playbackSeekbar.thumbTintList = ColorStateList.valueOf(progress)
        unlockBtn.background = panel(100, 228)
    }

    private fun panel(radius: Int, alpha: Int) =
        rounded(ColorUtils.setAlphaComponent(surface, alpha), radius).apply {
            setStroke(context.dp(1), ColorUtils.setAlphaComponent(foreground, 44))
        }

    private fun button(primary: Boolean = false): RippleDrawable {
        val states = StateListDrawable().apply {
            val active = if (primary) accent else ColorUtils.blendARGB(surface, accent, 0.42f)
            addState(intArrayOf(android.R.attr.state_activated), rounded(active, 100).apply {
                setStroke(context.dp(1), if (primary) onAccent else foreground)
            })
            addState(intArrayOf(), rounded(if (primary) accent else Color.TRANSPARENT, 100))
        }
        return RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(foreground, 68)),
            states, rounded(Color.WHITE, 100))
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = context.dp(radius).toFloat()
    }
}
