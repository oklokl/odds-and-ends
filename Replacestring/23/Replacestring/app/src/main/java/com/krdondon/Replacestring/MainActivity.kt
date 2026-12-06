package com.krdondon.Replacestring

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.krdondon.Replacestring.ui.theme.ReplacestringTheme
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var ageSignalsCompliance: AgeSignalsCompliance
    private val viewModel: WordReplacerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Request Play Age Signals at runtime. The result stays in memory only and
        // defaults to UNKNOWN whenever sharing is unavailable or an error occurs.
        ageSignalsCompliance = AgeSignalsCompliance(applicationContext)
        if (savedInstanceState == null) {
            ageSignalsCompliance.refresh(this)
        }

        setContent {
            ReplacestringTheme {
                WordReplacerApp(viewModel = viewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // If verification was required in Play Store, re-check when the user returns to the app.
        if (ageSignalsCompliance.state.value.accessStatus == AgeAccessStatus.VERIFICATION_REQUIRED) {
            ageSignalsCompliance.refresh(this)
        }
    }

    override fun onDestroy() {
        ageSignalsCompliance.cancel()
        super.onDestroy()
    }
}

@Composable
fun WordReplacerApp(viewModel: WordReplacerViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val resources = LocalResources.current
    val coroutineScope = rememberCoroutineScope()

    fun showMessage(message: String) {
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = message,
                duration = SnackbarDuration.Short
            )
        }
    }

    LaunchedEffect(viewModel, resources) {
        viewModel.events.collect { event ->
            snackbarHostState.currentSnackbarData?.dismiss()
            when (event) {
                WordReplacerEvent.EmptyTargetWord -> {
                    snackbarHostState.showSnackbar(
                        message = resources.getString(R.string.msg_enter_target_word),
                        duration = SnackbarDuration.Short
                    )
                }

                WordReplacerEvent.EmptyOriginalText -> {
                    snackbarHostState.showSnackbar(
                        message = resources.getString(R.string.msg_enter_original_text),
                        duration = SnackbarDuration.Short
                    )
                }

                is WordReplacerEvent.Replaced -> {
                    val message = if (event.matchCount > 0) {
                        resources.getString(R.string.msg_replaced_count, event.matchCount)
                    } else {
                        resources.getString(R.string.msg_no_matches_found)
                    }
                    snackbarHostState.showSnackbar(
                        message = message,
                        duration = SnackbarDuration.Short
                    )
                }

                WordReplacerEvent.ClearedAll -> {
                    val result = snackbarHostState.showSnackbar(
                        message = resources.getString(R.string.msg_cleared_all),
                        actionLabel = resources.getString(R.string.action_undo),
                        duration = SnackbarDuration.Short
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        viewModel.undoClear()
                    }
                }
            }
        }
    }

    WordReplacerScreen(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onTargetWordChange = viewModel::onTargetWordChange,
        onReplacementChange = viewModel::onReplacementChange,
        onOriginalTextChange = viewModel::onOriginalTextChange,
        onReplacedTextChange = viewModel::onReplacedTextChange,
        onExpandEditorChange = viewModel::setExpandedEditor,
        onReplaceClick = viewModel::replaceWords,
        onClearAllClick = viewModel::clearAll,
        onCopyClick = {
            val textToCopy = uiState.replacedText
            if (textToCopy.isEmpty()) {
                showMessage(resources.getString(R.string.msg_nothing_to_copy))
            } else {
                val clipboardManager = context.getSystemService(
                    Context.CLIPBOARD_SERVICE
                ) as? ClipboardManager
                if (clipboardManager != null) {
                    val clipData = ClipData.newPlainText("Replaced Text", textToCopy)
                    clipboardManager.setPrimaryClip(clipData)
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        showMessage(resources.getString(R.string.msg_copied_to_clipboard))
                    }
                } else {
                    showMessage(resources.getString(R.string.msg_clipboard_unavailable))
                }
            }
        }
    )
}

private class EditorFocusTracker(
    var originalHasFocus: Boolean = false,
    var resultHasFocus: Boolean = false,
    var focusToRestore: ExpandedEditor? = null,
    var lastFocusSwitchUptimeMs: Long = 0L,
    val originalFocusedFlow: MutableStateFlow<Boolean> = MutableStateFlow(false),
    val resultFocusedFlow: MutableStateFlow<Boolean> = MutableStateFlow(false)
) {
    fun recordFocusChange() {
        lastFocusSwitchUptimeMs = SystemClock.uptimeMillis()
    }
}

private class TextFieldSyncTracker(
    var suppressNextSnapshot: String? = null
)

private class TextLayoutHolder(
    var layout: TextLayoutResult? = null
)

@Immutable
private data class EditorSearchState(
    val isOpen: Boolean = false,
    val query: String = "",
    val activeMatchIndex: Int = 0,
    val jumpNonce: Int = 0
)

