package com.krdondon.txt.pdf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

const val PDF_TILE_SIZE_PX = 512
const val MIN_PDF_ZOOM = 1f
const val MAX_PDF_ZOOM = 5f
const val PDF_ZOOM_ACTIVE_THRESHOLD = 1.01f
const val PDF_BASE_RENDER_SCALE = 1.5f
const val MAX_PDF_BITMAP_PIXELS = 4_000_000L

data class FittedPageRect(
    val dispW: Float,
    val dispH: Float,
    val padX: Float,
    val padY: Float
) {
    val isValid: Boolean get() = dispW > 0f && dispH > 0f
}

data class TileSpec(
    val tierScale: Float,
    val col: Int,
    val row: Int,
    val leftPx: Int,
    val topPx: Int,
    val widthPx: Int,
    val heightPx: Int,
    val gridW: Int,
    val gridH: Int
) {
    val tierScaleMilli: Int get() = (tierScale * 1000f).roundToInt()
}

enum class PageTurnDirection {
    PREVIOUS,
    NEXT
}

data class EdgeClampSnapshot(
    val atLeftSwipeEdge: Boolean,
    val atRightSwipeEdge: Boolean,
    val atUpSwipeEdge: Boolean,
    val atDownSwipeEdge: Boolean
)

fun computeFittedPageRect(
    pageWidthPt: Float,
    pageHeightPt: Float,
    containerW: Float,
    containerH: Float
): FittedPageRect {
    if (pageWidthPt <= 0f || pageHeightPt <= 0f || containerW <= 0f || containerH <= 0f) {
        return FittedPageRect(0f, 0f, 0f, 0f)
    }
    val fitScale = min(containerW / pageWidthPt, containerH / pageHeightPt)
    val dispW = pageWidthPt * fitScale
    val dispH = pageHeightPt * fitScale
    val padX = (containerW - dispW) / 2f
    val padY = (containerH - dispH) / 2f
    return FittedPageRect(dispW = dispW, dispH = dispH, padX = padX, padY = padY)
}

fun computePanBounds(
    fitted: FittedPageRect,
    scale: Float,
    containerW: Float,
    containerH: Float
): Offset {
    if (!fitted.isValid || scale <= PDF_ZOOM_ACTIVE_THRESHOLD) return Offset.Zero
    val maxX = ((fitted.dispW * scale - containerW) / 2f).coerceAtLeast(0f)
    val maxY = ((fitted.dispH * scale - containerH) / 2f).coerceAtLeast(0f)
    return Offset(maxX, maxY)
}

fun clampPanOffset(offset: Offset, maxBounds: Offset): Offset {
    return Offset(
        x = offset.x.coerceIn(-maxBounds.x, maxBounds.x),
        y = offset.y.coerceIn(-maxBounds.y, maxBounds.y)
    )
}

fun computePinchZoomTransform(
    currentScale: Float,
    currentOffset: Offset,
    centroid: Offset,
    pan: Offset,
    zoom: Float,
    containerW: Float,
    containerH: Float,
    fitted: FittedPageRect
): Pair<Float, Offset> {
    val oldScale = currentScale.coerceIn(MIN_PDF_ZOOM, MAX_PDF_ZOOM)
    val newScale = (oldScale * zoom).coerceIn(MIN_PDF_ZOOM, MAX_PDF_ZOOM)
    if (newScale <= PDF_ZOOM_ACTIVE_THRESHOLD) {
        return MIN_PDF_ZOOM to Offset.Zero
    }

    val actualZoom = newScale / oldScale
    val center = Offset(containerW / 2f, containerH / 2f)
    val rawOffset = (centroid - center) * (1f - actualZoom) + currentOffset * actualZoom + pan
    val bounds = computePanBounds(fitted, newScale, containerW, containerH)
    return newScale to clampPanOffset(rawOffset, bounds)
}

/**
 * Inverse of Compose graphicsLayer with default TransformOrigin.Center:
 * screen = (content - center) * scale + center + offset
 */
fun screenToContent(
    screenPos: Offset,
    scale: Float,
    offset: Offset,
    containerW: Float,
    containerH: Float
): Offset {
    val safeScale = scale.coerceAtLeast(0.01f)
    val centerX = containerW / 2f
    val centerY = containerH / 2f
    return Offset(
        x = (screenPos.x - centerX - offset.x) / safeScale + centerX,
        y = (screenPos.y - centerY - offset.y) / safeScale + centerY
    )
}

