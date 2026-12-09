package com.krdonon.wweather

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

/**
 * Maps Open-Meteo WMO weather interpretation codes and day/night flag
 * to the 45 VectorDrawable weather icons in res/drawable and localized string resources.
 */
object WeatherIconMapper {

    @DrawableRes
    fun iconRes(weatherCode: Int?, isDay: Boolean = true): Int {
        return when (weatherCode) {
            0 -> if (isDay) R.drawable.ic_weather_clear_day else R.drawable.ic_weather_clear_night
            1 -> if (isDay) R.drawable.ic_weather_mostly_clear_day else R.drawable.ic_weather_mostly_clear_night
            2 -> if (isDay) R.drawable.ic_weather_partly_cloudy_day else R.drawable.ic_weather_partly_cloudy_night
            3 -> R.drawable.ic_weather_overcast
            45, 48 -> R.drawable.ic_weather_fog
            51, 53, 55 -> R.drawable.ic_weather_drizzle
            56, 57 -> R.drawable.ic_weather_freezing_rain
            61 -> R.drawable.ic_weather_light_rain
            63 -> R.drawable.ic_weather_rain
            65 -> R.drawable.ic_weather_heavy_rain
            66, 67 -> R.drawable.ic_weather_freezing_rain
            71, 77 -> R.drawable.ic_weather_light_snow
            73 -> R.drawable.ic_weather_snow
            75 -> R.drawable.ic_weather_heavy_snow
            80, 81 -> if (isDay) R.drawable.ic_weather_rain_showers_day else R.drawable.ic_weather_rain_showers_night
            82 -> R.drawable.ic_weather_torrential_rain
            85, 86 -> if (isDay) R.drawable.ic_weather_snow_showers_day else R.drawable.ic_weather_snow_showers_night
            95 -> R.drawable.ic_weather_thunderstorm
            96 -> R.drawable.ic_weather_thunderstorm_hail
            99 -> R.drawable.ic_weather_severe_thunderstorm
            else -> R.drawable.ic_weather_unknown
        }
    }

    @DrawableRes
    fun kmaIconRes(ww1Code: Int, isDay: Boolean = true): Int? {
        return when (ww1Code) {
            0, 1, 2 -> if (isDay) R.drawable.ic_weather_clear_day else R.drawable.ic_weather_clear_night
            4 -> R.drawable.ic_weather_haze
            10 -> R.drawable.ic_weather_mist
            30 -> R.drawable.ic_weather_fog
            in 40..42, in 60..68 -> R.drawable.ic_weather_rain
            in 50..59 -> R.drawable.ic_weather_drizzle
            in 71..76 -> R.drawable.ic_weather_snow
            else -> null
        }
    }

    @StringRes
    fun descriptionRes(weatherCode: Int?): Int {
        return when (weatherCode) {
            0 -> R.string.wmo_0_clear
            1 -> R.string.wmo_1_mainly_clear
            2 -> R.string.wmo_2_partly_cloudy
            3 -> R.string.wmo_3_overcast
            45, 48 -> R.string.wmo_45_fog
            51, 53, 55 -> R.string.wmo_51_drizzle
            56, 57 -> R.string.wmo_56_freezing_drizzle
            61 -> R.string.wmo_61_light_rain
            63 -> R.string.wmo_63_rain
            65 -> R.string.wmo_65_heavy_rain
            66, 67 -> R.string.wmo_66_freezing_rain
            71, 77 -> R.string.wmo_71_light_snow
            73 -> R.string.wmo_73_snow
            75 -> R.string.wmo_75_heavy_snow
            80, 81 -> R.string.wmo_80_rain_showers
            82 -> R.string.wmo_82_violent_showers
            85, 86 -> R.string.wmo_85_snow_showers
            95 -> R.string.wmo_95_thunderstorm
            96, 99 -> R.string.wmo_96_thunderstorm_hail
            else -> R.string.wmo_unknown
        }
    }
}
