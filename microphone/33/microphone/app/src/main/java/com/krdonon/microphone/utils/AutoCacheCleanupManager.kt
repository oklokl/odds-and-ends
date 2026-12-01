package com.krdonon.microphone.utils

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import com.krdonon.microphone.data.repository.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

/**
 * 앱 미사용(40분) 시 일반 임시 캐시만 단 한 번 안전하게 정리하는 경량 관리자.
 * - 백그라운드 서비스, WakeLock, 정확한 알람 권한을 사용하지 않는다.
 * - 40분마다 반복 검사하지 않고, 미사용 전환 시 단발성 대기 후 1회만 정리한다.
 * - 앱이 종료되어 정리하지 못한 경우 다음 실행 시 경과 시간을 확인하여 1회 정리한다.
 * - 녹음/재생/변환/저장/복사/이동 작업 중에는 정리를 보류한다.
 */
object AutoCacheCleanupManager {

    private const val TAG = "AutoCacheCleanupManager"
    private const val PREFS_NAME = "cache_cleanup_state"
    private const val KEY_LAST_ACTIVE_AT_MS = "last_active_at_ms"
    private const val KEY_CLEANED_FOR_CURRENT_IDLE = "cleaned_for_current_idle"

    const val IDLE_TIMEOUT_MS = 40L * 60L * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startedActivities = AtomicInteger(0)
    private val stateLock = Any()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var initialized = false

    @Volatile
    private var lastInteractionWallMs: Long = 0L

    private var idleCleanupJob: Job? = null

    private val _cacheCleanedVersion = MutableStateFlow(0)
    val cacheCleanedVersion: StateFlow<Int> = _cacheCleanedVersion.asStateFlow()

    fun init(application: Application) {
        if (initialized) return
        synchronized(stateLock) {
            if (initialized) return
            initialized = true
            val context = application.applicationContext
            appContext = context

            val prefs = getPrefs(context)
            val prevLastActiveAtMs = prefs.getLong(KEY_LAST_ACTIVE_AT_MS, 0L)
            val prevCleanedForIdle = prefs.getBoolean(KEY_CLEANED_FOR_CURRENT_IDLE, false)
            val startupNow = System.currentTimeMillis()
            lastInteractionWallMs = startupNow

            application.registerActivityLifecycleCallbacks(lifecycleCallbacks)

            scope.launch {
                checkStartupIdleCleanup(
                    context = context,
                    prevLastActiveAtMs = prevLastActiveAtMs,
                    prevCleanedForIdle = prevCleanedForIdle,
                    startupNow = startupNow
                )
            }
        }
    }

