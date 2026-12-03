package com.krdonon.timer.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.krdonon.timer.AppLog
import com.krdonon.timer.MainActivity

/**
 * Schedules "remind again in N minutes" (5 / 20 / 30 / 40 min) alarms
 * triggered from the timer completion screen ([AlarmActivity]).
 *
 * Uses a dedicated action ([AlarmReceiver.ACTION_TIMER_SNOOZE]) so it never
 * interferes with active main/extra timers in ClockService or weekday alarms.
 */
object TimerSnoozeScheduler {
    private const val REQUEST_CODE_BASE = 890_000

    fun schedule(context: Context, minutes: Int, label: String): Long {
        val appCtx = context.applicationContext
        val safeMinutes = minutes.coerceAtLeast(1)
        val triggerAtMillis = System.currentTimeMillis() + safeMinutes * 60_000L

        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = buildPendingIntent(appCtx, label)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val showIntent = Intent(appCtx, MainActivity::class.java).apply {
                action = MainActivity.ACTION_OPEN_TIMER
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val showPi = PendingIntent.getActivity(
                appCtx,
                0,
                showIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAtMillis, showPi), pi)
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        }

        AppLog.i(
            appCtx,
            "TimerSnoozeScheduler",
            "scheduled snooze +${safeMinutes}m triggerAt=$triggerAtMillis label=$label"
        )
        return triggerAtMillis
    }

    fun cancel(context: Context, label: String) {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = buildPendingIntent(appCtx, label)
        runCatching {
            am.cancel(pi)
            pi.cancel()
        }
    }

    private fun buildPendingIntent(context: Context, label: String): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_TIMER_SNOOZE
            data = Uri.parse("timer://timersnooze/${Uri.encode(label)}")
            putExtra(AlarmService.EXTRA_LABEL, label)
        }
        val requestCode = REQUEST_CODE_BASE + ((label.hashCode() and 0x7fffffff) % 10_000)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
