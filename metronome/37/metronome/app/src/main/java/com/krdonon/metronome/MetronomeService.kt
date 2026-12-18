package com.krdonon.metronome

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.util.concurrent.locks.LockSupport
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media.app.NotificationCompat.MediaStyle

@Suppress("DEPRECATION")
class MetronomeService : Service() {

    private val binder = LocalBinder()
    private var soundManager: SoundManager? = null

    // 메인 스레드용 핸들러 (UI, 알림, 비동기 플래시 등)
    private var mainHandler: Handler? = null

    // 고정밀 전용 실시간 오디오 스레드 및 핸들러 (UI 버벅임과 완전 격리)
    private var audioThread: HandlerThread? = null
    private var audioHandler: Handler? = null
    private var scheduledTickRunnable: Runnable? = null
    private var audioRebuildRunnable: Runnable? = null
    private var notificationUpdateRunnable: Runnable? = null

    // 템포 변경/정지 시 이미 대기 중인 틱을 무효화하기 위한 세대 번호
    @Volatile
    private var scheduleGeneration: Long = 0L

    // 진동 모드용 고해상도 비주얼 보간 상태
    @Volatile
    private var vibLastTickNanos: Long = 0L
    @Volatile
    private var vibLastBeat: Int = 0
    @Volatile
    private var vibBeatIntervalNanos: Long = 0L
    @Volatile
    private var vibBeatsPerMeasure: Int = 4

    private var wakeLock: PowerManager.WakeLock? = null
    private var isForeground = false
    private var isPausedNotificationActive = false
    private var pausedDismissRunnable: Runnable? = null

    @Volatile
    private var state = MetronomeState()

    // ViewModel 등으로 상태 변경을 즉시 알리기 위한 리스너
    var onStateChangedListener: ((MetronomeState) -> Unit)? = null

    // 메트로놈이 재생을 시작한 시각 (elapsedRealtime 기준)
    private var metronomeStartElapsedMs: Long = 0L

    private var flashManager: FlashManager? = null

    // 플래시 설정 캐시 (매 틱마다 I/O 방지하여 지연 제거)
    @Volatile
    private var isFlashEnabledCache: Boolean = false
    private var prefsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    // 진동
    private var vibrator: Vibrator? = null

    // 미디어 세션 (시스템 알림바 미디어 플레이어 및 파형 애니메이션 연동)
    private var mediaSession: MediaSessionCompat? = null

    // 다음 틱의 목표 시각. 실제 스케줄링은 ns 단위 목표 + 짧은 정밀 대기로 처리합니다.
    private var idealNextTickNanos: Long = 0L

    private var timeUpdateRunnable: Runnable? = null

    companion object {
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "metronome_playback_channel"

        // Handler는 ms 단위이므로 목표 시각보다 조금 일찍 깨운 뒤 짧게 정밀 대기합니다.
        private const val EARLY_WAKE_NANOS = 2_000_000L       // 2 ms
        private const val SPIN_WINDOW_NANOS = 250_000L       // 0.25 ms

        // 늦어진 틱을 다음 박에서 무리하게 따라잡으면 '느림 -> 갑자기 빠름'으로 들립니다.
        // 2 ms를 넘게 늦으면 현재 시각을 새 기준점으로 잡아 다음 간격을 온전히 보장합니다.
        private const val MAX_PHASE_CATCH_UP_NANOS = 2_000_000L

        // BPM 슬라이더 연속 드래그 시 과도한 AudioTrack/알림 재생성 방지
        private const val BPM_SLIDER_REBUILD_DEBOUNCE_MS = 35L
        private const val NOTIFICATION_UPDATE_DEBOUNCE_MS = 120L

        // 일시정지 상태에서 2분이 지나면 알림바 자동 제거
        private const val PAUSED_NOTIFICATION_TIMEOUT_MS = 2 * 60 * 1000L

        const val ACTION_PLAY_PAUSE = AppConstants.ACTION_PLAY_PAUSE
        const val ACTION_PREV_SOUND = AppConstants.ACTION_PREV_SOUND
        const val ACTION_NEXT_SOUND = AppConstants.ACTION_NEXT_SOUND
        const val ACTION_DISMISS_NOTIFICATION = AppConstants.ACTION_DISMISS_NOTIFICATION
        const val ACTION_STOP = AppConstants.ACTION_STOP
        const val ACTION_METRONOME_STOPPED = AppConstants.ACTION_METRONOME_STOPPED
    }

