package `is`.xyz.mpv

import `is`.xyz.mpv.databinding.PlayerBinding
import `is`.xyz.mpv.MPVLib.MpvEvent
import `is`.xyz.mpv.enhancement.EnhancementManager
import `is`.xyz.mpv.enhancement.EnhancementState
import `is`.xyz.mpv.enhancement.InterpMode
import `is`.xyz.mpv.enhancement.SuperResMode
import `is`.xyz.mpv.ui.EnhancementPanel
import `is`.xyz.mpv.ui.PlaybackOptions
import `is`.xyz.mpv.ui.PlayerControlColors
import `is`.xyz.mpv.ui.PlayerScreenSize
import `is`.xyz.mpv.ui.PlayerSheet
import `is`.xyz.mpv.ui.PlayerTool
import `is`.xyz.mpv.ui.RetinaStyle
import `is`.xyz.mpv.ui.WatchHistory
import `is`.xyz.mpv.ui.formatPlaybackSpeed
import `is`.xyz.mpv.ui.speed
import `is`.xyz.mpv.ui.tools
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import androidx.appcompat.app.AlertDialog
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.util.Log
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.preference.PreferenceManager.getDefaultSharedPreferences
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Rational
import androidx.core.content.ContextCompat
import android.view.*
import android.view.ViewGroup.MarginLayoutParams
import android.widget.Button
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.media.AudioAttributesCompat
import androidx.media.AudioFocusRequestCompat
import androidx.media.AudioManagerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.lang.IllegalArgumentException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

typealias ActivityResultCallback = (Int, Intent?) -> Unit
typealias StateRestoreCallback = () -> Unit

class MPVActivity : AppCompatActivity(), MPVLib.EventObserver, TouchGesturesObserver {
    // for calls to eventUi() and eventPropertyUi()
    private val eventUiHandler = Handler(Looper.getMainLooper())
    // for use with fadeRunnable1..3
    private val fadeHandler = Handler(Looper.getMainLooper())
    // for use with stopServiceRunnable
    private val stopServiceHandler = Handler(Looper.getMainLooper())

    /**
     * DO NOT USE THIS
     */
    private var activityIsStopped = false

    private var activityIsForeground = true
    private var didResumeBackgroundPlayback = false
    private var userIsOperatingSeekbar = false

    private var toast: Toast? = null

    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequestCompat? = null
    private var audioFocusRestore: () -> Unit = {}

    private val psc = Utils.PlaybackStateCache()
    private var mediaSession: MediaSessionCompat? = null

    private lateinit var binding: PlayerBinding
    private lateinit var gestures: TouchGestures

    // convenience alias
    private val player get() = binding.player

    private lateinit var enhancement: EnhancementManager
    private val historyUris = ConcurrentHashMap<String, Uri>()

    private var seekPreviewPosition: Double? = null
    private var seekPreviewScheduled = false
    private var lastSeekPreviewAt = 0L
    private val seekPreviewHandler = Handler(Looper.getMainLooper())
    private val seekPreview = Runnable {
        seekPreviewScheduled = false
        seekPreviewPosition?.let {
            lastSeekPreviewAt = SystemClock.uptimeMillis()
            MPVLib.command(arrayOf("seek", it.toString(), "absolute+keyframes"))
        }
    }

