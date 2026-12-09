package com.krdonon.wweather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AirQualityEvaluatorTest {

    @Test
    fun classifyPm10_respectsAirKoreaReferenceIntervalsAndInvalidInputs() {
        assertEquals(FineDustGrade.GOOD, AirQualityEvaluator.classifyPm10(0.0))
        assertEquals(FineDustGrade.GOOD, AirQualityEvaluator.classifyPm10(30.0))
        assertEquals(FineDustGrade.MODERATE, AirQualityEvaluator.classifyPm10(30.1))
        assertEquals(FineDustGrade.MODERATE, AirQualityEvaluator.classifyPm10(80.0))
        assertEquals(FineDustGrade.POOR, AirQualityEvaluator.classifyPm10(80.1))
        assertEquals(FineDustGrade.POOR, AirQualityEvaluator.classifyPm10(150.0))
        assertEquals(FineDustGrade.VERY_POOR, AirQualityEvaluator.classifyPm10(150.1))

        assertNull(AirQualityEvaluator.classifyPm10(null))
        assertNull(AirQualityEvaluator.classifyPm10(-1.0))
        assertNull(AirQualityEvaluator.classifyPm10(Double.NaN))
        assertNull(AirQualityEvaluator.classifyPm10(Double.POSITIVE_INFINITY))
    }

    @Test
    fun classifyPm25_respectsAirKoreaReferenceIntervalsAndInvalidInputs() {
        assertEquals(FineDustGrade.GOOD, AirQualityEvaluator.classifyPm25(0.0))
        assertEquals(FineDustGrade.GOOD, AirQualityEvaluator.classifyPm25(15.0))
        assertEquals(FineDustGrade.MODERATE, AirQualityEvaluator.classifyPm25(15.1))
        assertEquals(FineDustGrade.MODERATE, AirQualityEvaluator.classifyPm25(35.0))
        assertEquals(FineDustGrade.POOR, AirQualityEvaluator.classifyPm25(35.1))
        assertEquals(FineDustGrade.POOR, AirQualityEvaluator.classifyPm25(75.0))
        assertEquals(FineDustGrade.VERY_POOR, AirQualityEvaluator.classifyPm25(75.1))

        assertNull(AirQualityEvaluator.classifyPm25(null))
        assertNull(AirQualityEvaluator.classifyPm25(-0.5))
    }

    @Test
    fun classifyUv_respectsWhoThresholds() {
        assertEquals(UvRiskLevel.LOW, AirQualityEvaluator.classifyUv(0.0))
        assertEquals(UvRiskLevel.LOW, AirQualityEvaluator.classifyUv(2.9))
        assertEquals(UvRiskLevel.MODERATE, AirQualityEvaluator.classifyUv(3.0))
        assertEquals(UvRiskLevel.MODERATE, AirQualityEvaluator.classifyUv(5.9))
        assertEquals(UvRiskLevel.HIGH, AirQualityEvaluator.classifyUv(6.0))
        assertEquals(UvRiskLevel.HIGH, AirQualityEvaluator.classifyUv(7.9))
        assertEquals(UvRiskLevel.VERY_HIGH, AirQualityEvaluator.classifyUv(8.0))
        assertEquals(UvRiskLevel.VERY_HIGH, AirQualityEvaluator.classifyUv(10.9))
        assertEquals(UvRiskLevel.EXTREME, AirQualityEvaluator.classifyUv(11.0))
        assertEquals(UvRiskLevel.EXTREME, AirQualityEvaluator.classifyUv(13.5))

        assertNull(AirQualityEvaluator.classifyUv(null))
        assertNull(AirQualityEvaluator.classifyUv(-0.1))
    }

    @Test
    fun classifyAqi_coversUsAndEuropeanScales() {
        assertEquals(UsAqiLevel.GOOD, AirQualityEvaluator.classifyUsAqi(45.0))
        assertEquals(UsAqiLevel.MODERATE, AirQualityEvaluator.classifyUsAqi(85.0))
        assertEquals(UsAqiLevel.UNHEALTHY_SENSITIVE, AirQualityEvaluator.classifyUsAqi(120.0))
        assertEquals(UsAqiLevel.UNHEALTHY, AirQualityEvaluator.classifyUsAqi(175.0))
        assertEquals(UsAqiLevel.VERY_UNHEALTHY, AirQualityEvaluator.classifyUsAqi(250.0))
        assertEquals(UsAqiLevel.HAZARDOUS, AirQualityEvaluator.classifyUsAqi(350.0))

        assertEquals(EuropeanAqiLevel.GOOD, AirQualityEvaluator.classifyEuropeanAqi(18.0))
        assertEquals(EuropeanAqiLevel.FAIR, AirQualityEvaluator.classifyEuropeanAqi(32.0))
        assertEquals(EuropeanAqiLevel.MODERATE, AirQualityEvaluator.classifyEuropeanAqi(55.0))
        assertEquals(EuropeanAqiLevel.POOR, AirQualityEvaluator.classifyEuropeanAqi(72.0))
        assertEquals(EuropeanAqiLevel.VERY_POOR, AirQualityEvaluator.classifyEuropeanAqi(95.0))
        assertEquals(EuropeanAqiLevel.EXTREMELY_POOR, AirQualityEvaluator.classifyEuropeanAqi(110.0))
    }

    @Test
    fun computeTodayMaxUv_takesMaxAcrossTodayHoursAndCurrent() {
        val hourly = listOf(
            samplePoint("2026-04-12T06:00", uv = 0.2),
            samplePoint("2026-04-12T12:00", uv = 6.4),
            samplePoint("2026-04-12T18:00", uv = 1.1),
            samplePoint("2026-04-13T12:00", uv = 9.9)
        )
        assertEquals(6.4, AirQualityEvaluator.computeTodayMaxUv(hourly, "2026-04-12", 4.1)!!, 0.001)
        assertEquals(7.0, AirQualityEvaluator.computeTodayMaxUv(hourly, "2026-04-12", 7.0)!!, 0.001)
    }

    @Test
    fun extractNext24Hours_slicesFromNowPrefix() {
        val hourly = (0..30).map { idx ->
            val day = if (idx < 24) "2026-04-12" else "2026-04-13"
            val hour = idx % 24
            samplePoint(String.format("%sT%02d:00", day, hour), pm10 = idx.toDouble())
        }
        val next24 = AirQualityEvaluator.extractNext24Hours(hourly, "2026-04-12T05")
        assertEquals(24, next24.size)
        assertEquals("2026-04-12T05:00", next24.first().isoTime)
        assertEquals("2026-04-13T04:00", next24.last().isoTime)
    }

    @Test
    fun aggregateDaily_handlesFullAndIncompleteDaysWithoutFabricatingZeros() {
        val day1 = (0 until 24).map { h ->
            samplePoint(
                isoTime = String.format("2026-04-12T%02d:00", h),
                pm10 = 20.0 + h,
                pm25 = 10.0,
                dust = 3.0,
                uv = if (h == 12) 5.5 else 1.0,
                usAqi = 40.0
            )
        }
        val day2Partial = listOf(
            samplePoint("2026-04-13T00:00", pm10 = 30.0, pm25 = null, dust = 4.0, uv = 0.0, usAqi = 50.0),
            samplePoint("2026-04-13T01:00", pm10 = 50.0, pm25 = null, dust = 8.0, uv = 0.0, usAqi = 60.0)
        )
        val day3AllNull = listOf(
            AirQualityHourlyPoint(
                isoTime = "2026-04-14T00:00",
                pm10 = null, pm25 = null, dust = null, uvIndex = null, uvIndexClearSky = null,
                ozone = null, carbonMonoxide = null, nitrogenDioxide = null, sulphurDioxide = null,
                usAqi = null, europeanAqi = null, aerosolOpticalDepth = null
            )
        )

        val aggregated = AirQualityEvaluator.aggregateDaily(
            hourly = day1 + day2Partial + day3AllNull,
            startDateIso = "2026-04-12",
            maxDays = 5
        )

        assertEquals(2, aggregated.size)

        val d1 = aggregated[0]
        assertEquals("2026-04-12", d1.isoDate)
        assertFalse(d1.isIncomplete)
        assertEquals(31.5, d1.pm10Avg!!, 0.001)
        assertEquals(43.0, d1.pm10Max!!, 0.001)
        assertEquals(5.5, d1.uvMax!!, 0.001)

        val d2 = aggregated[1]
        assertEquals("2026-04-13", d2.isoDate)
        assertTrue(d2.isIncomplete)
        assertEquals(40.0, d2.pm10Avg!!, 0.001)
        assertEquals(50.0, d2.pm10Max!!, 0.001)
        assertNull(d2.pm25Avg)
        assertNull(d2.pm25Max)
        assertEquals(8.0, d2.dustMax!!, 0.001)
    }

    @Test
    fun evaluateMainScreenSummary_populatesSideBadgesAndButtonAlertCorrectly() {
        // Calm air quality: no side badges, no red button alert
        val calm = AirQualityCurrent(
            isoTime = "2026-04-12T12:00",
            pm10 = 20.0, pm25 = 10.0, dust = 5.0,
            uvIndex = 1.5, uvIndexClearSky = 2.0,
            ozone = 50.0, carbonMonoxide = 200.0,
            nitrogenDioxide = 10.0, sulphurDioxide = 2.0,
            usAqi = 35.0, europeanAqi = 20.0, aerosolOpticalDepth = 0.1
        )
        val calmSummary = AirQualityEvaluator.evaluateMainScreenSummary(calm)
        assertTrue(calmSummary.leftBadges.isEmpty())
        assertTrue(calmSummary.rightBadges.isEmpty())
        assertFalse(calmSummary.isButtonAlertActive)

        // Moderate UV + moderate dust: shows side badges quietly without severe red alert
        val moderate = calm.copy(uvIndex = 4.5, dust = 70.0)
        val modSummary = AirQualityEvaluator.evaluateMainScreenSummary(moderate)
        assertEquals(1, modSummary.leftBadges.size)
        assertEquals(AirQualityEvaluator.MainSideBadgeType.UV, modSummary.leftBadges[0].type)
        assertEquals(AirQualityEvaluator.MainBadgeSeverity.NOTICE, modSummary.leftBadges[0].severity)
        assertEquals(1, modSummary.rightBadges.size)
        assertEquals(AirQualityEvaluator.MainSideBadgeType.DUST, modSummary.rightBadges[0].type)
        assertFalse(modSummary.isButtonAlertActive)

        // High fine dust + high UV + elevated ozone: shows left & right badges AND triggers button alert
        val severe = calm.copy(pm10 = 110.0, pm25 = 45.0, dust = 160.0, uvIndex = 8.5, ozone = 130.0)
        val severeSummary = AirQualityEvaluator.evaluateMainScreenSummary(severe)
        assertEquals(2, severeSummary.leftBadges.size)
        assertEquals(2, severeSummary.rightBadges.size)
        assertTrue(severeSummary.isButtonAlertActive)
    }

    private fun samplePoint(
        isoTime: String,
        pm10: Double? = 20.0,
        pm25: Double? = 10.0,
        dust: Double? = 2.0,
        uv: Double? = 1.0,
        usAqi: Double? = 40.0
    ) = AirQualityHourlyPoint(
        isoTime = isoTime,
        pm10 = pm10,
        pm25 = pm25,
        dust = dust,
        uvIndex = uv,
        uvIndexClearSky = uv,
        ozone = 35.0,
        carbonMonoxide = 250.0,
        nitrogenDioxide = 15.0,
        sulphurDioxide = 4.0,
        usAqi = usAqi,
        europeanAqi = 25.0,
        aerosolOpticalDepth = 0.15
    )
}
