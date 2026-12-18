package com.krdonon.metronome

import android.content.Context
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppColorTheme(
    val id: String,
    val nameKo: String,
    val nameEn: String
) {
    CYBER_DARK(
        id = "cyber_dark",
        nameKo = "사이버 다크 (기본)",
        nameEn = "Cyber Dark (Default)"
    ),
    GOLD(
        id = "gold",
        nameKo = "골드",
        nameEn = "Gold"
    ),
    SILVER(
        id = "silver",
        nameKo = "실버",
        nameEn = "Silver"
    ),
    MINT_SAGE(
        id = "mint_sage",
        nameKo = "민트 그린",
        nameEn = "Mint Green"
    ),
    CRIMSON_RED(
        id = "crimson_red",
        nameKo = "크림슨 레드",
        nameEn = "Crimson Red"
    ),
    SKY_BLUE(
        id = "sky_blue",
        nameKo = "스카이 블루",
        nameEn = "Sky Blue"
    ),
    MIDNIGHT_NAVY(
        id = "midnight_navy",
        nameKo = "미드나잇 네이비",
        nameEn = "Midnight Navy"
    ),
    LAVENDER(
        id = "lavender",
        nameKo = "라벤더",
        nameEn = "Lavender"
    ),
    EMERALD(
        id = "emerald",
        nameKo = "에메랄드",
        nameEn = "Emerald"
    ),
    SUNSET_CORAL(
        id = "sunset_coral",
        nameKo = "선셋 코랄",
        nameEn = "Sunset Coral"
    );

    val previewSwatchPrimary: Color
        get() = toPalette().background

    val previewSwatchSecondary: Color
        get() = toPalette().accent

    fun displayName(language: AppLanguage): String {
        return when (language) {
            AppLanguage.KOREAN -> nameKo
            AppLanguage.ENGLISH -> nameEn
        }
    }

    companion object {
        fun fromId(id: String?): AppColorTheme {
            return entries.firstOrNull { it.id == id } ?: CYBER_DARK
        }
    }
}

data class MetronomeThemePalette(
    val theme: AppColorTheme,
    val isLight: Boolean,
    val background: Color,
    val topBarBackground: Color,
    val cardBackground: Color,
    val cardBorder: Color,
    val innerTrayBackground: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentLight: Color,
    val onAccent: Color,
    val strongBeat: Color,
    val strongBeatLight: Color,
    val buttonInactive: Color,
    val onButtonInactive: Color,
    val controlButtonBg: Color,
    val sliderInactiveTrack: Color,
    val resetBg: Color,
    val resetBorder: Color,
    val resetText: Color,
    val resetIcon: Color,
    val iconBadgeBgActive: Color,
    val iconBadgeBgInactive: Color,
    val iconBadgeBorderInactive: Color,
    val switchTrackOff: Color,
    val switchBorderOff: Color,
    val switchThumbOff: Color,
    val warningBg: Color,
    val warningBorder: Color,
    val warningAccent: Color,
    // CircularVisualizer palette
    val dialTrackOuter: Color,
    val dialTrackInner: Color,
    val dialTickMajor: Color,
    val dialTickMinor: Color,
    val dialTickInnerRing: Color,
    val dialNumberInactive: Color,
    val dialPillInactiveTop: Color,
    val dialPillInactiveBottom: Color,
    val dialPillInactiveBorder: Color,
    val dialDomeCenter: Color,
    val dialDomeMid: Color,
    val dialDomeEdge: Color,
    val dialCenterIcon: Color,
    val dialCenterIconLight: Color,
    val dialAccent: Color = accent,
    val dialAccentLight: Color = accentLight,
    val dialStrongBeat: Color = strongBeat,
    val dialStrongBeatLight: Color = strongBeatLight,
    // Pastel + Neon Glow styling tokens (false for CyberDark default)
    val usePastelNeonStyle: Boolean = false,
    val backgroundGradientTop: Color = background,
    val backgroundGradientBottom: Color = background,
    val backgroundSheen: Color = background,
    val backgroundWaveShadow: Color = backgroundGradientBottom,
    val neonGlow: Color = accent,
    val neonGlowLight: Color = accentLight,
    val neonGlowDeep: Color = neonGlow,
    val neonCore: Color = Color.White,
    val neonButtonTop: Color = accentLight,
    val neonButtonBottom: Color = accent
)

