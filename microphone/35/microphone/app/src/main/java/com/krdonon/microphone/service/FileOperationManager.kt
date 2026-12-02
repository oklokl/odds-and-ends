package com.krdonon.microphone.service

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.krdonon.microphone.data.model.RecordingFile
import com.krdonon.microphone.data.repository.ExportDestination
import com.krdonon.microphone.data.repository.FileOperationOutcome
import com.krdonon.microphone.data.repository.RecordingRepository
import com.krdonon.microphone.utils.ActiveFileOperationTracker
import com.krdonon.microphone.utils.StorageSpaceHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class FileOperationType(val defaultTitle: String) {
    EXPORT_TO_DOWNLOADS("Download 폴더로 내보내는 중"),
    EXPORT_TO_MUSIC("Music 폴더로 내보내는 중"),
    MOVE_TO_DOWNLOADS("Download 폴더로 이동하는 중"),
    MOVE_TO_MUSIC("Music 폴더로 이동하는 중"),
    MOVE_TO_TRASH("휴지통으로 이동하는 중"),
    RESTORE_FROM_TRASH("휴지통에서 복원하는 중"),
    MOVE_TO_CATEGORY("카테고리로 이동하는 중"),
    DELETE_PERMANENTLY("파일 완전 삭제 중"),
    EMPTY_TRASH("휴지통 비우는 중")
}

enum class ProgressDisplayMode {
    DETERMINATE_BYTES,
    INDETERMINATE
}

data class FileOperationProgressState(
    val operationId: String,
    val type: FileOperationType,
    val title: String,
    val statusMessage: String,
    val displayMode: ProgressDisplayMode,
    val currentFileName: String = "",
    val currentFileIndex: Int = 1,
    val totalFileCount: Int = 1,
    val processedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val currentFileProcessedBytes: Long = 0L,
    val currentFileTotalBytes: Long = 0L,
    val progressFraction: Float = 0f,
    val progressPercent: Int = 0,
    val speedBytesPerSec: Double = 0.0,
    val estimatedRemainingMs: Long? = null,
    val canCancel: Boolean = true
)

enum class FileOperationStatus {
    SUCCESS,
    PARTIAL_SUCCESS,
    FAILURE,
    CANCELLED
}

data class FileOperationResult(
    val operationId: String,
    val type: FileOperationType,
    val status: FileOperationStatus,
    val title: String,
    val message: String,
    val successCount: Int,
    val failCount: Int,
    val totalCount: Int,
    val failureDetails: List<String> = emptyList(),
    val affectedRecordingIds: Set<String> = emptySet(),
    val processedBytes: Long = 0L,
    val isFromCleanupSection: Boolean = false
)

/**
 * 실제 처리된 바이트 수와 단조 증가 시계(System.nanoTime)를 기반으로
 * 200~500ms 간격으로 스로틀링된 진행률·전송 속도·남은 시간을 계산한다.
 */
