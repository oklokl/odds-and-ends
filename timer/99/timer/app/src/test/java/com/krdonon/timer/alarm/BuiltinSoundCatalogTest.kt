package com.krdonon.timer.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class BuiltinSoundCatalogTest {

    @Test
    fun supportedExtensions_areCaseInsensitive_andRejectNonAudio() {
        assertTrue(BuiltinSoundCatalog.isSupportedAudioFileName("bell.wav"))
        assertTrue(BuiltinSoundCatalog.isSupportedAudioFileName("BELL.WAV"))
        assertTrue(BuiltinSoundCatalog.isSupportedAudioFileName("track.mp3"))
        assertTrue(BuiltinSoundCatalog.isSupportedAudioFileName("Track.Mp3"))
        assertTrue(BuiltinSoundCatalog.isSupportedAudioFileName("tone.m4a"))
        assertTrue(BuiltinSoundCatalog.isSupportedAudioFileName("TONE.M4A"))

        assertFalse(BuiltinSoundCatalog.isSupportedAudioFileName("readme.md"))
        assertFalse(BuiltinSoundCatalog.isSupportedAudioFileName("notes.txt"))
        assertFalse(BuiltinSoundCatalog.isSupportedAudioFileName("cover.png"))
        assertFalse(BuiltinSoundCatalog.isSupportedAudioFileName("no_extension"))
    }

    @Test
    fun naturalSort_ordersNumbersNumerically_andHandlesUnicodeAndSpaces() {
        val input = listOf(
            "notification_10",
            "notification_2",
            "notification_1",
            "가나다 2",
            "가나다 10",
            "あいう 3",
            "あいう 12",
            "Morning Light",
        )

        val sorted = input.sortedWith(BuiltinSoundCatalog.naturalComparator(Locale.KOREAN))

        val idx1 = sorted.indexOf("notification_1")
        val idx2 = sorted.indexOf("notification_2")
        val idx10 = sorted.indexOf("notification_10")
        assertTrue(idx1 < idx2)
        assertTrue(idx2 < idx10)

        assertTrue(sorted.indexOf("가나다 2") < sorted.indexOf("가나다 10"))
        assertTrue(sorted.indexOf("あいう 3") < sorted.indexOf("あいう 12"))
    }

    @Test
    fun stripExtension_andNormalizeRelativePath_workWithNestedAndUnicodeNames() {
        assertEquals("아침 알림 01", BuiltinSoundCatalog.stripExtension("아침 알림 01.wav"))
        assertEquals("song.v2", BuiltinSoundCatalog.stripExtension("song.v2.MP3"))
        assertEquals("folder/내장 알림.m4a", BuiltinSoundCatalog.normalizeRelativePath("set\\folder\\내장 알림.m4a"))
        assertEquals("test/01.wav", BuiltinSoundCatalog.normalizeRelativePath("/set/test/01.wav"))
    }
}
