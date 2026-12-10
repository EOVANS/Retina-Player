package `is`.xyz.mpv.enhancement

import `is`.xyz.mpv.MPVLib
import android.app.ActivityManager
import android.content.Context
import android.os.Build

/** Stateless capability detection, run every time a source is loaded or the panel opens. */
object CapabilityDetector {
    // SoC models that ship a Hexagon NPU powerful enough for ANVIL (8 Gen2 and newer).
    private val NPU_SOC_WHITELIST = listOf("SM8550", "SM8650", "SM8750", "SM8850", "QCS8550")

    fun socModel(): String {
        val model = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else ""
        return (model.ifBlank { Build.HARDWARE }).uppercase()
    }

    fun isSupportedNpuDevice(): Boolean =
        NPU_SOC_WHITELIST.any { socModel().contains(it) }

    fun glesVersion(context: Context): Int =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
            .deviceConfigurationInfo.reqGlEsVersion

    /** Reads the current source metadata from libmpv; safe to call once playback started. */
    fun sourceInfo(): SourceInfo {
        val codec = MPVLib.getPropertyString("video-format")
            ?: MPVLib.getPropertyString("video-codec")
            ?: ""
        var width = MPVLib.getPropertyInt("video-params/w") ?: 0
        var height = MPVLib.getPropertyInt("video-params/h") ?: 0
        val rotate = MPVLib.getPropertyInt("video-params/rotate") ?: 0
        if (rotate % 180 == 90) {
            val tmp = width
            width = height
            height = tmp
        }
        val fps = MPVLib.getPropertyDouble("container-fps")
            ?: MPVLib.getPropertyDouble("estimated-vf-fps")
            ?: 0.0
        return SourceInfo(codec, width, height, fps)
    }

    fun report(context: Context): CapabilityReport {
        val source = sourceInfo()

        // Super resolution (Anime4K user shaders) needs a video track and GLES 3.0+.
        val glesOk = glesVersion(context) >= 0x30000
        val superResLimitation = when {
            !source.hasVideo -> Limitation.SOURCE_NO_VIDEO
            !glesOk -> Limitation.GLES_TOO_OLD
            else -> null
        }

        // Snapdragon GSR is only wired up for Adreno GPUs and is not integrated in V1 yet.
        val gsrLimitation = Limitation.GSR_NOT_INTEGRATED

        // Generic GPU interpolation (mpv temporal frame mixing). Unlike the ANVIL NPU
        // path it has no SoC/codec restrictions, only a video track and GLES 3.0+.
        val interpolationLimitation = when {
            !source.hasVideo -> Limitation.SOURCE_NO_VIDEO
            !glesOk -> Limitation.GLES_TOO_OLD
            else -> null
        }

        return CapabilityReport(
            source = source,
            superResAvailable = superResLimitation == null,
            superResLimitation = superResLimitation,
            gsrAvailable = gsrLimitation == null,
            gsrLimitation = gsrLimitation,
            interpolationAvailable = interpolationLimitation == null,
            interpolationLimitation = interpolationLimitation
        )
    }
}
