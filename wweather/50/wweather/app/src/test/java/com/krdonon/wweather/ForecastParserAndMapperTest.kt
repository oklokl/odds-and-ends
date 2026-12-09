package com.krdonon.wweather

import org.junit.Assert.assertEquals
import org.junit.Test

class ForecastParserAndMapperTest {

    @Test
    fun weatherIconMapper_mapsDayNightAndFallback() {
        assertEquals(R.drawable.ic_weather_clear_day, WeatherIconMapper.iconRes(0, isDay = true))
        assertEquals(R.drawable.ic_weather_clear_night, WeatherIconMapper.iconRes(0, isDay = false))
        assertEquals(R.drawable.ic_weather_mostly_clear_day, WeatherIconMapper.iconRes(1, isDay = true))
        assertEquals(R.drawable.ic_weather_mostly_clear_night, WeatherIconMapper.iconRes(1, isDay = false))
        assertEquals(R.drawable.ic_weather_partly_cloudy_day, WeatherIconMapper.iconRes(2, isDay = true))
        assertEquals(R.drawable.ic_weather_partly_cloudy_night, WeatherIconMapper.iconRes(2, isDay = false))
        assertEquals(R.drawable.ic_weather_overcast, WeatherIconMapper.iconRes(3, isDay = true))
        assertEquals(R.drawable.ic_weather_fog, WeatherIconMapper.iconRes(45, isDay = true))
        assertEquals(R.drawable.ic_weather_drizzle, WeatherIconMapper.iconRes(51, isDay = true))
        assertEquals(R.drawable.ic_weather_freezing_rain, WeatherIconMapper.iconRes(56, isDay = true))
        assertEquals(R.drawable.ic_weather_light_rain, WeatherIconMapper.iconRes(61, isDay = true))
        assertEquals(R.drawable.ic_weather_rain, WeatherIconMapper.iconRes(63, isDay = true))
        assertEquals(R.drawable.ic_weather_heavy_rain, WeatherIconMapper.iconRes(65, isDay = true))
        assertEquals(R.drawable.ic_weather_light_snow, WeatherIconMapper.iconRes(71, isDay = true))
        assertEquals(R.drawable.ic_weather_snow, WeatherIconMapper.iconRes(73, isDay = true))
        assertEquals(R.drawable.ic_weather_heavy_snow, WeatherIconMapper.iconRes(75, isDay = true))
        assertEquals(R.drawable.ic_weather_rain_showers_day, WeatherIconMapper.iconRes(80, isDay = true))
        assertEquals(R.drawable.ic_weather_rain_showers_night, WeatherIconMapper.iconRes(80, isDay = false))
        assertEquals(R.drawable.ic_weather_torrential_rain, WeatherIconMapper.iconRes(82, isDay = true))
        assertEquals(R.drawable.ic_weather_snow_showers_day, WeatherIconMapper.iconRes(85, isDay = true))
        assertEquals(R.drawable.ic_weather_snow_showers_night, WeatherIconMapper.iconRes(85, isDay = false))
        assertEquals(R.drawable.ic_weather_thunderstorm, WeatherIconMapper.iconRes(95, isDay = true))
        assertEquals(R.drawable.ic_weather_thunderstorm_hail, WeatherIconMapper.iconRes(96, isDay = true))
        assertEquals(R.drawable.ic_weather_severe_thunderstorm, WeatherIconMapper.iconRes(99, isDay = true))
        assertEquals(R.drawable.ic_weather_unknown, WeatherIconMapper.iconRes(null, isDay = true))
        assertEquals(R.drawable.ic_weather_unknown, WeatherIconMapper.iconRes(999, isDay = false))
        assertEquals(R.string.wmo_unknown, WeatherIconMapper.descriptionRes(null))
        assertEquals(R.string.wmo_0_clear, WeatherIconMapper.descriptionRes(0))
        assertEquals(R.drawable.ic_weather_clear_day, WeatherIconMapper.kmaIconRes(0, isDay = true))
        assertEquals(R.drawable.ic_weather_clear_night, WeatherIconMapper.kmaIconRes(0, isDay = false))
        assertEquals(R.drawable.ic_weather_drizzle, WeatherIconMapper.kmaIconRes(55, isDay = true))
        assertEquals(R.drawable.ic_weather_rain, WeatherIconMapper.kmaIconRes(61, isDay = true))
        assertEquals(null, WeatherIconMapper.kmaIconRes(999, isDay = true))
    }

    @Test
    fun formatters_hourLabelsSupportKoreanAndEnglish() {
        assertEquals("00:00", ForecastFormatters.formatHourLabel("2026-12-07T00:00", isEnglish = false))
        assertEquals("12 AM", ForecastFormatters.formatHourLabel("2026-12-07T00:00", isEnglish = true))
        assertEquals("12 PM", ForecastFormatters.formatHourLabel("2026-12-07T12:00", isEnglish = true))
        assertEquals("9 PM", ForecastFormatters.formatHourLabel("2026-12-07T21:00", isEnglish = true))
        assertEquals("21시", ForecastFormatters.formatShortChartHour("2026-12-07T21:00", isEnglish = false))
        assertEquals("9p", ForecastFormatters.formatShortChartHour("2026-12-07T21:00", isEnglish = true))
    }

    @Test
    fun findWeatherLegendRange_matchesWmoAndKmaBuckets() {
        val wmoKo = "Open-Meteo WMO 코드: 0(맑음), 1~3(구름), 45~48(안개), 51~67(비), 71~86(눈), 95~99(뇌우)"
        val drizzleRange = ForecastFormatters.findWeatherLegendRange(wmoKo, 51)!!
        assertEquals("51~67(비)", wmoKo.substring(drizzleRange))

        val snowRange = ForecastFormatters.findWeatherLegendRange(wmoKo, 73)!!
        assertEquals("71~86(눈)", wmoKo.substring(snowRange))

        val kmaEn = "WW1 Code: 0~2(Clear), 4(Haze), 10(Mist), 30(Fog), 40~42(Rain), 50~59(Drizzle), 60~68(Rain), 71~76(Snow)"
        val kmaDrizzle = ForecastFormatters.findWeatherLegendRange(kmaEn, 55)!!
        assertEquals("50~59(Drizzle)", kmaEn.substring(kmaDrizzle))

        val kmaSnow = ForecastFormatters.findWeatherLegendRange(kmaEn, 74)!!
        assertEquals("71~76(Snow)", kmaEn.substring(kmaSnow))
    }
}
