package com.krdonon.metronome

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppLanguage(val code: String) {
    KOREAN("ko"),
    ENGLISH("en");

    companion object {
        fun fromCode(code: String?): AppLanguage {
            return entries.firstOrNull { it.code == code } ?: KOREAN
        }
    }
}

/**
 * Google Play AAB 언어 리소스 분할(split) 환경에서도 언어 전환이 100% 동작하도록
 * 앱 전체 한국어/영어 문자열을 코드에 직접 내장합니다.
 */
data class AppStrings(
    val appName: String,
    val mainScreenTitle: String,
    // Main Screen
    val beatsLabel: String,
    val unitLabel: String,
    val modeVibration: String,
    val modeSound: String,
    val keepScreenOn: String,
    val keepScreenOff: String,
    val bpmDecreaseDesc: String,
    val bpmIncreaseDesc: String,
    val resetButtonLabel: String,
    val resetButtonDesc: String,
    val changeSoundDesc: String,
    val playDesc: String,
    val pauseDesc: String,
    val settingsLabel: String,
    // Main Dialogs
    val selectSoundSetTitle: String,
    val selectBeatsTitle: String,
    val selectBeatUnitTitle: String,
    val confirmButton: String,
    val closeButton: String,
    // Settings Screen
    val backButton: String,
    val settingsTitle: String,
    val feedbackSectionTitle: String,
    val strongBeatFlashTitle: String,
    val strongBeatFlashSubtitle: String,
    val switchOn: String,
    val switchOff: String,
    val flashHardwareUnavailable: String,
    val cameraPermissionRequired: String,
    val openAppSettings: String,
    val themeSectionTitle: String,
    val themeCardTitle: String,
    val themeCardSubtitle: String,
    val soundSourceSectionTitle: String,
    val soundSourceThanks: String,
    val languageSectionTitle: String,
    val languageCardTitle: String,
    val languageCardSubtitle: String,
    val languageKorean: String,
    val languageEnglish: String,
    // Service / Notification
    val notificationChannelName: String,
    val notificationChannelDescription: String,
    val notificationRunning: String,
    val notificationPaused: String,
    val actionPlay: String,
    val actionPause: String,
    val actionPrevSound: String,
    val actionNextSound: String,
    val actionStop: String,
    val soundPrefix: String
)

val KoreanAppStrings = AppStrings(
    appName = "K 메트로놈",
    mainScreenTitle = "메트로놈",
    beatsLabel = "박자",
    unitLabel = "단위",
    modeVibration = "진동",
    modeSound = "소리",
    keepScreenOn = "유지",
    keepScreenOff = "해제",
    bpmDecreaseDesc = "BPM 감소",
    bpmIncreaseDesc = "BPM 증가",
    resetButtonLabel = "초기화",
    resetButtonDesc = "메트로놈 설정 초기화",
    changeSoundDesc = "사운드 변경",
    playDesc = "재생",
    pauseDesc = "일시정지",
    settingsLabel = "설정",
    selectSoundSetTitle = "사운드셋 선택",
    selectBeatsTitle = "박자 수 선택",
    selectBeatUnitTitle = "박자 단위 선택",
    confirmButton = "선택",
    closeButton = "닫기",
    backButton = "뒤로",
    settingsTitle = "설정",
    feedbackSectionTitle = "플래시 알림",
    strongBeatFlashTitle = "강박 (Strong Beat)",
    strongBeatFlashSubtitle = "강박 순간에 플래시 켜기",
    switchOn = "켜짐",
    switchOff = "꺼짐",
    flashHardwareUnavailable = "이 기기에서는 카메라 플래시를 지원하지 않습니다.",
    cameraPermissionRequired = "플래시를 사용하려면 카메라 권한이 필요합니다.",
    openAppSettings = "권한 설정",
    themeSectionTitle = "테마 설정",
    themeCardTitle = "색상 테마",
    themeCardSubtitle = "메트로놈 화면과 설정의 색상을 변경합니다.",
    soundSourceSectionTitle = "사운드 효과 출처",
    soundSourceThanks = "음원을 무료로 제공해 주셔서 감사합니다.",
    languageSectionTitle = "언어 설정",
    languageCardTitle = "앱 언어",
    languageCardSubtitle = "한국어와 영어로 즉시 전환합니다.",
    languageKorean = "한국어",
    languageEnglish = "English",
    notificationChannelName = "메트로놈",
    notificationChannelDescription = "메트로놈 실행 상태 알림",
    notificationRunning = "실행 중",
    notificationPaused = "일시정지",
    actionPlay = "재생",
    actionPause = "일시정지",
    actionPrevSound = "이전 사운드",
    actionNextSound = "다음 사운드",
    actionStop = "중지",
    soundPrefix = "사운드"
)

