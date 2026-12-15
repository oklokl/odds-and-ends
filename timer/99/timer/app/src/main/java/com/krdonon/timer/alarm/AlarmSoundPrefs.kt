package com.krdonon.timer.alarm

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns

/**
 * Global weekday-alarm sound selection (completely independent from [TimerAlarmPrefs]).
 *
 * - DEFAULT: bundled assets/alarm_sound.mp3
 * - BUILTIN: bundled audio under assets/set/
 * - CUSTOM: user-selected SAF audio Uri (auto-reverts to DEFAULT if deleted/unreadable)
 */
object AlarmSoundPrefs {
    private const val PREFS = AlarmService.PREFS

    private const val KEY_ALARM_SOUND_TYPE = "key_alarm_sound_type"
    private const val KEY_ALARM_BUILTIN_PATH = "key_alarm_builtin_path"
    private const val KEY_ALARM_BUILTIN_NAME = "key_alarm_builtin_name"
    private const val KEY_ALARM_VOLUME_PERCENT = "key_alarm_volume_percent"

    private const val KEY_CUSTOM_SOUND_URI = "key_custom_sound_uri"
    private const val KEY_CUSTOM_SOUND_NAME = "key_custom_sound_name"

    const val DEFAULT_VOLUME_PERCENT = 100

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getSoundType(context: Context): TimerSoundType {
        val p = prefs(context)
        val stored = TimerSoundType.fromStored(p.getString(KEY_ALARM_SOUND_TYPE, null))
        if (stored != null) return stored

        val hasLegacyCustom = !p.getString(KEY_CUSTOM_SOUND_URI, null).isNullOrBlank()
        val migrated = if (hasLegacyCustom) TimerSoundType.CUSTOM else TimerSoundType.DEFAULT
        p.edit().putString(KEY_ALARM_SOUND_TYPE, migrated.name).apply()
        return migrated
    }

    fun getBuiltinPath(context: Context): String? =
        prefs(context).getString(KEY_ALARM_BUILTIN_PATH, null)?.takeIf { it.isNotBlank() }

    fun getBuiltinName(context: Context): String? =
        prefs(context).getString(KEY_ALARM_BUILTIN_NAME, null)?.takeIf { it.isNotBlank() }

    fun getCustomUri(context: Context): Uri? {
        val s = prefs(context).getString(KEY_CUSTOM_SOUND_URI, null) ?: return null
        return runCatching { Uri.parse(s) }.getOrNull()
    }

    fun getCustomName(context: Context): String? =
        prefs(context).getString(KEY_CUSTOM_SOUND_NAME, null)

    fun setDefault(context: Context) {
        clearCustom(context)
    }

    fun setBuiltin(context: Context, relativePath: String, displayName: String): Boolean {
        val normalized = BuiltinSoundCatalog.normalizeRelativePath(relativePath)
        if (!BuiltinSoundCatalog.assetExists(context, normalized)) {
            return false
        }
        prefs(context).edit()
            .putString(KEY_ALARM_SOUND_TYPE, TimerSoundType.BUILTIN.name)
            .putString(KEY_ALARM_BUILTIN_PATH, normalized)
            .putString(KEY_ALARM_BUILTIN_NAME, displayName)
            .remove(KEY_CUSTOM_SOUND_URI)
            .remove(KEY_CUSTOM_SOUND_NAME)
            .apply()
        return true
    }

    fun setCustom(context: Context, uri: Uri, displayName: String?) {
        prefs(context).edit()
            .putString(KEY_ALARM_SOUND_TYPE, TimerSoundType.CUSTOM.name)
            .putString(KEY_CUSTOM_SOUND_URI, uri.toString())
            .putString(KEY_CUSTOM_SOUND_NAME, displayName ?: uri.toString())
            .remove(KEY_ALARM_BUILTIN_PATH)
            .remove(KEY_ALARM_BUILTIN_NAME)
            .apply()
    }

    fun clearCustom(context: Context) {
        prefs(context).edit()
            .putString(KEY_ALARM_SOUND_TYPE, TimerSoundType.DEFAULT.name)
            .remove(KEY_ALARM_BUILTIN_PATH)
            .remove(KEY_ALARM_BUILTIN_NAME)
            .remove(KEY_CUSTOM_SOUND_URI)
            .remove(KEY_CUSTOM_SOUND_NAME)
            .apply()
    }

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
                val ok = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { /* test open */ }
                    true
                }.getOrDefault(false)
                if (!ok) {
                    clearCustom(context)
                    false
                } else {
                    true
                }
            }
        }
    }

    fun getActiveSoundDisplayName(context: Context): String? {
        validateOrResetToDefault(context)
        return when (getSoundType(context)) {
            TimerSoundType.DEFAULT -> null
            TimerSoundType.BUILTIN -> {
                val name = getBuiltinName(context)
                if (!name.isNullOrBlank()) name
                else getBuiltinPath(context)?.let { BuiltinSoundCatalog.stripExtension(it.substringAfterLast('/')) }
            }
            TimerSoundType.CUSTOM -> {
                val name = getCustomName(context)
                if (!name.isNullOrBlank()) name
                else getCustomUri(context)?.let { resolveDisplayName(context, it) ?: it.toString() }
            }
        }
    }

    /**
     * Returns a Uri that is currently readable for CUSTOM sound. If the saved Uri isn't readable anymore,
     * this will clear it and return null.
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
     */
    fun persistReadPermission(context: Context, uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    fun persistReadPermission(context: Context, uri: Uri, resultFlags: Int) {
        val takeFlags = resultFlags and
            (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (takeFlags != 0) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, takeFlags)
            }
        } else {
            persistReadPermission(context, uri)
        }
    }

    // ==================== Weekday Alarm Volume (0..100%) ====================

    fun getVolumePercent(context: Context): Int =
        prefs(context).getInt(KEY_ALARM_VOLUME_PERCENT, DEFAULT_VOLUME_PERCENT).coerceIn(0, 100)

    fun setVolumePercent(context: Context, percent: Int) {
        prefs(context).edit()
            .putInt(KEY_ALARM_VOLUME_PERCENT, percent.coerceIn(0, 100))
            .apply()
    }

    fun getVolumeScalar(context: Context): Float =
        (getVolumePercent(context) / 100f).coerceIn(0f, 1f)
}
