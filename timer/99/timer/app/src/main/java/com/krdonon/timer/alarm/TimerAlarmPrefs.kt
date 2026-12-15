package com.krdonon.timer.alarm

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.media.AudioManager
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

enum class TimerSoundType {
    DEFAULT,
    BUILTIN,
    CUSTOM;

    companion object {
        fun fromStored(raw: String?): TimerSoundType? =
            entries.firstOrNull { it.name == raw }
    }
}

/**
 * Timer-only preferences (must NOT affect Alarm menu / WeekdayAlarmService settings).
 */
object TimerAlarmPrefs {
    private const val PREFS = AlarmService.PREFS

    private const val KEY_TIMER_SOUND_TYPE = "key_timer_sound_type"
    private const val KEY_TIMER_BUILTIN_PATH = "key_timer_builtin_path"
    private const val KEY_TIMER_BUILTIN_NAME = "key_timer_builtin_name"

    private const val KEY_TIMER_CUSTOM_SOUND_URI = "key_timer_custom_sound_uri"
    private const val KEY_TIMER_CUSTOM_SOUND_NAME = "key_timer_custom_sound_name"
    private const val KEY_TIMER_CUSTOM_SOUND_LOCAL_PATH = "key_timer_custom_sound_local_path"

    private const val KEY_TIMER_VOLUME_PERCENT = "key_timer_volume_percent"
    private const val KEY_VIBRATE_WITH_PHONE_MODE = "key_timer_vibrate_with_phone_mode"

    private const val KEY_PRE_ALARM_ENABLED = "key_timer_pre_alarm_enabled"
    private const val KEY_PRE_ALARM_MINUTES = "key_timer_pre_alarm_minutes"

    const val KEY_TIMER_RING_DURATION_MINUTES = "key_timer_ring_duration_minutes" // 5..60
    const val KEY_TIMER_RING_FOREVER = "key_timer_ring_forever" // true -> no auto stop

    val PRE_ALARM_VALID_MINUTES = listOf(4, 14, 40)
    const val DEFAULT_PRE_ALARM_MINUTES = 4
    const val DEFAULT_VOLUME_PERCENT = 100

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ==================== Sound Type & Migration ====================

    fun getSoundType(context: Context): TimerSoundType {
        val p = prefs(context)
        val stored = TimerSoundType.fromStored(p.getString(KEY_TIMER_SOUND_TYPE, null))
        if (stored != null) return stored

        // Legacy migration: preserve previously chosen custom sound without resetting on update
        val hasLegacyCustom = !p.getString(KEY_TIMER_CUSTOM_SOUND_URI, null).isNullOrBlank() ||
            !p.getString(KEY_TIMER_CUSTOM_SOUND_LOCAL_PATH, null).isNullOrBlank()
        val migrated = if (hasLegacyCustom) TimerSoundType.CUSTOM else TimerSoundType.DEFAULT
        p.edit().putString(KEY_TIMER_SOUND_TYPE, migrated.name).apply()
        return migrated
    }

    fun getBuiltinPath(context: Context): String? =
        prefs(context).getString(KEY_TIMER_BUILTIN_PATH, null)?.takeIf { it.isNotBlank() }

    fun getBuiltinName(context: Context): String? =
        prefs(context).getString(KEY_TIMER_BUILTIN_NAME, null)?.takeIf { it.isNotBlank() }

    fun getCustomUri(context: Context): Uri? {
        val s = prefs(context).getString(KEY_TIMER_CUSTOM_SOUND_URI, null) ?: return null
        return runCatching { Uri.parse(s) }.getOrNull()
    }

    fun getCustomName(context: Context): String? =
        prefs(context).getString(KEY_TIMER_CUSTOM_SOUND_NAME, null)

    fun getCustomLocalPath(context: Context): String? =
        prefs(context).getString(KEY_TIMER_CUSTOM_SOUND_LOCAL_PATH, null)

    fun setDefault(context: Context) {
        clearCustom(context)
    }

