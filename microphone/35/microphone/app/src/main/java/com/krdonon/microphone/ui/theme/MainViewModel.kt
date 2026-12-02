package com.krdonon.microphone.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.media.AudioDeviceCallback
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.krdonon.microphone.data.model.AppSettings
import com.krdonon.microphone.data.model.AudioFormat
import com.krdonon.microphone.data.model.AudioQuality
import com.krdonon.microphone.data.model.Category
import com.krdonon.microphone.data.model.MicInputSelection
import com.krdonon.microphone.data.model.MicrophonePosition
import com.krdonon.microphone.data.model.RecordingFile
import com.krdonon.microphone.data.model.StorageLocation
import com.krdonon.microphone.data.model.WavBitDepth
import com.krdonon.microphone.data.model.WavSampleRate
import com.krdonon.microphone.data.repository.CategoryRepository
import com.krdonon.microphone.data.repository.RecordingRepository
import com.krdonon.microphone.data.repository.SaveRecordingResult
import com.krdonon.microphone.data.repository.SettingsRepository
import com.krdonon.microphone.service.FileOperationManager
import com.krdonon.microphone.service.FileOperationProgressState
import com.krdonon.microphone.service.FileOperationResult
import com.krdonon.microphone.service.FileOperationStatus
import com.krdonon.microphone.service.FileOperationType
import com.krdonon.microphone.service.PlaybackStateManager
import com.krdonon.microphone.service.RecordingSaveManager
import com.krdonon.microphone.service.RecordingStateManager
import com.krdonon.microphone.utils.AudioDeviceCapabilityHelper
import com.krdonon.microphone.utils.AutoCacheCleanupManager
import com.krdonon.microphone.utils.CacheCleaner
import com.krdonon.microphone.utils.PendingRecordingManager
import com.krdonon.microphone.utils.PendingRecordingSession
import com.krdonon.microphone.utils.RecordingCleanupFilter
import com.krdonon.microphone.utils.RecordingCleanupHelper
import com.krdonon.microphone.utils.StorageSpaceHelper
import com.krdonon.microphone.utils.UsbAudioDeviceInfo
import com.krdonon.microphone.utils.WavCapabilityReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

class MainViewModel(context: Context) : ViewModel() {

