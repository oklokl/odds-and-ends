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

enum class PostalCoordSource {
    GEONAMES_POSTAL,
    MUNICIPALITY_REPRESENTATIVE,
    CENSUS_ZCTA_2026,
    UNAVAILABLE;

    companion object {
        fun fromCsv(raw: String): PostalCoordSource = when (raw.trim().lowercase(Locale.ROOT)) {
            "geonames_postal" -> GEONAMES_POSTAL
            "municipality_representative" -> MUNICIPALITY_REPRESENTATIVE
            "census_zcta_2026" -> CENSUS_ZCTA_2026
            else -> UNAVAILABLE
        }
    }
}

data class UsSearchMeta(
    val shortNameKey: String,
    val officialNameKey: String,
    val displayNameKey: String,
    val stateKey: String,
    val stateCodeKey: String,
    val aliasKeys: List<String>,
    val placeSearchKey: String,
    val population: Long?,
    val searchPriority: Int,
    val geoid: String
)

/**
 * Administrative region or postal entry with GPS coordinates and pre-normalized search keys.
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
    val primaryMatchKey: String = RegionSearchNormalizer.normalizeForSearch(displayName),
    val savedId: String? = null,
    val isSelectable: Boolean = true,
    val postalCoordSource: PostalCoordSource? = null,
    val usMeta: UsSearchMeta? = null
) {
    fun uniqueKey(): String = savedId ?: "${country.code}|$name|$latitude|$longitude"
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
 * Compact in-memory index for Japanese postal codes (120,882 rows), loaded lazily on IO thread.
 * Single-municipality postal codes store a [JapanPostalEntry] directly; shared codes store a list.
 */
class JapanPostalIndex internal constructor(
    private val entriesByCode: Map<String, Any>
) {
    internal class JapanPostalEntry(
        val postalCode: String,
        val municipalityCode: String,
        val pref: String,
        val city: String,
        val town: String,
        val townKana: String,
        val latitude: Double,
        val longitude: Double,
        val coordSource: PostalCoordSource
    )

    val uniquePostalCodeCount: Int get() = entriesByCode.size

    fun findByPostalCode(postalCode7: String, isEnglish: Boolean): List<LocalRegion> {
        val raw = entriesByCode[postalCode7] ?: return emptyList()
        return when (raw) {
            is JapanPostalEntry -> listOf(toLocalRegion(raw, isEnglish))
            is List<*> -> raw.filterIsInstance<JapanPostalEntry>().map { toLocalRegion(it, isEnglish) }
            else -> emptyList()
        }
    }

    private fun toLocalRegion(entry: JapanPostalEntry, isEnglish: Boolean): LocalRegion {
        val formattedCode = "${entry.postalCode.substring(0, 3)}-${entry.postalCode.substring(3, 7)}"
        val rawTownParts = if (entry.town.isEmpty()) emptyList() else entry.town.split('|')
        val rawTownKanaParts = if (entry.townKana.isEmpty()) emptyList() else entry.townKana.split('|')

        val keptTownParts = ArrayList<String>(rawTownParts.size)
        val keptKanaParts = ArrayList<String>(rawTownParts.size)
        for (i in rawTownParts.indices) {
            val part = rawTownParts[i].trim()
            if (part.isEmpty() || isSpecialJapanPostTown(part, entry.city)) continue
            keptTownParts.add(part)
            val kana = rawTownKanaParts.getOrNull(i)?.trim().orEmpty()
            if (kana.isNotEmpty()) {
                keptKanaParts.add(kana)
            }
        }

        val townSingleLine = keptTownParts.joinToString(" · ")
        val fullName = if (townSingleLine.isNotEmpty()) {
            "$formattedCode ${entry.pref} ${entry.city} $townSingleLine"
        } else {
            "$formattedCode ${entry.pref} ${entry.city}"
        }
        val displayAddress = if (keptTownParts.size > 1) {
            "$formattedCode ${entry.pref} ${entry.city}\n$townSingleLine"
        } else {
            fullName
        }

        val hasCoords = entry.coordSource != PostalCoordSource.UNAVAILABLE &&
            entry.latitude.isFinite() &&
            entry.longitude.isFinite() &&
            entry.latitude in 20.0..46.0 &&
            entry.longitude in 122.0..154.0

        val coordNote = when {
            !hasCoords ->
                if (isEnglish) "No coordinates available" else "좌표 정보 없음"
            entry.coordSource == PostalCoordSource.MUNICIPALITY_REPRESENTATIVE ->
                if (isEnglish) "Municipality representative location" else "시·구·정·촌 대표 위치"
            else ->
                if (isEnglish) "Approx. postal coordinates (GeoNames)" else "우편번호 근사 좌표 (GeoNames)"
        }
        val kanaPrefix = keptKanaParts.joinToString(" · ")
        val secondary = if (hasCoords && kanaPrefix.isNotEmpty()) {
            "$kanaPrefix · $coordNote"
        } else {
            coordNote
        }

        return LocalRegion(
            name = fullName,
            latitude = if (hasCoords) entry.latitude else Double.NaN,
            longitude = if (hasCoords) entry.longitude else Double.NaN,
            country = RegionCountry.JP,
            displayName = displayAddress,
            secondaryName = secondary,
            admin1 = entry.pref,
            stateCode = entry.municipalityCode,
            regionType = "jp_postal",
            searchKey = entry.postalCode,
            searchCompactKey = entry.postalCode,
            primaryMatchKey = entry.postalCode,
            savedId = "JP:POSTAL:${entry.postalCode}:${entry.municipalityCode}",
            isSelectable = hasCoords,
            postalCoordSource = entry.coordSource
        )
    }

    private fun isSpecialJapanPostTown(part: String, city: String): Boolean {
        if (part == "以下に掲載がない場合") return true
        if (part.endsWith("の次に番地がくる場合")) return true
        if (part == "一円") return true
        if (city.isNotEmpty() && part == "${city}一円") return true
        return false
    }
}