    fun setBuiltin(context: Context, relativePath: String, displayName: String): Boolean {
        val normalized = BuiltinSoundCatalog.normalizeRelativePath(relativePath)
        if (!BuiltinSoundCatalog.assetExists(context, normalized)) {
            return false
        }
        val oldLocalPath = getCustomLocalPath(context)
        prefs(context).edit()
            .putString(KEY_TIMER_SOUND_TYPE, TimerSoundType.BUILTIN.name)
            .putString(KEY_TIMER_BUILTIN_PATH, normalized)
            .putString(KEY_TIMER_BUILTIN_NAME, displayName)
            .remove(KEY_TIMER_CUSTOM_SOUND_URI)
            .remove(KEY_TIMER_CUSTOM_SOUND_NAME)
            .remove(KEY_TIMER_CUSTOM_SOUND_LOCAL_PATH)
            .apply()
        deleteFilePathIfUnused(oldLocalPath, newLocalPath = null)
        return true
    }

    fun setCustom(context: Context, uri: Uri, displayName: String?, localPath: String? = null) {
        val oldLocalPath = getCustomLocalPath(context)
        prefs(context).edit()
            .putString(KEY_TIMER_SOUND_TYPE, TimerSoundType.CUSTOM.name)
            .putString(KEY_TIMER_CUSTOM_SOUND_URI, uri.toString())
            .putString(KEY_TIMER_CUSTOM_SOUND_NAME, displayName ?: uri.toString())
            .putString(KEY_TIMER_CUSTOM_SOUND_LOCAL_PATH, localPath)
            .remove(KEY_TIMER_BUILTIN_PATH)
            .remove(KEY_TIMER_BUILTIN_NAME)
            .apply()
        deleteFilePathIfUnused(oldLocalPath, newLocalPath = localPath)
        cleanupOrphanInternalCopies(context, keepPath = localPath)
    }

    fun clearCustom(context: Context) {
        val oldLocalPath = getCustomLocalPath(context)
        prefs(context).edit()
            .putString(KEY_TIMER_SOUND_TYPE, TimerSoundType.DEFAULT.name)
            .remove(KEY_TIMER_BUILTIN_PATH)
            .remove(KEY_TIMER_BUILTIN_NAME)
            .remove(KEY_TIMER_CUSTOM_SOUND_URI)
            .remove(KEY_TIMER_CUSTOM_SOUND_NAME)
            .remove(KEY_TIMER_CUSTOM_SOUND_LOCAL_PATH)
            .apply()
        deleteFilePathIfUnused(oldLocalPath, newLocalPath = null)
        cleanupOrphanInternalCopies(context, keepPath = null)
    }

    private fun deleteFilePathIfUnused(oldPath: String?, newLocalPath: String?) {
        if (!oldPath.isNullOrBlank() && oldPath != newLocalPath) {
            runCatching { File(oldPath).delete() }
        }
    }

