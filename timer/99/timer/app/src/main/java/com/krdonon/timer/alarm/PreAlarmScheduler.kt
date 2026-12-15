package com.krdonon.timer.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.krdonon.timer.AppLog
import org.json.JSONArray

/**
 * Manages scheduling, cancellation, and per-run deduplication of timer pre-alarms
 * for both the main timer and independent extra timers.
 */
object PreAlarmScheduler {

    const val KEY_MAIN = "MAIN"
    private const val EXTRA_PREFIX = "EXTRA:"

    const val ACTION_PRE_ALARM_TRIGGER = "com.krdonon.timer.alarm.ACTION_PRE_ALARM"
    const val EXTRA_TIMER_KEY = "extra_pre_alarm_timer_key"
    const val EXTRA_SESSION_ID = "extra_pre_alarm_session_id"
    const val EXTRA_END_AT_WALL = "extra_pre_alarm_end_at_wall"
    const val EXTRA_LEAD_MS = "extra_pre_alarm_lead_ms"
    const val EXTRA_LABEL = "extra_pre_alarm_label"

    private const val STATE_PREFS = "pre_alarm_state_prefs"
    private const val KEY_FIRED_PREFIX = "fired_session_"
    private const val MAIN_REQUEST_CODE = 90_001
    private const val EXTRA_REQUEST_BASE = 91_000

    fun extraKey(id: String): String = "$EXTRA_PREFIX$id"

    fun isExtraKey(timerKey: String): Boolean = timerKey.startsWith(EXTRA_PREFIX)

    fun extractExtraId(timerKey: String): String = timerKey.removePrefix(EXTRA_PREFIX)

    private fun statePrefs(context: Context) =
        context.applicationContext.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)

    fun hasFiredForSession(context: Context, timerKey: String, sessionId: Long): Boolean {
        if (sessionId <= 0L) return false
        return statePrefs(context).getLong("$KEY_FIRED_PREFIX$timerKey", 0L) == sessionId
    }

    fun markFiredForSession(context: Context, timerKey: String, sessionId: Long) {
        if (sessionId <= 0L) return
        statePrefs(context).edit()
            .putLong("$KEY_FIRED_PREFIX$timerKey", sessionId)
            .commit()
    }

    fun clearFiredState(context: Context, timerKey: String) {
        statePrefs(context).edit()
            .remove("$KEY_FIRED_PREFIX$timerKey")
            .apply()
    }

    private fun requestCodeFor(timerKey: String): Int {
        return if (timerKey == KEY_MAIN) {
            MAIN_REQUEST_CODE
        } else {
            EXTRA_REQUEST_BASE + ((extractExtraId(timerKey).hashCode() and 0x7fffffff) % 10_000)
        }
    }

    private fun buildPendingIntent(
        context: Context,
        timerKey: String,
        sessionId: Long = 0L,
        label: String = "",
        endAtWall: Long = 0L,
        leadMs: Long = 0L,
    ): PendingIntent {
        val intent = Intent(context.applicationContext, PreAlarmReceiver::class.java).apply {
            action = ACTION_PRE_ALARM_TRIGGER
            data = Uri.parse("timer://prealarm/${Uri.encode(timerKey)}")
            putExtra(EXTRA_TIMER_KEY, timerKey)
            putExtra(EXTRA_SESSION_ID, sessionId)
            putExtra(EXTRA_END_AT_WALL, endAtWall)
            putExtra(EXTRA_LEAD_MS, leadMs)
            putExtra(EXTRA_LABEL, label)
        }
        return PendingIntent.getBroadcast(
            context.applicationContext,
            requestCodeFor(timerKey),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun scheduleIfEligible(
        context: Context,
        timerKey: String,
        sessionId: Long,
        label: String,
        totalDurationMs: Long,
        endAtWall: Long,
        nowWall: Long = System.currentTimeMillis(),
    ) {
        val appCtx = context.applicationContext
        cancel(appCtx, timerKey)

        val leadMs = TimerAlarmPrefs.getActivePreAlarmLeadMs(appCtx)
        if (leadMs <= 0L) return
        if (totalDurationMs <= leadMs) {
            AppLog.d(appCtx, "PreAlarm", "Skip pre-alarm (total=$totalDurationMs <= lead=$leadMs) key=$timerKey")
            return
        }
        if (sessionId <= 0L || endAtWall <= nowWall) return
        if (hasFiredForSession(appCtx, timerKey, sessionId)) {
            AppLog.d(appCtx, "PreAlarm", "Skip pre-alarm (already fired for session=$sessionId) key=$timerKey")
            return
        }

        val triggerAtWall = endAtWall - leadMs
        if (triggerAtWall <= nowWall) {
            AppLog.d(appCtx, "PreAlarm", "Skip pre-alarm (trigger point already passed) key=$timerKey")
            return
        }

        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = buildPendingIntent(
            context = appCtx,
            timerKey = timerKey,
            sessionId = sessionId,
            label = label,
            endAtWall = endAtWall,
            leadMs = leadMs,
        )

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtWall, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtWall, pi)
                }
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtWall, pi)
            }
            AppLog.d(
                appCtx,
                "PreAlarm",
                "Scheduled pre-alarm key=$timerKey session=$sessionId leadMs=$leadMs triggerAt=$triggerAtWall endAt=$endAtWall"
            )
        } catch (_: SecurityException) {
            am.set(AlarmManager.RTC_WAKEUP, triggerAtWall, pi)
        }
    }

    fun cancel(context: Context, timerKey: String) {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = buildPendingIntent(appCtx, timerKey)
        runCatching {
            am.cancel(pi)
            pi.cancel()
        }
    }

    fun cancelAllActive(context: Context) {
        val appCtx = context.applicationContext
        cancel(appCtx, KEY_MAIN)
        val persistPrefs = appCtx.getSharedPreferences("clock_persist_prefs", Context.MODE_PRIVATE)
        val raw = persistPrefs.getString("extra_timers_json", null)
        if (!raw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val id = arr.getJSONObject(i).optString("id")
                    if (id.isNotBlank()) cancel(appCtx, extraKey(id))
                }
            }
        }
    }
}
