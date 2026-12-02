package com.krdonon.microphone.utils

import android.os.StatFs
import java.io.File
import java.nio.file.Files
import java.util.Locale

object StorageSpaceHelper {

    const val MIN_START_RECORDING_FREE_BYTES: Long = 100L * 1024L * 1024L      // 100 MiB
    const val LOW_SPACE_WARNING_BYTES: Long = 300L * 1024L * 1024L             // 300 MiB
    const val CRITICAL_SPACE_STOP_BYTES: Long = 100L * 1024L * 1024L           // 100 MiB
    const val MIN_SPLIT_NEXT_PART_FREE_BYTES: Long = 128L * 1024L * 1024L      // 128 MiB
    const val SAVE_SAFETY_MARGIN_BYTES: Long = 32L * 1024L * 1024L             // 32 MiB

    fun getUsableSpaceBytes(path: File?): Long {
        if (path == null) return 0L
        var target: File? = path
        while (target != null && !target.exists()) {
            target = target.parentFile
        }
        val existing = target ?: return 0L
        return try {
            val stat = StatFs(existing.absolutePath)
            stat.availableBytes
        } catch (_: Exception) {
            existing.usableSpace
        }
    }

    fun hasEnoughSpaceToStartRecording(pendingDir: File): Boolean {
        return getUsableSpaceBytes(pendingDir) >= MIN_START_RECORDING_FREE_BYTES
    }

    fun hasEnoughSpaceForNextPart(pendingDir: File): Boolean {
        return getUsableSpaceBytes(pendingDir) >= MIN_SPLIT_NEXT_PART_FREE_BYTES
    }

    fun estimateMp3Bytes(
        durationMs: Long,
        bitrateKbps: Int,
        fallbackSourceBytes: Long
    ): Long {
        if (durationMs > 0L && bitrateKbps > 0) {
            val estimated = ((durationMs.toDouble() / 1000.0) * (bitrateKbps.toDouble() * 1000.0 / 8.0)).toLong()
            if (estimated > 0L) {
                return estimated + (estimated / 10L) // +10% container/tag headroom
            }
        }
        return fallbackSourceBytes.coerceAtLeast(1024L * 1024L)
    }

    fun hasEnoughSpaceForMp3Conversion(
        sourceM4a: File,
        targetDir: File,
        durationMs: Long,
        bitrateKbps: Int
    ): Boolean {
        val estimatedMp3 = estimateMp3Bytes(durationMs, bitrateKbps, sourceM4a.length())
        val required = estimatedMp3 + SAVE_SAFETY_MARGIN_BYTES
        return getUsableSpaceBytes(targetDir) >= required
    }

    fun hasEnoughSpaceForCopy(sourceFile: File, targetDir: File): Boolean {
        val required = sourceFile.length().coerceAtLeast(0L) + SAVE_SAFETY_MARGIN_BYTES
        return getUsableSpaceBytes(targetDir) >= required
    }

    fun areOnSameFileStore(dirA: File, dirB: File): Boolean {
        return try {
            if (!dirA.exists()) dirA.mkdirs()
            if (!dirB.exists()) dirB.mkdirs()
            Files.getFileStore(dirA.toPath()) == Files.getFileStore(dirB.toPath())
        } catch (_: Exception) {
            false
        }
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        val gb = safe / (1024.0 * 1024.0 * 1024.0)
        if (gb >= 1.0) {
            return String.format(Locale.US, "%.2f GB", gb)
        }
        val mb = safe / (1024.0 * 1024.0)
        if (mb >= 1.0) {
            return String.format(Locale.US, "%.1f MB", mb)
        }
        val kb = safe / 1024.0
        return String.format(Locale.US, "%.0f KB", kb)
    }
}
