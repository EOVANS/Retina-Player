package `is`.xyz.mpv.enhancement

import `is`.xyz.mpv.MPVLib
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.preference.PreferenceManager
import android.util.Log

/**
 * The single scheduling entry point for quality enhancement.
 *
 * Responsibilities:
 *  - resolve the user profile against device/source capabilities,
 *  - apply super resolution through libmpv properties,
 *  - roll back automatically when a shader fails to compile.
 */
class EnhancementManager(private val context: Context) {
    companion object {
        private const val TAG = "mpv.enhancement"
        const val PREF_PROFILE = "enh_profile"
        const val PREF_SUPERRES = "enh_superres"
    }

    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var appliedSuperRes = SuperResMode.OFF
    private var lastState: EnhancementState? = null

    /** Called on the main thread whenever [lastState] changed. */
    var onStateChanged: (() -> Unit)? = null

    /** Called on the main thread when a shader was rejected by the device and rolled back. */
    var onShaderFailure: (() -> Unit)? = null

    fun state(): EnhancementState? = lastState

    private fun requestedProfile(): EnhancementProfile {
        val saved = prefs.getString(PREF_PROFILE, null)
        return if (saved != null) EnhancementProfile.fromPref(saved) else
            if (requestedSuperRes() != SuperResMode.OFF) EnhancementProfile.QUALITY
            else EnhancementProfile.OFF
    }

    private fun requestedSuperRes(): SuperResMode = when (val saved = prefs.getString(PREF_SUPERRES, null)) {
        "auto" -> DevicePerformance.superRes
        null -> if (prefs.getString(PREF_PROFILE, null) == EnhancementProfile.QUALITY.prefValue)
            SuperResMode.ANIME4K_A else DevicePerformance.superRes
        else -> SuperResMode.fromPref(saved)
    }

    fun setProfile(profile: EnhancementProfile) {
        prefs.edit().putString(PREF_PROFILE, profile.prefValue).apply()
        apply()
    }

    fun setSuperRes(mode: SuperResMode) {
        prefs.edit().putString(PREF_SUPERRES, mode.prefValue).apply()
        apply()
    }

    /** Computes the state without touching mpv; used by the panel before playback starts. */
    fun probe(): EnhancementState {
        val caps = CapabilityDetector.report(context)
        val profile = requestedProfile()
        val requested = requestedSuperRes()
        return resolve(profile, requested, caps)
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

        val state = probe.copy(effectiveSuperRes = superRes)
        lastState = state
        mainHandler.post { onStateChanged?.invoke() }
    }

    fun clear() {
        appliedSuperRes = SuperResMode.OFF
        ShaderRepository.clear()
        lastState = lastState?.copy(effectiveSuperRes = SuperResMode.OFF)
        mainHandler.post { onStateChanged?.invoke() }
    }

    private fun resolve(
        profile: EnhancementProfile,
        requested: SuperResMode,
        caps: CapabilityReport
    ): EnhancementState {
        val srWanted = when (profile) {
            EnhancementProfile.OFF -> SuperResMode.OFF
            EnhancementProfile.QUALITY ->
                if (requested == SuperResMode.GSR && !caps.gsrAvailable) SuperResMode.ANIME4K_A else requested
            EnhancementProfile.SMOOTH -> SuperResMode.OFF
            EnhancementProfile.BALANCED -> SuperResMode.ANIME4K_A
        }
        val superRes = if (caps.superResAvailable) srWanted else SuperResMode.OFF

        val interpWanted = when (profile) {
            EnhancementProfile.SMOOTH, EnhancementProfile.BALANCED -> InterpMode.AUTO
            else -> if (prefs.contains(PREF_PROFILE)) InterpMode.OFF else DevicePerformance.interpolation
        }
        // ANVIL is not wired up yet; capabilities already report it as unavailable.
        val interp = if (caps.interpolationAvailable) interpWanted else InterpMode.OFF

        return EnhancementState(
            profile = profile,
            requestedSuperRes = requested,
            effectiveSuperRes = superRes,
            effectiveInterpolation = interp,
            capabilities = caps
        )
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
