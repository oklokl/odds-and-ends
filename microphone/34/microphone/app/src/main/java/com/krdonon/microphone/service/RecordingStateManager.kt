package com.krdonon.microphone.service

import com.krdonon.microphone.utils.AutoCacheCleanupManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import java.io.File

enum class RecordingInputMode(val label: String, val shortLabel: String) {
    TOP_MIC("상단 마이크", "상단"),
    BOTTOM_MIC("하단 마이크", "하단"),
    STEREO("스테레오 (상단+하단)", "스테레오"),
    USB_MIC("USB-C 외장 마이크", "USB-C"),
    BLUETOOTH("블루투스 마이크", "블루투스")
}

data class ActiveRecordingAudioSpec(
    val formatLabel: String,
    val configuredSpecText: String,
    val actualInputSpecText: String,
    val routedDeviceName: String,
    val isUsbRouted: Boolean,
    val isResampledOrConverted: Boolean,
    val isHardwareSpecUnknown: Boolean,
    val statusNote: String? = null
)

object RecordingStateManager {

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _isFinalizing = MutableStateFlow(false)
    val isFinalizing: StateFlow<Boolean> = _isFinalizing.asStateFlow()

    // 현재 활성화된 마이크 입력 모드
    private val _activeInputMode = MutableStateFlow(RecordingInputMode.BOTTOM_MIC)
    val activeInputMode: StateFlow<RecordingInputMode> = _activeInputMode.asStateFlow()

    // 실제 녹음 규격 및 라우팅 장치 정보
    private val _activeAudioSpec = MutableStateFlow<ActiveRecordingAudioSpec?>(null)
    val activeAudioSpec: StateFlow<ActiveRecordingAudioSpec?> = _activeAudioSpec.asStateFlow()

    // 녹음 중 전화 차단 활성 여부
    private val _isCallBlockingActive = MutableStateFlow(false)
    val isCallBlockingActive: StateFlow<Boolean> = _isCallBlockingActive.asStateFlow()

    // 현재 진폭 (0 ~ 32767)
    private val _amplitude = MutableStateFlow(0)
    val amplitude: StateFlow<Int> = _amplitude.asStateFlow()

    // 알림바에서 정지했는지 여부
    private val _stoppedFromNotification = MutableStateFlow(false)
    val stoppedFromNotification: StateFlow<Boolean> =
        _stoppedFromNotification.asStateFlow()

    // 경과 시간
    private val _elapsedTime = MutableStateFlow(0L)
    val elapsedTime: StateFlow<Long> = _elapsedTime.asStateFlow()

    // 현재 녹음 중인 세션 ID / 기본 출력 파일
    private val _activeSessionId = MutableStateFlow<String?>(null)
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    private val _activeOutputFile = MutableStateFlow<File?>(null)
    val activeOutputFile: StateFlow<File?> = _activeOutputFile.asStateFlow()

    // 방금 종료된 세션 (저장 다이얼로그에서 복원/재진입 시에도 안전하게 참조)
    private val _lastCompletedSessionId = MutableStateFlow<String?>(null)
    val lastCompletedSessionId: StateFlow<String?> = _lastCompletedSessionId.asStateFlow()

    private val _lastCompletedOutputFile = MutableStateFlow<File?>(null)
    val lastCompletedOutputFile: StateFlow<File?> = _lastCompletedOutputFile.asStateFlow()

    // 저장 공간 경고 및 녹음/자동저장 오류 메시지
    private val _storageWarningMessage = MutableStateFlow<String?>(null)
    val storageWarningMessage: StateFlow<String?> = _storageWarningMessage.asStateFlow()

    private val _recordingErrorMessage = MutableStateFlow<String?>(null)
    val recordingErrorMessage: StateFlow<String?> = _recordingErrorMessage.asStateFlow()

    private val _autoSaveAlertMessage = MutableStateFlow<String?>(null)
    val autoSaveAlertMessage: StateFlow<String?> = _autoSaveAlertMessage.asStateFlow()

    fun setActiveSession(sessionId: String?, outputFile: File?) {
        _activeSessionId.value = sessionId
        _activeOutputFile.value = outputFile
    }

    fun updateActiveAudioSpec(spec: ActiveRecordingAudioSpec?) {
        _activeAudioSpec.value = spec
    }

