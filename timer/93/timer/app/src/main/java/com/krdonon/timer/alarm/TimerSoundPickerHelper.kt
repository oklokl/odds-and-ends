package com.krdonon.timer.alarm

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import com.krdonon.timer.R
import kotlin.concurrent.thread

/**
 * Shared SAF audio file picker and display-label helper for both
 * [com.krdonon.timer.TimerFragment] and [com.krdonon.timer.SettingsFragment].
 */
object TimerSoundPickerHelper {

    private val mainHandler = Handler(Looper.getMainLooper())

    fun buildCustomAudioOpenDocumentIntent(): Intent {
        val initialUri = runCatching {
            Uri.parse("content://com.android.externalstorage.documents/document/primary:Download")
        }.getOrNull()

        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf(
                    "audio/mpeg",
                    "audio/mp3",
                    "audio/wav",
                    "audio/x-wav",
                    "audio/wave",
                    "audio/vnd.wave",
                    "audio/mp4",
                    "audio/m4a",
                    "audio/x-m4a",
                    "audio/aac",
                    "audio/*"
                )
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            if (initialUri != null) {
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri)
            }
        }
    }

    fun handleCustomAudioPickerResult(
        context: Context,
        resultCode: Int,
        data: Intent?,
        onSaved: () -> Unit,
        onError: (() -> Unit)? = null,
    ) {
        if (resultCode != Activity.RESULT_OK) return
        val uri: Uri = data?.data ?: return
        val flags = data.flags

        TimerAlarmPrefs.persistReadPermission(context, uri, flags)

        val appCtx = context.applicationContext
        thread {
            val readable = runCatching {
                appCtx.contentResolver.openInputStream(uri)?.use { }
                true
            }.getOrDefault(false)

            if (!readable) {
                mainHandler.post { onError?.invoke() }
                return@thread
            }

            val name = TimerAlarmPrefs.resolveDisplayName(appCtx, uri)
            val localPath = TimerAlarmPrefs.copyToInternalStorage(appCtx, uri, name)
            if (localPath == null) {
                // Verify again if direct URI works when copy failed; if not, keep previous setting
                val directOk = runCatching {
                    appCtx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
                }.getOrDefault(false)
                if (!directOk) {
                    mainHandler.post { onError?.invoke() }
                    return@thread
                }
            }

            TimerAlarmPrefs.setCustom(appCtx, uri, name, localPath)
            mainHandler.post { onSaved() }
        }
    }

    fun handleCustomAlarmAudioPickerResult(
        context: Context,
        resultCode: Int,
        data: Intent?,
        onSaved: () -> Unit,
        onError: (() -> Unit)? = null,
    ) {
        if (resultCode != Activity.RESULT_OK) return
        val uri: Uri = data?.data ?: return
        val flags = data.flags

        AlarmSoundPrefs.persistReadPermission(context, uri, flags)

        val appCtx = context.applicationContext
        thread {
            val readable = runCatching {
                appCtx.contentResolver.openInputStream(uri)?.use { }
                true
            }.getOrDefault(false)

            if (!readable) {
                mainHandler.post { onError?.invoke() }
                return@thread
            }

            val name = AlarmSoundPrefs.resolveDisplayName(appCtx, uri)
            AlarmSoundPrefs.setCustom(appCtx, uri, name)
            mainHandler.post { onSaved() }
        }
    }

    fun formatCurrentSoundLabel(context: Context): String {
        val activeName = TimerAlarmPrefs.getActiveSoundDisplayName(context)
        return when (TimerAlarmPrefs.getSoundType(context)) {
            TimerSoundType.DEFAULT -> context.getString(R.string.alarm_sound_current_default)
            TimerSoundType.BUILTIN -> {
                val label = activeName ?: context.getString(R.string.builtin_sound_default_item)
                context.getString(R.string.alarm_sound_current_builtin, label)
            }
            TimerSoundType.CUSTOM -> {
                if (activeName.isNullOrBlank()) {
                    context.getString(R.string.alarm_sound_current_default)
                } else {
                    context.getString(R.string.alarm_sound_current_custom, activeName)
                }
            }
        }
    }

    fun formatCurrentAlarmSoundLabel(context: Context): String {
        val activeName = AlarmSoundPrefs.getActiveSoundDisplayName(context)
        return when (AlarmSoundPrefs.getSoundType(context)) {
            TimerSoundType.DEFAULT -> context.getString(R.string.alarm_sound_current_default)
            TimerSoundType.BUILTIN -> {
                val label = activeName ?: context.getString(R.string.builtin_sound_default_item)
                context.getString(R.string.alarm_sound_current_builtin, label)
            }
            TimerSoundType.CUSTOM -> {
                if (activeName.isNullOrBlank()) {
                    context.getString(R.string.alarm_sound_current_default)
                } else {
                    context.getString(R.string.alarm_sound_current_custom, activeName)
                }
            }
        }
    }
}
