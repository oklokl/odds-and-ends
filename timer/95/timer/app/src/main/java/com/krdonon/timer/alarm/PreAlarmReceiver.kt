package com.krdonon.timer.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.krdonon.timer.AppLanguagePrefs
import com.krdonon.timer.AppLog
import com.krdonon.timer.ClockService
import com.krdonon.timer.R
import org.json.JSONArray

/**
 * Receives exact/allow-while-idle pre-alarm broadcasts for main and extra timers.
 * Validates persisted timer session state so cancelled, paused, duplicate, or
 * post-completion pre-alarms are never played.
 */
class PreAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != PreAlarmScheduler.ACTION_PRE_ALARM_TRIGGER) return

        val appCtx = context.applicationContext
        val timerKey = intent.getStringExtra(PreAlarmScheduler.EXTRA_TIMER_KEY) ?: return
        val sessionId = intent.getLongExtra(PreAlarmScheduler.EXTRA_SESSION_ID, 0L)
        val endAtWallExtra = intent.getLongExtra(PreAlarmScheduler.EXTRA_END_AT_WALL, 0L)
        val leadMsExtra = intent.getLongExtra(PreAlarmScheduler.EXTRA_LEAD_MS, 0L)
        val labelExtra = intent.getStringExtra(PreAlarmScheduler.EXTRA_LABEL).orEmpty()

        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wl = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "timer:pre_alarm_receiver")?.apply {
            setReferenceCounted(false)
            runCatching { acquire(15_000L) }
        }

        try {
            if (!TimerAlarmPrefs.isPreAlarmEnabled(appCtx)) {
                AppLog.d(appCtx, "PreAlarmReceiver", "Ignored pre-alarm (disabled) key=$timerKey")
                return
            }

            if (PreAlarmScheduler.hasFiredForSession(appCtx, timerKey, sessionId)) {
                AppLog.d(appCtx, "PreAlarmReceiver", "Ignored duplicate pre-alarm key=$timerKey session=$sessionId")
                return
            }

            val now = System.currentTimeMillis()
            val activeLeadMs = TimerAlarmPrefs.getActivePreAlarmLeadMs(appCtx)
                .takeIf { it > 0L } ?: leadMsExtra

            val validation = validateAgainstPersistedState(
                appCtx = appCtx,
                timerKey = timerKey,
                expectedSessionId = sessionId,
                fallbackEndAtWall = endAtWallExtra,
                fallbackLabel = labelExtra,
                activeLeadMs = activeLeadMs,
                now = now,
            )

            if (validation == null) {
                AppLog.d(appCtx, "PreAlarmReceiver", "Ignored invalid/stale/expired pre-alarm key=$timerKey session=$sessionId")
                return
            }

            PreAlarmScheduler.markFiredForSession(appCtx, timerKey, sessionId)

            val remainMs = (validation.endAtWall - now).coerceAtLeast(0L)
            if (remainMs <= 0L) {
                AppLog.d(appCtx, "PreAlarmReceiver", "Timer already ended; skip pre-alarm key=$timerKey")
                return
            }

            PreAlarmPlaybackManager.trigger(
                context = appCtx,
                timerKey = timerKey,
                timerDisplayName = validation.displayName,
                remainingMs = remainMs,
            )
        } finally {
            runCatching {
                if (wl?.isHeld == true) wl.release()
            }
        }
    }

    private data class ValidatedPreAlarm(
        val endAtWall: Long,
        val displayName: String,
    )

    private fun validateAgainstPersistedState(
        appCtx: Context,
        timerKey: String,
        expectedSessionId: Long,
        fallbackEndAtWall: Long,
        fallbackLabel: String,
        activeLeadMs: Long,
        now: Long,
    ): ValidatedPreAlarm? {
        val prefs = appCtx.getSharedPreferences("clock_persist_prefs", Context.MODE_PRIVATE)
        val lCtx = AppLanguagePrefs.wrapContext(appCtx)

        if (timerKey == PreAlarmScheduler.KEY_MAIN) {
            val isPaused = prefs.getBoolean("timer_paused", false)
            val endElapsed = prefs.getLong("timer_end_elapsed", 0L)
            val persistedEndWall = prefs.getLong("timer_end_wall", 0L)
            val persistedSessionId = prefs.getLong("timer_session_id", 0L)
            val totalDuration = prefs.getLong("timer_total_duration", 0L)
            val persistedLabel = prefs.getString("timer_label", "") ?: ""

            if (isPaused || endElapsed <= 0L) return null
            if (expectedSessionId > 0L && persistedSessionId > 0L && expectedSessionId != persistedSessionId) {
                return null
            }
            if (totalDuration > 0L && activeLeadMs > 0L && totalDuration <= activeLeadMs) {
                return null
            }

            val endAt = if (persistedEndWall > 0L) persistedEndWall else fallbackEndAtWall
            if (endAt <= now) return null

            val resolvedName = when {
                fallbackLabel.isNotBlank() -> fallbackLabel
                persistedLabel.isNotBlank() -> ClockService.formatNotificationTimerTitle(
                    lCtx,
                    persistedLabel,
                    defaultFallback = lCtx.getString(R.string.main_timer_default)
                )
                else -> lCtx.getString(R.string.main_timer_default)
            }
            return ValidatedPreAlarm(endAt, resolvedName)
        }

        if (PreAlarmScheduler.isExtraKey(timerKey)) {
            val extraId = PreAlarmScheduler.extractExtraId(timerKey)
            val raw = prefs.getString("extra_timers_json", null) ?: return null
            val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return null
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                if (obj.optString("id") != extraId) continue

                val isPaused = obj.optBoolean("isPaused", false)
                if (isPaused) return null

                val persistedSessionId = obj.optLong("runSessionId", 0L)
                if (expectedSessionId > 0L && persistedSessionId > 0L && expectedSessionId != persistedSessionId) {
                    return null
                }

                val totalDuration = obj.optLong("durationMs", 0L)
                if (totalDuration > 0L && activeLeadMs > 0L && totalDuration <= activeLeadMs) {
                    return null
                }

                val endAt = obj.optLong("endAtWall", 0L).takeIf { it > 0L } ?: fallbackEndAtWall
                if (endAt <= now) return null

                val rawLabel = obj.optString("label", "").ifBlank { fallbackLabel }
                val displayName = ClockService.formatNotificationTimerTitle(
                    lCtx,
                    rawLabel,
                    defaultFallback = lCtx.getString(R.string.extra_timer_section_title)
                )
                return ValidatedPreAlarm(endAt, displayName)
            }
        }
        return null
    }
}
