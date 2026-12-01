package com.krdonon.microphone

import com.krdonon.microphone.data.model.RecordingFile
import com.krdonon.microphone.service.RecordingService
import com.krdonon.microphone.service.RecordingStateManager
import com.krdonon.microphone.service.RecordingWakeLockController
import com.krdonon.microphone.utils.AudioRecorder
import com.krdonon.microphone.utils.AudioValidationHelper
import com.krdonon.microphone.utils.PendingRecordingManager
import com.krdonon.microphone.utils.SplitRecordingTracker
import com.krdonon.microphone.utils.StorageSpaceHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LongDurationRecordingSafetyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun maxPartFileSizeRemainsThreePointSevenGigabytes() {
        assertEquals(3_700_000_000L, AudioRecorder.MAX_PART_FILE_SIZE_BYTES)
    }

    @Test
    fun splitTracker_supportsMultipleConsecutiveSplitsInNumericOrder() {
        val dir = tempFolder.newFolder("pending")
        val baseFile = File(dir, "temp_recording_1000.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val tracker = SplitRecordingTracker(baseFile)

        assertEquals(1, tracker.currentPartIndex())

        // Simulate 11 consecutive splits (parts 2..12)
        for (expectedIndex in 2..12) {
            val prepared = tracker.prepareNextPartFile()
            assertNotNull("Expected part $expectedIndex to be prepared", prepared)
            assertEquals(expectedIndex, prepared!!.first)
            assertEquals("temp_recording_1000_${expectedIndex}.m4a", prepared.second.name)

            // Duplicate APPROACHING before NEXT_OUTPUT_FILE_STARTED must not create another file
            assertNull(tracker.prepareNextPartFile())

            // Simulate MediaRecorder switching and writing bytes
            prepared.second.writeBytes(byteArrayOf(expectedIndex.toByte()))
            val started = tracker.onNextOutputFileStarted()
            assertNotNull(started)
            assertEquals(expectedIndex, started!!.first)
            assertEquals(expectedIndex, tracker.currentPartIndex())
        }

        val recorded = tracker.getRecordedPartFiles()
        assertEquals(12, recorded.size)
        assertEquals(
            (1..12).map { idx ->
                if (idx == 1) "temp_recording_1000.m4a" else "temp_recording_1000_${idx}.m4a"
            },
            recorded.map { it.name }
        )
    }

    @Test
    fun splitTracker_cleanupRemovesOnlyUnusedEmptyPendingFileAndKeepsRecordedFiles() {
        val dir = tempFolder.newFolder("pending_cleanup")
        val baseFile = File(dir, "temp_recording_2000.m4a").apply { writeBytes(byteArrayOf(10, 20, 30)) }
        val tracker = SplitRecordingTracker(baseFile)

        // Split 1 -> 2 succeeds
        val part2 = tracker.prepareNextPartFile()!!.second
        part2.writeBytes(byteArrayOf(40, 50))
        tracker.onNextOutputFileStarted()

        // Split 2 -> 3 pre-registered on APPROACHING, creates empty 0-byte file, then recording stops before switch
        val part3 = tracker.prepareNextPartFile()!!.second
        part3.createNewFile()
        assertEquals(0L, part3.length())

        val deleted = tracker.cleanupUnusedEmptyParts()
        assertEquals(listOf(part3.absolutePath), deleted.map { it.absolutePath })
        assertFalse("Unused 0-byte pending part3 should be deleted", part3.exists())
        assertTrue("Part 1 must remain intact", baseFile.exists() && baseFile.length() == 3L)
        assertTrue("Part 2 must remain intact", part2.exists() && part2.length() == 2L)
    }

    @Test
    fun splitTracker_scheduleFailureDoesNotDeleteAlreadyRecordedParts() {
        val dir = tempFolder.newFolder("pending_fail")
        val baseFile = File(dir, "temp_recording_3000.m4a").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val tracker = SplitRecordingTracker(baseFile)

        val part2 = tracker.prepareNextPartFile()!!.second
        part2.createNewFile()
        assertTrue(tracker.onScheduleFailed(part2))
        assertTrue(tracker.isSplitFailed())
        assertFalse(part2.exists())
        assertTrue("Base part 1 must be preserved when split fails", baseFile.exists())
        assertEquals(listOf(baseFile), tracker.getRecordedPartFiles())
    }

    @Test
    fun discoverPartFiles_ordersTenAndElevenAfterNineNumerically() {
        val dir = tempFolder.newFolder("discover")
        val baseFile = File(dir, "temp_recording_999.m4a").apply { writeBytes(byteArrayOf(1)) }
        val p2 = File(dir, "temp_recording_999_2.m4a").apply { writeBytes(byteArrayOf(2)) }
        val p10 = File(dir, "temp_recording_999_10.m4a").apply { writeBytes(byteArrayOf(10)) }
        val p11 = File(dir, "temp_recording_999_11.m4a").apply { writeBytes(byteArrayOf(11)) }
        // Unrelated file with non-numeric suffix must be ignored
        File(dir, "temp_recording_999_backup.m4a").apply { writeBytes(byteArrayOf(99)) }

        val discovered = PendingRecordingManager.discoverPartFilesForBase(baseFile)
        assertEquals(listOf(1, 2, 10, 11), discovered.map { it.first })
        assertEquals(listOf(baseFile, p2, p10, p11), discovered.map { it.second })
    }

    @Test
    fun storageEstimate_handles48HoursWithoutIntOverflow() {
        val duration48HoursMs = 48L * 3600L * 1000L
        val estimated256Kbps = StorageSpaceHelper.estimateMp3Bytes(
            durationMs = duration48HoursMs,
            bitrateKbps = 256,
            fallbackSourceBytes = 100L
        )
        // 48h * 3600s * 32000 bytes/s = 5,529,600,000 bytes (> Int.MAX_VALUE) + 10% headroom
        assertTrue("48h MP3 estimate must exceed 5GB without overflow", estimated256Kbps > 5_500_000_000L)
    }

    @Test
    fun durationTolerance_validatesShortAnd48HourDurations() {
        assertTrue(AudioValidationHelper.isDurationWithinTolerance(10_000L, 10_400L))
        assertFalse(AudioValidationHelper.isDurationWithinTolerance(60_000L, 12_000L))

        val fortyEightHoursMs = 48L * 3600L * 1000L
        assertTrue(AudioValidationHelper.isDurationWithinTolerance(fortyEightHoursMs, fortyEightHoursMs - 5_000L))
        assertFalse(AudioValidationHelper.isDurationWithinTolerance(fortyEightHoursMs, fortyEightHoursMs / 2L))
        assertFalse(AudioValidationHelper.isDurationWithinTolerance(10_000L, 0L))
    }

    @Test
    fun recordingStateManager_errorResetsRecordingAndStoresError() {
        RecordingStateManager.onStart(sessionId = "s1", outputFile = File("dummy.m4a"))
        RecordingStateManager.updateElapsedTime(5_000L)
        assertTrue(RecordingStateManager.isRecording.value)

        RecordingStateManager.onError("디스크 오류", completedSessionId = "s1", completedFile = File("dummy.m4a"))
        assertFalse(RecordingStateManager.isRecording.value)
        assertFalse(RecordingStateManager.isPaused.value)
        assertFalse(RecordingStateManager.isFinalizing.value)
        assertEquals(0L, RecordingStateManager.elapsedTime.value)
        assertEquals("디스크 오류", RecordingStateManager.recordingErrorMessage.value)
        assertEquals("s1", RecordingStateManager.lastCompletedSessionId.value)

        RecordingStateManager.consumeRecordingError()
        RecordingStateManager.clearLastCompletedSession()
        assertNull(RecordingStateManager.recordingErrorMessage.value)
        assertNull(RecordingStateManager.lastCompletedSessionId.value)
    }

    @Test
    fun wakeLockController_acquiresWithBoundedTimeoutAndAlwaysReleases() {
        var held = false
        var acquireCount = 0
        var releaseCount = 0
        val acquiredTimeouts = mutableListOf<Long>()

        val controller = RecordingWakeLockController(
            defaultTimeoutMs = RecordingWakeLockController.STARTUP_WAKE_LOCK_TIMEOUT_MS,
            wakeLockAdapter = object : RecordingWakeLockController.WakeLockAdapter {
                override fun isHeld(): Boolean = held

                override fun acquire(timeoutMs: Long) {
                    held = true
                    acquireCount++
                    acquiredTimeouts.add(timeoutMs)
                }

                override fun release() {
                    held = false
                    releaseCount++
                }
            }
        )

        val result = controller.withWakeLock(RecordingWakeLockController.STARTUP_WAKE_LOCK_TIMEOUT_MS) {
            assertTrue("WakeLock must be held only during transition block", controller.isHeld())
            "started"
        }

        assertEquals("started", result)
        assertFalse("WakeLock must be released immediately after startup completes", controller.isHeld())
        assertEquals(1, acquireCount)
        assertEquals(1, releaseCount)
        assertEquals(listOf(RecordingWakeLockController.STARTUP_WAKE_LOCK_TIMEOUT_MS), acquiredTimeouts)

        var threw = false
        try {
            controller.withWakeLock(RecordingWakeLockController.FINALIZE_WAKE_LOCK_TIMEOUT_MS) {
                assertTrue(controller.isHeld())
                throw IllegalStateException("simulated failure")
            }
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertFalse("WakeLock must still be released when block throws", controller.isHeld())
        assertEquals(2, acquireCount)
        assertEquals(2, releaseCount)
    }

    @Test
    fun wakeLockController_handlesErrorsSafelyAndKeepsTimeoutsWellBelowVitalsThresholds() {
        var errorCallbacks = 0
        val controller = RecordingWakeLockController(
            onError = { _, _ -> errorCallbacks++ },
            wakeLockAdapter = object : RecordingWakeLockController.WakeLockAdapter {
                override fun isHeld(): Boolean = false
                override fun acquire(timeoutMs: Long) {
                    throw RuntimeException("acquire failure")
                }

                override fun release() {
                    throw RuntimeException("release failure")
                }
            }
        )

        assertFalse(controller.acquire(RecordingWakeLockController.RESUME_WAKE_LOCK_TIMEOUT_MS))
        controller.release()
        assertEquals(2, errorCallbacks)

        // Android Vitals Stuck Partial WakeLock threshold = 60 minutes (3,600,000ms)
        assertTrue(RecordingWakeLockController.STARTUP_WAKE_LOCK_TIMEOUT_MS <= 60_000L)
        assertTrue(RecordingWakeLockController.RESUME_WAKE_LOCK_TIMEOUT_MS <= 60_000L)
        assertTrue(RecordingWakeLockController.FINALIZE_WAKE_LOCK_TIMEOUT_MS <= 60_000L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun wakeLockController_rejectsNonPositiveTimeout() {
        val controller = RecordingWakeLockController(
            wakeLockAdapter = object : RecordingWakeLockController.WakeLockAdapter {
                override fun isHeld(): Boolean = false
                override fun acquire(timeoutMs: Long) {}
                override fun release() {}
            }
        )
        controller.acquire(0L)
    }

    @Test
    fun longDurationFormatting_supports3Days7DaysAndOverIntMaxMsWithoutOverflow() {
        val threeDaysMs = 72L * 3600L * 1000L
        val sevenDaysMs = 168L * 3600L * 1000L
        val thirtyDaysMs = 30L * 24L * 3600L * 1000L // 2,592,000,000 ms > Int.MAX_VALUE

        assertEquals("00:00:00", RecordingService.formatElapsedForNotification(-5_000L))
        assertEquals("72:00:00", RecordingService.formatElapsedForNotification(threeDaysMs))
        assertEquals("168:00:00", RecordingService.formatElapsedForNotification(sevenDaysMs))
        assertEquals("720:00:00", RecordingService.formatElapsedForNotification(thirtyDaysMs))

        val sevenDayFile = RecordingFile(
            id = "7d",
            fileName = "seven_days.m4a",
            filePath = "/tmp/seven_days.m4a",
            duration = sevenDaysMs,
            fileSize = 10_000_000_000L,
            dateCreated = 1_000L
        )
        assertEquals("168:00:00", sevenDayFile.durationFormatted)

        val thirtyDayFile = sevenDayFile.copy(id = "30d", duration = thirtyDaysMs)
        assertEquals("720:00:00", thirtyDayFile.durationFormatted)

        val negativeFile = sevenDayFile.copy(id = "neg", duration = -1000L)
        assertEquals("00:00", negativeFile.durationFormatted)
    }

    @Test
    fun storageEstimate_handles7DaysWithoutIntOverflow() {
        val sevenDaysMs = 168L * 3600L * 1000L
        val estimated256Kbps = StorageSpaceHelper.estimateMp3Bytes(
            durationMs = sevenDaysMs,
            bitrateKbps = 256,
            fallbackSourceBytes = 100L
        )
        // 168h * 3600s * 32000 bytes/s = 19,353,600,000 bytes + 10% headroom
        assertTrue("7-day MP3 estimate must exceed 19GB without overflow", estimated256Kbps > 19_000_000_000L)
    }
}