    private suspend fun checkStartupIdleCleanup(
        context: Context,
        prevLastActiveAtMs: Long,
        prevCleanedForIdle: Boolean,
        startupNow: Long
    ) {
        try {
            val autoCleanEnabled = isAutoCleanEnabled(context)
            if (autoCleanEnabled &&
                !prevCleanedForIdle &&
                prevLastActiveAtMs > 0L &&
                startupNow >= prevLastActiveAtMs &&
                (startupNow - prevLastActiveAtMs) >= IDLE_TIMEOUT_MS
            ) {
                if (!ActiveFileOperationTracker.isAnyProtectedWorkActive()) {
                    val result = CacheCleaner.cleanGeneralCache(context)
                    if (!result.skippedDueToBusy) {
                        markCleanedForCurrentIdle(context)
                        notifyCacheCleaned()
                        Log.d(TAG, "Performed startup catch-up idle cache cleanup: freed=${result.freedBytes}B")
                    }
                } else {
                    Log.d(TAG, "Deferred startup cache cleanup because a protected operation is active")
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(TAG, "Startup idle cache check failed", e)
        }
    }

    fun onUserInteraction() {
        val now = System.currentTimeMillis()
        lastInteractionWallMs = now
        val context = appContext ?: return
        val prefs = getPrefs(context)
        if (prefs.getBoolean(KEY_CLEANED_FOR_CURRENT_IDLE, false)) {
            synchronized(stateLock) {
                prefs.edit()
                    .putBoolean(KEY_CLEANED_FOR_CURRENT_IDLE, false)
                    .putLong(KEY_LAST_ACTIVE_AT_MS, now)
                    .apply()
                scheduleOneShotCheckIfEligibleLocked(IDLE_TIMEOUT_MS)
            }
        }
    }

    fun onOperationStateChanged() {
        val context = appContext ?: return
        synchronized(stateLock) {
            if (ActiveFileOperationTracker.isAnyProtectedWorkActive()) {
                // 보호 작업 중에는 자동 캐시 정리를 즉시 보류하고 새 미사용 주기를 준비한다.
                idleCleanupJob?.cancel()
                idleCleanupJob = null
                val now = System.currentTimeMillis()
                lastInteractionWallMs = now
                getPrefs(context).edit()
                    .putLong(KEY_LAST_ACTIVE_AT_MS, now)
                    .putBoolean(KEY_CLEANED_FOR_CURRENT_IDLE, false)
                    .apply()
            } else {
                val now = System.currentTimeMillis()
                lastInteractionWallMs = now
                getPrefs(context).edit()
                    .putLong(KEY_LAST_ACTIVE_AT_MS, now)
                    .putBoolean(KEY_CLEANED_FOR_CURRENT_IDLE, false)
                    .apply()
                scheduleOneShotCheckIfEligibleLocked(IDLE_TIMEOUT_MS)
            }
        }
    }

    fun onManualCacheCleaned() {
        val context = appContext ?: return
        synchronized(stateLock) {
            idleCleanupJob?.cancel()
            idleCleanupJob = null
            val now = System.currentTimeMillis()
            lastInteractionWallMs = now
            getPrefs(context).edit()
                .putLong(KEY_LAST_ACTIVE_AT_MS, now)
                .putBoolean(KEY_CLEANED_FOR_CURRENT_IDLE, true)
                .apply()
            notifyCacheCleaned()
        }
    }

    fun onAutoCleanSettingChanged(enabled: Boolean) {
        val context = appContext ?: return
        synchronized(stateLock) {
            idleCleanupJob?.cancel()
            idleCleanupJob = null
            if (enabled) {
                val prefs = getPrefs(context)
                val alreadyCleaned = prefs.getBoolean(KEY_CLEANED_FOR_CURRENT_IDLE, false)
                if (!alreadyCleaned && !ActiveFileOperationTracker.isAnyProtectedWorkActive()) {
                    val lastActive = maxOf(lastInteractionWallMs, prefs.getLong(KEY_LAST_ACTIVE_AT_MS, 0L))
                    val elapsed = (System.currentTimeMillis() - lastActive).coerceAtLeast(0L)
                    val remaining = (IDLE_TIMEOUT_MS - elapsed).coerceAtLeast(0L)
                    scheduleOneShotCheckIfEligibleLocked(remaining)
                }
            }
        }
    }

    private fun onAppForegrounded() {
        val context = appContext ?: return
        synchronized(stateLock) {
            val now = System.currentTimeMillis()
            lastInteractionWallMs = now
            getPrefs(context).edit()
                .putLong(KEY_LAST_ACTIVE_AT_MS, now)
                .putBoolean(KEY_CLEANED_FOR_CURRENT_IDLE, false)
                .apply()
            scheduleOneShotCheckIfEligibleLocked(IDLE_TIMEOUT_MS)
        }
    }

    private fun onAppBackgrounded() {
        val context = appContext ?: return
        synchronized(stateLock) {
            val now = maxOf(System.currentTimeMillis(), lastInteractionWallMs)
            lastInteractionWallMs = now
            val prefs = getPrefs(context)
            val alreadyCleaned = prefs.getBoolean(KEY_CLEANED_FOR_CURRENT_IDLE, false)
            prefs.edit()
                .putLong(KEY_LAST_ACTIVE_AT_MS, now)
                .apply()
            if (!alreadyCleaned && !ActiveFileOperationTracker.isAnyProtectedWorkActive()) {
                scheduleOneShotCheckIfEligibleLocked(IDLE_TIMEOUT_MS)
            }
        }
    }

    private fun scheduleOneShotCheckIfEligibleLocked(delayMs: Long) {
        val context = appContext ?: return
        idleCleanupJob?.cancel()
        idleCleanupJob = scope.launch {
            if (delayMs > 0L) {
                delay(delayMs.milliseconds)
            }
            if (!isActive) return@launch

            if (!isAutoCleanEnabled(context)) return@launch

            val prefs = getPrefs(context)
            if (prefs.getBoolean(KEY_CLEANED_FOR_CURRENT_IDLE, false)) return@launch

            if (ActiveFileOperationTracker.isAnyProtectedWorkActive()) {
                return@launch
            }

            val lastActive = if (startedActivities.get() > 0) {
                lastInteractionWallMs
            } else {
                maxOf(lastInteractionWallMs, prefs.getLong(KEY_LAST_ACTIVE_AT_MS, 0L))
            }
            val elapsed = System.currentTimeMillis() - lastActive
            if (elapsed < IDLE_TIMEOUT_MS) {
                val remaining = (IDLE_TIMEOUT_MS - elapsed).coerceAtLeast(1_000L)
                synchronized(stateLock) {
                    scheduleOneShotCheckIfEligibleLocked(remaining)
                }
                return@launch
            }

            val result = CacheCleaner.cleanGeneralCache(context)
            if (!result.skippedDueToBusy) {
                markCleanedForCurrentIdle(context)
                notifyCacheCleaned()
                Log.d(TAG, "Performed 40-minute idle cache cleanup once: freed=${result.freedBytes}B")
            }
        }
    }

    private suspend fun isAutoCleanEnabled(context: Context): Boolean {
        return try {
            SettingsRepository(context).settingsFlow.first().autoCleanCacheOnIdle
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            true
        }
    }

    private fun markCleanedForCurrentIdle(context: Context) {
        getPrefs(context).edit()
            .putBoolean(KEY_CLEANED_FOR_CURRENT_IDLE, true)
            .apply()
    }

    private fun notifyCacheCleaned() {
        _cacheCleanedVersion.value += 1
    }

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val lifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityStarted(activity: Activity) {
            val prevCount = startedActivities.getAndIncrement()
            if (prevCount == 0) {
                onAppForegrounded()
            }
        }

        override fun onActivityResumed(activity: Activity) {
            lastInteractionWallMs = System.currentTimeMillis()
        }

        override fun onActivityPaused(activity: Activity) {
            val context = appContext ?: return
            getPrefs(context).edit()
                .putLong(KEY_LAST_ACTIVE_AT_MS, maxOf(System.currentTimeMillis(), lastInteractionWallMs))
                .apply()
        }

        override fun onActivityStopped(activity: Activity) {
            val remaining = startedActivities.decrementAndGet().coerceAtLeast(0)
            if (remaining == 0) {
                startedActivities.set(0)
                onAppBackgrounded()
            }
        }

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