    private val seekBarChangeListener = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
            if (!fromUser)
                return
            val position = progress.toDouble() / SEEK_BAR_PRECISION
            if (!userIsOperatingSeekbar) {
                player.timePos = position
                return
            }
            updatePlaybackPositionText(position.toInt())
            seekPreviewPosition = position
            if (!seekPreviewScheduled) scheduleSeekPreview()
        }

        override fun onStartTrackingTouch(seekBar: SeekBar) {
            userIsOperatingSeekbar = true
            lastSeekPreviewAt = SystemClock.uptimeMillis()
        }

        override fun onStopTrackingTouch(seekBar: SeekBar) {
            userIsOperatingSeekbar = false
            seekPreviewHandler.removeCallbacks(seekPreview)
            seekPreviewScheduled = false
            seekPreviewPosition?.let { MPVLib.command(arrayOf("seek", it.toString(), "absolute+exact")) }
            seekPreviewPosition = null
            updatePlaybackDuration(psc.durationSec)
            showControls() // re-trigger display timeout
        }
    }

    private fun scheduleSeekPreview() {
        seekPreviewScheduled = true
        seekPreviewHandler.postAtTime(seekPreview,
            maxOf(SystemClock.uptimeMillis(), lastSeekPreviewAt + SEEK_PREVIEW_INTERVAL_MS))
    }

    private val guardedBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = onBackPressedImpl()
    }

    private var becomingNoisyReceiverRegistered = false
    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS, "noisy")
            }
        }
    }

    // Fade out controls
    private val fadeRunnable = object : Runnable {
        var hasStarted = false
        private val listener = object : AnimatorListenerAdapter() {
            override fun onAnimationStart(animation: Animator) { hasStarted = true }

            override fun onAnimationCancel(animation: Animator) { hasStarted = false }

            override fun onAnimationEnd(animation: Animator) {
                if (hasStarted)
                    hideControls()
                hasStarted = false
            }
        }

        override fun run() {
            binding.topControls.animate().alpha(0f).setDuration(CONTROLS_FADE_DURATION)
            binding.controls.animate().alpha(0f).setDuration(CONTROLS_FADE_DURATION).setListener(listener)
        }
    }

    // Fade out unlock button
    private val fadeRunnable2 = object : Runnable {
        private val listener = object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                binding.unlockBtn.visibility = View.GONE
            }
        }

        override fun run() {
            binding.unlockBtn.animate().alpha(0f).setDuration(CONTROLS_FADE_DURATION).setListener(listener)
        }
    }

    // Fade out gesture text
    private val fadeRunnable3 = object : Runnable {
        // okay this doesn't actually fade...
        override fun run() {
            binding.gestureTextView.visibility = View.GONE
        }
    }

    private val stopServiceRunnable = Runnable {
        val intent = Intent(this, BackgroundPlaybackService::class.java)
        applicationContext.stopService(intent)
    }

    /* Settings */
    private var statsFPS = false
    private var statsLuaMode = 0 // ==0 disabled, >0 page number

    private var backgroundPlayMode = ""
    private var noUIPauseMode = ""

    private var shouldSavePosition = false
    private var resumeMode = "continue"
    private var resumeDialog: AlertDialog? = null
    private var explicitStart = false
    private var playerInitialized = false
    private var firstFileLoaded = true
    private var startupSpeed: Double? = null
    private var startupAspect: String? = null
    private var startupPanscan: Double? = null
    private var autoPip = false
    private var manualBackgroundPlayback = false
    private var backgroundPlaybackPath: String? = null
    private var backgroundPlaybackReady = false

    private var autoRotationMode = ""

    private var controlsAtBottom = true
    private var showMediaTitle = false
    private var useTimeRemaining = false

    private var rememberBrightness = false
    private var lastScreenBrightness = -1

    private var ignoreAudioFocus = false
    private var playlistExitWarning = true
    private var newIntentReplace = false

    private var smoothSeekGesture = false
    /* * */

    @SuppressLint("ClickableViewAccessibility")
    private fun initListeners() {
        with (binding) {
            prevBtn.setOnClickListener { playlistPrev() }
            nextBtn.setOnClickListener { playlistNext() }
            cycleAudioBtn.setOnClickListener { cycleAudio() }
            cycleSubsBtn.setOnClickListener { cycleSub() }
            playBtn.setOnClickListener { player.cyclePause() }
            cycleDecoderBtn.setOnClickListener { player.cycleHwdec() }
            cycleSpeedBtn.setOnClickListener { pickSpeed() }
            resizeBtn.setOnClickListener {
                val modes = PlayerScreenSize.entries
                val index = PlayerScreenSize.current()?.ordinal ?: -1
                setScreenSize(modes[(index + 1) % modes.size])
            }
            topLockBtn.setOnClickListener { lockUI() }
            topPiPBtn.setOnClickListener { goIntoPiP() }
            topEnhanceBtn.setOnClickListener { openEnhancementPanel() }
            topMenuBtn.setOnClickListener { openTopMenu() }
            unlockBtn.setOnClickListener { unlockUI() }
            playbackDurationTxt.setOnClickListener {
                useTimeRemaining = !useTimeRemaining
                updatePlaybackPos(psc.positionSec)
                updatePlaybackDuration(psc.durationSec)
            }

            cycleAudioBtn.setOnLongClickListener { pickAudio(); true }
            cycleSpeedBtn.setOnLongClickListener { pickSpeed(); true }
            cycleSubsBtn.setOnLongClickListener { pickSub(); true }
            prevBtn.setOnLongClickListener { openPlaylistMenu(pauseForDialog()); true }
            nextBtn.setOnLongClickListener { openPlaylistMenu(pauseForDialog()); true }
            cycleDecoderBtn.setOnLongClickListener { pickDecoder(); true }
            resizeBtn.setOnLongClickListener { pickScreenSize(); true }
            topMenuBtn.setOnLongClickListener { openTopMenu(); true }

            playbackSeekbar.setOnSeekBarChangeListener(seekBarChangeListener)
        }

        player.setOnTouchListener { _, e ->
            if (lockedUI) false else gestures.onTouchEvent(e)
        }
        player.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            gestures.setMetrics(view.width.toFloat(), view.height.toFloat())
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.outside) { v, windowInsets ->
            // guidance: https://medium.com/androiddevelopers/gesture-navigation-handling-visual-overlaps-4aed565c134c
            val insets = windowInsets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.updateLayoutParams<MarginLayoutParams> {
                // avoid system bars and cutout
                leftMargin = insets.left
                topMargin = insets.top
                bottomMargin = insets.bottom
                rightMargin = insets.right
            }
            WindowInsetsCompat.CONSUMED
        }

        onBackPressedDispatcher.addCallback(this, guardedBack)

        addOnPictureInPictureModeChangedListener { info ->
            onPiPModeChangedImpl(info.isInPictureInPictureMode)
        }
    }

    private var playbackHasStarted = false
    private var onloadCommands = mutableListOf<Array<String>>()
    private lateinit var controlColors: PlayerControlColors
    private var controlTheme: String? = null

    // Activity lifetime

    override fun onCreate(icicle: Bundle?) {
        super.onCreate(icicle)
        RetinaStyle.apply(this)

        // Do these here and not in MainActivity because mpv can be launched from a file browser
        Utils.copyAssets(this)
        BackgroundPlaybackService.createNotificationChannel(this)

        binding = PlayerBinding.inflate(layoutInflater)
        updateControlTheme()
        gestures = TouchGestures(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(binding.root)

        // Init controls to be hidden and view fullscreen
        hideControls()

        // Initialize listeners for the player view
        initListeners()

        enhancement = EnhancementManager(this)
        enhancement.onStateChanged = { updateEnhancementStatus() }
        enhancement.onShaderFailure = { showToast(getString(R.string.enhancement_shader_failed)) }

        // set up initial UI state
        readSettings()
        onConfigurationChanged(resources.configuration)
        run {
            // edge-to-edge & immersive mode
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE))
            binding.topPiPBtn.visibility = View.GONE
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN))
            binding.topLockBtn.visibility = View.GONE

        if (showMediaTitle)
            binding.controlsTitleGroup.visibility = View.VISIBLE

        updateOrientation(true)

        // Parse the intent
        val filepath = parsePathFromIntent(intent)
        if (filepath == null) {
            Log.w(TAG, "No readable playback source")
            showToast(getString(R.string.retina_video_unavailable))
            finishWithResult(RESULT_CANCELED)
            return
        }
        if (intent.action == Intent.ACTION_VIEW) {
            parseIntentExtras(intent.extras)
            explicitStart = intent.getIntExtra("position", 0) > 0
        }
        if (intent.getBooleanExtra(EXTRA_PLAY_IN_BACKGROUND, false)) backgroundPlaybackPath = filepath

        player.addObserver(this)
        player.initialize(filesDir.path, cacheDir.path)
        playerInitialized = true
        startupSpeed = MPVLib.getPropertyDouble("speed")
        startupAspect = MPVLib.getPropertyString("video-aspect-override")
        startupPanscan = MPVLib.getPropertyDouble("panscan")
        enhancement.attach()
        player.playFile(filepath)

        mediaSession = initMediaSession()
        updateMediaSession()
        with (BackgroundPlaybackService) {
            mediaToken = mediaSession?.sessionToken
            thumbnailChanged = {
                updateMediaSession()
            }
        }

        updateScreenBrightness()

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val audioSessionId = audioManager!!.generateAudioSessionId()
        if (audioSessionId != AudioManager.ERROR)
            player.setAudioSessionId(audioSessionId)
        else
            Log.w(TAG, "AudioManager.generateAudioSessionId() returned error")

        volumeControlStream = STREAM_TYPE
        updateBackResult()
    }

    private fun finishWithResult(code: Int, includeTimePos: Boolean = false) {
        // Refer to http://mpv-android.github.io/mpv-android/intent.html
        // FIXME: should track end-file events to accurately report OK vs CANCELED
        if (isFinishing) // only count first call
            return
        setResult(code, playbackResult(includeTimePos))
        finish()
    }

    private fun playbackResult(includeTimePos: Boolean) = Intent(RESULT_INTENT).apply {
        data = intent.data?.takeUnless { it.scheme == "file" }
        if (includeTimePos) {
            putExtra("position", psc.position.toInt())
            putExtra("duration", psc.duration.toInt())
        }
    }

    private fun updateBackResult() {
        if (!isFinishing) setResult(RESULT_OK, playbackResult(true))
    }

    override fun onDestroy() {
        Log.v(TAG, "Exiting.")

        // Suppress any further callbacks
        activityIsForeground = false
        gestures.cancel()
        seekPreviewHandler.removeCallbacks(seekPreview)
        eventUiHandler.removeCallbacksAndMessages(null)
        fadeHandler.removeCallbacksAndMessages(null)
        stopServiceHandler.removeCallbacksAndMessages(null)

        if (!playerInitialized) {
            super.onDestroy()
            return
        }

        if (becomingNoisyReceiverRegistered) {
            unregisterReceiver(becomingNoisyReceiver)
            becomingNoisyReceiverRegistered = false
        }

        with (BackgroundPlaybackService) {
            mediaToken = null
            thumbnailChanged = null
        }
        mediaSession?.let {
            it.isActive = false
            it.release()
        }
        mediaSession = null

        audioFocusRequest?.let {
            AudioManagerCompat.abandonAudioFocusRequest(audioManager!!, it)
        }
        audioFocusRequest = null

        // take the background service with us
        stopServiceRunnable.run()

        player.removeObserver(this)
        enhancement.detach()
        player.destroy()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent?) {
        Log.v(TAG, "onNewIntent($intent)")
        super.onNewIntent(intent)

        // Happens when mpv is still running (not necessarily playing) and the user selects a new
        // file to be played from another app
        intent ?: return
        val filepath = parsePathFromIntent(intent)
        if (filepath == null) {
            showToast(getString(R.string.retina_video_unavailable))
            return
        }

        backgroundPlaybackPath = filepath.takeIf { intent.getBooleanExtra(EXTRA_PLAY_IN_BACKGROUND, false) }
        backgroundPlaybackReady = false
        if (backgroundPlaybackPath != null) {
            savePosition()
            MPVLib.command(arrayOf("loadfile", filepath, "replace"))
        } else if (!activityIsForeground && didResumeBackgroundPlayback) {
            if (this.newIntentReplace) {
                savePosition()
                MPVLib.command(arrayOf("loadfile", filepath, "replace"))
                showToast(getString(R.string.notice_file_play))
            } else {
                MPVLib.command(arrayOf("loadfile", filepath, "append"))
                showToast(getString(R.string.notice_file_appended))
            }
            moveTaskToBack(true)
        } else {
            savePosition()
            MPVLib.command(arrayOf("loadfile", filepath))
        }
    }

    private fun updateAudioPresence() {
        val haveAudio = MPVLib.getPropertyBoolean("current-tracks/audio/selected")
        if (haveAudio == null) {
            // If we *don't know* if there's an active audio track then don't update to avoid
            // spurious UI changes. The property will become available again later.
            return
        }
        isPlayingAudio = (haveAudio && MPVLib.getPropertyBoolean("mute") != true)
    }

    private fun isPlayingAudioOnly(): Boolean {
        if (!isPlayingAudio)
            return false
        val image = MPVLib.getPropertyString("current-tracks/video/image")
        return image.isNullOrEmpty() || image == "yes"
    }

    private fun shouldBackground(): Boolean {
        if (isFinishing) // about to exit?
            return false
        return when (backgroundPlayMode) {
            "always" -> true
            "audio-only" -> isPlayingAudioOnly()
            else -> false // "never"
        }
    }

    override fun onPause() {
        gestures.cancel()
        if (!playerInitialized) {
            super.onPause()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            if (isInMultiWindowMode || isInPictureInPictureMode) {
                Log.v(TAG, "Going into multi-window mode")
                super.onPause()
                return
            }
        }

        onPauseImpl()
    }

    private fun tryStartForegroundService(intent: Intent): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                ContextCompat.startForegroundService(this, intent)
            } catch (e: ForegroundServiceStartNotAllowedException) {
                Log.w(TAG, e)
                return false
            }
        } else {
            ContextCompat.startForegroundService(this, intent)
        }
        return true
    }

    private fun onPauseImpl() {
        val shouldBackground = shouldBackground()

        activityIsForeground = false
        eventUiHandler.removeCallbacksAndMessages(null)
        if (isFinishing) {
            savePosition()
            // tell mpv to shut down so that any other property changes or such are ignored,
            // preventing useless busywork
            MPVLib.command(arrayOf("stop"))
        } else if (!shouldBackground) {
            player.paused = true
            // clear any old thumbnails
            BackgroundPlaybackService.thumbnail = null
            updateMediaSession()
        }
        writeSettings()
        super.onPause()

        didResumeBackgroundPlayback = shouldBackground
        if (shouldBackground) {
            Log.v(TAG, "Resuming playback in background")
            stopServiceHandler.removeCallbacks(stopServiceRunnable)
            val serviceIntent = Intent(this, BackgroundPlaybackService::class.java)
            if (!tryStartForegroundService(serviceIntent)) {
                didResumeBackgroundPlayback = false
                player.paused = true
            }
        }
    }

    private fun readSettings() {
        // FIXME: settings should be in their own class completely
        val prefs = getDefaultSharedPreferences(applicationContext)
        val getString: (String, Int) -> String = { key, defaultRes ->
            prefs.getString(key, resources.getString(defaultRes))!!
        }

        gestures.syncSettings(prefs, resources)

        val statsMode = prefs.getString("stats_mode", "") ?: ""
        this.statsFPS = statsMode == "native_fps"
        this.statsLuaMode = if (statsMode.startsWith("lua"))
            statsMode.removePrefix("lua").toInt()
        else
            0
        this.backgroundPlayMode = getString("background_play", R.string.pref_background_play_default)
        this.noUIPauseMode = getString("no_ui_pause", R.string.pref_no_ui_pause_default)
        this.shouldSavePosition = prefs.getBoolean("save_position", false)
        this.resumeMode = prefs.getString("resume_mode", "continue") ?: "continue"
        this.autoPip = prefs.getString("auto_pip", "off") == "auto"
        if (this.autoRotationMode != "manual") // don't reset
            this.autoRotationMode = prefs.getString("auto_rotation", "sensor") ?: "sensor"
        this.controlsAtBottom = prefs.getBoolean("bottom_controls", true)
        this.showMediaTitle = prefs.getBoolean("display_media_title", false)
        this.useTimeRemaining = prefs.getBoolean("use_time_remaining", false)
        this.rememberBrightness = prefs.getBoolean("remember_brightness", false)
        this.lastScreenBrightness = if (this.rememberBrightness)
            prefs.getInt("last_screen_brightness", -1)
        else
            -1
        this.ignoreAudioFocus = prefs.getBoolean("ignore_audio_focus", false)
        this.playlistExitWarning = prefs.getBoolean("playlist_exit_warning", true)
        updateBackGuard()
        this.newIntentReplace = prefs.getBoolean("new_intent_replace", false)
        this.smoothSeekGesture = prefs.getBoolean("seek_gesture_smooth", false)
    }

    private fun writeSettings() {
        val prefs = getDefaultSharedPreferences(applicationContext)

        with (prefs.edit()) {
            putBoolean("use_time_remaining", useTimeRemaining)
            if (playerInitialized && prefs.getBoolean("remember_speed", false)) {
                MPVLib.getPropertyDouble("speed")?.let { putString("last_speed", it.toString()) }
            }
            if (playerInitialized && prefs.getBoolean("remember_aspect", false)) {
                MPVLib.getPropertyString("video-aspect-override")?.let { putString("last_aspect", it) }
                MPVLib.getPropertyDouble("panscan")?.let { putString("last_panscan", it.toString()) }
                MPVLib.getPropertyBoolean("keepaspect")?.let { putString("last_keepaspect", if (it) "yes" else "no") }
                MPVLib.getPropertyString("video-unscaled")?.let { putString("last_video_unscaled", it) }
            }
            if (rememberBrightness)
                putInt("last_screen_brightness", lastScreenBrightness)
            else
                remove("last_screen_brightness")
            commit()
        }
    }

    override fun onStart() {
        super.onStart()
        activityIsStopped = false
    }

    override fun onStop() {
        super.onStop()
        activityIsStopped = true
    }

    override fun onResume() {
        updateControlTheme()
        manualBackgroundPlayback = false
        // If we weren't actually in the background (e.g. multi window mode), don't reinitialize stuff
        if (!playerInitialized || activityIsForeground) {
            super.onResume()
            startBackgroundPlaybackWhenReady()
            return
        }

        if (lockedUI) { // precaution
            Log.w(TAG, "resumed with locked UI, unlocking")
            unlockUI()
        }

        // Init controls to be hidden and view fullscreen
        hideControls()
        readSettings()

        activityIsForeground = true
        // stop background service with a delay
        stopServiceHandler.removeCallbacks(stopServiceRunnable)
        stopServiceHandler.postDelayed(stopServiceRunnable, 1000L)

        refreshUi()

        super.onResume()
        startBackgroundPlaybackWhenReady()
    }

    private fun startBackgroundPlaybackWhenReady() {
        if (!backgroundPlaybackReady || !activityIsForeground || isFinishing) return
        backgroundPlaybackReady = false
        backgroundPlaybackPath = null
        playInBackground()
    }

    private fun playInBackground() {
        backgroundPlayMode = "always"
        player.paused = false
        manualBackgroundPlayback = true
        moveTaskToBack(true)
    }

    private fun savePosition() {
        if (!shouldSavePosition || !playerInitialized)
            return
        if (MPVLib.getPropertyBoolean("eof-reached") ?: true) {
            Log.d(TAG, "player indicates EOF, not saving watch-later config")
            return
        }
        MPVLib.command(arrayOf("write-watch-later-config"))
    }

    private fun askToResume() {
        val skip = explicitStart
        explicitStart = false
        resumeDialog?.dismiss()
        if (skip || resumeMode != "ask" || isFinishing) return
        val path = MPVLib.getPropertyString("path") ?: return
        val directory = MPVLib.getPropertyString("watch-later-directory")?.takeIf { it.startsWith('/') }
            ?.let(::File) ?: File(filesDir, "watch_later")
        val position = PlaybackOptions.savedPosition(directory, path) ?: return
        val wasPaused = player.paused ?: false
        player.paused = true
        resumeDialog = playerDialog()
            .setMessage(getString(R.string.retina_resume_prompt, Utils.prettyTime(position.toInt())))
            .setNegativeButton(R.string.retina_resume_restart_button) { _, _ ->
                if (MPVLib.getPropertyString("path") == path) MPVLib.command(arrayOf("seek", "0", "absolute+exact"))
            }
            .setPositiveButton(R.string.retina_resume_continue_button) { _, _ -> }
            .setOnDismissListener {
                resumeDialog = null
                if (!isFinishing && MPVLib.getPropertyString("path") == path) player.paused = wasPaused
            }
            .show()
    }

    /**
     * Requests or abandons audio focus and noisy receiver depending on the playback state.
     * @warning Call from event thread, not UI thread
     */
    private fun handleAudioFocus() {
        if ((psc.pause && !psc.cachePause) || !isPlayingAudio) {
            if (becomingNoisyReceiverRegistered)
                unregisterReceiver(becomingNoisyReceiver)
            becomingNoisyReceiverRegistered = false
            // TODO: could abandon audio focus after a timeout
        } else {
            if (!becomingNoisyReceiverRegistered)
                registerReceiver(
                    becomingNoisyReceiver,
                    IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
                )
            becomingNoisyReceiverRegistered = true
            // (re-)request audio focus
            // Note that this will actually request focus every time the user unpauses, refer to discussion in #1066
            if (requestAudioFocus()) {
                onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN, "request")
            } else {
                onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS, "request")
            }
        }
    }

    private fun requestAudioFocus(): Boolean {
        val manager = audioManager ?: return false
        val req = audioFocusRequest ?:
            with(AudioFocusRequestCompat.Builder(AudioManagerCompat.AUDIOFOCUS_GAIN)) {
            setAudioAttributes(with(AudioAttributesCompat.Builder()) {
                // N.B.: libmpv may use different values in ao_audiotrack, but here we always pretend to be music.
                setUsage(AudioAttributesCompat.USAGE_MEDIA)
                setContentType(AudioAttributesCompat.CONTENT_TYPE_MUSIC)
                build()
            })
            setOnAudioFocusChangeListener {
                onAudioFocusChange(it, "callback")
            }
            build()
        }
        val res = AudioManagerCompat.requestAudioFocus(manager, req)
        if (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            audioFocusRequest = req
            return true
        }
        return false
    }

    // This handles both "real" audio focus changes by the callbacks, which aren't
    // really used anymore after Android 12 (except for AUDIOFOCUS_LOSS),
    // as well as actions equivalent to a focus change that we make up ourselves.
    private fun onAudioFocusChange(type: Int, source: String) {
        Log.v(TAG, "Audio focus changed: $type ($source)")
        if (ignoreAudioFocus || isFinishing)
            return
        when (type) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                // loss can occur in addition to ducking, so remember the old callback
                val oldRestore = audioFocusRestore
                val wasPlayerPaused = player.paused ?: false
                player.paused = true
                audioFocusRestore = {
                    oldRestore()
                    if (!wasPlayerPaused) player.paused = false
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                MPVLib.command(arrayOf("multiply", "volume", AUDIO_FOCUS_DUCKING.toString()))
                audioFocusRestore = {
                    val inv = 1f / AUDIO_FOCUS_DUCKING
                    MPVLib.command(arrayOf("multiply", "volume", inv.toString()))
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                audioFocusRestore()
                audioFocusRestore = {}
            }
        }
    }

    // UI

    /** dpad navigation */
    private var btnSelected = -1

    private var mightWantToToggleControls = false

    /** true if we're actually outputting any audio (includes the mute state, but not pausing) */
    private var isPlayingAudio = false

    private var useAudioUI = false

    private var lockedUI = false

    private fun pauseForDialog(): StateRestoreCallback {
        val useKeepOpen = when (noUIPauseMode) {
            "always" -> true
            "audio-only" -> isPlayingAudioOnly()
            else -> false // "never"
        }
        if (useKeepOpen) {
            // don't pause but set keep-open so mpv doesn't exit while the user is doing stuff
            val oldValue = MPVLib.getPropertyString("keep-open")
            MPVLib.setPropertyBoolean("keep-open", true)
            return {
                oldValue?.also { MPVLib.setPropertyString("keep-open", it) }
            }
        }

        // Pause playback during UI dialogs
        val wasPlayerPaused = player.paused ?: true
        player.paused = true
        return {
            if (!wasPlayerPaused)
                player.paused = false
        }
    }

    private fun updateStats() {
        if (!statsFPS)
            return
        binding.statsTextView.text = getString(R.string.ui_fps, player.estimatedVfFps)
    }

    private fun superResShortName(mode: SuperResMode): String = when (mode) {
        SuperResMode.ANIME4K_A -> "A"
        SuperResMode.ANIME4K_B -> "B"
        SuperResMode.ANIME4K_C -> "C"
        SuperResMode.GSR -> "GSR"
        SuperResMode.OFF -> ""
    }

    private fun updateEnhancementStatus() {
        val state = enhancement.state()
        val text = when {
            state == null -> null
            state.effectiveSuperRes != SuperResMode.OFF && state.effectiveInterpolation != InterpMode.OFF ->
                getString(R.string.enhancement_status_both, superResShortName(state.effectiveSuperRes))
            state.effectiveSuperRes != SuperResMode.OFF ->
                getString(R.string.enhancement_status_sr, superResShortName(state.effectiveSuperRes))
            state.effectiveInterpolation != InterpMode.OFF ->
                getString(R.string.enhancement_status_memc)
            else -> null
        }
        binding.enhancementStatusTextView.text = text ?: ""
        binding.enhancementStatusTextView.visibility =
            if (text != null && binding.controls.visibility == View.VISIBLE) View.VISIBLE else View.GONE
        applyEnhancementRefreshRate(state)
    }

    private var refreshRateHint = -1f

    /**
     * Interpolation runs towards the display refresh rate, so ask the system for a mode that
     * matches the desired output FPS. The mode change is asynchronous; re-resolve afterwards.
     */
    private fun applyEnhancementRefreshRate(state: EnhancementState?) {
        val interpolating = state?.effectiveInterpolation == InterpMode.AUTO
        val desired = if (interpolating)
            maxOf(state!!.desiredInterpolationFps, state.capabilities.source.fps)
        else 0.0
        val rates = ContextCompat.getDisplayOrDefault(this).supportedModes
            .map { it.refreshRate }.distinct()
        val maxRate = rates.maxOrNull() ?: 0f
        val rate = when {
            !interpolating -> 0f
            desired <= 0.0 -> maxRate
            else -> rates.minByOrNull { kotlin.math.abs(it - desired) } ?: maxRate
        }
        if (rate == refreshRateHint) return
        refreshRateHint = rate
        window.attributes = window.attributes.apply { preferredRefreshRate = rate }
        if (interpolating && rate > 0f) {
            binding.player.postDelayed({
                if (!isFinishing && !isDestroyed) enhancement.apply()
            }, 1200)
        }
    }

    private fun controlsShouldBeVisible(): Boolean {
        if (lockedUI)
            return false
        return useAudioUI || btnSelected != -1 || userIsOperatingSeekbar
    }

    /** Make controls visible, also controls the timeout until they fade. */
    private fun showControls() {
        if (lockedUI) {
            Log.w(TAG, "cannot show UI in locked mode")
            return
        }

        // remove all callbacks that were to be run for fading
        fadeHandler.removeCallbacks(fadeRunnable)
        binding.controls.animate().cancel()
        binding.topControls.animate().cancel()

        // reset controls alpha to be visible
        binding.controls.alpha = 1f
        binding.topControls.alpha = 1f

        if (binding.controls.visibility != View.VISIBLE) {
            binding.controls.visibility = View.VISIBLE
            binding.topControls.visibility = View.VISIBLE

            if (this.statsFPS) {
                updateStats()
                binding.statsTextView.visibility = View.VISIBLE
            }
            updateEnhancementStatus()

        }

        // add a new callback to hide the controls once again
        if (!controlsShouldBeVisible())
            fadeHandler.postDelayed(fadeRunnable, CONTROLS_DISPLAY_TIMEOUT)
    }

    /** Hide controls instantly */
    fun hideControls() {
        if (controlsShouldBeVisible())
            return
        // use GONE here instead of INVISIBLE (which makes more sense) because of Android bug with surface views
        // see http://stackoverflow.com/a/12655713/2606891
        binding.controls.visibility = View.GONE
        binding.topControls.visibility = View.GONE
        binding.statsTextView.visibility = View.GONE
        binding.enhancementStatusTextView.visibility = View.GONE

        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.hide(WindowInsetsCompat.Type.systemBars())
    }

    /** Start fading out the controls */
    private fun hideControlsFade() {
        fadeHandler.removeCallbacks(fadeRunnable)
        fadeHandler.post(fadeRunnable)
    }

    /**
     * Toggle visibility of controls (if allowed)
     * @return future visibility state
     */
    private fun toggleControls(): Boolean {
        if (lockedUI)
            return false
        if (controlsShouldBeVisible())
            return true
        return if (binding.controls.visibility == View.VISIBLE && !fadeRunnable.hasStarted) {
            hideControlsFade()
            false
        } else {
            showControls()
            true
        }
    }

    private fun showUnlockControls() {
        fadeHandler.removeCallbacks(fadeRunnable2)
        binding.unlockBtn.animate().setListener(null).cancel()

        binding.unlockBtn.alpha = 1f
        binding.unlockBtn.visibility = View.VISIBLE

        fadeHandler.postDelayed(fadeRunnable2, CONTROLS_DISPLAY_TIMEOUT)
    }

    override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
        if (lockedUI) {
            showUnlockControls()
            return super.dispatchKeyEvent(ev)
        }

        // try built-in event handler first, forward all other events to libmpv
        val handled = interceptDpad(ev) ||
                (ev.action == KeyEvent.ACTION_DOWN && interceptKeyDown(ev)) ||
                player.onKey(ev)
        if (handled) {
            return true
        }
        return super.dispatchKeyEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent?): Boolean {
        if (lockedUI)
            return super.dispatchGenericMotionEvent(ev)

        if (ev != null && ev.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) {
            if (player.onPointerEvent(ev))
                return true
            // keep controls visible when mouse moves
            if (ev.actionMasked == MotionEvent.ACTION_HOVER_MOVE)
                showControls()
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (lockedUI) {
            if (ev.action == MotionEvent.ACTION_UP || ev.action == MotionEvent.ACTION_DOWN)
                showUnlockControls()
            return super.dispatchTouchEvent(ev)
        }

        if (super.dispatchTouchEvent(ev)) {
            // reset delay if the event has been handled
            // ideally we'd want to know if the event was delivered to controls, but we can't
            if (binding.controls.visibility == View.VISIBLE && !fadeRunnable.hasStarted)
                showControls()
            if (ev.action == MotionEvent.ACTION_UP)
                return true
        }
        if (ev.action == MotionEvent.ACTION_DOWN)
            mightWantToToggleControls = true
        if (ev.action == MotionEvent.ACTION_UP && mightWantToToggleControls) {
            toggleControls()
        }
        return true
    }

    /**
     * Returns views eligible for dpad button navigation
     */
    private fun dpadButtons(): Sequence<View> {
        val groups = arrayOf(binding.controlsTrackGroup, binding.controlsButtonGroup, binding.topButtons)
        return sequence {
            for (g in groups) {
                for (i in 0 until g.childCount) {
                    val view = g.getChildAt(i)
                    if (view.isEnabled && view.isVisible && view.isFocusable)
                        yield(view)
                }
            }
        }
    }

    private fun interceptDpad(ev: KeyEvent): Boolean {
        if (btnSelected == -1) { // UP and DOWN are always grabbed and overridden
            when (ev.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (ev.action == KeyEvent.ACTION_DOWN) { // activate dpad navigation
                        btnSelected = 0
                        updateSelectedDpadButton()
                        showControls()
                    }
                    return true
                }
            }
            return false
        }

        // this runs when dpad navigation is active:
        when (ev.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (ev.action == KeyEvent.ACTION_DOWN) { // deactivate dpad navigation
                    btnSelected = -1
                    updateSelectedDpadButton()
                    hideControlsFade()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (ev.action == KeyEvent.ACTION_DOWN) {
                    btnSelected = (btnSelected + 1) % dpadButtons().count()
                    updateSelectedDpadButton()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (ev.action == KeyEvent.ACTION_DOWN) {
                    val count = dpadButtons().count()
                    btnSelected = (count + btnSelected - 1) % count
                    updateSelectedDpadButton()
                }
                return true
            }
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                if (ev.action == KeyEvent.ACTION_UP) {
                    val view = dpadButtons().elementAtOrNull(btnSelected)
                    // 500ms appears to be the standard
                    if (ev.eventTime - ev.downTime > 500L)
                        view?.performLongClick()
                    else
                        view?.performClick()
                }
                return true
            }
        }
        return false
    }

    private fun updateSelectedDpadButton() {
        dpadButtons().forEachIndexed { i, child ->
            child.isActivated = i == btnSelected
        }
    }

    private fun interceptKeyDown(event: KeyEvent): Boolean {
        // intercept some keys to provide functionality "native" to
        // mpv-android even if libmpv already implements these
        var unhandled = 0

        when (event.unicodeChar.toChar()) {
            // (overrides a default binding)
            'j' -> cycleSub()
            '#' -> cycleAudio()

            else -> unhandled++
        }
        // Note: dpad center is bound according to how Android TV apps should generally behave,
        // see <https://developer.android.com/docs/quality-guidelines/tv-app-quality>.
        // Due to implementation inconsistencies enter and numpad enter need to perform the same
        // function (issue #963).
        when (event.keyCode) {
            // (no default binding)
            KeyEvent.KEYCODE_CAPTIONS -> cycleSub()
            KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> cycleAudio()
            KeyEvent.KEYCODE_INFO -> toggleControls()
            KeyEvent.KEYCODE_MENU -> openTopMenu()
            KeyEvent.KEYCODE_GUIDE -> openTopMenu()
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> player.cyclePause()

            // (overrides a default binding)
            KeyEvent.KEYCODE_ENTER -> player.cyclePause()

            else -> unhandled++
        }

        return unhandled < 2
    }

    private fun onBackPressedImpl() {
        if (lockedUI)
            return showUnlockControls()

        val notYetPlayed = psc.playlistCount - psc.playlistPos - 1
        if (notYetPlayed <= 0 || !playlistExitWarning) {
            finishWithResult(RESULT_OK, true)
            return
        }

        val restore = pauseForDialog()
        with (playerDialog()) {
            setMessage(getString(R.string.exit_warning_playlist, notYetPlayed))
            setPositiveButton(R.string.dialog_yes) { dialog, _ ->
                dialog.dismiss()
                finishWithResult(RESULT_OK, true)
            }
            setNegativeButton(R.string.dialog_no) { dialog, _ ->
                dialog.dismiss()
                restore()
            }
            create().show()
        }
    }

    private fun updateBackGuard() {
        guardedBack.isEnabled = lockedUI || (playlistExitWarning && psc.playlistPos + 1 < psc.playlistCount)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateControlTheme()
        val isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE

        // Adjust control margins
        binding.controls.updateLayoutParams<MarginLayoutParams> {
            bottomMargin = if (!controlsAtBottom) {
                Utils.convertDp(this@MPVActivity, 60f)
            } else {
                Utils.convertDp(this@MPVActivity, 6f)
            }
            val preferredMargin = if (isLandscape) 16 else 10
            val widescreenMargin = (newConfig.screenWidthDp - 416) / 2
            leftMargin = Utils.convertDp(this@MPVActivity, maxOf(widescreenMargin, preferredMargin).toFloat())
            rightMargin = leftMargin
        }
    }

    private fun updateControlTheme() {
        if (!::binding.isInitialized) return
        val identity = "${RetinaStyle.identity(this)}:${RetinaStyle.night(this)}"
        if (controlTheme == identity) return
        if (controlTheme != null) {
            theme.applyStyle(R.style.RetinaPlayerTheme, true)
            RetinaStyle.apply(this)
        }
        controlTheme = identity
        controlColors = PlayerControlColors(this)
        controlColors.apply(binding)
        updatePlaylistButtons()
    }

    private fun onPiPModeChangedImpl(state: Boolean) {
        Log.v(TAG, "onPiPModeChanged($state)")
        if (state) {
            lockedUI = true
            updateBackGuard()
            hideControls()
            return
        }

        unlockUI()
        // For whatever stupid reason Android provides no good detection for when PiP is exited
        // so we have to do this shit <https://stackoverflow.com/questions/43174507/#answer-56127742>
        // If we don't exit the activity here it will stick around and not be retrievable from the
        // recents screen, or react to onNewIntent().
        if (activityIsStopped) {
            // Note: On Android 12 or older there's another bug with this: the result will not
            // be delivered to the calling activity and is instead instantly returned the next
            // time, which makes it looks like the file picker is broken.
            finishWithResult(RESULT_OK, true)
        }
    }

    private fun playlistPrev() = MPVLib.command(arrayOf("playlist-prev"))
    private fun playlistNext() = MPVLib.command(arrayOf("playlist-next"))

    private fun showToast(msg: String, cancel: Boolean = false) {
        if (cancel)
            toast?.cancel()
        toast = Toast.makeText(this, msg, Toast.LENGTH_SHORT).apply {
            setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, 0)
            show()
        }
    }

    // Intent/Uri parsing

    private fun parsePathFromIntent(intent: Intent): String? {
        fun safeResolveUri(u: Uri?): String? {
            return if (u != null && u.isHierarchical && !u.isRelative)
                resolveUri(u)
            else null
        }

        return when (intent.action) {
            Intent.ACTION_VIEW -> {
                // Normal file open or URL view
                intent.data?.let { resolveUri(it) }
            }

            Intent.ACTION_SEND -> {
                // Handle single shared file or text link
                var parsed = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (parsed == null) {
                    parsed = intent.getStringExtra(Intent.EXTRA_TEXT)?.let {
                        Uri.parse(it.trim())
                    }
                }

                safeResolveUri(parsed)
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                // Multiple shared files
                val uris = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (!uris.isNullOrEmpty()) {
                    val paths = uris.mapNotNull { uri ->
                        safeResolveUri(uri)
                    }
                    if (paths.size == 1) {
                        return paths[0]
                    } else if (!paths.isEmpty()) {
                        // Use a memory playlist
                        val memoryUri = Utils.makeMemoryPlaylist(paths)
                        Log.v(TAG, "Created memory playlist URI (${paths.size})")
                        return memoryUri
                    }
                }
                return null
            }

            else -> {
                // Custom intent from MainScreenFragment
                intent.getStringExtra("filepath")?.takeIf { !it.startsWith('/') || canReadLocalPath(it) }
            }
        }
    }

    private fun resolveUri(data: Uri): String? {
        val filepath = when (data.scheme) {
            "file" -> data.path?.takeIf(::canReadLocalPath)
            "content" -> translateContentUri(data)?.also { historyUris[it] = data }
            // mpv supports data URIs but needs data:// to pass it through correctly
            "data" -> "data://${data.schemeSpecificPart}"
            "http", "https", "rtmp", "rtmps", "rtp", "rtsp", "mms", "mmst", "mmsh",
            "tcp", "udp", "lavf", "ftp"
            -> data.toString()
            else -> null
        }

        return filepath
    }

    private fun canReadLocalPath(path: String): Boolean = try {
        File(path).canRead()
    } catch (_: SecurityException) {
        false
    }

    private fun translateContentUri(uri: Uri): String? {
        val resolver = applicationContext.contentResolver
        return try {
            resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                // Providers that don't expose a direct path are read through FFmpeg.
                Utils.findRealPath(pfd.fd) ?: uri.toString()
            }
        } catch (_: Exception) {
            Log.w(TAG, "Unable to open playback content")
            null
        }
    }

    private fun parseIntentExtras(extras: Bundle?) {
        onloadCommands.clear()
        if (extras == null)
            return

        fun pushOption(key: String, value: String) {
            onloadCommands.add(arrayOf("set", "file-local-options/${key}", value))
        }

        // Refer to http://mpv-android.github.io/mpv-android/intent.html
        // Note: these only apply to the first file, it's not clear what the semantics for a
        // playlist should be.

        if (extras.getByte("decode_mode") == 2.toByte())
            pushOption("hwdec", "no")
        if (extras.containsKey("subs")) {
            val subList = Utils.getParcelableArray<Uri>(extras, "subs")
            val subsToEnable = Utils.getParcelableArray<Uri>(extras, "subs.enable")

            for (suburi in subList) {
                val subfile = resolveUri(suburi) ?: continue
                val flag = if (subsToEnable.any { it == suburi }) "select" else "auto"

                Log.v(TAG, "Adding subtitles from intent extras: $subfile")
                onloadCommands.add(arrayOf("sub-add", subfile, flag))
            }
        }
        extras.getInt("position", 0).let {
            if (it > 0)
                pushOption("start", "${it / 1000f}")
        }
        extras.getString("title", "").let {
            if (!it.isNullOrEmpty())
                pushOption("force-media-title", it)
        }
        // TODO: `headers` would be good, maybe `tls_verify`
    }

    // UI (Part 2)

    data class TrackData(val trackId: Int, val trackType: String)
    private fun trackSwitchNotification(f: () -> TrackData) {
        val (track_id, track_type) = f()
        val trackPrefix = when (track_type) {
            "audio" -> getString(R.string.track_audio)
            "sub"   -> getString(R.string.track_subs)
            "video" -> "Video"
            else    -> "???"
        }

        val msg = if (track_id == -1) {
            "$trackPrefix ${getString(R.string.track_off)}"
        } else {
            val trackName = player.tracks[track_type]?.firstOrNull{ it.mpvId == track_id }?.name ?: "???"
            "$trackPrefix $trackName"
        }
        showToast(msg, true)
    }

    private fun cycleAudio() = trackSwitchNotification {
        player.cycleAudio(); TrackData(player.aid, "audio")
    }
    private fun cycleSub() = trackSwitchNotification {
        player.cycleSub(); TrackData(player.sid, "sub")
    }

    private fun selectTrack(type: String, get: () -> Int, set: (Int) -> Unit) {
        val selected = get()
        val sheet = PlayerSheet(this, R.string.track_audio, pauseForDialog())
        player.tracks.getValue(type).forEach { track ->
            sheet.choice(track.name, track.mpvId == selected) {
                set(track.mpvId)
                trackSwitchNotification { TrackData(track.mpvId, type) }
            }
        }
        sheet.show()
    }

    private fun pickAudio() = selectTrack("audio", { player.aid }, { player.aid = it })

    private fun pickSub() {
        val sheet = PlayerSheet(this, R.string.track_subs, pauseForDialog())
        val impl = SubTrackDialog(player)
        impl.listener = { track, secondary ->
            if (secondary) player.secondarySid = track.mpvId else player.sid = track.mpvId
            trackSwitchNotification { TrackData(track.mpvId, SubTrackDialog.TRACK_TYPE) }
            sheet.dismiss()
        }
        sheet.body.addView(impl.buildView(LayoutInflater.from(sheet.context)))
        sheet.show(scroll = false)
    }

    private fun openPlaylistMenu(restore: StateRestoreCallback) {
        val impl = PlaylistDialog(player)
        val sheet = PlayerSheet(this, R.string.action_playlist, restore)

        impl.listeners = object : PlaylistDialog.Listeners {
            private fun openFilePicker(skip: Int) {
                openFilePickerFor(RCODE_LOAD_FILE, "", skip, true) { result, data ->
                    if (result == RESULT_OK) {
                        val path = data!!.getStringExtra("path")!!
                        MPVLib.command(arrayOf("loadfile", path, "append"))
                        impl.refresh()
                    }
                }
            }
            override fun pickFile() = openFilePicker(FilePickerActivity.FILE_PICKER)

            override fun openUrl() {
                val helper = Utils.OpenUrlDialog(this@MPVActivity, playerDialog())
                with (helper) {
                    builder.setPositiveButton(R.string.dialog_ok) { _, _ ->
                        MPVLib.command(arrayOf("loadfile", helper.text, "append"))
                        impl.refresh()
                    }
                    builder.setNegativeButton(R.string.dialog_cancel) { dialog, _ -> dialog.cancel() }
                    create().show()
                }
            }

            override fun onItemPicked(item: MPVView.PlaylistItem) {
                MPVLib.setPropertyInt("playlist-pos", item.index)
                sheet.dismiss()
            }
        }
        sheet.body.addView(impl.buildView(LayoutInflater.from(sheet.context)))
        sheet.show(scroll = false)
    }

    private fun pickDecoder() {
        val items = listOf(
            "HW+ (MediaCodec Copy)" to "mediacodec-copy",
            "HW (MediaCodec)" to "mediacodec",
            "SW" to "no"
        )
        val selected = player.hwdecActive
        val sheet = PlayerSheet(this, R.string.retina_decoder, pauseForDialog())
        items.forEach { (label, decoder) ->
            sheet.choice(label, decoder == selected) { MPVLib.setPropertyString("hwdec", decoder) }
        }
        sheet.show()
    }

    private fun pickSpeed() {
        val sheet = PlayerSheet(this, R.string.title_speed_dialog, pauseForDialog())
        sheet.speed(player.playbackSpeed ?: 1.0) { player.playbackSpeed = it }
        sheet.show()
    }

    private fun playerDialog() = MaterialAlertDialogBuilder(this)

    private fun pickScreenSize(includeOtherRatios: Boolean = false) {
        val current = PlayerScreenSize.current()
        val sheet = PlayerSheet(this, R.string.retina_screen_size, pauseForDialog())
        PlayerScreenSize.entries.forEach { mode ->
            sheet.choice(getText(mode.label), mode == current) { setScreenSize(mode) }
        }
        if (includeOtherRatios) {
            val ratios = resources.getStringArray(R.array.aspect_ratios)
            val names = resources.getTextArray(R.array.aspect_ratio_names)
            val selectedRatio = MPVLib.getPropertyDouble("video-aspect-override")
            for (index in 3 until ratios.size) {
                val ratio = ratios[index]
                val (width, height) = ratio.split(':').mapNotNull(String::toDoubleOrNull).let {
                    it.firstOrNull() to it.getOrElse(1) { 1.0 }
                }
                val checked = width != null && selectedRatio != null && kotlin.math.abs(selectedRatio - width / height) < 0.005
                sheet.choice(names.getOrElse(index) { ratio }, checked) {
                    PlayerScreenSize.FIT.apply()
                    MPVLib.setPropertyString("video-aspect-override", ratio)
                    updateScreenSizeButton()
                }
            }
        }
        sheet.show()
    }

    private fun setScreenSize(mode: PlayerScreenSize) {
        mode.apply()
        updateScreenSizeButton()
        showToast(getString(R.string.retina_screen_size_description, getText(mode.label)), true)
    }

    private fun updateScreenSizeButton() {
        binding.resizeBtn.contentDescription = PlayerScreenSize.current()?.let {
            getString(R.string.retina_screen_size_description, getText(it.label))
        } ?: getText(R.string.retina_screen_size)
    }

    private fun goIntoPiP() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N)
            return
        updatePiPParams(true)
        enterPictureInPictureMode()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (autoPip && !manualBackgroundPlayback && activityIsForeground &&
            !isFinishing && !lockedUI && resumeDialog == null &&
            playbackHasStarted && player.vid > 0 && player.paused == false &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
            !isInPictureInPictureMode) {
            goIntoPiP()
        }
    }

    private fun takeScreenshot() {
        val context = applicationContext
        val prefs = getDefaultSharedPreferences(context)
        val name = PlaybackOptions.screenshotName(
            prefs, MPVLib.getPropertyString("filename") ?: "video", player.timePos ?: 0.0
        )
        val source = runCatching {
            File.createTempFile("retina-shot-", ".${PlaybackOptions.screenshotFormat(prefs)}", cacheDir)
        }.getOrElse {
            showToast(getString(R.string.retina_screenshot_failed))
            return
        }
        MPVLib.command(arrayOf("sync", "screenshot-to-file", source.path, "subtitles"))
        Thread {
            val saved = runCatching {
                check(source.length() > 0)
                PlaybackOptions.publishScreenshot(context, source, name)
            }.isSuccess
            source.delete()
            runOnUiThread {
                if (!isFinishing) showToast(getString(if (saved) R.string.retina_screenshot_taken else R.string.retina_screenshot_failed))
            }
        }.start()
    }

    private fun lockUI() {
        gestures.cancel()
        lockedUI = true
        updateBackGuard()
        hideControlsFade()
    }

    private fun unlockUI() {
        binding.unlockBtn.visibility = View.GONE
        lockedUI = false
        updateBackGuard()
        showControls()
    }

    private fun openEnhancementPanel() {
        EnhancementPanel(this, enhancement, pauseForDialog()).show()
    }

    private fun openTopMenu() {
        val sheet = PlayerSheet(this, R.string.retina_player_tools, pauseForDialog())
        val chapters = player.loadChapters()
        sheet.tools(buildList {
            if (isPlayingAudio) add(tool(R.string.resume_bg_playback, R.drawable.ic_retina_headphones, ::playInBackground))
            add(tool(R.string.action_playlist, R.drawable.ic_retina_library) { openPlaylistMenu(pauseForDialog()) })
            add(tool(R.string.open_external_audio, R.drawable.ic_audiotrack_black_24dp) {
                pickExternalTrack(RCODE_EXTERNAL_AUDIO, R.string.open_external_audio, "audio-add")
            })
            add(tool(R.string.open_external_sub, R.drawable.ic_subtitles_black_24dp) {
                pickExternalTrack(RCODE_EXTERNAL_SUB, R.string.open_external_sub, "sub-add")
            })
            if (player.vid > 0) add(tool(R.string.retina_screenshot, R.drawable.ic_retina_screenshot, ::takeScreenshot))
            if (chapters.isNotEmpty()) {
                add(tool(R.string.chapter_button, R.drawable.ic_retina_list, ::pickChapter))
                add(tool(R.string.retina_previous_chapter, R.drawable.ic_skip_previous_black_24dp) {
                    MPVLib.command(arrayOf("add", "chapter", "-1"))
                })
                add(tool(R.string.retina_next_chapter, R.drawable.ic_skip_next_black_24dp) {
                    MPVLib.command(arrayOf("add", "chapter", "1"))
                })
            }
            add(tool(R.string.switch_orientation, R.drawable.ic_retina_rotate) {
                autoRotationMode = "manual"
                cycleOrientation()
            })
            add(tool(R.string.advanced_menu, R.drawable.round_video_settings_24, ::openAdvancedMenu))
        })
        sheet.show()
    }

    private fun tool(@StringRes title: Int, @DrawableRes icon: Int, run: () -> Unit) =
        PlayerTool(getText(title), icon, run)

    private fun pickExternalTrack(requestCode: Int, @StringRes title: Int, command: String) {
        val restore = pauseForDialog()
        openFilePickerFor(requestCode, title) { result, data ->
            if (result == RESULT_OK) {
                val path = data?.getStringExtra("path")
                val source = if (path?.startsWith("content://") == true) translateContentUri(Uri.parse(path)) else path
                if (source == null) showToast(getString(R.string.retina_video_unavailable))
                else MPVLib.command(arrayOf(command, source, "cached"))
            }
            restore()
        }
    }

    private fun pickChapter() {
        val selected = MPVLib.getPropertyInt("chapter")
        val sheet = PlayerSheet(this, R.string.chapter_button, pauseForDialog())
        player.loadChapters().forEachIndexed { index, chapter ->
            val timecode = Utils.prettyTime(chapter.time.roundToInt())
            val label = chapter.title?.takeIf(String::isNotBlank)?.let { getString(R.string.ui_chapter, it, timecode) }
                ?: getString(R.string.ui_chapter_fallback, index + 1, timecode)
            sheet.choice(label, index == selected) { MPVLib.setPropertyInt("chapter", chapter.index) }
        }
        sheet.show()
    }

    private fun openAdvancedMenu() {
        val sheet = PlayerSheet(this, R.string.advanced_menu, pauseForDialog())
        sheet.tools(buildList {
            if (player.vid > 0) {
                add(tool(R.string.retina_screen_size, R.drawable.ic_retina_screen_size) { pickScreenSize(includeOtherRatios = true) })
                add(tool(R.string.contrast, R.drawable.ic_retina_monochrome) { pickVideoLevel(R.string.contrast, "contrast") })
                add(tool(R.string.video_brightness, R.drawable.ic_retina_theme) { pickVideoLevel(R.string.video_brightness, "brightness") })
                add(tool(R.string.gamma, R.drawable.round_video_settings_24) { pickVideoLevel(R.string.gamma, "gamma") })
                add(tool(R.string.saturation, R.drawable.round_palette_24) { pickVideoLevel(R.string.saturation, "saturation") })
                if (player.aid != -1) add(tool(R.string.audio_delay, R.drawable.ic_audiotrack_black_24dp) {
                    showNumberSheet(DecimalPickerDialog(-600.0, 600.0), R.string.audio_delay, "audio-delay")
                })
            }
            if (player.sid != -1 || player.secondarySid != -1) {
                add(tool(R.string.sub_delay, R.drawable.ic_subtitles_black_24dp, ::pickSubDelay))
                add(tool(R.string.retina_previous_subtitle, R.drawable.ic_skip_previous_black_24dp) {
                    MPVLib.command(arrayOf("sub-seek", "-1"))
                })
                add(tool(R.string.retina_next_subtitle, R.drawable.ic_skip_next_black_24dp) {
                    MPVLib.command(arrayOf("sub-seek", "1"))
                })
            }
            add(tool(R.string.toggle_stats, R.drawable.round_info_24) {
                MPVLib.command(arrayOf("script-binding", "stats/display-stats-toggle"))
            })
            for (page in 1..3) add(PlayerTool(getString(R.string.retina_stats_page, page), R.drawable.ic_retina_list) {
                MPVLib.command(arrayOf("script-binding", "stats/display-page-$page"))
            })
        })
        sheet.show()
    }

    private fun pickVideoLevel(@StringRes title: Int, property: String) {
        showNumberSheet(SliderPickerDialog(-100.0, 100.0, 1, R.string.format_fixed_number), title, property)
    }

    private fun showNumberSheet(picker: PickerDialog, @StringRes title: Int, property: String) {
        val sheet = PlayerSheet(this, title, pauseForDialog())
        sheet.body.addView(picker.buildView(LayoutInflater.from(sheet.context)))
        picker.number = MPVLib.getPropertyDouble(property) ?: 0.0
        sheet.buttons {
            picker.number?.let {
                if (picker.isInteger()) MPVLib.setPropertyInt(property, it.toInt())
                else MPVLib.setPropertyDouble(property, it)
            }
        }
        sheet.show()
    }

    private fun pickSubDelay() {
        val picker = SubDelayDialog(-600.0, 600.0)
        val sheet = PlayerSheet(this, R.string.sub_delay, pauseForDialog())
        sheet.body.addView(picker.buildView(LayoutInflater.from(sheet.context)))
        picker.delay1 = player.subDelay ?: 0.0
        picker.delay2 = if (player.secondarySid != -1) player.secondarySubDelay else null
        sheet.buttons {
            picker.delay1?.let { player.subDelay = it }
            picker.delay2?.let { player.secondarySubDelay = it }
        }
        sheet.show()
    }

    private fun cycleOrientation() {
        requestedOrientation = if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        else
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private var activityResultCallbacks: MutableMap<Int, ActivityResultCallback> = mutableMapOf()
    private fun openFilePickerFor(requestCode: Int, title: String, skip: Int?, allowDir: Boolean, callback: ActivityResultCallback) {
        val intent = Intent(this, FilePickerActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        intent.putExtra("title", title)
        intent.putExtra("allow_document", true)
        intent.putExtra("allow_dir", allowDir)
        skip?.let { intent.putExtra("skip", it) }
        // start file picker at directory of current file
        val path = MPVLib.getPropertyString("path") ?: ""
        if (path.startsWith('/'))
            intent.putExtra("default_path", File(path).parent)

        activityResultCallbacks[requestCode] = callback
        startActivityForResult(intent, requestCode)
    }
    private fun openFilePickerFor(requestCode: Int, @StringRes titleRes: Int, callback: ActivityResultCallback) {
        openFilePickerFor(requestCode, getString(titleRes), null, false, callback)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        activityResultCallbacks.remove(requestCode)?.invoke(resultCode, data)
    }

    private fun refreshUi() {
        // forces update of entire UI, used when resuming the activity
        updatePlaybackStatus(psc.pause)
        updatePlaybackPos(psc.positionSec)
        updatePlaybackDuration(psc.durationSec)
        updateAudioUI()
        updateOrientation()
        updateMetadataDisplay()
        updateDecoderButton()
        updateSpeedButton()
        updateScreenSizeButton()
        updatePlaylistButtons()
        player.loadTracks()
    }

    private fun updateAudioUI() {
        val audioOnly = isPlayingAudioOnly()
        if (audioOnly == useAudioUI) return
        useAudioUI = audioOnly
        binding.resizeBtn.isVisible = !audioOnly
        binding.cycleSubsBtn.isVisible = !audioOnly
        binding.cycleDecoderBtn.isVisible = !audioOnly
        binding.controlsTitleGroup.isVisible = audioOnly || showMediaTitle
        binding.titleTextView.isVisible = audioOnly
        binding.minorTitleTextView.isVisible = audioOnly
        binding.fullTitleTextView.isVisible = !audioOnly
        updateMetadataDisplay()
        if (audioOnly) showControls() else hideControls()
    }

    private fun updateScreenBrightness() {
        if (lastScreenBrightness == -1)
            return
        val lp = window.attributes
        lp.screenBrightness = lastScreenBrightness / 100f
        window.attributes = lp
    }

    private fun updateMetadataDisplay() {
        if (!useAudioUI) {
            if (showMediaTitle)
                binding.fullTitleTextView.text = psc.meta.formatTitle()
        } else {
            binding.titleTextView.text = psc.meta.formatTitle()
            binding.minorTitleTextView.text = psc.meta.formatArtistAlbum()
        }
    }

    private fun updatePlaybackPos(position: Int) {
        updateBackResult()
        if (!userIsOperatingSeekbar) {
            updatePlaybackPositionText(position)
            binding.playbackSeekbar.progress = position * SEEK_BAR_PRECISION
            updateStats()
        }
    }

    private fun updatePlaybackPositionText(position: Int) {
        binding.playbackPositionTxt.text = Utils.prettyTime(position)
        if (useTimeRemaining) {
            val diff = psc.durationSec - position
            binding.playbackDurationTxt.text = if (diff <= 0)
                "-00:00"
            else
                Utils.prettyTime(-diff, true)
        }
    }

    private fun updatePlaybackDuration(duration: Int) {
        updateBackResult()
        if (!useTimeRemaining)
            binding.playbackDurationTxt.text = Utils.prettyTime(duration)
        if (!userIsOperatingSeekbar)
            binding.playbackSeekbar.max = duration * SEEK_BAR_PRECISION
    }

    private fun updatePlaybackStatus(paused: Boolean) {
        val r = if (paused) R.drawable.ic_play_arrow_black_24dp else R.drawable.ic_pause_black_24dp
        binding.playBtn.setImageResource(r)
        binding.playBtn.contentDescription = getText(if (paused) R.string.btn_play else R.string.btn_pause)

        updatePiPParams()
        if (paused) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun updateDecoderButton() {
        binding.cycleDecoderBtn.text = when (player.hwdecActive) {
            "mediacodec-copy" -> "HW+"
            "mediacodec" -> "HW"
            "no" -> "SW"
            else -> "HW"
        }
    }

    private fun updateSpeedButton() {
        binding.cycleSpeedBtn.text = formatPlaybackSpeed(psc.speed.toDouble())
    }

    private fun updatePlaylistButtons() {
        updateBackGuard()
        val plCount = psc.playlistCount
        val plPos = psc.playlistPos

        val muted = controlColors.inactive
        val active = controlColors.foreground
        binding.prevBtn.imageTintList = ColorStateList.valueOf(if (plPos <= 0) muted else active)
        binding.nextBtn.imageTintList = ColorStateList.valueOf(if (plPos >= plCount - 1) muted else active)
    }

    private fun updateOrientation(initial: Boolean = false) {
        // screen orientation is fixed (Android TV)
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_SCREEN_PORTRAIT))
            return

        if (autoRotationMode != "auto") {
            if (!initial)
                return // don't reset at runtime
            requestedOrientation = when (autoRotationMode) {
                "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                "portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                "sensor" -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
                else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
        if (initial || player.vid == -1)
            return

        val ratio = player.getVideoAspect()?.toFloat() ?: 0f
        if (ratio == 0f || ratio in (1f / ASPECT_RATIO_MIN) .. ASPECT_RATIO_MIN) {
            // video is square, let Android do what it wants
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            return
        }
        requestedOrientation = if (ratio > 1f)
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }

    @RequiresApi(26)
    private fun makeRemoteAction(@DrawableRes icon: Int, @StringRes title: Int, intentAction: String): RemoteAction {
        val intent = NotificationButtonReceiver.createIntent(this, intentAction)
        return RemoteAction(Icon.createWithResource(this, icon), getString(title), "", intent)
    }

    /**
     * Update Picture-in-picture parameters. Will only run if in PiP mode unless
     * `force` is set.
     */
    private fun updatePiPParams(force: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
            return
        if (!isInPictureInPictureMode && !force)
            return

        val playPauseAction = if (psc.pause)
            makeRemoteAction(R.drawable.ic_play_arrow_black_24dp, R.string.btn_play, "PLAY_PAUSE")
        else
            makeRemoteAction(R.drawable.ic_pause_black_24dp, R.string.btn_pause, "PLAY_PAUSE")
        val actions = mutableListOf<RemoteAction>()
        if (psc.playlistCount > 1) {
            actions.add(makeRemoteAction(
                R.drawable.ic_skip_previous_black_24dp, R.string.dialog_prev, "ACTION_PREV"
            ))
            actions.add(playPauseAction)
            actions.add(makeRemoteAction(
                R.drawable.ic_skip_next_black_24dp, R.string.dialog_next, "ACTION_NEXT"
            ))
        } else {
            actions.add(playPauseAction)
        }

        val params = with(PictureInPictureParams.Builder()) {
            val aspect = player.getVideoAspect() ?: 0.0
            setAspectRatio(Rational(aspect.times(10000).toInt(), 10000))
            setActions(actions)
        }
        try {
            setPictureInPictureParams(params.build())
        } catch (e: IllegalArgumentException) {
            // Android has some limits of what the aspect ratio can be
            params.setAspectRatio(Rational(1, 1))
            setPictureInPictureParams(params.build())
        }
    }

    // Media Session handling

    private val mediaSessionCallback = object : MediaSessionCompat.Callback() {
        override fun onPause() {
            player.paused = true
        }
        override fun onPlay() {
            player.paused = false
        }
        override fun onSeekTo(pos: Long) {
            player.timePos = (pos / 1000.0)
        }
        override fun onSkipToNext() = playlistNext()
        override fun onSkipToPrevious() = playlistPrev()
        override fun onSetRepeatMode(repeatMode: Int) {
            MPVLib.setPropertyString("loop-playlist",
                if (repeatMode == PlaybackStateCompat.REPEAT_MODE_ALL) "inf" else "no")
            MPVLib.setPropertyString("loop-file",
                if (repeatMode == PlaybackStateCompat.REPEAT_MODE_ONE) "inf" else "no")
        }
        override fun onSetShuffleMode(shuffleMode: Int) {
            player.changeShuffle(false, shuffleMode == PlaybackStateCompat.SHUFFLE_MODE_ALL)
        }
    }

    private fun initMediaSession(): MediaSessionCompat {
        /*
            https://developer.android.com/guide/topics/media-apps/working-with-a-media-session
            https://developer.android.com/guide/topics/media-apps/audio-app/mediasession-callbacks
            https://developer.android.com/reference/android/support/v4/media/session/MediaSessionCompat
         */
        val session = MediaSessionCompat(this, TAG)
        session.setFlags(0)
        session.setCallback(mediaSessionCallback)
        return session
    }

    private fun updateMediaSession() {
        synchronized (psc) {
            mediaSession?.let { psc.write(it) }
        }
    }

    // mpv events

    private fun eventPropertyUi(property: String, dummy: Any?, metaUpdated: Boolean) {
        if (!activityIsForeground) return
        when (property) {
            "track-list" -> player.loadTracks()
            "current-tracks/audio/selected", "current-tracks/video/image" -> updateAudioUI()
            "hwdec-current" -> updateDecoderButton()
        }
        if (metaUpdated)
            updateMetadataDisplay()
    }

    private fun eventPropertyUi(property: String, value: Boolean) {
        if (!activityIsForeground) return
        when (property) {
            "pause" -> updatePlaybackStatus(value)
            "mute" -> { // indirectly from updateAudioPresence()
                updateAudioUI()
            }
        }
    }

    private fun eventPropertyUi(property: String, value: Long) {
        if (!activityIsForeground) return
        when (property) {
            "time-pos" -> updatePlaybackPos(psc.positionSec)
            "playlist-pos", "playlist-count" -> updatePlaylistButtons()
        }
    }

    private fun eventPropertyUi(property: String, value: Double) {
        if (!activityIsForeground) return
        when (property) {
            "duration/full" -> updatePlaybackDuration(psc.durationSec)
            "video-params/aspect", "video-params/rotate" -> {
                updateOrientation()
                updatePiPParams()
            }
        }
    }

    private fun eventPropertyUi(property: String, value: String, metaUpdated: Boolean) {
        if (!activityIsForeground) return
        when (property) {
            "speed" -> updateSpeedButton()
        }
        if (metaUpdated)
            updateMetadataDisplay()
    }

    private fun onFileLoaded(path: String?) {
        if (isFinishing || isDestroyed) return
        gestures.cancel()
        val wantsBackground = path != null && path == backgroundPlaybackPath
        if (!activityIsForeground && !wantsBackground) return
        if (firstFileLoaded) {
            // Older watch-later files may contain presentation options as well as the position.
            startupSpeed?.let { MPVLib.setPropertyDouble("speed", it) }
            startupAspect?.let { MPVLib.setPropertyString("video-aspect-override", it) }
            startupPanscan?.let { MPVLib.setPropertyDouble("panscan", it) }
            firstFileLoaded = false
        }
        updateScreenSizeButton()
        if (wantsBackground) {
            backgroundPlaybackReady = true
            startBackgroundPlaybackWhenReady()
        } else {
            askToResume()
        }
    }

    override fun eventProperty(property: String) {
        val metaUpdated = psc.update(property)
        if (metaUpdated)
            updateMediaSession()
        if (property == "loop-file" || property == "loop-playlist") {
            mediaSession?.setRepeatMode(when (player.getRepeat()) {
                2 -> PlaybackStateCompat.REPEAT_MODE_ONE
                1 -> PlaybackStateCompat.REPEAT_MODE_ALL
                else -> PlaybackStateCompat.REPEAT_MODE_NONE
            })
        } else if (property == "current-tracks/audio/selected") {
            updateAudioPresence()
        }

        if (property == "pause" || property == "current-tracks/audio/selected")
            handleAudioFocus()

        if (!activityIsForeground) return
        eventUiHandler.post { eventPropertyUi(property, null, metaUpdated) }
    }

    override fun eventProperty(property: String, value: Boolean) {
        val metaUpdated = psc.update(property, value)
        if (metaUpdated)
            updateMediaSession()
        if (property == "shuffle") {
            mediaSession?.setShuffleMode(if (value)
                PlaybackStateCompat.SHUFFLE_MODE_ALL
            else
                PlaybackStateCompat.SHUFFLE_MODE_NONE)
        } else if (property == "mute") {
            updateAudioPresence()
        }

        if (metaUpdated || property == "mute")
            handleAudioFocus()

        if (!activityIsForeground) return
        eventUiHandler.post { eventPropertyUi(property, value) }
    }

    override fun eventProperty(property: String, value: Long) {
        if (psc.update(property, value))
            updateMediaSession()

        if (!activityIsForeground) return
        eventUiHandler.post { eventPropertyUi(property, value) }
    }

    override fun eventProperty(property: String, value: Double) {
        if (psc.update(property, value))
            updateMediaSession()

        if (!activityIsForeground) return
        eventUiHandler.post { eventPropertyUi(property, value) }
    }

    override fun eventProperty(property: String, value: String) {
        val metaUpdated = psc.update(property, value)
        if (metaUpdated)
            updateMediaSession()

        if (!activityIsForeground) return
        eventUiHandler.post { eventPropertyUi(property, value, metaUpdated) }
    }

    override fun event(eventId: Int) {
        if (eventId == MpvEvent.MPV_EVENT_END_FILE) {
            psc.eof()
            updateMediaSession()
        }

        if (eventId == MpvEvent.MPV_EVENT_SHUTDOWN) {
            val result = if (playbackHasStarted) RESULT_OK else RESULT_CANCELED
            runOnUiThread { if (!isDestroyed) finishWithResult(result) }
        }

        if (eventId == MpvEvent.MPV_EVENT_START_FILE) {
            val cmds = onloadCommands.toTypedArray()
            onloadCommands.clear()
            for (c in cmds)
                MPVLib.command(c)
            if (this.statsLuaMode > 0 && !playbackHasStarted) {
                MPVLib.command(arrayOf("script-binding", "stats/display-page-${this.statsLuaMode}-toggle"))
            }

            playbackHasStarted = true
        }

        if (eventId == MpvEvent.MPV_EVENT_FILE_LOADED) {
            val path = MPVLib.getPropertyString("path")
            if (path != null && player.vid > 0 &&
                MPVLib.getPropertyString("current-tracks/video/image") != "yes") {
                val durationMs = ((MPVLib.getPropertyDouble("duration") ?: 0.0) * 1000).toLong()
                WatchHistory.record(this, path, historyUris[path], durationMs)
            }
            // Source metadata is available now; resolve enhancement once per file.
            eventUiHandler.post {
                if (!isDestroyed && !isFinishing) {
                    enhancement.apply()
                    onFileLoaded(path)
                }
            }
        }
    }

    // Gesture handler

    private var initialSeek = 0f
    private var initialBright = 0f
    private var initialVolume = 0
    private var maxVolume = 0
    /** 0 = initial, 1 = paused, 2 = was already paused */
    private var pausedForSeek = 0
    private var speedBeforeBoost: Double? = null

    private fun fadeGestureText() {
        fadeHandler.removeCallbacks(fadeRunnable3)
        binding.gestureTextView.visibility = View.VISIBLE

        fadeHandler.postDelayed(fadeRunnable3, 500L)
    }

    override fun onPropertyChange(p: PropertyChange, diff: Float) {
        val gestureTextView = binding.gestureTextView
        when (p) {
            /* Drag gestures */
            PropertyChange.Init -> {
                mightWantToToggleControls = false

                initialSeek = (psc.position / 1000f)
                initialBright = Utils.getScreenBrightness(this) ?: 0.5f
                with (audioManager!!) {
                    initialVolume = getStreamVolume(STREAM_TYPE)
                    maxVolume = if (isVolumeFixed)
                        0
                    else
                        getStreamMaxVolume(STREAM_TYPE)
                }
                if (!isPlayingAudio)
                    maxVolume = 0 // disallow volume gesture if no audio
                pausedForSeek = 0

                fadeHandler.removeCallbacks(fadeRunnable3)
                gestureTextView.visibility = View.VISIBLE
                gestureTextView.text = ""
            }
            PropertyChange.Seek -> {
                // disable seeking when duration is unknown
                val duration = (psc.duration / 1000f)
                if (duration == 0f || initialSeek < 0)
                    return
                if (smoothSeekGesture && pausedForSeek == 0) {
                    pausedForSeek = if (psc.pause) 2 else 1
                    if (pausedForSeek == 1)
                        player.paused = true
                }

                val newPosExact = (initialSeek + diff).coerceIn(0f, duration)
                val newPos = newPosExact.roundToInt()
                val newDiff = (newPosExact - initialSeek).roundToInt()
                if (smoothSeekGesture) {
                    player.timePos = newPosExact.toDouble() // (exact seek)
                } else {
                    // seek faster than assigning to timePos but less precise
                    MPVLib.command(arrayOf("seek", "$newPosExact", "absolute+keyframes"))
                }
                // Note: don't call updatePlaybackPos() here because mpv will seek a timestamp
                // actually present in the file, and not the exact one we specified.

                val posText = Utils.prettyTime(newPos)
                val diffText = Utils.prettyTime(newDiff, true)
                gestureTextView.text = getString(R.string.ui_seek_distance, posText, diffText)
            }
            PropertyChange.Volume -> {
                if (maxVolume == 0)
                    return
                val newVolume = (initialVolume + (diff * maxVolume).toInt()).coerceIn(0, maxVolume)
                val newVolumePercent = 100 * newVolume / maxVolume
                audioManager!!.setStreamVolume(STREAM_TYPE, newVolume, 0)

                gestureTextView.text = getString(R.string.ui_volume, newVolumePercent)
            }
            PropertyChange.Bright -> {
                val newBrightPercent = ((initialBright + diff).coerceIn(0f, 1f) * 100).roundToInt()
                lastScreenBrightness = newBrightPercent
                updateScreenBrightness()

                gestureTextView.text = getString(R.string.ui_brightness, newBrightPercent)
            }
            PropertyChange.Finalize -> {
                if (pausedForSeek == 1)
                    player.paused = false
                pausedForSeek = 0
                gestureTextView.visibility = View.GONE
            }
            PropertyChange.BoostStart -> {
                if (!playerInitialized || !activityIsForeground || player.vid <= 0 || player.paused != false) return
                speedBeforeBoost = player.playbackSpeed ?: return
                player.playbackSpeed = 2.0
                hideControls()
                binding.boostStatus.isVisible = true
            }
            PropertyChange.BoostEnd -> {
                speedBeforeBoost?.let {
                    player.playbackSpeed = it
                }
                binding.boostStatus.isVisible = false
                speedBeforeBoost = null
            }

            /* Tap gestures */
            PropertyChange.SeekFixed -> {
                val seekTime = diff * 10f
                val newPos = psc.positionSec + seekTime.toInt() // only for display
                MPVLib.command(arrayOf("seek", seekTime.toString(), "relative"))

                val diffText = Utils.prettyTime(seekTime.toInt(), true)
                gestureTextView.text = getString(R.string.ui_seek_distance, Utils.prettyTime(newPos), diffText)
                fadeGestureText()
            }
            PropertyChange.PlayPause -> player.cyclePause()
            PropertyChange.Custom -> {
                val keycode = 0x10002 + diff.toInt()
                MPVLib.command(arrayOf("keypress", "0x%x".format(keycode)))
            }
        }
    }

    companion object {
        internal const val EXTRA_PLAY_IN_BACKGROUND = "is.xyz.mpv.extra.PLAY_IN_BACKGROUND"
        private const val TAG = "mpv"
        // how long should controls be displayed on screen (ms)
        private const val CONTROLS_DISPLAY_TIMEOUT = 1500L
        // how long controls fade to disappear (ms)
        private const val CONTROLS_FADE_DURATION = 500L
        // smallest aspect ratio that is considered non-square
        private const val ASPECT_RATIO_MIN = 1.2f // covers 5:4 and up
        // fraction to which audio volume is ducked on loss of audio focus
        private const val AUDIO_FOCUS_DUCKING = 0.5f
        // request codes for invoking other activities
        private const val RCODE_EXTERNAL_AUDIO = 1000
        private const val RCODE_EXTERNAL_SUB = 1001
        private const val RCODE_LOAD_FILE = 1002
        // action of result intent
        private const val RESULT_INTENT = "is.xyz.mpv.MPVActivity.result"
        // stream type used with AudioManager
        private const val STREAM_TYPE = AudioManager.STREAM_MUSIC
        // precision used by seekbar (1/s)
        private const val SEEK_BAR_PRECISION = 2
        private const val SEEK_PREVIEW_INTERVAL_MS = 150L
    }
}
