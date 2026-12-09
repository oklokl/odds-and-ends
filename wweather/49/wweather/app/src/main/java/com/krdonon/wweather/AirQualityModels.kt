package com.krdonon.wweather

/**
 * Current modeled air quality & UV snapshot from Open-Meteo /v1/air-quality.
 */
data class AirQualityCurrent(
    val isoTime: String,
    val pm10: Double?,
    val pm25: Double?,
    val dust: Double?,
    val uvIndex: Double?,
    val uvIndexClearSky: Double?,
    val ozone: Double?,
    val carbonMonoxide: Double?,
    val nitrogenDioxide: Double?,
    val sulphurDioxide: Double?,
    val usAqi: Double?,
    val europeanAqi: Double?,
    val aerosolOpticalDepth: Double?
)

/**
 * Single hourly air quality & UV forecast entry from Open-Meteo /v1/air-quality.
 */
data class AirQualityHourlyPoint(
    val isoTime: String,
    val pm10: Double?,
    val pm25: Double?,
    val dust: Double?,
    val uvIndex: Double?,
    val uvIndexClearSky: Double?,
    val ozone: Double?,
    val carbonMonoxide: Double?,
    val nitrogenDioxide: Double?,
    val sulphurDioxide: Double?,
    val usAqi: Double?,
    val europeanAqi: Double?,
    val aerosolOpticalDepth: Double?
)

/**
 * Aggregated daily air quality & UV summary computed from hourly data.
 */
data class AirQualityDailyAggregate(
    val isoDate: String,
    val totalSlots: Int,
    val validPm10Count: Int,
    val validPm25Count: Int,
    val validDustCount: Int,
    val validUvCount: Int,
    val validUsAqiCount: Int,
    val pm10Avg: Double?,
    val pm10Max: Double?,
    val pm25Avg: Double?,
    val pm25Max: Double?,
    val dustMax: Double?,
    val uvMax: Double?,
    val usAqiAvg: Double?,
    val usAqiMax: Double?,
    val europeanAqiAvg: Double?,
    val europeanAqiMax: Double?,
    val isIncomplete: Boolean
)

/**
 * Complete Air Quality & UV payload for a location.
 */
data class AirQualityData(
    val latitude: Double,
    val longitude: Double,
    val timezone: String,
    val timezoneAbbreviation: String,
    val utcOffsetSeconds: Int,
    val fetchedAtMs: Long,
    val current: AirQualityCurrent?,
    val hourly: List<AirQualityHourlyPoint>
)

enum class FineDustGrade {
    GOOD,
    MODERATE,
    POOR,
    VERY_POOR
}

enum class UvRiskLevel {
    LOW,
    MODERATE,
    HIGH,
    VERY_HIGH,
    EXTREME
}

enum class UsAqiLevel {
    GOOD,
    MODERATE,
    UNHEALTHY_SENSITIVE,
    UNHEALTHY,
    VERY_UNHEALTHY,
    HAZARDOUS
}

enum class EuropeanAqiLevel {
    GOOD,
    FAIR,
    MODERATE,
    POOR,
    VERY_POOR,
    EXTREMELY_POOR
}

/**
 * Pure domain helpers for rating air quality / UV values and aggregating hourly data into daily summaries.
 */
object AirQualityEvaluator {

    fun classifyPm10(value: Double?): FineDustGrade? {
        if (value == null || !value.isFinite() || value < 0.0) return null
        return when {
            value <= 30.0 -> FineDustGrade.GOOD
            value <= 80.0 -> FineDustGrade.MODERATE
            value <= 150.0 -> FineDustGrade.POOR
            else -> FineDustGrade.VERY_POOR
        }
    }

    fun classifyPm25(value: Double?): FineDustGrade? {
        if (value == null || !value.isFinite() || value < 0.0) return null
        return when {
            value <= 15.0 -> FineDustGrade.GOOD
            value <= 35.0 -> FineDustGrade.MODERATE
            value <= 75.0 -> FineDustGrade.POOR
            else -> FineDustGrade.VERY_POOR
        }
    }

