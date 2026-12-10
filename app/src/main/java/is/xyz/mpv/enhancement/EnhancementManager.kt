package `is`.xyz.mpv.enhancement

import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.R
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.preference.PreferenceManager
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * The single scheduling entry point for quality enhancement.
 *
 * Responsibilities:
 *  - resolve the independently selected super resolution / interpolation modes,
 *  - apply super resolution through libmpv properties,
 *  - roll back automatically when a shader fails to compile.
 */
class EnhancementManager(private val context: Context) {
    companion object {
        private const val TAG = "mpv.enhancement"
        const val PREF_SUPERRES = "enh_superres"
        private const val PREF_VIDEO_INTERPOLATION = "video_interpolation"
        private const val PREF_VIDEO_SYNC = "video_sync"
        private const val PREF_INTERP_TARGET = "video_interp_target"
    }

    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var appliedSuperRes = SuperResMode.OFF
    private var appliedInterpolation = InterpMode.OFF
    private var lastState: EnhancementState? = null

    /** Called on the main thread whenever [lastState] changed. */
    var onStateChanged: (() -> Unit)? = null

    /** Called on the main thread when a shader was rejected by the device and rolled back. */
    var onShaderFailure: (() -> Unit)? = null

    fun state(): EnhancementState? = lastState

    private fun requestedSuperRes(): SuperResMode = when (val saved = prefs.getString(PREF_SUPERRES, null)) {
        null, "auto" -> DevicePerformance.superRes
        else -> SuperResMode.fromPref(saved)
    }

    private fun requestedInterpolation(): InterpMode =
        if (prefs.getBoolean(PREF_VIDEO_INTERPOLATION, DevicePerformance.temporalInterpolation(context)))
            InterpMode.AUTO else InterpMode.OFF

    fun setSuperRes(mode: SuperResMode) {
        prefs.edit().putString(PREF_SUPERRES, mode.prefValue).apply()
        apply()
    }

