package com.krdonon.timer.alarm

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.krdonon.timer.AppLanguagePrefs
import com.krdonon.timer.AppLog
import com.krdonon.timer.MainActivity
import com.krdonon.timer.R
import java.io.File
import java.util.Locale

/**
 * Handles timer pre-alarm notifications and short (<= 10s, non-looping) playback.
 * Completely separate from [AlarmService] (does NOT show full-screen alarm,
 * does NOT loop, and does NOT maximize system STREAM_ALARM).
 */
object PreAlarmPlaybackManager {

    private const val CHANNEL_ID = "TIMER_PRE_ALARM_CHANNEL_V1"
    private const val GROUP_KEY = "timer_pre_alarm_group"
    private const val MAX_PLAYBACK_MS = 10_000L

    private const val NID_MAIN_PRE_ALARM = 81_000
    private const val NID_EXTRA_PRE_ALARM_BASE = 81_100
    private const val OPEN_TIMER_REQ_CODE = 82_000

    private val handler = Handler(Looper.getMainLooper())
    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var focusRequest: AudioFocusRequest? = null
    private var audioFocusGranted = false
    private var wakeLock: PowerManager.WakeLock? = null
    private val autoStopRunnable = Runnable { stopPlaybackOnly() }

    fun trigger(
        context: Context,
        timerKey: String,
        timerDisplayName: String,
        remainingMs: Long,
    ) {
        val appCtx = context.applicationContext
        BuiltinPreviewPlayer.stop()

        postNotification(appCtx, timerKey, timerDisplayName, remainingMs)

        val effectiveMode = TimerAlarmPrefs.resolveEffectiveAlertMode(appCtx)
        stopPlaybackOnly()
        acquireShortWakeLock(appCtx)
        playShortVibration(appCtx)
        if (effectiveMode == AlarmService.MODE_SOUND) {
            playShortSound(appCtx)
        }
        handler.postDelayed(autoStopRunnable, MAX_PLAYBACK_MS)
        AppLog.i(appCtx, "PreAlarm", "Pre-alarm triggered key=$timerKey mode=$effectiveMode remainMs=$remainingMs")
    }

    fun stop(context: Context? = null) {
        handler.post {
            stopPlaybackOnly()
        }
        if (context != null) {
            cancelAllNotifications(context.applicationContext)
        }
    }

    fun cancelNotification(context: Context, timerKey: String) {
        val nid = notificationIdFor(timerKey)
        runCatching { NotificationManagerCompat.from(context.applicationContext).cancel(nid) }
    }

