package com.krdonon.wweather

import android.content.Context
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Formatting and color/label mapping helpers for Open-Meteo Air Quality & UV screens.
 */
object AirQualityFormatters {

    fun formatUvValue(context: Context, value: Double?): String {
        if (value == null || !value.isFinite() || value < 0.0) {
            return context.getString(R.string.air_quality_no_data)
        }
        val nf = NumberFormat.getNumberInstance(Locale.getDefault()).apply {
            minimumFractionDigits = 1
            maximumFractionDigits = 1
        }
        return nf.format(value)
    }

    fun formatConcentration(context: Context, value: Double?): String {
        if (value == null || !value.isFinite() || value < 0.0) {
            return context.getString(R.string.air_quality_no_data)
        }
        val nf = NumberFormat.getNumberInstance(Locale.getDefault())
        if (value < 10.0) {
            nf.minimumFractionDigits = 1
            nf.maximumFractionDigits = 1
            return nf.format(value)
        }
        nf.maximumFractionDigits = 0
        return nf.format(value.roundToInt())
    }

    fun formatIntegerIndex(context: Context, value: Double?): String {
        if (value == null || !value.isFinite() || value < 0.0) {
            return context.getString(R.string.air_quality_no_data)
        }
        val nf = NumberFormat.getIntegerInstance(Locale.getDefault())
        return nf.format(value.roundToInt())
    }

    fun formatAod(context: Context, value: Double?): String {
        if (value == null || !value.isFinite() || value < 0.0) {
            return context.getString(R.string.air_quality_no_data)
        }
        val nf = NumberFormat.getNumberInstance(Locale.getDefault()).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
        return nf.format(value)
    }

    fun formatReferenceTime(context: Context, isoTime: String?, fallbackUpdatedStr: String): String {
        if (!isoTime.isNullOrBlank()) {
            val timePart = isoTime.substringAfter('T', "")
            if (timePart.length >= 5) {
                val formatted = try {
                    val isEn = ForecastFormatters.isEnglish(context)
                    val parsed = SimpleDateFormat("HH:mm", Locale.US).parse(timePart.substring(0, 5))
                    if (parsed != null) {
                        val outFmt = if (isEn) {
                            SimpleDateFormat("h:mm a", Locale.US)
                        } else {
                            SimpleDateFormat("HH:mm", Locale.KOREA)
                        }
                        outFmt.format(parsed)
                    } else {
                        timePart.substring(0, 5)
                    }
                } catch (_: Exception) {
                    timePart.substring(0, 5)
                }
                return context.getString(R.string.air_quality_as_of_format, formatted)
            }
        }
        return context.getString(R.string.air_quality_as_of_format, fallbackUpdatedStr)
    }

    @StringRes
    fun fineDustGradeTextRes(grade: FineDustGrade): Int = when (grade) {
        FineDustGrade.GOOD -> R.string.aq_grade_good
        FineDustGrade.MODERATE -> R.string.aq_grade_moderate
        FineDustGrade.POOR -> R.string.aq_grade_poor
        FineDustGrade.VERY_POOR -> R.string.aq_grade_very_poor
    }

    @ColorRes
    fun fineDustGradeColorRes(grade: FineDustGrade): Int = when (grade) {
        FineDustGrade.GOOD -> R.color.aq_status_good_blue
        FineDustGrade.MODERATE -> R.color.aq_status_moderate_green
        FineDustGrade.POOR -> R.color.aq_status_orange
        FineDustGrade.VERY_POOR -> R.color.aq_status_red
    }

    fun fineDustColor(context: Context, grade: FineDustGrade?): Int {
        val res = if (grade != null) fineDustGradeColorRes(grade) else R.color.forecast_text_muted
        return ContextCompat.getColor(context, res)
    }

    @StringRes
    fun uvRiskTextRes(level: UvRiskLevel): Int = when (level) {
        UvRiskLevel.LOW -> R.string.aq_uv_low
        UvRiskLevel.MODERATE -> R.string.aq_uv_moderate
        UvRiskLevel.HIGH -> R.string.aq_uv_high
        UvRiskLevel.VERY_HIGH -> R.string.aq_uv_very_high
        UvRiskLevel.EXTREME -> R.string.aq_uv_extreme
    }