val CyberDarkPalette = MetronomeThemePalette(
    theme = AppColorTheme.CYBER_DARK,
    isLight = false,
    background = Color(0xFF0A0A0A),
    topBarBackground = Color(0xFF1A1A1A),
    cardBackground = Color(0xFF1A1A1A),
    cardBorder = Color(0xFF23303B),
    innerTrayBackground = Color(0xFF0D1217),
    textPrimary = Color(0xFFF3F7FA),
    textSecondary = Color(0xFF9FB1BF),
    textMuted = Color(0xFF708596),
    accent = Color(0xFF00E5FF),
    accentLight = Color(0xFF55FFFF),
    onAccent = Color(0xFF06131A),
    strongBeat = Color(0xFFFF3366),
    strongBeatLight = Color(0xFFFF80AB),
    buttonInactive = Color(0xFFAAAAAA),
    onButtonInactive = Color.Black,
    controlButtonBg = Color(0xFF2A2A2A),
    sliderInactiveTrack = Color(0xFF444444),
    resetBg = Color(0xFF1A2630),
    resetBorder = Color(0xFF354F63),
    resetText = Color(0xFFE0F7FA),
    resetIcon = Color(0xFF80E8FF),
    iconBadgeBgActive = Color(0xFF102B36),
    iconBadgeBgInactive = Color(0xFF1B232B),
    iconBadgeBorderInactive = Color(0xFF2B3742),
    switchTrackOff = Color(0xFF222D37),
    switchBorderOff = Color(0xFF394957),
    switchThumbOff = Color(0xFFB0BEC5),
    warningBg = Color(0xFF2A161D),
    warningBorder = Color(0xFF6E293D),
    warningAccent = Color(0xFFFF6E8D),
    dialTrackOuter = Color(0xFF141C22),
    dialTrackInner = Color(0xFF0F151A),
    dialTickMajor = Color(0xFF4A6B82),
    dialTickMinor = Color(0xFF20323E),
    dialTickInnerRing = Color(0xFF182631),
    dialNumberInactive = Color(0xFF90A4AE),
    dialPillInactiveTop = Color(0xFF78909C),
    dialPillInactiveBottom = Color(0xFF37474F),
    dialPillInactiveBorder = Color(0xFF263238),
    dialDomeCenter = Color(0xFF2C3E50),
    dialDomeMid = Color(0xFF162029),
    dialDomeEdge = Color(0xFF0B1015),
    dialCenterIcon = Color(0xFF00E5FF),
    dialCenterIconLight = Color(0xFF80D8FF)
)

val GoldPalette = MetronomeThemePalette(
    theme = AppColorTheme.GOLD,
    isLight = true,
    usePastelNeonStyle = true,
    background = Color(0xFFF6E0A5),
    backgroundGradientTop = Color(0xFFFFF0C4),
    backgroundGradientBottom = Color(0xFFE7C272),
    backgroundSheen = Color(0xFFFFF9E6),
    backgroundWaveShadow = Color(0xFFE0B862),
    topBarBackground = Color(0xFFF9E9BE),
    cardBackground = Color(0xFFFCF2D4),
    cardBorder = Color(0xFFD9B25F),
    innerTrayBackground = Color(0xFFF5E5BC),
    textPrimary = Color(0xFF3A2000),
    textSecondary = Color(0xFF5D3B09),
    textMuted = Color(0xFF785722),
    accent = Color(0xFF8A4E00),
    accentLight = Color(0xFFA66000),
    onAccent = Color.White,
    strongBeat = Color(0xFFC42D16),
    strongBeatLight = Color(0xFFFF7A59),
    buttonInactive = Color(0xFFF2E2BA),
    onButtonInactive = Color(0xFF3A2000),
    controlButtonBg = Color(0xFFFCEBC0),
    sliderInactiveTrack = Color(0xFFE2C585),
    resetBg = Color(0xFFFAF0D4),
    resetBorder = Color(0xFFC9A458),
    resetText = Color(0xFF3A2000),
    resetIcon = Color(0xFF8A4E00),
    iconBadgeBgActive = Color(0xFFF6E4B4),
    iconBadgeBgInactive = Color(0xFFF8EDD0),
    iconBadgeBorderInactive = Color(0xFFD8BE82),
    switchTrackOff = Color(0xFFEAD7A6),
    switchBorderOff = Color(0xFFC4A25A),
    switchThumbOff = Color(0xFF5D3B09),
    warningBg = Color(0xFFFDE9E6),
    warningBorder = Color(0xFFDF8C7E),
    warningAccent = Color(0xFF9E1F0E),
    neonGlow = Color(0xFFFFCB00),
    neonGlowLight = Color(0xFFFFF58A),
    neonGlowDeep = Color(0xFFFF8F00),
    neonCore = Color(0xFFFFFFFF),
    neonButtonTop = Color(0xFFFFE54C),
    neonButtonBottom = Color(0xFFD98A00),
    dialTrackOuter = Color(0xFFFFD633),
    dialTrackInner = Color(0xFFFFF199),
    dialTickMajor = Color(0xFFFFFFFF),
    dialTickMinor = Color(0xFFFFE87A),
    dialTickInnerRing = Color(0xFFFFCA00),
    dialNumberInactive = Color(0xFF3A2000),
    dialPillInactiveTop = Color(0xFFFFF9DA),
    dialPillInactiveBottom = Color(0xFFFFC933),
    dialPillInactiveBorder = Color(0xFFFFFFFF),
    dialDomeCenter = Color(0xFFE89600),
    dialDomeMid = Color(0xFFA65E00),
    dialDomeEdge = Color(0xFF854700),
    dialCenterIcon = Color(0xFFFFFFFF),
    dialCenterIconLight = Color(0xFFFFFBE6),
    dialAccent = Color(0xFFFFAE00),
    dialAccentLight = Color(0xFFFFF380),
    dialStrongBeat = Color(0xFFFF4D2E),
    dialStrongBeatLight = Color(0xFFFFC499)
)