    fun classifyUv(value: Double?): UvRiskLevel? {
        if (value == null || !value.isFinite() || value < 0.0) return null
        return when {
            value < 3.0 -> UvRiskLevel.LOW
            value < 6.0 -> UvRiskLevel.MODERATE
            value < 8.0 -> UvRiskLevel.HIGH
            value < 11.0 -> UvRiskLevel.VERY_HIGH
            else -> UvRiskLevel.EXTREME
        }
    }

    fun classifyUsAqi(value: Double?): UsAqiLevel? {
        if (value == null || !value.isFinite() || value < 0.0) return null
        return when {
            value <= 50.0 -> UsAqiLevel.GOOD
            value <= 100.0 -> UsAqiLevel.MODERATE
            value <= 150.0 -> UsAqiLevel.UNHEALTHY_SENSITIVE
            value <= 200.0 -> UsAqiLevel.UNHEALTHY
            value <= 300.0 -> UsAqiLevel.VERY_UNHEALTHY
            else -> UsAqiLevel.HAZARDOUS
        }
    }

    fun classifyEuropeanAqi(value: Double?): EuropeanAqiLevel? {
        if (value == null || !value.isFinite() || value < 0.0) return null
        return when {
            value <= 20.0 -> EuropeanAqiLevel.GOOD
            value <= 40.0 -> EuropeanAqiLevel.FAIR
            value <= 60.0 -> EuropeanAqiLevel.MODERATE
            value <= 80.0 -> EuropeanAqiLevel.POOR
            value <= 100.0 -> EuropeanAqiLevel.VERY_POOR
            else -> EuropeanAqiLevel.EXTREMELY_POOR
        }
    }

    /**
     * Selects up to 24 upcoming hourly points starting from [nowHourPrefix] (yyyy-MM-dd'T'HH) if present,
     * otherwise falls back to the first 24 items.
     */
    fun extractNext24Hours(
        hourly: List<AirQualityHourlyPoint>,
        nowHourPrefix: String
    ): List<AirQualityHourlyPoint> {
        if (hourly.isEmpty()) return emptyList()
        val matchIdx = hourly.indexOfFirst { it.isoTime.startsWith(nowHourPrefix) }
        val sliced = if (matchIdx >= 0) {
            hourly.drop(matchIdx)
        } else {
            val afterIdx = hourly.indexOfFirst { it.isoTime >= nowHourPrefix }
            if (afterIdx >= 0) hourly.drop(afterIdx) else hourly
        }
        return sliced.take(24)
    }

    /**
     * Computes today's expected maximum UV index from hourly data matching [todayDateIso].
     * Also considers [currentUv] if it falls on today or if hourly data for today is empty.
     */
    fun computeTodayMaxUv(
        hourly: List<AirQualityHourlyPoint>,
        todayDateIso: String,
        currentUv: Double?
    ): Double? {
        val hourlyTodayValues = hourly
            .asSequence()
            .filter { it.isoTime.startsWith(todayDateIso) }
            .mapNotNull { it.uvIndex?.takeIf { v -> v.isFinite() && v >= 0.0 } }
            .toList()

        val validCurrent = currentUv?.takeIf { it.isFinite() && it >= 0.0 }
        return when {
            hourlyTodayValues.isNotEmpty() && validCurrent != null ->
                maxOf(hourlyTodayValues.max(), validCurrent)
            hourlyTodayValues.isNotEmpty() ->
                hourlyTodayValues.max()
            else -> validCurrent
        }
    }

