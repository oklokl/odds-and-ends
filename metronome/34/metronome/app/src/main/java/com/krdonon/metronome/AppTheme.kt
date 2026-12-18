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
    val dialStrongBeatLight: Color = strongBeatLight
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
    isLight = false,
    background = Color(0xFF0E0C08),
    topBarBackground = Color(0xFF19160F),
    cardBackground = Color(0xFF211C12),
    cardBorder = Color(0xFF57451E),
    innerTrayBackground = Color(0xFF151209),
    textPrimary = Color(0xFFFFF9E9),
    textSecondary = Color(0xFFD8C79E),
    textMuted = Color(0xFFB09D74),
    accent = Color(0xFFFFD633),
    accentLight = Color(0xFFFFF19A),
    onAccent = Color(0xFF211600),
    strongBeat = Color(0xFFFF5C45),
    strongBeatLight = Color(0xFFFFAA80),
    buttonInactive = Color(0xFF3D331E),
    onButtonInactive = Color(0xFFEADCB8),
    controlButtonBg = Color(0xFF292214),
    sliderInactiveTrack = Color(0xFF42351A),
    resetBg = Color(0xFF1E190E),
    resetBorder = Color(0xFF6B5424),
    resetText = Color(0xFFFFF4D2),
    resetIcon = Color(0xFFFFD633),
    iconBadgeBgActive = Color(0xFF2D230D),
    iconBadgeBgInactive = Color(0xFF1B170E),
    iconBadgeBorderInactive = Color(0xFF3E331B),
    switchTrackOff = Color(0xFF251F13),
    switchBorderOff = Color(0xFF524222),
    switchThumbOff = Color(0xFFC4B288),
    warningBg = Color(0xFF2E1310),
    warningBorder = Color(0xFF803326),
    warningAccent = Color(0xFFFF8F7A),
    dialTrackOuter = Color(0xFF302711),
    dialTrackInner = Color(0xFF18150D),
    dialTickMajor = Color(0xFF9B8042),
    dialTickMinor = Color(0xFF3D3118),
    dialTickInnerRing = Color(0xFF2B2210),
    dialNumberInactive = Color(0xFFC8B588),
    dialPillInactiveTop = Color(0xFF8C7748),
    dialPillInactiveBottom = Color(0xFF3D3219),
    dialPillInactiveBorder = Color(0xFF241D0E),
    dialDomeCenter = Color(0xFF705829),
    dialDomeMid = Color(0xFF302610),
    dialDomeEdge = Color(0xFF100D06),
    dialCenterIcon = Color(0xFFFFDA45),
    dialCenterIconLight = Color(0xFFFFF5BB)
)

