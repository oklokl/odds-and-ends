package com.krdonon.microphone.utils

import android.content.Context
import android.os.BatteryManager
import com.krdonon.microphone.data.model.AudioFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LowBatterySaveNotice(
    val fileName: String,
    val batteryPercent: Int,
    val savedAtMs: Long
)

object BatteryProtectionPolicy {

    const val LOW_BATTERY_AUTO_SAVE_THRESHOLD_PERCENT = 5
    const val CRITICAL_STARTED_BELOW_THRESHOLD_PERCENT = 2

    private const val PREFS_NAME = "low_battery_save_notice"
    private const val KEY_FILE_NAME = "file_name"
    private const val KEY_BATTERY_PERCENT = "battery_percent"
    private const val KEY_SAVED_AT_MS = "saved_at_ms"

    private val _activeNotice = MutableStateFlow<LowBatterySaveNotice?>(null)
    val activeNotice: StateFlow<LowBatterySaveNotice?> = _activeNotice.asStateFlow()

    fun calculateBatteryPercent(level: Int, scale: Int): Int {
        if (level < 0 || scale <= 0) return -1
        return ((level * 100) / scale).coerceIn(0, 100)
    }

    fun isChargingStatus(status: Int): Boolean {
        return status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    fun shouldTriggerLowBatteryAutoSave(
        batteryPercent: Int,
        isCharging: Boolean,
        autoSaveEnabled: Boolean,
        startedAtOrBelowThreshold: Boolean
    ): Boolean {
        if (!autoSaveEnabled || isCharging || batteryPercent < 0) return false
        return if (startedAtOrBelowThreshold) {
            batteryPercent <= CRITICAL_STARTED_BELOW_THRESHOLD_PERCENT
        } else {
            batteryPercent <= LOW_BATTERY_AUTO_SAVE_THRESHOLD_PERCENT
        }
    }

    /**
     * 배터리 5% 이하 긴급 자동 저장 시에는 장시간 CPU를 점유하는 MP3 인코딩 대신
     * 이미 기록된 무손실/원본 형식(M4A 또는 WAV)으로 즉시 원자적 저장하여 전원 꺼짐 위험을 최소화한다.
     */
    fun resolveEmergencySaveFormat(configuredFormat: AudioFormat, tempFileExtension: String): AudioFormat {
        return when {
            tempFileExtension.equals("wav", ignoreCase = true) -> AudioFormat.WAV
            configuredFormat == AudioFormat.WAV -> AudioFormat.WAV
            else -> AudioFormat.M4A
        }
    }

    fun loadPersistedNotice(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val fileName = prefs.getString(KEY_FILE_NAME, null)
        val batteryPercent = prefs.getInt(KEY_BATTERY_PERCENT, -1)
        val savedAtMs = prefs.getLong(KEY_SAVED_AT_MS, 0L)
        if (!fileName.isNullOrBlank() && batteryPercent >= 0 && savedAtMs > 0L) {
            _activeNotice.value = LowBatterySaveNotice(
                fileName = fileName,
                batteryPercent = batteryPercent,
                savedAtMs = savedAtMs
            )
        }
    }

    fun saveNotice(context: Context, fileName: String, batteryPercent: Int) {
        val now = System.currentTimeMillis()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_FILE_NAME, fileName)
            .putInt(KEY_BATTERY_PERCENT, batteryPercent)
            .putLong(KEY_SAVED_AT_MS, now)
            .apply()
        _activeNotice.value = LowBatterySaveNotice(
            fileName = fileName,
            batteryPercent = batteryPercent,
            savedAtMs = now
        )
    }

    fun dismissNotice(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        _activeNotice.value = null
    }
}