val SilverPalette = MetronomeThemePalette(
    theme = AppColorTheme.SILVER,
    isLight = true,
    usePastelNeonStyle = true,
    background = Color(0xFFDDE6F2),
    backgroundGradientTop = Color(0xFFF2F6FC),
    backgroundGradientBottom = Color(0xFFBACBDF),
    backgroundSheen = Color(0xFFFFFFFF),
    backgroundWaveShadow = Color(0xFFAABED6),
    topBarBackground = Color(0xFFE5ECF6),
    cardBackground = Color(0xFFF4F8FD),
    cardBorder = Color(0xFF9FB4CC),
    innerTrayBackground = Color(0xFFE4ECF6),
    textPrimary = Color(0xFF101F33),
    textSecondary = Color(0xFF314763),
    textMuted = Color(0xFF4D6480),
    accent = Color(0xFF1C519C),
    accentLight = Color(0xFF2B67BA),
    onAccent = Color.White,
    strongBeat = Color(0xFFC42048),
    strongBeatLight = Color(0xFFFF7A9A),
    buttonInactive = Color(0xFFDCE5F2),
    onButtonInactive = Color(0xFF101F33),
    controlButtonBg = Color(0xFFE7EFFA),
    sliderInactiveTrack = Color(0xFFC2D0E3),
    resetBg = Color(0xFFF0F5FC),
    resetBorder = Color(0xFF96ACC7),
    resetText = Color(0xFF101F33),
    resetIcon = Color(0xFF1C519C),
    iconBadgeBgActive = Color(0xFFDCE8F8),
    iconBadgeBgInactive = Color(0xFFE8EFF8),
    iconBadgeBorderInactive = Color(0xFFB3C4D9),
    switchTrackOff = Color(0xFFCBD8E8),
    switchBorderOff = Color(0xFF8FA4BF),
    switchThumbOff = Color(0xFF314763),
    warningBg = Color(0xFFFCE8EE),
    warningBorder = Color(0xFFDC8BA2),
    warningAccent = Color(0xFF9E143B),
    neonGlow = Color(0xFF52C4FF),
    neonGlowLight = Color(0xFFC9F0FF),
    neonGlowDeep = Color(0xFF008CFF),
    neonCore = Color(0xFFFFFFFF),
    neonButtonTop = Color(0xFFA8E2FF),
    neonButtonBottom = Color(0xFF2E8FE6),
    dialTrackOuter = Color(0xFF80D4FF),
    dialTrackInner = Color(0xFFD1F0FF),
    dialTickMajor = Color(0xFFFFFFFF),
    dialTickMinor = Color(0xFFB8E6FF),
    dialTickInnerRing = Color(0xFF70CCFF),
    dialNumberInactive = Color(0xFF101F33),
    dialPillInactiveTop = Color(0xFFFFFFFF),
    dialPillInactiveBottom = Color(0xFFAAD6F5),
    dialPillInactiveBorder = Color(0xFFFFFFFF),
    dialDomeCenter = Color(0xFF3A7CB8),
    dialDomeMid = Color(0xFF1E5288),
    dialDomeEdge = Color(0xFF0E3259),
    dialCenterIcon = Color(0xFFFFFFFF),
    dialCenterIconLight = Color(0xFFEBF8FF),
    dialAccent = Color(0xFF29A8FF),
    dialAccentLight = Color(0xFFC7EEFF),
    dialStrongBeat = Color(0xFFFF3868),
    dialStrongBeatLight = Color(0xFFFFB8C9)
)

