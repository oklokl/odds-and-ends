package com.krdondon.txt.pdf

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.util.LruCache
import kotlin.math.sqrt

sealed interface PdfCacheKey {
    val pageIndex: Int

    data class BasePage(
        override val pageIndex: Int,
        val viewportWidthPx: Int,
        val viewportHeightPx: Int,
        val backgroundColorArgb: Int
    ) : PdfCacheKey

    data class Tile(
        override val pageIndex: Int,
        val tierScaleMilli: Int,
        val col: Int,
        val row: Int,
        val widthPx: Int,
        val heightPx: Int,
        val gridW: Int,
        val gridH: Int,
        val backgroundColorArgb: Int
    ) : PdfCacheKey
}

data class RenderedBasePage(
    val bitmap: Bitmap,
    val pageWidthPt: Float,
    val pageHeightPt: Float
)

data class RenderedTile(
    val spec: TileSpec,
    val bitmap: Bitmap
)

/**
 * Byte-bounded LRU cache holding both base page bitmaps and high-resolution zoom tiles.
 *
 * Never calls Bitmap.recycle() on evicted entries so in-flight Canvas draws cannot crash;
 * instead, strong references are dropped on eviction, page change, and ON_STOP so Android
 * reclaims native bitmap memory safely.
 */
class PdfBitmapCache(
    maxBytes: Int = defaultCacheBytes()
) {
    private val lock = Any()
    private val cache = object : LruCache<PdfCacheKey, Bitmap>(maxBytes.coerceAtLeast(8 * 1024 * 1024)) {
        override fun sizeOf(key: PdfCacheKey, value: Bitmap): Int {
            return value.allocationByteCount.coerceAtLeast(1)
        }
    }

    fun get(key: PdfCacheKey): Bitmap? = synchronized(lock) { cache.get(key) }

    fun put(key: PdfCacheKey, bitmap: Bitmap) {
        synchronized(lock) {
            cache.put(key, bitmap)
        }
    }

    fun evictTilesExceptPage(keepPageIndex: Int) {
        synchronized(lock) {
            val snapshot = cache.snapshot()
            for (key in snapshot.keys) {
                if (key is PdfCacheKey.Tile && key.pageIndex != keepPageIndex) {
                    cache.remove(key)
                }
            }
        }
    }

    fun evictAllTiles() {
        synchronized(lock) {
            val snapshot = cache.snapshot()
            for (key in snapshot.keys) {
                if (key is PdfCacheKey.Tile) {
                    cache.remove(key)
                }
            }
        }
    }

    fun evictAll() {
        synchronized(lock) {
            cache.evictAll()
        }
    }

    fun currentBytes(): Int = synchronized(lock) { cache.size() }

    fun maxBytes(): Int = synchronized(lock) { cache.maxSize() }

    companion object {
        fun defaultCacheBytes(): Int {
            val maxMemory = Runtime.getRuntime().maxMemory()
            val budget = maxMemory / 6L
            return budget.coerceIn(20L * 1024 * 1024, 48L * 1024 * 1024).toInt()
        }
    }
}

fun renderBasePageToBitmap(
    renderer: PdfRenderer,
    isClosed: () -> Boolean,
    pageIndex: Int,
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    renderScale: Float = PDF_BASE_RENDER_SCALE,
    backgroundColorArgb: Int
): RenderedBasePage? {
    synchronized(renderer) {
        if (isClosed()) return null
        val page = renderer.openPage(pageIndex)
        try {
            val pageWidth = page.width.coerceAtLeast(1)
            val pageHeight = page.height.coerceAtLeast(1)

            val fitted = computeFittedPageRect(
                pageWidthPt = pageWidth.toFloat(),
                pageHeightPt = pageHeight.toFloat(),
                containerW = viewportWidthPx.coerceAtLeast(1).toFloat(),
                containerH = viewportHeightPx.coerceAtLeast(1).toFloat()
            )
            val aspect = pageHeight.toDouble() / pageWidth.toDouble()
            var width = (fitted.dispW * renderScale).toInt().coerceAtLeast(1)
            var height = (width * aspect).toInt().coerceAtLeast(1)

            val requestedPixels = width.toLong() * height.toLong()
            if (requestedPixels > MAX_PDF_BITMAP_PIXELS) {
                val scale = sqrt(MAX_PDF_BITMAP_PIXELS.toDouble() / requestedPixels.toDouble())
                width = (width * scale).toInt().coerceAtLeast(1)
                height = (height * scale).toInt().coerceAtLeast(1)
            }

            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(backgroundColorArgb)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return RenderedBasePage(
                bitmap = bitmap,
                pageWidthPt = pageWidth.toFloat(),
                pageHeightPt = pageHeight.toFloat()
            )
        } finally {
            page.close()
        }
    }
}

fun renderTileToBitmap(
    renderer: PdfRenderer,
    isClosed: () -> Boolean,
    pageIndex: Int,
    spec: TileSpec,
    backgroundColorArgb: Int
): Bitmap? {
    if (spec.widthPx <= 0 || spec.heightPx <= 0 || spec.gridW <= 0 || spec.gridH <= 0) return null
    synchronized(renderer) {
        if (isClosed()) return null
        val page = renderer.openPage(pageIndex)
        try {
            val pageW = page.width.coerceAtLeast(1).toFloat()
            val pageH = page.height.coerceAtLeast(1).toFloat()

            val bitmap = Bitmap.createBitmap(spec.widthPx, spec.heightPx, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(backgroundColorArgb)

            val matrix = Matrix().apply {
                setScale(spec.gridW.toFloat() / pageW, spec.gridH.toFloat() / pageH)
                postTranslate(-spec.leftPx.toFloat(), -spec.topPx.toFloat())
            }
            val clip = Rect(0, 0, spec.widthPx, spec.heightPx)
            page.render(bitmap, clip, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bitmap
        } finally {
            page.close()
        }
    }
}
