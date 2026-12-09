package com.krdonon.wweather

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Dual-line trend chart showing daily high and low temperatures across up to 16 days.
 */
class DailyTemperatureChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    data class Entry(
        val dateLabel: String,
        val minC: Double?,
        val maxC: Double?
    )

    private var entries: List<Entry> = emptyList()
    private var useFahrenheit: Boolean = false

    private val density = resources.displayMetrics.density
    private val minStepPx = 58f * density
    private val chartHeightPx = (182f * density).roundToInt()

    private val maxColor = ContextCompat.getColor(context, R.color.forecast_chart_line_max)
    private val minColor = ContextCompat.getColor(context, R.color.forecast_chart_line_secondary)
    private val gridColor = ContextCompat.getColor(context, R.color.forecast_chart_grid)
    private val textMuted = ContextCompat.getColor(context, R.color.forecast_text_muted)

    private val maxLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = maxColor
        strokeWidth = 2.6f * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val minLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = minColor
        strokeWidth = 2.6f * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val maxDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = maxColor
        style = Paint.Style.FILL
    }

    private val minDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = minColor
        style = Paint.Style.FILL
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = gridColor
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }

    private fun sp(value: Float): Float = android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP,
        value,
        resources.displayMetrics
    )

    private val maxLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = maxColor
        textSize = sp(11.5f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val minLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = minColor
        textSize = sp(11.5f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val axisTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textMuted
        textSize = sp(11f)
        textAlign = Paint.Align.CENTER
    }

    private val maxPath = Path()
    private val minPath = Path()
    private val maxYs = mutableListOf<Float>()
    private val minYs = mutableListOf<Float>()
    private val xs = mutableListOf<Float>()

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
        val padBottom = 42f * density

        val plotW = (width - padLeft - padRight).coerceAtLeast(1f)
        val plotH = (height - padTop - padBottom).coerceAtLeast(1f)

        for (i in 0..2) {
            val gy = padTop + plotH * (i / 2f)
            canvas.drawLine(padLeft, gy, width - padRight, gy, gridPaint)
        }

        val allValues = entries.flatMap { e ->
            listOfNotNull(e.minC?.let { convertTemp(it) }, e.maxC?.let { convertTemp(it) })
        }
        val globalMin = allValues.minOrNull() ?: 0.0
        val globalMax = allValues.maxOrNull() ?: 1.0
        val range = (globalMax - globalMin).coerceAtLeast(3.0)

        val n = entries.size
        val stepX = if (n > 1) plotW / (n - 1) else 0f

        maxPath.reset()
        minPath.reset()

        var maxStarted = false
        var minStarted = false
        var prevMaxX = 0f
        var prevMaxY = 0f
        var prevMinX = 0f
        var prevMinY = 0f

        maxYs.clear()
        minYs.clear()
        xs.clear()

        for (i in 0 until n) {
            val x = if (n > 1) padLeft + i * stepX else padLeft + plotW / 2f
            xs.add(x)

            val maxV = entries[i].maxC?.let { convertTemp(it) }
            if (maxV != null) {
                val y = padTop + plotH * (1f - ((maxV - globalMin) / range).toFloat().coerceIn(0f, 1f))
                maxYs.add(y)
                if (!maxStarted) {
                    maxPath.moveTo(x, y)
                    maxStarted = true
                } else {
                    val cx = (prevMaxX + x) / 2f
                    maxPath.cubicTo(cx, prevMaxY, cx, y, x, y)
                }
                prevMaxX = x
                prevMaxY = y
            } else {
                maxYs.add(Float.NaN)
            }

            val minV = entries[i].minC?.let { convertTemp(it) }
            if (minV != null) {
                val y = padTop + plotH * (1f - ((minV - globalMin) / range).toFloat().coerceIn(0f, 1f))
                minYs.add(y)
                if (!minStarted) {
                    minPath.moveTo(x, y)
                    minStarted = true
                } else {
                    val cx = (prevMinX + x) / 2f
                    minPath.cubicTo(cx, prevMinY, cx, y, x, y)
                }
                prevMinX = x
                prevMinY = y
            } else {
                minYs.add(Float.NaN)
            }
        }

        if (maxStarted) canvas.drawPath(maxPath, maxLinePaint)
        if (minStarted) canvas.drawPath(minPath, minLinePaint)

        val axisY = height - 8f * density
        val dotRadius = 3.4f * density

        for (i in 0 until n) {
            val x = xs[i]
            val maxY = maxYs[i]
            val minY = minYs[i]
            if (maxY.isFinite()) {
                canvas.drawCircle(x, maxY, dotRadius, maxDotPaint)
                val label = entries[i].maxC?.let {
                    String.format(Locale.getDefault(), "%.1f°", convertTemp(it))
                } ?: "--"
                canvas.drawText(label, x, maxY - 9f * density, maxLabelPaint)
            }
            if (minY.isFinite()) {
                canvas.drawCircle(x, minY, dotRadius, minDotPaint)
                val label = entries[i].minC?.let {
                    String.format(Locale.getDefault(), "%.1f°", convertTemp(it))
                } ?: "--"
                canvas.drawText(label, x, minY + 17f * density, minLabelPaint)
            }
            canvas.drawText(entries[i].dateLabel, x, axisY, axisTextPaint)
        }
    }

    private fun convertTemp(celsius: Double): Double =
        if (useFahrenheit) celsius * 9.0 / 5.0 + 32.0 else celsius
}