    /**
     * Aggregates hourly data into daily summaries (up to [maxDays] days starting from [startDateIso] if given).
     * Missing values are ignored during aggregation; days with fewer than 24 valid hours or missing core fields
     * are flagged with [AirQualityDailyAggregate.isIncomplete] = true.
     */
    fun aggregateDaily(
        hourly: List<AirQualityHourlyPoint>,
        startDateIso: String? = null,
        maxDays: Int = 5
    ): List<AirQualityDailyAggregate> {
        if (hourly.isEmpty() || maxDays <= 0) return emptyList()

        val grouped = LinkedHashMap<String, MutableList<AirQualityHourlyPoint>>()
        for (point in hourly) {
            val date = point.isoTime.substringBefore('T', "").trim()
            if (date.isEmpty()) continue
            if (startDateIso != null && date < startDateIso) continue
            grouped.getOrPut(date) { ArrayList(24) }.add(point)
        }

        val result = ArrayList<AirQualityDailyAggregate>(maxDays)
        for ((date, points) in grouped) {
            if (result.size >= maxDays) break

            val pm10Vals = points.mapNotNull { it.pm10?.takeIf { v -> v.isFinite() && v >= 0.0 } }
            val pm25Vals = points.mapNotNull { it.pm25?.takeIf { v -> v.isFinite() && v >= 0.0 } }
            val dustVals = points.mapNotNull { it.dust?.takeIf { v -> v.isFinite() && v >= 0.0 } }
            val uvVals = points.mapNotNull { it.uvIndex?.takeIf { v -> v.isFinite() && v >= 0.0 } }
            val usAqiVals = points.mapNotNull { it.usAqi?.takeIf { v -> v.isFinite() && v >= 0.0 } }
            val euAqiVals = points.mapNotNull { it.europeanAqi?.takeIf { v -> v.isFinite() && v >= 0.0 } }

            // Skip days that have zero valid readings for every primary indicator
            if (pm10Vals.isEmpty() && pm25Vals.isEmpty() && dustVals.isEmpty() &&
                uvVals.isEmpty() && usAqiVals.isEmpty() && euAqiVals.isEmpty()
            ) {
                continue
            }

            val totalSlots = points.size
            val incomplete = totalSlots < 24 ||
                pm10Vals.size < 24 ||
                pm25Vals.size < 24 ||
                dustVals.size < 24 ||
                uvVals.size < 24 ||
                usAqiVals.size < 24

            result.add(
                AirQualityDailyAggregate(
                    isoDate = date,
                    totalSlots = totalSlots,
                    validPm10Count = pm10Vals.size,
                    validPm25Count = pm25Vals.size,
                    validDustCount = dustVals.size,
                    validUvCount = uvVals.size,
                    validUsAqiCount = usAqiVals.size,
                    pm10Avg = pm10Vals.takeIf { it.isNotEmpty() }?.average(),
                    pm10Max = pm10Vals.maxOrNull(),
                    pm25Avg = pm25Vals.takeIf { it.isNotEmpty() }?.average(),
                    pm25Max = pm25Vals.maxOrNull(),
                    dustMax = dustVals.maxOrNull(),
                    uvMax = uvVals.maxOrNull(),
                    usAqiAvg = usAqiVals.takeIf { it.isNotEmpty() }?.average(),
                    usAqiMax = usAqiVals.maxOrNull(),
                    europeanAqiAvg = euAqiVals.takeIf { it.isNotEmpty() }?.average(),
                    europeanAqiMax = euAqiVals.maxOrNull(),
                    isIncomplete = incomplete
                )
            )
        }
        return result
    }

    enum class MainSideBadgeType {
        PM10,
        PM25,
        DUST,
        UV,
        OZONE
    }

    enum class MainBadgeSeverity {
        NOTICE,
        WARNING,
        SEVERE
    }

    data class MainSideBadge(
        val type: MainSideBadgeType,
        val severity: MainBadgeSeverity,
        val value: Double
    )

    data class MainAirQualitySummary(
        val leftBadges: List<MainSideBadge>,
        val rightBadges: List<MainSideBadge>,
        val isButtonAlertActive: Boolean
    )

