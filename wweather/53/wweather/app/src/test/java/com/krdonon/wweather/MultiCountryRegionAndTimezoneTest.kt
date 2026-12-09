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
    fun searchAll_usRankingAndAliasesWorkCorrectly() {
        val data = loadRealMultiCountryData()

        // New York: NY city must rank first, ahead of FL CDP
        val nyHits = LocalRegionRepository.searchAll(data, "New York")[RegionCountry.US].orEmpty()
        assertTrue(nyHits.size >= 2)
        assertEquals("New York city, NY", nyHits.first().name)
        val nyCityIdx = nyHits.indexOfFirst { it.name == "New York city, NY" }
        val nyFlIdx = nyHits.indexOfFirst { it.name == "New York CDP, FL" }
        assertTrue(nyCityIdx in 0 until nyFlIdx)

        // Aliases: NYC, LA, SF, Washington DC, Manhattan, Brooklyn, Queens, Bronx, Staten Island
        assertEquals(
            "New York city, NY",
            LocalRegionRepository.searchAll(data, "NYC")[RegionCountry.US].orEmpty().first().name
        )
        assertEquals(
            "Los Angeles city, CA",
            LocalRegionRepository.searchAll(data, "LA")[RegionCountry.US].orEmpty().first().name
        )
        assertEquals(
            "San Francisco city, CA",
            LocalRegionRepository.searchAll(data, "SF")[RegionCountry.US].orEmpty().first().name
        )
        assertEquals(
            "Washington city, DC",
            LocalRegionRepository.searchAll(data, "Washington DC")[RegionCountry.US].orEmpty().first().name
        )
        assertEquals(
            "Kings County, NY",
            LocalRegionRepository.searchAll(data, "Brooklyn")[RegionCountry.US].orEmpty().first().name
        )
        assertEquals(
            "Queens County, NY",
            LocalRegionRepository.searchAll(data, "Queens")[RegionCountry.US].orEmpty().first().name
        )
        assertEquals(
            "Bronx County, NY",
            LocalRegionRepository.searchAll(data, "Bronx")[RegionCountry.US].orEmpty().first().name
        )
        assertEquals(
            "Richmond County, NY",
            LocalRegionRepository.searchAll(data, "Staten Island")[RegionCountry.US].orEmpty().first().name
        )
        assertEquals(
            "New York County, NY",
            LocalRegionRepository.searchAll(data, "Manhattan")[RegionCountry.US].orEmpty().first().name
        )
        assertEquals(
            "Manhattan (New York County)",
            LocalRegionRepository.searchAll(data, "manhattan")[RegionCountry.US].orEmpty().first().displayName
        )
        assertEquals(
            "Los Angeles city, CA",
            LocalRegionRepository.searchAll(data, "Los Angeles")[RegionCountry.US].orEmpty().first().name
        )
        assertEquals(
            "San Francisco city, CA",
            LocalRegionRepository.searchAll(data, "San Francisco")[RegionCountry.US].orEmpty().first().name
        )

        // Unpopulated places remain searchable, and unrelated big cities do not pollute queries
        val adak = LocalRegionRepository.searchAll(data, "Adak")[RegionCountry.US].orEmpty()
        assertTrue(adak.any { it.name == "Adak city, AK" })
        val springfield = LocalRegionRepository.searchAll(data, "Springfield")[RegionCountry.US].orEmpty()
        assertFalse(springfield.any { it.name == "New York city, NY" })
        assertFalse(springfield.any { it.name == "Los Angeles city, CA" })
    }

    @Test
    fun usPostalCodes_parseNormalizeAndSearchCorrectly() {
        assertEquals("10001", RegionSearchNormalizer.parseUsPostalCodeQuery("10001"))
        assertEquals("10001", RegionSearchNormalizer.parseUsPostalCodeQuery("１０００１"))
        assertEquals("02108", RegionSearchNormalizer.parseUsPostalCodeQuery(" 02108 "))
        assertEquals(null, RegionSearchNormalizer.parseUsPostalCodeQuery("1000"))
        assertEquals(null, RegionSearchNormalizer.parseUsPostalCodeQuery("10001-1234"))
        assertEquals(null, RegionSearchNormalizer.parseUsPostalCodeQuery("100-0001"))

        val index = openAsset("usa_postal_codes.csv").inputStream().use {
            LocalRegionRepository.parseUsaPostalCsv(it)
        }
        assertTrue(index.uniquePostalCodeCount >= 41000)

        val nyc = index.findByPostalCode("10001", isEnglish = false)
        assertEquals(1, nyc.size)
        assertEquals("10001 New York, NY", nyc[0].name)
        assertEquals("US:ZIP:10001", nyc[0].savedId)
        assertEquals(40.7484, nyc[0].latitude, 0.01)
        assertEquals(-73.9967, nyc[0].longitude, 0.01)
        assertEquals(PostalCoordSource.GEONAMES_POSTAL, nyc[0].postalCoordSource)

        val bh = index.findByPostalCode("90210", isEnglish = true)
        assertEquals(1, bh.size)
        assertEquals("90210 Beverly Hills, CA", bh[0].name)

        val boston = index.findByPostalCode("02108", isEnglish = false)
        assertEquals(1, boston.size)
        assertEquals("02108 Boston, MA", boston[0].name)
        assertEquals("US:ZIP:02108", boston[0].savedId)

        val chicago = index.findByPostalCode("60601", isEnglish = false)
        assertEquals(1, chicago.size)
        assertEquals("60601 Chicago, IL", chicago[0].name)

        val seattle = index.findByPostalCode("98101", isEnglish = false)
        assertEquals(1, seattle.size)
        assertEquals("98101 Seattle, WA", seattle[0].name)

        // Multi-place ZIP code preserves all entries with distinct keys
        val multi = index.findByPostalCode("96860", isEnglish = false)
        assertEquals(2, multi.size)
        assertEquals(2, multi.map { it.uniqueKey() }.toSet().size)

        // US territory ZCTA supplement distinguished by coordinate_source
        val prZcta = index.findByPostalCode("00601", isEnglish = true)
        assertEquals(1, prZcta.size)
        assertEquals(PostalCoordSource.CENSUS_ZCTA_2026, prZcta[0].postalCoordSource)

        assertTrue(index.findByPostalCode("00000", isEnglish = false).isEmpty())
    }

    @Test
    fun japanPostalCodes_parseNormalizeAndSearchCorrectly() {
        assertEquals("1000001", RegionSearchNormalizer.parseJapanPostalCodeQuery("100-0001"))
        assertEquals("1000001", RegionSearchNormalizer.parseJapanPostalCodeQuery("1000001"))
        assertEquals("1000001", RegionSearchNormalizer.parseJapanPostalCodeQuery("１００－０００１"))
        assertEquals("0600001", RegionSearchNormalizer.parseJapanPostalCodeQuery(" 060-0001 "))
        assertEquals(null, RegionSearchNormalizer.parseJapanPostalCodeQuery("100"))
        assertEquals(null, RegionSearchNormalizer.parseJapanPostalCodeQuery("100001"))
        assertEquals(null, RegionSearchNormalizer.parseJapanPostalCodeQuery("100-000"))
        assertEquals(null, RegionSearchNormalizer.parseJapanPostalCodeQuery("10001"))

        val index = openAsset("japan_postal_codes.csv").inputStream().use {
            LocalRegionRepository.parseJapanPostalCsv(it)
        }
        assertEquals(120725, index.uniquePostalCodeCount)

        // Standard matches
        val chiyoda = index.findByPostalCode("1000001", isEnglish = false)
        assertEquals(1, chiyoda.size)
        assertEquals("100-0001 東京都 千代田区 千代田", chiyoda[0].name)
        assertEquals("JP:POSTAL:1000001:13101", chiyoda[0].savedId)
        assertTrue(chiyoda[0].isSelectable)
        assertEquals(PostalCoordSource.GEONAMES_POSTAL, chiyoda[0].postalCoordSource)

        val sapporo = index.findByPostalCode("0600001", isEnglish = false)
        assertEquals(1, sapporo.size)
        assertTrue(sapporo[0].name.startsWith("060-0001 北海道 札幌市中央区"))
        assertTrue(sapporo[0].isSelectable)

        val shibuya = index.findByPostalCode("1500002", isEnglish = false)
        assertEquals(1, shibuya.size)
        assertTrue(shibuya[0].name.startsWith("150-0002 東京都 渋谷区"))

        val umeda = index.findByPostalCode("5300001", isEnglish = false)
        assertEquals(1, umeda.size)
        assertEquals("530-0001 大阪府 大阪市北区 梅田", umeda[0].name)

        // Shared postal code across 2 municipalities (0040000)
        val shared = index.findByPostalCode("0040000", isEnglish = false)
        assertEquals(2, shared.size)
        assertEquals(setOf("JP:POSTAL:0040000:01108", "JP:POSTAL:0040000:01110"), shared.map { it.savedId }.toSet())
        assertTrue(shared.all { it.isSelectable })
        assertTrue(shared.all { it.postalCoordSource == PostalCoordSource.MUNICIPALITY_REPRESENTATIVE })
        assertTrue(shared.all { !it.name.contains("以下に掲載がない場合") })
        assertTrue(shared.all { it.secondaryName.contains("시·구·정·촌 대표 위치") })

        // Unavailable coordinates (4320000)
        val unavailable = index.findByPostalCode("4320000", isEnglish = true)
        assertEquals(3, unavailable.size)
        assertTrue(unavailable.none { it.isSelectable })
        assertTrue(unavailable.all { it.latitude.isNaN() && it.longitude.isNaN() })
        assertTrue(unavailable.all { it.secondaryName == "No coordinates available" })

        // Non-existent code
        assertTrue(index.findByPostalCode("0000000", isEnglish = false).isEmpty())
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

        // Short weekday labels for daily chart (2026-12-09 is Wednesday, 2026-12-13 is Sunday)
        assertEquals("수", ForecastFormatters.formatWeekdayShort("2026-12-09", isEnglish = false))
        assertEquals("Wed", ForecastFormatters.formatWeekdayShort("2026-12-09", isEnglish = true))
        assertEquals("12/9", ForecastFormatters.formatShortDateLabel("2026-12-09", isEnglish = false))
        assertFalse(ForecastFormatters.isSunday("2026-12-09"))
        assertTrue(ForecastFormatters.isSunday("2026-12-13"))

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
