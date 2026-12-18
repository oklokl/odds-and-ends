package com.krdonon.metronome

import android.content.Context

object Prefs {
    const val NAME = "metronome_prefs"
    const val KEY_FLASH_STRONG_BEAT = "flash_strong_beat"
    const val KEY_APP_LANGUAGE = "app_language"
    const val KEY_APP_THEME = "app_theme"
    const val KEY_THEME_SECTION_EXPANDED = "theme_section_expanded"

    const val KEY_BPM = "bpm"
    const val KEY_BEATS_PER_MEASURE = "beats_per_measure"
    const val KEY_BEAT_UNIT = "beat_unit"
    const val KEY_SOUND_SET_NAME = "sound_set_name"
    const val KEY_VIBRATION_MODE = "vibration_mode"

    const val DEFAULT_BPM = 120
    const val DEFAULT_BEATS_PER_MEASURE = 4
    const val DEFAULT_BEAT_UNIT = 4
    const val DEFAULT_SOUND_SET_NAME = "set0"
    const val DEFAULT_VIBRATION_MODE = false

    val VALID_BEAT_UNITS = listOf(1, 2, 4, 8, 16, 32, 64)

    fun clampBpm(bpm: Int): Int = bpm.coerceIn(40, 440)

    fun clampBeatsPerMeasure(beats: Int): Int = beats.coerceIn(1, 16)

    fun normalizeBeatUnit(unit: Int): Int {
        return if (unit in VALID_BEAT_UNITS) {
            unit
        } else {
            VALID_BEAT_UNITS.minByOrNull { kotlin.math.abs(it - unit) } ?: DEFAULT_BEAT_UNIT
        }
    }

    data class SavedMetronomeSettings(
        val bpm: Int = DEFAULT_BPM,
        val beatsPerMeasure: Int = DEFAULT_BEATS_PER_MEASURE,
        val beatUnit: Int = DEFAULT_BEAT_UNIT,
        val soundSetName: String = DEFAULT_SOUND_SET_NAME,
        val isVibrationMode: Boolean = DEFAULT_VIBRATION_MODE
    )

    fun loadMetronomeSettings(context: Context): SavedMetronomeSettings {
        val sp = context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        val bpm = clampBpm(sp.getInt(KEY_BPM, DEFAULT_BPM))
        val beats = clampBeatsPerMeasure(sp.getInt(KEY_BEATS_PER_MEASURE, DEFAULT_BEATS_PER_MEASURE))
        val unit = normalizeBeatUnit(sp.getInt(KEY_BEAT_UNIT, DEFAULT_BEAT_UNIT))
        val soundSetName = sp.getString(KEY_SOUND_SET_NAME, DEFAULT_SOUND_SET_NAME)
            ?.takeIf { it.isNotBlank() } ?: DEFAULT_SOUND_SET_NAME
        val isVibrationMode = sp.getBoolean(KEY_VIBRATION_MODE, DEFAULT_VIBRATION_MODE)

        return SavedMetronomeSettings(
            bpm = bpm,
            beatsPerMeasure = beats,
            beatUnit = unit,
            soundSetName = soundSetName,
            isVibrationMode = isVibrationMode
        )
    }

    fun saveMetronomeSettings(
        context: Context,
        bpm: Int,
        beatsPerMeasure: Int,
        beatUnit: Int,
        soundSetName: String,
        isVibrationMode: Boolean
    ) {
        context.applicationContext
            .getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_BPM, clampBpm(bpm))
            .putInt(KEY_BEATS_PER_MEASURE, clampBeatsPerMeasure(beatsPerMeasure))
            .putInt(KEY_BEAT_UNIT, normalizeBeatUnit(beatUnit))
            .putString(KEY_SOUND_SET_NAME, soundSetName)
            .putBoolean(KEY_VIBRATION_MODE, isVibrationMode)
            .apply()
    }

    fun saveSoundSetName(context: Context, soundSetName: String) {
        context.applicationContext
            .getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SOUND_SET_NAME, soundSetName)
            .apply()
    }
}
