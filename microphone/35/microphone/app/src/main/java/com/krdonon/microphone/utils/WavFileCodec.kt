package com.krdonon.microphone.utils

import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure PCM/IEEE-Float WAV header and sample encoding helpers.
 */
object WavFileCodec {

    const val WAV_HEADER_SIZE = 44
    const val WAVE_FORMAT_PCM = 1
    const val WAVE_FORMAT_IEEE_FLOAT = 3

    fun writeWavHeader(
        raf: RandomAccessFile,
        channels: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        audioFormatCode: Int,
        dataBytes: Long
    ) {
        val bytesPerSample = bitsPerSample / 8
        val blockAlign = channels * bytesPerSample
        val byteRate = sampleRate.toLong() * blockAlign.toLong()
        val safeDataSize = dataBytes.coerceIn(0L, 0xFFFFFFFFL - 36L)
        val riffSize = safeDataSize + 36L

        val header = ByteBuffer.allocate(WAV_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(riffSize.toInt())
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // fmt subchunk size
            putShort(audioFormatCode.toShort())
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate.toInt())
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(safeDataSize.toInt())
        }.array()

        raf.seek(0L)
        raf.write(header)
    }

    fun updateWavHeaderSizes(raf: RandomAccessFile, dataBytes: Long) {
        val currentPos = raf.filePointer
        val safeDataSize = dataBytes.coerceIn(0L, 0xFFFFFFFFL - 36L)
        val riffSize = safeDataSize + 36L
        val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)

        raf.seek(4L)
        buf.clear()
        buf.putInt(riffSize.toInt())
        raf.write(buf.array())

        raf.seek(40L)
        buf.clear()
        buf.putInt(safeDataSize.toInt())
        raf.write(buf.array())

        raf.seek(currentPos)
    }

    /**
     * Converts [-1.0, 1.0] float PCM samples to signed 24-bit little-endian PCM (3 bytes/sample).
     * Returns (bytesWritten, maxAmplitude16).
     */
    fun encodeFloatsTo24BitPcmLe(
        samples: FloatArray,
        sampleCount: Int,
        outBuffer: ByteArray
    ): Pair<Int, Int> {
        var outIdx = 0
        var maxAmp = 0
        for (i in 0 until sampleCount) {
            val clamped = samples[i].let { if (it.isNaN()) 0f else it.coerceIn(-1.0f, 1.0f) }
            val amp = (abs(clamped) * 32767f).toInt()
            if (amp > maxAmp) maxAmp = amp

            val scaled = (clamped.toDouble() * 8_388_607.0)
                .roundToInt()
                .coerceIn(-8_388_608, 8_388_607)

            outBuffer[outIdx++] = (scaled and 0xFF).toByte()
            outBuffer[outIdx++] = ((scaled ushr 8) and 0xFF).toByte()
            outBuffer[outIdx++] = ((scaled ushr 16) and 0xFF).toByte()
        }
        return outIdx to maxAmp.coerceIn(0, 32767)
    }

    /**
     * Encodes 32-bit float PCM samples to IEEE 754 little-endian 4-byte float frames.
     * Returns (bytesWritten, maxAmplitude16).
     */
    fun encodeFloatsTo32BitIeeeLe(
        samples: FloatArray,
        sampleCount: Int,
        outBuffer: ByteArray
    ): Pair<Int, Int> {
        var outIdx = 0
        var maxAmp = 0
        for (i in 0 until sampleCount) {
            val raw = samples[i]
            val safe = if (raw.isNaN() || raw.isInfinite()) 0f else raw
            val amp = (abs(safe.coerceIn(-1.0f, 1.0f)) * 32767f).toInt()
            if (amp > maxAmp) maxAmp = amp

            val bits = java.lang.Float.floatToRawIntBits(safe)
            outBuffer[outIdx++] = (bits and 0xFF).toByte()
            outBuffer[outIdx++] = ((bits ushr 8) and 0xFF).toByte()
            outBuffer[outIdx++] = ((bits ushr 16) and 0xFF).toByte()
            outBuffer[outIdx++] = ((bits ushr 24) and 0xFF).toByte()
        }
        return outIdx to maxAmp.coerceIn(0, 32767)
    }

    /**
     * Computes 16-bit display amplitude (0..32767) from little-endian 24-bit packed PCM bytes.
     */
    fun computeMaxAmplitudeFrom24BitPackedLe(bytes: ByteArray, validByteCount: Int): Int {
        var maxAmp = 0
        var i = 0
        while (i + 2 < validByteCount) {
            val s16 = ((bytes[i + 2].toInt() shl 8) or (bytes[i + 1].toInt() and 0xFF))
                .toShort()
                .toInt()
            val absVal = if (s16 == Short.MIN_VALUE.toInt()) 32767 else abs(s16)
            if (absVal > maxAmp) maxAmp = absVal
            i += 3
        }
        return maxAmp.coerceIn(0, 32767)
    }

    /**
     * Computes maximum payload bytes that fit before [maxPartFileBytes], strictly aligned to [blockAlign].
     */
    fun computeMaxFittingBlockAlignedBytes(
        maxPartFileBytes: Long,
        headerSize: Long,
        dataBytesWritten: Long,
        blockAlign: Int
    ): Long {
        if (blockAlign <= 0) return 0L
        val remaining = (maxPartFileBytes - headerSize - dataBytesWritten).coerceAtLeast(0L)
        return (remaining / blockAlign.toLong()) * blockAlign.toLong()
    }
}
