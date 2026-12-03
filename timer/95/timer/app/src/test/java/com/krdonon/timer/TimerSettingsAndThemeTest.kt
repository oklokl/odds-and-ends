package com.krdonon.timer

import android.media.AudioManager
import com.krdonon.timer.alarm.AlarmService
import com.krdonon.timer.alarm.TimerAlarmPrefs
import org.junit.Assert.assertEquals
import org.junit.Test

class TimerSettingsAndThemeTest {

    @Test
    fun resolveEffectiveAlertMode_switchesToVibrateForBothVibrateAndSilentModesWhenLinked() {
        assertEquals(
            AlarmService.MODE_VIBRATE,
            TimerAlarmPrefs.resolveEffectiveAlertModeForRingerMode(
                configuredMode = AlarmService.MODE_SOUND,
                vibrateLinkEnabled = true,
                ringerMode = AudioManager.RINGER_MODE_VIBRATE,
            )
        )
        assertEquals(
            AlarmService.MODE_VIBRATE,
            TimerAlarmPrefs.resolveEffectiveAlertModeForRingerMode(
                configuredMode = AlarmService.MODE_SOUND,
                vibrateLinkEnabled = true,
                ringerMode = AudioManager.RINGER_MODE_SILENT,
            )
        )
        assertEquals(
            AlarmService.MODE_SOUND,
            TimerAlarmPrefs.resolveEffectiveAlertModeForRingerMode(
                configuredMode = AlarmService.MODE_SOUND,
                vibrateLinkEnabled = true,
                ringerMode = AudioManager.RINGER_MODE_NORMAL,
            )
        )
    }

    @Test
    fun resolveEffectiveAlertMode_keepsConfiguredModeWhenLinkDisabled() {
        assertEquals(
            AlarmService.MODE_SOUND,
            TimerAlarmPrefs.resolveEffectiveAlertModeForRingerMode(
                configuredMode = AlarmService.MODE_SOUND,
                vibrateLinkEnabled = false,
                ringerMode = AudioManager.RINGER_MODE_SILENT,
            )
        )
        assertEquals(
            AlarmService.MODE_VIBRATE,
            TimerAlarmPrefs.resolveEffectiveAlertModeForRingerMode(
                configuredMode = AlarmService.MODE_VIBRATE,
                vibrateLinkEnabled = false,
                ringerMode = AudioManager.RINGER_MODE_NORMAL,
            )
        )
    }

    @Test
    fun appColorTheme_includesTenThemesWithSilverAndGold() {
        assertEquals(10, AppColorTheme.entries.size)
        assertEquals(AppColorTheme.SILVER, AppColorTheme.fromId("silver"))
        assertEquals(AppColorTheme.GOLD, AppColorTheme.fromId("gold"))
    }
}