    fun setInterpolation(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_VIDEO_INTERPOLATION, enabled).apply()
        apply()
    }

    /** Computes the state without touching mpv; used by the panel before playback starts. */
    fun probe(): EnhancementState {
        val caps = CapabilityDetector.report(context)
        return resolve(requestedSuperRes(), requestedInterpolation(), caps)
    }

    /** Re-resolves and pushes the result to mpv. Call after a file is loaded. */
    fun apply() {
        val probe = probe()
        val wanted = probe.effectiveSuperRes
        val superRes: SuperResMode
        if (wanted == SuperResMode.OFF) {
            if (appliedSuperRes != SuperResMode.OFF)
                ShaderRepository.clear()
            superRes = SuperResMode.OFF
        } else if (ShaderRepository.apply(context, wanted)) {
            superRes = wanted
        } else {
            Log.e(TAG, "Failed to prepare shaders for $wanted")
            ShaderRepository.clear()
            superRes = SuperResMode.OFF
        }
        appliedSuperRes = superRes
        appliedInterpolation = applyInterpolation(
            probe.effectiveInterpolation,
            probe.capabilities.source.fps
        )

        val state = probe.copy(effectiveSuperRes = superRes, effectiveInterpolation = appliedInterpolation)
        lastState = state
        mainHandler.post { onStateChanged?.invoke() }
    }

    /**
     * Applies mpv's generic GPU interpolation (temporal frame mixing) through properties.
     * It is the universal fallback until the ANVIL NPU module is integrated.
     */
    private fun applyInterpolation(mode: InterpMode, sourceFps: Double): InterpMode {
        if (mode == InterpMode.AUTO) {
            applyTargetFps(sourceFps)
            MPVLib.setPropertyBoolean("interpolation", true)
            val sync = MPVLib.getPropertyString("video-sync").orEmpty()
            if (!sync.startsWith("display-"))
                MPVLib.setPropertyString("video-sync", "display-resample")
            return if (MPVLib.getPropertyBoolean("interpolation") == true) InterpMode.AUTO else InterpMode.OFF
        }
        MPVLib.setPropertyBoolean("interpolation", false)
        val sync = prefs.getString(PREF_VIDEO_SYNC, null)
            ?: context.getString(R.string.pref_video_interpolation_sync_default)
        MPVLib.setPropertyString("video-sync", sync)
        restoreDisplayFps()
        return InterpMode.OFF
    }

    /**
     * mpv interpolates towards the assumed display rate, so the target is realized through
     * display-fps-override. It is capped by the real refresh rate and never lowered below
     * the source frame rate.
     */
    private fun applyTargetFps(sourceFps: Double) {
        val display = displayFps()
        val native = sourceFps.takeIf { it > 0.0 } ?: 0.0
        val desired = desiredFps(native).takeIf { it > 0.0 } ?: display
        val target = maxOf(desired, native).coerceAtMost(display)
        Log.d(TAG, "Interpolation target: source=$native display=$display target=$target")
        MPVLib.setPropertyString("display-fps-override", target.toString())
    }

    private fun restoreDisplayFps() {
        MPVLib.setPropertyString("display-fps-override", displayFps().toString())
    }

    private fun displayFps(): Double {
        val rate = ContextCompat.getDisplayOrDefault(context).mode.refreshRate.toDouble()
        return if (rate > 1.0) rate else 60.0
    }

    fun clear() {
        appliedSuperRes = SuperResMode.OFF
        appliedInterpolation = applyInterpolation(InterpMode.OFF, 0.0)
        ShaderRepository.clear()
        lastState = lastState?.copy(
            effectiveSuperRes = SuperResMode.OFF,
            effectiveInterpolation = appliedInterpolation
        )
        mainHandler.post { onStateChanged?.invoke() }
    }

    private fun resolve(
        requestedSuperRes: SuperResMode,
        requestedInterpolation: InterpMode,
        caps: CapabilityReport
    ): EnhancementState {
        val superRes = when {
            !caps.superResAvailable -> SuperResMode.OFF
            requestedSuperRes == SuperResMode.GSR && !caps.gsrAvailable -> SuperResMode.OFF
            else -> requestedSuperRes
        }
        val interp = if (caps.interpolationAvailable) requestedInterpolation else InterpMode.OFF
        val desiredFps = if (interp == InterpMode.AUTO) desiredFps(caps.source.fps) else 0.0

        return EnhancementState(
            effectiveSuperRes = superRes,
            effectiveInterpolation = interp,
            desiredInterpolationFps = desiredFps,
            capabilities = caps
        )
    }

    /** Frame rate requested by the target setting, before the display refresh cap. */
    private fun desiredFps(sourceFps: Double): Double {
        val fixed = prefs.getString(PREF_INTERP_TARGET, "auto")?.toDoubleOrNull()
        if (fixed != null) return fixed
        return when {
            sourceFps <= 0.0 -> 0.0
            sourceFps < 60.0 -> 60.0
            sourceFps < 120.0 -> 120.0
            else -> sourceFps
        }
    }

    /** Watches mpv logs so a rejected shader chain is rolled back instead of showing a black frame. */
    private val logObserver = object : MPVLib.LogObserver {
        override fun logMessage(prefix: String, level: Int, text: String) {
            if (appliedSuperRes == SuperResMode.OFF) return
            if (level > MPVLib.MpvLogLevel.MPV_LOG_LEVEL_WARN) return
            val msg = text.lowercase()
            val looksLikeShaderError = msg.contains("shader") &&
                (msg.contains("fail") || msg.contains("error") || msg.contains("reject"))
            if (!looksLikeShaderError) return

            Log.w(TAG, "Shader rejected by device, disabling super resolution")
            appliedSuperRes = SuperResMode.OFF
            MPVLib.setPropertyString("glsl-shaders", "")
            mainHandler.post {
                lastState = lastState?.copy(effectiveSuperRes = SuperResMode.OFF)
                onShaderFailure?.invoke()
                onStateChanged?.invoke()
            }
        }
    }

    fun attach() = MPVLib.addLogObserver(logObserver)

    fun detach() {
        MPVLib.removeLogObserver(logObserver)
        mainHandler.removeCallbacksAndMessages(null)
    }
}
