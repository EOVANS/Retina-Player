package `is`.xyz.mpv.enhancement

import `is`.xyz.mpv.MPVLib
import android.content.Context
import android.util.Log
import java.io.File

/**
 * Owns the GLSL shader assets and maps enhancement presets to libmpv's `glsl-shaders`.
 * Shaders are copied to the app files dir because mpv needs absolute paths.
 */
object ShaderRepository {
    private const val TAG = "mpv.enhancement"
    private const val ASSET_DIR = "shaders/anime4k"
    private const val TARGET_DIR = "shaders/anime4k"

    private val CLAMP = "Anime4K_Clamp_Highlights.glsl"
    private val RESTORE = "Anime4K_Restore_CNN_S.glsl"
    private val RESTORE_SOFT = "Anime4K_Restore_CNN_Soft_S.glsl"
    private val UPSCALE = "Anime4K_Upscale_CNN_x2_S.glsl"
    private val UPSCALE_DENOISE = "Anime4K_Upscale_Denoise_CNN_x2_S.glsl"
    private val DOWNSCALE_PRE_X4 = "Anime4K_AutoDownscalePre_x4.glsl"

    // Mode A (Restore -> Upscale x2), Mode B (Restore_Soft -> Upscale x2),
    // Mode C (Upscale_Denoise -> Upscale). `S` variants are chosen so mid-range
    // Adreno/Mali GPUs can stay near 60fps at 1080p.
    private val CHAIN_A = listOf(CLAMP, RESTORE, UPSCALE, DOWNSCALE_PRE_X4, UPSCALE)
    private val CHAIN_B = listOf(CLAMP, RESTORE_SOFT, UPSCALE, DOWNSCALE_PRE_X4, UPSCALE)
    private val CHAIN_C = listOf(CLAMP, UPSCALE_DENOISE, DOWNSCALE_PRE_X4, UPSCALE)

    fun chainFor(mode: SuperResMode): List<String>? = when (mode) {
        SuperResMode.ANIME4K_A -> CHAIN_A
        SuperResMode.ANIME4K_B -> CHAIN_B
        SuperResMode.ANIME4K_C -> CHAIN_C
        else -> null
    }

    /** Copies the required shader assets and returns their absolute paths, or null on failure. */
    private fun prepare(context: Context, mode: SuperResMode): List<String>? {
        val chain = chainFor(mode) ?: return null
        val dir = File(context.filesDir, TARGET_DIR).apply { mkdirs() }
        val paths = mutableListOf<String>()
        for (name in chain) {
            val out = File(dir, name)
            val copied = copyAsset(context, "$ASSET_DIR/$name", out)
            if (!copied && !out.exists())
                return null
            paths.add(out.absolutePath)
        }
        return paths
    }

    private fun copyAsset(context: Context, assetPath: String, outFile: File): Boolean {
        return try {
            context.assets.open(assetPath, android.content.res.AssetManager.ACCESS_STREAMING).use { ins ->
                val avail = ins.available().toLong()
                if (outFile.exists() && outFile.length() == avail)
                    return true
                outFile.outputStream().use { out -> ins.copyTo(out) }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to copy shader asset: $assetPath", e)
            false
        }
    }

    /** Applies the preset through mpv properties only (never touches mpv C sources). */
    fun apply(context: Context, mode: SuperResMode): Boolean {
        if (mode == SuperResMode.OFF) {
            applyRaw(emptyList())
            return true
        }
        val paths = prepare(context, mode) ?: return false
        applyRaw(paths)
        return true
    }

    fun clear() = applyRaw(emptyList())

    private fun applyRaw(paths: List<String>) {
        val value = paths.joinToString(":")
        Log.i(TAG, "Setting glsl-shaders (${paths.size} passes)")
        MPVLib.setPropertyString("glsl-shaders", value)
    }
}
