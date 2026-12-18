package com.krdonon.metronome

import org.junit.Assert.assertEquals
import org.junit.Test

class PrefsUnitTest {

    @Test
    fun validBeatUnitsInclude32And64() {
        assertEquals(listOf(1, 2, 4, 8, 16, 32, 64), Prefs.VALID_BEAT_UNITS)
        assertEquals(32, Prefs.normalizeBeatUnit(32))
        assertEquals(64, Prefs.normalizeBeatUnit(64))
        assertEquals(32, Prefs.normalizeBeatUnit(30))
        assertEquals(64, Prefs.normalizeBeatUnit(128))
    }

    @Test
    fun clampBpmAndBeatsStayWithinBounds() {
        assertEquals(40, Prefs.clampBpm(10))
        assertEquals(440, Prefs.clampBpm(999))
        assertEquals(120, Prefs.clampBpm(120))

        assertEquals(1, Prefs.clampBeatsPerMeasure(0))
        assertEquals(16, Prefs.clampBeatsPerMeasure(25))
        assertEquals(10, Prefs.clampBeatsPerMeasure(10))
    }
}