internal class ByteProgressCalculator(
    private val totalBytes: Long,
    private val updateIntervalMs: Long = DEFAULT_EMIT_INTERVAL_MS,
    private val nowMsProvider: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    companion object {
        const val DEFAULT_EMIT_INTERVAL_MS = 250L
    }

    data class Snapshot(
        val currentFileIndex: Int,
        val currentFileName: String,
        val processedBytes: Long,
        val totalBytes: Long,
        val currentFileProcessedBytes: Long,
        val currentFileTotalBytes: Long,
        val progressFraction: Float,
        val progressPercent: Int,
        val speedBytesPerSec: Double,
        val estimatedRemainingMs: Long?
    )

    private val startMs: Long = nowMsProvider()
    private var lastEmitMs: Long = Long.MIN_VALUE
    private var lastSampleMs: Long = startMs
    private var lastSampleBytes: Long = 0L
    private var smoothedBytesPerSec: Double = 0.0

    private var completedFilesBytes: Long = 0L
    private var currentFileIndex: Int = 1
    private var currentFileName: String = ""
    private var currentFileTotalBytes: Long = 0L
    private var currentFileProcessedBytes: Long = 0L

    fun onFileStarted(
        index: Int,
        fileName: String,
        fileTotalBytes: Long,
        forceEmit: Boolean = false
    ): Snapshot? {
        currentFileIndex = index
        currentFileName = fileName
        currentFileTotalBytes = fileTotalBytes.coerceAtLeast(0L)
        currentFileProcessedBytes = 0L
        return maybeBuildSnapshot(force = forceEmit || lastEmitMs == Long.MIN_VALUE)
    }

    fun onBytesUpdated(copiedInCurrentFile: Long): Snapshot? {
        currentFileProcessedBytes = copiedInCurrentFile.coerceAtLeast(0L)
        val isFileDone = currentFileTotalBytes > 0L && currentFileProcessedBytes >= currentFileTotalBytes
        return maybeBuildSnapshot(force = isFileDone && totalProcessedBytes() >= totalBytes)
    }

    fun onFileCompleted(fileTotalBytes: Long) {
        completedFilesBytes += fileTotalBytes.coerceAtLeast(0L)
        currentFileProcessedBytes = currentFileTotalBytes
    }

    private fun totalProcessedBytes(): Long {
        val raw = completedFilesBytes + currentFileProcessedBytes
        return if (totalBytes > 0L) raw.coerceAtMost(totalBytes) else raw
    }

    private fun maybeBuildSnapshot(force: Boolean): Snapshot? {
        val nowMs = nowMsProvider()
        if (!force && lastEmitMs != Long.MIN_VALUE && (nowMs - lastEmitMs) < updateIntervalMs) {
            return null
        }

        val totalProcessed = totalProcessedBytes()
        val deltaMs = (nowMs - lastSampleMs).coerceAtLeast(0L)
        val deltaBytes = (totalProcessed - lastSampleBytes).coerceAtLeast(0L)

        if (deltaMs >= 100L && deltaBytes > 0L) {
            val instantRate = (deltaBytes.toDouble() * 1000.0) / deltaMs.toDouble()
            smoothedBytesPerSec = if (smoothedBytesPerSec <= 0.0) {
                instantRate
            } else {
                0.35 * instantRate + 0.65 * smoothedBytesPerSec
            }
            lastSampleMs = nowMs
            lastSampleBytes = totalProcessed
        } else if (smoothedBytesPerSec <= 0.0 && totalProcessed > 0L) {
            val elapsedMs = (nowMs - startMs).coerceAtLeast(1L)
            smoothedBytesPerSec = (totalProcessed.toDouble() * 1000.0) / elapsedMs.toDouble()
        }

        lastEmitMs = nowMs

        val safeTotal = totalBytes.coerceAtLeast(1L)
        val fraction = if (totalBytes <= 0L) {
            0f
        } else {
            (totalProcessed.toDouble() / safeTotal.toDouble()).toFloat().coerceIn(0f, 1f)
        }
        val percent = (fraction * 100f).toInt().coerceIn(0, 100)

        val etaMs = if (totalBytes > 0L && smoothedBytesPerSec >= 1024.0) {
            val remaining = (totalBytes - totalProcessed).coerceAtLeast(0L)
            if (remaining == 0L) 0L else ((remaining.toDouble() / smoothedBytesPerSec) * 1000.0).toLong()
        } else {
            null
        }

        return Snapshot(
            currentFileIndex = currentFileIndex,
            currentFileName = currentFileName,
            processedBytes = totalProcessed,
            totalBytes = totalBytes,
            currentFileProcessedBytes = currentFileProcessedBytes,
            currentFileTotalBytes = currentFileTotalBytes,
            progressFraction = fraction,
            progressPercent = percent,
            speedBytesPerSec = smoothedBytesPerSec,
            estimatedRemainingMs = etaMs
        )
    }
}

/**
 * 화면 회전, 네비게이션 이동, 백그라운드 전환과 무관하게 파일 작업을 안정적으로 수행하고
 * 실시간 진행률·중복 작업 방지·캐시 보호·WakeLock을 통합 관리하는 애플리케이션 수명 관리자.
 */
object FileOperationManager {

    private const val TAG = "FileOperationManager"
    private const val WAKE_LOCK_TAG = "com.krdonon.microphone:FileOperationWakeLock"
    private const val WAKE_LOCK_TIMEOUT_MS = 15L * 60L * 1000L

    private val operationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val operationMutex = Mutex()
    private val stateLock = Any()

    private val activeFileKeys = mutableSetOf<String>()
    private var activeJob: Job? = null

    private val _activeOperation = MutableStateFlow<FileOperationProgressState?>(null)
    val activeOperation: StateFlow<FileOperationProgressState?> = _activeOperation.asStateFlow()

    private val _isOperating = MutableStateFlow(false)
    val isOperating: StateFlow<Boolean> = _isOperating.asStateFlow()

    private val _lastResult = MutableStateFlow<FileOperationResult?>(null)
    val lastResult: StateFlow<FileOperationResult?> = _lastResult.asStateFlow()

    fun isFileBusy(recording: RecordingFile): Boolean {
        val keys = keysForRecording(recording)
        return synchronized(stateLock) {
            keys.any { it in activeFileKeys }
        }
    }