    fun cancelAllNotifications(context: Context) {
        val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(NID_MAIN_PRE_ALARM) }
        for (i in 0 until 100) {
            runCatching { nm.cancel(NID_EXTRA_PRE_ALARM_BASE + i) }
        }
    }

    private fun notificationIdFor(timerKey: String): Int {
        return if (timerKey == PreAlarmScheduler.KEY_MAIN) {
            NID_MAIN_PRE_ALARM
        } else {
            NID_EXTRA_PRE_ALARM_BASE + ((timerKey.hashCode() and 0x7fffffff) % 100)
        }
    }

    @SuppressLint("MissingPermission")
    private fun postNotification(
        appCtx: Context,
        timerKey: String,
        timerDisplayName: String,
        remainingMs: Long,
    ) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ActivityCompat.checkSelfPermission(appCtx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val lCtx = AppLanguagePrefs.wrapContext(appCtx)
        ensureChannel(lCtx)

        val remainText = formatRemainingShort(lCtx, remainingMs)
        val title = lCtx.getString(R.string.notif_pre_alarm_title)
        val body = lCtx.getString(R.string.notif_pre_alarm_body, timerDisplayName, remainText)

        val openIntent = Intent(appCtx, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_TIMER
            putExtra("open_tab_action", MainActivity.ACTION_OPEN_TIMER)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPi = PendingIntent.getActivity(
            appCtx,
            OPEN_TIMER_REQ_CODE,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val n = NotificationCompat.Builder(appCtx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setGroup(GROUP_KEY)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setOngoing(false)
            .setOnlyAlertOnce(false)
            .setContentIntent(openPi)
            .build()

        runCatching {
            NotificationManagerCompat.from(appCtx).notify(notificationIdFor(timerKey), n)
        }
    }

    private fun ensureChannel(lCtx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = lCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            lCtx.getString(R.string.channel_pre_alarm),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = lCtx.getString(R.string.channel_pre_alarm_desc)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun formatRemainingShort(lCtx: Context, remainingMs: Long): String {
        val totalSec = ((remainingMs.coerceAtLeast(0L) + 500L) / 1000L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return when {
            min > 0L && sec > 0L -> String.format(
                Locale.getDefault(),
                "%d%s %d%s",
                min,
                lCtx.getString(R.string.unit_min_short),
                sec,
                lCtx.getString(R.string.unit_sec_short),
            )
            min > 0L -> String.format(
                Locale.getDefault(),
                "%d%s",
                min,
                lCtx.getString(R.string.unit_min_short),
            )
            else -> String.format(
                Locale.getDefault(),
                "%d%s",
                sec,
                lCtx.getString(R.string.unit_sec_short),
            )
        }
    }

    private fun playShortSound(appCtx: Context) {
        val volume = TimerAlarmPrefs.getVolumeScalar(appCtx)
        if (volume <= 0f) return

        audioFocusGranted = requestAudioFocusDuck(appCtx)

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val player = MediaPlayer()
        try {
            player.setAudioAttributes(attrs)
            player.isLooping = false

            TimerAlarmPrefs.validateOrResetToDefault(appCtx)
            when (TimerAlarmPrefs.getSoundType(appCtx)) {
                TimerSoundType.BUILTIN -> {
                    val path = TimerAlarmPrefs.getBuiltinPath(appCtx)
                    if (path != null) {
                        BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                            appCtx,
                            player,
                            "${BuiltinSoundCatalog.SET_ROOT_DIR}/$path"
                        )
                    } else {
                        BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                            appCtx,
                            player,
                            BuiltinSoundCatalog.DEFAULT_ALARM_ASSET
                        )
                    }
                }
                TimerSoundType.CUSTOM -> {
                    val localPath = TimerAlarmPrefs.getCustomLocalPath(appCtx)
                    val customUri = TimerAlarmPrefs.getReadableCustomUriOrNull(appCtx)
                    when {
                        !localPath.isNullOrBlank() && File(localPath).exists() -> player.setDataSource(localPath)
                        customUri != null -> player.setDataSource(appCtx, customUri)
                        else -> BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                            appCtx,
                            player,
                            BuiltinSoundCatalog.DEFAULT_ALARM_ASSET
                        )
                    }
                }
                TimerSoundType.DEFAULT -> {
                    BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                        appCtx,
                        player,
                        BuiltinSoundCatalog.DEFAULT_ALARM_ASSET
                    )
                }
            }

            player.setOnCompletionListener {
                stopPlaybackOnly()
            }
            player.setOnErrorListener { _, _, _ ->
                stopPlaybackOnly()
                true
            }
            player.prepare()
            player.setVolume(volume, volume)
            player.start()
            mediaPlayer = player
        } catch (e: Throwable) {
            AppLog.e(appCtx, "PreAlarm", "Failed to play selected sound for pre-alarm; trying default", e)
            runCatching { player.release() }
            playDefaultFallback(appCtx, attrs, volume)
        }
    }

    private fun playDefaultFallback(appCtx: Context, attrs: AudioAttributes, volume: Float) {
        val fallback = MediaPlayer()
        runCatching {
            fallback.setAudioAttributes(attrs)
            fallback.isLooping = false
            BuiltinSoundCatalog.setMediaPlayerAssetDataSource(
                appCtx,
                fallback,
                BuiltinSoundCatalog.DEFAULT_ALARM_ASSET
            )
            fallback.setOnCompletionListener { stopPlaybackOnly() }
            fallback.setOnErrorListener { _, _, _ ->
                stopPlaybackOnly()
                true
            }
            fallback.prepare()
            fallback.setVolume(volume, volume)
            fallback.start()
            mediaPlayer = fallback
        }.onFailure {
            runCatching { fallback.release() }
            stopPlaybackOnly()
        }
    }

    private fun playShortVibration(appCtx: Context) {
        val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            appCtx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appCtx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return

        vibrator = vib
        val pattern = longArrayOf(0, 320, 180, 320)
        val effect = VibrationEffect.createWaveform(pattern, -1)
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

    @Synchronized
    private fun stopPlaybackOnly() {
        handler.removeCallbacks(autoStopRunnable)
        runCatching {
            mediaPlayer?.let { mp ->
                if (mp.isPlaying) mp.stop()
                mp.release()
            }
        }
        mediaPlayer = null

        runCatching { vibrator?.cancel() }
        vibrator = null

        if (audioFocusGranted) {
            abandonAudioFocus()
            audioFocusGranted = false
        }
        releaseWakeLock()
    }

    private var appContextForFocus: Context? = null

    private fun requestAudioFocusDuck(appCtx: Context): Boolean {
        appContextForFocus = appCtx
        val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        return if (Build.VERSION.SDK_INT >= 26) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener { }
                .build()
            focusRequest = req
            am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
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
        val appCtx = appContextForFocus ?: return
        val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }

    private fun acquireShortWakeLock(appCtx: Context) {
        releaseWakeLock()
        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "timer:pre_alarm_playback").apply {
            setReferenceCounted(false)
            runCatching { acquire(MAX_PLAYBACK_MS + 2_000L) }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }
}
