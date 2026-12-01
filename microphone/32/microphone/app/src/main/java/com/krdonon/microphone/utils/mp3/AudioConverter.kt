package com.krdonon.microphone.utils.mp3

import android.media.AudioFormat as AndroidAudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import com.krdonon.microphone.utils.AudioValidationHelper
import de.sciss.jump3r.lowlevel.LameEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import javax.sound.sampled.AudioFormat

object AudioConverter {

    private const val TAG = "AudioConverter"
    private const val TIMEOUT_US = 10_000L
    private const val IO_BUFFER_SIZE = 65_536
    private const val INITIAL_PCM_BUFFER_SIZE = 16_384
    private const val MAX_IDLE_ITERATIONS = 5_000 // ~50s without any input/output progress

    /**
     * M4A (AAC) 파일을 스트리밍 디코딩하여 고음질 MP3 파일로 변환합니다.
     * 순수 Java LAME 인코더를 사용하여 NDK .so 바이너리 없이 16KB 페이지 사이즈 및 모든 기기와 완벽 호환됩니다.
     *
     * 참고: 실패 또는 코루틴 취소 시 불완전한 outputMp3 만 삭제하며, inputM4a 원본은 절대 삭제하지 않습니다.
     *
     * @param inputM4a 입력 M4A 파일
     * @param outputMp3 출력 MP3 파일 (호출자에서 임시 .converting 파일 경로 전달 권장)
     * @param targetBitrateKbps 목표 MP3 비트레이트 (예: 64, 128, 256)
     * @param onProgress 진행률 콜백 (0.0f ~ 1.0f)
     * @return 성공 여부
     */
    suspend fun convertM4aToMp3(
        inputM4a: File,
        outputMp3: File,
        targetBitrateKbps: Int = 128,
        onProgress: ((Float) -> Unit)? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (!inputM4a.exists() || inputM4a.length() <= 0L) {
            Log.e(TAG, "Input file does not exist or is empty: ${inputM4a.absolutePath}")
            return@withContext false
        }

        var extractor: MediaExtractor? = null
        var decoder: MediaCodec? = null
        var bos: BufferedOutputStream? = null
        var lameEncoder: LameEncoder? = null

        var activeSampleRate = -1
        var activeChannelCount = -1
        var hasWrittenAudio = false

        try {
            currentCoroutineContext().ensureActive()

            extractor = MediaExtractor().apply {
                setDataSource(inputM4a.absolutePath)
            }

            // 오디오 트랙 탐색
            var audioTrackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    inputFormat = format
                    break
                }
            }

            if (audioTrackIndex < 0 || inputFormat == null) {
                Log.e(TAG, "No audio track found in: ${inputM4a.absolutePath}")
                return@withContext false
            }

            extractor.selectTrack(audioTrackIndex)

            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: ""
            val inputSampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 48_000

            val inputChannelCount = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 1

