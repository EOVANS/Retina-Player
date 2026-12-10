package `is`.xyz.mpv.preferences

import android.content.ActivityNotFoundException
import android.content.SharedPreferences
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentManager
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.RecyclerView
import `is`.xyz.mpv.R
import `is`.xyz.mpv.enhancement.AnvilBridge
import `is`.xyz.mpv.enhancement.DevicePerformance
import `is`.xyz.mpv.enhancement.InterpMode
import `is`.xyz.mpv.enhancement.SuperResMode
import `is`.xyz.mpv.ui.AppearancePreference
import `is`.xyz.mpv.ui.DeviceHardware
import `is`.xyz.mpv.ui.RetinaSearchField
import `is`.xyz.mpv.ui.RetinaStyle
import `is`.xyz.mpv.ui.SettingsCards
import `is`.xyz.mpv.ui.bindAppearancePreferences
import `is`.xyz.mpv.ui.bindGeneralChoices
import `is`.xyz.mpv.ui.circleButton
import `is`.xyz.mpv.ui.dp
import `is`.xyz.mpv.ui.heading
import `is`.xyz.mpv.ui.limitLines
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import java.util.concurrent.Executors
import java.util.concurrent.Future

open class PreferenceActivity : AppCompatActivity(),
    PreferenceFragmentCompat.OnPreferenceStartFragmentCallback,
    SharedPreferences.OnSharedPreferenceChangeListener, FragmentManager.OnBackStackChangedListener {
    private lateinit var preferences: SharedPreferences
    private lateinit var toolbarTitle: TextView
    private var toolbarHeight = 0
    private var bottomInset = 0
    private var query = ""
    private var openingPage = false

    override fun onCreate(savedInstanceState: Bundle?) {
        query = savedInstanceState?.getString("search_query").orEmpty()
        super.onCreate(savedInstanceState)

        preferences = PreferenceManager.getDefaultSharedPreferences(this)
        preferences.registerOnSharedPreferenceChangeListener(this)
        supportFragmentManager.addOnBackStackChangedListener(this)
        RetinaStyle.apply(this)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false

        val frameLayout = FrameLayout(this).apply {
            id = R.id.main
            isFocusableInTouchMode = true
        }
        toolbarTitle = heading("", 29).apply {
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            limitLines(1)
        }
        val toolbarRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(20), dp(8), dp(20), dp(8))
            addView(circleButton(R.drawable.ic_retina_back, R.string.retina_back) {
                onBackPressedDispatcher.onBackPressed()
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(toolbarTitle, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(14)
            })
        }
        val toolbar = FrameLayout(this).apply {
            setBackgroundResource(R.drawable.retina_settings_top_fade)
            addView(toolbarRow, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
                toolbarHeight = bottom - top
                currentPage()?.applyInsets()
            }
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(RetinaStyle.pageColor(this@PreferenceActivity))
            addView(frameLayout, FrameLayout.LayoutParams(-1, -1, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addView(toolbar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
                val width = (right - left - paddingLeft - paddingRight).coerceIn(0, dp(760))
                if (width > 0) {
                    for (child in listOf(frameLayout, toolbarRow)) {
                        if (child.layoutParams.width != width)
                            child.layoutParams = child.layoutParams.apply { this.width = width }
                    }
                }
            }
        }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(safe.left, 0, safe.right, 0)
            bottomInset = safe.bottom
            toolbar.setPadding(0, safe.top, 0, dp(12))
            currentPage()?.applyInsets()
            insets
        }

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.main, initialPage())
                .commitNow()
        }
        updateToolbarTitle()
        root.post {
            if (toolbarHeight <= 0) toolbarHeight = toolbar.height
            currentPage()?.applyInsets()
        }
    }

    protected open fun initialPage(): SettingsPage {
        val destination = intent.getStringExtra(EXTRA_PAGE) ?: return SettingsFragment()
        return (supportFragmentManager.fragmentFactory.instantiate(classLoader, destination) as SettingsPage).apply {
            arguments = intent.getBundleExtra(EXTRA_ARGS)
        }
    }

    override fun onResume() {
        super.onResume()
        openingPage = false
    }

    override fun onBackStackChanged() = updateToolbarTitle()

    private fun currentPage() = supportFragmentManager.findFragmentById(R.id.main) as? SettingsPage

    private fun updateToolbarTitle() {
        val titleId = currentPage()?.titleId ?: R.string.title_activity_settings
        setTitle(titleId)
        toolbarTitle.limitLines(if (titleId == R.string.open_source_licenses) 2 else 1)
        toolbarTitle.setText(titleId)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("search_query", query)
    }

    override fun onDestroy() {
        super.onDestroy()
        preferences.unregisterOnSharedPreferenceChangeListener(this)
        supportFragmentManager.removeOnBackStackChangedListener(this)
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences, key: String?) {
        if (key == RetinaStyle.STYLE ||
            (key == RetinaStyle.CUSTOM_COLOR && RetinaStyle.mode(this) == "custom") ||
            (key == RetinaStyle.AMOLED && RetinaStyle.night(this)))
            recreate()
    }

    override fun onPreferenceStartFragment(
        caller: PreferenceFragmentCompat, pref: Preference
    ): Boolean {
        val destination = pref.fragment ?: return false
        openSettingsPage(destination, pref.extras)
        return true
    }

    internal fun openSettingsPage(page: Class<out SettingsPage>) = openSettingsPage(page.name)

    private fun openSettingsPage(destination: String, arguments: Bundle? = null) {
        if (openingPage) return
        openingPage = true
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
        currentFocus?.clearFocus()
        // As in Frequentum, leave Back to WindowManager between settings windows.
        startActivity(Intent(this, PreferenceActivity::class.java)
            .putExtra(EXTRA_PAGE, destination)
            .putExtra(EXTRA_ARGS, arguments))
    }

    private companion object {
        const val EXTRA_PAGE = "settings_page"
        const val EXTRA_ARGS = "settings_arguments"
    }

    abstract class SettingsPage(@get:StringRes internal val titleId: Int) : PreferenceFragmentCompat() {
        private var cards: SettingsCards? = null
        private var initialScrollDone = false

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            listView.clipToPadding = false
            setDivider(null)
            val adapter = listView.adapter
            if (adapter is PreferenceGroup.PreferencePositionCallback) {
                cards = SettingsCards(requireContext(), preferenceScreen, adapter, adapter)
                    .also(listView::addItemDecoration)
            }
            applyInsets()
            listView.post { if (view != null) applyInsets() }
        }

        override fun onDestroyView() {
            cards?.detach()
            cards = null
            super.onDestroyView()
        }

        internal fun applyInsets() {
            if (view == null) return
            val activity = requireActivity() as PreferenceActivity
            val list = listView
            val top = activity.toolbarHeight + list.context.dp(4)
            val gutter = if (this is SettingsFragment || cards != null) list.context.dp(16) else 0
            val bottom = activity.bottomInset + list.context.dp(12)
            if (list.paddingTop != top || list.paddingBottom != bottom || list.paddingStart != gutter) {
                list.setPaddingRelative(gutter, top, gutter, bottom)
                if (!initialScrollDone && activity.toolbarHeight > 0) {
                    initialScrollDone = true
                    list.post {
                        (list.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0)
                    }
                }
            }
        }
    }

    /**
     * The root preference fragment that displays preferences that link to the other preference
     * fragments below.
     */
    class SettingsFragment : SettingsPage(R.string.title_activity_settings) {
        private var hasMatches = true

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences_root, rootKey)
        }

        override fun onCreateAdapter(preferenceScreen: PreferenceScreen): RecyclerView.Adapter<*> {
            hasMatches = filter((requireActivity() as PreferenceActivity).query)
            val header = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                init { setHasStableIds(true) }
                override fun getItemCount() = 1
                override fun getItemId(position: Int) = 0L
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                    val header = LinearLayout(parent.context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = RecyclerView.LayoutParams(-1, -2)
                    }
                    addSearch(header)
                    return object : RecyclerView.ViewHolder(header) {}
                }
                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
            }
            return ConcatAdapter(
                ConcatAdapter.Config.Builder()
                    .setStableIdMode(ConcatAdapter.Config.StableIdMode.ISOLATED_STABLE_IDS)
                    .build(),
                header, super.onCreateAdapter(preferenceScreen)
            )
        }

        private fun addSearch(header: LinearLayout) {
            val activity = requireActivity() as PreferenceActivity
            val context = header.context
            val noMatches = TextView(context).apply {
                setText(R.string.retina_no_settings)
                setTextColor(context.getColor(R.color.retina_secondary))
                gravity = Gravity.CENTER
                setPadding(0, context.dp(20), 0, context.dp(20))
                isVisible = !hasMatches
            }
            val search = RetinaSearchField(context, R.string.retina_search_settings, activity.query) {
                activity.query = it
                hasMatches = filter(it)
                noMatches.isVisible = !hasMatches
            }
            header.addView(search, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = context.dp(4)
                bottomMargin = context.dp(6)
            })
            header.addView(noMatches, LinearLayout.LayoutParams(-1, -2))
        }

        private fun filter(query: String): Boolean {
            val term = query.trim()
            var matched = false
            for (index in 0 until preferenceScreen.preferenceCount) {
                val category = preferenceScreen.getPreference(index) as PreferenceCategory
                val matchesCategory = term.isEmpty() || category.title?.contains(term, true) == true
                for (row in 0 until category.preferenceCount) {
                    val preference = category.getPreference(row)
                    preference.isVisible = matchesCategory || preference.title?.contains(term, true) == true ||
                        preference.summary?.contains(term, true) == true ||
                        (preference as? AppearancePreference)?.optionLabels?.any { it.contains(term, true) } == true
                }
                category.isVisible = (0 until category.preferenceCount).any { category.getPreference(it).isVisible }
                matched = matched || category.isVisible
            }
            return matched
        }
    }

    class GeneralPreference : SettingsPage(R.string.retina_general_settings) {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.pref_general, rootKey)
            bindGeneralChoices()
            val packageManager = requireContext().packageManager
            findPreference<Preference>("auto_rotation")?.isEnabled =
                packageManager.hasSystemFeature(PackageManager.FEATURE_SCREEN_PORTRAIT)
            findPreference<Preference>("auto_pip")?.isEnabled =
                packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        }
    }

    class UIPreference : SettingsPage(R.string.retina_user_interface) {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.pref_ui, rootKey)
            bindAppearancePreferences()
            val style = findPreference<ListPreference>(RetinaStyle.STYLE) ?: return
            if (!RetinaStyle.supportedDynamic()) {
                style.entries = style.entries.drop(1).toTypedArray()
                style.entryValues = style.entryValues.drop(1).toTypedArray()
                if (style.value == "dynamic") style.value = "default"
            }
            findPreference<Preference>(RetinaStyle.CUSTOM_COLOR)?.isVisible = style.value == "custom"
        }
    }

    class GesturePreference : SettingsPage(R.string.retina_touch_gestures) {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.pref_gestures, rootKey)
            val packageManager = requireContext().packageManager
            if (!packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) {
                for (i in 0 until preferenceScreen.preferenceCount)
                    preferenceScreen.getPreference(i).isEnabled = false
            }
        }
    }

    class DeveloperPreference : SettingsPage(R.string.retina_developer_options) {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.pref_developer, rootKey)
        }
    }

    class AdvancePreference : SettingsPage(R.string.retina_advanced_settings) {
        private val pickBlacklistFiles =
            registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                if (uris.isNotEmpty()) addToBlacklist(uris.mapNotNull(::displayName))
            }
        private val pickBlacklistFolder =
            registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                uri?.let { addToBlacklist(listOfNotNull(folderEntry(it))) }
            }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.pref_advanced, rootKey)
            findPreference<Preference>(BLACKLIST_KEY)?.setOnPreferenceClickListener {
                chooseBlacklistSources()
                true
            }
            updateBlacklistSummary()
        }

        private fun chooseBlacklistSources() {
            val blocked = blacklistEntries()
            val actions = mutableListOf(
                getString(R.string.retina_blacklist_pick_files),
                getString(R.string.retina_blacklist_pick_folder)
            )
            if (blocked.isNotEmpty()) actions.add(getString(R.string.retina_blacklist_clear))
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.retina_blacklist)
                .setItems(actions.toTypedArray()) { _, which ->
                    when (which) {
                        0 -> launchPicker { pickBlacklistFiles.launch(arrayOf("video/*", "audio/*")) }
                        1 -> launchPicker { pickBlacklistFolder.launch(null) }
                        else -> {
                            preferenceManager.sharedPreferences?.edit { remove(BLACKLIST_KEY) }
                            updateBlacklistSummary()
                        }
                    }
                }
                .show()
        }

        private fun launchPicker(launch: () -> Unit) {
            try {
                launch()
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(requireContext(), R.string.retina_picker_unavailable, Toast.LENGTH_SHORT).show()
            }
        }

        private fun addToBlacklist(names: List<String>) {
            val additions = names.map { it.trim() }.filter { it.isNotEmpty() }
            if (additions.isEmpty()) return
            val merged = (blacklistEntries() + additions).distinctBy { it.lowercase() }
            preferenceManager.sharedPreferences?.edit {
                putString(BLACKLIST_KEY, merged.joinToString("\n"))
            }
            updateBlacklistSummary()
        }

        private fun blacklistEntries(): List<String> =
            preferenceManager.sharedPreferences?.getString(BLACKLIST_KEY, "").orEmpty()
                .lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()

        private fun updateBlacklistSummary() {
            val preference = findPreference<Preference>(BLACKLIST_KEY) ?: return
            val blocked = blacklistEntries()
            preference.summary = if (blocked.isEmpty()) getString(R.string.retina_blacklist_empty)
            else blocked.joinToString(", ")
        }

        private fun displayName(uri: Uri): String? = runCatching {
            requireContext().contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')

        private fun folderEntry(uri: Uri): String? {
            val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
            val relative = documentId.substringAfter(':', "").trim('/')
            if (relative.isEmpty()) {
                Toast.makeText(requireContext(), R.string.retina_blacklist_root, Toast.LENGTH_SHORT).show()
                return null
            }
            return relative
        }

        private companion object {
            const val BLACKLIST_KEY = "file_blacklist"
        }
    }

    class SuperResolutionPreference : SettingsPage(R.string.retina_sr_page_title) {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.pref_super_resolution, rootKey)
            val hero = findPreference<HeroPreference>("sr_hero")
            val mode = findPreference<ListPreference>("enh_superres")
            applySuperResLevel(hero, mode?.value)
            mode?.setOnPreferenceChangeListener { _, newValue ->
                applySuperResLevel(hero, newValue as? String)
                true
            }
        }

        private fun applySuperResLevel(hero: HeroPreference?, value: String?) {
            hero?.setLevel(when (value) {
                "anime_a" -> 1
                "anime_b" -> 2
                "anime_c" -> 3
                else -> 0
            })
        }
    }

    class InterpolationPreference : SettingsPage(R.string.retina_interp_page_title) {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.pref_interpolation, rootKey)
            val interpolation = findPreference<SwitchPreferenceCompat>("video_interpolation") ?: return
            val prefs = preferenceManager.sharedPreferences ?: return
            if (!prefs.contains("video_interpolation")) {
                interpolation.isChecked = DevicePerformance.temporalInterpolation(requireContext())
            }
        }
    }

    class HdrPreference : SettingsPage(R.string.retina_hdr_page_title) {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.pref_hdr, rootKey)
            val hero = findPreference<HeroPreference>("hdr_hero")
            hero?.prepare()
            updateHdrCapability(hero?.hasGainMap() == true)
            findPreference<EditTextPreference>("hdr_peak")?.apply {
                setOnBindEditTextListener { it.inputType = android.text.InputType.TYPE_CLASS_NUMBER }
                setOnPreferenceChangeListener { _, value ->
                    (value as? String)?.toIntOrNull()?.let { it in 0..10000 } == true
                }
            }
        }

        override fun onDestroy() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activity?.window?.attributes = activity?.window?.attributes?.apply {
                    colorMode = ActivityInfo.COLOR_MODE_DEFAULT
                }
            }
            super.onDestroy()
        }

        private fun updateHdrCapability(gainMapLoaded: Boolean) {
            val display = ContextCompat.getDisplayOrDefault(requireContext())
            val types = display.hdrCapabilities?.supportedHdrTypes?.map {
                when (it) {
                    Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                    Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
                    Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                    Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
                    else -> "HDR"
                }
            }?.distinct().orEmpty()
            val capability = when {
                types.isEmpty() -> getString(R.string.retina_hdr_cap_none)
                display.isHdr -> getString(R.string.retina_hdr_cap_supported, types.joinToString(" / "))
                else -> getString(R.string.retina_hdr_cap_inactive, types.joinToString(" / "))
            }
            val gainMap = getString(
                if (gainMapLoaded) R.string.retina_hdr_gainmap_yes else R.string.retina_hdr_gainmap_no
            )
            findPreference<Preference>("hdr_capability")?.summary = "$capability\n$gainMap"
        }
    }

    class PerformancePreference : SettingsPage(R.string.retina_performance_platform) {
        private var readHardware: Future<*>? = null
        private val workers = Executors.newSingleThreadExecutor()

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            val context = requireContext()
            val hardware = DeviceHardware(context.applicationContext)
            preferenceScreen.removeAll()
            val grade = category(R.string.retina_perf_grade)
            information(grade, R.string.retina_perf_grade, DevicePerformance.tier.label)
            information(grade, R.string.retina_perf_soc, hardware.chipset())
            val nativeInterpolation = if (AnvilBridge.FEATURE_IMPLEMENTED)
                getString(DevicePerformance.interpolation.labelRes())
            else
                getString(R.string.enhancement_reason_interp_pending)
            val temporal = if (DevicePerformance.temporalInterpolation(context))
                R.string.retina_preset_on else R.string.enhancement_interp_off
            information(grade, R.string.retina_perf_defaults,
                "${getString(R.string.retina_super_resolution)}: ${getString(DevicePerformance.superRes.labelRes())}\n" +
                    "${getString(R.string.retina_gpu_interpolation)}: ${getString(temporal)}\n" +
                    "${getString(R.string.retina_anvil_interpolation)}: $nativeInterpolation")
            information(category(R.string.retina_system_info), R.string.retina_perf_device, hardware.system())
            val memory = category(R.string.retina_memory)
            val usage = hardware.memory()
            information(memory, R.string.retina_perf_ram, usage.first)
            information(memory, R.string.retina_perf_process, usage.second)
            val gpu = information(category(R.string.retina_gpu), R.string.retina_gpu, getText(R.string.retina_perf_loading))
            val codecGroup = category(R.string.retina_codecs)
            val codecLoading = information(codecGroup, R.string.retina_codecs, getText(R.string.retina_perf_loading))
            readHardware = workers.submit {
                val graphics = runCatching { hardware.gpu() }.getOrNull()
                val codecs = runCatching { hardware.codecs() }.getOrDefault(emptyList())
                view.post {
                    if (this.view !== view) return@post
                    gpu.summary = graphics ?: getText(R.string.retina_perf_unavailable)
                    if (codecs.isEmpty()) {
                        codecLoading.setSummary(R.string.retina_perf_unavailable)
                    } else {
                        codecGroup.removePreference(codecLoading)
                        for (codec in codecs) {
                            codecGroup.addPreference(Preference(context).apply {
                                title = codec.name
                                setSummary(if (codec.encoder) R.string.retina_codec_encoder else R.string.retina_codec_decoder)
                                isIconSpaceReserved = false
                                setOnPreferenceClickListener {
                                    AlertDialog.Builder(context).setTitle(codec.name).setMessage(codec.description)
                                        .setPositiveButton(R.string.dialog_ok, null).show()
                                    true
                                }
                            })
                        }
                    }
                }
            }
        }

        override fun onDestroyView() {
            readHardware?.cancel(true)
            readHardware = null
            super.onDestroyView()
        }

        override fun onDestroy() {
            workers.shutdownNow()
            super.onDestroy()
        }

        private fun category(@StringRes title: Int) = PreferenceCategory(requireContext()).apply {
            setTitle(title)
            isIconSpaceReserved = false
            preferenceScreen.addPreference(this)
        }

        private fun information(category: PreferenceCategory, @StringRes title: Int, description: CharSequence) =
            Preference(requireContext()).apply {
                setTitle(title)
                summary = description
                isIconSpaceReserved = false
                isSelectable = false
                category.addPreference(this)
            }
    }
}

private fun SuperResMode.labelRes(): Int = when (this) {
    SuperResMode.OFF -> R.string.enhancement_sr_off
    SuperResMode.ANIME4K_A -> R.string.enhancement_sr_mode_a
    SuperResMode.ANIME4K_B -> R.string.enhancement_sr_mode_b
    SuperResMode.ANIME4K_C -> R.string.enhancement_sr_mode_c
    SuperResMode.GSR -> R.string.enhancement_sr_gsr
}

private fun InterpMode.labelRes(): Int = when (this) {
    InterpMode.AUTO -> R.string.enhancement_interp_auto
    InterpMode.OFF -> R.string.enhancement_interp_off
}
