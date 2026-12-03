package com.krdonon.timer.alarm

import android.content.Context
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
        val prefs = getSharedPreferences(AlarmService.PREFS, Context.MODE_PRIVATE)
        val label = intent?.getStringExtra(AlarmService.EXTRA_LABEL)
            ?: prefs.getString(AlarmService.KEY_RINGING_LABEL, null)
            ?: getString(R.string.timer_default)
        currentAlarmLabel = label
        alarmLabel.text = label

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
        val label = currentAlarmLabel.ifBlank { getString(R.string.timer_default) }
        TimerSnoozeScheduler.schedule(applicationContext, minutes, label)
        AlarmService.stop(applicationContext, suppressHistory = true)
        Toast.makeText(
            applicationContext,
            getString(R.string.toast_timer_snooze_scheduled, minutes),
            Toast.LENGTH_SHORT
        ).show()
        if (this::sliderDismiss.isInitialized) sliderDismiss.progress = 0
        finishAndRemoveTask()
    }

    private fun dismissAlarm() {
        slideAnimator?.stop()
        AlarmService.stop(applicationContext)
        if (this::sliderDismiss.isInitialized) sliderDismiss.progress = 0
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