val SilverPalette = MetronomeThemePalette(
    theme = AppColorTheme.SILVER,
    isLight = true,
    background = Color(0xFFD6DFEB),
    topBarBackground = Color(0xFFC2CEDD),
    cardBackground = Color(0xFFF7FAFF),
    cardBorder = Color(0xFF97A9BF),
    innerTrayBackground = Color(0xFFE4EBF4),
    textPrimary = Color(0xFF101B2B),
    textSecondary = Color(0xFF354A63),
    textMuted = Color(0xFF485D75),
    accent = Color(0xFF0051CB),
    accentLight = Color(0xFF2863CF),
    onAccent = Color.White,
    strongBeat = Color(0xFFC52719),
    strongBeatLight = Color(0xFFFF704F),
    buttonInactive = Color(0xFFC5D0DE),
    onButtonInactive = Color(0xFF152233),
    controlButtonBg = Color(0xFFC6D2E0),
    sliderInactiveTrack = Color(0xFFB8C6D8),
    resetBg = Color(0xFFEDF3FA),
    resetBorder = Color(0xFF8CA1BA),
    resetText = Color(0xFF10243E),
    resetIcon = Color(0xFF0051CB),
    iconBadgeBgActive = Color(0xFFDCE7F7),
    iconBadgeBgInactive = Color(0xFFE5ECF4),
    iconBadgeBorderInactive = Color(0xFFB3C2D4),
    switchTrackOff = Color(0xFFC8D3E0),
    switchBorderOff = Color(0xFF8EA1B8),
    switchThumbOff = Color(0xFF43576E),
    warningBg = Color(0xFFFCE8EC),
    warningBorder = Color(0xFFD98A9C),
    warningAccent = Color(0xFF9E1436),
    dialTrackOuter = Color(0xFFB0BFD2),
    dialTrackInner = Color(0xFFD0DCEB),
    dialTickMajor = Color(0xFF48607A),
    dialTickMinor = Color(0xFF99ABC0),
    dialTickInnerRing = Color(0xFFAAB9CC),
    dialNumberInactive = Color(0xFF2E4259),
    dialPillInactiveTop = Color(0xFFA5B4C7),
    dialPillInactiveBottom = Color(0xFF64758A),
    dialPillInactiveBorder = Color(0xFF475669),
    dialDomeCenter = Color(0xFF617C9A),
    dialDomeMid = Color(0xFF2A3D57),
    dialDomeEdge = Color(0xFF0D1726),
    dialCenterIcon = Color(0xFF80E8FF),
    dialCenterIconLight = Color.White,
    dialAccent = Color(0xFF0051CB),
    dialAccentLight = Color(0xFF72B6FF),
    dialStrongBeat = Color(0xFFC52719),
    dialStrongBeatLight = Color(0xFFFF8570)
)

val MintSagePalette = MetronomeThemePalette(
    theme = AppColorTheme.MINT_SAGE,
    isLight = true,
    background = Color(0xFFBDEEDF),
    topBarBackground = Color(0xFFA5DFCE),
    cardBackground = Color(0xFFEFFFF9),
    cardBorder = Color(0xFF70BBA7),
    innerTrayBackground = Color(0xFFD3F5E9),
    textPrimary = Color(0xFF062C23),
    textSecondary = Color(0xFF24584B),
    textMuted = Color(0xFF386456),
    accent = Color(0xFF00674F),
    accentLight = Color(0xFF00795E),
    onAccent = Color.White,
    strongBeat = Color(0xFFC41450),
    strongBeatLight = Color(0xFFFF6893),
    buttonInactive = Color(0xFFA6DACB),
    onButtonInactive = Color(0xFF083329),
    controlButtonBg = Color(0xFF9FD8C8),
    sliderInactiveTrack = Color(0xFF9BD4C4),
    resetBg = Color(0xFFE0F9F1),
    resetBorder = Color(0xFF58AB95),
    resetText = Color(0xFF053A2E),
    resetIcon = Color(0xFF00674F),
    iconBadgeBgActive = Color(0xFFC9F2E5),
    iconBadgeBgInactive = Color(0xFFDDF4EC),
    iconBadgeBorderInactive = Color(0xFF91CBB9),
    switchTrackOff = Color(0xFFAEDFD1),
    switchBorderOff = Color(0xFF6AB59F),
    switchThumbOff = Color(0xFF24584B),
    warningBg = Color(0xFFFDE8EE),
    warningBorder = Color(0xFFDE88A1),
    warningAccent = Color(0xFF9E0E3F),
    dialTrackOuter = Color(0xFF83CDB9),
    dialTrackInner = Color(0xFFB3E7D8),
    dialTickMajor = Color(0xFF1E6353),
    dialTickMinor = Color(0xFF78BEAB),
    dialTickInnerRing = Color(0xFF89CBB9),
    dialNumberInactive = Color(0xFF10493C),
    dialPillInactiveTop = Color(0xFF7DC2B0),
    dialPillInactiveBottom = Color(0xFF447E6F),
    dialPillInactiveBorder = Color(0xFF2B594D),
    dialDomeCenter = Color(0xFF176E5B),
    dialDomeMid = Color(0xFF093D32),
    dialDomeEdge = Color(0xFF031E19),
    dialCenterIcon = Color(0xFF48FFD0),
    dialCenterIconLight = Color(0xFFCBFFF0),
    dialAccent = Color(0xFF00674F),
    dialAccentLight = Color(0xFF48FFD0),
    dialStrongBeat = Color(0xFFC41450),
    dialStrongBeatLight = Color(0xFFFF7AA6)
)

