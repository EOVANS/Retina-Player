package `is`.xyz.mpv.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.annotation.Keep
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.preference.PreferenceScreen
import androidx.recyclerview.widget.RecyclerView
import `is`.xyz.mpv.R
import `is`.xyz.mpv.preferences.PreferenceActivity

abstract class CreditsPage(title: Int) : PreferenceActivity.SettingsPage(title) {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
    }

    override fun onCreateAdapter(preferenceScreen: PreferenceScreen) =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = 1
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val content = LinearLayout(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(-1, -2)
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(12), dp(16), dp(24))
                    populate()
                }
                return object : RecyclerView.ViewHolder(content) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
        }

    protected abstract fun LinearLayout.populate()

    protected fun LinearLayout.section(title: CharSequence) {
        addView(context.heading(title, 18), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(20)
            bottomMargin = dp(8)
        })
    }

    protected fun Context.card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = context.rounded(R.color.retina_surface, 20)
    }

    protected fun LinearLayout.dp(value: Int) = context.dp(value)
}

@Keep
class DeveloperPage : CreditsPage(R.string.retina_about) {
    override fun LinearLayout.populate() {
        addView(context.card().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(24), dp(12), dp(24))
            addView(ImageView(context).apply {
                background = context.rounded(R.color.retina_accent_surface, 100)
                clipToOutline = true
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageResource(R.drawable.developer_avatar)
            }, LinearLayout.LayoutParams(dp(80), dp(80)))
            addView(context.icon(R.drawable.developer_signature).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "Jayden"
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            }, LinearLayout.LayoutParams(dp(200), dp(72)).apply { topMargin = dp(12) })
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER
                val badges = listOf(context.getText(R.string.retina_developer_owner),
                    context.getText(R.string.retina_developer_king), "PRESIDENT")
                badges.forEach { badge ->
                    addView(context.label(badge, 11, true).apply {
                        gravity = Gravity.CENTER
                        background = context.rounded(R.color.retina_accent_surface, 100)
                        setPadding(dp(8), dp(6), dp(8), dp(6))
                    }, LinearLayout.LayoutParams(-2, -2).apply {
                        marginStart = dp(3)
                        marginEnd = dp(3)
                    })
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }, LinearLayout.LayoutParams(-1, -2))

        section(context.getText(R.string.retina_developer_team))
        addView(context.card().apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
            val staff = listOf(
                Developer("Terra", "OpenAI", R.drawable.brand_openai, R.string.retina_developer_senior_dev),
                Developer("Astra", "OpenAI", R.drawable.brand_openai, R.string.retina_developer_architect),
                Developer("Deepseek 4.1 Flash", "DeepSeek", R.drawable.brand_deepseek, R.string.retina_developer_architect),
                Developer("Fable", "Anthropic", R.drawable.brand_anthropic, R.string.retina_developer_senior_engineer),
                Developer("Seedcode", "ByteDance", R.drawable.brand_bytedance, R.string.retina_developer_assistant),
                Developer("Qwen 3.8 Max", "Alibaba", R.drawable.brand_alibabacloud, R.string.retina_developer_marketing),
            )
            staff.forEach { developer ->
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(12), 0, dp(12))
                    addView(FrameLayout(context).apply {
                        background = context.rounded(R.color.retina_accent_surface, 100)
                        addView(context.icon(developer.logo).apply { scaleType = ImageView.ScaleType.FIT_CENTER },
                            FrameLayout.LayoutParams(context.dp(27), context.dp(27), Gravity.CENTER))
                    }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(14) })
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(context.label(developer.name, 16, true))
                        listOf(context.getString(R.string.retina_developer_from, developer.company),
                            context.getText(developer.role)).forEach { detail ->
                            addView(context.label(detail, 13).apply {
                                setTextColor(context.uiColor(R.color.retina_secondary))
                            })
                        }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }, LinearLayout.LayoutParams(-1, -2))
            }
        }, LinearLayout.LayoutParams(-1, -2))
        addView(context.label(context.getText(R.string.retina_developer_rights), 12).apply {
            gravity = Gravity.CENTER
            setTextColor(context.uiColor(R.color.retina_secondary))
            setPadding(dp(12), dp(16), dp(12), 0)
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private data class Developer(val name: String, val company: String, val logo: Int, val role: Int)
}

@Keep
class LicensesPage : CreditsPage(R.string.open_source_licenses) {
    override fun LinearLayout.populate() {
        addView(context.card().apply {
            addLicense("Retina Player", MIT) { showLicense(MIT, "licenses/retina_mit.txt") }
        }, LinearLayout.LayoutParams(-1, -2))

        section(context.getText(R.string.third_party_licenses))
        addView(context.card().apply {
            addLicense("mpv-android", MIT) { showLicense(MIT, "licenses/retina_mit.txt") }
            addLicense("mpv", "GNU GPL v2 or later") { openLicense("https://github.com/mpv-player/mpv/blob/master/Copyright") }
            addLicense("FFmpeg", "GNU GPL v3 or later in this build") { openLicense("https://ffmpeg.org/legal.html") }
            addLicense("Anime4K", MIT) { showLicense(MIT, "shaders/anime4k/LICENSE") }
            addLicense("Snapdragon GSR 1", BSD) { showLicense(BSD, "shaders/gsr/LICENSE") }
            addLicense("AndroidX and Material Components", "Apache License 2.0") {
                openLicense("https://www.apache.org/licenses/LICENSE-2.0")
            }
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun LinearLayout.addLicense(name: String, license: String, open: () -> Unit) {
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = context.feedback(R.color.retina_surface, 20)
            isFocusable = true
            setOnClickListener { open() }
            addView(context.label(name, 16, true))
            addView(context.label(license, 13).apply {
                setTextColor(context.uiColor(R.color.retina_accent))
                paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            })
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun showLicense(title: String, asset: String) {
        val context = requireContext()
        val text = context.assets.open(asset).bufferedReader().use { it.readText() }
        val scroll = ScrollView(context).apply {
            addView(context.label(text, 14).apply {
                setPadding(context.dp(24), context.dp(12), context.dp(24), context.dp(12))
                setTextIsSelectable(true)
            })
        }
        AlertDialog.Builder(context).setTitle(title).setView(scroll)
            .setPositiveButton(R.string.close_license, null).show()
    }

    private fun openLicense(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.license_no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        const val MIT = "MIT License"
        const val BSD = "BSD 3-Clause License"
    }
}
