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

data class WavHeaderInfo(
    val audioFormat: Int,
    val channels: Int,
    val sampleRate: Int,
    val byteRate: Int,
    val blockAlign: Int,
    val bitsPerSample: Int,
    val riffSize: Long,
    val dataSize: Long,
    val dataOffset: Long,
    val dataSizeFieldOffset: Long
) {
    val isIeeeFloat: Boolean
        get() = audioFormat == 3
}

object AudioValidationHelper {

    private const val TAG = "AudioValidationHelper"
    private const val SAMPLE_PROBE_BUFFER_SIZE = 64 * 1024
    private const val WAVE_FORMAT_PCM = 1
    private const val WAVE_FORMAT_IEEE_FLOAT = 3
    private const val WAVE_FORMAT_EXTENSIBLE = 0xFFFE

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

    fun parseWavHeader(file: File): WavHeaderInfo? {
        if (!file.exists()) return null
        val fileLen = file.length()
        if (fileLen <= 44L) return null

        return try {
            RandomAccessFile(file, "r").use { raf ->
                val riffHeader = ByteArray(12)
                raf.readFully(riffHeader)
                val riffId = String(riffHeader, 0, 4, Charsets.US_ASCII)
                val waveId = String(riffHeader, 8, 4, Charsets.US_ASCII)
                if (riffId != "RIFF" || waveId != "WAVE") return null

                val riffSize = ByteBuffer.wrap(riffHeader, 4, 4)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .int.toLong() and 0xFFFFFFFFL

                var audioFormat = -1
                var channels = 0
                var sampleRate = 0
                var byteRate = 0
                var blockAlign = 0
                var bitsPerSample = 0
                var foundFmt = false
                var foundData = false
                var dataSize = 0L
                var dataOffset = 0L
                var dataSizeFieldOffset = -1L

                val chunkHeader = ByteArray(8)
                while (raf.filePointer + 8L <= fileLen) {
                    raf.readFully(chunkHeader)
                    val chunkId = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                    val chunkSize = ByteBuffer.wrap(chunkHeader, 4, 4)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .int.toLong() and 0xFFFFFFFFL

                    if (chunkId == "fmt ") {
                        if (chunkSize < 16L || raf.filePointer + 16L > fileLen) break
                        val fmtBytes = ByteArray(16)
                        raf.readFully(fmtBytes)
                        val bb = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = bb.short.toInt() and 0xFFFF
                        channels = bb.short.toInt() and 0xFFFF
                        sampleRate = bb.int
                        byteRate = bb.int
                        blockAlign = bb.short.toInt() and 0xFFFF
                        bitsPerSample = bb.short.toInt() and 0xFFFF

                        val extraFmt = (chunkSize - 16L).coerceAtLeast(0L)
                        if (audioFormat == WAVE_FORMAT_EXTENSIBLE && extraFmt >= 24L && raf.filePointer + 24L <= fileLen) {
                            val extBytes = ByteArray(24)
                            raf.readFully(extBytes)
                            // SubFormat GUID first 2 bytes (offset 8..9 in extensible extension)
                            val subFormat = ByteBuffer.wrap(extBytes, 8, 2)
                                .order(ByteOrder.LITTLE_ENDIAN)
                                .short.toInt() and 0xFFFF
                            if (subFormat == WAVE_FORMAT_PCM || subFormat == WAVE_FORMAT_IEEE_FLOAT) {
                                audioFormat = subFormat
                            }
                            val remainingExtra = (extraFmt - 24L).coerceAtLeast(0L)
                            if (remainingExtra > 0L) {
                                raf.seek((raf.filePointer + remainingExtra).coerceAtMost(fileLen))
                            }
                        } else if (extraFmt > 0L) {
                            raf.seek((raf.filePointer + extraFmt).coerceAtMost(fileLen))
                        }
                        foundFmt = true
                    } else if (chunkId == "data") {
                        foundData = true
                        dataSizeFieldOffset = raf.filePointer - 4L
                        dataOffset = raf.filePointer
                        val availableBytes = (fileLen - dataOffset).coerceAtLeast(0L)
                        dataSize = if (chunkSize > 0L) minOf(chunkSize, availableBytes) else availableBytes
                        break
                    } else {
                        val skip = chunkSize + (chunkSize and 1L)
                        raf.seek((raf.filePointer + skip).coerceAtMost(fileLen))
                    }
                }

                if (!foundFmt || !foundData) return null
                WavHeaderInfo(
                    audioFormat = audioFormat,
                    channels = channels,
                    sampleRate = sampleRate,
                    byteRate = byteRate,
                    blockAlign = blockAlign,
                    bitsPerSample = bitsPerSample,
                    riffSize = riffSize,
                    dataSize = dataSize,
                    dataOffset = dataOffset,
                    dataSizeFieldOffset = dataSizeFieldOffset
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse WAV header for ${file.name}: ${e.message}")
            null
        }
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

        val info = parseWavHeader(file)
            ?: return AudioValidationResult(
                isValid = false,
                durationMs = 0L,
                hasAudioTrack = false,
                sampleReadable = false,
                errorMessage = "유효한 WAV(RIFF/WAVE) 헤더가 아닙니다."
            )

        val validBitDepthForFormat = when (info.audioFormat) {
            WAVE_FORMAT_PCM -> info.bitsPerSample in setOf(8, 16, 24, 32)
            WAVE_FORMAT_IEEE_FLOAT -> info.bitsPerSample == 32
            else -> false
        }

        val expectedBlockAlign = if (info.channels > 0 && info.bitsPerSample > 0) {
            info.channels * (info.bitsPerSample / 8)
        } else 0
        val effectiveBlockAlign = if (info.blockAlign > 0) info.blockAlign else expectedBlockAlign

        val effectiveByteRate = if (info.byteRate > 0) {
            info.byteRate.toLong()
        } else if (info.sampleRate > 0 && effectiveBlockAlign > 0) {
            info.sampleRate.toLong() * effectiveBlockAlign.toLong()
        } else {
            0L
        }

        val hasValidFmt = validBitDepthForFormat &&
            info.channels in 1..8 &&
            info.sampleRate > 0 &&
            effectiveBlockAlign > 0 &&
            effectiveByteRate > 0L

        val readableSample = info.dataSize >= effectiveBlockAlign.toLong() &&
            (info.dataOffset + info.dataSize <= fileLen)

        val durationMs = if (hasValidFmt && readableSample) {
            ((info.dataSize * 1000L) / effectiveByteRate).coerceAtLeast(1L)
        } else {
            0L
        }

        val isValid = hasValidFmt && readableSample && durationMs > 0L
        val errorMsg = when {
            !hasValidFmt -> "유효한 PCM/Float WAV 형식 정보를 찾을 수 없습니다."
            !readableSample -> "WAV 오디오 샘플을 읽을 수 없습니다."
            durationMs <= 0L -> "WAV 재생 시간을 확인할 수 없습니다."
            else -> null
        }

        return AudioValidationResult(
            isValid = isValid,
            durationMs = durationMs,
            hasAudioTrack = hasValidFmt,
            sampleReadable = readableSample,
            errorMessage = errorMsg
        )
    }

    /**
     * 비정상 종료 등으로 인해 WAV 헤더의 크기 필드(RIFF/data)가 0 또는 불일치 상태로 남아있는 경우
     * 실제 파일 크기와 Block Align에 맞춰 안전하게 헤더를 복구한다.
     */
    fun repairInterruptedWavHeaderIfNeeded(file: File): Boolean {
        if (!file.exists() || !file.extension.equals("wav", ignoreCase = true)) return false
        val fileLen = file.length()
        if (fileLen <= 44L) return false

        val parsed = parseWavHeader(file) ?: return false
        if (parsed.dataSizeFieldOffset < 0L || parsed.dataOffset >= fileLen) return false

        return try {
            RandomAccessFile(file, "rw").use { raf ->
                val rawAvailable = (fileLen - parsed.dataOffset).coerceAtLeast(0L)
                val maxAllowedData = (0xFFFFFFFFL - (parsed.dataOffset - 8L)).coerceAtLeast(0L)
                val clampedAvailable = rawAvailable.coerceAtMost(maxAllowedData)
                val frameBytes = parsed.blockAlign.takeIf { it > 0 }?.toLong() ?: 1L
                val expectedDataSize = (clampedAvailable / frameBytes) * frameBytes
                val expectedRiffSize = (parsed.dataOffset - 8L) + expectedDataSize

                if (parsed.dataSize == expectedDataSize && parsed.riffSize == expectedRiffSize) {
                    return false
                }

                val sizeBuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                raf.seek(4L)
                sizeBuf.clear()
                sizeBuf.putInt(expectedRiffSize.toInt())
                raf.write(sizeBuf.array())

                raf.seek(parsed.dataSizeFieldOffset)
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
        if (file.extension.equals("wav", ignoreCase = true)) {
            val wavDuration = validateWavFile(file).durationMs
            if (wavDuration > 0L) return wavDuration
        }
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
        return retrieverDuration
    }
}
