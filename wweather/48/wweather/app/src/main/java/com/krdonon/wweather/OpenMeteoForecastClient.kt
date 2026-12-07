package com.krdonon.wweather

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class HourlyForecastPoint(
    val isoTime: String,
    val temperatureC: Double?,
    val apparentTemperatureC: Double?,
    val humidityPercent: Double?,
    val weatherCode: Int?,
    val precipitationProbability: Int?,
    val precipitationMm: Double?,
    val surfacePressureHpa: Double?,
    val pressureMslHpa: Double?,
    val windSpeedMs: Double?,
    val windDirectionDeg: Double?,
    val isDay: Boolean?
)

data class HourlyForecastData(
    val latitude: Double,
    val longitude: Double,
    val timezone: String,
    val timezoneAbbreviation: String,
    val utcOffsetSeconds: Int,
    val fetchedAtMs: Long,
    val items: List<HourlyForecastPoint>
)

data class DailyForecastPoint(
    val isoDate: String,
    val weatherCode: Int?,
    val tempMinC: Double?,
    val tempMaxC: Double?,
    val precipitationProbabilityMax: Int?,
    val precipitationSumMm: Double?,
    val windSpeedMaxMs: Double?,
    val windDirectionDominantDeg: Double?,
    val sunriseIso: String?,
    val sunsetIso: String?
)

data class DailyForecastData(
    val latitude: Double,
    val longitude: Double,
    val timezone: String,
    val timezoneAbbreviation: String,
    val utcOffsetSeconds: Int,
    val fetchedAtMs: Long,
    val items: List<DailyForecastPoint>
)

internal class OpenMeteoForecastClient(private val http: OkHttpClient) {

    suspend fun fetchHourly24Raw(lat: Double, lon: Double): String = withContext(Dispatchers.IO) {
        require(lat in -90.0..90.0 && lon in -180.0..180.0)
        val latStr = String.format(Locale.US, "%.5f", lat)
        val lonStr = String.format(Locale.US, "%.5f", lon)
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$latStr&longitude=$lonStr" +
            "&hourly=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code," +
            "precipitation_probability,precipitation,surface_pressure,pressure_msl," +
            "wind_speed_10m,wind_direction_10m,is_day" +
            "&wind_speed_unit=ms&timezone=auto&forecast_hours=24"
        executeGet(url)
    }

    suspend fun fetchDaily16Raw(lat: Double, lon: Double): String = withContext(Dispatchers.IO) {
        require(lat in -90.0..90.0 && lon in -180.0..180.0)
        val latStr = String.format(Locale.US, "%.5f", lat)
        val lonStr = String.format(Locale.US, "%.5f", lon)
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$latStr&longitude=$lonStr" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min," +
            "precipitation_probability_max,precipitation_sum," +
            "wind_speed_10m_max,wind_direction_10m_dominant,sunrise,sunset" +
            "&wind_speed_unit=ms&timezone=auto&forecast_days=16"
        executeGet(url)
    }