val MintSagePalette = MetronomeThemePalette(
    theme = AppColorTheme.MINT_SAGE,
    isLight = true,
    usePastelNeonStyle = true,
    background = Color(0xFFC4E1C5),
    backgroundGradientTop = Color(0xFFD6F0D7),
    backgroundGradientBottom = Color(0xFFA3CAA5),
    backgroundSheen = Color(0xFFF0FBF0),
    backgroundWaveShadow = Color(0xFF91BC93),
    topBarBackground = Color(0xFFCAE5CB),
    cardBackground = Color(0xFFEAF6EA),
    cardBorder = Color(0xFF80B883),
    innerTrayBackground = Color(0xFFD2EAD3),
    textPrimary = Color(0xFF0D2E13),
    textSecondary = Color(0xFF22522B),
    textMuted = Color(0xFF396942),
    accent = Color(0xFF0E632B),
    accentLight = Color(0xFF187A39),
    onAccent = Color.White,
    strongBeat = Color(0xFFC21850),
    strongBeatLight = Color(0xFFFF7AA6),
    buttonInactive = Color(0xFFCDE5CE),
    onButtonInactive = Color(0xFF0D2E13),
    controlButtonBg = Color(0xFFD8EED9),
    sliderInactiveTrack = Color(0xFFA7CFA9),
    resetBg = Color(0xFFE5F4E6),
    resetBorder = Color(0xFF72B076),
    resetText = Color(0xFF0D2E13),
    resetIcon = Color(0xFF0E632B),
    iconBadgeBgActive = Color(0xFFC8EBD0),
    iconBadgeBgInactive = Color(0xFFD8EED9),
    iconBadgeBorderInactive = Color(0xFF93C496),
    switchTrackOff = Color(0xFFB5D8B7),
    switchBorderOff = Color(0xFF70AD74),
    switchThumbOff = Color(0xFF22522B),
    warningBg = Color(0xFFFDE8EE),
    warningBorder = Color(0xFFDE88A1),
    warningAccent = Color(0xFF9E0E3F),
    neonGlow = Color(0xFF29E67E),
    neonGlowLight = Color(0xFFB5FFD4),
    neonGlowDeep = Color(0xFF00B85C),
    neonCore = Color(0xFFFFFFFF),
    neonButtonTop = Color(0xFF7BF5B0),
    neonButtonBottom = Color(0xFF16A358),
    dialTrackOuter = Color(0xFF42EB8C),
    dialTrackInner = Color(0xFFB8FFD6),
    dialTickMajor = Color(0xFFFFFFFF),
    dialTickMinor = Color(0xFFA8F7C8),
    dialTickInnerRing = Color(0xFF33E07F),
    dialNumberInactive = Color(0xFF0D2E13),
    dialPillInactiveTop = Color(0xFFF2FFF5),
    dialPillInactiveBottom = Color(0xFF9CE3B4),
    dialPillInactiveBorder = Color(0xFFFFFFFF),
    dialDomeCenter = Color(0xFF1C8A4B),
    dialDomeMid = Color(0xFF0E5E31),
    dialDomeEdge = Color(0xFF063B1D),
    dialCenterIcon = Color(0xFFFFFFFF),
    dialCenterIconLight = Color(0xFFEBFFF2),
    dialAccent = Color(0xFF18E074),
    dialAccentLight = Color(0xFFB8FFD6),
    dialStrongBeat = Color(0xFFFF3877),
    dialStrongBeatLight = Color(0xFFFFB5CC)
)

val CrimsonRedPalette = MetronomeThemePalette(
    theme = AppColorTheme.CRIMSON_RED,
    isLight = true,
    usePastelNeonStyle = true,
    background = Color(0xFFFAD2DC),
    backgroundGradientTop = Color(0xFFFFE8EE),
    backgroundGradientBottom = Color(0xFFEA9FB2),
    backgroundSheen = Color(0xFFFFF5F8),
    backgroundWaveShadow = Color(0xFFE38BA2),
    topBarBackground = Color(0xFFFCE0E7),
    cardBackground = Color(0xFFFFF0F4),
    cardBorder = Color(0xFFDC8FA3),
    innerTrayBackground = Color(0xFFFCE0E7),
    textPrimary = Color(0xFF3D0614),
    textSecondary = Color(0xFF6B1E32),
    textMuted = Color(0xFF87394D),
    accent = Color(0xFF9C0F36),
    accentLight = Color(0xFFB81D47),
    onAccent = Color.White,
    strongBeat = Color(0xFF9E4700),
    strongBeatLight = Color(0xFFFFB84D),
    buttonInactive = Color(0xFFF8D6DF),
    onButtonInactive = Color(0xFF3D0614),
    controlButtonBg = Color(0xFFFCE3EA),
    sliderInactiveTrack = Color(0xFFEBB6C4),
    resetBg = Color(0xFFFFECF1),
    resetBorder = Color(0xFFD68298),
    resetText = Color(0xFF3D0614),
    resetIcon = Color(0xFF9C0F36),
    iconBadgeBgActive = Color(0xFFFCD9E2),
    iconBadgeBgInactive = Color(0xFFFDE6EC),
    iconBadgeBorderInactive = Color(0xFFE2A2B2),
    switchTrackOff = Color(0xFFF2C2CE),
    switchBorderOff = Color(0xFFCF7E93),
    switchThumbOff = Color(0xFF6B1E32),
    warningBg = Color(0xFFFFF3E0),
    warningBorder = Color(0xFFE0A458),
    warningAccent = Color(0xFF8C4600),
    neonGlow = Color(0xFFFF6B93),
    neonGlowLight = Color(0xFFFFC4D4),
    neonGlowDeep = Color(0xFFFF1A5C),
    neonCore = Color(0xFFFFFFFF),
    neonButtonTop = Color(0xFFFF8AA9),
    neonButtonBottom = Color(0xFFD92659),
    dialTrackOuter = Color(0xFFFF4D7D),
    dialTrackInner = Color(0xFFFFC2D2),
    dialTickMajor = Color(0xFFFFFFFF),
    dialTickMinor = Color(0xFFFFB0C6),
    dialTickInnerRing = Color(0xFFFF4073),
    dialNumberInactive = Color(0xFF3D0614),
    dialPillInactiveTop = Color(0xFFFFF2F5),
    dialPillInactiveBottom = Color(0xFFF5A9BE),
    dialPillInactiveBorder = Color(0xFFFFFFFF),
    dialDomeCenter = Color(0xFFC22750),
    dialDomeMid = Color(0xFF8A1232),
    dialDomeEdge = Color(0xFF54081C),
    dialCenterIcon = Color(0xFFFFFFFF),
    dialCenterIconLight = Color(0xFFFFEBF0),
    dialAccent = Color(0xFFFF386E),
    dialAccentLight = Color(0xFFFFC2D2),
    dialStrongBeat = Color(0xFFFFA800),
    dialStrongBeatLight = Color(0xFFFFEB99)
)

