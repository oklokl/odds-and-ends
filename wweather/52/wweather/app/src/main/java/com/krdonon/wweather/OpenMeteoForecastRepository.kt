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

data class ForecastLoadResult<T>(
    val data: T,
    val fromCache: Boolean,
    val isStaleFallback: Boolean
)

/**
 * Location-scoped memory + disk cache for Open-Meteo 24-hour and 16-day forecasts.
 *
 * - Avoids duplicate network calls on repeated taps or screen rotation.
 * - Automatically invalidates/separates cache by location key (lat/lon rounded to ~10m).
 * - Falls back to expired disk cache when offline and attaches fetchedAtMs so the UI can show
 *   the last updated timestamp.
 */
object OpenMeteoForecastRepository {

    private const val HOURLY_TTL_MS = 30L * 60L * 1000L // 30 minutes
    private const val DAILY_TTL_MS = 60L * 60L * 1000L  // 60 minutes

    private const val HOURLY_CACHE_FILE = "open_meteo_hourly_24.cache.json"
    private const val DAILY_CACHE_FILE = "open_meteo_daily_16.cache.json"

    private val client by lazy { OpenMeteoForecastClient(AppHttpClient.shared) }
    private val hourlyMutex = Mutex()
    private val dailyMutex = Mutex()

    @Volatile private var hourlyMemKey: String? = null
    @Volatile private var hourlyMemData: HourlyForecastData? = null

    @Volatile private var dailyMemKey: String? = null
    @Volatile private var dailyMemData: DailyForecastData? = null

    private fun locationKey(lat: Double, lon: Double): String =
        String.format(Locale.US, "%.4f,%.4f", lat, lon)

    suspend fun getHourly24(
        context: Context,
        lat: Double,
        lon: Double,
        forceRefresh: Boolean = false
    ): ForecastLoadResult<HourlyForecastData> = hourlyMutex.withLock {
        val key = locationKey(lat, lon)
        val now = System.currentTimeMillis()

        if (!forceRefresh) {
            val mem = hourlyMemData
            if (mem != null && hourlyMemKey == key && (now - mem.fetchedAtMs) < HOURLY_TTL_MS) {
                return@withLock ForecastLoadResult(mem, fromCache = true, isStaleFallback = false)
            }
            val disk = readDiskHourly(context, key, lat, lon)
            if (disk != null && (now - disk.fetchedAtMs) < HOURLY_TTL_MS) {
                hourlyMemKey = key
                hourlyMemData = disk
                return@withLock ForecastLoadResult(disk, fromCache = true, isStaleFallback = false)
            }
        }

        try {
            val raw = client.fetchHourly24Raw(lat, lon)
            val fetchedAt = System.currentTimeMillis()
            val parsed = OpenMeteoForecastClient.parseHourly24(raw, lat, lon, fetchedAt)
            if (parsed.items.isEmpty()) {
                error("Open-Meteo returned empty hourly forecast")
            }
            hourlyMemKey = key
            hourlyMemData = parsed
            writeDiskCache(context, HOURLY_CACHE_FILE, key, fetchedAt, raw)
            AppLog.i("Forecast", "hourly24 network ok key=$key items=${parsed.items.size} tz=${parsed.timezone}")
            ForecastLoadResult(parsed, fromCache = false, isStaleFallback = false)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            AppLog.e("Forecast", "hourly24 network failed key=$key: ${t.message}")
            val fallback = hourlyMemData?.takeIf { hourlyMemKey == key }
                ?: readDiskHourly(context, key, lat, lon)
            if (fallback != null) {
                hourlyMemKey = key
                hourlyMemData = fallback
                ForecastLoadResult(fallback, fromCache = true, isStaleFallback = true)
            } else {
                throw t
            }
        }
    }

    suspend fun getDaily16(
        context: Context,
        lat: Double,
        lon: Double,
        forceRefresh: Boolean = false
    ): ForecastLoadResult<DailyForecastData> = dailyMutex.withLock {
        val key = locationKey(lat, lon)
        val now = System.currentTimeMillis()

        if (!forceRefresh) {
            val mem = dailyMemData
            if (mem != null && dailyMemKey == key && (now - mem.fetchedAtMs) < DAILY_TTL_MS) {
                return@withLock ForecastLoadResult(mem, fromCache = true, isStaleFallback = false)
            }
            val disk = readDiskDaily(context, key, lat, lon)
            if (disk != null && (now - disk.fetchedAtMs) < DAILY_TTL_MS) {
                dailyMemKey = key
                dailyMemData = disk
                return@withLock ForecastLoadResult(disk, fromCache = true, isStaleFallback = false)
            }
        }

        try {
            val raw = client.fetchDaily16Raw(lat, lon)
            val fetchedAt = System.currentTimeMillis()
            val parsed = OpenMeteoForecastClient.parseDaily16(raw, lat, lon, fetchedAt)
            if (parsed.items.isEmpty()) {
                error("Open-Meteo returned empty daily forecast")
            }
            dailyMemKey = key
            dailyMemData = parsed
            writeDiskCache(context, DAILY_CACHE_FILE, key, fetchedAt, raw)
            AppLog.i("Forecast", "daily16 network ok key=$key items=${parsed.items.size} tz=${parsed.timezone}")
            ForecastLoadResult(parsed, fromCache = false, isStaleFallback = false)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            AppLog.e("Forecast", "daily16 network failed key=$key: ${t.message}")
            val fallback = dailyMemData?.takeIf { dailyMemKey == key }
                ?: readDiskDaily(context, key, lat, lon)
            if (fallback != null) {
                dailyMemKey = key
                dailyMemData = fallback
                ForecastLoadResult(fallback, fromCache = true, isStaleFallback = true)
            } else {
                throw t
            }
        }
    }

    private suspend fun readDiskHourly(
        context: Context,
        expectedKey: String,
        lat: Double,
        lon: Double
    ): HourlyForecastData? = withContext(Dispatchers.IO) {
        try {
            val file = cacheFile(context, HOURLY_CACHE_FILE)
            if (!file.exists()) return@withContext null
            val wrapper = JSONObject(file.readText(Charsets.UTF_8))
            if (wrapper.optString("key") != expectedKey) return@withContext null
            val fetchedAt = wrapper.optLong("fetchedAt", 0L).takeIf { it > 0L } ?: return@withContext null
            val payload = wrapper.optString("payload")
            if (payload.isBlank()) return@withContext null
            OpenMeteoForecastClient.parseHourly24(payload, lat, lon, fetchedAt)
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun readDiskDaily(
        context: Context,
        expectedKey: String,
        lat: Double,
        lon: Double
    ): DailyForecastData? = withContext(Dispatchers.IO) {
        try {
            val file = cacheFile(context, DAILY_CACHE_FILE)
            if (!file.exists()) return@withContext null
            val wrapper = JSONObject(file.readText(Charsets.UTF_8))
            if (wrapper.optString("key") != expectedKey) return@withContext null
            val fetchedAt = wrapper.optLong("fetchedAt", 0L).takeIf { it > 0L } ?: return@withContext null
            val payload = wrapper.optString("payload")
            if (payload.isBlank()) return@withContext null
            OpenMeteoForecastClient.parseDaily16(payload, lat, lon, fetchedAt)
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun writeDiskCache(
        context: Context,
        fileName: String,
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
            cacheFile(context, fileName).writeText(wrapper.toString(), Charsets.UTF_8)
        } catch (_: Throwable) {
            // Ignore disk write failure; memory cache remains valid
        }
    }

    private fun cacheFile(context: Context, name: String): File =
        File(context.cacheDir, name)
}
