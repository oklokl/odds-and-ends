package com.krdonon.microphone.utils

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

data class AudioValidationResult(
    val isValid: Boolean,
    val durationMs: Long,
    val hasAudioTrack: Boolean,
    val sampleReadable: Boolean,
    val errorMessage: String? = null
)

object AudioValidationHelper {

    private const val TAG = "AudioValidationHelper"
    private const val SAMPLE_PROBE_BUFFER_SIZE = 64 * 1024

    fun validateAudioFile(file: File): AudioValidationResult {
        if (!file.exists()) {
            return AudioValidationResult(
                isValid = false,
                durationMs = 0L,
                hasAudioTrack = false,
                sampleReadable = false,
                errorMessage = "파일이 존재하지 않습니다."
            )
        }
        if (file.length() <= 0L) {
            return AudioValidationResult(
                isValid = false,
                durationMs = 0L,
                hasAudioTrack = false,
                sampleReadable = false,
                errorMessage = "파일 크기가 0바이트입니다."
            )
        }

        if (file.extension.equals("wav", ignoreCase = true)) {
            return validateWavFile(file)
        }

        var extractor: MediaExtractor? = null
        var retriever: MediaMetadataRetriever? = null
        var hasAudioTrack = false
        var extractorDurationMs = 0L
        var sampleReadable = false

        try {
            extractor = MediaExtractor().apply {
                setDataSource(file.absolutePath)
            }
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    hasAudioTrack = true
                    if (format.containsKey(MediaFormat.KEY_DURATION)) {
                        extractorDurationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    extractor.selectTrack(i)
                    val probeBuffer = ByteBuffer.allocate(SAMPLE_PROBE_BUFFER_SIZE)
                    val read = extractor.readSampleData(probeBuffer, 0)
                    sampleReadable = read > 0
                    break
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "MediaExtractor validation failed for ${file.name}: ${e.message}")
        } finally {
            try {
                extractor?.release()
            } catch (_: Exception) {}
        }

        var retrieverDurationMs = 0L
        var retrieverHasAudio = false
        try {
            retriever = MediaMetadataRetriever().apply {
                setDataSource(file.absolutePath)
            }
            val hasAudioFlag = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
            retrieverHasAudio = hasAudioFlag.equals("yes", ignoreCase = true) || hasAudioTrack
            retrieverDurationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            Log.w(TAG, "MediaMetadataRetriever validation failed for ${file.name}: ${e.message}")
        } finally {
            try {
                retriever?.release()
            } catch (_: Exception) {}
        }

        val durationMs = maxOf(retrieverDurationMs, extractorDurationMs)
        val isValid = hasAudioTrack && retrieverHasAudio && sampleReadable && durationMs > 0L

        val errorMsg = when {
            !hasAudioTrack -> "유효한 오디오 트랙을 찾을 수 없습니다."
            !sampleReadable -> "오디오 샘플을 읽을 수 없습니다."
            durationMs <= 0L -> "재생 시간을 확인할 수 없습니다."
            else -> null
        }

        return AudioValidationResult(
            isValid = isValid,
            durationMs = durationMs,
            hasAudioTrack = hasAudioTrack,
            sampleReadable = sampleReadable,
            errorMessage = errorMsg
        )
    }