    fun isPathBusy(filePath: String): Boolean {
        val normalized = normalizePathKey(filePath)
        return synchronized(stateLock) {
            normalized in activeFileKeys
        }
    }

    fun startExportToDownloads(
        context: Context,
        recordings: List<RecordingFile>,
        isFromCleanup: Boolean = false
    ): Boolean = launchBatchByteOperation(
        context = context,
        recordings = recordings,
        type = FileOperationType.EXPORT_TO_DOWNLOADS,
        isFromCleanup = isFromCleanup
    )

    fun startExportToMusic(
        context: Context,
        recordings: List<RecordingFile>,
        isFromCleanup: Boolean = false
    ): Boolean = launchBatchByteOperation(
        context = context,
        recordings = recordings,
        type = FileOperationType.EXPORT_TO_MUSIC,
        isFromCleanup = isFromCleanup
    )

    fun startMoveToDownloads(
        context: Context,
        recordings: List<RecordingFile>,
        isFromCleanup: Boolean = false
    ): Boolean = launchBatchByteOperation(
        context = context,
        recordings = recordings,
        type = FileOperationType.MOVE_TO_DOWNLOADS,
        isFromCleanup = isFromCleanup
    )

    fun startMoveToMusic(
        context: Context,
        recordings: List<RecordingFile>,
        isFromCleanup: Boolean = false
    ): Boolean = launchBatchByteOperation(
        context = context,
        recordings = recordings,
        type = FileOperationType.MOVE_TO_MUSIC,
        isFromCleanup = isFromCleanup
    )

    fun startMoveToTrash(
        context: Context,
        recordings: List<RecordingFile>,
        isFromCleanup: Boolean = false
    ): Boolean {
        if (recordings.isEmpty()) return false
        return launchGuardedOperation(
            context = context,
            recordings = recordings,
            type = FileOperationType.MOVE_TO_TRASH,
            initialMode = ProgressDisplayMode.INDETERMINATE,
            initialStatusMessage = "휴지통으로 이동하는 중입니다...",
            isFromCleanup = isFromCleanup
        ) { _, operationId, repository ->
            executeMoveOrRestoreBatch(
                repository = repository,
                recordings = recordings,
                operationId = operationId,
                type = FileOperationType.MOVE_TO_TRASH,
                statusMessage = "휴지통으로 이동하는 중입니다...",
                isRestore = false,
                isFromCleanup = isFromCleanup
            )
        }
    }

    fun startRestoreFromTrash(
        context: Context,
        recordings: List<RecordingFile>
    ): Boolean {
        if (recordings.isEmpty()) return false
        return launchGuardedOperation(
            context = context,
            recordings = recordings,
            type = FileOperationType.RESTORE_FROM_TRASH,
            initialMode = ProgressDisplayMode.INDETERMINATE,
            initialStatusMessage = "휴지통에서 복원하는 중입니다...",
            isFromCleanup = false
        ) { _, operationId, repository ->
            executeMoveOrRestoreBatch(
                repository = repository,
                recordings = recordings,
                operationId = operationId,
                type = FileOperationType.RESTORE_FROM_TRASH,
                statusMessage = "휴지통에서 복원하는 중입니다...",
                isRestore = true,
                isFromCleanup = false
            )
        }
    }

