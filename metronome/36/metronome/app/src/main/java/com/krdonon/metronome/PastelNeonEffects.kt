package com.krdonon.metronome

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Software-backed Bitmap caching helpers so real Gaussian BlurMaskFilter neon blooms,
 * diagonal silk wave textures, and 3D glass card shadows render identically on API 26–37
 * and in Compose Preview, with zero per-frame blur cost during 60/120fps playback.
 */
internal fun createSilkySilkBackgroundBitmap(
    widthPx: Int,
    heightPx: Int,
    palette: MetronomeThemePalette
): Bitmap {
    // Half-resolution cached texture looks silky-smooth when bilinear-upscaled and cuts memory by 75%.
    val bmpW = (widthPx / 2).coerceIn(120, 720)
    val bmpH = (heightPx / 2).coerceIn(200, 1440)
    val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val wf = bmpW.toFloat()
    val hf = bmpH.toFloat()

    // 1. Base diagonal satin gradient
    val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 0f, wf, hf,
            intArrayOf(
                palette.backgroundGradientTop.toArgb(),
                palette.background.toArgb(),
                palette.backgroundGradientBottom.toArgb()
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(0f, 0f, wf, hf, basePaint)

    // 2. Diagonal silky satin folds (blurred ribbons sweeping bottom-left -> top-right)
    val blurPx = (max(wf, hf) * 0.048f).coerceAtLeast(12f)
    val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
    }

    fun drawRibbon(
        yLeftFrac: Float,
        yRightFrac: Float,
        thicknessFrac: Float,
        curveOffsetFrac: Float,
        color: Int
    ) {
        val t = hf * thicknessFrac
        val yL = hf * yLeftFrac
        val yR = hf * yRightFrac
        val cOff = hf * curveOffsetFrac
        val path = Path().apply {
            moveTo(-wf * 0.15f, yL - t * 0.5f)
            cubicTo(
                wf * 0.30f, yL - t * 0.5f + cOff,
                wf * 0.70f, yR - t * 0.5f - cOff * 0.6f,
                wf * 1.15f, yR - t * 0.5f
            )
            lineTo(wf * 1.15f, yR + t * 0.5f)
            cubicTo(
                wf * 0.70f, yR + t * 0.5f - cOff * 0.6f,
                wf * 0.30f, yL + t * 0.5f + cOff,
                -wf * 0.15f, yL + t * 0.5f
            )
            close()
        }
        wavePaint.color = color
        canvas.drawPath(path, wavePaint)
    }

    // Alternating deep satin troughs and luminous cream-sheen crests
    drawRibbon(0.08f, -0.04f, 0.16f, -0.05f, palette.backgroundSheen.copy(alpha = 0.72f).toArgb())
    drawRibbon(0.24f, 0.05f, 0.13f, 0.04f, palette.backgroundWaveShadow.copy(alpha = 0.42f).toArgb())
    drawRibbon(0.42f, 0.19f, 0.17f, -0.06f, palette.backgroundSheen.copy(alpha = 0.64f).toArgb())
    drawRibbon(0.60f, 0.36f, 0.15f, 0.05f, palette.backgroundWaveShadow.copy(alpha = 0.36f).toArgb())
    drawRibbon(0.76f, 0.52f, 0.16f, -0.05f, palette.backgroundSheen.copy(alpha = 0.56f).toArgb())
    drawRibbon(0.95f, 0.74f, 0.18f, 0.04f, palette.backgroundWaveShadow.copy(alpha = 0.40f).toArgb())
    drawRibbon(1.06f, 0.88f, 0.14f, -0.03f, palette.backgroundSheen.copy(alpha = 0.45f).toArgb())

    // 3. Soft diagonal ambient radiance behind the central dial area
    val ambientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            wf * 0.50f, hf * 0.44f, max(wf, hf) * 0.38f,
            intArrayOf(
                palette.neonGlowLight.copy(alpha = 0.24f).toArgb(),
                palette.neonGlow.copy(alpha = 0.12f).toArgb(),
                android.graphics.Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawCircle(wf * 0.50f, hf * 0.44f, max(wf, hf) * 0.38f, ambientPaint)

    return bmp
}

internal fun Modifier.silkyPastelBackground(palette: MetronomeThemePalette): Modifier =
    this.drawWithCache {
        val w = size.width.roundToInt().coerceAtLeast(1)
        val h = size.height.roundToInt().coerceAtLeast(1)
        val img = createSilkySilkBackgroundBitmap(w, h, palette).asImageBitmap()
        onDrawBehind {
            drawImage(
                image = img,
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                filterQuality = FilterQuality.Medium
            )
        }
    }

internal fun Modifier.neonRoundRectBloom(
    glowColor: Color,
    deepColor: Color,
    cornerRadius: Dp,
    blurRadius: Dp = 14.dp,
    spread: Dp = 1.dp,
    intensity: Float = 0.85f
): Modifier = this.drawWithCache {
    val w = size.width
    val h = size.height
    val blurPx = blurRadius.toPx().coerceAtLeast(2f)
    val spreadPx = spread.toPx()
    val cornerPx = cornerRadius.toPx()
    val pad = ceil(blurPx * 1.9f + spreadPx).toInt().coerceAtLeast(4)
    val bmpW = (w.roundToInt() + pad * 2).coerceAtLeast(4)
    val bmpH = (h.roundToInt() + pad * 2).coerceAtLeast(4)

    val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val rect = RectF(
        pad - spreadPx,
        pad - spreadPx,
        pad + w + spreadPx,
        pad + h + spreadPx
    )

    // Wide deep outer Gaussian bloom
    val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = deepColor.copy(alpha = (0.62f * intensity).coerceIn(0f, 1f)).toArgb()
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(blurPx * 1.15f, BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawRoundRect(rect, cornerPx + spreadPx, cornerPx + spreadPx, outerPaint)

    // Tight vivid inner Gaussian bloom
    val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = glowColor.copy(alpha = (0.78f * intensity).coerceIn(0f, 1f)).toArgb()
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(blurPx * 0.45f, BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawRoundRect(rect, cornerPx + spreadPx * 0.5f, cornerPx + spreadPx * 0.5f, innerPaint)

    val img = bmp.asImageBitmap()
    onDrawBehind {
        drawImage(
            image = img,
            dstOffset = IntOffset(-pad, -pad),
            dstSize = IntSize(bmpW, bmpH),
            filterQuality = FilterQuality.Medium
        )
    }
}

internal fun Modifier.neonCircleBloom(
    glowColor: Color,
    deepColor: Color,
    blurRadius: Dp = 12.dp,
    spread: Dp = 1.dp,
    intensity: Float = 0.80f
): Modifier = this.drawWithCache {
    val w = size.width
    val h = size.height
    val blurPx = blurRadius.toPx().coerceAtLeast(2f)
    val spreadPx = spread.toPx()
    val r = (minOf(w, h) / 2f) + spreadPx
    val pad = ceil(blurPx * 1.9f + spreadPx).toInt().coerceAtLeast(4)
    val bmpW = (w.roundToInt() + pad * 2).coerceAtLeast(4)
    val bmpH = (h.roundToInt() + pad * 2).coerceAtLeast(4)

    val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val cx = pad + w / 2f
    val cy = pad + h / 2f

    val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = deepColor.copy(alpha = (0.58f * intensity).coerceIn(0f, 1f)).toArgb()
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(blurPx * 1.15f, BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawCircle(cx, cy, r, outerPaint)

    val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = glowColor.copy(alpha = (0.78f * intensity).coerceIn(0f, 1f)).toArgb()
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(blurPx * 0.45f, BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawCircle(cx, cy, r * 0.99f, innerPaint)

    val img = bmp.asImageBitmap()
    onDrawBehind {
        drawImage(
            image = img,
            dstOffset = IntOffset(-pad, -pad),
            dstSize = IntSize(bmpW, bmpH),
            filterQuality = FilterQuality.Medium
        )
    }
}

/**
 * 3D frosted glass card surface with:
 * - Soft Gaussian-blurred drop shadow clipped strictly outside the card (so no muddy gray leaks in)
 * - Subtle multi-stop beveled glass interior sheen
 * - 3D metallic-glass outer rim highlight + bottom recessed shade
 * - Starlight lens glint flares on top and bottom borders matching the target mockup
 */
@Composable
internal fun Modifier.glassCard3D(
    palette: MetronomeThemePalette,
    cornerRadius: Dp = 18.dp,
    showGlints: Boolean = true
): Modifier = this.drawWithCache {
    val w = size.width
    val h = size.height
    val cornerPx = cornerRadius.toPx()
    val shadowBlur = 12.dp.toPx()
    val shadowOffsetY = 4.dp.toPx()
    val pad = ceil(shadowBlur * 1.8f + shadowOffsetY).toInt().coerceAtLeast(8)
    val bmpW = (w.roundToInt() + pad * 2).coerceAtLeast(8)
    val bmpH = (h.roundToInt() + pad * 2).coerceAtLeast(8)

    val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val cardRect = RectF(pad.toFloat(), pad.toFloat(), pad + w, pad + h)
    val cardPath = Path().apply {
        addRoundRect(cardRect, cornerPx, cornerPx, Path.Direction.CW)
    }

    // 1. Soft 3D floating drop shadow clipped STRICTLY OUTSIDE the card path
    canvas.save()
    canvas.clipOutPath(cardPath)
    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.textPrimary.copy(alpha = 0.16f).toArgb()
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(shadowBlur, BlurMaskFilter.Blur.NORMAL)
    }
    val shadowRect = RectF(
        cardRect.left + 1.dp.toPx(),
        cardRect.top + shadowOffsetY,
        cardRect.right - 1.dp.toPx(),
        cardRect.bottom + shadowOffsetY
    )
    canvas.drawRoundRect(shadowRect, cornerPx, cornerPx, shadowPaint)
    canvas.restore()

    // 2. Frosted translucent glass fill with 3D vertical bevel gradient
    val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            cardRect.left, cardRect.top,
            cardRect.left, cardRect.bottom,
            intArrayOf(
                Color.White.copy(alpha = 0.44f).toArgb(),
                palette.cardBackground.copy(alpha = 0.28f).toArgb(),
                palette.backgroundWaveShadow.copy(alpha = 0.24f).toArgb()
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawPath(cardPath, glassPaint)

    // 3. Soft inner top glass specular cushion + bottom recessed depth
    canvas.save()
    canvas.clipPath(cardPath)
    val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5.dp.toPx()
        color = Color.White.copy(alpha = 0.36f).toArgb()
        maskFilter = BlurMaskFilter(2.5.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawRoundRect(cardRect, cornerPx, cornerPx, innerRimPaint)

    val topGlossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            cardRect.left, cardRect.top,
            cardRect.left, cardRect.top + h * 0.22f,
            intArrayOf(
                Color.White.copy(alpha = 0.28f).toArgb(),
                android.graphics.Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(cardRect.left, cardRect.top, cardRect.right, cardRect.top + h * 0.22f, topGlossPaint)
    canvas.restore()

    // 4. Crisp 3D beveled outer border
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.3.dp.toPx()
        shader = LinearGradient(
            cardRect.left, cardRect.top,
            cardRect.right, cardRect.bottom,
            intArrayOf(
                Color.White.copy(alpha = 0.96f).toArgb(),
                palette.cardBorder.copy(alpha = 0.72f).toArgb(),
                Color.White.copy(alpha = 0.88f).toArgb(),
                palette.cardBorder.copy(alpha = 0.80f).toArgb()
            ),
            floatArrayOf(0f, 0.38f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRoundRect(cardRect, cornerPx, cornerPx, borderPaint)

    // 5. Starlight lens glint flares on top & bottom edges (signature 3D glass shine)
    if (showGlints) {
        fun drawEdgeGlint(xFrac: Float, yPos: Float, rx: Float, ry: Float) {
            val gx = cardRect.left + w * xFrac
            canvas.save()
            canvas.translate(gx, yPos)
            canvas.scale(1f, ry / rx)
            val flarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    0f, 0f, rx,
                    intArrayOf(
                        Color.White.copy(alpha = 0.95f).toArgb(),
                        palette.neonGlowLight.copy(alpha = 0.55f).toArgb(),
                        android.graphics.Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.38f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(0f, 0f, rx, flarePaint)
            canvas.restore()
        }

        val glintR = (w * 0.14f).coerceIn(36f, 110f)
        val glintRy = 4.5.dp.toPx()
        drawEdgeGlint(0.32f, cardRect.top + 0.5f, glintR, glintRy)
        drawEdgeGlint(0.72f, cardRect.bottom - 0.5f, glintR * 0.85f, glintRy * 0.9f)
    }

    val img = bmp.asImageBitmap()
    onDrawBehind {
        drawImage(
            image = img,
            dstOffset = IntOffset(-pad, -pad),
            dstSize = IntSize(bmpW, bmpH),
            filterQuality = FilterQuality.Medium
        )
    }
}

/**
 * Helper to stroke a crisp incandescent neon circle onto a software-backed Android Canvas
 * using genuine multi-layer Gaussian BlurMaskFilter blooms + pure white core filament.
 */
internal fun drawGaussianNeonCircle(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    radius: Float,
    scale: Float,
    neonDeep: Int,
    neonMid: Int,
    outerBlurScale: Float = 16f,
    midBlurScale: Float = 6.5f,
    tubeWidthScale: Float = 3.6f,
    coreWidthScale: Float = 1.6f,
    bloomAlpha: Float = 0.88f
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    // 1. Wide deep ambient Gaussian bloom
    paint.color = applyAlpha(neonDeep, 0.62f * bloomAlpha)
    paint.strokeWidth = outerBlurScale * 0.72f * scale
    paint.maskFilter = BlurMaskFilter(outerBlurScale * scale, BlurMaskFilter.Blur.NORMAL)
    canvas.drawCircle(cx, cy, radius, paint)

    // 2. Vibrant mid Gaussian bloom
    paint.color = applyAlpha(neonMid, 0.85f * bloomAlpha)
    paint.strokeWidth = midBlurScale * 0.85f * scale
    paint.maskFilter = BlurMaskFilter(midBlurScale * scale, BlurMaskFilter.Blur.NORMAL)
    canvas.drawCircle(cx, cy, radius, paint)

    // 3. Solid saturated neon tube
    paint.maskFilter = null
    paint.color = neonMid
    paint.strokeWidth = tubeWidthScale * scale
    canvas.drawCircle(cx, cy, radius, paint)

    // 4. Incandescent white-hot inner filament
    paint.color = android.graphics.Color.argb(242, 255, 255, 255)
    paint.strokeWidth = coreWidthScale * scale
    canvas.drawCircle(cx, cy, radius, paint)
}

internal fun applyAlpha(argb: Int, alphaMultiplier: Float): Int {
    val baseAlpha = (argb ushr 24) and 0xFF
    val newAlpha = (baseAlpha * alphaMultiplier).roundToInt().coerceIn(0, 255)
    return (newAlpha shl 24) or (argb and 0x00FFFFFF)
}