    private fun cleanupOrphanInternalCopies(context: Context, keepPath: String?) {
        runCatching {
            val dir = File(context.applicationContext.filesDir, "timer_sounds")
            if (!dir.exists() || !dir.isDirectory) return
            dir.listFiles()?.forEach { file ->
                if (file.absolutePath != keepPath) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    /**
     * Validates the currently selected timer sound (DEFAULT / BUILTIN / CUSTOM).
     * Returns true if valid (or already DEFAULT), false if it had to reset to DEFAULT.
     */
    fun validateOrResetToDefault(context: Context): Boolean {
        return when (getSoundType(context)) {
            TimerSoundType.DEFAULT -> true
            TimerSoundType.BUILTIN -> {
                val path = getBuiltinPath(context)
                if (path != null && BuiltinSoundCatalog.assetExists(context, path)) {
                    true
                } else {
                    clearCustom(context)
                    false
                }
            }
            TimerSoundType.CUSTOM -> {
                val uri = getCustomUri(context)
                if (uri == null) {
                    clearCustom(context)
                    return false
                }
                val readable = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { }
                    true
                }.getOrDefault(false)

                if (!readable) {
                    clearCustom(context)
                    false
                } else {
                    true
                }
            }
        }
    }

    /**
     * Returns the display label name for the active sound, or null when DEFAULT is active.
     */
    fun getActiveSoundDisplayName(context: Context): String? {
        validateOrResetToDefault(context)
        return when (getSoundType(context)) {
            TimerSoundType.DEFAULT -> null
            TimerSoundType.BUILTIN -> {
                val name = getBuiltinName(context)
                if (!name.isNullOrBlank()) name
                else getBuiltinPath(context)?.let { BuiltinSoundCatalog.stripExtension(it.substringAfterLast('/')) }
            }
            TimerSoundType.CUSTOM -> getCustomName(context)
        }
    }

    /**
     * Returns a Uri that is currently readable for CUSTOM sounds.
     * If the saved Uri isn't readable anymore, resets to DEFAULT and returns null.
     */
    fun getReadableCustomUriOrNull(context: Context): Uri? {
        if (getSoundType(context) != TimerSoundType.CUSTOM) return null
        val uri = getCustomUri(context) ?: return null
        return if (validateOrResetToDefault(context)) uri else null
    }

    fun resolveDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c: Cursor ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) c.getString(idx) else null
                    } else null
                }
        }.getOrNull()
    }

    /**
     * Persist read permission for a SAF Uri (ACTION_OPEN_DOCUMENT).
     * IMPORTANT: takePersistableUriPermission must use the flags returned by the picker intent.
     */
    fun persistReadPermission(context: Context, uri: Uri, resultFlags: Int) {
        val takeFlags = resultFlags and
            (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, takeFlags)
        }
    }

    /**
     * Copy selected Uri into app-private storage so the timer sound works even when
     * persistable permission is not granted by the provider.
     * Validates that the copied file has non-zero size before returning its path.
     */
    fun copyToInternalStorage(context: Context, uri: Uri, displayName: String?): String? {
        return runCatching {
            val dir = File(context.applicationContext.filesDir, "timer_sounds").apply { mkdirs() }

            val mimeExt = when (context.contentResolver.getType(uri)?.lowercase()) {
                "audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave" -> ".wav"
                "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/aac" -> ".m4a"
                "audio/mpeg", "audio/mp3" -> ".mp3"
                else -> null
            }
            val ext = displayName
                ?.substringAfterLast('.', missingDelimiterValue = "")
                ?.takeIf { it.isNotBlank() }
                ?.let { ".$it" }
                ?: mimeExt
                ?: ".mp3"

            val outFile = File(dir, "timer_sound_${UUID.randomUUID()}$ext")

            val copiedBytes = context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return null

            if (copiedBytes <= 0L || !outFile.exists() || outFile.length() <= 0L) {
                runCatching { outFile.delete() }
                return null
            }

            outFile.absolutePath
        }.getOrNull()
    }

    // ==================== Volume (0..100%) ====================

    fun getVolumePercent(context: Context): Int =
        prefs(context).getInt(KEY_TIMER_VOLUME_PERCENT, DEFAULT_VOLUME_PERCENT).coerceIn(0, 100)

    fun setVolumePercent(context: Context, percent: Int) {
        prefs(context).edit()
            .putInt(KEY_TIMER_VOLUME_PERCENT, percent.coerceIn(0, 100))
            .apply()
    }

    fun getVolumeScalar(context: Context): Float =
        (getVolumePercent(context) / 100f).coerceIn(0f, 1f)

    // ==================== Phone Vibrate Mode Link ====================

    fun isVibrateWithPhoneModeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_VIBRATE_WITH_PHONE_MODE, false)

    fun setVibrateWithPhoneModeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit()
            .putBoolean(KEY_VIBRATE_WITH_PHONE_MODE, enabled)
            .apply()
    }

    fun getConfiguredAlertMode(context: Context): String =
        prefs(context).getString(AlarmService.KEY_ALERT_MODE, AlarmService.MODE_SOUND)
            ?: AlarmService.MODE_SOUND

    /**
     * Evaluates effective timer alert mode AT ALERT TIME without modifying stored timer settings
     * or the system's ringer mode.
     * - If "휴대폰 진동 모드 연동" is enabled AND system ringerMode is RINGER_MODE_VIBRATE or RINGER_MODE_SILENT -> MODE_VIBRATE
     * - Otherwise (RINGER_MODE_NORMAL) -> keep configured timer mode
     */
    internal fun resolveEffectiveAlertModeForRingerMode(
        configuredMode: String,
        vibrateLinkEnabled: Boolean,
        ringerMode: Int,
    ): String {
        if (!vibrateLinkEnabled) return configuredMode
        return when (ringerMode) {
            AudioManager.RINGER_MODE_VIBRATE,
            AudioManager.RINGER_MODE_SILENT -> AlarmService.MODE_VIBRATE
            else -> configuredMode
        }
    }

    fun resolveEffectiveAlertMode(context: Context): String {
        val configured = getConfiguredAlertMode(context)
        if (!isVibrateWithPhoneModeEnabled(context)) return configured

        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return configured
        return resolveEffectiveAlertModeForRingerMode(
            configuredMode = configured,
            vibrateLinkEnabled = true,
            ringerMode = am.ringerMode,
        )
    }

    internal fun resolveEffectiveWeekdayFlagsForRingerMode(
        soundEnabled: Boolean,
        vibrateEnabled: Boolean,
        vibrateLinkEnabled: Boolean,
        ringerMode: Int,
    ): Pair<Boolean, Boolean> {
        if (!vibrateLinkEnabled) return soundEnabled to vibrateEnabled
        return when (ringerMode) {
            AudioManager.RINGER_MODE_VIBRATE,
            AudioManager.RINGER_MODE_SILENT -> false to vibrateEnabled
            else -> soundEnabled to vibrateEnabled
        }
    }

    /**
     * Evaluates effective weekday alarm sound/vibrate flags AT ALERT TIME without modifying
     * the saved AlarmItem settings or the system's ringer mode.
     * - If "휴대폰 진동 모드 연동" is enabled AND system ringerMode is VIBRATE or SILENT:
     *   sound is muted (false), while the alarm's own vibrateEnabled setting is preserved.
     * - Otherwise: keeps (soundEnabled, vibrateEnabled) as configured on the alarm.
     */
    fun resolveEffectiveWeekdayAlertFlags(
        context: Context,
        soundEnabled: Boolean,
        vibrateEnabled: Boolean,
    ): Pair<Boolean, Boolean> {
        if (!isVibrateWithPhoneModeEnabled(context)) return soundEnabled to vibrateEnabled
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return soundEnabled to vibrateEnabled
        return resolveEffectiveWeekdayFlagsForRingerMode(
            soundEnabled = soundEnabled,
            vibrateEnabled = vibrateEnabled,
            vibrateLinkEnabled = true,
            ringerMode = am.ringerMode,
        )
    }

    // ==================== Pre-Alarm Settings ====================

    fun isPreAlarmEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PRE_ALARM_ENABLED, false)

    fun setPreAlarmEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit()
            .putBoolean(KEY_PRE_ALARM_ENABLED, enabled)
            .apply()
    }

    fun getPreAlarmMinutes(context: Context): Int {
        val raw = prefs(context).getInt(KEY_PRE_ALARM_MINUTES, DEFAULT_PRE_ALARM_MINUTES)
        return if (raw in PRE_ALARM_VALID_MINUTES) raw else DEFAULT_PRE_ALARM_MINUTES
    }

    fun setPreAlarmMinutes(context: Context, minutes: Int) {
        val safe = if (minutes in PRE_ALARM_VALID_MINUTES) minutes else DEFAULT_PRE_ALARM_MINUTES
        prefs(context).edit()
            .putInt(KEY_PRE_ALARM_MINUTES, safe)
            .apply()
    }

    fun getActivePreAlarmLeadMs(context: Context): Long {
        if (!isPreAlarmEnabled(context)) return 0L
        return getPreAlarmMinutes(context) * 60_000L
    }
}
