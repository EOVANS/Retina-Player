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
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.net.toUri
import androidx.preference.PreferenceScreen
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.chip.ChipGroup
import `is`.xyz.mpv.BuildConfig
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

    protected fun LinearLayout.section(title: CharSequence, subtitle: CharSequence? = null) {
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.heading(title, 18))
            if (subtitle != null) addView(context.label(subtitle, 13).apply {
                setTextColor(context.uiColor(R.color.retina_secondary))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        }, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(20)
            bottomMargin = dp(8)
        })
    }

    protected fun Context.card(fill: Int = R.color.retina_surface) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = context.rounded(fill, 24)
    }

    protected fun LinearLayout.dp(value: Int) = context.dp(value)
}

@Keep
class AboutPage : CreditsPage(R.string.retina_about) {
    override fun LinearLayout.populate() {
        addView(context.card().apply {
            setPadding(dp(18), dp(18), dp(18), dp(18))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ImageView(context).apply {
                    setImageResource(R.mipmap.ic_retina)
                    contentDescription = context.getText(R.string.app_name)
                    isFocusable = true
                    setOnLongClickListener {
                        (activity as? PreferenceActivity)?.openSettingsPage(DeveloperPage::class.java)
                        true
                    }
                    ViewCompat.replaceAccessibilityAction(this,
                        AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                        context.getText(R.string.retina_developer_team)) { view, _ -> view.performLongClick() }
                }, LinearLayout.LayoutParams(dp(72), dp(72)))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(context.heading(context.getText(R.string.app_name), 24))
                    addView(context.label(context.getText(R.string.retina_about_tagline), 14).apply {
                        setTextColor(context.uiColor(R.color.retina_secondary))
                    })
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
            }, LinearLayout.LayoutParams(-1, -2))
            addView(ChipGroup(context).apply {
                chipSpacingHorizontal = dp(8)
                chipSpacingVertical = dp(8)
                val labels = listOf(
                    context.getString(R.string.retina_about_version_badge, BuildConfig.VERSION_NAME),
                    context.getText(R.string.retina_about_local),
                    context.getText(R.string.retina_about_enhancement),
                    context.getText(R.string.retina_about_material)
                )
                for (label in labels) {
                    addView(context.label(label, 13, true).apply {
                        background = context.rounded(R.color.retina_accent_surface, 100)
                        setPaddingRelative(dp(12), dp(6), dp(12), dp(6))
                    })
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        }, LinearLayout.LayoutParams(-1, -2))

        addView(context.card(R.color.retina_accent_surface).apply {
            setPadding(dp(18), dp(16), dp(18), dp(16))
            addView(context.heading(context.getText(R.string.retina_about_privacy), 20))
            addView(context.label(context.getText(R.string.retina_about_privacy_body), 14), LinearLayout.LayoutParams(-1, -2)
                .apply { topMargin = dp(8) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        section(context.getText(R.string.retina_about_versions), context.getText(R.string.retina_about_versions_hint))
        addView(context.card().apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(context.heading(context.getText(R.string.retina_about_build), 17),
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            addView(LinearLayout(context).apply {
                addView(versionTile(R.string.retina_about_app_version, BuildConfig.VERSION_NAME),
                    LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(8) })
                addView(versionTile(R.string.retina_about_engine, "libmpv"), LinearLayout.LayoutParams(0, -1, 1f))
            })
        }, LinearLayout.LayoutParams(-1, -2))

        section(context.getText(R.string.retina_about_technology), context.getText(R.string.retina_about_technology_hint))
        technology(R.drawable.round_palette_24, "Material 3", R.string.retina_about_material_body)
        technology(R.drawable.round_play_arrow_24, "mpv / FFmpeg", R.string.retina_about_core_body)
        technology(R.drawable.ic_auto_awesome_24dp, "Anime4K", R.string.retina_about_shader_body)
    }

    private fun LinearLayout.versionTile(title: Int, value: String) = context.card(R.color.retina_field).apply {
        setPadding(dp(12), dp(12), dp(12), dp(12))
        addView(context.label(context.getText(title), 12).apply { setTextColor(context.uiColor(R.color.retina_secondary)) })
        addView(context.label(value, 18, true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
    }

    private fun LinearLayout.technology(icon: Int, title: String, summary: Int) {
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = context.rounded(R.color.retina_surface, 20)
            addView(context.icon(icon, R.color.retina_accent).apply {
                background = context.rounded(R.color.retina_accent_surface, 15)
            }, LinearLayout.LayoutParams(dp(42), dp(42)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.label(title, 16, true))
                addView(context.label(context.getText(summary), 14).apply {
                    setTextColor(context.uiColor(R.color.retina_secondary))
                })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }
}

@Keep
class DeveloperPage : CreditsPage(R.string.retina_developer_team) {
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
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(context.icon(R.drawable.round_code_24, R.color.retina_accent).apply {
                    background = context.rounded(R.color.retina_accent_surface, 14)
                }, LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(context.heading(context.getText(R.string.app_name), 18),
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
            })
            licenseLink(context.getText(R.string.retina_license_project)) { openLicense("https://github.com/EOVANS/Retina-Player") }
            licenseLink(MIT) { showLicense(MIT, "licenses/retina_mit.txt") }
        }, LinearLayout.LayoutParams(-1, -2))

        section(context.getText(R.string.third_party_licenses), context.getText(R.string.retina_license_third_party_hint))
        addView(context.card().apply {
            setPadding(dp(16), 0, dp(16), 0)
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
        if (childCount > 0) addView(View(context).apply {
            setBackgroundColor(context.uiColor(R.color.retina_outline))
        }, LinearLayout.LayoutParams(-1, dp(1)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(8))
            addView(context.label(name, 16, true))
            licenseLink(license, open)
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun LinearLayout.licenseLink(label: CharSequence, open: () -> Unit) {
        addView(context.label(label, 14).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(36)
            setTextColor(context.uiColor(R.color.retina_accent))
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            background = context.feedback(android.R.color.transparent, 10)
            isFocusable = true
            setOnClickListener { open() }
        }, LinearLayout.LayoutParams(-2, -2))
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
        MaterialAlertDialogBuilder(context).setTitle(title).setView(scroll)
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
