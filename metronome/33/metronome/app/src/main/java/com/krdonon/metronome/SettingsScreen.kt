package com.krdonon.metronome

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val BgDark = Color(0xFF0A0A0A)
private val TopBarBg = Color(0xFF14181D)
private val CardBg = Color(0xFF141A20)
private val CardBorder = Color(0xFF23303B)
private val InnerTrayBg = Color(0xFF0D1217)
private val AccentCyan = Color(0xFF00E5FF)
private val AccentCyanLight = Color(0xFF55FFFF)
private val TextPrimary = Color(0xFFF3F7FA)
private val TextSecondary = Color(0xFF9FB1BF)
private val TextMuted = Color(0xFF708596)
private val WarningBg = Color(0xFF2A161D)
private val WarningBorder = Color(0xFF6E293D)
private val WarningAccent = Color(0xFFFF6E8D)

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
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = BgDark,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(TopBarBg)
            ) {
                TopAppBar(
                    title = {
                        Text(
                            text = strings.settingsTitle,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        Surface(
                            onClick = onBackClick,
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF1C242C),
                            border = BorderStroke(1.dp, Color(0xFF2B3945)),
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = AppIcons.ArrowBack,
                                    contentDescription = strings.backButton,
                                    tint = AccentCyanLight,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = strings.backButton,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = TopBarBg,
                        titleContentColor = TextPrimary
                    )
                )
                HorizontalDivider(color = Color(0xFF1E2832), thickness = 1.dp)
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
                SettingsSection(title = strings.feedbackSectionTitle) {
                    SettingsCard {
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
                                isActive = isFlashEnabled && hasFlashHardware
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
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    StatusPill(
                                        text = if (isFlashEnabled && hasFlashHardware) {
                                            strings.switchOn
                                        } else {
                                            strings.switchOff
                                        },
                                        active = isFlashEnabled && hasFlashHardware
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = strings.strongBeatFlashSubtitle,
                                    fontSize = 13.sp,
                                    color = TextSecondary,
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
                                    checkedThumbColor = Color(0xFF06131A),
                                    checkedTrackColor = AccentCyan,
                                    checkedBorderColor = AccentCyanLight,
                                    uncheckedThumbColor = Color(0xFFB0BEC5),
                                    uncheckedTrackColor = Color(0xFF222D37),
                                    uncheckedBorderColor = Color(0xFF394957),
                                    disabledCheckedThumbColor = Color(0xFF546E7A),
                                    disabledCheckedTrackColor = Color(0xFF1E272E),
                                    disabledUncheckedThumbColor = Color(0xFF546E7A),
                                    disabledUncheckedTrackColor = Color(0xFF1A2229),
                                    disabledUncheckedBorderColor = Color(0xFF28343E)
                                )
                            )
                        }

                        if (!hasFlashHardware) {
                            HorizontalDivider(color = Color(0xFF1F2A34), thickness = 1.dp)
                            Text(
                                text = strings.flashHardwareUnavailable,
                                fontSize = 12.sp,
                                color = TextMuted,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        } else if (showCameraPermissionHint) {
                            HorizontalDivider(color = WarningBorder.copy(alpha = 0.6f), thickness = 1.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(WarningBg)
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = strings.cameraPermissionRequired,
                                    fontSize = 12.sp,
                                    color = WarningAccent,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = onOpenAppSettingsClick) {
                                    Text(
                                        text = strings.openAppSettings,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = AccentCyanLight,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. 사운드 효과 출처 섹션
                SettingsSection(title = strings.soundSourceSectionTitle) {
                    SettingsCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconBadge(
                                icon = AppIcons.AudioSource,
                                isActive = true
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Text(
                                text = strings.soundSourceThanks,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = TextPrimary,
                                lineHeight = 20.sp
                            )
                        }

                        HorizontalDivider(color = Color(0xFF202C36), thickness = 1.dp)

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(InnerTrayBg)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            soundSources.forEachIndexed { index, source ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF131A20))
                                        .border(1.dp, Color(0xFF1E2933), RoundedCornerShape(10.dp))
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(AccentCyan.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = (index + 1).toString(),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = AccentCyanLight
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = source,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // 3. 하단 언어 전환 섹션 (한국어 / English)
                SettingsSection(title = strings.languageSectionTitle) {
                    SettingsCard {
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
                                    isActive = true
                                )
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = strings.languageCardTitle,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextPrimary
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = strings.languageCardSubtitle,
                                        fontSize = 13.sp,
                                        color = TextSecondary,
                                        lineHeight = 18.sp
                                    )
                                }
                            }

                            // 세그먼트형 한국어 / English 전환 버튼
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(InnerTrayBg)
                                    .border(1.dp, Color(0xFF202C36), RoundedCornerShape(14.dp))
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                LanguageOptionButton(
                                    label = strings.languageKorean,
                                    code = "KO",
                                    selected = currentLanguage == AppLanguage.KOREAN,
                                    onClick = { onLanguageSelect(AppLanguage.KOREAN) },
                                    modifier = Modifier.weight(1f)
                                )
                                LanguageOptionButton(
                                    label = strings.languageEnglish,
                                    code = "EN",
                                    selected = currentLanguage == AppLanguage.ENGLISH,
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

@Composable
private fun SettingsSection(
    title: String,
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
            color = AccentCyanLight.copy(alpha = 0.85f),
            letterSpacing = 0.6.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        content()
    }
}

@Composable
private fun SettingsCard(
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = CardBg,
        border = BorderStroke(1.dp, CardBorder)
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
    isActive: Boolean
) {
    val bgColor by animateColorAsState(
        targetValue = if (isActive) Color(0xFF102B36) else Color(0xFF1B232B),
        label = "iconBadgeBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isActive) AccentCyan.copy(alpha = 0.45f) else Color(0xFF2B3742),
        label = "iconBadgeBorder"
    )
    val iconTint by animateColorAsState(
        targetValue = if (isActive) AccentCyanLight else TextMuted,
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
    active: Boolean
) {
    val bgColor = if (active) AccentCyan.copy(alpha = 0.16f) else Color(0xFF1E2730)
    val textColor = if (active) AccentCyanLight else TextMuted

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
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val textColor by animateColorAsState(
        targetValue = if (selected) Color(0xFF06131A) else TextSecondary,
        label = "langText"
    )
    val bgModifier = if (selected) {
        Modifier.background(
            brush = Brush.horizontalGradient(
                colors = listOf(AccentCyanLight, AccentCyan)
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
                tint = Color(0xFF06131A),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        } else {
            Text(
                text = code,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = TextMuted,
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
                onLanguageSelect = {}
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
                onLanguageSelect = {}
            )
        }
    }
}
