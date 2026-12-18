package com.krdonon.metronome

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class AppThemeTest {

    private fun relativeLuminance(color: Color): Double {
        fun linearize(channel: Float): Double {
            val c = channel.toDouble()
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        val r = linearize(color.red)
        val g = linearize(color.green)
        val b = linearize(color.blue)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun compositeOver(fg: Color, bg: Color): Color {
        val a = fg.alpha
        return Color(
            red = fg.red * a + bg.red * (1f - a),
            green = fg.green * a + bg.green * (1f - a),
            blue = fg.blue * a + bg.blue * (1f - a),
            alpha = 1f
        )
    }

    @Test
    fun hasTenDistinctColorThemesInOriginalOrderAndLightDarkSplit() {
        val themes = AppColorTheme.entries
        assertEquals(10, themes.size)
        assertEquals(
            listOf(
                "cyber_dark",
                "gold",
                "silver",
                "mint_sage",
                "crimson_red",
                "sky_blue",
                "midnight_navy",
                "lavender",
                "emerald",
                "sunset_coral"
            ),
            themes.map { it.id }
        )

        val lightCount = themes.count { it.toPalette().isLight }
        val darkCount = themes.count { !it.toPalette().isLight }
        assertEquals(4, lightCount)
        assertEquals(6, darkCount)
        assertTrue(AppColorTheme.SILVER.toPalette().isLight)
        assertTrue(AppColorTheme.MINT_SAGE.toPalette().isLight)
        assertTrue(AppColorTheme.SKY_BLUE.toPalette().isLight)
        assertTrue(AppColorTheme.LAVENDER.toPalette().isLight)
        assertFalse(AppColorTheme.CYBER_DARK.toPalette().isLight)
    }

    @Test
    fun cyberDarkPaletteRemainsStrictlyUnchanged() {
        assertEquals(Color(0xFF0A0A0A), CyberDarkPalette.background)
        assertEquals(Color(0xFF1A1A1A), CyberDarkPalette.topBarBackground)
        assertEquals(Color(0xFF1A1A1A), CyberDarkPalette.cardBackground)
        assertEquals(Color(0xFF00E5FF), CyberDarkPalette.accent)
        assertEquals(Color(0xFF55FFFF), CyberDarkPalette.accentLight)
        assertEquals(Color(0xFFFF3366), CyberDarkPalette.strongBeat)
        assertEquals(Color(0xFF00E5FF), CyberDarkPalette.dialAccent)
        assertEquals(Color(0xFF55FFFF), CyberDarkPalette.dialAccentLight)
    }

    @Test
    fun previewSwatchesAlwaysMatchPaletteBackgroundAndAccent() {
        AppColorTheme.entries.forEach { theme ->
            val palette = theme.toPalette()
            assertEquals("Primary swatch mismatch for ${theme.id}", palette.background, theme.previewSwatchPrimary)
            assertEquals("Secondary swatch mismatch for ${theme.id}", palette.accent, theme.previewSwatchSecondary)
        }
    }

    @Test
    fun allThemesMeetContrastRequirementsAcrossKeyUiPairs() {
        AppColorTheme.entries.forEach { theme ->
            val p = theme.toPalette()

            assertTrue("${theme.id}: textPrimary on background >= 4.5", contrastRatio(p.textPrimary, p.background) >= 4.5)
            assertTrue("${theme.id}: textPrimary on cardBackground >= 4.5", contrastRatio(p.textPrimary, p.cardBackground) >= 4.5)
            assertTrue("${theme.id}: textPrimary on topBarBackground >= 4.5", contrastRatio(p.textPrimary, p.topBarBackground) >= 4.5)
            assertTrue("${theme.id}: textPrimary on controlButtonBg >= 4.5", contrastRatio(p.textPrimary, p.controlButtonBg) >= 4.5)

            assertTrue("${theme.id}: textSecondary on cardBackground >= 4.5", contrastRatio(p.textSecondary, p.cardBackground) >= 4.5)
            assertTrue("${theme.id}: textSecondary on innerTrayBackground >= 4.5", contrastRatio(p.textSecondary, p.innerTrayBackground) >= 4.5)

            assertTrue("${theme.id}: textMuted on cardBackground >= 3.0", contrastRatio(p.textMuted, p.cardBackground) >= 3.0)

            assertTrue("${theme.id}: onAccent on accent >= 4.5", contrastRatio(p.onAccent, p.accent) >= 4.5)
            assertTrue("${theme.id}: onAccent on accentLight >= 4.5", contrastRatio(p.onAccent, p.accentLight) >= 4.5)

            assertTrue("${theme.id}: onButtonInactive on buttonInactive >= 4.5", contrastRatio(p.onButtonInactive, p.buttonInactive) >= 4.5)

            assertTrue("${theme.id}: accent on cardBackground >= 4.5", contrastRatio(p.accent, p.cardBackground) >= 4.5)
            assertTrue("${theme.id}: accent on background >= 4.5", contrastRatio(p.accent, p.background) >= 4.5)

            val pillTintBg = compositeOver(p.accent.copy(alpha = 0.16f), p.cardBackground)
            assertTrue("${theme.id}: accent on 16% pill tint >= 4.0", contrastRatio(p.accent, pillTintBg) >= 4.0)

            assertTrue("${theme.id}: resetText on resetBg >= 4.5", contrastRatio(p.resetText, p.resetBg) >= 4.5)
            assertTrue("${theme.id}: resetIcon on resetBg >= 4.5", contrastRatio(p.resetIcon, p.resetBg) >= 4.5)

            assertTrue("${theme.id}: warningAccent on warningBg >= 4.5", contrastRatio(p.warningAccent, p.warningBg) >= 4.5)
            assertTrue("${theme.id}: accent on warningBg >= 4.5", contrastRatio(p.accent, p.warningBg) >= 4.5)

            assertTrue("${theme.id}: dialNumberInactive on background >= 4.5", contrastRatio(p.dialNumberInactive, p.background) >= 4.5)
            assertTrue("${theme.id}: dialCenterIcon on dialDomeMid >= 4.5", contrastRatio(p.dialCenterIcon, p.dialDomeMid) >= 4.5)
        }
    }

    @Test
    fun fromIdFallsBackToCyberDark() {
        assertEquals(AppColorTheme.CYBER_DARK, AppColorTheme.fromId(null))
        assertEquals(AppColorTheme.CYBER_DARK, AppColorTheme.fromId("unknown"))
        assertEquals(AppColorTheme.MINT_SAGE, AppColorTheme.fromId("mint_sage"))
        assertEquals(AppColorTheme.GOLD, AppColorTheme.fromId("gold"))
        assertEquals(AppColorTheme.SILVER, AppColorTheme.fromId("silver"))
    }

    @Test
    fun allThemesHaveNonBlankKoreanAndEnglishNames() {
        AppColorTheme.entries.forEach { theme ->
            assertTrue(theme.displayName(AppLanguage.KOREAN).isNotBlank())
            assertTrue(theme.displayName(AppLanguage.ENGLISH).isNotBlank())
        }
    }

    @Test
    fun coreDomeHitRadiusIsStrictlySmallerThanFullVisualizerRadius() {
        val sizePx = 900f
        val fullRadius = sizePx / 2f
        val domeRadius = computeCoreOuterRadiusPx(sizePx, 4)
        assertTrue(domeRadius > 0f)
        assertTrue(domeRadius < fullRadius * 0.6f)
    }
}
