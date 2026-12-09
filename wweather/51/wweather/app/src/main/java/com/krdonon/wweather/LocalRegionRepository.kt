package com.krdonon.wweather

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fixed display order of countries in the region picker regardless of app language.
 */
enum class RegionCountry(val code: String) {
    KR("KR"),
    JP("JP"),
    US("US");

    companion object {
        val ORDERED: List<RegionCountry> = listOf(KR, JP, US)

        fun fromCode(code: String?): RegionCountry? =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) }
    }
}

/**
 * Administrative region entry with GPS coordinates and pre-normalized search keys.
 */
data class LocalRegion(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val country: RegionCountry = RegionCountry.KR,
    val displayName: String = name,
    val secondaryName: String = "",
    val admin1: String = "",
    val stateCode: String = "",
    val regionType: String = "",
    val searchKey: String = RegionSearchNormalizer.normalizeForSearch(name),
    val searchCompactKey: String = RegionSearchNormalizer.compact(
        RegionSearchNormalizer.normalizeForSearch(name)
    ),
    val primaryMatchKey: String = RegionSearchNormalizer.normalizeForSearch(displayName)
) {
    fun uniqueKey(): String = "${country.code}|$name|$latitude|$longitude"
}

data class MultiCountryRegions(
    val byCountry: Map<RegionCountry, List<LocalRegion>>
) {
    val koreaRegions: List<LocalRegion> get() = byCountry[RegionCountry.KR].orEmpty()
    val japanRegions: List<LocalRegion> get() = byCountry[RegionCountry.JP].orEmpty()
    val usaRegions: List<LocalRegion> get() = byCountry[RegionCountry.US].orEmpty()

    fun regionsFor(country: RegionCountry): List<LocalRegion> = byCountry[country].orEmpty()
}

/**
 * Loads, caches, and searches KR, JP, and US administrative coordinate CSVs from assets.
 */
object LocalRegionRepository {

    private const val ASSET_KOREA = "korea_regions.csv"
    private const val ASSET_JAPAN = "japan_regions.csv"
    private const val ASSET_USA = "usa_regions.csv"

    private val loadMutex = Mutex()

    @Volatile
    private var cachedKorea: List<LocalRegion>? = null

    @Volatile
    private var cachedAll: MultiCountryRegions? = null

    /**
     * Reads Korean administrative regions (295 entries). Cached in memory after first load.
     */
    fun read(context: Context): List<LocalRegion> {
        cachedKorea?.let { return it }
        val loaded = try {
            context.assets.open(ASSET_KOREA).use { parseKoreaCsv(it) }
        } catch (_: Exception) {
            emptyList()
        }
        if (loaded.isNotEmpty()) {
            cachedKorea = loaded
        }
        return loaded
    }

    /**
     * Loads and caches all supported countries (KR, JP, US) off the main thread.
     */
    suspend fun loadAll(context: Context): MultiCountryRegions {
        cachedAll?.let { return it }
        return loadMutex.withLock {
            cachedAll?.let { return@withLock it }
            withContext(Dispatchers.IO) {
                val appContext = context.applicationContext
                val kr = cachedKorea ?: run {
                    val parsed = runCatching {
                        appContext.assets.open(ASSET_KOREA).use { parseKoreaCsv(it) }
                    }.getOrDefault(emptyList())
                    if (parsed.isNotEmpty()) cachedKorea = parsed
                    parsed
                }
                val jp = runCatching {
                    appContext.assets.open(ASSET_JAPAN).use { parseJapanCsv(it) }
                }.getOrDefault(emptyList())
                val us = runCatching {
                    appContext.assets.open(ASSET_USA).use { parseUsaCsv(it) }
                }.getOrDefault(emptyList())

                val result = MultiCountryRegions(
                    linkedMapOf(
                        RegionCountry.KR to kr,
                        RegionCountry.JP to jp,
                        RegionCountry.US to us
                    )
                )
                if (kr.isNotEmpty() || jp.isNotEmpty() || us.isNotEmpty()) {
                    cachedAll = result
                }
                result
            }
        }
    }

