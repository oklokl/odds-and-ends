package com.krdonon.microphone

import android.Manifest
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.krdonon.microphone.data.model.AppSettings
import com.krdonon.microphone.data.model.AudioFormat
import com.krdonon.microphone.data.model.AudioQuality
import com.krdonon.microphone.data.repository.RecordingRepository
import com.krdonon.microphone.data.repository.SaveRecordingStatus
import com.krdonon.microphone.utils.ActiveFileOperationTracker
import com.krdonon.microphone.utils.AudioRecorder
import com.krdonon.microphone.utils.AudioValidationHelper
import com.krdonon.microphone.utils.CacheCleaner
import com.krdonon.microphone.utils.PartValidationState
import com.krdonon.microphone.utils.PendingRecordingManager
import com.krdonon.microphone.utils.mp3.AudioConverter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class RecordingSafetyInstrumentedTest {

    private fun generateTestM4a(outputFile: File, durationMs: Long = 2_000L, sampleRate: Int = 48_000, bitrate: Int = 128_000) {
        outputFile.parentFile?.mkdirs()
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()

        val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        var muxerStarted = false

        val totalSamples = (sampleRate * durationMs / 1000L).toInt()
        var samplesEncoded = 0
        val samplesPerFrame = 1024
        var inputDone = false
        var outputDone = false
        val bufferInfo = MediaCodec.BufferInfo()

        try {
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf: ByteBuffer = codec.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        if (samplesEncoded >= totalSamples) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val count = minOf(samplesPerFrame, totalSamples - samplesEncoded)
                            for (i in 0 until count) {
                                val angle = 2.0 * Math.PI * 440.0 * (samplesEncoded + i) / sampleRate
                                val sample = (sin(angle) * 10000.0).toInt().toShort()
                                inBuf.putShort(sample)
                            }
                            val ptsUs = samplesEncoded.toLong() * 1_000_000L / sampleRate
                            codec.queueInputBuffer(inIdx, 0, count * 2, ptsUs, 0)
                            samplesEncoded += count
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)!!
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0 && muxerStarted) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
        } finally {
            codec.stop()
            codec.release()
            if (muxerStarted) {
                muxer.stop()
            }
            muxer.release()
        }
    }

    @Test
    fun mp3Conversion_validatesBitratesDurationAndPreservesSourceOnFailureOrCancel(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workDir = File(context.filesDir, "test_mp3_conv_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val inputM4a = File(workDir, "sample.m4a")
            generateTestM4a(inputM4a, durationMs = 2_000L)
            assertTrue(AudioValidationHelper.validateAudioFile(inputM4a).isValid)

            for (bitrateKbps in listOf(64, 128, 256)) {
                val outMp3 = File(workDir, "out_${bitrateKbps}.mp3")
                val ok = AudioConverter.convertM4aToMp3(inputM4a, outMp3, targetBitrateKbps = bitrateKbps)
                assertTrue("Conversion failed at $bitrateKbps kbps", ok)
                val validation = AudioValidationHelper.validateAudioFile(outMp3)
                assertTrue("MP3 validation failed at $bitrateKbps kbps", validation.isValid)
                assertTrue(
                    "MP3 duration out of tolerance at $bitrateKbps kbps",
                    AudioValidationHelper.isDurationWithinTolerance(2_000L, validation.durationMs)
                )
            }

            // Test cancellation preserves inputM4a and cleans partial output
            val cancelledMp3 = File(workDir, "cancelled.mp3")
            var threwCancel = false
            val job = launch {
                try {
                    AudioConverter.convertM4aToMp3(inputM4a, cancelledMp3, 128)
                } catch (_: CancellationException) {
                    threwCancel = true
                }
            }
            delay(10L)
            job.cancelAndJoin()
            assertTrue("Input M4A must remain intact after cancellation", inputM4a.exists() && inputM4a.length() > 0L)
            if (threwCancel) {
                assertFalse("Cancelled partial MP3 must be deleted", cancelledMp3.exists())
            }
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun cacheCleaner_protectsPendingAndLegacyCacheRecordings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val legacyFile = File(context.cacheDir, "temp_recording_legacy_test_${System.currentTimeMillis()}.m4a")
        val emptyStale = File(context.cacheDir, "temp_recording_empty_stale_${System.currentTimeMillis()}.m4a")
        val unknownCacheFile = File(context.cacheDir, "unknown_file_${System.currentTimeMillis()}.dat")
        val generalTempFile = File(CacheCleaner.getGeneralCacheDir(context), "disposable_preview_cache.dat")
        val (session, activePendingFile) = PendingRecordingManager.createNewSessionFile(context)

        try {
            legacyFile.writeBytes(byteArrayOf(1, 2, 3, 4))
            activePendingFile.writeBytes(byteArrayOf(5, 6, 7, 8))
            emptyStale.createNewFile()
            emptyStale.setLastModified(System.currentTimeMillis() - 10 * 60 * 1000L)
            unknownCacheFile.writeBytes(byteArrayOf(9, 10, 11))
            generalTempFile.writeBytes(ByteArray(2048) { 1 })

            // 작업 중일 때는 일반 임시 캐시도 정리를 보류해야 함
            val deferredResult = ActiveFileOperationTracker.withFileOperation {
                CacheCleaner.cleanGeneralCache(context)
            }
            assertTrue("Cleanup must be deferred during active file operation", deferredResult.skippedDueToBusy)
            assertTrue("General cache file must remain while deferred", generalTempFile.exists())

            // 유휴 상태에서 실행 시 명시적 일반 임시 캐시만 삭제하고 녹음/불명 파일은 모두 보호
            val cleanResult = CacheCleaner.cleanGeneralCache(context)
            assertFalse(cleanResult.skippedDueToBusy)
            assertEquals(2048L, cleanResult.freedBytes)
            assertFalse("Explicit general cache file should be deleted", generalTempFile.exists())

            assertTrue("Legacy non-empty cache recording must not be deleted", legacyFile.exists())
            assertTrue("Active pending recording must not be deleted", activePendingFile.exists())
            assertTrue("Legacy temp_recording_* empty file must not be auto-deleted by CacheCleaner", emptyStale.exists())
            assertTrue("Unknown file in cacheDir must not be deleted", unknownCacheFile.exists())
        } finally {
            legacyFile.delete()
            emptyStale.delete()
            unknownCacheFile.delete()
            generalTempFile.delete()
            PendingRecordingManager.discardSession(context, session.sessionId)
        }
    }

    @Test
    fun saveSession_handlesPartialFailureAndRetryWithoutDuplicatingSavedPart(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = RecordingRepository.getInstance(context)
        val (session, part1File) = PendingRecordingManager.createNewSessionFile(context)
        val part2File = File(part1File.parentFile, "${part1File.nameWithoutExtension}_2.m4a")
        val baseTitle = "test_partial_${System.currentTimeMillis()}"

        try {
            generateTestM4a(part1File, durationMs = 1_500L)
            // Part 2 is intentionally corrupted M4A bytes so Part 1 succeeds and Part 2 fails
            part2File.writeBytes(byteArrayOf(0x00, 0x11, 0x22, 0x33, 0x44))
            PendingRecordingManager.registerPartFile(context, session.sessionId, 2, part2File)
            PendingRecordingManager.markRecordingStopped(context, session.sessionId, 2_000L)

            val firstResult = repo.saveSession(
                session = PendingRecordingManager.getSession(context, session.sessionId)!!,
                fileName = baseTitle,
                category = "테스트",
                targetFormat = AudioFormat.MP3,
                targetBitrateKbps = 128
            )

            assertEquals(SaveRecordingStatus.PARTIAL_SUCCESS, firstResult.status)
            assertEquals(1, firstResult.savedRecordings.size)
            assertEquals(1, firstResult.failedParts.size)
            assertEquals(2, firstResult.failedParts.first().partIndex)
            assertTrue("Failed part 2 source must be preserved", part2File.exists() && part2File.length() > 0L)

            // Replace part 2 with valid M4A and retry
            generateTestM4a(part2File, durationMs = 1_500L)
            val updatedSession = PendingRecordingManager.getSession(context, session.sessionId)!!
            val retryResult = repo.saveSession(
                session = updatedSession,
                fileName = baseTitle,
                category = "테스트",
                targetFormat = AudioFormat.MP3,
                targetBitrateKbps = 128
            )

            assertEquals(SaveRecordingStatus.FULL_SUCCESS, retryResult.status)
            assertEquals(1, retryResult.savedRecordings.size)
            assertEquals("${baseTitle}_2.mp3", retryResult.savedRecordings.first().fileName)

            // Ensure Part 1 was not duplicated
            val dir = repo.getRecordingsDirectory()
            val matchingPart1 = dir.listFiles { f -> f.name.startsWith(baseTitle) && !f.name.contains("_2") }?.toList().orEmpty()
            assertEquals(1, matchingPart1.size)

            // Cleanup saved test files
            firstResult.savedRecordings.forEach { File(it.filePath).delete() }
            retryResult.savedRecordings.forEach { File(it.filePath).delete() }
            repo.loadRecordings()
        } finally {
            PendingRecordingManager.discardSession(context, session.sessionId)
            part2File.delete()
        }
    }

    @Test
    fun crashRecovery_distinguishesValidAndCorruptedM4aFiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val (validSession, validFile) = PendingRecordingManager.createNewSessionFile(context)
        val (corruptSession, corruptFile) = PendingRecordingManager.createNewSessionFile(context)

        try {
            generateTestM4a(validFile, durationMs = 1_500L)
            // Simulate crash leaving session in RECORDING state with valid M4A
            corruptFile.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))

            val scanned = PendingRecordingManager.scanRecoverableSessions(
                context = context,
                activeRecordingSessionId = null,
                activeSavingSessionId = null
            )

            val recoveredValid = scanned.firstOrNull { it.sessionId == validSession.sessionId }
            val recoveredCorrupt = scanned.firstOrNull { it.sessionId == corruptSession.sessionId }

            assertNotNull(recoveredValid)
            assertTrue(recoveredValid!!.wasInterruptedByCrash)
            assertEquals(PartValidationState.VALID, recoveredValid.parts.first().validationState)

            assertNotNull(recoveredCorrupt)
            assertTrue(recoveredCorrupt!!.wasInterruptedByCrash)
            assertEquals(PartValidationState.CORRUPTED, recoveredCorrupt.parts.first().validationState)
        } finally {
            PendingRecordingManager.discardSession(context, validSession.sessionId)
            PendingRecordingManager.discardSession(context, corruptSession.sessionId)
        }
    }

    @Test
    fun realMediaRecorder_repeatedFileSplittingAndContinuousElapsedTime(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.RECORD_AUDIO
        )

        val repo = RecordingRepository.getInstance(context)
        val (session, baseFile) = PendingRecordingManager.createNewSessionFile(context)
        val startedParts = mutableListOf<Int>()
        val recorder = AudioRecorder(
            context = context,
            settings = AppSettings(audioQuality = AudioQuality.HIGH),
            maxPartFileSizeBytes = 100_000L, // 테스트 전용 낮은 분할 기준 (100KB)
            onPartFileCreated = { idx, file ->
                PendingRecordingManager.registerPartFile(context, session.sessionId, idx, file)
            },
            onPartFileStarted = { idx, _ ->
                startedParts.add(idx)
            },
            onPartFileDiscarded = { file ->
                PendingRecordingManager.markPartUnusedDeleted(context, session.sessionId, file)
            }
        )

        val savedToClean = mutableListOf<File>()
        try {
            val started = recorder.startRecording(baseFile)
            assertTrue("AudioRecorder failed to start on device", started)

            var prevElapsed = 0L
            var elapsedNeverReset = true
            // 256kbps (~32KB/s)로 약 10초 녹음하여 100KB 분할을 여러 차례 유도
            repeat(20) {
                delay(500L)
                val currentElapsed = recorder.elapsedTime.value
                if (currentElapsed < prevElapsed) {
                    elapsedNeverReset = false
                }
                prevElapsed = currentElapsed
            }
            assertTrue("Elapsed time must remain continuous across splits", elapsedNeverReset)
            assertTrue("Elapsed time should advance past 8s, was $prevElapsed", prevElapsed >= 8_000L)

            val partsBeforeRelease = recorder.getRecordedPartFiles()
            recorder.release()

            assertTrue(
                "Expected multiple split parts (>=2) at 100KB threshold, got ${partsBeforeRelease.size} (started=$startedParts)",
                partsBeforeRelease.size >= 2
            )
            partsBeforeRelease.forEach { partFile ->
                assertTrue("Part file missing or empty: ${partFile.name}", partFile.exists() && partFile.length() > 0L)
                val validation = AudioValidationHelper.validateAudioFile(partFile)
                assertTrue("Part file invalid: ${partFile.name} (${validation.errorMessage})", validation.isValid)
            }

            PendingRecordingManager.markRecordingStopped(
                context = context,
                sessionId = session.sessionId,
                elapsedMillis = prevElapsed,
                recordedFilesOverride = partsBeforeRelease
            )

            val title = "test_split_real_${System.currentTimeMillis()}"
            val saveResult = repo.saveSession(
                session = PendingRecordingManager.getSession(context, session.sessionId)!!,
                fileName = title,
                category = "테스트",
                targetFormat = AudioFormat.M4A,
                targetBitrateKbps = 256
            )
            assertEquals(SaveRecordingStatus.FULL_SUCCESS, saveResult.status)
            assertEquals(partsBeforeRelease.size, saveResult.savedRecordings.size)
            saveResult.savedRecordings.forEach { savedToClean.add(File(it.filePath)) }
        } finally {
            recorder.release()
            savedToClean.forEach { it.delete() }
            PendingRecordingManager.discardSession(context, session.sessionId)
            repo.loadRecordings()
        }
    }
}