/**
 * Compact in-memory index for US 5-digit postal codes (41,639 rows), loaded lazily on IO thread.
 * Single-entry ZIP codes store a [UsaPostalEntry] directly; multi-entry codes store a list.
 */
class UsaPostalIndex internal constructor(
    private val entriesByCode: Map<String, Any>
) {
    internal class UsaPostalEntry(
        val postalCode: String,
        val stateCode: String,
        val state: String,
        val city: String,
        val latitude: Double,
        val longitude: Double,
        val coordSource: PostalCoordSource
    )

    val uniquePostalCodeCount: Int get() = entriesByCode.size

    fun findByPostalCode(postalCode5: String, isEnglish: Boolean): List<LocalRegion> {
        val raw = entriesByCode[postalCode5] ?: return emptyList()
        return when (raw) {
            is UsaPostalEntry -> listOf(toLocalRegion(raw, isEnglish, singleEntry = true))
            is List<*> -> {
                val list = raw.filterIsInstance<UsaPostalEntry>()
                val single = list.size <= 1
                list.map { toLocalRegion(it, isEnglish, singleEntry = single) }
            }
            else -> emptyList()
        }
    }

    private fun toLocalRegion(
        entry: UsaPostalEntry,
        isEnglish: Boolean,
        singleEntry: Boolean
    ): LocalRegion {
        val fullName = when {
            entry.city.isNotEmpty() && entry.stateCode.isNotEmpty() ->
                "${entry.postalCode} ${entry.city}, ${entry.stateCode}"
            entry.city.isNotEmpty() ->
                "${entry.postalCode} ${entry.city}"
            else ->
                if (isEnglish) "${entry.postalCode} (US Territory ZCTA)" else "${entry.postalCode} (미국령 ZCTA)"
        }

        val stateLabel = when {
            entry.state.isNotEmpty() && entry.stateCode.isNotEmpty() -> "${entry.state} (${entry.stateCode})"
            entry.state.isNotEmpty() -> entry.state
            else -> entry.stateCode
        }
        val sourceNote = when (entry.coordSource) {
            PostalCoordSource.CENSUS_ZCTA_2026 ->
                if (isEnglish) "US Census 2026 ZCTA (Approx. ZIP area)" else "US Census 2026 ZCTA (우편번호 근사 영역)"
            else ->
                if (isEnglish) "Postal coordinates (GeoNames)" else "우편번호 좌표 (GeoNames)"
        }
        val secondary = if (stateLabel.isNotEmpty()) "$stateLabel · $sourceNote" else sourceNote

        val savedId = if (singleEntry) {
            "US:ZIP:${entry.postalCode}"
        } else {
            val sc = entry.stateCode.ifEmpty { "NA" }
            val ct = entry.city.ifEmpty { "ZCTA" }
            "US:ZIP:${entry.postalCode}:$sc:$ct"
        }

        return LocalRegion(
            name = fullName,
            latitude = entry.latitude,
            longitude = entry.longitude,
            country = RegionCountry.US,
            displayName = fullName,
            secondaryName = secondary,
            admin1 = entry.state,
            stateCode = entry.stateCode,
            regionType = "us_postal",
            searchKey = entry.postalCode,
            searchCompactKey = entry.postalCode,
            primaryMatchKey = entry.postalCode,
            savedId = savedId,
            isSelectable = true,
            postalCoordSource = entry.coordSource
        )
    }
}

