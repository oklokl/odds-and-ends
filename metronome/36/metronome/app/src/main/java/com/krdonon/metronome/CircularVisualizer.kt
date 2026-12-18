package com.krdonon.metronome

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas as AndroidCanvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale as drawScopeScale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.isActive
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun computeCoreOuterRadiusPx(minDimPx: Float, beatsPerMeasure: Int): Float {
    val beats = beatsPerMeasure.coerceIn(1, 16)
    val scale = (minDimPx / 360f).coerceIn(0.5f, 2.5f)
    val rawRadius = minDimPx / 2f
    val capsuleHeight = when {
        beats > 12 -> 22f * scale
        beats > 8 -> 26f * scale
        beats > 4 -> 30f * scale
        else -> 36f * scale
    }
    val numberRadius = rawRadius - (14f * scale)
    val capsuleOuterTip = numberRadius - (14f * scale)
    val capsuleCenterRadius = capsuleOuterTip - (capsuleHeight / 2f)
    val tickOuterRadius = capsuleCenterRadius - (capsuleHeight / 2f) - (8f * scale)
    val tickInnerRadius = tickOuterRadius - (9f * scale)
    return tickInnerRadius - (14f * scale)
}

/**
 * 사이버펑크 SF 오디오 인터페이스 스타일(기본) 및 3D 파스텔-네온 글로우 스타일(9개 테마)의
 * 고급 메트로놈 다이얼 비주얼라이저.
 * - 가변 박자 수(beatsPerMeasure)에 맞춰 외곽 숫자 라벨(1..N)과 캡슐 인디케이터 정밀 정렬
 * - AudioTrack 하드웨어 타임스탬프 기반 60/120 FPS VSync 동기화 (오디오-애니메이션 무드리프트)
 * - Compose 재구성 없이 Canvas Draw 단계에서만 상태를 읽어 부드러운 어택/잔광 및 스윕 궤적 표현
 * - 중앙 둥근 돔(coreOuterRadius) 내부 터치에만 반응하는 정밀 탭 영역 지원
 */
