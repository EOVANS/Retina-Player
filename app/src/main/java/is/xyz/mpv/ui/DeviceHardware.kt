package `is`.xyz.mpv.ui

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.os.Debug
import android.text.format.Formatter
import `is`.xyz.mpv.R
import `is`.xyz.mpv.enhancement.DevicePerformance

internal data class CodecSpec(val name: String, val encoder: Boolean, val description: String)

internal class DeviceHardware(private val context: Context) {
    private fun bytes(value: Long) = Formatter.formatShortFileSize(context, value)

    fun chipset(): String = DevicePerformance.identifiers.firstOrNull() ?: context.getString(R.string.retina_perf_unavailable)

    fun system(): String = listOf(
        "${Build.MANUFACTURER} ${Build.MODEL}",
        "${context.getString(R.string.retina_perf_android)} ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        "${context.getString(R.string.retina_perf_abi)}: ${Build.SUPPORTED_ABIS.joinToString()}"
    ).joinToString("\n")

    fun memory(): Pair<String, String> {
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val system = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        val process = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        return context.getString(R.string.retina_perf_available, bytes(system.availMem), bytes(system.totalMem)) to
            bytes(process.totalPss * 1024L)
    }

    fun codecs(): List<CodecSpec> = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .sortedWith(compareBy<MediaCodecInfo>({ it.isEncoder }, { it.name }))
        .map { codec ->
            val type = if (Build.VERSION.SDK_INT >= 29) when {
                codec.isHardwareAccelerated -> context.getString(R.string.retina_codec_hw)
                codec.isSoftwareOnly -> context.getString(R.string.retina_codec_sw)
                else -> null
            } else null
            val details = codec.supportedTypes.map { mime ->
                val capabilities = runCatching { codec.getCapabilitiesForType(mime) }.getOrNull()
                val video = capabilities?.videoCapabilities
                val audio = capabilities?.audioCapabilities
                when {
                    video != null -> "${mime}\n${video.supportedWidths} × ${video.supportedHeights} px · ${video.supportedFrameRates} fps"
                    audio != null -> "${mime}\n${audio.supportedSampleRateRanges.joinToString()} Hz · ≤ ${audio.maxInputChannelCount} ch"
                    else -> mime
                }
            }
            CodecSpec(codec.name, codec.isEncoder, (listOfNotNull(type) + details).joinToString("\n\n"))
        }

    fun gpu(): String? {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return null
        if (!EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 0)) return null

        var surface = EGL14.EGL_NO_SURFACE
        var gl = EGL14.EGL_NO_CONTEXT
        try {
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val attributes = intArrayOf(
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE
            )
            if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, configs.size, count, 0) || count[0] == 0)
                return null
            val config = configs[0] ?: return null
            surface = EGL14.eglCreatePbufferSurface(
                display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
            )
            if (surface == EGL14.EGL_NO_SURFACE) return null
            for (version in listOf(3, 2)) {
                gl = EGL14.eglCreateContext(
                    display, config, EGL14.EGL_NO_CONTEXT,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, version, EGL14.EGL_NONE), 0
                )
                if (gl != EGL14.EGL_NO_CONTEXT) break
            }
            if (gl == EGL14.EGL_NO_CONTEXT || !EGL14.eglMakeCurrent(display, surface, surface, gl)) return null
            return listOf(GLES20.GL_VENDOR, GLES20.GL_RENDERER, GLES20.GL_VERSION)
                .mapNotNull(GLES20::glGetString).joinToString("\n").takeIf(String::isNotBlank)
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (gl != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, gl)
            EGL14.eglTerminate(display)
            EGL14.eglReleaseThread()
        }
    }
}
