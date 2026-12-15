package com.krdonon.timer

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import com.krdonon.timer.alarm.PreAlarmPlaybackManager
import com.krdonon.timer.alarm.PreAlarmScheduler
import com.krdonon.timer.alarmclock.AlarmScheduler
import com.krdonon.timer.alarmclock.AlarmStore
import org.json.JSONArray
import kotlin.math.abs

/**
 * Reconciles persisted elapsedRealtime-based timer and stopwatch states across device reboots
 * without using BOOT_COMPLETED → Foreground Service (compliant with Android 15+ policies).
 *
 * When a device reboots, [SystemClock.elapsedRealtime] resets to 0 while persisted SharedPreferences
 * values remain from the previous boot. Without rebasing against wall-clock timestamps, subtracting
 * the new uptime from an old `endElapsed` value produces huge phantom remaining times (e.g. 287h+).
 */
object ClockPersistReconciler {

    const val PERSIST_PREFS = "clock_persist_prefs"
    const val SYNC_PREFS = "clock_sync_prefs"

    const val KEY_SAVED_BOOT_COUNT = "saved_boot_count"
    const val KEY_SAVED_ELAPSED_AT_PERSIST = "saved_elapsed_at_persist"
    const val KEY_ALARM_RESCHEDULE_BOOT_COUNT = "alarm_reschedule_boot_count"
    const val KEY_REBOOT_EXPIRED_EXTRA_IDS = "reboot_expired_extra_ids"

    const val KEY_STOPWATCH_START_WALL = "stopwatch_start_wall"
    const val KEY_STOPWATCH2_START_WALL = "stopwatch2_start_wall"

    private const val KEY_TIMER_END_ELAPSED = "timer_end_elapsed"
    private const val KEY_TIMER_END_WALL = "timer_end_wall"
    private const val KEY_TIMER_USE_WALL_CLOCK = "timer_use_wall_clock"
    private const val KEY_TIMER_PAUSED = "timer_paused"
    private const val KEY_TIMER_PAUSED_REMAIN = "timer_paused_remain"
    private const val KEY_TIMER_TOTAL_DURATION = "timer_total_duration"
    private const val KEY_TIMER_LABEL = "timer_label"
    private const val KEY_TIMER_SESSION_ID = "timer_session_id"

    private const val KEY_STOPWATCH_BASE = "stopwatch_base"
    private const val KEY_STOPWATCH_RUNNING = "stopwatch_running"
    private const val KEY_STOPWATCH_ACCUMULATED = "stopwatch_accumulated"

    private const val KEY_STOPWATCH2_BASE = "stopwatch2_base"
    private const val KEY_STOPWATCH2_RUNNING = "stopwatch2_running"
    private const val KEY_STOPWATCH2_ACCUMULATED = "stopwatch2_accumulated"

    private const val KEY_EXTRA_TIMERS_JSON = "extra_timers_json"

    private const val KEY_LAST_SYNC_STATE = "key_state"
    private const val KEY_LAST_SYNC_REMAIN = "key_remain_ms"
    private const val KEY_LAST_SYNC_SESSION_ID = "key_session_id"

    private const val STATE_RUNNING = "RUNNING"
    private const val STATE_FINISHED = "FINISHED"

    private const val LEGACY_CLOCK_DRIFT_TOLERANCE_MS = 60_000L

    @Volatile
    private var reconciledInThisProcess = false