val SkyBluePalette = MetronomeThemePalette(
    theme = AppColorTheme.SKY_BLUE,
    isLight = true,
    usePastelNeonStyle = true,
    background = Color(0xFFCBE7FC),
    backgroundGradientTop = Color(0xFFE6F5FF),
    backgroundGradientBottom = Color(0xFF9ACCF2),
    backgroundSheen = Color(0xFFF7FCFF),
    backgroundWaveShadow = Color(0xFF84BFE8),
    topBarBackground = Color(0xFFD9EEFD),
    cardBackground = Color(0xFFF0F8FF),
    cardBorder = Color(0xFF7CB6E3),
    innerTrayBackground = Color(0xFFD8EEFC),
    textPrimary = Color(0xFF06213D),
    textSecondary = Color(0xFF1D4870),
    textMuted = Color(0xFF36628A),
    accent = Color(0xFF0051AB),
    accentLight = Color(0xFF1068C7),
    onAccent = Color.White,
    strongBeat = Color(0xFFC21456),
    strongBeatLight = Color(0xFFFF75A5),
    buttonInactive = Color(0xFFCEE7FA),
    onButtonInactive = Color(0xFF06213D),
    controlButtonBg = Color(0xFFDDF0FD),
    sliderInactiveTrack = Color(0xFFA7D0F0),
    resetBg = Color(0xFFEBF6FF),
    resetBorder = Color(0xFF6BA7D6),
    resetText = Color(0xFF06213D),
    resetIcon = Color(0xFF0051AB),
    iconBadgeBgActive = Color(0xFFCDE8FC),
    iconBadgeBgInactive = Color(0xFFDFEFFC),
    iconBadgeBorderInactive = Color(0xFF91C0E6),
    switchTrackOff = Color(0xFFB5DAF5),
    switchBorderOff = Color(0xFF6AA6D6),
    switchThumbOff = Color(0xFF1D4870),
    warningBg = Color(0xFFFDE8EF),
    warningBorder = Color(0xFFDE88A5),
    warningAccent = Color(0xFF9E0D44),
    neonGlow = Color(0xFF26CCFF),
    neonGlowLight = Color(0xFFB5EEFF),
    neonGlowDeep = Color(0xFF008CE6),
    neonCore = Color(0xFFFFFFFF),
    neonButtonTop = Color(0xFF70DDFF),
    neonButtonBottom = Color(0xFF0088E6),
    dialTrackOuter = Color(0xFF1CC6FF),
    dialTrackInner = Color(0xFFB5EDFF),
    dialTickMajor = Color(0xFFFFFFFF),
    dialTickMinor = Color(0xFFA3E7FF),
    dialTickInnerRing = Color(0xFF14BFFF),
    dialNumberInactive = Color(0xFF06213D),
    dialPillInactiveTop = Color(0xFFF2FAFF),
    dialPillInactiveBottom = Color(0xFF9CD4FA),
    dialPillInactiveBorder = Color(0xFFFFFFFF),
    dialDomeCenter = Color(0xFF1477BD),
    dialDomeMid = Color(0xFF094E85),
    dialDomeEdge = Color(0xFF042D52),
    dialCenterIcon = Color(0xFFFFFFFF),
    dialCenterIconLight = Color(0xFFE6FAFF),
    dialAccent = Color(0xFF00B8FF),
    dialAccentLight = Color(0xFFB5EDFF),
    dialStrongBeat = Color(0xFFFF387B),
    dialStrongBeatLight = Color(0xFFFFB5CE)
)