    @ColorRes
    fun uvRiskColorRes(level: UvRiskLevel): Int = when (level) {
        UvRiskLevel.LOW -> R.color.aq_status_moderate_green
        UvRiskLevel.MODERATE -> R.color.aq_status_yellow
        UvRiskLevel.HIGH -> R.color.aq_status_orange
        UvRiskLevel.VERY_HIGH -> R.color.aq_status_red
        UvRiskLevel.EXTREME -> R.color.aq_status_purple
    }

    fun uvColor(context: Context, level: UvRiskLevel?): Int {
        val res = if (level != null) uvRiskColorRes(level) else R.color.forecast_text_muted
        return ContextCompat.getColor(context, res)
    }

    @StringRes
    fun usAqiTextRes(level: UsAqiLevel): Int = when (level) {
        UsAqiLevel.GOOD -> R.string.aq_us_aqi_good
        UsAqiLevel.MODERATE -> R.string.aq_us_aqi_moderate
        UsAqiLevel.UNHEALTHY_SENSITIVE -> R.string.aq_us_aqi_sensitive
        UsAqiLevel.UNHEALTHY -> R.string.aq_us_aqi_unhealthy
        UsAqiLevel.VERY_UNHEALTHY -> R.string.aq_us_aqi_very_unhealthy
        UsAqiLevel.HAZARDOUS -> R.string.aq_us_aqi_hazardous
    }

    @ColorRes
    fun usAqiColorRes(level: UsAqiLevel): Int = when (level) {
        UsAqiLevel.GOOD -> R.color.aq_status_moderate_green
        UsAqiLevel.MODERATE -> R.color.aq_status_yellow
        UsAqiLevel.UNHEALTHY_SENSITIVE -> R.color.aq_status_orange
        UsAqiLevel.UNHEALTHY -> R.color.aq_status_red
        UsAqiLevel.VERY_UNHEALTHY -> R.color.aq_status_purple
        UsAqiLevel.HAZARDOUS -> R.color.aq_status_crimson
    }

    fun usAqiColor(context: Context, level: UsAqiLevel?): Int {
        val res = if (level != null) usAqiColorRes(level) else R.color.forecast_text_muted
        return ContextCompat.getColor(context, res)
    }

    @StringRes
    fun europeanAqiTextRes(level: EuropeanAqiLevel): Int = when (level) {
        EuropeanAqiLevel.GOOD -> R.string.aq_eu_aqi_good
        EuropeanAqiLevel.FAIR -> R.string.aq_eu_aqi_fair
        EuropeanAqiLevel.MODERATE -> R.string.aq_eu_aqi_moderate
        EuropeanAqiLevel.POOR -> R.string.aq_eu_aqi_poor
        EuropeanAqiLevel.VERY_POOR -> R.string.aq_eu_aqi_very_poor
        EuropeanAqiLevel.EXTREMELY_POOR -> R.string.aq_eu_aqi_extremely_poor
    }

    @ColorRes
    fun europeanAqiColorRes(level: EuropeanAqiLevel): Int = when (level) {
        EuropeanAqiLevel.GOOD -> R.color.aq_status_good_blue
        EuropeanAqiLevel.FAIR -> R.color.aq_status_moderate_green
        EuropeanAqiLevel.MODERATE -> R.color.aq_status_yellow
        EuropeanAqiLevel.POOR -> R.color.aq_status_orange
        EuropeanAqiLevel.VERY_POOR -> R.color.aq_status_red
        EuropeanAqiLevel.EXTREMELY_POOR -> R.color.aq_status_purple
    }

    fun europeanAqiColor(context: Context, level: EuropeanAqiLevel?): Int {
        val res = if (level != null) europeanAqiColorRes(level) else R.color.forecast_text_muted
        return ContextCompat.getColor(context, res)
    }
}