@Composable
fun CircularVisualizer(
    beatsPerMeasure: Int,
    isPlaying: Boolean,
    beatStateProvider: () -> BeatFrameState?,
    modifier: Modifier = Modifier,
    themePalette: MetronomeThemePalette = CyberDarkPalette,
    onCenterDomeClick: (() -> Unit)? = null
) {
    val currentProvider by rememberUpdatedState(beatStateProvider)
    val currentOnCenterDomeClick by rememberUpdatedState(onCenterDomeClick)
    var isDomePressed by remember { mutableStateOf(false) }

    val domePressScale by animateFloatAsState(
        targetValue = if (isDomePressed) 0.93f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh
        ),
        label = "domePressScale"
    )

    val frameState = remember(isPlaying, beatsPerMeasure) {
        mutableStateOf(
            beatStateProvider() ?: BeatFrameState(
                isPlaying = isPlaying,
                beatsPerMeasure = beatsPerMeasure
            )
        )
    }

    LaunchedEffect(isPlaying, beatsPerMeasure) {
        if (!isPlaying) {
            frameState.value = BeatFrameState(
                isPlaying = false,
                beatsPerMeasure = beatsPerMeasure,
                currentBeat = 0,
                beatProgress = 0f,
                measureProgress = 0f
            )
            return@LaunchedEffect
        }

        while (isActive) {
            withFrameNanos {
                val snapshot = currentProvider()
                if (snapshot != null) {
                    frameState.value = snapshot
                }
            }
        }
    }

    val textPaint = remember {
        Paint().apply {
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
    }

    val touchModifier = if (onCenterDomeClick != null) {
        Modifier.pointerInput(beatsPerMeasure) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val minDim = min(size.width.toFloat(), size.height.toFloat())
                val center = Offset(size.width / 2f, size.height / 2f)
                val hitRadius = computeCoreOuterRadiusPx(minDim, beatsPerMeasure)
                val dist = hypot(down.position.x - center.x, down.position.y - center.y)

                if (dist <= hitRadius) {
                    isDomePressed = true
                    down.consume()
                    val up = waitForUpOrCancellation()
                    isDomePressed = false
                    if (up != null) {
                        val upDist = hypot(up.position.x - center.x, up.position.y - center.y)
                        if (upDist <= hitRadius * 1.1f) {
                            up.consume()
                            currentOnCenterDomeClick?.invoke()
                        }
                    }
                }
            }
        }
    } else {
        Modifier
    }

    if (themePalette.usePastelNeonStyle) {
        PastelNeonVisualizerCanvas(
            beatsPerMeasure = beatsPerMeasure,
            isPlaying = isPlaying,
            frameState = frameState,
            domePressScale = domePressScale,
            themePalette = themePalette,
            textPaint = textPaint,
            modifier = modifier
                .aspectRatio(1f)
                .then(touchModifier)
        )
        return
    }

    // -------------------------------------------------------------------
    // 기본 테마 (CyberDark) — 기존 렌더링 코드 100% 그대로 유지
    // -------------------------------------------------------------------
    Canvas(
        modifier = modifier
            .aspectRatio(1f)
            .graphicsLayer { clip = true }
            .then(touchModifier)
    ) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val minDim = min(size.width, size.height)
        if (minDim <= 0f) return@Canvas

        val visual = frameState.value
        val beats = (if (isPlaying && visual.isPlaying) visual.beatsPerMeasure else beatsPerMeasure)
            .coerceIn(1, 16)
        val activePlaying = isPlaying && visual.isPlaying && !visual.isPreStart
        val displayBeat = visual.currentBeat.coerceIn(0, beats - 1)
        val beatProgress = visual.beatProgress.coerceIn(0f, 1f)
        val measureProgress = visual.measureProgress.coerceIn(0f, 1f)
        val beatImpact = if (activePlaying) (1f - beatProgress).pow(2.2f) else 0f

        val scale = (minDim / 360f).coerceIn(0.5f, 2.5f)
        val rawRadius = minDim / 2f
        val anglePerBeat = 360f / beats

        val capsuleWidth = when {
            beats > 12 -> 9f * scale
            beats > 8 -> 12f * scale
            beats > 4 -> 14f * scale
            else -> 17f * scale
        }
        val capsuleHeight = when {
            beats > 12 -> 22f * scale
            beats > 8 -> 26f * scale
            beats > 4 -> 30f * scale
            else -> 36f * scale
        }
        val numTextSize = when {
            beats > 12 -> 11f * scale
            beats > 8 -> 13f * scale
            beats > 4 -> 15f * scale
            else -> 18f * scale
        }

        val numberRadius = rawRadius - (14f * scale)
        val capsuleOuterTip = numberRadius - (14f * scale)
        val capsuleCenterRadius = capsuleOuterTip - (capsuleHeight / 2f)
        val outerTrackRadius = capsuleCenterRadius
        val tickOuterRadius = capsuleCenterRadius - (capsuleHeight / 2f) - (8f * scale)
        val tickInnerRadius = tickOuterRadius - (9f * scale)
        val coreOuterRadius = tickInnerRadius - (14f * scale)
        val coreDomeRadius = coreOuterRadius - (3f * scale)

        // 1. 외곽 베이스 다이얼 트랙 & 은은한 배경 링
        drawCircle(
            color = themePalette.dialTrackOuter,
            radius = outerTrackRadius + (capsuleHeight * 0.4f),
            center = center,
            style = Stroke(width = 1.5f * scale)
        )
        drawCircle(
            color = themePalette.dialTrackInner,
            radius = outerTrackRadius,
            center = center,
            style = Stroke(width = 2f * scale)
        )

        // 2. 테마 액센트 원호 궤적 & 실시간 마디 스윕 인디케이터
        drawCircle(
            color = themePalette.dialAccent.copy(alpha = 0.08f),
            radius = outerTrackRadius,
            center = center,
            style = Stroke(width = 10f * scale)
        )
        drawCircle(
            color = themePalette.dialAccent.copy(alpha = 0.30f),
            radius = outerTrackRadius,
            center = center,
            style = Stroke(width = 2f * scale)
        )

        if (activePlaying) {
            val sweepHeadDeg = -90f + measureProgress * 360f
            val tailSpan = (anglePerBeat * 0.75f).coerceIn(18f, 52f)
            val trackTopLeft = Offset(center.x - outerTrackRadius, center.y - outerTrackRadius)
            val trackSize = Size(outerTrackRadius * 2f, outerTrackRadius * 2f)
            val sweepColor = if (displayBeat == 0) {
                lerp(themePalette.dialAccent, themePalette.dialStrongBeat, 0.65f * beatImpact)
            } else {
                themePalette.dialAccent
            }

            drawArc(
                color = sweepColor.copy(alpha = 0.18f),
                startAngle = sweepHeadDeg - tailSpan,
                sweepAngle = tailSpan,
                useCenter = false,
                topLeft = trackTopLeft,
                size = trackSize,
                style = Stroke(width = 8f * scale, cap = StrokeCap.Round)
            )
            drawArc(
                color = sweepColor.copy(alpha = 0.65f),
                startAngle = sweepHeadDeg - (tailSpan * 0.55f),
                sweepAngle = tailSpan * 0.55f,
                useCenter = false,
                topLeft = trackTopLeft,
                size = trackSize,
                style = Stroke(width = 2.8f * scale, cap = StrokeCap.Round)
            )

            val headRad = Math.toRadians(sweepHeadDeg.toDouble())
            val headPos = Offset(
                center.x + outerTrackRadius * cos(headRad).toFloat(),
                center.y + outerTrackRadius * sin(headRad).toFloat()
            )
            drawCircle(
                color = sweepColor.copy(alpha = 0.45f),
                radius = 5.5f * scale,
                center = headPos
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.9f),
                radius = 2.2f * scale,
                center = headPos
            )
        }

        // 3. 정밀 계측기 눈금
        val totalTicks = 60
        for (t in 0 until totalTicks) {
            val tickAngleDeg = t * (360f / totalTicks)
            val isMajor = (t % 5 == 0)
            val tInner = if (isMajor) tickInnerRadius - (3f * scale) else tickInnerRadius
            val tColor = if (isMajor) themePalette.dialTickMajor else themePalette.dialTickMinor
            val tWidth = if (isMajor) 2f * scale else 1.2f * scale

            val rad = Math.toRadians(tickAngleDeg.toDouble())
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()

            drawLine(
                color = tColor,
                start = Offset(center.x + tickOuterRadius * cosA, center.y + tickOuterRadius * sinA),
                end = Offset(center.x + tInner * cosA, center.y + tInner * sinA),
                strokeWidth = tWidth,
                cap = StrokeCap.Round
            )
        }

        drawCircle(
            color = themePalette.dialTickInnerRing,
            radius = tickInnerRadius - (5f * scale),
            center = center,
            style = Stroke(width = 1.5f * scale)
        )

        // 4. 박자 인디케이터 & 외곽 번호
        textPaint.textSize = numTextSize
        val inactiveNumberColor = themePalette.dialNumberInactive

        for (i in 0 until beats) {
            val numberAngleDeg = -90f + i * anglePerBeat
            val pillRotationDeg = i * anglePerBeat
            val isCurrent = activePlaying && (i == displayBeat)

            val radAngle = Math.toRadians(numberAngleDeg.toDouble())
            val numX = center.x + numberRadius * cos(radAngle).toFloat()
            val numY = center.y + numberRadius * sin(radAngle).toFloat()

            textPaint.color = if (isCurrent) {
                val targetColor = if (i == 0) themePalette.dialStrongBeat else themePalette.dialAccent
                lerp(inactiveNumberColor, targetColor, 0.45f + 0.55f * beatImpact).toArgb()
            } else {
                inactiveNumberColor.toArgb()
            }

            val fontMetrics = textPaint.fontMetrics
            val baselineOffset = (fontMetrics.descent + fontMetrics.ascent) / 2f
            drawContext.canvas.nativeCanvas.drawText(
                (i + 1).toString(),
                numX,
                numY - baselineOffset,
                textPaint
            )

            rotate(pillRotationDeg, pivot = center) {
                val pulseExpand = if (isCurrent) 1.5f * scale * beatImpact else 0f
                val w = capsuleWidth + pulseExpand
                val h = capsuleHeight + pulseExpand
                val pillLeft = center.x - (w / 2f)
                val pillTop = center.y - capsuleCenterRadius - (h / 2f)
                val pillCorner = CornerRadius(w / 2f, w / 2f)

                if (isCurrent) {
                    val isStrong = (i == 0)
                    val glowColor = if (isStrong) themePalette.dialStrongBeat else themePalette.dialAccent
                    val coreColor = if (isStrong) themePalette.dialStrongBeatLight else themePalette.dialAccentLight

                    val outerGlowAlpha = 0.14f + 0.28f * beatImpact
                    val innerGlowAlpha = 0.28f + 0.45f * beatImpact
                    drawRoundRect(
                        color = glowColor.copy(alpha = outerGlowAlpha),
                        topLeft = Offset(pillLeft - 8f * scale, pillTop - 8f * scale),
                        size = Size(w + 16f * scale, h + 16f * scale),
                        cornerRadius = CornerRadius((w + 16f * scale) / 2f)
                    )
                    drawRoundRect(
                        color = glowColor.copy(alpha = innerGlowAlpha),
                        topLeft = Offset(pillLeft - 3f * scale, pillTop - 3f * scale),
                        size = Size(w + 6f * scale, h + 6f * scale),
                        cornerRadius = CornerRadius((w + 6f * scale) / 2f)
                    )

                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(coreColor, glowColor),
                            startY = pillTop,
                            endY = pillTop + h
                        ),
                        topLeft = Offset(pillLeft, pillTop),
                        size = Size(w, h),
                        cornerRadius = pillCorner
                    )

                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.55f + 0.35f * beatImpact),
                        topLeft = Offset(pillLeft + 1.5f * scale, pillTop + 1.5f * scale),
                        size = Size(w - 3f * scale, h * 0.4f),
                        cornerRadius = CornerRadius((w - 3f * scale) / 2f)
                    )
                } else {
                    drawRoundRect(
                        color = Color.Black.copy(alpha = 0.32f),
                        topLeft = Offset(pillLeft + 1f * scale, pillTop + 2f * scale),
                        size = Size(w, h),
                        cornerRadius = pillCorner
                    )

                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                themePalette.dialPillInactiveTop,
                                themePalette.dialPillInactiveBottom
                            ),
                            startY = pillTop,
                            endY = pillTop + h
                        ),
                        topLeft = Offset(pillLeft, pillTop),
                        size = Size(w, h),
                        cornerRadius = pillCorner
                    )

                    drawRoundRect(
                        color = themePalette.dialPillInactiveBorder,
                        topLeft = Offset(pillLeft, pillTop),
                        size = Size(w, h),
                        cornerRadius = pillCorner,
                        style = Stroke(width = 1f * scale)
                    )

                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.35f),
                        topLeft = Offset(pillLeft + 1.5f * scale, pillTop + 1.5f * scale),
                        size = Size(w - 3f * scale, h * 0.35f),
                        cornerRadius = CornerRadius((w - 3f * scale) / 2f)
                    )
                }
            }
        }

        // 5 & 6. 중앙 3D 메탈릭 볼록 돔 + 재생/일시정지 기호
        drawScopeScale(scale = domePressScale, pivot = center) {
            val domeAccent = if (activePlaying && displayBeat == 0) {
                lerp(themePalette.dialAccent, themePalette.dialStrongBeat, 0.55f * beatImpact)
            } else {
                themePalette.dialAccent
            }

            drawCircle(
                color = domeAccent.copy(alpha = 0.14f + 0.24f * beatImpact),
                radius = coreOuterRadius + (5f + 2f * beatImpact) * scale,
                center = center,
                style = Stroke(width = (7f + 2f * beatImpact) * scale)
            )
            drawCircle(
                color = domeAccent.copy(alpha = 0.65f + 0.35f * beatImpact),
                radius = coreOuterRadius,
                center = center,
                style = Stroke(width = (2.5f + 1.0f * beatImpact) * scale)
            )

            val domeBrush = Brush.radialGradient(
                colors = listOf(
                    themePalette.dialDomeCenter,
                    themePalette.dialDomeMid,
                    themePalette.dialDomeEdge
                ),
                center = Offset(center.x - coreDomeRadius * 0.25f, center.y - coreDomeRadius * 0.30f),
                radius = coreDomeRadius * 1.35f
            )
            drawCircle(
                brush = domeBrush,
                radius = coreDomeRadius,
                center = center
            )

            drawCircle(
                color = domeAccent.copy(alpha = 0.28f + 0.25f * beatImpact),
                radius = coreDomeRadius - (2f * scale),
                center = center,
                style = Stroke(width = 1.2f * scale)
            )

            if (isPlaying) {
                val barW = 7f * scale
                val barH = 30f * scale
                val barGap = 12f * scale

                val b1X = center.x - (barGap / 2f) - (barW / 2f)
                val b2X = center.x + (barGap / 2f) + (barW / 2f)
                val barY1 = center.y - (barH / 2f)
                val barY2 = center.y + (barH / 2f)

                val glowColor = themePalette.dialCenterIcon.copy(alpha = 0.30f + 0.32f * beatImpact)
                drawLine(color = glowColor, start = Offset(b1X, barY1), end = Offset(b1X, barY2), strokeWidth = barW + 7f * scale, cap = StrokeCap.Round)
                drawLine(color = glowColor, start = Offset(b2X, barY1), end = Offset(b2X, barY2), strokeWidth = barW + 7f * scale, cap = StrokeCap.Round)

                val coreColor = themePalette.dialCenterIcon
                drawLine(color = coreColor, start = Offset(b1X, barY1), end = Offset(b1X, barY2), strokeWidth = barW, cap = StrokeCap.Round)
                drawLine(color = coreColor, start = Offset(b2X, barY1), end = Offset(b2X, barY2), strokeWidth = barW, cap = StrokeCap.Round)

                drawLine(color = Color.White.copy(alpha = 0.8f), start = Offset(b1X, barY1 + 3f * scale), end = Offset(b1X, barY2 - 3f * scale), strokeWidth = 2f * scale, cap = StrokeCap.Round)
                drawLine(color = Color.White.copy(alpha = 0.8f), start = Offset(b2X, barY1 + 3f * scale), end = Offset(b2X, barY2 - 3f * scale), strokeWidth = 2f * scale, cap = StrokeCap.Round)
            } else {
                val triSize = 26f * scale
                val triOffset = 3f * scale

                val p1 = Offset(center.x - triSize / 2f + triOffset, center.y - triSize / 2f)
                val p2 = Offset(center.x - triSize / 2f + triOffset, center.y + triSize / 2f)
                val p3 = Offset(center.x + triSize / 2f + triOffset, center.y)

                val playPath = Path().apply {
                    moveTo(p1.x, p1.y)
                    lineTo(p2.x, p2.y)
                    lineTo(p3.x, p3.y)
                    close()
                }

                drawPath(
                    path = playPath,
                    color = themePalette.dialCenterIcon.copy(alpha = 0.25f),
                    style = Stroke(width = 5f * scale, cap = StrokeCap.Round)
                )
                drawPath(
                    path = playPath,
                    brush = Brush.linearGradient(
                        colors = listOf(themePalette.dialCenterIconLight, themePalette.dialCenterIcon),
                        start = p1,
                        end = p3
                    )
                )
            }
        }
    }
}