    fun startDeletePermanently(
        context: Context,
        recordings: List<RecordingFile>,
        isFromCleanup: Boolean = false
    ): Boolean {
        if (recordings.isEmpty()) return false
        return launchGuardedOperation(
            context = context,
            recordings = recordings,
            type = FileOperationType.DELETE_PERMANENTLY,
            initialMode = ProgressDisplayMode.INDETERMINATE,
            initialStatusMessage = "파일을 완전히 삭제하는 중입니다...",
            isFromCleanup = isFromCleanup
        ) { _, operationId, repository ->
            var successCount = 0
            var failCount = 0
            var freedBytes = 0L
            val affectedIds = mutableSetOf<String>()
            val failureDetails = mutableListOf<String>()
            var lastEmitMs = 0L

            for ((index, rec) in recordings.withIndex()) {
                currentCoroutineContext().ensureActive()
                val nowMs = System.nanoTime() / 1_000_000L
                if (index == 0 || (nowMs - lastEmitMs) >= ByteProgressCalculator.DEFAULT_EMIT_INTERVAL_MS) {
                    lastEmitMs = nowMs
                    _activeOperation.value = FileOperationProgressState(
                        operationId = operationId,
                        type = FileOperationType.DELETE_PERMANENTLY,
                        title = FileOperationType.DELETE_PERMANENTLY.defaultTitle,
                        statusMessage = "파일을 완전히 삭제하는 중입니다...",
                        displayMode = ProgressDisplayMode.INDETERMINATE,
                        currentFileName = rec.fileName,
                        currentFileIndex = index + 1,
                        totalFileCount = recordings.size,
                        canCancel = true
                    )
                }

                val outcome = repository.deleteRecordingWithOutcome(rec, moveToTrash = false)
                if (outcome.success) {
                    successCount++
                    affectedIds.add(rec.id)
                    freedBytes += outcome.bytesProcessed.coerceAtLeast(rec.fileSize)
                } else {
                    failCount++
                    outcome.errorMessage?.let { failureDetails.add(it) }
                }
            }

            buildBatchResult(
                operationId = operationId,
                type = FileOperationType.DELETE_PERMANENTLY,
                totalCount = recordings.size,
                successCount = successCount,
                failCount = failCount,
                failureDetails = failureDetails,
                affectedIds = affectedIds,
                processedBytes = freedBytes,
                isFromCleanup = isFromCleanup,
                successSingleMsg = "파일을 완전히 삭제했습니다.",
                successBatchMsg = if (isFromCleanup) {
                    "선택한 ${successCount}개 파일을 삭제했습니다 (${StorageSpaceHelper.formatBytes(freedBytes)} 정리됨)."
                } else {
                    "${successCount}개 파일을 완전히 삭제했습니다."
                },
                failureTitle = "파일 삭제 실패"
            )
        }
    }

    fun startEmptyTrash(context: Context): Boolean {
        return launchGuardedOperation(
            context = context,
            recordings = emptyList(),
            type = FileOperationType.EMPTY_TRASH,
            initialMode = ProgressDisplayMode.INDETERMINATE,
            initialStatusMessage = "휴지통을 비우는 중입니다...",
            isFromCleanup = false
        ) { _, operationId, repository ->
            var lastEmitMs = 0L
            val outcome = repository.emptyTrashWithOutcome { index, total, fileName ->
                val nowMs = System.nanoTime() / 1_000_000L
                if (index == 1 || (nowMs - lastEmitMs) >= ByteProgressCalculator.DEFAULT_EMIT_INTERVAL_MS) {
                    lastEmitMs = nowMs
                    _activeOperation.value = FileOperationProgressState(
                        operationId = operationId,
                        type = FileOperationType.EMPTY_TRASH,
                        title = FileOperationType.EMPTY_TRASH.defaultTitle,
                        statusMessage = "휴지통을 비우는 중입니다...",
                        displayMode = ProgressDisplayMode.INDETERMINATE,
                        currentFileName = fileName,
                        currentFileIndex = index,
                        totalFileCount = total,
                        canCancel = true
                    )
                }
            }
            if (outcome.success) {
                FileOperationResult(
                    operationId = operationId,
                    type = FileOperationType.EMPTY_TRASH,
                    status = FileOperationStatus.SUCCESS,
                    title = "휴지통 비우기 완료",
                    message = "휴지통을 비웠습니다.",
                    successCount = 1,
                    failCount = 0,
                    totalCount = 1,
                    processedBytes = outcome.bytesProcessed
                )
            } else {
                FileOperationResult(
                    operationId = operationId,
                    type = FileOperationType.EMPTY_TRASH,
                    status = FileOperationStatus.FAILURE,
                    title = "휴지통 비우기 실패",
                    message = outcome.errorMessage ?: "휴지통 비우기에 실패했습니다.",
                    successCount = 0,
                    failCount = 1,
                    totalCount = 1,
                    failureDetails = listOfNotNull(outcome.errorMessage)
                )
            }
        }
    }

