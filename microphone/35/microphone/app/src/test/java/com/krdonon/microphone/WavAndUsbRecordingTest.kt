package com.krdonon.microphone

import com.krdonon.microphone.data.model.AppSettings
import com.krdonon.microphone.data.model.MicInputSelection
import com.krdonon.microphone.data.model.MicrophonePosition
import com.krdonon.microphone.data.model.WavBitDepth
import com.krdonon.microphone.data.model.WavSampleRate
import com.krdonon.microphone.utils.AudioValidationHelper
import com.krdonon.microphone.utils.WavFileCodec
import com.krdonon.microphone.utils.WavSpecCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavAndUsbRecordingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun wavHeadersAndPcmData_matchFor16Bit24Bit32BitFloatAcrossSampleRatesAndChannels() {
        val sampleRates = listOf(44_100, 48_000, 96_000, 192_000)
        val channelsList = listOf(1, 2)
        val bitDepths = listOf(WavBitDepth.PCM_16, WavBitDepth.PCM_24, WavBitDepth.PCM_32_FLOAT)
        val dir = tempFolder.newFolder("wav_matrix")

        for (sr in sampleRates) {
            for (ch in channelsList) {
                for (depth in bitDepths) {
                    val file = File(dir, "test_${sr}_${ch}ch_${depth.bitsPerSample}.wav")
                    val frameCount = sr / 10 // 100ms
                    val blockAlign = ch * depth.bytesPerSample
                    val dataBytes = frameCount.toLong() * blockAlign.toLong()

                    RandomAccessFile(file, "rw").use { raf ->
                        WavFileCodec.writeWavHeader(
                            raf = raf,
                            channels = ch,
                            sampleRate = sr,
                            bitsPerSample = depth.bitsPerSample,
                            audioFormatCode = depth.wavAudioFormatCode,
                            dataBytes = 0L
                        )
                        val payload = ByteArray(dataBytes.toInt()) { idx -> (idx % 127).toByte() }
                        raf.write(payload)
                        WavFileCodec.updateWavHeaderSizes(raf, dataBytes)
                    }

                    val parsed = AudioValidationHelper.parseWavHeader(file)
                    assertNotNull("Failed to parse WAV header for ${file.name}", parsed)
                    parsed!!
                    assertEquals(depth.wavAudioFormatCode, parsed.audioFormat)
                    assertEquals(ch, parsed.channels)
                    assertEquals(sr, parsed.sampleRate)
                    assertEquals(sr * blockAlign, parsed.byteRate)
                    assertEquals(blockAlign, parsed.blockAlign)
                    assertEquals(depth.bitsPerSample, parsed.bitsPerSample)
                    assertEquals(dataBytes, parsed.dataSize)
                    assertEquals(dataBytes + 36L, parsed.riffSize)

                    val validation = AudioValidationHelper.validateAudioFile(file)
                    assertTrue("Validation failed for ${file.name}: ${validation.errorMessage}", validation.isValid)
                    assertEquals(100L, validation.durationMs)
                }
            }
        }
    }

    @Test
    fun encodeFloatsTo24BitPcmLe_producesExact3ByteLittleEndianSamples() {
        val samples = floatArrayOf(0.0f, 1.0f, -1.0f, 0.5f)
        val out = ByteArray(samples.size * 3)
        val (bytesWritten, maxAmp) = WavFileCodec.encodeFloatsTo24BitPcmLe(samples, samples.size, out)

        assertEquals(12, bytesWritten)
        assertEquals(32767, maxAmp)

        fun readSigned24(offset: Int): Int {
            val b0 = out[offset].toInt() and 0xFF
            val b1 = out[offset + 1].toInt() and 0xFF
            val b2 = out[offset + 2].toInt() // sign-extended MSB
            return (b2 shl 16) or (b1 shl 8) or b0
        }

        assertEquals(0, readSigned24(0))
        assertEquals(8_388_607, readSigned24(3))
        assertEquals(-8_388_607, readSigned24(6))
        assertEquals(4_194_304, readSigned24(9))

        assertEquals(32767, WavFileCodec.computeMaxAmplitudeFrom24BitPackedLe(out, bytesWritten))
    }

    @Test
    fun encodeFloatsTo32BitIeeeLe_producesExactFloatBitPatternsAndSanitizesNaN() {
        val samples = floatArrayOf(0.25f, -0.75f, Float.NaN, Float.POSITIVE_INFINITY)
        val out = ByteArray(samples.size * 4)
        val (bytesWritten, maxAmp) = WavFileCodec.encodeFloatsTo32BitIeeeLe(samples, samples.size, out)

        assertEquals(16, bytesWritten)
        assertEquals((0.75f * 32767f).toInt(), maxAmp)

        val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0.25f, bb.float, 0.0f)
        assertEquals(-0.75f, bb.float, 0.0f)
        assertEquals(0.0f, bb.float, 0.0f)
        assertEquals(0.0f, bb.float, 0.0f)
    }

    @Test
    fun blockAlignSplitCalculation_neverSplitsMidAudioFrame() {
        // 24-bit stereo = 6 bytes per frame
        val blockAlign = 6
        val maxPart = 1000L
        val header = 44L
        val alreadyWritten = 940L // remaining = 1000 - 44 - 940 = 16 bytes -> aligned to 6 = 12 bytes
        val fitting = WavFileCodec.computeMaxFittingBlockAlignedBytes(
            maxPartFileBytes = maxPart,
            headerSize = header,
            dataBytesWritten = alreadyWritten,
            blockAlign = blockAlign
        )
        assertEquals(12L, fitting)
        assertEquals(0L, fitting % blockAlign.toLong())
    }

    @Test
    fun interrupted24BitAnd32BitFloatWavHeaders_areRepairedWithBlockAlignPreserved() {
        val dir = tempFolder.newFolder("wav_repair")

        // 24-bit stereo (blockAlign = 6) with 0 header sizes and 2 trailing orphan bytes
        val file24 = File(dir, "interrupted_24bit.wav")
        RandomAccessFile(file24, "rw").use { raf ->
            WavFileCodec.writeWavHeader(raf, channels = 2, sampleRate = 96_000, bitsPerSample = 24, audioFormatCode = 1, dataBytes = 0L)
            // 100 frames = 600 bytes + 2 incomplete tail bytes
            raf.write(ByteArray(602))
        }
        assertTrue(AudioValidationHelper.repairInterruptedWavHeaderIfNeeded(file24))
        val parsed24 = AudioValidationHelper.parseWavHeader(file24)!!
        assertEquals(600L, parsed24.dataSize)
        assertEquals(636L, parsed24.riffSize)
        assertTrue(AudioValidationHelper.validateAudioFile(file24).isValid)

        // 32-bit float mono (blockAlign = 4) with 0 header sizes
        val file32f = File(dir, "interrupted_32float.wav")
        RandomAccessFile(file32f, "rw").use { raf ->
            WavFileCodec.writeWavHeader(raf, channels = 1, sampleRate = 192_000, bitsPerSample = 32, audioFormatCode = 3, dataBytes = 0L)
            raf.write(ByteArray(192_000 * 4)) // 1 second
        }
        assertTrue(AudioValidationHelper.repairInterruptedWavHeaderIfNeeded(file32f))
        val validation32f = AudioValidationHelper.validateAudioFile(file32f)
        assertTrue(validation32f.isValid)
        assertEquals(1_000L, validation32f.durationMs)
    }

    @Test
    fun wavSpecCalculator_handles192kHz32BitStereoWithoutOverflow() {
        // 192,000 Hz * 32 bit * 2 ch = 12,288,000 bps = 1,536,000 B/s
        val estimate = WavSpecCalculator.calculate(
            sampleRate = WavSampleRate.HZ_192000,
            bitDepth = WavBitDepth.PCM_32_FLOAT,
            channels = 2,
            availableSpaceBytes = 500L * 1024L * 1024L * 1024L // 500 GiB
        )

        assertEquals(8, estimate.blockAlignBytes)
        assertEquals(1_536_000L, estimate.byteRateBytesPerSec)
        assertEquals(12_288_000L, estimate.bitrateBps)
        assertEquals(92_160_000L, estimate.bytesPerMinute)
        assertEquals(5_529_600_000L, estimate.bytesPerHour) // > Int.MAX_VALUE
        assertEquals(132_710_400_000L, estimate.bytesPer24Hours) // ~123.6 GiB
        assertTrue(estimate.splitIntervalSeconds in 2_400L..2_420L) // ~40 minutes per 3.7GB part
        assertTrue(estimate.availableRecordableSeconds > 300_000L)
    }

    @Test
    fun appSettings_preservesDefaultsAndBackwardCompatibility() {
        val defaults = AppSettings()
        assertEquals(WavSampleRate.HZ_48000, defaults.wavSampleRate)
        assertEquals(WavBitDepth.PCM_16, defaults.wavBitDepth)
        assertEquals(MicInputSelection.AUTO, defaults.micInputSelection)
        assertEquals(MicrophonePosition.BOTTOM, defaults.microphonePosition)
        assertFalse(defaults.stereoRecording)
        assertTrue(defaults.autoSaveOnLowBattery)
        assertTrue(defaults.autoCleanCacheOnIdle)
    }
}
