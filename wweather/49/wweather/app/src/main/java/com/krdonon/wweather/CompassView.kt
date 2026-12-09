package com.krdonon.wweather

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Modern 3D-styled aviation/navigation compass dial with:
 * - Metallic bezel, recessed dial bowl, subtle glass crystal sheen
 * - Upright rotating degree & cardinal labels
 * - Central 3D bullseye spirit level (water-drop bubble driven by damped fluid physics)
 */
class CompassView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /**
     * headingDeg: device azimuth (0=N, 90=E, 180=S, 270=W)
     */
    var headingDeg: Float = 0f
        set(value) {
            field = normalizeDeg(value)
            invalidate()
        }

    // Target normalized bubble offset inside the circular spirit level (-1..1 vector)
    private var targetNormX: Float = 0f
    private var targetNormY: Float = 0f
    private var currentTiltDeg: Float = 0f

    // Damped fluid spring physics state in normalized [-1..1] well units
    private var simX: Float = 0f
    private var simY: Float = 0f
    private var velX: Float = 0f
    private var velY: Float = 0f
    private var lastFrameNs: Long = 0L
    private var physicsRunning: Boolean = false

    private val bgFillColor = ContextCompat.getColor(context, R.color.forecast_bg_subtle)
    private val ringColor = ContextCompat.getColor(context, R.color.forecast_border_card)
    private val textPrimary = ContextCompat.getColor(context, R.color.forecast_text_primary)
    private val textSecondary = ContextCompat.getColor(context, R.color.forecast_text_secondary)
    private val textMuted = ContextCompat.getColor(context, R.color.forecast_text_muted)
    private val cardBg = ContextCompat.getColor(context, R.color.forecast_bg_card)
    private val northRed = 0xFFDC2626.toInt()
    private val northRedLight = 0xFFEF4444.toInt()
    private val northRedDark = 0xFFB91C1C.toInt()
    private val levelEmerald = 0xFF10B981.toInt()

    private val dropShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val bezelFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val dialFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val innerRecessPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.4f)
        color = ringColor
    }

    private val bezelHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
    }

    private val minorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        strokeCap = Paint.Cap.ROUND
        color = textMuted
        alpha = 110
    }

    private val mediumTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        strokeCap = Paint.Cap.ROUND
        color = textSecondary
        alpha = 180
    }

    private val majorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.2f)
        strokeCap = Paint.Cap.ROUND
        color = textPrimary
    }

    private val northTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.8f)
        strokeCap = Paint.Cap.ROUND
        color = northRed
    }

    private val cardinalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        textSize = sp(14.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = textPrimary
    }

    private val northTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        textSize = sp(15.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = northRed
    }

    private val degreeLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        textSize = sp(10f)
        color = textSecondary
    }

    private val northDegPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        textSize = sp(10f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = northRed
    }

    private val pointerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x38000000
    }

    private val pointerLightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = northRedLight
    }

    private val pointerShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = northRedDark
    }

    private val lubberLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.2f)
        strokeCap = Paint.Cap.ROUND
        color = northRed
    }

    // Central 3D Spirit Level Paints
    private val wellLiquidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val wellRecessPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val wellRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.6f)
    }

    private val wellCrossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.9f)
        color = 0x550F766E
    }

    private val targetCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.3f)
        color = 0x880F766E.toInt()
    }

    private val bubbleShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x32064E3B
    }

    private val bubbleBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val bubbleGlossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xF2FFFFFF.toInt()
    }

    private val bubbleSecondaryGlossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x66FFFFFF
    }

    private val glassSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val pointerLeftPath = Path()
    private val pointerRightPath = Path()
    private val pointerShadowPath = Path()
    private val glassClipPath = Path()
    private val glassSheenPath = Path()

    private var cachedWidth = 0
    private var cachedHeight = 0

    private val physicsStepRunnable = object : Runnable {
        override fun run() {
            val now = System.nanoTime()
            val dt = if (lastFrameNs == 0L) {
                0.016f
            } else {
                ((now - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            }
            lastFrameNs = now

            // Damped fluid spring-damper simulation
            val stiffness = 54f
            val damping = 11.5f

            val ax = (targetNormX - simX) * stiffness - velX * damping
            val ay = (targetNormY - simY) * stiffness - velY * damping

            velX += ax * dt
            velY += ay * dt
            simX += velX * dt
            simY += velY * dt

            // Circular vial boundary collision with soft fluid cushion
            val dist = hypot(simX, simY)
            if (dist > 1f) {
                val nx = simX / dist
                val ny = simY / dist
                simX = nx
                simY = ny
                val radialVel = velX * nx + velY * ny
                if (radialVel > 0f) {
                    velX -= 1.25f * radialVel * nx
                    velY -= 1.25f * radialVel * ny
                }
            }

            invalidate()

            val posDiff = hypot(targetNormX - simX, targetNormY - simY)
            val speed = hypot(velX, velY)
            if (posDiff > 0.002f || speed > 0.005f) {
                postOnAnimation(this)
            } else {
                simX = targetNormX
                simY = targetNormY
                velX = 0f
                velY = 0f
                physicsRunning = false
                lastFrameNs = 0L
            }
        }
    }

    /**
     * Updates the spirit level target offset in normalized circle coordinates (radius <= 1.0)
     * and the current tilt angle in degrees.
     */
    fun setLevelTilt(normX: Float, normY: Float, tiltDeg: Float) {
        val mag = hypot(normX, normY)
        if (mag > 1f) {
            targetNormX = normX / mag
            targetNormY = normY / mag
        } else {
            targetNormX = normX
            targetNormY = normY
        }
        currentTiltDeg = tiltDeg
        if (!physicsRunning) {
            physicsRunning = true
            lastFrameNs = 0L
            postOnAnimation(physicsStepRunnable)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(physicsStepRunnable)
        physicsRunning = false
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        cachedWidth = w
        cachedHeight = h
        rebuildShaders(w.toFloat(), h.toFloat())
    }

    private fun dialRadius(w: Float, h: Float): Float =
        (min(w, h) / 2f - dp(24f)).coerceAtLeast(dp(54f))

    private fun levelWellRadius(ringR: Float): Float =
        min(ringR * 0.31f, dp(36f)).coerceAtLeast(dp(20f))

    private fun rebuildShaders(w: Float, h: Float) {
        val cx = w / 2f
        val cy = h / 2f
        val ringR = dialRadius(w, h)
        val bezelOuter = ringR + dp(5f)
        val wellR = levelWellRadius(ringR)

        dropShadowPaint.shader = RadialGradient(
            cx,
            cy + dp(3.5f),
            bezelOuter + dp(10f),
            intArrayOf(0x30000000, 0x16000000, 0x00000000),
            floatArrayOf(0.70f, 0.86f, 1.0f),
            Shader.TileMode.CLAMP
        )

        bezelFillPaint.shader = LinearGradient(
            cx - bezelOuter,
            cy - bezelOuter,
            cx + bezelOuter,
            cy + bezelOuter,
            intArrayOf(cardBg, bgFillColor, ringColor),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )

        bezelHighlightPaint.shader = LinearGradient(
            cx - ringR,
            cy - ringR,
            cx + ringR,
            cy + ringR,
            intArrayOf(0xCCFFFFFF.toInt(), 0x22FFFFFF, 0x44000000),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )

        dialFillPaint.shader = RadialGradient(
            cx - ringR * 0.25f,
            cy - ringR * 0.25f,
            ringR * 1.25f,
            intArrayOf(cardBg, bgFillColor),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )

        innerRecessPaint.shader = RadialGradient(
            cx,
            cy,
            ringR,
            intArrayOf(0x00000000, 0x00000000, 0x24000000),
            floatArrayOf(0f, 0.80f, 1f),
            Shader.TileMode.CLAMP
        )

        // Spirit level liquid chamber shaders (translucent mint-aqua precision fluid)
        wellLiquidPaint.shader = RadialGradient(
            cx - wellR * 0.2f,
            cy - wellR * 0.2f,
            wellR * 1.15f,
            intArrayOf(0xFFE6FFFA.toInt(), 0xFF99F6E4.toInt(), 0xFF5EEAD4.toInt()),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )

        wellRecessPaint.shader = RadialGradient(
            cx,
            cy,
            wellR,
            intArrayOf(0x00000000, 0x0A000000, 0x3A042F2E),
            floatArrayOf(0f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )

        wellRimPaint.shader = LinearGradient(
            cx - wellR,
            cy - wellR,
            cx + wellR,
            cy + wellR,
            intArrayOf(0xFF0284C7.toInt(), 0xFF38BDF8.toInt(), 0xFF0369A1.toInt()),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )

        glassSheenPaint.shader = LinearGradient(
            cx,
            cy - ringR,
            cx,
            cy + ringR * 0.15f,
            intArrayOf(0x52FFFFFF, 0x16FFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (cachedWidth != width || cachedHeight != height) {
            cachedWidth = width
            cachedHeight = height
            rebuildShaders(w, h)
        }

        val cx = w / 2f
        val cy = h / 2f
        val ringR = dialRadius(w, h)
        val bezelOuter = ringR + dp(5f)

        // 1. Elevation drop shadow
        canvas.drawCircle(cx, cy + dp(3.5f), bezelOuter + dp(10f), dropShadowPaint)

        // 2. 3D raised outer bezel
        canvas.drawCircle(cx, cy, bezelOuter, bezelFillPaint)
        canvas.drawCircle(cx, cy, bezelOuter, outerRingPaint)

        // 3. Recessed dial bowl
        canvas.drawCircle(cx, cy, ringR, dialFillPaint)
        canvas.drawCircle(cx, cy, ringR, innerRecessPaint)
        canvas.drawCircle(cx, cy, ringR, bezelHighlightPaint)

        // 4. Rotating dial (-headingDeg)
        canvas.save()
        canvas.rotate(-headingDeg, cx, cy)
        drawRotatingDial(canvas, cx, cy, ringR)
        canvas.restore()

        // 5. Central 3D Bullseye Spirit Level (fluid + target + water-drop bubble)
        drawSpiritLevel(canvas, cx, cy, ringR)

        // 6. Subtle curved glass sheen over the whole crystal
        drawGlassSheen(canvas, cx, cy, ringR - dp(1f))

        // 7. Fixed 12 o'clock 3D faceted lubber pointer on top
        drawTopPointer(canvas, cx, cy, ringR)
    }

    private fun drawSpiritLevel(canvas: Canvas, cx: Float, cy: Float, ringR: Float) {
        val wellR = levelWellRadius(ringR)
        val bubbleR = wellR * 0.42f
        val maxTravel = (wellR - bubbleR - dp(1.8f)).coerceAtLeast(dp(2f))
        val isLevel = currentTiltDeg <= 1.5f

        // Liquid chamber + inner bowl depth + blue metallic rim
        canvas.drawCircle(cx, cy, wellR, wellLiquidPaint)
        canvas.drawCircle(cx, cy, wellR, wellRecessPaint)
        canvas.drawCircle(cx, cy, wellR, wellRimPaint)

        // Fine bullseye crosshair inside liquid chamber
        val crossSpan = wellR * 0.85f
        canvas.drawLine(cx - crossSpan, cy, cx + crossSpan, cy, wellCrossPaint)
        canvas.drawLine(cx, cy - crossSpan, cx, cy + crossSpan, wellCrossPaint)

        // Target center ring (glows emerald when level)
        targetCirclePaint.color = if (isLevel) levelEmerald else 0x880284C7.toInt()
        targetCirclePaint.strokeWidth = if (isLevel) dp(1.8f) else dp(1.2f)
        canvas.drawCircle(cx, cy, bubbleR + dp(2.2f), targetCirclePaint)

        // Bubble position inside circular well
        val bx = cx + simX * maxTravel
        val by = cy + simY * maxTravel

        // Soft drop shadow cast onto fluid bottom (no rim stroke on the bubble)
        canvas.drawCircle(bx + dp(1.4f), by + dp(2.0f), bubbleR * 1.01f, bubbleShadowPaint)

        // 3D translucent water-drop air bubble shader (unchanged colors)
        bubbleBodyPaint.shader = RadialGradient(
            bx - bubbleR * 0.28f,
            by - bubbleR * 0.28f,
            bubbleR * 1.2f,
            intArrayOf(
                0xFAFFFFFF.toInt(),
                0xCCECFEFF.toInt(),
                0x8899F6E4.toInt(),
                0xAA0D9488.toInt()
            ),
            floatArrayOf(0f, 0.38f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(bx, by, bubbleR, bubbleBodyPaint)

        // Primary glossy top-left specular highlight
        canvas.save()
        canvas.translate(bx - bubbleR * 0.32f, by - bubbleR * 0.32f)
        canvas.rotate(-35f)
        canvas.drawOval(
            -bubbleR * 0.32f,
            -bubbleR * 0.18f,
            bubbleR * 0.32f,
            bubbleR * 0.18f,
            bubbleGlossPaint
        )
        canvas.restore()

        // Secondary bottom-right internal refraction glint
        canvas.drawCircle(
            bx + bubbleR * 0.36f,
            by + bubbleR * 0.36f,
            bubbleR * 0.14f,
            bubbleSecondaryGlossPaint
        )
    }

    private fun drawRotatingDial(canvas: Canvas, cx: Float, cy: Float, ringR: Float) {
        for (deg in 0 until 360 step 5) {
            val isNorth = deg == 0
            val isCardinal = deg % 90 == 0
            val isThirty = deg % 30 == 0
            val isFifteen = deg % 15 == 0

            val tickLen = when {
                isNorth -> dp(11.5f)
                isCardinal -> dp(10f)
                isThirty -> dp(7.5f)
                isFifteen -> dp(5f)
                else -> dp(3f)
            }
            val paint = when {
                isNorth -> northTickPaint
                isCardinal -> majorTickPaint
                isThirty || isFifteen -> mediumTickPaint
                else -> minorTickPaint
            }

            val outer = ringR - dp(2.5f)
            val inner = outer - tickLen
            val (x1, y1) = pointOnCircle(cx, cy, outer, deg.toFloat())
            val (x2, y2) = pointOnCircle(cx, cy, inner, deg.toFloat())
            canvas.drawLine(x1, y1, x2, y2, paint)
        }

        val degRingR = ringR - dp(22f)
        for (deg in 0 until 360 step 30) {
            val (tx, ty) = pointOnCircle(cx, cy, degRingR, deg.toFloat())
            val paint = if (deg == 0) northDegPaint else degreeLabelPaint
            drawUprightText(canvas, deg.toString(), tx, ty, paint)
        }

        val wellR = levelWellRadius(ringR)
        val cardinalR = ((degRingR + wellR) / 2f - dp(2f)).coerceAtLeast(wellR + dp(14f))
        val cardinals = arrayOf(0f to "N", 90f to "E", 180f to "S", 270f to "W")
        for ((ang, label) in cardinals) {
            val (lx, ly) = pointOnCircle(cx, cy, cardinalR, ang)
            val paint = if (ang == 0f) northTextPaint else cardinalPaint
            drawUprightText(canvas, label, lx, ly, paint)
        }
    }

    private fun drawUprightText(canvas: Canvas, text: String, x: Float, y: Float, paint: Paint) {
        canvas.save()
        canvas.rotate(headingDeg, x, y)
        canvas.drawText(text, x, y + textCenterOffset(paint), paint)
        canvas.restore()
    }

    private fun drawTopPointer(canvas: Canvas, cx: Float, cy: Float, ringR: Float) {
        val tipY = cy - ringR - dp(2f)
        val baseY = tipY - dp(12f)
        val halfW = dp(7f)

        pointerShadowPath.reset()
        pointerShadowPath.moveTo(cx + dp(1.2f), tipY + dp(1.8f))
        pointerShadowPath.lineTo(cx - halfW + dp(1.2f), baseY + dp(1.8f))
        pointerShadowPath.lineTo(cx + halfW + dp(1.2f), baseY + dp(1.8f))
        pointerShadowPath.close()
        canvas.drawPath(pointerShadowPath, pointerShadowPaint)

        pointerLeftPath.reset()
        pointerLeftPath.moveTo(cx, tipY)
        pointerLeftPath.lineTo(cx - halfW, baseY)
        pointerLeftPath.lineTo(cx, baseY)
        pointerLeftPath.close()
        canvas.drawPath(pointerLeftPath, pointerLightPaint)

        pointerRightPath.reset()
        pointerRightPath.moveTo(cx, tipY)
        pointerRightPath.lineTo(cx, baseY)
        pointerRightPath.lineTo(cx + halfW, baseY)
        pointerRightPath.close()
        canvas.drawPath(pointerRightPath, pointerShadePaint)

        canvas.drawLine(cx, cy - ringR - dp(1f), cx, cy - ringR + dp(7.5f), lubberLinePaint)
    }

    private fun drawGlassSheen(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        if (r <= 0f) return
        canvas.save()
        glassClipPath.reset()
        glassClipPath.addCircle(cx, cy, r, Path.Direction.CW)
        canvas.clipPath(glassClipPath)

        glassSheenPath.reset()
        glassSheenPath.moveTo(cx - r, cy - r * 0.1f)
        glassSheenPath.lineTo(cx - r, cy - r)
        glassSheenPath.lineTo(cx + r, cy - r)
        glassSheenPath.lineTo(cx + r, cy - r * 0.25f)
        glassSheenPath.quadTo(cx, cy + r * 0.08f, cx - r, cy - r * 0.1f)
        glassSheenPath.close()
        canvas.drawPath(glassSheenPath, glassSheenPaint)
        canvas.restore()
    }

    private fun pointOnCircle(cx: Float, cy: Float, r: Float, angleDeg: Float): Pair<Float, Float> {
        val rad = Math.toRadians((angleDeg - 90f).toDouble())
        return (cx + (cos(rad) * r).toFloat()) to (cy + (sin(rad) * r).toFloat())
    }

    private fun normalizeDeg(v: Float): Float {
        var x = v % 360f
        if (x < 0f) x += 360f
        return x
    }

    private fun textCenterOffset(p: Paint): Float {
        val fm = p.fontMetrics
        return -(fm.ascent + fm.descent) / 2f
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
    private fun sp(v: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        v,
        resources.displayMetrics
    )
}
