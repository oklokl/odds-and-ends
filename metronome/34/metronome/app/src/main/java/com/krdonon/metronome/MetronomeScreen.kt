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
                        containerColor = palette.topBarBackground,
                        titleContentColor = palette.textPrimary
                    )
                )
                HorizontalDivider(color = palette.cardBorder.copy(alpha = 0.6f), thickness = 1.dp)
            }
        },
        containerColor = palette.background
    ) { paddingValues ->
        BoxWithConstraints(
            modifier = modifier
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

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = palette.cardBackground),
        border = BorderStroke(1.dp, palette.cardBorder)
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

    Row(
        modifier = modifier
            .pressFeel(interactionSource, pressedScale = 0.88f, pressedTranslationY = 1.5.dp)
            .height(26.dp)
            .clip(RoundedCornerShape(50))
            .background(palette.resetBg)
            .border(
                BorderStroke(1.dp, palette.resetBorder),
                RoundedCornerShape(50)
            )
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

@Composable
private fun BpmControlCard(
    bpm: Int,
    strings: AppStrings,
    palette: MetronomeThemePalette,
    onBpmChange: (Int) -> Unit
) {
    val minusInteraction = remember { MutableInteractionSource() }
    val plusInteraction = remember { MutableInteractionSource() }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = palette.cardBackground),
        border = BorderStroke(1.dp, palette.cardBorder)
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
                    color = palette.accent,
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