    fun startMoveToCategory(
        context: Context,
        recordings: List<RecordingFile>,
        newCategory: String,
        isFromCleanup: Boolean = false
    ): Boolean {
        if (recordings.isEmpty()) return false
        return launchGuardedOperation(
            context = context,
            recordings = recordings,
            type = FileOperationType.MOVE_TO_CATEGORY,
            initialMode = ProgressDisplayMode.INDETERMINATE,
            initialStatusMessage = "'$newCategory' 카테고리로 이동하는 중입니다...",
            isFromCleanup = isFromCleanup
        ) { _, operationId, repository ->
            val (movedCount, outcome) = repository.moveRecordingsToCategoryWithOutcome(recordings, newCategory)
            if (outcome.success) {
                FileOperationResult(
                    operationId = operationId,
                    type = FileOperationType.MOVE_TO_CATEGORY,
                    status = FileOperationStatus.SUCCESS,
                    title = "카테고리 이동 완료",
                    message = if (recordings.size == 1) {
                        "'$newCategory' 카테고리로 이동했습니다."
                    } else {
                        "선택한 ${movedCount}개 파일을 '$newCategory' 카테고리로 이동했습니다."
                    },
                    successCount = movedCount,
                    failCount = 0,
                    totalCount = recordings.size,
                    affectedRecordingIds = recordings.map { it.id }.toSet(),
                    isFromCleanupSection = isFromCleanup
                )
            } else {
                FileOperationResult(
                    operationId = operationId,
                    type = FileOperationType.MOVE_TO_CATEGORY,
                    status = FileOperationStatus.FAILURE,
                    title = "카테고리 이동 실패",
                    message = outcome.errorMessage ?: "카테고리 이동에 실패했습니다.",
                    successCount = 0,
                    failCount = recordings.size,
                    totalCount = recordings.size,
                    failureDetails = listOfNotNull(outcome.errorMessage),
                    isFromCleanupSection = isFromCleanup
                )
            }
        }
    }

    fun cancelActiveOperation() {
        activeJob?.cancel()
    }

    fun consumeLastResult() {
        _lastResult.value = null
    }

    private fun launchBatchByteOperation(
        context: Context,
        recordings: List<RecordingFile>,
        type: FileOperationType,
        isFromCleanup: Boolean
    ): Boolean {
        if (recordings.isEmpty()) return false
        val destination = when (type) {
            FileOperationType.EXPORT_TO_DOWNLOADS,
            FileOperationType.MOVE_TO_DOWNLOADS -> ExportDestination.DOWNLOADS
            FileOperationType.EXPORT_TO_MUSIC,
            FileOperationType.MOVE_TO_MUSIC -> ExportDestination.MUSIC
            else -> return false
        }
        val deleteSourceAfterExport =
            type == FileOperationType.MOVE_TO_DOWNLOADS || type == FileOperationType.MOVE_TO_MUSIC

        return launchGuardedOperation(
            context = context,
            recordings = recordings,
            type = type,
            initialMode = ProgressDisplayMode.DETERMINATE_BYTES,
            initialStatusMessage = type.defaultTitle,
            isFromCleanup = isFromCleanup
        ) { _, operationId, repository ->
            val fileSizes = recordings.map { rec ->
                val f = File(rec.filePath)
                if (f.exists()) f.length().coerceAtLeast(0L) else rec.fileSize.coerceAtLeast(0L)
            }
            val totalBytes = fileSizes.sum()
            val calculator = ByteProgressCalculator(totalBytes = totalBytes)

            var successCount = 0
            var failCount = 0
            var processedTotal = 0L
            val affectedIds = mutableSetOf<String>()
            val failureDetails = mutableListOf<String>()

            for ((index, rec) in recordings.withIndex()) {
                currentCoroutineContext().ensureActive()
                val fileSize = fileSizes[index]
                calculator.onFileStarted(
                    index = index + 1,
                    fileName = rec.fileName,
                    fileTotalBytes = fileSize,
                    forceEmit = index == 0
                )?.let { snap ->
                    emitByteSnapshot(operationId, type, type.defaultTitle, recordings.size, snap)
                }

                val exportOutcome = repository.exportRecordingWithOutcome(
                    recording = rec,
                    destination = destination,
                    onBytesProgress = { copiedBytes, _ ->
                        calculator.onBytesUpdated(copiedBytes)?.let { snap ->
                            emitByteSnapshot(operationId, type, type.defaultTitle, recordings.size, snap)
                        }
                    }
                )

                var finalOutcome: FileOperationOutcome = exportOutcome
                if (exportOutcome.success && deleteSourceAfterExport) {
                    finalOutcome = repository.deleteRecordingWithOutcome(rec, moveToTrash = false)
                }

                calculator.onFileCompleted(fileSize)

                if (finalOutcome.success) {
                    successCount++
                    affectedIds.add(rec.id)
                    processedTotal += exportOutcome.bytesProcessed.coerceAtLeast(fileSize)
                } else {
                    failCount++
                    finalOutcome.errorMessage?.let { failureDetails.add(it) }
                }
            }

            val (singleOkMsg, batchOkMsg, failTitle) = when (type) {
                FileOperationType.EXPORT_TO_DOWNLOADS -> Triple(
                    "Download 폴더로 내보냈습니다.",
                    "선택한 ${successCount}개 파일을 Download 폴더로 저장했습니다.",
                    "Download 내보내기 실패"
                )
                FileOperationType.EXPORT_TO_MUSIC -> Triple(
                    "Music/krdondon_mic 폴더로 내보냈습니다.",
                    "선택한 ${successCount}개 파일을 Music/krdondon_mic 폴더로 저장했습니다.",
                    "Music 내보내기 실패"
                )
                FileOperationType.MOVE_TO_DOWNLOADS -> Triple(
                    "Download 폴더로 이동했습니다.",
                    "선택한 ${successCount}개 파일을 Download 폴더로 이동했습니다.",
                    "Download 이동 실패"
                )
                FileOperationType.MOVE_TO_MUSIC -> Triple(
                    "Music/krdondon_mic 폴더로 이동했습니다.",
                    "선택한 ${successCount}개 파일을 Music/krdondon_mic 폴더로 이동했습니다.",
                    "Music 이동 실패"
                )
                FileOperationType.MOVE_TO_TRASH,
                FileOperationType.RESTORE_FROM_TRASH,
                FileOperationType.MOVE_TO_CATEGORY,
                FileOperationType.DELETE_PERMANENTLY,
                FileOperationType.EMPTY_TRASH ->
                    Triple("완료했습니다.", "${successCount}개 파일 작업을 완료했습니다.", "작업 실패")
            }

            buildBatchResult(
                operationId = operationId,
                type = type,
                totalCount = recordings.size,
                successCount = successCount,
                failCount = failCount,
                failureDetails = failureDetails,
                affectedIds = affectedIds,
                processedBytes = processedTotal,
                isFromCleanup = isFromCleanup,
                successSingleMsg = singleOkMsg,
                successBatchMsg = batchOkMsg,
                failureTitle = failTitle
            )
        }
    }