    inner class LocalBinder : Binder() {
        fun getService(): MetronomeService = this@MetronomeService
    }

    override fun onCreate() {
        super.onCreate()

        mainHandler = Handler(Looper.getMainLooper())

        // 1. 최고 우선순위 오디오 전용 스레드 가동 (THREAD_PRIORITY_URGENT_AUDIO)
        audioThread = HandlerThread("MetronomeAudioEngine", Process.THREAD_PRIORITY_URGENT_AUDIO).apply {
            start()
        }
        audioHandler = Handler(audioThread!!.looper)

        val savedSettings = Prefs.loadMetronomeSettings(this)

        soundManager = SoundManager(this).also { manager ->
            manager.setSoundSetByName(savedSettings.soundSetName)
            manager.preloadAsync(initialSetName = manager.getCurrentSetName())
        }

        // 플래시 설정값 캐시 및 변경 리스너 등록 (매 박 디스크 읽기 제거)
        initFlashSettingsCache()

        state = state.copy(
            bpm = savedSettings.bpm,
            beatsPerMeasure = savedSettings.beatsPerMeasure,
            beatUnit = savedSettings.beatUnit,
            isVibrationMode = savedSettings.isVibrationMode,
            soundSetIndex = soundManager?.getCurrentSetIndex() ?: 0,
            soundSetName = soundManager?.getCurrentSetName() ?: savedSettings.soundSetName
        )
        flashManager = FlashManager(this)

        initMediaSession()
        createNotificationChannel()
        initVibrator()
    }

    private fun initFlashSettingsCache() {
        val prefs = getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        isFlashEnabledCache = prefs.getBoolean(Prefs.KEY_FLASH_STRONG_BEAT, false)

        prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
            when (key) {
                Prefs.KEY_FLASH_STRONG_BEAT -> {
                    isFlashEnabledCache = sp.getBoolean(Prefs.KEY_FLASH_STRONG_BEAT, false)
                }
                Prefs.KEY_APP_LANGUAGE -> {
                    mainHandler?.post {
                        createNotificationChannel()
                        if (isForeground || isPausedNotificationActive) {
                            updateMediaMetadata()
                            updateNotification()
                        }
                    }
                }
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> {
                togglePlayPause()
            }

            ACTION_PREV_SOUND -> {
                previousSoundSet()
                if (isPausedNotificationActive && !state.isPlaying) {
                    schedulePausedAutoDismiss()
                }
            }

            ACTION_NEXT_SOUND -> {
                nextSoundSet()
                if (isPausedNotificationActive && !state.isPlaying) {
                    schedulePausedAutoDismiss()
                }
            }

            ACTION_DISMISS_NOTIFICATION -> {
                cancelPausedAutoDismiss()
                isPausedNotificationActive = false
                if (!state.isPlaying) {
                    exitForegroundAndRemoveNotification()
                    stopSelf()
                }
            }

            ACTION_STOP -> {
                cancelPausedAutoDismiss()
                stopMetronome(removeNotification = true)
                stopSelf()
                sendBroadcast(Intent(ACTION_METRONOME_STOPPED).setPackage(packageName))
            }
        }
        return START_NOT_STICKY
    }

    // -----------------------------
    // MediaSession 초기화
    // -----------------------------
    private fun initMediaSession() {
        mediaSession = MediaSessionCompat(this, "MetronomeMediaSession").apply {
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                        MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
            )

            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    if (!state.isPlaying) {
                        startMetronome()
                    }
                }

                override fun onPause() {
                    if (state.isPlaying) {
                        pauseMetronome()
                    }
                }

                override fun onSkipToPrevious() {
                    previousSoundSet()
                    if (isPausedNotificationActive && !state.isPlaying) {
                        schedulePausedAutoDismiss()
                    }
                }

                override fun onSkipToNext() {
                    nextSoundSet()
                    if (isPausedNotificationActive && !state.isPlaying) {
                        schedulePausedAutoDismiss()
                    }
                }

