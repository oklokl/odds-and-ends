package com.krdonon.microphone.utils

import com.krdonon.microphone.data.model.WavBitDepth
import com.krdonon.microphone.data.model.WavSampleRate
import java.util.Locale

data class WavStorageEstimate(
    val sampleRateHz: Int,
    val bitDepth: WavBitDepth,
    val channels: Int,
    val blockAlignBytes: Int,
    val byteRateBytesPerSec: Long,
    val bitrateBps: Long,
    val bytesPerMinute: Long,
    val bytesPerHour: Long,
    val bytesPer24Hours: Long,
    val splitIntervalSeconds: Long,
    val availableSpaceBytes: Long,
    val availableRecordableSeconds: Long
)

object WavSpecCalculator {

    const val WAV_HEADER_SIZE_BYTES = 44L
    const val DEFAULT_MAX_PART_BYTES = 3_700_000_000L

    fun calculate(
        sampleRate: WavSampleRate,
        bitDepth: WavBitDepth,
        channels: Int,
        availableSpaceBytes: Long,
        maxPartBytes: Long = DEFAULT_MAX_PART_BYTES,
        reserveSpaceBytes: Long = StorageSpaceHelper.CRITICAL_SPACE_STOP_BYTES
    ): WavStorageEstimate {
        return calculateRaw(
            sampleRateHz = sampleRate.sampleRateHz,
            bitDepth = bitDepth,
            channels = channels.coerceIn(1, 2),
            availableSpaceBytes = availableSpaceBytes,
            maxPartBytes = maxPartBytes,
            reserveSpaceBytes = reserveSpaceBytes
        )
    }

    fun calculateRaw(
        sampleRateHz: Int,
        bitDepth: WavBitDepth,
        channels: Int,
        availableSpaceBytes: Long,
        maxPartBytes: Long = DEFAULT_MAX_PART_BYTES,
        reserveSpaceBytes: Long = StorageSpaceHelper.CRITICAL_SPACE_STOP_BYTES
    ): WavStorageEstimate {
        val safeChannels = channels.coerceIn(1, 2)
        val safeSampleRate = sampleRateHz.coerceAtLeast(1)
        val bytesPerSample = bitDepth.bytesPerSample
        val blockAlign = safeChannels * bytesPerSample
        val byteRate = safeSampleRate.toLong() * blockAlign.toLong()
        val bitrateBps = byteRate * 8L

        val bytesPerMinute = byteRate * 60L
        val bytesPerHour = byteRate * 3600L
        val bytesPer24Hours = byteRate * 86_400L

        val usableSplitPayload = (maxPartBytes - WAV_HEADER_SIZE_BYTES).coerceAtLeast(0L)
        val splitIntervalSeconds = if (byteRate > 0L) usableSplitPayload / byteRate else 0L

        val safeAvailable = availableSpaceBytes.coerceAtLeast(0L)
        val recordableBytes = (safeAvailable - reserveSpaceBytes.coerceAtLeast(0L)).coerceAtLeast(0L)
        val availableRecordableSeconds = if (byteRate > 0L) recordableBytes / byteRate else 0L

        return WavStorageEstimate(
            sampleRateHz = safeSampleRate,
            bitDepth = bitDepth,
            channels = safeChannels,
            blockAlignBytes = blockAlign,
            byteRateBytesPerSec = byteRate,
            bitrateBps = bitrateBps,
            bytesPerMinute = bytesPerMinute,
            bytesPerHour = bytesPerHour,
            bytesPer24Hours = bytesPer24Hours,
            splitIntervalSeconds = splitIntervalSeconds,
            availableSpaceBytes = safeAvailable,
            availableRecordableSeconds = availableRecordableSeconds
        )
    }

    fun formatBitrate(bitrateBps: Long): String {
        val safe = bitrateBps.coerceAtLeast(0L)
        val kbps = safe / 1000.0
        return if (kbps >= 1000.0) {
            String.format(Locale.US, "%,.0f kbps (%.2f Mbps)", kbps, kbps / 1000.0)
        } else {
            String.format(Locale.US, "%,.0f kbps", kbps)
        }
    }

    fun formatByteSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        val tb = 1024.0 * 1024.0 * 1024.0 * 1024.0
        val gb = 1024.0 * 1024.0 * 1024.0
        val mb = 1024.0 * 1024.0
        val kb = 1024.0
        return when {
            safe >= tb -> String.format(Locale.US, "%.2f TB", safe / tb)
            safe >= gb -> String.format(Locale.US, "%.2f GB", safe / gb)
            safe >= mb -> String.format(Locale.US, "%.1f MB", safe / mb)
            safe >= kb -> String.format(Locale.US, "%.0f KB", safe / kb)
            else -> "$safe B"
        }
    }

    fun formatDurationKorean(totalSeconds: Long): String {
        val safe = totalSeconds.coerceAtLeast(0L)
        if (safe <= 0L) return "0초"

        val days = safe / 86_400L
        val hours = (safe % 86_400L) / 3600L
        val minutes = (safe % 3600L) / 60L
        val seconds = safe % 60L

        return when {
            days > 0L -> if (hours > 0L) "${days}일 ${hours}시간" else "${days}일"
            hours > 0L -> if (minutes > 0L) "${hours}시간 ${minutes}분" else "${hours}시간"
            minutes > 0L -> if (seconds > 0L && minutes < 10L) "${minutes}분 ${seconds}초" else "${minutes}분"
            else -> "${seconds}초"
        }
    }
}
