package com.krdonon.microphone.utils

import com.krdonon.microphone.data.model.RecordingFile
import java.util.Locale
import kotlin.math.roundToLong

enum class CleanupSizeUnit(val label: String, val multiplierBytes: Long) {
    MB("MB", 1024L * 1024L),
    GB("GB", 1024L * 1024L * 1024L)
}

enum class CleanupSizeComparison(val label: String) {
    AT_LEAST("이상"),
    AT_MOST("이하")
}

sealed class RecordingCleanupFilter {
    data class CustomSize(
        val thresholdBytes: Long,
        val comparison: CleanupSizeComparison,
        val displayLabel: String
    ) : RecordingCleanupFilter()

    data object LargeFiles2Gb : RecordingCleanupFilter()

    data object OldFilesOneMonth : RecordingCleanupFilter()

    data class ShortDuration(
        val maxDurationMinutes: Int
    ) : RecordingCleanupFilter()
}

object RecordingCleanupHelper {

    const val LARGE_FILE_THRESHOLD_BYTES: Long = 2L * 1024L * 1024L * 1024L // 2 GB
    const val ONE_MONTH_AGE_MS: Long = 30L * 24L * 60L * 60L * 1000L // 30일(한 달)
    const val DEFAULT_SHORT_DURATION_MINUTES: Int = 10
    const val MIN_DURATION_MINUTES: Int = 1
    const val MAX_DURATION_MINUTES: Int = 24 * 60 // 24시간

    fun parseSizeInputToBytes(input: String, unit: CleanupSizeUnit): Long? {
        val normalized = input.trim().replace(",", ".")
        if (normalized.isEmpty()) return null
        val value = normalized.toDoubleOrNull() ?: return null
        if (!value.isFinite() || value <= 0.0) return null
        val bytes = (value * unit.multiplierBytes.toDouble()).roundToLong()
        return bytes.takeIf { it > 0L }
    }

    fun filterRecordings(
        recordings: List<RecordingFile>,
        filter: RecordingCleanupFilter,
        nowMs: Long = System.currentTimeMillis()
    ): List<RecordingFile> {
        return when (filter) {
            is RecordingCleanupFilter.CustomSize -> {
                recordings.filter { rec ->
                    when (filter.comparison) {
                        CleanupSizeComparison.AT_LEAST -> rec.fileSize >= filter.thresholdBytes
                        CleanupSizeComparison.AT_MOST -> rec.fileSize <= filter.thresholdBytes
                    }
                }.sortedByDescending { it.fileSize }
            }

            RecordingCleanupFilter.LargeFiles2Gb -> {
                recordings
                    .filter { it.fileSize >= LARGE_FILE_THRESHOLD_BYTES }
                    .sortedByDescending { it.fileSize }
            }

            RecordingCleanupFilter.OldFilesOneMonth -> {
                recordings
                    .filter { (nowMs - it.dateCreated) >= ONE_MONTH_AGE_MS }
                    .sortedBy { it.dateCreated }
            }

            is RecordingCleanupFilter.ShortDuration -> {
                val maxMs = filter.maxDurationMinutes.coerceIn(MIN_DURATION_MINUTES, MAX_DURATION_MINUTES) * 60L * 1000L
                recordings
                    .filter { it.duration <= maxMs }
                    .sortedBy { it.duration }
            }
        }
    }

    fun describeFilter(filter: RecordingCleanupFilter): String {
        return when (filter) {
            is RecordingCleanupFilter.CustomSize -> filter.displayLabel
            RecordingCleanupFilter.LargeFiles2Gb -> "대용량 파일 (2GB 이상)"
            RecordingCleanupFilter.OldFilesOneMonth -> "오래된 파일 (한 달 이상)"
            is RecordingCleanupFilter.ShortDuration -> "${formatMinutesLabel(filter.maxDurationMinutes)} 이하 파일"
        }
    }

    fun formatMinutesLabel(minutes: Int): String {
        val clamped = minutes.coerceIn(MIN_DURATION_MINUTES, MAX_DURATION_MINUTES)
        return when {
            clamped >= 60 && clamped % 60 == 0 -> "${clamped / 60}시간"
            clamped > 60 -> String.format(Locale.KOREAN, "%d시간 %d분", clamped / 60, clamped % 60)
            else -> "${clamped}분"
        }
    }
}
