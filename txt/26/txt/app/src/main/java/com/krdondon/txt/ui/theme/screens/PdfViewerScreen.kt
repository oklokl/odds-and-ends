package com.krdondon.txt.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.TextSnippet
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.krdondon.txt.pdf.MIN_PDF_ZOOM
import com.krdondon.txt.pdf.PDF_BASE_RENDER_SCALE
import com.krdondon.txt.pdf.PDF_ZOOM_ACTIVE_THRESHOLD
import com.krdondon.txt.pdf.PageTextLayout
import com.krdondon.txt.pdf.PageTurnDirection
import com.krdondon.txt.pdf.PdfBitmapCache
import com.krdondon.txt.pdf.PdfCacheKey
import com.krdondon.txt.pdf.RenderedBasePage
import com.krdondon.txt.pdf.RenderedTile
import com.krdondon.txt.pdf.charBoxToContentRect
import com.krdondon.txt.pdf.clampPanOffset
import com.krdondon.txt.pdf.computeFittedPageRect
import com.krdondon.txt.pdf.computePanBounds
import com.krdondon.txt.pdf.computePinchZoomTransform
import com.krdondon.txt.pdf.computeVisibleTiles
import com.krdondon.txt.pdf.contentToScreen
import com.krdondon.txt.pdf.evaluatePageTurnSwipe
import com.krdondon.txt.pdf.extractPageTextLayout
import com.krdondon.txt.pdf.quantizeRenderScale
import com.krdondon.txt.pdf.renderBasePageToBitmap
import com.krdondon.txt.pdf.renderTileToBitmap
import com.krdondon.txt.pdf.screenToContent
import com.krdondon.txt.pdf.snapshotEdgeClamp
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