    fun onStart(
        inputMode: RecordingInputMode = RecordingInputMode.BOTTOM_MIC,
        callBlockingActive: Boolean = false,
        sessionId: String? = _activeSessionId.value,
        outputFile: File? = _activeOutputFile.value,
        audioSpec: ActiveRecordingAudioSpec? = null
    ) {
        _activeInputMode.value = inputMode
        _activeAudioSpec.value = audioSpec
        _isCallBlockingActive.value = callBlockingActive
        _activeSessionId.value = sessionId
        _activeOutputFile.value = outputFile
        _lastCompletedSessionId.value = null
        _lastCompletedOutputFile.value = null
        _recordingErrorMessage.value = null
        _storageWarningMessage.value = null
        _isFinalizing.value = false
        _isRecording.value = true
        _isPaused.value = false
        _stoppedFromNotification.value = false
        _amplitude.value = 0
        _elapsedTime.value = 0L
        AutoCacheCleanupManager.onOperationStateChanged()
    }

    fun onPause() {
        _isPaused.value = true
        AutoCacheCleanupManager.onOperationStateChanged()
    }

    fun onResume() {
        _isPaused.value = false
        AutoCacheCleanupManager.onOperationStateChanged()
    }

    fun markFinalizing(finalizing: Boolean = true) {
        _isFinalizing.value = finalizing
        AutoCacheCleanupManager.onOperationStateChanged()
    }

    fun onStop(
        fromNotification: Boolean,
        completedSessionId: String? = _activeSessionId.value,
        completedFile: File? = _activeOutputFile.value
    ) {
        _isRecording.value = false
        _isPaused.value = false
        _isFinalizing.value = false
        _isCallBlockingActive.value = false
        _activeAudioSpec.value = null
        _stoppedFromNotification.value = fromNotification
        _amplitude.value = 0
        _elapsedTime.value = 0L
        _activeSessionId.value = null
        _activeOutputFile.value = null
        if (!fromNotification && (completedSessionId != null || completedFile != null)) {
            _lastCompletedSessionId.value = completedSessionId
            _lastCompletedOutputFile.value = completedFile
        }
        AutoCacheCleanupManager.onOperationStateChanged()
    }

    fun onError(
        message: String,
        completedSessionId: String? = _activeSessionId.value,
        completedFile: File? = _activeOutputFile.value
    ) {
        _isRecording.value = false
        _isPaused.value = false
        _isFinalizing.value = false
        _isCallBlockingActive.value = false
        _activeAudioSpec.value = null
        _amplitude.value = 0
        _elapsedTime.value = 0L
        _activeSessionId.value = null
        _activeOutputFile.value = null
        if (completedSessionId != null || completedFile != null) {
            _lastCompletedSessionId.value = completedSessionId
            _lastCompletedOutputFile.value = completedFile
        }
        _recordingErrorMessage.value = message
        AutoCacheCleanupManager.onOperationStateChanged()
    }

    suspend fun awaitStopCompleted() {
        combine(_isRecording, _isFinalizing) { recording, finalizing ->
            !recording && !finalizing
        }.first { ready -> ready }
    }

    fun updateAmplitude(value: Int) {
        _amplitude.value = value
    }

    fun updateElapsedTime(millis: Long) {
        _elapsedTime.value = millis
    }

    fun notifyStorageWarning(message: String) {
        _storageWarningMessage.value = message
    }

    fun consumeStorageWarning() {
        _storageWarningMessage.value = null
    }

    fun consumeRecordingError() {
        _recordingErrorMessage.value = null
    }

    fun notifyAutoSaveAlert(message: String) {
        _autoSaveAlertMessage.value = message
    }

    fun consumeAutoSaveAlert() {
        _autoSaveAlertMessage.value = null
    }

    fun clearLastCompletedSession() {
        _lastCompletedSessionId.value = null
        _lastCompletedOutputFile.value = null
    }

    // 알림바 자동 저장 완료 카운터 (HomeScreen 목록 동기화용)
    private val _recordingSavedCount = MutableStateFlow(0)
    val recordingSavedCount: StateFlow<Int> = _recordingSavedCount.asStateFlow()

    fun consumeStoppedFromNotification() {
        _stoppedFromNotification.value = false
    }

    fun notifyRecordingSaved() {
        _recordingSavedCount.value += 1
    }
}