    fun getBootCount(context: Context): Int = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1)

    fun stampBootMarker(context: Context, editor: SharedPreferences.Editor) {
        editor.putInt(KEY_SAVED_BOOT_COUNT, getBootCount(context))
        editor.putLong(KEY_SAVED_ELAPSED_AT_PERSIST, SystemClock.elapsedRealtime())
    }

    internal fun detectReboot(
        savedBootCount: Int,
        currentBootCount: Int,
        savedElapsedAtPersist: Long,
        currentElapsed: Long,
    ): Boolean {
        if (currentBootCount > 0 && savedBootCount > 0 && currentBootCount != savedBootCount) {
            return true
        }
        if (savedElapsedAtPersist > 0L && currentElapsed < savedElapsedAtPersist) {
            return true
        }
        return false
    }

    internal fun isElapsedTimelineStale(
        savedEndElapsed: Long,
        savedEndWall: Long,
        savedTotalDuration: Long,
        currentElapsed: Long,
        currentWall: Long,
        rebooted: Boolean,
        hasBootMarker: Boolean,
    ): Boolean {
        if (savedEndElapsed <= 0L) return false
        if (rebooted) return true
        val elapsedRemain = savedEndElapsed - currentElapsed
        if (!hasBootMarker) {
            if (savedEndWall > 0L) {
                val wallRemain = savedEndWall - currentWall
                if (abs(elapsedRemain - wallRemain) > LEGACY_CLOCK_DRIFT_TOLERANCE_MS) {
                    return true
                }
            } else if (savedTotalDuration > 0L && elapsedRemain > savedTotalDuration + LEGACY_CLOCK_DRIFT_TOLERANCE_MS) {
                return true
            }
        }
        if (savedTotalDuration > 0L && elapsedRemain > savedTotalDuration + 86_400_000L) {
            return true
        }
        return false
    }

    internal fun reconcileCountdownEndElapsed(
        endAtWall: Long,
        currentElapsed: Long,
        currentWall: Long,
    ): Long? {
        if (endAtWall <= 0L) return null
        val wallRemain = endAtWall - currentWall
        return if (wallRemain > 0L) currentElapsed + wallRemain else null
    }

    internal fun reconcileStopwatchBase(
        startWall: Long,
        currentElapsed: Long,
        currentWall: Long,
    ): Long? {
        if (startWall <= 0L) return null
        val elapsedAcrossReboot = (currentWall - startWall).coerceAtLeast(0L)
        return currentElapsed - elapsedAcrossReboot
    }

    @Synchronized
    fun reconcileIfRebooted(context: Context) {
        if (reconciledInThisProcess) return
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PERSIST_PREFS, Context.MODE_PRIVATE)
        val syncPrefs = appCtx.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)

        val currentBootCount = getBootCount(appCtx)
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()

        val savedBootCount = prefs.getInt(KEY_SAVED_BOOT_COUNT, -1)
        val savedElapsedAtPersist = prefs.getLong(KEY_SAVED_ELAPSED_AT_PERSIST, -1L)
        val hasBootMarker = savedBootCount > 0 || savedElapsedAtPersist > 0L
        val rebooted = detectReboot(savedBootCount, currentBootCount, savedElapsedAtPersist, nowElapsed)

        val editor = prefs.edit()
        var persistChanged = false

        // 1. Main Timer reconciliation
        val mainPaused = prefs.getBoolean(KEY_TIMER_PAUSED, false)
        val mainEndElapsed = prefs.getLong(KEY_TIMER_END_ELAPSED, 0L)
        val mainEndWall = prefs.getLong(KEY_TIMER_END_WALL, 0L)
        val mainTotalDuration = prefs.getLong(KEY_TIMER_TOTAL_DURATION, 0L)
        val mainSessionId = prefs.getLong(KEY_TIMER_SESSION_ID, 0L)

        if (!mainPaused && mainEndElapsed > 0L &&
            isElapsedTimelineStale(
                savedEndElapsed = mainEndElapsed,
                savedEndWall = mainEndWall,
                savedTotalDuration = mainTotalDuration,
                currentElapsed = nowElapsed,
                currentWall = nowWall,
                rebooted = rebooted,
                hasBootMarker = hasBootMarker,
            )
        ) {
            persistChanged = true
            val rebasedEndElapsed = reconcileCountdownEndElapsed(mainEndWall, nowElapsed, nowWall)
            if (rebasedEndElapsed != null) {
                val wallRemain = (mainEndWall - nowWall).coerceAtLeast(0L)
                editor.putLong(KEY_TIMER_END_ELAPSED, rebasedEndElapsed)
                syncPrefs.edit()
                    .putString(KEY_LAST_SYNC_STATE, STATE_RUNNING)
                    .putLong(KEY_LAST_SYNC_REMAIN, wallRemain)
                    .putLong(KEY_LAST_SYNC_SESSION_ID, mainSessionId)
                    .commit()
                AppLog.i(appCtx, "RebootReconciler", "Main timer rebased after reboot: remainMs=$wallRemain")
            } else {
                editor.remove(KEY_TIMER_END_ELAPSED)
                    .remove(KEY_TIMER_END_WALL)
                    .remove(KEY_TIMER_USE_WALL_CLOCK)
                    .remove(KEY_TIMER_PAUSED)
                    .remove(KEY_TIMER_PAUSED_REMAIN)
                    .remove(KEY_TIMER_TOTAL_DURATION)
                    .remove(KEY_TIMER_LABEL)
                    .remove(KEY_TIMER_SESSION_ID)
                PreAlarmScheduler.cancel(appCtx, PreAlarmScheduler.KEY_MAIN)
                PreAlarmScheduler.clearFiredState(appCtx, PreAlarmScheduler.KEY_MAIN)
                PreAlarmPlaybackManager.cancelNotification(appCtx, PreAlarmScheduler.KEY_MAIN)
                syncPrefs.edit()
                    .putString(KEY_LAST_SYNC_STATE, STATE_FINISHED)
                    .putLong(KEY_LAST_SYNC_REMAIN, 0L)
                    .putLong(KEY_LAST_SYNC_SESSION_ID, mainSessionId)
                    .commit()
                AppLog.i(appCtx, "RebootReconciler", "Main timer expired during reboot; reset")
            }
        }

        // 2. Extra Timers reconciliation
        val extrasJson = prefs.getString(KEY_EXTRA_TIMERS_JSON, null)
        if (!extrasJson.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(extrasJson)
                val outArr = JSONArray()
                val expiredIds = mutableSetOf<String>()
                var extrasChanged = false

                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.optString("id")
                    val isPaused = obj.optBoolean("isPaused", false)
                    val pausedRemain = obj.optLong("pausedRemainingMs", 0L)
                    val endElapsed = obj.optLong("endElapsed", 0L)
                    val endAtWall = obj.optLong("endAtWall", 0L)
                    val totalDuration = obj.optLong("durationMs", 0L)

                    if (isPaused && pausedRemain > 0L) {
                        outArr.put(obj)
                    } else if (!isPaused && (endElapsed > 0L || endAtWall > 0L) &&
                        isElapsedTimelineStale(
                            savedEndElapsed = endElapsed,
                            savedEndWall = endAtWall,
                            savedTotalDuration = totalDuration,
                            currentElapsed = nowElapsed,
                            currentWall = nowWall,
                            rebooted = rebooted,
                            hasBootMarker = hasBootMarker,
                        )
                    ) {
                        extrasChanged = true
                        val rebased = reconcileCountdownEndElapsed(endAtWall, nowElapsed, nowWall)
                        if (rebased != null) {
                            obj.put("endElapsed", rebased)
                            outArr.put(obj)
                            AppLog.i(appCtx, "RebootReconciler", "Extra timer rebased after reboot: id=$id remainMs=${endAtWall - nowWall}")
                        } else {
                            if (id.isNotBlank()) {
                                expiredIds.add(id)
                                val extraKey = PreAlarmScheduler.extraKey(id)
                                PreAlarmScheduler.cancel(appCtx, extraKey)
                                PreAlarmScheduler.clearFiredState(appCtx, extraKey)
                                PreAlarmPlaybackManager.cancelNotification(appCtx, extraKey)
                            }
                            AppLog.i(appCtx, "RebootReconciler", "Extra timer expired during reboot: id=$id")
                        }
                    } else {
                        outArr.put(obj)
                    }
                }

                if (extrasChanged) {
                    persistChanged = true
                    if (outArr.length() == 0) {
                        editor.remove(KEY_EXTRA_TIMERS_JSON)
                    } else {
                        editor.putString(KEY_EXTRA_TIMERS_JSON, outArr.toString())
                    }
                    if (expiredIds.isNotEmpty()) {
                        val prevExpired = prefs.getStringSet(KEY_REBOOT_EXPIRED_EXTRA_IDS, emptySet()) ?: emptySet()
                        editor.putStringSet(KEY_REBOOT_EXPIRED_EXTRA_IDS, HashSet(prevExpired + expiredIds))
                    }
                }
            }.onFailure { e ->
                AppLog.e(appCtx, "RebootReconciler", "Failed to reconcile extra timers", e)
            }
        }

        // 3. Stopwatch 1 reconciliation
        val swRunning = prefs.getBoolean(KEY_STOPWATCH_RUNNING, false)
        val swBase = prefs.getLong(KEY_STOPWATCH_BASE, 0L)
        val swStartWall = prefs.getLong(KEY_STOPWATCH_START_WALL, 0L)
        if (swRunning && (rebooted || swBase > nowElapsed || (swBase == 0L && swStartWall == 0L))) {
            persistChanged = true
            val rebasedBase = reconcileStopwatchBase(swStartWall, nowElapsed, nowWall)
            if (rebasedBase != null) {
                editor.putLong(KEY_STOPWATCH_BASE, rebasedBase)
                    .putLong(KEY_STOPWATCH_ACCUMULATED, 0L)
                AppLog.i(appCtx, "RebootReconciler", "Stopwatch1 rebased after reboot: elapsedMs=${(nowWall - swStartWall).coerceAtLeast(0L)}")
            } else {
                editor.remove(KEY_STOPWATCH_BASE)
                    .remove(KEY_STOPWATCH_RUNNING)
                    .remove(KEY_STOPWATCH_ACCUMULATED)
                    .remove(KEY_STOPWATCH_START_WALL)
                AppLog.i(appCtx, "RebootReconciler", "Stopwatch1 cleared after reboot (no wall anchor)")
            }
        }

        // 4. Stopwatch 2 reconciliation
        val sw2Running = prefs.getBoolean(KEY_STOPWATCH2_RUNNING, false)
        val sw2Base = prefs.getLong(KEY_STOPWATCH2_BASE, 0L)
        val sw2StartWall = prefs.getLong(KEY_STOPWATCH2_START_WALL, 0L)
        if (sw2Running && (rebooted || sw2Base > nowElapsed || (sw2Base == 0L && sw2StartWall == 0L))) {
            persistChanged = true
            val rebasedBase = reconcileStopwatchBase(sw2StartWall, nowElapsed, nowWall)
            if (rebasedBase != null) {
                editor.putLong(KEY_STOPWATCH2_BASE, rebasedBase)
                    .putLong(KEY_STOPWATCH2_ACCUMULATED, 0L)
                AppLog.i(appCtx, "RebootReconciler", "Stopwatch2 rebased after reboot: elapsedMs=${(nowWall - sw2StartWall).coerceAtLeast(0L)}")
            } else {
                editor.remove(KEY_STOPWATCH2_BASE)
                    .remove(KEY_STOPWATCH2_RUNNING)
                    .remove(KEY_STOPWATCH2_ACCUMULATED)
                    .remove(KEY_STOPWATCH2_START_WALL)
                AppLog.i(appCtx, "RebootReconciler", "Stopwatch2 cleared after reboot (no wall anchor)")
            }
        }

        // 5. Reschedule enabled weekday alarms once per boot (AlarmManager is cleared on reboot)
        val lastAlarmBootCount = prefs.getInt(KEY_ALARM_RESCHEDULE_BOOT_COUNT, -1)
        val shouldRescheduleAlarms = rebooted || (currentBootCount > 0 && lastAlarmBootCount != currentBootCount)
        if (shouldRescheduleAlarms) {
            runCatching {
                val enabledAlarms = AlarmStore(appCtx).getAll().filter { it.enabled }
                enabledAlarms.forEach { item ->
                    AlarmScheduler.scheduleNext(appCtx, item)
                }
                if (enabledAlarms.isNotEmpty()) {
                    AppLog.i(appCtx, "RebootReconciler", "Rescheduled ${enabledAlarms.size} weekday alarm(s) for boot=$currentBootCount")
                }
            }.onFailure { e ->
                AppLog.e(appCtx, "RebootReconciler", "Failed to reschedule weekday alarms", e)
            }
            if (currentBootCount > 0) {
                editor.putInt(KEY_ALARM_RESCHEDULE_BOOT_COUNT, currentBootCount)
                persistChanged = true
            }
        }

        // Update boot marker so subsequent checks in this boot session know the baseline
        if (rebooted || !hasBootMarker || persistChanged) {
            editor.putInt(KEY_SAVED_BOOT_COUNT, currentBootCount)
            editor.putLong(KEY_SAVED_ELAPSED_AT_PERSIST, nowElapsed)
            editor.commit()
        }

        reconciledInThisProcess = true
    }

    @Synchronized
    fun consumeRebootExpiredExtraIds(context: Context): Set<String> {
        val prefs = context.applicationContext.getSharedPreferences(PERSIST_PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getStringSet(KEY_REBOOT_EXPIRED_EXTRA_IDS, null) ?: return emptySet()
        val copy = HashSet(raw)
        prefs.edit().remove(KEY_REBOOT_EXPIRED_EXTRA_IDS).apply()
        return copy
    }
}