private const val TILE_RENDER_DEBOUNCE_MS = 180L

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PdfViewerScreen(
    pdfUri: Uri,
    title: String,
    onBack: () -> Unit,
    onResolvedUri: ((Uri) -> Unit)? = null
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var handle by remember { mutableStateOf<PdfHandle?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }

    // 현재 페이지/총 페이지 (상단바 및 텍스트 보기용)
    var currentPageIndex by remember { mutableIntStateOf(0) }
    var totalPages by remember { mutableIntStateOf(0) }

    // ===== 텍스트 보기(선택/복사) 바텀시트 상태 =====
    val clipboard = LocalClipboardManager.current
    var showTextSheet by remember { mutableStateOf(false) }
    var sheetPageIndex by remember { mutableIntStateOf(0) }
    var extractedText by remember { mutableStateOf<String?>(null) }
    var extractingText by remember { mutableStateOf(false) }

    // ===== 암호 입력 다이얼로그 상태 =====
    var showPasswordDialog by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var passwordError by remember { mutableStateOf<String?>(null) }

    // NOTE: pdfUri가 바뀌면 currentUri도 초기화
    var currentUri by remember(pdfUri) { mutableStateOf(pdfUri) }

    // SAF 재선택(권한 재확보) 플로우
    var needSafReopen by remember { mutableStateOf(false) }
    var safLaunchedOnce by remember { mutableStateOf(false) }

    val reopenPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri: Uri? ->
        if (pickedUri == null) {
            error = "파일 선택이 취소되었습니다."
            needSafReopen = false
            safLaunchedOnce = false
            return@rememberLauncherForActivityResult
        }

        try {
            context.contentResolver.takePersistableUriPermission(
                pickedUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Throwable) { }

        currentUri = pickedUri
        needSafReopen = false
        safLaunchedOnce = false

        onResolvedUri?.invoke(pickedUri)
    }

    LaunchedEffect(currentUri) {
        loading = true
        error = null
        showPasswordDialog = false
        password = ""
        passwordError = null
        needSafReopen = false

        handle?.close()
        handle = null

        try {
            handle = openPdf(context, currentUri)
        } catch (t: Throwable) {
            when {
                t is SecurityException || (t.message?.contains("ACTION_OPEN_DOCUMENT", ignoreCase = true) == true) -> {
                    needSafReopen = true
                }
                isPasswordRequired(t) -> {
                    showPasswordDialog = true
                }
                else -> {
                    error = t.message ?: "Failed to open PDF"
                }
            }
        } finally {
            loading = false
        }
    }

    LaunchedEffect(needSafReopen) {
        if (needSafReopen && !safLaunchedOnce) {
            safLaunchedOnce = true
            reopenPdfLauncher.launch(arrayOf("application/pdf"))
        }
    }

    DisposableEffect(Unit) {
        onDispose { handle?.close() }
    }

    // ===== 암호 입력 다이얼로그 =====
    if (showPasswordDialog) {
        AlertDialog(
            onDismissRequest = {
                showPasswordDialog = false
                error = "암호 입력이 필요합니다."
            },
            title = { Text("PDF 암호 입력") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("이 PDF는 암호가 설정되어 있습니다. 암호를 입력해 주세요.")
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        singleLine = true,
                        label = { Text("암호") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                    passwordError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pw = password
                        if (pw.isBlank()) {
                            passwordError = "암호를 입력해 주세요."
                            return@TextButton
                        }

                        scope.launch {
                            loading = true
                            passwordError = null
                            error = null

                            handle?.close()
                            handle = null

                            try {
                                handle = openPdf(context, currentUri, pw)
                                showPasswordDialog = false
                            } catch (e: InvalidPasswordException) {
                                passwordError = "암호가 올바르지 않습니다."
                            } catch (t: Throwable) {
                                passwordError = t.message ?: "암호 확인 중 오류가 발생했습니다."
                            } finally {
                                loading = false
                            }
                        }
                    }
                ) { Text("열기") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showPasswordDialog = false
                        error = "암호 입력이 필요합니다."
                    }
                ) { Text("취소") }
            }
        )
    }

    // ===== 텍스트 보기(선택/복사) 바텀시트 =====
    if (showTextSheet && handle != null) {
        LaunchedEffect(sheetPageIndex, handle, currentUri) {
            extractingText = true
            extractedText = null
            try {
                extractedText = extractPageText(context, handle!!, currentUri, sheetPageIndex)
            } catch (t: Throwable) {
                extractedText = "텍스트 추출 실패: " + (t.message ?: t.javaClass.simpleName)
            } finally {
                extractingText = false
            }
        }

        ModalBottomSheet(
            onDismissRequest = { showTextSheet = false },
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "텍스트 (${sheetPageIndex + 1} / ${totalPages.coerceAtLeast(1)})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = {
                                val all = extractedText.orEmpty()
                                clipboard.setText(AnnotatedString(all))
                            },
                            enabled = !extractingText && !extractedText.isNullOrBlank()
                        ) { Text("전체 복사") }

                        TextButton(onClick = { showTextSheet = false }) { Text("닫기") }
                    }
                }

                Text(
                    text = "주의: 이 화면은 PDFBox로 텍스트를 추출한 결과입니다. 원본 레이아웃/줄바꿈은 다를 수 있습니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (extractingText) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center
                    ) { CircularProgressIndicator() }
                } else {
                    val scroll = rememberScrollState()
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        tonalElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SelectionContainer {
                            Text(
                                text = extractedText.orEmpty(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp)
                                    .heightIn(min = 200.dp, max = 520.dp)
                                    .verticalScroll(scroll),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    IconButton(
                        onClick = {
                            sheetPageIndex = currentPageIndex
                            showTextSheet = true
                        },
                        enabled = handle != null && !loading && error == null
                    ) {
                        Icon(Icons.Outlined.TextSnippet, contentDescription = "텍스트")
                    }
                }
            )
        }
    ) { padding ->

        when {
            loading -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
            }

            error != null -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("PDF를 열 수 없습니다.", style = MaterialTheme.typography.titleMedium)
                    Text(error!!, style = MaterialTheme.typography.bodyMedium)
                }
            }

            handle == null -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (showPasswordDialog) "암호를 입력해 주세요." else "PDF를 열 수 없습니다.")
                }
            }

            else -> {
                val activeHandle = handle!!

                // Clear all cached bitmaps when the screen leaves foreground (Google Play memory policy).
                val lifecycleOwner = LocalLifecycleOwner.current
                var uiVisible by remember(lifecycleOwner) {
                    mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
                }
                DisposableEffect(lifecycleOwner, activeHandle) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> uiVisible = true
                            Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> {
                                uiVisible = false
                                activeHandle.bitmapCache.evictAll()
                            }
                            else -> Unit
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    val pageCount = activeHandle.renderer.pageCount
                    val viewportWidthPx = with(density) { maxWidth.toPx().toInt().coerceAtLeast(1) }
                    val viewportHeightPx = with(density) { maxHeight.toPx().toInt().coerceAtLeast(1) }

                    val pagerState = rememberPagerState(pageCount = { pageCount })

                    totalPages = pageCount

                    LaunchedEffect(pagerState.currentPage, activeHandle) {
                        currentPageIndex = pagerState.currentPage
                        activeHandle.bitmapCache.evictTilesExceptPage(pagerState.currentPage)
                    }

                    Box(Modifier.fillMaxSize()) {
                        // Unified page gesture controller inside ZoomablePdfPage handles 4-way swipes,
                        // focal-point pinch zoom, pan, double-tap, and long-press text selection without
                        // duplicate or conflicting VerticalPager scroll handling.
                        VerticalPager(
                            state = pagerState,
                            userScrollEnabled = false,
                            modifier = Modifier.fillMaxSize()
                        ) { pageIndex ->
                            val isCurrentPage = pageIndex == pagerState.currentPage
                            ZoomablePdfPage(
                                handle = activeHandle,
                                sourceUri = currentUri,
                                pageIndex = pageIndex,
                                pageCount = pageCount,
                                isCurrentPage = isCurrentPage,
                                isPagerScrolling = pagerState.isScrollInProgress,
                                uiVisible = uiVisible,
                                viewportWidthPx = viewportWidthPx,
                                viewportHeightPx = viewportHeightPx,
                                onRequestPageTurn = { direction ->
                                    if (!pagerState.isScrollInProgress) {
                                        val current = pagerState.currentPage
                                        val target = when (direction) {
                                            PageTurnDirection.PREVIOUS -> (current - 1).coerceAtLeast(0)
                                            PageTurnDirection.NEXT -> (current + 1).coerceAtMost(pageCount - 1)
                                        }
                                        if (target != current) {
                                            scope.launch {
                                                pagerState.animateScrollToPage(target)
                                            }
                                        }
                                    }
                                }
                            )
                        }

                        Surface(
                            tonalElevation = 3.dp,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val canPrev = pagerState.currentPage > 0
                                val canNext = pagerState.currentPage < pageCount - 1

                                Button(
                                    onClick = {
                                        if (canPrev && !pagerState.isScrollInProgress) {
                                            scope.launch {
                                                pagerState.animateScrollToPage(pagerState.currentPage - 1)
                                            }
                                        }
                                    },
                                    enabled = canPrev,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) { Text("◀") }

                                Text(
                                    text = "${pagerState.currentPage + 1} / $pageCount",
                                    style = MaterialTheme.typography.bodySmall
                                )

                                Button(
                                    onClick = {
                                        if (canNext && !pagerState.isScrollInProgress) {
                                            scope.launch {
                                                pagerState.animateScrollToPage(pagerState.currentPage + 1)
                                            }
                                        }
                                    },
                                    enabled = canNext,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) { Text("▶") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomablePdfPage(
    handle: PdfHandle,
    sourceUri: Uri,
    pageIndex: Int,
    pageCount: Int,
    isCurrentPage: Boolean,
    isPagerScrolling: Boolean,
    uiVisible: Boolean,
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    onRequestPageTurn: (PageTurnDirection) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val surfaceColorArgb = MaterialTheme.colorScheme.surface.toArgb()

    var scale by remember(handle, pageIndex) { mutableFloatStateOf(MIN_PDF_ZOOM) }
    var offset by remember(handle, pageIndex) { mutableStateOf(Offset.Zero) }
    var isGestureActive by remember(handle, pageIndex) { mutableStateOf(false) }

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var basePageState by remember(handle, pageIndex) { mutableStateOf<RenderedBasePage?>(null) }
    var activeTiles by remember(handle, pageIndex) { mutableStateOf<List<RenderedTile>>(emptyList()) }
    var tileRenderGeneration by remember(handle, pageIndex) { mutableIntStateOf(0) }

    var selectionStart by remember(handle, pageIndex) { mutableStateOf<Offset?>(null) }
    var selectionRect by remember(handle, pageIndex) { mutableStateOf<Rect?>(null) }
    var selectedText by remember(handle, pageIndex) { mutableStateOf("") }
    var showContextMenu by remember(handle, pageIndex) { mutableStateOf(false) }
    var contextMenuOffset by remember(handle, pageIndex) { mutableStateOf(DpOffset(0.dp, 0.dp)) }

    // Ensure every newly navigated page starts at 1x zoom & default centered position,
    // and offscreen pages release zoom/selection/tile state cleanly.
    LaunchedEffect(isCurrentPage, isPagerScrolling) {
        if (!isCurrentPage && !isPagerScrolling) {
            scale = MIN_PDF_ZOOM
            offset = Offset.Zero
            isGestureActive = false
            activeTiles = emptyList()
            selectionStart = null
            selectionRect = null
            selectedText = ""
            showContextMenu = false
        }
    }

    // ===== Base page rendering (instant view + fallback) =====
    LaunchedEffect(handle, pageIndex, viewportWidthPx, viewportHeightPx, uiVisible, surfaceColorArgb) {
        if (!uiVisible) {
            basePageState = null
            activeTiles = emptyList()
            return@LaunchedEffect
        }

        val cacheKey = PdfCacheKey.BasePage(pageIndex, viewportWidthPx, viewportHeightPx, surfaceColorArgb)
        val cachedBmp = handle.bitmapCache.get(cacheKey)
        val cachedDims = handle.pageDimensionsPt[pageIndex]
        if (cachedBmp != null && cachedDims != null) {
            basePageState = RenderedBasePage(cachedBmp, cachedDims.first, cachedDims.second)
            return@LaunchedEffect
        }

        val rendered = withContext(Dispatchers.IO) {
            handle.renderMutex.withLock {
                if (handle.isClosed) return@withLock null
                try {
                    renderBasePageToBitmap(
                        renderer = handle.renderer,
                        isClosed = { handle.isClosed },
                        pageIndex = pageIndex,
                        viewportWidthPx = viewportWidthPx,
                        viewportHeightPx = viewportHeightPx,
                        renderScale = PDF_BASE_RENDER_SCALE,
                        backgroundColorArgb = surfaceColorArgb
                    )
                } catch (_: OutOfMemoryError) {
                    handle.bitmapCache.evictAllTiles()
                    try {
                        renderBasePageToBitmap(
                            renderer = handle.renderer,
                            isClosed = { handle.isClosed },
                            pageIndex = pageIndex,
                            viewportWidthPx = viewportWidthPx,
                            viewportHeightPx = viewportHeightPx,
                            renderScale = 1.0f,
                            backgroundColorArgb = surfaceColorArgb
                        )
                    } catch (_: Throwable) {
                        null
                    }
                } catch (_: Throwable) {
                    null
                }
            }
        }

        if (rendered != null && isActive) {
            handle.pageDimensionsPt[pageIndex] = rendered.pageWidthPt to rendered.pageHeightPt
            handle.bitmapCache.put(cacheKey, rendered.bitmap)
            basePageState = rendered
        }
    }

    val fitted = remember(basePageState, containerSize) {
        val base = basePageState
        if (base == null || containerSize.width <= 0 || containerSize.height <= 0) {
            computeFittedPageRect(0f, 0f, 0f, 0f)
        } else {
            computeFittedPageRect(
                pageWidthPt = base.pageWidthPt,
                pageHeightPt = base.pageHeightPt,
                containerW = containerSize.width.toFloat(),
                containerH = containerSize.height.toFloat()
            )
        }
    }

    // Re-clamp pan offset whenever container size changes (rotation / foldable / multi-window).
    LaunchedEffect(containerSize, fitted) {
        if (fitted.isValid) {
            if (scale <= PDF_ZOOM_ACTIVE_THRESHOLD) {
                offset = Offset.Zero
            } else {
                val bounds = computePanBounds(
                    fitted = fitted,
                    scale = scale,
                    containerW = containerSize.width.toFloat(),
                    containerH = containerSize.height.toFloat()
                )
                offset = clampPanOffset(offset, bounds)
            }
        }
    }

    // ===== Debounced high-resolution tile rendering for visible region =====
    LaunchedEffect(
        handle,
        pageIndex,
        uiVisible,
        isCurrentPage,
        isGestureActive,
        scale,
        offset,
        containerSize,
        basePageState,
        surfaceColorArgb
    ) {
        if (!uiVisible || !isCurrentPage) {
            if (!uiVisible) activeTiles = emptyList()
            return@LaunchedEffect
        }
        if (isGestureActive) {
            // Keep existing tiles visible while user is actively zooming/panning.
            return@LaunchedEffect
        }

        val base = basePageState ?: return@LaunchedEffect
        if (!fitted.isValid) return@LaunchedEffect

        val baseEffectiveScale = base.bitmap.width.toFloat() / fitted.dispW.coerceAtLeast(1f)
        val tierScale = quantizeRenderScale(scale, baseEffectiveScale)
        if (tierScale == null) {
            if (scale <= PDF_ZOOM_ACTIVE_THRESHOLD) {
                activeTiles = emptyList()
            }
            return@LaunchedEffect
        }

        // Wait for zoom/pan to settle before invoking PdfRenderer on IO.
        delay(TILE_RENDER_DEBOUNCE_MS)

        val visibleSpecs = computeVisibleTiles(
            fitted = fitted,
            scale = scale,
            offset = offset,
            containerW = containerSize.width.toFloat(),
            containerH = containerSize.height.toFloat(),
            tierScale = tierScale
        )
        if (visibleSpecs.isEmpty()) return@LaunchedEffect

        val gen = ++tileRenderGeneration

        val readyMap = LinkedHashMap<PdfCacheKey.Tile, RenderedTile>(visibleSpecs.size)
        val missingSpecs = ArrayList<com.krdondon.txt.pdf.TileSpec>()

        for (spec in visibleSpecs) {
            val key = PdfCacheKey.Tile(
                pageIndex = pageIndex,
                tierScaleMilli = spec.tierScaleMilli,
                col = spec.col,
                row = spec.row,
                widthPx = spec.widthPx,
                heightPx = spec.heightPx,
                gridW = spec.gridW,
                gridH = spec.gridH,
                backgroundColorArgb = surfaceColorArgb
            )
            val cached = handle.bitmapCache.get(key)
            if (cached != null) {
                readyMap[key] = RenderedTile(spec, cached)
            } else {
                missingSpecs.add(spec)
            }
        }

        if (missingSpecs.isEmpty()) {
            if (gen == tileRenderGeneration) {
                activeTiles = readyMap.values.toList()
            }
            return@LaunchedEffect
        }

        val sameTierActive = activeTiles.isNotEmpty() &&
            activeTiles.first().spec.tierScaleMilli == visibleSpecs.first().tierScaleMilli
        if (sameTierActive && readyMap.isNotEmpty()) {
            // Preserve existing crisp tiles of the same tier while newly exposed tiles render.
            val merged = LinkedHashMap<PdfCacheKey.Tile, RenderedTile>()
            for (existing in activeTiles) {
                val eKey = PdfCacheKey.Tile(
                    pageIndex = pageIndex,
                    tierScaleMilli = existing.spec.tierScaleMilli,
                    col = existing.spec.col,
                    row = existing.spec.row,
                    widthPx = existing.spec.widthPx,
                    heightPx = existing.spec.heightPx,
                    gridW = existing.spec.gridW,
                    gridH = existing.spec.gridH,
                    backgroundColorArgb = surfaceColorArgb
                )
                merged[eKey] = existing
            }
            merged.putAll(readyMap)
            activeTiles = merged.values.toList()
        }

        val renderedMissing = withContext(Dispatchers.IO) {
            val result = ArrayList<RenderedTile>(missingSpecs.size)
            for (spec in missingSpecs) {
                if (!isActive || gen != tileRenderGeneration || handle.isClosed) {
                    break
                }
                val bmp = handle.renderMutex.withLock {
                    if (!isActive || gen != tileRenderGeneration || handle.isClosed) {
                        null
                    } else {
                        try {
                            renderTileToBitmap(
                                renderer = handle.renderer,
                                isClosed = { handle.isClosed },
                                pageIndex = pageIndex,
                                spec = spec,
                                backgroundColorArgb = surfaceColorArgb
                            )
                        } catch (_: OutOfMemoryError) {
                            handle.bitmapCache.evictAllTiles()
                            null
                        } catch (_: Throwable) {
                            null
                        }
                    }
                }
                if (bmp != null) {
                    val key = PdfCacheKey.Tile(
                        pageIndex = pageIndex,
                        tierScaleMilli = spec.tierScaleMilli,
                        col = spec.col,
                        row = spec.row,
                        widthPx = spec.widthPx,
                        heightPx = spec.heightPx,
                        gridW = spec.gridW,
                        gridH = spec.gridH,
                        backgroundColorArgb = surfaceColorArgb
                    )
                    handle.bitmapCache.put(key, bmp)
                    result.add(RenderedTile(spec, bmp))
                }
            }
            result
        }

        if (isActive && gen == tileRenderGeneration) {
            val finalTiles = ArrayList<RenderedTile>(readyMap.size + renderedMissing.size)
            finalTiles.addAll(readyMap.values)
            finalTiles.addAll(renderedMissing)
            if (finalTiles.isNotEmpty()) {
                activeTiles = finalTiles
            }
        }
    }

    // ===== 텍스트 레이어(글자 박스) 로드: 부분 선택을 위해 필요 =====
    val layoutState by produceState<PageTextLayout?>(
        initialValue = null,
        key1 = pageIndex,
        key2 = sourceUri,
        key3 = handle.tempFile?.absolutePath
    ) {
        value = try {
            extractPageTextLayout(context, sourceUri, handle.tempFile, pageIndex)
        } catch (_: Throwable) {
            null
        }
    }

    val latestIsCurrentPage by rememberUpdatedState(isCurrentPage)
    val latestIsPagerScrolling by rememberUpdatedState(isPagerScrolling)
    val latestFitted by rememberUpdatedState(fitted)
    val latestLayoutState by rememberUpdatedState(layoutState)
    val latestContainerSize by rememberUpdatedState(containerSize)
    val latestOnRequestPageTurn by rememberUpdatedState(onRequestPageTurn)

    val minSwipeDistPx = with(density) { 56.dp.toPx() }
    val flingSwipeDistPx = with(density) { 28.dp.toPx() }
    val flingVelocityPxPerSec = with(density) { 400.dp.toPx() }
    val doubleTapSlopPx = with(density) { 48.dp.toPx() }

    val tilePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier.fillMaxSize(),
            elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .background(MaterialTheme.colorScheme.surface)
                    .onSizeChanged { containerSize = it }
                    .pointerInput(handle, pageIndex) {
                        var lastTapUpTime = 0L
                        var lastTapPos = Offset.Zero

                        awaitEachGesture {
                            val firstDown = awaitFirstDown(requireUnconsumed = false)
                            if (!latestIsCurrentPage || latestIsPagerScrolling) {
                                return@awaitEachGesture
                            }

                            val cSize = latestContainerSize
                            val cW = cSize.width.toFloat()
                            val cH = cSize.height.toFloat()
                            if (cW <= 0f || cH <= 0f) return@awaitEachGesture

                            val touchSlop = viewConfiguration.touchSlop
                            val longPressTimeout = viewConfiguration.longPressTimeoutMillis
                            val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis

                            val startPos = firstDown.position
                            var lastSinglePos = firstDown.position
                            val startTime = firstDown.uptimeMillis
                            var hadMultiTouch = false
                            var isLongPressSelection = false
                            var pannedDistance = 0f

                            val velocityTracker = VelocityTracker().apply {
                                addPosition(firstDown.uptimeMillis, firstDown.position)
                            }

                            val initialFitted = latestFitted
                            val initialZoomed = scale > PDF_ZOOM_ACTIVE_THRESHOLD
                            val edgeAtStart = snapshotEdgeClamp(
                                offset = offset,
                                maxBounds = computePanBounds(initialFitted, scale, cW, cH)
                            )

                            // Phase A: distinguish tap / double-tap / long-press / drag / multi-touch
                            while (true) {
                                val elapsed = SystemClock.uptimeMillis() - startTime
                                val remaining = (longPressTimeout - elapsed).coerceAtLeast(1L)
                                val event = withTimeoutOrNull(remaining) { awaitPointerEvent() }

                                if (event == null) {
                                    // Finger stayed stationary through longPressTimeout -> text selection mode
                                    isLongPressSelection = true
                                    isGestureActive = false
                                    showContextMenu = false
                                    selectedText = ""
                                    val p = screenToContent(startPos, scale, offset, cW, cH)
                                    selectionStart = p
                                    selectionRect = Rect(p, p)
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    break
                                }

                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) {
                                    val upTime = event.changes.firstOrNull()?.uptimeMillis
                                        ?: SystemClock.uptimeMillis()
                                    if (upTime - lastTapUpTime <= doubleTapTimeout &&
                                        (startPos - lastTapPos).getDistance() <= doubleTapSlopPx
                                    ) {
                                        // Double-tap resets zoom to 1x and centered position
                                        scale = MIN_PDF_ZOOM
                                        offset = Offset.Zero
                                        isGestureActive = false
                                        lastTapUpTime = 0L
                                        event.changes.forEach { it.consume() }
                                    } else {
                                        lastTapUpTime = upTime
                                        lastTapPos = startPos
                                    }
                                    return@awaitEachGesture
                                }

                                if (pressed.size >= 2) {
                                    hadMultiTouch = true
                                    isGestureActive = true
                                    break
                                }

                                val ch = pressed.first()
                                lastSinglePos = ch.position
                                velocityTracker.addPosition(ch.uptimeMillis, ch.position)

                                if ((ch.position - startPos).getDistance() > touchSlop) {
                                    isGestureActive = true
                                    if (scale > PDF_ZOOM_ACTIVE_THRESHOLD) {
                                        val delta = ch.position - startPos
                                        val bounds = computePanBounds(latestFitted, scale, cW, cH)
                                        val clamped = clampPanOffset(offset + delta, bounds)
                                        pannedDistance += (clamped - offset).getDistance()
                                        offset = clamped
                                    }
                                    ch.consume()
                                    break
                                }
                            }

                            // Phase B1: Long-press rectangular text selection
                            if (isLongPressSelection) {
                                var cancelled = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break
                                    val ch = pressed.first()
                                    if (ch.isConsumed) {
                                        cancelled = true
                                        break
                                    }
                                    val start = selectionStart ?: break
                                    val p = screenToContent(ch.position, scale, offset, cW, cH)
                                    selectionRect = Rect(start, p)
                                    ch.consume()
                                }

                                if (cancelled) {
                                    selectionRect = null
                                    selectionStart = null
                                    selectedText = ""
                                    showContextMenu = false
                                    return@awaitEachGesture
                                }

                                val rect = selectionRect
                                val layout = latestLayoutState
                                val currentFitted = latestFitted
                                if (rect == null || layout == null || !currentFitted.isValid) {
                                    selectedText = ""
                                    showContextMenu = false
                                    return@awaitEachGesture
                                }

                                val norm = Rect(
                                    left = min(rect.left, rect.right),
                                    top = min(rect.top, rect.bottom),
                                    right = maxOf(rect.left, rect.right),
                                    bottom = maxOf(rect.top, rect.bottom)
                                )

                                val picked = layout.chars
                                    .asSequence()
                                    .filter { cb ->
                                        charBoxToContentRect(
                                            cb = cb,
                                            pageWidthPt = layout.pageWidthPt,
                                            pageHeightPt = layout.pageHeightPt,
                                            fitted = currentFitted
                                        ).overlaps(norm)
                                    }
                                    .sortedBy { it.index }
                                    .map { it.text }
                                    .joinToString(separator = "")
                                    .trim()

                                selectedText = picked
                                showContextMenu = picked.isNotBlank()

                                if (picked.isNotBlank()) {
                                    val endOuter = contentToScreen(
                                        contentPos = norm.bottomRight,
                                        scale = scale,
                                        offset = offset,
                                        containerW = cW,
                                        containerH = cH
                                    )
                                    contextMenuOffset = with(density) {
                                        DpOffset(
                                            x = endOuter.x.coerceIn(0f, cW).toDp(),
                                            y = endOuter.y.coerceIn(0f, cH).toDp()
                                        )
                                    }
                                }
                                return@awaitEachGesture
                            }

                            // Phase B2: Multi-touch pinch zoom + single-finger pan / 4-way page swipe
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break

                                if (pressed.size >= 2) {
                                    hadMultiTouch = true
                                    isGestureActive = true

                                    val count = pressed.size.toFloat()
                                    val currentCentroid = pressed.fold(Offset.Zero) { acc, c ->
                                        acc + c.position
                                    } / count
                                    val prevCentroid = pressed.fold(Offset.Zero) { acc, c ->
                                        acc + c.previousPosition
                                    } / count
                                    val panChange = currentCentroid - prevCentroid

                                    val currentSpan = pressed.fold(0f) { acc, c ->
                                        acc + (c.position - currentCentroid).getDistance()
                                    } / count
                                    val prevSpan = pressed.fold(0f) { acc, c ->
                                        acc + (c.previousPosition - prevCentroid).getDistance()
                                    } / count
                                    val zoomChange = if (prevSpan > 1f && currentSpan > 1f) {
                                        (currentSpan / prevSpan).coerceIn(0.5f, 2f)
                                    } else {
                                        1f
                                    }

                                    val (newScale, newOffset) = computePinchZoomTransform(
                                        currentScale = scale,
                                        currentOffset = offset,
                                        centroid = currentCentroid,
                                        pan = panChange,
                                        zoom = zoomChange,
                                        containerW = cW,
                                        containerH = cH,
                                        fitted = latestFitted
                                    )
                                    scale = newScale
                                    offset = newOffset
                                    pressed.forEach { it.consume() }
                                } else {
                                    val ch = pressed.first()
                                    lastSinglePos = ch.position
                                    if (hadMultiTouch) {
                                        // Remaining single finger after pinch: allow panning if zoomed,
                                        // never trigger a page turn in the same gesture.
                                        if (scale > PDF_ZOOM_ACTIVE_THRESHOLD) {
                                            val delta = ch.positionChange()
                                            val bounds = computePanBounds(latestFitted, scale, cW, cH)
                                            offset = clampPanOffset(offset + delta, bounds)
                                        }
                                        ch.consume()
                                    } else {
                                        velocityTracker.addPosition(ch.uptimeMillis, ch.position)
                                        if (scale > PDF_ZOOM_ACTIVE_THRESHOLD) {
                                            val delta = ch.positionChange()
                                            val bounds = computePanBounds(latestFitted, scale, cW, cH)
                                            val clamped = clampPanOffset(offset + delta, bounds)
                                            pannedDistance += (clamped - offset).getDistance()
                                            offset = clamped
                                        }
                                        ch.consume()
                                    }
                                }
                            }

                            isGestureActive = false

                            if (!hadMultiTouch && latestIsCurrentPage) {
                                val totalDrag = lastSinglePos - startPos
                                val velocity = velocityTracker.calculateVelocity()
                                val direction = evaluatePageTurnSwipe(
                                    totalDrag = totalDrag,
                                    velocityPxPerSec = Offset(velocity.x, velocity.y),
                                    isZoomed = initialZoomed || scale > PDF_ZOOM_ACTIVE_THRESHOLD,
                                    edgeAtStart = edgeAtStart,
                                    pannedDistancePx = pannedDistance,
                                    touchSlopPx = touchSlop,
                                    minDistancePx = minSwipeDistPx,
                                    flingDistancePx = flingSwipeDistPx,
                                    flingVelocityPxPerSec = flingVelocityPxPerSec
                                )
                                if (direction != null) {
                                    latestOnRequestPageTurn(direction)
                                }
                            }
                        }
                    }
            ) {
                val basePage = basePageState
                if (basePage == null) {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator()
                        Text("Rendering ${pageIndex + 1} / $pageCount")
                    }
                } else {
                    // 이미지(베이스 + 고해상도 타일)와 선택 하이라이트를 동일 레이어에 두고
                    // TransformOrigin.Center 기준으로 함께 zoom/pan 변환 적용
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                            }
                    ) {
                        val tilesSnapshot = activeTiles
                        val selectionSnapshot = selectionRect
                        val layoutSnapshot = layoutState

                        Canvas(modifier = Modifier.fillMaxSize()) {
                            if (!fitted.isValid) return@Canvas

                            val pageDest = RectF(
                                fitted.padX,
                                fitted.padY,
                                fitted.padX + fitted.dispW,
                                fitted.padY + fitted.dispH
                            )

                            val nativeCanvas = drawContext.canvas.nativeCanvas
                            nativeCanvas.drawBitmap(basePage.bitmap, null, pageDest, tilePaint)

                            // High-resolution tiles drawn directly over the base page in content coordinates
                            for (tile in tilesSnapshot) {
                                val spec = tile.spec
                                if (spec.gridW <= 0 || spec.gridH <= 0) continue
                                val dstLeft = fitted.padX + (spec.leftPx.toFloat() / spec.gridW) * fitted.dispW
                                val dstTop = fitted.padY + (spec.topPx.toFloat() / spec.gridH) * fitted.dispH
                                val dstRight = fitted.padX + ((spec.leftPx + spec.widthPx).toFloat() / spec.gridW) * fitted.dispW
                                val dstBottom = fitted.padY + ((spec.topPx + spec.heightPx).toFloat() / spec.gridH) * fitted.dispH
                                nativeCanvas.drawBitmap(
                                    tile.bitmap,
                                    null,
                                    RectF(dstLeft, dstTop, dstRight, dstBottom),
                                    tilePaint
                                )
                            }

                            // 선택 하이라이트 오버레이 (비트맵 해상도와 무관한 PDF 원본 좌표 기반)
                            val rect = selectionSnapshot ?: return@Canvas
                            drawRect(
                                color = Color(0x3333B5E5),
                                topLeft = rect.topLeft,
                                size = rect.size
                            )

                            val layout = layoutSnapshot ?: return@Canvas
                            val norm = Rect(
                                left = min(rect.left, rect.right),
                                top = min(rect.top, rect.bottom),
                                right = maxOf(rect.left, rect.right),
                                bottom = maxOf(rect.top, rect.bottom)
                            )

                            layout.chars.asSequence()
                                .map { cb ->
                                    charBoxToContentRect(
                                        cb = cb,
                                        pageWidthPt = layout.pageWidthPt,
                                        pageHeightPt = layout.pageHeightPt,
                                        fitted = fitted
                                    )
                                }
                                .filter { r -> r.overlaps(norm) }
                                .take(5000)
                                .forEach { r ->
                                    drawRect(
                                        color = Color(0x5533B5E5),
                                        topLeft = r.topLeft,
                                        size = r.size
                                    )
                                }
                        }
                    }

                    Surface(
                        tonalElevation = 2.dp,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = "${pageIndex + 1} / $pageCount",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    // 컨텍스트 메뉴 (선택 영역이 있을 때)
                    DropdownMenu(
                        expanded = showContextMenu,
                        onDismissRequest = { showContextMenu = false },
                        offset = contextMenuOffset
                    ) {
                        DropdownMenuItem(
                            text = { Text("복사") },
                            onClick = {
                                if (selectedText.isNotBlank()) {
                                    clipboard.setText(AnnotatedString(selectedText))
                                }
                                showContextMenu = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("페이지 전체 복사") },
                            onClick = {
                                scope.launch {
                                    try {
                                        val full = extractPageText(context, handle, sourceUri, pageIndex)
                                        if (full.isNotBlank()) clipboard.setText(AnnotatedString(full))
                                    } catch (_: Throwable) {
                                    }
                                }
                                showContextMenu = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("선택 해제") },
                            onClick = {
                                selectionRect = null
                                selectionStart = null
                                selectedText = ""
                                showContextMenu = false
                            }
                        )
                    }
                }
            }
        }
    }
}

