package com.krdondon.txt.pdf

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfViewerMathTest {

    @Test
    fun computeFittedPageRect_fitsPortraitAndLandscapeWithCenterPadding() {
        val portrait = computeFittedPageRect(
            pageWidthPt = 600f,
            pageHeightPt = 800f,
            containerW = 1000f,
            containerH = 1000f
        )
        assertEquals(750f, portrait.dispW, 0.01f)
        assertEquals(1000f, portrait.dispH, 0.01f)
        assertEquals(125f, portrait.padX, 0.01f)
        assertEquals(0f, portrait.padY, 0.01f)

        val landscape = computeFittedPageRect(
            pageWidthPt = 1000f,
            pageHeightPt = 500f,
            containerW = 1000f,
            containerH = 1000f
        )
        assertEquals(1000f, landscape.dispW, 0.01f)
        assertEquals(500f, landscape.dispH, 0.01f)
        assertEquals(0f, landscape.padX, 0.01f)
        assertEquals(250f, landscape.padY, 0.01f)
    }

    @Test
    fun computePanBounds_usesActualPdfDisplaySize() {
        val fitted = computeFittedPageRect(600f, 1200f, 1000f, 1200f)
        // dispW = 600, dispH = 1200 inside 1000x1200 container
        // At 1.5x zoom: scaled width = 900 <= 1000 -> maxX must be 0
        // scaled height = 1800 > 1200 -> maxY = (1800 - 1200) / 2 = 300
        val bounds15 = computePanBounds(fitted, scale = 1.5f, containerW = 1000f, containerH = 1200f)
        assertEquals(0f, bounds15.x, 0.01f)
        assertEquals(300f, bounds15.y, 0.01f)

        // At 3.0x zoom: scaled width = 1800 -> maxX = 400, scaled height = 3600 -> maxY = 1200
        val bounds30 = computePanBounds(fitted, scale = 3.0f, containerW = 1000f, containerH = 1200f)
        assertEquals(400f, bounds30.x, 0.01f)
        assertEquals(1200f, bounds30.y, 0.01f)
    }

    @Test
    fun screenToContent_and_contentToScreen_roundTripAroundCenter() {
        val containerW = 1080f
        val containerH = 1920f
        val scale = 3.25f
        val offset = Offset(140f, -220f)
        val screenPt = Offset(312f, 845f)

        val contentPt = screenToContent(screenPt, scale, offset, containerW, containerH)
        val backToScreen = contentToScreen(contentPt, scale, offset, containerW, containerH)

        assertEquals(screenPt.x, backToScreen.x, 0.01f)
        assertEquals(screenPt.y, backToScreen.y, 0.01f)
    }

    @Test
    fun computePinchZoomTransform_keepsFocalCentroidPinned() {
        val containerW = 1000f
        val containerH = 1000f
        val fitted = computeFittedPageRect(1000f, 1000f, containerW, containerH)
        val centroid = Offset(750f, 250f)

        val contentBefore = screenToContent(centroid, 1f, Offset.Zero, containerW, containerH)
        val (newScale, newOffset) = computePinchZoomTransform(
            currentScale = 1f,
            currentOffset = Offset.Zero,
            centroid = centroid,
            pan = Offset.Zero,
            zoom = 2f,
            containerW = containerW,
            containerH = containerH,
            fitted = fitted
        )

        assertEquals(2f, newScale, 0.01f)
        val screenAfter = contentToScreen(contentBefore, newScale, newOffset, containerW, containerH)
        assertEquals(centroid.x, screenAfter.x, 0.01f)
        assertEquals(centroid.y, screenAfter.y, 0.01f)
    }

    @Test
    fun quantizeRenderScale_skipsWhenBaseIsSharpEnough_andCapsAtMaxZoom() {
        assertNull(quantizeRenderScale(scale = 1.0f, baseEffectiveScale = 1.5f))
        assertNull(quantizeRenderScale(scale = 1.35f, baseEffectiveScale = 1.5f))
        assertEquals(2.0f, quantizeRenderScale(scale = 1.8f, baseEffectiveScale = 1.5f))
        assertEquals(3.0f, quantizeRenderScale(scale = 3.0f, baseEffectiveScale = 1.5f))
        assertEquals(5.0f, quantizeRenderScale(scale = 5.0f, baseEffectiveScale = 1.5f))
        assertEquals(5.0f, quantizeRenderScale(scale = 6.5f, baseEffectiveScale = 1.5f))
    }

    @Test
    fun computeVisibleTiles_limitsRenderingToVisibleViewport() {
        val containerW = 1000f
        val containerH = 1500f
        val fitted = computeFittedPageRect(500f, 750f, containerW, containerH)
        // At 5x zoom, full grid is 5000 x 7500 -> ~10 x 15 = 150 total tiles,
        // but visible viewport is 1000 x 1500 -> at most ~3 x 4 = 12 visible tiles!
        val visible = computeVisibleTiles(
            fitted = fitted,
            scale = 5f,
            offset = Offset.Zero,
            containerW = containerW,
            containerH = containerH,
            tierScale = 5f,
            tileSizePx = 512
        )

        assertTrue(visible.isNotEmpty())
        assertTrue("Visible tiles should be bounded to viewport (got ${visible.size})", visible.size <= 16)
        assertTrue(visible.all { it.widthPx in 1..512 && it.heightPx in 1..512 })
    }

    @Test
    fun charBoxToContentRect_dependsOnlyOnPagePointsAndFittedContainer() {
        val fitted = computeFittedPageRect(595f, 842f, 1080f, 1920f)
        val cb = CharBox(index = 0, text = "A", xPt = 59.5f, yTopPt = 84.2f, wPt = 11.9f, hPt = 16.84f)
        val rect = charBoxToContentRect(cb, 595f, 842f, fitted)

        assertEquals(fitted.padX + fitted.dispW * 0.1f, rect.left, 0.01f)
        assertEquals(fitted.padY + fitted.dispH * 0.1f, rect.top, 0.01f)
        assertEquals(fitted.dispW * 0.02f, rect.width, 0.01f)
        assertEquals(fitted.dispH * 0.02f, rect.height, 0.01f)
    }

    @Test
    fun evaluatePageTurnSwipe_unzoomedFourDirectionsAndThresholds() {
        val noEdge = EdgeClampSnapshot(false, false, false, false)

        // Left -> PREVIOUS
        assertEquals(
            PageTurnDirection.PREVIOUS,
            evaluatePageTurnSwipe(
                totalDrag = Offset(-180f, 20f),
                velocityPxPerSec = Offset(-300f, 0f),
                isZoomed = false,
                edgeAtStart = noEdge,
                pannedDistancePx = 0f,
                touchSlopPx = 24f,
                minDistancePx = 150f,
                flingDistancePx = 80f,
                flingVelocityPxPerSec = 900f
            )
        )

        // Right -> NEXT
        assertEquals(
            PageTurnDirection.NEXT,
            evaluatePageTurnSwipe(
                totalDrag = Offset(180f, -15f),
                velocityPxPerSec = Offset(300f, 0f),
                isZoomed = false,
                edgeAtStart = noEdge,
                pannedDistancePx = 0f,
                touchSlopPx = 24f,
                minDistancePx = 150f,
                flingDistancePx = 80f,
                flingVelocityPxPerSec = 900f
            )
        )

        // Up -> NEXT
        assertEquals(
            PageTurnDirection.NEXT,
            evaluatePageTurnSwipe(
                totalDrag = Offset(15f, -180f),
                velocityPxPerSec = Offset(0f, -300f),
                isZoomed = false,
                edgeAtStart = noEdge,
                pannedDistancePx = 0f,
                touchSlopPx = 24f,
                minDistancePx = 150f,
                flingDistancePx = 80f,
                flingVelocityPxPerSec = 900f
            )
        )

        // Down -> PREVIOUS
        assertEquals(
            PageTurnDirection.PREVIOUS,
            evaluatePageTurnSwipe(
                totalDrag = Offset(-10f, 180f),
                velocityPxPerSec = Offset(0f, 300f),
                isZoomed = false,
                edgeAtStart = noEdge,
                pannedDistancePx = 0f,
                touchSlopPx = 24f,
                minDistancePx = 150f,
                flingDistancePx = 80f,
                flingVelocityPxPerSec = 900f
            )
        )

        // Micro movement should not trigger
        assertNull(
            evaluatePageTurnSwipe(
                totalDrag = Offset(30f, 10f),
                velocityPxPerSec = Offset(100f, 0f),
                isZoomed = false,
                edgeAtStart = noEdge,
                pannedDistancePx = 0f,
                touchSlopPx = 24f,
                minDistancePx = 150f,
                flingDistancePx = 80f,
                flingVelocityPxPerSec = 900f
            )
        )
    }

    @Test
    fun evaluatePageTurnSwipe_zoomedRequiresEdgeAndNoPanInGesture() {
        val rightEdgeOnly = EdgeClampSnapshot(
            atLeftSwipeEdge = false,
            atRightSwipeEdge = true,
            atUpSwipeEdge = false,
            atDownSwipeEdge = false
        )

        // Zoomed & panned in the same gesture -> must NOT turn page
        assertNull(
            evaluatePageTurnSwipe(
                totalDrag = Offset(220f, 0f),
                velocityPxPerSec = Offset(1200f, 0f),
                isZoomed = true,
                edgeAtStart = rightEdgeOnly,
                pannedDistancePx = 80f,
                touchSlopPx = 24f,
                minDistancePx = 150f,
                flingDistancePx = 80f,
                flingVelocityPxPerSec = 900f
            )
        )

        // Zoomed, already at edge at gesture start, no pan occurred, swiping right -> NEXT
        assertEquals(
            PageTurnDirection.NEXT,
            evaluatePageTurnSwipe(
                totalDrag = Offset(220f, 0f),
                velocityPxPerSec = Offset(1200f, 0f),
                isZoomed = true,
                edgeAtStart = rightEdgeOnly,
                pannedDistancePx = 0f,
                touchSlopPx = 24f,
                minDistancePx = 150f,
                flingDistancePx = 80f,
                flingVelocityPxPerSec = 900f
            )
        )

        // Zoomed, at right edge, swiping left (not at left edge) -> null
        assertNull(
            evaluatePageTurnSwipe(
                totalDrag = Offset(-220f, 0f),
                velocityPxPerSec = Offset(-1200f, 0f),
                isZoomed = true,
                edgeAtStart = rightEdgeOnly,
                pannedDistancePx = 0f,
                touchSlopPx = 24f,
                minDistancePx = 150f,
                flingDistancePx = 80f,
                flingVelocityPxPerSec = 900f
            )
        )
    }
}