/**
 * Loads, caches, and searches KR, JP, and US administrative coordinate CSVs from assets,
 * and lazily loads the Japanese postal code index only when a postal code query is executed.
 */
object LocalRegionRepository {

    private const val ASSET_KOREA = "korea_regions.csv"
    private const val ASSET_JAPAN = "japan_regions.csv"
    private const val ASSET_USA = "usa_regions.csv"
    private const val ASSET_JAPAN_POSTAL = "japan_postal_codes.csv"
    private const val ASSET_USA_POSTAL = "usa_postal_codes.csv"

    private val loadMutex = Mutex()
    private val postalLoadMutex = Mutex()
    private val usPostalLoadMutex = Mutex()

    @Volatile
    private var cachedKorea: List<LocalRegion>? = null

    @Volatile
    private var cachedAll: MultiCountryRegions? = null

    @Volatile
    private var cachedJapanPostalIndex: JapanPostalIndex? = null

    @Volatile
    private var cachedUsaPostalIndex: UsaPostalIndex? = null

    /**
     * Reads Korean administrative regions (293 entries). Cached in memory after first load.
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
     * Intentionally does NOT load the 19MB Japanese postal CSV at startup.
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
     * Lazily loads and indexes [ASSET_JAPAN_POSTAL] once on IO dispatcher on first postal search.
     */
    suspend fun loadJapanPostalIndex(context: Context): JapanPostalIndex {
        cachedJapanPostalIndex?.let { return it }
        return postalLoadMutex.withLock {
            cachedJapanPostalIndex?.let { return@withLock it }
            withContext(Dispatchers.IO) {
                val appContext = context.applicationContext
                val index = runCatching {
                    appContext.assets.open(ASSET_JAPAN_POSTAL).use { parseJapanPostalCsv(it) }
                }.getOrElse { JapanPostalIndex(emptyMap()) }
                if (index.uniquePostalCodeCount > 0) {
                    cachedJapanPostalIndex = index
                }
                index
            }
        }
    }

    suspend fun searchJapanPostal(
        context: Context,
        postalCode7: String,
        isEnglish: Boolean
    ): List<LocalRegion> {
        val index = loadJapanPostalIndex(context)
        return index.findByPostalCode(postalCode7, isEnglish)
    }

    /**
     * Lazily loads and indexes [ASSET_USA_POSTAL] once on IO dispatcher on first US ZIP search.
     */
    suspend fun loadUsaPostalIndex(context: Context): UsaPostalIndex {
        cachedUsaPostalIndex?.let { return it }
        return usPostalLoadMutex.withLock {
            cachedUsaPostalIndex?.let { return@withLock it }
            withContext(Dispatchers.IO) {
                val appContext = context.applicationContext
                val index = runCatching {
                    appContext.assets.open(ASSET_USA_POSTAL).use { parseUsaPostalCsv(it) }
                }.getOrElse { UsaPostalIndex(emptyMap()) }
                if (index.uniquePostalCodeCount > 0) {
                    cachedUsaPostalIndex = index
                }
                index
            }
        }
    }

    suspend fun searchUsaPostal(
        context: Context,
        postalCode5: String,
        isEnglish: Boolean
    ): List<LocalRegion> {
        val index = loadUsaPostalIndex(context)
        return index.findByPostalCode(postalCode5, isEnglish)
    }