val MidnightNavyPalette = MetronomeThemePalette(
    theme = AppColorTheme.MIDNIGHT_NAVY,
    isLight = true,
    usePastelNeonStyle = true,
    background = Color(0xFFCDD5F5),
    backgroundGradientTop = Color(0xFFE7ECFF),
    backgroundGradientBottom = Color(0xFFA0AFE3),
    backgroundSheen = Color(0xFFF7F9FF),
    backgroundWaveShadow = Color(0xFF8D9FD9),
    topBarBackground = Color(0xFFD8DFFA),
    cardBackground = Color(0xFFF1F4FF),
    cardBorder = Color(0xFF8C9BD9),
    innerTrayBackground = Color(0xFFDCE2FA),
    textPrimary = Color(0xFF0E1642),
    textSecondary = Color(0xFF28356E),
    textMuted = Color(0xFF42508A),
    accent = Color(0xFF1E3299),
    accentLight = Color(0xFF2C44BA),
    onAccent = Color.White,
    strongBeat = Color(0xFFC4164A),
    strongBeatLight = Color(0xFFFF759E),
    buttonInactive = Color(0xFFD3DBFA),
    onButtonInactive = Color(0xFF0E1642),
    controlButtonBg = Color(0xFFE0E6FC),
    sliderInactiveTrack = Color(0xFFB0BCE8),
    resetBg = Color(0xFFECEFFF),
    resetBorder = Color(0xFF7D8ED1),
    resetText = Color(0xFF0E1642),
    resetIcon = Color(0xFF1E3299),
    iconBadgeBgActive = Color(0xFFD5DDFC),
    iconBadgeBgInactive = Color(0xFFE3E8FC),
    iconBadgeBorderInactive = Color(0xFF9EACE3),
    switchTrackOff = Color(0xFFBEC8F0),
    switchBorderOff = Color(0xFF7D8ED1),
    switchThumbOff = Color(0xFF28356E),
    warningBg = Color(0xFFFCE8EE),
    warningBorder = Color(0xFFDE88A1),
    warningAccent = Color(0xFF9E0E3B),
    neonGlow = Color(0xFF759BFF),
    neonGlowLight = Color(0xFFC7D8FF),
    neonGlowDeep = Color(0xFF2E5BFF),
    neonCore = Color(0xFFFFFFFF),
    neonButtonTop = Color(0xFF8FB0FF),
    neonButtonBottom = Color(0xFF335CE6),
    dialTrackOuter = Color(0xFF5C87FF),
    dialTrackInner = Color(0xFFC7D8FF),
    dialTickMajor = Color(0xFFFFFFFF),
    dialTickMinor = Color(0xFFB5CCFF),
    dialTickInnerRing = Color(0xFF4D7BFF),
    dialNumberInactive = Color(0xFF0E1642),
    dialPillInactiveTop = Color(0xFFF2F5FF),
    dialPillInactiveBottom = Color(0xFFAABAF5),
    dialPillInactiveBorder = Color(0xFFFFFFFF),
    dialDomeCenter = Color(0xFF2D48A8),
    dialDomeMid = Color(0xFF192B75),
    dialDomeEdge = Color(0xFF0B1647),
    dialCenterIcon = Color(0xFFFFFFFF),
    dialCenterIconLight = Color(0xFFEBF0FF),
    dialAccent = Color(0xFF4D7BFF),
    dialAccentLight = Color(0xFFC7D8FF),
    dialStrongBeat = Color(0xFFFF3873),
    dialStrongBeatLight = Color(0xFFFFB5CB)
)

val LavenderPalette = MetronomeThemePalette(
    theme = AppColorTheme.LAVENDER,
    isLight = true,
    usePastelNeonStyle = true,
    background = Color(0xFFE2D4FC),
    backgroundGradientTop = Color(0xFFF4EEFF),
    backgroundGradientBottom = Color(0xFFBEA4F0),
    backgroundSheen = Color(0xFFFCF9FF),
    backgroundWaveShadow = Color(0xFFAE8FE8),
    topBarBackground = Color(0xFFEAE0FD),
    cardBackground = Color(0xFFF8F4FF),
    cardBorder = Color(0xFFAA90DD),
    innerTrayBackground = Color(0xFFEDE4FF),
    textPrimary = Color(0xFF220E47),
    textSecondary = Color(0xFF492C78),
    textMuted = Color(0xFF634691),
    accent = Color(0xFF5A20B5),
    accentLight = Color(0xFF7235D1),
    onAccent = Color.White,
    strongBeat = Color(0xFFC00058),
    strongBeatLight = Color(0xFFFF70B0),
    buttonInactive = Color(0xFFE4D8FC),
    onButtonInactive = Color(0xFF220E47),
    controlButtonBg = Color(0xFFECE2FD),
    sliderInactiveTrack = Color(0xFFC5B1ED),
    resetBg = Color(0xFFF4EEFF),
    resetBorder = Color(0xFF9678D1),
    resetText = Color(0xFF220E47),
    resetIcon = Color(0xFF5A20B5),
    iconBadgeBgActive = Color(0xFFE3D5FC),
    iconBadgeBgInactive = Color(0xFFEDE3FC),
    iconBadgeBorderInactive = Color(0xFFB69EE3),
    switchTrackOff = Color(0xFFD2C1F2),
    switchBorderOff = Color(0xFF9577CF),
    switchThumbOff = Color(0xFF492C78),
    warningBg = Color(0xFFFCE8F0),
    warningBorder = Color(0xFFDE88AC),
    warningAccent = Color(0xFF9C0047),
    neonGlow = Color(0xFFC280FF),
    neonGlowLight = Color(0xFFE8C9FF),
    neonGlowDeep = Color(0xFF912EFF),
    neonCore = Color(0xFFFFFFFF),
    neonButtonTop = Color(0xFFD19EFF),
    neonButtonBottom = Color(0xFF8833EB),
    dialTrackOuter = Color(0xFFB366FF),
    dialTrackInner = Color(0xFFE5C4FF),
    dialTickMajor = Color(0xFFFFFFFF),
    dialTickMinor = Color(0xFFDCB5FF),
    dialTickInnerRing = Color(0xFFA852FF),
    dialNumberInactive = Color(0xFF220E47),
    dialPillInactiveTop = Color(0xFFFAF5FF),
    dialPillInactiveBottom = Color(0xFFC8A8F5),
    dialPillInactiveBorder = Color(0xFFFFFFFF),
    dialDomeCenter = Color(0xFF6A30B5),
    dialDomeMid = Color(0xFF441880),
    dialDomeEdge = Color(0xFF24094D),
    dialCenterIcon = Color(0xFFFFFFFF),
    dialCenterIconLight = Color(0xFFF5EBFF),
    dialAccent = Color(0xFFA64DFF),
    dialAccentLight = Color(0xFFE5C4FF),
    dialStrongBeat = Color(0xFFFF3888),
    dialStrongBeatLight = Color(0xFFFFB5D3)
)