    private fun validateWavFile(file: File): AudioValidationResult {
        val fileLen = file.length()
        if (fileLen <= 44L) {
            return AudioValidationResult(
                isValid = false,
                durationMs = 0L,
                hasAudioTrack = false,
                sampleReadable = false,
                errorMessage = "WAV 오디오 데이터가 비어 있습니다."
            )
        }

        return try {
            RandomAccessFile(file, "r").use { raf ->
                val riffHeader = ByteArray(12)
                raf.readFully(riffHeader)
                val riffId = String(riffHeader, 0, 4, Charsets.US_ASCII)
                val waveId = String(riffHeader, 8, 4, Charsets.US_ASCII)
                if (riffId != "RIFF" || waveId != "WAVE") {
                    return AudioValidationResult(
                        isValid = false,
                        durationMs = 0L,
                        hasAudioTrack = false,
                        sampleReadable = false,
                        errorMessage = "유효한 WAV(RIFF/WAVE) 헤더가 아닙니다."
                    )
                }

                var audioFormat = -1
                var channels = 0
                var sampleRate = 0
                var byteRate = 0
                var bitsPerSample = 0
                var foundFmt = false
                var foundData = false
                var dataSize = 0L
                var dataOffset = 0L

                val chunkHeader = ByteArray(8)
                while (raf.filePointer + 8 <= fileLen) {
                    raf.readFully(chunkHeader)
                    val chunkId = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                    val chunkSize = ByteBuffer.wrap(chunkHeader, 4, 4)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .int.toLong() and 0xFFFFFFFFL

                    if (chunkId == "fmt ") {
                        if (chunkSize < 16 || raf.filePointer + 16 > fileLen) break
                        val fmtBytes = ByteArray(16)
                        raf.readFully(fmtBytes)
                        val bb = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = bb.short.toInt() and 0xFFFF
                        channels = bb.short.toInt() and 0xFFFF
                        sampleRate = bb.int
                        byteRate = bb.int
                        bb.short // blockAlign
                        bitsPerSample = bb.short.toInt() and 0xFFFF
                        foundFmt = true
                        val extraFmt = (chunkSize - 16L).coerceAtLeast(0L)
                        if (extraFmt > 0L) {
                            raf.seek((raf.filePointer + extraFmt).coerceAtMost(fileLen))
                        }
                    } else if (chunkId == "data") {
                        foundData = true
                        dataOffset = raf.filePointer
                        val availableBytes = (fileLen - dataOffset).coerceAtLeast(0L)
                        dataSize = if (chunkSize > 0L) minOf(chunkSize, availableBytes) else availableBytes
                        break
                    } else {
                        val skip = chunkSize + (chunkSize and 1L)
                        raf.seek((raf.filePointer + skip).coerceAtMost(fileLen))
                    }
                }

                val effectiveByteRate = if (byteRate > 0) {
                    byteRate
                } else if (sampleRate > 0 && channels > 0 && bitsPerSample > 0) {
                    sampleRate * channels * (bitsPerSample / 8)
                } else {
                    0
                }

                val hasValidFmt = foundFmt && audioFormat == 1 && channels in 1..2 && sampleRate > 0 && effectiveByteRate > 0
                val readableSample = foundData && dataSize > 0L && (dataOffset + dataSize <= fileLen)
                val durationMs = if (hasValidFmt && readableSample) {
                    ((dataSize * 1000L) / effectiveByteRate.toLong()).coerceAtLeast(1L)
                } else {
                    0L
                }

                val isValid = hasValidFmt && readableSample && durationMs > 0L
                val errorMsg = when {
                    !hasValidFmt -> "유효한 PCM WAV 형식 정보를 찾을 수 없습니다."
                    !readableSample -> "WAV 오디오 샘플을 읽을 수 없습니다."
                    durationMs <= 0L -> "WAV 재생 시간을 확인할 수 없습니다."
                    else -> null
                }

                AudioValidationResult(
                    isValid = isValid,
                    durationMs = durationMs,
                    hasAudioTrack = hasValidFmt,
                    sampleReadable = readableSample,
                    errorMessage = errorMsg
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "WAV validation failed for ${file.name}: ${e.message}")
            AudioValidationResult(
                isValid = false,
                durationMs = 0L,
                hasAudioTrack = false,
                sampleReadable = false,
                errorMessage = "WAV 파일 검증 실패"
            )
        }
    }

    /**
     * 비정상 종료 등으로 인해 표준 44바이트 WAV 헤더의 크기 필드(RIFF/data)가 0으로 남아있는 경우
     * 실제 파일 크기에 맞춰 안전하게 헤더를 복구한다.
     */
    fun repairInterruptedWavHeaderIfNeeded(file: File): Boolean {
        if (!file.exists() || !file.extension.equals("wav", ignoreCase = true)) return false
        val fileLen = file.length()
        if (fileLen <= 44L) return false

        return try {
            RandomAccessFile(file, "rw").use { raf ->
                val header = ByteArray(44)
                raf.readFully(header)
                val riff = String(header, 0, 4, Charsets.US_ASCII)
                val wave = String(header, 8, 4, Charsets.US_ASCII)
                val fmt = String(header, 12, 4, Charsets.US_ASCII)
                val data = String(header, 36, 4, Charsets.US_ASCII)
                if (riff != "RIFF" || wave != "WAVE" || fmt != "fmt " || data != "data") {
                    return false
                }

                val currentRiffSize = ByteBuffer.wrap(header, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val currentDataSize = ByteBuffer.wrap(header, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val expectedDataSize = (fileLen - 44L).coerceAtMost(0xFFFFFFFFL - 36L)
                val expectedRiffSize = expectedDataSize + 36L

                if (currentDataSize == expectedDataSize && currentRiffSize == expectedRiffSize) {
                    return false
                }

                val sizeBuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                raf.seek(4L)
                sizeBuf.clear()
                sizeBuf.putInt(expectedRiffSize.toInt())
                raf.write(sizeBuf.array())

                raf.seek(40L)
                sizeBuf.clear()
                sizeBuf.putInt(expectedDataSize.toInt())
                raf.write(sizeBuf.array())
                true
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to repair WAV header for ${file.name}", e)
            false
        }
    }

    fun isDurationWithinTolerance(expectedMs: Long, actualMs: Long): Boolean {
        if (actualMs <= 0L) return false
        if (expectedMs <= 0L) return true
        val toleranceMs = maxOf(3_000L, (expectedMs * 0.05).toLong())
        return abs(actualMs - expectedMs) <= toleranceMs
    }

    fun extractDurationMs(file: File): Long {
        if (!file.exists() || file.length() <= 0L) return 0L
        var retriever: MediaMetadataRetriever? = null
        val retrieverDuration = try {
            retriever = MediaMetadataRetriever().apply {
                setDataSource(file.absolutePath)
            }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try {
                retriever?.release()
            } catch (_: Exception) {}
        }
        if (retrieverDuration > 0L) return retrieverDuration
        if (file.extension.equals("wav", ignoreCase = true)) {
            return validateWavFile(file).durationMs
        }
        return 0L
    }
}