fun contentToScreen(
    contentPos: Offset,
    scale: Float,
    offset: Offset,
    containerW: Float,
    containerH: Float
): Offset {
    val centerX = containerW / 2f
    val centerY = containerH / 2f
    return Offset(
        x = (contentPos.x - centerX) * scale + centerX + offset.x,
        y = (contentPos.y - centerY) * scale + centerY + offset.y
    )
}

fun charBoxToContentRect(
    cb: CharBox,
    pageWidthPt: Float,
    pageHeightPt: Float,
    fitted: FittedPageRect
): Rect {
    if (!fitted.isValid || pageWidthPt <= 0f || pageHeightPt <= 0f) return Rect.Zero
    val left = fitted.padX + (cb.xPt / pageWidthPt) * fitted.dispW
    val top = fitted.padY + (cb.yTopPt / pageHeightPt) * fitted.dispH
    val width = (cb.wPt / pageWidthPt) * fitted.dispW
    val height = (cb.hPt / pageHeightPt) * fitted.dispH
    return Rect(left, top, left + width, top + height)
}

/**
 * Returns the quantized tile zoom tier if high-resolution tile rendering is needed,
 * or null if the base bitmap already provides sufficient sharpness.
 */
fun quantizeRenderScale(
    scale: Float,
    baseEffectiveScale: Float
): Float? {
    val clampedScale = scale.coerceIn(MIN_PDF_ZOOM, MAX_PDF_ZOOM)
    if (clampedScale <= 1.05f && baseEffectiveScale >= 1.0f) return null
    if (baseEffectiveScale >= clampedScale * 0.96f) return null
    return (ceil(clampedScale * 2f) / 2f).coerceIn(1.5f, MAX_PDF_ZOOM)
}

fun computeVisibleTiles(
    fitted: FittedPageRect,
    scale: Float,
    offset: Offset,
    containerW: Float,
    containerH: Float,
    tierScale: Float,
    tileSizePx: Int = PDF_TILE_SIZE_PX
): List<TileSpec> {
    if (!fitted.isValid || containerW <= 0f || containerH <= 0f || tierScale <= 0f) {
        return emptyList()
    }

    val topLeftContent = screenToContent(Offset.Zero, scale, offset, containerW, containerH)
    val bottomRightContent = screenToContent(Offset(containerW, containerH), scale, offset, containerW, containerH)

    val normLeft = ((topLeftContent.x - fitted.padX) / fitted.dispW).coerceIn(0f, 1f)
    val normTop = ((topLeftContent.y - fitted.padY) / fitted.dispH).coerceIn(0f, 1f)
    val normRight = ((bottomRightContent.x - fitted.padX) / fitted.dispW).coerceIn(0f, 1f)
    val normBottom = ((bottomRightContent.y - fitted.padY) / fitted.dispH).coerceIn(0f, 1f)

    if (normRight <= normLeft || normBottom <= normTop) return emptyList()

    val gridW = (fitted.dispW * tierScale).roundToInt().coerceAtLeast(1)
    val gridH = (fitted.dispH * tierScale).roundToInt().coerceAtLeast(1)

    val cols = (gridW + tileSizePx - 1) / tileSizePx
    val rows = (gridH + tileSizePx - 1) / tileSizePx

    val minCol = floor(normLeft * gridW / tileSizePx.toFloat()).toInt().coerceIn(0, cols - 1)
    val maxCol = floor((normRight * gridW - 0.001f).coerceAtLeast(0f) / tileSizePx.toFloat())
        .toInt().coerceIn(minCol, cols - 1)
    val minRow = floor(normTop * gridH / tileSizePx.toFloat()).toInt().coerceIn(0, rows - 1)
    val maxRow = floor((normBottom * gridH - 0.001f).coerceAtLeast(0f) / tileSizePx.toFloat())
        .toInt().coerceIn(minRow, rows - 1)

    val centerCol = (minCol + maxCol) / 2f
    val centerRow = (minRow + maxRow) / 2f

    val tiles = ArrayList<TileSpec>((maxCol - minCol + 1) * (maxRow - minRow + 1))
    for (row in minRow..maxRow) {
        val topPx = row * tileSizePx
        val bottomPx = min(topPx + tileSizePx, gridH)
        val tileH = bottomPx - topPx
        if (tileH <= 0) continue

        for (col in minCol..maxCol) {
            val leftPx = col * tileSizePx
            val rightPx = min(leftPx + tileSizePx, gridW)
            val tileW = rightPx - leftPx
            if (tileW <= 0) continue

            tiles.add(
                TileSpec(
                    tierScale = tierScale,
                    col = col,
                    row = row,
                    leftPx = leftPx,
                    topPx = topPx,
                    widthPx = tileW,
                    heightPx = tileH,
                    gridW = gridW,
                    gridH = gridH
                )
            )
        }
    }

    // Prioritize center tiles so visible focal area sharpens first
    tiles.sortBy { spec ->
        val dc = spec.col - centerCol
        val dr = spec.row - centerRow
        dc * dc + dr * dr
    }

    return tiles
}

