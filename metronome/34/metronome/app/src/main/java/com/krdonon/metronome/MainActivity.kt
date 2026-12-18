package com.krdonon.metronome

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {

    private val viewModel: MetronomeViewModel by viewModels()

    private lateinit var ageSignalsCompliance: AgeSignalsCompliance
    private var isRequestingNotificationPermission = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        isRequestingNotificationPermission = false
        if (!granted) {
            // 권한이 거부되었을 때의 처리
        }
        maybeRequestAgeSignals()
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(newBase.withFixedFontScale())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        ageSignalsCompliance = AgeSignalsCompliance(applicationContext)

        requestPermissions()
        requestBatteryOptimizationExemption()

        setContent {
            FixedFontScale {
                MaterialTheme {
                    val colorTheme by ThemeManager.themeFlow(applicationContext)
                        .collectAsStateWithLifecycle()
                    val palette = colorTheme.toPalette()

                    LaunchedEffect(palette.isLight) {
                        val barStyle = if (palette.isLight) {
                            SystemBarStyle.light(
                                android.graphics.Color.TRANSPARENT,
                                android.graphics.Color.TRANSPARENT
                            )
                        } else {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        }
                        enableEdgeToEdge(
                            statusBarStyle = barStyle,
                            navigationBarStyle = barStyle
                        )
                    }

                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = palette.background
                    ) {
                        val state by viewModel.state.collectAsStateWithLifecycle()
                        val soundSetNames by viewModel.soundSetNames.collectAsStateWithLifecycle()
                        val language by LanguageManager.languageFlow(applicationContext)
                            .collectAsStateWithLifecycle()

                        MetronomeScreen(
                            state = state,
                            strings = language.toStrings(),
                            colorTheme = colorTheme,
                            beatStateProvider = viewModel::getBeatFrameState,
                            onPlayPauseClick = { viewModel.togglePlayPause() },
                            onBpmChange = { viewModel.setBpm(it) },
                            onBeatsChange = { viewModel.setBeatsPerMeasure(it) },
                            onBeatUnitChange = { viewModel.setBeatUnit(it) },
                            onSoundSetNext = { viewModel.nextSoundSet() },
                            onSoundSetSelect = { idx -> viewModel.setSoundSetIndex(idx) },
                            soundSetNames = soundSetNames,
                            currentSoundSet = state.soundSetName,
                            onVibrationToggle = { viewModel.toggleVibrationMode() },
                            onKeepScreenToggle = { viewModel.toggleKeepScreenOn() },
                            onResetClick = { viewModel.resetSettings() },
                            onSettingsClick = {
                                val intent = Intent(this, SettingsActivity::class.java)
                                startActivity(intent)
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.setUiVisible(true)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            maybeRequestAgeSignals()
        }
    }

    private fun maybeRequestAgeSignals() {
        // The app may ask for notification permission / battery settings at
        // startup. Wait until this Activity actually has focus and is not
        // presenting the permission dialog so the Play age sharing UI never
        // competes with another system dialog.
        if (!hasWindowFocus() || isRequestingNotificationPermission) return
        if (!viewModel.tryBeginAgeSignalsCheck()) return

        ageSignalsCompliance.requestAgeSignals(this) { result ->
            viewModel.updateAgeSignalsState(result)
            // Future age-appropriate feature gating may branch on
            // result.ageCategory (MINOR / ADULT / UNKNOWN) or
            // result.significantChangeStatus here. UNKNOWN must remain
            // the safe fallback.
        }
    }

    override fun onStop() {
        // 앱이 백그라운드로 가면 항상 시스템 기본 동작으로 복구
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onStop()
        // 화면이 보이지 않을 때 20 FPS 상태 폴링을 중지합니다.
        viewModel.setUiVisible(false)
    }

    private fun requestPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                isRequestingNotificationPermission = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun requestBatteryOptimizationExemption() {
        val prefs = getSharedPreferences(Prefs.NAME, MODE_PRIVATE)
        val alreadyRequested = prefs.getBoolean("battery_optimization_requested", false)
        if (alreadyRequested) return

        val powerManager = getSystemService(POWER_SERVICE) as? PowerManager ?: return
        val currentPackageName = packageName

        if (!powerManager.isIgnoringBatteryOptimizations(currentPackageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$currentPackageName")
            }
            try {
                prefs.edit().putBoolean("battery_optimization_requested", true).apply()
                startActivity(intent)
            } catch (_: Exception) {
                // 기기별 지원 여부에 따라 예외 발생 시 무시
            }
        }
    }
}


