package com.krdonon.microphone.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.krdonon.microphone.data.model.*
import com.krdonon.microphone.service.RecordingStateManager
import com.krdonon.microphone.ui.MainViewModel
import com.krdonon.microphone.utils.CleanupSizeComparison
import com.krdonon.microphone.utils.CleanupSizeUnit
import com.krdonon.microphone.utils.RecordingCleanupFilter
import com.krdonon.microphone.utils.RecordingCleanupHelper
import com.krdonon.microphone.utils.StorageSpaceHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsState()
    val categories by viewModel.categories.collectAsState()
    val generalCacheSizeBytes by viewModel.generalCacheSizeBytes.collectAsState()
    val isCleaningCache by viewModel.isCleaningCache.collectAsState()
    val lastCacheCleanMessage by viewModel.lastCacheCleanMessage.collectAsState()

    val activeCleanupFilter by viewModel.activeCleanupFilter.collectAsState()
    val cleanupMatchedRecordings by viewModel.cleanupMatchedRecordings.collectAsState()
    val cleanupSelectedIds by viewModel.cleanupSelectedIds.collectAsState()
    val activeCleanupFilterLabel by viewModel.activeCleanupFilterLabel.collectAsState()
    val hasExecutedCleanupScan by viewModel.hasExecutedCleanupScan.collectAsState()
    val isCleanupBusy by viewModel.isCleanupBusy.collectAsState()
    val isFileOperating by viewModel.isFileOperating.collectAsState()
    val cleanupActionMessage by viewModel.cleanupActionMessage.collectAsState()
    val usbDevices by viewModel.usbAudioDevices.collectAsState()
    val usbDiagnosticMessage by viewModel.usbDiagnosticMessage.collectAsState()
    val wavCapabilityReport by viewModel.wavCapabilityReport.collectAsState()
    val availableStorageBytes by viewModel.availableStorageBytes.collectAsState()
    val audioRoutingNotice by viewModel.audioRoutingNotice.collectAsState()
    val isRecording by RecordingStateManager.isRecording.collectAsState(initial = false)
    val activeAudioSpec by RecordingStateManager.activeAudioSpec.collectAsState(initial = null)

    var showQualityDialog by remember { mutableStateOf(false) }
    var showPrivacyPolicyDialog by remember { mutableStateOf(false) }
    var permissionGuideMessage by remember { mutableStateOf<String?>(null) }

    // 녹음 파일 정리 섹션 로컬 UI 상태
    var isCleanupExpanded by rememberSaveable { mutableStateOf(false) }
    var customSizeInput by rememberSaveable { mutableStateOf("") }
    var selectedSizeUnit by rememberSaveable { mutableStateOf(CleanupSizeUnit.MB) }
    var selectedSizeComparison by rememberSaveable { mutableStateOf(CleanupSizeComparison.AT_LEAST) }
    var sizeInputError by remember { mutableStateOf<String?>(null) }
    var shortDurationMinutes by rememberSaveable {
        mutableIntStateOf(RecordingCleanupHelper.DEFAULT_SHORT_DURATION_MINUTES)
    }
    var showDurationDialDialog by remember { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var showMoveChoiceDialog by remember { mutableStateOf(false) }
    var showMoveCategoryDialog by remember { mutableStateOf(false) }
    var showAddCategoryForCleanupDialog by remember { mutableStateOf(false) }
    var pendingFolderMoveTarget by remember { mutableStateOf<String?>(null) } // "DOWNLOADS" or "MUSIC"

    // 권한 상태는 Compose State가 아니므로 derivedStateOf 대신 mutableStateOf + 라이프사이클/콜백 갱신 사용
    var hasPhonePermissions by remember {
        mutableStateOf(arePhonePermissionsGranted(context))
    }
    var hasBluetoothPermission by remember {
        mutableStateOf(isBluetoothConnectGranted(context))
    }
    var pendingExplicitBluetoothSelection by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshGeneralCacheSize()
        viewModel.refreshAudioCapabilities()
        viewModel.refreshAvailableStorageSpace()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPhonePermissions = arePhonePermissionsGranted(context)
                hasBluetoothPermission = isBluetoothConnectGranted(context)
                viewModel.refreshGeneralCacheSize()
                viewModel.refreshAudioCapabilities()
                viewModel.refreshAvailableStorageSpace()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val phonePermissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val grantedNow = arePhonePermissionsGranted(context)
        hasPhonePermissions = grantedNow
        val allGranted = result.values.all { it } && grantedNow
        viewModel.updateBlockCalls(allGranted)
        if (!allGranted) {
            permissionGuideMessage = "녹음 중 전화 차단 기능을 사용하려면 '전화' 권한을 허용해 주세요."
        }
    }

    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val grantedNow = isBluetoothConnectGranted(context)
        hasBluetoothPermission = grantedNow
        val enabled = granted && grantedNow
        val explicitSelect = pendingExplicitBluetoothSelection
        pendingExplicitBluetoothSelection = false

        if (enabled) {
            if (explicitSelect) {
                viewModel.updateMicInputSelection(MicInputSelection.BLUETOOTH)
            } else {
                viewModel.updateUseBluetoothMic(true)
                if (settings.micInputSelection == MicInputSelection.AUTO) {
                    Toast.makeText(
                        context,
                        "자동 감지 상태에서 블루투스 연결 시 자동 사용됩니다.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        } else {
            viewModel.updateUseBluetoothMic(false)
            permissionGuideMessage = "블루투스 마이크를 사용하려면 '근처 기기' 권한을 허용해 주세요."
        }
    }

    LaunchedEffect(audioRoutingNotice) {
        audioRoutingNotice?.let { notice ->
            Toast.makeText(context, notice, Toast.LENGTH_SHORT).show()
            viewModel.consumeAudioRoutingNotice()
        }
    }

    // 설정이 ON인데 권한이 없으면(사용자가 시스템에서 권한을 철회한 경우) 자동으로 OFF로 정합성 맞춤.
    LaunchedEffect(settings.blockCallsWhileRecording, hasPhonePermissions) {
        if (settings.blockCallsWhileRecording && !arePhonePermissionsGranted(context)) {
            viewModel.updateBlockCalls(false)
        }
    }

    LaunchedEffect(settings.useBluetoothMic, hasBluetoothPermission) {
        if (settings.useBluetoothMic && !isBluetoothConnectGranted(context)) {
            viewModel.updateUseBluetoothMic(false)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "음성 녹음 설정",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로")
                    }
                }
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            // 녹음 음질 및 기본 녹음 옵션
            item(key = "quality_and_switches") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("녹음 음질", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            settings.audioQuality.label,
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { showQualityDialog = true }
                        )

                        Spacer(modifier = Modifier.height(24.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(16.dp))

                        // 스테레오 녹음
                        SettingSwitch(
                            title = "스테레오로 녹음",
                            subtitle = "마이크 하단과 상단을 함께 녹음하는 기능",
                            checked = settings.stereoRecording,
                            onCheckedChange = { viewModel.updateStereoRecording(it) }
                        )

                        Spacer(modifier = Modifier.height(16.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(16.dp))

                        // 녹음 중 전화 차단
                        SettingSwitch(
                            title = "녹음 중 전화 차단",
                            subtitle = "수신 전화를 자동 거절하여 녹음이 중단되지 않게 합니다",
                            checked = settings.blockCallsWhileRecording,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    val granted = arePhonePermissionsGranted(context)
                                    hasPhonePermissions = granted
                                    if (granted) {
                                        viewModel.updateBlockCalls(true)
                                    } else {
                                        phonePermissionsLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.READ_PHONE_STATE,
                                                Manifest.permission.ANSWER_PHONE_CALLS
                                            )
                                        )
                                    }
                                } else {
                                    viewModel.updateBlockCalls(false)
                                }
                            }
                        )

                        Spacer(modifier = Modifier.height(16.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(16.dp))

                        // 다음 녹음 자동재생
                        SettingSwitch(
                            title = "다음 녹음 자동재생",
                            subtitle = "재생이 끝나면 목록의 다음 녹음 파일을 이어서 재생합니다",
                            checked = settings.autoPlayNext,
                            onCheckedChange = { viewModel.updateAutoPlayNext(it) }
                        )
                    }
                }
            }

            // 마이크 입력 장치 및 USB-C 외장 마이크 상태 (핵심 기능)
            item(key = "mic_position") {
                MicInputSelectorCard(
                    settings = settings,
                    usbDevices = usbDevices,
                    usbDiagnosticMessage = usbDiagnosticMessage,
                    capabilityReport = wavCapabilityReport,
                    isRecording = isRecording,
                    activeAudioSpec = activeAudioSpec,
                    onSelectInput = { selection ->
                        if (selection == MicInputSelection.BLUETOOTH) {
                            val granted = isBluetoothConnectGranted(context)
                            hasBluetoothPermission = granted
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !granted) {
                                pendingExplicitBluetoothSelection = true
                                bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                            } else {
                                viewModel.updateMicInputSelection(selection)
                            }
                        } else {
                            viewModel.updateMicInputSelection(selection)
                        }
                    },
                    onUpdateBuiltInPosition = { viewModel.updateMicrophonePosition(it) },
                    onRefreshDevices = {
                        viewModel.refreshAudioCapabilities()
                        viewModel.refreshAvailableStorageSpace()
                    }
                )
            }

            // 오디오 형식 (M4A / MP3 / WAV) 및 블루투스 마이크
            item(key = "audio_format_and_bluetooth") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("오디오 재생", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.updateAudioFormat(AudioFormat.M4A) },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "M4A 확장자",
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            )
                            RadioButton(
                                selected = settings.audioFormat == AudioFormat.M4A,
                                onClick = { viewModel.updateAudioFormat(AudioFormat.M4A) }
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.updateAudioFormat(AudioFormat.MP3) },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "MP3 확장자",
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            )
                            RadioButton(
                                selected = settings.audioFormat == AudioFormat.MP3,
                                onClick = { viewModel.updateAudioFormat(AudioFormat.MP3) }
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.updateAudioFormat(AudioFormat.WAV) },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Text("WAV 확장자")
                                Text(
                                    text = "무손실 PCM 형식으로 직접 녹음합니다",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            RadioButton(
                                selected = settings.audioFormat == AudioFormat.WAV,
                                onClick = { viewModel.updateAudioFormat(AudioFormat.WAV) }
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(16.dp))

                        // 블루투스 마이크
                        SettingSwitch(
                            title = "사용 가능할 때 블루투스 마이크 사용",
                            subtitle = "자동 감지 상태를 유지하며 블루투스 연결 시 우선 사용 (USB-C 연결 시 USB-C 우선)",
                            checked = settings.useBluetoothMic,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    val granted = isBluetoothConnectGranted(context)
                                    hasBluetoothPermission = granted
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !granted) {
                                        pendingExplicitBluetoothSelection = false
                                        bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                    } else {
                                        viewModel.updateUseBluetoothMic(true)
                                        if (settings.micInputSelection == MicInputSelection.AUTO) {
                                            Toast.makeText(
                                                context,
                                                "자동 감지 모드 유지 · 블루투스 연결 시 자동 전환됩니다.",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                } else {
                                    viewModel.updateUseBluetoothMic(false)
                                    if (settings.micInputSelection == MicInputSelection.AUTO) {
                                        Toast.makeText(
                                            context,
                                            "자동 감지 모드 유지 · 블루투스 자동 전환이 꺼졌습니다.",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                        )
                    }
                }
            }

            // WAV 고해상도 녹음 설정 (WAV 형식 선택 시 표시)
            if (settings.audioFormat == AudioFormat.WAV) {
                item(key = "wav_high_res_settings") {
                    WavHighResSettingsCard(
                        settings = settings,
                        capabilityReport = wavCapabilityReport,
                        availableStorageBytes = availableStorageBytes,
                        isRecording = isRecording,
                        activeAudioSpec = activeAudioSpec,
                        onSelectSampleRate = { viewModel.updateWavSampleRate(it) },
                        onSelectBitDepth = { viewModel.updateWavBitDepth(it) }
                    )
                }
            }

            // 안전한 일반 캐시 관리 (녹음 파일 정리와 완전 독립)
            item(key = "cache_management") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("캐시 관리", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp)
                            ) {
                                Text("현재 일반 캐시 용량", fontSize = 14.sp)
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = StorageSpaceHelper.formatBytes(generalCacheSizeBytes),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            Button(
                                onClick = { viewModel.cleanGeneralCacheManually() },
                                enabled = !isCleaningCache
                            ) {
                                if (isCleaningCache) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                }
                                Text("캐시 삭제", maxLines = 1)
                            }
                        }

                        if (!lastCacheCleanMessage.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = lastCacheCleanMessage.orEmpty(),
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { viewModel.clearLastCacheCleanMessage() },
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "닫기",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(16.dp))

                        SettingSwitch(
                            title = "40분 미사용 시 캐시 자동 정리",
                            subtitle = "앱을 40분 동안 사용하지 않으면 삭제 가능한 일반 임시 캐시만 한 번 정리합니다. 녹음 파일과 설정은 안전하게 보호됩니다.",
                            checked = settings.autoCleanCacheOnIdle,
                            onCheckedChange = { viewModel.updateAutoCleanCacheOnIdle(it) }
                        )
                    }
                }
            }

            // 접이식 메뉴: 녹음 파일 정리 (개인정보 처리 메뉴 위, 일반 캐시 정리와 완전 독립)
            recordingCleanupSectionItems(
                isExpanded = isCleanupExpanded,
                onToggleExpand = { isCleanupExpanded = !isCleanupExpanded },
                customSizeInput = customSizeInput,
                onCustomSizeInputChange = { input ->
                    customSizeInput = input
                    sizeInputError = null
                },
                selectedSizeUnit = selectedSizeUnit,
                onSizeUnitChange = { selectedSizeUnit = it },
                selectedSizeComparison = selectedSizeComparison,
                onSizeComparisonChange = { selectedSizeComparison = it },
                sizeInputError = sizeInputError,
                shortDurationMinutes = shortDurationMinutes,
                onOpenDurationDial = { showDurationDialDialog = true },
                onScanCustomSize = {
                    val thresholdBytes = RecordingCleanupHelper.parseSizeInputToBytes(
                        input = customSizeInput,
                        unit = selectedSizeUnit
                    )
                    if (thresholdBytes == null) {
                        sizeInputError = "올바른 용량 숫자를 입력해 주세요 (예: 500)"
                    } else {
                        sizeInputError = null
                        val label = "${customSizeInput.trim()} ${selectedSizeUnit.label} ${selectedSizeComparison.label}"
                        viewModel.runRecordingCleanupScan(
                            RecordingCleanupFilter.CustomSize(
                                thresholdBytes = thresholdBytes,
                                comparison = selectedSizeComparison,
                                displayLabel = label
                            )
                        )
                    }
                },
                onScanLargeFiles = {
                    sizeInputError = null
                    viewModel.runRecordingCleanupScan(RecordingCleanupFilter.LargeFiles2Gb)
                },
                onScanOldFiles = {
                    sizeInputError = null
                    viewModel.runRecordingCleanupScan(RecordingCleanupFilter.OldFilesOneMonth)
                },
                onScanShortDuration = {
                    sizeInputError = null
                    viewModel.runRecordingCleanupScan(
                        RecordingCleanupFilter.ShortDuration(shortDurationMinutes)
                    )
                },
                hasExecutedScan = hasExecutedCleanupScan,
                activeFilter = activeCleanupFilter,
                activeFilterLabel = activeCleanupFilterLabel,
                matchedRecordings = cleanupMatchedRecordings,
                selectedIds = cleanupSelectedIds,
                isBusy = isCleanupBusy || isFileOperating,
                actionMessage = cleanupActionMessage,
                onDismissActionMessage = { viewModel.consumeCleanupActionMessage() },
                onClearResults = { viewModel.clearCleanupResults() },
                onToggleSelectAll = { viewModel.toggleCleanupSelectAll() },
                onToggleItem = { id -> viewModel.toggleCleanupSelection(id) },
                onRequestDelete = { showDeleteConfirmDialog = true },
                onRequestMove = { showMoveChoiceDialog = true },
                onRequestExportDownloads = { viewModel.exportCheckedCleanupRecordingsToDownloads() }
            )

            // 배터리 보호 자동 저장 (녹음 파일 정리 아래, 개인정보 위 — 별도 독립 카드)
            item(key = "low_battery_auto_save") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("배터리 보호", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(12.dp))

                        SettingSwitch(
                            title = "배터리 5% 시 녹음 파일 자동 저장",
                            subtitle = "배터리가 5% 이하로 내려가면(미충전 상태) 갑작스러운 꺼짐으로 녹음이 날아가지 않도록 안전하게 종료 후 즉시 자동 저장합니다. (MP3 설정 시에도 빠른 보호를 위해 원본 형식으로 우선 저장)",
                            checked = settings.autoSaveOnLowBattery,
                            onCheckedChange = { viewModel.updateAutoSaveOnLowBattery(it) }
                        )
                    }
                }
            }

            // 개인정보 (최하단)
            item(key = "privacy_info") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("개인정보", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(16.dp))

                        Text(
                            "개인정보 처리방침",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showPrivacyPolicyDialog = true }
                                .padding(vertical = 8.dp)
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(16.dp))

                        Text(
                            "이 앱이 사용하는 권한",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.fromParts("package", context.packageName, null)
                                    }
                                    context.startActivity(intent)
                                }
                                .padding(vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }

    // 음질 선택 다이얼로그
    if (showQualityDialog) {
        AlertDialog(
            onDismissRequest = { showQualityDialog = false },
            title = { Text("녹음 음질") },
            text = {
                Column {
                    AudioQuality.entries.forEach { quality ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.updateAudioQuality(quality)
                                    showQualityDialog = false
                                }
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(quality.label)
                            RadioButton(
                                selected = settings.audioQuality == quality,
                                onClick = {
                                    viewModel.updateAudioQuality(quality)
                                    showQualityDialog = false
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQualityDialog = false }) {
                    Text("닫기")
                }
            }
        )
    }

    // 저용량 파일 시간 설정 다이얼 다이얼로그
    if (showDurationDialDialog) {
        DurationDialDialog(
            initialMinutes = shortDurationMinutes,
            onConfirm = { newMinutes ->
                shortDurationMinutes = newMinutes
                showDurationDialDialog = false
            },
            onDismiss = { showDurationDialDialog = false }
        )
    }

    // 선택된 녹음 파일 삭제 확인 다이얼로그 (사용자 확인 필수)
    if (showDeleteConfirmDialog) {
        val selectedFiles = cleanupMatchedRecordings.filter { it.id in cleanupSelectedIds }
        val totalBytes = selectedFiles.sumOf { it.fileSize }
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            title = { Text("선택한 녹음 파일 삭제") },
            text = {
                Text(
                    "선택한 ${selectedFiles.size}개의 녹음 파일(${StorageSpaceHelper.formatBytes(totalBytes)})을 어떻게 처리할까요?\n완전 삭제 시 복구할 수 없습니다."
                )
            },
            confirmButton = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            showDeleteConfirmDialog = false
                            viewModel.deleteCheckedCleanupRecordings(
                                moveToTrash = true,
                                onStopPlaybackIfNeeded = { stopPlayback(context) }
                            )
                        }
                    ) {
                        Text("휴지통으로 이동", maxLines = 1)
                    }
                    TextButton(
                        onClick = {
                            showDeleteConfirmDialog = false
                            viewModel.deleteCheckedCleanupRecordings(
                                moveToTrash = false,
                                onStopPlaybackIfNeeded = { stopPlayback(context) }
                            )
                        }
                    ) {
                        Text("완전 삭제", color = MaterialTheme.colorScheme.error, maxLines = 1)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) {
                    Text("취소")
                }
            }
        )
    }

    // 선택된 녹음 파일 이동 대상 선택 다이얼로그
    if (showMoveChoiceDialog) {
        val selectedCount = cleanupMatchedRecordings.count { it.id in cleanupSelectedIds }
        AlertDialog(
            onDismissRequest = { showMoveChoiceDialog = false },
            title = { Text("선택한 ${selectedCount}개 파일 이동") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            showMoveChoiceDialog = false
                            showMoveCategoryDialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("카테고리로 이동", modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(
                        onClick = {
                            showMoveChoiceDialog = false
                            pendingFolderMoveTarget = "DOWNLOADS"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Download 폴더로 이동 (내보내기 후 앱에서 삭제)", modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(
                        onClick = {
                            showMoveChoiceDialog = false
                            pendingFolderMoveTarget = "MUSIC"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Music 폴더로 이동 (내보내기 후 앱에서 삭제)", modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMoveChoiceDialog = false }) {
                    Text("취소")
                }
            }
        )
    }

    // 카테고리 이동 선택 다이얼로그
    if (showMoveCategoryDialog) {
        AlertDialog(
            onDismissRequest = { showMoveCategoryDialog = false },
            title = { Text("이동할 카테고리 선택") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                    item {
                        Text(
                            text = "미지정",
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showMoveCategoryDialog = false
                                    viewModel.moveCheckedCleanupRecordingsToCategory("미지정")
                                }
                                .padding(vertical = 12.dp)
                        )
                    }
                    items(categories, key = { it.id }) { category ->
                        Text(
                            text = category.name,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showMoveCategoryDialog = false
                                    viewModel.moveCheckedCleanupRecordingsToCategory(category.name)
                                }
                                .padding(vertical = 12.dp)
                        )
                    }
                    item {
                        HorizontalDivider()
                        Text(
                            text = "+ 새 카테고리 추가",
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showMoveCategoryDialog = false
                                    showAddCategoryForCleanupDialog = true
                                }
                                .padding(vertical = 12.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMoveCategoryDialog = false }) {
                    Text("취소")
                }
            }
        )
    }

    // 정리 중 새 카테고리 생성 후 이동 다이얼로그
    if (showAddCategoryForCleanupDialog) {
        var newCategoryName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddCategoryForCleanupDialog = false },
            title = { Text("새 카테고리로 이동") },
            text = {
                OutlinedTextField(
                    value = newCategoryName,
                    onValueChange = { newCategoryName = it },
                    label = { Text("카테고리 이름") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newCategoryName.isNotBlank(),
                    onClick = {
                        val trimmed = newCategoryName.trim()
                        viewModel.addCategory(trimmed)
                        viewModel.moveCheckedCleanupRecordingsToCategory(trimmed)
                        showAddCategoryForCleanupDialog = false
                    }
                ) {
                    Text("생성 및 이동")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddCategoryForCleanupDialog = false }) {
                    Text("취소")
                }
            }
        )
    }

    // Download / Music 폴더 이동 확인 다이얼로그
    pendingFolderMoveTarget?.let { target ->
        val selectedCount = cleanupMatchedRecordings.count { it.id in cleanupSelectedIds }
        val folderName = if (target == "DOWNLOADS") "Download" else "Music/krdondon_mic"
        AlertDialog(
            onDismissRequest = { pendingFolderMoveTarget = null },
            title = { Text("$folderName 폴더로 이동") },
            text = {
                Text(
                    "선택한 ${selectedCount}개 파일을 공개 $folderName 폴더로 내보낸 뒤 앱 목록에서 제거하시겠습니까?\n내보내기에 실패한 파일은 원본이 그대로 보존됩니다."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingFolderMoveTarget = null
                        if (target == "DOWNLOADS") {
                            viewModel.moveCheckedCleanupRecordingsToDownloads(
                                onStopPlaybackIfNeeded = { stopPlayback(context) }
                            )
                        } else {
                            viewModel.moveCheckedCleanupRecordingsToMusic(
                                onStopPlaybackIfNeeded = { stopPlayback(context) }
                            )
                        }
                    }
                ) {
                    Text("이동")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingFolderMoveTarget = null }) {
                    Text("취소")
                }
            }
        )
    }

    // 개인정보 처리방침 다이얼로그
    if (showPrivacyPolicyDialog) {
        Dialog(
            onDismissRequest = { showPrivacyPolicyDialog = false }
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.9f)
            ) {
                Column {
                    // 헤더
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "개인정보 처리방침",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        IconButton(onClick = { showPrivacyPolicyDialog = false }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "닫기")
                        }
                    }
                    HorizontalDivider()

                    // WebView로 HTML 표시
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewClient = WebViewClient()
                                val webSettings = this.settings
                                webSettings.javaScriptEnabled = false
                                webSettings.loadWithOverviewMode = true
                                webSettings.useWideViewPort = true
                                loadUrl("file:///android_asset/microphone_updated.html")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }
    }

    permissionGuideMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { permissionGuideMessage = null },
            title = { Text("권한 필요") },
            text = { Text(message) },
            confirmButton = {
                TextButton(
                    onClick = {
                        permissionGuideMessage = null
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                    }
                ) {
                    Text("설정으로 이동")
                }
            },
            dismissButton = {
                TextButton(onClick = { permissionGuideMessage = null }) {
                    Text("닫기")
                }
            }
        )
    }
}

private fun arePhonePermissionsGranted(context: Context): Boolean {
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.READ_PHONE_STATE
    ) == PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ANSWER_PHONE_CALLS
        ) == PackageManager.PERMISSION_GRANTED
}

private fun isBluetoothConnectGranted(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

@Composable
fun SettingSwitch(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(title, fontSize = 14.sp)
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
