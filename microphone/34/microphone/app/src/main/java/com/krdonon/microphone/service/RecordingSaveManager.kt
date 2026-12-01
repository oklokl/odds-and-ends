package com.krdonon.microphone.service

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.krdonon.microphone.data.model.AudioFormat
import com.krdonon.microphone.data.repository.RecordingRepository
import com.krdonon.microphone.data.repository.SaveFailureReason
import com.krdonon.microphone.data.repository.SaveRecordingResult
import com.krdonon.microphone.data.repository.SaveRecordingStatus
import com.krdonon.microphone.utils.AutoCacheCleanupManager
import com.krdonon.microphone.utils.PendingRecordingManager
import com.krdonon.microphone.utils.PendingRecordingSession
import com.krdonon.microphone.utils.PendingSessionStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * 화면 회전, 네비게이션 백, 화면 잠금, ViewModel 수명 종료와 무관하게
 * 장시간 M4A 이동/복사 및 MP3 변환 작업을 안전하게 수행하는 애플리케이션 수명 저장 관리자.
 */
object RecordingSaveManager {

    private const val TAG = "RecordingSaveManager"
    private const val WAKE_LOCK_TAG = "com.krdonon.microphone:RecordingSaveWakeLock"
    private const val WAKE_LOCK_TIMEOUT_MS = 15L * 60L * 1000L // 저장/변환 작업 15분 안전 타임아웃 (Android Vitals 준수)

    private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saveMutex = Mutex()
    private var activeJob: Job? = null

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _activeSavingSessionId = MutableStateFlow<String?>(null)
    val activeSavingSessionId: StateFlow<String?> = _activeSavingSessionId.asStateFlow()

    private val _conversionProgress = MutableStateFlow<Float?>(null)
    val conversionProgress: StateFlow<Float?> = _conversionProgress.asStateFlow()

    private val _savingStatusMessage = MutableStateFlow<String?>(null)
    val savingStatusMessage: StateFlow<String?> = _savingStatusMessage.asStateFlow()

    private val _lastSaveResult = MutableStateFlow<SaveRecordingResult?>(null)
    val lastSaveResult: StateFlow<SaveRecordingResult?> = _lastSaveResult.asStateFlow()

    fun startSaveRecording(
        context: Context,
        tempFile: File,
        fileName: String,
        category: String,
        targetFormat: AudioFormat,
        targetBitrateKbps: Int,
        onResult: ((SaveRecordingResult) -> Unit)? = null
    ) {
        val appContext = context.applicationContext
        val session = PendingRecordingManager.findSessionByFile(appContext, tempFile)
            ?: PendingRecordingManager.ensureSessionForFile(
                appContext,
                tempFile,
                PendingSessionStatus.PENDING_SAVE
            )
        startSaveSession(
            context = appContext,
            session = session,
            fileName = fileName,
            category = category,
            targetFormat = targetFormat,
            targetBitrateKbps = targetBitrateKbps,
            onlyPartIndices = null,
            onResult = onResult
        )
    }

    fun startSaveSession(
        context: Context,
        session: PendingRecordingSession,
        fileName: String,
        category: String,
        targetFormat: AudioFormat,
        targetBitrateKbps: Int,
        onlyPartIndices: Set<Int>? = null,
        onResult: ((SaveRecordingResult) -> Unit)? = null
    ) {
        val appContext = context.applicationContext
        if (_isSaving.value) {
            Log.w(TAG, "Save already in progress (activeSession=${_activeSavingSessionId.value}), ignoring duplicate request")
            return
        }

        activeJob = saveScope.launch {
            val result = saveSessionAwait(
                context = appContext,
                session = session,
                fileName = fileName,
                category = category,
                targetFormat = targetFormat,
                targetBitrateKbps = targetBitrateKbps,
                onlyPartIndices = onlyPartIndices
            )
            onResult?.invoke(result)
        }
    }

    suspend fun saveSessionAwait(
        context: Context,
        session: PendingRecordingSession,
        fileName: String,
        category: String,
        targetFormat: AudioFormat,
        targetBitrateKbps: Int,
        onlyPartIndices: Set<Int>? = null
    ): SaveRecordingResult {
        val appContext = context.applicationContext
        return saveMutex.withLock {
            _isSaving.value = true
            _activeSavingSessionId.value = session.sessionId
            AutoCacheCleanupManager.onOperationStateChanged()
            _savingStatusMessage.value = "녹음 종료 확인 중..."
            _conversionProgress.value = if (targetFormat == AudioFormat.MP3) 0f else null

            val wakeLock = acquireWakeLock(appContext)
            try {
                // MediaRecorder 정상 종료/파일 닫힘 완료 전에는 복사/MP3 변환을 시작하지 않음
                RecordingStateManager.awaitStopCompleted()

                _savingStatusMessage.value = if (targetFormat == AudioFormat.MP3) {
                    "MP3 변환 및 저장 중..."
                } else {
                    "녹음 파일 저장 중..."
                }

                val repository = RecordingRepository.getInstance(appContext)
                val result = repository.saveSession(
                    session = session,
                    fileName = fileName,
                    category = category,
                    targetFormat = targetFormat,
                    targetBitrateKbps = targetBitrateKbps,
                    onlyPartIndices = onlyPartIndices,
                    onProgress = { progress ->
                        _conversionProgress.value = progress
                    }
                )

                if (result.savedRecordings.isNotEmpty()) {
                    RecordingStateManager.notifyRecordingSaved()
                }
                if (result.isFullSuccess) {
                    RecordingStateManager.clearLastCompletedSession()
                }

                PendingRecordingManager.scanRecoverableSessions(
                    context = appContext,
                    activeRecordingSessionId = RecordingStateManager.activeSessionId.value,
                    activeSavingSessionId = null
                )

                _lastSaveResult.value = result
                result
            } catch (ce: CancellationException) {
                Log.w(TAG, "Save job cancelled for session=${session.sessionId}")
                val cancelledResult = SaveRecordingResult(
                    status = SaveRecordingStatus.FAILURE,
                    savedRecordings = emptyList(),
                    failedParts = listOf(
                        com.krdonon.microphone.data.repository.PartSaveFailure(
                            partIndex = 1,
                            sourceFile = File(session.baseFilePath),
                            reason = SaveFailureReason.CANCELLED,
                            message = "저장이 취소되었습니다. 원본 녹음 파일은 보존되었습니다."
                        )
                    ),
                    sessionId = session.sessionId
                )
                _lastSaveResult.value = cancelledResult
                throw ce
            } finally {
                _conversionProgress.value = null
                _savingStatusMessage.value = null
                _activeSavingSessionId.value = null
                _isSaving.value = false
                releaseWakeLock(wakeLock)
                AutoCacheCleanupManager.onOperationStateChanged()
            }
        }
    }

    fun cancelActiveSave() {
        activeJob?.cancel()
    }

    fun consumeLastSaveResult() {
        _lastSaveResult.value = null
    }

    private fun acquireWakeLock(context: Context): PowerManager.WakeLock? {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)?.apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to acquire save WakeLock", e)
            null
        }
    }

    private fun releaseWakeLock(wakeLock: PowerManager.WakeLock?) {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock.release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to release save WakeLock", e)
        }
    }
}
