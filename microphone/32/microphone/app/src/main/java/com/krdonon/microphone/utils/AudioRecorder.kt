package com.krdonon.microphone.utils

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat as AndroidAudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.MicrophoneDirection
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.krdonon.microphone.data.model.AppSettings
import com.krdonon.microphone.data.model.AudioFormat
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
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
            isStopping.set(false)

            val useWav = settings.audioFormat == AudioFormat.WAV ||
                outputFile.extension.equals("wav", ignoreCase = true)

            if (useWav) {
                return startWavRecording(outputFile)
            }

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
                splitTracker = null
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
            splitTracker = null
            _recordingState.value = RecordingState.Error(e.message ?: "녹음 시작 실패")
            false
        }
    }

    private suspend fun startWavRecording(outputFile: File): Boolean {
        val primaryConfig = resolveRecorderConfig()
        var startedConfig = primaryConfig
        var createdRecord = tryCreateAndStartAudioRecord(primaryConfig)

        if (createdRecord == null && primaryConfig.inputMode == RecordingInputMode.BLUETOOTH && primaryConfig.channels == 1) {
            Log.w(TAG, "Retrying Bluetooth WAV recording with 16kHz mono")
            val safeBtConfig = primaryConfig.copy(sampleRate = 16_000, bitrate = 64_000)
            createdRecord = tryCreateAndStartAudioRecord(safeBtConfig)
            if (createdRecord != null) {
                startedConfig = safeBtConfig
            }
        }

        if (createdRecord == null && primaryConfig.inputMode == RecordingInputMode.BLUETOOTH) {
            Log.w(TAG, "Bluetooth WAV recording failed, falling back to built-in microphone")
            cleanupBluetoothRouting()
            val fallbackBuiltIn = buildBuiltInConfig()
            createdRecord = tryCreateAndStartAudioRecord(fallbackBuiltIn)
            if (createdRecord != null) {
                startedConfig = fallbackBuiltIn
            }
        }

        if (createdRecord == null && primaryConfig.channels == 2) {
            Log.w(TAG, "Stereo WAV recording rejected by device, falling back to mono")
            val monoFallback = buildBuiltInConfig(forceMono = true)
            createdRecord = tryCreateAndStartAudioRecord(monoFallback)
            if (createdRecord != null) {
                startedConfig = monoFallback
            }
        }

        if (createdRecord == null) {
            cleanupBluetoothRouting()
            splitTracker = null
            _recordingState.value = RecordingState.Error("WAV 녹음 시작 실패")
            return false
        }

        val (record, bufferSizeBytes) = createdRecord
        outputFile.parentFile?.let { parent ->
            if (!parent.exists()) parent.mkdirs()
        }
        val tracker = SplitRecordingTracker(outputFile)
        splitTracker = tracker
        audioRecord = record
        activeInputMode = startedConfig.inputMode
        wavPaused = false
        wavStopRequested = false

        isPaused = false
        startTime = SystemClock.elapsedRealtime()
        totalPausedTime = 0L
        _elapsedTime.value = 0L
        _recordingState.value = RecordingState.Recording

        startWavWriterThread(
            record = record,
            baseFile = outputFile,
            tracker = tracker,
            channels = startedConfig.channels,
            sampleRate = startedConfig.sampleRate,
            bufferSizeBytes = bufferSizeBytes
        )
        startTimer()
        return true
    }

    @SuppressLint("MissingPermission")
    private fun tryCreateAndStartAudioRecord(config: RecorderConfig): Pair<AudioRecord, Int>? {
        val channelConfig = if (config.channels >= 2) {
            AndroidAudioFormat.CHANNEL_IN_STEREO
        } else {
            AndroidAudioFormat.CHANNEL_IN_MONO
        }
        val minBuf = AudioRecord.getMinBufferSize(
            config.sampleRate,
            channelConfig,
            AndroidAudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            Log.w(TAG, "AudioRecord.getMinBufferSize failed ($minBuf) for config=$config")
            return null
        }

        val frameSize = config.channels * 2
        val targetBytes = maxOf(minBuf * 2, config.sampleRate * frameSize / 10)
        val alignedBufferSize = ((targetBytes + frameSize - 1) / frameSize) * frameSize

        var record: AudioRecord? = null
        return try {
            val format = AndroidAudioFormat.Builder()
                .setEncoding(AndroidAudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(config.sampleRate)
                .setChannelMask(channelConfig)
                .build()

            record = AudioRecord.Builder()
                .setAudioSource(config.audioSource)
                .setAudioFormat(format)
                .setBufferSizeInBytes(alignedBufferSize)
                .build()

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                Log.w(TAG, "AudioRecord failed to initialize for config=$config")
                record.release()
                return null
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && config.preferredDevice != null) {
                record.preferredDevice = config.preferredDevice
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && config.applyStereoDirection) {
                record.setPreferredMicrophoneDirection(MicrophoneDirection.MIC_DIRECTION_UNSPECIFIED)
                record.setPreferredMicrophoneFieldDimension(-1.0f)
            }

            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                Log.w(TAG, "AudioRecord did not enter RECORDSTATE_RECORDING")
                record.release()
                return null
            }

            Log.d(
                TAG,
                "Started WAV AudioRecord: mode=${config.inputMode}, sampleRate=${config.sampleRate}, channels=${config.channels}"
            )
            record to alignedBufferSize
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord creation failed for config=$config: ${e.message}")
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
        channels: Int,
        sampleRate: Int,
        bufferSizeBytes: Int
    ) {
        val shortCount = (bufferSizeBytes / 2).coerceAtLeast(1024)
        val effectiveMaxPartBytes = minOf(maxPartFileSizeBytes, MAX_WAV_PART_FILE_SIZE_BYTES)

        val thread = Thread({
            val shortBuf = ShortArray(shortCount)
            var byteBuf = ByteArray(shortCount * 2)
            var currentFile = baseFile
            var raf: RandomAccessFile? = null
            var dataBytesWritten = 0L
            var headerDirty = false
            var lastHeaderFlushMs = SystemClock.elapsedRealtime()

            try {
                raf = RandomAccessFile(currentFile, "rw").apply {
                    setLength(0L)
                    writeWavHeader(this, channels, sampleRate, 0L)
                }

                while (!wavStopRequested) {
                    if (wavPaused) {
                        if (headerDirty && raf != null) {
                            updateWavHeaderSizes(raf, dataBytesWritten)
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

                    val readShorts = record.read(shortBuf, 0, shortBuf.size)
                    if (readShorts > 0) {
                        var maxAmp = 0
                        val neededBytes = readShorts * 2
                        if (byteBuf.size < neededBytes) {
                            byteBuf = ByteArray(neededBytes)
                        }

                        var outIdx = 0
                        for (i in 0 until readShorts) {
                            val s = shortBuf[i].toInt()
                            val absVal = if (s == Short.MIN_VALUE.toInt()) 32767 else abs(s)
                            if (absVal > maxAmp) maxAmp = absVal
                            byteBuf[outIdx++] = (s and 0xFF).toByte()
                            byteBuf[outIdx++] = ((s ushr 8) and 0xFF).toByte()
                        }
                        _currentAmplitude.value = maxAmp.coerceIn(0, 32767)

                        // WAV 파일 분할 기준(최대 3.7GB) 도달 시 새 파트 파일로 무중단 전환
                        if (WAV_HEADER_SIZE + dataBytesWritten + neededBytes > effectiveMaxPartBytes) {
                            val parentDir = currentFile.parentFile
                            val canSplit = parentDir == null || StorageSpaceHelper.hasEnoughSpaceForNextPart(parentDir)
                            if (canSplit) {
                                val prepared = tracker.prepareNextPartFile()
                                if (prepared != null) {
                                    val (nextIndex, nextFile) = prepared
                                    try {
                                        onPartFileCreated?.invoke(nextIndex, nextFile)
                                        raf?.let { currentRaf ->
                                            updateWavHeaderSizes(currentRaf, dataBytesWritten)
                                            currentRaf.close()
                                        }
                                        raf = RandomAccessFile(nextFile, "rw").apply {
                                            setLength(0L)
                                            writeWavHeader(this, channels, sampleRate, 0L)
                                        }
                                        currentFile = nextFile
                                        dataBytesWritten = 0L
                                        headerDirty = false
                                        lastHeaderFlushMs = SystemClock.elapsedRealtime()
                                        tracker.onNextOutputFileStarted()?.let { (startedIdx, startedFile) ->
                                            onPartFileStarted?.invoke(startedIdx, startedFile)
                                        }
                                        Log.i(TAG, "WAV recording split seamlessly to part #$nextIndex: ${nextFile.name}")
                                    } catch (splitEx: Exception) {
                                        Log.e(TAG, "Failed to switch WAV split part #$nextIndex", splitEx)
                                        if (tracker.onScheduleFailed(nextFile)) {
                                            onPartFileDiscarded?.invoke(nextFile)
                                        }
                                        stopWavOnError(record, tracker, "WAV 파일 분할 전환에 실패하여 녹음을 안전하게 종료했습니다.")
                                        break
                                    }
                                }
                            } else {
                                stopWavOnError(record, tracker, "저장 공간이 부족하여 WAV 녹음을 안전하게 종료했습니다.")
                                break
                            }
                        }

                        raf?.write(byteBuf, 0, neededBytes)
                        dataBytesWritten += neededBytes.toLong()
                        headerDirty = true

                        val nowMs = SystemClock.elapsedRealtime()
                        if (nowMs - lastHeaderFlushMs >= 2_000L) {
                            raf?.let { updateWavHeaderSizes(it, dataBytesWritten) }
                            headerDirty = false
                            lastHeaderFlushMs = nowMs
                        }
                    } else if (readShorts < 0) {
                        if (!wavStopRequested && !wavPaused) {
                            Log.e(TAG, "AudioRecord.read returned error code: $readShorts")
                            stopWavOnError(record, tracker, "오디오 입력 장치 오류가 발생하여 녹음을 안전하게 종료했습니다.")
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "WAV writer loop failed", e)
                if (!wavStopRequested) {
                    stopWavOnError(record, tracker, "WAV 파일 기록 중 오류가 발생하여 녹음을 안전하게 종료했습니다.")
                }
            } finally {
                try {
                    raf?.let { currentRaf ->
                        updateWavHeaderSizes(currentRaf, dataBytesWritten)
                        currentRaf.close()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to finalize WAV header", e)
                }
            }
        }, "WavAudioRecorder")
        wavWriterThread = thread
        thread.start()
    }

    private fun stopWavOnError(
        expectedRecord: AudioRecord,
        tracker: SplitRecordingTracker,
        errorMessage: String
    ) {
        if (audioRecord !== expectedRecord) return
        if (!isStopping.compareAndSet(false, true)) return

        wavStopRequested = true
        wavPauseLock.withLock {
            wavPaused = false
            wavPauseCondition.signalAll()
        }
        timerJob?.cancel()
        timerJob = null
        _currentAmplitude.value = 0

        try {
            expectedRecord.stop()
        } catch (_: Exception) {}
        try {
            expectedRecord.release()
        } catch (_: Exception) {}
        audioRecord = null
        tracker.markSplitFailed()
        cleanupBluetoothRouting()
        cleanupUnusedSplitFilesLocked()
        _recordingState.value = RecordingState.Error(errorMessage)
    }

    private fun writeWavHeader(
        raf: RandomAccessFile,
        channels: Int,
        sampleRate: Int,
        dataBytes: Long
    ) {
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val safeDataSize = dataBytes.coerceIn(0L, 0xFFFFFFFFL - 36L)
        val riffSize = safeDataSize + 36L

        val header = ByteBuffer.allocate(WAV_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(riffSize.toInt())
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM subchunk size
            putShort(1.toShort()) // AudioFormat = 1 (PCM)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(safeDataSize.toInt())
        }.array()

        raf.seek(0L)
        raf.write(header)
    }

    private fun updateWavHeaderSizes(raf: RandomAccessFile, dataBytes: Long) {
        val currentPos = raf.filePointer
        val safeDataSize = dataBytes.coerceIn(0L, 0xFFFFFFFFL - 36L)
        val riffSize = safeDataSize + 36L
        val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)

        raf.seek(4L)
        buf.clear()
        buf.putInt(riffSize.toInt())
        raf.write(buf.array())

        raf.seek(40L)
        buf.clear()
        buf.putInt(safeDataSize.toInt())
        raf.write(buf.array())

        raf.seek(currentPos)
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

                // 분할 기준: 기본 3.7GB (3,700,000,000L)
                try {
                    setMaxFileSize(maxPartFileSizeBytes)
                } catch (e: Exception) {
                    Log.w(TAG, "setMaxFileSize failed: ${e.message}")
                }

                // 첫 번째 파트는 호출자가 넘겨준 파일
                setOutputFile(outputFile.absolutePath)

                // API 26+ 파일 분할 콜백:
                // 1) APPROACHING에서 setNextOutputFile() 선지정
                // 2) NEXT_OUTPUT_FILE_STARTED에서 실제 전환 확인 및 파트 번호 갱신
                // 3) REACHED는 전환 실패 시 오류 처리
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
                    setPreferredDevice(config.preferredDevice)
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
        stopOnError(
            expectedRecorder = recorder,
            errorMessage = "녹음 장치 오류가 발생하여 녹음을 안전하게 종료했습니다. (코드: $what)"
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
                cleanupBluetoothRouting()
                cleanupUnusedSplitFilesLocked()
                _recordingState.value = RecordingState.Error(errorMessage)
            }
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
                    cleanupBluetoothRouting()
                    cleanupUnusedSplitFilesLocked()
                    _currentAmplitude.value = 0
                    _elapsedTime.value = 0L
                }
                return null
            }

            val currentRecorder = mediaRecorder
            if (currentRecorder == null) {
                cleanupBluetoothRouting()
                amplitudeUpdateJob?.cancel()
                timerJob?.cancel()
                amplitudeUpdateJob = null
                timerJob = null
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
                cleanupBluetoothRouting()
                cleanupUnusedSplitFilesLocked()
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
        private const val WAV_HEADER_SIZE = 44
        private const val BLUETOOTH_ROUTE_TIMEOUT_MS = 2_500L
    }
}
