package com.krdonon.microphone.utils

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat as AndroidAudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.AudioRouting
import android.media.MediaRecorder
import android.media.MicrophoneDirection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.krdonon.microphone.data.model.AppSettings
import com.krdonon.microphone.data.model.AudioFormat
import com.krdonon.microphone.data.model.MicInputSelection
import com.krdonon.microphone.data.model.MicrophonePosition
import com.krdonon.microphone.data.model.WavBitDepth
import com.krdonon.microphone.service.ActiveRecordingAudioSpec
import com.krdonon.microphone.service.RecordingInputMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.coroutines.resume
import kotlin.math.abs

class AudioRecorder(
    private val context: Context,
    private val settings: AppSettings,
    private val maxPartFileSizeBytes: Long = MAX_PART_FILE_SIZE_BYTES,
    private val onPartFileCreated: ((partIndex: Int, file: File) -> Unit)? = null,
    private val onPartFileStarted: ((partIndex: Int, file: File) -> Unit)? = null,
    private val onPartFileDiscarded: ((file: File) -> Unit)? = null
) {
    private var mediaRecorder: MediaRecorder? = null
    private var audioRecord: AudioRecord? = null
    private var wavWriterThread: Thread? = null
    private val wavPauseLock = ReentrantLock()
    private val wavPauseCondition = wavPauseLock.newCondition()
    @Volatile
    private var wavPaused = false
    @Volatile
    private var wavStopRequested = false

    private var splitTracker: SplitRecordingTracker? = null
    private val stopLock = Any()
    private val isStopping = AtomicBoolean(false)

    private var isPaused = false
    private var startTime: Long = 0
    private var pauseTime: Long = 0
    private var totalPausedTime: Long = 0

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    // 블루투스 라우팅 정리용 상태
    private var savedAudioMode: Int? = null
    private var usedCommunicationDevice = false
    private var usedBluetoothSco = false

    // USB 장치 연결 해제 및 라우팅 감시 콜백
    private var activeUsbDeviceCallback: AudioDeviceCallback? = null
    private var activeUsbDeviceId: Int? = null
    @Volatile
    private var usbDisconnectedDuringRecording = false
    private var audioRecordRoutingListener: AudioRouting.OnRoutingChangedListener? = null

    private val _recordingState = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val recordingState: StateFlow<RecordingState> = _recordingState

    private val _currentAmplitude = MutableStateFlow(0)
    val currentAmplitude: StateFlow<Int> = _currentAmplitude

    private val _elapsedTime = MutableStateFlow(0L)
    val elapsedTime: StateFlow<Long> = _elapsedTime

    private val _activeAudioSpec = MutableStateFlow<ActiveRecordingAudioSpec?>(null)
    val activeAudioSpec: StateFlow<ActiveRecordingAudioSpec?> = _activeAudioSpec.asStateFlow()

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
        val inputMode: RecordingInputMode,
        val wavBitDepth: WavBitDepth = WavBitDepth.PCM_16,
        val audioRecordEncoding: Int = AndroidAudioFormat.ENCODING_PCM_16BIT
    )

    private sealed class ConfigResolution {
        data class Ready(val config: RecorderConfig) : ConfigResolution()
        data class Failure(val message: String) : ConfigResolution()
    }

    private enum class WavCaptureMode {
        PCM_16_SHORT,
        PCM_24_PACKED_BYTES,
        PCM_24_FROM_FLOAT,
        PCM_32_FLOAT
    }

    suspend fun startRecording(outputFile: File): Boolean {
        return try {
            stopRecording()
            isStopping.set(false)
            usbDisconnectedDuringRecording = false

            val useWav = settings.audioFormat == AudioFormat.WAV ||
                outputFile.extension.equals("wav", ignoreCase = true)

            if (useWav) {
                return startWavRecording(outputFile)
            }

            val resolution = resolveRecorderConfig(forWav = false)
            if (resolution is ConfigResolution.Failure) {
                cleanupBluetoothRouting()
                splitTracker = null
                _recordingState.value = RecordingState.Error(resolution.message)
                return false
            }

            val primaryConfig = (resolution as ConfigResolution.Ready).config
            var startedConfig = primaryConfig
            var recorder = tryCreateAndStartRecorder(outputFile, primaryConfig)

            // USB 스테레오 실패 시 동일 USB 장치에서 모노(1ch)로만 폴백 (내장 마이크로 폴백 금지)
            if (recorder == null && primaryConfig.inputMode == RecordingInputMode.USB_MIC && primaryConfig.channels >= 2) {
                Log.w(TAG, "USB mic rejected stereo MediaRecorder; retrying mono on same USB device")
                val usbMono = primaryConfig.copy(channels = 1)
                recorder = tryCreateAndStartRecorder(outputFile, usbMono)
                if (recorder != null) {
                    startedConfig = usbMono
                }
            }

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

            // 블루투스 경로가 최종 실패하면 AUTO 모드일 때만 내장 마이크로 폴백
            if (recorder == null &&
                primaryConfig.inputMode == RecordingInputMode.BLUETOOTH &&
                settings.micInputSelection == MicInputSelection.AUTO
            ) {
                Log.w(TAG, "Bluetooth recording failed in AUTO mode, falling back to built-in microphone")
                cleanupBluetoothRouting()
                val fallbackBuiltIn = buildBuiltInConfig(forWav = false)
                recorder = tryCreateAndStartRecorder(outputFile, fallbackBuiltIn)
                if (recorder != null) {
                    startedConfig = fallbackBuiltIn
                }
            }

            // 내장 스테레오(2ch)가 기기에서 거부되면 모노(1ch)로 폴백
            if (recorder == null &&
                primaryConfig.inputMode != RecordingInputMode.USB_MIC &&
                primaryConfig.channels == 2
            ) {
                Log.w(TAG, "Stereo recording rejected by device, falling back to mono")
                val monoFallback = buildBuiltInConfig(forWav = false, forceMono = true)
                recorder = tryCreateAndStartRecorder(outputFile, monoFallback)
                if (recorder != null) {
                    startedConfig = monoFallback
                }
            }

            if (recorder == null) {
                cleanupBluetoothRouting()
                splitTracker = null
                val errMsg = if (primaryConfig.inputMode == RecordingInputMode.USB_MIC) {
                    "USB-C 외장 마이크로 녹음을 시작하지 못했습니다."
                } else {
                    "녹음 시작 실패"
                }
                _recordingState.value = RecordingState.Error(errMsg)
                return false
            }

            mediaRecorder = recorder
            activeInputMode = startedConfig.inputMode
            if (startedConfig.inputMode == RecordingInputMode.USB_MIC) {
                registerUsbDisconnectWatcher(startedConfig.preferredDevice)
            }
            logActiveMicrophones(recorder, startedConfig)
            updateMediaRecorderAudioSpec(recorder, startedConfig)

            isPaused = false
            startTime = SystemClock.elapsedRealtime()
            totalPausedTime = 0L
            _elapsedTime.value = 0L
            _recordingState.value = RecordingState.Recording

            startAmplitudeUpdates()
            startTimer()

            true
        } catch (e: Exception) {
            Log.e(TAG, "startRecording error", e)
            unregisterUsbDisconnectWatcher()
            cleanupBluetoothRouting()
            try {
                mediaRecorder?.release()
            } catch (_: Exception) {}
            mediaRecorder = null
            splitTracker = null
            _recordingState.value = RecordingState.Error(e.message ?: "녹음 시작 실패")
            false
        }
    }

    private suspend fun startWavRecording(outputFile: File): Boolean {
        val resolution = resolveRecorderConfig(forWav = true)
        if (resolution is ConfigResolution.Failure) {
            cleanupBluetoothRouting()
            splitTracker = null
            _recordingState.value = RecordingState.Error(resolution.message)
            return false
        }

        val primaryConfig = (resolution as ConfigResolution.Ready).config

        // 하드웨어 장치가 명시적으로 16bit만 지원하는 경우 24bit/32bit 업스케일링 방지
        val targetDevice = primaryConfig.preferredDevice ?: AudioDeviceCapabilityHelper.getBuiltInInputAudioDeviceInfo(context)
        if (targetDevice != null && primaryConfig.wavBitDepth != WavBitDepth.PCM_16) {
            val encodings = targetDevice.encodings
            if (encodings.isNotEmpty()) {
                val hasHighBit = encodings.any { enc ->
                    enc == AndroidAudioFormat.ENCODING_PCM_FLOAT ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            (enc == AndroidAudioFormat.ENCODING_PCM_24BIT_PACKED || enc == AndroidAudioFormat.ENCODING_PCM_32BIT))
                }
                if (!hasHighBit) {
                    cleanupBluetoothRouting()
                    splitTracker = null
                    _recordingState.value = RecordingState.Error(
                        "선택한 마이크가 16bit PCM만 지원합니다. 16bit 데이터를 ${primaryConfig.wavBitDepth.label}로 단순 확대 저장할 수 없습니다."
                    )
                    return false
                }
            }
        }

        var startedConfig = primaryConfig
        var createdRecord: Triple<AudioRecord, Int, WavCaptureMode>? = tryCreateAndStartWavAudioRecord(primaryConfig)

        // USB 스테레오 미지원 시 동일 USB 장치 모노로만 전환 (내장 마이크 미사용)
        if (createdRecord == null && primaryConfig.inputMode == RecordingInputMode.USB_MIC && primaryConfig.channels >= 2) {
            Log.w(TAG, "USB mic rejected stereo WAV; retrying mono on same USB device")
            val usbMonoConfig = primaryConfig.copy(channels = 1)
            createdRecord = tryCreateAndStartWavAudioRecord(usbMonoConfig)
            if (createdRecord != null) {
                startedConfig = usbMonoConfig
            }
        }

        if (createdRecord == null && primaryConfig.inputMode == RecordingInputMode.BLUETOOTH && primaryConfig.channels == 1) {
            Log.w(TAG, "Retrying Bluetooth WAV recording with 16kHz mono")
            val safeBtConfig = primaryConfig.copy(sampleRate = 16_000, bitrate = 64_000)
            createdRecord = tryCreateAndStartWavAudioRecord(safeBtConfig)
            if (createdRecord != null) {
                startedConfig = safeBtConfig
            }
        }

        if (createdRecord == null &&
            primaryConfig.inputMode == RecordingInputMode.BLUETOOTH &&
            settings.micInputSelection == MicInputSelection.AUTO
        ) {
            Log.w(TAG, "Bluetooth WAV recording failed in AUTO mode, falling back to built-in microphone")
            cleanupBluetoothRouting()
            val fallbackBuiltIn = buildBuiltInConfig(forWav = true)
            createdRecord = tryCreateAndStartWavAudioRecord(fallbackBuiltIn)
            if (createdRecord != null) {
                startedConfig = fallbackBuiltIn
            }
        }

        if (createdRecord == null &&
            primaryConfig.inputMode != RecordingInputMode.USB_MIC &&
            primaryConfig.channels == 2
        ) {
            Log.w(TAG, "Stereo WAV recording rejected by device, falling back to mono")
            val monoFallback = buildBuiltInConfig(forWav = true, forceMono = true)
            createdRecord = tryCreateAndStartWavAudioRecord(monoFallback)
            if (createdRecord != null) {
                startedConfig = monoFallback
            }
        }

        if (createdRecord == null) {
            cleanupBluetoothRouting()
            splitTracker = null
            val errMsg = if (primaryConfig.inputMode == RecordingInputMode.USB_MIC) {
                "USB-C 외장 마이크에서 ${primaryConfig.sampleRate}Hz / ${primaryConfig.wavBitDepth.label} WAV 녹음을 시작하지 못했습니다."
            } else {
                "WAV 녹음 시작 실패 (${primaryConfig.sampleRate}Hz · ${primaryConfig.wavBitDepth.label})"
            }
            _recordingState.value = RecordingState.Error(errMsg)
            return false
        }

        val (record, bufferSizeBytes, captureMode) = createdRecord

        // USB 모드에서 실제로 내장 마이크로 라우팅되는 문제 방지
        if (startedConfig.inputMode == RecordingInputMode.USB_MIC) {
            val routed = record.routedDevice
            if (routed != null && !AudioDeviceCapabilityHelper.isUsbInputType(routed.type)) {
                startedConfig.preferredDevice?.let { preferred ->
                    record.preferredDevice = preferred
                }
                delay(120L)
                val rechecked = record.routedDevice
                if (rechecked != null && !AudioDeviceCapabilityHelper.isUsbInputType(rechecked.type)) {
                    Log.e(TAG, "Refusing built-in fallback when USB mic selected; routed=${rechecked.productName} type=${rechecked.type}")
                    try {
                        record.stop()
                    } catch (_: Exception) {}
                    try {
                        record.release()
                    } catch (_: Exception) {}
                    cleanupBluetoothRouting()
                    splitTracker = null
                    _recordingState.value = RecordingState.Error(
                        "USB-C 외장 마이크로 오디오 입력을 라우팅하지 못했습니다 (현재 장치: ${rechecked.productName}). 내장 마이크로 녹음되지 않도록 중단했습니다."
                    )
                    return false
                }
            }
            registerUsbDisconnectWatcher(startedConfig.preferredDevice)
        }

        outputFile.parentFile?.let { parent ->
            if (!parent.exists()) parent.mkdirs()
        }
        val tracker = SplitRecordingTracker(outputFile)
        splitTracker = tracker
        audioRecord = record
        activeInputMode = startedConfig.inputMode
        wavPaused = false
        wavStopRequested = false

        updateWavAudioSpec(record, startedConfig, captureMode)

        isPaused = false
        startTime = SystemClock.elapsedRealtime()
        totalPausedTime = 0L
        _elapsedTime.value = 0L
        _recordingState.value = RecordingState.Recording

        startWavWriterThread(
            record = record,
            baseFile = outputFile,
            tracker = tracker,
            config = startedConfig,
            captureMode = captureMode,
            bufferSizeBytes = bufferSizeBytes
        )
        startTimer()
        return true
    }

    @SuppressLint("MissingPermission")
    private fun tryCreateAndStartWavAudioRecord(
        config: RecorderConfig
    ): Triple<AudioRecord, Int, WavCaptureMode>? {
        val candidateAttempts = buildList {
            when (config.wavBitDepth) {
                WavBitDepth.PCM_16 -> {
                    add(AndroidAudioFormat.ENCODING_PCM_16BIT to WavCaptureMode.PCM_16_SHORT)
                }
                WavBitDepth.PCM_24 -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        add(AndroidAudioFormat.ENCODING_PCM_24BIT_PACKED to WavCaptureMode.PCM_24_PACKED_BYTES)
                    }
                    add(AndroidAudioFormat.ENCODING_PCM_FLOAT to WavCaptureMode.PCM_24_FROM_FLOAT)
                }
                WavBitDepth.PCM_32_FLOAT -> {
                    add(AndroidAudioFormat.ENCODING_PCM_FLOAT to WavCaptureMode.PCM_32_FLOAT)
                }
            }
        }

        for ((encoding, captureMode) in candidateAttempts) {
            val attempt = tryStartSingleAudioRecord(config, encoding)
            if (attempt != null) {
                return Triple(attempt.first, attempt.second, captureMode)
            }
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private fun tryStartSingleAudioRecord(
        config: RecorderConfig,
        encoding: Int
    ): Pair<AudioRecord, Int>? {
        val channelConfig = if (config.channels >= 2) {
            AndroidAudioFormat.CHANNEL_IN_STEREO
        } else {
            AndroidAudioFormat.CHANNEL_IN_MONO
        }
        val minBuf = try {
            AudioRecord.getMinBufferSize(
                config.sampleRate,
                channelConfig,
                encoding
            )
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord.getMinBufferSize threw for sr=${config.sampleRate}, enc=$encoding: ${e.message}")
            AudioRecord.ERROR_BAD_VALUE
        }
        if (minBuf <= 0) {
            Log.w(TAG, "AudioRecord.getMinBufferSize failed ($minBuf) for sr=${config.sampleRate}, ch=${config.channels}, enc=$encoding")
            return null
        }

        val bytesPerSample = when {
            encoding == AndroidAudioFormat.ENCODING_PCM_FLOAT -> 4
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                encoding == AndroidAudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            else -> 2
        }
        val frameSize = config.channels * bytesPerSample
        val targetBytes = maxOf(minBuf * 2, (config.sampleRate.toLong() * frameSize.toLong() / 10L).toInt())
        val alignedBufferSize = ((targetBytes + frameSize - 1) / frameSize) * frameSize

        var record: AudioRecord? = null
        return try {
            val format = AndroidAudioFormat.Builder()
                .setEncoding(encoding)
                .setSampleRate(config.sampleRate)
                .setChannelMask(channelConfig)
                .build()

            record = AudioRecord.Builder()
                .setAudioSource(config.audioSource)
                .setAudioFormat(format)
                .setBufferSizeInBytes(alignedBufferSize)
                .build()

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                Log.w(TAG, "AudioRecord failed to initialize for sr=${config.sampleRate}, enc=$encoding")
                record.release()
                return null
            }

            if (config.preferredDevice != null) {
                val accepted = record.setPreferredDevice(config.preferredDevice)
                Log.d(TAG, "AudioRecord.setPreferredDevice(${config.preferredDevice.productName}) -> $accepted")
                if (!accepted && config.inputMode == RecordingInputMode.USB_MIC) {
                    Log.w(TAG, "AudioRecord rejected preferred USB device")
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && config.applyStereoDirection) {
                record.setPreferredMicrophoneDirection(MicrophoneDirection.MIC_DIRECTION_UNSPECIFIED)
                record.setPreferredMicrophoneFieldDimension(-1.0f)
            }

            val routingListener = AudioRouting.OnRoutingChangedListener { routing ->
                val routed = routing.routedDevice
                Log.d(TAG, "AudioRecord routing changed -> id=${routed?.id}, type=${routed?.type}, name=${routed?.productName}")
                if (config.inputMode == RecordingInputMode.USB_MIC &&
                    routed != null &&
                    !AudioDeviceCapabilityHelper.isUsbInputType(routed.type) &&
                    !isStopping.get()
                ) {
                    val stillConnected = activeUsbDeviceId?.let { id ->
                        AudioDeviceCapabilityHelper.findUsbInputDeviceById(context, id) != null
                    } ?: AudioDeviceCapabilityHelper.getUsbInputAudioDeviceInfos(context).isNotEmpty()
                    if (!stillConnected) {
                        handleActiveUsbDisconnected()
                    }
                }
            }
            audioRecordRoutingListener = routingListener
            record.addOnRoutingChangedListener(routingListener, Handler(Looper.getMainLooper()))

            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                Log.w(TAG, "AudioRecord did not enter RECORDSTATE_RECORDING")
                record.removeOnRoutingChangedListener(routingListener)
                audioRecordRoutingListener = null
                record.release()
                return null
            }

            Log.d(
                TAG,
                "Started WAV AudioRecord: mode=${config.inputMode}, sr=${config.sampleRate}, ch=${config.channels}, enc=$encoding, routed=${record.routedDevice?.productName}"
            )
            record to alignedBufferSize
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord creation failed for sr=${config.sampleRate}, enc=$encoding: ${e.message}")
            try {
                audioRecordRoutingListener?.let { record?.removeOnRoutingChangedListener(it) }
            } catch (_: Exception) {}
            audioRecordRoutingListener = null
            try {
                record?.release()
            } catch (_: Exception) {}
            null
        }
    }

    private fun startWavWriterThread(
        record: AudioRecord,
        baseFile: File,
        tracker: SplitRecordingTracker,
        config: RecorderConfig,
        captureMode: WavCaptureMode,
        bufferSizeBytes: Int
    ) {
        val channels = config.channels
        val sampleRate = config.sampleRate
        val wavBitsPerSample = config.wavBitDepth.bitsPerSample
        val wavAudioFormatCode = config.wavBitDepth.wavAudioFormatCode
        val wavBlockAlign = channels * (wavBitsPerSample / 8)
        val effectiveMaxPartBytes = minOf(maxPartFileSizeBytes, MAX_WAV_PART_FILE_SIZE_BYTES)

        val thread = Thread({
            val shortCount = ((bufferSizeBytes / 2) / channels.coerceAtLeast(1) * channels.coerceAtLeast(1)).coerceAtLeast(channels * 512)
            val floatCount = ((bufferSizeBytes / 4) / channels.coerceAtLeast(1) * channels.coerceAtLeast(1)).coerceAtLeast(channels * 512)
            val packedFrameSize = channels * 3
            val packedReadBytes = ((bufferSizeBytes / packedFrameSize) * packedFrameSize).coerceAtLeast(packedFrameSize * 512)

            val shortBuf = if (captureMode == WavCaptureMode.PCM_16_SHORT) ShortArray(shortCount) else ShortArray(0)
            val floatBuf = if (captureMode == WavCaptureMode.PCM_24_FROM_FLOAT || captureMode == WavCaptureMode.PCM_32_FLOAT) {
                FloatArray(floatCount)
            } else FloatArray(0)
            val packedInputBuf = if (captureMode == WavCaptureMode.PCM_24_PACKED_BYTES) {
                ByteArray(packedReadBytes)
            } else ByteArray(0)
            var remainderCount = 0
            val remainderBytes = ByteArray(packedFrameSize)

            var outByteBuf = ByteArray(
                when (captureMode) {
                    WavCaptureMode.PCM_16_SHORT -> shortCount * 2
                    WavCaptureMode.PCM_24_PACKED_BYTES -> packedReadBytes + packedFrameSize
                    WavCaptureMode.PCM_24_FROM_FLOAT -> floatCount * 3
                    WavCaptureMode.PCM_32_FLOAT -> floatCount * 4
                }
            )

            var currentFile = baseFile
            var raf: RandomAccessFile? = null
            var dataBytesWritten = 0L
            var headerDirty = false
            var lastHeaderFlushMs = SystemClock.elapsedRealtime()
            var specRefreshed = false
            var pendingErrorMessage: String? = null

            try {
                raf = RandomAccessFile(currentFile, "rw").apply {
                    setLength(0L)
                    WavFileCodec.writeWavHeader(
                        raf = this,
                        channels = channels,
                        sampleRate = sampleRate,
                        bitsPerSample = wavBitsPerSample,
                        audioFormatCode = wavAudioFormatCode,
                        dataBytes = 0L
                    )
                }

                while (!wavStopRequested) {
                    if (wavPaused) {
                        if (headerDirty && raf != null) {
                            WavFileCodec.updateWavHeaderSizes(raf, dataBytesWritten)
                            headerDirty = false
                        }
                        _currentAmplitude.value = 0
                        wavPauseLock.withLock {
                            while (wavPaused && !wavStopRequested) {
                                try {
                                    wavPauseCondition.await()
                                } catch (_: InterruptedException) {
                                    break
                                }
                            }
                        }
                        continue
                    }

                    var readCount: Int
                    var bytesToWrite = 0
                    var maxAmp = 0

                    when (captureMode) {
                        WavCaptureMode.PCM_16_SHORT -> {
                            readCount = record.read(shortBuf, 0, shortBuf.size)
                            if (readCount > 0) {
                                val alignedSamples = readCount - (readCount % channels)
                                bytesToWrite = alignedSamples * 2
                                if (outByteBuf.size < bytesToWrite) {
                                    outByteBuf = ByteArray(bytesToWrite)
                                }
                                var outIdx = 0
                                for (i in 0 until alignedSamples) {
                                    val s = shortBuf[i].toInt()
                                    val absVal = if (s == Short.MIN_VALUE.toInt()) 32767 else abs(s)
                                    if (absVal > maxAmp) maxAmp = absVal
                                    outByteBuf[outIdx++] = (s and 0xFF).toByte()
                                    outByteBuf[outIdx++] = ((s ushr 8) and 0xFF).toByte()
                                }
                            }
                        }

                        WavCaptureMode.PCM_24_PACKED_BYTES -> {
                            readCount = record.read(packedInputBuf, 0, packedInputBuf.size)
                            if (readCount > 0) {
                                val totalBytes = remainderCount + readCount
                                val alignedBytes = (totalBytes / wavBlockAlign) * wavBlockAlign
                                val newRemainder = totalBytes - alignedBytes
                                if (outByteBuf.size < alignedBytes) {
                                    outByteBuf = ByteArray(alignedBytes)
                                }
                                if (remainderCount > 0 && alignedBytes > 0) {
                                    val takeFromRem = minOf(remainderCount, alignedBytes)
                                    System.arraycopy(remainderBytes, 0, outByteBuf, 0, takeFromRem)
                                    val fromInput = alignedBytes - takeFromRem
                                    if (fromInput > 0) {
                                        System.arraycopy(packedInputBuf, 0, outByteBuf, takeFromRem, fromInput)
                                    }
                                } else if (alignedBytes > 0) {
                                    System.arraycopy(packedInputBuf, 0, outByteBuf, 0, alignedBytes)
                                }

                                if (newRemainder > 0) {
                                    val srcStart = readCount - newRemainder
                                    if (srcStart >= 0) {
                                        System.arraycopy(packedInputBuf, srcStart, remainderBytes, 0, newRemainder)
                                    } else {
                                        // remainder + readCount < wavBlockAlign
                                        System.arraycopy(packedInputBuf, 0, remainderBytes, remainderCount, readCount)
                                    }
                                }
                                remainderCount = newRemainder
                                bytesToWrite = alignedBytes
                                maxAmp = WavFileCodec.computeMaxAmplitudeFrom24BitPackedLe(outByteBuf, bytesToWrite)
                            }
                        }

                        WavCaptureMode.PCM_24_FROM_FLOAT -> {
                            readCount = record.read(floatBuf, 0, floatBuf.size, AudioRecord.READ_BLOCKING)
                            if (readCount > 0) {
                                val alignedSamples = readCount - (readCount % channels)
                                val needed = alignedSamples * 3
                                if (outByteBuf.size < needed) {
                                    outByteBuf = ByteArray(needed)
                                }
                                val (written, amp) = WavFileCodec.encodeFloatsTo24BitPcmLe(floatBuf, alignedSamples, outByteBuf)
                                bytesToWrite = written
                                maxAmp = amp
                            }
                        }

                        WavCaptureMode.PCM_32_FLOAT -> {
                            readCount = record.read(floatBuf, 0, floatBuf.size, AudioRecord.READ_BLOCKING)
                            if (readCount > 0) {
                                val alignedSamples = readCount - (readCount % channels)
                                val needed = alignedSamples * 4
                                if (outByteBuf.size < needed) {
                                    outByteBuf = ByteArray(needed)
                                }
                                val (written, amp) = WavFileCodec.encodeFloatsTo32BitIeeeLe(floatBuf, alignedSamples, outByteBuf)
                                bytesToWrite = written
                                maxAmp = amp
                            }
                        }
                    }

                    if (!specRefreshed && readCount > 0) {
                        specRefreshed = true
                        updateWavAudioSpec(record, config, captureMode)
                    }

                    if (bytesToWrite > 0) {
                        _currentAmplitude.value = maxAmp.coerceIn(0, 32767)

                        var offset = 0
                        var remainingToWrite = bytesToWrite

                        while (remainingToWrite > 0) {
                            if (WavFileCodec.WAV_HEADER_SIZE + dataBytesWritten + remainingToWrite > effectiveMaxPartBytes) {
                                val maxFitting = WavFileCodec.computeMaxFittingBlockAlignedBytes(
                                    maxPartFileBytes = effectiveMaxPartBytes,
                                    headerSize = WavFileCodec.WAV_HEADER_SIZE.toLong(),
                                    dataBytesWritten = dataBytesWritten,
                                    blockAlign = wavBlockAlign
                                ).toInt().coerceAtMost(remainingToWrite)

                                if (maxFitting > 0) {
                                    raf?.write(outByteBuf, offset, maxFitting)
                                    dataBytesWritten += maxFitting.toLong()
                                    offset += maxFitting
                                    remainingToWrite -= maxFitting
                                }

                                val parentDir = currentFile.parentFile
                                val canSplit = parentDir == null || StorageSpaceHelper.hasEnoughSpaceForNextPart(parentDir)
                                if (!canSplit) {
                                    pendingErrorMessage = "저장 공간이 부족하여 WAV 녹음을 안전하게 종료했습니다."
                                    wavStopRequested = true
                                    break
                                }

                                val prepared = tracker.prepareNextPartFile()
                                if (prepared != null) {
                                    val (nextIndex, nextFile) = prepared
                                    try {
                                        onPartFileCreated?.invoke(nextIndex, nextFile)
                                        raf?.let { currentRaf ->
                                            WavFileCodec.updateWavHeaderSizes(currentRaf, dataBytesWritten)
                                            currentRaf.close()
                                        }
                                        raf = RandomAccessFile(nextFile, "rw").apply {
                                            setLength(0L)
                                            WavFileCodec.writeWavHeader(
                                                raf = this,
                                                channels = channels,
                                                sampleRate = sampleRate,
                                                bitsPerSample = wavBitsPerSample,
                                                audioFormatCode = wavAudioFormatCode,
                                                dataBytes = 0L
                                            )
                                        }
                                        currentFile = nextFile
                                        dataBytesWritten = 0L
                                        headerDirty = false
                                        lastHeaderFlushMs = SystemClock.elapsedRealtime()
                                        tracker.onNextOutputFileStarted()?.let { (startedIdx, startedFile) ->
                                            onPartFileStarted?.invoke(startedIdx, startedFile)
                                        }
                                        Log.i(TAG, "WAV recording split seamlessly at blockAlign boundary to part #$nextIndex: ${nextFile.name}")
                                    } catch (splitEx: Exception) {
                                        Log.e(TAG, "Failed to switch WAV split part #$nextIndex", splitEx)
                                        if (tracker.onScheduleFailed(nextFile)) {
                                            onPartFileDiscarded?.invoke(nextFile)
                                        }
                                        pendingErrorMessage = "WAV 파일 분할 전환에 실패하여 녹음을 안전하게 종료했습니다."
                                        wavStopRequested = true
                                        break
                                    }
                                } else {
                                    pendingErrorMessage = "WAV 파일 분할 준비에 실패하여 녹음을 안전하게 종료했습니다."
                                    wavStopRequested = true
                                    break
                                }
                            } else {
                                raf?.write(outByteBuf, offset, remainingToWrite)
                                dataBytesWritten += remainingToWrite.toLong()
                                headerDirty = true
                                remainingToWrite = 0
                            }
                        }

                        val nowMs = SystemClock.elapsedRealtime()
                        if (nowMs - lastHeaderFlushMs >= 2_000L && headerDirty) {
                            raf?.let { WavFileCodec.updateWavHeaderSizes(it, dataBytesWritten) }
                            headerDirty = false
                            lastHeaderFlushMs = nowMs
                        }
                    } else if (readCount < 0) {
                        if (!wavStopRequested && !wavPaused) {
                            Log.e(TAG, "AudioRecord.read returned error code: $readCount (usbDisconnected=$usbDisconnectedDuringRecording)")
                            pendingErrorMessage = if (usbDisconnectedDuringRecording) {
                                "USB-C 외장 마이크 연결이 해제되어 녹음을 안전하게 종료하고 현재까지의 파일을 보존했습니다."
                            } else {
                                "오디오 입력 장치 오류가 발생하여 녹음을 안전하게 종료했습니다."
                            }
                            wavStopRequested = true
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "WAV writer loop failed", e)
                if (!wavStopRequested) {
                    pendingErrorMessage = if (usbDisconnectedDuringRecording) {
                        "USB-C 외장 마이크 연결이 해제되어 녹음을 안전하게 종료하고 현재까지의 파일을 보존했습니다."
                    } else {
                        "WAV 파일 기록 중 오류가 발생하여 녹음을 안전하게 종료했습니다."
                    }
                }
            } finally {
                // 반드시 파일 헤더 갱신 및 닫기를 완료한 후에 에러 상태를 전파 (경합 조건 방지)
                try {
                    raf?.let { currentRaf ->
                        WavFileCodec.updateWavHeaderSizes(currentRaf, dataBytesWritten)
                        currentRaf.close()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to finalize WAV header", e)
                }

                pendingErrorMessage?.let { errMsg ->
                    finalizeWavErrorFromWriter(record, tracker, errMsg)
                }
            }
        }, "WavAudioRecorder")
        wavWriterThread = thread
        thread.start()
    }

    private fun finalizeWavErrorFromWriter(
        expectedRecord: AudioRecord,
        tracker: SplitRecordingTracker,
        errorMessage: String
    ) {
        if (audioRecord !== expectedRecord) return
        if (!isStopping.compareAndSet(false, true)) return

        timerJob?.cancel()
        timerJob = null
        _currentAmplitude.value = 0

        try {
            audioRecordRoutingListener?.let { expectedRecord.removeOnRoutingChangedListener(it) }
        } catch (_: Exception) {}
        audioRecordRoutingListener = null
        try {
            expectedRecord.stop()
        } catch (_: Exception) {}
        try {
            expectedRecord.release()
        } catch (_: Exception) {}

        audioRecord = null
        unregisterUsbDisconnectWatcher()
        tracker.markSplitFailed()
        cleanupBluetoothRouting()
        cleanupUnusedSplitFilesLocked()
        _activeAudioSpec.value = null
        _recordingState.value = RecordingState.Error(errorMessage)
    }

    private fun handleActiveUsbDisconnected() {
        if (usbDisconnectedDuringRecording) return
        usbDisconnectedDuringRecording = true
        Log.w(TAG, "Active USB-C microphone disconnected during recording; finalizing safely")

        val disconnectMsg = "USB-C 외장 마이크 연결이 해제되어 녹음을 안전하게 종료하고 현재까지의 파일을 보존했습니다."

        val currentAudioRecord = audioRecord
        if (currentAudioRecord != null) {
            if (!isStopping.compareAndSet(false, true)) return
            timerJob?.cancel()
            timerJob = null
            _currentAmplitude.value = 0

            recorderScope.launch(Dispatchers.IO) {
                try {
                    wavPauseLock.withLock {
                        wavStopRequested = true
                        wavPaused = false
                        wavPauseCondition.signalAll()
                    }
                    try {
                        audioRecordRoutingListener?.let { currentAudioRecord.removeOnRoutingChangedListener(it) }
                    } catch (_: Exception) {}
                    audioRecordRoutingListener = null
                    try {
                        currentAudioRecord.stop()
                    } catch (_: Exception) {}
                    try {
                        wavWriterThread?.join(5_000L)
                    } catch (_: InterruptedException) {}
                    wavWriterThread = null
                    try {
                        currentAudioRecord.release()
                    } catch (_: Exception) {}
                } finally {
                    audioRecord = null
                    unregisterUsbDisconnectWatcher()
                    cleanupBluetoothRouting()
                    cleanupUnusedSplitFilesLocked()
                    _activeAudioSpec.value = null
                    _recordingState.value = RecordingState.Error(disconnectMsg)
                }
            }
            return
        }

        val currentMediaRecorder = mediaRecorder
        if (currentMediaRecorder != null) {
            stopOnError(currentMediaRecorder, disconnectMsg)
        }
    }

    private fun registerUsbDisconnectWatcher(usbDevice: AudioDeviceInfo?) {
        unregisterUsbDisconnectWatcher()
        activeUsbDeviceId = usbDevice?.id
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                if (removedDevices == null || isStopping.get()) return
                val targetRemoved = removedDevices.any { removed ->
                    (activeUsbDeviceId != null && removed.id == activeUsbDeviceId) ||
                        (AudioDeviceCapabilityHelper.isUsbInputType(removed.type) &&
                            AudioDeviceCapabilityHelper.getUsbInputAudioDeviceInfos(context).isEmpty())
                }
                if (targetRemoved) {
                    handleActiveUsbDisconnected()
                }
            }
        }
        activeUsbDeviceCallback = callback
        audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
    }

    private fun unregisterUsbDisconnectWatcher() {
        activeUsbDeviceCallback?.let { cb ->
            try {
                audioManager.unregisterAudioDeviceCallback(cb)
            } catch (_: Exception) {}
            activeUsbDeviceCallback = null
        }
        activeUsbDeviceId = null
    }

    @SuppressLint("MissingPermission")
    private fun updateWavAudioSpec(
        record: AudioRecord,
        config: RecorderConfig,
        captureMode: WavCaptureMode
    ) {
        val routed = record.routedDevice
        val routedName = routed?.productName?.toString()?.ifBlank { null }
            ?: config.preferredDevice?.productName?.toString()?.ifBlank { null }
            ?: config.inputMode.label
        val isUsb = (routed != null && AudioDeviceCapabilityHelper.isUsbInputType(routed.type)) ||
            config.inputMode == RecordingInputMode.USB_MIC

        val chLabel = if (config.channels >= 2) "스테레오(2ch)" else "모노(1ch)"
        val rateKHz = formatSampleRateKhz(config.sampleRate)
        val configuredSpecText = "WAV $rateKHz · ${config.wavBitDepth.label} · $chLabel"

        val activeConfig: AudioRecordingConfiguration? = findMatchingRecordingConfig(record.audioSessionId, record)
        val halFormat = activeConfig?.format
        val clientFormat = activeConfig?.clientFormat

        var actualInputText: String
        var isResampledOrConverted = false
        var isHardwareSpecUnknown = false
        var statusNote: String? = null

        if (halFormat != null && clientFormat != null) {
            val halRate = halFormat.sampleRate
            val halEnc = halFormat.encoding
            val halCh = halFormat.channelCount
            val clientRate = clientFormat.sampleRate
            val clientEnc = clientFormat.encoding
            val clientCh = clientFormat.channelCount

            val rateMismatch = halRate > 0 && clientRate > 0 && halRate != clientRate
            val encMismatch = halEnc != AndroidAudioFormat.ENCODING_INVALID &&
                clientEnc != AndroidAudioFormat.ENCODING_INVALID &&
                halEnc != clientEnc
            val chMismatch = halCh > 0 && clientCh > 0 && halCh != clientCh

            isResampledOrConverted = rateMismatch || encMismatch || chMismatch

            val halRateStr = if (halRate > 0) formatSampleRateKhz(halRate) else "주파수 확인 불가"
            val halEncStr = AudioDeviceCapabilityHelper.describeEncodingSingle(halEnc).ifBlank { "비트 깊이 확인 불가" }
            val halChStr = if (halCh >= 2) "스테레오(${halCh}ch)" else if (halCh == 1) "모노(1ch)" else "채널 확인 불가"

            actualInputText = "$halRateStr · $halEncStr · $halChStr"
            if (isResampledOrConverted) {
                statusNote = "시스템 오디오 변환 감지: 실제 입력($actualInputText) → ${configuredSpecText}로 변환 저장됨"
            } else if (captureMode == WavCaptureMode.PCM_24_FROM_FLOAT) {
                statusNote = "Float 입력 스트림을 24bit 정수 PCM으로 정밀 기록 중"
            }
        } else {
            isHardwareSpecUnknown = true
            actualInputText = "하드웨어 직접 규격 확인 불가 (시스템 변환 가능성 있음)"
            statusNote = if (captureMode == WavCaptureMode.PCM_24_FROM_FLOAT) {
                "Float 스트림 기반 24bit 기록 중 · OS 오디오 경로에서 리샘플링/변환 가능"
            } else {
                "OS에서 하드웨어 입력 규격을 노출하지 않아 시스템 변환 여부를 확정할 수 없습니다."
            }
        }

        _activeAudioSpec.value = ActiveRecordingAudioSpec(
            formatLabel = "WAV",
            configuredSpecText = configuredSpecText,
            actualInputSpecText = actualInputText,
            routedDeviceName = routedName,
            isUsbRouted = isUsb,
            isResampledOrConverted = isResampledOrConverted,
            isHardwareSpecUnknown = isHardwareSpecUnknown,
            statusNote = statusNote
        )
    }

    @SuppressLint("MissingPermission")
    private fun updateMediaRecorderAudioSpec(recorder: MediaRecorder, config: RecorderConfig) {
        val chLabel = if (config.channels >= 2) "스테레오(2ch)" else "모노(1ch)"
        val formatName = settings.audioFormat.name
        val configuredSpecText = "$formatName ${formatSampleRateKhz(config.sampleRate)} · ${config.bitrate / 1000}kbps · $chLabel"

        var routedName = config.preferredDevice?.productName?.toString()?.ifBlank { null }
            ?: config.inputMode.label
        var isUsb = config.inputMode == RecordingInputMode.USB_MIC

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val activeMics = recorder.activeMicrophones
                val primaryMic = activeMics.firstOrNull()
                if (primaryMic != null) {
                    val micType = primaryMic.type
                    isUsb = isUsb || AudioDeviceCapabilityHelper.isUsbInputType(micType)
                    if (config.preferredDevice == null) {
                        routedName = when {
                            AudioDeviceCapabilityHelper.isUsbInputType(micType) -> "USB-C 외장 마이크"
                            micType == AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "블루투스 마이크"
                            else -> config.inputMode.label
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        _activeAudioSpec.value = ActiveRecordingAudioSpec(
            formatLabel = formatName,
            configuredSpecText = configuredSpecText,
            actualInputSpecText = "$routedName ($chLabel)",
            routedDeviceName = routedName,
            isUsbRouted = isUsb,
            isResampledOrConverted = false,
            isHardwareSpecUnknown = false,
            statusNote = if (isUsb) "USB-C 외장 마이크 입력으로 녹음 중 (내장 마이크 미사용)" else null
        )
    }

    @SuppressLint("MissingPermission")
    private fun findMatchingRecordingConfig(
        audioSessionId: Int,
        record: AudioRecord
    ): AudioRecordingConfiguration? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                record.activeRecordingConfiguration?.let { return it }
            } catch (_: Exception) {}
        }
        return try {
            audioManager.activeRecordingConfigurations
                .firstOrNull { it.clientAudioSessionId == audioSessionId }
        } catch (_: Exception) {
            null
        }
    }

    private fun formatSampleRateKhz(hz: Int): String {
        return if (hz % 1000 == 0) "${hz / 1000}kHz"
        else String.format(java.util.Locale.US, "%.2fkHz", hz / 1000.0).replace(".00", "")
    }

    private fun tryCreateAndStartRecorder(outputFile: File, config: RecorderConfig): MediaRecorder? {
        outputFile.parentFile?.let { parent ->
            if (!parent.exists()) parent.mkdirs()
        }
        val tracker = SplitRecordingTracker(outputFile)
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

                try {
                    setMaxFileSize(maxPartFileSizeBytes)
                } catch (e: Exception) {
                    Log.w(TAG, "setMaxFileSize failed: ${e.message}")
                }

                setOutputFile(outputFile.absolutePath)

                setOnInfoListener { recorder, what, _ ->
                    when (what) {
                        MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING -> {
                            handleMaxFileSizeApproaching(recorder, tracker, outputFile)
                        }
                        MediaRecorder.MEDIA_RECORDER_INFO_NEXT_OUTPUT_FILE_STARTED -> {
                            handleNextOutputFileStarted(tracker)
                        }
                        MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED -> {
                            handleMaxFileSizeReached(recorder, tracker)
                        }
                    }
                }

                setOnErrorListener { recorder, what, extra ->
                    handleRecorderError(recorder, tracker, what, extra)
                }

                setAudioChannels(config.channels)
                setAudioEncodingBitRate(config.bitrate)
                setAudioSamplingRate(config.sampleRate)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && config.preferredDevice != null) {
                    val accepted = setPreferredDevice(config.preferredDevice)
                    Log.d(TAG, "MediaRecorder.setPreferredDevice(${config.preferredDevice.productName}) -> $accepted")
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && config.applyStereoDirection) {
                    setPreferredMicrophoneDirection(MicrophoneDirection.MIC_DIRECTION_UNSPECIFIED)
                    setPreferredMicrophoneFieldDimension(-1.0f)
                }

                prepare()
                start()
            }
            splitTracker = tracker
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

    private fun handleMaxFileSizeApproaching(
        recorder: MediaRecorder,
        tracker: SplitRecordingTracker,
        baseFile: File
    ) {
        if (isStopping.get()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Log.w(TAG, "MAX_FILESIZE_APPROACHING ignored on API < 26")
            return
        }
        val parentDir = baseFile.parentFile
        if (parentDir != null && !StorageSpaceHelper.hasEnoughSpaceForNextPart(parentDir)) {
            Log.w(
                TAG,
                "Low storage space (${StorageSpaceHelper.formatBytes(StorageSpaceHelper.getUsableSpaceBytes(parentDir))}), skipping next split file scheduling"
            )
            return
        }

        val prepared = tracker.prepareNextPartFile() ?: return
        val (nextIndex, nextFile) = prepared
        try {
            onPartFileCreated?.invoke(nextIndex, nextFile)
            recorder.setNextOutputFile(nextFile)
            Log.i(TAG, "Pre-registered next split part #$nextIndex: ${nextFile.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to pre-register next part #$nextIndex via setNextOutputFile", e)
            if (tracker.onScheduleFailed(nextFile)) {
                onPartFileDiscarded?.invoke(nextFile)
            }
        }
    }

    private fun handleNextOutputFileStarted(tracker: SplitRecordingTracker) {
        val started = tracker.onNextOutputFileStarted()
        if (started != null) {
            val (partIndex, partFile) = started
            Log.i(TAG, "Next output file started (part #$partIndex): ${partFile.absolutePath}")
            onPartFileStarted?.invoke(partIndex, partFile)
        } else {
            Log.w(TAG, "MEDIA_RECORDER_INFO_NEXT_OUTPUT_FILE_STARTED received without pending part")
        }
    }

    private fun handleMaxFileSizeReached(
        recorder: MediaRecorder,
        tracker: SplitRecordingTracker
    ) {
        Log.e(
            TAG,
            "MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED: next output file transition did not complete (currentPart=${tracker.currentPartIndex()})"
        )
        tracker.markSplitFailed()
        stopOnError(
            expectedRecorder = recorder,
            errorMessage = "파일 분할 전환에 실패하여 녹음을 안전하게 종료했습니다. 기존에 녹음된 파일은 보존되었습니다."
        )
    }

    private fun handleRecorderError(
        recorder: MediaRecorder,
        tracker: SplitRecordingTracker,
        what: Int,
        extra: Int
    ) {
        Log.e(TAG, "MediaRecorder OnErrorListener triggered: what=$what, extra=$extra")
        tracker.markSplitFailed()
        val message = if (usbDisconnectedDuringRecording) {
            "USB-C 외장 마이크 연결이 해제되어 녹음을 안전하게 종료하고 현재까지의 파일을 보존했습니다."
        } else {
            "녹음 장치 오류가 발생하여 녹음을 안전하게 종료했습니다. (코드: $what)"
        }
        stopOnError(
            expectedRecorder = recorder,
            errorMessage = message
        )
    }

    private fun stopOnError(expectedRecorder: MediaRecorder, errorMessage: String) {
        synchronized(stopLock) {
            if (mediaRecorder !== expectedRecorder) return
            if (!isStopping.compareAndSet(false, true)) return

            amplitudeUpdateJob?.cancel()
            timerJob?.cancel()
            amplitudeUpdateJob = null
            timerJob = null
            _currentAmplitude.value = 0

            try {
                try {
                    expectedRecorder.stop()
                } catch (e: Exception) {
                    Log.w(TAG, "MediaRecorder stop() during error handling failed: ${e.message}")
                }
                try {
                    expectedRecorder.release()
                } catch (_: Exception) {}
            } finally {
                mediaRecorder = null
                unregisterUsbDisconnectWatcher()
                cleanupBluetoothRouting()
                cleanupUnusedSplitFilesLocked()
                _activeAudioSpec.value = null
                _recordingState.value = RecordingState.Error(errorMessage)
            }
        }
    }

    private suspend fun resolveRecorderConfig(forWav: Boolean): ConfigResolution {
        val usbDevice = AudioDeviceCapabilityHelper.getUsbInputAudioDeviceInfos(context).firstOrNull()
        val targetSampleRate = if (forWav) settings.wavSampleRate.sampleRateHz else settings.audioQuality.sampleRate

        return when (settings.micInputSelection) {
            MicInputSelection.USB -> {
                if (usbDevice == null) {
                    ConfigResolution.Failure("USB-C 외장 마이크가 연결되어 있지 않습니다. 장치를 연결하거나 다른 마이크를 선택해 주세요.")
                } else {
                    ConfigResolution.Ready(buildUsbConfig(usbDevice, targetSampleRate, forWav))
                }
            }
            MicInputSelection.BLUETOOTH -> {
                if (!hasBluetoothConnectPermission()) {
                    ConfigResolution.Failure("블루투스 마이크를 사용하려면 '근처 기기' 권한을 허용해 주세요.")
                } else {
                    val btConfig = tryPrepareBluetoothConfig(targetSampleRate, forWav)
                    if (btConfig != null) {
                        ConfigResolution.Ready(btConfig)
                    } else {
                        ConfigResolution.Failure("연결된 블루투스 마이크를 찾을 수 없습니다.")
                    }
                }
            }
            MicInputSelection.TOP -> {
                ConfigResolution.Ready(
                    buildBuiltInConfig(
                        forWav = forWav,
                        forcedPosition = MicrophonePosition.TOP
                    )
                )
            }
            MicInputSelection.BOTTOM -> {
                ConfigResolution.Ready(
                    buildBuiltInConfig(
                        forWav = forWav,
                        forcedPosition = MicrophonePosition.BOTTOM
                    )
                )
            }
            MicInputSelection.AUTO -> {
                // 스테레오 설정 상태여도 USB-C 외장 마이크가 연결되어 있으면 내장 마이크를 사용하지 않고 USB-C 마이크를 우선 적용
                if (usbDevice != null) {
                    ConfigResolution.Ready(buildUsbConfig(usbDevice, targetSampleRate, forWav))
                } else if (settings.useBluetoothMic && hasBluetoothConnectPermission()) {
                    val bluetoothConfig = tryPrepareBluetoothConfig(targetSampleRate, forWav)
                    if (bluetoothConfig != null) {
                        ConfigResolution.Ready(bluetoothConfig)
                    } else {
                        ConfigResolution.Ready(buildBuiltInConfig(forWav = forWav))
                    }
                } else {
                    ConfigResolution.Ready(buildBuiltInConfig(forWav = forWav))
                }
            }
        }
    }

    private fun buildUsbConfig(
        usbDevice: AudioDeviceInfo,
        sampleRate: Int,
        forWav: Boolean
    ): RecorderConfig {
        val declaredChannels = usbDevice.channelCounts
        val supportsStereo = declaredChannels.isEmpty() || declaredChannels.any { it >= 2 }
        val channels = if (settings.stereoRecording && supportsStereo) 2 else 1

        return RecorderConfig(
            audioSource = MediaRecorder.AudioSource.MIC,
            channels = channels,
            sampleRate = sampleRate,
            bitrate = settings.audioQuality.bitrate,
            preferredDevice = usbDevice,
            applyStereoDirection = false,
            inputMode = RecordingInputMode.USB_MIC,
            wavBitDepth = if (forWav) settings.wavBitDepth else WavBitDepth.PCM_16
        )
    }

    private fun buildBuiltInConfig(
        forWav: Boolean,
        forceMono: Boolean = false,
        forcedPosition: MicrophonePosition = settings.microphonePosition
    ): RecorderConfig {
        val sampleRate = if (forWav) settings.wavSampleRate.sampleRateHz else settings.audioQuality.sampleRate
        val useStereo = settings.stereoRecording && !forceMono
        return if (useStereo) {
            RecorderConfig(
                audioSource = MediaRecorder.AudioSource.CAMCORDER,
                channels = 2,
                sampleRate = sampleRate,
                bitrate = settings.audioQuality.bitrate,
                preferredDevice = null,
                applyStereoDirection = true,
                inputMode = RecordingInputMode.STEREO,
                wavBitDepth = if (forWav) settings.wavBitDepth else WavBitDepth.PCM_16
            )
        } else {
            val (source, mode) = when (forcedPosition) {
                MicrophonePosition.TOP ->
                    MediaRecorder.AudioSource.CAMCORDER to RecordingInputMode.TOP_MIC
                MicrophonePosition.BOTTOM ->
                    MediaRecorder.AudioSource.MIC to RecordingInputMode.BOTTOM_MIC
            }
            RecorderConfig(
                audioSource = source,
                channels = 1,
                sampleRate = sampleRate,
                bitrate = settings.audioQuality.bitrate,
                preferredDevice = null,
                applyStereoDirection = false,
                inputMode = mode,
                wavBitDepth = if (forWav) settings.wavBitDepth else WavBitDepth.PCM_16
            )
        }
    }

    private suspend fun tryPrepareBluetoothConfig(
        sampleRate: Int,
        forWav: Boolean
    ): RecorderConfig? {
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
                    sampleRate = sampleRate,
                    bitrate = settings.audioQuality.bitrate,
                    preferredDevice = bleInput,
                    applyStereoDirection = false,
                    inputMode = RecordingInputMode.BLUETOOTH,
                    wavBitDepth = if (forWav) settings.wavBitDepth else WavBitDepth.PCM_16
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
            sampleRate = sampleRate,
            bitrate = settings.audioQuality.bitrate,
            preferredDevice = scoInput,
            applyStereoDirection = false,
            inputMode = RecordingInputMode.BLUETOOTH,
            wavBitDepth = if (forWav) settings.wavBitDepth else WavBitDepth.PCM_16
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
        if (_recordingState.value !is RecordingState.Recording) return

        val currentAudioRecord = audioRecord
        if (currentAudioRecord != null) {
            try {
                wavPauseLock.withLock {
                    wavPaused = true
                }
                currentAudioRecord.stop()
                isPaused = true
                pauseTime = SystemClock.elapsedRealtime()
                _elapsedTime.value = (pauseTime - startTime - totalPausedTime).coerceAtLeast(0L)
                _currentAmplitude.value = 0
                _recordingState.value = RecordingState.Paused
                timerJob?.cancel()
                Log.d(TAG, "WAV recording paused successfully")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to pause WAV recording", e)
            }
            return
        }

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
            }
        }
    }

    fun resumeRecording() {
        if (_recordingState.value !is RecordingState.Paused) return

        val currentAudioRecord = audioRecord
        if (currentAudioRecord != null) {
            try {
                currentAudioRecord.startRecording()
                wavPauseLock.withLock {
                    wavPaused = false
                    wavPauseCondition.signalAll()
                }
                totalPausedTime += (SystemClock.elapsedRealtime() - pauseTime).coerceAtLeast(0L)
                isPaused = false
                _recordingState.value = RecordingState.Recording
                startTimer()
                Log.d(TAG, "WAV recording resumed successfully")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to resume WAV recording", e)
            }
            return
        }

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
            }
        }
    }

    fun stopRecording(): File? {
        synchronized(stopLock) {
            val currentAudioRecord = audioRecord
            if (currentAudioRecord != null) {
                if (!isStopping.compareAndSet(false, true)) {
                    try {
                        wavWriterThread?.join(5_000L)
                    } catch (_: InterruptedException) {}
                    return null
                }
                timerJob?.cancel()
                timerJob = null

                try {
                    wavPauseLock.withLock {
                        wavStopRequested = true
                        wavPaused = false
                        wavPauseCondition.signalAll()
                    }
                    try {
                        audioRecordRoutingListener?.let { currentAudioRecord.removeOnRoutingChangedListener(it) }
                    } catch (_: Exception) {}
                    audioRecordRoutingListener = null
                    try {
                        currentAudioRecord.stop()
                    } catch (_: Exception) {}

                    try {
                        wavWriterThread?.join(5_000L)
                    } catch (_: InterruptedException) {}
                    wavWriterThread = null

                    try {
                        currentAudioRecord.release()
                    } catch (_: Exception) {}

                    if (_recordingState.value !is RecordingState.Error) {
                        _recordingState.value = RecordingState.Stopped
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error stopping WAV recording", e)
                } finally {
                    audioRecord = null
                    unregisterUsbDisconnectWatcher()
                    cleanupBluetoothRouting()
                    cleanupUnusedSplitFilesLocked()
                    _activeAudioSpec.value = null
                    _currentAmplitude.value = 0
                    _elapsedTime.value = 0L
                }
                return null
            }

            val currentRecorder = mediaRecorder
            if (currentRecorder == null) {
                unregisterUsbDisconnectWatcher()
                cleanupBluetoothRouting()
                amplitudeUpdateJob?.cancel()
                timerJob?.cancel()
                amplitudeUpdateJob = null
                timerJob = null
                _activeAudioSpec.value = null
                _currentAmplitude.value = 0
                if (_recordingState.value !is RecordingState.Error &&
                    _recordingState.value !is RecordingState.Idle
                ) {
                    _recordingState.value = RecordingState.Stopped
                }
                return null
            }

            if (!isStopping.compareAndSet(false, true)) {
                return null
            }

            amplitudeUpdateJob?.cancel()
            timerJob?.cancel()
            amplitudeUpdateJob = null
            timerJob = null

            try {
                if (_recordingState.value is RecordingState.Recording ||
                    _recordingState.value is RecordingState.Paused
                ) {
                    try {
                        currentRecorder.stop()
                        Log.d(TAG, "Recording stopped successfully")
                    } catch (e: Exception) {
                        Log.e(TAG, "Stop failed", e)
                    }
                }
                try {
                    currentRecorder.release()
                } catch (_: Exception) {}

                if (_recordingState.value !is RecordingState.Error) {
                    _recordingState.value = RecordingState.Stopped
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error in stopRecording", e)
            } finally {
                mediaRecorder = null
                unregisterUsbDisconnectWatcher()
                cleanupBluetoothRouting()
                cleanupUnusedSplitFilesLocked()
                _activeAudioSpec.value = null
                _currentAmplitude.value = 0
                _elapsedTime.value = 0L
            }
            return null
        }
    }

    private fun cleanupUnusedSplitFilesLocked() {
        val deleted = splitTracker?.cleanupUnusedEmptyParts().orEmpty()
        deleted.forEach { file ->
            onPartFileDiscarded?.invoke(file)
        }
    }

    fun getRecordedPartFiles(): List<File> {
        return splitTracker?.getRecordedPartFiles().orEmpty()
    }

    private fun startAmplitudeUpdates() {
        amplitudeUpdateJob?.cancel()
        amplitudeUpdateJob = recorderScope.launch {
            while (isActive && _recordingState.value is RecordingState.Recording) {
                try {
                    val amplitude = mediaRecorder?.maxAmplitude ?: 0
                    _currentAmplitude.value = amplitude
                } catch (e: Exception) {
                    Log.w(TAG, "maxAmplitude failed: ${e.message}")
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
        const val MAX_PART_FILE_SIZE_BYTES = 3_700_000_000L // 3.7GB
        private const val MAX_WAV_PART_FILE_SIZE_BYTES = 3_700_000_000L // < 4GiB RIFF 32-bit limit
        private const val BLUETOOTH_ROUTE_TIMEOUT_MS = 2_500L
    }
}
