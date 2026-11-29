package com.krdonon.microphone.utils

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.media.MicrophoneDirection
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.krdonon.microphone.data.model.AppSettings
import com.krdonon.microphone.data.model.MicrophonePosition
import com.krdonon.microphone.service.RecordingInputMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

class AudioRecorder(
    private val context: Context,
    private val settings: AppSettings
) {
    private var mediaRecorder: MediaRecorder? = null
    private var isPaused = false
    private var startTime: Long = 0
    private var pauseTime: Long = 0
    private var totalPausedTime: Long = 0

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    // 블루투스 라우팅 정리용 상태
    private var savedAudioMode: Int? = null
    private var usedCommunicationDevice = false
    private var usedBluetoothSco = false

    private val _recordingState = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val recordingState: StateFlow<RecordingState> = _recordingState

    private val _currentAmplitude = MutableStateFlow(0)
    val currentAmplitude: StateFlow<Int> = _currentAmplitude

    private val _elapsedTime = MutableStateFlow(0L)
    val elapsedTime: StateFlow<Long> = _elapsedTime

    var activeInputMode: RecordingInputMode = RecordingInputMode.BOTTOM_MIC
        private set

    private val recorderScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var amplitudeUpdateJob: Job? = null
    private var timerJob: Job? = null

    sealed class RecordingState {
        object Idle : RecordingState()
        object Recording : RecordingState()
        object Paused : RecordingState()
        object Stopped : RecordingState()
        data class Error(val message: String) : RecordingState()
    }

    private data class RecorderConfig(
        val audioSource: Int,
        val channels: Int,
        val sampleRate: Int,
        val bitrate: Int,
        val preferredDevice: AudioDeviceInfo? = null,
        val applyStereoDirection: Boolean = false,
        val inputMode: RecordingInputMode
    )

    suspend fun startRecording(outputFile: File): Boolean {
        return try {
            // 혹시 이전에 녹음 중이던 게 있으면 정리
            stopRecording()

            val primaryConfig = resolveRecorderConfig()
            var startedConfig = primaryConfig
            var recorder = tryCreateAndStartRecorder(outputFile, primaryConfig)

            // 블루투스 SCO가 기본 샘플레이트/비트레이트로 실패하면 16kHz/64kbps로 재시도
            if (recorder == null && primaryConfig.inputMode == RecordingInputMode.BLUETOOTH && primaryConfig.channels == 1) {
                Log.w(TAG, "Retrying Bluetooth recording with safe 16kHz/64kbps parameters")
                val safeBtConfig = primaryConfig.copy(
                    sampleRate = 16_000,
                    bitrate = 64_000
                )
                recorder = tryCreateAndStartRecorder(outputFile, safeBtConfig)
                if (recorder != null) {
                    startedConfig = safeBtConfig
                }
            }

            // 블루투스 경로가 최종 실패하면 내장 마이크로 폴백
            if (recorder == null && primaryConfig.inputMode == RecordingInputMode.BLUETOOTH) {
                Log.w(TAG, "Bluetooth recording failed, falling back to built-in microphone")
                cleanupBluetoothRouting()
                val fallbackBuiltIn = buildBuiltInConfig()
                recorder = tryCreateAndStartRecorder(outputFile, fallbackBuiltIn)
                if (recorder != null) {
                    startedConfig = fallbackBuiltIn
                }
            }

            // 스테레오(2ch)가 기기에서 거부되면 모노(1ch)로 폴백
            if (recorder == null && primaryConfig.channels == 2) {
                Log.w(TAG, "Stereo recording rejected by device, falling back to mono")
                val monoFallback = buildBuiltInConfig(forceMono = true)
                recorder = tryCreateAndStartRecorder(outputFile, monoFallback)
                if (recorder != null) {
                    startedConfig = monoFallback
                }
            }

            if (recorder == null) {
                cleanupBluetoothRouting()
                _recordingState.value = RecordingState.Error("녹음 시작 실패")
                return false
            }

            mediaRecorder = recorder
            activeInputMode = startedConfig.inputMode
            logActiveMicrophones(recorder, startedConfig)

            isPaused = false
            startTime = SystemClock.elapsedRealtime()
            totalPausedTime = 0L
            _elapsedTime.value = 0L
            _recordingState.value = RecordingState.Recording

            // 진폭 / 타이머 시작
            startAmplitudeUpdates()
            startTimer()

            true
        } catch (e: Exception) {
            Log.e(TAG, "startRecording error", e)
            cleanupBluetoothRouting()
            try {
                mediaRecorder?.release()
            } catch (_: Exception) {}
            mediaRecorder = null
            _recordingState.value = RecordingState.Error(e.message ?: "녹음 시작 실패")
            false
        }
    }

    private fun tryCreateAndStartRecorder(outputFile: File, config: RecorderConfig): MediaRecorder? {
        var partIndex = 1
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        return try {
            mr.apply {
                setAudioSource(config.audioSource)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)

                // 🔐 분할 기준: 3.7GB
                try {
                    setMaxFileSize(MAX_PART_FILE_SIZE_BYTES)
                } catch (e: Exception) {
                    Log.w(TAG, "setMaxFileSize failed: ${e.message}")
                }

                // 📂 첫 번째 파트는 호출자가 넘겨준 파일
                setOutputFile(outputFile.absolutePath)

                // ⚙️ 용량이 꽉 차면 다음 파일로 자동 분할
                setOnInfoListener { recorder, what, _ ->
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) {
                        Log.w(TAG, "Max file size reached, creating next part")

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            try {
                                partIndex += 1
                                val nextFile = createNextPartFile(outputFile, partIndex)
                                recorder.setNextOutputFile(nextFile)
                                Log.w(TAG, "Switched to next part file: ${nextFile.absolutePath}")
                            } catch (e: Exception) {
                                Log.e(TAG, "Failed to switch to next part file", e)
                                try {
                                    recorder.stop()
                                } catch (e2: Exception) {
                                    Log.e(TAG, "Error stopping after failure", e2)
                                }
                                _recordingState.value = RecordingState.Error(
                                    "파일이 너무 커져서 녹음이 중지되었습니다."
                                )
                            }
                        } else {
                            Log.w(TAG, "setNextOutputFile not supported on this device, stopping")
                            try {
                                recorder.stop()
                            } catch (e: Exception) {
                                Log.e(TAG, "Error stopping on max size", e)
                            }
                            _recordingState.value = RecordingState.Error(
                                "이 기기에서는 매우 긴 녹음을 나누어 저장할 수 없어 녹음이 중지되었습니다."
                            )
                        }
                    }
                }

                setAudioChannels(config.channels)
                setAudioEncodingBitRate(config.bitrate)
                setAudioSamplingRate(config.sampleRate)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && config.preferredDevice != null) {
                    setPreferredDevice(config.preferredDevice)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && config.applyStereoDirection) {
                    setPreferredMicrophoneDirection(MicrophoneDirection.MIC_DIRECTION_UNSPECIFIED)
                    setPreferredMicrophoneFieldDimension(-1.0f)
                }

                prepare()
                start()
            }
            mr
        } catch (e: Exception) {
            Log.w(TAG, "MediaRecorder failed with config=$config: ${e.message}")
            try {
                mr.reset()
            } catch (_: Exception) {}
            try {
                mr.release()
            } catch (_: Exception) {}
            null
        }
    }

    private suspend fun resolveRecorderConfig(): RecorderConfig {
        if (settings.useBluetoothMic && hasBluetoothConnectPermission()) {
            val bluetoothConfig = tryPrepareBluetoothConfig()
            if (bluetoothConfig != null) {
                return bluetoothConfig
            }
        }
        return buildBuiltInConfig()
    }

    private fun buildBuiltInConfig(forceMono: Boolean = false): RecorderConfig {
        val useStereo = settings.stereoRecording && !forceMono
        return if (useStereo) {
            // 스테레오 녹음: CAMCORDER 소스와 2채널 + 무지향성(wide) 설정으로 상단/하단 듀얼 마이크 스테레오 캡처 요청
            RecorderConfig(
                audioSource = MediaRecorder.AudioSource.CAMCORDER,
                channels = 2,
                sampleRate = settings.audioQuality.sampleRate,
                bitrate = settings.audioQuality.bitrate,
                preferredDevice = null,
                applyStereoDirection = true,
                inputMode = RecordingInputMode.STEREO
            )
        } else {
            val (source, mode) = when (settings.microphonePosition) {
                MicrophonePosition.TOP ->
                    MediaRecorder.AudioSource.CAMCORDER to RecordingInputMode.TOP_MIC
                MicrophonePosition.BOTTOM ->
                    MediaRecorder.AudioSource.MIC to RecordingInputMode.BOTTOM_MIC
            }
            RecorderConfig(
                audioSource = source,
                channels = 1,
                sampleRate = settings.audioQuality.sampleRate,
                bitrate = settings.audioQuality.bitrate,
                preferredDevice = null,
                applyStereoDirection = false,
                inputMode = mode
            )
        }
    }

    private suspend fun tryPrepareBluetoothConfig(): RecorderConfig? {
        val inputDevices = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)

        // 1) BLE Audio 헤드셋 우선 확인 (Android 12+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val bleInput = inputDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
            if (bleInput != null) {
                val supportsStereo = bleInput.channelCounts.any { it >= 2 }
                val channels = if (settings.stereoRecording && supportsStereo) 2 else 1
                Log.d(TAG, "Using BLE Audio input device: ${bleInput.productName}, channels=$channels")
                return RecorderConfig(
                    audioSource = MediaRecorder.AudioSource.MIC,
                    channels = channels,
                    sampleRate = settings.audioQuality.sampleRate,
                    bitrate = settings.audioQuality.bitrate,
                    preferredDevice = bleInput,
                    applyStereoDirection = false,
                    inputMode = RecordingInputMode.BLUETOOTH
                )
            }
        }

        // 2) 클래식 블루투스 HFP (SCO) 마이크 확인
        val scoInput = inputDevices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        } ?: return null

        val routed = activateBluetoothScoRouting()
        if (!routed) {
            Log.w(TAG, "Bluetooth SCO routing did not connect in time")
            cleanupBluetoothRouting()
            return null
        }

        Log.d(TAG, "Using Bluetooth SCO input device: ${scoInput.productName}")
        return RecorderConfig(
            audioSource = MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            channels = 1,
            sampleRate = settings.audioQuality.sampleRate,
            bitrate = settings.audioQuality.bitrate,
            preferredDevice = scoInput,
            applyStereoDirection = false,
            inputMode = RecordingInputMode.BLUETOOTH
        )
    }

    @Suppress("DEPRECATION")
    private suspend fun activateBluetoothScoRouting(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val scoCommDevice = audioManager.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            } ?: return false

            if (savedAudioMode == null) {
                savedAudioMode = audioManager.mode
            }
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION

            // 이미 해당 기기로 라우팅되어 있는 경우 즉시 성공
            if (audioManager.communicationDevice?.id == scoCommDevice.id) {
                usedCommunicationDevice = true
                return true
            }

            val accepted = audioManager.setCommunicationDevice(scoCommDevice)
            if (!accepted) {
                Log.w(TAG, "setCommunicationDevice returned false")
                return false
            }
            usedCommunicationDevice = true

            val connected = withTimeoutOrNull(BLUETOOTH_ROUTE_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val executor = ContextCompat.getMainExecutor(context)
                    val listener = object : AudioManager.OnCommunicationDeviceChangedListener {
                        override fun onCommunicationDeviceChanged(device: AudioDeviceInfo?) {
                            if (device?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                                audioManager.removeOnCommunicationDeviceChangedListener(this)
                                if (cont.isActive) cont.resume(true)
                            }
                        }
                    }
                    audioManager.addOnCommunicationDeviceChangedListener(executor, listener)
                    cont.invokeOnCancellation {
                        audioManager.removeOnCommunicationDeviceChangedListener(listener)
                    }
                    if (audioManager.communicationDevice?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                        audioManager.removeOnCommunicationDeviceChangedListener(listener)
                        if (cont.isActive) cont.resume(true)
                    }
                }
            } ?: false

            connected || audioManager.communicationDevice?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        } else {
            @Suppress("DEPRECATION")
            if (!audioManager.isBluetoothScoAvailableOffCall) {
                return false
            }

            if (savedAudioMode == null) {
                savedAudioMode = audioManager.mode
            }
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION

            val connected = withTimeoutOrNull(BLUETOOTH_ROUTE_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(ctx: Context?, intent: Intent?) {
                            val state = intent?.getIntExtra(
                                AudioManager.EXTRA_SCO_AUDIO_STATE,
                                AudioManager.SCO_AUDIO_STATE_ERROR
                            )
                            if (state == AudioManager.SCO_AUDIO_STATE_CONNECTED) {
                                try {
                                    context.unregisterReceiver(this)
                                } catch (_: Exception) {}
                                if (cont.isActive) cont.resume(true)
                            } else if (state == AudioManager.SCO_AUDIO_STATE_ERROR) {
                                try {
                                    context.unregisterReceiver(this)
                                } catch (_: Exception) {}
                                if (cont.isActive) cont.resume(false)
                            }
                        }
                    }
                    val filter = IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
                    val stickyIntent = context.registerReceiver(receiver, filter)
                    cont.invokeOnCancellation {
                        try {
                            context.unregisterReceiver(receiver)
                        } catch (_: Exception) {}
                    }

                    @Suppress("DEPRECATION")
                    audioManager.startBluetoothSco()
                    usedBluetoothSco = true

                    val stickyState = stickyIntent?.getIntExtra(
                        AudioManager.EXTRA_SCO_AUDIO_STATE,
                        AudioManager.SCO_AUDIO_STATE_DISCONNECTED
                    )
                    if (stickyState == AudioManager.SCO_AUDIO_STATE_CONNECTED) {
                        try {
                            context.unregisterReceiver(receiver)
                        } catch (_: Exception) {}
                        if (cont.isActive) cont.resume(true)
                    }
                }
            } ?: false

            connected
        }
    }

    private fun cleanupBluetoothRouting() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && usedCommunicationDevice) {
                audioManager.clearCommunicationDevice()
                usedCommunicationDevice = false
            }
            if (usedBluetoothSco) {
                @Suppress("DEPRECATION")
                audioManager.stopBluetoothSco()
                usedBluetoothSco = false
            }
            savedAudioMode?.let { previousMode ->
                audioManager.mode = previousMode
                savedAudioMode = null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error cleaning up Bluetooth audio routing", e)
        }
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    private fun logActiveMicrophones(recorder: MediaRecorder, config: RecorderConfig) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val activeMics = recorder.activeMicrophones
                Log.d(
                    TAG,
                    "Started recording: mode=${config.inputMode}, channels=${config.channels}, activeMics=${activeMics.size}"
                )
                activeMics.forEach { mic ->
                    Log.d(
                        TAG,
                        "Mic id=${mic.id}, type=${mic.type}, addr=${mic.address}, pos=${mic.position}, channelMapping=${mic.channelMapping}"
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to query activeMicrophones: ${e.message}")
            }
        }
    }

    fun pauseRecording() {
        if (_recordingState.value is RecordingState.Recording) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                try {
                    mediaRecorder?.pause()
                    isPaused = true
                    pauseTime = SystemClock.elapsedRealtime()
                    _elapsedTime.value = (pauseTime - startTime - totalPausedTime).coerceAtLeast(0L)
                    _recordingState.value = RecordingState.Paused
                    amplitudeUpdateJob?.cancel()
                    timerJob?.cancel()
                    Log.d(TAG, "Recording paused successfully")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to pause recording", e)
                    e.printStackTrace()
                }
            }
        }
    }

    fun resumeRecording() {
        if (_recordingState.value is RecordingState.Paused) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                try {
                    mediaRecorder?.resume()
                    totalPausedTime += (SystemClock.elapsedRealtime() - pauseTime).coerceAtLeast(0L)
                    isPaused = false
                    _recordingState.value = RecordingState.Recording
                    startAmplitudeUpdates()
                    startTimer()
                    Log.d(TAG, "Recording resumed successfully")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to resume recording", e)
                    e.printStackTrace()
                }
            }
        }
    }

    fun stopRecording(): File? {
        val outputFile: File? = null
        try {
            if (_recordingState.value is RecordingState.Recording ||
                _recordingState.value is RecordingState.Paused
            ) {
                mediaRecorder?.apply {
                    try {
                        stop()
                        Log.d(TAG, "Recording stopped successfully")
                    } catch (e: Exception) {
                        Log.e(TAG, "Stop failed", e)
                    }
                    try {
                        release()
                    } catch (_: Exception) {}
                }
            } else {
                try {
                    mediaRecorder?.release()
                } catch (_: Exception) {}
            }
            _recordingState.value = RecordingState.Stopped
        } catch (e: Exception) {
            Log.e(TAG, "Error in stopRecording", e)
            e.printStackTrace()
        } finally {
            mediaRecorder = null
            cleanupBluetoothRouting()
            amplitudeUpdateJob?.cancel()
            timerJob?.cancel()
            amplitudeUpdateJob = null
            timerJob = null
            _currentAmplitude.value = 0
            _elapsedTime.value = 0L
        }
        return outputFile
    }

    /**
     * 분할 녹음용 다음 캐시 파일 생성
     *
     * baseFile: 첫 번째 파트 파일 (예: temp_recording_1700.m4a)
     * index   : 2, 3, 4 ...
     *
     * 결과 예:
     *   index=2 -> temp_recording_1700_2.m4a
     *   index=3 -> temp_recording_1700_3.m4a
     */
    private fun createNextPartFile(baseFile: File, index: Int): File {
        val parent = baseFile.parentFile
        val nameWithoutExt = baseFile.nameWithoutExtension
        val ext = baseFile.extension
        val newName = "${nameWithoutExt}_${index}.$ext"
        return File(parent, newName)
    }

    private fun startAmplitudeUpdates() {
        amplitudeUpdateJob?.cancel()
        amplitudeUpdateJob = recorderScope.launch {
            while (isActive && _recordingState.value is RecordingState.Recording) {
                try {
                    val amplitude = mediaRecorder?.maxAmplitude ?: 0
                    _currentAmplitude.value = amplitude
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                delay(60L)
            }
        }
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = recorderScope.launch {
            while (isActive && _recordingState.value is RecordingState.Recording) {
                val elapsed = (SystemClock.elapsedRealtime() - startTime - totalPausedTime).coerceAtLeast(0L)
                _elapsedTime.value = elapsed
                delay(25L)
            }
        }
    }

    fun release() {
        stopRecording()
        amplitudeUpdateJob = null
        timerJob = null
        recorderScope.cancel()
    }

    companion object {
        private const val TAG = "AudioRecorder"
        private const val MAX_PART_FILE_SIZE_BYTES = 3_700_000_000L // 3.7GB
        private const val BLUETOOTH_ROUTE_TIMEOUT_MS = 2_500L
    }
}