    /**
     * Evaluates current air quality & UV conditions for compact indicators beside the main emoji
     * and determines whether the Air Quality button should show a red attention border animation.
     */
    fun evaluateMainScreenSummary(current: AirQualityCurrent?): MainAirQualitySummary {
        if (current == null) {
            return MainAirQualitySummary(emptyList(), emptyList(), isButtonAlertActive = false)
        }

        val left = ArrayList<MainSideBadge>(2)
        val uv = current.uvIndex?.takeIf { it.isFinite() && it >= 0.0 }
        when (classifyUv(uv)) {
            UvRiskLevel.VERY_HIGH, UvRiskLevel.EXTREME -> if (uv != null) {
                left.add(MainSideBadge(MainSideBadgeType.UV, MainBadgeSeverity.SEVERE, uv))
            }
            UvRiskLevel.HIGH -> if (uv != null) {
                left.add(MainSideBadge(MainSideBadgeType.UV, MainBadgeSeverity.WARNING, uv))
            }
            UvRiskLevel.MODERATE -> if (uv != null) {
                left.add(MainSideBadge(MainSideBadgeType.UV, MainBadgeSeverity.NOTICE, uv))
            }
            else -> Unit
        }

        val ozone = current.ozone?.takeIf { it.isFinite() && it >= 0.0 }
        if (ozone != null) {
            when {
                ozone >= 180.0 -> left.add(
                    MainSideBadge(MainSideBadgeType.OZONE, MainBadgeSeverity.SEVERE, ozone)
                )
                ozone >= 160.0 -> left.add(
                    MainSideBadge(MainSideBadgeType.OZONE, MainBadgeSeverity.WARNING, ozone)
                )
                ozone >= 100.0 -> left.add(
                    MainSideBadge(MainSideBadgeType.OZONE, MainBadgeSeverity.NOTICE, ozone)
                )
            }
        }

        val right = ArrayList<MainSideBadge>(2)
        val dust = current.dust?.takeIf { it.isFinite() && it >= 0.0 }
        if (dust != null) {
            when {
                dust >= 150.0 -> right.add(
                    MainSideBadge(MainSideBadgeType.DUST, MainBadgeSeverity.SEVERE, dust)
                )
                dust >= 50.0 -> right.add(
                    MainSideBadge(MainSideBadgeType.DUST, MainBadgeSeverity.NOTICE, dust)
                )
            }
        }

        val pm25 = current.pm25?.takeIf { it.isFinite() && it >= 0.0 }
        val pm25Badge = when (classifyPm25(pm25)) {
            FineDustGrade.VERY_POOR -> pm25?.let {
                MainSideBadge(MainSideBadgeType.PM25, MainBadgeSeverity.SEVERE, it)
            }
            FineDustGrade.POOR -> pm25?.let {
                MainSideBadge(MainSideBadgeType.PM25, MainBadgeSeverity.WARNING, it)
            }
            else -> null
        }

        val pm10 = current.pm10?.takeIf { it.isFinite() && it >= 0.0 }
        val pm10Badge = when (classifyPm10(pm10)) {
            FineDustGrade.VERY_POOR -> pm10?.let {
                MainSideBadge(MainSideBadgeType.PM10, MainBadgeSeverity.SEVERE, it)
            }
            FineDustGrade.POOR -> pm10?.let {
                MainSideBadge(MainSideBadgeType.PM10, MainBadgeSeverity.WARNING, it)
            }
            else -> null
        }

        if (pm25Badge != null && pm10Badge != null) {
            if (right.isEmpty()) {
                right.add(pm25Badge)
                right.add(pm10Badge)
            } else {
                // Keep dust + whichever particulate grade is higher (preferring PM2.5 on tie)
                val chosen = if (pm10Badge.severity.ordinal > pm25Badge.severity.ordinal) {
                    pm10Badge
                } else {
                    pm25Badge
                }
                right.add(chosen)
            }
        } else {
            if (pm25Badge != null && right.size < 2) right.add(pm25Badge)
            if (pm10Badge != null && right.size < 2) right.add(pm10Badge)
        }

        val usAqiAlert = (current.usAqi?.takeIf { it.isFinite() } ?: -1.0) > 150.0
        val euAqiAlert = (current.europeanAqi?.takeIf { it.isFinite() } ?: -1.0) > 60.0
        val hasSevereOrBad = left.any { it.severity == MainBadgeSeverity.SEVERE } ||
            right.any { it.severity == MainBadgeSeverity.SEVERE || it.severity == MainBadgeSeverity.WARNING } ||
            usAqiAlert ||
            euAqiAlert

        return MainAirQualitySummary(
            leftBadges = left.take(2),
            rightBadges = right.take(2),
            isButtonAlertActive = hasSevereOrBad
        )
    }
}
