package com.krdonon.microphone

import com.krdonon.microphone.service.ByteProgressCalculator
import com.krdonon.microphone.ui.screens.formatRemainingTime
import com.krdonon.microphone.ui.screens.formatTransferSpeed
import com.krdonon.microphone.utils.StorageSpaceHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileOperationProgressTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun byteProgressCalculator_handlesLargeLongSizesOver3GbWithoutOverflow() {
        var fakeNowMs = 1_000L
        val fileSizeBytes = 3_700_000_000L // ~3.45 GB (> Int.MAX_VALUE)
        val calc = ByteProgressCalculator(
            totalBytes = fileSizeBytes,
            updateIntervalMs = 250L,
            nowMsProvider = { fakeNowMs }
        )

        val initial = calc.onFileStarted(
            index = 1,
            fileName = "음성 261202_091333.wav",
            fileTotalBytes = fileSizeBytes,
            forceEmit = true
        )
        assertNotNull(initial)
        assertEquals(0, initial!!.progressPercent)
        assertEquals(0L, initial.processedBytes)
        assertEquals(fileSizeBytes, initial.totalBytes)

        // Advance time and copy half (~1.85 GB)
        fakeNowMs = 2_000L
        val halfBytes = 1_850_000_000L
        val mid = calc.onBytesUpdated(halfBytes)
        assertNotNull(mid)
        assertEquals(50, mid!!.progressPercent)
        assertEquals(halfBytes, mid.processedBytes)
        assertTrue(mid.speedBytesPerSec > 0.0)
        assertNotNull(mid.estimatedRemainingMs)

        // Complete file
        fakeNowMs = 3_000L
        val done = calc.onBytesUpdated(fileSizeBytes)
        assertNotNull(done)
        assertEquals(100, done!!.progressPercent)
        assertEquals(fileSizeBytes, done.processedBytes)
        assertEquals(0L, done.estimatedRemainingMs)
    }

    @Test
    fun byteProgressCalculator_throttlesUpdatesWithinIntervalAndDoesNotAdvanceWithTimeOnly() {
        var fakeNowMs = 10_000L
        val total = 100L * 1024L * 1024L
        val calc = ByteProgressCalculator(
            totalBytes = total,
            updateIntervalMs = 250L,
            nowMsProvider = { fakeNowMs }
        )

        assertNotNull(calc.onFileStarted(1, "a.wav", total, forceEmit = true))

        // Within 250ms window -> throttled (null)
        fakeNowMs = 10_100L
        assertNull(calc.onBytesUpdated(10L * 1024L * 1024L))

        fakeNowMs = 10_200L
        assertNull(calc.onBytesUpdated(20L * 1024L * 1024L))

        // At 250ms boundary -> emitted with exact processed bytes
        fakeNowMs = 10_250L
        val snap = calc.onBytesUpdated(20L * 1024L * 1024L)
        assertNotNull(snap)
        assertEquals(20, snap!!.progressPercent)

        // Time passes with 0 additional bytes copied -> progress stays 20%
        fakeNowMs = 15_000L
        val stagnant = calc.onBytesUpdated(20L * 1024L * 1024L)
        assertNotNull(stagnant)
        assertEquals(20, stagnant!!.progressPercent)
    }

    @Test
    fun byteProgressCalculator_tracksBatchAcrossMultipleFiles() {
        var fakeNowMs = 0L
        val file1 = 100L * 1024L * 1024L
        val file2 = 300L * 1024L * 1024L
        val calc = ByteProgressCalculator(
            totalBytes = file1 + file2,
            updateIntervalMs = 250L,
            nowMsProvider = { fakeNowMs }
        )

        calc.onFileStarted(1, "part1.wav", file1, forceEmit = true)
        fakeNowMs = 500L
        calc.onBytesUpdated(file1)
        calc.onFileCompleted(file1)

        fakeNowMs = 800L
        val start2 = calc.onFileStarted(2, "part2.wav", file2)
        assertNotNull(start2)
        assertEquals(2, start2!!.currentFileIndex)
        assertEquals("part2.wav", start2.currentFileName)
        assertEquals(25, start2.progressPercent) // 100 / 400 MB = 25%

        fakeNowMs = 1_200L
        val mid2 = calc.onBytesUpdated(file2 / 2L)
        assertNotNull(mid2)
        assertEquals(62, mid2!!.progressPercent) // (100 + 150) / 400 MB = 62.5% -> 62%
    }

    @Test
    fun formatters_renderSpeedEtaAndSameFileStoreCheck() {
        assertEquals("측정 중...", formatTransferSpeed(0.0))
        assertEquals("50.0 MB/s", formatTransferSpeed(50.0 * 1024.0 * 1024.0))
        assertEquals("0.50 MB/s", formatTransferSpeed(0.5 * 1024.0 * 1024.0))

        assertEquals("계산 중...", formatRemainingTime(null))
        assertEquals("곧 완료", formatRemainingTime(0L))
        assertEquals("약 15초", formatRemainingTime(15_000L))
        assertEquals("약 2분 5초", formatRemainingTime(125_000L))
        assertEquals("약 1시간 5분", formatRemainingTime(3_900_000L))

        val dirA = tempFolder.newFolder("dirA")
        val dirB = tempFolder.newFolder("dirB")
        assertTrue(StorageSpaceHelper.areOnSameFileStore(dirA, dirB))

        val src = File(dirA, "move_me.wav").apply { writeBytes(ByteArray(1024) { 7 }) }
        val dst = File(dirB, "moved.wav")
        assertTrue(src.renameTo(dst))
        assertTrue(dst.exists() && dst.length() == 1024L)
    }
}