private class PdfHandle(
    val pfd: ParcelFileDescriptor,
    val renderer: PdfRenderer,
    val tempFile: File? = null
) {
    @Volatile
    var isClosed: Boolean = false
        private set

    val renderMutex = Mutex()
    val bitmapCache = PdfBitmapCache()
    val pageDimensionsPt = ConcurrentHashMap<Int, Pair<Float, Float>>()

    fun close() {
        bitmapCache.evictAll()
        pageDimensionsPt.clear()
        try {
            synchronized(renderer) {
                if (!isClosed) {
                    isClosed = true
                    renderer.close()
                }
            }
        } catch (_: Throwable) { }
        try { pfd.close() } catch (_: Throwable) { }
        try { tempFile?.delete() } catch (_: Throwable) { }
    }
}

private suspend fun openPdf(context: Context, uri: Uri, password: String? = null): PdfHandle =
    withContext(Dispatchers.IO) {
        if (password.isNullOrBlank()) {
            try {
                val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                    ?: throw IllegalStateException("Cannot open file descriptor for: $uri")
                val renderer = PdfRenderer(pfd)
                return@withContext PdfHandle(pfd, renderer, tempFile = null)
            } catch (t: Throwable) {
                // PdfRenderer는 암호 PDF에서 모호한 예외를 던질 수 있어서 PDFBox로 한 번 더 확인
                try {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        PDDocument.load(input).close() // 암호면 여기서 InvalidPasswordException 발생
                    }
                } catch (e: InvalidPasswordException) {
                    throw e // -> isPasswordRequired()가 잡아서 암호 다이얼로그가 뜸
                } catch (_: Throwable) {
                    // 암호가 아닌 다른 오류면 원래 예외 유지
                }
                throw t
            }
        }

        val unlocked = decryptPdfToCache(context, uri, password)
        val pfd = ParcelFileDescriptor.open(unlocked, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(pfd)
        PdfHandle(pfd, renderer, tempFile = unlocked)
    }

