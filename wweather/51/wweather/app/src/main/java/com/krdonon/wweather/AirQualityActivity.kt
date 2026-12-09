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
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class AirQualityActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(FontScaleLock.wrap(newBase))
    }

    private companion object {
        const val STATE_SELECTED_TAB = "state_selected_tab"
        const val STATE_DETAILS_EXPANDED = "state_details_expanded"
        const val TAB_HOURLY = 0
        const val TAB_DAILY = 1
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

    // Primary 6 cards
    private lateinit var cardPm10: View
    private lateinit var cardPm25: View
    private lateinit var cardDust: View
    private lateinit var cardUv: View
    private lateinit var cardOzone: View
    private lateinit var cardUsAqi: View

    // UV Risk Gauge
    private lateinit var uvGaugeSummaryText: TextView
    private lateinit var uvGaugeView: UvRiskGaugeView

    // 24h / 5d tabs & containers
    private lateinit var tab24hCard: LinearLayout
    private lateinit var tab24hIcon: ImageView
    private lateinit var tab24hLabel: TextView
    private lateinit var tab5dCard: LinearLayout
    private lateinit var tab5dIcon: ImageView
    private lateinit var tab5dLabel: TextView
    private lateinit var hourlySection: View
    private lateinit var hourlyContainer: LinearLayout
    private lateinit var dailySection: View
    private lateinit var dailyContainer: LinearLayout

    // Expandable details
    private lateinit var detailsHeaderCard: View
    private lateinit var detailsChevron: ImageView
    private lateinit var detailsContent: View
    private lateinit var cardUvClearSky: View
    private lateinit var cardCo: View
    private lateinit var cardNo2: View
    private lateinit var cardSo2: View
    private lateinit var cardEuAqi: View
    private lateinit var cardAod: View

    private var activeLocation: ForecastFormatters.ResolvedForecastLocation? = null
    private var loadJob: Job? = null
    private var currentResult: ForecastLoadResult<AirQualityData>? = null
    private var selectedTab: Int = TAB_HOURLY
    private var detailsExpanded: Boolean = false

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
        setContentView(R.layout.activity_air_quality)

        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isNight
            isAppearanceLightNavigationBars = !isNight
        }

        if (savedInstanceState != null) {
            selectedTab = savedInstanceState.getInt(STATE_SELECTED_TAB, TAB_HOURLY)
            detailsExpanded = savedInstanceState.getBoolean(STATE_DETAILS_EXPANDED, false)
        }

        bindViews()
        applyInsetsAndResponsiveWidth()

        backButton.setOnClickListener { finish() }
        refreshButton.setOnClickListener { loadAirQuality(forceRefresh = true) }
        retryButton.setOnClickListener { loadAirQuality(forceRefresh = true) }

        tab24hCard.setOnClickListener {
            if (selectedTab != TAB_HOURLY) {
                selectedTab = TAB_HOURLY
                updateForecastTabUi()
            }
        }
        tab5dCard.setOnClickListener {
            if (selectedTab != TAB_DAILY) {
                selectedTab = TAB_DAILY
                updateForecastTabUi()
            }
        }
        detailsHeaderCard.setOnClickListener {
            detailsExpanded = !detailsExpanded
            updateDetailsSectionUi()
        }

        updateForecastTabUi()
        updateDetailsSectionUi()

        activeLocation = resolveLocationFromIntentOrPrefs()
        regionText.text = activeLocation?.areaName?.takeIf { it.isNotBlank() }?.let {
            getString(R.string.air_quality_subtitle_format, it)
        } ?: getString(R.string.provider_footer_open)

        loadAirQuality(forceRefresh = false)
    }

    override fun onResume() {
        super.onResume()
        currentResult?.let { renderResult(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_SELECTED_TAB, selectedTab)
        outState.putBoolean(STATE_DETAILS_EXPANDED, detailsExpanded)
    }

    private fun bindViews() {
        rootView = findViewById(R.id.aqRoot)
        backButton = findViewById(R.id.aqBackButton)
        refreshButton = findViewById(R.id.aqRefreshButton)
        regionText = findViewById(R.id.aqRegionText)
        loadingGroup = findViewById(R.id.aqLoadingGroup)
        errorGroup = findViewById(R.id.aqErrorGroup)
        errorText = findViewById(R.id.aqErrorText)
        retryButton = findViewById(R.id.aqRetryButton)
        contentScroll = findViewById(R.id.aqContentScroll)
        contentColumn = findViewById(R.id.aqContentColumn)
        cacheBanner = findViewById(R.id.aqCacheBanner)
        updatedText = findViewById(R.id.aqUpdatedText)
        timezoneText = findViewById(R.id.aqTimezoneText)

        cardPm10 = findViewById(R.id.cardPm10)
        cardPm25 = findViewById(R.id.cardPm25)
        cardDust = findViewById(R.id.cardDust)
        cardUv = findViewById(R.id.cardUv)
        cardOzone = findViewById(R.id.cardOzone)
        cardUsAqi = findViewById(R.id.cardUsAqi)

        uvGaugeSummaryText = findViewById(R.id.aqUvGaugeSummaryText)
        uvGaugeView = findViewById(R.id.aqUvGaugeView)

        tab24hCard = findViewById(R.id.aqTab24hCard)
        tab24hIcon = findViewById(R.id.aqTab24hIcon)
        tab24hLabel = findViewById(R.id.aqTab24hLabel)
        tab5dCard = findViewById(R.id.aqTab5dCard)
        tab5dIcon = findViewById(R.id.aqTab5dIcon)
        tab5dLabel = findViewById(R.id.aqTab5dLabel)
        hourlySection = findViewById(R.id.aqHourlySection)
        hourlyContainer = findViewById(R.id.aqHourlyContainer)
        dailySection = findViewById(R.id.aqDailySection)
        dailyContainer = findViewById(R.id.aqDailyContainer)

        detailsHeaderCard = findViewById(R.id.aqDetailsHeaderCard)
        detailsChevron = findViewById(R.id.aqDetailsChevron)
        detailsContent = findViewById(R.id.aqDetailsContent)
        cardUvClearSky = findViewById(R.id.cardUvClearSky)
        cardCo = findViewById(R.id.cardCo)
        cardNo2 = findViewById(R.id.cardNo2)
        cardSo2 = findViewById(R.id.cardSo2)
        cardEuAqi = findViewById(R.id.cardEuAqi)
        cardAod = findViewById(R.id.cardAod)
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
            val w = contentScroll.width.coerceAtMost(maxWidthPx)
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

    private fun loadAirQuality(forceRefresh: Boolean) {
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
                val result = OpenMeteoAirQualityRepository.getAirQuality(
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
                    showError(getString(R.string.air_quality_error_generic), showRetry = true)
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

    private fun updateForecastTabUi() {
        val accentBlue = ContextCompat.getColor(this, R.color.forecast_accent_blue)
        val primaryText = ContextCompat.getColor(this, R.color.forecast_text_primary)
        val is24h = selectedTab == TAB_HOURLY

        tab24hCard.setBackgroundResource(
            if (is24h) R.drawable.bg_forecast_now_card else R.drawable.bg_forecast_card
        )
        tab24hLabel.setTextColor(if (is24h) accentBlue else primaryText)
        ImageViewCompat.setImageTintList(
            tab24hIcon,
            android.content.res.ColorStateList.valueOf(if (is24h) accentBlue else primaryText)
        )

        tab5dCard.setBackgroundResource(
            if (!is24h) R.drawable.bg_forecast_now_card else R.drawable.bg_forecast_card
        )
        tab5dLabel.setTextColor(if (!is24h) accentBlue else primaryText)
        ImageViewCompat.setImageTintList(
            tab5dIcon,
            android.content.res.ColorStateList.valueOf(if (!is24h) accentBlue else primaryText)
        )

        hourlySection.visibility = if (is24h) View.VISIBLE else View.GONE
        dailySection.visibility = if (!is24h) View.VISIBLE else View.GONE
    }

    private fun updateDetailsSectionUi() {
        detailsContent.visibility = if (detailsExpanded) View.VISIBLE else View.GONE
        detailsChevron.rotation = if (detailsExpanded) 180f else 0f
    }

    private fun renderResult(result: ForecastLoadResult<AirQualityData>) {
        loadingGroup.visibility = View.GONE
        errorGroup.visibility = View.GONE
        contentScroll.visibility = View.VISIBLE

        val data = result.data
        val isEnglish = ForecastFormatters.isEnglish(this)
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
            cacheBanner.text = getString(R.string.air_quality_cache_notice, updatedStr)
        } else {
            cacheBanner.visibility = View.GONE
        }

        val current = data.current
        val refTimeLabel = AirQualityFormatters.formatReferenceTime(
            this,
            current?.isoTime,
            updatedStr
        )

        val todayIso = ForecastFormatters.currentLocationDateIso(data.timezone, data.utcOffsetSeconds)
        val todayMaxUv = AirQualityEvaluator.computeTodayMaxUv(
            data.hourly,
            todayIso,
            current?.uvIndex
        )

        renderPrimaryCards(current, todayMaxUv, refTimeLabel)
        renderUvGauge(current?.uvIndex, todayMaxUv)
        renderDetailsCards(current, refTimeLabel)
        renderHourly24(data, isEnglish)
        renderDaily5(data, todayIso)
    }

    private fun renderPrimaryCards(
        current: AirQualityCurrent?,
        todayMaxUv: Double?,
        refTimeLabel: String
    ) {
        val mutedColor = ContextCompat.getColor(this, R.color.forecast_text_muted)
        val unitUgm3 = getString(R.string.aq_unit_ugm3)

        // 1. PM10
        val pm10 = current?.pm10
        val pm10Grade = AirQualityEvaluator.classifyPm10(pm10)
        val pm10Color = AirQualityFormatters.fineDustColor(this, pm10Grade)
        bindMetricCard(
            card = cardPm10,
            iconRes = R.drawable.ic_air_pm10,
            title = getString(R.string.aq_pm10_label),
            value = AirQualityFormatters.formatConcentration(this, pm10),
            unit = if (pm10 != null) unitUgm3 else "",
            status = if (pm10Grade != null) {
                getString(
                    R.string.aq_pm_ref_sub_format,
                    getString(AirQualityFormatters.fineDustGradeTextRes(pm10Grade))
                )
            } else {
                getString(R.string.air_quality_no_data)
            },
            valueColor = if (pm10 != null) pm10Color else mutedColor,
            statusColor = if (pm10Grade != null) pm10Color else mutedColor,
            refTime = refTimeLabel,
            hasData = pm10 != null
        )

        // 2. PM2.5
        val pm25 = current?.pm25
        val pm25Grade = AirQualityEvaluator.classifyPm25(pm25)
        val pm25Color = AirQualityFormatters.fineDustColor(this, pm25Grade)
        bindMetricCard(
            card = cardPm25,
            iconRes = R.drawable.ic_air_pm2_5,
            title = getString(R.string.aq_pm25_label),
            value = AirQualityFormatters.formatConcentration(this, pm25),
            unit = if (pm25 != null) unitUgm3 else "",
            status = if (pm25Grade != null) {
                getString(
                    R.string.aq_pm_ref_sub_format,
                    getString(AirQualityFormatters.fineDustGradeTextRes(pm25Grade))
                )
            } else {
                getString(R.string.air_quality_no_data)
            },
            valueColor = if (pm25 != null) pm25Color else mutedColor,
            statusColor = if (pm25Grade != null) pm25Color else mutedColor,
            refTime = refTimeLabel,
            hasData = pm25 != null
        )

        // 3. Mineral Dust (no arbitrary good/bad rating)
        val dust = current?.dust
        val dustColor = ContextCompat.getColor(this, R.color.aq_status_dust)
        bindMetricCard(
            card = cardDust,
            iconRes = R.drawable.ic_air_dust,
            title = getString(R.string.aq_dust_label),
            value = AirQualityFormatters.formatConcentration(this, dust),
            unit = if (dust != null) unitUgm3 else "",
            status = if (dust != null) {
                getString(R.string.aq_forecast_concentration)
            } else {
                getString(R.string.air_quality_no_data)
            },
            valueColor = if (dust != null) dustColor else mutedColor,
            statusColor = if (dust != null) dustColor else mutedColor,
            refTime = refTimeLabel,
            hasData = dust != null
        )

        // 4. UV Index (1 decimal place + today max)
        val uv = current?.uvIndex
        val uvLevel = AirQualityEvaluator.classifyUv(uv)
        val uvColor = AirQualityFormatters.uvColor(this, uvLevel)
        val uvStatus = buildString {
            if (uvLevel != null) {
                append(getString(AirQualityFormatters.uvRiskTextRes(uvLevel)))
            } else {
                append(getString(R.string.air_quality_no_data))
            }
            if (todayMaxUv != null) {
                append(" · ")
                append(
                    getString(
                        R.string.aq_uv_today_max_format,
                        AirQualityFormatters.formatUvValue(this@AirQualityActivity, todayMaxUv)
                    )
                )
            }
        }
        bindMetricCard(
            card = cardUv,
            iconRes = R.drawable.ic_air_uv_index,
            title = getString(R.string.aq_uv_label),
            value = AirQualityFormatters.formatUvValue(this, uv),
            unit = if (uv != null) getString(R.string.aq_unit_uv) else "",
            status = uvStatus,
            valueColor = if (uv != null) uvColor else mutedColor,
            statusColor = if (uvLevel != null) uvColor else mutedColor,
            refTime = refTimeLabel,
            hasData = uv != null
        )

        // 5. Ozone (forecast concentration)
        val ozone = current?.ozone
        val ozoneColor = ContextCompat.getColor(this, R.color.aq_status_ozone)
        bindMetricCard(
            card = cardOzone,
            iconRes = R.drawable.ic_air_ozone,
            title = getString(R.string.aq_ozone_label),
            value = AirQualityFormatters.formatConcentration(this, ozone),
            unit = if (ozone != null) unitUgm3 else "",
            status = if (ozone != null) {
                getString(R.string.aq_forecast_concentration)
            } else {
                getString(R.string.air_quality_no_data)
            },
            valueColor = if (ozone != null) ozoneColor else mutedColor,
            statusColor = if (ozone != null) ozoneColor else mutedColor,
            refTime = refTimeLabel,
            hasData = ozone != null
        )

        // 6. US AQI
        val usAqi = current?.usAqi
        val usAqiLevel = AirQualityEvaluator.classifyUsAqi(usAqi)
        val usAqiColor = AirQualityFormatters.usAqiColor(this, usAqiLevel)
        bindMetricCard(
            card = cardUsAqi,
            iconRes = R.drawable.ic_air_us_aqi,
            title = getString(R.string.aq_us_aqi_label),
            value = AirQualityFormatters.formatIntegerIndex(this, usAqi),
            unit = if (usAqi != null) getString(R.string.aq_unit_aqi) else "",
            status = if (usAqiLevel != null) {
                getString(AirQualityFormatters.usAqiTextRes(usAqiLevel))
            } else {
                getString(R.string.air_quality_no_data)
            },
            valueColor = if (usAqi != null) usAqiColor else mutedColor,
            statusColor = if (usAqiLevel != null) usAqiColor else mutedColor,
            refTime = refTimeLabel,
            hasData = usAqi != null
        )
    }

    private fun renderUvGauge(currentUv: Double?, todayMaxUv: Double?) {
        uvGaugeView.setUvValues(currentUv, todayMaxUv)
        val nowStr = AirQualityFormatters.formatUvValue(this, currentUv)
        val maxStr = AirQualityFormatters.formatUvValue(this, todayMaxUv)
        uvGaugeSummaryText.text = getString(R.string.aq_uv_now_max_format, nowStr, maxStr)
    }

    private fun renderDetailsCards(current: AirQualityCurrent?, refTimeLabel: String) {
        val primaryColor = ContextCompat.getColor(this, R.color.forecast_text_primary)
        val secondaryColor = ContextCompat.getColor(this, R.color.forecast_text_secondary)
        val mutedColor = ContextCompat.getColor(this, R.color.forecast_text_muted)
        val unitUgm3 = getString(R.string.aq_unit_ugm3)

        // Clear-Sky UV
        val uvClear = current?.uvIndexClearSky
        val uvClearLevel = AirQualityEvaluator.classifyUv(uvClear)
        val uvClearColor = AirQualityFormatters.uvColor(this, uvClearLevel)
        bindMetricCard(
            card = cardUvClearSky,
            iconRes = R.drawable.ic_air_uv_index_clear_sky,
            title = getString(R.string.aq_uv_clear_sky_label),
            value = AirQualityFormatters.formatUvValue(this, uvClear),
            unit = if (uvClear != null) getString(R.string.aq_unit_uv) else "",
            status = if (uvClearLevel != null) {
                getString(AirQualityFormatters.uvRiskTextRes(uvClearLevel))
            } else {
                getString(R.string.air_quality_no_data)
            },
            valueColor = if (uvClear != null) uvClearColor else mutedColor,
            statusColor = if (uvClearLevel != null) uvClearColor else mutedColor,
            refTime = refTimeLabel,
            hasData = uvClear != null
        )

        // CO
        val co = current?.carbonMonoxide
        bindMetricCard(
            card = cardCo,
            iconRes = R.drawable.ic_air_carbon_monoxide,
            title = getString(R.string.aq_co_label),
            value = AirQualityFormatters.formatConcentration(this, co),
            unit = if (co != null) unitUgm3 else "",
            status = if (co != null) getString(R.string.aq_forecast_concentration) else getString(R.string.air_quality_no_data),
            valueColor = if (co != null) primaryColor else mutedColor,
            statusColor = if (co != null) secondaryColor else mutedColor,
            refTime = refTimeLabel,
            hasData = co != null
        )

        // NO2
        val no2 = current?.nitrogenDioxide
        bindMetricCard(
            card = cardNo2,
            iconRes = R.drawable.ic_air_nitrogen_dioxide,
            title = getString(R.string.aq_no2_label),
            value = AirQualityFormatters.formatConcentration(this, no2),
            unit = if (no2 != null) unitUgm3 else "",
            status = if (no2 != null) getString(R.string.aq_forecast_concentration) else getString(R.string.air_quality_no_data),
            valueColor = if (no2 != null) primaryColor else mutedColor,
            statusColor = if (no2 != null) secondaryColor else mutedColor,
            refTime = refTimeLabel,
            hasData = no2 != null
        )

        // SO2
        val so2 = current?.sulphurDioxide
        bindMetricCard(
            card = cardSo2,
            iconRes = R.drawable.ic_air_sulphur_dioxide,
            title = getString(R.string.aq_so2_label),
            value = AirQualityFormatters.formatConcentration(this, so2),
            unit = if (so2 != null) unitUgm3 else "",
            status = if (so2 != null) getString(R.string.aq_forecast_concentration) else getString(R.string.air_quality_no_data),
            valueColor = if (so2 != null) primaryColor else mutedColor,
            statusColor = if (so2 != null) secondaryColor else mutedColor,
            refTime = refTimeLabel,
            hasData = so2 != null
        )

        // European AQI
        val euAqi = current?.europeanAqi
        val euLevel = AirQualityEvaluator.classifyEuropeanAqi(euAqi)
        val euColor = AirQualityFormatters.europeanAqiColor(this, euLevel)
        bindMetricCard(
            card = cardEuAqi,
            iconRes = R.drawable.ic_air_european_aqi,
            title = getString(R.string.aq_eu_aqi_label),
            value = AirQualityFormatters.formatIntegerIndex(this, euAqi),
            unit = if (euAqi != null) getString(R.string.aq_unit_eaqi) else "",
            status = if (euLevel != null) {
                getString(AirQualityFormatters.europeanAqiTextRes(euLevel))
            } else {
                getString(R.string.air_quality_no_data)
            },
            valueColor = if (euAqi != null) euColor else mutedColor,
            statusColor = if (euLevel != null) euColor else mutedColor,
            refTime = refTimeLabel,
            hasData = euAqi != null
        )

        // Aerosol Optical Depth
        val aod = current?.aerosolOpticalDepth
        bindMetricCard(
            card = cardAod,
            iconRes = R.drawable.ic_air_aerosol_optical_depth,
            title = getString(R.string.aq_aod_label),
            value = AirQualityFormatters.formatAod(this, aod),
            unit = if (aod != null) getString(R.string.aq_unit_aod) else "",
            status = if (aod != null) getString(R.string.aq_forecast_model_value) else getString(R.string.air_quality_no_data),
            valueColor = if (aod != null) primaryColor else mutedColor,
            statusColor = if (aod != null) secondaryColor else mutedColor,
            refTime = refTimeLabel,
            hasData = aod != null
        )
    }

    private fun bindMetricCard(
        card: View,
        @DrawableRes iconRes: Int,
        title: String,
        value: String,
        unit: String,
        status: String,
        valueColor: Int,
        statusColor: Int,
        refTime: String,
        hasData: Boolean
    ) {
        val iconView = card.findViewById<ImageView>(R.id.aqCardIcon)
        val titleView = card.findViewById<TextView>(R.id.aqCardTitle)
        val valueView = card.findViewById<TextView>(R.id.aqCardValue)
        val unitView = card.findViewById<TextView>(R.id.aqCardUnit)
        val statusView = card.findViewById<TextView>(R.id.aqCardStatus)
        val timeView = card.findViewById<TextView>(R.id.aqCardTime)

        iconView.setImageResource(iconRes)
        iconView.contentDescription = title
        titleView.text = title
        valueView.text = value
        valueView.setTextColor(valueColor)
        valueView.textSize = if (hasData) 22f else 15f
        unitView.text = unit
        unitView.visibility = if (hasData && unit.isNotEmpty()) View.VISIBLE else View.GONE
        statusView.text = status
        statusView.setTextColor(statusColor)
        timeView.text = refTime
    }

    private fun renderHourly24(data: AirQualityData, isEnglish: Boolean) {
        hourlyContainer.removeAllViews()
        val nowPrefix = ForecastFormatters.currentLocationHourPrefix(
            data.timezone,
            data.utcOffsetSeconds
        )
        val points = AirQualityEvaluator.extractNext24Hours(data.hourly, nowPrefix)
        if (points.isEmpty()) {
            val emptyView = TextView(this).apply {
                text = getString(R.string.air_quality_no_data)
                setTextColor(ContextCompat.getColor(this@AirQualityActivity, R.color.forecast_text_muted))
                textSize = 14f
            }
            hourlyContainer.addView(emptyView)
            return
        }

        val accentBlue = ContextCompat.getColor(this, R.color.forecast_accent_blue)
        val primaryColor = ContextCompat.getColor(this, R.color.forecast_text_primary)
        val mutedColor = ContextCompat.getColor(this, R.color.forecast_text_muted)
        val dustColor = ContextCompat.getColor(this, R.color.aq_status_dust)
        val ozoneColor = ContextCompat.getColor(this, R.color.aq_status_ozone)
        val unitUgm3 = getString(R.string.aq_unit_ugm3)

        var previousDate: String? = null
        points.forEachIndexed { idx, point ->
            val card = layoutInflater.inflate(
                R.layout.item_air_quality_hourly,
                hourlyContainer,
                false
            )
            val isNow = idx == 0 && point.isoTime.startsWith(nowPrefix)
            card.setBackgroundResource(
                if (isNow) R.drawable.bg_forecast_now_card else R.drawable.bg_forecast_card
            )

            val timeView = card.findViewById<TextView>(R.id.aqHourlyTimeText)
            if (isNow) {
                timeView.text = getString(R.string.forecast_now)
                timeView.setTextColor(accentBlue)
            } else {
                timeView.text = ForecastFormatters.formatHourLabel(point.isoTime, isEnglish)
                timeView.setTextColor(primaryColor)
            }

            val datePart = point.isoTime.substringBefore('T', "")
            val dateBadge = card.findViewById<TextView>(R.id.aqHourlyDateBadge)
            if (datePart.isNotBlank() && (idx == 0 || datePart != previousDate)) {
                dateBadge.text = ForecastFormatters.formatShortDateLabel(datePart, isEnglish)
                dateBadge.visibility = View.VISIBLE
            } else {
                dateBadge.visibility = View.GONE
            }
            if (datePart.isNotBlank()) previousDate = datePart

            val pm10View = card.findViewById<TextView>(R.id.aqHourlyPm10Text)
            val pm10Grade = AirQualityEvaluator.classifyPm10(point.pm10)
            pm10View.text = if (point.pm10 != null) {
                "${AirQualityFormatters.formatConcentration(this, point.pm10)} $unitUgm3"
            } else {
                getString(R.string.air_quality_no_data)
            }
            pm10View.setTextColor(
                if (pm10Grade != null) AirQualityFormatters.fineDustColor(this, pm10Grade) else mutedColor
            )

            val pm25View = card.findViewById<TextView>(R.id.aqHourlyPm25Text)
            val pm25Grade = AirQualityEvaluator.classifyPm25(point.pm25)
            pm25View.text = if (point.pm25 != null) {
                "${AirQualityFormatters.formatConcentration(this, point.pm25)} $unitUgm3"
            } else {
                getString(R.string.air_quality_no_data)
            }
            pm25View.setTextColor(
                if (pm25Grade != null) AirQualityFormatters.fineDustColor(this, pm25Grade) else mutedColor
            )

            val dustView = card.findViewById<TextView>(R.id.aqHourlyDustText)
            dustView.text = if (point.dust != null) {
                "${AirQualityFormatters.formatConcentration(this, point.dust)} $unitUgm3"
            } else {
                getString(R.string.air_quality_no_data)
            }
            dustView.setTextColor(if (point.dust != null) dustColor else mutedColor)

            val uvView = card.findViewById<TextView>(R.id.aqHourlyUvText)
            val uvLevel = AirQualityEvaluator.classifyUv(point.uvIndex)
            uvView.text = if (point.uvIndex != null) {
                "${AirQualityFormatters.formatUvValue(this, point.uvIndex)} ${getString(R.string.aq_unit_uv)}"
            } else {
                getString(R.string.air_quality_no_data)
            }
            uvView.setTextColor(
                if (uvLevel != null) AirQualityFormatters.uvColor(this, uvLevel) else mutedColor
            )

            val ozoneView = card.findViewById<TextView>(R.id.aqHourlyOzoneText)
            ozoneView.text = if (point.ozone != null) {
                "${AirQualityFormatters.formatConcentration(this, point.ozone)} $unitUgm3"
            } else {
                getString(R.string.air_quality_no_data)
            }
            ozoneView.setTextColor(if (point.ozone != null) ozoneColor else mutedColor)

            val aqiView = card.findViewById<TextView>(R.id.aqHourlyAqiText)
            val aqiLevel = AirQualityEvaluator.classifyUsAqi(point.usAqi)
            aqiView.text = if (point.usAqi != null) {
                "${AirQualityFormatters.formatIntegerIndex(this, point.usAqi)} ${getString(R.string.aq_unit_aqi)}"
            } else {
                getString(R.string.air_quality_no_data)
            }
            aqiView.setTextColor(
                if (aqiLevel != null) AirQualityFormatters.usAqiColor(this, aqiLevel) else mutedColor
            )

            hourlyContainer.addView(card)
        }
    }

    private fun renderDaily5(data: AirQualityData, todayIso: String) {
        dailyContainer.removeAllViews()
        val days = AirQualityEvaluator.aggregateDaily(
            hourly = data.hourly,
            startDateIso = todayIso,
            maxDays = 5
        )
        if (days.isEmpty()) {
            val emptyView = TextView(this).apply {
                text = getString(R.string.air_quality_no_data)
                setTextColor(ContextCompat.getColor(this@AirQualityActivity, R.color.forecast_text_muted))
                textSize = 14f
            }
            dailyContainer.addView(emptyView)
            return
        }

        val mutedColor = ContextCompat.getColor(this, R.color.forecast_text_muted)
        val dustColor = ContextCompat.getColor(this, R.color.aq_status_dust)
        val unitUgm3 = getString(R.string.aq_unit_ugm3)

        for (day in days) {
            val card = layoutInflater.inflate(
                R.layout.item_air_quality_daily,
                dailyContainer,
                false
            )
            val isToday = day.isoDate == todayIso
            card.setBackgroundResource(
                if (isToday) R.drawable.bg_forecast_now_card else R.drawable.bg_forecast_card
            )

            card.findViewById<TextView>(R.id.aqDailyDateText).text =
                ForecastFormatters.formatDailyDateTitle(
                    this,
                    day.isoDate,
                    data.timezone,
                    data.utcOffsetSeconds
                )

            val incompleteBadge = card.findViewById<TextView>(R.id.aqDailyIncompleteBadge)
            if (day.isIncomplete) {
                val validMin = minOf(
                    day.validPm10Count,
                    day.validPm25Count,
                    day.validDustCount,
                    day.validUvCount,
                    day.validUsAqiCount
                )
                incompleteBadge.text = getString(R.string.aq_incomplete_day_badge, validMin)
                incompleteBadge.visibility = View.VISIBLE
            } else {
                incompleteBadge.visibility = View.GONE
            }

            // PM10 avg / max
            val pm10View = card.findViewById<TextView>(R.id.aqDailyPm10Text)
            if (day.pm10Avg != null && day.pm10Max != null) {
                val avgStr = AirQualityFormatters.formatConcentration(this, day.pm10Avg)
                val maxStr = AirQualityFormatters.formatConcentration(this, day.pm10Max)
                pm10View.text = "${getString(R.string.aq_avg_max_format, avgStr, maxStr)} $unitUgm3"
                pm10View.setTextColor(
                    AirQualityFormatters.fineDustColor(
                        this,
                        AirQualityEvaluator.classifyPm10(day.pm10Max)
                    )
                )
            } else {
                pm10View.text = getString(R.string.air_quality_no_data)
                pm10View.setTextColor(mutedColor)
            }

            // PM2.5 avg / max
            val pm25View = card.findViewById<TextView>(R.id.aqDailyPm25Text)
            if (day.pm25Avg != null && day.pm25Max != null) {
                val avgStr = AirQualityFormatters.formatConcentration(this, day.pm25Avg)
                val maxStr = AirQualityFormatters.formatConcentration(this, day.pm25Max)
                pm25View.text = "${getString(R.string.aq_avg_max_format, avgStr, maxStr)} $unitUgm3"
                pm25View.setTextColor(
                    AirQualityFormatters.fineDustColor(
                        this,
                        AirQualityEvaluator.classifyPm25(day.pm25Max)
                    )
                )
            } else {
                pm25View.text = getString(R.string.air_quality_no_data)
                pm25View.setTextColor(mutedColor)
            }

            // Mineral Dust max
            val dustView = card.findViewById<TextView>(R.id.aqDailyDustText)
            if (day.dustMax != null) {
                val maxStr = AirQualityFormatters.formatConcentration(this, day.dustMax)
                dustView.text = "${getString(R.string.aq_max_only_format, maxStr)} $unitUgm3"
                dustView.setTextColor(dustColor)
            } else {
                dustView.text = getString(R.string.air_quality_no_data)
                dustView.setTextColor(mutedColor)
            }

            // Max UV
            val uvView = card.findViewById<TextView>(R.id.aqDailyUvText)
            val uvLevel = AirQualityEvaluator.classifyUv(day.uvMax)
            if (day.uvMax != null && uvLevel != null) {
                val maxStr = AirQualityFormatters.formatUvValue(this, day.uvMax)
                val levelStr = getString(AirQualityFormatters.uvRiskTextRes(uvLevel))
                uvView.text = "${getString(R.string.aq_max_only_format, maxStr)} ${getString(R.string.aq_unit_uv)} ($levelStr)"
                uvView.setTextColor(AirQualityFormatters.uvColor(this, uvLevel))
            } else {
                uvView.text = getString(R.string.air_quality_no_data)
                uvView.setTextColor(mutedColor)
            }

            // Daily AQI (US AQI avg/max + category)
            val aqiView = card.findViewById<TextView>(R.id.aqDailyAqiText)
            val aqiLevel = AirQualityEvaluator.classifyUsAqi(day.usAqiMax)
            if (day.usAqiAvg != null && day.usAqiMax != null && aqiLevel != null) {
                val avgStr = AirQualityFormatters.formatIntegerIndex(this, day.usAqiAvg)
                val maxStr = AirQualityFormatters.formatIntegerIndex(this, day.usAqiMax)
                val levelStr = getString(AirQualityFormatters.usAqiTextRes(aqiLevel))
                aqiView.text = "${getString(R.string.aq_avg_max_format, avgStr, maxStr)} ${getString(R.string.aq_unit_aqi)} ($levelStr)"
                aqiView.setTextColor(AirQualityFormatters.usAqiColor(this, aqiLevel))
            } else {
                aqiView.text = getString(R.string.air_quality_no_data)
                aqiView.setTextColor(mutedColor)
            }

            dailyContainer.addView(card)
        }
    }

    override fun onDestroy() {
        loadJob?.cancel()
        super.onDestroy()
    }
}
