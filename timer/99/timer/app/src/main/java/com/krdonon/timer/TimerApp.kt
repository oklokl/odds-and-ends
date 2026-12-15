package com.krdonon.timer

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentCallbacks2
import android.os.Build

class TimerApp : Application() {
    companion object {
        @Volatile
        private var pendingRingingRedirect: Boolean = false

        @Volatile
        private var suppressNextBackgroundTransition: Boolean = false

        fun suppressNextForegroundRedirect() {
            suppressNextBackgroundTransition = true
            pendingRingingRedirect = false
        }

        fun markLauncherReentry() {
            if (!suppressNextBackgroundTransition) {
                pendingRingingRedirect = true
            }
        }

        fun clearPendingRingingRedirect() {
            pendingRingingRedirect = false
        }

        fun consumePendingRingingRedirect(): Boolean {
            val pending = pendingRingingRedirect
            pendingRingingRedirect = false
            return pending
        }
    }

    private var startedActivityCount = 0

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguagePrefs.wrapContext(base, forceFontScaleOne = false))
    }

    override fun onCreate() {
        super.onCreate()
        AppLanguagePrefs.syncDefaultLocale(this)
        // 새 프로세스 시작 시 이전 비정상 종료로 남은 ringing 플래그 초기화
        runCatching {
            getSharedPreferences(com.krdonon.timer.alarm.AlarmService.PREFS, MODE_PRIVATE).edit()
                .putBoolean(com.krdonon.timer.alarm.AlarmService.KEY_RINGING, false)
                .remove(com.krdonon.timer.alarm.AlarmService.KEY_RINGING_LABEL)
                .remove(com.krdonon.timer.alarm.AlarmService.KEY_RINGING_AT_WALL)
                .remove(com.krdonon.timer.alarm.AlarmService.KEY_RINGING_SOURCE_TYPE)
                .remove(com.krdonon.timer.alarm.AlarmService.KEY_RINGING_SOURCE_ID)
                .remove(com.krdonon.timer.alarm.AlarmService.KEY_RINGING_SOURCE_RAW_LABEL)
                .remove(com.krdonon.timer.alarm.AlarmService.KEY_RINGING_SOURCE_LOCKED)
                .apply()
        }
        installCrashLogger()
        createNotificationChannels()
        AppLog.startNewSession(this)
        ClockPersistReconciler.reconcileIfRebooted(this)
        MemoryDiagnostics.logPreviousMemoryLimiterExit(this)
        AppLog.onAppMovedToForeground(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                val wasInBackground = startedActivityCount == 0
                startedActivityCount += 1

                if (activity is com.krdonon.timer.alarm.AlarmActivity ||
                    activity is com.krdonon.timer.alarm.AlarmAgainActivity
                ) {
                    pendingRingingRedirect = false
                    suppressNextBackgroundTransition = false
                    if (wasInBackground) {
                        AppLog.onAppMovedToForeground(this@TimerApp)
                    }
                    return
                }

                if (wasInBackground) {
                    AppLog.onAppMovedToForeground(this@TimerApp)
                    if (suppressNextBackgroundTransition) {
                        suppressNextBackgroundTransition = false
                    } else if (activity is MainActivity) {
                        pendingRingingRedirect = true
                    }
                }
            }

            override fun onActivityStopped(activity: Activity) {
                if (activity.isChangingConfigurations) return
                startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                if (startedActivityCount == 0) {
                    AppLog.onAppMovedToBackground(this@TimerApp)
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        AppLog.i(this, "TimerApp", "application started")
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)

        // UI가 숨겨졌거나 실행 중 메모리 압박이 커졌을 때 재생성 가능한 상태를 해제한다.
        // 메인 타이머/알람의 실제 동작 상태는 SharedPreferences/Service에 있으므로 건드리지 않는다.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            AppLog.releaseTransientMemory()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        AppLog.releaseTransientMemory()
    }

    private fun installCrashLogger() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            AppLog.e(this, "Uncaught", "uncaught exception on ${thread.name}", throwable)
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return

            // ⏱ 스톱워치 알림 채널 (ClockService와 동일 ID 유지)
            val stopwatchChannel = NotificationChannel(
                "stopwatch_channel",
                getString(R.string.channel_stopwatch_progress),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.channel_stopwatch_desc)
                setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }

            nm.createNotificationChannel(stopwatchChannel)
        }
    }
}
