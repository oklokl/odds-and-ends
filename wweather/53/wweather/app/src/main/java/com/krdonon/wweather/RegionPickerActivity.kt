package com.krdonon.wweather

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.EnumMap
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class RegionPickerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_INITIAL_AREA_NAME = "extra_initial_area_name"
        const val EXTRA_ACTION = "extra_action"
        const val ACTION_SELECTED = "select"
        const val ACTION_RESET = "reset"
        const val EXTRA_SELECTED_LAT = "extra_selected_lat"
        const val EXTRA_SELECTED_LON = "extra_selected_lon"
        const val EXTRA_SELECTED_NAME = "extra_selected_name"

        private const val PREF_SETTINGS = "settings"
        private const val PREF_LAST_STN = "last_stn"
        private const val PREF_SELECTED_STN = "selected_stn"
        private const val PREF_PIN_ENABLED = "selected_stn_pinned"
        private const val PREF_MANUAL_LAT = "manual_lat"
        private const val PREF_MANUAL_LON = "manual_lon"
        private const val PREF_MANUAL_NAME = "manual_name"
        private const val PREF_MANUAL_COUNTRY = "manual_country"
        private const val PREF_MANUAL_ID = "manual_id"
        private const val PREF_LAST_TIMEZONE = "last_timezone"
        private const val PREF_LAST_UTC_OFFSET = "last_utc_offset"
        private const val PREF_LAST_TZ_ABBR = "last_tz_abbr"
        private const val PREF_SCROLL_SENSITIVITY = "region_scroll_sensitivity"
    }

    private val prefs by lazy { getSharedPreferences(PREF_SETTINGS, MODE_PRIVATE) }

    private lateinit var rootView: View
    private lateinit var contentColumn: LinearLayout
    private lateinit var backButton: ImageButton
    private lateinit var topExitButton: TextView
    private lateinit var subtitleSourcesView: TextView
    private lateinit var pinnedLabel: TextView
    private lateinit var searchField: EditText
    private lateinit var clearSearchButton: View
    private lateinit var searchProgress: ProgressBar
    private lateinit var sensitivity1: TextView
    private lateinit var sensitivity2: TextView
    private lateinit var sensitivity3: TextView
    private lateinit var infoBanner: View
    private lateinit var previewScrollView: HorizontalScrollView
    private lateinit var previewScrollLeft: TextView
    private lateinit var previewScrollRight: TextView
    private lateinit var selectedLabel: TextView
    private lateinit var listContainer: View
    private lateinit var recyclerView: FastFlingRecyclerView
    private lateinit var fastScroller: RegionFastScrollerView
    private lateinit var loadingGroup: View
    private lateinit var loadingText: TextView
    private lateinit var searchButton: Button
    private lateinit var resetButton: Button
    private lateinit var pinButton: Button
    private lateinit var confirmButton: Button
    private lateinit var closeButton: Button

    private var allRegionsData: MultiCountryRegions? = null
    private var groupedResults: Map<RegionCountry, List<LocalRegion>> = emptyMap()
    private var selectedRegion: LocalRegion? = null
    private var activePostalCountries: Set<RegionCountry> = emptySet()
    private var loadJob: Job? = null
    private var filterJob: Job? = null

    private val manualExpandedStates = EnumMap<RegionCountry, Boolean>(RegionCountry::class.java)
    private val activeExpandedStates = EnumMap<RegionCountry, Boolean>(RegionCountry::class.java)
    private lateinit var adapter: RegionPickerAdapter

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(FontScaleLock.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_region_picker)

        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        bindViews()
        applyInsetsAndResponsiveWidth()
        setupHeaderAndButtons()
        setupSensitivityControls()
        setupRecyclerAndSearch()
        loadRegions()
    }

    private fun bindViews() {
        rootView = findViewById(R.id.regionPickerRoot)
        contentColumn = findViewById(R.id.regionPickerColumn)
        backButton = findViewById(R.id.regionBackButton)
        topExitButton = findViewById(R.id.regionTopExitButton)
        subtitleSourcesView = findViewById(R.id.regionOpenMeteoSubtitle)
        pinnedLabel = findViewById(R.id.regionDialogPinnedText)
        searchField = findViewById(R.id.regionSearchEditText)
        clearSearchButton = findViewById(R.id.regionClearSearchButton)
        searchProgress = findViewById(R.id.regionSearchProgress)
        sensitivity1 = findViewById(R.id.regionSensitivity1)
        sensitivity2 = findViewById(R.id.regionSensitivity2)
        sensitivity3 = findViewById(R.id.regionSensitivity3)
        infoBanner = findViewById(R.id.regionInfoBanner)
        previewScrollView = findViewById(R.id.regionPreviewScrollView)
        previewScrollLeft = findViewById(R.id.regionPreviewScrollLeft)
        previewScrollRight = findViewById(R.id.regionPreviewScrollRight)
        selectedLabel = findViewById(R.id.regionDialogSelectedText)
        listContainer = findViewById(R.id.regionListContainer)
        recyclerView = findViewById(R.id.regionRecyclerView)
        fastScroller = findViewById(R.id.regionFastScroller)
        loadingGroup = findViewById(R.id.regionLoadingGroup)
        loadingText = findViewById(R.id.regionLoadingText)
        searchButton = findViewById(R.id.regionSearchButton)
        resetButton = findViewById(R.id.regionResetButton)
        pinButton = findViewById(R.id.regionPinButton)
        confirmButton = findViewById(R.id.regionConfirmButton)
        closeButton = findViewById(R.id.regionCloseButton)
    }

    private fun applyInsetsAndResponsiveWidth() {
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            v.setPadding(
                bars.left,
                bars.top,
                bars.right,
                maxOf(bars.bottom, ime.bottom)
            )
            infoBanner.visibility = if (imeVisible) View.GONE else View.VISIBLE
            insets
        }
        ViewCompat.requestApplyInsets(rootView)

        val maxWidthPx = (760 * resources.displayMetrics.density).roundToInt()
        rootView.post {
            val w = rootView.width.coerceAtMost(maxWidthPx)
            if (w > 0 && contentColumn.layoutParams.width != w) {
                contentColumn.layoutParams = contentColumn.layoutParams.apply {
                    width = w
                }
            }
        }
    }

    private fun setupHeaderAndButtons() {
        val hasPinned = prefs.getBoolean(PREF_PIN_ENABLED, false) &&
            (prefs.getInt(PREF_SELECTED_STN, 0) > 0 ||
                (prefs.contains(PREF_MANUAL_LAT) && prefs.contains(PREF_MANUAL_LON)))
        pinnedLabel.text = if (hasPinned) {
            val saved = prefs.getString(PREF_MANUAL_NAME, null)
                ?: getString(R.string.region_selected_prefix)
            getString(R.string.region_pinned_value, saved)
        } else {
            getString(R.string.region_pinned_none)
        }

        subtitleSourcesView.setOnClickListener { showDataSourcesDialog() }

        val initialName = prefs.getString(PREF_MANUAL_NAME, null)?.takeIf { it.isNotBlank() }
            ?: intent.getStringExtra(EXTRA_INITIAL_AREA_NAME)?.takeIf { it.isNotBlank() }
        updatePreviewText(initialName, isExplicitSelection = false)

        val scrollStepPx = (220 * resources.displayMetrics.density).roundToInt()
        previewScrollLeft.setOnClickListener {
            previewScrollView.smoothScrollBy(-scrollStepPx, 0)
        }
        previewScrollRight.setOnClickListener {
            previewScrollView.smoothScrollBy(scrollStepPx, 0)
        }

        val finishCancel = View.OnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }
        backButton.setOnClickListener(finishCancel)
        topExitButton.setOnClickListener(finishCancel)
        closeButton.setOnClickListener(finishCancel)

        confirmButton.setOnClickListener { applySelection(pin = false) }
        pinButton.setOnClickListener { applySelection(pin = true) }
        resetButton.setOnClickListener {
            setResult(
                RESULT_OK,
                Intent().putExtra(EXTRA_ACTION, ACTION_RESET)
            )
            finish()
        }
    }

    private fun setupSensitivityControls() {
        val views = listOf(sensitivity1, sensitivity2, sensitivity3)
        fun applyLevel(level: Int) {
            val clamped = level.coerceIn(1, 3)
            recyclerView.sensitivityLevel = clamped
            prefs.edit().putInt(PREF_SCROLL_SENSITIVITY, clamped).apply()
            views.forEachIndexed { idx, view ->
                val active = (idx + 1) == clamped
                view.setBackgroundResource(
                    if (active) R.drawable.bg_sensitivity_circle_active
                    else R.drawable.bg_sensitivity_circle_inactive
                )
                view.setTextColor(
                    ContextCompat.getColor(
                        this,
                        if (active) R.color.white else R.color.text_secondary
                    )
                )
            }
        }
        applyLevel(prefs.getInt(PREF_SCROLL_SENSITIVITY, 1))
        sensitivity1.setOnClickListener { applyLevel(1) }
        sensitivity2.setOnClickListener { applyLevel(2) }
        sensitivity3.setOnClickListener { applyLevel(3) }
    }

    private fun setupRecyclerAndSearch() {
        val initialCountry = RegionCountry.fromCode(prefs.getString(PREF_MANUAL_COUNTRY, null))
            ?: RegionCountry.KR
        for (c in RegionCountry.ORDERED) {
            manualExpandedStates[c] = (c == initialCountry)
        }
        activeExpandedStates.putAll(manualExpandedStates)

        adapter = RegionPickerAdapter(
            onToggleCountry = { country ->
                recyclerView.abortFling()
                val next = !(activeExpandedStates[country] ?: false)
                activeExpandedStates[country] = next
                if (searchField.text?.toString().isNullOrBlank()) {
                    manualExpandedStates[country] = next
                }
                adapter.setData(
                    grouped = groupedResults,
                    expandedStates = activeExpandedStates,
                    selectedRegionKey = selectedRegion?.uniqueKey(),
                    postalCountries = activePostalCountries
                )
                recyclerView.post { fastScroller.syncFromRecyclerView() }
            },
            onRegionClick = { region ->
                if (!region.isSelectable || !region.latitude.isFinite() || !region.longitude.isFinite()) {
                    Toast.makeText(
                        this,
                        getString(R.string.region_postal_no_coords_toast),
                        Toast.LENGTH_SHORT
                    ).show()
                    return@RegionPickerAdapter
                }
                selectedRegion = region
                updatePreviewText(region.name, isExplicitSelection = true)
                adapter.setSelectedRegionKey(region.uniqueKey())
            }
        )

        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.setHasFixedSize(false)
        recyclerView.adapter = adapter
        fastScroller.attachTo(recyclerView)

        searchButton.setOnClickListener {
            hideKeyboard()
            runFilter(searchField.text?.toString().orEmpty(), immediate = true)
        }
        clearSearchButton.setOnClickListener {
            searchField.setText("")
            runFilter("", immediate = true)
        }
        searchField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                runFilter(searchField.text?.toString().orEmpty(), immediate = true)
                true
            } else {
                false
            }
        }
        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                clearSearchButton.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                runFilter(q, immediate = false)
            }
        })
    }

    private fun isEnglishLocale(): Boolean {
        val lang = resources.configuration.locales[0]?.language
        return lang?.equals("en", ignoreCase = true) == true
    }

    private fun loadRegions() {
        listContainer.visibility = View.GONE
        loadingText.setText(R.string.region_loading)
        loadingGroup.visibility = View.VISIBLE

        loadJob = lifecycleScope.launch {
            val data = LocalRegionRepository.loadAll(applicationContext)
            if (isFinishing || isDestroyed) return@launch
            allRegionsData = data
            val totalCount = RegionCountry.ORDERED.sumOf { data.regionsFor(it).size }
            if (totalCount == 0) {
                loadingGroup.visibility = View.GONE
                Toast.makeText(
                    this@RegionPickerActivity,
                    getString(R.string.region_csv_error),
                    Toast.LENGTH_LONG
                ).show()
                setResult(RESULT_CANCELED)
                finish()
                return@launch
            }

            val savedName = prefs.getString(PREF_MANUAL_NAME, null)
            val savedCountry = RegionCountry.fromCode(prefs.getString(PREF_MANUAL_COUNTRY, null))
            val savedId = prefs.getString(PREF_MANUAL_ID, null)
            val preselected = if (!savedName.isNullOrBlank()) {
                val searchOrder = if (savedCountry != null) {
                    listOf(savedCountry) + RegionCountry.ORDERED.filter { it != savedCountry }
                } else {
                    RegionCountry.ORDERED
                }
                searchOrder.asSequence()
                    .mapNotNull { c -> data.regionsFor(c).firstOrNull { it.name == savedName } }
                    .firstOrNull()
            } else {
                null
            }
            if (preselected != null) {
                selectedRegion = preselected
                manualExpandedStates.keys.forEach { manualExpandedStates[it] = (it == preselected.country) }
                activeExpandedStates.putAll(manualExpandedStates)
                updatePreviewText(preselected.name, isExplicitSelection = true)
            } else if (
                (savedId?.startsWith("JP:POSTAL:") == true || savedId?.startsWith("US:ZIP:") == true) &&
                !savedName.isNullOrBlank() &&
                prefs.contains(PREF_MANUAL_LAT) &&
                prefs.contains(PREF_MANUAL_LON)
            ) {
                val savedLat = prefs.getFloat(PREF_MANUAL_LAT, 0f).toDouble()
                val savedLon = prefs.getFloat(PREF_MANUAL_LON, 0f).toDouble()
                val postalCountry = if (savedId.startsWith("US:ZIP:")) RegionCountry.US else RegionCountry.JP
                if (savedLat.isFinite() && savedLon.isFinite()) {
                    selectedRegion = LocalRegion(
                        name = savedName,
                        latitude = savedLat,
                        longitude = savedLon,
                        country = postalCountry,
                        displayName = savedName,
                        regionType = if (postalCountry == RegionCountry.US) "us_postal" else "jp_postal",
                        savedId = savedId
                    )
                    manualExpandedStates.keys.forEach { manualExpandedStates[it] = (it == postalCountry) }
                    activeExpandedStates.putAll(manualExpandedStates)
                    updatePreviewText(savedName, isExplicitSelection = true)
                }
            }

            val currentQuery = searchField.text?.toString().orEmpty()
            val jpPostalCode = RegionSearchNormalizer.parseJapanPostalCodeQuery(currentQuery)
            val usPostalCode = if (jpPostalCode == null) {
                RegionSearchNormalizer.parseUsPostalCodeQuery(currentQuery)
            } else {
                null
            }
            when {
                jpPostalCode != null -> {
                    val postalHits = LocalRegionRepository.searchJapanPostal(
                        applicationContext,
                        jpPostalCode,
                        isEnglishLocale()
                    )
                    val baseFiltered = withContext(Dispatchers.Default) {
                        LocalRegionRepository.searchAll(data, currentQuery)
                    }
                    val combined = LinkedHashMap<RegionCountry, List<LocalRegion>>(baseFiltered)
                    combined[RegionCountry.JP] = postalHits
                    groupedResults = combined
                    activePostalCountries = setOf(RegionCountry.JP)
                    for (c in RegionCountry.ORDERED) {
                        activeExpandedStates[c] = (c == RegionCountry.JP) || (combined[c]?.isNotEmpty() == true)
                    }
                }
                usPostalCode != null -> {
                    val postalHits = LocalRegionRepository.searchUsaPostal(
                        applicationContext,
                        usPostalCode,
                        isEnglishLocale()
                    )
                    val baseFiltered = withContext(Dispatchers.Default) {
                        LocalRegionRepository.searchAll(data, currentQuery)
                    }
                    val combined = LinkedHashMap<RegionCountry, List<LocalRegion>>(baseFiltered)
                    combined[RegionCountry.US] = postalHits
                    groupedResults = combined
                    activePostalCountries = setOf(RegionCountry.US)
                    for (c in RegionCountry.ORDERED) {
                        activeExpandedStates[c] = (c == RegionCountry.US) || (combined[c]?.isNotEmpty() == true)
                    }
                }
                else -> {
                    activePostalCountries = emptySet()
                    groupedResults = withContext(Dispatchers.Default) {
                        LocalRegionRepository.searchAll(data, currentQuery)
                    }
                    if (currentQuery.isNotBlank()) {
                        for (c in RegionCountry.ORDERED) {
                            activeExpandedStates[c] = (groupedResults[c]?.isNotEmpty() == true)
                        }
                    }
                }
            }

            loadingGroup.visibility = View.GONE
            listContainer.visibility = View.VISIBLE
            adapter.setData(
                grouped = groupedResults,
                expandedStates = activeExpandedStates,
                selectedRegionKey = selectedRegion?.uniqueKey(),
                postalCountries = activePostalCountries
            )

            if (preselected != null && currentQuery.isBlank()) {
                val pos = adapter.findAdapterPosition(preselected)
                if (pos != RecyclerView.NO_POSITION) {
                    recyclerView.scrollToPosition(pos)
                }
            }
            recyclerView.post { fastScroller.syncFromRecyclerView() }
        }
    }

    private fun runFilter(query: String, immediate: Boolean) {
        val data = allRegionsData ?: return
        filterJob?.cancel()
        recyclerView.abortFling()
        searchProgress.visibility = View.VISIBLE
        filterJob = lifecycleScope.launch {
            val trimmed = query.trim()
            val jpPostalCode = RegionSearchNormalizer.parseJapanPostalCodeQuery(trimmed)
            val usPostalCode = if (jpPostalCode == null) {
                RegionSearchNormalizer.parseUsPostalCodeQuery(trimmed)
            } else {
                null
            }
            val overlayTextRes = when {
                jpPostalCode != null -> R.string.region_postal_searching
                usPostalCode != null -> R.string.region_us_postal_searching
                else -> R.string.region_searching
            }

            val delayedOverlayJob = if (immediate) {
                loadingText.setText(overlayTextRes)
                loadingGroup.visibility = View.VISIBLE
                null
            } else {
                launch {
                    delay(200L)
                    loadingText.setText(overlayTextRes)
                    loadingGroup.visibility = View.VISIBLE
                }
            }
            try {
                if (!immediate) {
                    delay(150L)
                }
                val startedAt = SystemClock.elapsedRealtime()
                val filtered: Map<RegionCountry, List<LocalRegion>>
                val postalCountries: Set<RegionCountry>

                when {
                    jpPostalCode != null -> {
                        val postalHits = LocalRegionRepository.searchJapanPostal(
                            applicationContext,
                            jpPostalCode,
                            isEnglishLocale()
                        )
                        val baseFiltered = withContext(Dispatchers.Default) {
                            LocalRegionRepository.searchAll(data, trimmed)
                        }
                        val combined = LinkedHashMap<RegionCountry, List<LocalRegion>>(baseFiltered)
                        combined[RegionCountry.JP] = postalHits
                        filtered = combined
                        postalCountries = setOf(RegionCountry.JP)
                    }
                    usPostalCode != null -> {
                        val postalHits = LocalRegionRepository.searchUsaPostal(
                            applicationContext,
                            usPostalCode,
                            isEnglishLocale()
                        )
                        val baseFiltered = withContext(Dispatchers.Default) {
                            LocalRegionRepository.searchAll(data, trimmed)
                        }
                        val combined = LinkedHashMap<RegionCountry, List<LocalRegion>>(baseFiltered)
                        combined[RegionCountry.US] = postalHits
                        filtered = combined
                        postalCountries = setOf(RegionCountry.US)
                    }
                    else -> {
                        filtered = withContext(Dispatchers.Default) {
                            LocalRegionRepository.searchAll(data, trimmed)
                        }
                        postalCountries = emptySet()
                    }
                }

                if (immediate) {
                    val elapsed = SystemClock.elapsedRealtime() - startedAt
                    if (elapsed < 120L) {
                        delay(120L - elapsed)
                    }
                }
                groupedResults = filtered
                activePostalCountries = postalCountries

                if (postalCountries.isNotEmpty()) {
                    for (c in RegionCountry.ORDERED) {
                        activeExpandedStates[c] = (c in postalCountries) || (filtered[c]?.isNotEmpty() == true)
                    }
                } else if (trimmed.isNotEmpty()) {
                    for (c in RegionCountry.ORDERED) {
                        activeExpandedStates[c] = (filtered[c]?.isNotEmpty() == true)
                    }
                } else {
                    for (c in RegionCountry.ORDERED) {
                        activeExpandedStates[c] = manualExpandedStates[c] ?: (c == RegionCountry.KR)
                    }
                }
                adapter.setData(
                    grouped = groupedResults,
                    expandedStates = activeExpandedStates,
                    selectedRegionKey = selectedRegion?.uniqueKey(),
                    postalCountries = activePostalCountries
                )
                recyclerView.scrollToPosition(0)
                recyclerView.post { fastScroller.syncFromRecyclerView() }
            } finally {
                delayedOverlayJob?.cancel()
                searchProgress.visibility = View.INVISIBLE
                if (allRegionsData != null) {
                    loadingGroup.visibility = View.GONE
                    listContainer.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun updatePreviewText(name: String?, isExplicitSelection: Boolean) {
        if (!name.isNullOrBlank()) {
            selectedLabel.text = name
            selectedLabel.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (isExplicitSelection) R.color.brand_green_dark else R.color.text_primary
                )
            )
            previewScrollView.post { previewScrollView.scrollTo(0, 0) }
        } else {
            selectedLabel.setText(R.string.region_select_prompt)
            selectedLabel.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        }
    }

    private fun applySelection(pin: Boolean) {
        val region = selectedRegion ?: run {
            Toast.makeText(this, getString(R.string.region_toast_pick_first), Toast.LENGTH_SHORT).show()
            return
        }
        if (!region.isSelectable || !region.latitude.isFinite() || !region.longitude.isFinite()) {
            Toast.makeText(
                this,
                getString(R.string.region_postal_no_coords_toast),
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val editor = prefs.edit()
            .putFloat(PREF_MANUAL_LAT, region.latitude.toFloat())
            .putFloat(PREF_MANUAL_LON, region.longitude.toFloat())
            .putString(PREF_MANUAL_NAME, region.name)
            .putString(PREF_MANUAL_COUNTRY, region.country.code)
            .remove(PREF_LAST_TIMEZONE)
            .remove(PREF_LAST_UTC_OFFSET)
            .remove(PREF_LAST_TZ_ABBR)
            .putBoolean(PREF_PIN_ENABLED, pin)

        if (region.savedId != null) {
            editor.putString(PREF_MANUAL_ID, region.savedId)
        } else {
            editor.remove(PREF_MANUAL_ID)
        }

        if (region.country == RegionCountry.KR) {
            val station = nearestStation(region.latitude, region.longitude)
            if (station != null) {
                editor.putInt(PREF_SELECTED_STN, station.id)
                    .putInt(PREF_LAST_STN, station.id)
            }
        } else {
            editor.remove(PREF_SELECTED_STN)
                .remove(PREF_LAST_STN)
        }
        editor.apply()

        val msgRes = if (pin) R.string.region_toast_pinned else R.string.region_toast_selected
        Toast.makeText(this, getString(msgRes, region.name), Toast.LENGTH_SHORT).show()

        setResult(
            RESULT_OK,
            Intent()
                .putExtra(EXTRA_ACTION, ACTION_SELECTED)
                .putExtra(EXTRA_SELECTED_LAT, region.latitude)
                .putExtra(EXTRA_SELECTED_LON, region.longitude)
                .putExtra(EXTRA_SELECTED_NAME, region.name)
        )
        finish()
    }

    private fun showDataSourcesDialog() {
        val padH = (20 * resources.displayMetrics.density).roundToInt()
        val padV = (12 * resources.displayMetrics.density).roundToInt()
        val msgView = TextView(this).apply {
            text = getString(R.string.data_sources_message)
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@RegionPickerActivity, R.color.text_primary))
            setLinkTextColor(ContextCompat.getColor(this@RegionPickerActivity, R.color.brand_blue_dark))
            setLineSpacing(0f, 1.2f)
            setPadding(padH, padV, padH, padV)
            Linkify.addLinks(this, Linkify.WEB_URLS)
            movementMethod = LinkMovementMethod.getInstance()
        }
        val scroll = ScrollView(this).apply {
            addView(msgView)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.data_sources_title)
            .setView(scroll)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun nearestStation(lat: Double, lon: Double): Station? {
        if (StationRepo.stations.isEmpty()) return null
        var best = StationRepo.stations.first()
        var min = Double.MAX_VALUE
        for (s in StationRepo.stations) {
            val d = haversine(lat, lon, s.lat, s.lon)
            if (d < min) {
                min = d
                best = s
            }
        }
        return best
    }

    private fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val earthRadiusM = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) *
            cos(Math.toRadians(lat2)) *
            sin(dLon / 2).pow(2)
        return 2 * earthRadiusM * atan2(sqrt(a), sqrt(1 - a))
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchField.windowToken, 0)
    }

    override fun onDestroy() {
        recyclerView.abortFling()
        loadJob?.cancel()
        filterJob?.cancel()
        super.onDestroy()
    }
}