val CrimsonRedPalette = MetronomeThemePalette(
    theme = AppColorTheme.CRIMSON_RED,
    isLight = false,
    background = Color(0xFF24070F),
    topBarBackground = Color(0xFF390C18),
    cardBackground = Color(0xFF4B1020),
    cardBorder = Color(0xFF922B42),
    innerTrayBackground = Color(0xFF300914),
    textPrimary = Color(0xFFFFF4F6),
    textSecondary = Color(0xFFEAB2BF),
    textMuted = Color(0xFFD18D9F),
    accent = Color(0xFFFFDD57),
    accentLight = Color(0xFFFFF0A0),
    onAccent = Color(0xFF2C080D),
    strongBeat = Color(0xFFFFFFFF),
    strongBeatLight = Color(0xFFFFD3DF),
    buttonInactive = Color(0xFF662434),
    onButtonInactive = Color(0xFFFADEE5),
    controlButtonBg = Color(0xFF591628),
    sliderInactiveTrack = Color(0xFF702639),
    resetBg = Color(0xFF3B0D19),
    resetBorder = Color(0xFFA63A52),
    resetText = Color(0xFFFFF4F6),
    resetIcon = Color(0xFFFFDD57),
    iconBadgeBgActive = Color(0xFF5E1629),
    iconBadgeBgInactive = Color(0xFF3D111D),
    iconBadgeBorderInactive = Color(0xFF782A3D),
    switchTrackOff = Color(0xFF380E19),
    switchBorderOff = Color(0xFF802D41),
    switchThumbOff = Color(0xFFE0A8B6),
    warningBg = Color(0xFF470A16),
    warningBorder = Color(0xFFD94E6B),
    warningAccent = Color(0xFFFF9EB2),
    dialTrackOuter = Color(0xFF571022),
    dialTrackInner = Color(0xFF310A15),
    dialTickMajor = Color(0xFFC97A8E),
    dialTickMinor = Color(0xFF591E2D),
    dialTickInnerRing = Color(0xFF45121F),
    dialNumberInactive = Color(0xFFE2A8B6),
    dialPillInactiveTop = Color(0xFF995566),
    dialPillInactiveBottom = Color(0xFF4D1D29),
    dialPillInactiveBorder = Color(0xFF330E18),
    dialDomeCenter = Color(0xFFA42743),
    dialDomeMid = Color(0xFF510D20),
    dialDomeEdge = Color(0xFF1B040B),
    dialCenterIcon = Color(0xFFFFE16A),
    dialCenterIconLight = Color(0xFFFFF6D0)
)

