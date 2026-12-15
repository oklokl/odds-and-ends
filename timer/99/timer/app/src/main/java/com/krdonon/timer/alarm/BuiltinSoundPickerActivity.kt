package com.krdonon.timer.alarm

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.slider.Slider
import com.krdonon.timer.AppColorTheme
import com.krdonon.timer.AppLanguagePrefs
import com.krdonon.timer.AppThemePrefs
import com.krdonon.timer.BaseActivity
import com.krdonon.timer.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BuiltinSoundPickerActivity : BaseActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var progressLoading: ProgressBar
    private lateinit var tvEmpty: TextView
    private lateinit var tvCustomActiveBanner: TextView
    private lateinit var sliderVolume: Slider
    private lateinit var tvVolumePercent: TextView
    private lateinit var ivVolumeIcon: ImageView
    private lateinit var adapter: BuiltinSoundAdapter

    private var pickerTarget: String = TARGET_TIMER

    private val isWeekdayAlarmTarget: Boolean
        get() = pickerTarget == TARGET_WEEKDAY_ALARM

    override fun onCreate(savedInstanceState: Bundle?) {
        AppThemePrefs.applyTheme(this)
        val barStyle = AppThemePrefs.systemBarStyle(this)
        enableEdgeToEdge(
            statusBarStyle = barStyle,
            navigationBarStyle = barStyle,
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        pickerTarget = intent.getStringExtra(EXTRA_TARGET) ?: TARGET_TIMER
        setContentView(R.layout.activity_builtin_sound_picker)

        setupInsets()
        bindViews()
        setupVolumeSlider()
        loadSoundList()
    }

    private fun setupInsets() {
        val topBar = findViewById<View>(R.id.topBar)
        val volumeBarContainer = findViewById<View>(R.id.volumeBarContainer)
        val rv = findViewById<RecyclerView>(R.id.rvBuiltinSounds)

        val topLeft = topBar.paddingLeft
        val topTop = topBar.paddingTop
        val topRight = topBar.paddingRight
        val topBottom = topBar.paddingBottom

        val volLeft = volumeBarContainer.paddingLeft
        val volTop = volumeBarContainer.paddingTop
        val volRight = volumeBarContainer.paddingRight
        val volBottom = volumeBarContainer.paddingBottom

        val rvLeft = rv.paddingLeft
        val rvTop = rv.paddingTop
        val rvRight = rv.paddingRight
        val rvBottom = rv.paddingBottom

        val root = findViewById<View>(R.id.builtinPickerRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            topBar.setPadding(topLeft + bars.left, topTop + bars.top, topRight + bars.right, topBottom)
            volumeBarContainer.setPadding(
                volLeft + bars.left,
                volTop,
                volRight + bars.right,
                volBottom + bars.bottom
            )
            rv.setPadding(rvLeft + bars.left, rvTop, rvRight + bars.right, rvBottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun bindViews() {
        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            finish()
        }

        recyclerView = findViewById(R.id.rvBuiltinSounds)
        progressLoading = findViewById(R.id.progressLoading)
        tvEmpty = findViewById(R.id.tvEmpty)
        tvCustomActiveBanner = findViewById(R.id.tvCustomActiveBanner)
        sliderVolume = findViewById(R.id.sliderVolume)
        tvVolumePercent = findViewById(R.id.tvVolumePercent)
        ivVolumeIcon = findViewById(R.id.ivVolumeIcon)

        adapter = BuiltinSoundAdapter { row ->
            onSoundRowClicked(row)
        }
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter
    }

    private fun getSavedVolumePercent(): Int =
        if (isWeekdayAlarmTarget) AlarmSoundPrefs.getVolumePercent(this)
        else TimerAlarmPrefs.getVolumePercent(this)

    private fun saveVolumePercent(pct: Int) {
        if (isWeekdayAlarmTarget) AlarmSoundPrefs.setVolumePercent(this, pct)
        else TimerAlarmPrefs.setVolumePercent(this, pct)
    }

    private fun getSavedVolumeScalar(): Float =
        if (isWeekdayAlarmTarget) AlarmSoundPrefs.getVolumeScalar(this)
        else TimerAlarmPrefs.getVolumeScalar(this)

    private fun validateSelectedSound() {
        if (isWeekdayAlarmTarget) AlarmSoundPrefs.validateOrResetToDefault(this)
        else TimerAlarmPrefs.validateOrResetToDefault(this)
    }

    private fun getSelectedSoundType(): TimerSoundType =
        if (isWeekdayAlarmTarget) AlarmSoundPrefs.getSoundType(this)
        else TimerAlarmPrefs.getSoundType(this)

    private fun getSelectedBuiltinPath(): String? =
        if (isWeekdayAlarmTarget) AlarmSoundPrefs.getBuiltinPath(this)
        else TimerAlarmPrefs.getBuiltinPath(this)

    private fun getSelectedCustomName(): String? =
        if (isWeekdayAlarmTarget) AlarmSoundPrefs.getCustomName(this)
        else TimerAlarmPrefs.getCustomName(this)

    private fun setSelectedDefault() {
        if (isWeekdayAlarmTarget) AlarmSoundPrefs.setDefault(this)
        else TimerAlarmPrefs.setDefault(this)
    }

    private fun setSelectedBuiltin(relativePath: String, displayName: String): Boolean =
        if (isWeekdayAlarmTarget) AlarmSoundPrefs.setBuiltin(this, relativePath, displayName)
        else TimerAlarmPrefs.setBuiltin(this, relativePath, displayName)

    private fun setupVolumeSlider() {
        val theme = AppThemePrefs.getSelectedTheme(this)
        val isAmoled = theme == AppColorTheme.AMOLED_BLACK
        val accent = if (isAmoled) Color.WHITE else AppThemePrefs.resolveColor(this, R.attr.appAccentPrimary)
        val trackInactive = if (isAmoled) 0xFF444444.toInt() else AppThemePrefs.resolveColor(this, R.attr.appPrimaryContainer)

        ivVolumeIcon.imageTintList = ColorStateList.valueOf(accent)
        sliderVolume.thumbTintList = ColorStateList.valueOf(accent)
        sliderVolume.trackActiveTintList = ColorStateList.valueOf(accent)
        sliderVolume.trackInactiveTintList = ColorStateList.valueOf(trackInactive)

        val initialPct = getSavedVolumePercent()
        sliderVolume.value = initialPct.toFloat()
        tvVolumePercent.text = getString(R.string.builtin_sound_volume_pct, initialPct)

        sliderVolume.addOnChangeListener { _, value, fromUser ->
            val pct = value.toInt().coerceIn(0, 100)
            tvVolumePercent.text = getString(R.string.builtin_sound_volume_pct, pct)
            if (fromUser) {
                saveVolumePercent(pct)
                BuiltinPreviewPlayer.updateVolume(pct / 100f)
            }
        }
    }

    private fun loadSoundList() {
        progressLoading.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE

        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                validateSelectedSound()
                val rootCategoryTitle = getString(R.string.builtin_sound_root_category)
                val locale = AppLanguagePrefs.getEffectiveLocale(this@BuiltinSoundPickerActivity)
                val categories = BuiltinSoundCatalog.loadCategories(
                    context = this@BuiltinSoundPickerActivity,
                    rootCategoryTitle = rootCategoryTitle,
                    locale = locale,
                )
                val currentSelection = resolveCurrentSelectionKey()
                val customBannerName = if (currentSelection is SelectedSoundKey.None) {
                    getSelectedCustomName()
                } else {
                    null
                }

                val rows = buildList {
                    add(BuiltinSoundListRow.CategoryHeader(getString(R.string.builtin_sound_default_category), isFirst = true))
                    add(BuiltinSoundListRow.DefaultSound(getString(R.string.builtin_sound_default_item)))
                    categories.forEach { category ->
                        add(BuiltinSoundListRow.CategoryHeader(category.displayTitle, isFirst = false))
                        category.items.forEach { item ->
                            add(BuiltinSoundListRow.BuiltinSound(item))
                        }
                    }
                }
                Triple(rows, currentSelection, customBannerName)
            }

            if (isFinishing || isDestroyed) return@launch
            progressLoading.visibility = View.GONE

            val (rows, currentSelection, customBannerName) = loaded
            if (!customBannerName.isNullOrBlank()) {
                tvCustomActiveBanner.text = getString(R.string.builtin_sound_custom_active_banner, customBannerName)
                tvCustomActiveBanner.visibility = View.VISIBLE
            } else {
                tvCustomActiveBanner.visibility = View.GONE
            }

            if (rows.isEmpty()) {
                tvEmpty.visibility = View.VISIBLE
            } else {
                adapter.submitData(rows, currentSelection)
            }
        }
    }

    private fun resolveCurrentSelectionKey(): SelectedSoundKey {
        return when (getSelectedSoundType()) {
            TimerSoundType.DEFAULT -> SelectedSoundKey.Default
            TimerSoundType.BUILTIN -> {
                val path = getSelectedBuiltinPath()
                if (path != null && BuiltinSoundCatalog.assetExists(this, path)) {
                    SelectedSoundKey.Builtin(path)
                } else {
                    setSelectedDefault()
                    SelectedSoundKey.Default
                }
            }
            TimerSoundType.CUSTOM -> SelectedSoundKey.None
        }
    }

    private fun onSoundRowClicked(row: BuiltinSoundListRow) {
        val volumeScalar = getSavedVolumeScalar()
        when (row) {
            is BuiltinSoundListRow.DefaultSound -> {
                BuiltinPreviewPlayer.playDefault(
                    context = this,
                    volumeScalar = volumeScalar,
                    onReady = {
                        if (isFinishing || isDestroyed) return@playDefault
                        setSelectedDefault()
                        tvCustomActiveBanner.visibility = View.GONE
                        adapter.updateSelection(SelectedSoundKey.Default)
                    },
                    onError = {
                        if (isFinishing || isDestroyed) return@playDefault
                        Toast.makeText(this, getString(R.string.builtin_sound_play_error), Toast.LENGTH_SHORT).show()
                    }
                )
            }
            is BuiltinSoundListRow.BuiltinSound -> {
                val item = row.item
                BuiltinPreviewPlayer.playBuiltin(
                    context = this,
                    relativePath = item.relativePath,
                    volumeScalar = volumeScalar,
                    onReady = {
                        if (isFinishing || isDestroyed) return@playBuiltin
                        if (setSelectedBuiltin(item.relativePath, item.displayName)) {
                            tvCustomActiveBanner.visibility = View.GONE
                            adapter.updateSelection(SelectedSoundKey.Builtin(item.relativePath))
                        } else {
                            Toast.makeText(this, getString(R.string.builtin_sound_play_error), Toast.LENGTH_SHORT).show()
                        }
                    },
                    onError = {
                        if (isFinishing || isDestroyed) return@playBuiltin
                        Toast.makeText(this, getString(R.string.builtin_sound_play_error), Toast.LENGTH_SHORT).show()
                    }
                )
            }
            is BuiltinSoundListRow.CategoryHeader -> Unit
        }
    }

    override fun onStop() {
        super.onStop()
        BuiltinPreviewPlayer.stop()
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) {
            BuiltinPreviewPlayer.stop()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TARGET = "extra_sound_picker_target"
        const val TARGET_TIMER = "timer"
        const val TARGET_WEEKDAY_ALARM = "weekday_alarm"

        fun newIntent(context: Context, target: String = TARGET_TIMER): Intent =
            Intent(context, BuiltinSoundPickerActivity::class.java).apply {
                putExtra(EXTRA_TARGET, target)
            }
    }
}
