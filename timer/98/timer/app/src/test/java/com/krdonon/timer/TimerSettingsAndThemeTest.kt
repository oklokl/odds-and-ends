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
    fun resolveEffectiveWeekdayFlags_mutesSoundAndPreservesVibrateToggleWhenLinkedInVibrateOrSilent() {
        // Sound ON + Vibrate ON -> Sound OFF, Vibrate ON
        assertEquals(
            false to true,
            TimerAlarmPrefs.resolveEffectiveWeekdayFlagsForRingerMode(
                soundEnabled = true,
                vibrateEnabled = true,
                vibrateLinkEnabled = true,
                ringerMode = AudioManager.RINGER_MODE_VIBRATE,
            )
        )
        assertEquals(
            false to true,
            TimerAlarmPrefs.resolveEffectiveWeekdayFlagsForRingerMode(
                soundEnabled = true,
                vibrateEnabled = true,
                vibrateLinkEnabled = true,
                ringerMode = AudioManager.RINGER_MODE_SILENT,
            )
        )
        // Sound ON + Vibrate OFF -> Sound OFF, Vibrate stays OFF
        assertEquals(
            false to false,
            TimerAlarmPrefs.resolveEffectiveWeekdayFlagsForRingerMode(
                soundEnabled = true,
                vibrateEnabled = false,
                vibrateLinkEnabled = true,
                ringerMode = AudioManager.RINGER_MODE_VIBRATE,
            )
        )
        // Sound OFF + Vibrate OFF -> stays OFF, OFF
        assertEquals(
            false to false,
            TimerAlarmPrefs.resolveEffectiveWeekdayFlagsForRingerMode(
                soundEnabled = false,
                vibrateEnabled = false,
                vibrateLinkEnabled = true,
                ringerMode = AudioManager.RINGER_MODE_SILENT,
            )
        )
        // Normal ringer mode -> preserves original settings
        assertEquals(
            true to false,
            TimerAlarmPrefs.resolveEffectiveWeekdayFlagsForRingerMode(
                soundEnabled = true,
                vibrateEnabled = false,
                vibrateLinkEnabled = true,
                ringerMode = AudioManager.RINGER_MODE_NORMAL,
            )
        )
        // Link disabled -> preserves original settings even in silent/vibrate
        assertEquals(
            true to true,
            TimerAlarmPrefs.resolveEffectiveWeekdayFlagsForRingerMode(
                soundEnabled = true,
                vibrateEnabled = true,
                vibrateLinkEnabled = false,
                ringerMode = AudioManager.RINGER_MODE_SILENT,
            )
        )
    }

    @Test
    fun appColorTheme_includesTenThemesWithSilverAndGold() {
        assertEquals(10, AppColorTheme.entries.size)
        assertEquals(AppColorTheme.SILVER, AppColorTheme.fromId("silver"))
        assertEquals(AppColorTheme.GOLD, AppColorTheme.fromId("gold"))
    }

    @Test
    fun alarmService_entryKeyDistinguishesMainAndExtraTimers() {
        assertEquals("MAIN", AlarmService.entryKey(AlarmService.SOURCE_MAIN, null, "메인 타이머"))
        assertEquals("EXTRA:extra_1", AlarmService.entryKey(AlarmService.SOURCE_EXTRA, "extra_1", "라면"))
        assertEquals("EXTRA:extra_2", AlarmService.entryKey(AlarmService.SOURCE_EXTRA, "extra_2", "라면"))
    }
}
