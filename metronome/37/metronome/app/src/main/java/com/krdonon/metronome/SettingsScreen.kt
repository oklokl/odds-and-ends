package com.krdonon.metronome

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    strings: AppStrings,
    currentLanguage: AppLanguage,
    isFlashEnabled: Boolean,
    hasFlashHardware: Boolean,
    showCameraPermissionHint: Boolean,
    soundSources: List<String>,
    onBackClick: () -> Unit,
    onFlashToggle: (Boolean) -> Unit,
    onOpenAppSettingsClick: () -> Unit,
    onLanguageSelect: (AppLanguage) -> Unit,
    modifier: Modifier = Modifier,
    currentTheme: AppColorTheme = AppColorTheme.CYBER_DARK,
    onThemeSelect: (AppColorTheme) -> Unit = {},
    isThemeExpanded: Boolean = false,
    onThemeExpandedChange: (Boolean) -> Unit = {}
) {
    val palette = currentTheme.toPalette()
    var isSoundSourceExpanded by rememberSaveable { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (isThemeExpanded) 180f else 0f,
        label = "themeChevronRotation"
    )
    val soundSourceChevronRotation by animateFloatAsState(
        targetValue = if (isSoundSourceExpanded) 180f else 0f,
        label = "soundSourceChevronRotation"
    )

    val rootBgModifier = if (palette.usePastelNeonStyle) {
        Modifier.drawBehind {
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        palette.backgroundGradientTop,
                        palette.background,
                        palette.backgroundGradientBottom
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height)
                )
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.backgroundSheen.copy(alpha = 0.36f),
                        palette.backgroundSheen.copy(alpha = 0.10f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.18f, size.height * 0.15f),
                    radius = size.maxDimension * 0.52f
                ),
                radius = size.maxDimension * 0.52f,
                center = Offset(size.width * 0.18f, size.height * 0.15f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.neonGlow.copy(alpha = 0.14f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.85f, size.height * 0.60f),
                    radius = size.maxDimension * 0.50f
                ),
                radius = size.maxDimension * 0.50f,
                center = Offset(size.width * 0.85f, size.height * 0.60f)
            )
        }
    } else {
        Modifier.background(palette.background)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(rootBgModifier)
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = if (palette.usePastelNeonStyle) Color.Transparent else palette.background,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (palette.usePastelNeonStyle) Color.Transparent else palette.topBarBackground
                        )
                ) {
                    TopAppBar(
                        title = {
                            Text(
                                text = strings.settingsTitle,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        navigationIcon = {
                            Surface(
                                onClick = onBackClick,
                                shape = RoundedCornerShape(12.dp),
                                color = if (palette.usePastelNeonStyle) {
                                    Color.White.copy(alpha = 0.52f)
                                } else {
                                    palette.cardBackground
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (palette.usePastelNeonStyle) {
                                        Color.White.copy(alpha = 0.88f)
                                    } else {
                                        palette.cardBorder
                                    }
                                ),
                                modifier = Modifier.padding(start = 12.dp, end = 4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = AppIcons.ArrowBack,
                                        contentDescription = strings.backButton,
                                        tint = palette.accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = strings.backButton,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = if (palette.usePastelNeonStyle) {
                                Color.Transparent
                            } else {
                                palette.topBarBackground
                            },
                            titleContentColor = palette.textPrimary
                        )
                    )
                    if (!palette.usePastelNeonStyle) {
                        HorizontalDivider(color = palette.cardBorder, thickness = 1.dp)
                    }
                }
            }
        ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout))
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 1. 강박 플래시 설정 섹션
                SettingsSection(title = strings.feedbackSectionTitle, palette = palette) {
                    SettingsCard(palette = palette) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = hasFlashHardware) {
                                    onFlashToggle(!isFlashEnabled)
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconBadge(
                                icon = AppIcons.FlashBolt,
                                isActive = isFlashEnabled && hasFlashHardware,
                                palette = palette
                            )

                            Spacer(modifier = Modifier.width(14.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = strings.strongBeatFlashTitle,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    StatusPill(
                                        text = if (isFlashEnabled && hasFlashHardware) {
                                            strings.switchOn
                                        } else {
                                            strings.switchOff
                                        },
                                        active = isFlashEnabled && hasFlashHardware,
                                        palette = palette
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = strings.strongBeatFlashSubtitle,
                                    fontSize = 13.sp,
                                    color = palette.textSecondary,
                                    lineHeight = 18.sp
                                )
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            Switch(
                                checked = isFlashEnabled && hasFlashHardware,
                                onCheckedChange = { checked ->
                                    if (hasFlashHardware) {
                                        onFlashToggle(checked)
                                    }
                                },
                                enabled = hasFlashHardware,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = palette.onAccent,
                                    checkedTrackColor = palette.accent,
                                    checkedBorderColor = palette.accentLight,
                                    uncheckedThumbColor = palette.switchThumbOff,
                                    uncheckedTrackColor = palette.switchTrackOff,
                                    uncheckedBorderColor = palette.switchBorderOff,
                                    disabledCheckedThumbColor = palette.textMuted,
                                    disabledCheckedTrackColor = palette.innerTrayBackground,
                                    disabledUncheckedThumbColor = palette.textMuted,
                                    disabledUncheckedTrackColor = palette.innerTrayBackground,
                                    disabledUncheckedBorderColor = palette.cardBorder
                                )
                            )
                        }

                        if (!hasFlashHardware) {
                            HorizontalDivider(color = palette.cardBorder, thickness = 1.dp)
                            Text(
                                text = strings.flashHardwareUnavailable,
                                fontSize = 12.sp,
                                color = palette.textMuted,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        } else if (showCameraPermissionHint) {
                            HorizontalDivider(
                                color = palette.warningBorder.copy(alpha = 0.6f),
                                thickness = 1.dp
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(palette.warningBg)
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = strings.cameraPermissionRequired,
                                    fontSize = 12.sp,
                                    color = palette.warningAccent,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = onOpenAppSettingsClick) {
                                    Text(
                                        text = strings.openAppSettings,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.accent,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. 접기 가능한 색상 테마 섹션 (사운드 효과 출처 위)
                SettingsSection(title = strings.themeSectionTitle, palette = palette) {
                    SettingsCard(palette = palette) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onThemeExpandedChange(!isThemeExpanded) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconBadge(
                                icon = AppIcons.ColorPalette,
                                isActive = true,
                                palette = palette
                            )

                            Spacer(modifier = Modifier.width(14.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = strings.themeCardTitle,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    ThemeSwatchBadge(theme = currentTheme, borderColor = palette.cardBorder)
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = currentTheme.displayName(currentLanguage),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Icon(
                                imageVector = AppIcons.ChevronDown,
                                contentDescription = null,
                                tint = palette.textSecondary,
                                modifier = Modifier
                                    .size(24.dp)
                                    .graphicsLayer { rotationZ = chevronRotation }
                            )
                        }

                        AnimatedVisibility(
                            visible = isThemeExpanded,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                HorizontalDivider(color = palette.cardBorder, thickness = 1.dp)

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(palette.innerTrayBackground)
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = strings.themeCardSubtitle,
                                        fontSize = 12.sp,
                                        color = palette.textSecondary,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                    )

                                    val rows = AppColorTheme.entries.chunked(2)
                                    rows.forEach { pair ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            pair.forEach { themeOption ->
                                                ThemeOptionChip(
                                                    theme = themeOption,
                                                    language = currentLanguage,
                                                    selected = themeOption == currentTheme,
                                                    palette = palette,
                                                    onClick = { onThemeSelect(themeOption) },
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            if (pair.size == 1) {
                                                Spacer(modifier = Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. 접기 가능한 사운드 효과 출처 섹션
                SettingsSection(title = strings.soundSourceSectionTitle, palette = palette) {
                    SettingsCard(palette = palette) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { isSoundSourceExpanded = !isSoundSourceExpanded }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconBadge(
                                icon = AppIcons.AudioSource,
                                isActive = true,
                                palette = palette
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Text(
                                text = strings.soundSourceThanks,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.textPrimary,
                                lineHeight = 20.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = AppIcons.ChevronDown,
                                contentDescription = null,
                                tint = palette.textSecondary,
                                modifier = Modifier
                                    .size(24.dp)
                                    .graphicsLayer { rotationZ = soundSourceChevronRotation }
                            )
                        }

                        AnimatedVisibility(
                            visible = isSoundSourceExpanded,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                HorizontalDivider(color = palette.cardBorder, thickness = 1.dp)

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(palette.innerTrayBackground)
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    soundSources.forEachIndexed { index, source ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(palette.cardBackground)
                                                .border(
                                                    1.dp,
                                                    palette.cardBorder,
                                                    RoundedCornerShape(10.dp)
                                                )
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(24.dp)
                                                    .clip(CircleShape)
                                                    .background(palette.accent.copy(alpha = 0.16f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = (index + 1).toString(),
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = palette.accent
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Text(
                                                text = source,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = palette.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. 하단 언어 전환 섹션 (한국어 / English)
                SettingsSection(title = strings.languageSectionTitle, palette = palette) {
                    SettingsCard(palette = palette) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconBadge(
                                    icon = AppIcons.LanguageGlobe,
                                    isActive = true,
                                    palette = palette
                                )
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = strings.languageCardTitle,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.textPrimary
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = strings.languageCardSubtitle,
                                        fontSize = 13.sp,
                                        color = palette.textSecondary,
                                        lineHeight = 18.sp
                                    )
                                }
                            }

                            // 세그먼트형 한국어 / English 전환 버튼
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(palette.innerTrayBackground)
                                    .border(1.dp, palette.cardBorder, RoundedCornerShape(14.dp))
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                LanguageOptionButton(
                                    label = strings.languageKorean,
                                    code = "KO",
                                    selected = currentLanguage == AppLanguage.KOREAN,
                                    palette = palette,
                                    onClick = { onLanguageSelect(AppLanguage.KOREAN) },
                                    modifier = Modifier.weight(1f)
                                )
                                LanguageOptionButton(
                                    label = strings.languageEnglish,
                                    code = "EN",
                                    selected = currentLanguage == AppLanguage.ENGLISH,
                                    palette = palette,
                                    onClick = { onLanguageSelect(AppLanguage.ENGLISH) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
        }
    }
}

@Composable
private fun ThemeSwatchBadge(
    theme: AppColorTheme,
    borderColor: Color
) {
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(theme.previewSwatchPrimary)
            .border(1.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(theme.previewSwatchSecondary)
        )
    }
}

@Composable
private fun ThemeOptionChip(
    theme: AppColorTheme,
    language: AppLanguage,
    selected: Boolean,
    palette: MetronomeThemePalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor = if (selected) {
        palette.accent.copy(alpha = 0.16f)
    } else {
        palette.cardBackground
    }
    val borderColor = if (selected) {
        palette.accent
    } else {
        palette.cardBorder
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(if (selected) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(theme.previewSwatchPrimary)
                .border(1.dp, palette.textMuted.copy(alpha = 0.5f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(theme.previewSwatchSecondary)
            )
        }

        Text(
            text = theme.displayName(language),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) palette.textPrimary else palette.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        if (selected) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    palette: MetronomeThemePalette,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.accent.copy(alpha = 0.9f),
            letterSpacing = 0.6.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        content()
    }
}

@Composable
private fun SettingsCard(
    palette: MetronomeThemePalette,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    if (!palette.usePastelNeonStyle) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = shape,
            color = palette.cardBackground,
            border = BorderStroke(1.dp, palette.cardBorder)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                content = content
            )
        }
        return
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.62f),
                        palette.cardBackground.copy(alpha = 0.56f),
                        palette.backgroundGradientBottom.copy(alpha = 0.40f)
                    )
                )
            )
            .border(
                width = 1.2.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.94f),
                        palette.cardBorder.copy(alpha = 0.72f),
                        Color.White.copy(alpha = 0.82f)
                    )
                ),
                shape = shape
            )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            content = content
        )
    }
}

@Composable
private fun IconBadge(
    icon: ImageVector,
    isActive: Boolean,
    palette: MetronomeThemePalette
) {
    val bgColor by animateColorAsState(
        targetValue = if (isActive) palette.iconBadgeBgActive else palette.iconBadgeBgInactive,
        label = "iconBadgeBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isActive) palette.accent.copy(alpha = 0.45f) else palette.iconBadgeBorderInactive,
        label = "iconBadgeBorder"
    )
    val iconTint by animateColorAsState(
        targetValue = if (isActive) palette.accent else palette.textMuted,
        label = "iconBadgeTint"
    )

    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun StatusPill(
    text: String,
    active: Boolean,
    palette: MetronomeThemePalette
) {
    val bgColor = if (active) palette.accent.copy(alpha = 0.16f) else palette.innerTrayBackground
    val textColor = if (active) palette.accent else palette.textMuted

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = textColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun LanguageOptionButton(
    label: String,
    code: String,
    selected: Boolean,
    palette: MetronomeThemePalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val textColor by animateColorAsState(
        targetValue = if (selected) palette.onAccent else palette.textSecondary,
        label = "langText"
    )
    val bgModifier = if (selected) {
        Modifier.background(
            brush = Brush.horizontalGradient(
                colors = listOf(palette.accentLight, palette.accent)
            ),
            shape = RoundedCornerShape(11.dp)
        )
    } else {
        Modifier.background(
            color = Color.Transparent,
            shape = RoundedCornerShape(11.dp)
        )
    }

    Row(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(11.dp))
            .then(bgModifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (selected) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = null,
                tint = palette.onAccent,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        } else {
            Text(
                text = code,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textMuted,
                maxLines = 1,
                softWrap = false
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = label,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Preview(
    name = "Settings Screen (Korean)",
    device = "spec:width=411dp,height=891dp,dpi=420",
    showSystemUi = true
)
@Composable
private fun SettingsScreenKoreanPreview() {
    FixedFontScale {
        MaterialTheme {
            SettingsScreen(
                strings = KoreanAppStrings,
                currentLanguage = AppLanguage.KOREAN,
                isFlashEnabled = true,
                hasFlashHardware = true,
                showCameraPermissionHint = false,
                soundSources = listOf(
                    "ZapSplat.com",
                    "pixabay.com",
                    "esffects.net",
                    "taira-komori.net",
                    "freesound.org"
                ),
                onBackClick = {},
                onFlashToggle = {},
                onOpenAppSettingsClick = {},
                onLanguageSelect = {},
                currentTheme = AppColorTheme.MINT_SAGE
            )
        }
    }
}

@Preview(
    name = "Settings Screen (English)",
    device = "spec:width=411dp,height=891dp,dpi=420",
    showSystemUi = true
)
@Composable
private fun SettingsScreenEnglishPreview() {
    FixedFontScale {
        MaterialTheme {
            SettingsScreen(
                strings = EnglishAppStrings,
                currentLanguage = AppLanguage.ENGLISH,
                isFlashEnabled = false,
                hasFlashHardware = true,
                showCameraPermissionHint = true,
                soundSources = listOf(
                    "ZapSplat.com",
                    "pixabay.com",
                    "esffects.net",
                    "taira-komori.net",
                    "freesound.org"
                ),
                onBackClick = {},
                onFlashToggle = {},
                onOpenAppSettingsClick = {},
                onLanguageSelect = {},
                currentTheme = AppColorTheme.CYBER_DARK
            )
        }
    }
}