val SkyBluePalette = MetronomeThemePalette(
    theme = AppColorTheme.SKY_BLUE,
    isLight = true,
    background = Color(0xFFBFE6FF),
    topBarBackground = Color(0xFFA4D6FC),
    cardBackground = Color(0xFFF0F9FF),
    cardBorder = Color(0xFF72AFE0),
    innerTrayBackground = Color(0xFFD6EEFF),
    textPrimary = Color(0xFF071F3B),
    textSecondary = Color(0xFF234F75),
    textMuted = Color(0xFF365E80),
    accent = Color(0xFF004FC4),
    accentLight = Color(0xFF1066CC),
    onAccent = Color.White,
    strongBeat = Color(0xFFC51158),
    strongBeatLight = Color(0xFFFF659B),
    buttonInactive = Color(0xFFA4D0F0),
    onButtonInactive = Color(0xFF082342),
    controlButtonBg = Color(0xFF9ECBED),
    sliderInactiveTrack = Color(0xFF9EC9E8),
    resetBg = Color(0xFFE3F3FF),
    resetBorder = Color(0xFF5A9ED4),
    resetText = Color(0xFF072A52),
    resetIcon = Color(0xFF004FC4),
    iconBadgeBgActive = Color(0xFFCCE8FC),
    iconBadgeBgInactive = Color(0xFFDCEEFB),
    iconBadgeBorderInactive = Color(0xFF8FBFE3),
    switchTrackOff = Color(0xFFAED6F2),
    switchBorderOff = Color(0xFF6CA6D4),
    switchThumbOff = Color(0xFF255075),
    warningBg = Color(0xFFFDE8EF),
    warningBorder = Color(0xFFDE88A5),
    warningAccent = Color(0xFF9E0D44),
    dialTrackOuter = Color(0xFF85BDE8),
    dialTrackInner = Color(0xFFB2DAF6),
    dialTickMajor = Color(0xFF1E5D94),
    dialTickMinor = Color(0xFF76AFDB),
    dialTickInnerRing = Color(0xFF89BFE8),
    dialNumberInactive = Color(0xFF10406B),
    dialPillInactiveTop = Color(0xFF7BB4DE),
    dialPillInactiveBottom = Color(0xFF40739C),
    dialPillInactiveBorder = Color(0xFF275073),
    dialDomeCenter = Color(0xFF146DB0),
    dialDomeMid = Color(0xFF073C72),
    dialDomeEdge = Color(0xFF031A35),
    dialCenterIcon = Color(0xFF53E8FF),
    dialCenterIconLight = Color(0xFFE0FCFF),
    dialAccent = Color(0xFF004FC4),
    dialAccentLight = Color(0xFF53E8FF),
    dialStrongBeat = Color(0xFFC51158),
    dialStrongBeatLight = Color(0xFFFF7CA8)
)

val MidnightNavyPalette = MetronomeThemePalette(
    theme = AppColorTheme.MIDNIGHT_NAVY,
    isLight = false,
    background = Color(0xFF060D21),
    topBarBackground = Color(0xFF0C1832),
    cardBackground = Color(0xFF102143),
    cardBorder = Color(0xFF254878),
    innerTrayBackground = Color(0xFF09152C),
    textPrimary = Color(0xFFF0F7FF),
    textSecondary = Color(0xFFACC8EE),
    textMuted = Color(0xFF849FC9),
    accent = Color(0xFF61CAFF),
    accentLight = Color(0xFFB1EDFF),
    onAccent = Color(0xFF03142B),
    strongBeat = Color(0xFFFF486D),
    strongBeatLight = Color(0xFFFF91AC),
    buttonInactive = Color(0xFF21375E),
    onButtonInactive = Color(0xFFDCEAFF),
    controlButtonBg = Color(0xFF172D57),
    sliderInactiveTrack = Color(0xFF2A4778),
    resetBg = Color(0xFF0F2347),
    resetBorder = Color(0xFF3563A3),
    resetText = Color(0xFFE8F4FF),
    resetIcon = Color(0xFF61CAFF),
    iconBadgeBgActive = Color(0xFF152D59),
    iconBadgeBgInactive = Color(0xFF132240),
    iconBadgeBorderInactive = Color(0xFF2C4A7A),
    switchTrackOff = Color(0xFF152545),
    switchBorderOff = Color(0xFF335385),
    switchThumbOff = Color(0xFFA0BCE3),
    warningBg = Color(0xFF2E1122),
    warningBorder = Color(0xFF852A4C),
    warningAccent = Color(0xFFFF82A3),
    dialTrackOuter = Color(0xFF142D54),
    dialTrackInner = Color(0xFF0A1934),
    dialTickMajor = Color(0xFF4F78B5),
    dialTickMinor = Color(0xFF1D3561),
    dialTickInnerRing = Color(0xFF15284D),
    dialNumberInactive = Color(0xFF9AB8E3),
    dialPillInactiveTop = Color(0xFF6A8AC0),
    dialPillInactiveBottom = Color(0xFF2B426B),
    dialPillInactiveBorder = Color(0xFF1A2B4A),
    dialDomeCenter = Color(0xFF275693),
    dialDomeMid = Color(0xFF102B54),
    dialDomeEdge = Color(0xFF040D20),
    dialCenterIcon = Color(0xFF55D9FF),
    dialCenterIconLight = Color(0xFFCEF6FF)
)

