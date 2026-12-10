package `is`.xyz.mpv.ui

import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.R
import kotlin.math.abs

internal enum class PlayerScreenSize(val label: Int) {
    FIT(R.string.retina_size_fit),
    FILL(R.string.retina_size_fill),
    ORIGINAL(R.string.retina_size_original),
    STRETCH(R.string.retina_size_stretch),
    WIDESCREEN(R.string.retina_size_widescreen);

    fun apply() {
        MPVLib.setPropertyBoolean("keepaspect", this != STRETCH)
        MPVLib.setPropertyString("video-unscaled", if (this == ORIGINAL) "yes" else "no")
        MPVLib.setPropertyString("video-aspect-override", if (this == WIDESCREEN) "16:9" else "no")
        MPVLib.setPropertyDouble("panscan", if (this == FILL) 1.0 else 0.0)
    }

    companion object {
        fun current(): PlayerScreenSize? {
            if (MPVLib.getPropertyBoolean("keepaspect") == false) return STRETCH
            if (MPVLib.getPropertyString("video-unscaled") == "yes") return ORIGINAL
            val aspect = MPVLib.getPropertyString("video-aspect-override")
            val ratio = aspect?.toDoubleOrNull()
            if (aspect == "16:9" || (ratio != null && abs(ratio - 16.0 / 9.0) < 0.005)) return WIDESCREEN
            if ((MPVLib.getPropertyDouble("panscan") ?: 0.0) >= 0.99) return FILL
            return if (aspect in setOf(null, "no", "-1", "-1.000000")) FIT else null
        }
    }
}