    private suspend fun executeMoveOrRestoreBatch(
        repository: RecordingRepository,
        recordings: List<RecordingFile>,
        operationId: String,
        type: FileOperationType,
        statusMessage: String,
        isRestore: Boolean,
        isFromCleanup: Boolean
    ): FileOperationResult {
        val fileSizes = recordings.map { rec ->
            val f = File(rec.filePath)
            if (f.exists()) f.length().coerceAtLeast(0L) else rec.fileSize.coerceAtLeast(0L)
        }
        var byteCalculator: ByteProgressCalculator? = null
        var lastIndeterminateEmitMs = 0L

        var successCount = 0
        var failCount = 0
        var processedTotal = 0L
        val affectedIds = mutableSetOf<String>()
        val failureDetails = mutableListOf<String>()

        for ((index, rec) in recordings.withIndex()) {
            currentCoroutineContext().ensureActive()
            val fileSize = fileSizes[index]
            val activeCalc = byteCalculator
            if (activeCalc != null) {
                activeCalc.onFileStarted(
                    index = index + 1,
                    fileName = rec.fileName,
                    fileTotalBytes = fileSize
                )?.let { snap ->
                    emitByteSnapshot(operationId, type, statusMessage, recordings.size, snap)
                }
            } else {
                val nowMs = System.nanoTime() / 1_000_000L
                if (index == 0 || (nowMs - lastIndeterminateEmitMs) >= ByteProgressCalculator.DEFAULT_EMIT_INTERVAL_MS) {
                    lastIndeterminateEmitMs = nowMs
                    _activeOperation.value = FileOperationProgressState(
                        operationId = operationId,
                        type = type,
                        title = type.defaultTitle,
                        statusMessage = statusMessage,
                        displayMode = ProgressDisplayMode.INDETERMINATE,
                        currentFileName = rec.fileName,
                        currentFileIndex = index + 1,
                        totalFileCount = recordings.size,
                        canCancel = true
                    )
                }
            }

            val onFallbackCopyStarted: (Long) -> Unit = { _ ->
                if (byteCalculator == null) {
                    val remainingTotal = fileSizes.drop(index).sum().coerceAtLeast(fileSize)
                    val calc = ByteProgressCalculator(totalBytes = remainingTotal)
                    byteCalculator = calc
                    calc.onFileStarted(
                        index = index + 1,
                        fileName = rec.fileName,
                        fileTotalBytes = fileSize,
                        forceEmit = true
                    )?.let { snap ->
                        emitByteSnapshot(operationId, type, statusMessage, recordings.size, snap)
                    }
                }
            }

            val onBytesProgress: (Long, Long) -> Unit = { copiedBytes, _ ->
                byteCalculator?.onBytesUpdated(copiedBytes)?.let { snap ->
                    emitByteSnapshot(operationId, type, statusMessage, recordings.size, snap)
                }
            }

            val outcome = if (isRestore) {
                repository.restoreFromTrashWithOutcome(
                    recording = rec,
                    onFallbackCopyStarted = onFallbackCopyStarted,
                    onBytesProgress = onBytesProgress
                )
            } else {
                repository.deleteRecordingWithOutcome(
                    recording = rec,
                    moveToTrash = true,
                    onFallbackCopyStarted = onFallbackCopyStarted,
                    onBytesProgress = onBytesProgress
                )
            }

            byteCalculator?.onFileCompleted(fileSize)

            if (outcome.success) {
                successCount++
                affectedIds.add(rec.id)
                processedTotal += outcome.bytesProcessed.coerceAtLeast(fileSize)
            } else {
                failCount++
                outcome.errorMessage?.let { failureDetails.add(it) }
            }
        }

        return if (isRestore) {
            buildBatchResult(
                operationId = operationId,
                type = type,
                totalCount = recordings.size,
                successCount = successCount,
                failCount = failCount,
                failureDetails = failureDetails,
                affectedIds = affectedIds,
                processedBytes = processedTotal,
                isFromCleanup = isFromCleanup,
                successSingleMsg = "녹음 파일을 복원했습니다.",
                successBatchMsg = "${successCount}개 파일을 휴지통에서 복원했습니다.",
                failureTitle = "복원 실패"
            )
        } else {
            buildBatchResult(
                operationId = operationId,
                type = type,
                totalCount = recordings.size,
                successCount = successCount,
                failCount = failCount,
                failureDetails = failureDetails,
                affectedIds = affectedIds,
                processedBytes = processedTotal,
                isFromCleanup = isFromCleanup,
                successSingleMsg = "휴지통으로 이동했습니다.",
                successBatchMsg = "선택한 ${successCount}개 파일을 휴지통으로 이동했습니다.",
                failureTitle = "휴지통 이동 실패"
            )
        }
    }

