package com.krdonon.wweather

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat

import androidx.core.graphics.toColorInt

/**
 * Horizontal temperature range capsule positioned inside the overall 16-day min..max span.
 */
class DailyTempRangeBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var globalMinC: Double = 0.0
    private var globalMaxC: Double = 1.0
    private var dayMinC: Double? = null
    private var dayMaxC: Double? = null

    private val density = resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.forecast_bg_subtle)
        style = Paint.Style.FILL
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val coolColor = "#38BDF8".toColorInt()
    private val midColor = "#F59E0B".toColorInt()
    private val warmColor = "#EF4444".toColorInt()

    fun setRange(globalMin: Double, globalMax: Double, minC: Double?, maxC: Double?) {
        globalMinC = globalMin
        globalMaxC = globalMax
        dayMinC = minC
        dayMaxC = maxC
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0) {
            barPaint.shader = LinearGradient(
                0f,
                0f,
                w.toFloat(),
                0f,
                intArrayOf(coolColor, midColor, warmColor),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val barH = (7f * density).coerceAtMost(h)
        val top = (h - barH) / 2f
        val bottom = top + barH
        val radius = barH / 2f

        canvas.drawRoundRect(0f, top, w, bottom, radius, radius, trackPaint)

        val minV = dayMinC
        val maxV = dayMaxC
        if (minV == null && maxV == null) return

        val span = (globalMaxC - globalMinC).coerceAtLeast(1.0)
        val lo = minV ?: maxV ?: return
        val hi = maxV ?: minV ?: return

        val startFrac = ((lo - globalMinC) / span).toFloat().coerceIn(0f, 1f)
        val endFrac = ((hi - globalMinC) / span).toFloat().coerceIn(startFrac, 1f)

        val left = startFrac * w
        val right = (endFrac * w).coerceAtLeast(left + barH)

        canvas.drawRoundRect(left, top, right.coerceAtMost(w), bottom, radius, radius, barPaint)
    }
}
