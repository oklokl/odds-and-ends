package com.krdonon.microphone.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.krdonon.microphone.data.model.AudioFormat
import com.krdonon.microphone.data.model.MicInputSelection
import com.krdonon.microphone.data.model.MicrophonePosition
import com.krdonon.microphone.data.repository.SaveRecordingStatus
import com.krdonon.microphone.service.RecordingInputMode
import com.krdonon.microphone.service.RecordingService
import com.krdonon.microphone.service.RecordingStateManager
import com.krdonon.microphone.ui.MainViewModel
import com.krdonon.microphone.ui.theme.RecordRed
import com.krdonon.microphone.utils.PendingRecordingManager
import com.krdonon.microphone.utils.StorageSpaceHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 서비스에서 내려주는 녹음 상태
    val isRecording by RecordingStateManager.isRecording.collectAsState(initial = false)
    val isPaused by RecordingStateManager.isPaused.collectAsState(initial = false)
    val isFinalizing by RecordingStateManager.isFinalizing.collectAsState(initial = false)
    val activeInputMode by RecordingStateManager.activeInputMode.collectAsState(initial = RecordingInputMode.BOTTOM_MIC)
    val activeAudioSpec by RecordingStateManager.activeAudioSpec.collectAsState(initial = null)
    val activeOutputFile by RecordingStateManager.activeOutputFile.collectAsState(initial = null)
    val activeSessionId by RecordingStateManager.activeSessionId.collectAsState(initial = null)
    val lastCompletedFile by RecordingStateManager.lastCompletedOutputFile.collectAsState(initial = null)
    val lastCompletedSessionId by RecordingStateManager.lastCompletedSessionId.collectAsState(initial = null)
    val storageWarningMessage by RecordingStateManager.storageWarningMessage.collectAsState(initial = null)
    val recordingErrorMessage by RecordingStateManager.recordingErrorMessage.collectAsState(initial = null)

    val settings by viewModel.settings.collectAsState()
    val usbDevices by viewModel.usbAudioDevices.collectAsState()
    val wavCapabilityReport by viewModel.wavCapabilityReport.collectAsState()
    val isSaving by viewModel.isSaving.collectAsState()

    // 알림바에서 정지되었는지 여부
    val stoppedFromNotification by RecordingStateManager.stoppedFromNotification.collectAsState(initial = false)

    // UI 로컬 상태 (회전/재진입 시에도 RecordingStateManager 참조로 유지)
    var currentFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    var currentSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var showSaveDialog by rememberSaveable { mutableStateOf(false) }
    var showStopConfirmOnBack by remember { mutableStateOf(false) }
    var lowSpaceStartError by remember { mutableStateOf<String?>(null) }

    val effectiveFile: File? = remember(currentFilePath, activeOutputFile, lastCompletedFile) {
        currentFilePath?.let { File(it) } ?: activeOutputFile ?: lastCompletedFile
    }
    val effectiveSessionId: String? = currentSessionId ?: activeSessionId ?: lastCompletedSessionId

    // 진입 시점에 이미 소비되지 않은 알림바 정지 플래그가 남아있으면 정리
    LaunchedEffect(Unit) {
        if (!RecordingStateManager.isRecording.value && RecordingStateManager.stoppedFromNotification.value) {
            RecordingStateManager.consumeStoppedFromNotification()
        }
    }

    LaunchedEffect(activeOutputFile, activeSessionId) {
        activeOutputFile?.let { currentFilePath = it.absolutePath }
        activeSessionId?.let { currentSessionId = it }
    }

    LaunchedEffect(lastCompletedFile, lastCompletedSessionId) {
        if (currentFilePath == null) {
            lastCompletedFile?.let { currentFilePath = it.absolutePath }
        }
        if (currentSessionId == null) {
            lastCompletedSessionId?.let { currentSessionId = it }
        }
    }

    /**
     * 알림바에서 정지된 경우:
     * - UI 상태 초기화
     * - 플래그 소비 후 목록 화면(뒤로가기)으로 이동
     */
    LaunchedEffect(stoppedFromNotification) {
        if (stoppedFromNotification) {
            currentFilePath = null
            currentSessionId = null
            showSaveDialog = false
            RecordingStateManager.consumeStoppedFromNotification()
            onNavigateBack()
        }
    }

    var previewPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    // 녹음을 안 하고 있는 상태가 일정 시간 이상 계속되면 화면 자동 종료 (저장/오류 다이얼로그 중에는 종료 금지)
    LaunchedEffect(isRecording, isFinalizing, showSaveDialog, isSaving, recordingErrorMessage) {
        if (!isRecording && !isFinalizing && !showSaveDialog && !isSaving && recordingErrorMessage == null) {
            delay(60_000)

            val stillNotRecording = !RecordingStateManager.isRecording.value &&
                !RecordingStateManager.isFinalizing.value
            if (stillNotRecording && !showSaveDialog && !viewModel.isSaving.value) {
                (context as? Activity)?.finish()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            previewPlayer?.release()
            previewPlayer = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isRecording) "일반" else "녹음 준비") },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (isSaving) return@IconButton
                            previewPlayer?.release()
                            previewPlayer = null

                            if (isRecording) {
                                showStopConfirmOnBack = true
                            } else {
                                onNavigateBack()
                            }
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로")
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(24.dp))

            val connectedUsb = usbDevices.firstOrNull()
            val displayModeLabel = if (isRecording) {
                activeAudioSpec?.routedDeviceName?.let { "${activeInputMode.label} · $it" }
                    ?: activeInputMode.label
            } else {
                when (settings.micInputSelection) {
                    MicInputSelection.USB -> connectedUsb?.let { "USB-C 외장 마이크 · ${it.productName}" }
                        ?: "USB-C 외장 마이크 (미연결)"
                    MicInputSelection.BLUETOOTH -> "블루투스 마이크"
                    MicInputSelection.TOP -> if (settings.stereoRecording) RecordingInputMode.STEREO.label else RecordingInputMode.TOP_MIC.label
                    MicInputSelection.BOTTOM -> if (settings.stereoRecording) RecordingInputMode.STEREO.label else RecordingInputMode.BOTTOM_MIC.label
                    MicInputSelection.AUTO -> when {
                        connectedUsb != null -> "자동 감지 · USB-C (${connectedUsb.productName})"
                        settings.useBluetoothMic -> "자동 감지 · 블루투스/내장"
                        settings.stereoRecording -> RecordingInputMode.STEREO.label
                        settings.microphonePosition == MicrophonePosition.TOP -> RecordingInputMode.TOP_MIC.label
                        else -> RecordingInputMode.BOTTOM_MIC.label
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = CircleShape
            ) {
                Text(
                    text = displayModeLabel,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }

            // WAV 고해상도 규격 / 실제 입력 규격 및 USB 라우팅 상태 안내 카드
            val specCardInfo: Triple<String, String?, Boolean>? = when {
                isRecording && activeAudioSpec != null -> {
                    val spec = activeAudioSpec!!
                    val line1 = "설정: ${spec.configuredSpecText}"
                    val line2 = buildString {
                        append("실제 입력: ${spec.actualInputSpecText}")
                        spec.statusNote?.let {
                            append("\n")
                            append(it)
                        }
                    }
                    Triple(line1, line2, spec.isResampledOrConverted || spec.isHardwareSpecUnknown)
                }
                !isRecording && settings.audioFormat == AudioFormat.WAV -> {
                    val ch = wavCapabilityReport?.effectiveChannels ?: if (settings.stereoRecording) 2 else 1
                    val chLabel = if (ch >= 2) "스테레오(2ch)" else "모노(1ch)"
                    val line1 = "WAV ${settings.wavSampleRate.shortLabel} · ${settings.wavBitDepth.label} · $chLabel"
                    val line2 = when {
                        settings.micInputSelection == MicInputSelection.USB && connectedUsb == null ->
                            "USB-C 외장 마이크가 연결되어 있지 않습니다."
                        wavCapabilityReport?.selectedCombinationStatus?.isSupported == false ->
                            wavCapabilityReport?.selectedCombinationStatus?.reason
                        wavCapabilityReport?.isHardwareSpecExplicit == false ->
                            "하드웨어 세부 목록 미공개 · 녹음 시작 시 실제 입력 규격(리샘플링 여부)을 확인합니다."
                        else -> wavCapabilityReport?.channelNote
                    }
                    val warn = (settings.micInputSelection == MicInputSelection.USB && connectedUsb == null) ||
                        (wavCapabilityReport?.selectedCombinationStatus?.isSupported == false)
                    Triple(line1, line2, warn)
                }
                else -> null
            }

            specCardInfo?.let { (line1, line2, isWarning) ->
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = if (isWarning) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                    },
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = line1,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isWarning) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        if (!line2.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = line2,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                color = if (isWarning) {
                                    MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.9f)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            RecordingTimerText(isRecording = isRecording)

            Spacer(modifier = Modifier.height(24.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .heightIn(min = 100.dp, max = 200.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth(0.8f)
                        .height(2.dp)
                ) {
                    drawLine(
                        color = Color.Gray,
                        start = Offset(0f, size.height / 2),
                        end = Offset(size.width, size.height / 2),
                        strokeWidth = 2f
                    )
                }

                if (isRecording && !isPaused) {
                    RealtimeWaveform(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight()
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(modifier = Modifier.size(56.dp))

                // 중앙: 녹음/일시정지/재개 버튼
                FloatingActionButton(
                    onClick = {
                        if (!isRecording) {
                            if (isSaving || isFinalizing) {
                                Toast.makeText(
                                    context,
                                    "이전 녹음을 저장하는 중입니다. 잠시 후 다시 시도해 주세요.",
                                    Toast.LENGTH_SHORT
                                ).show()
                                return@FloatingActionButton
                            }
                            val hasMicPerm = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!hasMicPerm) {
                                Toast.makeText(
                                    context,
                                    "녹음을 시작하려면 마이크 권한이 필요합니다.",
                                    Toast.LENGTH_SHORT
                                ).show()
                                return@FloatingActionButton
                            }

                            scope.launch(Dispatchers.IO) {
                                val pendingDir = PendingRecordingManager.getPendingDirectory(context)
                                if (!StorageSpaceHelper.hasEnoughSpaceToStartRecording(pendingDir)) {
                                    val free = StorageSpaceHelper.getUsableSpaceBytes(pendingDir)
                                    lowSpaceStartError =
                                        "저장 공간이 부족하여 녹음을 시작할 수 없습니다.\n현재 여유 공간: ${StorageSpaceHelper.formatBytes(free)}"
                                    return@launch
                                }

                                val (session, outputFile) = PendingRecordingManager.createNewSessionFile(
                                    context = context,
                                    audioFormat = settings.audioFormat
                                )
                                launch(Dispatchers.Main) {
                                    currentFilePath = outputFile.absolutePath
                                    currentSessionId = session.sessionId
                                    startRecordingService(context, outputFile, session.sessionId)
                                }
                            }
                        } else if (isPaused) {
                            resumeRecordingService(context)
                        } else {
                            pauseRecordingService(context)
                        }
                    },
                    containerColor = if (!isRecording || isPaused) RecordRed else Color.White,
                    shape = CircleShape,
                    modifier = Modifier.size(80.dp)
                ) {
                    Icon(
                        imageVector =
                            if (!isRecording) Icons.Default.FiberManualRecord
                            else if (isPaused) Icons.Default.FiberManualRecord
                            else Icons.Default.Pause,
                        contentDescription =
                            if (!isRecording) "녹음"
                            else if (isPaused) "재개"
                            else "일시정지",
                        tint = if (!isRecording || isPaused) Color.White else RecordRed,
                        modifier = Modifier.size(40.dp)
                    )
                }

                // 우측: 정지 버튼 (녹음 중일 때만 표시)
                if (isRecording) {
                    FloatingActionButton(
                        onClick = {
                            if (!isFinalizing) {
                                stopRecordingService(context)
                                showSaveDialog = true
                            }
                        },
                        containerColor = Color.Gray,
                        modifier = Modifier.size(56.dp)
                    ) {
                        Icon(Icons.Default.Stop, "정지")
                    }
                } else {
                    Spacer(modifier = Modifier.size(56.dp))
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    // 뒤로가기 시 녹음 중 확인 다이얼로그
    if (showStopConfirmOnBack) {
        AlertDialog(
            onDismissRequest = { showStopConfirmOnBack = false },
            title = { Text("녹음 중지") },
            text = { Text("현재 녹음이 진행 중입니다. 녹음을 중지하고 저장 화면으로 이동할까요?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showStopConfirmOnBack = false
                        stopRecordingService(context)
                        showSaveDialog = true
                    }
                ) {
                    Text("중지 후 저장")
                }
            },
            dismissButton = {
                TextButton(onClick = { showStopConfirmOnBack = false }) {
                    Text("계속 녹음")
                }
            }
        )
    }

    // 시작 전 저장 공간 부족 다이얼로그
    lowSpaceStartError?.let { msg ->
        AlertDialog(
            onDismissRequest = { lowSpaceStartError = null },
            title = { Text("저장 공간 부족") },
            text = { Text(msg) },
            confirmButton = {
                TextButton(onClick = { lowSpaceStartError = null }) {
                    Text("확인")
                }
            }
        )
    }

    // 녹음 중 저장 공간 부족 경고 다이얼로그
    storageWarningMessage?.let { warn ->
        AlertDialog(
            onDismissRequest = { RecordingStateManager.consumeStorageWarning() },
            title = { Text("저장 공간 부족 경고") },
            text = { Text(warn) },
            confirmButton = {
                TextButton(onClick = { RecordingStateManager.consumeStorageWarning() }) {
                    Text("확인")
                }
            }
        )
    }

    // 녹음 중 오류 / 긴급 종료 안내 다이얼로그
    recordingErrorMessage?.let { errMsg ->
        val hasPreservedFile = effectiveFile != null && effectiveFile.exists() && effectiveFile.length() > 0L
        AlertDialog(
            onDismissRequest = { RecordingStateManager.consumeRecordingError() },
            title = { Text("녹음 중단 안내") },
            text = { Text(errMsg) },
            confirmButton = {
                if (hasPreservedFile) {
                    TextButton(
                        onClick = {
                            RecordingStateManager.consumeRecordingError()
                            showSaveDialog = true
                        }
                    ) {
                        Text("저장하기")
                    }
                } else {
                    TextButton(onClick = { RecordingStateManager.consumeRecordingError() }) {
                        Text("확인")
                    }
                }
            },
            dismissButton = {
                if (hasPreservedFile) {
                    TextButton(onClick = { RecordingStateManager.consumeRecordingError() }) {
                        Text("나중에 저장")
                    }
                }
            }
        )
    }

    // 저장 다이얼로그 (앱 안에서 정지 버튼 눌렀을 때 또는 복구 저장 시 사용)
    if (showSaveDialog) {
        SaveRecordingDialog(
            viewModel = viewModel,
            file = effectiveFile,
            sessionId = effectiveSessionId,
            onDismiss = {
                showSaveDialog = false
                RecordingStateManager.updateElapsedTime(0L)
                RecordingStateManager.clearLastCompletedSession()
                currentFilePath = null
                currentSessionId = null
                onNavigateBack()
            }
        )
    }
}

@Composable
fun SaveRecordingDialog(
    viewModel: MainViewModel,
    file: File?,
    sessionId: String? = null,
    initialFileName: String? = null,
    initialCategory: String = "미지정",
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var fileName by rememberSaveable { mutableStateOf(initialFileName ?: viewModel.generateFileName()) }
    var selectedCategory by rememberSaveable { mutableStateOf(initialCategory) }
    val categories by viewModel.categories.collectAsState()
    var showAddCategoryDialog by remember { mutableStateOf(false) }
    var expandedCategoryMenu by remember { mutableStateOf(false) }
    var showDiscardConfirmDialog by remember { mutableStateOf(false) }

    val isRecording by RecordingStateManager.isRecording.collectAsState(initial = false)
    val isFinalizing by RecordingStateManager.isFinalizing.collectAsState(initial = false)
    val isSaving by viewModel.isSaving.collectAsState()
    val conversionProgress by viewModel.conversionProgress.collectAsState()
    val savingStatusMessage by viewModel.savingStatusMessage.collectAsState()
    val lastSaveResult by viewModel.lastSaveResult.collectAsState()
    val settings by viewModel.settings.collectAsState()

    val isStopInProgress = isRecording || isFinalizing
    val activeResult = lastSaveResult?.takeIf { res ->
        sessionId == null || res.sessionId == sessionId
    }

    LaunchedEffect(activeResult) {
        if (activeResult?.isFullSuccess == true) {
            viewModel.consumeLastSaveResult()
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (!isSaving && !isStopInProgress) {
                if (activeResult != null) {
                    viewModel.consumeLastSaveResult()
                    onDismiss()
                } else {
                    showDiscardConfirmDialog = true
                }
            }
        },
        title = { Text("녹음 파일 저장") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                if (isStopInProgress) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("녹음 파일을 안전하게 마무리하는 중...", fontSize = 13.sp)
                    }
                }

                if (activeResult != null && !activeResult.isFullSuccess) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            val headerText = if (activeResult.status == SaveRecordingStatus.PARTIAL_SUCCESS) {
                                "일부 분할 파일(${activeResult.savedRecordings.size}개)만 저장되었으며, ${activeResult.failedParts.size}개 파일 저장에 실패했습니다."
                            } else {
                                "녹음 파일 저장에 실패했습니다. 원본 녹음 파일은 안전하게 보존되었습니다."
                            }
                            Text(
                                text = headerText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            activeResult.errorSummary?.let { err ->
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = err,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text("파일 이름") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isSaving && !isStopInProgress && activeResult?.status != SaveRecordingStatus.PARTIAL_SUCCESS
                )
                Spacer(modifier = Modifier.height(16.dp))

                Text("카테고리", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(modifier = Modifier.height(8.dp))

                Box {
                    OutlinedButton(
                        onClick = { if (!isSaving && !isStopInProgress) expandedCategoryMenu = true },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isSaving && !isStopInProgress
                    ) {
                        Text(
                            text = selectedCategory,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.Default.ArrowDropDown, null)
                    }

                    DropdownMenu(
                        expanded = expandedCategoryMenu,
                        onDismissRequest = { expandedCategoryMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("미지정") },
                            onClick = {
                                selectedCategory = "미지정"
                                expandedCategoryMenu = false
                            }
                        )
                        categories.forEach { category ->
                            DropdownMenuItem(
                                text = { Text(category.name) },
                                onClick = {
                                    selectedCategory = category.name
                                    expandedCategoryMenu = false
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("+ 새 카테고리 추가") },
                            onClick = {
                                expandedCategoryMenu = false
                                showAddCategoryDialog = true
                            }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (activeResult != null && !activeResult.isFullSuccess && settings.audioFormat == AudioFormat.MP3) {
                    TextButton(
                        enabled = !isSaving && !isStopInProgress && fileName.isNotBlank(),
                        onClick = {
                            val safeName = fileName.trim()
                            val pendingSession = sessionId?.let {
                                PendingRecordingManager.getSession(context, it)
                            }
                            viewModel.consumeLastSaveResult()
                            if (pendingSession != null) {
                                viewModel.savePendingSession(
                                    session = pendingSession,
                                    fileName = safeName,
                                    category = selectedCategory,
                                    targetFormat = AudioFormat.M4A
                                )
                            } else if (file != null) {
                                viewModel.saveRecording(file, safeName, selectedCategory, AudioFormat.M4A)
                            }
                        }
                    ) {
                        Text("원본 M4A 저장")
                    }
                }

                TextButton(
                    enabled = !isSaving && !isStopInProgress && fileName.isNotBlank(),
                    onClick = {
                        val safeName = fileName.trim()
                        if (safeName.isNotEmpty()) {
                            viewModel.consumeLastSaveResult()
                            val pendingSession = sessionId?.let {
                                PendingRecordingManager.getSession(context, it)
                            }
                            when {
                                pendingSession != null -> {
                                    viewModel.savePendingSession(
                                        session = pendingSession,
                                        fileName = safeName,
                                        category = selectedCategory,
                                        targetFormat = settings.audioFormat
                                    )
                                }
                                file != null -> {
                                    viewModel.saveRecording(
                                        tempFile = file,
                                        fileName = safeName,
                                        category = selectedCategory,
                                        targetFormat = settings.audioFormat
                                    )
                                }
                                else -> onDismiss()
                            }
                        }
                    }
                ) {
                    Text(if (activeResult != null && !activeResult.isFullSuccess) "다시 시도" else "저장")
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (activeResult != null && !activeResult.isFullSuccess) {
                    TextButton(
                        enabled = !isSaving,
                        onClick = {
                            viewModel.consumeLastSaveResult()
                            onDismiss()
                        }
                    ) {
                        Text("나중에 저장")
                    }
                }
                TextButton(
                    enabled = !isSaving && !isStopInProgress,
                    onClick = { showDiscardConfirmDialog = true }
                ) {
                    Text("취소")
                }
            }
        }
    )

    // 취소(삭제) 확인 다이얼로그
    if (showDiscardConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardConfirmDialog = false },
            title = { Text("녹음 삭제 확인") },
            text = { Text("녹음을 저장하지 않고 삭제하시겠습니까?\n삭제하면 분할된 임시 파일도 모두 제거되며 복구할 수 없습니다.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardConfirmDialog = false
                        viewModel.consumeLastSaveResult()
                        if (sessionId != null) {
                            viewModel.discardPendingSession(sessionId)
                        } else if (file != null) {
                            val resolved = PendingRecordingManager.findSessionByFile(context, file)
                            if (resolved != null) {
                                viewModel.discardPendingSession(resolved.sessionId)
                            } else {
                                PendingRecordingManager.discoverPartFilesForBase(file).forEach { (_, f) ->
                                    f.delete()
                                }
                            }
                        }
                        onDismiss()
                    }
                ) {
                    Text("삭제", color = Color.Red)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardConfirmDialog = false }) {
                    Text("계속 편집")
                }
            }
        )
    }

    // 저장 / MP3 변환 진행률 팝업 다이얼로그
    if (isSaving || conversionProgress != null) {
        val progressValue = conversionProgress ?: 0f
        AlertDialog(
            onDismissRequest = { /* 저장/변환 중 닫기 방지 */ },
            title = { Text(savingStatusMessage ?: "MP3 변환 및 저장 중...") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (conversionProgress != null) {
                        LinearProgressIndicator(
                            progress = { progressValue },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "${(progressValue * 100).toInt()}%",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { viewModel.cancelActiveSave() }) {
                    Text("작업 취소")
                }
            }
        )
    }

    // 카테고리 추가 다이얼로그
    if (showAddCategoryDialog) {
        var newCategoryName by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showAddCategoryDialog = false },
            title = { Text("새 카테고리") },
            text = {
                OutlinedTextField(
                    value = newCategoryName,
                    onValueChange = { newCategoryName = it },
                    label = { Text("카테고리 이름") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = newCategoryName.trim()
                        if (trimmed.isNotEmpty()) {
                            viewModel.addCategory(trimmed)
                            selectedCategory = trimmed
                        }
                        showAddCategoryDialog = false
                    }
                ) {
                    Text("추가")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddCategoryDialog = false }) {
                    Text("취소")
                }
            }
        )
    }
}

fun formatTime(millis: Long): String {
    val safeMillis = millis.coerceAtLeast(0L)
    val totalSeconds = safeMillis / 1000L
    val hours = (totalSeconds / 3600L).coerceAtMost(99L)
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    val tenths = (safeMillis / 100L) % 10L
    return String.format(Locale.US, "%02d:%02d:%02d.%d", hours, minutes, seconds, tenths)
}

fun startRecordingService(context: Context, outputFile: File, sessionId: String? = null) {
    val intent = Intent(context, RecordingService::class.java).apply {
        action = RecordingService.ACTION_START_RECORDING
        putExtra(RecordingService.EXTRA_OUTPUT_FILE, outputFile.absolutePath)
        if (sessionId != null) {
            putExtra(RecordingService.EXTRA_SESSION_ID, sessionId)
        }
    }
    context.startForegroundService(intent)
}

fun pauseRecordingService(context: Context) {
    val intent = Intent(context, RecordingService::class.java).apply {
        action = RecordingService.ACTION_PAUSE_RECORDING
    }
    context.startService(intent)
}

fun resumeRecordingService(context: Context) {
    val intent = Intent(context, RecordingService::class.java).apply {
        action = RecordingService.ACTION_RESUME_RECORDING
    }
    context.startService(intent)
}

fun stopRecordingService(context: Context) {
    RecordingStateManager.markFinalizing(true)
    val intent = Intent(context, RecordingService::class.java).apply {
        action = RecordingService.ACTION_STOP_RECORDING
    }
    context.startService(intent)
}

@Composable
private fun RecordingTimerText(
    isRecording: Boolean
) {
    val elapsedTime by RecordingStateManager.elapsedTime.collectAsState(initial = 0L)
    val tenthsBucket = elapsedTime.coerceAtLeast(0L) / 100L
    val formattedTime = remember(tenthsBucket) {
        formatTime(tenthsBucket * 100L)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        val timerFontSize = (maxWidth.value / 360f).coerceIn(0.75f, 1f) * 46f
        Text(
            text = formattedTime,
            fontSize = timerFontSize.sp,
            fontWeight = FontWeight.Light,
            maxLines = 1,
            softWrap = false,
            color = if (isRecording) RecordRed else Color.Gray,
            style = LocalTextStyle.current.copy(
                fontFeatureSettings = "tnum"
            )
        )
    }
}

@Composable
fun RealtimeWaveform(
    modifier: Modifier = Modifier,
    historySize: Int = 80
) {
    val amplitude by RecordingStateManager.amplitude.collectAsState(initial = 0)
    val latestNormalized by rememberUpdatedState((amplitude / 32767f).coerceIn(0f, 1f))

    val buffer = remember { FloatArray(historySize) { 0f } }
    var index by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        while (isActive) {
            buffer[index] = latestNormalized
            index = (index + 1) % historySize
            delay(60L)
        }
    }

    Canvas(modifier = modifier) {
        val barWidth = size.width / historySize
        val centerY = size.height / 2f

        for (i in 0 until historySize) {
            val value = buffer[(index + i) % historySize]
            val barHeight = value * size.height

            drawLine(
                color = Color.Red,
                start = Offset(
                    x = i * barWidth + barWidth / 2f,
                    y = centerY - barHeight / 2f
                ),
                end = Offset(
                    x = i * barWidth + barWidth / 2f,
                    y = centerY + barHeight / 2f
                ),
                strokeWidth = barWidth * 0.6f
            )
        }
    }
}