val EmeraldPalette = MetronomeThemePalette(
    theme = AppColorTheme.EMERALD,
    isLight = true,
    usePastelNeonStyle = true,
    background = Color(0xFFBEEBDA),
    backgroundGradientTop = Color(0xFFDCFAF0),
    backgroundGradientBottom = Color(0xFF8CD1B8),
    backgroundSheen = Color(0xFFF2FFFA),
    backgroundWaveShadow = Color(0xFF78C2A7),
    topBarBackground = Color(0xFFC9EFE1),
    cardBackground = Color(0xFFEAFBF4),
    cardBorder = Color(0xFF68B89B),
    innerTrayBackground = Color(0xFFD0F0E4),
    textPrimary = Color(0xFF042B1D),
    textSecondary = Color(0xFF174F3B),
    textMuted = Color(0xFF2D6953),
    accent = Color(0xFF006142),
    accentLight = Color(0xFF007A53),
    onAccent = Color.White,
    strongBeat = Color(0xFFC2164D),
    strongBeatLight = Color(0xFFFF75A1),
    buttonInactive = Color(0xFFC4EBD9),
    onButtonInactive = Color(0xFF042B1D),
    controlButtonBg = Color(0xFFD3F2E5),
    sliderInactiveTrack = Color(0xFF9AD1BC),
    resetBg = Color(0xFFE3F8EF),
    resetBorder = Color(0xFF58AB8D),
    resetText = Color(0xFF042B1D),
    resetIcon = Color(0xFF006142),
    iconBadgeBgActive = Color(0xFFC1EBDA),
    iconBadgeBgInactive = Color(0xFFD4F2E6),
    iconBadgeBorderInactive = Color(0xFF82C7AD),
    switchTrackOff = Color(0xFFAADCC9),
    switchBorderOff = Color(0xFF59AB8D),
    switchThumbOff = Color(0xFF174F3B),
    warningBg = Color(0xFFFDE8EE),
    warningBorder = Color(0xFFDE88A1),
    warningAccent = Color(0xFF9E0E3B),
    neonGlow = Color(0xFF14E8A1),
    neonGlowLight = Color(0xFFA8FFE2),
    neonGlowDeep = Color(0xFF00B87B),
    neonCore = Color(0xFFFFFFFF),
    neonButtonTop = Color(0xFF5CF2BF),
    neonButtonBottom = Color(0xFF00A86B),
    dialTrackOuter = Color(0xFF0AE69B),
    dialTrackInner = Color(0xFFA8FFE2),
    dialTickMajor = Color(0xFFFFFFFF),
    dialTickMinor = Color(0xFF99FAD9),
    dialTickInnerRing = Color(0xFF00D98F),
    dialNumberInactive = Color(0xFF042B1D),
    dialPillInactiveTop = Color(0xFFF0FFF9),
    dialPillInactiveBottom = Color(0xFF89DBBC),
    dialPillInactiveBorder = Color(0xFFFFFFFF),
    dialDomeCenter = Color(0xFF0F8259),
    dialDomeMid = Color(0xFF07573B),
    dialDomeEdge = Color(0xFF033624),
    dialCenterIcon = Color(0xFFFFFFFF),
    dialCenterIconLight = Color(0xFFE6FFF6),
    dialAccent = Color(0xFF00D98F),
    dialAccentLight = Color(0xFFA8FFE2),
    dialStrongBeat = Color(0xFFFF3873),
    dialStrongBeatLight = Color(0xFFFFB5CB)
)

