package com.krdondon.Replacestring

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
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
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.krdondon.Replacestring.ui.theme.ReplacestringTheme
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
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
    val originalFocusedFlow: MutableStateFlow<Boolean> = MutableStateFlow(false),
    val resultFocusedFlow: MutableStateFlow<Boolean> = MutableStateFlow(false)
)

private class TextFieldSyncTracker(
    var suppressNextSnapshot: String? = null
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
                        onExpandToggle = {
                            focusTracker.focusToRestore =
                                if (focusTracker.originalHasFocus) ExpandedEditor.ORIGINAL else null
                            onExpandEditorChange(null)
                        },
                        focusRequester = originalFocusRequester,
                        onFocusChanged = { focusTracker.originalHasFocus = it },
                        modifier = Modifier
                            .widthIn(max = 520.dp)
                            .fillMaxSize()
                            .imePadding()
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
                        onExpandToggle = {
                            focusTracker.focusToRestore =
                                if (focusTracker.resultHasFocus) ExpandedEditor.RESULT else null
                            onExpandEditorChange(null)
                        },
                        focusRequester = resultFocusRequester,
                        onFocusChanged = { focusTracker.resultHasFocus = it },
                        modifier = Modifier
                            .widthIn(max = 520.dp)
                            .fillMaxSize()
                            .imePadding()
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
                            combine(
                                focusTracker.originalFocusedFlow,
                                snapshotFlow { scrollState.maxValue }
                            ) { isFocused, maxScroll ->
                                isFocused to maxScroll
                            }
                                .distinctUntilChanged()
                                .collectLatest { (isFocused, maxScroll) ->
                                    if (isFocused && maxScroll > 0) {
                                        originalBringIntoViewRequester.bringIntoView()
                                    }
                                }
                        }

                        LaunchedEffect(scrollState, resultBringIntoViewRequester) {
                            combine(
                                focusTracker.resultFocusedFlow,
                                snapshotFlow { scrollState.maxValue }
                            ) { isFocused, maxScroll ->
                                isFocused to maxScroll
                            }
                                .distinctUntilChanged()
                                .collectLatest { (isFocused, maxScroll) ->
                                    if (isFocused && maxScroll > 0) {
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
                                .imePadding()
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
                                                modifier = Modifier.fillMaxWidth()
                                            )

                                            Spacer(modifier = Modifier.height(8.dp))

                                            SingleLineInputField(
                                                value = uiState.replacement,
                                                onValueChange = onReplacementChange,
                                                label = stringResource(R.string.label_replacement_word),
                                                clearDescription = stringResource(R.string.cd_clear_replacement_word),
                                                onNext = { originalFocusRequester.requestFocus() },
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
                                                onExpandToggle = {
                                                    focusTracker.focusToRestore =
                                                        if (focusTracker.originalHasFocus) ExpandedEditor.ORIGINAL else null
                                                    onExpandEditorChange(ExpandedEditor.ORIGINAL)
                                                },
                                                focusRequester = originalFocusRequester,
                                                onFocusChanged = { isFocused ->
                                                    focusTracker.originalHasFocus = isFocused
                                                    focusTracker.originalFocusedFlow.value = isFocused
                                                },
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
                                                onExpandToggle = {
                                                    focusTracker.focusToRestore =
                                                        if (focusTracker.resultHasFocus) ExpandedEditor.RESULT else null
                                                    onExpandEditorChange(ExpandedEditor.RESULT)
                                                },
                                                focusRequester = resultFocusRequester,
                                                onFocusChanged = { isFocused ->
                                                    focusTracker.resultHasFocus = isFocused
                                                    focusTracker.resultFocusedFlow.value = isFocused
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
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val nonImeBottomInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val imeInsets = WindowInsets.ime
    val showScrollHint by remember(scrollState, density) {
        derivedStateOf {
            val imeVisible = imeInsets.getBottom(density) > nonImeBottomInsets.getBottom(density)
            imeVisible && scrollState.canScrollForward && scrollState.value < 24
        }
    }

    AnimatedVisibility(
        visible = showScrollHint,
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
                .padding(horizontal = 6.dp, vertical = 4.dp),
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
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 3.dp,
            pressedElevation = 1.dp,
            focusedElevation = 4.dp,
            hoveredElevation = 4.dp,
            disabledElevation = 0.dp
        )
    ) {
        Text(stringResource(R.string.action_clean))
    }
}

@Composable
private fun ExpandableTextEditor(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    expanded: Boolean,
    expandContentDescription: String,
    onExpandToggle: () -> Unit,
    focusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    trailingAction: (@Composable () -> Unit)? = null
) {
    val cardColor = cardContainerColor()
    val textFieldState = rememberSyncedTextFieldState(value = value, onValueChange = onValueChange)

    Column(modifier = modifier) {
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
            FilledTonalButton(
                onClick = onExpandToggle,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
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
                    )
                )
            }

            if (trailingAction != null) {
                trailingAction()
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
