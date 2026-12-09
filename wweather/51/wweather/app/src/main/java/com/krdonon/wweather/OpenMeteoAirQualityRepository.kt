package com.krdonon.wweather

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Location-scoped memory + disk cache for Open-Meteo Air Quality & UV data.
 *
 * - Caches responses for 30 minutes per location (~10m precision).
 * - Prevents duplicate requests on rotation, tab switches, or re-entry.
 * - Falls back to expired cache for the same location on network/server failure.
 */
object OpenMeteoAirQualityRepository {

    private const val CACHE_TTL_MS = 30L * 60L * 1000L // 30 minutes
    private const val CACHE_FILE = "open_meteo_air_quality.cache.json"

    private val client by lazy { OpenMeteoAirQualityClient(AppHttpClient.shared) }
    private val mutex = Mutex()

    @Volatile private var memKey: String? = null
    @Volatile private var memData: AirQualityData? = null

    fun locationKey(lat: Double, lon: Double): String =
        String.format(Locale.US, "%.4f,%.4f", lat, lon)

    suspend fun getAirQuality(
        context: Context,
        lat: Double,
        lon: Double,
        forceRefresh: Boolean = false
    ): ForecastLoadResult<AirQualityData> = mutex.withLock {
        val key = locationKey(lat, lon)
        val now = System.currentTimeMillis()

        if (!forceRefresh) {
            val mem = memData
            if (mem != null && memKey == key && (now - mem.fetchedAtMs) < CACHE_TTL_MS) {
                return@withLock ForecastLoadResult(mem, fromCache = true, isStaleFallback = false)
            }
            val disk = readDiskCache(context, key, lat, lon)
            if (disk != null && (now - disk.fetchedAtMs) < CACHE_TTL_MS) {
                memKey = key
                memData = disk
                return@withLock ForecastLoadResult(disk, fromCache = true, isStaleFallback = false)
            }
        }

        try {
            val raw = client.fetchRaw(lat, lon)
            val fetchedAt = System.currentTimeMillis()
            val parsed = OpenMeteoAirQualityClient.parse(raw, lat, lon, fetchedAt)
            if (parsed.current == null && parsed.hourly.isEmpty()) {
                error("Open-Meteo Air Quality returned no usable data")
            }
            memKey = key
            memData = parsed
            writeDiskCache(context, key, fetchedAt, raw)
            AppLog.i(
                "AirQuality",
                "network ok key=$key hourly=${parsed.hourly.size} tz=${parsed.timezone}"
            )
            ForecastLoadResult(parsed, fromCache = false, isStaleFallback = false)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            AppLog.e("AirQuality", "network failed key=$key: ${t.message}")
            val fallback = memData?.takeIf { memKey == key }
                ?: readDiskCache(context, key, lat, lon)
            if (fallback != null) {
                memKey = key
                memData = fallback
                ForecastLoadResult(fallback, fromCache = true, isStaleFallback = true)
            } else {
                throw t
            }
        }
    }

    private suspend fun readDiskCache(
        context: Context,
        expectedKey: String,
        lat: Double,
        lon: Double
    ): AirQualityData? = withContext(Dispatchers.IO) {
        try {
            val file = File(context.cacheDir, CACHE_FILE)
            if (!file.exists()) return@withContext null
            val wrapper = JSONObject(file.readText(Charsets.UTF_8))
            if (wrapper.optString("key") != expectedKey) return@withContext null
            val fetchedAt = wrapper.optLong("fetchedAt", 0L).takeIf { it > 0L } ?: return@withContext null
            val payload = wrapper.optString("payload")
            if (payload.isBlank()) return@withContext null
            val parsed = OpenMeteoAirQualityClient.parse(payload, lat, lon, fetchedAt)
            if (parsed.current == null && parsed.hourly.isEmpty()) null else parsed
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun writeDiskCache(
        context: Context,
        key: String,
        fetchedAtMs: Long,
        payload: String
    ) = withContext(Dispatchers.IO) {
        try {
            val wrapper = JSONObject().apply {
                put("key", key)
                put("fetchedAt", fetchedAtMs)
                put("payload", payload)
            }
            File(context.cacheDir, CACHE_FILE).writeText(wrapper.toString(), Charsets.UTF_8)
        } catch (_: Throwable) {
            // Ignore disk write failure; memory cache remains valid
        }
    }
}
