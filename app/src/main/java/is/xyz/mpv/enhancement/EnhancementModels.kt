package `is`.xyz.mpv.enhancement

/** Super resolution presets. GSR is reserved for Adreno devices (not integrated yet). */
enum class SuperResMode(val prefValue: String) {
    OFF("off"),
    ANIME4K_A("anime_a"),
    ANIME4K_B("anime_b"),
    ANIME4K_C("anime_c"),
    GSR("gsr");

    companion object {
        fun fromPref(value: String?): SuperResMode =
            entries.firstOrNull { it.prefValue == value } ?: OFF
    }
}

enum class InterpMode(val prefValue: String) {
    OFF("off"),
    AUTO("auto")
}

/** Reasons why a capability cannot be used; mapped to user-visible strings by the UI layer. */
enum class Limitation {
    QNN_RUNTIME_MISSING,
    NPU_DEVICE_UNSUPPORTED,
    SOURCE_NOT_H264,
    SOURCE_RESOLUTION_TOO_HIGH,
    SOURCE_NO_VIDEO,
    GLES_TOO_OLD,
    INTERP_MODULE_NOT_INTEGRATED,
    GSR_NOT_INTEGRATED,
    SHADER_UNAVAILABLE
}

data class SourceInfo(
    val codec: String,
    val width: Int,
    val height: Int,
    val fps: Double = 0.0
) {
    val hasVideo: Boolean get() = width > 0 && height > 0

    val isH264: Boolean get() {
        val c = codec.lowercase()
        return c.contains("h264") || c.contains("avc")
    }

    val within1080p: Boolean
        get() = hasVideo && width.toLong() * height.toLong() <= 1920L * 1088L
}

data class CapabilityReport(
    val source: SourceInfo,
    val superResAvailable: Boolean,
    val superResLimitation: Limitation?,
    val gsrAvailable: Boolean,
    val gsrLimitation: Limitation?,
    val interpolationAvailable: Boolean,
    val interpolationLimitation: Limitation?
)

data class EnhancementState(
    val effectiveSuperRes: SuperResMode,
    val effectiveInterpolation: InterpMode,
    /** Desired output FPS before the display refresh cap; 0 when interpolation is off. */
    val desiredInterpolationFps: Double = 0.0,
    val capabilities: CapabilityReport
)
