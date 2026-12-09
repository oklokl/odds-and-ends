package com.krdonon.wweather

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

/**
 * 5-segment UV Risk Gauge bar (Low, Moderate, High, Very High, Extreme) with current UV pointer
 * and optional today's maximum UV marker.
 */
class UvRiskGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var currentUv: Double? = null
    private var maxTodayUv: Double? = null

    private val density = resources.displayMetrics.density

    private val segmentColors = intArrayOf(
        ContextCompat.getColor(context, R.color.aq_uv_bar_low),
        ContextCompat.getColor(context, R.color.aq_uv_bar_moderate),
        ContextCompat.getColor(context, R.color.aq_uv_bar_high),
        ContextCompat.getColor(context, R.color.aq_uv_bar_very_high),
        ContextCompat.getColor(context, R.color.aq_uv_bar_extreme)
    )

    private val segmentLabels = arrayOf(
        context.getString(R.string.aq_uv_low),
        context.getString(R.string.aq_uv_moderate),
        context.getString(R.string.aq_uv_high),
        context.getString(R.string.aq_uv_very_high),
        context.getString(R.string.aq_uv_extreme)
    )

    private val pointerColor = ContextCompat.getColor(context, R.color.forecast_text_primary)
    private val textPrimary = ContextCompat.getColor(context, R.color.forecast_text_primary)
    private val textSecondary = ContextCompat.getColor(context, R.color.forecast_text_secondary)
    private val maxMarkerOutline = ContextCompat.getColor(context, R.color.forecast_bg_card)

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val pointerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pointerColor
        style = Paint.Style.FILL
    }

    private val maxMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = maxMarkerOutline
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private val baseLabelSizePx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        12f,
        resources.displayMetrics
    )

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondary
        textSize = baseLabelSizePx
        textAlign = Paint.Align.CENTER
    }

    private val activeLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textPrimary
        textSize = baseLabelSizePx
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val trianglePath = Path()

    fun setUvValues(current: Double?, todayMax: Double?) {
        currentUv = current?.takeIf { it.isFinite() && it >= 0.0 }
        maxTodayUv = todayMax?.takeIf { it.isFinite() && it >= 0.0 }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val labelLineH = labelPaint.fontSpacing
        val desiredHeight = (22f * density + 14f * density + 10f * density + labelLineH + 6f * density).roundToInt()
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = resolveSize(desiredHeight, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        if (w <= 0f) return

        val hPad = 4f * density
        val usableW = (w - hPad * 2f).coerceAtLeast(10f)
        val gap = 4f * density
        val segCount = 5
        val segW = (usableW - gap * (segCount - 1)) / segCount

        val pointerSpace = 16f * density
        val barTop = pointerSpace + 4f * density
        val barH = 14f * density
        val barBottom = barTop + barH
        val barRadius = barH / 2f

        for (i in 0 until segCount) {
            val left = hPad + i * (segW + gap)
            val right = left + segW
            barPaint.color = segmentColors[i]
            canvas.drawRoundRect(left, barTop, right, barBottom, barRadius, barRadius, barPaint)
        }

        val maxVal = maxTodayUv
        if (maxVal != null) {
            val mx = uvToX(maxVal, hPad, segW, gap)
            canvas.drawLine(mx, barTop + 2f * density, mx, barBottom - 2f * density, maxMarkerPaint)
        }

        val curVal = currentUv
        if (curVal != null) {
            val px = uvToX(curVal, hPad, segW, gap).coerceIn(hPad + 8f * density, w - hPad - 8f * density)
            val triHalfW = 7f * density
            val triH = 10f * density
            val triBottom = barTop - 4f * density
            val triTop = triBottom - triH

            trianglePath.reset()
            trianglePath.moveTo(px - triHalfW, triTop)
            trianglePath.lineTo(px + triHalfW, triTop)
            trianglePath.lineTo(px, triBottom)
            trianglePath.close()
            canvas.drawPath(trianglePath, pointerPaint)
        }

        // Fit segment label text size so labels never clip/overlap even on large font scale
        var fittedSize = baseLabelSizePx
        val maxAllowedW = (segW - 2f * density).coerceAtLeast(10f)
        val minSizePx = 8.5f * density
        while (fittedSize > minSizePx) {
            activeLabelPaint.textSize = fittedSize
            val widest = segmentLabels.maxOf { activeLabelPaint.measureText(it) }
            if (widest <= maxAllowedW) break
            fittedSize -= 0.5f * density
        }
        labelPaint.textSize = fittedSize
        activeLabelPaint.textSize = fittedSize

        val activeLevel = AirQualityEvaluator.classifyUv(currentUv)
        val activeIndex = when (activeLevel) {
            UvRiskLevel.LOW -> 0
            UvRiskLevel.MODERATE -> 1
            UvRiskLevel.HIGH -> 2
            UvRiskLevel.VERY_HIGH -> 3
            UvRiskLevel.EXTREME -> 4
            null -> -1
        }
        val labelY = barBottom + 8f * density - labelPaint.fontMetrics.ascent
        for (i in 0 until segCount) {
            val cx = hPad + i * (segW + gap) + segW / 2f
            val paint = if (i == activeIndex) activeLabelPaint else labelPaint
            canvas.drawText(segmentLabels[i], cx, labelY, paint)
        }
    }

    private fun uvToX(uv: Double, hPad: Float, segW: Float, gap: Float): Float {
        val v = uv.coerceAtLeast(0.0)
        val (segIdx, frac) = when {
            v < 3.0 -> 0 to (v / 3.0)
            v < 6.0 -> 1 to ((v - 3.0) / 3.0)
            v < 8.0 -> 2 to ((v - 6.0) / 2.0)
            v < 11.0 -> 3 to ((v - 8.0) / 3.0)
            else -> 4 to ((v - 11.0) / 3.0).coerceIn(0.0, 1.0)
        }
        val segLeft = hPad + segIdx * (segW + gap)
        return segLeft + (frac.toFloat().coerceIn(0f, 1f)) * segW
    }
}
