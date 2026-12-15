package com.krdonon.timer

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.NumberPicker
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.transition.TransitionManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import com.krdonon.timer.alarm.BuiltinSoundPickerActivity
import com.krdonon.timer.alarm.TimerAlarmPrefs
import com.krdonon.timer.alarm.TimerSoundPickerHelper

class SettingsFragment : Fragment() {

    private var swVibrateLink: SwitchMaterial? = null
    private var swPreAlarm: SwitchMaterial? = null
    private var tvPreAlarmTimeValue: TextView? = null
    private var tvCurrentSound: TextView? = null
    private var tvCurrentWeekdaySound: TextView? = null
    private var suppressSwitchCallbacks = false
    private var isThemeSectionExpanded = false

    companion object {
        private const val KEY_THEME_SECTION_EXPANDED = "key_theme_section_expanded"
    }

    private val pickCustomSoundLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val ctx = context ?: return@registerForActivityResult
        TimerSoundPickerHelper.handleCustomAudioPickerResult(
            context = ctx,
            resultCode = result.resultCode,
            data = result.data,
            onSaved = {
                if (!isAdded || view == null) return@handleCustomAudioPickerResult
                refreshSoundSummary()
                Toast.makeText(requireContext(), getString(R.string.toast_timer_sound_set), Toast.LENGTH_SHORT).show()
            },
            onError = {
                if (!isAdded || view == null) return@handleCustomAudioPickerResult
                Toast.makeText(requireContext(), getString(R.string.alarm_sound_pick_failed), Toast.LENGTH_SHORT).show()
            }
        )
    }

    private val pickWeekdayCustomSoundLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val ctx = context ?: return@registerForActivityResult
        TimerSoundPickerHelper.handleCustomAlarmAudioPickerResult(
            context = ctx,
            resultCode = result.resultCode,
            data = result.data,
            onSaved = {
                if (!isAdded || view == null) return@handleCustomAlarmAudioPickerResult
                refreshSoundSummary()
                Toast.makeText(requireContext(), getString(R.string.toast_alarm_sound_set), Toast.LENGTH_SHORT).show()
            },
            onError = {
                if (!isAdded || view == null) return@handleCustomAlarmAudioPickerResult
                Toast.makeText(requireContext(), getString(R.string.alarm_sound_pick_failed), Toast.LENGTH_SHORT).show()
            }
        )
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_settings, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        isThemeSectionExpanded = savedInstanceState?.getBoolean(KEY_THEME_SECTION_EXPANDED, false) ?: false

        val grid = view.findViewById<GridLayout>(R.id.themeGrid)
        populateThemeSwatches(grid)
        setupThemeSectionCollapsible(view, grid)
        setupVibrateLinkSection(view)
        setupPreAlarmSection(view)
        setupSoundSelectionSection(view)
        setupWeekdaySoundSelectionSection(view)
        setupLanguageButtons(view)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_THEME_SECTION_EXPANDED, isThemeSectionExpanded)
    }

    private fun setupThemeSectionCollapsible(view: View, grid: GridLayout) {
        val ctx = requireContext()
        val container = view.findViewById<ViewGroup>(R.id.settingsContentContainer)
        val header = view.findViewById<View>(R.id.layoutThemeHeader)
        val tvSummary = view.findViewById<TextView>(R.id.tvCurrentThemeSummary)
        val ivArrow = view.findViewById<ImageView>(R.id.ivThemeExpandArrow)

        val selectedTheme = AppThemePrefs.getSelectedTheme(ctx)
        tvSummary.text = getString(R.string.settings_theme_current_fmt, getString(selectedTheme.titleRes))

        fun applyExpandedState(animate: Boolean) {
            if (animate) {
                TransitionManager.beginDelayedTransition(container)
                ivArrow.animate().rotation(if (isThemeSectionExpanded) 180f else 0f).setDuration(200L).start()
            } else {
                ivArrow.rotation = if (isThemeSectionExpanded) 180f else 0f
            }
            grid.visibility = if (isThemeSectionExpanded) View.VISIBLE else View.GONE
        }

        applyExpandedState(animate = false)

        header.setOnClickListener {
            isThemeSectionExpanded = !isThemeSectionExpanded
            applyExpandedState(animate = true)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshDynamicStates()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null) {
            refreshDynamicStates()
        }
    }

    override fun onDestroyView() {
        swVibrateLink = null
        swPreAlarm = null
        tvPreAlarmTimeValue = null
        tvCurrentSound = null
        tvCurrentWeekdaySound = null
        super.onDestroyView()
    }

    private fun refreshDynamicStates() {
        val ctx = context ?: return
        suppressSwitchCallbacks = true
        swVibrateLink?.isChecked = TimerAlarmPrefs.isVibrateWithPhoneModeEnabled(ctx)
        swPreAlarm?.isChecked = TimerAlarmPrefs.isPreAlarmEnabled(ctx)
        suppressSwitchCallbacks = false
        updatePreAlarmSummaryLabel()
        refreshSoundSummary()
    }

    private fun styleSwitchForTheme(sw: SwitchMaterial) {
        val ctx = requireContext()
        val currentTheme = AppThemePrefs.getSelectedTheme(ctx)
        val isAmoled = (currentTheme == AppColorTheme.AMOLED_BLACK)

        val checkedThumb = if (isAmoled) Color.WHITE else AppThemePrefs.resolveColor(ctx, R.attr.appAccentPrimary)
        val checkedTrack = if (isAmoled) 0xFF777777.toInt() else AppThemePrefs.resolveColor(ctx, R.attr.appPrimaryContainer)
        val uncheckedThumb = if (isAmoled) 0xFFCCCCCC.toInt() else AppThemePrefs.resolveColor(ctx, R.attr.appTextTertiary)
        val uncheckedTrack = if (isAmoled) 0xFF2C2C2C.toInt() else AppThemePrefs.resolveColor(ctx, R.attr.appSurfaceCardAlt)

        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        sw.thumbTintList = ColorStateList(states, intArrayOf(checkedThumb, uncheckedThumb))
        sw.trackTintList = ColorStateList(states, intArrayOf(checkedTrack, uncheckedTrack))
    }

    private fun setupVibrateLinkSection(view: View) {
        val ctx = requireContext()
        val row = view.findViewById<View>(R.id.rowVibrateWithPhoneMode)
        val sw = view.findViewById<SwitchMaterial>(R.id.swVibrateWithPhoneMode)
        swVibrateLink = sw
        styleSwitchForTheme(sw)

        suppressSwitchCallbacks = true
        sw.isChecked = TimerAlarmPrefs.isVibrateWithPhoneModeEnabled(ctx)
        suppressSwitchCallbacks = false

        row.setOnClickListener {
            sw.isChecked = !sw.isChecked
        }

        sw.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
            TimerAlarmPrefs.setVibrateWithPhoneModeEnabled(requireContext(), isChecked)
        }
    }

    private fun setupPreAlarmSection(view: View) {
        val ctx = requireContext()
        val timeArea = view.findViewById<View>(R.id.layoutPreAlarmTimeArea)
        val tvTime = view.findViewById<TextView>(R.id.tvPreAlarmTimeValue)
        val sw = view.findViewById<SwitchMaterial>(R.id.swPreAlarmEnabled)
        tvPreAlarmTimeValue = tvTime
        swPreAlarm = sw
        styleSwitchForTheme(sw)

        val currentTheme = AppThemePrefs.getSelectedTheme(ctx)
        val accentText = if (currentTheme == AppColorTheme.AMOLED_BLACK) {
            Color.WHITE
        } else {
            AppThemePrefs.resolveColor(ctx, R.attr.appAccentPrimary)
        }
        tvTime.setTextColor(accentText)

        suppressSwitchCallbacks = true
        sw.isChecked = TimerAlarmPrefs.isPreAlarmEnabled(ctx)
        suppressSwitchCallbacks = false
        updatePreAlarmSummaryLabel()

        timeArea.setOnClickListener {
            showPreAlarmDialDialog()
        }

        sw.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
            val contextNow = requireContext()
            TimerAlarmPrefs.setPreAlarmEnabled(contextNow, isChecked)
            updatePreAlarmSummaryLabel()
            ClockService.reschedulePreAlarms(contextNow)
        }
    }

    private fun updatePreAlarmSummaryLabel() {
        val ctx = context ?: return
        val tv = tvPreAlarmTimeValue ?: return
        val enabled = TimerAlarmPrefs.isPreAlarmEnabled(ctx)
        val minutes = TimerAlarmPrefs.getPreAlarmMinutes(ctx)
        val timeText = formatPreAlarmMinutesLabel(minutes)
        tv.text = if (enabled) {
            timeText
        } else {
            getString(R.string.settings_pre_alarm_off_with_last, timeText)
        }
    }

    private fun formatPreAlarmMinutesLabel(minutes: Int): String = when (minutes) {
        4 -> getString(R.string.pre_alarm_opt_4m)
        14 -> getString(R.string.pre_alarm_opt_14m)
        40 -> getString(R.string.pre_alarm_opt_40m)
        else -> getString(R.string.pre_alarm_opt_4m)
    }

    private fun showPreAlarmDialDialog() {
        val ctx = requireContext()
        val validOptions = TimerAlarmPrefs.PRE_ALARM_VALID_MINUTES // [4, 14, 40]
        val labels = arrayOf(
            getString(R.string.pre_alarm_opt_4m),
            getString(R.string.pre_alarm_opt_14m),
            getString(R.string.pre_alarm_opt_40m),
            getString(R.string.pre_alarm_opt_off),
        )

        val currentlyEnabled = TimerAlarmPrefs.isPreAlarmEnabled(ctx)
        val currentMinutes = TimerAlarmPrefs.getPreAlarmMinutes(ctx)
        val initialIdx = if (!currentlyEnabled) {
            labels.lastIndex
        } else {
            validOptions.indexOf(currentMinutes).takeIf { it >= 0 } ?: 0
        }

        val picker = NumberPicker(ctx).apply {
            minValue = 0
            maxValue = labels.size - 1
            displayedValues = labels
            wrapSelectorWheel = false
            value = initialIdx
        }

        MaterialAlertDialogBuilder(ctx)
            .setTitle(getString(R.string.pre_alarm_dialog_title))
            .setMessage(getString(R.string.pre_alarm_dialog_message))
            .setView(picker)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val idx = picker.value
                if (idx == labels.lastIndex) {
                    // "사용 안 함": 스위치만 비활성화하고 기존 유효 시간은 기억 유지
                    TimerAlarmPrefs.setPreAlarmEnabled(ctx, false)
                } else {
                    val chosenMin = validOptions.getOrElse(idx) { TimerAlarmPrefs.DEFAULT_PRE_ALARM_MINUTES }
                    TimerAlarmPrefs.setPreAlarmMinutes(ctx, chosenMin)
                    TimerAlarmPrefs.setPreAlarmEnabled(ctx, true)
                }
                refreshDynamicStates()
                ClockService.reschedulePreAlarms(ctx)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun setupSoundSelectionSection(view: View) {
        tvCurrentSound = view.findViewById(R.id.tvSettingsCurrentSound)
        val btnBuiltin = view.findViewById<MaterialButton>(R.id.btnSettingsBuiltinSound)
        val btnCustom = view.findViewById<MaterialButton>(R.id.btnSettingsCustomSound)

        refreshSoundSummary()

        btnBuiltin.setOnClickListener {
            startActivity(
                BuiltinSoundPickerActivity.newIntent(
                    requireContext(),
                    BuiltinSoundPickerActivity.TARGET_TIMER
                )
            )
        }

        btnCustom.setOnClickListener {
            pickCustomSoundLauncher.launch(TimerSoundPickerHelper.buildCustomAudioOpenDocumentIntent())
        }
    }

    private fun setupWeekdaySoundSelectionSection(view: View) {
        tvCurrentWeekdaySound = view.findViewById(R.id.tvSettingsCurrentWeekdaySound)
        val btnBuiltin = view.findViewById<MaterialButton>(R.id.btnSettingsWeekdayBuiltinSound)
        val btnCustom = view.findViewById<MaterialButton>(R.id.btnSettingsWeekdayCustomSound)

        refreshSoundSummary()

        btnBuiltin.setOnClickListener {
            startActivity(
                BuiltinSoundPickerActivity.newIntent(
                    requireContext(),
                    BuiltinSoundPickerActivity.TARGET_WEEKDAY_ALARM
                )
            )
        }

        btnCustom.setOnClickListener {
            pickWeekdayCustomSoundLauncher.launch(TimerSoundPickerHelper.buildCustomAudioOpenDocumentIntent())
        }
    }

    private fun refreshSoundSummary() {
        val ctx = context ?: return
        val timerLabel = TimerSoundPickerHelper.formatCurrentSoundLabel(ctx)
        tvCurrentSound?.text = getString(R.string.settings_sound_current_fmt, timerLabel)

        val alarmLabel = TimerSoundPickerHelper.formatCurrentAlarmSoundLabel(ctx)
        tvCurrentWeekdaySound?.text = getString(R.string.settings_sound_current_fmt, alarmLabel)
    }

    private fun setupLanguageButtons(view: View) {
        val ctx = requireContext()
        val btnKr = view.findViewById<MaterialButton>(R.id.btnLangKr)
        val btnEn = view.findViewById<MaterialButton>(R.id.btnLangEn)

        val currentTheme = AppThemePrefs.getSelectedTheme(ctx)
        val isAmoled = (currentTheme == AppColorTheme.AMOLED_BLACK)
        val density = resources.displayMetrics.density

        val selectedBg = if (isAmoled) Color.WHITE else AppThemePrefs.resolveColor(ctx, R.attr.appAccentPrimary)
        val selectedFg = if (isAmoled) Color.BLACK else AppThemePrefs.resolveColor(ctx, R.attr.appOnAccentPrimary)
        val selectedStroke = if (isAmoled) Color.WHITE else selectedBg
        val normalBg = AppThemePrefs.resolveColor(ctx, R.attr.appSurfaceCard)
        val normalFg = AppThemePrefs.resolveColor(ctx, R.attr.appTextPrimary)
        val normalStroke = if (isAmoled) 0xFF666666.toInt() else AppThemePrefs.resolveColor(ctx, R.attr.appStrokeColor)

        fun styleButton(btn: MaterialButton, selected: Boolean) {
            if (selected) {
                btn.backgroundTintList = ColorStateList.valueOf(selectedBg)
                btn.strokeColor = ColorStateList.valueOf(selectedStroke)
                btn.strokeWidth = (1.5f * density).toInt()
                btn.setTextColor(selectedFg)
                btn.typeface = Typeface.create(btn.typeface, Typeface.BOLD)
                btn.elevation = 4f * density
            } else {
                btn.backgroundTintList = ColorStateList.valueOf(normalBg)
                btn.strokeColor = ColorStateList.valueOf(normalStroke)
                btn.strokeWidth = (1f * density).toInt()
                btn.setTextColor(normalFg)
                btn.typeface = Typeface.create(btn.typeface, Typeface.NORMAL)
                btn.elevation = 1f * density
            }
        }

        val currentLang = AppLanguagePrefs.getSelectedLanguage(ctx)
        styleButton(btnKr, currentLang == AppLanguage.KOREAN)
        styleButton(btnEn, currentLang == AppLanguage.ENGLISH)

        fun switchTo(target: AppLanguage) {
            if (AppLanguagePrefs.getSelectedLanguage(ctx) == target) return
            AppLanguagePrefs.setSelectedLanguage(ctx, target)
            ClockService.refreshLanguageIfRunning(ctx)
            ClockNotificationManager.restoreIfActive(ctx)
            requireActivity().recreate()
        }

        btnKr.setOnClickListener { switchTo(AppLanguage.KOREAN) }
        btnEn.setOnClickListener { switchTo(AppLanguage.ENGLISH) }
    }

    private fun populateThemeSwatches(grid: GridLayout) {
        grid.removeAllViews()
        val ctx = requireContext()
        val current = AppThemePrefs.getSelectedTheme(ctx)
        val density = resources.displayMetrics.density
        val marginPx = (6f * density).toInt()
        val radiusPx = 4f * density

        AppColorTheme.entries.forEach { theme ->
            val itemView = layoutInflater.inflate(R.layout.item_theme_swatch, grid, false)
            val card = itemView.findViewById<MaterialCardView>(R.id.swatchCard)
            val title = itemView.findViewById<TextView>(R.id.swatchTitle)
            val badge = itemView.findViewById<TextView>(R.id.swatchSelectedBadge)
            val miniCard = itemView.findViewById<MaterialCardView>(R.id.swatchMiniCard)
            val miniDigits = itemView.findViewById<TextView>(R.id.swatchMiniDigits)
            val accentBar = itemView.findViewById<View>(R.id.swatchAccentBar)
            val subtitle = itemView.findViewById<TextView>(R.id.swatchSubtitle)

            val selected = (theme == current)
            card.setCardBackgroundColor(theme.previewBg)
            card.strokeColor = if (selected) {
                if (theme.isDarkPalette == true) Color.WHITE else theme.previewAccent
            } else {
                theme.previewBorder
            }
            card.strokeWidth = ((if (selected) 2.5f else 1.2f) * density).toInt()

            title.text = getString(theme.titleRes)
            title.setTextColor(theme.previewText)

            subtitle.text = getString(theme.subtitleRes)
            subtitle.setTextColor(theme.previewText)
            subtitle.alpha = 0.78f

            miniCard.setCardBackgroundColor(theme.previewCard)
            miniCard.strokeColor = theme.previewBorder
            miniCard.strokeWidth = ((if (theme == AppColorTheme.AMOLED_BLACK) 1.5f else 1f) * density).toInt()

            miniDigits.setTextColor(theme.previewText)

            accentBar.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(theme.previewAccent)
            }

            if (selected) {
                badge.visibility = View.VISIBLE
                badge.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * density
                    if (theme == AppColorTheme.AMOLED_BLACK) {
                        setColor(Color.BLACK)
                        setStroke((1f * density).toInt(), Color.WHITE)
                    } else {
                        setColor(theme.previewAccent)
                    }
                }
                badge.setTextColor(
                    when (theme) {
                        AppColorTheme.AMOLED_BLACK -> Color.WHITE
                        AppColorTheme.DEEP_NAVY -> 0xFF0B1F3F.toInt()
                        AppColorTheme.COBALT_RED -> 0xFF881313.toInt()
                        else -> Color.WHITE
                    }
                )
            } else {
                badge.visibility = View.GONE
            }

            val lp = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply {
                width = 0
                height = (164f * density).toInt()
                setMargins(marginPx, marginPx, marginPx, marginPx)
            }
            card.layoutParams = lp

            card.setOnClickListener {
                if (theme != AppThemePrefs.getSelectedTheme(ctx)) {
                    AppThemePrefs.setSelectedTheme(ctx, theme)
                    requireActivity().recreate()
                }
            }

            grid.addView(itemView)
        }
    }
}
