package com.krdonon.microphone.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.krdonon.microphone.MainActivity
import com.krdonon.microphone.data.repository.RecordingRepository
import com.krdonon.microphone.data.repository.SaveRecordingStatus
import com.krdonon.microphone.data.repository.SettingsRepository
import com.krdonon.microphone.utils.AudioRecorder
import com.krdonon.microphone.utils.BatteryProtectionPolicy
import com.krdonon.microphone.utils.PendingRecordingManager
import com.krdonon.microphone.utils.StorageSpaceHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class RecordingService : Service() {

    private var audioRecorder: AudioRecorder? = null
    private var currentOutputFile: File? = null
    private var currentSessionId: String? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var startJob: Job? = null
    private var stopJob: Job? = null
    private var amplitudeJob: Job? = null
    private var elapsedTimeJob: Job? = null
    private var recorderStateJob: Job? = null
    private var audioSpecJob: Job? = null
    private var storageMonitorJob: Job? = null
    private var batterySettingJob: Job? = null
    private var currentTargetDir: File? = null

    private val isStopping = AtomicBoolean(false)
    private val wakeLockController: RecordingWakeLockController by lazy {
        RecordingWakeLockController(
            defaultTimeoutMs = STARTUP_WAKE_LOCK_TIMEOUT_MS,
            onError = { message, error ->
                Log.w(TAG, message, error)
            },
            wakeLockAdapter = object : RecordingWakeLockController.WakeLockAdapter {
                private var wakeLock: PowerManager.WakeLock? = null

                override fun isHeld(): Boolean {
                    return wakeLock?.isHeld == true
                }

                override fun acquire(timeoutMs: Long) {
                    val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
                    val lock = wakeLock ?: pm.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        WAKE_LOCK_TAG
                    ).apply {
                        setReferenceCounted(false)
                        wakeLock = this
                    }
                    try {
                        lock.acquire(timeoutMs)
                    } catch (t: Throwable) {
                        wakeLock = null
                        throw t
                    }
                }

                override fun release() {
                    try {
                        if (wakeLock?.isHeld == true) {
                            wakeLock?.release()
                        }
                    } finally {
                        wakeLock = null
                    }
                }
            }
        )
    }

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var recordingRepository: RecordingRepository
    private lateinit var telephonyManager: TelephonyManager

    @Suppress("DEPRECATION")
    private var phoneStateListener: PhoneStateListener? = null
    private var telephonyCallback: Any? = null

    private var batteryReceiver: BroadcastReceiver? = null
    @Volatile
    private var autoSaveOnLowBatteryEnabled: Boolean = true
    @Volatile
    private var startedAtOrBelowLowBatteryThreshold: Boolean = false
    @Volatile
    private var lowBatteryWarningShown: Boolean = false

    private var lastElapsedMillis: Long = 0L
    private var lastNotificationSeconds: Long = -1L
    private var lowSpaceWarned: Boolean = false

    companion object {
        private const val TAG = "RecordingService"
        const val ACTION_START_RECORDING = "ACTION_START_RECORDING"
        const val ACTION_PAUSE_RECORDING = "ACTION_PAUSE_RECORDING"
        const val ACTION_RESUME_RECORDING = "ACTION_RESUME_RECORDING"
        const val ACTION_STOP_RECORDING = "ACTION_STOP_RECORDING"
        const val EXTRA_OUTPUT_FILE = "EXTRA_OUTPUT_FILE"
        const val EXTRA_SESSION_ID = "EXTRA_SESSION_ID"

        const val EXTRA_STOP_FROM_NOTIFICATION = "EXTRA_STOP_FROM_NOTIFICATION"
        const val EXTRA_OPEN_RECORDING_SCREEN = "EXTRA_OPEN_RECORDING_SCREEN"
        private const val NOTIFICATION_ID = 1001
        private const val ALERT_NOTIFICATION_ID = 1003
        private const val CHANNEL_ID = "recording_channel"
        private const val ALERT_CHANNEL_ID = "recording_alert_channel"

        private const val NOTIFICATION_UPDATE_INTERVAL_SEC = 1L
        private const val STORAGE_CHECK_INTERVAL_MS = 15_000L
        private const val WAKE_LOCK_TAG = "com.krdonon.microphone:RecordingTransitionWakeLock"
        private const val STARTUP_WAKE_LOCK_TIMEOUT_MS = RecordingWakeLockController.STARTUP_WAKE_LOCK_TIMEOUT_MS
        private const val RESUME_WAKE_LOCK_TIMEOUT_MS = RecordingWakeLockController.RESUME_WAKE_LOCK_TIMEOUT_MS
        private const val FINALIZE_WAKE_LOCK_TIMEOUT_MS = RecordingWakeLockController.FINALIZE_WAKE_LOCK_TIMEOUT_MS

        internal fun formatElapsedForNotification(millis: Long): String {
            val safeMillis = millis.coerceAtLeast(0L)
            val totalSeconds = safeMillis / 1000L
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
        }
    }

    override fun onCreate() {
        super.onCreate()

        settingsRepository = SettingsRepository(applicationContext)
        recordingRepository = RecordingRepository.getInstance(applicationContext)
        telephonyManager = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager

        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "onStartCommand - action: ${intent?.action}")

        if (intent == null) {
            // START_STICKY 재시작 시 활성 녹음이 없으므로 안전하게 종료
            if (audioRecorder == null) {
                stopSelf()
                return START_NOT_STICKY
            }
            return START_STICKY
        }

        if ((intent.action == ACTION_PAUSE_RECORDING || intent.action == ACTION_RESUME_RECORDING) &&
            (audioRecorder == null || !RecordingStateManager.isRecording.value)
        ) {
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent.action) {
            ACTION_START_RECORDING -> {
                if (!hasRecordAudioPermission()) {
                    Log.e(TAG, "RECORD_AUDIO permission not granted; refusing to start foreground service")
                    RecordingStateManager.onError("마이크 권한이 없어 녹음을 시작할 수 없습니다.")
                    stopSelf()
                    return START_NOT_STICKY
                }

                val outputFilePath = intent.getStringExtra(EXTRA_OUTPUT_FILE)
                val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)

                // startForegroundService 호출 직후 5초 제한 위반 방지 위해 즉시 startForeground 호출
                startForegroundCompat(createNotification("녹음 준비 중", false))

                if (outputFilePath == null) {
                    Log.e(TAG, "ACTION_START_RECORDING missing EXTRA_OUTPUT_FILE")
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }

                isStopping.set(false)
                startRecording(File(outputFilePath), sessionId)
            }

            ACTION_PAUSE_RECORDING -> pauseRecording()
            ACTION_RESUME_RECORDING -> resumeRecording()

            ACTION_STOP_RECORDING -> {
                val fromNotification =
                    intent.getBooleanExtra(EXTRA_STOP_FROM_NOTIFICATION, false)
                stopRecording(fromNotification)
            }
        }

        return if (intent.action == ACTION_START_RECORDING ||
            audioRecorder != null ||
            RecordingStateManager.isRecording.value
        ) {
            START_STICKY
        } else {
            START_NOT_STICKY
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun startRecording(outputFile: File, explicitSessionId: String?) {
        startJob?.cancel()
        startJob = serviceScope.launch {
            val targetDir = outputFile.parentFile ?: PendingRecordingManager.getPendingDirectory(applicationContext)
            if (!StorageSpaceHelper.hasEnoughSpaceToStartRecording(targetDir)) {
                val free = StorageSpaceHelper.getUsableSpaceBytes(targetDir)
                val msg = "저장 공간이 부족하여 녹음을 시작할 수 없습니다. (여유 공간: ${StorageSpaceHelper.formatBytes(free)})"
                Log.w(TAG, msg)
                RecordingStateManager.onError(msg)
                postAlertNotification("녹음 시작 실패", msg)
                withContext(Dispatchers.Main) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return@launch
            }

            val settings = settingsRepository.settingsFlow.first()
            if (!isActive || isStopping.get()) return@launch

            val session = if (explicitSessionId != null) {
                PendingRecordingManager.getSession(applicationContext, explicitSessionId)
                    ?: PendingRecordingManager.ensureSessionForFile(applicationContext, outputFile)
            } else {
                PendingRecordingManager.ensureSessionForFile(applicationContext, outputFile)
            }

            val hasPhonePermissions = ContextCompat.checkSelfPermission(
                this@RecordingService, Manifest.permission.READ_PHONE_STATE
            ) == PackageManager.PERMISSION_GRANTED && ContextCompat.checkSelfPermission(
                this@RecordingService, Manifest.permission.ANSWER_PHONE_CALLS
            ) == PackageManager.PERMISSION_GRANTED

            currentOutputFile = outputFile
            currentSessionId = session.sessionId
            currentTargetDir = targetDir
            RecordingStateManager.setActiveSession(session.sessionId, outputFile)

            storageMonitorJob?.cancel()
            storageMonitorJob = null
            audioRecorder?.release()
            releaseRecordingWakeLock()

            val recorder = AudioRecorder(
                context = applicationContext,
                settings = settings,
                onPartFileCreated = { partIdx, file ->
                    PendingRecordingManager.registerPartFile(
                        applicationContext,
                        session.sessionId,
                        partIdx,
                        file
                    )
                },
                onPartFileStarted = { partIdx, file ->
                    Log.i(TAG, "Recording continued seamlessly on part #$partIdx (${file.name})")
                },
                onPartFileDiscarded = { file ->
                    PendingRecordingManager.markPartUnusedDeleted(
                        applicationContext,
                        session.sessionId,
                        file
                    )
                }
            )
            audioRecorder = recorder

            // 시스템 오디오 WakeLock(AudioIn/MmapCapture)이 활성화되기 전 시작 준비 구간만 보호 후 즉시 해제
            val started = try {
                wakeLockController.withWakeLock(STARTUP_WAKE_LOCK_TIMEOUT_MS) {
                    recorder.startRecording(outputFile)
                }
            } catch (ce: CancellationException) {
                recorder.release()
                if (audioRecorder === recorder) {
                    audioRecorder = null
                }
                releaseRecordingWakeLock()
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "Unexpected exception while starting AudioRecorder", t)
                recorder.release()
                if (audioRecorder === recorder) {
                    audioRecorder = null
                }
                releaseRecordingWakeLock()
                PendingRecordingManager.markRecordingStopped(
                    context = applicationContext,
                    sessionId = session.sessionId,
                    elapsedMillis = 0L,
                    recordedFilesOverride = emptyList()
                )
                currentOutputFile = null
                currentSessionId = null
                currentTargetDir = null
                RecordingStateManager.onError("녹음을 시작하지 못했습니다.")
                withContext(Dispatchers.Main) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return@launch
            }

            if (!started || !isActive || isStopping.get()) {
                val specificError = (recorder.recordingState.value as? AudioRecorder.RecordingState.Error)?.message
                    ?: "녹음을 시작하지 못했습니다."
                Log.e(TAG, "Failed to start AudioRecorder: $specificError")
                recorder.release()
                if (audioRecorder === recorder) {
                    audioRecorder = null
                }
                releaseRecordingWakeLock()
                PendingRecordingManager.markRecordingStopped(
                    context = applicationContext,
                    sessionId = session.sessionId,
                    elapsedMillis = 0L,
                    recordedFilesOverride = emptyList()
                )
                currentOutputFile = null
                currentSessionId = null
                currentTargetDir = null
                RecordingStateManager.onError(specificError)
                withContext(Dispatchers.Main) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return@launch
            }

            val inputMode = recorder.activeInputMode
            val callBlockingActive = settings.blockCallsWhileRecording && hasPhonePermissions
            autoSaveOnLowBatteryEnabled = settings.autoSaveOnLowBattery
            lowBatteryWarningShown = false
            lastElapsedMillis = 0L
            lastNotificationSeconds = -1L
            lowSpaceWarned = false

            RecordingStateManager.onStart(
                inputMode = inputMode,
                callBlockingActive = callBlockingActive,
                sessionId = session.sessionId,
                outputFile = outputFile,
                audioSpec = recorder.activeAudioSpec.value
            )

            audioSpecJob?.cancel()
            audioSpecJob = launch {
                recorder.activeAudioSpec.collect { spec ->
                    if (RecordingStateManager.isRecording.value && audioRecorder === recorder) {
                        RecordingStateManager.updateActiveAudioSpec(spec)
                    }
                }
            }

            withContext(Dispatchers.Main) {
                if (RecordingStateManager.isRecording.value && audioRecorder === recorder) {
                    if (callBlockingActive) {
                        registerPhoneStateListener()
                    } else if (settings.blockCallsWhileRecording) {
                        Log.w(TAG, "Block calls feature is enabled but permissions are not granted.")
                    }
                    registerBatteryReceiver()
                }
            }

            batterySettingJob?.cancel()
            batterySettingJob = launch {
                settingsRepository.settingsFlow.collect { latestSettings ->
                    autoSaveOnLowBatteryEnabled = latestSettings.autoSaveOnLowBattery
                }
            }

            updateNotification(
                buildNotificationText(0L, isRecording = true, inputMode = inputMode),
                isRecording = true
            )

            // 오디오 진폭 전달
            amplitudeJob?.cancel()
            amplitudeJob = launch {
                recorder.currentAmplitude.collect { amp ->
                    RecordingStateManager.updateAmplitude(amp)
                }
            }

            // 경과 시간 전달 + 알림 1초 간격 갱신
            elapsedTimeJob?.cancel()
            elapsedTimeJob = launch {
                recorder.elapsedTime.collect { millis ->
                    lastElapsedMillis = millis
                    RecordingStateManager.updateElapsedTime(millis)

                    val totalSeconds = millis / 1000L
                    val needUpdate =
                        lastNotificationSeconds < 0L ||
                            (totalSeconds - lastNotificationSeconds) >= NOTIFICATION_UPDATE_INTERVAL_SEC

                    if (needUpdate) {
                        lastNotificationSeconds = totalSeconds
                        updateNotification(
                            buildNotificationText(millis, isRecording = true, inputMode = inputMode),
                            isRecording = true
                        )
                    }
                }
            }

            // MediaRecorder 오류 / 분할 실패 시 상태 동기화
            recorderStateJob?.cancel()
            recorderStateJob = launch {
                recorder.recordingState.collect { state ->
                    if (state is AudioRecorder.RecordingState.Error) {
                        handleRecorderErrorState(recorder, session.sessionId, state.message)
                    }
                }
            }

            // 주기적 저장 공간 모니터링 (저전력, 15초 간격)
            startStorageMonitor(targetDir, checkImmediately = false)
        }
    }

    private fun handleRecorderErrorState(
        recorder: AudioRecorder,
        sessionId: String,
        errorMessage: String
    ) {
        if (!isStopping.compareAndSet(false, true)) return
        Log.e(TAG, "Handling AudioRecorder error state: $errorMessage")

        stopJob?.cancel()
        stopJob = serviceScope.launch {
            try {
                unregisterPhoneStateListener()
                unregisterBatteryReceiver()
                batterySettingJob?.cancel()
                audioSpecJob?.cancel()
                amplitudeJob?.cancel()
                elapsedTimeJob?.cancel()
                storageMonitorJob?.cancel()

                val preservedSession = wakeLockController.withWakeLock(FINALIZE_WAKE_LOCK_TIMEOUT_MS) {
                    try {
                        recorder.release()
                    } finally {
                        if (audioRecorder === recorder) {
                            audioRecorder = null
                        }
                    }
                    val parts = recorder.getRecordedPartFiles()

                    PendingRecordingManager.markRecordingStopped(
                        context = applicationContext,
                        sessionId = sessionId,
                        elapsedMillis = lastElapsedMillis,
                        recordedFilesOverride = parts,
                        errorMessage = errorMessage
                    )
                }

                currentOutputFile = null
                currentSessionId = null
                currentTargetDir = null

                RecordingStateManager.onError(
                    message = errorMessage,
                    completedSessionId = preservedSession?.sessionId,
                    completedFile = preservedSession?.let { File(it.baseFilePath) }
                )

                val notifMsg = if (preservedSession != null) {
                    "$errorMessage 앱을 열어 녹음을 저장하세요."
                } else {
                    errorMessage
                }
                postAlertNotification("녹음 중단 안내", notifMsg)
            } finally {
                releaseRecordingWakeLock()
                withContext(Dispatchers.Main) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun stopRecordingOnCriticalCondition(reasonMessage: String) {
        if (!isStopping.compareAndSet(false, true)) return
        val recorder = audioRecorder
        val sessionId = currentSessionId
        val tempFile = currentOutputFile

        startJob?.cancel()
        startJob = null
        recorderStateJob?.cancel()
        batterySettingJob?.cancel()
        audioSpecJob?.cancel()
        amplitudeJob?.cancel()
        elapsedTimeJob?.cancel()
        storageMonitorJob?.cancel()

        stopJob = serviceScope.launch {
            try {
                unregisterPhoneStateListener()
                unregisterBatteryReceiver()
                RecordingStateManager.markFinalizing(true)

                val preservedSession = wakeLockController.withWakeLock(FINALIZE_WAKE_LOCK_TIMEOUT_MS) {
                    try {
                        recorder?.release()
                    } finally {
                        audioRecorder = null
                    }
                    val recordedParts = recorder?.getRecordedPartFiles().orEmpty()

                    if (sessionId != null) {
                        PendingRecordingManager.markRecordingStopped(
                            context = applicationContext,
                            sessionId = sessionId,
                            elapsedMillis = lastElapsedMillis,
                            recordedFilesOverride = recordedParts,
                            errorMessage = reasonMessage
                        )
                    } else {
                        null
                    }
                }

                currentOutputFile = null
                currentSessionId = null
                currentTargetDir = null

                RecordingStateManager.onError(
                    message = reasonMessage,
                    completedSessionId = preservedSession?.sessionId ?: sessionId,
                    completedFile = preservedSession?.let { File(it.baseFilePath) } ?: tempFile
                )

                postAlertNotification("저장 공간 부족으로 녹음 종료", reasonMessage)
            } finally {
                releaseRecordingWakeLock()
                withContext(Dispatchers.Main) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun stopRecordingForLowBattery(batteryPercent: Int) {
        if (!isStopping.compareAndSet(false, true)) return
        Log.w(TAG, "Battery dropped to $batteryPercent%; triggering safe emergency auto-save")

        RecordingStateManager.markFinalizing(true)

        startJob?.cancel()
        startJob = null
        recorderStateJob?.cancel()
        recorderStateJob = null
        batterySettingJob?.cancel()
        batterySettingJob = null
        audioSpecJob?.cancel()
        audioSpecJob = null
        amplitudeJob?.cancel()
        amplitudeJob = null
        elapsedTimeJob?.cancel()
        elapsedTimeJob = null
        storageMonitorJob?.cancel()
        storageMonitorJob = null
        unregisterPhoneStateListener()
        unregisterBatteryReceiver()

        val recorder = audioRecorder
        val tempFile = currentOutputFile
        val sessionId = currentSessionId

        stopJob = serviceScope.launch {
            try {
                val finalizedSession = wakeLockController.withWakeLock(FINALIZE_WAKE_LOCK_TIMEOUT_MS) {
                    try {
                        recorder?.release()
                    } finally {
                        if (audioRecorder === recorder) {
                            audioRecorder = null
                        }
                    }
                    val recordedParts = recorder?.getRecordedPartFiles().orEmpty()

                    if (sessionId != null) {
                        PendingRecordingManager.markRecordingStopped(
                            context = applicationContext,
                            sessionId = sessionId,
                            elapsedMillis = lastElapsedMillis,
                            recordedFilesOverride = recordedParts
                        )
                    } else if (tempFile != null) {
                        val ensured = PendingRecordingManager.ensureSessionForFile(applicationContext, tempFile)
                        PendingRecordingManager.markRecordingStopped(
                            context = applicationContext,
                            sessionId = ensured.sessionId,
                            elapsedMillis = lastElapsedMillis,
                            recordedFilesOverride = recordedParts
                        )
                    } else {
                        null
                    }
                }

                currentOutputFile = null
                currentSessionId = null
                currentTargetDir = null

                RecordingStateManager.onStop(
                    fromNotification = true,
                    completedSessionId = finalizedSession?.sessionId ?: sessionId,
                    completedFile = finalizedSession?.let { File(it.baseFilePath) } ?: tempFile
                )

                if (finalizedSession != null) {
                    updateNotification("배터리 부족($batteryPercent%)으로 자동 저장 중...", isRecording = false)
                    try {
                        val settings = settingsRepository.settingsFlow.first()
                        val defaultName = recordingRepository.generateFileName()
                        val bitrateKbps = settings.audioQuality.bitrate / 1000
                        val emergencyFormat = BatteryProtectionPolicy.resolveEmergencySaveFormat(
                            configuredFormat = settings.audioFormat,
                            tempFileExtension = File(finalizedSession.baseFilePath).extension
                        )
                        val result = RecordingSaveManager.saveSessionAwait(
                            context = applicationContext,
                            session = finalizedSession,
                            fileName = defaultName,
                            category = "미지정",
                            targetFormat = emergencyFormat,
                            targetBitrateKbps = bitrateKbps
                        )

                        when (result.status) {
                            SaveRecordingStatus.FULL_SUCCESS -> {
                                val savedFileName = result.savedRecordings.firstOrNull()?.fileName ?: defaultName
                                BatteryProtectionPolicy.saveNotice(
                                    context = applicationContext,
                                    fileName = savedFileName,
                                    batteryPercent = batteryPercent
                                )
                                postAlertNotification(
                                    "배터리 부족(${batteryPercent}%) 자동 저장 완료",
                                    "갑작스러운 전원 꺼짐을 방지하기 위해 '$savedFileName'(으)로 안전하게 자동 저장되었습니다."
                                )
                            }
                            SaveRecordingStatus.PARTIAL_SUCCESS -> {
                                val savedFileName = result.savedRecordings.firstOrNull()?.fileName ?: defaultName
                                BatteryProtectionPolicy.saveNotice(
                                    context = applicationContext,
                                    fileName = savedFileName,
                                    batteryPercent = batteryPercent
                                )
                                val msg = "배터리 부족(${batteryPercent}%)으로 녹음을 종료하고 일부 파일을 저장했습니다. 실패한 ${result.failedParts.size}개 분할 파일은 앱에서 복구할 수 있습니다."
                                RecordingStateManager.notifyAutoSaveAlert(msg)
                                postAlertNotification("배터리 부족 일부 자동 저장", msg)
                            }
                            SaveRecordingStatus.FAILURE -> {
                                val msg = "배터리 부족(${batteryPercent}%)으로 녹음을 안전하게 종료했으나 자동 저장에 실패했습니다. 원본 녹음 파일은 보존되었습니다."
                                RecordingStateManager.notifyAutoSaveAlert(msg)
                                postAlertNotification("배터리 부족 저장 실패 (원본 보존됨)", msg)
                            }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        Log.e(TAG, "Low-battery auto-save failed", e)
                        val msg = "배터리 부족(${batteryPercent}%)으로 녹음을 종료했으나 자동 저장 중 오류가 발생했습니다. 원본 녹음 파일은 보존되었습니다."
                        RecordingStateManager.notifyAutoSaveAlert(msg)
                        postAlertNotification("배터리 부족 저장 실패 (원본 보존됨)", msg)
                    }
                }
            } finally {
                releaseRecordingWakeLock()
                withContext(Dispatchers.Main) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun pauseRecording() {
        val recorder = audioRecorder
        if (recorder == null || !RecordingStateManager.isRecording.value || isStopping.get()) {
            if (audioRecorder == null) {
                releaseRecordingWakeLock()
                stopSelf()
            }
            return
        }

        recorder.pauseRecording()
        if (recorder.recordingState.value !is AudioRecorder.RecordingState.Paused) {
            return
        }

        RecordingStateManager.onPause()
        storageMonitorJob?.cancel()
        storageMonitorJob = null
        releaseRecordingWakeLock()

        updateNotification(
            buildNotificationText(lastElapsedMillis, isRecording = false, inputMode = recorder.activeInputMode),
            isRecording = false
        )
    }

    private fun resumeRecording() {
        val recorder = audioRecorder
        if (recorder == null || !RecordingStateManager.isRecording.value || isStopping.get()) {
            if (audioRecorder == null) {
                releaseRecordingWakeLock()
                stopSelf()
            }
            return
        }

        wakeLockController.withWakeLock(RESUME_WAKE_LOCK_TIMEOUT_MS) {
            recorder.resumeRecording()
        }
        if (recorder.recordingState.value !is AudioRecorder.RecordingState.Recording) {
            return
        }

        RecordingStateManager.onResume()
        startStorageMonitor(
            currentTargetDir ?: PendingRecordingManager.getPendingDirectory(applicationContext),
            checkImmediately = true
        )

        updateNotification(
            buildNotificationText(lastElapsedMillis, isRecording = true, inputMode = recorder.activeInputMode),
            isRecording = true
        )
    }

    private fun stopRecording(fromNotification: Boolean = false) {
        if (!isStopping.compareAndSet(false, true)) {
            Log.d(TAG, "stopRecording ignored: already stopping")
            return
        }

        Log.d(TAG, "stopRecording called (fromNotification=$fromNotification)")
        RecordingStateManager.markFinalizing(true)

        startJob?.cancel()
        startJob = null
        recorderStateJob?.cancel()
        recorderStateJob = null
        batterySettingJob?.cancel()
        batterySettingJob = null
        audioSpecJob?.cancel()
        audioSpecJob = null
        amplitudeJob?.cancel()
        amplitudeJob = null
        elapsedTimeJob?.cancel()
        elapsedTimeJob = null
        storageMonitorJob?.cancel()
        storageMonitorJob = null
        unregisterPhoneStateListener()
        unregisterBatteryReceiver()

        val recorder = audioRecorder
        val tempFile = currentOutputFile
        val sessionId = currentSessionId

        stopJob = serviceScope.launch {
            try {
                // MediaRecorder.stop()/release() 및 세션 메타데이터 반영 완료 시점까지만 짧은 전환 WakeLock으로 보호
                val finalizedSession = wakeLockController.withWakeLock(FINALIZE_WAKE_LOCK_TIMEOUT_MS) {
                    try {
                        recorder?.release()
                    } finally {
                        if (audioRecorder === recorder) {
                            audioRecorder = null
                        }
                    }
                    val recordedParts = recorder?.getRecordedPartFiles().orEmpty()

                    if (sessionId != null) {
                        PendingRecordingManager.markRecordingStopped(
                            context = applicationContext,
                            sessionId = sessionId,
                            elapsedMillis = lastElapsedMillis,
                            recordedFilesOverride = recordedParts
                        )
                    } else if (tempFile != null) {
                        val ensured = PendingRecordingManager.ensureSessionForFile(applicationContext, tempFile)
                        PendingRecordingManager.markRecordingStopped(
                            context = applicationContext,
                            sessionId = ensured.sessionId,
                            elapsedMillis = lastElapsedMillis,
                            recordedFilesOverride = recordedParts
                        )
                    } else {
                        null
                    }
                }

                currentOutputFile = null
                currentSessionId = null
                currentTargetDir = null

                RecordingStateManager.onStop(
                    fromNotification = fromNotification,
                    completedSessionId = finalizedSession?.sessionId ?: sessionId,
                    completedFile = finalizedSession?.let { File(it.baseFilePath) } ?: tempFile
                )

                if (fromNotification && finalizedSession != null) {
                    updateNotification("녹음 파일 저장 중...", isRecording = false)
                    try {
                        val settings = settingsRepository.settingsFlow.first()
                        val defaultName = recordingRepository.generateFileName()
                        val bitrateKbps = settings.audioQuality.bitrate / 1000
                        val result = RecordingSaveManager.saveSessionAwait(
                            context = applicationContext,
                            session = finalizedSession,
                            fileName = defaultName,
                            category = "미지정",
                            targetFormat = settings.audioFormat,
                            targetBitrateKbps = bitrateKbps
                        )

                        when (result.status) {
                            SaveRecordingStatus.FULL_SUCCESS -> {
                                Log.d(TAG, "Auto save completed successfully (${result.savedRecordings.size} file(s))")
                            }
                            SaveRecordingStatus.PARTIAL_SUCCESS -> {
                                val msg = "일부 분할 파일 저장에 실패했습니다(${result.failedParts.size}개). 앱에서 실패한 파일을 다시 저장할 수 있습니다."
                                RecordingStateManager.notifyAutoSaveAlert(msg)
                                postAlertNotification("일부 녹음 저장 실패", msg)
                            }
                            SaveRecordingStatus.FAILURE -> {
                                val msg = result.errorSummary ?: "녹음 자동 저장에 실패했습니다. 원본 녹음 파일은 보존되었습니다."
                                RecordingStateManager.notifyAutoSaveAlert(msg)
                                postAlertNotification("녹음 저장 실패 (원본 보존됨)", msg)
                            }
                        }
                    } catch (ce: CancellationException) {
                        val msg = "녹음 저장이 취소되었습니다. 원본 녹음 파일은 보존되었습니다."
                        RecordingStateManager.notifyAutoSaveAlert(msg)
                        postAlertNotification("녹음 저장 취소 (원본 보존됨)", msg)
                        throw ce
                    } catch (e: Exception) {
                        Log.e(TAG, "Auto save failed", e)
                        val msg = "자동 저장 중 오류가 발생했습니다. 원본 녹음 파일은 보존되었습니다."
                        RecordingStateManager.notifyAutoSaveAlert(msg)
                        postAlertNotification("녹음 저장 실패 (원본 보존됨)", msg)
                    }
                }
            } finally {
                releaseRecordingWakeLock()
                withContext(Dispatchers.Main) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun isActivelyRecording(): Boolean {
        return audioRecorder != null &&
            !isStopping.get() &&
            RecordingStateManager.isRecording.value &&
            !RecordingStateManager.isPaused.value
    }

    private fun startStorageMonitor(targetDir: File, checkImmediately: Boolean) {
        storageMonitorJob?.cancel()
        storageMonitorJob = serviceScope.launch {
            if (checkImmediately && isActive && !isStopping.get() && isActivelyRecording()) {
                if (!checkStorageSpaceOnce(targetDir)) return@launch
            }
            while (isActive && !isStopping.get() && isActivelyRecording()) {
                delay(STORAGE_CHECK_INTERVAL_MS)
                if (!isActive || isStopping.get() || !isActivelyRecording()) break
                if (!checkStorageSpaceOnce(targetDir)) break
            }
        }
    }

    private fun checkStorageSpaceOnce(targetDir: File): Boolean {
        val usable = StorageSpaceHelper.getUsableSpaceBytes(targetDir)
        if (usable <= StorageSpaceHelper.CRITICAL_SPACE_STOP_BYTES) {
            val stopMsg =
                "저장 공간이 부족하여(${StorageSpaceHelper.formatBytes(usable)}) 녹음을 안전하게 종료했습니다. 녹음된 파일은 보존되었습니다."
            Log.w(TAG, stopMsg)
            stopRecordingOnCriticalCondition(stopMsg)
            return false
        } else if (usable <= StorageSpaceHelper.LOW_SPACE_WARNING_BYTES && !lowSpaceWarned) {
            lowSpaceWarned = true
            val warnMsg =
                "저장 공간이 부족합니다(남은 공간: ${StorageSpaceHelper.formatBytes(usable)}). 공간이 더 부족해지면 녹음이 안전하게 중지됩니다."
            Log.w(TAG, warnMsg)
            RecordingStateManager.notifyStorageWarning(warnMsg)
            postAlertNotification("저장 공간 부족 경고", warnMsg)
        }
        return true
    }

    private fun releaseRecordingWakeLock() {
        wakeLockController.release()
    }

    @SuppressLint("MissingPermission")
    private fun registerPhoneStateListener() {
        unregisterPhoneStateListener()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            registerModernTelephonyCallback()
        } else {
            registerLegacyPhoneStateListener()
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    @SuppressLint("MissingPermission")
    private fun registerModernTelephonyCallback() {
        val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
            override fun onCallStateChanged(state: Int) {
                if (state == TelephonyManager.CALL_STATE_RINGING) {
                    endIncomingCall()
                }
            }
        }
        telephonyCallback = callback
        telephonyManager.registerTelephonyCallback(ContextCompat.getMainExecutor(this), callback)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun registerLegacyPhoneStateListener() {
        phoneStateListener = object : PhoneStateListener() {
            @Deprecated("Deprecated in Java")
            override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                if (state == TelephonyManager.CALL_STATE_RINGING) {
                    endIncomingCall()
                }
            }
        }
        telephonyManager.listen(phoneStateListener, PhoneStateListener.LISTEN_CALL_STATE)
    }

    @SuppressLint("MissingPermission")
    private fun endIncomingCall() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val telecomManager =
                    getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                @Suppress("DEPRECATION")
                telecomManager?.endCall()
            } else {
                val telephony =
                    getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
                val endCallMethod = telephony.javaClass.getMethod("endCall")
                endCallMethod.invoke(telephony)
            }
            Log.d(TAG, "Incoming call blocked during recording")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to end call", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun unregisterPhoneStateListener() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (telephonyCallback as? TelephonyCallback)?.let { cb ->
                try {
                    telephonyManager.unregisterTelephonyCallback(cb)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to unregister TelephonyCallback", e)
                }
                telephonyCallback = null
            }
        }
        phoneStateListener?.let {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                telephonyManager.listen(it, PhoneStateListener.LISTEN_NONE)
                phoneStateListener = null
            } else {
                android.os.Handler(Looper.getMainLooper()).post {
                    phoneStateListener?.let { listener ->
                        telephonyManager.listen(listener, PhoneStateListener.LISTEN_NONE)
                        phoneStateListener = null
                    }
                }
            }
        }
    }

    // ---------- 알림 관련 ----------

    private fun createNotificationChannel() {
        val notificationManager =
            getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channel = NotificationChannel(
            CHANNEL_ID,
            "녹음 알림",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "녹음 진행 상태를 표시합니다"
            setSound(null, null)
        }
        notificationManager.createNotificationChannel(channel)

        val alertChannel = NotificationChannel(
            ALERT_CHANNEL_ID,
            "녹음 경고 및 저장 알림",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "저장 공간 부족, 오류 및 미저장 파일 안내를 표시합니다"
        }
        notificationManager.createNotificationChannel(alertChannel)
    }

    private fun postAlertNotification(title: String, message: String) {
        try {
            val openAppIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                10,
                openAppIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val notification = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()

            val notificationManager =
                getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.notify(ALERT_NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to post alert notification", e)
        }
    }

    private fun createNotification(
        contentText: String,
        isRecording: Boolean
    ): Notification {
        val notificationIntent = Intent(this, MainActivity::class.java).apply {
            putExtra(EXTRA_OPEN_RECORDING_SCREEN, true)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            notificationIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val playPauseAction = if (isRecording) {
            val pauseIntent = Intent(this, RecordingService::class.java).apply {
                action = ACTION_PAUSE_RECORDING
            }
            val pausePendingIntent = PendingIntent.getService(
                this,
                1,
                pauseIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_pause,
                "일시정지",
                pausePendingIntent
            ).build()
        } else {
            val resumeIntent = Intent(this, RecordingService::class.java).apply {
                action = ACTION_RESUME_RECORDING
            }
            val resumePendingIntent = PendingIntent.getService(
                this,
                2,
                resumeIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_play,
                "재개",
                resumePendingIntent
            ).build()
        }

        val stopIntent = Intent(this, RecordingService::class.java).apply {
            action = ACTION_STOP_RECORDING
            putExtra(EXTRA_STOP_FROM_NOTIFICATION, true)
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            3,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_delete,
            "정지",
            stopPendingIntent
        ).build()

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("상단 마이크")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pendingIntent)
            .addAction(playPauseAction)
            .addAction(stopAction)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun updateNotification(contentText: String, isRecording: Boolean) {
        val notification = createNotification(contentText, isRecording)
        val notificationManager =
            getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotificationText(
        millis: Long,
        isRecording: Boolean,
        inputMode: RecordingInputMode = RecordingStateManager.activeInputMode.value
    ): String {
        val timeText = formatElapsedForNotification(millis)
        val statusText = if (isRecording) "녹음 중…" else "일시정지됨"
        return "$timeText  $statusText · ${inputMode.shortLabel}"
    }

    private fun registerBatteryReceiver() {
        unregisterBatteryReceiver()
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        var initialSticky = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null || isStopping.get()) return
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val pct = BatteryProtectionPolicy.calculateBatteryPercent(level, scale)
                val isCharging = BatteryProtectionPolicy.isChargingStatus(status)

                if (initialSticky) {
                    initialSticky = false
                    startedAtOrBelowLowBatteryThreshold =
                        pct in 0..BatteryProtectionPolicy.LOW_BATTERY_AUTO_SAVE_THRESHOLD_PERCENT
                    if (startedAtOrBelowLowBatteryThreshold && !isCharging && autoSaveOnLowBatteryEnabled && !lowBatteryWarningShown) {
                        lowBatteryWarningShown = true
                        postAlertNotification(
                            "배터리 부족 주의",
                            "현재 배터리가 ${pct}%입니다. 2% 이하로 내려가면 녹음을 자동 저장합니다."
                        )
                    }
                    return
                }

                if (BatteryProtectionPolicy.shouldTriggerLowBatteryAutoSave(
                        batteryPercent = pct,
                        isCharging = isCharging,
                        autoSaveEnabled = autoSaveOnLowBatteryEnabled,
                        startedAtOrBelowThreshold = startedAtOrBelowLowBatteryThreshold
                    )
                ) {
                    stopRecordingForLowBattery(pct)
                } else if (!isCharging && pct > BatteryProtectionPolicy.LOW_BATTERY_AUTO_SAVE_THRESHOLD_PERCENT) {
                    startedAtOrBelowLowBatteryThreshold = false
                }
            }
        }
        batteryReceiver = receiver
        val sticky = ContextCompat.registerReceiver(
            this,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        if (sticky != null && initialSticky) {
            initialSticky = false
            val level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val status = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val pct = BatteryProtectionPolicy.calculateBatteryPercent(level, scale)
            val isCharging = BatteryProtectionPolicy.isChargingStatus(status)
            startedAtOrBelowLowBatteryThreshold =
                pct in 0..BatteryProtectionPolicy.LOW_BATTERY_AUTO_SAVE_THRESHOLD_PERCENT
            if (startedAtOrBelowLowBatteryThreshold && !isCharging && autoSaveOnLowBatteryEnabled && !lowBatteryWarningShown) {
                lowBatteryWarningShown = true
                postAlertNotification(
                    "배터리 부족 주의",
                    "현재 배터리가 ${pct}%입니다. 2% 이하로 내려가면 녹음을 자동 저장합니다."
                )
            }
        }
    }

    private fun unregisterBatteryReceiver() {
        batteryReceiver?.let { receiver ->
            try {
                unregisterReceiver(receiver)
            } catch (_: Exception) {}
            batteryReceiver = null
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "onDestroy()")
        unregisterPhoneStateListener()
        unregisterBatteryReceiver()
        startJob?.cancel()
        recorderStateJob?.cancel()
        batterySettingJob?.cancel()
        audioSpecJob?.cancel()
        amplitudeJob?.cancel()
        elapsedTimeJob?.cancel()
        storageMonitorJob?.cancel()
        try {
            audioRecorder?.release()
        } finally {
            audioRecorder = null
            releaseRecordingWakeLock()
            currentTargetDir = null
        }
        serviceScope.cancel()
    }
}