    private fun buildBatchResult(
        operationId: String,
        type: FileOperationType,
        totalCount: Int,
        successCount: Int,
        failCount: Int,
        failureDetails: List<String>,
        affectedIds: Set<String>,
        processedBytes: Long,
        isFromCleanup: Boolean,
        successSingleMsg: String,
        successBatchMsg: String,
        failureTitle: String
    ): FileOperationResult {
        val status = when {
            failCount == 0 && successCount > 0 -> FileOperationStatus.SUCCESS
            successCount > 0 && failCount > 0 -> FileOperationStatus.PARTIAL_SUCCESS
            else -> FileOperationStatus.FAILURE
        }
        val title = when (status) {
            FileOperationStatus.SUCCESS -> "작업 완료"
            FileOperationStatus.PARTIAL_SUCCESS -> "일부 파일 작업 실패"
            FileOperationStatus.FAILURE -> failureTitle
            FileOperationStatus.CANCELLED -> "작업 취소됨"
        }
        val message = when (status) {
            FileOperationStatus.SUCCESS -> if (totalCount == 1) successSingleMsg else successBatchMsg
            FileOperationStatus.PARTIAL_SUCCESS ->
                "성공 ${successCount}개 · 실패 ${failCount}개 (실패한 원본 파일은 안전하게 보존되었습니다)"
            FileOperationStatus.FAILURE ->
                failureDetails.firstOrNull() ?: "파일 작업에 실패했습니다. 원본 파일은 안전하게 보존되었습니다."
            FileOperationStatus.CANCELLED ->
                "작업이 취소되었습니다. 원본 파일은 안전하게 보존되었습니다."
        }
        return FileOperationResult(
            operationId = operationId,
            type = type,
            status = status,
            title = title,
            message = message,
            successCount = successCount,
            failCount = failCount,
            totalCount = totalCount,
            failureDetails = failureDetails.distinct(),
            affectedRecordingIds = affectedIds,
            processedBytes = processedBytes,
            isFromCleanupSection = isFromCleanup
        )
    }

    private fun emitByteSnapshot(
        operationId: String,
        type: FileOperationType,
        statusMessage: String,
        totalCount: Int,
        snap: ByteProgressCalculator.Snapshot
    ) {
        _activeOperation.value = FileOperationProgressState(
            operationId = operationId,
            type = type,
            title = type.defaultTitle,
            statusMessage = statusMessage,
            displayMode = ProgressDisplayMode.DETERMINATE_BYTES,
            currentFileName = snap.currentFileName,
            currentFileIndex = snap.currentFileIndex,
            totalFileCount = totalCount,
            processedBytes = snap.processedBytes,
            totalBytes = snap.totalBytes,
            currentFileProcessedBytes = snap.currentFileProcessedBytes,
            currentFileTotalBytes = snap.currentFileTotalBytes,
            progressFraction = snap.progressFraction,
            progressPercent = snap.progressPercent,
            speedBytesPerSec = snap.speedBytesPerSec,
            estimatedRemainingMs = snap.estimatedRemainingMs,
            canCancel = true
        )
    }