@Composable
private fun rememberSyncedTextFieldState(
    value: String,
    onValueChange: (String) -> Unit
): TextFieldState {
    val state = remember { TextFieldState(initialText = value) }
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val pendingEchoes = remember { ArrayDeque<String>() }
    val syncTracker = remember { TextFieldSyncTracker() }

    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }
            .drop(1)
            .collect { newText ->
                if (newText == syncTracker.suppressNextSnapshot) {
                    syncTracker.suppressNextSnapshot = null
                    return@collect
                }
                syncTracker.suppressNextSnapshot = null
                pendingEchoes.addLast(newText)
                if (pendingEchoes.size > 32) {
                    pendingEchoes.removeFirst()
                }
                currentOnValueChange(newText)
            }
    }

    LaunchedEffect(value) {
        val matchIndex = pendingEchoes.indexOf(value)
        if (matchIndex >= 0) {
            repeat(matchIndex + 1) {
                pendingEchoes.removeFirst()
            }
            return@LaunchedEffect
        }
        pendingEchoes.clear()
        if (state.text.toString() != value) {
            syncTracker.suppressNextSnapshot = value
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }

    return state
}

@Composable
private fun rememberStableImeBottomPadding(
    nonImeInsets: WindowInsets,
    focusTracker: EditorFocusTracker
): Dp {
    val density = LocalDensity.current
    val rawImeExtraPx = (WindowInsets.ime.getBottom(density) - nonImeInsets.getBottom(density))
        .coerceAtLeast(0)
    var stableImeExtraPx by remember { mutableIntStateOf(rawImeExtraPx) }

    LaunchedEffect(rawImeExtraPx) {
        if (rawImeExtraPx >= stableImeExtraPx) {
            stableImeExtraPx = rawImeExtraPx
        } else {
            val elapsed = SystemClock.uptimeMillis() - focusTracker.lastFocusSwitchUptimeMs
            val remainingGrace = (350L - elapsed).coerceAtLeast(0L)
            if (remainingGrace > 0L) {
                delay(remainingGrace.milliseconds)
            }
            stableImeExtraPx = rawImeExtraPx
        }
    }

    return with(density) { stableImeExtraPx.toDp() }
}