    private val appContext = context.applicationContext
    private val settingsRepository = SettingsRepository(appContext)
    private val recordingRepository = RecordingRepository.getInstance(appContext)
    private val categoryRepository = CategoryRepository(appContext)
    private val sharingStarted = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000)

    val settings: StateFlow<AppSettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, sharingStarted, AppSettings())

    val recordings: StateFlow<List<RecordingFile>> = recordingRepository.recordingsFlow
        .stateIn(viewModelScope, sharingStarted, emptyList())

    val trashRecordings: StateFlow<List<RecordingFile>> = recordingRepository.trashFlow
        .stateIn(viewModelScope, sharingStarted, emptyList())

    val categories: StateFlow<List<Category>> = categoryRepository.categoriesFlow
        .stateIn(viewModelScope, sharingStarted, emptyList())

    val recoverableSessions: StateFlow<List<PendingRecordingSession>> =
        PendingRecordingManager.recoverableSessions

    val isSaving: StateFlow<Boolean> = RecordingSaveManager.isSaving
    val conversionProgress: StateFlow<Float?> = RecordingSaveManager.conversionProgress
    val savingStatusMessage: StateFlow<String?> = RecordingSaveManager.savingStatusMessage
    val lastSaveResult: StateFlow<SaveRecordingResult?> = RecordingSaveManager.lastSaveResult

    val activeFileOperation: StateFlow<FileOperationProgressState?> = FileOperationManager.activeOperation
    val isFileOperating: StateFlow<Boolean> = FileOperationManager.isOperating
    val lastFileOperationResult: StateFlow<FileOperationResult?> = FileOperationManager.lastResult

    private var lastHandledCleanupResultId: String? = null

    private val _currentRecording = MutableStateFlow<File?>(null)
    val currentRecording: StateFlow<File?> = _currentRecording.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    // 현재 선택된 카테고리 필터
    private val _selectedCategoryFilter = MutableStateFlow<String?>(null)
    val selectedCategoryFilter: StateFlow<String?> = _selectedCategoryFilter.asStateFlow()

    // ───── USB-C 외장 마이크 및 WAV 지원 규격 상태 ─────
    private val _usbAudioDevices = MutableStateFlow<List<UsbAudioDeviceInfo>>(emptyList())
    val usbAudioDevices: StateFlow<List<UsbAudioDeviceInfo>> = _usbAudioDevices.asStateFlow()

    private val _usbDiagnosticMessage = MutableStateFlow<String?>(null)
    val usbDiagnosticMessage: StateFlow<String?> = _usbDiagnosticMessage.asStateFlow()

    private val _wavCapabilityReport = MutableStateFlow<WavCapabilityReport?>(null)
    val wavCapabilityReport: StateFlow<WavCapabilityReport?> = _wavCapabilityReport.asStateFlow()

    private val _availableStorageBytes = MutableStateFlow(0L)
    val availableStorageBytes: StateFlow<Long> = _availableStorageBytes.asStateFlow()

    private val _audioRoutingNotice = MutableStateFlow<String?>(null)
    val audioRoutingNotice: StateFlow<String?> = _audioRoutingNotice.asStateFlow()

    private val capabilityRefreshMutex = Mutex()
    private var lastKnownUsbTarget: Boolean? = null

    private var audioDeviceCallback: AudioDeviceCallback? = null
    private var usbReceiver: BroadcastReceiver? = null

    // ───── 일반 캐시 관리 상태 (녹음 파일 정리와 완전 독립) ─────
    private val _generalCacheSizeBytes = MutableStateFlow(0L)
    val generalCacheSizeBytes: StateFlow<Long> = _generalCacheSizeBytes.asStateFlow()

    private val _isCleaningCache = MutableStateFlow(false)
    val isCleaningCache: StateFlow<Boolean> = _isCleaningCache.asStateFlow()

    private val _lastCacheCleanMessage = MutableStateFlow<String?>(null)
    val lastCacheCleanMessage: StateFlow<String?> = _lastCacheCleanMessage.asStateFlow()

    // ───── 녹음 파일 정리 상태 (캐시 관리와 완전 독립) ─────
    private val _activeCleanupFilter = MutableStateFlow<RecordingCleanupFilter?>(null)
    val activeCleanupFilter: StateFlow<RecordingCleanupFilter?> = _activeCleanupFilter.asStateFlow()

    private val _cleanupMatchedRecordings = MutableStateFlow<List<RecordingFile>>(emptyList())
    val cleanupMatchedRecordings: StateFlow<List<RecordingFile>> = _cleanupMatchedRecordings.asStateFlow()

    private val _cleanupSelectedIds = MutableStateFlow<Set<String>>(emptySet())
    val cleanupSelectedIds: StateFlow<Set<String>> = _cleanupSelectedIds.asStateFlow()

    private val _activeCleanupFilterLabel = MutableStateFlow<String?>(null)
    val activeCleanupFilterLabel: StateFlow<String?> = _activeCleanupFilterLabel.asStateFlow()

    private val _hasExecutedCleanupScan = MutableStateFlow(false)
    val hasExecutedCleanupScan: StateFlow<Boolean> = _hasExecutedCleanupScan.asStateFlow()

    private val _isCleanupBusy = MutableStateFlow(false)
    val isCleanupBusy: StateFlow<Boolean> = _isCleanupBusy.asStateFlow()

    private val _cleanupActionMessage = MutableStateFlow<String?>(null)
    val cleanupActionMessage: StateFlow<String?> = _cleanupActionMessage.asStateFlow()

    fun setSelectedCategoryFilter(categoryName: String?) {
        _selectedCategoryFilter.value = categoryName
    }

    init {
        loadRecordings()
        scanRecoverableSessions()
        refreshGeneralCacheSize()
        refreshAvailableStorageSpace()

        audioDeviceCallback = AudioDeviceCapabilityHelper.registerAudioDeviceObserver(appContext) {
            refreshAudioCapabilities()
        }

        val usbFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                AudioDeviceCapabilityHelper.clearProbeCache()
                refreshAudioCapabilities()
            }
        }
        usbReceiver = receiver
        try {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                usbFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Exception) {}

        viewModelScope.launch {
            settings.collect { latestSettings ->
                refreshAudioCapabilities(latestSettings)
            }
        }

        viewModelScope.launch {
            AutoCacheCleanupManager.cacheCleanedVersion.collect {
                refreshGeneralCacheSize()
            }
        }

        viewModelScope.launch {
            FileOperationManager.lastResult.collect { result ->
                if (result != null &&
                    result.isFromCleanupSection &&
                    result.operationId != lastHandledCleanupResultId
                ) {
                    lastHandledCleanupResultId = result.operationId
                    val isMutatingOp = result.type == FileOperationType.MOVE_TO_TRASH ||
                        result.type == FileOperationType.DELETE_PERMANENTLY ||
                        result.type == FileOperationType.MOVE_TO_DOWNLOADS ||
                        result.type == FileOperationType.MOVE_TO_MUSIC ||
                        result.type == FileOperationType.MOVE_TO_CATEGORY
                    if (isMutatingOp && result.affectedRecordingIds.isNotEmpty()) {
                        if (result.type != FileOperationType.MOVE_TO_CATEGORY) {
                            _cleanupMatchedRecordings.value = _cleanupMatchedRecordings.value
                                .filterNot { it.id in result.affectedRecordingIds }
                            _cleanupSelectedIds.value = _cleanupSelectedIds.value - result.affectedRecordingIds
                        }
                        rescanCleanupAfterMutation()
                    }
                    if (result.status != FileOperationStatus.CANCELLED) {
                        _cleanupActionMessage.value = result.message
                    }
                }
            }
        }
    }

    override fun onCleared() {
        AudioDeviceCapabilityHelper.unregisterAudioDeviceObserver(appContext, audioDeviceCallback)
        audioDeviceCallback = null
        usbReceiver?.let { receiver ->
            try {
                appContext.unregisterReceiver(receiver)
            } catch (_: Exception) {}
        }
        usbReceiver = null
    }

    fun refreshAudioCapabilities(targetSettings: AppSettings = settings.value) {
        viewModelScope.launch(Dispatchers.IO) {
            capabilityRefreshMutex.withLock {
                val usbDevices = AudioDeviceCapabilityHelper.getUsbAudioDeviceSummaries(appContext)
                val diagnostic = AudioDeviceCapabilityHelper.inspectUsbBusDiagnostic(appContext)
                val allowProbe = !RecordingStateManager.isRecording.value
                var report = AudioDeviceCapabilityHelper.evaluateWavCompatibility(
                    context = appContext,
                    settings = targetSettings,
                    allowAudioRecordProbe = allowProbe
                )

                val previousUsb = lastKnownUsbTarget
                val currentUsb = report.isUsbTarget
                lastKnownUsbTarget = currentUsb

                val targetReady = report.targetDeviceId != null || !currentUsb
                var resolvedRate = targetSettings.wavSampleRate
                var resolvedDepth = targetSettings.wavBitDepth
                var changeReason: String? = null

                if (targetReady) {
                    if (previousUsb == true && !currentUsb) {
                        val builtInPreset = settingsRepository.getSavedBuiltInWavPreset()
                        resolvedRate = builtInPreset.sampleRate
                        resolvedDepth = builtInPreset.bitDepth
                        changeReason = "USB-C 마이크 연결이 해제되어 이전/기본 내장 마이크 설정으로 복구되었습니다"
                    } else if (previousUsb == false && currentUsb) {
                        val usbPreset = settingsRepository.getSavedUsbWavPreset()
                        if (usbPreset != null) {
                            resolvedRate = usbPreset.sampleRate
                            resolvedDepth = usbPreset.bitDepth
                            changeReason = "USB-C 마이크가 연결되어 이전 USB WAV 설정으로 복구되었습니다"
                        }
                    }

                    // 선택한(또는 복구한) 비트 깊이가 현재 장치에서 지원되지 않으면 호환되는 값으로 자동 적응
                    val checkSettingsForDepth = targetSettings.copy(
                        wavSampleRate = resolvedRate,
                        wavBitDepth = resolvedDepth
                    )
                    var checkReport = if (checkSettingsForDepth == targetSettings) {
                        report
                    } else {
                        AudioDeviceCapabilityHelper.evaluateWavCompatibility(
                            context = appContext,
                            settings = checkSettingsForDepth,
                            allowAudioRecordProbe = allowProbe
                        )
                    }

                    if (checkReport.bitDepthStatuses[resolvedDepth]?.isSupported == false) {
                        val builtInDepth = if (!currentUsb) settingsRepository.getSavedBuiltInWavPreset().bitDepth else WavBitDepth.PCM_16
                        resolvedDepth = when {
                            checkReport.bitDepthStatuses[builtInDepth]?.isSupported == true -> builtInDepth
                            checkReport.bitDepthStatuses[WavBitDepth.PCM_16]?.isSupported == true -> WavBitDepth.PCM_16
                            else -> WavBitDepth.entries.firstOrNull { checkReport.bitDepthStatuses[it]?.isSupported == true }
                                ?: WavBitDepth.PCM_16
                        }
                        if (changeReason == null) {
                            changeReason = "현재 마이크가 지원하지 않는 비트 깊이를 지원 규격으로 자동 조정했습니다"
                        }
                        checkReport = AudioDeviceCapabilityHelper.evaluateWavCompatibility(
                            context = appContext,
                            settings = targetSettings.copy(
                                wavSampleRate = resolvedRate,
                                wavBitDepth = resolvedDepth
                            ),
                            allowAudioRecordProbe = allowProbe
                        )
                    }

                    // 선택한(또는 복구한) 샘플링 주파수가 현재 장치에서 지원되지 않으면 이전/기본값(48kHz) 또는 지원 주파수로 자동 적응
                    if (checkReport.sampleRateStatuses[resolvedRate]?.isSupported == false) {
                        val builtInRate = if (!currentUsb) settingsRepository.getSavedBuiltInWavPreset().sampleRate else WavSampleRate.HZ_48000
                        resolvedRate = when {
                            checkReport.sampleRateStatuses[builtInRate]?.isSupported == true -> builtInRate
                            checkReport.sampleRateStatuses[WavSampleRate.HZ_48000]?.isSupported == true -> WavSampleRate.HZ_48000
                            else -> WavSampleRate.entries.lastOrNull { checkReport.sampleRateStatuses[it]?.isSupported == true }
                                ?: WavSampleRate.HZ_48000
                        }
                        if (changeReason == null) {
                            changeReason = "현재 마이크가 지원하지 않는 주파수를 지원 규격으로 자동 조정했습니다"
                        }
                        checkReport = AudioDeviceCapabilityHelper.evaluateWavCompatibility(
                            context = appContext,
                            settings = targetSettings.copy(
                                wavSampleRate = resolvedRate,
                                wavBitDepth = resolvedDepth
                            ),
                            allowAudioRecordProbe = allowProbe
                        )
                    }

                    report = checkReport

                    if (resolvedRate != targetSettings.wavSampleRate || resolvedDepth != targetSettings.wavBitDepth) {
                        settingsRepository.applyAdaptedWavSettings(resolvedRate, resolvedDepth)
                        if (targetSettings.audioFormat == AudioFormat.WAV) {
                            val prefix = changeReason ?: "현재 마이크 환경에 맞게 WAV 설정이 조정되었습니다"
                            _audioRoutingNotice.value = "$prefix (${resolvedRate.shortLabel} · ${resolvedDepth.label})"
                        }
                    }
                }

                _usbAudioDevices.value = usbDevices
                _usbDiagnosticMessage.value = diagnostic
                _wavCapabilityReport.value = report
            }
        }
    }

    fun consumeAudioRoutingNotice() {
        _audioRoutingNotice.value = null
    }

    fun refreshAvailableStorageSpace() {
        viewModelScope.launch(Dispatchers.IO) {
            val pendingDir = PendingRecordingManager.getPendingDirectory(appContext)
            _availableStorageBytes.value = StorageSpaceHelper.getUsableSpaceBytes(pendingDir)
        }
    }

    fun loadRecordings() {
        viewModelScope.launch {
            recordingRepository.loadRecordings()
        }
    }

    fun scanRecoverableSessions() {
        viewModelScope.launch(Dispatchers.IO) {
            PendingRecordingManager.scanRecoverableSessions(
                context = appContext,
                activeRecordingSessionId = RecordingStateManager.activeSessionId.value,
                activeSavingSessionId = RecordingSaveManager.activeSavingSessionId.value
            )
        }
    }

    fun saveRecording(
        tempFile: File,
        fileName: String,
        category: String,
        targetFormat: AudioFormat = settings.value.audioFormat,
        onResult: ((SaveRecordingResult) -> Unit)? = null
    ) {
        val bitrateKbps = settings.value.audioQuality.bitrate / 1000
        RecordingSaveManager.startSaveRecording(
            context = appContext,
            tempFile = tempFile,
            fileName = fileName,
            category = category,
            targetFormat = targetFormat,
            targetBitrateKbps = bitrateKbps,
            onResult = { result ->
                if (result.isFullSuccess) {
                    _currentRecording.value = null
                }
                onResult?.invoke(result)
            }
        )
    }

    fun savePendingSession(
        session: PendingRecordingSession,
        fileName: String,
        category: String,
        targetFormat: AudioFormat,
        onResult: ((SaveRecordingResult) -> Unit)? = null
    ) {
        val bitrateKbps = settings.value.audioQuality.bitrate / 1000
        val remainingIndices = session.parts
            .filter { !it.isSaved }
            .map { it.partIndex }
            .toSet()
            .takeIf { it.isNotEmpty() }

        RecordingSaveManager.startSaveSession(
            context = appContext,
            session = session,
            fileName = fileName,
            category = category,
            targetFormat = targetFormat,
            targetBitrateKbps = bitrateKbps,
            onlyPartIndices = remainingIndices,
            onResult = { result ->
                if (result.isFullSuccess) {
                    _currentRecording.value = null
                }
                onResult?.invoke(result)
            }
        )
    }

    fun discardPendingSession(sessionId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            PendingRecordingManager.discardSession(appContext, sessionId)
            if (RecordingStateManager.lastCompletedSessionId.value == sessionId) {
                RecordingStateManager.clearLastCompletedSession()
            }
        }
    }

    fun cancelActiveSave() {
        RecordingSaveManager.cancelActiveSave()
    }

    fun consumeLastSaveResult() {
        RecordingSaveManager.consumeLastSaveResult()
    }

    fun cancelActiveFileOperation() {
        FileOperationManager.cancelActiveOperation()
    }

    fun consumeFileOperationResult() {
        FileOperationManager.consumeLastResult()
    }

    fun deleteRecording(recording: RecordingFile, moveToTrash: Boolean = false) {
        if (moveToTrash) {
            FileOperationManager.startMoveToTrash(appContext, listOf(recording))
        } else {
            FileOperationManager.startDeletePermanently(appContext, listOf(recording))
        }
    }

    fun restoreRecording(recording: RecordingFile) {
        FileOperationManager.startRestoreFromTrash(appContext, listOf(recording))
    }

    fun exportRecordingToMusic(recording: RecordingFile) {
        FileOperationManager.startExportToMusic(appContext, listOf(recording))
    }

    fun exportRecordingToDownloads(recording: RecordingFile) {
        FileOperationManager.startExportToDownloads(appContext, listOf(recording))
    }

    fun emptyTrash() {
        FileOperationManager.startEmptyTrash(appContext)
    }

    fun renameRecording(recording: RecordingFile, newName: String) {
        viewModelScope.launch {
            recordingRepository.renameRecording(recording, newName)
        }
    }

    fun addCategory(name: String) {
        viewModelScope.launch {
            categoryRepository.addCategory(name)
        }
    }

    fun deleteCategory(categoryId: String) {
        viewModelScope.launch {
            categoryRepository.deleteCategory(categoryId)
        }
    }

    fun renameCategory(categoryId: String, newName: String) {
        viewModelScope.launch {
            val oldCategoryName = categories.value
                .firstOrNull { it.id == categoryId }
                ?.name

            if (oldCategoryName == null || oldCategoryName == newName) {
                return@launch
            }

            categoryRepository.renameCategory(categoryId, newName)
            recordingRepository.updateCategoryName(oldCategoryName, newName)

            if (selectedCategoryFilter.value == oldCategoryName) {
                _selectedCategoryFilter.value = newName
            }
        }
    }

    fun moveRecordingToCategory(recordingId: String, categoryName: String) {
        val target = recordings.value.firstOrNull { it.id == recordingId }
        if (target != null) {
            FileOperationManager.startMoveToCategory(appContext, listOf(target), categoryName)
        } else {
            viewModelScope.launch {
                recordingRepository.updateRecordingCategory(recordingId, categoryName)
            }
        }
    }

    fun generateFileName(): String {
        return recordingRepository.generateFileName()
    }

    fun setCurrentRecording(file: File?) {
        _currentRecording.value = file
    }

    fun setRecordingState(isRecording: Boolean) {
        _isRecording.value = isRecording
    }

    // ───── 일반 캐시 관리 액션 ─────

    fun refreshGeneralCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            _generalCacheSizeBytes.value = CacheCleaner.getGeneralCacheSizeBytes(appContext)
        }
    }

    fun cleanGeneralCacheManually() {
        if (_isCleaningCache.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isCleaningCache.value = true
            try {
                val result = CacheCleaner.cleanGeneralCache(appContext)
                _generalCacheSizeBytes.value = result.remainingCacheBytes
                if (result.skippedDueToBusy) {
                    _lastCacheCleanMessage.value =
                        "녹음·재생·저장·파일 작업이 진행 중일 때는 캐시를 삭제할 수 없습니다."
                } else {
                    AutoCacheCleanupManager.onManualCacheCleaned()
                    _lastCacheCleanMessage.value = if (result.freedBytes > 0L) {
                        "캐시 삭제 완료 · 확보된 저장 공간: ${StorageSpaceHelper.formatBytes(result.freedBytes)}"
                    } else {
                        "삭제할 일반 임시 캐시가 없습니다 · 확보된 저장 공간: 0 KB"
                    }
                }
            } finally {
                _isCleaningCache.value = false
            }
        }
    }

    fun clearLastCacheCleanMessage() {
        _lastCacheCleanMessage.value = null
    }

    // ───── 녹음 파일 정리 액션 (캐시 정리와 완전 독립) ─────

    fun runRecordingCleanupScan(filter: RecordingCleanupFilter) {
        viewModelScope.launch {
            _isCleanupBusy.value = true
            try {
                val currentRecordings = recordingRepository.loadRecordings()
                val matched = RecordingCleanupHelper.filterRecordings(currentRecordings, filter)
                _activeCleanupFilter.value = filter
                _activeCleanupFilterLabel.value = RecordingCleanupHelper.describeFilter(filter)
                _cleanupMatchedRecordings.value = matched
                _cleanupSelectedIds.value = matched.map { it.id }.toSet()
                _hasExecutedCleanupScan.value = true
            } finally {
                _isCleanupBusy.value = false
            }
        }
    }

    fun toggleCleanupSelection(recordingId: String) {
        val current = _cleanupSelectedIds.value.toMutableSet()
        if (!current.add(recordingId)) {
            current.remove(recordingId)
        }
        _cleanupSelectedIds.value = current
    }

    fun toggleCleanupSelectAll() {
        val allIds = _cleanupMatchedRecordings.value.map { it.id }.toSet()
        if (allIds.isEmpty()) return
        _cleanupSelectedIds.value = if (_cleanupSelectedIds.value.size == allIds.size) {
            emptySet()
        } else {
            allIds
        }
    }

    fun clearCleanupResults() {
        _activeCleanupFilter.value = null
        _cleanupMatchedRecordings.value = emptyList()
        _cleanupSelectedIds.value = emptySet()
        _activeCleanupFilterLabel.value = null
        _hasExecutedCleanupScan.value = false
    }

    fun consumeCleanupActionMessage() {
        _cleanupActionMessage.value = null
    }

    fun deleteCheckedCleanupRecordings(moveToTrash: Boolean, onStopPlaybackIfNeeded: (String) -> Unit) {
        val selected = getSelectedCleanupRecordings()
        if (selected.isEmpty() || _isCleanupBusy.value || FileOperationManager.isOperating.value) return

        val playingId = PlaybackStateManager.currentRecording.value?.id
        if (playingId != null && selected.any { it.id == playingId }) {
            onStopPlaybackIfNeeded(playingId)
        }

        if (moveToTrash) {
            FileOperationManager.startMoveToTrash(appContext, selected, isFromCleanup = true)
        } else {
            FileOperationManager.startDeletePermanently(appContext, selected, isFromCleanup = true)
        }
    }

    fun moveCheckedCleanupRecordingsToCategory(categoryName: String) {
        val selected = getSelectedCleanupRecordings()
        if (selected.isEmpty() || _isCleanupBusy.value || FileOperationManager.isOperating.value) return

        FileOperationManager.startMoveToCategory(
            context = appContext,
            recordings = selected,
            newCategory = categoryName,
            isFromCleanup = true
        )
    }

    fun exportCheckedCleanupRecordingsToDownloads() {
        val selected = getSelectedCleanupRecordings()
        if (selected.isEmpty() || _isCleanupBusy.value || FileOperationManager.isOperating.value) return

        FileOperationManager.startExportToDownloads(
            context = appContext,
            recordings = selected,
            isFromCleanup = true
        )
    }

    fun moveCheckedCleanupRecordingsToDownloads(onStopPlaybackIfNeeded: (String) -> Unit) {
        val selected = getSelectedCleanupRecordings()
        if (selected.isEmpty() || _isCleanupBusy.value || FileOperationManager.isOperating.value) return

        val playingId = PlaybackStateManager.currentRecording.value?.id
        if (playingId != null && selected.any { it.id == playingId }) {
            onStopPlaybackIfNeeded(playingId)
        }

        FileOperationManager.startMoveToDownloads(
            context = appContext,
            recordings = selected,
            isFromCleanup = true
        )
    }

    fun moveCheckedCleanupRecordingsToMusic(onStopPlaybackIfNeeded: (String) -> Unit) {
        val selected = getSelectedCleanupRecordings()
        if (selected.isEmpty() || _isCleanupBusy.value || FileOperationManager.isOperating.value) return

        val playingId = PlaybackStateManager.currentRecording.value?.id
        if (playingId != null && selected.any { it.id == playingId }) {
            onStopPlaybackIfNeeded(playingId)
        }

        FileOperationManager.startMoveToMusic(
            context = appContext,
            recordings = selected,
            isFromCleanup = true
        )
    }

    private fun getSelectedCleanupRecordings(): List<RecordingFile> {
        val selectedIds = _cleanupSelectedIds.value
        return _cleanupMatchedRecordings.value.filter { it.id in selectedIds }
    }

    private suspend fun rescanCleanupAfterMutation() {
        val latest = recordingRepository.loadRecordings()
        val filter = _activeCleanupFilter.value
        if (filter == null) {
            _cleanupMatchedRecordings.value = emptyList()
            _cleanupSelectedIds.value = emptySet()
            return
        }
        val updatedMatched = RecordingCleanupHelper.filterRecordings(latest, filter)
        val remainingIds = updatedMatched.map { it.id }.toSet()
        _cleanupMatchedRecordings.value = updatedMatched
        _cleanupSelectedIds.value = _cleanupSelectedIds.value.intersect(remainingIds)
    }

    // ───── Settings 업데이트 함수들 ─────

    fun updateMicrophonePosition(position: MicrophonePosition) {
        viewModelScope.launch {
            settingsRepository.updateMicrophonePosition(position)
        }
    }

    fun updateMicInputSelection(selection: MicInputSelection) {
        viewModelScope.launch {
            settingsRepository.updateMicInputSelection(selection)
        }
    }

    fun updateAudioQuality(quality: AudioQuality) {
        viewModelScope.launch {
            settingsRepository.updateAudioQuality(quality)
        }
    }

    fun updateAudioFormat(format: AudioFormat) {
        viewModelScope.launch {
            settingsRepository.updateAudioFormat(format)
        }
    }

    fun updateWavSampleRate(sampleRate: WavSampleRate) {
        val isUsb = _wavCapabilityReport.value?.isUsbTarget == true
        viewModelScope.launch {
            settingsRepository.updateWavSampleRate(sampleRate, isUsbTarget = isUsb)
        }
    }

    fun updateWavBitDepth(bitDepth: WavBitDepth) {
        val isUsb = _wavCapabilityReport.value?.isUsbTarget == true
        viewModelScope.launch {
            settingsRepository.updateWavBitDepth(bitDepth, isUsbTarget = isUsb)
        }
    }

    fun updateStereoRecording(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateStereoRecording(enabled)
        }
    }

    fun updateBlockCalls(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateBlockCalls(enabled)
        }
    }

    fun updateAutoPlayNext(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateAutoPlayNext(enabled)
        }
    }

    fun updateStorageLocation(location: StorageLocation) {
        viewModelScope.launch {
            settingsRepository.updateStorageLocation(location)
        }
    }

    fun updateUseBluetoothMic(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateUseBluetoothMic(enabled)
        }
    }

    fun updateAutoCleanCacheOnIdle(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateAutoCleanCacheOnIdle(enabled)
            AutoCacheCleanupManager.onAutoCleanSettingChanged(enabled)
        }
    }

    fun updateAutoSaveOnLowBattery(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateAutoSaveOnLowBattery(enabled)
        }
    }
}