val LavenderPalette = MetronomeThemePalette(
    theme = AppColorTheme.LAVENDER,
    isLight = true,
    background = Color(0xFFDFD4FF),
    topBarBackground = Color(0xFFCBB9F5),
    cardBackground = Color(0xFFF8F5FF),
    cardBorder = Color(0xFFAA90DD),
    innerTrayBackground = Color(0xFFEDE5FF),
    textPrimary = Color(0xFF20103F),
    textSecondary = Color(0xFF49316F),
    textMuted = Color(0xFF644D86),
    accent = Color(0xFF5921BA),
    accentLight = Color(0xFF7540D0),
    onAccent = Color.White,
    strongBeat = Color(0xFFC00058),
    strongBeatLight = Color(0xFFFF67AD),
    buttonInactive = Color(0xFFC8B8ED),
    onButtonInactive = Color(0xFF231245),
    controlButtonBg = Color(0xFFC3B1EB),
    sliderInactiveTrack = Color(0xFFBBA9E6),
    resetBg = Color(0xFFF2ECFF),
    resetBorder = Color(0xFF8D70CC),
    resetText = Color(0xFF291254),
    resetIcon = Color(0xFF5921BA),
    iconBadgeBgActive = Color(0xFFE3D6FC),
    iconBadgeBgInactive = Color(0xFFECE4FA),
    iconBadgeBorderInactive = Color(0xFFB49FE0),
    switchTrackOff = Color(0xFFCEC0EB),
    switchBorderOff = Color(0xFF9378CC),
    switchThumbOff = Color(0xFF4B3373),
    warningBg = Color(0xFFFCE8F0),
    warningBorder = Color(0xFFDE88AC),
    warningAccent = Color(0xFF9C0047),
    dialTrackOuter = Color(0xFFB49BEB),
    dialTrackInner = Color(0xFFD2C0F8),
    dialTickMajor = Color(0xFF5E3F99),
    dialTickMinor = Color(0xFFA790D6),
    dialTickInnerRing = Color(0xFFB8A3E3),
    dialNumberInactive = Color(0xFF392266),
    dialPillInactiveTop = Color(0xFFA590D6),
    dialPillInactiveBottom = Color(0xFF645094),
    dialPillInactiveBorder = Color(0xFF44336E),
    dialDomeCenter = Color(0xFF7147AE),
    dialDomeMid = Color(0xFF391D69),
    dialDomeEdge = Color(0xFF16092F),
    dialCenterIcon = Color(0xFFE0B7FF),
    dialCenterIconLight = Color.White,
    dialAccent = Color(0xFF5921BA),
    dialAccentLight = Color(0xFFD4A8FF),
    dialStrongBeat = Color(0xFFC00058),
    dialStrongBeatLight = Color(0xFFFF7EB8)
)