private fun decryptPdfToCache(context: Context, uri: Uri, password: String): File {
    PDFBoxResourceLoader.init(context.applicationContext)

    val outFile = File.createTempFile("unlocked_", ".pdf", context.cacheDir)

    val input = context.contentResolver.openInputStream(uri)
        ?: throw IllegalStateException("Cannot open input stream for: $uri")

    input.use {
        PDDocument.load(it, password).use { doc ->
            doc.setAllSecurityToBeRemoved(true)
            doc.save(outFile)
        }
    }

    return outFile
}

private suspend fun extractPageText(
    context: Context,
    handle: PdfHandle,
    uri: Uri,
    pageIndex: Int
): String = withContext(Dispatchers.IO) {
    PDFBoxResourceLoader.init(context.applicationContext)

    val doc = if (handle.tempFile != null && handle.tempFile.exists()) {
        PDDocument.load(handle.tempFile)
    } else {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Cannot open input stream for: $uri")
        input.use { PDDocument.load(it) }
    }

    doc.use {
        val stripper = PDFTextStripper()
        val page = pageIndex + 1
        stripper.startPage = page
        stripper.endPage = page
        stripper.getText(it).trim()
    }
}

private fun isPasswordRequired(t: Throwable): Boolean {
    val msg = (t.message ?: "").lowercase()
    return t is InvalidPasswordException ||
        msg.contains("password") ||
        msg.contains("encrypted") ||
        msg.contains("encryption dictionary") ||
        msg.contains("setallsecuritytoberemoved")
}
