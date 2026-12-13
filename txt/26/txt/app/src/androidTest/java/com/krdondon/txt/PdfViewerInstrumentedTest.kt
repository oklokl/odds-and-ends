package com.krdondon.txt

import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.krdondon.txt.pdf.PDF_TILE_SIZE_PX
import com.krdondon.txt.pdf.PdfBitmapCache
import com.krdondon.txt.pdf.PdfCacheKey
import com.krdondon.txt.pdf.computeFittedPageRect
import com.krdondon.txt.pdf.computeVisibleTiles
import com.krdondon.txt.pdf.extractPageTextLayout
import com.krdondon.txt.pdf.renderBasePageToBitmap
import com.krdondon.txt.pdf.renderTileToBitmap
import com.krdondon.txt.ui.screens.PdfViewerScreen
import com.krdondon.txt.ui.theme.TxtTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class PdfViewerInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
    private val testContext = InstrumentationRegistry.getInstrumentation().context

    private fun copySamplePdfToCache(fileName: String = "lorem-ipsum-10pages.pdf"): File {
        val outFile = File(targetContext.cacheDir, "ui_test_$fileName")
        testContext.assets.open(fileName).use { input ->
            FileOutputStream(outFile).use { output ->
                input.copyTo(output)
            }
        }
        return outFile
    }

    @Test
    fun tiledRendering_rendersSharp500PercentTiles_andRespectsCacheBudget() {
        val pdfFile = copySamplePdfToCache()
        val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(pfd)

        try {
            val base = renderBasePageToBitmap(
                renderer = renderer,
                isClosed = { false },
                pageIndex = 0,
                viewportWidthPx = 1080,
                viewportHeightPx = 1920,
                backgroundColorArgb = Color.WHITE
            )
            assertNotNull(base)

            val fitted = computeFittedPageRect(
                base!!.pageWidthPt,
                base.pageHeightPt,
                1080f,
                1920f
            )
            val tiles = computeVisibleTiles(
                fitted = fitted,
                scale = 5.0f,
                offset = Offset.Zero,
                containerW = 1080f,
                containerH = 1920f,
                tierScale = 5.0f,
                tileSizePx = PDF_TILE_SIZE_PX
            )
            assertTrue(tiles.isNotEmpty())

            val cache = PdfBitmapCache(maxBytes = 12 * 1024 * 1024)
            for (spec in tiles) {
                val tileBmp = renderTileToBitmap(
                    renderer = renderer,
                    isClosed = { false },
                    pageIndex = 0,
                    spec = spec,
                    backgroundColorArgb = Color.WHITE
                )
                assertNotNull(tileBmp)
                assertEquals(spec.widthPx, tileBmp!!.width)
                assertEquals(spec.heightPx, tileBmp.height)
                assertFalse(tileBmp.isRecycled)

                cache.put(
                    PdfCacheKey.Tile(
                        pageIndex = 0,
                        tierScaleMilli = spec.tierScaleMilli,
                        col = spec.col,
                        row = spec.row,
                        widthPx = spec.widthPx,
                        heightPx = spec.heightPx,
                        gridW = spec.gridW,
                        gridH = spec.gridH,
                        backgroundColorArgb = Color.WHITE
                    ),
                    tileBmp
                )
            }

            assertTrue(cache.currentBytes() <= cache.maxBytes())
            cache.evictTilesExceptPage(keepPageIndex = 1)
            assertEquals(0, cache.currentBytes())

            // Closed guard should safely return null without throwing
            assertNull(
                renderTileToBitmap(
                    renderer = renderer,
                    isClosed = { true },
                    pageIndex = 0,
                    spec = tiles.first(),
                    backgroundColorArgb = Color.WHITE
                )
            )
        } finally {
            renderer.close()
            pfd.close()
            pdfFile.delete()
        }
    }

    @Test
    fun textLayoutExtractor_producesTopOriginCoordinates() = runBlocking {
        val pdfFile = copySamplePdfToCache()
        try {
            val layout = extractPageTextLayout(
                context = targetContext,
                uri = Uri.fromFile(pdfFile),
                unlockedFile = pdfFile,
                pageIndex = 0
            )
            assertTrue(layout.chars.isNotEmpty())
            val firstChar = layout.chars.first()
            assertTrue(
                "First char yTopPt (${firstChar.yTopPt}) should be in top half of page (${layout.pageHeightPt})",
                firstChar.yTopPt < layout.pageHeightPt / 2f
            )
        } finally {
            pdfFile.delete()
        }
    }

    @Test
    fun pdfViewerScreen_navigationButtonsAndFourWaySwipesWork() {
        val pdfFile = copySamplePdfToCache()
        val uri = Uri.fromFile(pdfFile)

        try {
            composeRule.setContent {
                TxtTheme {
                    PdfViewerScreen(
                        pdfUri = uri,
                        title = "Sample PDF",
                        onBack = {}
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithText("1 / 10").fetchSemanticsNodes().isNotEmpty()
            }

            // First page boundary: swipe left (previous) stays on page 1
            composeRule.onRoot().performTouchInput { swipeLeft() }
            composeRule.waitForIdle()
            composeRule.onAllNodesWithText("1 / 10").onFirst().assertIsDisplayed()

            // Swipe right -> Next page (2 / 10)
            composeRule.onRoot().performTouchInput { swipeRight() }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithText("2 / 10").fetchSemanticsNodes().isNotEmpty()
            }

            // Swipe left -> Previous page (1 / 10)
            composeRule.onRoot().performTouchInput { swipeLeft() }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithText("1 / 10").fetchSemanticsNodes().isNotEmpty()
            }

            // Swipe up -> Next page (2 / 10)
            composeRule.onRoot().performTouchInput { swipeUp() }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithText("2 / 10").fetchSemanticsNodes().isNotEmpty()
            }

            // Swipe down -> Previous page (1 / 10)
            composeRule.onRoot().performTouchInput { swipeDown() }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithText("1 / 10").fetchSemanticsNodes().isNotEmpty()
            }

            // Existing bottom buttons still work
            composeRule.onNodeWithText("▶").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithText("2 / 10").fetchSemanticsNodes().isNotEmpty()
            }

            composeRule.onNodeWithText("◀").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithText("1 / 10").fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            pdfFile.delete()
        }
    }
}