fun snapshotEdgeClamp(
    offset: Offset,
    maxBounds: Offset,
    epsilonPx: Float = 2f
): EdgeClampSnapshot {
    // Moving finger LEFT (dx < 0) pushes offset.x toward -maxX; when offset.x <= -maxX + eps, cannot pan left anymore.
    // Moving finger RIGHT (dx > 0) pushes offset.x toward +maxX; when offset.x >= maxX - eps, cannot pan right anymore.
    // Moving finger UP (dy < 0) pushes offset.y toward -maxY; when offset.y <= -maxY + eps, cannot pan up anymore.
    // Moving finger DOWN (dy > 0) pushes offset.y toward +maxY; when offset.y >= maxY - eps, cannot pan down anymore.
    return EdgeClampSnapshot(
        atLeftSwipeEdge = maxBounds.x <= epsilonPx || offset.x <= -maxBounds.x + epsilonPx,
        atRightSwipeEdge = maxBounds.x <= epsilonPx || offset.x >= maxBounds.x - epsilonPx,
        atUpSwipeEdge = maxBounds.y <= epsilonPx || offset.y <= -maxBounds.y + epsilonPx,
        atDownSwipeEdge = maxBounds.y <= epsilonPx || offset.y >= maxBounds.y - epsilonPx
    )
}

/**
 * Evaluates whether a single-finger swipe should trigger a page turn.
 *
 * Direction mapping (based on finger movement direction):
 * - Swipe left  (dx < 0) -> PREVIOUS
 * - Swipe right (dx > 0) -> NEXT
 * - Swipe up    (dy < 0) -> NEXT
 * - Swipe down  (dy > 0) -> PREVIOUS
 */
fun evaluatePageTurnSwipe(
    totalDrag: Offset,
    velocityPxPerSec: Offset,
    isZoomed: Boolean,
    edgeAtStart: EdgeClampSnapshot,
    pannedDistancePx: Float,
    touchSlopPx: Float,
    minDistancePx: Float,
    flingDistancePx: Float,
    flingVelocityPxPerSec: Float
): PageTurnDirection? {
    if (isZoomed && pannedDistancePx > touchSlopPx) {
        return null
    }

    val absX = abs(totalDrag.x)
    val absY = abs(totalDrag.y)
    if (absX < touchSlopPx && absY < touchSlopPx) return null

    val isHorizontal = absX > absY
    val primaryDelta = if (isHorizontal) totalDrag.x else totalDrag.y
    val primaryVel = if (isHorizontal) velocityPxPerSec.x else velocityPxPerSec.y

    val absDelta = abs(primaryDelta)
    val sameDirectionFling = (primaryDelta * primaryVel) >= 0f && abs(primaryVel) >= flingVelocityPxPerSec
    val passesThreshold = absDelta >= minDistancePx || (absDelta >= flingDistancePx && sameDirectionFling)
    if (!passesThreshold) return null

    return if (isHorizontal) {
        if (primaryDelta < 0f) {
            if (!isZoomed || edgeAtStart.atLeftSwipeEdge) PageTurnDirection.PREVIOUS else null
        } else {
            if (!isZoomed || edgeAtStart.atRightSwipeEdge) PageTurnDirection.NEXT else null
        }
    } else {
        if (primaryDelta < 0f) {
            if (!isZoomed || edgeAtStart.atUpSwipeEdge) PageTurnDirection.NEXT else null
        } else {
            if (!isZoomed || edgeAtStart.atDownSwipeEdge) PageTurnDirection.PREVIOUS else null
        }
    }
}
