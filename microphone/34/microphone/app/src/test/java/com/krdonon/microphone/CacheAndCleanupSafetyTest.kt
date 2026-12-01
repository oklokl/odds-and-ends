package com.krdonon.microphone

import android.os.BatteryManager
import com.krdonon.microphone.data.model.AppSettings
import com.krdonon.microphone.data.model.AudioFormat
import com.krdonon.microphone.data.model.RecordingFile
import com.krdonon.microphone.utils.AudioValidationHelper
import com.krdonon.microphone.utils.BatteryProtectionPolicy
import com.krdonon.microphone.utils.CleanupSizeComparison
import com.krdonon.microphone.utils.CleanupSizeUnit
import com.krdonon.microphone.utils.PendingRecordingManager
import com.krdonon.microphone.utils.RecordingCleanupFilter
import com.krdonon.microphone.utils.RecordingCleanupHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CacheAndCleanupSafetyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun writeWavFile(
        file: File,
        sampleRate: Int = 48_000,
        channels: Int = 1,
        durationMs: Long = 2_000L,
        finalizeHeader: Boolean = true
    ) {
        val bytesPerSample = 2
        val dataBytes = (sampleRate * channels * bytesPerSample * durationMs / 1000L).toInt()
        val byteRate = sampleRate * channels * bytesPerSample
        val blockAlign = channels * bytesPerSample
        val dataSizeField = if (finalizeHeader) dataBytes else 0
        val riffSizeField = if (finalizeHeader) dataBytes + 36 else 0

        RandomAccessFile(file, "rw").use { raf ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(riffSizeField)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16)
                putShort(1.toShort())
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(byteRate)
                putShort(blockAlign.toShort())
                putShort(16.toShort())
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(dataSizeField)
            }.array()
            raf.write(header)
            raf.write(ByteArray(dataBytes))
        }
    }

    @Test
    fun appSettings_defaultsIncludeAutoCleanOnIdleTrueAutoSaveLowBatteryTrueAndWavExtension() {
        val defaults = AppSettings()
        assertTrue(defaults.autoCleanCacheOnIdle)
        assertTrue(defaults.autoSaveOnLowBattery)
        assertEquals("wav", AudioFormat.WAV.extension)
    }

    @Test
    fun batteryProtectionPolicy_triggersAtFivePercentOnlyWhenUnpluggedAndEnabled() {
        assertEquals(5, BatteryProtectionPolicy.LOW_BATTERY_AUTO_SAVE_THRESHOLD_PERCENT)
        assertEquals(5, BatteryProtectionPolicy.calculateBatteryPercent(5, 100))
        assertFalse(BatteryProtectionPolicy.isChargingStatus(BatteryManager.BATTERY_STATUS_DISCHARGING))
        assertTrue(BatteryProtectionPolicy.isChargingStatus(BatteryManager.BATTERY_STATUS_CHARGING))

        // Normal start > 5%, drops to 5% while unplugged & enabled -> triggers
        assertTrue(
            BatteryProtectionPolicy.shouldTriggerLowBatteryAutoSave(
                batteryPercent = 5,
                isCharging = false,
                autoSaveEnabled = true,
                startedAtOrBelowThreshold = false
            )
        )
        // At 6% -> does not trigger
        assertFalse(
            BatteryProtectionPolicy.shouldTriggerLowBatteryAutoSave(
                batteryPercent = 6,
                isCharging = false,
                autoSaveEnabled = true,
                startedAtOrBelowThreshold = false
            )
        )
        // Charging at 5% -> does not trigger
        assertFalse(
            BatteryProtectionPolicy.shouldTriggerLowBatteryAutoSave(
                batteryPercent = 5,
                isCharging = true,
                autoSaveEnabled = true,
                startedAtOrBelowThreshold = false
            )
        )
        // Feature disabled -> does not trigger
        assertFalse(
            BatteryProtectionPolicy.shouldTriggerLowBatteryAutoSave(
                batteryPercent = 3,
                isCharging = false,
                autoSaveEnabled = false,
                startedAtOrBelowThreshold = false
            )
        )
        // Started already <= 5% -> waits until <= 2%
        assertFalse(
            BatteryProtectionPolicy.shouldTriggerLowBatteryAutoSave(
                batteryPercent = 4,
                isCharging = false,
                autoSaveEnabled = true,
                startedAtOrBelowThreshold = true
            )
        )
        assertTrue(
            BatteryProtectionPolicy.shouldTriggerLowBatteryAutoSave(
                batteryPercent = 2,
                isCharging = false,
                autoSaveEnabled = true,
                startedAtOrBelowThreshold = true
            )
        )

        // Emergency save uses instant native format (M4A for MP3/M4A, WAV for WAV)
        assertEquals(AudioFormat.M4A, BatteryProtectionPolicy.resolveEmergencySaveFormat(AudioFormat.MP3, "m4a"))
        assertEquals(AudioFormat.M4A, BatteryProtectionPolicy.resolveEmergencySaveFormat(AudioFormat.M4A, "m4a"))
        assertEquals(AudioFormat.WAV, BatteryProtectionPolicy.resolveEmergencySaveFormat(AudioFormat.WAV, "wav"))
    }

    @Test
    fun wavValidation_validatesAndRepairsInterruptedWavHeader() {
        val wavFile = File(tempFolder.newFolder("wav_test"), "sample.wav")
        writeWavFile(wavFile, sampleRate = 48_000, channels = 2, durationMs = 2_500L, finalizeHeader = true)

        val validResult = AudioValidationHelper.validateAudioFile(wavFile)
        assertTrue(validResult.isValid)
        assertTrue(validResult.hasAudioTrack)
        assertTrue(validResult.sampleReadable)
        assertEquals(2_500L, validResult.durationMs)

        // Simulate crash before header update (sizes left as 0)
        val interruptedWav = File(wavFile.parentFile, "interrupted.wav")
        writeWavFile(interruptedWav, sampleRate = 48_000, channels = 1, durationMs = 1_500L, finalizeHeader = false)
        assertTrue(AudioValidationHelper.repairInterruptedWavHeaderIfNeeded(interruptedWav))

        val repairedResult = AudioValidationHelper.validateAudioFile(interruptedWav)
        assertTrue(repairedResult.isValid)
        assertEquals(1_500L, repairedResult.durationMs)

        // Non-WAV bytes must be rejected
        val invalidWav = File(wavFile.parentFile, "corrupt.wav").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10))
        }
        assertFalse(AudioValidationHelper.validateAudioFile(invalidWav).isValid)
    }

    @Test
    fun discoverPartFiles_supportsWavSplitParts() {
        val dir = tempFolder.newFolder("wav_splits")
        val p1 = File(dir, "temp_recording_500.wav").apply { writeBytes(byteArrayOf(1)) }
        val p2 = File(dir, "temp_recording_500_2.wav").apply { writeBytes(byteArrayOf(2)) }
        val p10 = File(dir, "temp_recording_500_10.wav").apply { writeBytes(byteArrayOf(10)) }

        val discovered = PendingRecordingManager.discoverPartFilesForBase(p1)
        assertEquals(listOf(1, 2, 10), discovered.map { it.first })
        assertEquals(listOf(p1, p2, p10), discovered.map { it.second })
    }

    @Test
    fun recordingCleanupHelper_filtersByCustomSizeLargeOldAndDuration() {
        val now = 1_700_000_000_000L
        val oneMonthAgoPlus = now - RecordingCleanupHelper.ONE_MONTH_AGE_MS - 1_000L
        val recent = now - 60_000L

        val smallShortRecent = RecordingFile(
            id = "small",
            fileName = "small.m4a",
            filePath = "/tmp/small.m4a",
            duration = 5L * 60L * 1000L,
            fileSize = 10L * 1024L * 1024L,
            dateCreated = recent
        )
        val mediumOld = RecordingFile(
            id = "old",
            fileName = "old.mp3",
            filePath = "/tmp/old.mp3",
            duration = 25L * 60L * 1000L,
            fileSize = 600L * 1024L * 1024L,
            dateCreated = oneMonthAgoPlus
        )
        val hugeRecent = RecordingFile(
            id = "huge",
            fileName = "huge.wav",
            filePath = "/tmp/huge.wav",
            duration = 120L * 60L * 1000L,
            fileSize = 2_500L * 1024L * 1024L,
            dateCreated = recent
        )
        val all = listOf(smallShortRecent, mediumOld, hugeRecent)

        // Custom size >= 500 MB
        val bytes500Mb = RecordingCleanupHelper.parseSizeInputToBytes("500", CleanupSizeUnit.MB)!!
        val customMatched = RecordingCleanupHelper.filterRecordings(
            all,
            RecordingCleanupFilter.CustomSize(bytes500Mb, CleanupSizeComparison.AT_LEAST, "500 MB 이상"),
            now
        )
        assertEquals(listOf("huge", "old"), customMatched.map { it.id })

        // Large >= 2 GB
        val largeMatched = RecordingCleanupHelper.filterRecordings(all, RecordingCleanupFilter.LargeFiles2Gb, now)
        assertEquals(listOf("huge"), largeMatched.map { it.id })

        // Old >= 1 month
        val oldMatched = RecordingCleanupHelper.filterRecordings(all, RecordingCleanupFilter.OldFilesOneMonth, now)
        assertEquals(listOf("old"), oldMatched.map { it.id })

        // Default short duration <= 10 min
        val short10 = RecordingCleanupHelper.filterRecordings(all, RecordingCleanupFilter.ShortDuration(10), now)
        assertEquals(listOf("small"), short10.map { it.id })

        // Custom dial duration <= 60 min
        val short60 = RecordingCleanupHelper.filterRecordings(all, RecordingCleanupFilter.ShortDuration(60), now)
        assertEquals(listOf("small", "old"), short60.map { it.id })

        assertNull(RecordingCleanupHelper.parseSizeInputToBytes("abc", CleanupSizeUnit.MB))
        assertNull(RecordingCleanupHelper.parseSizeInputToBytes("-10", CleanupSizeUnit.GB))
        assertEquals("10분", RecordingCleanupHelper.formatMinutesLabel(10))
        assertEquals("1시간", RecordingCleanupHelper.formatMinutesLabel(60))
        assertEquals("24시간", RecordingCleanupHelper.formatMinutesLabel(1440))
    }
}
