package `is`.xyz.mpv.ui

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ClipData
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import `is`.xyz.mpv.R
import java.util.concurrent.Executor

internal class LibraryVideoActions(
    private val fragment: Fragment,
    private val storage: Executor,
    private val playInBackground: (LibraryVideo) -> Unit,
    private val refresh: () -> Unit
) {
    private data class Change(val uri: Uri, val name: String? = null)

    private val main = Handler(Looper.getMainLooper())
    private var pending: Change? = null
    private val consent = fragment.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val change = pending.also { pending = null } ?: return@registerForActivityResult
        if (result.resultCode == Activity.RESULT_OK) {
            if (Build.VERSION.SDK_INT >= 30 && change.name == null) onDeleted(change.uri)
            else applyChange(change, mayRequestConsent = false)
        }
    }
    private val legacyPermission = fragment.registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val change = pending.also { pending = null } ?: return@registerForActivityResult
        if (allowed) applyChange(change) else toast(R.string.retina_video_change_failed)
    }

    fun saveState(): Bundle? = pending?.let { change ->
        Bundle().apply {
            putString("uri", change.uri.toString())
            putString("name", change.name)
        }
    }

    fun restoreState(state: Bundle?) {
        val uri = state?.getString("uri")?.let(Uri::parse) ?: return
        pending = Change(uri, state.getString("name"))
    }

    fun show(video: LibraryVideo) {
        val uri = video.thumbnailUri ?: return
        val activity = fragment.requireActivity()
        val dialog = BottomSheetDialog(activity, R.style.RetinaBottomSheet)
        val context = dialog.context
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(16))
            addView(android.view.View(context).apply {
                background = context.rounded(R.color.retina_outline, 100)
            }, LinearLayout.LayoutParams(context.dp(32), context.dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            val header = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(context.dp(8), context.dp(4), 0, context.dp(4))
                addView(context.heading(video.title, 18).apply { limitLines(2) }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(context.circleButton(R.drawable.round_info_24, R.string.retina_video_details) {
                    dialog.dismiss()
                    showDetails(video, uri)
                }.apply { background = context.feedback(android.R.color.transparent, 100) },
                    LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
            }
            addView(header, LinearLayout.LayoutParams(-1, -2))
        }
        fun addAction(label: Int, icon: Int, tint: Int = R.color.retina_text, perform: () -> Unit) {
            rows.addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = context.dp(52)
                setPaddingRelative(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
                background = context.feedback(android.R.color.transparent, 16)
                isFocusable = true
                contentDescription = context.getText(label)
                addView(context.icon(icon, tint), LinearLayout.LayoutParams(context.dp(24), context.dp(24)))
                addView(context.label(context.getText(label), 16, true).apply {
                    setTextColor(context.uiColor(tint))
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(-1, -2).apply { marginStart = context.dp(16) })
                setOnClickListener {
                    dialog.dismiss()
                    perform()
                }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        addAction(R.string.resume_bg_playback, R.drawable.ic_retina_headphones) { playInBackground(video) }
        addAction(R.string.retina_video_rename, R.drawable.ic_retina_rename) { showRename(video, uri) }
        addAction(R.string.retina_video_share, R.drawable.ic_retina_share) { share(video, uri) }
        addAction(R.string.retina_video_delete, R.drawable.ic_retina_delete, R.color.retina_destructive) {
            confirmDelete(video, uri)
        }
        dialog.setContentView(ScrollView(context).apply { addView(rows) })
        dialog.behavior.maxWidth = context.dp(640)
        dialog.behavior.maxHeight = (activity.window.decorView.height * 0.88f).toInt()
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    private fun confirmDelete(video: LibraryVideo, uri: Uri) {
        val change = Change(uri)
        val context = fragment.requireContext()
        if (Build.VERSION.SDK_INT >= 30) {
            runCatching { MediaStore.createDeleteRequest(context.contentResolver, listOf(uri)).intentSender }
                .onSuccess { requestConsent(change, it) }
                .onFailure { toast(R.string.retina_video_change_failed) }
            return
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.retina_video_delete)
            .setMessage(context.getString(R.string.retina_video_delete_message, video.title))
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.retina_video_delete) { _, _ -> prepareChange(change) }
            .show()
    }

    private fun showRename(video: LibraryVideo, uri: Uri) {
        val context = fragment.requireContext()
        val extensionStart = video.title.lastIndexOf('.')
        val extension = if (extensionStart > 0) video.title.substring(extensionStart) else ""
        val stem = video.title.removeSuffix(extension)
        val input = EditText(context).apply {
            setSingleLine()
            setText(stem)
            setSelection(text.length)
            setHint(R.string.retina_video_name)
        }
        val form = FrameLayout(context).apply {
            setPadding(context.dp(24), context.dp(4), context.dp(24), 0)
            addView(input, FrameLayout.LayoutParams(-1, -2))
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.retina_video_rename)
            .setView(form)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_ok, null)
            .create()
        dialog.setOnShowListener {
            input.requestFocus()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                val fullName = name + extension
                if (name.isEmpty() || name == "." || name == ".." ||
                    name.any { it.isISOControl() || it in "/\\:*?\"<>|" } ||
                    fullName.toByteArray().size > 255
                ) {
                    input.error = context.getText(R.string.retina_video_invalid_name)
                    return@setOnClickListener
                }
                dialog.dismiss()
                if (fullName != video.title) prepareChange(Change(uri, fullName))
            }
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
    }

    private fun prepareChange(change: Change) {
        val context = fragment.requireContext()
        if (Build.VERSION.SDK_INT < 29 && ContextCompat.checkSelfPermission(
                context, Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            if (pending != null) return
            pending = change
            legacyPermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else applyChange(change)
    }

    private fun applyChange(change: Change, mayRequestConsent: Boolean = true) {
        val app = fragment.requireContext().applicationContext
        storage.execute {
            val resolver = app.contentResolver
            val result = runCatching {
                if (change.name == null) {
                    resolver.delete(change.uri, null, null) > 0
                } else {
                    VideoLibrary.rename(app, change.uri, change.name).also { updated ->
                        if (updated) {
                            val actualName = VideoLibrary.displayName(app, change.uri) ?: change.name
                            WatchHistory.rename(app, change.uri.toString(), actualName)
                        }
                    }
                }
            }
            onScreen {
                if (result.getOrDefault(false)) {
                    if (change.name == null) onDeleted(change.uri) else refresh()
                } else {
                    val error = result.exceptionOrNull()
                    val sender = if (mayRequestConsent && error is SecurityException) {
                        when {
                            Build.VERSION.SDK_INT >= 30 -> runCatching {
                                MediaStore.createWriteRequest(resolver, listOf(change.uri)).intentSender
                            }.getOrNull()
                            Build.VERSION.SDK_INT >= 29 && error is RecoverableSecurityException ->
                                error.userAction.actionIntent.intentSender
                            else -> null
                        }
                    } else null
                    if (sender != null) requestConsent(change, sender)
                    else {
                        toast(R.string.retina_video_change_failed)
                        refresh()
                    }
                }
            }
        }
    }

    private fun requestConsent(change: Change, sender: IntentSender) {
        if (pending != null) return
        pending = change
        runCatching { consent.launch(IntentSenderRequest.Builder(sender).build()) }
            .onFailure {
                pending = null
                toast(R.string.retina_video_change_failed)
            }
    }

    private fun onDeleted(uri: Uri) {
        WatchHistory.remove(fragment.requireContext(), uri.toString())
        refresh()
    }

    private fun share(video: LibraryVideo, uri: Uri) {
        val request = Intent(Intent.ACTION_SEND).apply {
            type = "video/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(video.title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            fragment.startActivity(Intent.createChooser(request, fragment.getText(R.string.retina_video_share)))
        }.onFailure { toast(R.string.retina_video_unavailable) }
    }

    private fun showDetails(video: LibraryVideo, uri: Uri) {
        val app = fragment.requireContext().applicationContext
        storage.execute {
            val folder = if (Build.VERSION.SDK_INT >= 29) MediaColumns.RELATIVE_PATH else "bucket_display_name"
            val fields = arrayOf(MediaColumns.DISPLAY_NAME, MediaColumns.SIZE, MediaColumns.MIME_TYPE,
                MediaColumns.WIDTH, MediaColumns.HEIGHT, folder)
            val message = runCatching {
                app.contentResolver.query(uri, fields, null, null, null)?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val width = cursor.getInt(3)
                    val height = cursor.getInt(4)
                    buildList {
                        add(cursor.getString(0) ?: video.title)
                        if (video.durationMs > 0) add(app.getString(R.string.retina_video_duration,
                            DateUtils.formatElapsedTime(video.durationMs / 1000)))
                        if (width > 0 && height > 0) add(app.getString(R.string.retina_video_resolution, width, height))
                        if (!cursor.isNull(1)) add(app.getString(R.string.retina_video_size,
                            Formatter.formatFileSize(app, cursor.getLong(1))))
                        cursor.getString(2)?.let { add(app.getString(R.string.retina_video_type, it)) }
                        cursor.getString(5)?.trimEnd('/')?.takeIf(String::isNotEmpty)?.let {
                            add(app.getString(R.string.retina_video_folder, it))
                        }
                    }.joinToString("\n\n")
                }
            }.getOrNull()
            onScreen {
                if (message == null) toast(R.string.retina_video_unavailable)
                else MaterialAlertDialogBuilder(fragment.requireContext())
                    .setTitle(R.string.retina_video_details)
                    .setMessage(message)
                    .setPositiveButton(R.string.dialog_ok, null)
                    .show()
            }
        }
    }

    private fun onScreen(action: () -> Unit) {
        main.post { if (fragment.isAdded && fragment.view != null) action() }
    }

    private fun toast(message: Int) {
        Toast.makeText(fragment.requireContext(), message, Toast.LENGTH_SHORT).show()
    }
}
