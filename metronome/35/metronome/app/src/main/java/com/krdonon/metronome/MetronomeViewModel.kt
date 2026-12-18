package com.krdonon.metronome

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.IBinder
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class MetronomeViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(
        Prefs.loadMetronomeSettings(application).let { saved ->
            MetronomeState(
                bpm = saved.bpm,
                beatsPerMeasure = saved.beatsPerMeasure,
                beatUnit = saved.beatUnit,
                soundSetName = saved.soundSetName,
                isVibrationMode = saved.isVibrationMode
            )
        }
    )
    val state: StateFlow<MetronomeState> = _state.asStateFlow()

    private val _soundSetNames = MutableStateFlow<List<String>>(emptyList())
    val soundSetNames: StateFlow<List<String>> = _soundSetNames.asStateFlow()

    // Runtime-only compliance state. Never persist this value and never use it
    // for advertising, marketing, profiling, or analytics.
    private val _ageSignalsState = MutableStateFlow(AgeSignalsCompliance.AgeSignalsState())
    val ageSignalsState: StateFlow<AgeSignalsCompliance.AgeSignalsState> = _ageSignalsState.asStateFlow()

    private var ageSignalsCheckStarted = false

    private var metronomeService: MetronomeService? = null
    private var bound = false

    @Volatile
    private var uiVisible = false

    /** 서비스 연결 전에 사용자가 상태를 바꾼 경우 연결 직후 전달하기 위한 플래그 */
    private var pendingStateForService = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? MetronomeService.LocalBinder ?: return
            val s = binder.getService()
            metronomeService = s
            bound = true

            // 서비스 상태 변경 리스너 등록
            s.onStateChangedListener = { newState ->
                if (_state.value != newState) {
                    _state.value = newState
                }
            }

            if (pendingStateForService) {
                s.updateState(_state.value)
                pendingStateForService = false
            }
            syncStateFromService()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            metronomeService?.onStateChangedListener = null
            bound = false
            metronomeService = null
        }
    }

    // 알림창의 "중지" 버튼 클릭 시 브로드캐스트 수신
    private val stoppedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == MetronomeService.ACTION_METRONOME_STOPPED) {
                _state.value = _state.value.copy(
                    isPlaying = false,
                    currentBeat = 0,
                    subBeatIndex = 0
                )
            }
        }
    }
    private var receiverRegistered = false

    init {
        bindService()
        registerStoppedReceiver()
    }

    private fun registerStoppedReceiver() {
        val filter = IntentFilter(MetronomeService.ACTION_METRONOME_STOPPED)
        ContextCompat.registerReceiver(
            getApplication<Application>(),
            stoppedReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    private fun serviceIntent(): Intent =
        Intent(getApplication(), MetronomeService::class.java)

    private fun bindService() {
        getApplication<Application>().bindService(
            serviceIntent(),
            serviceConnection,
            Context.BIND_AUTO_CREATE
        )
    }

    private fun startServiceForPlayback() {
        getApplication<Application>().startService(serviceIntent())
    }

    private fun stopStartedServiceIfIdle() {
        getApplication<Application>().stopService(serviceIntent())
    }

    fun getBeatFrameState(): BeatFrameState? {
        return metronomeService?.getBeatFrameState()
    }

    private fun syncStateFromService() {
        metronomeService?.let { service ->
            val serviceState = service.getState()
            if (_state.value != serviceState) {
                _state.value = serviceState
            }
            if (_soundSetNames.value.isEmpty()) {
                val names = service.getSoundSetNames()
                if (names.isNotEmpty()) {
                    _soundSetNames.value = names
                }
            }
        }
    }

    /** 화면이 보일 때만 고주기 UI 상태 동기화를 수행합니다. */
    fun setUiVisible(visible: Boolean) {
        uiVisible = visible
        if (visible && bound) {
            syncStateFromService()
        }
    }

    fun tryBeginAgeSignalsCheck(): Boolean {
        if (ageSignalsCheckStarted) return false
        ageSignalsCheckStarted = true
        return true
    }

    fun updateAgeSignalsState(newState: AgeSignalsCompliance.AgeSignalsState) {
        _ageSignalsState.value = newState
    }

    fun togglePlayPause() {
        val newState = _state.value.copy(isPlaying = !_state.value.isPlaying)
        updateState(newState)
    }

    fun setBpm(bpm: Int) {
        val clampedBpm = Prefs.clampBpm(bpm)
        if (_state.value.bpm == clampedBpm) return
        updateState(_state.value.copy(bpm = clampedBpm), persistSettings = true)
    }

    fun setBeatsPerMeasure(beats: Int) {
        val clampedBeats = Prefs.clampBeatsPerMeasure(beats)
        if (_state.value.beatsPerMeasure == clampedBeats) return
        updateState(
            _state.value.copy(
                beatsPerMeasure = clampedBeats,
                currentBeat = 0,
                subBeatIndex = 0
            ),
            persistSettings = true
        )
    }

    fun setBeatUnit(unit: Int) {
        val clampedUnit = Prefs.normalizeBeatUnit(unit)
        if (_state.value.beatUnit == clampedUnit) return
        updateState(
            _state.value.copy(
                beatUnit = clampedUnit,
                currentBeat = 0,
                subBeatIndex = 0
            ),
            persistSettings = true
        )
    }

    fun nextSoundSet() {
        metronomeService?.nextSoundSet()
        syncStateFromService()
    }

    fun setSoundSetIndex(index: Int) {
        metronomeService?.setSoundSetIndex(index)
        syncStateFromService()
    }

    fun getCurrentSoundSet(): String = _state.value.soundSetName

    fun toggleVibrationMode() {
        updateState(
            _state.value.copy(isVibrationMode = !_state.value.isVibrationMode),
            persistSettings = true
        )
    }

    fun toggleKeepScreenOn() {
        updateState(_state.value.copy(keepScreenOn = !_state.value.keepScreenOn))
    }

    /**
     * 메인 메트로놈 설정(BPM, 박자 수, 박자 단위, 사운드셋, 진동/소리 모드)을 기본값으로 초기화합니다.
     * 플래시 및 언어 설정은 유지됩니다.
     */
    fun resetSettings() {
        val defaultSoundName = _soundSetNames.value.firstOrNull() ?: Prefs.DEFAULT_SOUND_SET_NAME
        Prefs.saveMetronomeSettings(
            context = getApplication(),
            bpm = Prefs.DEFAULT_BPM,
            beatsPerMeasure = Prefs.DEFAULT_BEATS_PER_MEASURE,
            beatUnit = Prefs.DEFAULT_BEAT_UNIT,
            soundSetName = defaultSoundName,
            isVibrationMode = Prefs.DEFAULT_VIBRATION_MODE
        )
        metronomeService?.setSoundSetIndex(0)
        val resetState = _state.value.copy(
            bpm = Prefs.DEFAULT_BPM,
            beatsPerMeasure = Prefs.DEFAULT_BEATS_PER_MEASURE,
            beatUnit = Prefs.DEFAULT_BEAT_UNIT,
            soundSetIndex = 0,
            soundSetName = metronomeService?.getCurrentSoundSet() ?: defaultSoundName,
            isVibrationMode = Prefs.DEFAULT_VIBRATION_MODE,
            currentBeat = 0,
            subBeatIndex = 0
        )
        updateState(resetState, persistSettings = true)
    }

    private fun updateState(newState: MetronomeState, persistSettings: Boolean = false) {
        val previousState = _state.value

        if (persistSettings) {
            Prefs.saveMetronomeSettings(
                context = getApplication(),
                bpm = newState.bpm,
                beatsPerMeasure = newState.beatsPerMeasure,
                beatUnit = newState.beatUnit,
                soundSetName = newState.soundSetName,
                isVibrationMode = newState.isVibrationMode
            )
        }

        if (!previousState.isPlaying && newState.isPlaying) {
            startServiceForPlayback()
        }

        _state.value = newState

        val service = metronomeService
        if (service != null) {
            service.updateState(newState)
        } else {
            pendingStateForService = true
        }
    }

    override fun onCleared() {
        if (receiverRegistered) {
            try {
                getApplication<Application>().unregisterReceiver(stoppedReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }

        val shouldStopIdleService = !_state.value.isPlaying &&
            metronomeService?.hasActiveNotification() != true

        metronomeService?.onStateChangedListener = null

        if (bound) {
            getApplication<Application>().unbindService(serviceConnection)
            bound = false
        }

        if (shouldStopIdleService) {
            stopStartedServiceIfIdle()
        }

        metronomeService = null
        super.onCleared()
    }
}