    private fun launchGuardedOperation(
        context: Context,
        recordings: List<RecordingFile>,
        type: FileOperationType,
        initialMode: ProgressDisplayMode,
        initialStatusMessage: String,
        isFromCleanup: Boolean,
        block: suspend (appContext: Context, operationId: String, repository: RecordingRepository) -> FileOperationResult
    ): Boolean {
        val appContext = context.applicationContext
        val keys = recordings.flatMap { keysForRecording(it) }.toSet()
        val operationId = UUID.randomUUID().toString()

        synchronized(stateLock) {
            if (activeJob?.isActive == true || _activeOperation.value != null || _isOperating.value) {
                Log.w(TAG, "File operation already in progress, ignoring duplicate request: $type")
                return false
            }
            if (keys.any { it in activeFileKeys }) {
                Log.w(TAG, "Target file is already in an active operation, ignoring duplicate: $type")
                return false
            }
            activeFileKeys.addAll(keys)
            _isOperating.value = true
            _activeOperation.value = FileOperationProgressState(
                operationId = operationId,
                type = type,
                title = type.defaultTitle,
                statusMessage = initialStatusMessage,
                displayMode = initialMode,
                currentFileName = recordings.firstOrNull()?.fileName.orEmpty(),
                currentFileIndex = 1,
                totalFileCount = recordings.size.coerceAtLeast(1),
                processedBytes = 0L,
                totalBytes = recordings.sumOf { rec ->
                    val f = File(rec.filePath)
                    if (f.exists()) f.length().coerceAtLeast(0L) else rec.fileSize.coerceAtLeast(0L)
                },
                canCancel = true
            )
        }

        ActiveFileOperationTracker.beginFileOperation()
        activeJob = operationScope.launch {
            operationMutex.withLock {
                val wakeLock = acquireWakeLock(appContext)
                try {
                    val repository = RecordingRepository.getInstance(appContext)
                    val result = block(appContext, operationId, repository)
                    _lastResult.value = result
                } catch (_: CancellationException) {
                    Log.w(TAG, "File operation cancelled: $type")
                    _lastResult.value = FileOperationResult(
                        operationId = operationId,
                        type = type,
                        status = FileOperationStatus.CANCELLED,
                        title = "작업 취소됨",
                        message = "작업이 취소되었습니다. 완료되지 않은 원본 파일은 안전하게 보존되었습니다.",
                        successCount = 0,
                        failCount = 0,
                        totalCount = recordings.size.coerceAtLeast(1),
                        isFromCleanupSection = isFromCleanup
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Unexpected error during file operation: $type", e)
                    _lastResult.value = FileOperationResult(
                        operationId = operationId,
                        type = type,
                        status = FileOperationStatus.FAILURE,
                        title = "작업 실패",
                        message = "작업 중 오류가 발생했습니다 (${e.message ?: "알 수 없는 오류"}). 원본 파일은 보존되었습니다.",
                        successCount = 0,
                        failCount = recordings.size.coerceAtLeast(1),
                        totalCount = recordings.size.coerceAtLeast(1),
                        failureDetails = listOfNotNull(e.message),
                        isFromCleanupSection = isFromCleanup
                    )
                } finally {
                    withContext(NonCancellable) {
                        synchronized(stateLock) {
                            activeFileKeys.removeAll(keys)
                            _activeOperation.value = null
                            _isOperating.value = false
                            activeJob = null
                        }
                        releaseWakeLock(wakeLock)
                        ActiveFileOperationTracker.endFileOperation()
                    }
                }
            }
        }
        return true
    }

    private fun keysForRecording(recording: RecordingFile): List<String> {
        return listOf(recording.id, normalizePathKey(recording.filePath))
    }

    private fun normalizePathKey(path: String): String {
        return try {
            File(path).canonicalPath
        } catch (_: Exception) {
            File(path).absolutePath
        }
    }

    private fun acquireWakeLock(context: Context): PowerManager.WakeLock? {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)?.apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to acquire file operation WakeLock", e)
            null
        }
    }

    private fun releaseWakeLock(wakeLock: PowerManager.WakeLock?) {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock.release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to release file operation WakeLock", e)
        }
    }
}
