package com.krdondon.txt.pdf

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * PdfRenderer(비트맵 렌더링) 위에서 "부분 선택"을 구현하기 위해,
 * PDFBox로 각 글자의 위치(바운딩 박스)를 추출한다.
 *
 * 주의:
 * - PDF의 텍스트 레이어가 없는(스캔본) 문서는 chars가 비어 있을 수 있다.
 * - PdfRenderer와 동일한 시각적 좌표계(cropBox + page.rotation 반영, top-left 원점)로 정규화한다.
 */
data class PageTextLayout(
    val pageWidthPt: Float,
    val pageHeightPt: Float,
    val chars: List<CharBox>
)

data class CharBox(
    val index: Int,
    val text: String,
    /** left/top/width/height in PDF points, with top-origin coordinate (0,0 = top-left) */
    val xPt: Float,
    val yTopPt: Float,
    val wPt: Float,
    val hPt: Float
)

suspend fun extractPageTextLayout(
    context: Context,
    uri: Uri,
    unlockedFile: File? = null,
    pageIndex: Int
): PageTextLayout = withContext(Dispatchers.IO) {
    PDFBoxResourceLoader.init(context.applicationContext)

    val doc = if (unlockedFile != null && unlockedFile.exists()) {
        PDDocument.load(unlockedFile)
    } else {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Cannot open input stream for: $uri")
        input.use { PDDocument.load(it) }
    }

    doc.use { docInUse ->
        extractPageTextLayoutFromDocument(docInUse, pageIndex)
    }
}

internal fun extractPageTextLayoutFromDocument(
    docInUse: PDDocument,
    pageIndex: Int
): PageTextLayout {
    val page = docInUse.getPage(pageIndex)
    val cropBox = page.cropBox ?: page.mediaBox
    val rotation = ((page.rotation % 360) + 360) % 360
    val visualW = if (rotation == 90 || rotation == 270) cropBox.height else cropBox.width
    val visualH = if (rotation == 90 || rotation == 270) cropBox.width else cropBox.height

    val out = ArrayList<CharBox>(8_000)
    var i = 0

    val stripper = object : PDFTextStripper() {
        override fun processTextPosition(text: TextPosition) {
            val unicode = text.unicode ?: return
            if (unicode.isEmpty()) return

            // TextPosition.x / TextPosition.y are already adjusted for cropBox and pageRotation
            // with (0, 0) at top-left and y pointing to the baseline.
            val x = text.x.coerceIn(0f, visualW)
            val baselineY = text.y
            val rawW = if (text.width > 0.1f) text.width else text.fontSizeInPt
            val w = rawW.coerceAtLeast(1f)
            val rawH = text.height.coerceAtLeast(text.fontSizeInPt * 0.75f).coerceAtLeast(1f)

            val yTop = (baselineY - rawH * 0.9f).coerceIn(0f, visualH)
            val h = (rawH * 1.15f).coerceAtLeast(1f).coerceAtMost((visualH - yTop).coerceAtLeast(1f))

            out.add(
                CharBox(
                    index = i++,
                    text = unicode,
                    xPt = x,
                    yTopPt = yTop,
                    wPt = w,
                    hPt = h
                )
            )
        }
    }

    val pageNo = pageIndex + 1
    stripper.startPage = pageNo
    stripper.endPage = pageNo
    stripper.getText(docInUse)

    return PageTextLayout(
        pageWidthPt = visualW,
        pageHeightPt = visualH,
        chars = out
    )
}
