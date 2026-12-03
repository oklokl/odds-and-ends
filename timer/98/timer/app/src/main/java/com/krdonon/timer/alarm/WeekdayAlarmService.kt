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
import com.krdonon.timer.R

/**
 * 요일(반복) 알람 전용 서비스.
 *
 * - 기존 타이머(AlarmService)와 완전히 분리하여, 동시 울림(멀티) 시 서로 덮어쓰지 않도록 한다.
 * - 풀스크린 화면은 [AlarmAgainActivity]를 사용한다.
 */
class WeekdayAlarmService : Service() {

    companion object {
        private const val CHANNEL_ID = "WEEKDAY_ALARM_CHANNEL_V1"
        private const val HISTORY_CHANNEL_ID = "ALARM_HISTORY_V1"
        private const val RINGING_GROUP = "weekday_alarm_ringing_group"
        private const val HISTORY_GROUP = "alarm_history_group"
        private const val NOTIFICATION_ID = 987655
        private const val HISTORY_NOTIFICATION_ID = 987661

        const val ACTION_START = "com.krdonon.timer.alarm.ACTION_START_WEEKDAY"
        const val ACTION_STOP = "com.krdonon.timer.alarm.ACTION_STOP_WEEKDAY"

        const val EXTRA_ALARM_ID = "extra_alarm_id"
        const val EXTRA_LABEL = "extra_label"
        const val EXTRA_SOUND_ENABLED = "extra_sound_enabled"
        const val EXTRA_VIBRATE_ENABLED = "extra_vibrate_enabled"
        const val EXTRA_SNOOZE_MINUTES = "extra_snooze_minutes"
        const val EXTRA_SNOOZE_COUNT = "extra_snooze_count"

        private val lock = Any()
        private val activeEntries = LinkedHashMap<Long, RingingWeekdayEntry>()

        fun isRinging(): Boolean = synchronized(lock) { activeEntries.isNotEmpty() }

        fun getCurrentEntry(): RingingWeekdayEntry? = synchronized(lock) { activeEntries.values.firstOrNull() }

        fun createAlarmAgainIntent(context: Context): Intent? {
            val entry = getCurrentEntry() ?: return null
            return Intent(context, AlarmAgainActivity::class.java).apply {
                putExtra(EXTRA_ALARM_ID, entry.alarmId)
                putExtra(EXTRA_LABEL, entry.label)
                putExtra(EXTRA_SNOOZE_MINUTES, entry.snoozeMinutes)
                putExtra(EXTRA_SNOOZE_COUNT, entry.snoozeCount)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        }

        fun start(
            context: Context,
            alarmId: Long,
            label: String,
            soundEnabled: Boolean,
            vibrateEnabled: Boolean,
            snoozeMinutes: Int,
            snoozeCount: Int,
        ) {
            val i = Intent(context, WeekdayAlarmService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ALARM_ID, alarmId)
                putExtra(EXTRA_LABEL, label)
                putExtra(EXTRA_SOUND_ENABLED, soundEnabled)
                putExtra(EXTRA_VIBRATE_ENABLED, vibrateEnabled)
                putExtra(EXTRA_SNOOZE_MINUTES, snoozeMinutes)
                putExtra(EXTRA_SNOOZE_COUNT, snoozeCount)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(i)
                } else {
                    context.startService(i)
                }
            } catch (_: Throwable) {
                forceStop(context)
            }
        }

        fun stop(context: Context, alarmId: Long = -1L) {
            val i = Intent(context, WeekdayAlarmService::class.java).apply {
                action = ACTION_STOP
                if (alarmId > 0L) putExtra(EXTRA_ALARM_ID, alarmId)
            }
            runCatching { context.startService(i) }
        }

        /**
         * Synchronously dismisses [alarmId] from the active weekday alarm list and returns
         * the next ringing weekday entry (if any) without stopping other active alarms.
         */
        fun dismissEntry(context: Context, alarmId: Long): RingingWeekdayEntry? {
            val live = instance
            if (live != null) {
                live.stopAlarm(targetAlarmId = alarmId)
                return getCurrentEntry()
            }
            synchronized(lock) {
                if (alarmId > 0L) {
                    activeEntries.remove(alarmId)
                } else {
                    val firstKey = activeEntries.keys.firstOrNull()
                    if (firstKey != null) activeEntries.remove(firstKey)
                }
            }
            stop(context, alarmId)
            return getCurrentEntry()
        }

