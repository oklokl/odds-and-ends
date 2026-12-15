package com.krdonon.timer

import android.view.View
import android.widget.TextView
import kotlin.math.abs

/**
 * Aligns the 4 unit labels (시간, 분, 초, 천분) so each label sits centered
 * directly above its corresponding digit segment in a monospace "HH:MM:SS.mmm" TextView.
 */
object TimeUnitLabelAligner {

    fun attach(
        digitTextView: TextView,
        labelRow: View,
        lblH: View,
        lblM: View,
        lblS: View,
        lblMS: View,
    ) {
        val alignAction = Runnable {
            alignNow(digitTextView, labelRow, lblH, lblM, lblS, lblMS)
        }
        val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            digitTextView.post(alignAction)
        }
        digitTextView.addOnLayoutChangeListener(listener)
        labelRow.addOnLayoutChangeListener(listener)
        digitTextView.post(alignAction)
    }

    fun alignNow(
        digitTextView: TextView,
        labelRow: View,
        lblH: View,
        lblM: View,
        lblS: View,
        lblMS: View,
    ) {
        val layout = digitTextView.layout ?: return
        val text = digitTextView.text ?: return
        if (labelRow.width <= 0 || digitTextView.width <= 0) return

        val firstColon = text.indexOf(':')
        if (firstColon <= 0) return
        val secondColon = text.indexOf(':', firstColon + 1)
        if (secondColon <= firstColon + 1) return
        val dot = text.indexOf('.', secondColon + 1)
        if (dot <= secondColon + 1 || dot >= text.length - 1) return

        val textOffsetX = (digitTextView.left - labelRow.left) + digitTextView.totalPaddingLeft

        fun centerXForTrailingDigit(segmentEnd: Int): Float {
            val digitStart = (segmentEnd - 1).coerceAtLeast(0)
            val s = layout.getPrimaryHorizontal(digitStart)
            val e = if (segmentEnd >= text.length) {
                layout.getLineRight(0)
            } else {
                layout.getPrimaryHorizontal(segmentEnd)
            }
            return textOffsetX + (s + e) * 0.5f
        }

        fun alignLabel(label: View, targetCenterX: Float) {
            if (label.width <= 0) return
            val naturalCenterX = (label.left + label.right) * 0.5f
            val tx = targetCenterX - naturalCenterX
            if (abs(label.translationX - tx) > 0.5f) {
                label.translationX = tx
            }
        }

        alignLabel(lblH, centerXForTrailingDigit(firstColon))
        alignLabel(lblM, centerXForTrailingDigit(secondColon))
        alignLabel(lblS, centerXForTrailingDigit(dot))
        alignLabel(lblMS, centerXForTrailingDigit(text.length))
    }
}
