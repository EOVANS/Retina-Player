package `is`.xyz.mpv.enhancement

import android.content.Context
import java.io.File

/**
 * Bridge to the ANVIL NPU frame interpolation module (milestone M3).
 *
 * The QNN runtime is intentionally not bundled: it is a commercial SDK that must be
 * placed by the user/developer (see THIRD_PARTY.md). Until the native module is ported,
 * [FEATURE_IMPLEMENTED] stays false and interpolation is reported as unavailable.
 */
object AnvilBridge {
    /** Set to true only after the ANVIL native module (JNI + QNN) is integrated. */
    const val FEATURE_IMPLEMENTED = false

    private val RUNTIME_LIBS = arrayOf("libQnnHtp.so", "libQnnSystem.so")

    /** Checks the app-native dir and the optional user-provided `files/qnn` folder. */
    fun isRuntimePresent(context: Context): Boolean {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        return RUNTIME_LIBS.all { lib ->
            File(nativeDir, lib).exists() || File(context.filesDir, "qnn/$lib").exists()
        }
    }
}
