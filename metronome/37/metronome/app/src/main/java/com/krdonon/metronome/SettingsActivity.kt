package com.krdonon.metronome

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class SettingsActivity : ComponentActivity() {

    private var isFlashEnabled by mutableStateOf(false)
    private var showCameraPermissionHint by mutableStateOf(false)
    private var hasFlashHardware: Boolean = true

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val prefs = getSharedPreferences(Prefs.NAME, MODE_PRIVATE)
        if (granted) {
            prefs.edit().putBoolean(Prefs.KEY_FLASH_STRONG_BEAT, true).apply()
            isFlashEnabled = true
            showCameraPermissionHint = false
        } else {
            prefs.edit().putBoolean(Prefs.KEY_FLASH_STRONG_BEAT, false).apply()
            isFlashEnabled = false
            showCameraPermissionHint = true
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.withFixedFontScale())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        hasFlashHardware = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
        syncFlashStateFromPrefs()

        val soundSources = resources.getStringArray(R.array.sound_effect_sources).toList()

        setContent {
            FixedFontScale {
                MaterialTheme {
                    val language by LanguageManager.languageFlow(applicationContext)
                        .collectAsStateWithLifecycle()
                    val colorTheme by ThemeManager.themeFlow(applicationContext)
                        .collectAsStateWithLifecycle()
                    val isThemeExpanded by ThemeManager.themeSectionExpandedFlow(applicationContext)
                        .collectAsStateWithLifecycle()
                    val strings = language.toStrings()
                    val isLightTheme = colorTheme.toPalette().isLight

                    LaunchedEffect(isLightTheme) {
                        val barStyle = if (isLightTheme) {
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

                    SettingsScreen(
                        strings = strings,
                        currentLanguage = language,
                        isFlashEnabled = isFlashEnabled,
                        hasFlashHardware = hasFlashHardware,
                        showCameraPermissionHint = showCameraPermissionHint,
                        soundSources = soundSources,
                        onBackClick = { finish() },
                        onFlashToggle = { requestedEnabled ->
                            handleFlashToggle(requestedEnabled)
                        },
                        onOpenAppSettingsClick = {
                            openAppPermissionSettings()
                        },
                        onLanguageSelect = { selectedLanguage ->
                            LanguageManager.setLanguage(applicationContext, selectedLanguage)
                        },
                        currentTheme = colorTheme,
                        onThemeSelect = { selectedTheme ->
                            ThemeManager.setTheme(applicationContext, selectedTheme)
                        },
                        isThemeExpanded = isThemeExpanded,
                        onThemeExpandedChange = { expanded ->
                            ThemeManager.setThemeSectionExpanded(applicationContext, expanded)
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        syncFlashStateFromPrefs()
        if (hasCameraPermission()) {
            showCameraPermissionHint = false
        }
    }

    private fun syncFlashStateFromPrefs() {
        val prefs = getSharedPreferences(Prefs.NAME, MODE_PRIVATE)
        val savedEnabled = prefs.getBoolean(Prefs.KEY_FLASH_STRONG_BEAT, false)
        val actuallyEnabled = savedEnabled && hasFlashHardware && hasCameraPermission()

        if (savedEnabled != actuallyEnabled) {
            prefs.edit().putBoolean(Prefs.KEY_FLASH_STRONG_BEAT, actuallyEnabled).apply()
        }
        isFlashEnabled = actuallyEnabled
    }

    private fun handleFlashToggle(requestedEnabled: Boolean) {
        if (!hasFlashHardware) {
            isFlashEnabled = false
            return
        }

        val prefs = getSharedPreferences(Prefs.NAME, MODE_PRIVATE)
        if (requestedEnabled) {
            if (hasCameraPermission()) {
                prefs.edit().putBoolean(Prefs.KEY_FLASH_STRONG_BEAT, true).apply()
                isFlashEnabled = true
                showCameraPermissionHint = false
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        } else {
            prefs.edit().putBoolean(Prefs.KEY_FLASH_STRONG_BEAT, false).apply()
            isFlashEnabled = false
            showCameraPermissionHint = false
        }
    }

    private fun openAppPermissionSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        runCatching { startActivity(intent) }
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }
}