val EnglishAppStrings = AppStrings(
    appName = "K Metronome",
    mainScreenTitle = "Metronome",
    beatsLabel = "Beats",
    unitLabel = "Unit",
    modeVibration = "Vibrate",
    modeSound = "Sound",
    keepScreenOn = "Keep On",
    keepScreenOff = "Release",
    bpmDecreaseDesc = "Decrease BPM",
    bpmIncreaseDesc = "Increase BPM",
    resetButtonLabel = "Reset",
    resetButtonDesc = "Reset metronome settings",
    changeSoundDesc = "Change sound",
    playDesc = "Play",
    pauseDesc = "Pause",
    settingsLabel = "Settings",
    selectSoundSetTitle = "Select Sound Set",
    selectBeatsTitle = "Select Beats",
    selectBeatUnitTitle = "Select Beat Unit",
    confirmButton = "Select",
    closeButton = "Close",
    backButton = "Back",
    settingsTitle = "Settings",
    feedbackSectionTitle = "Visual Feedback",
    strongBeatFlashTitle = "Strong Beat Flash",
    strongBeatFlashSubtitle = "Flash camera light on strong beats",
    switchOn = "ON",
    switchOff = "OFF",
    flashHardwareUnavailable = "Camera flash is not available on this device.",
    cameraPermissionRequired = "Camera permission is required to use the flash.",
    openAppSettings = "App Settings",
    themeSectionTitle = "Theme",
    themeCardTitle = "Color Theme",
    themeCardSubtitle = "Customize colors across the metronome and settings.",
    soundSourceSectionTitle = "Sound Effect Sources",
    soundSourceThanks = "Thank you for providing free sound effects.",
    languageSectionTitle = "Language",
    languageCardTitle = "App Language",
    languageCardSubtitle = "Switch immediately between Korean and English.",
    languageKorean = "한국어",
    languageEnglish = "English",
    notificationChannelName = "Metronome",
    notificationChannelDescription = "Metronome playback status notifications",
    notificationRunning = "Running",
    notificationPaused = "Paused",
    actionPlay = "Play",
    actionPause = "Pause",
    actionPrevSound = "Previous sound",
    actionNextSound = "Next sound",
    actionStop = "Stop",
    soundPrefix = "Sound"
)

fun AppLanguage.toStrings(): AppStrings {
    return when (this) {
        AppLanguage.KOREAN -> KoreanAppStrings
        AppLanguage.ENGLISH -> EnglishAppStrings
    }
}

object LanguageManager {
    private val lock = Any()
    private val _languageFlow = MutableStateFlow(AppLanguage.KOREAN)

    @Volatile
    private var initialized = false

    private fun ensureInitialized(context: Context): AppLanguage {
        if (!initialized) {
            synchronized(lock) {
                if (!initialized) {
                    val prefs = context.applicationContext
                        .getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
                    val saved = prefs.getString(Prefs.KEY_APP_LANGUAGE, AppLanguage.KOREAN.code)
                    _languageFlow.value = AppLanguage.fromCode(saved)
                    initialized = true
                }
            }
        }
        return _languageFlow.value
    }

    fun languageFlow(context: Context): StateFlow<AppLanguage> {
        ensureInitialized(context)
        return _languageFlow.asStateFlow()
    }

    fun getLanguage(context: Context): AppLanguage {
        return ensureInitialized(context)
    }

    fun getStrings(context: Context): AppStrings {
        return getLanguage(context).toStrings()
    }

    fun setLanguage(context: Context, language: AppLanguage) {
        synchronized(lock) {
            initialized = true
            _languageFlow.value = language
            context.applicationContext
                .getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(Prefs.KEY_APP_LANGUAGE, language.code)
                .apply()
        }
    }
}

/**
 * 시스템 글꼴 크기 설정(fontScale)을 변경하더라도 UI 레이아웃과 텍스트 크기가 영향을 받지 않도록 고정합니다.
 */
@Composable
fun FixedFontScale(content: @Composable () -> Unit) {
    val currentDensity = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(
            density = currentDensity.density,
            fontScale = 1.0f
        ),
        content = content
    )
}

fun Context.withFixedFontScale(): Context {
    val config = Configuration(resources.configuration)
    return if (config.fontScale != 1.0f) {
        config.fontScale = 1.0f
        createConfigurationContext(config)
    } else {
        this
    }
}