val EmeraldPalette = MetronomeThemePalette(
    theme = AppColorTheme.EMERALD,
    isLight = false,
    background = Color(0xFF041611),
    topBarBackground = Color(0xFF09231B),
    cardBackground = Color(0xFF0C2C22),
    cardBorder = Color(0xFF1E5946),
    innerTrayBackground = Color(0xFF071E17),
    textPrimary = Color(0xFFEFFFF8),
    textSecondary = Color(0xFFA2D7C3),
    textMuted = Color(0xFF76B49D),
    accent = Color(0xFF22F5AC),
    accentLight = Color(0xFF88FFD4),
    onAccent = Color(0xFF021D13),
    strongBeat = Color(0xFFFF527A),
    strongBeatLight = Color(0xFFFF9AB2),
    buttonInactive = Color(0xFF193D31),
    onButtonInactive = Color(0xFFD5F5E9),
    controlButtonBg = Color(0xFF12382B),
    sliderInactiveTrack = Color(0xFF1E5240),
    resetBg = Color(0xFF0B2E22),
    resetBorder = Color(0xFF28755B),
    resetText = Color(0xFFE0FFF3),
    resetIcon = Color(0xFF22F5AC),
    iconBadgeBgActive = Color(0xFF103B2C),
    iconBadgeBgInactive = Color(0xFF112B22),
    iconBadgeBorderInactive = Color(0xFF234F40),
    switchTrackOff = Color(0xFF133026),
    switchBorderOff = Color(0xFF2A634F),
    switchThumbOff = Color(0xFF99CEBA),
    warningBg = Color(0xFF2E111B),
    warningBorder = Color(0xFF852A44),
    warningAccent = Color(0xFFFF82A1),
    dialTrackOuter = Color(0xFF103D2F),
    dialTrackInner = Color(0xFF08261C),
    dialTickMajor = Color(0xFF3B8A6E),
    dialTickMinor = Color(0xFF164032),
    dialTickInnerRing = Color(0xFF103025),
    dialNumberInactive = Color(0xFF8ECBB5),
    dialPillInactiveTop = Color(0xFF57947F),
    dialPillInactiveBottom = Color(0xFF234A3C),
    dialPillInactiveBorder = Color(0xFF142E25),
    dialDomeCenter = Color(0xFF17664B),
    dialDomeMid = Color(0xFF0B3528),
    dialDomeEdge = Color(0xFF03160F),
    dialCenterIcon = Color(0xFF38FFB8),
    dialCenterIconLight = Color(0xFFB4FFE2)
)

val SunsetCoralPalette = MetronomeThemePalette(
    theme = AppColorTheme.SUNSET_CORAL,
    isLight = false,
    background = Color(0xFF190D12),
    topBarBackground = Color(0xFF2A141A),
    cardBackground = Color(0xFF351A20),
    cardBorder = Color(0xFF71353D),
    innerTrayBackground = Color(0xFF231116),
    textPrimary = Color(0xFFFFF5F2),
    textSecondary = Color(0xFFE7B4AB),
    textMuted = Color(0xFFC18A83),
    accent = Color(0xFFFF896E),
    accentLight = Color(0xFFFFC0A4),
    onAccent = Color(0xFF2A0909),
    strongBeat = Color(0xFFFFE65B),
    strongBeatLight = Color(0xFFFFF4AE),
    buttonInactive = Color(0xFF4F2A31),
    onButtonInactive = Color(0xFFFCE4DE),
    controlButtonBg = Color(0xFF47222A),
    sliderInactiveTrack = Color(0xFF5E2E37),
    resetBg = Color(0xFF2E151B),
    resetBorder = Color(0xFF873E46),
    resetText = Color(0xFFFFF2EE),
    resetIcon = Color(0xFFFF896E),
    iconBadgeBgActive = Color(0xFF4A2128),
    iconBadgeBgInactive = Color(0xFF30181D),
    iconBadgeBorderInactive = Color(0xFF5E3038),
    switchTrackOff = Color(0xFF361A20),
    switchBorderOff = Color(0xFF753941),
    switchThumbOff = Color(0xFFE0ACA3),
    warningBg = Color(0xFF3B1218),
    warningBorder = Color(0xFFA63A48),
    warningAccent = Color(0xFFFFE65B),
    dialTrackOuter = Color(0xFF482229),
    dialTrackInner = Color(0xFF281318),
    dialTickMajor = Color(0xFFBA6E68),
    dialTickMinor = Color(0xFF4D242B),
    dialTickInnerRing = Color(0xFF38181F),
    dialNumberInactive = Color(0xFFDFA89F),
    dialPillInactiveTop = Color(0xFFA86B64),
    dialPillInactiveBottom = Color(0xFF522D32),
    dialPillInactiveBorder = Color(0xFF361A1E),
    dialDomeCenter = Color(0xFF884039),
    dialDomeMid = Color(0xFF482024),
    dialDomeEdge = Color(0xFF1C0B10),
    dialCenterIcon = Color(0xFFFF987B),
    dialCenterIconLight = Color(0xFFFFE1CA)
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
