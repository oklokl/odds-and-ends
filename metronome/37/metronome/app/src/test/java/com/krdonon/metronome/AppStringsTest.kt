package com.krdonon.metronome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppStringsTest {

    @Test
    fun fromCodeDefaultsToKoreanForUnknownOrNull() {
        assertEquals(AppLanguage.KOREAN, AppLanguage.fromCode(null))
        assertEquals(AppLanguage.KOREAN, AppLanguage.fromCode(""))
        assertEquals(AppLanguage.KOREAN, AppLanguage.fromCode("fr"))
        assertEquals(AppLanguage.KOREAN, AppLanguage.fromCode("ko"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromCode("en"))
    }

    @Test
    fun toStringsReturnsHardcodedKoreanAndEnglishSets() {
        val ko = AppLanguage.KOREAN.toStrings()
        val en = AppLanguage.ENGLISH.toStrings()

        assertEquals(KoreanAppStrings.mainScreenTitle, ko.mainScreenTitle)
        assertEquals(EnglishAppStrings.mainScreenTitle, en.mainScreenTitle)

        assertEquals("메트로놈", ko.mainScreenTitle)
        assertEquals("Metronome", en.mainScreenTitle)
        assertEquals("설정", ko.settingsTitle)
        assertEquals("Settings", en.settingsTitle)
        assertNotEquals(ko.mainScreenTitle, en.mainScreenTitle)
        assertNotEquals(ko.strongBeatFlashTitle, en.strongBeatFlashTitle)
        assertNotEquals(ko.notificationRunning, en.notificationRunning)
    }

    @Test
    fun allStringsAreNonBlankInBothLanguages() {
        listOf(KoreanAppStrings, EnglishAppStrings).forEach { strings ->
            val values = listOf(
                strings.appName,
                strings.mainScreenTitle,
                strings.beatsLabel,
                strings.unitLabel,
                strings.modeVibration,
                strings.modeSound,
                strings.keepScreenOn,
                strings.keepScreenOff,
                strings.bpmDecreaseDesc,
                strings.bpmIncreaseDesc,
                strings.changeSoundDesc,
                strings.playDesc,
                strings.pauseDesc,
                strings.settingsLabel,
                strings.selectSoundSetTitle,
                strings.selectBeatsTitle,
                strings.selectBeatUnitTitle,
                strings.confirmButton,
                strings.closeButton,
                strings.backButton,
                strings.settingsTitle,
                strings.feedbackSectionTitle,
                strings.strongBeatFlashTitle,
                strings.strongBeatFlashSubtitle,
                strings.switchOn,
                strings.switchOff,
                strings.flashHardwareUnavailable,
                strings.cameraPermissionRequired,
                strings.openAppSettings,
                strings.themeSectionTitle,
                strings.themeCardTitle,
                strings.themeCardSubtitle,
                strings.soundSourceSectionTitle,
                strings.soundSourceThanks,
                strings.languageSectionTitle,
                strings.languageCardTitle,
                strings.languageCardSubtitle,
                strings.languageKorean,
                strings.languageEnglish,
                strings.notificationChannelName,
                strings.notificationChannelDescription,
                strings.notificationRunning,
                strings.notificationPaused,
                strings.actionPlay,
                strings.actionPause,
                strings.actionPrevSound,
                strings.actionNextSound,
                strings.actionStop,
                strings.soundPrefix
            )
            assertTrue(values.all { it.isNotBlank() })
        }
    }
}
