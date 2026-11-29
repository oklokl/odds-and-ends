package com.krdonon.microphone.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RecordingInputMode(val label: String, val shortLabel: String) {
    TOP_MIC("상단 마이크", "상단"),
    BOTTOM_MIC("하단 마이크", "하단"),
    STEREO("스테레오 (상단+하단)", "스테레오"),
    BLUETOOTH("블루투스 마이크", "블루투스")
}

object RecordingStateManager {

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    // 🎙️ 현재 활성화된 마이크 입력 모드
    private val _activeInputMode = MutableStateFlow(RecordingInputMode.BOTTOM_MIC)
    val activeInputMode: StateFlow<RecordingInputMode> = _activeInputMode.asStateFlow()

    // 📵 녹음 중 전화 차단 활성 여부
    private val _isCallBlockingActive = MutableStateFlow(false)
    val isCallBlockingActive: StateFlow<Boolean> = _isCallBlockingActive.asStateFlow()

    // 🔊 현재 진폭 (0 ~ 32767)
    private val _amplitude = MutableStateFlow(0)
    val amplitude: StateFlow<Int> = _amplitude.asStateFlow()

    // ✨ 알림바에서 정지했는지 여부
    private val _stoppedFromNotification = MutableStateFlow(false)
    val stoppedFromNotification: StateFlow<Boolean> =
        _stoppedFromNotification.asStateFlow()

    // ⏱ 경과 시간
    private val _elapsedTime = MutableStateFlow(0L)
    val elapsedTime: StateFlow<Long> = _elapsedTime.asStateFlow()

    fun onStart(
        inputMode: RecordingInputMode = RecordingInputMode.BOTTOM_MIC,
        callBlockingActive: Boolean = false
    ) {
        _activeInputMode.value = inputMode
        _isCallBlockingActive.value = callBlockingActive
        _isRecording.value = true
        _isPaused.value = false
        _stoppedFromNotification.value = false
        _amplitude.value = 0
        _elapsedTime.value = 0L       // 시작 시 0으로
    }

    fun onPause() {
        _isPaused.value = true
    }

    fun onResume() {
        _isPaused.value = false
    }

    fun onStop(fromNotification: Boolean) {
        _isRecording.value = false
        _isPaused.value = false
        _isCallBlockingActive.value = false
        _stoppedFromNotification.value = fromNotification
        _amplitude.value = 0          // 정지 시 0으로 리셋
        _elapsedTime.value = 0L       // 정지 시 시간도 0으로 리셋
    }

    // UI 에서 진폭 갱신할 수 있게 노출
    fun updateAmplitude(value: Int) {
        _amplitude.value = value
    }

    // 서비스에서 경과 시간 갱신
    fun updateElapsedTime(millis: Long) {
        _elapsedTime.value = millis
    }

    // ✨ 알림바 자동 저장 완료 카운터 (HomeScreen 목록 동기화용)
    private val _recordingSavedCount = MutableStateFlow(0)
    val recordingSavedCount: StateFlow<Int> = _recordingSavedCount.asStateFlow()

    // ✨ UI에서 처리 후 다시 false 로 돌려놓기
    fun consumeStoppedFromNotification() {
        _stoppedFromNotification.value = false
    }

    fun notifyRecordingSaved() {
        _recordingSavedCount.value += 1
    }
}
