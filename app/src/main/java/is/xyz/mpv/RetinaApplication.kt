package `is`.xyz.mpv

import android.app.Application
import `is`.xyz.mpv.ui.AppearanceSettings
import `is`.xyz.mpv.ui.RetinaStyle

class RetinaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        RetinaStyle.migrate(this)
        AppearanceSettings.applySavedTheme(this)
    }
}
