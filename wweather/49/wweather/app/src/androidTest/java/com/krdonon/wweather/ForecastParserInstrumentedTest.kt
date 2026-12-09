package com.krdonon.wweather

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ForecastParserInstrumentedTest {

    @Test
    fun parseHourly24_parsesAllFieldsAndPreservesNulls() {
        val json = """
            {
              "latitude": 37.45,
              "longitude": 127.14,
              "utc_offset_seconds": 32400,
              "timezone": "Asia/Seoul",
              "timezone_abbreviation": "KST",
              "hourly": {
                "time": ["2026-12-07T20:00", "2026-12-07T21:00"],
                "temperature_2m": [8.3, null],
                "apparent_temperature": [6.1, 5.8],
                "relative_humidity_2m": [91, 88],
                "weather_code": [61, 0],
                "precipitation_probability": [70, null],
                "precipitation": [1.4, 0.0],
                "surface_pressure": [1008.8, 1009.4],
                "pressure_msl": [1012.2, 1012.8],
                "wind_speed_10m": [4.6, 3.2],
                "wind_direction_10m": [53, 45],
                "is_day": [0, 0]
              }
            }
        """.trimIndent()

        val parsed = OpenMeteoForecastClient.parseHourly24(json, 37.45, 127.14, 123456L)
        assertEquals("Asia/Seoul", parsed.timezone)
        assertEquals(32400, parsed.utcOffsetSeconds)
        assertEquals(2, parsed.items.size)

        val first = parsed.items[0]
        assertEquals("2026-12-07T20:00", first.isoTime)
        assertEquals(8.3, first.temperatureC!!, 0.001)
        assertEquals(6.1, first.apparentTemperatureC!!, 0.001)
        assertEquals(91.0, first.humidityPercent!!, 0.001)
        assertEquals(61, first.weatherCode)
        assertEquals(70, first.precipitationProbability)
        assertEquals(1.4, first.precipitationMm!!, 0.001)
        assertEquals(1008.8, first.surfacePressureHpa!!, 0.001)
        assertEquals(1012.2, first.pressureMslHpa!!, 0.001)
        assertEquals(4.6, first.windSpeedMs!!, 0.001)
        assertEquals(53.0, first.windDirectionDeg!!, 0.001)
        assertFalse(first.isDay!!)

        val second = parsed.items[1]
        assertNull(second.temperatureC)
        assertNull(second.precipitationProbability)
        assertEquals(0, second.weatherCode)
    }

    @Test
    fun parseDaily16_doesNotFabricateMissingDays() {
        val json = """
            {
              "latitude": 37.45,
              "longitude": 127.14,
              "utc_offset_seconds": 32400,
              "timezone": "Asia/Seoul",
              "timezone_abbreviation": "KST",
              "daily": {
                "time": ["2026-12-07", "2026-12-08", "2026-12-09"],
                "weather_code": [61, 0, null],
                "temperature_2m_max": [10.5, 9.2, null],
                "temperature_2m_min": [2.1, -1.3, null],
                "precipitation_probability_max": [80, 10, null],
                "precipitation_sum": [5.2, 0.0, null],
                "wind_speed_10m_max": [6.4, 3.8, null],
                "wind_direction_10m_dominant": [50, 315, null],
                "sunrise": ["2026-12-07T07:32", "2026-12-08T07:33", null],
                "sunset": ["2026-12-07T17:14", "2026-12-08T17:14", null]
              }
            }
        """.trimIndent()

        val parsed = OpenMeteoForecastClient.parseDaily16(json, 37.45, 127.14, 999L)
        assertEquals(2, parsed.items.size)
        assertEquals("2026-12-07", parsed.items[0].isoDate)
        assertEquals("2026-12-08", parsed.items[1].isoDate)
        assertEquals("2026-12-07T07:32", parsed.items[0].sunriseIso)
        assertEquals("2026-12-07T17:14", parsed.items[0].sunsetIso)
    }
}
