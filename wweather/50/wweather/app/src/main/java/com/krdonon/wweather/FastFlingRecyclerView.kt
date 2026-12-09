package com.krdonon.wweather

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.OverScroller
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

/**
 * RecyclerView with tunable fast-fling momentum (levels 1..3) and instant touch-to-stop braking.
 */
class FastFlingRecyclerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.recyclerview.R.attr.recyclerViewStyle
) : RecyclerView(context, attrs, defStyleAttr) {

    var sensitivityLevel: Int = 1
        set(value) {
            field = value.coerceIn(1, 3)
        }

    private val overScroller = OverScroller(context)
    private val minFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private val baseFriction = ViewConfiguration.getScrollFriction()

    private var isCustomFlinging = false
    private var lastFlingY = 0
    private var swallowTapAfterBrake = false

    private val flingRunnable = object : Runnable {
        override fun run() {
            if (!isCustomFlinging) return
            if (!overScroller.computeScrollOffset()) {
                abortFling()
                return
            }
            val currentY = overScroller.currY
            val dy = currentY - lastFlingY
            lastFlingY = currentY

            if (dy != 0) {
                val canScroll = canScrollVertically(if (dy > 0) 1 else -1)
                if (!canScroll) {
                    abortFling()
                    return
                }
                scrollBy(0, dy)
                if (!canScrollVertically(if (dy > 0) 1 else -1)) {
                    abortFling()
                    return
                }
            }
            postOnAnimation(this)
        }
    }

    fun abortFling() {
        if (isCustomFlinging) {
            isCustomFlinging = false
            removeCallbacks(flingRunnable)
            if (!overScroller.isFinished) {
                overScroller.abortAnimation()
            }
        }
        stopScroll()
    }

    override fun fling(velocityX: Int, velocityY: Int): Boolean {
        if (abs(velocityY) < minFlingVelocity) {
            return super.fling(velocityX, velocityY)
        }
        val (multiplier, frictionScale, maxVel) = when (sensitivityLevel) {
            3 -> Triple(4.2f, 0.20f, 60_000)
            2 -> Triple(2.6f, 0.36f, 40_000)
            else -> Triple(1.55f, 0.60f, 24_000)
        }
        val boostedVy = (velocityY * multiplier).toInt().coerceIn(-maxVel, maxVel)

        abortFling()
        overScroller.setFriction(baseFriction * frictionScale)
        lastFlingY = 0
        isCustomFlinging = true
        overScroller.fling(0, 0, 0, boostedVy, 0, 0, -4_000_000, 4_000_000)
        postOnAnimation(flingRunnable)
        return true
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swallowTapAfterBrake = false
                if (isCustomFlinging || scrollState == SCROLL_STATE_SETTLING) {
                    abortFling()
                    swallowTapAfterBrake = true
                    super.onInterceptTouchEvent(e)
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(e)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN && isCustomFlinging) {
            abortFling()
        }
        if (swallowTapAfterBrake && e.actionMasked == MotionEvent.ACTION_UP) {
            swallowTapAfterBrake = false
            // Consume the tap that stopped the fast scroll so it doesn't accidentally pick a passing row.
            e.action = MotionEvent.ACTION_CANCEL
        }
        return super.onTouchEvent(e)
    }

    override fun onDetachedFromWindow() {
        abortFling()
        super.onDetachedFromWindow()
    }
}
