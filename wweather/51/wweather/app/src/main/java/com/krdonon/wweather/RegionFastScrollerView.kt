package com.krdonon.wweather

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Interactive right-side scrollbar/fast-scroller for long region lists.
 * Syncs with RecyclerView scroll position and allows direct dragging to jump to any position.
 */
class RegionFastScrollerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var recyclerView: FastFlingRecyclerView? = null
    private var scrollFraction: Float = 0f
    private var isDragging: Boolean = false
    private var isScrollable: Boolean = false

    private val density = resources.displayMetrics.density
    private val trackWidthPx = 4f * density
    private val thumbWidthPx = 8f * density
    private val thumbHeightPx = 42f * density
    private val verticalPaddingPx = 6f * density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.border_card)
        style = Paint.Style.FILL
    }
    private val thumbIdlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_muted)
        style = Paint.Style.FILL
    }
    private val thumbActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.brand_green)
        style = Paint.Style.FILL
    }
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.white)
        strokeWidth = 1.2f * density
        strokeCap = Paint.Cap.ROUND
    }

    private val trackRect = RectF()
    private val thumbRect = RectF()

    private val scrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
            if (!isDragging) {
                syncFromRecyclerView()
            }
        }
    }

    fun attachTo(rv: FastFlingRecyclerView) {
        recyclerView?.removeOnScrollListener(scrollListener)
        recyclerView = rv
        rv.addOnScrollListener(scrollListener)
        syncFromRecyclerView()
    }

    fun syncFromRecyclerView() {
        val rv = recyclerView ?: return
        val range = rv.computeVerticalScrollRange()
        val extent = rv.computeVerticalScrollExtent()
        val offset = rv.computeVerticalScrollOffset()
        val maxOffset = (range - extent).coerceAtLeast(0)
        isScrollable = maxOffset > 0 && (rv.adapter?.itemCount ?: 0) > 1
        scrollFraction = if (maxOffset > 0) {
            (offset.toFloat() / maxOffset.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!isScrollable) return

        val centerX = width / 2f
        val top = verticalPaddingPx
        val bottom = (height - verticalPaddingPx).coerceAtLeast(top + thumbHeightPx)

        trackRect.set(
            centerX - trackWidthPx / 2f,
            top,
            centerX + trackWidthPx / 2f,
            bottom
        )
        canvas.drawRoundRect(trackRect, trackWidthPx / 2f, trackWidthPx / 2f, trackPaint)

        val travel = (bottom - top - thumbHeightPx).coerceAtLeast(0f)
        val thumbTop = top + travel * scrollFraction
        val activeThumbWidth = if (isDragging) thumbWidthPx + 2f * density else thumbWidthPx
        thumbRect.set(
            centerX - activeThumbWidth / 2f,
            thumbTop,
            centerX + activeThumbWidth / 2f,
            thumbTop + thumbHeightPx
        )
        val paint = if (isDragging) thumbActivePaint else thumbIdlePaint
        canvas.drawRoundRect(thumbRect, activeThumbWidth / 2f, activeThumbWidth / 2f, paint)

        // Subtle grip marks inside thumb
        val midY = thumbRect.centerY()
        val lineHalf = activeThumbWidth * 0.24f
        canvas.drawLine(centerX - lineHalf, midY - 3f * density, centerX + lineHalf, midY - 3f * density, gripPaint)
        canvas.drawLine(centerX - lineHalf, midY, centerX + lineHalf, midY, gripPaint)
        canvas.drawLine(centerX - lineHalf, midY + 3f * density, centerX + lineHalf, midY + 3f * density, gripPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isScrollable) return false
        val rv = recyclerView ?: return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                rv.abortFling()
                isDragging = true
                scrollToTouchY(event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) {
                    scrollToTouchY(event.y)
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDragging) {
                    isDragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    syncFromRecyclerView()
                    invalidate()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun scrollToTouchY(y: Float) {
        val rv = recyclerView ?: return
        val top = verticalPaddingPx
        val bottom = (height - verticalPaddingPx).coerceAtLeast(top + thumbHeightPx)
        val travel = (bottom - top - thumbHeightPx).coerceAtLeast(1f)
        val fraction = ((y - top - thumbHeightPx / 2f) / travel).coerceIn(0f, 1f)
        scrollFraction = fraction

        val itemCount = rv.adapter?.itemCount ?: 0
        if (itemCount <= 1) return
        val lm = rv.layoutManager as? LinearLayoutManager
        val targetPos = (fraction * (itemCount - 1)).toInt().coerceIn(0, itemCount - 1)
        if (lm != null) {
            val offset = if (fraction >= 0.995f) -rv.height else 0
            lm.scrollToPositionWithOffset(targetPos, offset)
        } else {
            rv.scrollToPosition(targetPos)
        }
    }
}