/**
 * Software-bitmap cached Gaussian BlurMaskFilter neon dial + 3D convex luminous center dome.
 * Static blur layers render once per (size, beats, isPlaying, palette); live 60/120fps playback
 * draws only GPU sweep comets and radial beat pulses on top.
 */
@Composable
private fun PastelNeonVisualizerCanvas(
    beatsPerMeasure: Int,
    isPlaying: Boolean,
    frameState: androidx.compose.runtime.State<BeatFrameState>,
    domePressScale: Float,
    themePalette: MetronomeThemePalette,
    textPaint: Paint,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.drawWithCache {
            val wPx = size.width.roundToInt().coerceAtLeast(4)
            val hPx = size.height.roundToInt().coerceAtLeast(4)
            val minDim = min(size.width, size.height)
            val scale = (minDim / 360f).coerceIn(0.5f, 2.5f)
            val cx = wPx / 2f
            val cy = hPx / 2f
            val beats = beatsPerMeasure.coerceIn(1, 16)
            val anglePerBeat = 360f / beats

            val capsuleWidth = when {
                beats > 12 -> 9f * scale
                beats > 8 -> 12f * scale
                beats > 4 -> 14f * scale
                else -> 17f * scale
            }
            val capsuleHeight = when {
                beats > 12 -> 22f * scale
                beats > 8 -> 26f * scale
                beats > 4 -> 30f * scale
                else -> 36f * scale
            }
            val numTextSize = when {
                beats > 12 -> 11f * scale
                beats > 8 -> 13f * scale
                beats > 4 -> 15f * scale
                else -> 18f * scale
            }

            val rawRadius = minDim / 2f
            val numberRadius = rawRadius - (14f * scale)
            val capsuleOuterTip = numberRadius - (14f * scale)
            val capsuleCenterRadius = capsuleOuterTip - (capsuleHeight / 2f)
            val tickOuterRadius = capsuleCenterRadius - (capsuleHeight / 2f) - (8f * scale)
            val tickInnerRadius = tickOuterRadius - (9f * scale)
            val coreOuterRadius = tickInnerRadius - (14f * scale)
            val coreDomeRadius = coreOuterRadius - (3f * scale)

            val neonDeepArgb = themePalette.neonGlowDeep.toArgb()
            val neonMidArgb = themePalette.dialAccent.toArgb()
            val neonBrightArgb = themePalette.neonGlowLight.toArgb()

            // ---------------------------------------------------------
            // Cached Bitmap 1: Ambient Aura + Double Neon Rings + Ticks + Capsules
            // ---------------------------------------------------------
            val outerBmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
            val oc = AndroidCanvas(outerBmp)

            // Wide soft radial glow radiating over the silk pastel background
            val haloRadius = (rawRadius * 0.99f).coerceAtLeast(10f)
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, cy, haloRadius,
                    intArrayOf(
                        applyAlpha(neonDeepArgb, 0.34f),
                        applyAlpha(neonMidArgb, 0.24f),
                        applyAlpha(neonBrightArgb, 0.10f),
                        android.graphics.Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.56f, 0.80f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            oc.drawCircle(cx, cy, haloRadius, haloPaint)

            // Wide fused bloom behind double neon outer ring pair
            val bridgeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = applyAlpha(neonDeepArgb, 0.68f)
                strokeWidth = 22f * scale
                maskFilter = BlurMaskFilter(16f * scale, BlurMaskFilter.Blur.NORMAL)
            }
            oc.drawCircle(cx, cy, capsuleCenterRadius, bridgeGlowPaint)

            // Double concentric glowing neon tubes
            val ringOffset = 4.4f * scale
            drawGaussianNeonCircle(
                canvas = oc,
                cx = cx,
                cy = cy,
                radius = capsuleCenterRadius + ringOffset,
                scale = scale,
                neonDeep = neonDeepArgb,
                neonMid = neonMidArgb,
                outerBlurScale = 12f,
                midBlurScale = 5f,
                tubeWidthScale = 3.2f,
                coreWidthScale = 1.55f,
                bloomAlpha = 0.82f
            )
            drawGaussianNeonCircle(
                canvas = oc,
                cx = cx,
                cy = cy,
                radius = capsuleCenterRadius - ringOffset,
                scale = scale,
                neonDeep = neonDeepArgb,
                neonMid = neonMidArgb,
                outerBlurScale = 12f,
                midBlurScale = 5f,
                tubeWidthScale = 3.2f,
                coreWidthScale = 1.55f,
                bloomAlpha = 0.82f
            )

            // 60 incandescent glowing tick marks (bloom pass + crisp core pass)
            val tickGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeCap = Paint.Cap.ROUND
                color = applyAlpha(neonDeepArgb, 0.72f)
                maskFilter = BlurMaskFilter(3.8f * scale, BlurMaskFilter.Blur.NORMAL)
            }
            val tickCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeCap = Paint.Cap.ROUND
            }
            val totalTicks = 60
            for (t in 0 until totalTicks) {
                val angleDeg = t * (360f / totalTicks)
                val isMajor = (t % 5 == 0)
                val tInner = if (isMajor) tickInnerRadius - (3.5f * scale) else tickInnerRadius
                val rad = Math.toRadians(angleDeg.toDouble())
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                val x1 = cx + tickOuterRadius * cosA
                val y1 = cy + tickOuterRadius * sinA
                val x2 = cx + tInner * cosA
                val y2 = cy + tInner * sinA

                tickGlowPaint.strokeWidth = (if (isMajor) 4.4f else 2.8f) * scale
                oc.drawLine(x1, y1, x2, y2, tickGlowPaint)

                tickCorePaint.strokeWidth = (if (isMajor) 2.0f else 1.25f) * scale
                tickCorePaint.color = if (isMajor) {
                    android.graphics.Color.argb(245, 255, 255, 255)
                } else {
                    applyAlpha(themePalette.dialTickMinor.toArgb(), 0.92f)
                }
                oc.drawLine(x1, y1, x2, y2, tickCorePaint)
            }

            // Inner framing neon ring
            drawGaussianNeonCircle(
                canvas = oc,
                cx = cx,
                cy = cy,
                radius = tickInnerRadius - (5f * scale),
                scale = scale,
                neonDeep = neonDeepArgb,
                neonMid = neonMidArgb,
                outerBlurScale = 12f,
                midBlurScale = 5f,
                tubeWidthScale = 2.8f,
                coreWidthScale = 1.3f,
                bloomAlpha = 0.85f
            )

            // 3D glossy frosted beat pill capsules with Gaussian neon bloom + glowing orb
            for (i in 0 until beats) {
                val pillRotationDeg = i * anglePerBeat
                oc.save()
                oc.rotate(pillRotationDeg, cx, cy)
                val pillLeft = cx - capsuleWidth / 2f
                val pillTop = cy - capsuleCenterRadius - capsuleHeight / 2f
                val rect = RectF(pillLeft, pillTop, pillLeft + capsuleWidth, pillTop + capsuleHeight)
                val cr = capsuleWidth / 2f

                // Outer Gaussian neon glow
                val pGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = applyAlpha(neonDeepArgb, 0.58f)
                    maskFilter = BlurMaskFilter(7f * scale, BlurMaskFilter.Blur.NORMAL)
                }
                oc.drawRoundRect(rect, cr, cr, pGlow)

                // 3D frosted translucent pill body
                val pBody = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    shader = LinearGradient(
                        pillLeft, pillTop,
                        pillLeft + capsuleWidth, pillTop + capsuleHeight,
                        intArrayOf(
                            applyAlpha(themePalette.dialPillInactiveTop.toArgb(), 0.90f),
                            applyAlpha(neonMidArgb, 0.48f),
                            applyAlpha(themePalette.dialPillInactiveBottom.toArgb(), 0.78f)
                        ),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                oc.drawRoundRect(rect, cr, cr, pBody)

                // Vivid neon tube rim + hot white edge
                val pNeonRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 2.4f * scale
                    color = neonMidArgb
                }
                oc.drawRoundRect(rect, cr, cr, pNeonRim)

                val pWhiteRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.25f * scale
                    color = android.graphics.Color.argb(242, 255, 255, 255)
                }
                oc.drawRoundRect(rect, cr, cr, pWhiteRim)

                // Incandescent inner orb with real Gaussian glow
                val orbY = pillTop + capsuleWidth * 0.52f
                val orbGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = applyAlpha(neonBrightArgb, 0.90f)
                    maskFilter = BlurMaskFilter(4.5f * scale, BlurMaskFilter.Blur.NORMAL)
                }
                oc.drawCircle(cx, orbY, capsuleWidth * 0.30f, orbGlow)
                val orbCore = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = android.graphics.Color.WHITE
                }
                oc.drawCircle(cx, orbY, capsuleWidth * 0.21f, orbCore)

                oc.restore()
            }

            // ---------------------------------------------------------
            // Cached Bitmap 2: 3D Convex Luminous Center Dome + Play/Pause Glow
            // ---------------------------------------------------------
            val domeBmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
            val dc = AndroidCanvas(domeBmp)

            // Warm/vivid radial glow right inside & behind the center ring
            drawGaussianNeonCircle(
                canvas = dc,
                cx = cx,
                cy = cy,
                radius = coreOuterRadius,
                scale = scale,
                neonDeep = neonDeepArgb,
                neonMid = neonMidArgb,
                outerBlurScale = 18f,
                midBlurScale = 8f,
                tubeWidthScale = 4.4f,
                coreWidthScale = 1.85f,
                bloomAlpha = 0.95f
            )

            // Luminous 3D glass sphere gradient fill (clear, bright, high-chroma — never muddy!)
            val domeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx - coreDomeRadius * 0.18f,
                    cy - coreDomeRadius * 0.20f,
                    coreDomeRadius * 1.18f,
                    intArrayOf(
                        applyAlpha(themePalette.dialDomeCenter.toArgb(), 0.88f),
                        applyAlpha(themePalette.dialDomeMid.toArgb(), 0.92f),
                        applyAlpha(themePalette.dialDomeEdge.toArgb(), 0.88f),
                        applyAlpha(neonDeepArgb, 0.72f)
                    ),
                    floatArrayOf(0f, 0.56f, 0.86f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            dc.drawCircle(cx, cy, coreDomeRadius, domeFillPaint)

            // 3D convex upper glass specular crescent highlight
            val domeClip = AndroidPath().apply { addCircle(cx, cy, coreDomeRadius, AndroidPath.Direction.CW) }
            dc.save()
            dc.clipPath(domeClip)
            val upperSpecPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx - coreDomeRadius * 0.26f,
                    cy - coreDomeRadius * 0.54f,
                    coreDomeRadius * 0.68f,
                    intArrayOf(
                        android.graphics.Color.argb(120, 255, 255, 255),
                        applyAlpha(neonBrightArgb, 0.34f),
                        android.graphics.Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            dc.drawCircle(cx - coreDomeRadius * 0.20f, cy - coreDomeRadius * 0.45f, coreDomeRadius * 0.72f, upperSpecPaint)

            // Subtle 3D bottom bounce light
            val bouncePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 5f * scale
                color = applyAlpha(neonBrightArgb, 0.48f)
                maskFilter = BlurMaskFilter(5f * scale, BlurMaskFilter.Blur.NORMAL)
            }
            val innerBounceRect = RectF(
                cx - coreDomeRadius * 0.92f,
                cy - coreDomeRadius * 0.92f,
                cx + coreDomeRadius * 0.92f,
                cy + coreDomeRadius * 0.92f
            )
            dc.drawArc(innerBounceRect, 35f, 110f, false, bouncePaint)
            dc.restore()

            // Inner concentric glowing neon ring (matches 12:00 reference!)
            val innerCircleR = coreDomeRadius * 0.70f
            drawGaussianNeonCircle(
                canvas = dc,
                cx = cx,
                cy = cy,
                radius = innerCircleR,
                scale = scale,
                neonDeep = neonDeepArgb,
                neonMid = neonMidArgb,
                outerBlurScale = 12f,
                midBlurScale = 5f,
                tubeWidthScale = 2.6f,
                coreWidthScale = 1.25f,
                bloomAlpha = 0.90f
            )

            // Center Play Triangle / Pause Bars with true Gaussian BlurMaskFilter glow + 3D fill
            if (isPlaying) {
                val barW = 7.5f * scale
                val barH = 31f * scale
                val barGap = 13f * scale
                val b1X = cx - (barGap / 2f) - (barW / 2f)
                val b2X = cx + (barGap / 2f) + (barW / 2f)
                val y1 = cy - (barH / 2f)
                val y2 = cy + (barH / 2f)

                val pOuterGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    strokeCap = Paint.Cap.ROUND
                    strokeWidth = barW + 10f * scale
                    color = applyAlpha(neonDeepArgb, 0.85f)
                    maskFilter = BlurMaskFilter(11f * scale, BlurMaskFilter.Blur.NORMAL)
                }
                dc.drawLine(b1X, y1, b1X, y2, pOuterGlow)
                dc.drawLine(b2X, y1, b2X, y2, pOuterGlow)

                val pMidGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    strokeCap = Paint.Cap.ROUND
                    strokeWidth = barW + 4f * scale
                    color = applyAlpha(neonBrightArgb, 0.92f)
                    maskFilter = BlurMaskFilter(4f * scale, BlurMaskFilter.Blur.NORMAL)
                }
                dc.drawLine(b1X, y1, b1X, y2, pMidGlow)
                dc.drawLine(b2X, y1, b2X, y2, pMidGlow)

                val pCore = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    strokeCap = Paint.Cap.ROUND
                    strokeWidth = barW
                    color = android.graphics.Color.WHITE
                }
                dc.drawLine(b1X, y1, b1X, y2, pCore)
                dc.drawLine(b2X, y1, b2X, y2, pCore)
            } else {
                val triSize = 29f * scale
                val triOffset = 3.5f * scale
                val p1x = cx - triSize / 2f + triOffset
                val p1y = cy - triSize / 2f
                val p2x = p1x
                val p2y = cy + triSize / 2f
                val p3x = cx + triSize / 2f + triOffset
                val p3y = cy

                val triPath = AndroidPath().apply {
                    moveTo(p1x, p1y)
                    lineTo(p2x, p2y)
                    lineTo(p3x, p3y)
                    close()
                }

                // Wide outer amber/neon bloom
                val triOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeJoin = Paint.Join.ROUND
                    strokeWidth = 9f * scale
                    color = applyAlpha(neonDeepArgb, 0.88f)
                    maskFilter = BlurMaskFilter(12f * scale, BlurMaskFilter.Blur.NORMAL)
                }
                dc.drawPath(triPath, triOuter)

                val triMid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeJoin = Paint.Join.ROUND
                    strokeWidth = 5f * scale
                    color = applyAlpha(neonBrightArgb, 0.92f)
                    maskFilter = BlurMaskFilter(4.5f * scale, BlurMaskFilter.Blur.NORMAL)
                }
                dc.drawPath(triPath, triMid)

                val triFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    shader = LinearGradient(
                        p1x, p1y, p3x, p3y,
                        intArrayOf(
                            android.graphics.Color.WHITE,
                            themePalette.dialCenterIconLight.toArgb(),
                            applyAlpha(neonBrightArgb, 0.96f)
                        ),
                        floatArrayOf(0f, 0.65f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                dc.drawPath(triPath, triFill)

                val triEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeJoin = Paint.Join.ROUND
                    strokeWidth = 2.0f * scale
                    color = android.graphics.Color.WHITE
                }
                dc.drawPath(triPath, triEdge)
            }

            val outerImg = outerBmp.asImageBitmap()
            val domeImg = domeBmp.asImageBitmap()

            onDrawBehind {
                val center = Offset(size.width / 2f, size.height / 2f)
                val visual = frameState.value
                val liveBeats = (if (isPlaying && visual.isPlaying) visual.beatsPerMeasure else beatsPerMeasure)
                    .coerceIn(1, 16)
                val activePlaying = isPlaying && visual.isPlaying && !visual.isPreStart
                val displayBeat = visual.currentBeat.coerceIn(0, liveBeats - 1)
                val beatProgress = visual.beatProgress.coerceIn(0f, 1f)
                val measureProgress = visual.measureProgress.coerceIn(0f, 1f)
                val beatImpact = if (activePlaying) (1f - beatProgress).pow(2.2f) else 0f

                // 1. Static cached Gaussian neon outer dial
                drawImage(
                    image = outerImg,
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(wPx, hPx),
                    filterQuality = FilterQuality.Medium
                )

                // 2. Live sweep comet arc & soft radial head
                if (activePlaying) {
                    val sweepHeadDeg = -90f + measureProgress * 360f
                    val liveAnglePerBeat = 360f / liveBeats
                    val tailSpan = (liveAnglePerBeat * 0.78f).coerceIn(20f, 56f)
                    val trackTopLeft = Offset(center.x - capsuleCenterRadius, center.y - capsuleCenterRadius)
                    val trackSize = Size(capsuleCenterRadius * 2f, capsuleCenterRadius * 2f)
                    val sweepColor = if (displayBeat == 0) {
                        lerp(themePalette.dialAccent, themePalette.dialStrongBeat, 0.7f * beatImpact)
                    } else {
                        themePalette.dialAccent
                    }

                    drawArc(
                        color = sweepColor.copy(alpha = 0.38f),
                        startAngle = sweepHeadDeg - tailSpan,
                        sweepAngle = tailSpan,
                        useCenter = false,
                        topLeft = trackTopLeft,
                        size = trackSize,
                        style = Stroke(width = 12f * scale, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = Color.White.copy(alpha = 0.90f),
                        startAngle = sweepHeadDeg - tailSpan * 0.55f,
                        sweepAngle = tailSpan * 0.55f,
                        useCenter = false,
                        topLeft = trackTopLeft,
                        size = trackSize,
                        style = Stroke(width = 3.2f * scale, cap = StrokeCap.Round)
                    )

                    val headRad = Math.toRadians(sweepHeadDeg.toDouble())
                    val headPos = Offset(
                        center.x + capsuleCenterRadius * cos(headRad).toFloat(),
                        center.y + capsuleCenterRadius * sin(headRad).toFloat()
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White,
                                sweepColor.copy(alpha = 0.75f),
                                Color.Transparent
                            ),
                            center = headPos,
                            radius = 12f * scale
                        ),
                        radius = 12f * scale,
                        center = headPos
                    )
                }

                // 3. Outer beat numbers + active live capsule pulse
                textPaint.textSize = numTextSize
                val inactiveNumberColor = themePalette.dialNumberInactive
                for (i in 0 until liveBeats) {
                    val numberAngleDeg = -90f + i * (360f / liveBeats)
                    val isCurrent = activePlaying && (i == displayBeat)
                    val radAngle = Math.toRadians(numberAngleDeg.toDouble())
                    val numX = center.x + numberRadius * cos(radAngle).toFloat()
                    val numY = center.y + numberRadius * sin(radAngle).toFloat()

                    textPaint.color = if (isCurrent) {
                        val targetColor = if (i == 0) themePalette.strongBeat else themePalette.accent
                        lerp(inactiveNumberColor, targetColor, 0.55f + 0.45f * beatImpact).toArgb()
                    } else {
                        inactiveNumberColor.toArgb()
                    }

                    val fm = textPaint.fontMetrics
                    val baselineOffset = (fm.descent + fm.ascent) / 2f
                    drawContext.canvas.nativeCanvas.drawText((i + 1).toString(), numX, numY - baselineOffset, textPaint)

                    if (isCurrent) {
                        rotate(i * (360f / liveBeats), pivot = center) {
                            val isStrong = (i == 0)
                            val glowColor = if (isStrong) themePalette.dialStrongBeat else themePalette.dialAccent
                            val coreColor = if (isStrong) themePalette.dialStrongBeatLight else themePalette.dialAccentLight
                            val pulseExpand = 2.0f * scale * beatImpact
                            val w = capsuleWidth + pulseExpand
                            val h = capsuleHeight + pulseExpand
                            val pillLeft = center.x - w / 2f
                            val pillTop = center.y - capsuleCenterRadius - h / 2f
                            val orbCenter = Offset(center.x, pillTop + w * 0.55f)

                            // Soft radiant beat burst
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        glowColor.copy(alpha = 0.65f * beatImpact + 0.25f),
                                        glowColor.copy(alpha = 0.28f * beatImpact),
                                        Color.Transparent
                                    ),
                                    center = Offset(center.x, pillTop + h / 2f),
                                    radius = h * 1.15f
                                ),
                                radius = h * 1.15f,
                                center = Offset(center.x, pillTop + h / 2f)
                            )
                            drawRoundRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(coreColor, glowColor),
                                    startY = pillTop,
                                    endY = pillTop + h
                                ),
                                topLeft = Offset(pillLeft, pillTop),
                                size = Size(w, h),
                                cornerRadius = CornerRadius(w / 2f, w / 2f)
                            )
                            drawRoundRect(
                                color = Color.White.copy(alpha = 0.95f),
                                topLeft = Offset(pillLeft, pillTop),
                                size = Size(w, h),
                                cornerRadius = CornerRadius(w / 2f, w / 2f),
                                style = Stroke(width = 1.6f * scale)
                            )
                            drawCircle(
                                color = Color.White,
                                radius = w * 0.28f,
                                center = orbCenter
                            )
                        }
                    }
                }

                // 4. Center 3D luminous dome with physical press scale
                drawScopeScale(scale = domePressScale, pivot = center) {
                    if (activePlaying && beatImpact > 0.02f) {
                        val pulseColor = if (displayBeat == 0) themePalette.dialStrongBeat else themePalette.neonGlow
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    pulseColor.copy(alpha = 0.35f * beatImpact),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = coreOuterRadius + 24f * scale
                            ),
                            radius = coreOuterRadius + 24f * scale,
                            center = center
                        )
                    }
                    drawImage(
                        image = domeImg,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(wPx, hPx),
                        filterQuality = FilterQuality.Medium
                    )
                }
            }
        }
    )
}

