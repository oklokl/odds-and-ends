package com.krdonon.wweather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.TimeZone

class MultiCountryRegionAndTimezoneTest {

    private fun openAsset(fileName: String): File {
        val candidates = listOf(
            File("src/main/assets/$fileName"),
            File("app/src/main/assets/$fileName")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Missing asset file for unit test: $fileName (cwd=${File(".").absolutePath})")
    }

    private fun loadRealMultiCountryData(): MultiCountryRegions {
        val kr = openAsset("korea_regions.csv").inputStream().use { LocalRegionRepository.parseKoreaCsv(it) }
        val jp = openAsset("japan_regions.csv").inputStream().use { LocalRegionRepository.parseJapanCsv(it) }
        val us = openAsset("usa_regions.csv").inputStream().use { LocalRegionRepository.parseUsaCsv(it) }
        return MultiCountryRegions(
            linkedMapOf(
                RegionCountry.KR to kr,
                RegionCountry.JP to jp,
                RegionCountry.US to us
            )
        )
    }

    @Test
    fun countryOrder_isFixedKrJpUs() {
        assertEquals(
            listOf(RegionCountry.KR, RegionCountry.JP, RegionCountry.US),
            RegionCountry.ORDERED
        )
    }

    @Test
    fun csvAssets_parseAllCountriesCleanlyAndDeduplicateUsCityCounties() {
        val data = loadRealMultiCountryData()

        assertEquals(293, data.koreaRegions.size)
        assertEquals(1916, data.japanRegions.size)
        assertEquals(35538, data.usaRegions.size)

        // Quoted comma rows in US CSV must parse with accurate lat/lon
        val islamorada = data.usaRegions.firstOrNull {
            it.displayName.startsWith("Islamorada, Village of Islands")
        }
        assertTrue(islamorada != null)
        assertEquals("FL", islamorada!!.stateCode)
        assertEquals(24.987, islamorada.latitude, 0.001)
        assertEquals(-80.541206, islamorada.longitude, 0.001)

        val lynchburg = data.usaRegions.firstOrNull {
            it.displayName.startsWith("Lynchburg, Moore County")
        }
        assertTrue(lynchburg != null)
        assertEquals("TN", lynchburg!!.stateCode)

        // Independent cities / consolidated city-counties must not be duplicated between place and county
        assertEquals(1, data.usaRegions.count { it.name == "Baltimore city, MD" })
        assertEquals(1, data.usaRegions.count { it.name == "St. Louis city, MO" })
        assertEquals(1, data.usaRegions.count { it.name == "Radford city, VA" })
        assertEquals(1, data.usaRegions.count { it.name == "Carson City, NV" })

        // Same-state distinct places with identical official_name must remain distinguishable
        val kailuaHi = data.usaRegions.filter {
            it.stateCode == "HI" && it.displayName == "Kailua CDP"
        }
        assertEquals(2, kailuaHi.size)
        assertTrue(kailuaHi[0].name != kailuaHi[1].name)

        // Puerto Rico preserved under US
        assertTrue(data.usaRegions.any { it.stateCode == "PR" })
    }

    @Test
    fun searchAll_supportsKoreanJapaneseKanaHalfFullWidthAndUsCaseInsensitive() {
        val data = loadRealMultiCountryData()

        // Korea
        val krHits = LocalRegionRepository.searchAll(data, "강남")[RegionCountry.KR].orEmpty()
        assertTrue(krHits.any { it.name == "서울 강남구" })

        val krDupHits = LocalRegionRepository.searchAll(data, "고성")[RegionCountry.KR].orEmpty()
        assertTrue(krDupHits.any { it.name == "강원 고성군" })
        assertTrue(krDupHits.any { it.name == "경상 고성군" })

        // Japan: Kanji, Hiragana, Katakana, Half-width Katakana, Full-width space, and prefkana
        val jpKanji = LocalRegionRepository.searchAll(data, "札幌")[RegionCountry.JP].orEmpty()
        assertTrue(jpKanji.any { it.name == "北海道 札幌市" })

        val jpHiragana = LocalRegionRepository.searchAll(data, "さっぽろ")[RegionCountry.JP].orEmpty()
        assertTrue(jpHiragana.any { it.name == "北海道 札幌市" })

        val jpKatakana = LocalRegionRepository.searchAll(data, "サッポロ")[RegionCountry.JP].orEmpty()
        assertTrue(jpKatakana.any { it.name == "北海道 札幌市" })

        val jpHalfWidth = LocalRegionRepository.searchAll(data, "ｻｯﾎﾟﾛ")[RegionCountry.JP].orEmpty()
        assertTrue(jpHalfWidth.any { it.name == "北海道 札幌市" })

        val jpFullWidthSpace = LocalRegionRepository.searchAll(data, "東京都　渋谷")[RegionCountry.JP].orEmpty()
        assertTrue(jpFullWidthSpace.any { it.name == "東京都 渋谷区" })

        // Requested prefkana & multi-token Japanese queries
        val jpTokyoKanji = LocalRegionRepository.searchAll(data, "東京")[RegionCountry.JP].orEmpty()
        assertEquals(62, jpTokyoKanji.size)
        assertTrue(jpTokyoKanji.any { it.name == "東京都 渋谷区" })

        val jpTokyoHira = LocalRegionRepository.searchAll(data, "とうきょう")[RegionCountry.JP].orEmpty()
        assertEquals(62, jpTokyoHira.size)
        assertTrue(jpTokyoHira.any { it.name == "東京都 新宿区" })

        val jpTokyoKata = LocalRegionRepository.searchAll(data, "トウキョウ")[RegionCountry.JP].orEmpty()
        assertEquals(62, jpTokyoKata.size)

        val jpTokyoHalfKata = LocalRegionRepository.searchAll(data, "ﾄｳｷｮｳ")[RegionCountry.JP].orEmpty()
        assertEquals(62, jpTokyoHalfKata.size)

        val jpTokyoShibuya = LocalRegionRepository.searchAll(data, "とうきょう しぶや")[RegionCountry.JP].orEmpty()
        assertEquals(listOf("東京都 渋谷区"), jpTokyoShibuya.map { it.name })

        val jpHokkaido = LocalRegionRepository.searchAll(data, "ほっかいどう")[RegionCountry.JP].orEmpty()
        assertTrue(jpHokkaido.size >= 179)
        assertTrue(jpHokkaido.any { it.name == "北海道 札幌市" })

        val jpOsaka = LocalRegionRepository.searchAll(data, "おおさか")[RegionCountry.JP].orEmpty()
        assertTrue(jpOsaka.any { it.name == "大阪府 大阪市" })
        assertTrue(jpOsaka.any { it.name == "大阪府 堺市" })

        val jpOkinawa = LocalRegionRepository.searchAll(data, "おきなわ")[RegionCountry.JP].orEmpty()
        assertTrue(jpOkinawa.any { it.name == "沖縄県 那覇市" })

        // Duplicate Japanese city name disambiguated by prefecture
        val jpFuchu = LocalRegionRepository.searchAll(data, "府中市")[RegionCountry.JP].orEmpty()
        assertTrue(jpFuchu.any { it.name == "東京都 府中市" })
        assertTrue(jpFuchu.any { it.name == "広島県 府中市" })

        // USA: case-insensitive + state search + disambiguation
        val usLa = LocalRegionRepository.searchAll(data, "lOs AnGeLeS")[RegionCountry.US].orEmpty()
        assertTrue(usLa.isNotEmpty())
        assertEquals("Los Angeles city, CA", usLa.first().name)

        val usSpringfields = LocalRegionRepository.searchAll(data, "Springfield")[RegionCountry.US].orEmpty()
        assertTrue(usSpringfields.any { it.stateCode == "IL" })
        assertTrue(usSpringfields.any { it.stateCode == "MO" })
        assertTrue(usSpringfields.any { it.stateCode == "MA" })

        val usStateFull = LocalRegionRepository.searchAll(data, "California Orange County")[RegionCountry.US].orEmpty()
        assertTrue(usStateFull.any { it.name == "Orange County, CA" })
    }

    @Test
    fun forecastFormatters_handleDstAndMultiTimezoneCorrectly() {
        // 2026-11-01 00:30 EDT (UTC-4) -> 2026-11-01T04:30:00Z (US Fall Back day is 25 hours long!)
        // Adding 24h millis would wrongly stay on 2026-11-01 23:30 EST; Calendar.add gives 2026-11-02.
        val fallBackStartMs = 1793507400_000L // 2026-11-01T04:30:00Z -> 2026-11-01 00:30 EDT in America/New_York
        assertEquals(
            "2026-11-01",
            ForecastFormatters.currentLocationDateIso("America/New_York", -14400, fallBackStartMs)
        )
        assertEquals(
            "2026-11-02",
            ForecastFormatters.tomorrowLocationDateIso("America/New_York", -14400, fallBackStartMs)
        )

        // 2026-03-08 01:30 EST (UTC-5) -> 2026-03-08T06:30:00Z (US Spring Forward day is 23 hours long)
        val springForwardMs = 1772951400_000L
        assertEquals(
            "2026-03-08",
            ForecastFormatters.currentLocationDateIso("America/New_York", -18000, springForwardMs)
        )
        assertEquals(
            "2026-03-09",
            ForecastFormatters.tomorrowLocationDateIso("America/New_York", -18000, springForwardMs)
        )

        // Same UTC instant: 2026-06-15T05:00:00Z -> 14:00 in Tokyo (daytime), 01:00 in New York (night), 22:00 prev day in LA (night)
        val utcInstant = 1781499600_000L
        assertTrue(ForecastFormatters.isDaytimeInTimeZone("Asia/Tokyo", 32400, utcInstant))
        assertFalse(ForecastFormatters.isDaytimeInTimeZone("America/New_York", -14400, utcInstant))
        assertFalse(ForecastFormatters.isDaytimeInTimeZone("America/Los_Angeles", -25200, utcInstant))

        // Distinct US timezones resolve to distinct TimeZone objects
        val nyTz = ForecastFormatters.resolveTimeZone("America/New_York", -14400)
        val laTz = ForecastFormatters.resolveTimeZone("America/Los_Angeles", -25200)
        assertEquals("America/New_York", nyTz.id)
        assertEquals("America/Los_Angeles", laTz.id)
        assertFalse(nyTz.rawOffset == laTz.rawOffset)
        assertEquals(TimeZone.getTimeZone("Asia/Tokyo").id, ForecastFormatters.resolveTimeZone("Asia/Tokyo", 32400).id)
    }
}