@Composable
private fun rememberEditorBringIntoViewSpec(): BringIntoViewSpec {
    val density = LocalDensity.current
    val maxSmallTargetPx = with(density) { 112.dp.toPx() }
    val comfortMarginPx = with(density) { 12.dp.toPx() }

    return remember(maxSmallTargetPx, comfortMarginPx) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(
                offset: Float,
                size: Float,
                containerSize: Float
            ): Float {
                if (containerSize <= 0f) return 0f

                if (size <= maxSmallTargetPx) {
                    if (offset >= 0f && offset + size <= containerSize) {
                        return 0f
                    }
                    val margin = comfortMarginPx.coerceAtMost((containerSize - size).coerceAtLeast(0f))
                    return when {
                        size >= containerSize -> offset
                        offset < 0f -> offset - margin
                        offset + size > containerSize -> (offset + size) - (containerSize - margin)
                        else -> 0f
                    }
                }

                if (size <= containerSize) {
                    if (offset >= 0f && offset + size <= containerSize) {
                        return 0f
                    }
                    val effectiveMargin = comfortMarginPx.coerceAtMost(
                        ((containerSize - size) / 2f).coerceAtLeast(0f)
                    )
                    return when {
                        offset < 0f -> offset - effectiveMargin
                        offset + size > containerSize -> (offset + size) - (containerSize - effectiveMargin)
                        else -> 0f
                    }
                }

                return when {
                    offset > 0f && offset + size > containerSize ->
                        offset.coerceAtMost(offset + size - containerSize)
                    offset < 0f && offset + size < containerSize ->
                        (offset + size - containerSize).coerceAtLeast(offset)
                    else -> 0f
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WordReplacerScreen(
    uiState: WordReplacerUiState,
    snackbarHostState: SnackbarHostState,
    onTargetWordChange: (String) -> Unit,
    onReplacementChange: (String) -> Unit,
    onOriginalTextChange: (String) -> Unit,
    onReplacedTextChange: (String) -> Unit,
    onExpandEditorChange: (ExpandedEditor?) -> Unit,
    onReplaceClick: () -> Unit,
    onClearAllClick: () -> Unit,
    onCopyClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusTracker = remember { EditorFocusTracker() }
    var originalSearchState by remember { mutableStateOf(EditorSearchState()) }
    var resultSearchState by remember { mutableStateOf(EditorSearchState()) }

    val replacementFocusRequester = remember { FocusRequester() }
    val originalFocusRequester = remember { FocusRequester() }
    val resultFocusRequester = remember { FocusRequester() }

    LaunchedEffect(uiState.expandedEditor) {
        when (focusTracker.focusToRestore) {
            ExpandedEditor.ORIGINAL -> originalFocusRequester.requestFocus()
            ExpandedEditor.RESULT -> resultFocusRequester.requestFocus()
            null -> Unit
        }
        focusTracker.focusToRestore = null
    }

    BackHandler(enabled = uiState.expandedEditor != null) {
        focusTracker.focusToRestore = when (uiState.expandedEditor) {
            ExpandedEditor.ORIGINAL -> if (focusTracker.originalHasFocus) ExpandedEditor.ORIGINAL else null
            ExpandedEditor.RESULT -> if (focusTracker.resultHasFocus) ExpandedEditor.RESULT else null
            null -> null
        }
        onExpandEditorChange(null)
    }

    val nonImeInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val stableImeBottomPadding = rememberStableImeBottomPadding(
        nonImeInsets = nonImeInsets,
        focusTracker = focusTracker
    )

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = nonImeInsets,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.windowInsetsPadding(WindowInsets.ime.exclude(nonImeInsets))
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            when (uiState.expandedEditor) {
                ExpandedEditor.ORIGINAL -> {
                    ExpandableTextEditor(
                        value = uiState.originalText,
                        onValueChange = onOriginalTextChange,
                        label = stringResource(R.string.label_original_text),
                        expanded = true,
                        expandContentDescription = stringResource(R.string.cd_collapse_original),
                        searchContentDescription = stringResource(R.string.cd_search_original),
                        onExpandToggle = {
                            focusTracker.focusToRestore =
                                if (focusTracker.originalHasFocus) ExpandedEditor.ORIGINAL else null
                            onExpandEditorChange(null)
                        },
                        searchState = originalSearchState,
                        onSearchStateChange = { originalSearchState = it },
                        focusRequester = originalFocusRequester,
                        onFocusChanged = { isFocused ->
                            focusTracker.recordFocusChange()
                            focusTracker.originalHasFocus = isFocused
                        },
                        onAnyFieldFocusChanged = { focusTracker.recordFocusChange() },
                        modifier = Modifier
                            .widthIn(max = 520.dp)
                            .fillMaxSize()
                            .padding(bottom = stableImeBottomPadding)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        trailingAction = {
                            CleanButton(
                                enabled = uiState.hasAnyInput,
                                onClick = onClearAllClick
                            )
                        }
                    )
                }

                ExpandedEditor.RESULT -> {
                    ExpandableTextEditor(
                        value = uiState.replacedText,
                        onValueChange = onReplacedTextChange,
                        label = stringResource(R.string.label_result_text),
                        expanded = true,
                        expandContentDescription = stringResource(R.string.cd_collapse_result),
                        searchContentDescription = stringResource(R.string.cd_search_result),
                        onExpandToggle = {
                            focusTracker.focusToRestore =
                                if (focusTracker.resultHasFocus) ExpandedEditor.RESULT else null
                            onExpandEditorChange(null)
                        },
                        searchState = resultSearchState,
                        onSearchStateChange = { resultSearchState = it },
                        focusRequester = resultFocusRequester,
                        onFocusChanged = { isFocused ->
                            focusTracker.recordFocusChange()
                            focusTracker.resultHasFocus = isFocused
                        },
                        onAnyFieldFocusChanged = { focusTracker.recordFocusChange() },
                        modifier = Modifier
                            .widthIn(max = 520.dp)
                            .fillMaxSize()
                            .padding(bottom = stableImeBottomPadding)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        trailingAction = {
                            FilledTonalButton(
                                onClick = onCopyClick,
                                enabled = uiState.replacedText.isNotEmpty(),
                                elevation = ButtonDefaults.buttonElevation(
                                    defaultElevation = 3.dp,
                                    pressedElevation = 1.dp,
                                    focusedElevation = 4.dp,
                                    hoveredElevation = 4.dp,
                                    disabledElevation = 0.dp
                                )
                            ) {
                                Text(stringResource(R.string.action_copy_result))
                            }
                        }
                    )
                }

                null -> {
                    BoxWithConstraints(
                        modifier = Modifier
                            .widthIn(max = 520.dp)
                            .fillMaxSize()
                    ) {
                        val stableFullHeight = maxHeight
                        val useFixedMinEditors = stableFullHeight < 420.dp
                        val scrollState = rememberScrollState()
                        val defaultBringIntoViewSpec = LocalBringIntoViewSpec.current
                        val editorBringIntoViewSpec = rememberEditorBringIntoViewSpec()
                        val originalBringIntoViewRequester = remember { BringIntoViewRequester() }
                        val resultBringIntoViewRequester = remember { BringIntoViewRequester() }

                        LaunchedEffect(scrollState, originalBringIntoViewRequester) {
                            focusTracker.originalFocusedFlow
                                .collectLatest { isFocused ->
                                    if (isFocused && scrollState.maxValue > 0) {
                                        originalBringIntoViewRequester.bringIntoView()
                                    }
                                }
                        }

                        LaunchedEffect(scrollState, resultBringIntoViewRequester) {
                            var prevFocused = false
                            var prevMaxScroll = scrollState.maxValue
                            combine(
                                focusTracker.resultFocusedFlow,
                                snapshotFlow { scrollState.maxValue }
                            ) { isFocused, maxScroll ->
                                isFocused to maxScroll
                            }
                                .distinctUntilChanged()
                                .collectLatest { (isFocused, maxScroll) ->
                                    val justFocused = isFocused && !prevFocused
                                    val maxScrollGrowing = maxScroll > prevMaxScroll
                                    prevFocused = isFocused
                                    prevMaxScroll = maxScroll

                                    if (!isFocused || maxScroll <= 0) return@collectLatest

                                    if (maxScrollGrowing) {
                                        scrollState.scrollTo(maxScroll)
                                    } else if (justFocused) {
                                        resultBringIntoViewRequester.bringIntoView()
                                    }
                                }
                        }

                        val actionButtonElevation = ButtonDefaults.buttonElevation(
                            defaultElevation = 4.dp,
                            pressedElevation = 1.dp,
                            focusedElevation = 5.dp,
                            hoveredElevation = 5.dp,
                            disabledElevation = 0.dp
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = stableImeBottomPadding)
                        ) {
                            CompositionLocalProvider(
                                LocalBringIntoViewSpec provides editorBringIntoViewSpec
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(scrollState)
                                ) {
                                    CompositionLocalProvider(
                                        LocalBringIntoViewSpec provides defaultBringIntoViewSpec
                                    ) {
                                        val contentColumnModifier = if (useFixedMinEditors) {
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                        } else {
                                            Modifier
                                                .fillMaxWidth()
                                                .height(stableFullHeight)
                                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                        }

                                        val editorModifier = if (useFixedMinEditors) {
                                            Modifier
                                                .fillMaxWidth()
                                                .height(160.dp)
                                        } else {
                                            Modifier
                                                .fillMaxWidth()
                                                .weight(1f)
                                        }

                                        Column(modifier = contentColumnModifier) {
                                            SingleLineInputField(
                                                value = uiState.targetWord,
                                                onValueChange = onTargetWordChange,
                                                label = stringResource(R.string.label_target_word),
                                                clearDescription = stringResource(R.string.cd_clear_target_word),
                                                onNext = { replacementFocusRequester.requestFocus() },
                                                onFocusChanged = { focusTracker.recordFocusChange() },
                                                modifier = Modifier.fillMaxWidth()
                                            )

                                            Spacer(modifier = Modifier.height(8.dp))

                                            SingleLineInputField(
                                                value = uiState.replacement,
                                                onValueChange = onReplacementChange,
                                                label = stringResource(R.string.label_replacement_word),
                                                clearDescription = stringResource(R.string.cd_clear_replacement_word),
                                                onNext = { originalFocusRequester.requestFocus() },
                                                onFocusChanged = { focusTracker.recordFocusChange() },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .focusRequester(replacementFocusRequester)
                                            )

                                            Spacer(modifier = Modifier.height(8.dp))

                                            ExpandableTextEditor(
                                                value = uiState.originalText,
                                                onValueChange = onOriginalTextChange,
                                                label = stringResource(R.string.label_original_text),
                                                expanded = false,
                                                expandContentDescription = stringResource(R.string.cd_expand_original),
                                                searchContentDescription = stringResource(R.string.cd_search_original),
                                                onExpandToggle = {
                                                    focusTracker.focusToRestore =
                                                        if (focusTracker.originalHasFocus) ExpandedEditor.ORIGINAL else null
                                                    onExpandEditorChange(ExpandedEditor.ORIGINAL)
                                                },
                                                searchState = originalSearchState,
                                                onSearchStateChange = { originalSearchState = it },
                                                focusRequester = originalFocusRequester,
                                                onFocusChanged = { isFocused ->
                                                    focusTracker.recordFocusChange()
                                                    focusTracker.originalHasFocus = isFocused
                                                    focusTracker.originalFocusedFlow.value = isFocused
                                                },
                                                onAnyFieldFocusChanged = { focusTracker.recordFocusChange() },
                                                modifier = editorModifier.bringIntoViewRequester(
                                                    originalBringIntoViewRequester
                                                ),
                                                trailingAction = {
                                                    CleanButton(
                                                        enabled = uiState.hasAnyInput,
                                                        onClick = onClearAllClick
                                                    )
                                                }
                                            )

                                            Spacer(modifier = Modifier.height(6.dp))

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Button(
                                                    onClick = onReplaceClick,
                                                    enabled = !uiState.isReplacing,
                                                    elevation = actionButtonElevation,
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    if (uiState.isReplacing) {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(18.dp),
                                                            strokeWidth = 2.dp
                                                        )
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                    }
                                                    Text(
                                                        text = stringResource(R.string.action_replace),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }

                                                Button(
                                                    onClick = onCopyClick,
                                                    enabled = uiState.replacedText.isNotEmpty(),
                                                    elevation = actionButtonElevation,
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.action_copy_result),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }

                                            Spacer(modifier = Modifier.height(6.dp))

                                            ExpandableTextEditor(
                                                value = uiState.replacedText,
                                                onValueChange = onReplacedTextChange,
                                                label = stringResource(R.string.label_result_text),
                                                expanded = false,
                                                expandContentDescription = stringResource(R.string.cd_expand_result),
                                                searchContentDescription = stringResource(R.string.cd_search_result),
                                                onExpandToggle = {
                                                    focusTracker.focusToRestore =
                                                        if (focusTracker.resultHasFocus) ExpandedEditor.RESULT else null
                                                    onExpandEditorChange(ExpandedEditor.RESULT)
                                                },
                                                searchState = resultSearchState,
                                                onSearchStateChange = { resultSearchState = it },
                                                focusRequester = resultFocusRequester,
                                                onFocusChanged = { isFocused ->
                                                    focusTracker.recordFocusChange()
                                                    focusTracker.resultHasFocus = isFocused
                                                    focusTracker.resultFocusedFlow.value = isFocused
                                                },
                                                onAnyFieldFocusChanged = { isFocused ->
                                                    focusTracker.recordFocusChange()
                                                    focusTracker.resultFocusedFlow.value =
                                                        focusTracker.resultHasFocus || isFocused
                                                },
                                                modifier = editorModifier.bringIntoViewRequester(
                                                    resultBringIntoViewRequester
                                                )
                                            )
                                        }
                                    }
                                }
                            }

                            KeyboardScrollHintOverlay(
                                scrollState = scrollState,
                                isImeVisible = stableImeBottomPadding > 0.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.BottomCenter)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyboardScrollHintOverlay(
    scrollState: ScrollState,
    isImeVisible: Boolean,
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    val canScrollHint by remember(scrollState) {
        derivedStateOf {
            scrollState.canScrollForward && scrollState.value < 24
        }
    }

    AnimatedVisibility(
        visible = isImeVisible && canScrollHint,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier
    ) {
        KeyboardScrollHint(
            onClick = {
                coroutineScope.launch {
                    scrollState.animateScrollTo(scrollState.maxValue)
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun cardContainerColor(): Color {
    return if (MaterialTheme.colorScheme.background.luminance() > 0.5f) {
        Color.White
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
}

@Composable
private fun SingleLineInputField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    clearDescription: String,
    onNext: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val iconColor = MaterialTheme.colorScheme.onSurfaceVariant
    val cardColor = cardContainerColor()
    val textFieldState = rememberSyncedTextFieldState(value = value, onValueChange = onValueChange)

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = cardColor,
        shadowElevation = 4.dp
    ) {
        OutlinedTextField(
            state = textFieldState,
            label = { Text(label) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp)
                .onFocusChanged { onFocusChanged(it.isFocused) },
            lineLimits = TextFieldLineLimits.SingleLine,
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = cardColor,
                unfocusedContainerColor = cardColor,
                disabledContainerColor = cardColor,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            onKeyboardAction = { onNext() },
            trailingIcon = if (textFieldState.text.isNotEmpty()) {
                {
                    IconButton(
                        onClick = { textFieldState.clearText() },
                        modifier = Modifier.semantics { contentDescription = clearDescription }
                    ) {
                        Canvas(modifier = Modifier.size(16.dp)) {
                            val strokeWidth = 1.8.dp.toPx()
                            drawLine(
                                color = iconColor,
                                start = Offset.Zero,
                                end = Offset(size.width, size.height),
                                strokeWidth = strokeWidth,
                                cap = StrokeCap.Round
                            )
                            drawLine(
                                color = iconColor,
                                start = Offset(size.width, 0f),
                                end = Offset(0f, size.height),
                                strokeWidth = strokeWidth,
                                cap = StrokeCap.Round
                            )
                        }
                    }
                }
            } else {
                null
            }
        )
    }
}

@Composable
private fun CleanButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 3.dp,
            pressedElevation = 1.dp,
            focusedElevation = 4.dp,
            hoveredElevation = 4.dp,
            disabledElevation = 0.dp
        )
    ) {
        Text(
            text = stringResource(R.string.action_clean),
            maxLines = 1
        )
    }
}

@Composable
private fun ExpandableTextEditor(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    expanded: Boolean,
    expandContentDescription: String,
    searchContentDescription: String,
    onExpandToggle: () -> Unit,
    searchState: EditorSearchState,
    onSearchStateChange: (EditorSearchState) -> Unit,
    focusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    onAnyFieldFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    trailingAction: (@Composable () -> Unit)? = null
) {
    val cardColor = cardContainerColor()
    val textFieldState = rememberSyncedTextFieldState(value = value, onValueChange = onValueChange)
    val editorTextScrollState = rememberScrollState()
    val textLayoutHolder = remember { TextLayoutHolder() }
    val searchFocusRequester = remember { FocusRequester() }

    val matches = remember(value, searchState.isOpen, searchState.query) {
        if (searchState.isOpen) {
            findMatchRanges(value, searchState.query)
        } else {
            emptyList()
        }
    }
    val safeActiveIndex = if (matches.isEmpty()) {
        0
    } else {
        searchState.activeMatchIndex.coerceIn(0, matches.lastIndex)
    }

    val highlightBg = MaterialTheme.colorScheme.tertiaryContainer
    val highlightFg = MaterialTheme.colorScheme.onTertiaryContainer
    val activeHighlightBg = MaterialTheme.colorScheme.primary
    val activeHighlightFg = MaterialTheme.colorScheme.onPrimary

    val searchOutputTransformation = remember(
        searchState.isOpen,
        matches,
        safeActiveIndex,
        highlightBg,
        highlightFg,
        activeHighlightBg,
        activeHighlightFg
    ) {
        if (!searchState.isOpen || matches.isEmpty()) {
            null
        } else {
            OutputTransformation {
                val textLen = length
                matches.forEachIndexed { index, range ->
                    val start = range.first.coerceIn(0, textLen)
                    val end = (range.last + 1).coerceIn(start, textLen)
                    if (start < end) {
                        val isActive = index == safeActiveIndex
                        addStyle(
                            SpanStyle(
                                background = if (isActive) activeHighlightBg else highlightBg,
                                color = if (isActive) activeHighlightFg else highlightFg
                            ),
                            start = start,
                            end = end
                        )
                    }
                }
            }
        }
    }

    LaunchedEffect(searchState.isOpen) {
        if (searchState.isOpen) {
            searchFocusRequester.requestFocus()
        }
    }

    val currentMatches by rememberUpdatedState(matches)

    LaunchedEffect(
        searchState.isOpen,
        searchState.query,
        safeActiveIndex,
        searchState.jumpNonce
    ) {
        if (!searchState.isOpen || searchState.query.isEmpty()) return@LaunchedEffect
        val activeMatches = currentMatches
        if (activeMatches.isEmpty()) return@LaunchedEffect
        val targetRange = activeMatches[safeActiveIndex.coerceIn(0, activeMatches.lastIndex)]
        val endExclusive = (targetRange.last + 1).coerceAtMost(textFieldState.text.length)
        val start = targetRange.first.coerceIn(0, endExclusive)
        textFieldState.edit {
            selection = TextRange(start, endExclusive)
        }
        val layout = textLayoutHolder.layout ?: return@LaunchedEffect
        if (start <= layout.layoutInput.text.length) {
            val box = layout.getBoundingBox(start)
            val viewportHeight = editorTextScrollState.viewportSize
            val targetY = if (viewportHeight > 0) {
                (box.top - viewportHeight / 3f).roundToInt().coerceIn(0, editorTextScrollState.maxValue)
            } else {
                box.top.roundToInt().coerceIn(0, editorTextScrollState.maxValue)
            }
            editorTextScrollState.animateScrollTo(targetY)
        }
    }

    fun jumpToPrevMatch() {
        if (matches.isEmpty()) return
        val nextIdx = if (safeActiveIndex <= 0) matches.lastIndex else safeActiveIndex - 1
        onSearchStateChange(
            searchState.copy(
                activeMatchIndex = nextIdx,
                jumpNonce = searchState.jumpNonce + 1
            )
        )
    }

    fun jumpToNextMatch() {
        if (matches.isEmpty()) return
        val nextIdx = if (safeActiveIndex >= matches.lastIndex) 0 else safeActiveIndex + 1
        onSearchStateChange(
            searchState.copy(
                activeMatchIndex = nextIdx,
                jumpNonce = searchState.jumpNonce + 1
            )
        )
    }

    Column(modifier = modifier) {
        AnimatedVisibility(
            visible = searchState.isOpen,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            EditorSearchBar(
                query = searchState.query,
                onQueryChange = { newQuery ->
                    onSearchStateChange(
                        searchState.copy(
                            query = newQuery,
                            activeMatchIndex = 0,
                            jumpNonce = searchState.jumpNonce + 1
                        )
                    )
                },
                matchCount = matches.size,
                activeMatchIndex = safeActiveIndex,
                onPrevClick = ::jumpToPrevMatch,
                onNextClick = ::jumpToNextMatch,
                onCloseClick = {
                    onSearchStateChange(searchState.copy(isOpen = false))
                },
                searchFocusRequester = searchFocusRequester,
                onFocusChanged = onAnyFieldFocusChanged,
                cardColor = cardColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
            )
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(14.dp),
            color = cardColor,
            shadowElevation = 4.dp
        ) {
            OutlinedTextField(
                state = textFieldState,
                label = { Text(label) },
                lineLimits = TextFieldLineLimits.MultiLine(),
                scrollState = editorTextScrollState,
                outputTransformation = searchOutputTransformation,
                onTextLayout = { getResult ->
                    textLayoutHolder.layout = getResult()
                },
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = cardColor,
                    unfocusedContainerColor = cardColor,
                    disabledContainerColor = cardColor,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                ),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .focusRequester(focusRequester)
                    .onFocusChanged { onFocusChanged(it.isFocused) }
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = onExpandToggle,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    elevation = ButtonDefaults.buttonElevation(
                        defaultElevation = 3.dp,
                        pressedElevation = 1.dp,
                        focusedElevation = 4.dp,
                        hoveredElevation = 4.dp,
                        disabledElevation = 0.dp
                    ),
                    modifier = Modifier.semantics {
                        contentDescription = expandContentDescription
                    }
                ) {
                    Text(
                        text = stringResource(
                            if (expanded) R.string.action_collapse else R.string.action_expand
                        ),
                        maxLines = 1
                    )
                }

                val searchButtonColors = if (searchState.isOpen) {
                    ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                } else {
                    ButtonDefaults.filledTonalButtonColors()
                }

                FilledTonalButton(
                    onClick = {
                        onSearchStateChange(
                            searchState.copy(isOpen = !searchState.isOpen)
                        )
                    },
                    colors = searchButtonColors,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    elevation = ButtonDefaults.buttonElevation(
                        defaultElevation = 3.dp,
                        pressedElevation = 1.dp,
                        focusedElevation = 4.dp,
                        hoveredElevation = 4.dp,
                        disabledElevation = 0.dp
                    ),
                    modifier = Modifier.semantics {
                        contentDescription = searchContentDescription
                    }
                ) {
                    Text(
                        text = stringResource(R.string.action_search),
                        maxLines = 1
                    )
                }
            }

            if (trailingAction != null) {
                trailingAction()
            }
        }
    }
}

@Composable
private fun EditorSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    matchCount: Int,
    activeMatchIndex: Int,
    onPrevClick: () -> Unit,
    onNextClick: () -> Unit,
    onCloseClick: () -> Unit,
    searchFocusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    cardColor: Color,
    modifier: Modifier = Modifier
) {
    val searchFieldState = rememberTextFieldState(initialText = query)
    val currentOnQueryChange by rememberUpdatedState(onQueryChange)

    LaunchedEffect(searchFieldState) {
        snapshotFlow { searchFieldState.text.toString() }
            .drop(1)
            .collect { currentOnQueryChange(it) }
    }

    LaunchedEffect(query) {
        if (searchFieldState.text.toString() != query) {
            searchFieldState.setTextAndPlaceCursorAtEnd(query)
        }
    }

    val iconColor = MaterialTheme.colorScheme.onSurface
    val disabledIconColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
    val hasMatches = matchCount > 0

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = cardColor,
        shadowElevation = 3.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(8.dp)
                    )
                    .background(
                        color = cardColor,
                        shape = RoundedCornerShape(8.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (searchFieldState.text.isEmpty()) {
                    Text(
                        text = stringResource(R.string.hint_search_word),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    state = searchFieldState,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = { onNextClick() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(searchFocusRequester)
                        .onFocusChanged { onFocusChanged(it.isFocused) }
                )
            }

            if (query.isNotEmpty()) {
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (hasMatches) "${activeMatchIndex + 1}/$matchCount" else "0/0",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (hasMatches) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    maxLines = 1
                )
            }

            val prevDescription = stringResource(R.string.cd_search_prev)
            val nextDescription = stringResource(R.string.cd_search_next)
            val closeDescription = stringResource(R.string.cd_search_close)

            IconButton(
                onClick = onPrevClick,
                enabled = hasMatches,
                modifier = Modifier
                    .size(40.dp)
                    .semantics { contentDescription = prevDescription }
            ) {
                Canvas(modifier = Modifier.size(14.dp)) {
                    val path = Path().apply {
                        moveTo(2.dp.toPx(), size.height * 0.7f)
                        lineTo(size.width / 2f, size.height * 0.28f)
                        lineTo(size.width - 2.dp.toPx(), size.height * 0.7f)
                    }
                    drawPath(
                        path = path,
                        color = if (hasMatches) iconColor else disabledIconColor,
                        style = Stroke(
                            width = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }
            }

            IconButton(
                onClick = onNextClick,
                enabled = hasMatches,
                modifier = Modifier
                    .size(40.dp)
                    .semantics { contentDescription = nextDescription }
            ) {
                Canvas(modifier = Modifier.size(14.dp)) {
                    val path = Path().apply {
                        moveTo(2.dp.toPx(), size.height * 0.3f)
                        lineTo(size.width / 2f, size.height * 0.72f)
                        lineTo(size.width - 2.dp.toPx(), size.height * 0.3f)
                    }
                    drawPath(
                        path = path,
                        color = if (hasMatches) iconColor else disabledIconColor,
                        style = Stroke(
                            width = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }
            }

            IconButton(
                onClick = onCloseClick,
                modifier = Modifier
                    .size(40.dp)
                    .semantics { contentDescription = closeDescription }
            ) {
                Canvas(modifier = Modifier.size(12.dp)) {
                    val strokeWidth = 1.8.dp.toPx()
                    drawLine(
                        color = iconColor,
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = iconColor,
                        start = Offset(size.width, 0f),
                        end = Offset(0f, size.height),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }
}

@Composable
private fun KeyboardScrollHint(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "scroll_hint")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )
    val liftProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "arrow_lift"
    )

    val waveColor = MaterialTheme.colorScheme.primary
    val pillColor = cardContainerColor().copy(alpha = 0.92f)
    val arrowColor = MaterialTheme.colorScheme.primary
    val scrollHintDescription = stringResource(R.string.cd_scroll_to_result)

    Box(
        modifier = modifier.height(52.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val width = size.width
            val height = size.height
            val baseLineY = height * 0.56f
            val waveAmp = 7.dp.toPx()
            val crestLift = 6.dp.toPx() * liftProgress
            val steps = 36

            val fillPath = Path()
            val strokePath = Path()
            for (i in 0..steps) {
                val fraction = i / steps.toFloat()
                val x = width * fraction
                val centerWeight = sin(fraction * PI).toFloat()
                val wave = sin(fraction * 2.5f * PI + wavePhase).toFloat()
                val y = baseLineY - crestLift * centerWeight + wave * waveAmp * 0.55f
                if (i == 0) {
                    fillPath.moveTo(x, y)
                    strokePath.moveTo(x, y)
                } else {
                    fillPath.lineTo(x, y)
                    strokePath.lineTo(x, y)
                }
            }
            fillPath.lineTo(width, height)
            fillPath.lineTo(0f, height)
            fillPath.close()

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        waveColor.copy(alpha = 0.14f),
                        waveColor.copy(alpha = 0.34f)
                    ),
                    startY = baseLineY - waveAmp - crestLift,
                    endY = height
                )
            )
            drawPath(
                path = strokePath,
                color = waveColor.copy(alpha = 0.45f),
                style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        Surface(
            onClick = onClick,
            modifier = Modifier
                .padding(bottom = 8.dp)
                .offset { IntOffset(x = 0, y = (-5.dp.toPx() * liftProgress).roundToInt()) }
                .semantics { contentDescription = scrollHintDescription },
            shape = CircleShape,
            color = pillColor,
            shadowElevation = 3.dp
        ) {
            Canvas(
                modifier = Modifier
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .size(width = 18.dp, height = 12.dp)
            ) {
                val strokeWidth = 2.dp.toPx()
                val midX = size.width / 2f
                val firstChevron = Path().apply {
                    moveTo(midX - 6.dp.toPx(), 5.dp.toPx())
                    lineTo(midX, 0.5.dp.toPx())
                    lineTo(midX + 6.dp.toPx(), 5.dp.toPx())
                }
                val secondChevron = Path().apply {
                    moveTo(midX - 6.dp.toPx(), 10.5.dp.toPx())
                    lineTo(midX, 6.dp.toPx())
                    lineTo(midX + 6.dp.toPx(), 10.5.dp.toPx())
                }
                drawPath(
                    path = firstChevron,
                    color = arrowColor,
                    style = Stroke(
                        width = strokeWidth,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
                drawPath(
                    path = secondChevron,
                    color = arrowColor.copy(alpha = 0.65f),
                    style = Stroke(
                        width = strokeWidth,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }
    }
}

@Preview(name = "Word Replacer (Light)", showSystemUi = true)
@Composable
private fun WordReplacerLightPreview() {
    ReplacestringTheme(darkTheme = false, dynamicColor = false) {
        WordReplacerScreen(
            uiState = WordReplacerUiState(
                targetWord = "사과",
                replacement = "배",
                originalText = "사과가 맛있습니다. 사과를 먹었습니다.",
                replacedText = "배가 맛있습니다. 배를 먹었습니다."
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onTargetWordChange = {},
            onReplacementChange = {},
            onOriginalTextChange = {},
            onReplacedTextChange = {},
            onExpandEditorChange = {},
            onReplaceClick = {},
            onClearAllClick = {},
            onCopyClick = {}
        )
    }
}

@Preview(name = "Word Replacer (Dark)", showSystemUi = true)
@Composable
private fun WordReplacerDarkPreview() {
    ReplacestringTheme(darkTheme = true, dynamicColor = false) {
        WordReplacerScreen(
            uiState = WordReplacerUiState(
                targetWord = "사과",
                replacement = "배",
                originalText = "사과가 맛있습니다.",
                replacedText = "배가 맛있습니다."
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onTargetWordChange = {},
            onReplacementChange = {},
            onOriginalTextChange = {},
            onReplacedTextChange = {},
            onExpandEditorChange = {},
            onReplaceClick = {},
            onClearAllClick = {},
            onCopyClick = {}
        )
    }
}

@Preview(name = "Keyboard Scroll Hint")
@Composable
private fun KeyboardScrollHintPreview() {
    ReplacestringTheme(darkTheme = false, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            KeyboardScrollHint(
                onClick = {},
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Preview(name = "Editor With Search Bar")
@Composable
private fun EditorWithSearchPreview() {
    ReplacestringTheme(darkTheme = false, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            ExpandableTextEditor(
                value = "사과가 맛있습니다. 사과를 또 샀습니다. 사과 주스도 좋습니다.",
                onValueChange = {},
                label = "여기에 전체 텍스트를 입력하세요…",
                expanded = false,
                expandContentDescription = "전체 텍스트 입력창 확대",
                searchContentDescription = "전체 텍스트에서 단어 검색",
                onExpandToggle = {},
                searchState = EditorSearchState(
                    isOpen = true,
                    query = "사과",
                    activeMatchIndex = 1
                ),
                onSearchStateChange = {},
                focusRequester = remember { FocusRequester() },
                onFocusChanged = {},
                onAnyFieldFocusChanged = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .padding(16.dp),
                trailingAction = {
                    CleanButton(enabled = true, onClick = {})
                }
            )
        }
    }
}
