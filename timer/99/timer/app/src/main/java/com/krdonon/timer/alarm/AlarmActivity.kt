package com.krdonon.timer.alarm

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.button.MaterialButton
import com.krdonon.timer.AppLanguagePrefs
import com.krdonon.timer.AppThemePrefs
import com.krdonon.timer.BaseActivity
import com.krdonon.timer.ClockService
import com.krdonon.timer.R
import java.text.SimpleDateFormat
import java.util.Date

class AlarmActivity : BaseActivity() {

    private lateinit var alarmLabel: TextView
    private lateinit var alarmRingTime: TextView
    private lateinit var alarmRingDate: TextView
    private lateinit var alarmRingWeekday: TextView
    private lateinit var alarmTitle: TextView
    private lateinit var alarmHint: TextView
    private lateinit var sliderDismiss: SeekBar
    private var slideAnimator: SlideDismissAnimator? = null

    private var currentAlarmLabel: String = ""
    private var sourceType: String = AlarmService.SOURCE_MAIN
    private var sourceId: String? = null
    private var sourceRawLabel: String? = null
    private var sourceLocked: Boolean = false
    private val DISMISS_THRESHOLD = 92

    override fun onCreate(savedInstanceState: Bundle?) {
        AppThemePrefs.applyTheme(this)
        val barStyle = AppThemePrefs.systemBarStyle(this)
        enableEdgeToEdge(
            statusBarStyle = barStyle,
            navigationBarStyle = barStyle,
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_alarm)

        val rootScroll = findViewById<View>(R.id.alarmRootScroll)
        ViewCompat.setOnApplyWindowInsetsListener(rootScroll) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        enterImmersiveMode()

        alarmLabel = findViewById(R.id.alarmLabel)
        alarmRingTime = findViewById(R.id.alarmRingTime)
        alarmRingDate = findViewById(R.id.alarmRingDate)
        alarmRingWeekday = findViewById(R.id.alarmRingWeekday)
        alarmTitle = findViewById(R.id.alarmTitle)
        alarmHint = findViewById(R.id.alarmHint)
        sliderDismiss = findViewById(R.id.sliderDismiss)

        findViewById<MaterialButton>(R.id.btnSnooze5).setOnClickListener { snoozeAfter(5) }
        findViewById<MaterialButton>(R.id.btnSnooze20).setOnClickListener { snoozeAfter(20) }
        findViewById<MaterialButton>(R.id.btnSnooze30).setOnClickListener { snoozeAfter(30) }
        findViewById<MaterialButton>(R.id.btnSnooze40).setOnClickListener { snoozeAfter(40) }

        applyFromIntent(intent)

        slideAnimator = SlideDismissAnimator(sliderDismiss, alarmHint)

        sliderDismiss.progress = 0
        sliderDismiss.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && progress >= DISMISS_THRESHOLD) {
                    dismissAlarm()
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                slideAnimator?.pauseForTouch()
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if ((seekBar?.progress ?: 0) < DISMISS_THRESHOLD) {
                    seekBar?.progress = 0
                    slideAnimator?.resumeAfterTouch()
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        slideAnimator?.start()
    }

    override fun onPause() {
        slideAnimator?.stop()
        super.onPause()
    }

    override fun onDestroy() {
        slideAnimator?.stop()
        super.onDestroy()
    }

    private fun enterImmersiveMode() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun applyFromIntent(intent: Intent?) {
        val prefs = getSharedPreferences(AlarmService.PREFS, MODE_PRIVATE)
        val label = intent?.getStringExtra(AlarmService.EXTRA_LABEL)
            ?: prefs.getString(AlarmService.KEY_RINGING_LABEL, null)
            ?: getString(R.string.timer_default)
        currentAlarmLabel = label
        alarmLabel.text = label

        sourceType = intent?.getStringExtra(AlarmService.EXTRA_SOURCE_TYPE)
            ?: prefs.getString(AlarmService.KEY_RINGING_SOURCE_TYPE, AlarmService.SOURCE_MAIN)
            ?: AlarmService.SOURCE_MAIN
        sourceId = intent?.getStringExtra(AlarmService.EXTRA_SOURCE_ID)
            ?: prefs.getString(AlarmService.KEY_RINGING_SOURCE_ID, null)
        sourceRawLabel = intent?.getStringExtra(AlarmService.EXTRA_SOURCE_RAW_LABEL)
            ?: prefs.getString(AlarmService.KEY_RINGING_SOURCE_RAW_LABEL, null)
        sourceLocked = if (intent?.hasExtra(AlarmService.EXTRA_SOURCE_LOCKED) == true) {
            intent.getBooleanExtra(AlarmService.EXTRA_SOURCE_LOCKED, false)
        } else {
            prefs.getBoolean(AlarmService.KEY_RINGING_SOURCE_LOCKED, false)
        }

        val triggeredAtWall = intent?.getLongExtra(AlarmService.EXTRA_TRIGGERED_AT, -1L)
            ?.takeIf { it > 0L }
            ?: prefs.getLong(AlarmService.KEY_RINGING_AT_WALL, 0L).takeIf { it > 0L }
            ?: System.currentTimeMillis()

        val date = Date(triggeredAtWall)
        val locale = AppLanguagePrefs.getEffectiveLocale(this)
        alarmRingTime.text = SimpleDateFormat(getString(R.string.alarm_ring_time_pattern), locale).format(date)
        alarmRingDate.text = SimpleDateFormat(getString(R.string.alarm_ring_date_pattern), locale).format(date)
        alarmRingWeekday.text = SimpleDateFormat(getString(R.string.alarm_ring_weekday_pattern), locale).format(date)
    }

    private fun snoozeAfter(minutes: Int) {
        slideAnimator?.stop()
        val appCtx = applicationContext
        val snoozeMs = minutes.coerceAtLeast(1) * 60_000L

        val nextEntry = AlarmService.dismissEntry(
            context = appCtx,
            sourceType = sourceType,
            sourceId = sourceId,
            label = currentAlarmLabel,
            suppressHistory = true,
        )

        val extraId = sourceId
        val skippedActive: Boolean
        if (sourceType == AlarmService.SOURCE_EXTRA && !extraId.isNullOrBlank()) {
            if (ClockService.isExtraTimerActive(appCtx, extraId)) {
                skippedActive = true
            } else {
                skippedActive = false
                val extraLabel = sourceRawLabel?.takeIf { it.isNotBlank() }
                    ?: currentAlarmLabel.ifBlank { getString(R.string.extra_timer_section_title) }
                ClockService.startExtraTimer(
                    context = appCtx,
                    id = extraId,
                    label = extraLabel,
                    durationMs = snoozeMs,
                    totalDurationMs = snoozeMs,
                    locked = sourceLocked,
                )
            }
        } else {
            if (ClockService.isMainTimerActive(appCtx)) {
                skippedActive = true
            } else {
                skippedActive = false
                ClockService.startTimer(
                    context = appCtx,
                    durationMs = snoozeMs,
                    label = sourceRawLabel.orEmpty(),
                )
            }
        }

        val toastText = if (skippedActive) {
            getString(R.string.toast_timer_snooze_skipped_active)
        } else {
            getString(R.string.toast_timer_snooze_scheduled, minutes)
        }
        Toast.makeText(appCtx, toastText, Toast.LENGTH_SHORT).show()

        handlePostDismissNavigation(nextEntry)
    }

    private fun dismissAlarm() {
        slideAnimator?.stop()
        val nextEntry = AlarmService.dismissEntry(
            context = applicationContext,
            sourceType = sourceType,
            sourceId = sourceId,
            label = currentAlarmLabel,
            suppressHistory = false,
        )
        handlePostDismissNavigation(nextEntry)
    }

    private fun handlePostDismissNavigation(nextEntry: AlarmService.RingingTimerEntry?) {
        if (this::sliderDismiss.isInitialized) sliderDismiss.progress = 0
        if (nextEntry != null) {
            val nextIntent = Intent(this, AlarmActivity::class.java).apply {
                putExtra(AlarmService.EXTRA_LABEL, nextEntry.label)
                putExtra(AlarmService.EXTRA_TRIGGERED_AT, nextEntry.triggeredAtWall)
                putExtra(AlarmService.EXTRA_SOURCE_TYPE, nextEntry.sourceType)
                if (!nextEntry.sourceId.isNullOrBlank()) putExtra(AlarmService.EXTRA_SOURCE_ID, nextEntry.sourceId)
                if (nextEntry.sourceRawLabel != null) putExtra(AlarmService.EXTRA_SOURCE_RAW_LABEL, nextEntry.sourceRawLabel)
                putExtra(AlarmService.EXTRA_SOURCE_LOCKED, nextEntry.sourceLocked)
            }
            setIntent(nextIntent)
            applyFromIntent(nextIntent)
            slideAnimator?.start()
            return
        }

        WeekdayAlarmService.createAlarmAgainIntent(applicationContext)?.let { weekdayIntent ->
            startActivity(weekdayIntent)
        }
        finishAndRemoveTask()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyFromIntent(intent)
        if (this::sliderDismiss.isInitialized) sliderDismiss.progress = 0
        slideAnimator?.start()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }
}
