package `is`.xyz.mpv

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import `is`.xyz.filepicker.DocumentPickerFragment
import `is`.xyz.mpv.preferences.PreferenceActivity
import `is`.xyz.mpv.ui.LibraryAccess
import `is`.xyz.mpv.ui.LibraryVideo
import `is`.xyz.mpv.ui.LibraryVideoActions
import `is`.xyz.mpv.ui.RetinaHomeView
import `is`.xyz.mpv.ui.VideoLibrary
import `is`.xyz.mpv.ui.WatchHistory
import `is`.xyz.mpv.ui.showRetinaMenu
import java.util.concurrent.Executors

class MainScreenFragment : Fragment() {
    private var screen: RetinaHomeView? = null
    private var querySignal: CancellationSignal? = null
    private var lastPath = ""
    private var library = emptyList<LibraryVideo>()
    private var access = LibraryAccess.NONE
    private var observingMedia = false
    private val storage = Executors.newSingleThreadExecutor()
    private val videoActions = LibraryVideoActions(this, storage, { play(it.path, background = true) }, ::refreshLibrary)
    private val historyObserver = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> showHistory() }
    private val mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (isResumed) refreshLibrary()
        }
    }
    private val documentTreeOpener = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { root ->
        root ?: return@registerForActivityResult
        persist(root)
        preferences().edit().putString("MainScreenFragment_remember", "doc")
            .putString("MainScreenFragment_remember_data", root.toString()).apply()
        openFolder(root)
    }
    private val documentOpener = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        persist(uri)
        play(uri.toString())
    }
    private val filePickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        data.getStringExtra("last_path")?.let { lastPath = it }
        data.getStringExtra("path")?.let {
            play(it)
            return@registerForActivityResult
        }
        val paths = data.getStringArrayExtra("paths").orEmpty()
        if (paths.isNotEmpty()) play(if (paths.size == 1) paths[0] else Utils.makeMemoryPlaylist(paths.asIterable()))
    }
    private val mediaPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshLibrary()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        videoActions.restoreState(savedInstanceState?.getBundle("video_change"))
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        lastPath = savedInstanceState?.getString("last_path").orEmpty()
        return RetinaHomeView(
            requireContext(), savedInstanceState?.getBundle("retina_screen"),
            play = { play(it.path) },
            openSettings = { startActivity(Intent(requireContext(), PreferenceActivity::class.java)) },
            openDebug = if (BuildConfig.DEBUG) ::showDebugMenu else null,
            openStream = ::openStream,
            openSources = ::openSources,
            requestAccess = ::requestMediaAccess,
            retry = ::refreshLibrary,
            removeHistory = { WatchHistory.remove(requireContext(), it.path) },
            openVideoActions = videoActions::show
        ).also { screen = it }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val page = screen ?: return
        val callback = object : OnBackPressedCallback(page.handlesBack) {
            override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                page.previewBack(backEvent.progress, backEvent.swipeEdge == BackEventCompat.EDGE_RIGHT)
            }

            override fun handleOnBackCancelled() = page.resetBackPreview(true)

            override fun handleOnBackPressed() {
                page.resetBackPreview(false)
                page.handleBack()
            }
        }
        page.onBackAvailabilityChanged = { callback.isEnabled = it }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, callback)
        WatchHistory.observe(requireContext(), historyObserver)
        showHistory()
    }

    override fun onResume() {
        super.onResume()
        showHistory()
        refreshLibrary()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("last_path", lastPath)
        outState.putBundle("video_change", videoActions.saveState())
        screen?.let { view -> outState.putBundle("retina_screen", Bundle().also(view::captureState)) }
    }

    override fun onDestroyView() {
        WatchHistory.stopObserving(requireContext(), historyObserver)
        querySignal?.cancel()
        querySignal = null
        screen = null
        super.onDestroyView()
    }

    override fun onStop() {
        if (observingMedia) {
            requireContext().contentResolver.unregisterContentObserver(mediaObserver)
            observingMedia = false
        }
        super.onStop()
    }

    override fun onDestroy() {
        storage.shutdownNow()
        super.onDestroy()
    }

    private fun showHistory() {
        val context = requireContext()
        val rules = `is`.xyz.mpv.ui.VideoFileRules(context)
        screen?.setHistory(WatchHistory.read(context).filter { rules.allows(it.title, it.path) })
    }

    private fun refreshLibrary() {
        val target = screen ?: return
        val app = requireContext().applicationContext
        val currentAccess = libraryAccess(app)
        querySignal?.cancel()
        if (currentAccess != access || currentAccess == LibraryAccess.SELECTED) library = emptyList()
        access = currentAccess
        if (currentAccess == LibraryAccess.NONE) {
            querySignal = null
            target.setLibrary(currentAccess, emptyList(), loading = false, failed = false)
            return
        }
        if (!observingMedia) {
            try {
                app.contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaObserver)
                observingMedia = true
            } catch (_: SecurityException) {
                // Some providers allow reads without accepting content observers.
            }
        }
        val request = CancellationSignal()
        querySignal = request
        target.setLibrary(currentAccess, library, loading = true, failed = false)
        storage.execute {
            if (request.isCanceled) return@execute
            val result = runCatching { VideoLibrary.read(app, request) }
            if (request.isCanceled) return@execute
            target.post {
                if (querySignal !== request) return@post
                library = result.getOrDefault(emptyList())
                target.setLibrary(currentAccess, library, loading = false, failed = result.isFailure)
            }
        }
    }

    private fun libraryAccess(context: Context): LibraryAccess = when {
        Build.VERSION.SDK_INT >= 30 && android.os.Environment.isExternalStorageManager() -> LibraryAccess.ALL
        ContextCompat.checkSelfPermission(context, videoPermission()) == PackageManager.PERMISSION_GRANTED ->
            LibraryAccess.ALL
        Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        ) == PackageManager.PERMISSION_GRANTED -> LibraryAccess.SELECTED
        else -> LibraryAccess.NONE
    }

    private fun videoPermission() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun requestMediaAccess() {
        val context = requireContext()
        val permission = videoPermission()
        val requestedBefore = preferences().getBoolean("retina_media_requested", false)
        if (Build.VERSION.SDK_INT >= 30 && BuildConfig.FLAVOR == "allstorage") {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")))
        } else if (requestedBefore && libraryAccess(context) == LibraryAccess.NONE &&
            !shouldShowRequestPermissionRationale(permission)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        } else {
            preferences().edit().putBoolean("retina_media_requested", true).apply()
            val permissions = if (Build.VERSION.SDK_INT >= 34) {
                arrayOf(permission, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            } else arrayOf(permission)
            mediaPermission.launch(permissions)
        }
    }

    private fun openSources(anchor: View) {
        val lastFolder = preferences().getString("MainScreenFragment_remember_data", null)
        val entries = buildList {
            add(R.string.retina_open_document)
            add(R.string.retina_browse_files)
            add(R.string.retina_open_folder)
            if (!lastFolder.isNullOrBlank()) add(R.string.retina_saved_folder)
        }
        anchor.showRetinaMenu(entries) { item ->
            try {
                when (item) {
                    R.string.retina_open_document -> documentOpener.launch(arrayOf("*/*"))
                    R.string.retina_browse_files -> openPicker(FilePickerActivity.FILE_PICKER)
                    R.string.retina_open_folder -> documentTreeOpener.launch(null)
                    R.string.retina_saved_folder -> {
                        val root = Uri.parse(lastFolder)
                        if (DocumentPickerFragment.isTreeUsable(requireContext(), root)) openFolder(root)
                        else toast(R.string.retina_folder_unavailable)
                    }
                }
            } catch (_: ActivityNotFoundException) {
                toast(R.string.retina_picker_unavailable)
            }
        }
    }

    private fun openFolder(root: Uri) = openPicker(FilePickerActivity.DOC_PICKER, root)

    private fun openPicker(mode: Int, root: Uri? = null) {
        val request = Intent(requireContext(), FilePickerActivity::class.java)
            .putExtra("skip", mode).putExtra("allow_dir", true)
        if (root != null) request.putExtra("root", root.toString())
        else if (lastPath.startsWith('/')) request.putExtra("default_path", lastPath)
        filePickerLauncher.launch(request)
    }

    private fun persist(uri: Uri) {
        try {
            requireContext().contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Some providers only grant access for the current activity.
        }
    }

    private fun play(path: String, background: Boolean = false) {
        val request = if (path.startsWith("content://")) {
            Intent(Intent.ACTION_VIEW, Uri.parse(path))
        } else Intent().putExtra("filepath", path)
        if (background) request.putExtra(MPVActivity.EXTRA_PLAY_IN_BACKGROUND, true)
        startActivity(request.setClass(requireContext(), MPVActivity::class.java))
    }

    private fun openStream() {
        val helper = Utils.OpenUrlDialog(requireContext())
        helper.builder.setTitle(R.string.retina_stream)
            .setMessage(R.string.retina_network_hint)
            .setPositiveButton(R.string.dialog_ok) { _, _ -> play(helper.text) }
            .setNegativeButton(R.string.dialog_cancel, null)
        helper.create().show()
    }

    private fun showDebugMenu() {
        val context = requireContext()
        val activities = arrayOf("IntentTestActivity", "CodecInfoActivity")
        AlertDialog.Builder(context).setItems(activities) { _, index ->
            startActivity(Intent(Intent.ACTION_MAIN).setClassName(context, "${context.packageName}.${activities[index]}"))
        }.show()
    }

    private fun preferences() = PreferenceManager.getDefaultSharedPreferences(requireContext())

    private fun toast(id: Int) = Toast.makeText(requireContext(), id, Toast.LENGTH_SHORT).show()
}