            var durationUs: Long = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION)
            } else 0L
            if (durationUs <= 0L) {
                durationUs = AudioValidationHelper.extractDurationMs(inputM4a) * 1000L
            }

            Log.d(
                TAG,
                "Input Audio: mime=$mime, sampleRate=$inputSampleRate, channels=$inputChannelCount, durationUs=$durationUs"
            )

            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(inputFormat, null, null, 0)
                start()
            }

            outputMp3.parentFile?.let { parent ->
                if (!parent.exists()) parent.mkdirs()
            }
            bos = BufferedOutputStream(FileOutputStream(outputMp3), IO_BUFFER_SIZE)

            var pcmBuffer = ByteArray(INITIAL_PCM_BUFFER_SIZE)
            var mp3Buffer = ByteArray(IO_BUFFER_SIZE)
            val bufferInfo = MediaCodec.BufferInfo()

            var isExtractorEOS = false
            var isDecoderEOS = false
            var idleIterations = 0
            var lastReportedProgress = -1f

            fun ensureLameEncoderForFormat(format: MediaFormat) {
                val outSampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else {
                    inputSampleRate
                }
                val outChannelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else {
                    inputChannelCount
                }

                if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    val pcmEncoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    if (pcmEncoding != AndroidAudioFormat.ENCODING_PCM_16BIT) {
                        Log.w(TAG, "Unexpected PCM encoding from decoder: $pcmEncoding (expected PCM_16BIT)")
                    }
                }

                if (lameEncoder != null &&
                    activeSampleRate == outSampleRate &&
                    activeChannelCount == outChannelCount
                ) {
                    return
                }

                if (lameEncoder != null) {
                    try {
                        val flushBytes = lameEncoder!!.encodeFinish(mp3Buffer)
                        if (flushBytes > 0) {
                            bos?.write(mp3Buffer, 0, flushBytes)
                        }
                    } catch (_: Exception) {}
                    try {
                        lameEncoder?.close()
                    } catch (_: Exception) {}
                }

                activeSampleRate = outSampleRate
                activeChannelCount = outChannelCount

                val audioFormat = AudioFormat(
                    outSampleRate.toFloat(),
                    16,
                    outChannelCount,
                    true,
                    false
                )
                val channelMode = if (outChannelCount <= 1) {
                    LameEncoder.CHANNEL_MODE_MONO
                } else {
                    LameEncoder.CHANNEL_MODE_STEREO
                }

                lameEncoder = LameEncoder(
                    audioFormat,
                    targetBitrateKbps,
                    channelMode,
                    LameEncoder.QUALITY_MIDDLE,
                    false
                )
                Log.d(
                    TAG,
                    "Configured LameEncoder: sampleRate=$outSampleRate, channels=$outChannelCount, bitrate=${targetBitrateKbps}kbps"
                )
            }

            while (!isDecoderEOS) {
                currentCoroutineContext().ensureActive()
                var madeProgress = false

                // 1) Extractor -> Decoder Input
                if (!isExtractorEOS) {
                    val inIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        madeProgress = true
                        val inputBuffer = decoder.getInputBuffer(inIndex)
                        if (inputBuffer != null) {
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(
                                    inIndex, 0, 0, 0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                isExtractorEOS = true
                            } else {
                                val sampleTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                                decoder.queueInputBuffer(
                                    inIndex, 0, sampleSize, sampleTimeUs, 0
                                )
                                extractor.advance()

                                if (durationUs > 0L && onProgress != null) {
                                    val progress = (sampleTimeUs.toDouble() / durationUs.toDouble())
                                        .toFloat()
                                        .coerceIn(0f, 0.95f)
                                    if (lastReportedProgress < 0f || (progress - lastReportedProgress) >= 0.005f) {
                                        lastReportedProgress = progress
                                        onProgress.invoke(progress)
                                    }
                                }
                            }
                        } else {
                            decoder.queueInputBuffer(inIndex, 0, 0, 0L, 0)
                        }
                    }
                }

                // 2) Decoder Output -> LameEncoder -> BufferedOutputStream
                val outIndex = decoder.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        madeProgress = true
                        ensureLameEncoderForFormat(decoder.outputFormat)
                    }
                    outIndex >= 0 -> {
                        madeProgress = true
                        if (lameEncoder == null) {
                            ensureLameEncoderForFormat(decoder.outputFormat)
                        }
                        val encoder = lameEncoder
                        val outputBuffer = decoder.getOutputBuffer(outIndex)
                        if (encoder != null && outputBuffer != null && bufferInfo.size > 0) {
                            val frameSize = bufferInfo.size
                            if (pcmBuffer.size < frameSize) {
                                pcmBuffer = ByteArray(frameSize)
                            }
                            val neededMp3Size = maxOf(IO_BUFFER_SIZE, frameSize * 2)
                            if (mp3Buffer.size < neededMp3Size) {
                                mp3Buffer = ByteArray(neededMp3Size)
                            }

                            outputBuffer.position(bufferInfo.offset)
                            outputBuffer.limit(bufferInfo.offset + frameSize)
                            outputBuffer.get(pcmBuffer, 0, frameSize)

                            val encodedBytes = encoder.encodeBuffer(
                                pcmBuffer, 0, frameSize, mp3Buffer
                            )
                            if (encodedBytes > 0) {
                                bos.write(mp3Buffer, 0, encodedBytes)
                                hasWrittenAudio = true
                            }
                        }

                        decoder.releaseOutputBuffer(outIndex, false)

                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            isDecoderEOS = true
                        }
                    }
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        // no output ready yet
                    }
                }

                if (madeProgress) {
                    idleIterations = 0
                } else {
                    idleIterations++
                    if (idleIterations >= MAX_IDLE_ITERATIONS) {
                        Log.e(TAG, "MP3 conversion stalled (no codec progress after $idleIterations iterations)")
                        outputMp3.delete()
                        return@withContext false
                    }
                }
            }

            currentCoroutineContext().ensureActive()

            // 인코딩 마무리 Flush
            lameEncoder?.let { encoder ->
                val finishBytes = encoder.encodeFinish(mp3Buffer)
                if (finishBytes > 0) {
                    bos.write(mp3Buffer, 0, finishBytes)
                    hasWrittenAudio = true
                }
            }
            bos.flush()

            if (!hasWrittenAudio || !outputMp3.exists() || outputMp3.length() <= 0L) {
                Log.e(TAG, "MP3 conversion produced no audio output: ${outputMp3.absolutePath}")
                outputMp3.delete()
                return@withContext false
            }

            onProgress?.invoke(1.0f)
            Log.d(
                TAG,
                "MP3 conversion completed successfully: ${outputMp3.absolutePath} (${outputMp3.length()} bytes)"
            )
            true
        } catch (ce: CancellationException) {
            Log.w(TAG, "MP3 conversion cancelled; preserving input M4A and removing partial output")
            try {
                bos?.close()
                bos = null
            } catch (_: Exception) {}
            outputMp3.delete()
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Failed to convert M4A to MP3", e)
            try {
                bos?.close()
                bos = null
            } catch (_: Exception) {}
            outputMp3.delete()
            false
        } finally {
            try {
                bos?.close()
            } catch (_: Exception) {}
            try {
                lameEncoder?.close()
            } catch (_: Exception) {}
            try {
                decoder?.stop()
            } catch (_: Exception) {}
            try {
                decoder?.release()
            } catch (_: Exception) {}
            try {
                extractor?.release()
            } catch (_: Exception) {}
        }
    }
}
