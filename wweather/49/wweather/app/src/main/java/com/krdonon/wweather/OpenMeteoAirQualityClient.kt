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

/**
 * Client for Open-Meteo Air Quality & UV Forecast API (/v1/air-quality, CAMS ENSEMBLE).
 */
internal class OpenMeteoAirQualityClient(private val http: OkHttpClient) {

    suspend fun fetchRaw(lat: Double, lon: Double): String = withContext(Dispatchers.IO) {
        require(lat in -90.0..90.0 && lon in -180.0..180.0)
        val latStr = String.format(Locale.US, "%.5f", lat)
        val lonStr = String.format(Locale.US, "%.5f", lon)
        val vars = ALL_VARIABLES.joinToString(",")
        val url = "https://air-quality-api.open-meteo.com/v1/air-quality" +
            "?latitude=$latStr&longitude=$lonStr" +
            "&current=$vars" +
            "&hourly=$vars" +
            "&timezone=auto&forecast_days=5"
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
                            cont.resumeWithException(IOException("Open-Meteo Air Quality HTTP ${resp.code}"))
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
        private val ALL_VARIABLES = listOf(
            "pm10",
            "pm2_5",
            "dust",
            "uv_index",
            "uv_index_clear_sky",
            "ozone",
            "carbon_monoxide",
            "nitrogen_dioxide",
            "sulphur_dioxide",
            "us_aqi",
            "european_aqi",
            "aerosol_optical_depth"
        )

        fun parse(
            rawJson: String,
            requestLat: Double,
            requestLon: Double,
            fetchedAtMs: Long
        ): AirQualityData {
            val root = JSONObject(rawJson)
            if (root.optBoolean("error", false)) {
                val reason = root.optString("reason", "Open-Meteo API error")
                throw IOException(reason)
            }

            val currentObj = root.optJSONObject("current")
            val current = currentObj?.let { cur ->
                val timeStr = cur.optString("time", "").trim()
                val pm10 = optValidNonNegative(cur, "pm10", maxReasonable = 5000.0)
                val pm25 = optValidNonNegative(cur, "pm2_5", maxReasonable = 5000.0)
                val dust = optValidNonNegative(cur, "dust", maxReasonable = 10000.0)
                val uv = optValidNonNegative(cur, "uv_index", maxReasonable = 30.0)
                val uvClear = optValidNonNegative(cur, "uv_index_clear_sky", maxReasonable = 30.0)
                val ozone = optValidNonNegative(cur, "ozone", maxReasonable = 5000.0)
                val co = optValidNonNegative(cur, "carbon_monoxide", maxReasonable = 100000.0)
                val no2 = optValidNonNegative(cur, "nitrogen_dioxide", maxReasonable = 5000.0)
                val so2 = optValidNonNegative(cur, "sulphur_dioxide", maxReasonable = 5000.0)
                val usAqi = optValidNonNegative(cur, "us_aqi", maxReasonable = 1000.0)
                val euAqi = optValidNonNegative(cur, "european_aqi", maxReasonable = 1000.0)
                val aod = optValidNonNegative(cur, "aerosol_optical_depth", maxReasonable = 20.0)

                if (pm10 == null && pm25 == null && dust == null && uv == null &&
                    uvClear == null && ozone == null && co == null && no2 == null &&
                    so2 == null && usAqi == null && euAqi == null && aod == null
                ) {
                    null
                } else {
                    AirQualityCurrent(
                        isoTime = timeStr,
                        pm10 = pm10,
                        pm25 = pm25,
                        dust = dust,
                        uvIndex = uv,
                        uvIndexClearSky = uvClear,
                        ozone = ozone,
                        carbonMonoxide = co,
                        nitrogenDioxide = no2,
                        sulphurDioxide = so2,
                        usAqi = usAqi,
                        europeanAqi = euAqi,
                        aerosolOpticalDepth = aod
                    )
                }
            }

            val hourlyObj = root.optJSONObject("hourly")
            val timesArr = hourlyObj?.optJSONArray("time")
            val count = timesArr?.length() ?: 0
            val hourlyList = ArrayList<AirQualityHourlyPoint>(count)

            if (hourlyObj != null && timesArr != null && count > 0) {
                val pm10Arr = hourlyObj.optJSONArray("pm10")
                val pm25Arr = hourlyObj.optJSONArray("pm2_5")
                val dustArr = hourlyObj.optJSONArray("dust")
                val uvArr = hourlyObj.optJSONArray("uv_index")
                val uvClearArr = hourlyObj.optJSONArray("uv_index_clear_sky")
                val ozoneArr = hourlyObj.optJSONArray("ozone")
                val coArr = hourlyObj.optJSONArray("carbon_monoxide")
                val no2Arr = hourlyObj.optJSONArray("nitrogen_dioxide")
                val so2Arr = hourlyObj.optJSONArray("sulphur_dioxide")
                val usAqiArr = hourlyObj.optJSONArray("us_aqi")
                val euAqiArr = hourlyObj.optJSONArray("european_aqi")
                val aodArr = hourlyObj.optJSONArray("aerosol_optical_depth")

                for (i in 0 until count) {
                    val timeStr = timesArr.optString(i, "").trim()
                    if (timeStr.isEmpty()) continue

                    val pm10 = optValidNonNegative(pm10Arr, i, maxReasonable = 5000.0)
                    val pm25 = optValidNonNegative(pm25Arr, i, maxReasonable = 5000.0)
                    val dust = optValidNonNegative(dustArr, i, maxReasonable = 10000.0)
                    val uv = optValidNonNegative(uvArr, i, maxReasonable = 30.0)
                    val uvClear = optValidNonNegative(uvClearArr, i, maxReasonable = 30.0)
                    val ozone = optValidNonNegative(ozoneArr, i, maxReasonable = 5000.0)
                    val co = optValidNonNegative(coArr, i, maxReasonable = 100000.0)
                    val no2 = optValidNonNegative(no2Arr, i, maxReasonable = 5000.0)
                    val so2 = optValidNonNegative(so2Arr, i, maxReasonable = 5000.0)
                    val usAqi = optValidNonNegative(usAqiArr, i, maxReasonable = 1000.0)
                    val euAqi = optValidNonNegative(euAqiArr, i, maxReasonable = 1000.0)
                    val aod = optValidNonNegative(aodArr, i, maxReasonable = 20.0)

                    if (pm10 == null && pm25 == null && dust == null && uv == null &&
                        uvClear == null && ozone == null && co == null && no2 == null &&
                        so2 == null && usAqi == null && euAqi == null && aod == null
                    ) {
                        continue
                    }

                    hourlyList.add(
                        AirQualityHourlyPoint(
                            isoTime = timeStr,
                            pm10 = pm10,
                            pm25 = pm25,
                            dust = dust,
                            uvIndex = uv,
                            uvIndexClearSky = uvClear,
                            ozone = ozone,
                            carbonMonoxide = co,
                            nitrogenDioxide = no2,
                            sulphurDioxide = so2,
                            usAqi = usAqi,
                            europeanAqi = euAqi,
                            aerosolOpticalDepth = aod
                        )
                    )
                }
            }

            return AirQualityData(
                latitude = root.optDouble("latitude", requestLat).takeIf { it.isFinite() } ?: requestLat,
                longitude = root.optDouble("longitude", requestLon).takeIf { it.isFinite() } ?: requestLon,
                timezone = root.optString("timezone", "Asia/Seoul").ifBlank { "Asia/Seoul" },
                timezoneAbbreviation = root.optString("timezone_abbreviation", ""),
                utcOffsetSeconds = root.optInt("utc_offset_seconds", 0),
                fetchedAtMs = fetchedAtMs,
                current = current,
                hourly = hourlyList
            )
        }

        private fun optValidNonNegative(
            obj: JSONObject,
            field: String,
            maxReasonable: Double
        ): Double? {
            if (!obj.has(field) || obj.isNull(field)) return null
            val v = obj.optDouble(field, Double.NaN)
            return if (v.isFinite() && v >= 0.0 && v <= maxReasonable) v else null
        }

        private fun optValidNonNegative(
            arr: JSONArray?,
            index: Int,
            maxReasonable: Double
        ): Double? {
            if (arr == null || index < 0 || index >= arr.length() || arr.isNull(index)) return null
            val v = arr.optDouble(index, Double.NaN)
            return if (v.isFinite() && v >= 0.0 && v <= maxReasonable) v else null
        }
    }
}
