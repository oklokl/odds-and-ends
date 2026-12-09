package com.krdonon.wweather

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Formatting helpers for 24-hour and 16-day Open-Meteo forecasts.
 *
 * - Respects active app locale (Korean / English) via string resources and Locale.
 * - Respects saved temperature unit (°C / °F).
 * - Formats missing/null values as "--" instead of "0".
 * - Computes "Now" and day labels in the forecast location's timezone.
 */
object ForecastFormatters {

    const val EXTRA_LAT = "extra_lat"
    const val EXTRA_LON = "extra_lon"
    const val EXTRA_AREA_NAME = "extra_area_name"

    data class ResolvedForecastLocation(
        val latitude: Double,
        val longitude: Double,
        val areaName: String
    )

    fun resolveSavedLocation(context: Context): ResolvedForecastLocation? {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val hasManualCoords = prefs.contains("manual_lat") && prefs.contains("manual_lon")
        val selectedStn = prefs.getInt("selected_stn", 0)
        if (hasManualCoords || selectedStn > 0) {
            val stn = if (selectedStn > 0) StationRepo.stations.firstOrNull { it.id == selectedStn } else null
            val lat = if (hasManualCoords) prefs.getFloat("manual_lat", 0f).toDouble() else stn?.lat
            val lon = if (hasManualCoords) prefs.getFloat("manual_lon", 0f).toDouble() else stn?.lon
            val name = prefs.getString("manual_name", null)?.takeIf { it.isNotBlank() }
                ?: stn?.name
                ?: context.getString(R.string.region_selected_prefix)
            if (lat != null && lon != null && lat.isFinite() && lon.isFinite()) {
                return ResolvedForecastLocation(lat, lon, name)
            }
        }
        if (prefs.contains("last_lat") && prefs.contains("last_lon")) {
            val lat = prefs.getFloat("last_lat", 0f).toDouble()
            val lon = prefs.getFloat("last_lon", 0f).toDouble()
            if (lat.isFinite() && lon.isFinite()) {
                val area = prefs.getString("last_area", null)?.takeIf { it.isNotBlank() }
                    ?: if (lat in 32.0..40.0 && lon in 124.0..133.0) {
                        context.getString(R.string.region_near_previous)
                    } else {
                        context.getString(R.string.region_overseas)
                    }
                return ResolvedForecastLocation(lat, lon, area)
            }
        }
        return null
    }

    fun isFahrenheit(context: Context): Boolean {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        return prefs.getString("temp_unit", "C") == "F"
    }

    fun isEnglish(context: Context): Boolean {
        val lang = context.resources.configuration.locales[0]?.language
        return lang?.equals("en", ignoreCase = true) == true
    }

    fun resolveTimeZone(timezoneId: String, utcOffsetSeconds: Int): TimeZone {
        if (timezoneId.isNotBlank()) {
            val tz = TimeZone.getTimeZone(timezoneId)
            // TimeZone.getTimeZone returns GMT if unknown; verify offset matches if not GMT
            if (tz.id.equals(timezoneId, ignoreCase = true) || timezoneId == "GMT" || timezoneId == "UTC") {
                return tz
            }
        }
        val sign = if (utcOffsetSeconds >= 0) "+" else "-"
        val absSec = kotlin.math.abs(utcOffsetSeconds)
        val hours = absSec / 3600
        val mins = (absSec % 3600) / 60
        val customId = String.format(Locale.US, "GMT%s%02d:%02d", sign, hours, mins)
        return TimeZone.getTimeZone(customId)
    }

