package `is`.xyz.mpv

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import `is`.xyz.mpv.ui.OnboardingActivity
import `is`.xyz.mpv.ui.RetinaStyle

class MainActivity : AppCompatActivity(R.layout.activity_main) {
    private lateinit var style: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        style = RetinaStyle.identity(this)
        RetinaStyle.apply(this)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false

        if (savedInstanceState == null && !OnboardingActivity.completed(this)) {
            startActivity(Intent(this, OnboardingActivity::class.java))
        }

        // The original plan was to have the file/doc picker live as fragments
        // under here but that requires refactoring I'm really not willing to figure out now.
        // ~sfan5, 2022-06-30

        if (savedInstanceState == null) {
            with (supportFragmentManager.beginTransaction()) {
                setReorderingAllowed(true)
                add(R.id.fragment_container_view, MainScreenFragment())
                commit()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (style != RetinaStyle.identity(this)) recreate()
    }
}