val SunsetCoralPalette = MetronomeThemePalette(
    theme = AppColorTheme.SUNSET_CORAL,
    isLight = true,
    usePastelNeonStyle = true,
    background = Color(0xFFFAD6C8),
    backgroundGradientTop = Color(0xFFFFEDE6),
    backgroundGradientBottom = Color(0xFFEBA994),
    backgroundSheen = Color(0xFFFFF7F2),
    backgroundWaveShadow = Color(0xFFE0957E),
    topBarBackground = Color(0xFFFCE0D5),
    cardBackground = Color(0xFFFFF3EE),
    cardBorder = Color(0xFFDB9682),
    innerTrayBackground = Color(0xFFFCE2D7),
    textPrimary = Color(0xFF3D1308),
    textSecondary = Color(0xFF6B2E20),
    textMuted = Color(0xFF874738),
    accent = Color(0xFFA32A12),
    accentLight = Color(0xFFBF391D),
    onAccent = Color.White,
    strongBeat = Color(0xFF994D00),
    strongBeatLight = Color(0xFFFFC857),
    buttonInactive = Color(0xFFF8DAD0),
    onButtonInactive = Color(0xFF3D1308),
    controlButtonBg = Color(0xFFFCE4DA),
    sliderInactiveTrack = Color(0xFFEABAA9),
    resetBg = Color(0xFFFFEFE8),
    resetBorder = Color(0xFFD48872),
    resetText = Color(0xFF3D1308),
    resetIcon = Color(0xFFA32A12),
    iconBadgeBgActive = Color(0xFFFCDCD0),
    iconBadgeBgInactive = Color(0xFFFDE9E1),
    iconBadgeBorderInactive = Color(0xFFE3A896),
    switchTrackOff = Color(0xFFF2C6B6),
    switchBorderOff = Color(0xFFCC816C),
    switchThumbOff = Color(0xFF6B2E20),
    warningBg = Color(0xFFFFF3E0),
    warningBorder = Color(0xFFE0A458),
    warningAccent = Color(0xFF8C4600),
    neonGlow = Color(0xFFFF825C),
    neonGlowLight = Color(0xFFFFCBB8),
    neonGlowDeep = Color(0xFFFF4014),
    neonCore = Color(0xFFFFFFFF),
    neonButtonTop = Color(0xFFFF9E80),
    neonButtonBottom = Color(0xFFE04826),
    dialTrackOuter = Color(0xFFFF6E42),
    dialTrackInner = Color(0xFFFFC8B8),
    dialTickMajor = Color(0xFFFFFFFF),
    dialTickMinor = Color(0xFFFFB9A3),
    dialTickInnerRing = Color(0xFFFF6030),
    dialNumberInactive = Color(0xFF3D1308),
    dialPillInactiveTop = Color(0xFFFFF5F0),
    dialPillInactiveBottom = Color(0xFFF5B29E),
    dialPillInactiveBorder = Color(0xFFFFFFFF),
    dialDomeCenter = Color(0xFFC24327),
    dialDomeMid = Color(0xFF8C2814),
    dialDomeEdge = Color(0xFF541408),
    dialCenterIcon = Color(0xFFFFFFFF),
    dialCenterIconLight = Color(0xFFFFEEE8),
    dialAccent = Color(0xFFFF5E33),
    dialAccentLight = Color(0xFFFFC8B8),
    dialStrongBeat = Color(0xFFFFB800),
    dialStrongBeatLight = Color(0xFFFFEE99)
)

fun AppColorTheme.toPalette(): MetronomeThemePalette {
    return when (this) {
        AppColorTheme.CYBER_DARK -> CyberDarkPalette
        AppColorTheme.GOLD -> GoldPalette
        AppColorTheme.SILVER -> SilverPalette
        AppColorTheme.MINT_SAGE -> MintSagePalette
        AppColorTheme.CRIMSON_RED -> CrimsonRedPalette
        AppColorTheme.SKY_BLUE -> SkyBluePalette
        AppColorTheme.MIDNIGHT_NAVY -> MidnightNavyPalette
        AppColorTheme.LAVENDER -> LavenderPalette
        AppColorTheme.EMERALD -> EmeraldPalette
        AppColorTheme.SUNSET_CORAL -> SunsetCoralPalette
    }
}

object ThemeManager {
    private val lock = Any()
    private val _themeFlow = MutableStateFlow(AppColorTheme.CYBER_DARK)
    private val _themeSectionExpandedFlow = MutableStateFlow(false)

    @Volatile
    private var initialized = false

    private fun ensureInitialized(context: Context): AppColorTheme {
        if (!initialized) {
            synchronized(lock) {
                if (!initialized) {
                    val prefs = context.applicationContext
                        .getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
                    val saved = prefs.getString(Prefs.KEY_APP_THEME, AppColorTheme.CYBER_DARK.id)
                    _themeFlow.value = AppColorTheme.fromId(saved)
                    _themeSectionExpandedFlow.value =
                        prefs.getBoolean(Prefs.KEY_THEME_SECTION_EXPANDED, false)
                    initialized = true
                }
            }
        }
        return _themeFlow.value
    }

    fun themeFlow(context: Context): StateFlow<AppColorTheme> {
        ensureInitialized(context)
        return _themeFlow.asStateFlow()
    }

    fun themeSectionExpandedFlow(context: Context): StateFlow<Boolean> {
        ensureInitialized(context)
        return _themeSectionExpandedFlow.asStateFlow()
    }

    fun getTheme(context: Context): AppColorTheme {
        return ensureInitialized(context)
    }

    fun setTheme(context: Context, theme: AppColorTheme) {
        synchronized(lock) {
            ensureInitialized(context)
            _themeFlow.value = theme
            context.applicationContext
                .getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(Prefs.KEY_APP_THEME, theme.id)
                .apply()
        }
    }

    fun setThemeSectionExpanded(context: Context, expanded: Boolean) {
        synchronized(lock) {
            ensureInitialized(context)
            _themeSectionExpandedFlow.value = expanded
            context.applicationContext
                .getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(Prefs.KEY_THEME_SECTION_EXPANDED, expanded)
                .apply()
        }
    }
}