@Preview(name = "Circular Visualizer Strong Beat")
@Composable
private fun CircularVisualizerStrongBeatPreview() {
    Box(
        modifier = Modifier
            .background(Color(0xFF0A0A0A))
            .padding(16.dp)
    ) {
        CircularVisualizer(
            beatsPerMeasure = 4,
            isPlaying = true,
            beatStateProvider = {
                BeatFrameState(
                    isPlaying = true,
                    beatsPerMeasure = 4,
                    currentBeat = 0,
                    beatProgress = 0.08f,
                    measureProgress = 0.02f
                )
            },
            modifier = Modifier.size(300.dp)
        )
    }
}

@Preview(name = "Circular Visualizer Gold Theme")
@Composable
private fun CircularVisualizerGoldPreview() {
    Box(
        modifier = Modifier
            .background(GoldPalette.background)
            .padding(16.dp)
    ) {
        CircularVisualizer(
            beatsPerMeasure = 4,
            isPlaying = false,
            themePalette = GoldPalette,
            beatStateProvider = { null },
            modifier = Modifier.size(300.dp)
        )
    }
}

@Preview(name = "Circular Visualizer Mint Theme")
@Composable
private fun CircularVisualizerMintPreview() {
    Box(
        modifier = Modifier
            .background(MintSagePalette.background)
            .padding(16.dp)
    ) {
        CircularVisualizer(
            beatsPerMeasure = 4,
            isPlaying = true,
            themePalette = MintSagePalette,
            beatStateProvider = {
                BeatFrameState(
                    isPlaying = true,
                    beatsPerMeasure = 4,
                    currentBeat = 1,
                    beatProgress = 0.15f,
                    measureProgress = 0.29f
                )
            },
            modifier = Modifier.size(300.dp)
        )
    }
}
