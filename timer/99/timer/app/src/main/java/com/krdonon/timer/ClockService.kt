package com.krdonon.timer

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * 개선된 ClockService: 알림바 버튼 안정성 강화
 * ✅ PendingIntent 고유 requestCode 사용
 * ✅ 상태 변경 시 동기화 강화
 * ✅ 브로드캐스트 전송 안정화
 */
class ClockService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // ✅ 서비스 인텐트(액션) 처리 직렬화: 기존처럼 "처리 중이면 스킵"(drop)하면
    // MAIN_TIMER_ALARM_FIRED 같은 중요한 종료 통지가 유실되어 알림이 음수로 남는
    // 간헐적 현상이 발생할 수 있음. Mutex로 순차 처리하여 유실을 방지한다.
    private val actionMutex = Mutex()

    // ===== 메인 타이머 =====
    private var timerJob: Job? = null
    private var timerEndElapsed: Long = 0L
    // 🔹 wall-clock(epoch millis) 기준 종료 시각 (알림/화면에 "오후 3:12" 같은 표기용)
    //    + AlarmManager(RTC) 기반 정확 알람 매칭 검증용
    private var timerEndAtWall: Long = 0L
    // 정시(targetAt) 타이머는 wall-clock 기준으로 만료를 판단해야 정시보다 일찍 울리지 않는다.
    private var timerUsesWallClockDeadline: Boolean = false
    private var isTimerPaused: Boolean = false
    private var pausedRemainingMs: Long = 0L

    // 🔹 표시용: 시작 시 설정된 전체 기간(알림에 '30분 / 오후 3:12' 표시용)
    private var timerTotalDurationMs: Long = 0L
    private var timerLabel: String = ""

    // ===== 스톱워치 =====
    private var stopwatchJob: Job? = null
    private var stopwatchBase: Long = 0L
    private var stopwatchStartWall: Long = 0L

    // ===== 스톱워치2(전환 화면) =====
    private var stopwatch2Job: Job? = null
    private var stopwatch2Base: Long = 0L
    private var stopwatch2StartWall: Long = 0L

    // ===== 보조 타이머 =====
    private data class ExtraTimerState(
        val id: String,
        val label: String,
        var endElapsed: Long,
        // ✅ UI/알림(종료 시각 표기/복원)용 wall-clock(epoch millis)
        var endAtWall: Long,
        var totalDurationMs: Long,
        var isPaused: Boolean = false,
        var pausedRemainingMs: Long = 0L,
        var locked: Boolean = false,
        var runSessionId: Long = 0L,
        var job: Job? = null
    )

    private val extraTimers = mutableMapOf<String, ExtraTimerState>()
    private val extraWhen = mutableMapOf<String, Long>()
    private val extraOrder = mutableMapOf<String, Int>()
    private var extraSeq = 0
    private var lastSummaryAt = 0L

    // ===== 포그라운드 상태 =====
    private var isInForeground = false
    private var foregroundLeader: Leader? = null
    private var currentForegroundId: Int = -1
    enum class Leader { TIMER, STOPWATCH, STOPWATCH2, EXTRA }

    private fun fgIdFor(leader: Leader): Int = when (leader) {
        Leader.TIMER -> FOREGROUND_ID_TIMER
        Leader.EXTRA -> FOREGROUND_ID_EXTRA
        Leader.STOPWATCH -> FOREGROUND_ID_STOPWATCH
        Leader.STOPWATCH2 -> FOREGROUND_ID_STOPWATCH2
    }

    private fun startOrSwitchForeground(leader: Leader, notification: Notification) {
        val newId = fgIdFor(leader)
        // 기존 FG 알림이 다른 ID였다면 먼저 제거해서 "옛 RemoteViews(타이머)" 잔존을 차단
        if (isInForeground && currentForegroundId != -1 && currentForegroundId != newId) {
            cancelSafe(currentForegroundId)
        }

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(newId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(newId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(newId, notification)
            }
        }

        isInForeground = true
        foregroundLeader = leader
        currentForegroundId = newId
    }

    // ===== 상태 동기화 =====
    private val ACTION_TIMER_STATE = "com.krdonon.timer.action.TIMER_STATE"
    private val EXTRA_STATE = "state"
    private val EXTRA_REMAIN_MS = "remain_ms"
    // RUNNING 상태에서 UI가 부드럽게 흘러가도록 기준 시각(ELAPSED_REALTIME)을 함께 전달
    private val EXTRA_END_ELAPSED = "end_elapsed"
    private val EXTRA_SESSION_ID = "session_id"
    private val STATE_RUNNING = "RUNNING"
    private val STATE_PAUSED  = "PAUSED"
    private val STATE_STOPPED = "STOPPED"
    private val STATE_FINISHED = "FINISHED"

    // ✅ AlarmManager(잠금/Doze)로 타이머가 울렸을 때, 코루틴 루프가 깨어있지 않으면
    // RemoteViews Chronometer가 0을 지나 음수로 흘러가는 현상이 발생할 수 있음.
    // AlarmReceiver가 이 액션으로 ClockService에 종료 처리를 통지한다.
    // (companion object의 ACTION_MAIN_TIMER_ALARM_FIRED 사용)

    // ===== 지속 저장용 SharedPreferences =====
    private val PERSIST_PREFS = "clock_persist_prefs"
    private val KEY_TIMER_END_ELAPSED = "timer_end_elapsed"
    private val KEY_TIMER_END_WALL = "timer_end_wall"
    private val KEY_TIMER_USE_WALL_CLOCK = "timer_use_wall_clock"
    private val KEY_TIMER_PAUSED = "timer_paused"
    private val KEY_TIMER_PAUSED_REMAIN = "timer_paused_remain"
    private val KEY_TIMER_TOTAL_DURATION = "timer_total_duration"
    private val KEY_TIMER_LABEL = "timer_label"
    private val KEY_TIMER_SESSION_ID = "timer_session_id"
    private val KEY_STOPWATCH_BASE = "stopwatch_base"
    private val KEY_STOPWATCH_RUNNING = "stopwatch_running"
    private val KEY_STOPWATCH_ACCUMULATED = "stopwatch_accumulated"
    private val KEY_STOPWATCH_START_WALL = ClockPersistReconciler.KEY_STOPWATCH_START_WALL
    private val KEY_STOPWATCH2_BASE = "stopwatch2_base"
    private val KEY_STOPWATCH2_RUNNING = "stopwatch2_running"
    private val KEY_STOPWATCH2_ACCUMULATED = "stopwatch2_accumulated"
    private val KEY_STOPWATCH2_START_WALL = ClockPersistReconciler.KEY_STOPWATCH2_START_WALL
    private val KEY_EXTRA_TIMERS_JSON = "extra_timers_json"

    // ===== Keep-Alive 알람 =====
    private val KEEP_ALIVE_INTERVAL_MS = 30 * 60 * 1000L
    private val KEEP_ALIVE_REQUEST_CODE = 99999


    // ===== Extra Timer Finish Alarm (for reliability) =====
    private val ACTION_EXTRA_ALARM = "com.krdonon.timer.action.EXTRA_ALARM"
    private val EXTRA_ALARM_REQUEST_BASE = 71000

    private val SYNC_PREFS = "clock_sync_prefs"
    private val KEY_LAST_STATE = "key_state"
    private val KEY_LAST_REMAIN = "key_remain_ms"
    private val KEY_LAST_SESSION_ID = "key_session_id"
    private var lastPublishMs = 0L

    // ✅ 중복 브로드캐스트 방지
    private var lastPublishedState = ""
    private var lastPublishedRemain = -1L
    private var timerSessionId = 0L

    // 🔹 알림을 눌러 앱으로 진입할 때(SystemUI 패널 애니메이션 중), 알림이 계속 갱신되면
    // "접히려다 마는" 현상이 발생할 수 있어 짧은 시간 동안 notify()를 중단한다.
    @Volatile private var suspendNotifyUntilElapsed: Long = 0L


    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguagePrefs.wrapContext(newBase, forceFontScaleOne = false))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        AppLog.d(applicationContext, "ClockService", "service created")
        restorePersistedState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // ✅ 인텐트를 버리지 않고, Mutex로 순차 처리
        scope.launch {
            actionMutex.withLock {
                handleAction(intent)
            }
        }

        AppLog.d(applicationContext, "ClockService", "onStartCommand action=${intent?.action}")
        return START_STICKY
    }

    // 🔹 액션 처리를 별도 메서드로 분리
    private suspend fun handleAction(intent: Intent?) {
        when (intent?.action) {
            ACTION_REFRESH_LANGUAGE -> {
                ensureChannels()
                if (timerJob != null || isTimerPaused) {
                    notifyTimer(currentTimerRemainingMs())
                }
                if (stopwatchJob != null) {
                    notifyStopwatch(currentStopwatchElapsedMs())
                }
                if (stopwatch2Job != null) {
                    notifyStopwatch2(currentStopwatch2ElapsedMs())
                }
                extraTimers.values.forEach { timer ->
                    notifySafe(activeExtraNotifyId(timer.id), buildExtraNotification(timer.id, timer.label, currentExtraRemainingMs(timer)))
                }
                postOrUpdateExtraSummary(force = true)
            }
            ACTION_MAIN_TIMER_ALARM_FIRED -> {
                AppLog.d(applicationContext, "ClockService", "ACTION_MAIN_TIMER_ALARM_FIRED")
                // AlarmReceiver가 호출: 메인 타이머 종료 시각에 Doze로 루프가 정지돼도
                // 알림/상태를 확실히 종료 처리하기 위함.
                val endAt = intent.getLongExtra(EXTRA_TIMER_END_AT_WALL, -1L)
                withContext(Dispatchers.Main) {
                    handleMainTimerExpiredFromAlarm(endAt)
                }
            }
            ACTION_SUSPEND_NOTIFY_UPDATES -> {
                val ms = intent.getLongExtra(EXTRA_SUSPEND_MS, 900L).coerceIn(0L, 5_000L)
                val until = SystemClock.elapsedRealtime() + ms
                if (until > suspendNotifyUntilElapsed) suspendNotifyUntilElapsed = until
                AppLog.d(applicationContext, "ClockService", "suspend notify updates ${ms}ms")
            }
            ACTION_START_TIMER -> {
                val durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L).coerceAtLeast(0L)
                val targetAtWallMs = intent.getLongExtra(EXTRA_TARGET_AT_WALL, -1L)
                val label = intent.getStringExtra(EXTRA_LABEL) ?: ""
                val isResumeHint = intent.getBooleanExtra(EXTRA_IS_RESUME, false)
                AppLog.d(applicationContext, "ClockService", "ACTION_START_TIMER durationMs=$durationMs targetAtWallMs=$targetAtWallMs label=$label resume=$isResumeHint")
                withContext(Dispatchers.Main) {
                    val wasPausedSameRun = targetAtWallMs <= 0L &&
                        isTimerPaused &&
                        timerSessionId > 0L &&
                        (isResumeHint || kotlin.math.abs(durationMs - pausedRemainingMs) <= 2_000L)
                    isTimerPaused = false
                    timerLabel = label.trim()
                    if (targetAtWallMs > 0L) {
                        startTimerAt(targetAtWallMs)
                    } else {
                        startTimer(durationMs, preservePausedSession = wasPausedSameRun)
                    }
                    // 🔹 약간의 딜레이 후 상태 전송으로 안정성 향상
                    delay(50)
                    val remainForBroadcast = if (timerEndAtWall > 0L) {
                        (timerEndAtWall - System.currentTimeMillis()).coerceAtLeast(0L)
                    } else {
                        durationMs
                    }
                    publishTimerState(STATE_RUNNING, remainForBroadcast, force = true)
                }
            }
            ACTION_UPDATE_MAIN_LABEL -> {
                val label = intent.getStringExtra(EXTRA_LABEL)?.trim().orEmpty()
                withContext(Dispatchers.Main) {
                    timerLabel = label
                    if (timerJob != null || isTimerPaused) {
                        persistTimerState()
                        val remain = currentTimerRemainingMs()
                        notifyTimer(remain)
                        if (!isTimerPaused && timerEndAtWall > 0L) {
                            scheduleMainExactAlarm(timerEndAtWall)
                            scheduleMainPreAlarm()
                        }
                    }
                }
            }
            ACTION_RESCHEDULE_PRE_ALARMS -> {
                withContext(Dispatchers.Main) {
                    rescheduleAllPreAlarms()
                }
            }
            ACTION_STOP_TIMER -> {
                AppLog.d(applicationContext, "ClockService", "ACTION_STOP_TIMER")
                withContext(Dispatchers.Main) {
                    stopTimer()
                }
            }
            ACTION_PAUSE_TIMER -> {
                AppLog.d(applicationContext, "ClockService", "ACTION_PAUSE_TIMER")
                withContext(Dispatchers.Main) {
                    pauseTimer()
                }
            }
            ACTION_RESUME_TIMER -> {
                AppLog.d(applicationContext, "ClockService", "ACTION_RESUME_TIMER paused=$isTimerPaused remain=$pausedRemainingMs")
                withContext(Dispatchers.Main) {
                    if (isTimerPaused && pausedRemainingMs > 0L) {
                        publishTimerState(STATE_RUNNING, pausedRemainingMs, force = true)
                    }
                    resumeTimer()
                }
            }

            ACTION_START_STOPWATCH -> {
                val base = intent.getLongExtra(EXTRA_STOPWATCH_BASE, 0L)
                withContext(Dispatchers.Main) {
                    startStopwatch(baseElapsed = base)
                }
            }
            ACTION_PAUSE_STOPWATCH -> {
                val elapsed = intent.getLongExtra(EXTRA_STOPWATCH_ELAPSED, 0L)
                withContext(Dispatchers.Main) {
                    pauseStopwatch(elapsedMs = elapsed)
                }
            }
            ACTION_STOP_STOPWATCH -> {
                withContext(Dispatchers.Main) {
                    stopStopwatch()
                }
            }

            ACTION_START_STOPWATCH2 -> {
                val base = intent.getLongExtra(EXTRA_STOPWATCH2_BASE, 0L)
                withContext(Dispatchers.Main) {
                    startStopwatch2(baseElapsed = base)
                }
            }
            ACTION_PAUSE_STOPWATCH2 -> {
                val elapsed = intent.getLongExtra(EXTRA_STOPWATCH2_ELAPSED, 0L)
                withContext(Dispatchers.Main) {
                    pauseStopwatch2(elapsedMs = elapsed)
                }
            }
            ACTION_RESET_STOPWATCH2 -> {
                withContext(Dispatchers.Main) {
                    resetStopwatch2()
                }
            }

            ACTION_START_EXTRA -> {
                val id = intent.getStringExtra(EXTRA_ID) ?: return
                val label = intent.getStringExtra(EXTRA_LABEL) ?: "타이머"
                val ms = intent.getLongExtra(EXTRA_DURATION_MS, 0L).coerceAtLeast(0L)
                val totalMs = intent.getLongExtra(EXTRA_TOTAL_DURATION_MS, ms).coerceAtLeast(ms)
                val locked = intent.getBooleanExtra(EXTRA_LOCKED, false)
                withContext(Dispatchers.Main) {
                    startExtra(id, label, ms, totalMs, locked)
                }
            }
            ACTION_SET_EXTRA_LOCKED -> {
                val id = intent.getStringExtra(EXTRA_ID) ?: return
                val locked = intent.getBooleanExtra(EXTRA_LOCKED, false)
                withContext(Dispatchers.Main) {
                    extraTimers[id]?.let { state ->
                        state.locked = locked
                        persistExtraTimers()
                    }
                }
            }
            ACTION_PAUSE_EXTRA -> {
                val id = intent.getStringExtra(EXTRA_ID) ?: return
                val remainHint = intent.getLongExtra(EXTRA_DURATION_MS, -1L)
                withContext(Dispatchers.Main) {
                    pauseExtra(id, remainHint)
                }
            }
            ACTION_RESUME_EXTRA -> {
                val id = intent.getStringExtra(EXTRA_ID) ?: return
                withContext(Dispatchers.Main) {
                    resumeExtra(id)
                }
            }
            ACTION_STOP_EXTRA -> {
                val id = intent.getStringExtra(EXTRA_ID) ?: return
                withContext(Dispatchers.Main) {
                    stopExtra(id)
                }
            }
            ACTION_EXTRA_TIMER_ALARM_FIRED -> {
                val id = intent.getStringExtra(EXTRA_ID) ?: return
                withContext(Dispatchers.Main) {
                    handleExtraTimerExpiredFromAlarm(id)
                }
            }

            ACTION_STOP_ALL -> {
                withContext(Dispatchers.Main) {
                    stopTimer()
                    stopStopwatch()
                    stopAllExtras()
                }
            }

            ACTION_KEEP_ALIVE -> {
                withContext(Dispatchers.Main) {
                    restorePersistedState()
                    scheduleKeepAliveAlarm()
                }
            }

            ACTION_RESTORE_PERSISTED -> {
                withContext(Dispatchers.Main) {
                    if (!isInForeground) {
                        ensureChannels()
                        val placeholder = NotificationCompat.Builder(this@ClockService, TIMER_CHANNEL)
                            .setSmallIcon(R.drawable.ic_notification)
                            .setContentTitle(getString(R.string.label_timer))
                            .setPriority(NotificationCompat.PRIORITY_LOW)
                            .build()
                        startOrSwitchForeground(Leader.TIMER, placeholder)
                        onChannelPossiblyIdle()
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        instance = null
        timerJob?.cancel()
        stopwatchJob?.cancel()
        stopwatch2Job?.cancel()
        stopAllExtras()
        cancelKeepAliveAlarm()
        scope.cancel()
        super.onDestroy()
    }

    // -------------------- 채널 --------------------
    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            fun ch(id: String, name: String, importance: Int) = NotificationChannel(
                id, name, importance
            ).apply {
                description = name
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }

            val lCtx = AppLanguagePrefs.wrapContext(this)
            nm.createNotificationChannel(ch(TIMER_CHANNEL, lCtx.getString(R.string.channel_timer_progress), NotificationManager.IMPORTANCE_DEFAULT))
            nm.createNotificationChannel(ch(STOPWATCH_CHANNEL, lCtx.getString(R.string.channel_stopwatch_progress), NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(ch(EXTRA_CHANNEL, lCtx.getString(R.string.channel_extra_progress), NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun newTimerSessionId(): Long = System.currentTimeMillis()

    // ===================== 상태 지속 저장/복원 =====================
    private fun persistTimerState() {
        val editor = getSharedPreferences(PERSIST_PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_TIMER_END_ELAPSED, timerEndElapsed)
            .putLong(KEY_TIMER_END_WALL, timerEndAtWall)
            .putBoolean(KEY_TIMER_USE_WALL_CLOCK, timerUsesWallClockDeadline)
            .putBoolean(KEY_TIMER_PAUSED, isTimerPaused)
            .putLong(KEY_TIMER_PAUSED_REMAIN, pausedRemainingMs)
            .putLong(KEY_TIMER_TOTAL_DURATION, timerTotalDurationMs)
            .putString(KEY_TIMER_LABEL, timerLabel)
            .putLong(KEY_TIMER_SESSION_ID, timerSessionId)
        ClockPersistReconciler.stampBootMarker(applicationContext, editor)
        editor.apply()
    }

    private fun clearTimerState() {
        getSharedPreferences(PERSIST_PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_TIMER_END_ELAPSED)
            .remove(KEY_TIMER_END_WALL)
            .remove(KEY_TIMER_USE_WALL_CLOCK)
            .remove(KEY_TIMER_PAUSED)
            .remove(KEY_TIMER_PAUSED_REMAIN)
            .remove(KEY_TIMER_TOTAL_DURATION)
            .remove(KEY_TIMER_LABEL)
            .remove(KEY_TIMER_SESSION_ID)
            .apply()
    }

    private fun persistStopwatchState(running: Boolean, accumulatedMs: Long) {
        val editor = getSharedPreferences(PERSIST_PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_STOPWATCH_BASE, stopwatchBase)
            .putBoolean(KEY_STOPWATCH_RUNNING, running)
            .putLong(KEY_STOPWATCH_ACCUMULATED, accumulatedMs)
            .putLong(KEY_STOPWATCH_START_WALL, if (running) stopwatchStartWall else 0L)
        ClockPersistReconciler.stampBootMarker(applicationContext, editor)
        editor.apply()
    }

    private fun clearStopwatchState() {
        getSharedPreferences(PERSIST_PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_STOPWATCH_BASE)
            .remove(KEY_STOPWATCH_RUNNING)
            .remove(KEY_STOPWATCH_ACCUMULATED)
            .remove(KEY_STOPWATCH_START_WALL)
            .apply()
    }

    private fun persistStopwatch2State(running: Boolean, accumulatedMs: Long) {
        val editor = getSharedPreferences(PERSIST_PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_STOPWATCH2_BASE, stopwatch2Base)
            .putBoolean(KEY_STOPWATCH2_RUNNING, running)
            .putLong(KEY_STOPWATCH2_ACCUMULATED, accumulatedMs)
            .putLong(KEY_STOPWATCH2_START_WALL, if (running) stopwatch2StartWall else 0L)
        ClockPersistReconciler.stampBootMarker(applicationContext, editor)
        editor.apply()
    }

    private fun clearStopwatch2State() {
        getSharedPreferences(PERSIST_PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_STOPWATCH2_BASE)
            .remove(KEY_STOPWATCH2_RUNNING)
            .remove(KEY_STOPWATCH2_ACCUMULATED)
            .remove(KEY_STOPWATCH2_START_WALL)
            .apply()
    }

    private fun persistExtraTimers() {
        val jsonArray = JSONArray()
        extraTimers.values.forEach { timer ->
            val obj = JSONObject().apply {
                put("id", timer.id)
                put("label", timer.label)
                put("endElapsed", timer.endElapsed)
                // ✅ UI/알림(종료 날짜 표기)와 TimerFragment 복원은 wall-clock(epoch millis)을 사용
                put("endAtWall", timer.endAtWall)
                put("durationMs", timer.totalDurationMs)
                put("isPaused", timer.isPaused)
                put("pausedRemainingMs", timer.pausedRemainingMs)
                put("locked", timer.locked)
                put("runSessionId", timer.runSessionId)
            }
            jsonArray.put(obj)
        }

        val editor = getSharedPreferences(PERSIST_PREFS, Context.MODE_PRIVATE).edit()
        if (jsonArray.length() == 0) {
            editor.remove(KEY_EXTRA_TIMERS_JSON)
        } else {
            editor.putString(KEY_EXTRA_TIMERS_JSON, jsonArray.toString())
        }
        ClockPersistReconciler.stampBootMarker(applicationContext, editor)
        editor.apply()
    }

    private fun clearExtraTimers() {
        getSharedPreferences(PERSIST_PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_EXTRA_TIMERS_JSON)
            .apply()
    }

    private fun restorePersistedState() {
        ClockPersistReconciler.reconcileIfRebooted(applicationContext)
        val prefs = getSharedPreferences(PERSIST_PREFS, Context.MODE_PRIVATE)

        val savedEndElapsed = prefs.getLong(KEY_TIMER_END_ELAPSED, 0L)
        val savedEndWall = prefs.getLong(KEY_TIMER_END_WALL, 0L)
        val savedUseWallClock = prefs.getBoolean(KEY_TIMER_USE_WALL_CLOCK, false)
        val wasPaused = prefs.getBoolean(KEY_TIMER_PAUSED, false)
        val savedPausedRemain = prefs.getLong(KEY_TIMER_PAUSED_REMAIN, 0L)
        val savedTotalDuration = prefs.getLong(KEY_TIMER_TOTAL_DURATION, 0L)
        val savedTimerLabel = prefs.getString(KEY_TIMER_LABEL, "") ?: ""
        val savedSessionId = prefs.getLong(KEY_TIMER_SESSION_ID, 0L)
        if (savedTotalDuration > 0L) timerTotalDurationMs = savedTotalDuration
        timerLabel = savedTimerLabel

        if (wasPaused && savedPausedRemain > 0L) {
            timerSessionId = savedSessionId
            timerUsesWallClockDeadline = savedUseWallClock
            isTimerPaused = true
            pausedRemainingMs = savedPausedRemain
            if (timerTotalDurationMs <= 0L) timerTotalDurationMs = savedPausedRemain
            ensureForeground(Leader.TIMER)
            notifyTimer(pausedRemainingMs)
        } else if (savedEndElapsed > 0L) {
            // ✅ 타이머는 반드시 monotonic clock(ELAPSED_REALTIME)을 기준으로 계산해야
            // 시스템 시간 보정(NTP/사용자 변경)에도 숫자가 뒤로 튀지 않습니다.
            val remain = savedEndElapsed - SystemClock.elapsedRealtime()
            if (remain > 0L) {
                timerSessionId = savedSessionId
                timerUsesWallClockDeadline = savedUseWallClock
                timerEndElapsed = savedEndElapsed
                // ✅ wall 값이 저장돼 있으면 그대로 사용, 없으면(elapsed만 있던 구버전 호환)
                // 현재 remain을 기준으로 재구성
                timerEndAtWall = if (savedEndWall > 0L) savedEndWall else (System.currentTimeMillis() + remain)
                if (timerTotalDurationMs <= 0L) timerTotalDurationMs = remain
                startTimerJob()
                ensureForeground(Leader.TIMER)
                notifyTimer(remain)
                scheduleKeepAliveAlarm()
                scheduleMainExactAlarm(timerEndAtWall)
                scheduleMainPreAlarm()
            } else {
                // ✅ 프로세스가 죽었다가 다시 살아날 때,
                // 이미 끝난 타이머의 알림(RemoteViews Chronometer)이 SystemUI에 남아
                // 음수로 계속 내려갈 수 있음 → 복원 단계에서 함께 정리
                timerSessionId = savedSessionId
                timerUsesWallClockDeadline = false
                clearTimerState()
                publishTimerState(STATE_FINISHED, 0L, force = true)
                timerSessionId = 0L
                cancelSafe(NID_TIMER)
                // Foreground ID는 아직 다른 리더가 시작되기 전이므로 제거해도 안전
                cancelSafe(FOREGROUND_ID_TIMER)
            }
        }

        val swBase = prefs.getLong(KEY_STOPWATCH_BASE, 0L)
        val swRunning = prefs.getBoolean(KEY_STOPWATCH_RUNNING, false)
        val swAccum = prefs.getLong(KEY_STOPWATCH_ACCUMULATED, 0L)
        val swStartWall = prefs.getLong(KEY_STOPWATCH_START_WALL, 0L)
        if (swRunning && (swBase != 0L || swStartWall > 0L)) {
            stopwatchBase = swBase
            stopwatchStartWall = swStartWall
            startStopwatchJob()
            ensureForeground(Leader.STOPWATCH)
            notifyStopwatch(currentStopwatchElapsedMs())
        } else if (!swRunning && swAccum > 0L) {
            stopwatchBase = 0L
            stopwatchStartWall = 0L
        }

        val sw2Running = prefs.getBoolean(KEY_STOPWATCH2_RUNNING, false)
        val sw2Base = prefs.getLong(KEY_STOPWATCH2_BASE, 0L)
        val sw2Accum = prefs.getLong(KEY_STOPWATCH2_ACCUMULATED, 0L)
        val sw2StartWall = prefs.getLong(KEY_STOPWATCH2_START_WALL, 0L)
        if (sw2Running && (sw2Base != 0L || sw2StartWall > 0L)) {
            stopwatch2Base = sw2Base
            stopwatch2StartWall = sw2StartWall
            startStopwatch2Job()
            // ✅ 프로세스 재생성에서도 백그라운드 유지(포그라운드 승격)
            ensureForeground(Leader.STOPWATCH2)
            notifyStopwatch2(currentStopwatch2ElapsedMs())
        } else if (!sw2Running && sw2Accum > 0L) {
            // paused 상태: 알림은 띄우지 않고 값만 유지
            stopwatch2Base = 0L
            stopwatch2StartWall = 0L
        }

        val extrasJson = prefs.getString(KEY_EXTRA_TIMERS_JSON, null)
        if (!extrasJson.isNullOrBlank()) {
            try {
                val jsonArray = JSONArray(extrasJson)
                for (i in 0 until jsonArray.length()) {
                    val obj = jsonArray.getJSONObject(i)
                    val id = obj.getString("id")
                    val label = obj.getString("label")
                    val endElapsed = obj.optLong("endElapsed", 0L)
                    val endAtWall = if (obj.has("endAtWall")) obj.optLong("endAtWall", 0L) else 0L
                    val durationMs = if (obj.has("durationMs")) obj.optLong("durationMs", 0L) else 0L
                    val isPaused = obj.optBoolean("isPaused", false)
                    val pausedRemain = obj.optLong("pausedRemainingMs", 0L).coerceAtLeast(0L)
                    val locked = obj.optBoolean("locked", false)
                    val runSessionId = obj.optLong("runSessionId", 0L)

                    if (isPaused && pausedRemain > 0L) {
                        val total = if (durationMs > 0L) durationMs else pausedRemain
                        restorePausedExtra(id, label, pausedRemain, total, locked, runSessionId)
                    } else {
                        val remain = endElapsed - SystemClock.elapsedRealtime()
                        if (remain > 0L) {
                            val total = if (durationMs > 0L) durationMs else remain
                            val wall = if (endAtWall > 0L) endAtWall else (System.currentTimeMillis() + remain)
                            startExtraFromEndElapsed(id, label, endElapsed, wall, total, locked, runSessionId)
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        AppLog.refreshIdleCleanupPolicy(applicationContext)
    }

    // ===================== Timer =====================
    private fun startTimer(durationMs: Long, preservePausedSession: Boolean = false) {
        ensureChannels()
        if (preservePausedSession && timerSessionId > 0L) {
            if (timerTotalDurationMs <= 0L) {
                timerTotalDurationMs = durationMs.coerceAtLeast(0L)
            }
        } else {
            timerTotalDurationMs = durationMs.coerceAtLeast(0L)
            timerSessionId = newTimerSessionId()
            com.krdonon.timer.alarm.PreAlarmScheduler.clearFiredState(
                this,
                com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
            )
        }
        AppLog.d(applicationContext, "ClockService", "timer session id=$timerSessionId durationMs=$durationMs preserve=$preservePausedSession")
        // ✅ ELAPSED_REALTIME 기반으로 종료 시각 저장
        timerEndElapsed = SystemClock.elapsedRealtime() + durationMs
        // ✅ 표시/알림/AlarmManager(RTC)용 wall-clock 종료 시각도 함께 저장
        timerEndAtWall = System.currentTimeMillis() + durationMs
        timerUsesWallClockDeadline = false
        persistTimerState()
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        com.krdonon.timer.alarm.AlarmService.cancelHistoryNotification(this)
        startTimerJob()
        ensureForeground(Leader.TIMER)
        notifyTimer(durationMs)
        scheduleKeepAliveAlarm()
        scheduleMainExactAlarm(timerEndAtWall)
        scheduleMainPreAlarm()
    }

    private fun startTimerAt(targetAtWallMs: Long) {
        val remain = (targetAtWallMs - System.currentTimeMillis()).coerceAtLeast(0L)
        ensureChannels()
        timerTotalDurationMs = remain
        timerSessionId = newTimerSessionId()
        com.krdonon.timer.alarm.PreAlarmScheduler.clearFiredState(
            this,
            com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
        )
        AppLog.d(applicationContext, "ClockService", "new timer session id=$timerSessionId targetAtWallMs=$targetAtWallMs remain=$remain")
        timerEndElapsed = SystemClock.elapsedRealtime() + remain
        timerEndAtWall = targetAtWallMs
        timerUsesWallClockDeadline = true
        persistTimerState()
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        com.krdonon.timer.alarm.AlarmService.cancelHistoryNotification(this)
        startTimerJob()
        ensureForeground(Leader.TIMER)
        notifyTimer(remain)
        scheduleKeepAliveAlarm()
        scheduleMainExactAlarm(timerEndAtWall)
        scheduleMainPreAlarm()
    }

    private fun startTimerJob() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive) {
                val nowElapsed = SystemClock.elapsedRealtime()
                val remain = if (timerUsesWallClockDeadline && timerEndAtWall > 0L) {
                    timerEndAtWall - System.currentTimeMillis()
                } else {
                    timerEndElapsed - nowElapsed
                }
                if (remain <= 0L) {
                    val finishedSessionId = timerSessionId
                    com.krdonon.timer.alarm.PreAlarmScheduler.cancel(
                        this@ClockService,
                        com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
                    )
                    com.krdonon.timer.alarm.PreAlarmScheduler.clearFiredState(
                        this@ClockService,
                        com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
                    )
                    com.krdonon.timer.alarm.PreAlarmPlaybackManager.cancelNotification(
                        this@ClockService,
                        com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
                    )
                    com.krdonon.timer.alarm.AlarmService.start(
                        context = this@ClockService,
                        label = formatMainAlarmLabel(timerLabel),
                        sourceType = com.krdonon.timer.alarm.AlarmService.SOURCE_MAIN,
                        sourceRawLabel = timerLabel,
                    )

                    // ✅ 메인 타이머 종료 시점에 알림 갱신(FOREGROUND_ID=42) enqueue가 몰리면
                    // 시스템이 "enqueue rate" 제한으로 갱신을 버리는 경우가 있습니다.
                    // 그 결과, 마지막 알림의 Chronometer가 0을 지나 "-00:12"처럼 음수로 계속 진행하는
                    // 현상이 발생할 수 있어, 종료 순간에는 불필요한 notify(0) enqueue를 최소화합니다.
                    publishTimerState(STATE_FINISHED, 0L, force = true)
                    AppLog.i(applicationContext, "Timer", "메인 타이머 종료")

                    val hasExtras = extraTimers.isNotEmpty()
                    if (hasExtras) {
                        cancelSafe(NID_TIMER)
                        cancelSafe(FOREGROUND_ID_TIMER)
                        promoteExtraToForeground()
                    } else {
                        cancelTimerNotification()
                    }

                    timerTotalDurationMs = 0L
                    timerUsesWallClockDeadline = false
                    clearTimerState()
                    AppLog.refreshIdleCleanupPolicy(applicationContext)
                    timerSessionId = 0L
                    cancelKeepAliveAlarm()
                    break
                } else {
                    publishTimerTickIfNeeded(remain)
                }
                delay(remain.coerceIn(50L, 1000L))
            }
            timerJob = null
            onChannelPossiblyIdle()
        }
    }

    private fun pauseTimer() {
        if (timerJob == null || isTimerPaused) return
        pausedRemainingMs = currentTimerRemainingMs()
        isTimerPaused = true
        // 일시정지 중에는 종료 시각이 의미가 없으므로 0으로(표시 혼동 방지)
        timerEndElapsed = 0L
        timerEndAtWall = 0L
        timerUsesWallClockDeadline = false
        timerJob?.cancel()
        timerJob = null
        persistTimerState()
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        cancelKeepAliveAlarm()
        cancelMainExactAlarm()
        com.krdonon.timer.alarm.PreAlarmScheduler.cancel(
            this,
            com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
        )
        foregroundLeader = Leader.TIMER
        notifyTimer(pausedRemainingMs)

        // 🔹 상태 전송 강화: 즉시 전송 후 추가 확인
        publishTimerState(STATE_PAUSED, pausedRemainingMs, force = true)

        // 🔹 100ms 후 한번 더 전송하여 확실성 보장
        scope.launch {
            delay(100)
            publishTimerState(STATE_PAUSED, pausedRemainingMs, force = true)
        }

        onChannelPossiblyIdle()
    }

    private fun resumeTimer() {
        if (!isTimerPaused || pausedRemainingMs <= 0L) return
        val resumeRemainingMs = pausedRemainingMs
        isTimerPaused = false

        ensureChannels()
        // 🔹 총 기간 정보가 없으면(구버전 복원 등) 남은 시간을 총 기간으로 사용
        if (timerTotalDurationMs <= 0L) timerTotalDurationMs = resumeRemainingMs

        timerEndElapsed = SystemClock.elapsedRealtime() + resumeRemainingMs
        timerEndAtWall = System.currentTimeMillis() + resumeRemainingMs
        timerUsesWallClockDeadline = false
        pausedRemainingMs = 0L

        persistTimerState()
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        com.krdonon.timer.alarm.AlarmService.cancelHistoryNotification(this)
        startTimerJob()
        ensureForeground(Leader.TIMER)
        notifyTimer(resumeRemainingMs)
        scheduleKeepAliveAlarm()
        scheduleMainExactAlarm(timerEndAtWall)
        scheduleMainPreAlarm()
    }

    private fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
        isTimerPaused = false
        pausedRemainingMs = 0L
        timerEndAtWall = 0L
        timerUsesWallClockDeadline = false
        timerTotalDurationMs = 0L
        clearTimerState()
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        cancelKeepAliveAlarm()
        cancelMainExactAlarm()
        com.krdonon.timer.alarm.PreAlarmScheduler.cancel(
            this,
            com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
        )
        com.krdonon.timer.alarm.PreAlarmScheduler.clearFiredState(
            this,
            com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
        )
        com.krdonon.timer.alarm.PreAlarmPlaybackManager.cancelNotification(
            this,
            com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
        )
        com.krdonon.timer.alarm.PreAlarmPlaybackManager.stop()
        cancelTimerNotification()

        // 🔹 상태 전송 강화: 즉시 전송 후 추가 확인
        val stoppedSessionId = timerSessionId
        publishTimerState(STATE_STOPPED, 0L, force = true)

        // 🔹 100ms 후 한번 더 전송하여 확실성 보장
        scope.launch {
            delay(100)
            publishTimerState(STATE_STOPPED, 0L, force = true)
            AppLog.i(applicationContext, "Timer", "메인 타이머 중지")
            timerSessionId = 0L
        }

        onChannelPossiblyIdle()
    }

    /**
     * AlarmReceiver(정확 알람)에서 호출.
     *
     * 실기기에서 화면이 잠기거나 Doze에 들어가면 CountDownTimer/코루틴 루프가 멈춰서
     * 메인 타이머 종료 분기(remain<=0)를 실행하지 못할 수 있습니다.
     * 이 경우 알림(RemoteViews Chronometer)이 0을 지나 음수로 내려가며,
     * 알림 버튼도 먹통처럼 보이는 증상이 발생합니다.
     *
     * 알람이 울리는 순간 ClockService가 종료 처리를 수행하도록 별도의 경로를 둡니다.
     */
    private fun handleMainTimerExpiredFromAlarm(endAtWallMsFromAlarm: Long) {
        // 1) 정말로 "현재 메인 타이머"의 알람인지 확인(오래된 알람/중복 알람 방지)
        val prefs = getSharedPreferences(PERSIST_PREFS, Context.MODE_PRIVATE)
        val persistedEnd = prefs.getLong(KEY_TIMER_END_ELAPSED, 0L)
        val persistedWall = prefs.getLong(KEY_TIMER_END_WALL, 0L)
        val activeEndElapsed = if (timerEndElapsed > 0L) timerEndElapsed else persistedEnd
        val activeEndWall = if (timerEndAtWall > 0L) timerEndAtWall else persistedWall

        if (activeEndElapsed <= 0L) {
            // 이미 정리된 상태. 혹시 남아있을 수 있는 타이머 알림만 제거
            cancelSafe(NID_TIMER)
            if (foregroundLeader == Leader.TIMER || foregroundLeader == null) {
                cancelSafe(FOREGROUND_ID_TIMER)
            }
            return
        }

        if (endAtWallMsFromAlarm > 0L) {
            // ✅ AlarmReceiver는 wall-clock(epoch millis)을 담아 오므로, 비교도 wall 값으로 해야 한다.
            val diff = kotlin.math.abs(activeEndWall - endAtWallMsFromAlarm)
            if (diff > 2_000L) {
                // 다른 타이머(구 알람)일 가능성
                android.util.Log.d(
                    "ClockService",
                    "⚠️ MAIN_TIMER_ALARM_FIRED 무시: end mismatch activeWall=$activeEndWall alarm=$endAtWallMsFromAlarm"
                )
                return
            }
        }

        // 2) 메인 타이머 종료 처리(알림/상태 정리)
        val finishedSessionId = timerSessionId
        timerJob?.cancel()
        timerJob = null
        isTimerPaused = false
        pausedRemainingMs = 0L
        timerTotalDurationMs = 0L
        timerEndElapsed = 0L
        timerEndAtWall = 0L
        timerUsesWallClockDeadline = false

        clearTimerState()
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        cancelKeepAliveAlarm()
        com.krdonon.timer.alarm.PreAlarmScheduler.cancel(
            this,
            com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
        )
        com.krdonon.timer.alarm.PreAlarmScheduler.clearFiredState(
            this,
            com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
        )
        com.krdonon.timer.alarm.PreAlarmPlaybackManager.cancelNotification(
            this,
            com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
        )
        publishTimerState(STATE_FINISHED, 0L, force = true)
        AppLog.i(applicationContext, "Timer", "메인 타이머 알람 울림")

        val hasExtras = extraTimers.isNotEmpty()
        if (hasExtras) {
            cancelSafe(NID_TIMER)
            cancelSafe(FOREGROUND_ID_TIMER)
            promoteExtraToForeground()
        } else {
            cancelTimerNotification()
            onChannelPossiblyIdle()
        }
        timerSessionId = 0L
    }

    // ===================== Stopwatch =====================
    private fun startStopwatch(baseElapsed: Long = 0L) {
        ensureChannels()
        val safeBaseElapsed = baseElapsed.coerceAtLeast(0L)
        stopwatchBase = SystemClock.elapsedRealtime() - safeBaseElapsed
        stopwatchStartWall = System.currentTimeMillis() - safeBaseElapsed
        startStopwatchJob()
        persistStopwatchState(running = true, accumulatedMs = 0L)
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        ensureForeground(Leader.STOPWATCH)
        notifyStopwatch(safeBaseElapsed)
    }

    private fun startStopwatchJob() {
        stopwatchJob?.cancel()
        // 본문의 Chronometer가 SystemUI에서 직접 증가하므로 불필요한 주기적 깨어남/디스크 쓰기 없이 활성 상태만 유지
        stopwatchJob = scope.launch {
            awaitCancellation()
        }
    }

    private fun pauseStopwatch(elapsedMs: Long) {
        stopwatchJob?.cancel()
        stopwatchJob = null
        stopwatchBase = 0L
        stopwatchStartWall = 0L
        persistStopwatchState(running = false, accumulatedMs = elapsedMs.coerceAtLeast(0L))
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        cancelStopwatchNotification()
        onChannelPossiblyIdle()
    }

    private fun stopStopwatch() {
        stopwatchJob?.cancel()
        stopwatchJob = null
        stopwatchBase = 0L
        stopwatchStartWall = 0L
        clearStopwatchState()
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        cancelStopwatchNotification()
        onChannelPossiblyIdle()
    }

    // ===================== Stopwatch2 =====================
    private fun startStopwatch2(baseElapsed: Long = 0L) {
        ensureChannels()
        val safeBaseElapsed = baseElapsed.coerceAtLeast(0L)
        // baseElapsed: 이미 경과한 시간(ms)
        stopwatch2Base = SystemClock.elapsedRealtime() - safeBaseElapsed
        stopwatch2StartWall = System.currentTimeMillis() - safeBaseElapsed
        startStopwatch2Job()
        persistStopwatch2State(running = true, accumulatedMs = 0L)
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        ensureForeground(Leader.STOPWATCH2)
        notifyStopwatch2(safeBaseElapsed)
    }

    private fun startStopwatch2Job() {
        stopwatch2Job?.cancel()
        // 본문의 Chronometer가 SystemUI에서 직접 증가하므로 불필요한 주기적 깨어남/디스크 쓰기 없이 활성 상태만 유지
        stopwatch2Job = scope.launch {
            awaitCancellation()
        }
    }

    private fun pauseStopwatch2(elapsedMs: Long) {
        stopwatch2Job?.cancel()
        stopwatch2Job = null
        stopwatch2Base = 0L
        stopwatch2StartWall = 0L
        persistStopwatch2State(running = false, accumulatedMs = elapsedMs.coerceAtLeast(0L))
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        cancelStopwatch2Notification()
        onChannelPossiblyIdle()
    }

    private fun resetStopwatch2() {
        stopwatch2Job?.cancel()
        stopwatch2Job = null
        stopwatch2Base = 0L
        stopwatch2StartWall = 0L
        clearStopwatch2State()
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        cancelStopwatch2Notification()
        onChannelPossiblyIdle()
    }

    // ===================== Keep-Alive 알람 =====================
    private fun scheduleKeepAliveAlarm() {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, ClockService::class.java).apply {
            action = ACTION_KEEP_ALIVE
        }
        val pi = PendingIntent.getService(
            this,
            KEEP_ALIVE_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val triggerAt = System.currentTimeMillis() + KEEP_ALIVE_INTERVAL_MS

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                } else {
                    am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                }
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } catch (_: Exception) {
            am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    private fun cancelKeepAliveAlarm() {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, ClockService::class.java).apply {
            action = ACTION_KEEP_ALIVE
        }
        val pi = PendingIntent.getService(
            this,
            KEEP_ALIVE_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching { am.cancel(pi) }
    }

    // ===================== Extras (보조 타이머) =====================
    private fun currentExtraRemainingMs(state: ExtraTimerState): Long = when {
        state.isPaused -> state.pausedRemainingMs.coerceAtLeast(0L)
        else -> (state.endElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    }

    private fun activeExtraNotifyId(id: String): Int =
        if (foregroundLeader == Leader.EXTRA && extraTimers.size == 1 && extraTimers.containsKey(id)) {
            FOREGROUND_ID_EXTRA
        } else {
            extraNotifyId(id)
        }

    private fun promoteExtraToForeground() {
        if (extraTimers.isEmpty()) return
        if (extraTimers.size == 1) {
            val only = extraTimers.values.first()
            cancelSafe(EXTRA_SUMMARY_ID)
            cancelSafe(extraNotifyId(only.id))
            val remain = currentExtraRemainingMs(only)
            startOrSwitchForeground(Leader.EXTRA, buildExtraNotification(only.id, only.label, remain))
        } else {
            startOrSwitchForeground(Leader.EXTRA, buildExtraSummaryForegroundNotification())
            extraTimers.values.forEach { timer ->
                notifySafe(extraNotifyId(timer.id), buildExtraNotification(timer.id, timer.label, currentExtraRemainingMs(timer)))
            }
            postOrUpdateExtraSummary(force = true)
        }
    }

    private fun startExtra(
        id: String,
        label: String,
        durationMs: Long,
        totalDurationMs: Long = durationMs,
        locked: Boolean = false
    ) {
        val existing = extraTimers[id]
        val isResumingExistingPaused = existing != null &&
            existing.isPaused &&
            existing.runSessionId > 0L &&
            (kotlin.math.abs(durationMs - existing.pausedRemainingMs) <= 2_000L || existing.totalDurationMs == totalDurationMs)

        val runSessionId = if (isResumingExistingPaused) {
            existing.runSessionId
        } else {
            com.krdonon.timer.alarm.PreAlarmScheduler.clearFiredState(
                this,
                com.krdonon.timer.alarm.PreAlarmScheduler.extraKey(id)
            )
            newExtraRunSessionId()
        }
        val endElapsed = SystemClock.elapsedRealtime() + durationMs
        val endAtWall = System.currentTimeMillis() + durationMs
        startExtraFromEndElapsed(id, label, endElapsed, endAtWall, totalDurationMs, locked, runSessionId)
    }

    private fun newExtraRunSessionId(): Long {
        extraSeq += 1
        return System.currentTimeMillis() * 100L + (extraSeq % 100)
    }

    private fun restorePausedExtra(
        id: String,
        label: String,
        remainingMs: Long,
        totalDurationMs: Long,
        locked: Boolean = false,
        runSessionId: Long = 0L,
    ) {
        ensureChannels()
        extraTimers[id]?.job?.cancel()
        val safeRemain = remainingMs.coerceAtLeast(0L)
        val resolvedSessionId = if (runSessionId > 0L) runSessionId else newExtraRunSessionId()
        val state = ExtraTimerState(
            id = id,
            label = label,
            endElapsed = 0L,
            endAtWall = 0L,
            totalDurationMs = totalDurationMs.coerceAtLeast(safeRemain),
            isPaused = true,
            pausedRemainingMs = safeRemain,
            locked = locked,
            runSessionId = resolvedSessionId,
            job = null
        )
        extraTimers[id] = state
        if (extraWhen[id] == null) extraWhen[id] = System.currentTimeMillis()
        if (extraOrder[id] == null) extraOrder[id] = extraSeq++

        if (!isInForeground) {
            promoteExtraToForeground()
        } else {
            notifySafe(activeExtraNotifyId(id), buildExtraNotification(id, label, safeRemain))
            postOrUpdateExtraSummary(force = true)
        }
    }

    private fun startExtraFromEndElapsed(
        id: String,
        label: String,
        endElapsed: Long,
        endAtWall: Long,
        totalDurationMs: Long,
        locked: Boolean = false,
        runSessionId: Long = 0L,
    ) {
        ensureChannels()

        extraTimers[id]?.job?.cancel()

        val safeEndAtWall = if (endAtWall > 0L) endAtWall else run {
            val remain = (endElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            System.currentTimeMillis() + remain
        }
        val resolvedSessionId = if (runSessionId > 0L) runSessionId else newExtraRunSessionId()
        val state = ExtraTimerState(
            id = id,
            label = label,
            endElapsed = endElapsed,
            endAtWall = safeEndAtWall,
            totalDurationMs = totalDurationMs.coerceAtLeast(0L),
            isPaused = false,
            pausedRemainingMs = 0L,
            locked = locked,
            runSessionId = resolvedSessionId,
        )
        extraTimers[id] = state

        if (extraWhen[id] == null) extraWhen[id] = System.currentTimeMillis()
        if (extraOrder[id] == null) extraOrder[id] = extraSeq++

        val initialRemain = (endElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        if (!isInForeground) {
            promoteExtraToForeground()
        } else {
            if (foregroundLeader == Leader.EXTRA && extraTimers.size > 1) {
                // 기존 단독 EXTRA가 FOREGROUND_ID_EXTRA를 쓰고 있었다면 개별 ID로 내리고 요약으로 전환
                promoteExtraToForeground()
            } else {
                notifySafe(activeExtraNotifyId(id), buildExtraNotification(id, label, initialRemain))
                postOrUpdateExtraSummary(force = true)
            }
        }

        persistExtraTimers()
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        com.krdonon.timer.alarm.AlarmService.cancelHistoryNotification(this)
        scheduleKeepAliveAlarm()
        scheduleExtraFinishAlarm(id, label, endElapsed)
        scheduleExtraPreAlarm(state)
        publishExtraState(id, STATE_RUNNING, initialRemain, safeEndAtWall, label, state.totalDurationMs, state.locked)

        state.job = scope.launch {
            while (isActive) {
                val nowElapsed = SystemClock.elapsedRealtime()
                val remain = state.endElapsed - nowElapsed
                if (remain <= 0L) {
                    cancelExtraFinishAlarm(id)
                    val extraKey = com.krdonon.timer.alarm.PreAlarmScheduler.extraKey(id)
                    com.krdonon.timer.alarm.PreAlarmScheduler.cancel(this@ClockService, extraKey)
                    com.krdonon.timer.alarm.PreAlarmScheduler.clearFiredState(this@ClockService, extraKey)
                    com.krdonon.timer.alarm.PreAlarmPlaybackManager.cancelNotification(this@ClockService, extraKey)
                    val lCtx = AppLanguagePrefs.wrapContext(this@ClockService)
                    com.krdonon.timer.alarm.AlarmService.start(
                        context = this@ClockService,
                        label = formatNotificationTimerTitle(
                            lCtx,
                            label,
                            defaultFallback = lCtx.getString(R.string.extra_timer_section_title)
                        ),
                        sourceType = com.krdonon.timer.alarm.AlarmService.SOURCE_EXTRA,
                        sourceId = id,
                        sourceRawLabel = label,
                        sourceLocked = state.locked,
                    )
                    publishExtraState(id, STATE_FINISHED, 0L, 0L, label, state.totalDurationMs, state.locked)
                    cancelSafe(extraNotifyId(id))
                    if (foregroundLeader == Leader.EXTRA && extraTimers.size == 1) {
                        cancelSafe(FOREGROUND_ID_EXTRA)
                    }
                    break
                }
                delay(remain.coerceIn(50L, 1000L))
            }
            if (!state.isPaused) {
                extraTimers.remove(id)
                extraWhen.remove(id)
                extraOrder.remove(id)
                persistExtraTimers()
                AppLog.refreshIdleCleanupPolicy(applicationContext)
                if (extraTimers.isEmpty()) {
                    cancelSafe(EXTRA_SUMMARY_ID)
                    clearExtraTimers()
                } else if (foregroundLeader == Leader.EXTRA) {
                    promoteExtraToForeground()
                } else {
                    postOrUpdateExtraSummary(force = true)
                }
                onChannelPossiblyIdle()
            }
        }
    }

    private fun pauseExtra(id: String, remainHintMs: Long = -1L) {
        val state = extraTimers[id] ?: return
        if (state.isPaused) return

        val remain = if (remainHintMs >= 0L) remainHintMs else (state.endElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        state.job?.cancel()
        state.job = null
        cancelExtraFinishAlarm(id)
        com.krdonon.timer.alarm.PreAlarmScheduler.cancel(
            this,
            com.krdonon.timer.alarm.PreAlarmScheduler.extraKey(id)
        )

        state.isPaused = true
        state.pausedRemainingMs = remain
        state.endAtWall = 0L

        persistExtraTimers()
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        notifySafe(activeExtraNotifyId(id), buildExtraNotification(id, state.label, remain))
        postOrUpdateExtraSummary(force = true)
        publishExtraState(id, STATE_PAUSED, remain, 0L, state.label, state.totalDurationMs, state.locked)
    }

    private fun resumeExtra(id: String) {
        val state = extraTimers[id] ?: return
        if (!state.isPaused || state.pausedRemainingMs <= 0L) return

        val remain = state.pausedRemainingMs
        val endElapsed = SystemClock.elapsedRealtime() + remain
        val endAtWall = System.currentTimeMillis() + remain
        startExtraFromEndElapsed(
            id,
            state.label,
            endElapsed,
            endAtWall,
            state.totalDurationMs,
            state.locked,
            state.runSessionId,
        )
    }

    private fun stopExtra(id: String) {
        cancelExtraFinishAlarm(id)
        val extraKey = com.krdonon.timer.alarm.PreAlarmScheduler.extraKey(id)
        com.krdonon.timer.alarm.PreAlarmScheduler.cancel(this, extraKey)
        com.krdonon.timer.alarm.PreAlarmScheduler.clearFiredState(this, extraKey)
        com.krdonon.timer.alarm.PreAlarmPlaybackManager.cancelNotification(this, extraKey)
        val removed = extraTimers.remove(id)
        removed?.job?.cancel()
        cancelSafe(extraNotifyId(id))
        if (foregroundLeader == Leader.EXTRA && extraTimers.isEmpty()) {
            cancelSafe(FOREGROUND_ID_EXTRA)
        }
        extraWhen.remove(id)
        extraOrder.remove(id)
        persistExtraTimers()
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        publishExtraState(
            id,
            STATE_STOPPED,
            0L,
            0L,
            removed?.label ?: "타이머",
            removed?.totalDurationMs ?: 0L,
            removed?.locked ?: false
        )
        if (extraTimers.isEmpty()) {
            cancelSafe(EXTRA_SUMMARY_ID)
            clearExtraTimers()
        } else if (foregroundLeader == Leader.EXTRA) {
            promoteExtraToForeground()
        } else {
            postOrUpdateExtraSummary(force = true)
        }
        onChannelPossiblyIdle()
    }

    private fun handleExtraTimerExpiredFromAlarm(id: String) {
        cancelExtraFinishAlarm(id)
        val extraKey = com.krdonon.timer.alarm.PreAlarmScheduler.extraKey(id)
        com.krdonon.timer.alarm.PreAlarmScheduler.cancel(this, extraKey)
        com.krdonon.timer.alarm.PreAlarmScheduler.clearFiredState(this, extraKey)
        com.krdonon.timer.alarm.PreAlarmPlaybackManager.cancelNotification(this, extraKey)
        val removed = extraTimers.remove(id)
        if (removed == null) {
            cancelSafe(extraNotifyId(id))
            if (extraTimers.isEmpty()) {
                cancelSafe(EXTRA_SUMMARY_ID)
                cancelSafe(FOREGROUND_ID_EXTRA)
            }
            onChannelPossiblyIdle()
            return
        }
        removed.job?.cancel()
        removed.job = null
        cancelSafe(extraNotifyId(id))
        if (foregroundLeader == Leader.EXTRA && extraTimers.isEmpty()) {
            cancelSafe(FOREGROUND_ID_EXTRA)
        }
        extraWhen.remove(id)
        extraOrder.remove(id)
        persistExtraTimers()
        AppLog.refreshIdleCleanupPolicy(applicationContext)
        publishExtraState(
            id,
            STATE_FINISHED,
            0L,
            0L,
            removed.label,
            removed.totalDurationMs,
            removed.locked
        )
        if (extraTimers.isEmpty()) {
            cancelSafe(EXTRA_SUMMARY_ID)
            clearExtraTimers()
        } else if (foregroundLeader == Leader.EXTRA) {
            promoteExtraToForeground()
        } else {
            postOrUpdateExtraSummary(force = true)
        }
        onChannelPossiblyIdle()
    }

    private fun stopAllExtras() {
        extraTimers.values.forEach { it.job?.cancel() }
        extraTimers.keys.forEach {
            cancelExtraFinishAlarm(it)
            val extraKey = com.krdonon.timer.alarm.PreAlarmScheduler.extraKey(it)
            com.krdonon.timer.alarm.PreAlarmScheduler.cancel(this, extraKey)
            com.krdonon.timer.alarm.PreAlarmScheduler.clearFiredState(this, extraKey)
            com.krdonon.timer.alarm.PreAlarmPlaybackManager.cancelNotification(this, extraKey)
        }
        extraTimers.clear()
        extraWhen.clear()
        extraOrder.clear()
        cancelSafe(EXTRA_SUMMARY_ID)
        for (i in 0 until 100) cancelSafe(EXTRA_BASE_NID + i)
        clearExtraTimers()
        AppLog.refreshIdleCleanupPolicy(applicationContext)
    }

    private fun scheduleMainPreAlarm() {
        if (isTimerPaused || timerSessionId <= 0L || timerEndAtWall <= 0L) {
            com.krdonon.timer.alarm.PreAlarmScheduler.cancel(
                this,
                com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
            )
            return
        }
        com.krdonon.timer.alarm.PreAlarmScheduler.scheduleIfEligible(
            context = this,
            timerKey = com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN,
            sessionId = timerSessionId,
            label = formatMainAlarmLabel(timerLabel),
            totalDurationMs = timerTotalDurationMs,
            endAtWall = timerEndAtWall,
        )
    }

    private fun scheduleExtraPreAlarm(state: ExtraTimerState) {
        val extraKey = com.krdonon.timer.alarm.PreAlarmScheduler.extraKey(state.id)
        if (state.isPaused || state.runSessionId <= 0L || state.endAtWall <= 0L) {
            com.krdonon.timer.alarm.PreAlarmScheduler.cancel(this, extraKey)
            return
        }
        val lCtx = AppLanguagePrefs.wrapContext(this)
        val displayLabel = formatNotificationTimerTitle(
            lCtx,
            state.label,
            defaultFallback = lCtx.getString(R.string.extra_timer_section_title)
        )
        com.krdonon.timer.alarm.PreAlarmScheduler.scheduleIfEligible(
            context = this,
            timerKey = extraKey,
            sessionId = state.runSessionId,
            label = displayLabel,
            totalDurationMs = state.totalDurationMs,
            endAtWall = state.endAtWall,
        )
    }

    private fun rescheduleAllPreAlarms() {
        if (timerJob != null && !isTimerPaused) {
            scheduleMainPreAlarm()
        } else {
            com.krdonon.timer.alarm.PreAlarmScheduler.cancel(
                this,
                com.krdonon.timer.alarm.PreAlarmScheduler.KEY_MAIN
            )
        }
        extraTimers.values.forEach { state ->
            scheduleExtraPreAlarm(state)
        }
    }

    private fun extraNotifyId(id: String): Int =
        EXTRA_BASE_NID + (id.hashCode() and 0x7fffffff) % 100

    private fun buildExtraSummaryForegroundNotification(): Notification {
        val lCtx = AppLanguagePrefs.wrapContext(this)
        return NotificationCompat.Builder(this, EXTRA_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(lCtx.getString(R.string.extra_timer_section_title))
            .setContentText(lCtx.getString(R.string.notif_extra_running_count, extraTimers.size))
            .setGroup(EXTRA_GROUP)
            .setGroupSummary(true)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun postOrUpdateExtraSummary(force: Boolean) {
        if (extraTimers.size <= 1) {
            cancelSafe(EXTRA_SUMMARY_ID)
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastSummaryAt < 5000L) return
        lastSummaryAt = now

        val lCtx = AppLanguagePrefs.wrapContext(this)
        val n = NotificationCompat.Builder(this, EXTRA_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(lCtx.getString(R.string.extra_timer_section_title))
            .setContentText(lCtx.getString(R.string.notif_extra_running_count, extraTimers.size))
            .setGroup(EXTRA_GROUP)
            .setGroupSummary(true)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        notifySafe(EXTRA_SUMMARY_ID, n)
    }

    // ===================== Foreground 유지 =====================
    private fun ensureForeground(preferred: Leader) {
        val shouldPromote = !isInForeground ||
                (preferred == Leader.TIMER && foregroundLeader != Leader.TIMER)
        if (!shouldPromote) return

        val previousLeader = foregroundLeader
        val initial: Notification = when (preferred) {
            Leader.TIMER -> buildTimerNotificationSafe(currentTimerRemainingMs())
            Leader.STOPWATCH -> buildStopwatchNotification(currentStopwatchElapsedMs())
            Leader.STOPWATCH2 -> buildStopwatch2Notification(currentStopwatch2ElapsedMs())
            Leader.EXTRA -> {
                if (extraTimers.size == 1) {
                    val only = extraTimers.values.first()
                    cancelSafe(extraNotifyId(only.id))
                    buildExtraNotification(only.id, only.label, currentExtraRemainingMs(only))
                } else {
                    buildExtraSummaryForegroundNotification()
                }
            }
        }

        startOrSwitchForeground(preferred, initial)

        when (previousLeader) {
            Leader.STOPWATCH -> if (stopwatchJob != null) {
                cancelSafe(FOREGROUND_ID_STOPWATCH)
                notifySafe(NID_STOPWATCH, buildStopwatchNotification(currentStopwatchElapsedMs()))
            }
            Leader.STOPWATCH2 -> if (stopwatch2Job != null) {
                cancelSafe(FOREGROUND_ID_STOPWATCH2)
                notifySafe(NID_STOPWATCH2, buildStopwatch2Notification(currentStopwatch2ElapsedMs()))
            }
            Leader.EXTRA -> if (extraTimers.isNotEmpty()) {
                cancelSafe(FOREGROUND_ID_EXTRA)
                extraTimers.values.forEach { timer ->
                    notifySafe(extraNotifyId(timer.id), buildExtraNotification(timer.id, timer.label, currentExtraRemainingMs(timer)))
                }
                postOrUpdateExtraSummary(force = true)
            }
            else -> Unit
        }
    }

    private fun currentTimerRemainingMs(): Long = when {
        isTimerPaused -> pausedRemainingMs.coerceAtLeast(0L)
        timerUsesWallClockDeadline && timerEndAtWall > 0L ->
            (timerEndAtWall - System.currentTimeMillis()).coerceAtLeast(0L)
        timerEndElapsed > 0L ->
            (timerEndElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        else -> 0L
    }

    private fun currentStopwatchElapsedMs(): Long =
        if (stopwatchJob != null) (SystemClock.elapsedRealtime() - stopwatchBase).coerceAtLeast(0L) else 0L

    private fun currentStopwatch2ElapsedMs(): Long =
        if (stopwatch2Job != null) (SystemClock.elapsedRealtime() - stopwatch2Base).coerceAtLeast(0L) else 0L

    private fun onChannelPossiblyIdle() {
        val timerRunning = timerJob != null
        val stopwatchRunning = stopwatchJob != null
        val stopwatch2Running = stopwatch2Job != null
        val extraRunning = extraTimers.isNotEmpty()

        when {
            timerRunning || isTimerPaused -> {
                cancelSafe(NID_TIMER)
                val remain = if (isTimerPaused) pausedRemainingMs
                else (timerEndElapsed - SystemClock.elapsedRealtime())

                startOrSwitchForeground(Leader.TIMER, buildTimerNotificationSafe(remain.coerceAtLeast(0L)))
            }
            stopwatchRunning -> {
                cancelSafe(NID_STOPWATCH)
                val elapsed = (SystemClock.elapsedRealtime() - stopwatchBase).coerceAtLeast(0L)
                startOrSwitchForeground(Leader.STOPWATCH, buildStopwatchNotification(elapsed))
            }
            stopwatch2Running -> {
                cancelSafe(NID_STOPWATCH2)
                val elapsed = (SystemClock.elapsedRealtime() - stopwatch2Base).coerceAtLeast(0L)
                startOrSwitchForeground(Leader.STOPWATCH2, buildStopwatch2Notification(elapsed))
            }
            extraRunning -> {
                promoteExtraToForeground()
            }

            else -> {
                // ✅ 아무 것도 실행 중이 아니면 Foreground/알림을 정리하고 서비스 종료
                foregroundLeader = null
                cancelSafe(NID_TIMER)
                cancelSafe(NID_STOPWATCH)
                cancelSafe(NID_STOPWATCH2)
                cancelSafe(EXTRA_SUMMARY_ID)

                cancelKeepAliveAlarm()

                if (isInForeground) {
                    runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                        } else {
                            @Suppress("DEPRECATION")
                            stopForeground(true)
                        }
                    }
                    isInForeground = false
                }
                // 리더별 Foreground ID들도 모두 정리
                cancelSafe(FOREGROUND_ID_TIMER)
                cancelSafe(FOREGROUND_ID_EXTRA)
                cancelSafe(FOREGROUND_ID_STOPWATCH)
                cancelSafe(FOREGROUND_ID_STOPWATCH2)
                currentForegroundId = -1
                stopSelf()
            }
        }
    }

    // ===================== Notifications =====================
    private fun notifyTimer(remainingMs: Long) {
        // 타이머 알림은 ID를 하나(FOREGROUND_ID_TIMER)로 통일해서 중복 노출을 원천 차단.
        // 동일 ID로 in-place 갱신해 일시정지/재개 시 알림 카드가 접히거나 깜빡이지 않게 한다.
        notifySafe(FOREGROUND_ID_TIMER, buildTimerNotificationSafe(remainingMs))
    }

    private fun cancelTimerNotification() {
        cancelSafe(NID_TIMER)
        cancelSafe(FOREGROUND_ID_TIMER)
    }

    private fun notifyStopwatch(elapsedMs: Long) {
        val id = if (foregroundLeader == Leader.STOPWATCH) FOREGROUND_ID_STOPWATCH else NID_STOPWATCH
        if (id == FOREGROUND_ID_STOPWATCH) {
            // foreground로 표시될 때는 백그라운드용 스톱워치 알림을 제거해 중복을 방지
            cancelSafe(NID_STOPWATCH)
        }
        notifySafe(id, buildStopwatchNotification(elapsedMs))
    }

    private fun cancelStopwatchNotification() {
        val id = if (foregroundLeader == Leader.STOPWATCH) FOREGROUND_ID_STOPWATCH else NID_STOPWATCH
        cancelSafe(id)
    }

    private fun notifyStopwatch2(elapsedMs: Long) {
        val id = if (foregroundLeader == Leader.STOPWATCH2) FOREGROUND_ID_STOPWATCH2 else NID_STOPWATCH2
        if (id == FOREGROUND_ID_STOPWATCH2) {
            cancelSafe(NID_STOPWATCH2)
        }
        notifySafe(id, buildStopwatch2Notification(elapsedMs))
    }

    private fun cancelStopwatch2Notification() {
        val id = if (foregroundLeader == Leader.STOPWATCH2) FOREGROUND_ID_STOPWATCH2 else NID_STOPWATCH2
        cancelSafe(id)
    }

    /**
     * 메인 타이머 알림:
     * - 갤럭시 타이머처럼 굵고 큰 카운트다운 숫자(RemoteViews Chronometer)를 보여주고,
     *   접힘/펼침(v / ^)과 하단 버튼(일시정지/다시시작, 중지)은 시스템 표준 DecoratedCustomViewStyle + addAction으로 처리한다.
     * - 실행 중 시간은 SystemUI Chronometer가 직접 갱신하므로 매초 notify()를 호출하지 않는다.
     */
    private fun buildTimerNotificationSafe(remainingMs: Long): Notification {
        val lCtx = AppLanguagePrefs.wrapContext(this)
        val safeRemain = remainingMs.coerceAtLeast(0L)
        val running = (timerJob != null) && !isTimerPaused
        val baseElapsed = SystemClock.elapsedRealtime() + safeRemain
        val infoLine = buildTimerInfoLine(timerTotalDurationMs, timerEndAtWall, running)
            .ifBlank {
                if (running) lCtx.getString(R.string.status_running) else lCtx.getString(R.string.status_paused)
            }

        val notifTitle = formatNotificationTimerTitle(lCtx, timerLabel)
        val compact = RemoteViews(packageName, R.layout.notification_timer_compact).apply {
            setTextViewText(R.id.title, notifTitle)
            setTextViewText(R.id.subtitle, infoLine)
            setChronometerCountDown(R.id.chronometer, true)
            setChronometer(R.id.chronometer, baseElapsed, null, running)
            if (running) {
                setViewVisibility(R.id.chronometer, View.VISIBLE)
                setViewVisibility(R.id.paused_time, View.GONE)
            } else {
                setViewVisibility(R.id.chronometer, View.GONE)
                setTextViewText(R.id.paused_time, formatChronometerText(safeRemain))
                setViewVisibility(R.id.paused_time, View.VISIBLE)
            }
        }

        val expanded = RemoteViews(packageName, R.layout.notification_timer_expanded).apply {
            setTextViewText(R.id.subtitle_big, infoLine)
            setChronometerCountDown(R.id.chronometer_big, true)
            setChronometer(R.id.chronometer_big, baseElapsed, null, running)
            if (running) {
                setViewVisibility(R.id.chronometer_big, View.VISIBLE)
                setViewVisibility(R.id.paused_time_big, View.GONE)
            } else {
                setViewVisibility(R.id.chronometer_big, View.GONE)
                setTextViewText(R.id.paused_time_big, formatChronometerText(safeRemain))
                setViewVisibility(R.id.paused_time_big, View.VISIBLE)
            }
        }

        val deleteIntent = Intent(this, com.krdonon.timer.NotificationDismissReceiver::class.java).apply {
            action = com.krdonon.timer.NotificationDismissReceiver.ACTION_DISMISS_TIMER
        }
        val deletePi = PendingIntent.getBroadcast(
            this, 2101, deleteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val fallbackTitle = if (running) {
            notifTitle
        } else {
            "$notifTitle  ${formatChronometerText(safeRemain)}"
        }

        val builder = NotificationCompat.Builder(this, TIMER_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(fallbackTitle)
            .setContentText(infoLine)
            .setSubText(notifTitle)
            .setGroup(TIMER_NOTIFICATION_GROUP)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setUsesChronometer(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(mainPendingIntent(MainActivity.ACTION_OPEN_TIMER))
            .setDeleteIntent(deletePi)
            .setAutoCancel(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(compact)
            .setCustomBigContentView(expanded)

        if (running) {
            builder.addAction(
                R.drawable.ic_pause,
                lCtx.getString(R.string.btn_pause),
                serviceActionPendingIntent(ACTION_PAUSE_TIMER)
            )
        } else if (safeRemain > 0L) {
            builder.addAction(
                R.drawable.ic_play,
                lCtx.getString(R.string.btn_resume),
                serviceActionPendingIntent(ACTION_RESUME_TIMER)
            )
        }
        builder.addAction(
            R.drawable.ic_stop,
            lCtx.getString(R.string.btn_stop),
            serviceActionPendingIntent(ACTION_STOP_TIMER)
        )

        return builder.build()
    }

    private fun formatChronometerText(msInput: Long): String {
        val totalSec = msInput.coerceAtLeast(0L) / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.getDefault(), "%02d:%02d", m, s)
        }
    }

    /**
     * 스톱워치 알림의 시간은 SystemUI 상단 헤더 chronometer와 본문 텍스트를
     * 동시에 사용하지 않는다.
     *
     * 기존 방식은:
     *  - 헤더의 작은 chronometer = SystemUI가 직접 갱신하므로 정확함
     *  - 본문의 "경과 시간 ..." = 서비스 notify 주기(약 1초)로 갱신되어 1초가량 늦어 보임
     *
     * 그래서 헤더 시간은 숨기고(setShowWhen(false)), 같은 elapsedRealtime base를 사용하는
     * RemoteViews Chronometer를 본문에 크게 표시한다. 이 Chronometer는 SystemUI가 직접
     * 갱신하므로 기존 상단 작은 시간과 같은 기준으로 움직이며 중복 표시도 사라진다.
     */
    private fun buildRunningStopwatchNotification(
        title: String,
        isSecond: Boolean,
        elapsedMs: Long,
        stableBaseElapsed: Long,
        hasStableBase: Boolean,
        notificationGroup: String
    ): Notification {
        val nowElapsed = SystemClock.elapsedRealtime()
        val chronometerBase = if (hasStableBase) {
            stableBaseElapsed
        } else {
            nowElapsed - elapsedMs.coerceAtLeast(0L)
        }

        val compact = RemoteViews(packageName, R.layout.notification_stopwatch_compact).apply {
            setTextViewText(R.id.stopwatch_notification_title, title)
            setChronometer(
                R.id.stopwatch_notification_chronometer,
                chronometerBase,
                "%s",
                true
            )
        }

        val expanded = RemoteViews(packageName, R.layout.notification_stopwatch_expanded).apply {
            setChronometer(
                R.id.stopwatch_notification_chronometer,
                chronometerBase,
                "%s",
                true
            )
        }

        val actionDismiss = if (isSecond) {
            com.krdonon.timer.NotificationDismissReceiver.ACTION_DISMISS_STOPWATCH2
        } else {
            com.krdonon.timer.NotificationDismissReceiver.ACTION_DISMISS_STOPWATCH
        }
        val reqCode = if (isSecond) 2103 else 2102
        val deleteIntent = Intent(this, com.krdonon.timer.NotificationDismissReceiver::class.java).apply {
            action = actionDismiss
        }
        val deletePi = PendingIntent.getBroadcast(
            this, reqCode, deleteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, STOPWATCH_CHANNEL)
            .setContentTitle(title)
            .setGroup(notificationGroup)
            .setSubText(title)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setUsesChronometer(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(mainPendingIntent(MainActivity.ACTION_OPEN_STOPWATCH))
            .setDeleteIntent(deletePi)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(compact)
            .setCustomBigContentView(expanded)
            .build()
    }

    private fun buildStopwatchNotification(elapsedMs: Long): Notification {
        val lCtx = AppLanguagePrefs.wrapContext(this)
        return buildRunningStopwatchNotification(
            title = lCtx.getString(R.string.tab_stopwatch),
            isSecond = false,
            elapsedMs = elapsedMs,
            stableBaseElapsed = stopwatchBase,
            hasStableBase = stopwatchJob != null,
            notificationGroup = STOPWATCH_NOTIFICATION_GROUP
        )
    }

    private fun buildStopwatch2Notification(elapsedMs: Long): Notification {
        val lCtx = AppLanguagePrefs.wrapContext(this)
        return buildRunningStopwatchNotification(
            title = lCtx.getString(R.string.stopwatch_2_title),
            isSecond = true,
            elapsedMs = elapsedMs,
            stableBaseElapsed = stopwatch2Base,
            hasStableBase = stopwatch2Job != null,
            notificationGroup = STOPWATCH2_NOTIFICATION_GROUP
        )
    }

    private fun buildExtraNotification(id: String, label: String, remainingMs: Long): Notification {
        val lCtx = AppLanguagePrefs.wrapContext(this)
        val state = extraTimers[id]
        val safeRemain = remainingMs.coerceAtLeast(0L)
        val running = state != null && !state.isPaused
        val endAt = state?.endAtWall ?: (System.currentTimeMillis() + safeRemain)
        val total = state?.totalDurationMs ?: safeRemain
        val baseElapsed = SystemClock.elapsedRealtime() + safeRemain

        val infoLine = buildTimerInfoLine(total, endAt, running)
            .ifBlank {
                if (running) lCtx.getString(R.string.status_running) else lCtx.getString(R.string.status_paused)
            }

        val notifTitle = formatNotificationTimerTitle(lCtx, label)
        val compact = RemoteViews(packageName, R.layout.notification_timer_compact).apply {
            setTextViewText(R.id.title, notifTitle)
            setTextViewText(R.id.subtitle, infoLine)
            setChronometerCountDown(R.id.chronometer, true)
            setChronometer(R.id.chronometer, baseElapsed, null, running)
            if (running) {
                setViewVisibility(R.id.chronometer, View.VISIBLE)
                setViewVisibility(R.id.paused_time, View.GONE)
            } else {
                setViewVisibility(R.id.chronometer, View.GONE)
                setTextViewText(R.id.paused_time, formatChronometerText(safeRemain))
                setViewVisibility(R.id.paused_time, View.VISIBLE)
            }
        }

        val expanded = RemoteViews(packageName, R.layout.notification_timer_expanded).apply {
            setTextViewText(R.id.subtitle_big, infoLine)
            setChronometerCountDown(R.id.chronometer_big, true)
            setChronometer(R.id.chronometer_big, baseElapsed, null, running)
            if (running) {
                setViewVisibility(R.id.chronometer_big, View.VISIBLE)
                setViewVisibility(R.id.paused_time_big, View.GONE)
            } else {
                setViewVisibility(R.id.chronometer_big, View.GONE)
                setTextViewText(R.id.paused_time_big, formatChronometerText(safeRemain))
                setViewVisibility(R.id.paused_time_big, View.VISIBLE)
            }
        }

        val fixedWhen = extraWhen[id] ?: System.currentTimeMillis()
        val order = extraOrder[id] ?: 0
        val sortKey = String.format(Locale.US, "%06d", Int.MAX_VALUE - order)

        val deleteIntent = Intent(this, com.krdonon.timer.NotificationDismissReceiver::class.java).apply {
            action = com.krdonon.timer.NotificationDismissReceiver.ACTION_DISMISS_EXTRA
            putExtra(com.krdonon.timer.NotificationDismissReceiver.EXTRA_ID, id)
        }
        val deletePi = PendingIntent.getBroadcast(
            this, 2104 + (id.hashCode() and 0x7FFF), deleteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val fallbackTitle = if (running) notifTitle else "$notifTitle  ${formatChronometerText(safeRemain)}"

        val builder = NotificationCompat.Builder(this, EXTRA_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(fallbackTitle)
            .setContentText(infoLine)
            .setSubText(notifTitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setUsesChronometer(false)
            .setWhen(fixedWhen)
            .setGroup(EXTRA_GROUP)
            .setSortKey(sortKey)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(mainPendingIntent(MainActivity.ACTION_OPEN_TIMER))
            .setDeleteIntent(deletePi)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(compact)
            .setCustomBigContentView(expanded)

        if (running) {
            builder.addAction(
                R.drawable.ic_pause,
                lCtx.getString(R.string.btn_pause),
                extraActionPendingIntent(ACTION_PAUSE_EXTRA, id)
            )
        } else if (safeRemain > 0L) {
            builder.addAction(
                R.drawable.ic_play,
                lCtx.getString(R.string.btn_resume),
                extraActionPendingIntent(ACTION_RESUME_EXTRA, id)
            )
        }
        builder.addAction(
            R.drawable.ic_stop,
            lCtx.getString(R.string.btn_stop),
            extraActionPendingIntent(ACTION_STOP_EXTRA, id)
        )

        return builder.build()
    }

    private fun extraActionPendingIntent(action: String, id: String): PendingIntent {
        val i = Intent(this, ClockService::class.java).apply {
            this.action = action
            putExtra(EXTRA_ID, id)
        }
        val hash = id.hashCode() and 0x1FFF
        val reqCode = when (action) {
            ACTION_PAUSE_EXTRA -> 31000 + hash
            ACTION_RESUME_EXTRA -> 39000 + hash
            ACTION_STOP_EXTRA -> 47000 + hash
            else -> 55000 + hash
        }
        return PendingIntent.getService(
            this,
            reqCode,
            i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun publishExtraState(
        id: String,
        state: String,
        remainMs: Long,
        endAtWall: Long,
        label: String,
        totalDurationMs: Long,
        locked: Boolean = false
    ) {
        val intent = Intent(ACTION_EXTRA_STATE).apply {
            putExtra(EXTRA_ID, id)
            putExtra(EXTRA_STATE, state)
            putExtra(EXTRA_REMAIN_MS, remainMs.coerceAtLeast(0L))
            putExtra(EXTRA_TIMER_END_AT_WALL, endAtWall)
            putExtra(EXTRA_LABEL, label)
            putExtra(EXTRA_TOTAL_DURATION_MS, totalDurationMs)
            putExtra(EXTRA_LOCKED, locked)
            setPackage(packageName)
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        }
        sendBroadcast(intent)
    }

    // ========== 상태 송출 유틸 ==========
    private fun publishTimerState(state: String, remainMs: Long, force: Boolean = false) {
        val remain = remainMs.coerceAtLeast(0L)

        // 🔹 강제 전송이 아니면 중복 체크
        if (!force && state == lastPublishedState && remain == lastPublishedRemain) {
            return
        }

        lastPublishedState = state
        lastPublishedRemain = remain

        // SharedPreferences에 상태 저장
        getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_STATE, state)
            .putLong(KEY_LAST_REMAIN, remain)
            .putLong(KEY_LAST_SESSION_ID, timerSessionId)
            .commit() // 🔹 apply() 대신 commit()으로 즉시 저장

        // 명시적 브로드캐스트 전송
        val intent = Intent(ACTION_TIMER_STATE).apply {
            putExtra(EXTRA_STATE, state)
            putExtra(EXTRA_REMAIN_MS, remain)
            putExtra(EXTRA_SESSION_ID, timerSessionId)
            if (state == STATE_RUNNING) {
                // ELAPSED_REALTIME 기반 종료시각을 같이 보내서 UI에서 프레임 단위로 부드럽게 표시 가능
                putExtra(EXTRA_END_ELAPSED, timerEndElapsed)
            }
            setPackage(packageName)
            // 🔹 플래그 추가로 안정성 향상
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        }
        sendBroadcast(intent)

        if (force) lastPublishMs = SystemClock.elapsedRealtime()

        if (state == STATE_RUNNING) {
            AppLog.dProgress(
                applicationContext,
                "ClockService",
                "broadcast_sent_running",
                timerSessionId,
                remain,
                bucketSec = 15,
                finalCountdownSec = 5,
                message = "broadcast sent state=$state remain=$remain session=$timerSessionId"
            )
        } else {
            AppLog.d(applicationContext, "ClockService", "broadcast sent state=$state remain=$remain session=$timerSessionId")
        }
    }

    private fun publishTimerTickIfNeeded(remainMs: Long) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastPublishMs >= 1000L) {
            publishTimerState(STATE_RUNNING, remainMs, force = false)
            lastPublishMs = now
        }
    }

    // ========== 공통 유틸 ==========
    private fun mainPendingIntent(action: String?): PendingIntent {
        val open = Intent(this, MainActivity::class.java).apply {
            if (action != null) this.action = action

            // 어떤 화면(스톱워치/타이머)로 들어갈지 명확히 전달
            putExtra("open_tab_action", action ?: "")

            // 알림을 눌러 진입했음을 전달 (알림 갱신 잠시 중단)
            putExtra("from_notification", true)

            // 기존 Activity가 있으면 재사용(singleTop) + 최상단으로 올림(clearTop)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        // ⚠️ PendingIntent는 (requestCode + Intent)이 같으면 서로 덮어쓴다.
        // 알림 종류(타이머/스톱워치/기본)에 따라 requestCode를 분리해서
        // "타이머 알림을 눌렀는데 스톱워치로 열리는" 문제를 방지한다.
        val requestCode = when (action) {
            MainActivity.ACTION_OPEN_TIMER -> 2001
            MainActivity.ACTION_OPEN_STOPWATCH -> 2002
            else -> 2000
        }

        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(this, requestCode, open, flags)
    }

    // 🔹 개선된 PendingIntent 생성: 고유한 requestCode 사용
    private fun serviceActionPendingIntent(action: String): PendingIntent {
        val i = Intent(this, ClockService::class.java).apply {
            this.action = action
            // 🔹 액션을 확실히 전달하기 위한 추가 데이터
            putExtra("action_timestamp", System.currentTimeMillis())
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        // 🔹 각 액션마다 다른 requestCode 사용하여 충돌 방지
        val requestCode = when (action) {
            ACTION_PAUSE_TIMER -> 1001
            ACTION_RESUME_TIMER -> 1002
            ACTION_STOP_TIMER -> 1003
            else -> action.hashCode()
        }

        return PendingIntent.getService(this, requestCode, i, flags)
    }

    private fun formatHMS(msInput: Long): String {
        val ms = msInput.coerceAtLeast(0L)
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", h, m, s)
    }



    // ========== 표시 포맷 유틸 (알림/화면 공통 컨셉) ==========
    private fun formatDurationKorean(durationMs: Long): String {
        val lCtx = AppLanguagePrefs.wrapContext(this)
        val ms = durationMs.coerceAtLeast(0L)
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60

        val unitH = lCtx.getString(R.string.unit_hour_short)
        val unitM = lCtx.getString(R.string.unit_min_short)
        val unitS = lCtx.getString(R.string.unit_sec_short)

        val parts = mutableListOf<String>()
        if (h > 0) parts += "$h$unitH"
        if (m > 0) parts += "$m$unitM"
        if ((h == 0L && m == 0L) || s > 0) {
            parts += "$s$unitS"
        }
        return if (parts.isEmpty()) "0$unitS" else parts.joinToString(" ")
    }

    private fun formatEndAtKorean(endAtMillis: Long): String {
        val lCtx = AppLanguagePrefs.wrapContext(this)
        val locale = AppLanguagePrefs.getEffectiveLocale(lCtx)
        val now = java.util.Calendar.getInstance()
        val today0 = (now.clone() as java.util.Calendar).apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis

        val end = java.util.Calendar.getInstance().apply { timeInMillis = endAtMillis }
        val end0 = (end.clone() as java.util.Calendar).apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis

        val diffDays = ((end0 - today0) / 86_400_000L).toInt()

        val date = java.util.Date((endAtMillis / 60_000L) * 60_000L)
        val timeFmt = java.text.SimpleDateFormat(lCtx.getString(R.string.notif_date_format_time), locale)
        val dayFmt = java.text.SimpleDateFormat(lCtx.getString(R.string.notif_date_format_day), locale)

        return when (diffDays) {
            0 -> timeFmt.format(date)
            1 -> lCtx.getString(R.string.date_tomorrow_fmt, dayFmt.format(date), timeFmt.format(date))
            else -> "${dayFmt.format(date)} ${timeFmt.format(date)}"
        }
    }

    private fun buildTimerInfoLine(totalDurationMs: Long, endAtMillis: Long, running: Boolean): String {
        val lCtx = AppLanguagePrefs.wrapContext(this)
        if (!running) {
            return if (totalDurationMs > 0L) {
                lCtx.getString(R.string.notif_paused_with_total, formatDurationShortKorean(totalDurationMs))
            } else {
                lCtx.getString(R.string.status_paused)
            }
        }
        if (endAtMillis <= 0L) return ""
        return if (totalDurationMs > 0L) {
            lCtx.getString(
                R.string.notif_end_with_total,
                formatDurationShortKorean(totalDurationMs),
                formatEndAtKorean(endAtMillis)
            )
        } else {
            lCtx.getString(R.string.notif_end_only, formatEndAtKorean(endAtMillis))
        }
    }

    private fun formatDurationShortKorean(durationMs: Long): String {
        val lCtx = AppLanguagePrefs.wrapContext(this)
        val ms = durationMs.coerceAtLeast(0L)
        val totalSec = (ms + 500L) / 1000L
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60

        val unitH = lCtx.getString(R.string.unit_hour_short)
        val unitM = lCtx.getString(R.string.unit_min_short)
        val unitS = lCtx.getString(R.string.unit_sec_short)

        val parts = mutableListOf<String>()
        if (h > 0) parts += "$h$unitH"
        if (m > 0) parts += "$m$unitM"
        if (h == 0L && m == 0L) {
            parts += "$s$unitS"
        }

        return if (parts.isEmpty()) "0$unitS" else parts.joinToString(" ")
    }

    private fun formatMainAlarmLabel(rawLabel: String?): String {
        val lCtx = AppLanguagePrefs.wrapContext(this)
        val trimmed = rawLabel?.trim().orEmpty()
        return if (trimmed.isEmpty() || trimmed == "타이머" || trimmed == "메인 타이머") {
            lCtx.getString(R.string.main_timer_default)
        } else {
            formatNotificationTimerTitle(lCtx, trimmed)
        }
    }

    private fun mainAlarmPendingIntent(endAtMillis: Long = -1L): PendingIntent {
        val intent = Intent(this, com.krdonon.timer.alarm.AlarmReceiver::class.java).apply {
            putExtra(com.krdonon.timer.alarm.AlarmService.EXTRA_LABEL, formatMainAlarmLabel(timerLabel))
            putExtra(com.krdonon.timer.alarm.AlarmService.EXTRA_SOURCE_TYPE, com.krdonon.timer.alarm.AlarmService.SOURCE_MAIN)
            putExtra(com.krdonon.timer.alarm.AlarmService.EXTRA_SOURCE_RAW_LABEL, timerLabel)
            putExtra(EXTRA_TIMER_END_AT_WALL, endAtMillis)
        }
        return PendingIntent.getBroadcast(
            this,
            MAIN_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun scheduleMainExactAlarm(triggerAtMillis: Long) {
        if (triggerAtMillis <= 0L) return
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = mainAlarmPendingIntent(triggerAtMillis)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
                } else {
                    am.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
                }
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
        } catch (_: SecurityException) {
            am.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        }
    }

    private fun cancelMainExactAlarm() {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = mainAlarmPendingIntent()
        runCatching {
            am.cancel(pi)
            pi.cancel()
        }
    }

    private fun canPostNotifications(): Boolean {
        return if (Build.VERSION.SDK_INT >= 33) {
            ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
        } else true
    }

    @SuppressLint("MissingPermission")
    private fun notifySafe(id: Int, notification: Notification) {
        if (!canPostNotifications()) return
        if (SystemClock.elapsedRealtime() < suspendNotifyUntilElapsed) return
        runCatching { NotificationManagerCompat.from(this).notify(id, notification) }
    }

    private fun cancelSafe(id: Int) {
        runCatching { NotificationManagerCompat.from(this).cancel(id) }
    }

    fun onNotificationDismissed(type: String, extraId: String?) {
        scope.launch {
            delay(1000L) // 사용자가 스와이프한 후 잠시 뒤(1초) 활성 여부 판단 후 복원
            when (type) {
                DISMISS_TYPE_TIMER -> {
                    val running = (timerJob != null) && !isTimerPaused
                    val active = running || isTimerPaused
                    if (active) {
                        val remain = currentTimerRemainingMs()
                        if (running || remain > 0L) {
                            AppLog.i(applicationContext, "ClockService", "Timer notification was dismissed while active; restoring")
                            notifyTimer(remain)
                        }
                    }
                }
                DISMISS_TYPE_STOPWATCH -> {
                    if (stopwatchJob != null) {
                        AppLog.i(applicationContext, "ClockService", "Stopwatch notification was dismissed while running; restoring")
                        notifyStopwatch(currentStopwatchElapsedMs())
                    }
                }
                DISMISS_TYPE_STOPWATCH2 -> {
                    if (stopwatch2Job != null) {
                        AppLog.i(applicationContext, "ClockService", "Stopwatch2 notification was dismissed while running; restoring")
                        notifyStopwatch2(currentStopwatch2ElapsedMs())
                    }
                }
                DISMISS_TYPE_EXTRA -> {
                    val now = SystemClock.elapsedRealtime()
                    if (extraId != null) {
                        val timer = extraTimers[extraId]
                        if (timer != null && (timer.isPaused || (timer.job != null && timer.endElapsed > now))) {
                            val remain = currentExtraRemainingMs(timer)
                            AppLog.i(applicationContext, "ClockService", "Extra timer notification was dismissed while active; restoring: $extraId")
                            notifySafe(activeExtraNotifyId(timer.id), buildExtraNotification(timer.id, timer.label, remain))
                        }
                    } else {
                        val activeExtras = extraTimers.values.filter { it.isPaused || (it.job != null && it.endElapsed > now) }
                        activeExtras.forEach { timer ->
                            val remain = currentExtraRemainingMs(timer)
                            notifySafe(activeExtraNotifyId(timer.id), buildExtraNotification(timer.id, timer.label, remain))
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val DISMISS_TYPE_TIMER = "TIMER"
        const val DISMISS_TYPE_STOPWATCH = "STOPWATCH"
        const val DISMISS_TYPE_STOPWATCH2 = "STOPWATCH2"
        const val DISMISS_TYPE_EXTRA = "EXTRA"

        private var instance: ClockService? = null

        fun handleNotificationDismissed(type: String, extraId: String? = null) {
            instance?.onNotificationDismissed(type, extraId)
        }

        private const val ACTION_START_TIMER = "com.krdonon.timer.action.START_TIMER"
        private const val ACTION_UPDATE_MAIN_LABEL = "com.krdonon.timer.action.UPDATE_MAIN_LABEL"
        private const val ACTION_MAIN_TIMER_ALARM_FIRED = "com.krdonon.timer.action.MAIN_TIMER_ALARM_FIRED"
        private const val ACTION_STOP_TIMER = "com.krdonon.timer.action.STOP_TIMER"
        private const val ACTION_PAUSE_TIMER = "com.krdonon.timer.action.PAUSE_TIMER"
        private const val ACTION_RESUME_TIMER = "com.krdonon.timer.action.RESUME_TIMER"
        private const val ACTION_START_STOPWATCH = "com.krdonon.timer.action.START_STOPWATCH"
        private const val ACTION_PAUSE_STOPWATCH = "com.krdonon.timer.action.PAUSE_STOPWATCH"
        private const val ACTION_STOP_STOPWATCH = "com.krdonon.timer.action.STOP_STOPWATCH"
        private const val ACTION_START_STOPWATCH2 = "com.krdonon.timer.action.START_STOPWATCH2"
        private const val ACTION_PAUSE_STOPWATCH2 = "com.krdonon.timer.action.PAUSE_STOPWATCH2"
        private const val ACTION_RESET_STOPWATCH2 = "com.krdonon.timer.action.RESET_STOPWATCH2"
        private const val ACTION_START_EXTRA = "com.krdonon.timer.action.START_EXTRA"
        private const val ACTION_SET_EXTRA_LOCKED = "com.krdonon.timer.action.SET_EXTRA_LOCKED"
        private const val ACTION_PAUSE_EXTRA = "com.krdonon.timer.action.PAUSE_EXTRA"
        private const val ACTION_RESUME_EXTRA = "com.krdonon.timer.action.RESUME_EXTRA"
        private const val ACTION_STOP_EXTRA = "com.krdonon.timer.action.STOP_EXTRA"
        private const val ACTION_EXTRA_TIMER_ALARM_FIRED = "com.krdonon.timer.action.EXTRA_TIMER_ALARM_FIRED"
        const val ACTION_EXTRA_STATE = "com.krdonon.timer.action.EXTRA_STATE"
        private const val ACTION_STOP_ALL = "com.krdonon.timer.action.STOP_ALL"
        private const val ACTION_KEEP_ALIVE = "com.krdonon.timer.action.KEEP_ALIVE"
        private const val ACTION_RESTORE_PERSISTED = "com.krdonon.timer.action.RESTORE_PERSISTED"
        const val ACTION_SUSPEND_NOTIFY_UPDATES = "com.krdonon.timer.action.SUSPEND_NOTIFY_UPDATES"
        private const val ACTION_REFRESH_LANGUAGE = "com.krdonon.timer.action.REFRESH_LANGUAGE"
        private const val ACTION_RESCHEDULE_PRE_ALARMS = "com.krdonon.timer.action.RESCHEDULE_PRE_ALARMS"

        // AlarmReceiver -> ClockService 종료 통지용
        const val EXTRA_TIMER_END_AT_WALL = "timer_end_at_wall"
        private const val MAIN_ALARM_REQUEST_CODE = 10011

        private const val EXTRA_DURATION_MS = "duration_ms"
        private const val EXTRA_IS_RESUME = "is_resume"
        private const val EXTRA_TOTAL_DURATION_MS = "total_duration_ms"
        private const val EXTRA_TARGET_AT_WALL = "target_at_wall"
        private const val EXTRA_STOPWATCH_BASE = "stopwatch_base"
        private const val EXTRA_STOPWATCH_ELAPSED = "stopwatch_elapsed"
        private const val EXTRA_STOPWATCH2_BASE = "stopwatch2_base"
        private const val EXTRA_STOPWATCH2_ELAPSED = "stopwatch2_elapsed"
        const val EXTRA_ID = "id"
        const val EXTRA_LABEL = "label"
        const val EXTRA_LOCKED = "locked"
        const val EXTRA_SUSPEND_MS = "suspend_ms"

        // ✅ Foreground 알림 ID를 리더별로 분리한다.
        // (실기기에서 startForeground 업데이트가 드롭되면 이전 RemoteViews(타이머)가 남아
        // Chronometer가 음수로 내려가는 현상을 근본적으로 차단)
        const val FOREGROUND_ID_TIMER = 42
        const val FOREGROUND_ID_EXTRA = 43
        const val FOREGROUND_ID_STOPWATCH = 44
        const val FOREGROUND_ID_STOPWATCH2 = 45
        // NOTE: Foreground/Background를 다른 ID로 쓰면 실기기에서 "타이머 알림 2개"처럼 보일 수 있어 동일 ID로 통일
        // 타이머만 Foreground ID와 통일해 중복 알림을 막고,
        // 스톱워치는 별도 일반 알림 ID를 유지해서 타이머와 동시에 표시되도록 한다.
        private const val NID_TIMER = FOREGROUND_ID_TIMER
        private const val NID_STOPWATCH = 1002
        private const val NID_STOPWATCH2 = 1003
        private const val EXTRA_BASE_NID = 2000
        const val EXTRA_SUMMARY_ID = 2999

        private const val TIMER_CHANNEL = "timer_channel_v2"
        private const val STOPWATCH_CHANNEL = "stopwatch_channel"
        private const val EXTRA_CHANNEL = "extra_timer_channel"

        // 메인 타이머와 스톱워치는 같은 앱의 알림이지만 서로 다른 명시적 group key를 사용한다.
        // 일부 SystemUI가 동일 앱의 ongoing 알림을 자동으로 한 묶음처럼 처리하며 대표 알림을
        // 번갈아 바꾸는 현상을 방지하기 위한 값이다.
        private const val TIMER_NOTIFICATION_GROUP = "main_timer_notification_group"
        private const val STOPWATCH_NOTIFICATION_GROUP = "stopwatch_notification_group"
        private const val STOPWATCH2_NOTIFICATION_GROUP = "stopwatch2_notification_group"
        private const val EXTRA_GROUP = "extra_timer_group"

        internal const val PERSIST_PREFS_STATIC = "clock_persist_prefs"
        internal const val KEY_EXTRA_TIMERS_JSON_STATIC = "extra_timers_json"
        private const val KEY_TIMER_END_ELAPSED_STATIC = "timer_end_elapsed"
        private const val KEY_TIMER_PAUSED_STATIC = "timer_paused"
        private const val KEY_TIMER_PAUSED_REMAIN_STATIC = "timer_paused_remain"
        private const val KEY_STOPWATCH_RUNNING_STATIC = "stopwatch_running"
        private const val KEY_STOPWATCH2_RUNNING_STATIC = "stopwatch2_running"

        fun isMainTimerActive(context: Context): Boolean {
            ClockPersistReconciler.reconcileIfRebooted(context)
            val prefs = context.applicationContext.getSharedPreferences(PERSIST_PREFS_STATIC, Context.MODE_PRIVATE)
            val paused = prefs.getBoolean(KEY_TIMER_PAUSED_STATIC, false)
            if (paused) {
                return prefs.getLong(KEY_TIMER_PAUSED_REMAIN_STATIC, 0L) > 0L
            }
            val endElapsed = prefs.getLong(KEY_TIMER_END_ELAPSED_STATIC, 0L)
            return endElapsed > SystemClock.elapsedRealtime()
        }

        fun isExtraTimerActive(context: Context, id: String): Boolean {
            ClockPersistReconciler.reconcileIfRebooted(context)
            val prefs = context.applicationContext.getSharedPreferences(PERSIST_PREFS_STATIC, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_EXTRA_TIMERS_JSON_STATIC, null) ?: return false
            return runCatching {
                val arr = JSONArray(raw)
                val nowElapsed = SystemClock.elapsedRealtime()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    if (obj.optString("id") == id) {
                        val paused = obj.optBoolean("isPaused", false)
                        val pausedRemain = obj.optLong("pausedRemainingMs", 0L)
                        val endElapsed = obj.optLong("endElapsed", 0L)
                        return@runCatching (paused && pausedRemain > 0L) || (!paused && endElapsed > nowElapsed)
                    }
                }
                false
            }.getOrDefault(false)
        }

        fun hasActiveWork(context: Context): Boolean {
            ClockPersistReconciler.reconcileIfRebooted(context)
            val prefs = context.getSharedPreferences(PERSIST_PREFS_STATIC, Context.MODE_PRIVATE)
            val timerEndElapsed = prefs.getLong(KEY_TIMER_END_ELAPSED_STATIC, 0L)
            val pausedRemain = prefs.getLong(KEY_TIMER_PAUSED_REMAIN_STATIC, 0L)
            val stopwatchRunning = prefs.getBoolean(KEY_STOPWATCH_RUNNING_STATIC, false)
            val stopwatch2Running = prefs.getBoolean(KEY_STOPWATCH2_RUNNING_STATIC, false)
            val extrasJson = prefs.getString(KEY_EXTRA_TIMERS_JSON_STATIC, null)

            val hasMainTimer = timerEndElapsed > 0L || pausedRemain > 0L
            val hasExtraTimers = !extrasJson.isNullOrBlank() && extrasJson != "[]"
            return hasMainTimer || hasExtraTimers || stopwatchRunning || stopwatch2Running
        }

        fun extraNotifyIdStatic(id: String): Int =
            EXTRA_BASE_NID + (id.hashCode() and 0x7fffffff) % 100

        fun formatNotificationTimerTitle(
            context: Context,
            rawLabel: String?,
            defaultFallback: String? = null
        ): String {
            val lCtx = AppLanguagePrefs.wrapContext(context)
            val base = defaultFallback ?: lCtx.getString(R.string.label_timer)
            val trimmed = rawLabel?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed == "타이머" || trimmed == "메인 타이머" || trimmed == "보조 타이머" ||
                trimmed == "Timer" || trimmed == "Main Timer" || trimmed == "Extra Timers"
            ) {
                return base
            }
            val prefix = lCtx.getString(R.string.label_timer)
            return if (trimmed.startsWith("$prefix ")) trimmed else "$prefix $trimmed"
        }

        fun refreshLanguageIfRunning(context: Context) {
            if (instance == null && !hasActiveWork(context.applicationContext)) return
            val i = Intent(context.applicationContext, ClockService::class.java).apply {
                action = ACTION_REFRESH_LANGUAGE
            }
            runCatching { context.applicationContext.startService(i) }
        }

        fun startTimer(context: Context, durationMs: Long, label: String = "", isResume: Boolean = false) {
            val i = Intent(context, ClockService::class.java).apply {
                action = ACTION_START_TIMER
                putExtra(EXTRA_DURATION_MS, durationMs)
                putExtra(EXTRA_LABEL, label)
                putExtra(EXTRA_IS_RESUME, isResume)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun reschedulePreAlarms(context: Context) {
            val appContext = context.applicationContext
            if (!com.krdonon.timer.alarm.TimerAlarmPrefs.isPreAlarmEnabled(appContext)) {
                com.krdonon.timer.alarm.PreAlarmScheduler.cancelAllActive(appContext)
            }
            if (instance != null) {
                val i = Intent(appContext, ClockService::class.java).apply {
                    action = ACTION_RESCHEDULE_PRE_ALARMS
                }
                runCatching { appContext.startService(i) }
            } else if (hasActiveWork(appContext)) {
                restoreIfActive(appContext)
            }
        }

        fun startTimerAt(context: Context, targetAtWallMs: Long, label: String = "") {
            val i = Intent(context, ClockService::class.java).apply {
                action = ACTION_START_TIMER
                putExtra(EXTRA_TARGET_AT_WALL, targetAtWallMs)
                putExtra(EXTRA_DURATION_MS, (targetAtWallMs - System.currentTimeMillis()).coerceAtLeast(0L))
                putExtra(EXTRA_LABEL, label)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun updateMainTimerLabel(context: Context, label: String) {
            val i = Intent(context, ClockService::class.java).apply {
                action = ACTION_UPDATE_MAIN_LABEL
                putExtra(EXTRA_LABEL, label)
            }
            runCatching { context.startService(i) }
        }

        fun stopTimer(context: Context) {
            val i = Intent(context, ClockService::class.java).apply { action = ACTION_STOP_TIMER }
            context.startService(i)
        }

        fun pauseTimer(context: Context) {
            val i = Intent(context, ClockService::class.java).apply { action = ACTION_PAUSE_TIMER }
            context.startService(i)
        }

        fun resumeTimer(context: Context) {
            val i = Intent(context, ClockService::class.java).apply { action = ACTION_RESUME_TIMER }
            context.startService(i)
        }

        fun startStopwatch(context: Context, baseElapsed: Long = 0L) {
            val i = Intent(context, ClockService::class.java).apply {
                action = ACTION_START_STOPWATCH
                putExtra(EXTRA_STOPWATCH_BASE, baseElapsed)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun pauseStopwatch(context: Context, elapsedMs: Long) {
            val i = Intent(context, ClockService::class.java).apply {
                action = ACTION_PAUSE_STOPWATCH
                putExtra(EXTRA_STOPWATCH_ELAPSED, elapsedMs)
            }
            context.startService(i)
        }

        fun stopStopwatch(context: Context) {
            val i = Intent(context, ClockService::class.java).apply { action = ACTION_STOP_STOPWATCH }
            context.startService(i)
        }

        fun startStopwatch2(context: Context, baseElapsed: Long = 0L) {
            val i = Intent(context, ClockService::class.java).apply {
                action = ACTION_START_STOPWATCH2
                putExtra(EXTRA_STOPWATCH2_BASE, baseElapsed)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun pauseStopwatch2(context: Context, elapsedMs: Long) {
            val i = Intent(context, ClockService::class.java).apply {
                action = ACTION_PAUSE_STOPWATCH2
                putExtra(EXTRA_STOPWATCH2_ELAPSED, elapsedMs)
            }
            context.startService(i)
        }

        fun resetStopwatch2(context: Context) {
            val i = Intent(context, ClockService::class.java).apply { action = ACTION_RESET_STOPWATCH2 }
            context.startService(i)
        }

        fun startExtraTimer(
            context: Context,
            id: String,
            label: String,
            durationMs: Long,
            totalDurationMs: Long = durationMs,
            locked: Boolean = false
        ) {
            val i = Intent(context, ClockService::class.java).apply {
                action = ACTION_START_EXTRA
                putExtra(EXTRA_ID, id)
                putExtra(EXTRA_LABEL, label)
                putExtra(EXTRA_DURATION_MS, durationMs)
                putExtra(EXTRA_TOTAL_DURATION_MS, totalDurationMs.coerceAtLeast(durationMs))
                putExtra(EXTRA_LOCKED, locked)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun setExtraLocked(context: Context, id: String, locked: Boolean) {
            val i = Intent(context, ClockService::class.java).apply {
                action = ACTION_SET_EXTRA_LOCKED
                putExtra(EXTRA_ID, id)
                putExtra(EXTRA_LOCKED, locked)
            }
            runCatching { context.startService(i) }
        }

        fun pauseExtraTimer(context: Context, id: String, remainingMs: Long) {
            val i = Intent(context, ClockService::class.java).apply {
                action = ACTION_PAUSE_EXTRA
                putExtra(EXTRA_ID, id)
                putExtra(EXTRA_DURATION_MS, remainingMs.coerceAtLeast(0L))
            }
            context.startService(i)
        }

        fun stopExtraTimer(context: Context, id: String) {
            val i = Intent(context, ClockService::class.java).apply {
                action = ACTION_STOP_EXTRA
                putExtra(EXTRA_ID, id)
            }
            context.startService(i)
        }

        fun stopAll(context: Context) {
            val i = Intent(context, ClockService::class.java).apply { action = ACTION_STOP_ALL }
            context.startService(i)
        }

        fun restoreIfActive(context: Context) {
            val appContext = context.applicationContext
            if (instance != null) return
            if (!hasActiveWork(appContext)) return
            val i = Intent(appContext, ClockService::class.java).apply {
                action = ACTION_RESTORE_PERSISTED
            }
            runCatching { ContextCompat.startForegroundService(appContext, i) }
        }

        /**
         * AlarmReceiver(정확 알람)에서 호출: 메인 타이머가 울리는 순간, 알림/상태를 확실히 정리.
         * endAtWallMs: 알람에 담긴 종료 시각(현재 타이머와 매칭 검증용)
         */
        fun onMainTimerAlarmFired(context: Context, endAtWallMs: Long) {
            val i = Intent(context, ClockService::class.java).apply {
                action = ACTION_MAIN_TIMER_ALARM_FIRED
                putExtra(EXTRA_TIMER_END_AT_WALL, endAtWallMs)
            }
            // 중요: 이 액션은 "정리/종료" 전용이다.
            // startForegroundService()로 올리면 서비스가 새로 생성된 경우 5초 안에
            // startForeground()를 호출해야 하는데, 종료 처리 경로에서는 그 보장이 없어
            // ForegroundServiceDidNotStartInTimeException 이 발생할 수 있다.
            // 따라서 일반 startService()로 전달하고, 실패 시에도 앱이 죽지 않도록 감싼다.
            runCatching { context.startService(i) }
        }

        fun onExtraTimerAlarmFired(context: Context, id: String) {
            val i = Intent(context, ClockService::class.java).apply {
                action = ACTION_EXTRA_TIMER_ALARM_FIRED
                putExtra(EXTRA_ID, id)
            }
            runCatching { context.startService(i) }
        }
    }

    // ===== Extra timer finish alarm =====
    private fun extraAlarmRequestCode(id: String): Int =
        EXTRA_ALARM_REQUEST_BASE + ((id.hashCode() and 0x7fffffff) % 10000)

    private fun scheduleExtraFinishAlarm(id: String, label: String, endAtElapsed: Long) {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, com.krdonon.timer.ExtraTimerAlarmReceiver::class.java).apply {
            action = ACTION_EXTRA_ALARM
            putExtra(EXTRA_ID, id)
            putExtra(EXTRA_LABEL, label)
        }
        val pi = PendingIntent.getBroadcast(
            this,
            extraAlarmRequestCode(id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // AlarmManager는 여기서 RTC로 스케줄링하고 있으므로, ELAPSED 기반 endAt을
        // 벽시계 시간으로 변환해서 등록한다.
        val nowElapsed = SystemClock.elapsedRealtime()
        val remain = (endAtElapsed - nowElapsed).coerceAtLeast(0L)
        val endAtWall = System.currentTimeMillis() + remain

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endAtWall, pi)
                } else {
                    // exact 권한이 없으면 best-effort
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endAtWall, pi)
                }
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endAtWall, pi)
            }
        } catch (_: Exception) {
            am.set(AlarmManager.RTC_WAKEUP, endAtWall, pi)
        }
    }

    private fun cancelExtraFinishAlarm(id: String) {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, com.krdonon.timer.ExtraTimerAlarmReceiver::class.java).apply {
            action = ACTION_EXTRA_ALARM
            putExtra(EXTRA_ID, id)
        }
        val pi = PendingIntent.getBroadcast(
            this,
            extraAlarmRequestCode(id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching { am.cancel(pi) }
        runCatching { pi.cancel() }
    }

}