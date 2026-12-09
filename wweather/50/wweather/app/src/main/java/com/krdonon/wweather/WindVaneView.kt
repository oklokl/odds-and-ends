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
import kotlin.math.min
import kotlin.math.sin

/**
 * Modern 3D-styled meteorological wind vane dial with metallic bezel, recessed dial depth,
 * drop-shadowed faceted needle, and subtle glass specular sheen.
 * Input: windDirectionDeg (0=N, 90=E, 180=S, 270=W, direction wind blows FROM).
 */
class WindVaneView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var windDirectionDeg: Float = Float.NaN
        set(value) {
            field = value
            invalidate()
        }

    private val bgFillColor = ContextCompat.getColor(context, R.color.forecast_bg_subtle)
    private val ringColor = ContextCompat.getColor(context, R.color.forecast_border_card)
    private val textPrimary = ContextCompat.getColor(context, R.color.forecast_text_primary)
    private val textSecondary = ContextCompat.getColor(context, R.color.forecast_text_secondary)
    private val textMuted = ContextCompat.getColor(context, R.color.forecast_text_muted)
    private val accentBlue = ContextCompat.getColor(context, R.color.forecast_accent_blue)
    private val cardBg = ContextCompat.getColor(context, R.color.forecast_bg_card)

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

    private val innerGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.9f)
        color = ringColor
        alpha = 140
    }

    private val minorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        strokeCap = Paint.Cap.ROUND
        color = textMuted
        alpha = 115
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
        color = accentBlue
    }

    private val cardinalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        textSize = sp(14f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = textPrimary
    }

    private val northCardinalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        textSize = sp(14.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = 0xFFDC2626.toInt()
    }

    private val degreePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        textSize = sp(10.5f)
        color = textMuted
    }

    private val minorDegPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        textSize = sp(9.5f)
        color = textMuted
    }

    private val needleShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x36000000
    }

    private val needleLightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFEF4444.toInt()
    }

    private val needleShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFB91C1C.toInt()
    }

    private val needleTailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = textSecondary
        alpha = 215
    }

    private val hubShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x38000000
    }

    private val hubOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val hubInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val glassSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val headPathTop = Path()
    private val headPathBottom = Path()
    private val tailPath = Path()
    private val needleShadowPath = Path()
    private val glassClipPath = Path()
    private val glassSheenPath = Path()

    private var cachedWidth = 0
    private var cachedHeight = 0

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        cachedWidth = w
        cachedHeight = h
        rebuildShaders(w.toFloat(), h.toFloat())
    }

    private fun rebuildShaders(w: Float, h: Float) {
        val cx = w / 2f
        val cy = h / 2f
        val r = dialRadius(w, h)
        val bezelOuter = r + dp(4.5f)

        // Soft 3D elevation drop shadow below bezel
        val shadowR = bezelOuter + dp(9f)
        dropShadowPaint.shader = RadialGradient(
            cx,
            cy + dp(3.5f),
            shadowR,
            intArrayOf(0x30000000, 0x16000000, 0x00000000),
            floatArrayOf(0.70f, 0.86f, 1.0f),
            Shader.TileMode.CLAMP
        )

        // Metallic/ceramic bezel gradient (top-left lit -> bottom-right shaded)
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
            cx - r,
            cy - r,
            cx + r,
            cy + r,
            intArrayOf(0xCCFFFFFF.toInt(), 0x22FFFFFF, 0x44000000),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )

        // Concave inner dial surface lighting
        dialFillPaint.shader = RadialGradient(
            cx - r * 0.25f,
            cy - r * 0.25f,
            r * 1.25f,
            intArrayOf(cardBg, bgFillColor),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )

        // Subtle inner rim recess shadow for 3D bowl depth
        innerRecessPaint.shader = RadialGradient(
            cx,
            cy,
            r,
            intArrayOf(0x00000000, 0x00000000, 0x22000000),
            floatArrayOf(0f, 0.80f, 1f),
            Shader.TileMode.CLAMP
        )

        // Center hub metallic dome shaders
        val hubR = dp(7.2f)
        hubOuterPaint.shader = LinearGradient(
            cx - hubR,
            cy - hubR,
            cx + hubR,
            cy + hubR,
            intArrayOf(0xFF94A3B8.toInt(), textPrimary),
            null,
            Shader.TileMode.CLAMP
        )
        val innerHubR = dp(3.4f)
        hubInnerPaint.shader = RadialGradient(
            cx - dp(1f),
            cy - dp(1f),
            innerHubR * 1.5f,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFCBD5E1.toInt()),
            null,
            Shader.TileMode.CLAMP
        )

        // Glass crystal specular highlight along top arc
        glassSheenPaint.shader = LinearGradient(
            cx,
            cy - r,
            cx,
            cy + r * 0.15f,
            intArrayOf(0x52FFFFFF, 0x16FFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun dialRadius(w: Float, h: Float): Float {
        val outerPad = dp(40f)
        return (min(w, h) / 2f - outerPad).coerceAtLeast(dp(44f))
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
        val r = dialRadius(w, h)
        val bezelOuter = r + dp(4.5f)

        // 1. Elevation drop shadow
        canvas.drawCircle(cx, cy + dp(3.5f), bezelOuter + dp(9f), dropShadowPaint)

        // 2. 3D raised bezel + outer crisp border
        canvas.drawCircle(cx, cy, bezelOuter, bezelFillPaint)
        canvas.drawCircle(cx, cy, bezelOuter, outerRingPaint)

        // 3. Recessed dial face + inner rim shadow
        canvas.drawCircle(cx, cy, r, dialFillPaint)
        canvas.drawCircle(cx, cy, r, innerRecessPaint)
        canvas.drawCircle(cx, cy, r, bezelHighlightPaint)

        // Subtle inner crosshair & concentric guide ring
        canvas.drawCircle(cx, cy, r * 0.62f, innerGuidePaint)
        canvas.drawLine(cx - r * 0.56f, cy, cx + r * 0.56f, cy, innerGuidePaint)
        canvas.drawLine(cx, cy - r * 0.56f, cx, cy + r * 0.56f, innerGuidePaint)

        // Precision degree ticks every 10 deg
        for (deg in 0 until 360 step 10) {
            val isCardinal = deg % 90 == 0
            val isThirty = deg % 30 == 0
            val tickLen = when {
                isCardinal -> dp(9f)
                isThirty -> dp(6.5f)
                else -> dp(3.5f)
            }
            val paint = when {
                isCardinal -> majorTickPaint
                isThirty -> mediumTickPaint
                else -> minorTickPaint
            }
            val (x1, y1) = pointOnCircle(cx, cy, r - dp(2f), deg.toFloat())
            val (x2, y2) = pointOnCircle(cx, cy, r - dp(2f) - tickLen, deg.toFloat())
            canvas.drawLine(x1, y1, x2, y2, paint)
        }

        // 30-degree minor labels inside the dial
        val minorRadius = r * 0.72f
        val minorDegrees = intArrayOf(30, 60, 120, 150, 210, 240, 300, 330)
        for (d in minorDegrees) {
            val (tx, ty) = pointOnCircle(cx, cy, minorRadius, d.toFloat())
            canvas.drawText(d.toString(), tx, ty + textCenterOffset(minorDegPaint), minorDegPaint)
        }

        // Cardinal letters & degree badges outside the bezel
        val letterR = bezelOuter + dp(13.5f)
        val degR = bezelOuter + dp(26.5f)

        canvas.drawText("N", cx, cy - letterR + textCenterOffset(northCardinalPaint), northCardinalPaint)
        canvas.drawText("0°", cx, cy - degR + textCenterOffset(degreePaint), degreePaint)

        canvas.drawText("S", cx, cy + letterR + textCenterOffset(cardinalPaint), cardinalPaint)
        canvas.drawText("180°", cx, cy + degR + textCenterOffset(degreePaint), degreePaint)

        val ewX = bezelOuter + dp(18.5f)
        canvas.drawText("E", cx + ewX, cy - dp(6f) + textCenterOffset(cardinalPaint), cardinalPaint)
        canvas.drawText("90°", cx + ewX, cy + dp(9f) + textCenterOffset(degreePaint), degreePaint)

        canvas.drawText("W", cx - ewX, cy - dp(6f) + textCenterOffset(cardinalPaint), cardinalPaint)
        canvas.drawText("270°", cx - ewX, cy + dp(9f) + textCenterOffset(degreePaint), degreePaint)

        // 4. 3D Tapered Wind Needle with offset drop shadow
        if (!windDirectionDeg.isNaN()) {
            val rot = normalizeDeg(windDirectionDeg) - 90f

            // Drop shadow in screen space offset down-right
            canvas.save()
            canvas.translate(dp(1.8f), dp(2.8f))
            canvas.rotate(rot, cx, cy)
            drawNeedleShadow(canvas, cx, cy, r)
            canvas.restore()

            // Actual 3D faceted needle
            canvas.save()
            canvas.rotate(rot, cx, cy)
            drawModernNeedle(canvas, cx, cy, r)
            canvas.restore()
        }

        // 5. Center 3D metallic dome hub
        canvas.drawCircle(cx + dp(1f), cy + dp(2f), dp(7.2f), hubShadowPaint)
        canvas.drawCircle(cx, cy, dp(7.2f), hubOuterPaint)
        canvas.drawCircle(cx, cy, dp(3.4f), hubInnerPaint)

        // 6. Subtle top-left glass specular sheen over the dial
        drawGlassSheen(canvas, cx, cy, r - dp(1f))
    }

    private fun drawNeedleShadow(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val tipX = cx + r * 0.56f
        val tailX = cx - r * 0.28f
        val shoulderX = tipX - r * 0.19f
        val headHalfH = dp(6.4f)
        val shaftHalfH = dp(2.0f)

        needleShadowPath.reset()
        needleShadowPath.moveTo(tipX, cy)
        needleShadowPath.lineTo(shoulderX, cy - headHalfH)
        needleShadowPath.lineTo(shoulderX + dp(2.5f), cy - shaftHalfH)
        needleShadowPath.lineTo(tailX + dp(5f), cy - dp(1.4f))
        needleShadowPath.lineTo(tailX, cy - dp(4.2f))
        needleShadowPath.lineTo(tailX + dp(3f), cy)
        needleShadowPath.lineTo(tailX, cy + dp(4.2f))
        needleShadowPath.lineTo(tailX + dp(5f), cy + dp(1.4f))
        needleShadowPath.lineTo(shoulderX + dp(2.5f), cy + shaftHalfH)
        needleShadowPath.lineTo(shoulderX, cy + headHalfH)
        needleShadowPath.close()
        canvas.drawPath(needleShadowPath, needleShadowPaint)
    }

    private fun drawModernNeedle(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val tipX = cx + r * 0.56f
        val tailX = cx - r * 0.28f
        val shoulderX = tipX - r * 0.19f
        val headHalfH = dp(6.4f)
        val shaftHalfH = dp(2.0f)

        // Top lit half of shaft & head
        headPathTop.reset()
        headPathTop.moveTo(tipX, cy)
        headPathTop.lineTo(shoulderX, cy - headHalfH)
        headPathTop.lineTo(shoulderX + dp(2.5f), cy)
        headPathTop.close()
        canvas.drawPath(headPathTop, needleLightPaint)

        // Bottom shaded half of head
        headPathBottom.reset()
        headPathBottom.moveTo(tipX, cy)
        headPathBottom.lineTo(shoulderX + dp(2.5f), cy)
        headPathBottom.lineTo(shoulderX, cy + headHalfH)
        headPathBottom.close()
        canvas.drawPath(headPathBottom, needleShadePaint)

        // Two-tone forward shaft for 3D ridge
        canvas.drawRect(cx, cy - shaftHalfH, shoulderX + dp(3f), cy, needleLightPaint)
        canvas.drawRect(cx, cy, shoulderX + dp(3f), cy + shaftHalfH, needleShadePaint)

        // Tail counterweight shaft + subtle fin
        tailPath.reset()
        tailPath.moveTo(cx, cy - shaftHalfH)
        tailPath.lineTo(tailX + dp(5f), cy - dp(1.4f))
        tailPath.lineTo(tailX, cy - dp(4.2f))
        tailPath.lineTo(tailX + dp(3f), cy)
        tailPath.lineTo(tailX, cy + dp(4.2f))
        tailPath.lineTo(tailX + dp(5f), cy + dp(1.4f))
        tailPath.lineTo(cx, cy + shaftHalfH)
        tailPath.close()
        canvas.drawPath(tailPath, needleTailPaint)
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

    private fun normalizeDeg(deg: Float): Float {
        var d = deg % 360f
        if (d < 0f) d += 360f
        return d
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
