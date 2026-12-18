package com.krdonon.metronome

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.roundToInt

@Composable
private fun Modifier.pressFeel(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.90f,
    pressedTranslationY: Dp = 2.dp
): Modifier {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh
        ),
        label = "buttonPressScale"
    )
    val offsetY by animateDpAsState(
        targetValue = if (isPressed) pressedTranslationY else 0.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh
        ),
        label = "buttonPressOffsetY"
    )
    val offsetYPx = with(LocalDensity.current) { offsetY.toPx() }
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
        translationY = offsetYPx
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MetronomeScreen(
    state: MetronomeState,
    beatStateProvider: () -> BeatFrameState?,
    onPlayPauseClick: () -> Unit,
    onBpmChange: (Int) -> Unit,
    onBeatsChange: (Int) -> Unit,
    onBeatUnitChange: (Int) -> Unit,
    onSoundSetNext: () -> Unit,
    onSoundSetSelect: (Int) -> Unit,
    soundSetNames: List<String>,
    currentSoundSet: String,
    onSettingsClick: () -> Unit,
    onVibrationToggle: () -> Unit,
    onKeepScreenToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onResetClick: () -> Unit = {},
    strings: AppStrings = KoreanAppStrings,
    colorTheme: AppColorTheme = AppColorTheme.CYBER_DARK
) {
    val palette = colorTheme.toPalette()

    var showBeatsDialog by remember { mutableStateOf(false) }
    var showBeatUnitDialog by remember { mutableStateOf(false) }
    var showSoundSetDialog by remember { mutableStateOf(false) }

    // 유지(화면 꺼짐 방지): 앱이 화면에 있을 때만 적용, 백그라운드/종료 시 자동 복구
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentKeepScreenOn by rememberUpdatedState(state.keepScreenOn)
    val currentOnKeepScreenToggle by rememberUpdatedState(onKeepScreenToggle)

    DisposableEffect(state.keepScreenOn) {
        view.keepScreenOn = state.keepScreenOn
        onDispose {
            view.keepScreenOn = false
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                view.keepScreenOn = false
                if (currentKeepScreenOn) {
                    currentOnKeepScreenToggle() // true -> false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val rootBackgroundModifier = if (palette.usePastelNeonStyle) {
        Modifier.pastelSilkyBackground(palette)
    } else {
        Modifier.background(palette.background)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(rootBackgroundModifier)
    ) {
        Scaffold(
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Text(
                                text = strings.mainScreenTitle,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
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
                        HorizontalDivider(color = palette.cardBorder.copy(alpha = 0.6f), thickness = 1.dp)
                    }
                }
            },
            containerColor = if (palette.usePastelNeonStyle) Color.Transparent else palette.background
        ) { paddingValues ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(16.dp)
            ) {
            val isLandscapeOrWide = maxWidth > maxHeight && (maxHeight < 580.dp || maxWidth >= 600.dp)

            if (isLandscapeOrWide) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    VisualizerPane(
                        beatsPerMeasure = state.beatsPerMeasure,
                        isPlaying = state.isPlaying,
                        beatStateProvider = beatStateProvider,
                        onPlayPauseClick = onPlayPauseClick,
                        themePalette = palette,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        TimeSignatureAndModeCard(
                            beatsPerMeasure = state.beatsPerMeasure,
                            beatUnit = state.beatUnit,
                            isVibrationMode = state.isVibrationMode,
                            keepScreenOn = state.keepScreenOn,
                            strings = strings,
                            palette = palette,
                            onBeatsClick = { showBeatsDialog = true },
                            onBeatUnitClick = { showBeatUnitDialog = true },
                            onVibrationToggle = onVibrationToggle,
                            onKeepScreenToggle = onKeepScreenToggle
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Box(modifier = Modifier.fillMaxWidth()) {
                            ResetPillButton(
                                strings = strings,
                                palette = palette,
                                onResetClick = onResetClick,
                                modifier = Modifier.align(Alignment.CenterEnd)
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        BpmControlCard(
                            bpm = state.bpm,
                            strings = strings,
                            palette = palette,
                            onBpmChange = onBpmChange
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        BottomPlaybackControls(
                            isPlaying = state.isPlaying,
                            currentSoundSet = currentSoundSet,
                            strings = strings,
                            palette = palette,
                            onPlayPauseClick = onPlayPauseClick,
                            onSoundSetNext = onSoundSetNext,
                            onSoundSetLongClick = { showSoundSetDialog = true },
                            onSettingsClick = onSettingsClick
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Top
                ) {
                    TimeSignatureAndModeCard(
                        beatsPerMeasure = state.beatsPerMeasure,
                        beatUnit = state.beatUnit,
                        isVibrationMode = state.isVibrationMode,
                        keepScreenOn = state.keepScreenOn,
                        strings = strings,
                        palette = palette,
                        onBeatsClick = { showBeatsDialog = true },
                        onBeatUnitClick = { showBeatUnitDialog = true },
                        onVibrationToggle = onVibrationToggle,
                        onKeepScreenToggle = onKeepScreenToggle
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        VisualizerPane(
                            beatsPerMeasure = state.beatsPerMeasure,
                            isPlaying = state.isPlaying,
                            beatStateProvider = beatStateProvider,
                            onPlayPauseClick = onPlayPauseClick,
                            themePalette = palette,
                            modifier = Modifier.fillMaxSize()
                        )

                        ResetPillButton(
                            strings = strings,
                            palette = palette,
                            onResetClick = onResetClick,
                            modifier = Modifier.align(Alignment.BottomEnd)
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    BpmControlCard(
                        bpm = state.bpm,
                        strings = strings,
                        palette = palette,
                        onBpmChange = onBpmChange
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    BottomPlaybackControls(
                        isPlaying = state.isPlaying,
                        currentSoundSet = currentSoundSet,
                        strings = strings,
                        palette = palette,
                        onPlayPauseClick = onPlayPauseClick,
                        onSoundSetNext = onSoundSetNext,
                        onSoundSetLongClick = { showSoundSetDialog = true },
                        onSettingsClick = onSettingsClick
                    )
                }
            }
        }
        }
    }

    // 사운드셋 선택 다이얼로그 (롱프레스)
    if (showSoundSetDialog) {
        SoundSetPickerDialog(
            currentName = currentSoundSet,
            names = soundSetNames,
            strings = strings,
            palette = palette,
            onSelectIndex = {
                onSoundSetSelect(it)
                showSoundSetDialog = false
            },
            onDismiss = { showSoundSetDialog = false }
        )
    }

    // 박자 수 선택 다이얼로그
    if (showBeatsDialog) {
        AlertDialog(
            onDismissRequest = { showBeatsDialog = false },
            containerColor = palette.cardBackground,
            titleContentColor = palette.textPrimary,
            textContentColor = palette.textPrimary,
            title = { Text(strings.selectBeatsTitle, color = palette.textPrimary) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    (1..16).forEach { beats ->
                        val isSelected = beats == state.beatsPerMeasure
                        TextButton(
                            onClick = {
                                onBeatsChange(beats)
                                showBeatsDialog = false
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (isSelected) {
                                        Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(palette.accent.copy(alpha = 0.16f))
                                    } else {
                                        Modifier
                                    }
                                )
                        ) {
                            Text(
                                text = "$beats",
                                fontSize = 20.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = if (isSelected) palette.accent else palette.textPrimary
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBeatsDialog = false }) {
                    Text(strings.closeButton, color = palette.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    // 박자 단위 선택 다이얼로그
    if (showBeatUnitDialog) {
        AlertDialog(
            onDismissRequest = { showBeatUnitDialog = false },
            containerColor = palette.cardBackground,
            titleContentColor = palette.textPrimary,
            textContentColor = palette.textPrimary,
            title = { Text(strings.selectBeatUnitTitle, color = palette.textPrimary) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Prefs.VALID_BEAT_UNITS.forEach { unit ->
                        val isSelected = unit == state.beatUnit
                        TextButton(
                            onClick = {
                                onBeatUnitChange(unit)
                                showBeatUnitDialog = false
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (isSelected) {
                                        Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(palette.accent.copy(alpha = 0.16f))
                                    } else {
                                        Modifier
                                    }
                                )
                        ) {
                            Text(
                                text = "$unit",
                                fontSize = 20.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = if (isSelected) palette.accent else palette.textPrimary
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBeatUnitDialog = false }) {
                    Text(strings.closeButton, color = palette.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

@Composable
private fun Modifier.pastelSilkyBackground(palette: MetronomeThemePalette): Modifier =
    this.drawBehind {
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
                    palette.backgroundSheen.copy(alpha = 0.38f),
                    palette.backgroundSheen.copy(alpha = 0.10f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.18f, size.height * 0.16f),
                radius = size.maxDimension * 0.52f
            ),
            radius = size.maxDimension * 0.52f,
            center = Offset(size.width * 0.18f, size.height * 0.16f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.backgroundSheen.copy(alpha = 0.30f),
                    palette.backgroundSheen.copy(alpha = 0.08f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.88f, size.height * 0.42f),
                radius = size.maxDimension * 0.48f
            ),
            radius = size.maxDimension * 0.48f,
            center = Offset(size.width * 0.88f, size.height * 0.42f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.neonGlow.copy(alpha = 0.18f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.50f, size.height * 0.44f),
                radius = size.minDimension * 0.55f
            ),
            radius = size.minDimension * 0.55f,
            center = Offset(size.width * 0.50f, size.height * 0.44f)
        )
    }

@Composable
private fun ThemedGlassCard(
    palette: MetronomeThemePalette,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    if (!palette.usePastelNeonStyle) {
        Card(
            modifier = modifier,
            colors = CardDefaults.cardColors(containerColor = palette.cardBackground),
            border = BorderStroke(1.dp, palette.cardBorder),
            content = content
        )
        return
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.58f),
                        palette.cardBackground.copy(alpha = 0.54f),
                        palette.backgroundGradientBottom.copy(alpha = 0.38f)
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
            .drawBehind {
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.95f),
                            Color.Transparent
                        )
                    ),
                    start = Offset(size.width * 0.10f, 1.5f),
                    end = Offset(size.width * 0.68f, 1.5f),
                    strokeWidth = 2.8f
                )
            }
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
private fun TimeSignatureAndModeCard(
    beatsPerMeasure: Int,
    beatUnit: Int,
    isVibrationMode: Boolean,
    keepScreenOn: Boolean,
    strings: AppStrings,
    palette: MetronomeThemePalette,
    onBeatsClick: () -> Unit,
    onBeatUnitClick: () -> Unit,
    onVibrationToggle: () -> Unit,
    onKeepScreenToggle: () -> Unit
) {
    val vibInteraction = remember { MutableInteractionSource() }
    val keepInteraction = remember { MutableInteractionSource() }

    ThemedGlassCard(
        palette = palette,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable(onClick = onBeatsClick)
            ) {
                Text(
                    text = beatsPerMeasure.toString(),
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.textPrimary,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = strings.beatsLabel,
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Text(
                text = "/",
                fontSize = 40.sp,
                color = palette.textMuted
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable(onClick = onBeatUnitClick)
            ) {
                Text(
                    text = beatUnit.toString(),
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.textPrimary,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = strings.unitLabel,
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (palette.usePastelNeonStyle) {
                    NeonModePillButton(
                        text = if (isVibrationMode) strings.modeVibration else strings.modeSound,
                        isHighlighted = !isVibrationMode,
                        palette = palette,
                        interactionSource = vibInteraction,
                        onClick = onVibrationToggle
                    )
                    NeonModePillButton(
                        text = if (keepScreenOn) strings.keepScreenOff else strings.keepScreenOn,
                        isHighlighted = keepScreenOn,
                        palette = palette,
                        interactionSource = keepInteraction,
                        onClick = onKeepScreenToggle
                    )
                } else {
                    Button(
                        onClick = onVibrationToggle,
                        interactionSource = vibInteraction,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isVibrationMode) palette.buttonInactive else palette.accent,
                            contentColor = if (isVibrationMode) palette.onButtonInactive else palette.onAccent
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.pressFeel(vibInteraction, pressedScale = 0.94f, pressedTranslationY = 1.dp)
                    ) {
                        Text(
                            text = if (isVibrationMode) strings.modeVibration else strings.modeSound,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    Button(
                        onClick = onKeepScreenToggle,
                        interactionSource = keepInteraction,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (keepScreenOn) palette.accent else palette.buttonInactive,
                            contentColor = if (keepScreenOn) palette.onAccent else palette.onButtonInactive
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.pressFeel(keepInteraction, pressedScale = 0.94f, pressedTranslationY = 1.dp)
                    ) {
                        Text(
                            text = if (keepScreenOn) strings.keepScreenOff else strings.keepScreenOn,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NeonModePillButton(
    text: String,
    isHighlighted: Boolean,
    palette: MetronomeThemePalette,
    interactionSource: MutableInteractionSource,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    val glowModifier = if (isHighlighted) {
        Modifier.drawBehind {
            val s3 = 8.dp.toPx()
            val s2 = 5.dp.toPx()
            val s1 = 2.5.dp.toPx()
            drawRoundRect(
                color = palette.neonGlow.copy(alpha = 0.14f),
                topLeft = Offset(-s3, -s3),
                size = Size(size.width + s3 * 2, size.height + s3 * 2),
                cornerRadius = CornerRadius(17.dp.toPx())
            )
            drawRoundRect(
                color = palette.neonGlow.copy(alpha = 0.24f),
                topLeft = Offset(-s2, -s2),
                size = Size(size.width + s2 * 2, size.height + s2 * 2),
                cornerRadius = CornerRadius(14.dp.toPx())
            )
            drawRoundRect(
                color = palette.neonGlow.copy(alpha = 0.42f),
                topLeft = Offset(-s1, -s1),
                size = Size(size.width + s1 * 2, size.height + s1 * 2),
                cornerRadius = CornerRadius(12.dp.toPx())
            )
        }
    } else {
        Modifier
    }

    val bgModifier = if (isHighlighted) {
        Modifier.background(
            brush = Brush.verticalGradient(
                colors = listOf(palette.neonGlowLight, palette.neonGlow)
            ),
            shape = shape
        )
    } else {
        Modifier.background(
            color = Color.White.copy(alpha = 0.36f),
            shape = shape
        )
    }

    val borderBrush = if (isHighlighted) {
        Brush.verticalGradient(
            colors = listOf(Color.White.copy(alpha = 0.95f), palette.neonGlowLight)
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(Color.White.copy(alpha = 0.78f), palette.cardBorder.copy(alpha = 0.70f))
        )
    }

    Box(
        modifier = Modifier
            .pressFeel(interactionSource, pressedScale = 0.94f, pressedTranslationY = 1.dp)
            .then(glowModifier)
            .defaultMinSize(minWidth = 58.dp, minHeight = 38.dp)
            .clip(shape)
            .then(bgModifier)
            .border(1.2.dp, borderBrush, shape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                onClick = onClick
            )
            .padding(horizontal = 13.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = if (isHighlighted) palette.textPrimary else palette.onButtonInactive,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun VisualizerPane(
    beatsPerMeasure: Int,
    isPlaying: Boolean,
    beatStateProvider: () -> BeatFrameState?,
    onPlayPauseClick: () -> Unit,
    themePalette: MetronomeThemePalette,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val available = minOf(maxWidth, maxHeight)
        val visualSize = (available * 0.94f).coerceAtLeast(140.dp)

        CircularVisualizer(
            beatsPerMeasure = beatsPerMeasure,
            isPlaying = isPlaying,
            beatStateProvider = beatStateProvider,
            themePalette = themePalette,
            onCenterDomeClick = onPlayPauseClick,
            modifier = Modifier.size(visualSize)
        )
    }
}

@Composable
private fun ResetPillButton(
    strings: AppStrings,
    palette: MetronomeThemePalette,
    onResetClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(50)
    val surfaceModifier = if (palette.usePastelNeonStyle) {
        Modifier
            .shadow(4.dp, shape, ambientColor = palette.cardBorder.copy(alpha = 0.5f))
            .clip(shape)
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.65f),
                        palette.resetBg.copy(alpha = 0.85f)
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.90f), palette.resetBorder)
                ),
                shape = shape
            )
    } else {
        Modifier
            .clip(shape)
            .background(palette.resetBg)
            .border(
                BorderStroke(1.dp, palette.resetBorder),
                shape
            )
    }

    Row(
        modifier = modifier
            .pressFeel(interactionSource, pressedScale = 0.88f, pressedTranslationY = 1.5.dp)
            .height(26.dp)
            .then(surfaceModifier)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                onClick = onResetClick
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = AppIcons.ResetRefresh,
            contentDescription = strings.resetButtonDesc,
            tint = palette.resetIcon,
            modifier = Modifier.size(13.dp)
        )
        Text(
            text = strings.resetButtonLabel,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.resetText,
            maxLines = 1,
            softWrap = false
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BpmControlCard(
    bpm: Int,
    strings: AppStrings,
    palette: MetronomeThemePalette,
    onBpmChange: (Int) -> Unit
) {
    val minusInteraction = remember { MutableInteractionSource() }
    val plusInteraction = remember { MutableInteractionSource() }

    ThemedGlassCard(
        palette = palette,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "BPM",
                fontSize = 13.sp,
                color = palette.textSecondary
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                IconButton(
                    onClick = { onBpmChange(bpm - 1) },
                    interactionSource = minusInteraction,
                    modifier = Modifier
                        .size(40.dp)
                        .pressFeel(minusInteraction, pressedScale = 0.85f, pressedTranslationY = 1.dp)
                ) {
                    Icon(
                        Icons.Default.Remove,
                        contentDescription = strings.bpmDecreaseDesc,
                        tint = palette.textPrimary
                    )
                }

                Text(
                    text = bpm.toString(),
                    fontSize = 44.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (palette.usePastelNeonStyle) palette.textPrimary else palette.accent,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )

                IconButton(
                    onClick = { onBpmChange(bpm + 1) },
                    interactionSource = plusInteraction,
                    modifier = Modifier
                        .size(40.dp)
                        .pressFeel(plusInteraction, pressedScale = 0.85f, pressedTranslationY = 1.dp)
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = strings.bpmIncreaseDesc,
                        tint = palette.textPrimary
                    )
                }
            }

            if (palette.usePastelNeonStyle) {
                Slider(
                    value = bpm.toFloat(),
                    onValueChange = { onBpmChange(it.roundToInt()) },
                    valueRange = 40f..440f,
                    thumb = {
                        Box(
                            modifier = Modifier
                                .drawBehind {
                                    val s2 = 5.dp.toPx()
                                    val s1 = 2.5.dp.toPx()
                                    drawRoundRect(
                                        color = palette.neonGlow.copy(alpha = 0.22f),
                                        topLeft = Offset(-s2, -s2),
                                        size = Size(size.width + s2 * 2, size.height + s2 * 2),
                                        cornerRadius = CornerRadius(12.dp.toPx())
                                    )
                                    drawRoundRect(
                                        color = palette.neonGlow.copy(alpha = 0.45f),
                                        topLeft = Offset(-s1, -s1),
                                        size = Size(size.width + s1 * 2, size.height + s1 * 2),
                                        cornerRadius = CornerRadius(9.5.dp.toPx())
                                    )
                                }
                                .size(width = 14.dp, height = 28.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(palette.neonGlowLight, palette.neonGlow)
                                    )
                                )
                                .border(1.5.dp, Color.White, RoundedCornerShape(7.dp))
                        )
                    },
                    track = { sliderState ->
                        val fraction = ((sliderState.value - sliderState.valueRange.start) /
                            (sliderState.valueRange.endInclusive - sliderState.valueRange.start))
                            .coerceIn(0f, 1f)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(palette.sliderInactiveTrack.copy(alpha = 0.55f))
                                .border(
                                    1.dp,
                                    palette.cardBorder.copy(alpha = 0.65f),
                                    RoundedCornerShape(5.dp)
                                )
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(palette.neonGlow, palette.neonGlowLight)
                                        )
                                    )
                                    .border(
                                        0.8.dp,
                                        Color.White.copy(alpha = 0.85f),
                                        RoundedCornerShape(5.dp)
                                    )
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                )
            } else {
                Slider(
                    value = bpm.toFloat(),
                    onValueChange = { onBpmChange(it.roundToInt()) },
                    valueRange = 40f..440f,
                    colors = SliderDefaults.colors(
                        thumbColor = palette.accent,
                        activeTrackColor = palette.accent,
                        inactiveTrackColor = palette.sliderInactiveTrack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = "40", color = palette.textSecondary, fontSize = 11.sp)
                Text(text = "440", color = palette.textSecondary, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun BottomPlaybackControls(
    isPlaying: Boolean,
    currentSoundSet: String,
    strings: AppStrings,
    palette: MetronomeThemePalette,
    onPlayPauseClick: () -> Unit,
    onSoundSetNext: () -> Unit,
    onSoundSetLongClick: () -> Unit,
    onSettingsClick: () -> Unit
) {
    val soundInteraction = remember { MutableInteractionSource() }
    val playInteraction = remember { MutableInteractionSource() }
    val settingsInteraction = remember { MutableInteractionSource() }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (palette.usePastelNeonStyle) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .pressFeel(soundInteraction, pressedScale = 0.88f, pressedTranslationY = 2.dp)
                        .drawBehind {
                            val outerRadius = size.minDimension / 2f + 10.dp.toPx()
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        palette.neonGlow.copy(alpha = 0.55f),
                                        palette.neonGlow.copy(alpha = 0.22f),
                                        Color.Transparent
                                    ),
                                    center = center,
                                    radius = outerRadius
                                ),
                                radius = outerRadius
                            )
                        }
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.72f),
                                    palette.controlButtonBg.copy(alpha = 0.82f)
                                )
                            )
                        )
                        .border(
                            width = 2.dp,
                            brush = Brush.verticalGradient(
                                colors = listOf(Color.White, palette.neonGlowLight)
                            ),
                            shape = CircleShape
                        )
                        .combinedClickable(
                            interactionSource = soundInteraction,
                            indication = ripple(bounded = true),
                            onClick = onSoundSetNext,
                            onLongClick = onSoundSetLongClick
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = strings.changeSoundDesc,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = currentSoundSet,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.textPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }

            val playShape = RoundedCornerShape(18.dp)
            Box(
                modifier = Modifier
                    .pressFeel(playInteraction, pressedScale = 0.90f, pressedTranslationY = 2.5.dp)
                    .drawBehind {
                        val s3 = (if (isPlaying) 12.dp else 9.dp).toPx()
                        val s2 = (if (isPlaying) 7.dp else 5.dp).toPx()
                        val s1 = (if (isPlaying) 3.5.dp else 2.5.dp).toPx()
                        drawRoundRect(
                            color = palette.neonGlow.copy(alpha = if (isPlaying) 0.16f else 0.12f),
                            topLeft = Offset(-s3, -s3),
                            size = Size(size.width + s3 * 2, size.height + s3 * 2),
                            cornerRadius = CornerRadius(28.dp.toPx())
                        )
                        drawRoundRect(
                            color = palette.neonGlow.copy(alpha = if (isPlaying) 0.30f else 0.24f),
                            topLeft = Offset(-s2, -s2),
                            size = Size(size.width + s2 * 2, size.height + s2 * 2),
                            cornerRadius = CornerRadius(24.dp.toPx())
                        )
                        drawRoundRect(
                            color = palette.neonGlow.copy(alpha = if (isPlaying) 0.50f else 0.42f),
                            topLeft = Offset(-s1, -s1),
                            size = Size(size.width + s1 * 2, size.height + s1 * 2),
                            cornerRadius = CornerRadius(20.dp.toPx())
                        )
                    }
                    .size(70.dp)
                    .clip(playShape)
                    .background(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                palette.neonGlowLight,
                                palette.neonButtonTop,
                                palette.neonButtonBottom
                            )
                        )
                    )
                    .border(
                        width = 1.6.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(Color.White.copy(alpha = 0.95f), palette.neonGlowLight)
                        ),
                        shape = playShape
                    )
                    .clickable(
                        interactionSource = playInteraction,
                        indication = ripple(bounded = true),
                        onClick = onPlayPauseClick
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) strings.pauseDesc else strings.playDesc,
                    tint = Color.White,
                    modifier = Modifier.size(38.dp)
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .pressFeel(settingsInteraction, pressedScale = 0.88f, pressedTranslationY = 2.dp)
                        .drawBehind {
                            val outerRadius = size.minDimension / 2f + 10.dp.toPx()
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        palette.neonGlow.copy(alpha = 0.55f),
                                        palette.neonGlow.copy(alpha = 0.22f),
                                        Color.Transparent
                                    ),
                                    center = center,
                                    radius = outerRadius
                                ),
                                radius = outerRadius
                            )
                        }
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.70f),
                                    palette.controlButtonBg.copy(alpha = 0.78f)
                                )
                            )
                        )
                        .border(
                            width = 2.dp,
                            brush = Brush.verticalGradient(
                                colors = listOf(Color.White, palette.neonGlowLight)
                            ),
                            shape = CircleShape
                        )
                        .clickable(
                            interactionSource = settingsInteraction,
                            indication = ripple(bounded = true),
                            onClick = onSettingsClick
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = strings.settingsLabel,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = strings.settingsLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.textPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .pressFeel(soundInteraction, pressedScale = 0.88f, pressedTranslationY = 2.dp)
                        .size(56.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(palette.controlButtonBg)
                        .border(1.dp, palette.cardBorder, RoundedCornerShape(28.dp))
                        .combinedClickable(
                            interactionSource = soundInteraction,
                            indication = ripple(bounded = true),
                            onClick = onSoundSetNext,
                            onLongClick = onSoundSetLongClick
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = strings.changeSoundDesc,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = currentSoundSet,
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }

            FloatingActionButton(
                onClick = onPlayPauseClick,
                interactionSource = playInteraction,
                containerColor = if (isPlaying) palette.accent else palette.controlButtonBg,
                contentColor = if (isPlaying) palette.onAccent else palette.textPrimary,
                modifier = Modifier
                    .pressFeel(playInteraction, pressedScale = 0.90f, pressedTranslationY = 2.5.dp)
                    .size(72.dp)
            ) {
                Icon(
                    if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) strings.pauseDesc else strings.playDesc,
                    modifier = Modifier.size(36.dp)
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .pressFeel(settingsInteraction, pressedScale = 0.88f, pressedTranslationY = 2.dp)
                        .size(56.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(palette.controlButtonBg)
                        .border(1.dp, palette.cardBorder, RoundedCornerShape(28.dp))
                        .clickable(
                            interactionSource = settingsInteraction,
                            indication = ripple(bounded = true),
                            onClick = onSettingsClick
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = strings.settingsLabel,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = strings.settingsLabel,
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun SoundSetPickerDialog(
    currentName: String,
    names: List<String>,
    strings: AppStrings,
    palette: MetronomeThemePalette,
    onSelectIndex: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val safeNames = remember(names, currentName) { if (names.isNotEmpty()) names else listOf(currentName) }
    val initialIndex = remember(currentName, safeNames) {
        safeNames.indexOf(currentName).takeIf { it >= 0 } ?: 0
    }
    var selectedIndex by remember { mutableIntStateOf(initialIndex) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.cardBackground,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        title = { Text(strings.selectSoundSetTitle, color = palette.textPrimary) },
        text = {
            AndroidView(
                factory = { context ->
                    val dialogTheme = if (palette.isLight) {
                        android.R.style.Theme_Material_Light_Dialog
                    } else {
                        android.R.style.Theme_Material_Dialog
                    }
                    val themedContext = android.view.ContextThemeWrapper(context, dialogTheme)
                    android.widget.NumberPicker(themedContext).apply {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                            textColor = palette.textPrimary.toArgb()
                        }
                        minValue = 0
                        maxValue = safeNames.lastIndex
                        displayedValues = safeNames.toTypedArray()
                        wrapSelectorWheel = true
                        value = selectedIndex.coerceIn(0, safeNames.lastIndex)
                        setOnValueChangedListener { _, _, newVal ->
                            selectedIndex = newVal
                        }
                    }
                },
                update = { picker ->
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        picker.textColor = palette.textPrimary.toArgb()
                    }
                    picker.minValue = 0
                    picker.maxValue = safeNames.lastIndex
                    picker.displayedValues = safeNames.toTypedArray()
                    picker.value = selectedIndex.coerceIn(0, safeNames.lastIndex)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
            )
        },
        confirmButton = {
            TextButton(onClick = { onSelectIndex(selectedIndex) }) {
                Text(strings.confirmButton, color = palette.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.closeButton, color = palette.textSecondary)
            }
        }
    )
}

@Preview(
    name = "Metronome Main (Gold Theme)",
    device = "spec:width=360dp,height=780dp,dpi=440",
    showSystemUi = true
)
@Composable
private fun MetronomeScreenGoldPreview() {
    FixedFontScale {
        MaterialTheme {
            MetronomeScreen(
                state = MetronomeState(
                    isPlaying = false,
                    bpm = 120,
                    beatsPerMeasure = 4,
                    beatUnit = 4,
                    isVibrationMode = false,
                    keepScreenOn = false
                ),
                strings = KoreanAppStrings,
                colorTheme = AppColorTheme.GOLD,
                beatStateProvider = { null },
                onPlayPauseClick = {},
                onBpmChange = {},
                onBeatsChange = {},
                onBeatUnitChange = {},
                onSoundSetNext = {},
                onSoundSetSelect = {},
                soundSetNames = listOf("set0", "set1"),
                currentSoundSet = "set0",
                onSettingsClick = {},
                onVibrationToggle = {},
                onKeepScreenToggle = {}
            )
        }
    }
}

@Preview(
    name = "Metronome Main (Mint Theme)",
    device = "spec:width=360dp,height=780dp,dpi=440",
    showSystemUi = true
)
@Composable
private fun MetronomeScreenMintPreview() {
    FixedFontScale {
        MaterialTheme {
            MetronomeScreen(
                state = MetronomeState(
                    isPlaying = false,
                    bpm = 120,
                    beatsPerMeasure = 4,
                    beatUnit = 4,
                    isVibrationMode = false,
                    keepScreenOn = false
                ),
                strings = KoreanAppStrings,
                colorTheme = AppColorTheme.MINT_SAGE,
                beatStateProvider = { null },
                onPlayPauseClick = {},
                onBpmChange = {},
                onBeatsChange = {},
                onBeatUnitChange = {},
                onSoundSetNext = {},
                onSoundSetSelect = {},
                soundSetNames = listOf("set0", "set1"),
                currentSoundSet = "set0",
                onSettingsClick = {},
                onVibrationToggle = {},
                onKeepScreenToggle = {}
            )
        }
    }
}
