package `is`.xyz.mpv.ui

import `is`.xyz.mpv.R
import `is`.xyz.mpv.enhancement.CapabilityReport
import `is`.xyz.mpv.enhancement.EnhancementManager
import `is`.xyz.mpv.enhancement.EnhancementProfile
import `is`.xyz.mpv.enhancement.EnhancementState
import `is`.xyz.mpv.enhancement.InterpMode
import `is`.xyz.mpv.enhancement.Limitation
import `is`.xyz.mpv.enhancement.SuperResMode
import android.app.Activity
import android.text.Spannable
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/** Bottom sheet for enhancement profiles and per-feature details. */
class EnhancementPanel(
    private val activity: Activity,
    private val manager: EnhancementManager,
    private val restoreState: () -> Unit
) {
    private var updating = false

    fun show() {
        val themed = ContextThemeWrapper(activity, R.style.RetinaTheme)
        val dialog = BottomSheetDialog(themed, R.style.RetinaBottomSheet)
        val view = LayoutInflater.from(dialog.context).inflate(R.layout.dialog_enhancement, null)
        val profileGroup = view.findViewById<RadioGroup>(R.id.profileGroup)
        val superResGroup = view.findViewById<RadioGroup>(R.id.superResGroup)
        val interpGroup = view.findViewById<RadioGroup>(R.id.interpGroup)

        val state = manager.state() ?: manager.probe()
        bind(view, state)

        profileGroup.setOnCheckedChangeListener { _, checkedId ->
            if (updating) return@setOnCheckedChangeListener
            val profile = when (checkedId) {
                R.id.profileQuality -> EnhancementProfile.QUALITY
                R.id.profileSmooth -> EnhancementProfile.SMOOTH
                R.id.profileBalanced -> EnhancementProfile.BALANCED
                else -> EnhancementProfile.OFF
            }
            manager.setProfile(profile)
            refresh(view)
        }

        superResGroup.setOnCheckedChangeListener { _, checkedId ->
            if (updating) return@setOnCheckedChangeListener
            val mode = when (checkedId) {
                R.id.srAnimeA -> SuperResMode.ANIME4K_A
                R.id.srAnimeB -> SuperResMode.ANIME4K_B
                R.id.srAnimeC -> SuperResMode.ANIME4K_C
                R.id.srGsr -> SuperResMode.GSR
                else -> SuperResMode.OFF
            }
            manager.setSuperRes(mode)
            refresh(view)
        }

        val context = dialog.context
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(context.dp(22), context.dp(10), context.dp(12), context.dp(4))
            addView(context.heading(context.getText(R.string.enhancement_title), 25),
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(context.circleButton(R.drawable.ic_retina_close, R.string.dialog_cancel, dialog::dismiss),
                LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        }
        val contents = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(view, LinearLayout.LayoutParams(-1, -2))
        }
        dialog.setContentView(contents)
        dialog.behavior.maxHeight = (activity.window.decorView.height * 0.88f).toInt().coerceAtLeast(context.dp(170))
        dialog.behavior.maxWidth = context.dp(640)
        dialog.setOnShowListener { dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED }
        dialog.setOnDismissListener { restoreState() }
        dialog.show()
    }

    private fun refresh(root: View) {
        val state = manager.state() ?: manager.probe()
        bind(root, state)
    }

    private fun bind(root: View, state: EnhancementState) {
        updating = true
        val caps = state.capabilities

        option(root, R.id.srOff, R.string.enhancement_sr_off, R.string.enhancement_sr_off_note)
        option(root, R.id.srAnimeA, R.string.enhancement_sr_mode_a, R.string.enhancement_sr_mode_a_note)
        option(root, R.id.srAnimeB, R.string.enhancement_sr_mode_b, R.string.enhancement_sr_mode_b_note)
        option(root, R.id.srAnimeC, R.string.enhancement_sr_mode_c, R.string.enhancement_sr_mode_c_note)
        option(root, R.id.srGsr, R.string.enhancement_sr_gsr, R.string.enhancement_sr_gsr_note)
        option(root, R.id.interpOff, R.string.enhancement_interp_off, R.string.enhancement_interp_off_note)
        option(root, R.id.interpAuto, R.string.enhancement_interp_auto, R.string.enhancement_interp_auto_note)

        val profileGroup = root.findViewById<RadioGroup>(R.id.profileGroup)
        profileGroup.check(when (state.profile) {
            EnhancementProfile.QUALITY -> R.id.profileQuality
            EnhancementProfile.SMOOTH -> R.id.profileSmooth
            EnhancementProfile.BALANCED -> R.id.profileBalanced
            EnhancementProfile.OFF -> R.id.profileOff
        })

        val superResGroup = root.findViewById<RadioGroup>(R.id.superResGroup)
        val effectiveSelection = when (state.profile) {
            EnhancementProfile.OFF, EnhancementProfile.SMOOTH -> SuperResMode.OFF
            EnhancementProfile.BALANCED -> SuperResMode.ANIME4K_A
            EnhancementProfile.QUALITY -> state.requestedSuperRes
        }
        superResGroup.check(when (effectiveSelection) {
            SuperResMode.ANIME4K_A -> R.id.srAnimeA
            SuperResMode.ANIME4K_B -> R.id.srAnimeB
            SuperResMode.ANIME4K_C -> R.id.srAnimeC
            SuperResMode.GSR -> R.id.srGsr
            SuperResMode.OFF -> R.id.srOff
        })
        setGroupEnabled(superResGroup, state.profile == EnhancementProfile.QUALITY)
        root.findViewById<RadioButton>(R.id.srGsr).isEnabled =
            state.profile == EnhancementProfile.QUALITY && caps.gsrAvailable

        val interpGroup = root.findViewById<RadioGroup>(R.id.interpGroup)
        interpGroup.check(
            if (state.profile == EnhancementProfile.SMOOTH || state.profile == EnhancementProfile.BALANCED)
                R.id.interpAuto
            else R.id.interpOff
        )
        setGroupEnabled(interpGroup, false)

        val srReason = root.findViewById<TextView>(R.id.superResReason)
        val interpReason = root.findViewById<TextView>(R.id.interpReason)
        srReason.text = buildSuperResReason(caps)
        interpReason.text = limitationText(caps.interpolationLimitation)
            ?: activity.getString(R.string.enhancement_reason_available)

        val summary = root.findViewById<TextView>(R.id.summaryText)
        summary.text = when {
            state.profile == EnhancementProfile.OFF ->
                activity.getString(R.string.enhancement_summary_none)
            !caps.superResAvailable && !caps.interpolationAvailable ->
                activity.getString(R.string.enhancement_summary_all_unavailable)
            else -> activity.getString(
                R.string.enhancement_summary,
                activity.getString(superResLabel(state.effectiveSuperRes)),
                activity.getString(interpLabel(state.effectiveInterpolation))
            )
        }
        updating = false
    }

    private fun buildSuperResReason(caps: CapabilityReport): String {
        val base = limitationText(caps.superResLimitation)
            ?: activity.getString(R.string.enhancement_reason_available)
        val gsrNote = limitationText(caps.gsrLimitation)
        return if (gsrNote.isNullOrEmpty()) base else "$base\n$gsrNote"
    }

    /** Shows a plain-language title with the technical term as a grey second line. */
    private fun option(root: View, id: Int, title: Int, note: Int) {
        val button = root.findViewById<RadioButton>(id)
        val detail = SpannableString(activity.getString(note)).apply {
            setSpan(ForegroundColorSpan(activity.getColor(R.color.retina_secondary)),
                0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(AbsoluteSizeSpan(12, true), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        button.text = SpannableStringBuilder(activity.getString(title)).append('\n').append(detail)
        button.setLineSpacing(0f, 1.08f)
    }

    private fun setGroupEnabled(group: RadioGroup, enabled: Boolean) {
        group.isEnabled = enabled
        for (i in 0 until group.childCount)
            group.getChildAt(i).isEnabled = enabled
    }

    private fun limitationText(limitation: Limitation?): String? {
        val res = when (limitation) {
            Limitation.SOURCE_NO_VIDEO -> R.string.enhancement_reason_no_video
            Limitation.GLES_TOO_OLD -> R.string.enhancement_reason_gles_old
            Limitation.QNN_RUNTIME_MISSING -> R.string.enhancement_reason_qnn_missing
            Limitation.NPU_DEVICE_UNSUPPORTED -> R.string.enhancement_reason_device_unsupported
            Limitation.SOURCE_NOT_H264 -> R.string.enhancement_reason_not_h264
            Limitation.SOURCE_RESOLUTION_TOO_HIGH -> R.string.enhancement_reason_resolution
            Limitation.INTERP_MODULE_NOT_INTEGRATED -> R.string.enhancement_reason_interp_pending
            Limitation.GSR_NOT_INTEGRATED -> R.string.enhancement_reason_gsr_pending
            Limitation.SHADER_UNAVAILABLE -> R.string.enhancement_reason_shader_unavailable
            null -> return null
        }
        return activity.getString(res)
    }

    private fun superResLabel(mode: SuperResMode): Int = when (mode) {
        SuperResMode.OFF -> R.string.enhancement_sr_value_off
        SuperResMode.ANIME4K_A -> R.string.enhancement_sr_value_a
        SuperResMode.ANIME4K_B -> R.string.enhancement_sr_value_b
        SuperResMode.ANIME4K_C -> R.string.enhancement_sr_value_c
        SuperResMode.GSR -> R.string.enhancement_sr_value_gsr
    }

    private fun interpLabel(mode: InterpMode): Int = when (mode) {
        InterpMode.OFF -> R.string.enhancement_interp_value_off
        InterpMode.AUTO -> R.string.enhancement_interp_value_auto
    }
}