    fun currentLocationHourPrefix(
        timezoneId: String,
        utcOffsetSeconds: Int,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val tz = resolveTimeZone(timezoneId, utcOffsetSeconds)
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.US).apply { timeZone = tz }
        return fmt.format(Date(nowMs))
    }

    fun currentLocationDateIso(
        timezoneId: String,
        utcOffsetSeconds: Int,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val tz = resolveTimeZone(timezoneId, utcOffsetSeconds)
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = tz }
        return fmt.format(Date(nowMs))
    }

    fun tomorrowLocationDateIso(
        timezoneId: String,
        utcOffsetSeconds: Int,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val tz = resolveTimeZone(timezoneId, utcOffsetSeconds)
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_MONTH, 1)
        }
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = tz }
        return fmt.format(cal.time)
    }

    fun isDaytimeInTimeZone(
        timezoneId: String,
        utcOffsetSeconds: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val tz = resolveTimeZone(timezoneId, utcOffsetSeconds)
        val cal = Calendar.getInstance(tz).apply { timeInMillis = nowMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        return hour in 6..18
    }

    fun formatTemperature(context: Context, celsius: Double?, useFahrenheit: Boolean): String {
        if (celsius == null || !celsius.isFinite() || celsius <= -90.0) {
            return context.getString(R.string.forecast_no_data)
        }
        val value = if (useFahrenheit) celsius * 9.0 / 5.0 + 32.0 else celsius
        val unit = if (useFahrenheit) "°F" else "°C"
        return String.format(Locale.getDefault(), "%.1f%s", value, unit)
    }

    fun formatTemperatureCompact(context: Context, celsius: Double?, useFahrenheit: Boolean): String {
        if (celsius == null || !celsius.isFinite() || celsius <= -90.0) {
            return context.getString(R.string.forecast_no_data)
        }
        val value = if (useFahrenheit) celsius * 9.0 / 5.0 + 32.0 else celsius
        return "${value.roundToInt()}°"
    }

    fun formatPercent(context: Context, value: Int?): String {
        if (value == null) return context.getString(R.string.forecast_no_data)
        return "${value.coerceIn(0, 100)}%"
    }

    fun formatHumidity(context: Context, value: Double?): String {
        if (value == null || !value.isFinite() || value < 0.0) {
            return context.getString(R.string.forecast_no_data)
        }
        return "${value.roundToInt()}%"
    }

    fun formatPrecipitation(context: Context, mm: Double?): String {
        if (mm == null || !mm.isFinite() || mm < 0.0) {
            return context.getString(R.string.forecast_no_data)
        }
        return String.format(Locale.US, "%.1f mm", mm)
    }

    fun formatPressure(context: Context, hpa: Double?): String {
        if (hpa == null || !hpa.isFinite() || hpa < 300.0 || hpa > 1200.0) {
            return context.getString(R.string.forecast_no_data)
        }
        return String.format(Locale.US, "%.1f hPa", hpa)
    }

    fun formatWindSpeed(context: Context, ms: Double?): String {
        if (ms == null || !ms.isFinite() || ms < 0.0) {
            return context.getString(R.string.forecast_no_data)
        }
        return String.format(Locale.US, "%.1f m/s", ms)
    }

    fun formatWindDirection(context: Context, deg: Double?): String {
        if (deg == null || !deg.isFinite() || deg < 0.0 || deg > 360.0) {
            return context.getString(R.string.forecast_no_data)
        }
        var d = deg % 360.0
        if (d < 0.0) d += 360.0
        val resIds = intArrayOf(
            R.string.wind_dir_n,
            R.string.wind_dir_ne,
            R.string.wind_dir_e,
            R.string.wind_dir_se,
            R.string.wind_dir_s,
            R.string.wind_dir_sw,
            R.string.wind_dir_w,
            R.string.wind_dir_nw
        )
        val idx = (((d + 22.5) % 360.0) / 45.0).toInt().coerceIn(0, 7)
        val cardinal = context.getString(resIds[idx])
        return "$cardinal (${d.roundToInt()}°)"
    }

    fun formatHourLabel(isoTime: String, isEnglish: Boolean): String {
        val timePart = isoTime.substringAfter('T', "")
        val hh = timePart.substringBefore(':').toIntOrNull() ?: return timePart.ifBlank { isoTime }
        return if (isEnglish) {
            when {
                hh == 0 -> "12 AM"
                hh < 12 -> "$hh AM"
                hh == 12 -> "12 PM"
                else -> "${hh - 12} PM"
            }
        } else {
            String.format(Locale.KOREA, "%02d:00", hh)
        }
    }

    fun formatShortChartHour(isoTime: String, isEnglish: Boolean): String {
        val timePart = isoTime.substringAfter('T', "")
        val hh = timePart.substringBefore(':').toIntOrNull() ?: return ""
        return if (isEnglish) {
            when {
                hh == 0 -> "12a"
                hh < 12 -> "${hh}a"
                hh == 12 -> "12p"
                else -> "${hh - 12}p"
            }
        } else {
            "${hh}시"
        }
    }

    fun formatDateDivider(context: Context, isoDate: String, timezoneId: String, utcOffsetSeconds: Int): String {
        val en = isEnglish(context)
        val todayIso = currentLocationDateIso(timezoneId, utcOffsetSeconds)
        val tomorrowIso = tomorrowLocationDateIso(timezoneId, utcOffsetSeconds)
        val base = formatParsedDate(isoDate, en, includeYear = false)
        return when (isoDate) {
            todayIso -> "${context.getString(R.string.forecast_today)} · $base"
            tomorrowIso -> "${context.getString(R.string.forecast_tomorrow)} · $base"
            else -> base
        }
    }

    fun formatDailyDateTitle(context: Context, isoDate: String, timezoneId: String, utcOffsetSeconds: Int): String {
        return formatDateDivider(context, isoDate, timezoneId, utcOffsetSeconds)
    }

    fun formatShortDateLabel(isoDate: String, isEnglish: Boolean): String {
        return try {
            val utc = TimeZone.getTimeZone("UTC")
            val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = utc }
            val date = parser.parse(isoDate) ?: return isoDate
            val fmt = if (isEnglish) {
                SimpleDateFormat("M/d", Locale.US)
            } else {
                SimpleDateFormat("M/d", Locale.KOREA)
            }.apply { timeZone = utc }
            fmt.format(date)
        } catch (_: Exception) {
            isoDate
        }
    }

    fun formatWeekdayShort(isoDate: String, isEnglish: Boolean): String {
        return try {
            val utc = TimeZone.getTimeZone("UTC")
            val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = utc }
            val date = parser.parse(isoDate) ?: return ""
            val locale = if (isEnglish) Locale.US else Locale.KOREA
            SimpleDateFormat("E", locale).apply { timeZone = utc }.format(date)
        } catch (_: Exception) {
            ""
        }
    }

    fun isSunday(isoDate: String): Boolean {
        return try {
            val utc = TimeZone.getTimeZone("UTC")
            val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = utc }
            val date = parser.parse(isoDate) ?: return false
            val cal = Calendar.getInstance(utc).apply { time = date }
            cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY
        } catch (_: Exception) {
            false
        }
    }

    private fun formatParsedDate(isoDate: String, isEnglish: Boolean, includeYear: Boolean): String {
        return try {
            val utc = TimeZone.getTimeZone("UTC")
            val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = utc }
            val date = parser.parse(isoDate) ?: return isoDate
            val pattern = when {
                isEnglish && includeYear -> "EEE, MMM d, yyyy"
                isEnglish -> "EEE, MMM d"
                includeYear -> "yyyy년 M월 d일 (E)"
                else -> "M월 d일 (E)"
            }
            val locale = if (isEnglish) Locale.US else Locale.KOREA
            SimpleDateFormat(pattern, locale).apply { timeZone = utc }.format(date)
        } catch (_: Exception) {
            isoDate
        }
    }

    fun formatSunTime(context: Context, isoDateTime: String?): String {
        if (isoDateTime.isNullOrBlank()) return context.getString(R.string.forecast_no_data)
        val timePart = isoDateTime.substringAfter('T', "")
        return if (timePart.length >= 5) timePart.substring(0, 5) else context.getString(R.string.forecast_no_data)
    }

    fun formatUpdatedTimestamp(context: Context, timestampMs: Long, timezoneId: String, utcOffsetSeconds: Int): String {
        val en = isEnglish(context)
        val tz = resolveTimeZone(timezoneId, utcOffsetSeconds)
        val pattern = if (en) "MMM d, h:mm a" else "M월 d일 HH:mm"
        val locale = if (en) Locale.US else Locale.KOREA
        return SimpleDateFormat(pattern, locale).apply { timeZone = tz }.format(Date(timestampMs))
    }

    private val legendTokenRegex = Regex("""(\d+)(?:~(\d+))?\([^)]+\)""")

    /**
     * Finds the character range of the matching code bucket inside the horizontal weather code legend
     * (e.g. `51~67(비)` for code 51 or `71~86(눈)` for code 73).
     * Falls back to the closest range if the code sits between documented buckets.
     */
    fun findWeatherLegendRange(legend: String, code: Int): IntRange? {
        if (legend.isBlank() || code == Int.MIN_VALUE) return null
        var bestRange: IntRange? = null
        var bestDistance = Int.MAX_VALUE
        for (match in legendTokenRegex.findAll(legend)) {
            val startCode = match.groupValues[1].toIntOrNull() ?: continue
            val endCode = match.groupValues[2].toIntOrNull() ?: startCode
            val lo = minOf(startCode, endCode)
            val hi = maxOf(startCode, endCode)
            if (code in lo..hi) {
                return match.range
            }
            val dist = if (code < lo) lo - code else code - hi
            if (dist < bestDistance) {
                bestDistance = dist
                bestRange = match.range
            }
        }
        return bestRange
    }
}