        fun forceStop(context: Context) {
            synchronized(lock) { activeEntries.clear() }
            runCatching { context.stopService(Intent(context, WeekdayAlarmService::class.java)) }
            runCatching {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(NOTIFICATION_ID)
            }
        }

        fun cancelHistoryNotification(context: Context) {
            runCatching {
                val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(HISTORY_NOTIFICATION_ID)
            }
        }

        private var instance: WeekdayAlarmService? = null

        fun handleNotificationDismissed(context: Context, alarmId: Long, label: String) {
            instance?.onNotificationDismissed(alarmId, label)
        }
    }

    data class RingingWeekdayEntry(
        val alarmId: Long,
        val label: String,
        val soundEnabled: Boolean,
        val vibrateEnabled: Boolean,
        val snoozeMinutes: Int,
        val snoozeCount: Int,
    )

    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private val stopHandler = Handler(Looper.getMainLooper())
    private val autoStopRunnables = mutableMapOf<Long, Runnable>()
    private var isRingingNow = false
    private var isForegroundStarted = false
    private var currentLabel: String = "요일 알람"

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.krdonon.timer.AppLanguagePrefs.wrapContext(newBase, forceFontScaleOne = false))
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val lCtx = com.krdonon.timer.AppLanguagePrefs.wrapContext(this)
        when (intent?.action) {
            ACTION_START -> {
                startAlarm(
                    alarmId = intent.getLongExtra(EXTRA_ALARM_ID, -1L),
                    label = intent.getStringExtra(EXTRA_LABEL) ?: lCtx.getString(R.string.alarm_weekday_default),
                    soundEnabled = intent.getBooleanExtra(EXTRA_SOUND_ENABLED, true),
                    vibrateEnabled = intent.getBooleanExtra(EXTRA_VIBRATE_ENABLED, true),
                    snoozeMinutes = intent.getIntExtra(EXTRA_SNOOZE_MINUTES, 5),
                    snoozeCount = intent.getIntExtra(EXTRA_SNOOZE_COUNT, 3),
                )
            }
            ACTION_STOP -> stopAlarm(intent.getLongExtra(EXTRA_ALARM_ID, -1L))
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @android.annotation.SuppressLint("MissingPermission")
    fun onNotificationDismissed(alarmId: Long, label: String) {
        if (isRingingNow && isRinging()) {
            stopHandler.postDelayed({
                val entry = getCurrentEntry()
                if (isRingingNow && entry != null) {
                    val notification = buildRingingNotification(entry)
                    runCatching {
                        androidx.core.app.NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
                    }
                }
            }, 1000L)
        }
    }

    private fun buildRingingNotification(entry: RingingWeekdayEntry): Notification {
        val activeCount = synchronized(lock) { activeEntries.size }
        val fsIntent = Intent(this, AlarmAgainActivity::class.java).apply {
            putExtra(EXTRA_ALARM_ID, entry.alarmId)
            putExtra(EXTRA_LABEL, entry.label)
            putExtra(EXTRA_SNOOZE_MINUTES, entry.snoozeMinutes)
            putExtra(EXTRA_SNOOZE_COUNT, entry.snoozeCount)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val fsPi = PendingIntent.getActivity(
            this,
            0,
            fsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val isLocked = km.isKeyguardLocked

        val stopIntent = Intent(this, WeekdayAlarmService::class.java).apply {
            action = ACTION_STOP
            putExtra(EXTRA_ALARM_ID, entry.alarmId)
        }
        val stopPi = PendingIntent.getService(
            this,
            1201,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val deleteIntent = Intent(this, com.krdonon.timer.NotificationDismissReceiver::class.java).apply {
            action = com.krdonon.timer.NotificationDismissReceiver.ACTION_DISMISS_ALARM_WEEKDAY
            putExtra(com.krdonon.timer.NotificationDismissReceiver.EXTRA_ALARM_ID, entry.alarmId)
            putExtra(com.krdonon.timer.NotificationDismissReceiver.EXTRA_LABEL, entry.label)
        }
        val deletePi = PendingIntent.getBroadcast(
            this,
            1202,
            deleteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val lCtx = com.krdonon.timer.AppLanguagePrefs.wrapContext(this)
        val contentText = if (activeCount > 1) {
            "${entry.label} (+${activeCount - 1})"
        } else {
            entry.label
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(lCtx.getString(R.string.notif_weekday_alarm_title))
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
            builder.setFullScreenIntent(fsPi, true)
        } else {
            builder.setContentIntent(fsPi)
        }
        return builder.build()
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun startAlarm(
        alarmId: Long,
        label: String,
        soundEnabled: Boolean,
        vibrateEnabled: Boolean,
        snoozeMinutes: Int,
        snoozeCount: Int,
    ) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createOrUpdateChannel(nm)
        createOrUpdateHistoryChannel(nm)

        val lCtx = com.krdonon.timer.AppLanguagePrefs.wrapContext(this)
        val resolvedLabel = label.ifBlank { lCtx.getString(R.string.alarm_weekday_default) }
        val entry = RingingWeekdayEntry(
            alarmId = alarmId,
            label = resolvedLabel,
            soundEnabled = soundEnabled,
            vibrateEnabled = vibrateEnabled,
            snoozeMinutes = snoozeMinutes,
            snoozeCount = snoozeCount,
        )
        val headEntry = synchronized(lock) {
            activeEntries[alarmId] = entry
            activeEntries.values.first()
        }
        currentLabel = headEntry.label
        isRingingNow = true
        val notification = buildRingingNotification(headEntry)

        if (!isForegroundStarted) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                isForegroundStarted = true
            } catch (_: Throwable) {
                synchronized(lock) { activeEntries.remove(alarmId) }
                if (!isRinging()) {
                    isRingingNow = false
                    stopSelf()
                }
                return
            }
        } else {
            runCatching {
                androidx.core.app.NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
            }
        }

        cancelHistoryNotification(this)
        BuiltinPreviewPlayer.stop()
        syncEffectsForActiveEntries()

        // 안전장치: 설정된 다시 울림(5/10분)을 '한 번 울리는 최대 지속시간'으로 사용
        // (사용자가 해제하지 않아도 일정 시간 후 해당 알람만 자동 종료)
        autoStopRunnables.remove(alarmId)?.let { stopHandler.removeCallbacks(it) }
        val durationMinutes = snoozeMinutes.coerceIn(1, 60)
        val autoStop = Runnable { stopAlarm(targetAlarmId = alarmId) }
        autoStopRunnables[alarmId] = autoStop
        stopHandler.postDelayed(autoStop, durationMinutes * 60_000L)
    }

    private fun syncEffectsForActiveEntries() {
        val entries = synchronized(lock) { activeEntries.values.toList() }
        var needSound = false
        var needVibrate = false
        for (entry in entries) {
            val (s, v) = TimerAlarmPrefs.resolveEffectiveWeekdayAlertFlags(
                this,
                entry.soundEnabled,
                entry.vibrateEnabled
            )
            if (s) needSound = true
            if (v) needVibrate = true
        }

        if (needVibrate) {
            if (vibrator == null) startVibration()
        } else {
            runCatching { vibrator?.cancel() }
            vibrator = null
        }

        if (needSound) {
            if (mediaPlayer == null) startSound()
        } else {
            runCatching { mediaPlayer?.stop() }
            runCatching { mediaPlayer?.release() }
            mediaPlayer = null
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun stopAlarm(targetAlarmId: Long = -1L) {
        val removed = synchronized(lock) {
            val keyToRemove = when {
                targetAlarmId > 0L && activeEntries.containsKey(targetAlarmId) -> targetAlarmId
                targetAlarmId <= 0L -> activeEntries.keys.firstOrNull()
                else -> null
            }
            if (keyToRemove != null) activeEntries.remove(keyToRemove) else null
        }

        if (removed != null) {
            autoStopRunnables.remove(removed.alarmId)?.let { stopHandler.removeCallbacks(it) }
            postHistoryNotification(removed.label)
        } else if (isRingingNow && !isRinging()) {
            postHistoryNotification(currentLabel)
        }

        val nextEntry = getCurrentEntry()
        if (nextEntry != null) {
            currentLabel = nextEntry.label
            syncEffectsForActiveEntries()
            val notification = buildRingingNotification(nextEntry)
            runCatching {
                androidx.core.app.NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
            }
            return
        }

        isRingingNow = false
        isForegroundStarted = false
        autoStopRunnables.values.forEach { stopHandler.removeCallbacks(it) }
        autoStopRunnables.clear()
        stopHandler.removeCallbacksAndMessages(null)
        stopEffects()

        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        runCatching { stopSelf() }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        synchronized(lock) { activeEntries.clear() }
        isRingingNow = false
        isForegroundStarted = false
        autoStopRunnables.values.forEach { stopHandler.removeCallbacks(it) }
        autoStopRunnables.clear()
        stopHandler.removeCallbacksAndMessages(null)
        stopEffects()
        super.onDestroy()
    }

    private fun stopEffects() {
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null

        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    private fun startSound() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val volume = AlarmSoundPrefs.getVolumeScalar(this)

        runCatching {
            AlarmSoundPrefs.validateOrResetToDefault(this)
            val soundType = AlarmSoundPrefs.getSoundType(this)

            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(attrs)
                isLooping = true

                when (soundType) {
                    TimerSoundType.BUILTIN -> {
                        val path = AlarmSoundPrefs.getBuiltinPath(this@WeekdayAlarmService)
                        if (path != null) {
                            BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                                this@WeekdayAlarmService,
                                this,
                                "${BuiltinSoundCatalog.SET_ROOT_DIR}/$path"
                            )
                        } else {
                            BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                                this@WeekdayAlarmService,
                                this,
                                BuiltinSoundCatalog.DEFAULT_ALARM_ASSET
                            )
                        }
                    }
                    TimerSoundType.CUSTOM -> {
                        val customUri = AlarmSoundPrefs.getReadableCustomUriOrNull(this@WeekdayAlarmService)
                        if (customUri != null) {
                            setDataSource(this@WeekdayAlarmService, customUri)
                        } else {
                            BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                                this@WeekdayAlarmService,
                                this,
                                BuiltinSoundCatalog.DEFAULT_ALARM_ASSET
                            )
                        }
                    }
                    TimerSoundType.DEFAULT -> {
                        BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                            this@WeekdayAlarmService,
                            this,
                            BuiltinSoundCatalog.DEFAULT_ALARM_ASSET
                        )
                    }
                }

                prepare()
                setVolume(volume, volume)
                start()
            }
        }.onFailure {
            // 사용자 파일이 삭제/권한 해제/재생 불가한 경우: 기본으로 복귀 후 기본 알람음 재생
            AlarmSoundPrefs.clearCustom(this)
            runCatching {
                mediaPlayer = MediaPlayer().apply {
                    setAudioAttributes(attrs)
                    isLooping = true
                    BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                        this@WeekdayAlarmService,
                        this,
                        BuiltinSoundCatalog.DEFAULT_ALARM_ASSET
                    )
                    prepare()
                    setVolume(volume, volume)
                    start()
                }
            }
        }
    }

    private fun startVibration() {
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        val pattern = longArrayOf(0, 500, 500)
        val effect = VibrationEffect.createWaveform(pattern, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = VibrationAttributes.Builder()
                .setUsage(VibrationAttributes.USAGE_ALARM)
                .build()
            vibrator?.vibrate(effect, attrs)
        } else {
            @Suppress("DEPRECATION")
            val audioAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            @Suppress("DEPRECATION")
            vibrator?.vibrate(effect, audioAttrs)
        }
    }

    private fun createOrUpdateChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val lCtx = com.krdonon.timer.AppLanguagePrefs.wrapContext(this)
            val ch = NotificationChannel(
                CHANNEL_ID,
                lCtx.getString(R.string.alarm_weekday_default),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = lCtx.getString(R.string.channel_weekday_alarm_desc)
                setSound(null, null) // 사운드는 서비스에서 직접 재생
                enableVibration(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun createOrUpdateHistoryChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val lCtx = com.krdonon.timer.AppLanguagePrefs.wrapContext(this)
            val ch = NotificationChannel(
                HISTORY_CHANNEL_ID,
                lCtx.getString(R.string.channel_alarm_history),
                NotificationManager.IMPORTANCE_LOW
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
        createOrUpdateHistoryChannel(nm)
        val lCtx = com.krdonon.timer.AppLanguagePrefs.wrapContext(this)

        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
        val text = lCtx.getString(R.string.notif_alarm_history_text, time, label)

        val n = NotificationCompat.Builder(this, HISTORY_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(lCtx.getString(R.string.notif_alarm_history_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setGroup(HISTORY_GROUP)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .build()
        nm.notify(HISTORY_NOTIFICATION_ID, n)
    }
}
