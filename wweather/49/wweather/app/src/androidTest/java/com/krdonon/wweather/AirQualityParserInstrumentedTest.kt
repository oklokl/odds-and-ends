package com.krdonon.wweather

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class AirQualityParserInstrumentedTest {

    @Test
    fun parse_readsAllCurrentAndHourlyFieldsAndFiltersInvalidNumbers() {
        val json = """
            {
              "latitude": 37.5665,
              "longitude": 126.978,
              "utc_offset_seconds": 32400,
              "timezone": "Asia/Seoul",
              "timezone_abbreviation": "KST",
              "current": {
                "time": "2026-04-12T14:15",
                "pm10": 24.0,
                "pm2_5": 12.0,
                "dust": 3.2,
                "uv_index": 1.4,
                "uv_index_clear_sky": 4.8,
                "ozone": 38.0,
                "carbon_monoxide": 210.0,
                "nitrogen_dioxide": 14.5,
                "sulphur_dioxide": 3.1,
                "us_aqi": 45,
                "european_aqi": 28,
                "aerosol_optical_depth": 0.18
              },
              "hourly": {
                "time": ["2026-04-12T14:00", "2026-04-12T15:00"],
                "pm10": [24.0, -5.0],
                "pm2_5": [12.0, null],
                "dust": [3.2, 4.0],
                "uv_index": [1.4, 2.1],
                "uv_index_clear_sky": [4.8, 5.2],
                "ozone": [38.0, 41.0],
                "carbon_monoxide": [210.0, 220.0],
                "nitrogen_dioxide": [14.5, 16.0],
                "sulphur_dioxide": [3.1, 3.4],
                "us_aqi": [45, 48],
                "european_aqi": [28, 30],
                "aerosol_optical_depth": [0.18, 0.21]
              }
            }
        """.trimIndent()

        val parsed = OpenMeteoAirQualityClient.parse(json, 37.5665, 126.978, 999L)
        assertEquals("Asia/Seoul", parsed.timezone)
        assertEquals("KST", parsed.timezoneAbbreviation)
        assertEquals(32400, parsed.utcOffsetSeconds)

        val current = parsed.current
        assertNotNull(current)
        assertEquals(24.0, current!!.pm10!!, 0.001)
        assertEquals(12.0, current.pm25!!, 0.001)
        assertEquals(3.2, current.dust!!, 0.001)
        assertEquals(1.4, current.uvIndex!!, 0.001)
        assertEquals(4.8, current.uvIndexClearSky!!, 0.001)
        assertEquals(38.0, current.ozone!!, 0.001)
        assertEquals(210.0, current.carbonMonoxide!!, 0.001)
        assertEquals(14.5, current.nitrogenDioxide!!, 0.001)
        assertEquals(3.1, current.sulphurDioxide!!, 0.001)
        assertEquals(45.0, current.usAqi!!, 0.001)
        assertEquals(28.0, current.europeanAqi!!, 0.001)
        assertEquals(0.18, current.aerosolOpticalDepth!!, 0.001)

        assertEquals(2, parsed.hourly.size)
        assertNull(parsed.hourly[1].pm10) // negative value filtered out
        assertNull(parsed.hourly[1].pm25) // null preserved
        assertEquals(48.0, parsed.hourly[1].usAqi!!, 0.001)
    }

    @Test(expected = IOException::class)
    fun parse_throwsOnOpenMeteoErrorResponse() {
        val errorJson = """
            {"error": true, "reason": "Rate limit exceeded"}
        """.trimIndent()
        OpenMeteoAirQualityClient.parse(errorJson, 37.5, 127.0, 100L)
    }
}