    /**
     * Filters regions for every country in fixed KR -> JP -> US order.
     * Ranks prefix/exact matches before substring matches so large countries return the most relevant hits first.
     */
    fun searchAll(
        data: MultiCountryRegions,
        rawQuery: String
    ): Map<RegionCountry, List<LocalRegion>> {
        val tokens = RegionSearchNormalizer.tokenizeQuery(rawQuery)
        val normQuery = tokens.joinToString(" ")
        val compactQuery = RegionSearchNormalizer.compact(normQuery)
        val out = LinkedHashMap<RegionCountry, List<LocalRegion>>(RegionCountry.ORDERED.size)

        for (country in RegionCountry.ORDERED) {
            val source = data.regionsFor(country)
            if (tokens.isEmpty()) {
                out[country] = source
                continue
            }
            val exactMatches = ArrayList<LocalRegion>()
            val prefixMatches = ArrayList<LocalRegion>()
            val otherMatches = ArrayList<LocalRegion>()

            for (region in source) {
                if (!matchesTokens(region, tokens)) continue
                when {
                    region.primaryMatchKey == normQuery ||
                        region.searchKey == normQuery ||
                        region.searchCompactKey == compactQuery -> exactMatches.add(region)
                    region.primaryMatchKey.startsWith(normQuery) ||
                        region.searchKey.startsWith(normQuery) -> prefixMatches.add(region)
                    else -> otherMatches.add(region)
                }
            }

            if (exactMatches.isEmpty() && prefixMatches.isEmpty()) {
                out[country] = otherMatches
            } else {
                val combined = ArrayList<LocalRegion>(
                    exactMatches.size + prefixMatches.size + otherMatches.size
                )
                combined.addAll(exactMatches)
                combined.addAll(prefixMatches)
                combined.addAll(otherMatches)
                out[country] = combined
            }
        }
        return out
    }

    private fun matchesTokens(
        region: LocalRegion,
        tokens: List<String>
    ): Boolean {
        if (tokens.size == 1) {
            val t = tokens[0]
            return region.searchKey.contains(t) || region.searchCompactKey.contains(t)
        }
        for (i in tokens.indices) {
            val t = tokens[i]
            if (!region.searchKey.contains(t) && !region.searchCompactKey.contains(t)) {
                return false
            }
        }
        return true
    }

