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
import androidx.core.content.ContextCompat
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

class HourlyForecastActivity : AppCompatActivity() {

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
    private lateinit var updatedText: TextView
    private lateinit var timezoneText: TextView
    private lateinit var tempChart: HourlyTemperatureChartView
    private lateinit var itemsContainer: LinearLayout

    private var activeLocation: ForecastFormatters.ResolvedForecastLocation? = null
    private var loadJob: Job? = null
    private var currentResult: ForecastLoadResult<HourlyForecastData>? = null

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
        setContentView(R.layout.activity_hourly_forecast)

        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isNight
            isAppearanceLightNavigationBars = !isNight
        }

        rootView = findViewById(R.id.hourlyRoot)
        backButton = findViewById(R.id.hourlyBackButton)
        refreshButton = findViewById(R.id.hourlyRefreshButton)
        regionText = findViewById(R.id.hourlyRegionText)
        loadingGroup = findViewById(R.id.hourlyLoadingGroup)
        errorGroup = findViewById(R.id.hourlyErrorGroup)
        errorText = findViewById(R.id.hourlyErrorText)
        retryButton = findViewById(R.id.hourlyRetryButton)
        contentScroll = findViewById(R.id.hourlyContentScroll)
        contentColumn = findViewById(R.id.hourlyContentColumn)
        cacheBanner = findViewById(R.id.hourlyCacheBanner)
        updatedText = findViewById(R.id.hourlyUpdatedText)
        timezoneText = findViewById(R.id.hourlyTimezoneText)
        tempChart = findViewById(R.id.hourlyTempChart)
        itemsContainer = findViewById(R.id.hourlyItemsContainer)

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
                val result = OpenMeteoForecastRepository.getHourly24(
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

    private fun renderResult(result: ForecastLoadResult<HourlyForecastData>) {
        loadingGroup.visibility = View.GONE
        errorGroup.visibility = View.GONE
        contentScroll.visibility = View.VISIBLE

        val data = result.data
        val isEnglish = ForecastFormatters.isEnglish(this)
        val useFahrenheit = ForecastFormatters.isFahrenheit(this)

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

        val nowPrefix = ForecastFormatters.currentLocationHourPrefix(
            data.timezone,
            data.utcOffsetSeconds
        )
        val nowMatchIdx = data.items.indexOfFirst { it.isoTime.startsWith(nowPrefix) }
        val displayItems = if (nowMatchIdx >= 0) {
            data.items.drop(nowMatchIdx)
        } else {
            data.items
        }

        val chartEntries = displayItems.mapIndexed { idx, item ->
            val isNow = idx == 0 && (nowMatchIdx >= 0 || !result.isStaleFallback)
            val label = if (isNow) {
                getString(R.string.forecast_now)
            } else {
                ForecastFormatters.formatShortChartHour(item.isoTime, isEnglish)
            }
            HourlyTemperatureChartView.Entry(
                label = label,
                tempC = item.temperatureC,
                isNow = isNow
            )
        }
        tempChart.setData(chartEntries, useFahrenheit)

        itemsContainer.removeAllViews()
        var lastDate: String? = null
        val accentBlue = ContextCompat.getColor(this, R.color.forecast_accent_blue)
        val primaryColor = ContextCompat.getColor(this, R.color.forecast_text_primary)

        displayItems.forEachIndexed { idx, item ->
            val itemDate = item.isoTime.substringBefore('T', "")
            if (itemDate.isNotBlank() && itemDate != lastDate) {
                val dividerView = layoutInflater.inflate(
                    R.layout.item_forecast_date_divider,
                    itemsContainer,
                    false
                )
                dividerView.findViewById<TextView>(R.id.dateDividerText).text =
                    ForecastFormatters.formatDateDivider(
                        this,
                        itemDate,
                        data.timezone,
                        data.utcOffsetSeconds
                    )
                itemsContainer.addView(dividerView)
                lastDate = itemDate
            }

            val card = layoutInflater.inflate(
                R.layout.item_hourly_forecast,
                itemsContainer,
                false
            )
            val isNow = idx == 0 && (nowMatchIdx >= 0 || !result.isStaleFallback)
            card.setBackgroundResource(
                if (isNow) R.drawable.bg_forecast_now_card else R.drawable.bg_forecast_card
            )

            val timeView = card.findViewById<TextView>(R.id.hourlyTimeText)
            if (isNow) {
                timeView.text = getString(R.string.forecast_now)
                timeView.setTextColor(accentBlue)
            } else {
                timeView.text = ForecastFormatters.formatHourLabel(item.isoTime, isEnglish)
                timeView.setTextColor(primaryColor)
            }

            val iconView = card.findViewById<ImageView>(R.id.hourlyWeatherIcon)
            iconView.setImageResource(
                WeatherIconMapper.iconRes(item.weatherCode, item.isDay ?: true)
            )
            val conditionLabel = getString(WeatherIconMapper.descriptionRes(item.weatherCode))
            iconView.contentDescription = conditionLabel

            card.findViewById<TextView>(R.id.hourlyConditionText).text = conditionLabel
            val feelsFormatted = ForecastFormatters.formatTemperature(
                this,
                item.apparentTemperatureC,
                useFahrenheit
            )
            card.findViewById<TextView>(R.id.hourlyFeelsLikeText).text =
                getString(R.string.forecast_feels_like_value, feelsFormatted)

            card.findViewById<TextView>(R.id.hourlyTempText).text =
                ForecastFormatters.formatTemperature(this, item.temperatureC, useFahrenheit)

            card.findViewById<TextView>(R.id.hourlyPrecipProbText).text =
                ForecastFormatters.formatPercent(this, item.precipitationProbability)
            card.findViewById<TextView>(R.id.hourlyPrecipAmountText).text =
                ForecastFormatters.formatPrecipitation(this, item.precipitationMm)
            card.findViewById<TextView>(R.id.hourlyPressureText).text =
                ForecastFormatters.formatPressure(this, item.surfacePressureHpa)
            card.findViewById<TextView>(R.id.hourlyHumidityText).text =
                ForecastFormatters.formatHumidity(this, item.humidityPercent)
            card.findViewById<TextView>(R.id.hourlyWindDirText).text =
                ForecastFormatters.formatWindDirection(this, item.windDirectionDeg)
            card.findViewById<TextView>(R.id.hourlyWindSpeedText).text =
                ForecastFormatters.formatWindSpeed(this, item.windSpeedMs)

            itemsContainer.addView(card)
        }
    }

    override fun onDestroy() {
        loadJob?.cancel()
        super.onDestroy()
    }
}