                override fun onStop() {
                    cancelPausedAutoDismiss()
                    stopMetronome(removeNotification = true)
                    stopSelf()
                    sendBroadcast(Intent(ACTION_METRONOME_STOPPED).setPackage(packageName))
                }
            })

            isActive = true
        }
        updatePlaybackState()
        updateMediaMetadata()
    }

    /**
     * 알림바 미디어 플레이어의 파형(Squiggly waveform) 및 상태 애니메이션을 구동합니다.
     */
    private fun updatePlaybackState() {
        val session = mediaSession ?: return
        val isPlaying = state.isPlaying
        val position = if (isPlaying && metronomeStartElapsedMs != 0L) {
            SystemClock.elapsedRealtime() - metronomeStartElapsedMs
        } else {
            0L
        }

        val playbackState = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                        PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                        PlaybackStateCompat.ACTION_STOP
            )
            .setState(
                if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                position,
                if (isPlaying) 1.0f else 0.0f,
                SystemClock.elapsedRealtime()
            )
            .build()

        session.setPlaybackState(playbackState)
    }

    private fun getElapsedTimeText(): String {
        val elapsedMs = if (metronomeStartElapsedMs != 0L) {
            SystemClock.elapsedRealtime() - metronomeStartElapsedMs
        } else {
            0L
        }
        val totalSeconds = elapsedMs / 1000
        val totalMinutes = totalSeconds / 60
        val hours = totalMinutes / 60
        val minutes = (totalMinutes % 60).toInt()
        return java.lang.String.format(java.util.Locale.getDefault(), "%d:%02d", hours, minutes)
    }

    private fun updateMediaMetadata() {
        val session = mediaSession ?: return
        val strings = LanguageManager.getStrings(this)
        val title = strings.appName
        val statusSuffix = if (state.isPlaying) {
            "${strings.notificationRunning} ${getElapsedTimeText()}"
        } else {
            strings.notificationPaused
        }
        val tempoInfo = "${state.beatsPerMeasure}/${state.beatUnit} • ${state.bpm} BPM (${state.soundSetName}) • $statusSuffix"
        val soundInfo = "${strings.soundPrefix}: ${state.soundSetName}"

        val durationMs = 24L * 60 * 60 * 1000L

        val metadata = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, tempoInfo)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, soundInfo)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs)
            .build()

        session.setMetadata(metadata)
    }

    private fun startTimeUpdateTimer() {
        stopTimeUpdateTimer()
        timeUpdateRunnable = object : Runnable {
            override fun run() {
                if (state.isPlaying && isForeground) {
                    updateMediaMetadata()
                    updatePlaybackState()
                    updateNotification()
                    mainHandler?.postDelayed(this, 60000L)
                }
            }
        }
        mainHandler?.postDelayed(timeUpdateRunnable!!, 60000L)
    }

    private fun stopTimeUpdateTimer() {
        timeUpdateRunnable?.let { mainHandler?.removeCallbacks(it) }
        timeUpdateRunnable = null
    }

    // -----------------------------
    // Wakelock 관리
    // -----------------------------
    private fun ensureWakeLock() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return

        if (wakeLock == null) {
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "Metronome::MetronomeWakeLock"
            ).apply {
                setReferenceCounted(false)
            }
        }

        try {
            if (wakeLock?.isHeld != true) {
                // 재생 중에는 서비스가 직접 해제할 때까지 유지합니다.
                // 기존 10분 타임아웃은 장시간 재생에서 타이밍 스레드가 절전 영향을 받을 수 있었습니다.
                wakeLock?.acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let {
                if (it.isHeld) {
                    it.release()
                }
            }
        } catch (_: Exception) {
        }
    }

    // -----------------------------
    // 진동 초기화 및 사용
    // -----------------------------
    private fun initVibrator() {
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun vibrate(isStrong: Boolean) {
        val duration = if (isStrong) 60L else 25L
        val amplitude = if (isStrong) 255 else 120

        try {
            vibrator?.vibrate(
                VibrationEffect.createOneShot(duration, amplitude)
            )
        } catch (_: Exception) {
        }
    }

    // -----------------------------
    // 알림 채널
    // -----------------------------
    private fun createNotificationChannel() {
        val strings = LanguageManager.getStrings(this)
        val channel = NotificationChannel(
            CHANNEL_ID,
            strings.notificationChannelName,
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = strings.notificationChannelDescription
            setShowBadge(false)
            setSound(null, null)
        }

        val notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)
    }

    // -----------------------------
    // 상태 업데이트 (ViewModel -> Service)
    // -----------------------------
    fun updateState(newState: MetronomeState) {
        val prev = state
        val wasPlaying = prev.isPlaying
        val willPlay = newState.isPlaying

        state = newState

        // 1) 재생/정지 전환 처리
        if (wasPlaying != willPlay) {
            if (willPlay) {
                startMetronome()
            } else {
                pauseMetronome()
            }
            return
        }

        // 2) 재생 중 파라미터 변경 실시간 반영
        if (willPlay) {
            val bpmChanged = prev.bpm != newState.bpm
            val patternOrModeChanged =
                prev.beatUnit != newState.beatUnit ||
                        prev.beatsPerMeasure != newState.beatsPerMeasure ||
                        prev.isVibrationMode != newState.isVibrationMode

            if (patternOrModeChanged) {
                // 박자/단위/모드 변경은 즉시 1박부터 재정렬
                state = state.copy(currentBeat = 0, subBeatIndex = 0)
                requestAudioLoopRebuild(delayMs = 0L)
                rescheduleNextTickForNewTempo(delayMs = 0L)
                scheduleNotificationUpdate(delayMs = 0L)
            } else if (bpmChanged) {
                // BPM 슬라이더 연속 드래그 시 과도한 AudioTrack/알림 재생성 방지
                state = state.copy(currentBeat = 0, subBeatIndex = 0)
                requestAudioLoopRebuild(delayMs = BPM_SLIDER_REBUILD_DEBOUNCE_MS)
                rescheduleNextTickForNewTempo(delayMs = BPM_SLIDER_REBUILD_DEBOUNCE_MS)
                scheduleNotificationUpdate(delayMs = NOTIFICATION_UPDATE_DEBOUNCE_MS)
            } else if (prev.soundSetName != newState.soundSetName) {
                soundManager?.setSoundSetByName(newState.soundSetName)
                requestAudioLoopRebuild(delayMs = 0L)
                rescheduleNextTickForNewTempo(delayMs = 0L)
                scheduleNotificationUpdate(delayMs = 0L)
            }
        } else if (prev.soundSetName != newState.soundSetName ||
            prev.bpm != newState.bpm ||
            prev.beatsPerMeasure != newState.beatsPerMeasure ||
            prev.beatUnit != newState.beatUnit
        ) {
            if (prev.soundSetName != newState.soundSetName) {
                soundManager?.setSoundSetByName(newState.soundSetName)
            }
            if (isPausedNotificationActive) {
                updateMediaMetadata()
                updateNotification()
            }
        }
    }

    fun getState(): MetronomeState = state

    fun hasActiveNotification(): Boolean = isForeground || isPausedNotificationActive

    /**
     * 60/120 FPS 비주얼라이저용 현재 박자/진행도 스냅샷을 반환합니다.
     * - 일반 사운드 모드: AudioTrack 하드웨어 타임스탬프 기반 (오디오와 100% 동기화)
     * - 진동 모드: 고정밀 오디오 핸들러 틱 기반 보간
     */
    fun getBeatFrameState(): BeatFrameState? {
        val s = state
        if (!s.isPlaying) return null

        if (!s.isVibrationMode) {
            soundManager?.getBeatFrameState()?.let { return it }
        }

        val tickNanos = vibLastTickNanos
        val interval = vibBeatIntervalNanos
        val beats = vibBeatsPerMeasure.coerceIn(1, 16)
        if (tickNanos <= 0L || interval <= 0L) {
            return BeatFrameState(
                isPlaying = true,
                beatsPerMeasure = beats,
                currentBeat = 0,
                beatProgress = 0f,
                measureProgress = 0f,
                isPreStart = false
            )
        }

        val elapsed = (SystemClock.elapsedRealtimeNanos() - tickNanos).coerceAtLeast(0L)
        val beatIdx = vibLastBeat.coerceIn(0, beats - 1)
        val beatProgress = (elapsed.toDouble() / interval.toDouble()).toFloat().coerceIn(0f, 1f)
        val measureProgress = ((beatIdx + beatProgress) / beats.toFloat()).coerceIn(0f, 1f)

        return BeatFrameState(
            isPlaying = true,
            beatsPerMeasure = beats,
            currentBeat = beatIdx,
            beatProgress = beatProgress,
            measureProgress = measureProgress,
            isPreStart = false
        )
    }

    private fun scheduleNotificationUpdate(delayMs: Long) {
        val mh = mainHandler ?: return
        notificationUpdateRunnable?.let(mh::removeCallbacks)
        val runnable = Runnable {
            if (state.isPlaying) {
                updateMediaMetadata()
                updateNotification()
            }
        }
        notificationUpdateRunnable = runnable
        if (delayMs <= 0L) {
            runnable.run()
        } else {
            mh.postDelayed(runnable, delayMs)
        }
    }

    // -----------------------------
    // 메트로놈 고정밀 재생/정지
    // -----------------------------
    /**
     * 한 박 간격을 ns 단위 Long으로 계산합니다.
     * 반올림 오차는 1ns 미만이라 장시간 재생에서도 실질적인 누적 오차가 없습니다.
     */
    private fun computeIntervalNanos(s: MetronomeState): Long {
        val quarterNoteNanos = 60_000_000_000.0 / s.bpm.coerceAtLeast(1)
        val unit = s.beatUnit.coerceIn(1, 64)
        return (quarterNoteNanos * (4.0 / unit)).toLong().coerceAtLeast(1L)
    }

    /** 목표 시각 직전까지 park하고 마지막 짧은 구간만 스핀해 Handler의 ms 오차를 줄입니다. */
    private fun waitUntilNanos(targetNanos: Long, generation: Long): Boolean {
        while (state.isPlaying && generation == scheduleGeneration) {
            val remaining = targetNanos - SystemClock.elapsedRealtimeNanos()
            if (remaining <= 0L) return true

            if (remaining > SPIN_WINDOW_NANOS) {
                LockSupport.parkNanos(remaining - SPIN_WINDOW_NANOS)
            } else {
                // 마지막 0.25ms 이내는 이 루프 자체로 짧게 스핀합니다.
                // Thread.yield()는 다시 스케줄될 때 수 ms 늦어질 수 있어 사용하지 않습니다.
            }
        }
        return false
    }

    /**
     * 한 번의 틱을 목표 절대 시각에 예약합니다.
     * 지연이 생겼을 때 다음 박을 과도하게 앞당겨 따라잡지 않는 것이 핵심입니다.
     */
    private fun scheduleTick(targetNanos: Long, generation: Long) {
        val ah = audioHandler ?: return
        if (!state.isPlaying || generation != scheduleGeneration) return

        val now = SystemClock.elapsedRealtimeNanos()
        val untilTarget = targetNanos - now
        val handlerDelayNanos = (untilTarget - EARLY_WAKE_NANOS).coerceAtLeast(0L)
        val handlerDelayMs = handlerDelayNanos / 1_000_000L

        val runnable = Runnable {
            if (!state.isPlaying || generation != scheduleGeneration) return@Runnable
            if (!waitUntilNanos(targetNanos, generation)) return@Runnable
            if (!state.isPlaying || generation != scheduleGeneration) return@Runnable

            val actualTickNanos = SystemClock.elapsedRealtimeNanos()
            val lateByNanos = (actualTickNanos - targetNanos).coerceAtLeast(0L)
            val intervalNanos = computeIntervalNanos(state)

            // 진동/플래시 갱신 (일반 사운드 모드의 실제 소리는 AudioTrack 루프가 담당)
            playBeat(actualTickNanos, intervalNanos)

            if (!state.isPlaying || generation != scheduleGeneration) return@Runnable

            // 일반 사운드 모드에서는 다음 강박 시점을 AudioTrack 하드웨어 클록과 동기화하여
            // 장시간 재생에서도 카메라 플래시가 소리와 어긋나지 않도록 보정합니다.
            val audioStrongDelay = if (!state.isVibrationMode && state.currentBeat == 0) {
                soundManager?.getNextStrongBeatDelayNanos()
            } else {
                null
            }

            idealNextTickNanos = if (audioStrongDelay != null && audioStrongDelay > 0L) {
                SystemClock.elapsedRealtimeNanos() + audioStrongDelay
            } else if (lateByNanos > MAX_PHASE_CATCH_UP_NANOS) {
                // 큰 지연 뒤에 다음 간격을 짧게 만들어 '따라잡기' 하지 않습니다.
                // 귀에 들리는 박 간격의 안정성을 절대 위상보다 우선합니다.
                actualTickNanos + intervalNanos
            } else {
                targetNanos + intervalNanos
            }

            scheduleTick(idealNextTickNanos, generation)
        }

        scheduledTickRunnable = runnable
        ah.postDelayed(runnable, handlerDelayMs)
    }

    /**
     * 실제 소리는 매 박 SoundPool 호출이 아니라 SoundManager의 연속 PCM 루프가 담당합니다.
     * BPM 슬라이더처럼 값이 연속해서 바뀌는 경우 이전 재구성 요청을 제거해 불필요한
     * AudioTrack 생성/해제를 누적하지 않습니다.
     */
    private fun requestAudioLoopRebuild(delayMs: Long = 0L) {
        val ah = audioHandler ?: return

        audioRebuildRunnable?.let(ah::removeCallbacks)
        val snapshot = state
        val runnable = Runnable {
            if (!state.isPlaying) return@Runnable

            if (snapshot.isVibrationMode) {
                soundManager?.stopLoop()
            } else {
                soundManager?.startLoop(
                    bpm = snapshot.bpm,
                    beatUnit = snapshot.beatUnit,
                    beatsPerMeasure = snapshot.beatsPerMeasure
                )
            }
        }
        audioRebuildRunnable = runnable
        if (delayMs <= 0L) {
            ah.post(runnable)
        } else {
            ah.postDelayed(runnable, delayMs)
        }
    }

    private fun rescheduleNextTickForNewTempo(delayMs: Long = 0L) {
        if (!state.isPlaying) return

        val ah = audioHandler ?: return
        scheduledTickRunnable?.let(ah::removeCallbacks)

        val generation = ++scheduleGeneration
        idealNextTickNanos = SystemClock.elapsedRealtimeNanos() + (delayMs * 1_000_000L)
        scheduleTick(idealNextTickNanos, generation)
    }

    fun startMetronome() {
        cancelPausedAutoDismiss()
        isPausedNotificationActive = false
        clearMetronomeRunnable()
        ensureWakeLock()

        metronomeStartElapsedMs = SystemClock.elapsedRealtime()

        state = state.copy(
            isPlaying = true,
            currentBeat = 0,
            subBeatIndex = 0
        )
        onStateChangedListener?.invoke(state)

        updateMediaMetadata()
        updatePlaybackState()
        startTimeUpdateTimer()

        val notification = createNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isForeground = true

        // 실제 오디오는 한 마디 전체를 PCM으로 합성해 AudioTrack에서 샘플 단위로 반복합니다.
        // Java 타이머는 플래시/진동 표시만 담당하므로 타이머 지터가 소리에 전달되지 않습니다.
        if (!state.isVibrationMode) {
            soundManager?.startLoop(
                bpm = state.bpm,
                beatUnit = state.beatUnit,
                beatsPerMeasure = state.beatsPerMeasure
            )
        } else {
            soundManager?.stopLoop()
        }

        val generation = ++scheduleGeneration
        val initialAudioDelay = if (!state.isVibrationMode) {
            soundManager?.getNextStrongBeatDelayNanos()?.takeIf { it in 1L..200_000_000L } ?: 0L
        } else {
            0L
        }
        idealNextTickNanos = SystemClock.elapsedRealtimeNanos() + initialAudioDelay
        scheduleTick(idealNextTickNanos, generation)
    }

    private fun pauseMetronome() {
        clearMetronomeRunnable()
        stopTimeUpdateTimer()
        soundManager?.stopLoop()

        state = state.copy(
            isPlaying = false,
            currentBeat = 0,
            subBeatIndex = 0
        )
        onStateChangedListener?.invoke(state)

        metronomeStartElapsedMs = 0L
        releaseWakeLock()

        updatePlaybackState()
        updateMediaMetadata()

        if (isForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
            isForeground = false
        }
        isPausedNotificationActive = true
        updateNotification()
        schedulePausedAutoDismiss()
    }

    private fun schedulePausedAutoDismiss() {
        cancelPausedAutoDismiss()
        val mh = mainHandler ?: return
        val runnable = Runnable {
            pausedDismissRunnable = null
            if (!state.isPlaying && isPausedNotificationActive) {
                isPausedNotificationActive = false
                exitForegroundAndRemoveNotification()
                stopSelf()
            }
        }
        pausedDismissRunnable = runnable
        mh.postDelayed(runnable, PAUSED_NOTIFICATION_TIMEOUT_MS)
    }

    private fun cancelPausedAutoDismiss() {
        pausedDismissRunnable?.let { mainHandler?.removeCallbacks(it) }
        pausedDismissRunnable = null
    }

    private fun stopMetronome(removeNotification: Boolean) {
        cancelPausedAutoDismiss()
        clearMetronomeRunnable()
        stopTimeUpdateTimer()
        soundManager?.stopLoop()

        state = state.copy(
            isPlaying = false,
            currentBeat = 0,
            subBeatIndex = 0
        )
        onStateChangedListener?.invoke(state)

        metronomeStartElapsedMs = 0L
        updatePlaybackState()

        releaseWakeLock()

        if (removeNotification) {
            isPausedNotificationActive = false
            exitForegroundAndRemoveNotification()
        }
    }

    private fun togglePlayPause() {
        if (state.isPlaying) {
            pauseMetronome()
        } else {
            startMetronome()
        }
    }

    /**
     * 오디오 전용 고우선순위 스레드에서 실행되는 핵심 틱 함수.
     * 진동 및 플래시를 처리하고, 비주얼라이저용 진동 클록 스냅샷을 갱신합니다.
     */
    private fun playBeat(tickNanos: Long, intervalNanos: Long) {
        val current = state.currentBeat
        val isStrongBeat = (current == 0)

        vibLastTickNanos = tickNanos
        vibLastBeat = current
        vibBeatIntervalNanos = intervalNanos
        vibBeatsPerMeasure = state.beatsPerMeasure

        // 1) 진동 모드만 이 틱에서 직접 실행합니다.
        // 일반 소리는 SoundManager의 AudioTrack PCM 루프가 독립적으로 연속 재생합니다.
        if (state.isVibrationMode) {
            vibrate(isStrongBeat)
        }

        // 2) 플래시: 캐시된 설정 확인 후 메인 핸들러로 비동기 디스패치 (카메라 IPC로 인한 오디오 지연 완전 차단!)
        if (isStrongBeat && isFlashEnabledCache) {
            val flashDurationMs = minOf(80L, ((intervalNanos / 1_000_000L) * 0.45).toLong().coerceAtLeast(15L))
            mainHandler?.post {
                flashManager?.pulse(flashDurationMs)
            }
        }

        // 3) 다음 박 인덱스 갱신
        val nextBeat = (current + 1) % state.beatsPerMeasure
        state = state.copy(
            currentBeat = nextBeat,
            subBeatIndex = 0
        )
    }

    private fun updateNotification() {
        if (!isForeground && !isPausedNotificationActive) return
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(NOTIFICATION_ID, createNotification())
    }

    private fun cancelNotification() {
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(NOTIFICATION_ID)
    }

    private fun exitForegroundAndRemoveNotification() {
        if (isForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        isPausedNotificationActive = false
        cancelNotification()
    }

    private fun createNotification(): Notification {
        val mainIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val mainPendingIntent = PendingIntent.getActivity(
            this, 0, mainIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val playPauseIntent = Intent(this, MetronomeService::class.java).apply {
            action = ACTION_PLAY_PAUSE
        }
        val playPausePendingIntent = PendingIntent.getService(
            this, 1, playPauseIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, MetronomeService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 2, stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val prevSoundIntent = Intent(this, MetronomeService::class.java).apply {
            action = ACTION_PREV_SOUND
        }
        val prevSoundPendingIntent = PendingIntent.getService(
            this, 3, prevSoundIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val nextSoundIntent = Intent(this, MetronomeService::class.java).apply {
            action = ACTION_NEXT_SOUND
        }
        val nextSoundPendingIntent = PendingIntent.getService(
            this, 4, nextSoundIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val dismissIntent = Intent(this, MetronomeService::class.java).apply {
            action = ACTION_DISMISS_NOTIFICATION
        }
        val dismissPendingIntent = PendingIntent.getService(
            this, 5, dismissIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val strings = LanguageManager.getStrings(this)
        val timeText = if (state.isPlaying) getElapsedTimeText() else ""
        val statusSuffix = if (state.isPlaying) {
            "${strings.notificationRunning} $timeText"
        } else {
            strings.notificationPaused
        }
        val contentTitle = strings.appName
        val contentText = "${state.beatsPerMeasure}/${state.beatUnit} • ${state.bpm} BPM (${state.soundSetName}) • $statusSuffix"
        val subText = if (state.isPlaying) "${strings.notificationRunning} • $timeText" else strings.notificationPaused

        val playPauseIcon = if (state.isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }
        val playPauseTitle = if (state.isPlaying) {
            strings.actionPause
        } else {
            strings.actionPlay
        }

        val mediaStyle = MediaStyle()
            .setShowActionsInCompactView(0, 1, 2)

        mediaSession?.let {
            mediaStyle.setMediaSession(it.sessionToken)
        }

        val elapsedMs = if (metronomeStartElapsedMs != 0L) {
            SystemClock.elapsedRealtime() - metronomeStartElapsedMs
        } else {
            0L
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setStyle(mediaStyle)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(contentTitle)
            .setContentText(contentText)
            .setSubText(subText)
            .setContentIntent(mainPendingIntent)
            .addAction(android.R.drawable.ic_media_previous, strings.actionPrevSound, prevSoundPendingIntent)
            .addAction(playPauseIcon, playPauseTitle, playPausePendingIntent)
            .addAction(android.R.drawable.ic_media_next, strings.actionNextSound, nextSoundPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, strings.actionStop, stopPendingIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(state.isPlaying)
            .setOnlyAlertOnce(true)
            .setSilent(true)

        if (!state.isPlaying) {
            builder.setDeleteIntent(dismissPendingIntent)
        }

        if (state.isPlaying && metronomeStartElapsedMs != 0L) {
            builder.setUsesChronometer(true)
            builder.setShowWhen(true)
            builder.setWhen(System.currentTimeMillis() - elapsedMs)
        }

        return builder.build()
    }

    private fun clearMetronomeRunnable() {
        scheduleGeneration++
        scheduledTickRunnable?.let {
            audioHandler?.removeCallbacks(it)
        }
        scheduledTickRunnable = null
        audioRebuildRunnable?.let {
            audioHandler?.removeCallbacks(it)
        }
        audioRebuildRunnable = null
        notificationUpdateRunnable?.let {
            mainHandler?.removeCallbacks(it)
        }
        notificationUpdateRunnable = null
        idealNextTickNanos = 0L
        vibLastTickNanos = 0L
    }

    fun nextSoundSet() {
        soundManager?.nextSoundSet()
        applySoundSetChanged()
    }

    fun previousSoundSet() {
        soundManager?.previousSoundSet()
        applySoundSetChanged()
    }

    fun setSoundSetIndex(index: Int) {
        soundManager?.setSoundSetIndex(index)
        applySoundSetChanged()
    }

    private fun applySoundSetChanged() {
        val resolvedName = soundManager?.getCurrentSetName() ?: state.soundSetName
        state = state.copy(
            soundSetIndex = soundManager?.getCurrentSetIndex() ?: state.soundSetIndex,
            soundSetName = resolvedName
        )
        Prefs.saveSoundSetName(this, resolvedName)
        onStateChangedListener?.invoke(state)
        if (state.isPlaying) {
            state = state.copy(currentBeat = 0, subBeatIndex = 0)
            if (!state.isVibrationMode) requestAudioLoopRebuild()
            rescheduleNextTickForNewTempo()
        }
        if (isForeground || isPausedNotificationActive) {
            updateMediaMetadata()
            updateNotification()
        }
    }

    fun getSoundSetNames(): List<String> {
        return soundManager?.getSetNames() ?: emptyList()
    }

    fun getCurrentSoundSet(): String {
        return soundManager?.getCurrentSetName() ?: "None"
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        soundManager?.trimMemory()
    }

    override fun onDestroy() {
        onStateChangedListener = null
        clearMetronomeRunnable()
        mainHandler?.removeCallbacksAndMessages(null)
        audioHandler?.removeCallbacksAndMessages(null)
        stopMetronome(removeNotification = true)

        // 플래시 리스너 해제
        prefsListener?.let {
            getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(it)
        }
        prefsListener = null

        // 오디오 전용 스레드 안전 종료
        try {
            audioThread?.quitSafely()
        } catch (_: Exception) {
        }
        audioThread = null
        audioHandler = null

        try {
            mediaSession?.apply {
                isActive = false
                release()
            }
        } catch (_: Exception) {
        }
        mediaSession = null

        soundManager?.release()
        soundManager = null

        flashManager?.release()
        flashManager = null

        vibrator = null
        releaseWakeLock()
        wakeLock = null
        mainHandler = null

        super.onDestroy()
    }
}