    fun parseKoreaCsv(input: InputStream): List<LocalRegion> {
        return input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.drop(1).mapNotNull { line ->
                val fields = line.trim().split(',')
                if (fields.size < 5) return@mapNotNull null
                val lon = fields[3].trim().toDoubleOrNull() ?: return@mapNotNull null
                val lat = fields[4].trim().toDoubleOrNull() ?: return@mapNotNull null
                if (lat !in 32.0..40.0 || lon !in 124.0..132.0) return@mapNotNull null
                val province = fields[1].trim().removeSuffix("시")
                val city = fields[2].trim()
                val fullName = "$province $city".trim()
                val normSearch = RegionSearchNormalizer.normalizeForSearch(fullName)
                LocalRegion(
                    name = fullName,
                    latitude = lat,
                    longitude = lon,
                    country = RegionCountry.KR,
                    displayName = fullName,
                    secondaryName = "",
                    admin1 = province,
                    stateCode = "",
                    regionType = "kr",
                    searchKey = normSearch,
                    searchCompactKey = RegionSearchNormalizer.compact(normSearch),
                    primaryMatchKey = RegionSearchNormalizer.normalizeForSearch(city)
                )
            }.distinctBy { it.name }.sortedBy { it.name }.toList()
        }
    }

    fun parseJapanCsv(input: InputStream): List<LocalRegion> {
        return input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            val iterator = lines.iterator()
            if (!iterator.hasNext()) return@useLines emptyList()
            val headerFields = RegionSearchNormalizer.parseCsvLine(iterator.next().trim())
                .map { it.trim().lowercase(Locale.US) }

            fun colIndex(name: String, fallback: Int): Int {
                val idx = headerFields.indexOf(name)
                return if (idx >= 0) idx else fallback
            }

            val prefIdx = colIndex("pref", 1)
            val cityIdx = colIndex("city", 3)
            val cityKanaIdx = colIndex("citykana", 4)
            val latIdx = colIndex("lat", 5)
            val lonIdx = colIndex("lng", 6)
            val prefKanaIdx = colIndex("prefkana", 10)
            val minRequired = maxOf(prefIdx, cityIdx, latIdx, lonIdx)

            val results = ArrayList<LocalRegion>(2000)
            val seenNames = HashSet<String>(2000)

            while (iterator.hasNext()) {
                val line = iterator.next().trim()
                if (line.isEmpty()) continue
                val fields = RegionSearchNormalizer.parseCsvLine(line)
                if (fields.size <= minRequired) continue
                val pref = fields.getOrNull(prefIdx)?.trim().orEmpty()
                val city = fields.getOrNull(cityIdx)?.trim().orEmpty()
                val cityKana = fields.getOrNull(cityKanaIdx)?.trim().orEmpty()
                val prefKana = fields.getOrNull(prefKanaIdx)?.trim().orEmpty()
                val lat = fields.getOrNull(latIdx)?.trim()?.toDoubleOrNull() ?: continue
                val lon = fields.getOrNull(lonIdx)?.trim()?.toDoubleOrNull() ?: continue
                if (pref.isEmpty() || city.isEmpty()) continue
                if (lat !in 20.0..46.0 || lon !in 122.0..154.0) continue

                val fullName = "$pref $city"
                if (!seenNames.add(fullName)) continue

                val secondary = if (cityKana.isNotEmpty()) "$pref · $cityKana" else pref
                val searchRaw = listOf(pref, city, prefKana, cityKana)
                    .filter { it.isNotEmpty() }
                    .joinToString(" ")
                val normSearch = RegionSearchNormalizer.normalizeForSearch(searchRaw)
                val primaryNorm = RegionSearchNormalizer.normalizeForSearch(city)
                results.add(
                    LocalRegion(
                        name = fullName,
                        latitude = lat,
                        longitude = lon,
                        country = RegionCountry.JP,
                        displayName = city,
                        secondaryName = secondary,
                        admin1 = pref,
                        stateCode = "",
                        regionType = "jp",
                        searchKey = normSearch,
                        searchCompactKey = RegionSearchNormalizer.compact(normSearch),
                        primaryMatchKey = primaryNorm
                    )
                )
            }
            results
        }
    }

    fun parseUsaCsv(input: InputStream): List<LocalRegion> {
        data class RawUsRow(
            val stateCode: String,
            val state: String,
            val shortName: String,
            val officialName: String,
            val regionType: String,
            val lat: Double,
            val lon: Double
        )

        val rows = ArrayList<RawUsRow>(36_000)
        val nameCounts = HashMap<String, Int>(36_000)

        input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.drop(1).forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty()) return@forEach
                val fields = RegionSearchNormalizer.parseCsvLine(line)
                if (fields.size < 9) return@forEach
                val stateCode = fields[1].trim()
                val state = fields[2].trim()
                val shortName = fields[3].trim()
                val officialName = fields[4].trim().ifEmpty { shortName }
                val regionType = fields[5].trim()
                val lat = fields[7].trim().toDoubleOrNull() ?: return@forEach
                val lon = fields[8].trim().toDoubleOrNull() ?: return@forEach
                if (officialName.isEmpty() || stateCode.isEmpty()) return@forEach
                if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return@forEach

                val dupKey = "$stateCode|${officialName.lowercase(Locale.US)}"
                nameCounts[dupKey] = (nameCounts[dupKey] ?: 0) + 1
                rows.add(RawUsRow(stateCode, state, shortName, officialName, regionType, lat, lon))
            }
        }

        val regions = ArrayList<LocalRegion>(rows.size)
        for (row in rows) {
            val dupKey = "${row.stateCode}|${row.officialName.lowercase(Locale.US)}"
            val isSameStateDup = (nameCounts[dupKey] ?: 0) > 1
            val storedName: String
            val secondary: String
            if (isSameStateDup) {
                val coordTag = String.format(Locale.US, "%.2f, %.2f", row.lat, row.lon)
                storedName = "${row.officialName}, ${row.stateCode} ($coordTag)"
                secondary = "${row.state} (${row.stateCode}) · $coordTag"
            } else {
                storedName = "${row.officialName}, ${row.stateCode}"
                secondary = "${row.state} (${row.stateCode})"
            }
            val searchRaw = "${row.officialName} ${row.shortName} ${row.state} ${row.stateCode}"
            val normSearch = RegionSearchNormalizer.normalizeForSearch(searchRaw)
            val primaryNorm = RegionSearchNormalizer.normalizeForSearch(row.shortName)
            regions.add(
                LocalRegion(
                    name = storedName,
                    latitude = row.lat,
                    longitude = row.lon,
                    country = RegionCountry.US,
                    displayName = row.officialName,
                    secondaryName = secondary,
                    admin1 = row.state,
                    stateCode = row.stateCode,
                    regionType = row.regionType,
                    searchKey = normSearch,
                    searchCompactKey = RegionSearchNormalizer.compact(normSearch),
                    primaryMatchKey = primaryNorm
                )
            )
        }
        return regions
    }

    fun nearest(regions: List<LocalRegion>, lat: Double, lon: Double): LocalRegion? =
        regions.minByOrNull { r ->
            val dLat = Math.toRadians(r.latitude - lat)
            val dLon = Math.toRadians(r.longitude - lon)
            val a = sin(dLat / 2).let { it * it } +
                cos(Math.toRadians(lat)) * cos(Math.toRadians(r.latitude)) *
                sin(dLon / 2).let { it * it }
            2.0 * atan2(sqrt(a.coerceIn(0.0, 1.0)), sqrt((1 - a).coerceIn(0.0, 1.0)))
        }
}