    private suspend fun executeGet(url: String): String = suspendCancellableCoroutine { cont ->
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .build()
        val call = http.newCall(req)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (!resp.isSuccessful) {
                        if (cont.isActive) {
                            cont.resumeWithException(IOException("Open-Meteo HTTP ${resp.code}"))
                        }
                        return
                    }
                    val body = resp.body.string()
                    if (cont.isActive) cont.resume(body)
                }
            }
        })
    }

    companion object {
        fun parseHourly24(
            rawJson: String,
            requestLat: Double,
            requestLon: Double,
            fetchedAtMs: Long
        ): HourlyForecastData {
            val root = JSONObject(rawJson)
            val hourly = root.getJSONObject("hourly")
            val times = hourly.getJSONArray("time")

            val tempArr = hourly.optJSONArray("temperature_2m")
            val apparentArr = hourly.optJSONArray("apparent_temperature")
            val humidityArr = hourly.optJSONArray("relative_humidity_2m")
            val codeArr = hourly.optJSONArray("weather_code")
            val precipProbArr = hourly.optJSONArray("precipitation_probability")
            val precipArr = hourly.optJSONArray("precipitation")
            val surfacePressureArr = hourly.optJSONArray("surface_pressure")
            val mslPressureArr = hourly.optJSONArray("pressure_msl")
            val windSpeedArr = hourly.optJSONArray("wind_speed_10m")
            val windDirArr = hourly.optJSONArray("wind_direction_10m")
            val isDayArr = hourly.optJSONArray("is_day")

            val count = times.length()
            val points = ArrayList<HourlyForecastPoint>(count.coerceAtMost(24))
            for (i in 0 until count) {
                val timeStr = times.optString(i, "").trim()
                if (timeStr.isEmpty()) continue
                val temp = optFiniteDouble(tempArr, i)
                val apparent = optFiniteDouble(apparentArr, i)
                val humidity = optFiniteDouble(humidityArr, i)
                val code = optInt(codeArr, i)
                val prob = optInt(precipProbArr, i)
                val precip = optFiniteDouble(precipArr, i)
                val sPressure = optFiniteDouble(surfacePressureArr, i)
                val mslPressure = optFiniteDouble(mslPressureArr, i)
                val windSpeed = optFiniteDouble(windSpeedArr, i)
                val windDir = optFiniteDouble(windDirArr, i)
                val isDay = optInt(isDayArr, i)?.let { it == 1 }

                // Skip trailing entries that have no model data at all.
                if (temp == null && apparent == null && humidity == null && code == null &&
                    prob == null && precip == null && sPressure == null && windSpeed == null
                ) {
                    continue
                }

                points.add(
                    HourlyForecastPoint(
                        isoTime = timeStr,
                        temperatureC = temp,
                        apparentTemperatureC = apparent,
                        humidityPercent = humidity,
                        weatherCode = code,
                        precipitationProbability = prob,
                        precipitationMm = precip,
                        surfacePressureHpa = sPressure,
                        pressureMslHpa = mslPressure,
                        windSpeedMs = windSpeed,
                        windDirectionDeg = windDir,
                        isDay = isDay
                    )
                )
            }

            return HourlyForecastData(
                latitude = root.optDouble("latitude", requestLat).takeIf { it.isFinite() } ?: requestLat,
                longitude = root.optDouble("longitude", requestLon).takeIf { it.isFinite() } ?: requestLon,
                timezone = root.optString("timezone", "Asia/Seoul").ifBlank { "Asia/Seoul" },
                timezoneAbbreviation = root.optString("timezone_abbreviation", ""),
                utcOffsetSeconds = root.optInt("utc_offset_seconds", 0),
                fetchedAtMs = fetchedAtMs,
                items = points
            )
        }

        fun parseDaily16(
            rawJson: String,
            requestLat: Double,
            requestLon: Double,
            fetchedAtMs: Long
        ): DailyForecastData {
            val root = JSONObject(rawJson)
            val daily = root.getJSONObject("daily")
            val times = daily.getJSONArray("time")

            val codeArr = daily.optJSONArray("weather_code")
            val maxTempArr = daily.optJSONArray("temperature_2m_max")
            val minTempArr = daily.optJSONArray("temperature_2m_min")
            val precipProbArr = daily.optJSONArray("precipitation_probability_max")
            val precipSumArr = daily.optJSONArray("precipitation_sum")
            val windMaxArr = daily.optJSONArray("wind_speed_10m_max")
            val windDirArr = daily.optJSONArray("wind_direction_10m_dominant")
            val sunriseArr = daily.optJSONArray("sunrise")
            val sunsetArr = daily.optJSONArray("sunset")

            val count = times.length()
            val points = ArrayList<DailyForecastPoint>(count.coerceAtMost(16))
            for (i in 0 until count) {
                val dateStr = times.optString(i, "").trim()
                if (dateStr.isEmpty()) continue
                val code = optInt(codeArr, i)
                val maxT = optFiniteDouble(maxTempArr, i)
                val minT = optFiniteDouble(minTempArr, i)
                val prob = optInt(precipProbArr, i)
                val precipSum = optFiniteDouble(precipSumArr, i)
                val windMax = optFiniteDouble(windMaxArr, i)
                val windDir = optFiniteDouble(windDirArr, i)
                val sunrise = optString(sunriseArr, i)
                val sunset = optString(sunsetArr, i)

                // Do not fabricate or show days beyond what the weather model actually provides.
                if (code == null && maxT == null && minT == null && prob == null &&
                    precipSum == null && windMax == null && windDir == null
                ) {
                    continue
                }

                points.add(
                    DailyForecastPoint(
                        isoDate = dateStr,
                        weatherCode = code,
                        tempMinC = minT,
                        tempMaxC = maxT,
                        precipitationProbabilityMax = prob,
                        precipitationSumMm = precipSum,
                        windSpeedMaxMs = windMax,
                        windDirectionDominantDeg = windDir,
                        sunriseIso = sunrise,
                        sunsetIso = sunset
                    )
                )
            }

            return DailyForecastData(
                latitude = root.optDouble("latitude", requestLat).takeIf { it.isFinite() } ?: requestLat,
                longitude = root.optDouble("longitude", requestLon).takeIf { it.isFinite() } ?: requestLon,
                timezone = root.optString("timezone", "Asia/Seoul").ifBlank { "Asia/Seoul" },
                timezoneAbbreviation = root.optString("timezone_abbreviation", ""),
                utcOffsetSeconds = root.optInt("utc_offset_seconds", 0),
                fetchedAtMs = fetchedAtMs,
                items = points
            )
        }

        private fun optFiniteDouble(arr: JSONArray?, index: Int): Double? {
            if (arr == null || index < 0 || index >= arr.length() || arr.isNull(index)) return null
            val v = arr.optDouble(index, Double.NaN)
            return if (v.isFinite()) v else null
        }

        private fun optInt(arr: JSONArray?, index: Int): Int? {
            if (arr == null || index < 0 || index >= arr.length() || arr.isNull(index)) return null
            val v = arr.optDouble(index, Double.NaN)
            return if (v.isFinite()) v.toInt() else null
        }

        private fun optString(arr: JSONArray?, index: Int): String? {
            if (arr == null || index < 0 || index >= arr.length() || arr.isNull(index)) return null
            return arr.optString(index, "").trim().takeIf { it.isNotEmpty() }
        }
    }
}