    /**
     * Filters regions for every country in fixed KR -> JP -> US order.
     * Ranks exact/prefix/population/priority matches appropriately for each country.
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
            if (country == RegionCountry.US) {
                out[country] = searchUsaRegions(source, tokens, normQuery)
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

    private data class UsRankedHit(
        val region: LocalRegion,
        val tier: Int,
        val subRank: Int
    )

    private fun searchUsaRegions(
        source: List<LocalRegion>,
        tokens: List<String>,
        cleanQuery: String
    ): List<LocalRegion> {
        val hits = ArrayList<UsRankedHit>(256)
        val multiToken = tokens.size > 1

        for (region in source) {
            if (!matchesTokens(region, tokens)) continue
            val m = region.usMeta
            if (m == null) {
                val tier = when {
                    region.primaryMatchKey == cleanQuery || region.searchKey == cleanQuery -> 0
                    region.primaryMatchKey.startsWith(cleanQuery) || region.searchKey.startsWith(cleanQuery) -> 1
                    else -> 2
                }
                hits.add(UsRankedHit(region, tier, 0))
                continue
            }

            val exactNameOrAlias = m.shortNameKey == cleanQuery ||
                m.displayNameKey == cleanQuery ||
                m.aliasKeys.any { it == cleanQuery }
            val exactOfficial = !exactNameOrAlias && m.officialNameKey == cleanQuery
            val exactPlaceAndState = !exactNameOrAlias && !exactOfficial && multiToken && (
                "${m.shortNameKey} ${m.stateCodeKey}" == cleanQuery ||
                    "${m.shortNameKey} ${m.stateKey}" == cleanQuery ||
                    "${m.displayNameKey} ${m.stateCodeKey}" == cleanQuery ||
                    "${m.displayNameKey} ${m.stateKey}" == cleanQuery ||
                    "${m.officialNameKey} ${m.stateCodeKey}" == cleanQuery ||
                    "${m.officialNameKey} ${m.stateKey}" == cleanQuery ||
                    m.aliasKeys.any { alias ->
                        "$alias ${m.stateCodeKey}" == cleanQuery || "$alias ${m.stateKey}" == cleanQuery
                    }
                )

            if (exactNameOrAlias || exactOfficial || exactPlaceAndState) {
                val sub = when {
                    exactNameOrAlias -> 0
                    exactOfficial -> 1
                    else -> 2
                }
                hits.add(UsRankedHit(region, tier = 0, subRank = sub))
                continue
            }

            val prefixMatch = m.shortNameKey.startsWith(cleanQuery) ||
                m.displayNameKey.startsWith(cleanQuery) ||
                m.officialNameKey.startsWith(cleanQuery) ||
                m.aliasKeys.any { it.startsWith(cleanQuery) }
            if (prefixMatch) {
                val wordBoundaryPrefix = hasWordBoundaryPrefix(m.shortNameKey, cleanQuery) ||
                    hasWordBoundaryPrefix(m.displayNameKey, cleanQuery) ||
                    m.aliasKeys.any { hasWordBoundaryPrefix(it, cleanQuery) }
                hits.add(UsRankedHit(region, tier = 1, subRank = if (wordBoundaryPrefix) 0 else 1))
                continue
            }

            var placeTokenHits = 0
            for (i in tokens.indices) {
                if (m.placeSearchKey.contains(tokens[i])) {
                    placeTokenHits++
                }
            }
            if (placeTokenHits > 0) {
                val allInPlace = placeTokenHits == tokens.size
                val sub = if (allInPlace) {
                    val wordHit = tokens.all { containsWholeWord(m.placeSearchKey, it) }
                    if (wordHit) 0 else 1
                } else {
                    2
                }
                hits.add(UsRankedHit(region, tier = 2, subRank = sub))
            } else {
                val stateSub = when {
                    m.stateCodeKey == cleanQuery || m.stateKey == cleanQuery -> 0
                    m.stateKey.startsWith(cleanQuery) -> 1
                    else -> 2
                }
                hits.add(UsRankedHit(region, tier = 3, subRank = stateSub))
            }
        }

        if (hits.size <= 1) {
            return hits.map { it.region }
        }

        hits.sortWith { a, b ->
            if (a.tier != b.tier) return@sortWith a.tier.compareTo(b.tier)
            if (a.subRank != b.subRank) return@sortWith a.subRank.compareTo(b.subRank)

            val ma = a.region.usMeta
            val mb = b.region.usMeta
            if (ma != null && mb != null) {
                val popA = ma.population
                val popB = mb.population
                val hasPopA = popA != null
                val hasPopB = popB != null
                if (hasPopA != hasPopB) {
                    return@sortWith if (hasPopA) -1 else 1
                }
                if (popA != null && popB != null) {
                    if (popA != popB) return@sortWith popB.compareTo(popA)
                    if (ma.searchPriority != mb.searchPriority) {
                        return@sortWith mb.searchPriority.compareTo(ma.searchPriority)
                    }
                    val typeA = if (a.region.regionType.equals("place", ignoreCase = true)) 0 else 1
                    val typeB = if (b.region.regionType.equals("place", ignoreCase = true)) 0 else 1
                    if (typeA != typeB) return@sortWith typeA.compareTo(typeB)
                } else {
                    if (ma.searchPriority != mb.searchPriority) {
                        return@sortWith mb.searchPriority.compareTo(ma.searchPriority)
                    }
                    val typeA = if (a.region.regionType.equals("place", ignoreCase = true)) 0 else 1
                    val typeB = if (b.region.regionType.equals("place", ignoreCase = true)) 0 else 1
                    if (typeA != typeB) return@sortWith typeA.compareTo(typeB)
                }
            }

            val nameCmp = a.region.displayName.compareTo(b.region.displayName, ignoreCase = true)
            if (nameCmp != 0) return@sortWith nameCmp
            val stateCmp = a.region.stateCode.compareTo(b.region.stateCode)
            if (stateCmp != 0) return@sortWith stateCmp
            (ma?.geoid ?: "").compareTo(mb?.geoid ?: "")
        }

        val out = ArrayList<LocalRegion>(hits.size)
        for (i in hits.indices) {
            out.add(hits[i].region)
        }
        return out
    }

    private fun hasWordBoundaryPrefix(text: String, prefix: String): Boolean {
        if (!text.startsWith(prefix)) return false
        if (text.length == prefix.length) return true
        val next = text[prefix.length]
        return next == ' ' || next == '-' || next == '(' || next == '/'
    }

    private fun containsWholeWord(haystack: String, word: String): Boolean {
        if (word.isEmpty()) return false
        var start = 0
        while (true) {
            val idx = haystack.indexOf(word, start)
            if (idx < 0) return false
            val leftOk = idx == 0 || !haystack[idx - 1].isLetterOrDigit()
            val end = idx + word.length
            val rightOk = end == haystack.length || !haystack[end].isLetterOrDigit()
            if (leftOk && rightOk) return true
            start = idx + 1
        }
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
                .map { it.trim().lowercase(Locale.ROOT) }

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

    fun parseJapanPostalCsv(input: InputStream): JapanPostalIndex {
        return input.bufferedReader(Charsets.UTF_8).use { reader ->
            val headerLine = reader.readLine()?.trim() ?: return@use JapanPostalIndex(emptyMap())
            val headerFields = RegionSearchNormalizer.parseCsvLine(headerLine)
                .map { it.trim().lowercase(Locale.ROOT) }

            fun colIndex(name: String, fallback: Int): Int {
                val idx = headerFields.indexOf(name)
                return if (idx >= 0) idx else fallback
            }

            val postalIdx = colIndex("postal_code", 1)
            val muniIdx = colIndex("municipality_code", 2)
            val prefIdx = colIndex("pref", 3)
            val cityIdx = colIndex("city", 5)
            val townIdx = colIndex("town", 7)
            val townKanaIdx = colIndex("townkana", 8)
            val latIdx = colIndex("latitude", 9)
            val lonIdx = colIndex("longitude", 10)
            val coordSourceIdx = colIndex("coordinate_source", 11)
            val minRequired = maxOf(postalIdx, muniIdx, prefIdx, cityIdx, coordSourceIdx)

            val map = HashMap<String, Any>(131_072)
            val seenKeys = HashSet<String>(131_072)
            val internPref = HashMap<String, String>(64)
            val internCity = HashMap<String, String>(2048)
            val internMuni = HashMap<String, String>(2048)

            fun intern(cache: HashMap<String, String>, value: String): String {
                return cache.getOrPut(value) { value }
            }

            while (true) {
                val rawLine = reader.readLine() ?: break
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                val fields = RegionSearchNormalizer.parseCsvLine(line)
                if (fields.size <= minRequired) continue

                val postalCode = fields[postalIdx].trim()
                if (postalCode.length != 7) continue
                val muniCode = intern(internMuni, fields[muniIdx].trim())
                if (muniCode.isEmpty()) continue
                val pref = intern(internPref, fields[prefIdx].trim())
                val city = intern(internCity, fields[cityIdx].trim())
                if (pref.isEmpty() || city.isEmpty()) continue

                val rowKey = "$postalCode|$muniCode"
                if (!seenKeys.add(rowKey)) continue

                val town = fields.getOrNull(townIdx)?.trim().orEmpty()
                val townKana = fields.getOrNull(townKanaIdx)?.trim().orEmpty()
                val lat = fields.getOrNull(latIdx)?.trim()?.toDoubleOrNull() ?: Double.NaN
                val lon = fields.getOrNull(lonIdx)?.trim()?.toDoubleOrNull() ?: Double.NaN
                val coordSource = PostalCoordSource.fromCsv(fields.getOrNull(coordSourceIdx).orEmpty())

                val entry = JapanPostalIndex.JapanPostalEntry(
                    postalCode = postalCode,
                    municipalityCode = muniCode,
                    pref = pref,
                    city = city,
                    town = town,
                    townKana = townKana,
                    latitude = lat,
                    longitude = lon,
                    coordSource = coordSource
                )

                val existing = map[postalCode]
                when (existing) {
                    null -> map[postalCode] = entry
                    is JapanPostalIndex.JapanPostalEntry -> {
                        val list = ArrayList<JapanPostalIndex.JapanPostalEntry>(2)
                        list.add(existing)
                        list.add(entry)
                        map[postalCode] = list
                    }
                    is ArrayList<*> -> {
                        @Suppress("UNCHECKED_CAST")
                        (existing as ArrayList<JapanPostalIndex.JapanPostalEntry>).add(entry)
                    }
                }
            }
            JapanPostalIndex(map)
        }
    }

    fun parseUsaPostalCsv(input: InputStream): UsaPostalIndex {
        return input.bufferedReader(Charsets.UTF_8).use { reader ->
            val headerLine = reader.readLine()?.trim() ?: return@use UsaPostalIndex(emptyMap())
            val headerFields = RegionSearchNormalizer.parseCsvLine(headerLine)
                .map { it.trim().lowercase(Locale.ROOT) }

            fun colIndex(name: String, fallback: Int): Int {
                val idx = headerFields.indexOf(name)
                return if (idx >= 0) idx else fallback
            }

            val postalIdx = colIndex("postal_code", 1)
            val stateCodeIdx = colIndex("state_code", 2)
            val stateIdx = colIndex("state", 3)
            val cityIdx = colIndex("city", 4)
            val latIdx = colIndex("latitude", 5)
            val lonIdx = colIndex("longitude", 6)
            val coordSourceIdx = headerFields.indexOf("coordinate_source")
            val minRequired = maxOf(postalIdx, stateCodeIdx, stateIdx, cityIdx, latIdx, lonIdx)

            val map = HashMap<String, Any>(45_000)
            val internStateCode = HashMap<String, String>(64)
            val internState = HashMap<String, String>(64)
            val internCity = HashMap<String, String>(24_000)

            fun intern(cache: HashMap<String, String>, value: String): String {
                return if (value.isEmpty()) "" else cache.getOrPut(value) { value }
            }

            while (true) {
                val rawLine = reader.readLine() ?: break
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                val fields = RegionSearchNormalizer.parseCsvLine(line)
                if (fields.size <= minRequired) continue

                val postalCode = fields[postalIdx].trim()
                if (postalCode.length != 5) continue
                val lat = fields[latIdx].trim().toDoubleOrNull() ?: continue
                val lon = fields[lonIdx].trim().toDoubleOrNull() ?: continue
                if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue

                val stateCode = intern(internStateCode, fields[stateCodeIdx].trim())
                val state = intern(internState, fields[stateIdx].trim())
                val city = intern(internCity, fields[cityIdx].trim())
                val coordSource = if (coordSourceIdx >= 0) {
                    PostalCoordSource.fromCsv(fields.getOrNull(coordSourceIdx).orEmpty())
                } else {
                    PostalCoordSource.GEONAMES_POSTAL
                }

                val entry = UsaPostalIndex.UsaPostalEntry(
                    postalCode = postalCode,
                    stateCode = stateCode,
                    state = state,
                    city = city,
                    latitude = lat,
                    longitude = lon,
                    coordSource = coordSource
                )

                val existing = map[postalCode]
                when (existing) {
                    null -> map[postalCode] = entry
                    is UsaPostalIndex.UsaPostalEntry -> {
                        val list = ArrayList<UsaPostalIndex.UsaPostalEntry>(2)
                        list.add(existing)
                        list.add(entry)
                        map[postalCode] = list
                    }
                    is ArrayList<*> -> {
                        @Suppress("UNCHECKED_CAST")
                        (existing as ArrayList<UsaPostalIndex.UsaPostalEntry>).add(entry)
                    }
                }
            }
            UsaPostalIndex(map)
        }
    }

    fun parseUsaCsv(input: InputStream): List<LocalRegion> {
        data class RawUsRow(
            val stateCode: String,
            val state: String,
            val shortName: String,
            val officialName: String,
            val regionType: String,
            val geoid: String,
            val lat: Double,
            val lon: Double,
            val population: Long?,
            val aliasesRaw: String,
            val displayNameRaw: String,
            val searchPriority: Int
        )

        val rows = ArrayList<RawUsRow>(36_000)
        val placeOfficialKeys = HashSet<String>(36_000)
        val placeShortKeys = HashSet<String>(36_000)

        input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            val iterator = lines.iterator()
            if (!iterator.hasNext()) return@useLines
            val headerFields = RegionSearchNormalizer.parseCsvLine(iterator.next().trim())
                .map { it.trim().lowercase(Locale.ROOT) }

            fun colIndex(name: String, fallback: Int): Int {
                val idx = headerFields.indexOf(name)
                return if (idx >= 0) idx else fallback
            }

            fun optColIndex(name: String): Int = headerFields.indexOf(name)

            val stateCodeIdx = colIndex("state_code", 1)
            val stateIdx = colIndex("state", 2)
            val nameIdx = colIndex("name", 3)
            val officialIdx = colIndex("official_name", 4)
            val typeIdx = colIndex("region_type", 5)
            val geoidIdx = colIndex("geoid", 6)
            val latIdx = colIndex("latitude", 7)
            val lonIdx = colIndex("longitude", 8)
            val popIdx = optColIndex("population")
            val aliasesIdx = optColIndex("aliases")
            val displayIdx = optColIndex("display_name")
            val priorityIdx = optColIndex("search_priority")
            val minRequired = maxOf(stateCodeIdx, stateIdx, nameIdx, officialIdx, typeIdx, latIdx, lonIdx)

            while (iterator.hasNext()) {
                val line = iterator.next().trim()
                if (line.isEmpty()) continue
                val fields = RegionSearchNormalizer.parseCsvLine(line)
                if (fields.size <= minRequired) continue

                val stateCode = fields[stateCodeIdx].trim()
                val state = fields[stateIdx].trim()
                val shortName = fields[nameIdx].trim()
                val officialName = fields[officialIdx].trim().ifEmpty { shortName }
                val regionType = fields[typeIdx].trim()
                val geoid = fields.getOrNull(geoidIdx)?.trim().orEmpty()
                val lat = fields[latIdx].trim().toDoubleOrNull() ?: continue
                val lon = fields[lonIdx].trim().toDoubleOrNull() ?: continue
                if (officialName.isEmpty() || stateCode.isEmpty()) continue
                if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue

                val population = if (popIdx >= 0) {
                    fields.getOrNull(popIdx)?.trim()?.takeIf { it.isNotEmpty() }?.toLongOrNull()
                } else {
                    null
                }
                val aliasesRaw = if (aliasesIdx >= 0) {
                    fields.getOrNull(aliasesIdx)?.trim().orEmpty()
                } else {
                    ""
                }
                val displayNameRaw = if (displayIdx >= 0) {
                    fields.getOrNull(displayIdx)?.trim().orEmpty()
                } else {
                    ""
                }
                val searchPriority = if (priorityIdx >= 0) {
                    fields.getOrNull(priorityIdx)?.trim()?.toIntOrNull() ?: 0
                } else {
                    0
                }

                if (regionType.equals("place", ignoreCase = true)) {
                    placeOfficialKeys.add("$stateCode|${officialName.lowercase(Locale.ROOT)}")
                    if (shortName.isNotEmpty()) {
                        placeShortKeys.add("$stateCode|${shortName.lowercase(Locale.ROOT)}")
                    }
                }
                rows.add(
                    RawUsRow(
                        stateCode = stateCode,
                        state = state,
                        shortName = shortName,
                        officialName = officialName,
                        regionType = regionType,
                        geoid = geoid,
                        lat = lat,
                        lon = lon,
                        population = population,
                        aliasesRaw = aliasesRaw,
                        displayNameRaw = displayNameRaw,
                        searchPriority = searchPriority
                    )
                )
            }
        }

        // Deduplicate consolidated city-counties / independent cities where a county row duplicates a place row.
        val dedupedRows = ArrayList<RawUsRow>(rows.size)
        val nameCounts = HashMap<String, Int>(rows.size)
        for (row in rows) {
            if (row.regionType.equals("county", ignoreCase = true)) {
                val offKey = "${row.stateCode}|${row.officialName.lowercase(Locale.ROOT)}"
                val shortKey = "${row.stateCode}|${row.shortName.lowercase(Locale.ROOT)}"
                if (offKey in placeOfficialKeys || shortKey in placeShortKeys) {
                    continue
                }
            }
            val dupKey = "${row.stateCode}|${row.officialName.lowercase(Locale.ROOT)}"
            nameCounts[dupKey] = (nameCounts[dupKey] ?: 0) + 1
            dedupedRows.add(row)
        }

        val stateKeyCache = HashMap<String, String>(64)
        val stateCodeKeyCache = HashMap<String, String>(64)
        val regions = ArrayList<LocalRegion>(dedupedRows.size)

        for (row in dedupedRows) {
            val dupKey = "${row.stateCode}|${row.officialName.lowercase(Locale.ROOT)}"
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

            val uiDisplayName = if (
                row.displayNameRaw.isNotEmpty() &&
                !row.displayNameRaw.equals(row.shortName, ignoreCase = true) &&
                !row.displayNameRaw.equals(row.officialName, ignoreCase = true)
            ) {
                row.displayNameRaw
            } else {
                row.officialName
            }

            val aliasParts = if (row.aliasesRaw.isEmpty()) {
                emptyList()
            } else {
                row.aliasesRaw.split('|')
                    .map { RegionSearchNormalizer.normalizeForSearch(it) }
                    .filter { it.isNotEmpty() }
            }

            val shortNameKey = RegionSearchNormalizer.normalizeForSearch(row.shortName)
            val officialNameKey = RegionSearchNormalizer.normalizeForSearch(row.officialName)
            val displayNameKey = if (row.displayNameRaw.isNotEmpty()) {
                RegionSearchNormalizer.normalizeForSearch(row.displayNameRaw)
            } else {
                shortNameKey
            }
            val stateKey = stateKeyCache.getOrPut(row.state) {
                RegionSearchNormalizer.normalizeForSearch(row.state)
            }
            val stateCodeKey = stateCodeKeyCache.getOrPut(row.stateCode) {
                RegionSearchNormalizer.normalizeForSearch(row.stateCode)
            }

            val placeParts = linkedSetOf(shortNameKey, officialNameKey, displayNameKey)
            placeParts.addAll(aliasParts)
            val placeSearchKey = placeParts.filter { it.isNotEmpty() }.joinToString(" ")
            val normSearch = if (placeSearchKey.isNotEmpty()) {
                "$placeSearchKey $stateKey $stateCodeKey".trim()
            } else {
                "$stateKey $stateCodeKey".trim()
            }

            regions.add(
                LocalRegion(
                    name = storedName,
                    latitude = row.lat,
                    longitude = row.lon,
                    country = RegionCountry.US,
                    displayName = uiDisplayName,
                    secondaryName = secondary,
                    admin1 = row.state,
                    stateCode = row.stateCode,
                    regionType = row.regionType,
                    searchKey = normSearch,
                    searchCompactKey = RegionSearchNormalizer.compact(normSearch),
                    primaryMatchKey = shortNameKey,
                    usMeta = UsSearchMeta(
                        shortNameKey = shortNameKey,
                        officialNameKey = officialNameKey,
                        displayNameKey = displayNameKey,
                        stateKey = stateKey,
                        stateCodeKey = stateCodeKey,
                        aliasKeys = aliasParts,
                        placeSearchKey = placeSearchKey,
                        population = row.population,
                        searchPriority = row.searchPriority,
                        geoid = row.geoid
                    )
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
