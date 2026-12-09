package com.krdonon.wweather

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class DailyForecastActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(FontScaleLock.wrap(newBase))
    }

    private lateinit var rootView: View
    private lateinit var backButton: ImageButton
    private lateinit var refreshButton: ImageButton
    private lateinit var regionText: TextView
    private lateinit var loadingGroup: View
    private lateinit var errorGroup: View
    private lateinit var errorText: TextView
    private lateinit var retryButton: MaterialButton
    private lateinit var contentScroll: NestedScrollView
    private lateinit var contentColumn: LinearLayout
    private lateinit var cacheBanner: TextView
    private lateinit var daysCountText: TextView
    private lateinit var updatedText: TextView
    private lateinit var timezoneText: TextView
    private lateinit var tempChart: DailyTemperatureChartView
    private lateinit var itemsContainer: LinearLayout

    private var activeLocation: ForecastFormatters.ResolvedForecastLocation? = null
    private var loadJob: Job? = null
    private var currentResult: ForecastLoadResult<DailyForecastData>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdge(
            statusBarStyle = if (isNight) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            },
            navigationBarStyle = if (isNight) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            }
        )
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_daily_forecast)

        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isNight
            isAppearanceLightNavigationBars = !isNight
        }

        rootView = findViewById(R.id.dailyRoot)
        backButton = findViewById(R.id.dailyBackButton)
        refreshButton = findViewById(R.id.dailyRefreshButton)
        regionText = findViewById(R.id.dailyRegionText)
        loadingGroup = findViewById(R.id.dailyLoadingGroup)
        errorGroup = findViewById(R.id.dailyErrorGroup)
        errorText = findViewById(R.id.dailyErrorText)
        retryButton = findViewById(R.id.dailyRetryButton)
        contentScroll = findViewById(R.id.dailyContentScroll)
        contentColumn = findViewById(R.id.dailyContentColumn)
        cacheBanner = findViewById(R.id.dailyCacheBanner)
        daysCountText = findViewById(R.id.dailyDaysCountText)
        updatedText = findViewById(R.id.dailyUpdatedText)
        timezoneText = findViewById(R.id.dailyTimezoneText)
        tempChart = findViewById(R.id.dailyTempChart)
        itemsContainer = findViewById(R.id.dailyItemsContainer)

        applyInsetsAndResponsiveWidth()

        backButton.setOnClickListener { finish() }
        refreshButton.setOnClickListener { loadForecast(forceRefresh = true) }
        retryButton.setOnClickListener { loadForecast(forceRefresh = true) }

        activeLocation = resolveLocationFromIntentOrPrefs()
        regionText.text = activeLocation?.areaName.orEmpty()

        loadForecast(forceRefresh = false)
    }

    override fun onResume() {
        super.onResume()
        currentResult?.let { renderResult(it) }
    }

    private fun applyInsetsAndResponsiveWidth() {
        val baseScrollPadBottom = contentScroll.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            rootView.setPadding(bars.left, bars.top, bars.right, 0)
            contentScroll.setPadding(
                contentScroll.paddingLeft,
                contentScroll.paddingTop,
                contentScroll.paddingRight,
                baseScrollPadBottom + bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(rootView)

        val maxWidthPx = (760 * resources.displayMetrics.density).roundToInt()
        contentColumn.post {
            val w = (contentScroll.width).coerceAtMost(maxWidthPx)
            if (w > 0 && contentColumn.layoutParams.width != w) {
                contentColumn.layoutParams = contentColumn.layoutParams.apply {
                    width = w
                }
            }
        }
    }

    private fun resolveLocationFromIntentOrPrefs(): ForecastFormatters.ResolvedForecastLocation? {
        val hasLat = intent.hasExtra(ForecastFormatters.EXTRA_LAT)
        val hasLon = intent.hasExtra(ForecastFormatters.EXTRA_LON)
        if (hasLat && hasLon) {
            val lat = intent.getDoubleExtra(ForecastFormatters.EXTRA_LAT, Double.NaN)
            val lon = intent.getDoubleExtra(ForecastFormatters.EXTRA_LON, Double.NaN)
            val area = intent.getStringExtra(ForecastFormatters.EXTRA_AREA_NAME).orEmpty()
            if (lat.isFinite() && lon.isFinite()) {
                return ForecastFormatters.ResolvedForecastLocation(lat, lon, area)
            }
        }
        return ForecastFormatters.resolveSavedLocation(this)
    }

    private fun loadForecast(forceRefresh: Boolean) {
        val loc = activeLocation
        if (loc == null) {
            showError(getString(R.string.forecast_error_no_location), showRetry = false)
            return
        }

        loadJob?.cancel()
        if (currentResult == null || forceRefresh) {
            showLoading()
        }

        loadJob = lifecycleScope.launch {
            try {
                val result = OpenMeteoForecastRepository.getDaily16(
                    context = applicationContext,
                    lat = loc.latitude,
                    lon = loc.longitude,
                    forceRefresh = forceRefresh
                )
                currentResult = result
                renderResult(result)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                if (currentResult == null) {
                    showError(getString(R.string.forecast_error_generic), showRetry = true)
                }
            }
        }
    }

    private fun showLoading() {
        loadingGroup.visibility = View.VISIBLE
        errorGroup.visibility = View.GONE
        if (currentResult == null) {
            contentScroll.visibility = View.GONE
        }
    }

    private fun showError(message: String, showRetry: Boolean) {
        loadingGroup.visibility = View.GONE
        contentScroll.visibility = View.GONE
        errorGroup.visibility = View.VISIBLE
        errorText.text = message
        retryButton.visibility = if (showRetry) View.VISIBLE else View.GONE
    }

    private fun renderResult(result: ForecastLoadResult<DailyForecastData>) {
        loadingGroup.visibility = View.GONE
        errorGroup.visibility = View.GONE
        contentScroll.visibility = View.VISIBLE

        val data = result.data
        val isEnglish = ForecastFormatters.isEnglish(this)
        val useFahrenheit = ForecastFormatters.isFahrenheit(this)

        daysCountText.text = getString(R.string.forecast_days_available, data.items.size)
        val updatedStr = ForecastFormatters.formatUpdatedTimestamp(
            this,
            data.fetchedAtMs,
            data.timezone,
            data.utcOffsetSeconds
        )
        updatedText.text = getString(R.string.forecast_updated_at, updatedStr)
        val tzLabel = if (data.timezoneAbbreviation.isNotBlank()) {
            "${data.timezone} (${data.timezoneAbbreviation})"
        } else {
            data.timezone
        }
        timezoneText.text = getString(R.string.forecast_timezone_label, tzLabel)

        if (result.isStaleFallback) {
            cacheBanner.visibility = View.VISIBLE
            cacheBanner.text = getString(R.string.forecast_cache_notice, updatedStr)
        } else {
            cacheBanner.visibility = View.GONE
        }

        val chartEntries = data.items.map { item ->
            DailyTemperatureChartView.Entry(
                weekdayLabel = ForecastFormatters.formatWeekdayShort(item.isoDate, isEnglish),
                dateLabel = ForecastFormatters.formatShortDateLabel(item.isoDate, isEnglish),
                weatherCode = item.weatherCode,
                minC = item.tempMinC,
                maxC = item.tempMaxC,
                isSunday = ForecastFormatters.isSunday(item.isoDate)
            )
        }
        tempChart.setData(chartEntries, useFahrenheit)

        val allTemps = data.items.flatMap { listOfNotNull(it.tempMinC, it.tempMaxC) }
        val globalMin = allTemps.minOrNull() ?: 0.0
        val globalMax = allTemps.maxOrNull() ?: 1.0
        val todayIso = ForecastFormatters.currentLocationDateIso(data.timezone, data.utcOffsetSeconds)

        itemsContainer.removeAllViews()
        for (item in data.items) {
            val card = layoutInflater.inflate(
                R.layout.item_daily_forecast,
                itemsContainer,
                false
            )
            val isToday = item.isoDate == todayIso
            card.setBackgroundResource(
                if (isToday) R.drawable.bg_forecast_now_card else R.drawable.bg_forecast_card
            )

            card.findViewById<TextView>(R.id.dailyDateText).text =
                ForecastFormatters.formatDailyDateTitle(
                    this,
                    item.isoDate,
                    data.timezone,
                    data.utcOffsetSeconds
                )

            val conditionLabel = getString(WeatherIconMapper.descriptionRes(item.weatherCode))
            card.findViewById<TextView>(R.id.dailyConditionText).text = conditionLabel

            val iconView = card.findViewById<ImageView>(R.id.dailyWeatherIcon)
            iconView.setImageResource(WeatherIconMapper.iconRes(item.weatherCode, isDay = true))
            iconView.contentDescription = conditionLabel

            card.findViewById<TextView>(R.id.dailyMinTempText).text =
                ForecastFormatters.formatTemperature(this, item.tempMinC, useFahrenheit)
            card.findViewById<TextView>(R.id.dailyMaxTempText).text =
                ForecastFormatters.formatTemperature(this, item.tempMaxC, useFahrenheit)

            card.findViewById<DailyTempRangeBarView>(R.id.dailyTempRangeBar)
                .setRange(globalMin, globalMax, item.tempMinC, item.tempMaxC)

            card.findViewById<TextView>(R.id.dailyPrecipProbText).text =
                ForecastFormatters.formatPercent(this, item.precipitationProbabilityMax)
            card.findViewById<TextView>(R.id.dailyPrecipSumText).text =
                ForecastFormatters.formatPrecipitation(this, item.precipitationSumMm)
            card.findViewById<TextView>(R.id.dailyWindMaxText).text =
                ForecastFormatters.formatWindSpeed(this, item.windSpeedMaxMs)
            card.findViewById<TextView>(R.id.dailyWindDirText).text =
                ForecastFormatters.formatWindDirection(this, item.windDirectionDominantDeg)
            card.findViewById<TextView>(R.id.dailySunriseText).text =
                ForecastFormatters.formatSunTime(this, item.sunriseIso)
            card.findViewById<TextView>(R.id.dailySunsetText).text =
                ForecastFormatters.formatSunTime(this, item.sunsetIso)

            itemsContainer.addView(card)
        }
    }

    override fun onDestroy() {
        loadJob?.cancel()
        super.onDestroy()
    }
}
