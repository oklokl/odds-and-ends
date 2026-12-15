package com.krdonon.timer.alarm

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.krdonon.timer.AppLanguagePrefs
import com.krdonon.timer.R
import com.krdonon.timer.AppLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AlarmService : Service() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguagePrefs.wrapContext(newBase, forceFontScaleOne = false))
    }

    companion object {
        private const val CHANNEL_ID = "ALARM_CHANNEL_V5"
        private const val HISTORY_CHANNEL_ID = "ALARM_HISTORY_V1"
        private const val RINGING_GROUP = "timer_alarm_ringing_group"
        private const val HISTORY_GROUP = "alarm_history_group"
        private const val NOTIFICATION_ID = 987654
        private const val HISTORY_NOTIFICATION_ID = 987660

        const val ACTION_START = "com.krdonon.timer.alarm.ACTION_START"
        const val ACTION_STOP  = "com.krdonon.timer.alarm.ACTION_STOP"
        const val EXTRA_LABEL  = "extra_label"
        const val EXTRA_TRIGGERED_AT = "extra_triggered_at"
        const val EXTRA_SUPPRESS_HISTORY = "extra_suppress_history"
        const val EXTRA_SOURCE_TYPE = "extra_source_type"
        const val EXTRA_SOURCE_ID = "extra_source_id"
        const val EXTRA_SOURCE_RAW_LABEL = "extra_source_raw_label"
        const val EXTRA_SOURCE_LOCKED = "extra_source_locked"

        const val SOURCE_MAIN = "MAIN"
        const val SOURCE_EXTRA = "EXTRA"

        const val PREFS = "alarm_prefs"
        const val KEY_RINGING = "ringing"
        const val KEY_STARTED_FROM_KEYGUARD = "started_from_keyguard"
        const val KEY_RINGING_LABEL = "ringing_label"
        const val KEY_RINGING_AT_WALL = "ringing_at_wall"
        const val KEY_RINGING_SOURCE_TYPE = "ringing_source_type"
        const val KEY_RINGING_SOURCE_ID = "ringing_source_id"
        const val KEY_RINGING_SOURCE_RAW_LABEL = "ringing_source_raw_label"
        const val KEY_RINGING_SOURCE_LOCKED = "ringing_source_locked"

        const val KEY_ALERT_MODE = "key_alert_mode"
        const val MODE_VIBRATE = "VIBRATE"
        const val MODE_SOUND   = "SOUND"

        private val lock = Any()
        private val activeEntries = LinkedHashMap<String, RingingTimerEntry>()

        fun entryKey(sourceType: String, sourceId: String?, label: String = ""): String =
            if (sourceType == SOURCE_EXTRA) {
                "EXTRA:${sourceId?.takeIf { it.isNotBlank() } ?: label}"
            } else {
                SOURCE_MAIN
            }

        fun isRinging(context: Context): Boolean {
            if (synchronized(lock) { activeEntries.isNotEmpty() }) return true
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_RINGING, false)
        }

        fun getCurrentEntry(): RingingTimerEntry? =
            synchronized(lock) { activeEntries.values.firstOrNull() }

        fun createAlarmActivityIntent(context: Context): Intent? {
            val entry = getCurrentEntry()
            if (entry != null) {
                return Intent(context, AlarmActivity::class.java).apply {
                    putExtra(EXTRA_LABEL, entry.label)
                    putExtra(EXTRA_TRIGGERED_AT, entry.triggeredAtWall)
                    putExtra(EXTRA_SOURCE_TYPE, entry.sourceType)
                    if (!entry.sourceId.isNullOrBlank()) putExtra(EXTRA_SOURCE_ID, entry.sourceId)
                    if (entry.sourceRawLabel != null) putExtra(EXTRA_SOURCE_RAW_LABEL, entry.sourceRawLabel)
                    putExtra(EXTRA_SOURCE_LOCKED, entry.sourceLocked)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            }
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_RINGING, false)) return null
            val label = prefs.getString(KEY_RINGING_LABEL, null) ?: return null
            val triggeredAt = prefs.getLong(KEY_RINGING_AT_WALL, System.currentTimeMillis())
            val sourceType = prefs.getString(KEY_RINGING_SOURCE_TYPE, SOURCE_MAIN) ?: SOURCE_MAIN
            val sourceId = prefs.getString(KEY_RINGING_SOURCE_ID, null)
            val sourceRawLabel = prefs.getString(KEY_RINGING_SOURCE_RAW_LABEL, null)
            val sourceLocked = prefs.getBoolean(KEY_RINGING_SOURCE_LOCKED, false)
            return Intent(context, AlarmActivity::class.java).apply {
                putExtra(EXTRA_LABEL, label)
                putExtra(EXTRA_TRIGGERED_AT, triggeredAt)
                putExtra(EXTRA_SOURCE_TYPE, sourceType)
                if (!sourceId.isNullOrBlank()) putExtra(EXTRA_SOURCE_ID, sourceId)
                if (sourceRawLabel != null) putExtra(EXTRA_SOURCE_RAW_LABEL, sourceRawLabel)
                putExtra(EXTRA_SOURCE_LOCKED, sourceLocked)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        }

        fun start(
            context: Context,
            label: String,
            sourceType: String = SOURCE_MAIN,
            sourceId: String? = null,
            sourceRawLabel: String? = null,
            sourceLocked: Boolean = false,
        ) {
            val i = Intent(context, AlarmService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_LABEL, label)
                putExtra(EXTRA_SOURCE_TYPE, sourceType)
                if (!sourceId.isNullOrBlank()) putExtra(EXTRA_SOURCE_ID, sourceId)
                if (sourceRawLabel != null) putExtra(EXTRA_SOURCE_RAW_LABEL, sourceRawLabel)
                putExtra(EXTRA_SOURCE_LOCKED, sourceLocked)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(i)
                } else context.startService(i)
            } catch (_: Throwable) { forceStop(context) }
        }

        fun stop(
            context: Context,
            suppressHistory: Boolean = false,
            sourceType: String? = null,
            sourceId: String? = null,
            label: String? = null,
        ) {
            val i = Intent(context, AlarmService::class.java).apply {
                action = ACTION_STOP
                putExtra(EXTRA_SUPPRESS_HISTORY, suppressHistory)
                if (sourceType != null) putExtra(EXTRA_SOURCE_TYPE, sourceType)
                if (!sourceId.isNullOrBlank()) putExtra(EXTRA_SOURCE_ID, sourceId)
                if (!label.isNullOrBlank()) putExtra(EXTRA_LABEL, label)
            }
            try {
                // ✅ deprecated된 getRunningServices() 제거
                // startService는 서비스가 실행 중이 아니면 자동으로 무시됨
                context.startService(i)
            } catch (_: Throwable) {
                forceStop(context)
            }
        }

        /**
         * Synchronously dismisses only the specified timer entry and returns the next active entry (if any).
         */
        fun dismissEntry(
            context: Context,
            sourceType: String,
            sourceId: String?,
            label: String,
            suppressHistory: Boolean = false,
        ): RingingTimerEntry? {
            val key = entryKey(sourceType, sourceId, label)
            val live = instance
            if (live != null) {
                live.stopAlarm(suppressHistory = suppressHistory, targetKey = key)
                return getCurrentEntry()
            }
            synchronized(lock) { activeEntries.remove(key) }
            stop(context, suppressHistory = suppressHistory, sourceType = sourceType, sourceId = sourceId, label = label)
            return getCurrentEntry()
        }

        fun cancelHistoryNotification(context: Context) {
            runCatching {
                val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(HISTORY_NOTIFICATION_ID)
            }
        }

        fun forceStop(context: Context) {
            synchronized(lock) { activeEntries.clear() }
            runCatching { context.stopService(Intent(context, AlarmService::class.java)) }
            runCatching {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(NOTIFICATION_ID)
            }
            runCatching {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_RINGING, false)
                    .remove(KEY_RINGING_LABEL)
                    .remove(KEY_RINGING_AT_WALL)
                    .remove(KEY_RINGING_SOURCE_TYPE)
                    .remove(KEY_RINGING_SOURCE_ID)
                    .remove(KEY_RINGING_SOURCE_RAW_LABEL)
                    .remove(KEY_RINGING_SOURCE_LOCKED)
                    .apply()
            }
        }

        private var instance: AlarmService? = null

        fun handleNotificationDismissed(context: Context, label: String) {
            instance?.onNotificationDismissed(label)
        }
    }

    data class RingingTimerEntry(
        val key: String,
        val label: String,
        val triggeredAtWall: Long,
        val sourceType: String,
        val sourceId: String?,
        val sourceRawLabel: String?,
        val sourceLocked: Boolean,
    )

    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private val stopHandler = Handler(Looper.getMainLooper())
    private val autoStopRunnables = mutableMapOf<String, Runnable>()

    // 볼륨/포커스
    private var savedAlarmVolume: Int? = null
    private var audioFocusGranted = false
    private var focusRequest: AudioFocusRequest? = null
    private val fadeHandler = Handler(Looper.getMainLooper())
    private var fadeStep = 0
    private var targetSoundVolume = 1f
    @Volatile
    private var isServiceForeground = false

    private val FADE_IN_MS = 2000
    private val FADE_STEPS = 20
    private val FADE_INTERVAL = FADE_IN_MS / FADE_STEPS

    override fun onCreate() {
        super.onCreate()
        instance = this
        isServiceForeground = false
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppLog.d(applicationContext, "AlarmService", "onStartCommand action=${intent?.action} label=${intent?.getStringExtra(EXTRA_LABEL)}")
        when (intent?.action) {
            ACTION_START -> startAlarm(
                label = intent.getStringExtra(EXTRA_LABEL) ?: "Timer Alarm",
                sourceType = intent.getStringExtra(EXTRA_SOURCE_TYPE) ?: SOURCE_MAIN,
                sourceId = intent.getStringExtra(EXTRA_SOURCE_ID),
                sourceRawLabel = intent.getStringExtra(EXTRA_SOURCE_RAW_LABEL),
                sourceLocked = intent.getBooleanExtra(EXTRA_SOURCE_LOCKED, false),
            )
            ACTION_STOP -> {
                val suppress = intent.getBooleanExtra(EXTRA_SUPPRESS_HISTORY, false)
                val sType = intent.getStringExtra(EXTRA_SOURCE_TYPE)
                val sId = intent.getStringExtra(EXTRA_SOURCE_ID)
                val lbl = intent.getStringExtra(EXTRA_LABEL) ?: ""
                val key = if (sType != null) entryKey(sType, sId, lbl) else null
                stopAlarm(suppressHistory = suppress, targetKey = key)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @android.annotation.SuppressLint("MissingPermission")
    fun onNotificationDismissed(label: String) {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val isRinging = prefs.getBoolean(KEY_RINGING, false) || synchronized(lock) { activeEntries.isNotEmpty() }
        if (isRinging) {
            AppLog.i(applicationContext, "AlarmService", "Alarm notification was dismissed while ringing; restoring after 1s")
            stopHandler.postDelayed({
                val current = getCurrentEntry()
                val stillRinging = current != null || getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_RINGING, false)
                if (stillRinging) {
                    val activePrefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    val resolvedLabel = current?.label ?: activePrefs.getString(KEY_RINGING_LABEL, label) ?: label
                    val triggeredAt = current?.triggeredAtWall ?: activePrefs.getLong(KEY_RINGING_AT_WALL, System.currentTimeMillis())
                    val sourceType = current?.sourceType ?: (activePrefs.getString(KEY_RINGING_SOURCE_TYPE, SOURCE_MAIN) ?: SOURCE_MAIN)
                    val sourceId = current?.sourceId ?: activePrefs.getString(KEY_RINGING_SOURCE_ID, null)
                    val sourceRawLabel = current?.sourceRawLabel ?: activePrefs.getString(KEY_RINGING_SOURCE_RAW_LABEL, null)
                    val sourceLocked = current?.sourceLocked ?: activePrefs.getBoolean(KEY_RINGING_SOURCE_LOCKED, false)
                    val notification = buildRingingNotification(
                        label = resolvedLabel,
                        triggeredAtWall = triggeredAt,
                        sourceType = sourceType,
                        sourceId = sourceId,
                        sourceRawLabel = sourceRawLabel,
                        sourceLocked = sourceLocked,
                    )
                    runCatching {
                        androidx.core.app.NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
                    }
                }
            }, 1000L)
        }
    }

    private fun buildRingingNotification(
        label: String,
        triggeredAtWall: Long,
        sourceType: String,
        sourceId: String?,
        sourceRawLabel: String?,
        sourceLocked: Boolean,
    ): Notification {
        val activeCount = synchronized(lock) { activeEntries.size }
        val fsIntent = Intent(this, AlarmActivity::class.java).apply {
            putExtra(EXTRA_LABEL, label)
            putExtra(EXTRA_TRIGGERED_AT, triggeredAtWall)
            putExtra(EXTRA_SOURCE_TYPE, sourceType)
            if (!sourceId.isNullOrBlank()) putExtra(EXTRA_SOURCE_ID, sourceId)
            if (sourceRawLabel != null) putExtra(EXTRA_SOURCE_RAW_LABEL, sourceRawLabel)
            putExtra(EXTRA_SOURCE_LOCKED, sourceLocked)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val fsPi = PendingIntent.getActivity(
            this, 0, fsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val isLocked = km.isKeyguardLocked

        val stopIntent = Intent(this, AlarmService::class.java).apply {
            action = ACTION_STOP
            putExtra(EXTRA_SOURCE_TYPE, sourceType)
            if (!sourceId.isNullOrBlank()) putExtra(EXTRA_SOURCE_ID, sourceId)
            putExtra(EXTRA_LABEL, label)
        }
        val stopPi = PendingIntent.getService(
            this,
            1101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val deleteIntent = Intent(this, com.krdonon.timer.NotificationDismissReceiver::class.java).apply {
            action = com.krdonon.timer.NotificationDismissReceiver.ACTION_DISMISS_ALARM_TIMER
            putExtra(com.krdonon.timer.NotificationDismissReceiver.EXTRA_LABEL, label)
        }
        val deletePi = PendingIntent.getBroadcast(
            this,
            1102,
            deleteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val lCtx = AppLanguagePrefs.wrapContext(this)
        val contentText = if (activeCount > 1) "$label (+${activeCount - 1})" else label
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(lCtx.getString(R.string.notif_timer_finished_title))
            .setContentText(contentText)
            .setGroup(RINGING_GROUP)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setAutoCancel(false)
            .addAction(R.drawable.ic_stop, lCtx.getString(R.string.notif_dismiss_alarm), stopPi)
            .setDeleteIntent(deletePi)

        if (isLocked) {
            // 잠금 상태에서만 풀스크린으로 깨워 띄움
            builder.setFullScreenIntent(fsPi, true)
        } else {
            // 평소엔 헤드업 + 탭 시 진입
            builder.setContentIntent(fsPi)
        }
        return builder.build()
    }

    private fun writeHeadEntryToPrefs(
        prefs: android.content.SharedPreferences,
        entry: RingingTimerEntry,
        startedFromKeyguard: Boolean? = null,
    ) {
        prefs.edit()
            .putBoolean(KEY_RINGING, true)
            .apply {
                if (startedFromKeyguard != null) putBoolean(KEY_STARTED_FROM_KEYGUARD, startedFromKeyguard)
            }
            .putString(KEY_RINGING_LABEL, entry.label)
            .putLong(KEY_RINGING_AT_WALL, entry.triggeredAtWall)
            .putString(KEY_RINGING_SOURCE_TYPE, entry.sourceType)
            .apply {
                if (!entry.sourceId.isNullOrBlank()) putString(KEY_RINGING_SOURCE_ID, entry.sourceId) else remove(KEY_RINGING_SOURCE_ID)
                if (entry.sourceRawLabel != null) putString(KEY_RINGING_SOURCE_RAW_LABEL, entry.sourceRawLabel) else remove(KEY_RINGING_SOURCE_RAW_LABEL)
                putBoolean(KEY_RINGING_SOURCE_LOCKED, entry.sourceLocked)
            }
            .apply()
    }

    // -------------------- 알람 시작/정지 --------------------
    private fun startAlarm(
        label: String,
        sourceType: String,
        sourceId: String?,
        sourceRawLabel: String?,
        sourceLocked: Boolean,
    ) {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = entryKey(sourceType, sourceId, label)
        val existingEntry = synchronized(lock) { activeEntries[key] }
        val duplicateInLiveService = isServiceForeground && existingEntry != null

        val triggeredAtWall = existingEntry?.triggeredAtWall ?: System.currentTimeMillis()
        val entry = RingingTimerEntry(
            key = key,
            label = label,
            triggeredAtWall = triggeredAtWall,
            sourceType = sourceType,
            sourceId = sourceId,
            sourceRawLabel = sourceRawLabel,
            sourceLocked = sourceLocked,
        )

        val head = synchronized(lock) {
            activeEntries[key] = entry
            activeEntries.values.first()
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createOrUpdateAlarmChannel(nm)
        createOrUpdateHistoryChannel(nm)

        val notification = buildRingingNotification(
            label = head.label,
            triggeredAtWall = head.triggeredAtWall,
            sourceType = head.sourceType,
            sourceId = head.sourceId,
            sourceRawLabel = head.sourceRawLabel,
            sourceLocked = head.sourceLocked,
        )

        // 🔹 startForegroundService() 호출 후 5초 이내 startForeground() 필수 보장 (중복 요청 포함)
        if (!isServiceForeground) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) { // API 34
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { // API 29
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                isServiceForeground = true
            } catch (e: Exception) {
                // 포그라운드 시작 실패 시 폴백
                try {
                    startForeground(NOTIFICATION_ID, notification)
                    isServiceForeground = true
                } catch (e2: Exception) {
                    isServiceForeground = false
                    synchronized(lock) { activeEntries.remove(key) }
                    stopSelf()
                    return
                }
            }
        } else {
            runCatching {
                androidx.core.app.NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
            }
        }

        if (duplicateInLiveService) {
            AppLog.d(applicationContext, "AlarmService", "startAlarm refreshed foreground for active duplicate label=$label")
            return
        }

        AppLog.i(applicationContext, "AlarmService", "startAlarm label=$label sourceType=$sourceType sourceId=$sourceId")
        cancelHistoryNotification(this)

        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val startedFromKeyguard = km.isKeyguardLocked
        writeHeadEntryToPrefs(prefs, head, startedFromKeyguard)

        // 실제 타이머 종료 알림이 시작될 때는 미리 듣기와 미리 알림을 즉시 중단한다.
        BuiltinPreviewPlayer.stop()
        PreAlarmPlaybackManager.stop()

        // 알림 발생 시점의 휴대폰 진동 모드 연동 및 타이머 설정을 반영한다.
        val mode = TimerAlarmPrefs.resolveEffectiveAlertMode(this)

        if (vibrator == null) {
            startVibration()
        }
        if (mode == MODE_SOUND) {
            if (mediaPlayer == null) startSound()
        } else {
            stopSound()
        }

        // 타이머 알람 자동 종료 시간
        // - 기본: 5분
        // - 설정: 5~60분
        // - 연속: 자동 종료 없음
        autoStopRunnables.remove(key)?.let { stopHandler.removeCallbacks(it) }
        val forever = prefs.getBoolean(TimerAlarmPrefs.KEY_TIMER_RING_FOREVER, false)
        val minutes = prefs.getInt(TimerAlarmPrefs.KEY_TIMER_RING_DURATION_MINUTES, 5)
            .coerceIn(5, 60)
        if (!forever) {
            AppLog.d(applicationContext, "AlarmService", "auto stop scheduled key=$key after ${minutes}m")
            val autoStop = Runnable {
                AppLog.d(applicationContext, "AlarmService", "auto stop fired key=$key after ${minutes}m")
                stopAlarm(suppressHistory = false, targetKey = key)
            }
            autoStopRunnables[key] = autoStop
            stopHandler.postDelayed(autoStop, minutes * 60 * 1000L)
        } else {
            AppLog.d(applicationContext, "AlarmService", "ring forever enabled")
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun stopAlarm(suppressHistory: Boolean = false, targetKey: String? = null) {
        AppLog.i(applicationContext, "AlarmService", "stopAlarm suppressHistory=$suppressHistory targetKey=$targetKey")
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        val removed = synchronized(lock) {
            val resolvedKey = when {
                targetKey != null && activeEntries.containsKey(targetKey) -> targetKey
                else -> activeEntries.keys.firstOrNull()
            }
            if (resolvedKey != null) activeEntries.remove(resolvedKey) else null
        }

        if (removed != null) {
            autoStopRunnables.remove(removed.key)?.let { stopHandler.removeCallbacks(it) }
            if (!suppressHistory) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                createOrUpdateHistoryChannel(nm)
                postHistoryNotification(removed.label)
            }
        }

        val nextEntry = getCurrentEntry()
        if (nextEntry != null) {
            writeHeadEntryToPrefs(prefs, nextEntry)
            val notification = buildRingingNotification(
                label = nextEntry.label,
                triggeredAtWall = nextEntry.triggeredAtWall,
                sourceType = nextEntry.sourceType,
                sourceId = nextEntry.sourceId,
                sourceRawLabel = nextEntry.sourceRawLabel,
                sourceLocked = nextEntry.sourceLocked,
            )
            runCatching {
                androidx.core.app.NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
            }
            return
        }

        autoStopRunnables.values.forEach { stopHandler.removeCallbacks(it) }
        autoStopRunnables.clear()
        stopHandler.removeCallbacksAndMessages(null)
        stopSound()
        stopVibration()

        val wasRinging = prefs.getBoolean(KEY_RINGING, false)
        val lCtx = AppLanguagePrefs.wrapContext(this)
        val fallbackLabel = prefs.getString(KEY_RINGING_LABEL, null)?.takeIf { it.isNotBlank() }
            ?: lCtx.getString(R.string.main_timer_default)

        prefs.edit()
            .putBoolean(KEY_RINGING, false)
            .remove(KEY_RINGING_LABEL)
            .remove(KEY_RINGING_AT_WALL)
            .remove(KEY_RINGING_SOURCE_TYPE)
            .remove(KEY_RINGING_SOURCE_ID)
            .remove(KEY_RINGING_SOURCE_RAW_LABEL)
            .remove(KEY_RINGING_SOURCE_LOCKED)
            .apply()

        // 🔹 Android 14+ (API 34+) 대응: ServiceCompat 사용
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            // 폴백
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    @Suppress("DEPRECATION")
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
            }
        }
        isServiceForeground = false

        // 알람이 실제로 울리고 있었을 때만(스누즈 재예약 제외), 해제/종료 직후에 종료 시각 알림을 표시한다.
        if (removed == null && wasRinging && !suppressHistory) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            createOrUpdateHistoryChannel(nm)
            postHistoryNotification(fallbackLabel)
        }

        runCatching { stopSelf() }
    }

    override fun onDestroy() {
        AppLog.d(applicationContext, "AlarmService", "onDestroy")
        synchronized(lock) { activeEntries.clear() }
        autoStopRunnables.values.forEach { stopHandler.removeCallbacks(it) }
        autoStopRunnables.clear()
        isServiceForeground = false
        if (instance === this) instance = null
        stopHandler.removeCallbacksAndMessages(null)
        stopSound()
        stopVibration()
        runCatching {
            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_RINGING, false)
                .remove(KEY_RINGING_LABEL)
                .remove(KEY_RINGING_AT_WALL)
                .remove(KEY_RINGING_SOURCE_TYPE)
                .remove(KEY_RINGING_SOURCE_ID)
                .remove(KEY_RINGING_SOURCE_RAW_LABEL)
                .remove(KEY_RINGING_SOURCE_LOCKED)
                .apply()
        }
        super.onDestroy()
    }

    // -------------------- 소리 --------------------
    private fun startSound() {
        // 배경은 '살짝 줄이기'만 요청
        audioFocusGranted = requestAudioFocusDuck()

        // 알람 스트림만 최대 (배경 MUSIC은 건드리지 않음)
        elevateAlarmStreamVolume()

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        // 앱 내 슬라이더로 지정한 음량(0~100%)까지만 페이드 인
        targetSoundVolume = TimerAlarmPrefs.getVolumeScalar(this)

        try {
            // 1) 타이머 전용 알림음 설정 검증(DEFAULT / BUILTIN / CUSTOM)
            //    - 사용자 파일이 삭제/권한 회수되었거나 내장 파일이 누락된 경우 기본 알림음으로 복귀
            TimerAlarmPrefs.validateOrResetToDefault(this)
            val soundType = TimerAlarmPrefs.getSoundType(this)

            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(attrs)
                isLooping = true

                when (soundType) {
                    TimerSoundType.BUILTIN -> {
                        val builtinPath = TimerAlarmPrefs.getBuiltinPath(this@AlarmService)
                        if (builtinPath != null) {
                            BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                                this@AlarmService,
                                this,
                                "${BuiltinSoundCatalog.SET_ROOT_DIR}/$builtinPath"
                            )
                        } else {
                            BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                                this@AlarmService,
                                this,
                                BuiltinSoundCatalog.DEFAULT_ALARM_ASSET
                            )
                        }
                    }
                    TimerSoundType.CUSTOM -> {
                        val localPath = TimerAlarmPrefs.getCustomLocalPath(this@AlarmService)
                        val customUri = TimerAlarmPrefs.getReadableCustomUriOrNull(this@AlarmService)
                        when {
                            !localPath.isNullOrBlank() && java.io.File(localPath).exists() -> {
                                setDataSource(localPath)
                            }
                            customUri != null -> {
                                setDataSource(this@AlarmService, customUri)
                            }
                            else -> {
                                BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                                    this@AlarmService,
                                    this,
                                    BuiltinSoundCatalog.DEFAULT_ALARM_ASSET
                                )
                            }
                        }
                    }
                    TimerSoundType.DEFAULT -> {
                        BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                            this@AlarmService,
                            this,
                            BuiltinSoundCatalog.DEFAULT_ALARM_ASSET
                        )
                    }
                }

                prepare()
                setVolume(0f, 0f) // 페이드 인 시작
                start()
            }
            startFadeIn()
        } catch (e: Exception) {
            AppLog.e(applicationContext, "AlarmService", "startSound failed; fallback to default", e)
            // 손상된/유효하지 않은 파일 문제가 있으면 기본으로 되돌리고 재시도
            TimerAlarmPrefs.clearCustom(this)
            runCatching {
                mediaPlayer = MediaPlayer().apply {
                    setAudioAttributes(attrs)
                    isLooping = true
                    BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                        this@AlarmService,
                        this,
                        BuiltinSoundCatalog.DEFAULT_ALARM_ASSET
                    )
                    prepare()
                    setVolume(0f, 0f)
                    start()
                }
                startFadeIn()
            }
            e.printStackTrace()
        }
    }

    private fun stopSound() {
        fadeHandler.removeCallbacksAndMessages(null)
        runCatching { mediaPlayer?.apply { if (isPlaying) stop() } }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null

        if (audioFocusGranted) {
            abandonAudioFocus()
            audioFocusGranted = false
        }
        restoreAlarmStreamVolume()
    }

    // -------------------- 페이드 인 --------------------
    private fun startFadeIn() {
        fadeStep = 0
        fadeHandler.post(object : Runnable {
            override fun run() {
                val mp = mediaPlayer ?: return
                val t = (++fadeStep).coerceAtMost(FADE_STEPS)
                val vol = targetSoundVolume * (t.toFloat() / FADE_STEPS)
                mp.setVolume(vol, vol)
                if (t < FADE_STEPS) fadeHandler.postDelayed(this, FADE_INTERVAL.toLong())
            }
        })
    }

    // -------------------- 진동 --------------------
    private fun getVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else @Suppress("DEPRECATION") getSystemService(VIBRATOR_SERVICE) as Vibrator
    }

    private fun startVibration() {
        vibrator = getVibrator()
        vibrator?.let { vib ->
            val effect = VibrationEffect.createWaveform(longArrayOf(0, 500, 300), 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_ALARM)
                    .build()
                vib.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                vib.vibrate(effect, audioAttrs)
            }
        }
    }

    private fun stopVibration() {
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    // -------------------- 볼륨/포커스 유틸 --------------------
    private fun elevateAlarmStreamVolume() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = AudioManager.STREAM_ALARM
        if (savedAlarmVolume == null) savedAlarmVolume = am.getStreamVolume(stream)
        val max = am.getStreamMaxVolume(stream)
        am.setStreamVolume(stream, max, 0)
    }

    private fun restoreAlarmStreamVolume() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        savedAlarmVolume?.let {
            runCatching {
                am.setStreamVolume(AudioManager.STREAM_ALARM, it, 0)
            }
        }
        savedAlarmVolume = null
    }

    private fun requestAudioFocusDuck(): Boolean {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        return if (Build.VERSION.SDK_INT >= 26) {
            focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener { /* no-op */ }
                .build()
            am.requestAudioFocus(focusRequest!!) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(
                null,
                AudioManager.STREAM_ALARM,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= 26) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
            focusRequest = null
        } else @Suppress("DEPRECATION") {
            am.abandonAudioFocus(null)
        }
    }

    // -------------------- 채널 & 기록 --------------------
    private fun createOrUpdateAlarmChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val lCtx = AppLanguagePrefs.wrapContext(this)
            val ch = NotificationChannel(
                CHANNEL_ID, lCtx.getString(R.string.channel_timer_alarm), NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = lCtx.getString(R.string.channel_timer_alarm_desc)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)   // 소리는 MediaPlayer로
                enableVibration(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun createOrUpdateHistoryChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val lCtx = AppLanguagePrefs.wrapContext(this)
            val ch = NotificationChannel(
                HISTORY_CHANNEL_ID, lCtx.getString(R.string.channel_alarm_history), NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = lCtx.getString(R.string.channel_alarm_history_desc)
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun postHistoryNotification(label: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val lCtx = AppLanguagePrefs.wrapContext(this)

        // ✅ 중복 알람 기록 방지 (2초 이내 같은 레이블은 무시)
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastAlarmTime = prefs.getLong("last_alarm_time", 0L)
        val lastAlarmLabel = prefs.getString("last_alarm_label", "")
        val now = System.currentTimeMillis()

        // 같은 레이블의 알람이 2초 이내에 다시 울리면 기록 생략
        if (label == lastAlarmLabel && (now - lastAlarmTime) < 2000L) {
            return
        }

        // 마지막 알람 정보 저장
        prefs.edit()
            .putLong("last_alarm_time", now)
            .putString("last_alarm_label", label)
            .apply()

        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val text = lCtx.getString(R.string.notif_timer_history_text, time, label)

        val n = NotificationCompat.Builder(this, HISTORY_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(lCtx.getString(R.string.notif_timer_history_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setGroup(HISTORY_GROUP)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .build()
        nm.notify(HISTORY_NOTIFICATION_ID, n)
    }
}