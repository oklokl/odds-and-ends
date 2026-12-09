package com.krdonon.wweather

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Custom Canvas view rendering an hourly temperature curve with gradient fill,
 * value labels above points, and localized hour labels along the bottom axis.
 */
class HourlyTemperatureChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    data class Entry(
        val label: String,
        val tempC: Double?,
        val isNow: Boolean
    )

    private var entries: List<Entry> = emptyList()
    private var useFahrenheit: Boolean = false

    private val density = resources.displayMetrics.density
    private val minStepPx = 58f * density
    private val chartHeightPx = (168f * density).roundToInt()

    private val lineColor = ContextCompat.getColor(context, R.color.forecast_chart_line)
    private val gridColor = ContextCompat.getColor(context, R.color.forecast_chart_grid)
    private val textPrimary = ContextCompat.getColor(context, R.color.forecast_text_primary)
    private val textMuted = ContextCompat.getColor(context, R.color.forecast_text_muted)
    private val cardBg = ContextCompat.getColor(context, R.color.forecast_bg_card)

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = lineColor
        strokeWidth = 2.8f * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = gridColor
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }

    private val dotFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = lineColor
        style = Paint.Style.FILL
    }

    private val dotInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cardBg
        style = Paint.Style.FILL
    }

    private fun sp(value: Float): Float = android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP,
        value,
        resources.displayMetrics
    )

    private val valueTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textPrimary
        textSize = sp(12f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val axisTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textMuted
        textSize = sp(11f)
        textAlign = Paint.Align.CENTER
    }

    private val nowAxisTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = lineColor
        textSize = sp(11.5f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val linePath = Path()
    private val areaPath = Path()
    private val xs = mutableListOf<Float>()
    private val ys = mutableListOf<Float>()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val padTop = 30f * density
        val padBottom = 28f * density
        val plotBottom = (h - padBottom).coerceAtLeast(padTop + 1f)
        areaPaint.shader = LinearGradient(
            0f,
            padTop,
            0f,
            plotBottom,
            Color.argb(72, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor)),
            Color.argb(6, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor)),
            Shader.TileMode.CLAMP
        )
    }

    fun setData(newEntries: List<Entry>, fahrenheit: Boolean) {
        entries = newEntries
        useFahrenheit = fahrenheit
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val parentWidth = MeasureSpec.getSize(widthMeasureSpec)
        val count = entries.size.coerceAtLeast(1)
        val desiredWidth = max(parentWidth, (count * minStepPx + 24f * density).roundToInt())
        val h = resolveSize(chartHeightPx, heightMeasureSpec)
        setMeasuredDimension(desiredWidth, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (entries.isEmpty()) return

        val padLeft = 28f * density
        val padRight = 28f * density
        val padTop = 30f * density
        val padBottom = 28f * density

        val plotW = (width - padLeft - padRight).coerceAtLeast(1f)
        val plotH = (height - padTop - padBottom).coerceAtLeast(1f)

        // Subtle horizontal guide lines
        for (i in 0..2) {
            val gy = padTop + plotH * (i / 2f)
            canvas.drawLine(padLeft, gy, width - padRight, gy, gridPaint)
        }

        val validTemps = entries.mapNotNull { it.tempC?.let { c -> convertTemp(c) } }
        val minT = validTemps.minOrNull() ?: 0.0
        val maxT = validTemps.maxOrNull() ?: 1.0
        val range = (maxT - minT).coerceAtLeast(2.0)

        val n = entries.size
        val stepX = if (n > 1) plotW / (n - 1) else 0f

        xs.clear()
        ys.clear()
        linePath.reset()
        areaPath.reset()

        var hasStarted = false
        var firstValidX = 0f
        var lastValidX = 0f

        for (i in 0 until n) {
            val x = if (n > 1) padLeft + i * stepX else padLeft + plotW / 2f
            val tVal = entries[i].tempC?.let { convertTemp(it) }
            xs.add(x)
            if (tVal != null) {
                val ratio = ((tVal - minT) / range).toFloat().coerceIn(0f, 1f)
                val y = padTop + plotH * (1f - ratio)
                ys.add(y)
                if (!hasStarted) {
                    linePath.moveTo(x, y)
                    areaPath.moveTo(x, padTop + plotH)
                    areaPath.lineTo(x, y)
                    firstValidX = x
                    hasStarted = true
                } else {
                    val prevX = xs[i - 1]
                    val prevY = ys[i - 1]
                    if (prevY.isFinite()) {
                        val cx = (prevX + x) / 2f
                        linePath.cubicTo(cx, prevY, cx, y, x, y)
                        areaPath.cubicTo(cx, prevY, cx, y, x, y)
                    } else {
                        linePath.moveTo(x, y)
                        areaPath.lineTo(x, y)
                    }
                }
                lastValidX = x
            } else {
                ys.add(Float.NaN)
            }
        }

        if (hasStarted && lastValidX > firstValidX) {
            areaPath.lineTo(lastValidX, padTop + plotH)
            areaPath.close()
            canvas.drawPath(areaPath, areaPaint)
            canvas.drawPath(linePath, linePaint)
        }

        val axisY = height - 8f * density
        for (i in 0 until n) {
            val e = entries[i]
            val x = xs[i]
            val y = ys[i]

            if (y.isFinite()) {
                val radius = if (e.isNow) 5.5f * density else 3.6f * density
                canvas.drawCircle(x, y, radius, dotFillPaint)
                if (e.isNow) {
                    canvas.drawCircle(x, y, 2.4f * density, dotInnerPaint)
                }
                val tempLabel = e.tempC?.let {
                    String.format(Locale.getDefault(), "%.1f°", convertTemp(it))
                } ?: "--"
                canvas.drawText(tempLabel, x, y - 10f * density, valueTextPaint)
            }

            canvas.drawText(
                e.label,
                x,
                axisY,
                if (e.isNow) nowAxisTextPaint else axisTextPaint
            )
        }
    }

    private fun convertTemp(celsius: Double): Double =
        if (useFahrenheit) celsius * 9.0 / 5.0 + 32.0 else celsius
}
