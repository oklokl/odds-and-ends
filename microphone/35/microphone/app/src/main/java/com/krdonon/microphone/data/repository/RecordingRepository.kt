package com.krdonon.microphone.data.repository

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.krdonon.microphone.data.model.AudioFormat
import com.krdonon.microphone.data.model.RecordingFile
import com.krdonon.microphone.utils.ActiveFileOperationTracker
import com.krdonon.microphone.utils.AudioValidationHelper
import com.krdonon.microphone.utils.PendingPartInfo
import com.krdonon.microphone.utils.PendingRecordingManager
import com.krdonon.microphone.utils.PendingRecordingSession
import com.krdonon.microphone.utils.PendingSessionStatus
import com.krdonon.microphone.utils.StorageSpaceHelper
import com.krdonon.microphone.utils.mp3.AudioConverter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class SaveRecordingStatus {
    FULL_SUCCESS,
    PARTIAL_SUCCESS,
    FAILURE
}

enum class SaveFailureReason {
    INSUFFICIENT_SPACE,
    CONVERSION_FAILED,
    VALIDATION_FAILED,
    IO_ERROR,
    SOURCE_MISSING,
    CANCELLED
}

data class PartSaveFailure(
    val partIndex: Int,
    val sourceFile: File,
    val reason: SaveFailureReason,
    val message: String
)

data class SaveRecordingResult(
    val status: SaveRecordingStatus,
    val savedRecordings: List<RecordingFile>,
    val failedParts: List<PartSaveFailure>,
    val sessionId: String
) {
    val isFullSuccess: Boolean
        get() = status == SaveRecordingStatus.FULL_SUCCESS

    val errorSummary: String?
        get() = failedParts.firstOrNull()?.message
}

enum class FileOperationErrorReason {
    SOURCE_MISSING,
    INSUFFICIENT_SPACE,
    ALREADY_IN_PROGRESS,
    VERIFICATION_FAILED,
    IO_ERROR,
    METADATA_ERROR,
    CANCELLED
}

data class FileOperationOutcome(
    val success: Boolean,
    val errorReason: FileOperationErrorReason? = null,
    val errorMessage: String? = null,
    val usedFastMove: Boolean = false,
    val bytesProcessed: Long = 0L
)

enum class ExportDestination {
    DOWNLOADS,
    MUSIC
}

class RecordingRepository(context: Context) {

    private val appContext = context.applicationContext

    private val _recordingsFlow = MutableStateFlow<List<RecordingFile>>(emptyList())
    val recordingsFlow: Flow<List<RecordingFile>> = _recordingsFlow.asStateFlow()

    private val gson = Gson()
    private val metadataLock = Any()
    private val metadataFile = File(appContext.filesDir, "recordings_metadata.json")

    private val _trashFlow = MutableStateFlow<List<RecordingFile>>(emptyList())
    val trashFlow: Flow<List<RecordingFile>> = _trashFlow.asStateFlow()

    private val trashMetadataFile = File(appContext.filesDir, "trash_metadata.json")
    private val inFlightFilePaths = ConcurrentHashMap.newKeySet<String>()

    private sealed class SinglePartOutcome {
        data class Success(val recording: RecordingFile) : SinglePartOutcome()
        data class Failure(val reason: SaveFailureReason, val message: String) : SinglePartOutcome()
    }

    init {
        loadMetadata()
        loadTrashMetadata()
        cleanupStaleStagingFiles()
    }

    companion object {
        private const val TAG = "RecordingRepository"
        private const val COPY_BUFFER_SIZE = 65_536
        private const val STREAM_COPY_BUFFER_SIZE = 131_072

        @Volatile
        private var instance: RecordingRepository? = null

        fun getInstance(context: Context): RecordingRepository {
            return instance ?: synchronized(this) {
                instance ?: RecordingRepository(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }

    fun getRecordingsDirectory(storagePath: String = ""): File {
        // 1) 기본은 앱 전용 외부 저장소 (/Android/data/.../files/Music/)
        val baseDir = if (storagePath.isEmpty()) {
            appContext.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: appContext.filesDir
        } else {
            File(storagePath)
        }

        // 2) 그 안에 우리 앱용 하위 폴더 생성
        val recordingsDir = File(baseDir, "krdondon_mic")
        if (!recordingsDir.exists()) {
            recordingsDir.mkdirs()
        }
        return recordingsDir
    }

    fun getTrashDirectory(storagePath: String = ""): File {
        // 녹음 파일과 동일한 파일시스템(baseDir) 아래에 두어 rename/Files.move로 즉시 이동 가능하게 한다.
        val baseDir = if (storagePath.isEmpty()) {
            appContext.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: appContext.filesDir
        } else {
            File(storagePath)
        }
        val trashDir = File(baseDir, "trash")
        if (!trashDir.exists()) {
            trashDir.mkdirs()
        }
        val noMedia = File(trashDir, ".nomedia")
        if (!noMedia.exists()) {
            try {
                noMedia.createNewFile()
            } catch (_: Exception) {}
        }
        return trashDir
    }

    fun getLegacyTrashDirectory(): File {
        return File(appContext.filesDir, "trash")
    }

    fun cleanupStaleStagingFiles() {
        if (ActiveFileOperationTracker.isAnyProtectedWorkActive()) return
        val dirs = listOf(getRecordingsDirectory(), getTrashDirectory(), getLegacyTrashDirectory())
        for (dir in dirs) {
            if (!dir.exists() || !dir.isDirectory) continue
            dir.listFiles { f ->
                f.isFile && f.name.startsWith(".") && f.name.endsWith(".copying")
            }?.forEach { stale ->
                try {
                    stale.delete()
                } catch (_: Exception) {}
            }
        }
    }

    // ─────────────────────────────────────────────
    //  녹음 파일 스캔 (폴더 → 메모리)
    // ─────────────────────────────────────────────
    suspend fun loadRecordings(): List<RecordingFile> = withContext(Dispatchers.IO) {
        val previousCategories = _recordingsFlow.value
            .associateBy { it.id }
            .mapValues { it.value.category }

        val recordingsDir = getRecordingsDirectory()
        val files = recordingsDir.listFiles { file ->
            file.isFile &&
                !file.name.startsWith(".") &&
                file.extension.lowercase() in listOf("m4a", "mp3", "wav")
        }?.toList() ?: emptyList()

        val recordings = files.mapNotNull { file ->
            try {
                val retriever = MediaMetadataRetriever()
                val retrieverDuration = try {
                    retriever.setDataSource(file.absolutePath)
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                } catch (_: Exception) {
                    0L
                } finally {
                    try {
                        retriever.release()
                    } catch (_: Exception) {}
                }
                val duration = if (retrieverDuration > 0L) {
                    retrieverDuration
                } else {
                    AudioValidationHelper.extractDurationMs(file)
                }

                val id = file.nameWithoutExtension
                val category = previousCategories[id] ?: "미지정"

                RecordingFile(
                    id = id,
                    fileName = file.name,
                    filePath = file.absolutePath,
                    duration = duration,
                    fileSize = file.length(),
                    dateCreated = file.lastModified(),
                    category = category
                )
            } catch (e: Exception) {
                Log.w(TAG, "Skipping unreadable recording file: ${file.name}", e)
                null
            }
        }
            .distinctBy { it.id }
            .sortedByDescending { it.dateCreated }

        synchronized(metadataLock) {
            _recordingsFlow.value = recordings
            saveMetadataLocked()
        }
        recordings
    }

    // ─────────────────────────────────────────────
    //  저장(분할 파일 포함) - 세션 및 파일 기반
    // ─────────────────────────────────────────────
    suspend fun saveRecording(
        tempFile: File,
        fileName: String,
        category: String,
        targetFormat: AudioFormat = AudioFormat.M4A,
        targetBitrateKbps: Int = 128,
        onProgress: ((Float) -> Unit)? = null
    ): SaveRecordingResult = withContext(Dispatchers.IO) {
        val session = PendingRecordingManager.findSessionByFile(appContext, tempFile)
            ?: PendingRecordingManager.ensureSessionForFile(
                appContext,
                tempFile,
                PendingSessionStatus.PENDING_SAVE
            )
        saveSession(
            session = session,
            fileName = fileName,
            category = category,
            targetFormat = targetFormat,
            targetBitrateKbps = targetBitrateKbps,
            onProgress = onProgress
        )
    }

    suspend fun saveSession(
        session: PendingRecordingSession,
        fileName: String,
        category: String,
        targetFormat: AudioFormat = AudioFormat.M4A,
        targetBitrateKbps: Int = 128,
        onlyPartIndices: Set<Int>? = null,
        onProgress: ((Float) -> Unit)? = null
    ): SaveRecordingResult = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.beginFileOperation()
        try {
            saveSessionInternal(
                session = session,
                fileName = fileName,
                category = category,
                targetFormat = targetFormat,
                targetBitrateKbps = targetBitrateKbps,
                onlyPartIndices = onlyPartIndices,
                onProgress = onProgress
            )
        } finally {
            ActiveFileOperationTracker.endFileOperation()
        }
    }

    private suspend fun saveSessionInternal(
        session: PendingRecordingSession,
        fileName: String,
        category: String,
        targetFormat: AudioFormat,
        targetBitrateKbps: Int,
        onlyPartIndices: Set<Int>?,
        onProgress: ((Float) -> Unit)?
    ): SaveRecordingResult {
        val safeBaseName = fileName.trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .ifBlank { session.targetFileName ?: generateFileName() }

        PendingRecordingManager.updateSessionSavingStarted(
            context = appContext,
            sessionId = session.sessionId,
            targetFileName = safeBaseName,
            category = category,
            targetFormat = targetFormat,
            targetBitrateKbps = targetBitrateKbps
        )

        val currentSession = PendingRecordingManager.getSession(appContext, session.sessionId) ?: session
        val partsToProcess = buildPartsToProcess(currentSession, onlyPartIndices)

        if (partsToProcess.isEmpty()) {
            val allSaved = currentSession.parts.isNotEmpty() && currentSession.parts.all { it.isSaved }
            return if (allSaved) {
                PendingRecordingManager.completeSessionSave(
                    context = appContext,
                    sessionId = session.sessionId,
                    allSucceeded = true,
                    anySucceeded = true,
                    errorMessage = null
                )
                SaveRecordingResult(
                    status = SaveRecordingStatus.FULL_SUCCESS,
                    savedRecordings = emptyList(),
                    failedParts = emptyList(),
                    sessionId = session.sessionId
                )
            } else {
                val failure = PartSaveFailure(
                    partIndex = 1,
                    sourceFile = File(session.baseFilePath),
                    reason = SaveFailureReason.SOURCE_MISSING,
                    message = "저장할 녹음 파일을 찾을 수 없습니다."
                )
                PendingRecordingManager.completeSessionSave(
                    context = appContext,
                    sessionId = session.sessionId,
                    allSucceeded = false,
                    anySucceeded = false,
                    errorMessage = failure.message
                )
                SaveRecordingResult(
                    status = SaveRecordingStatus.FAILURE,
                    savedRecordings = emptyList(),
                    failedParts = listOf(failure),
                    sessionId = session.sessionId
                )
            }
        }

        val savedRecordings = mutableListOf<RecordingFile>()
        val failedParts = mutableListOf<PartSaveFailure>()
        val totalParts = partsToProcess.size

        return try {
            for ((idxInBatch, part) in partsToProcess.withIndex()) {
                currentCoroutineContext().ensureActive()

                val partFile = File(part.filePath)
                val partName = if (part.partIndex <= 1) {
                    safeBaseName
                } else {
                    "${safeBaseName}_${part.partIndex}"
                }

                val partBase = idxInBatch.toFloat() / totalParts.toFloat()
                val partScale = 1.0f / totalParts.toFloat()

                val outcome = saveSinglePart(
                    tempFile = partFile,
                    fileName = partName,
                    category = category,
                    targetFormat = targetFormat,
                    targetBitrateKbps = targetBitrateKbps,
                    onProgress = { p ->
                        val combined = (partBase + p * partScale).coerceIn(0f, 1f)
                        onProgress?.invoke(combined)
                    }
                )

                when (outcome) {
                    is SinglePartOutcome.Success -> {
                        savedRecordings.add(outcome.recording)
                        PendingRecordingManager.markPartSaved(
                            context = appContext,
                            sessionId = session.sessionId,
                            partIndex = part.partIndex,
                            savedFilePath = outcome.recording.filePath
                        )
                    }
                    is SinglePartOutcome.Failure -> {
                        failedParts.add(
                            PartSaveFailure(
                                partIndex = part.partIndex,
                                sourceFile = partFile,
                                reason = outcome.reason,
                                message = outcome.message
                            )
                        )
                        PendingRecordingManager.markPartFailed(
                            context = appContext,
                            sessionId = session.sessionId,
                            partIndex = part.partIndex,
                            reason = outcome.message
                        )
                    }
                }
            }

            val updatedSession = PendingRecordingManager.getSession(appContext, session.sessionId)
            val allPartsDone = failedParts.isEmpty() &&
                (updatedSession?.parts?.all { it.isSaved || !File(it.filePath).exists() } == true)
            val anySaved = savedRecordings.isNotEmpty() ||
                (updatedSession?.parts?.any { it.isSaved } == true)

            val status = when {
                allPartsDone -> SaveRecordingStatus.FULL_SUCCESS
                anySaved -> SaveRecordingStatus.PARTIAL_SUCCESS
                else -> SaveRecordingStatus.FAILURE
            }

            PendingRecordingManager.completeSessionSave(
                context = appContext,
                sessionId = session.sessionId,
                allSucceeded = allPartsDone,
                anySucceeded = anySaved,
                errorMessage = failedParts.firstOrNull()?.message
            )

            SaveRecordingResult(
                status = status,
                savedRecordings = savedRecordings,
                failedParts = failedParts,
                sessionId = session.sessionId
            )
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                val updatedSession = PendingRecordingManager.getSession(appContext, session.sessionId)
                val anySaved = savedRecordings.isNotEmpty() ||
                    (updatedSession?.parts?.any { it.isSaved } == true)
                PendingRecordingManager.completeSessionSave(
                    context = appContext,
                    sessionId = session.sessionId,
                    allSucceeded = false,
                    anySucceeded = anySaved,
                    errorMessage = "저장이 취소되었습니다. 원본 녹음 파일은 보존되었습니다."
                )
            }
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error saving session=${session.sessionId}", e)
            val fallbackFailure = PartSaveFailure(
                partIndex = partsToProcess.first().partIndex,
                sourceFile = File(partsToProcess.first().filePath),
                reason = SaveFailureReason.IO_ERROR,
                message = e.message ?: "저장 중 오류가 발생했습니다."
            )
            if (failedParts.isEmpty()) {
                failedParts.add(fallbackFailure)
            }
            val updatedSession = PendingRecordingManager.getSession(appContext, session.sessionId)
            val anySaved = savedRecordings.isNotEmpty() ||
                (updatedSession?.parts?.any { it.isSaved } == true)
            PendingRecordingManager.completeSessionSave(
                context = appContext,
                sessionId = session.sessionId,
                allSucceeded = false,
                anySucceeded = anySaved,
                errorMessage = failedParts.first().message
            )
            SaveRecordingResult(
                status = if (anySaved) SaveRecordingStatus.PARTIAL_SUCCESS else SaveRecordingStatus.FAILURE,
                savedRecordings = savedRecordings,
                failedParts = failedParts,
                sessionId = session.sessionId
            )
        }
    }

    private fun buildPartsToProcess(
        session: PendingRecordingSession,
        onlyPartIndices: Set<Int>?
    ): List<PendingPartInfo> {
        val baseFile = File(session.baseFilePath)
        val discovered = PendingRecordingManager.discoverPartFilesForBase(baseFile)
        val mergedByIndex = linkedMapOf<Int, PendingPartInfo>()

        session.parts.forEach { mergedByIndex[it.partIndex] = it }
        discovered.forEach { (idx, file) ->
            if (!mergedByIndex.containsKey(idx) && file.exists() && file.length() > 0L) {
                mergedByIndex[idx] = PendingPartInfo(
                    partIndex = idx,
                    filePath = file.absolutePath,
                    fileSize = file.length()
                )
            }
        }

        return mergedByIndex.values
            .filter { !it.isSaved && (onlyPartIndices == null || it.partIndex in onlyPartIndices) }
            .filter { File(it.filePath).let { f -> f.exists() && f.length() > 0L } }
            .sortedBy { it.partIndex }
    }

    private suspend fun saveSinglePart(
        tempFile: File,
        fileName: String,
        category: String,
        targetFormat: AudioFormat,
        targetBitrateKbps: Int,
        onProgress: ((Float) -> Unit)? = null
    ): SinglePartOutcome {
        if (!tempFile.exists() || tempFile.length() <= 0L) {
            return SinglePartOutcome.Failure(
                SaveFailureReason.SOURCE_MISSING,
                "원본 파일이 없거나 비어 있습니다: ${tempFile.name}"
            )
        }

        val sourceValidation = AudioValidationHelper.validateAudioFile(tempFile)
        val sourceDurationMs = if (sourceValidation.durationMs > 0L) {
            sourceValidation.durationMs
        } else {
            AudioValidationHelper.extractDurationMs(tempFile)
        }

        val recordingsDir = getRecordingsDirectory()
        val isMp3Target = targetFormat == AudioFormat.MP3 &&
            tempFile.extension.equals("m4a", ignoreCase = true)
        val extension = if (isMp3Target) {
            "mp3"
        } else {
            tempFile.extension.lowercase(Locale.getDefault()).ifBlank { "m4a" }
        }

        val baseName = fileName.trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .ifBlank { generateFileName() }

        val targetFile = resolveUniqueTargetFile(recordingsDir, baseName, extension)
        val finalDurationMs: Long

        if (isMp3Target) {
            if (!sourceValidation.hasAudioTrack && sourceDurationMs <= 0L) {
                return SinglePartOutcome.Failure(
                    SaveFailureReason.VALIDATION_FAILED,
                    "원본 M4A 파일에 유효한 오디오 트랙이 없어 변환할 수 없습니다. 원본 파일은 보존되었습니다."
                )
            }

            if (!StorageSpaceHelper.hasEnoughSpaceForMp3Conversion(
                    sourceM4a = tempFile,
                    targetDir = recordingsDir,
                    durationMs = sourceDurationMs,
                    bitrateKbps = targetBitrateKbps
                )
            ) {
                val estimated = StorageSpaceHelper.estimateMp3Bytes(
                    sourceDurationMs,
                    targetBitrateKbps,
                    tempFile.length()
                )
                return SinglePartOutcome.Failure(
                    SaveFailureReason.INSUFFICIENT_SPACE,
                    "MP3 변환에 필요한 저장 공간(${StorageSpaceHelper.formatBytes(estimated + StorageSpaceHelper.SAVE_SAFETY_MARGIN_BYTES)})이 부족합니다. 원본 M4A 파일은 보존되었습니다."
                )
            }

            val stagingFile = File(
                recordingsDir,
                ".${targetFile.name}.${System.currentTimeMillis()}.converting"
            )

            try {
                val converted = AudioConverter.convertM4aToMp3(
                    inputM4a = tempFile,
                    outputMp3 = stagingFile,
                    targetBitrateKbps = targetBitrateKbps,
                    onProgress = onProgress
                )

                if (!converted || !stagingFile.exists() || stagingFile.length() <= 0L) {
                    stagingFile.delete()
                    return SinglePartOutcome.Failure(
                        SaveFailureReason.CONVERSION_FAILED,
                        "MP3 변환에 실패했습니다. 원본 M4A 파일은 보존되었습니다."
                    )
                }

                // 변환 결과 오디오 트랙 / 재생 가능 여부 / 길이 검증
                val mp3Validation = AudioValidationHelper.validateAudioFile(stagingFile)
                if (!mp3Validation.isValid || !mp3Validation.hasAudioTrack || !mp3Validation.sampleReadable) {
                    stagingFile.delete()
                    return SinglePartOutcome.Failure(
                        SaveFailureReason.VALIDATION_FAILED,
                        "변환된 MP3 파일 검증 실패(${mp3Validation.errorMessage ?: "손상됨"}). 원본 M4A 파일은 보존되었습니다."
                    )
                }

                if (!AudioValidationHelper.isDurationWithinTolerance(sourceDurationMs, mp3Validation.durationMs)) {
                    stagingFile.delete()
                    return SinglePartOutcome.Failure(
                        SaveFailureReason.VALIDATION_FAILED,
                        "변환된 MP3 길이(${mp3Validation.durationMs}ms)가 원본(${sourceDurationMs}ms)과 크게 달라 원본 M4A를 보존했습니다."
                    )
                }

                val committedTarget = resolveUniqueTargetFile(recordingsDir, baseName, extension)
                if (!moveStagingToTarget(stagingFile, committedTarget)) {
                    stagingFile.delete()
                    return SinglePartOutcome.Failure(
                        SaveFailureReason.IO_ERROR,
                        "변환된 MP3 파일을 최종 경로로 이동하지 못했습니다. 원본 M4A 파일은 보존되었습니다."
                    )
                }

                finalDurationMs = mp3Validation.durationMs
                val recording = buildRecordingEntity(committedTarget, finalDurationMs, category)
                if (!persistNewRecording(recording)) {
                    // 메타데이터 반영 실패 시에도 원본 삭제 금지
                    return SinglePartOutcome.Failure(
                        SaveFailureReason.IO_ERROR,
                        "녹음 메타데이터 저장에 실패했습니다. 원본 M4A 파일은 보존되었습니다."
                    )
                }

                // 모든 검증 및 최종 메타데이터 반영까지 완료된 후에만 원본 삭제
                deleteSourceSafely(tempFile)
                return SinglePartOutcome.Success(recording)
            } catch (ce: CancellationException) {
                stagingFile.delete()
                throw ce
            } catch (e: Exception) {
                Log.e(TAG, "Error during MP3 saveSinglePart", e)
                stagingFile.delete()
                return SinglePartOutcome.Failure(
                    SaveFailureReason.CONVERSION_FAILED,
                    "MP3 변환 중 오류(${e.message ?: "알 수 없음"})가 발생했습니다. 원본 M4A 파일은 보존되었습니다."
                )
            }
        } else {
            // M4A(또는 이미 MP3) 저장
            if (!sourceValidation.isValid) {
                return SinglePartOutcome.Failure(
                    SaveFailureReason.VALIDATION_FAILED,
                    "녹음 파일이 유효하지 않거나 손상되었습니다(${sourceValidation.errorMessage ?: "오류"}). 원본 파일은 보존되었습니다."
                )
            }

            val committedTarget = resolveUniqueTargetFile(recordingsDir, baseName, extension)
            val sameFileStore = StorageSpaceHelper.areOnSameFileStore(
                tempFile.parentFile ?: recordingsDir,
                recordingsDir
            )

            var movedAtomically = false
            if (sameFileStore) {
                movedAtomically = try {
                    tempFile.renameTo(committedTarget)
                } catch (_: Exception) {
                    false
                }
            }

            if (movedAtomically && committedTarget.exists() && committedTarget.length() > 0L) {
                finalDurationMs = sourceDurationMs
                val recording = buildRecordingEntity(committedTarget, finalDurationMs, category)
                if (!persistNewRecording(recording)) {
                    // 메타데이터 실패 시 원래 위치로 복구 시도하여 손실 방지
                    committedTarget.renameTo(tempFile)
                    return SinglePartOutcome.Failure(
                        SaveFailureReason.IO_ERROR,
                        "녹음 목록 메타데이터 저장에 실패했습니다."
                    )
                }
                onProgress?.invoke(1.0f)
                return SinglePartOutcome.Success(recording)
            }

            // 동일 파일시스템 이동이 불가능하면 안전한 복사 방식 사용 (공간 검사 + 임시 확장자 + 검증 후 원본 삭제)
            if (!StorageSpaceHelper.hasEnoughSpaceForCopy(tempFile, recordingsDir)) {
                return SinglePartOutcome.Failure(
                    SaveFailureReason.INSUFFICIENT_SPACE,
                    "파일 저장에 필요한 여유 공간(${StorageSpaceHelper.formatBytes(tempFile.length() + StorageSpaceHelper.SAVE_SAFETY_MARGIN_BYTES)})이 부족합니다. 원본 파일은 보존되었습니다."
                )
            }

            val stagingFile = File(
                recordingsDir,
                ".${committedTarget.name}.${System.currentTimeMillis()}.copying"
            )

            try {
                copyFileWithCancellation(tempFile, stagingFile, onProgress)

                if (!stagingFile.exists() || stagingFile.length() != tempFile.length()) {
                    stagingFile.delete()
                    return SinglePartOutcome.Failure(
                        SaveFailureReason.IO_ERROR,
                        "복사된 파일 크기가 원본과 일치하지 않습니다. 원본 파일은 보존되었습니다."
                    )
                }

                val copiedValidation = AudioValidationHelper.validateAudioFile(stagingFile)
                if (!copiedValidation.isValid ||
                    !AudioValidationHelper.isDurationWithinTolerance(sourceDurationMs, copiedValidation.durationMs)
                ) {
                    stagingFile.delete()
                    return SinglePartOutcome.Failure(
                        SaveFailureReason.VALIDATION_FAILED,
                        "저장된 파일 검증에 실패했습니다. 원본 파일은 보존되었습니다."
                    )
                }

                val finalTarget = resolveUniqueTargetFile(recordingsDir, baseName, extension)
                if (!moveStagingToTarget(stagingFile, finalTarget)) {
                    stagingFile.delete()
                    return SinglePartOutcome.Failure(
                        SaveFailureReason.IO_ERROR,
                        "임시 저장 파일을 최종 파일로 변경하지 못했습니다. 원본 파일은 보존되었습니다."
                    )
                }

                finalDurationMs = copiedValidation.durationMs
                val recording = buildRecordingEntity(finalTarget, finalDurationMs, category)
                if (!persistNewRecording(recording)) {
                    return SinglePartOutcome.Failure(
                        SaveFailureReason.IO_ERROR,
                        "녹음 메타데이터 저장에 실패했습니다. 원본 파일은 보존되었습니다."
                    )
                }

                deleteSourceSafely(tempFile)
                onProgress?.invoke(1.0f)
                return SinglePartOutcome.Success(recording)
            } catch (ce: CancellationException) {
                stagingFile.delete()
                throw ce
            } catch (e: Exception) {
                Log.e(TAG, "Error during M4A copy saveSinglePart", e)
                stagingFile.delete()
                return SinglePartOutcome.Failure(
                    SaveFailureReason.IO_ERROR,
                    "파일 저장 중 오류가 발생했습니다(${e.message ?: "오류"}). 원본 파일은 보존되었습니다."
                )
            }
        }
    }

    private suspend fun copyFileWithCancellation(
        source: File,
        destination: File,
        onProgress: ((Float) -> Unit)?
    ) {
        val totalBytes = source.length().coerceAtLeast(1L)
        val buffer = ByteArray(COPY_BUFFER_SIZE)
        var copiedBytes = 0L
        var lastReported = -1f

        FileInputStream(source).use { input ->
            FileOutputStream(destination).use { output ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    copiedBytes += read.toLong()
                    if (onProgress != null) {
                        val p = (copiedBytes.toDouble() / totalBytes.toDouble())
                            .toFloat()
                            .coerceIn(0f, 0.98f)
                        if (lastReported < 0f || (p - lastReported) >= 0.02f) {
                            lastReported = p
                            onProgress.invoke(p)
                        }
                    }
                }
                output.flush()
                try {
                    output.fd.sync()
                } catch (_: Exception) {}
            }
        }
    }

    private fun moveStagingToTarget(stagingFile: File, targetFile: File): Boolean {
        if (stagingFile.renameTo(targetFile)) {
            return targetFile.exists() && targetFile.length() > 0L
        }
        return try {
            stagingFile.copyTo(targetFile, overwrite = false)
            val ok = targetFile.exists() && targetFile.length() == stagingFile.length()
            if (ok) {
                stagingFile.delete()
            } else {
                targetFile.delete()
            }
            ok
        } catch (e: Exception) {
            Log.e(TAG, "moveStagingToTarget failed", e)
            false
        }
    }

    private fun resolveUniqueTargetFile(dir: File, baseName: String, extension: String): File {
        val extSuffix = if (extension.isBlank()) "" else ".$extension"
        var candidate = File(dir, "$baseName$extSuffix")
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${baseName}_$counter$extSuffix")
            counter++
        }
        return candidate
    }

    private fun buildRecordingEntity(
        targetFile: File,
        durationMs: Long,
        category: String
    ): RecordingFile {
        return RecordingFile(
            id = targetFile.nameWithoutExtension,
            fileName = targetFile.name,
            filePath = targetFile.absolutePath,
            duration = durationMs,
            fileSize = targetFile.length(),
            dateCreated = System.currentTimeMillis(),
            category = category
        )
    }

    private fun persistNewRecording(recording: RecordingFile): Boolean {
        return synchronized(metadataLock) {
            val current = _recordingsFlow.value
                .filterNot { it.id == recording.id }
                .toMutableList()
            current.add(0, recording)
            _recordingsFlow.value = current
                .distinctBy { it.id }
                .sortedByDescending { it.dateCreated }
            saveMetadataLocked()
        }
    }

    private fun deleteSourceSafely(sourceFile: File) {
        try {
            if (sourceFile.exists() && !sourceFile.delete()) {
                try {
                    sourceFile.canonicalFile.delete()
                } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to delete temp source after verified save: ${sourceFile.absolutePath}", e)
        }
    }

    private fun normalizePathKey(path: String): String {
        return try {
            File(path).canonicalPath
        } catch (_: Exception) {
            File(path).absolutePath
        }
    }

    private inline fun withFilePathGuard(
        filePath: String,
        block: () -> FileOperationOutcome
    ): FileOperationOutcome {
        val key = normalizePathKey(filePath)
        if (!inFlightFilePaths.add(key)) {
            return FileOperationOutcome(
                success = false,
                errorReason = FileOperationErrorReason.ALREADY_IN_PROGRESS,
                errorMessage = "해당 파일에 대한 다른 작업이 이미 진행 중입니다."
            )
        }
        return try {
            block()
        } finally {
            inFlightFilePaths.remove(key)
        }
    }

    private suspend fun copyStreamWithProgress(
        input: InputStream,
        output: OutputStream,
        totalBytes: Long,
        onBytesProgress: ((copiedBytes: Long, totalBytes: Long) -> Unit)?
    ): Long {
        val buffer = ByteArray(STREAM_COPY_BUFFER_SIZE)
        var copiedBytes = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
            copiedBytes += read.toLong()
            onBytesProgress?.invoke(copiedBytes, totalBytes)
        }
        output.flush()
        return copiedBytes
    }

    private fun tryFastSameFsMove(source: File, target: File): Boolean {
        if (!source.exists() || target.exists()) return false
        val sourceDir = source.parentFile ?: return false
        val targetDir = target.parentFile ?: return false
        if (!StorageSpaceHelper.areOnSameFileStore(sourceDir, targetDir)) {
            return false
        }
        val expectedLength = source.length()
        return try {
            val renamed = try {
                source.renameTo(target)
            } catch (_: Exception) {
                false
            }
            if (renamed && target.exists() && target.length() == expectedLength && !source.exists()) {
                return true
            }
            try {
                Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                target.exists() && target.length() == expectedLength && !source.exists()
            } catch (_: Exception) {
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "Fast move failed from ${source.absolutePath} to ${target.absolutePath}", e)
            false
        }
    }

    private sealed class MoveOrCopyStageResult {
        data class Ready(
            val targetFile: File,
            val usedFastMove: Boolean,
            val bytesProcessed: Long
        ) : MoveOrCopyStageResult()

        data class Failed(
            val reason: FileOperationErrorReason,
            val message: String
        ) : MoveOrCopyStageResult()
    }

    /**
     * 동일 파일시스템이면 rename/ATOMIC_MOVE를 우선 사용하고,
     * 불가능한 경우에만 여유 공간 검사 -> 버퍼 스트리밍 복사(.copying 임시 파일) -> 크기/무결성 검증 후 이동한다.
     * 이 메서드는 복사 시 원본 파일을 삭제하지 않으며, 호출자가 메타데이터 반영을 완료한 뒤 원본을 삭제해야 한다.
     */
    private suspend fun stageMoveOrCopyFileSafely(
        sourceFile: File,
        targetDir: File,
        onFallbackCopyStarted: ((totalBytes: Long) -> Unit)? = null,
        onBytesProgress: ((copiedBytes: Long, totalBytes: Long) -> Unit)? = null
    ): MoveOrCopyStageResult {
        if (!sourceFile.exists() || !sourceFile.isFile) {
            return MoveOrCopyStageResult.Failed(
                FileOperationErrorReason.SOURCE_MISSING,
                "원본 파일을 찾을 수 없습니다: ${sourceFile.name}"
            )
        }
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }

        val expectedSize = sourceFile.length().coerceAtLeast(0L)
        val initialTarget = resolveUniqueTargetFile(
            dir = targetDir,
            baseName = sourceFile.nameWithoutExtension,
            extension = sourceFile.extension
        )

        if (tryFastSameFsMove(sourceFile, initialTarget)) {
            return MoveOrCopyStageResult.Ready(
                targetFile = initialTarget,
                usedFastMove = true,
                bytesProcessed = expectedSize
            )
        }

        // 동일 파일시스템 이동이 불가능하면 안전 복사 전 저장 공간 검사
        if (!StorageSpaceHelper.hasEnoughSpaceForCopy(sourceFile, targetDir)) {
            val required = expectedSize + StorageSpaceHelper.SAVE_SAFETY_MARGIN_BYTES
            val available = StorageSpaceHelper.getUsableSpaceBytes(targetDir)
            return MoveOrCopyStageResult.Failed(
                FileOperationErrorReason.INSUFFICIENT_SPACE,
                "저장 공간이 부족합니다 (필요: ${StorageSpaceHelper.formatBytes(required)}, 사용 가능: ${StorageSpaceHelper.formatBytes(available)}). 원본 파일은 보존되었습니다."
            )
        }

        val sourceValidBeforeCopy = if (expectedSize > 0L) {
            AudioValidationHelper.validateAudioFile(sourceFile).isValid
        } else {
            false
        }

        onFallbackCopyStarted?.invoke(expectedSize)
        val stagingFile = File(
            targetDir,
            ".${initialTarget.name}.${System.currentTimeMillis()}.copying"
        )

        return try {
            var copiedBytes = 0L
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(stagingFile).use { output ->
                    copiedBytes = copyStreamWithProgress(
                        input = input,
                        output = output,
                        totalBytes = expectedSize,
                        onBytesProgress = onBytesProgress
                    )
                    try {
                        output.fd.sync()
                    } catch (_: Exception) {}
                }
            }

            if (!stagingFile.exists() || copiedBytes != expectedSize || stagingFile.length() != expectedSize) {
                stagingFile.delete()
                return MoveOrCopyStageResult.Failed(
                    FileOperationErrorReason.VERIFICATION_FAILED,
                    "복사된 파일 크기가 원본과 일치하지 않습니다 (${sourceFile.name}). 원본 파일은 보존되었습니다."
                )
            }

            if (sourceValidBeforeCopy) {
                val destValidation = AudioValidationHelper.validateAudioFile(stagingFile)
                if (!destValidation.isValid) {
                    stagingFile.delete()
                    return MoveOrCopyStageResult.Failed(
                        FileOperationErrorReason.VERIFICATION_FAILED,
                        "복사된 오디오 파일 검증에 실패했습니다 (${sourceFile.name}). 원본 파일은 보존되었습니다."
                    )
                }
            }

            val finalTarget = resolveUniqueTargetFile(
                dir = targetDir,
                baseName = sourceFile.nameWithoutExtension,
                extension = sourceFile.extension
            )
            if (!moveStagingToTarget(stagingFile, finalTarget)) {
                stagingFile.delete()
                return MoveOrCopyStageResult.Failed(
                    FileOperationErrorReason.IO_ERROR,
                    "복사된 파일을 최종 경로로 이동하지 못했습니다 (${sourceFile.name}). 원본 파일은 보존되었습니다."
                )
            }

            MoveOrCopyStageResult.Ready(
                targetFile = finalTarget,
                usedFastMove = false,
                bytesProcessed = expectedSize
            )
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                try {
                    stagingFile.delete()
                } catch (_: Exception) {}
            }
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "stageMoveOrCopyFileSafely failed for ${sourceFile.name}", e)
            withContext(NonCancellable) {
                try {
                    stagingFile.delete()
                } catch (_: Exception) {}
            }
            MoveOrCopyStageResult.Failed(
                FileOperationErrorReason.IO_ERROR,
                "파일 복사 중 오류가 발생했습니다 (${e.message ?: "알 수 없는 오류"}). 원본 파일은 보존되었습니다."
            )
        }
    }

    private fun getPublicStorageCheckDir(destination: ExportDestination): File {
        val type = when (destination) {
            ExportDestination.DOWNLOADS -> Environment.DIRECTORY_DOWNLOADS
            ExportDestination.MUSIC -> Environment.DIRECTORY_MUSIC
        }
        @Suppress("DEPRECATION")
        val publicDir = Environment.getExternalStoragePublicDirectory(type)
        if (publicDir != null) return publicDir
        @Suppress("DEPRECATION")
        return Environment.getExternalStorageDirectory() ?: appContext.filesDir
    }

    private fun resolveMimeType(extension: String): String {
        return when (extension.lowercase(Locale.getDefault())) {
            "m4a" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            else -> "audio/*"
        }
    }

    // ─────────────────────────────────────────────
    //  내보내기: 앱 전용 폴더 → 공개 Music / Download 폴더
    // ─────────────────────────────────────────────
    suspend fun exportRecordingWithOutcome(
        recording: RecordingFile,
        destination: ExportDestination,
        onBytesProgress: ((copiedBytes: Long, totalBytes: Long) -> Unit)? = null
    ): FileOperationOutcome = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            withFilePathGuard(recording.filePath) {
                exportRecordingInternalWithOutcome(recording, destination, onBytesProgress)
            }
        }
    }

    suspend fun exportRecordingToMusic(recording: RecordingFile): Boolean =
        exportRecordingWithOutcome(recording, ExportDestination.MUSIC).success

    suspend fun exportRecordingToDownloads(recording: RecordingFile): Boolean =
        exportRecordingWithOutcome(recording, ExportDestination.DOWNLOADS).success

    private suspend fun exportRecordingInternalWithOutcome(
        recording: RecordingFile,
        destination: ExportDestination,
        onBytesProgress: ((copiedBytes: Long, totalBytes: Long) -> Unit)? = null
    ): FileOperationOutcome {
        val sourceFile = File(recording.filePath)
        if (!sourceFile.exists() || !sourceFile.isFile || sourceFile.length() <= 0L) {
            return FileOperationOutcome(
                success = false,
                errorReason = FileOperationErrorReason.SOURCE_MISSING,
                errorMessage = "내보낼 원본 파일을 찾을 수 없습니다: ${recording.fileName}"
            )
        }

        val totalBytes = sourceFile.length()
        val spaceCheckDir = getPublicStorageCheckDir(destination)
        if (!StorageSpaceHelper.hasEnoughSpaceForCopy(sourceFile, spaceCheckDir)) {
            val required = totalBytes + StorageSpaceHelper.SAVE_SAFETY_MARGIN_BYTES
            val available = StorageSpaceHelper.getUsableSpaceBytes(spaceCheckDir)
            return FileOperationOutcome(
                success = false,
                errorReason = FileOperationErrorReason.INSUFFICIENT_SPACE,
                errorMessage = "저장 공간이 부족합니다 (필요: ${StorageSpaceHelper.formatBytes(required)}, 사용 가능: ${StorageSpaceHelper.formatBytes(available)}). 원본 파일은 보존되었습니다."
            )
        }

        val fileName = sourceFile.name
        val mimeType = resolveMimeType(sourceFile.extension)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val (collection, values) = when (destination) {
                ExportDestination.DOWNLOADS -> {
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI to ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                        put(MediaStore.Downloads.MIME_TYPE, mimeType)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                }
                ExportDestination.MUSIC -> {
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to ContentValues().apply {
                        put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                        put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/krdondon_mic")
                        put(MediaStore.Audio.Media.IS_PENDING, 1)
                    }
                }
            }

            var insertedUri: Uri? = null
            return try {
                insertedUri = resolver.insert(collection, values)
                val uri = insertedUri
                    ?: return FileOperationOutcome(
                        success = false,
                        errorReason = FileOperationErrorReason.IO_ERROR,
                        errorMessage = "대상 폴더에 파일을 생성할 수 없습니다 ($fileName)."
                    )

                val outStream = resolver.openOutputStream(uri)
                    ?: run {
                        withContext(NonCancellable) {
                            try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                        }
                        return FileOperationOutcome(
                            success = false,
                            errorReason = FileOperationErrorReason.IO_ERROR,
                            errorMessage = "대상 파일 출력 스트림을 열 수 없습니다 ($fileName)."
                        )
                    }

                val copiedBytes = outStream.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        copyStreamWithProgress(
                            input = input,
                            output = out,
                            totalBytes = totalBytes,
                            onBytesProgress = onBytesProgress
                        )
                    }
                }

                if (copiedBytes != totalBytes) {
                    withContext(NonCancellable) {
                        try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                    }
                    return FileOperationOutcome(
                        success = false,
                        errorReason = FileOperationErrorReason.VERIFICATION_FAILED,
                        errorMessage = "복사된 바이트 수가 원본과 일치하지 않습니다 ($fileName)."
                    )
                }

                val commitValues = ContentValues().apply {
                    val pendingKey = if (destination == ExportDestination.DOWNLOADS) {
                        MediaStore.Downloads.IS_PENDING
                    } else {
                        MediaStore.Audio.Media.IS_PENDING
                    }
                    put(pendingKey, 0)
                }
                val updatedRows = resolver.update(uri, commitValues, null, null)
                if (updatedRows <= 0) {
                    withContext(NonCancellable) {
                        try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                    }
                    return FileOperationOutcome(
                        success = false,
                        errorReason = FileOperationErrorReason.VERIFICATION_FAILED,
                        errorMessage = "내보낸 파일의 저장소 등록 검증에 실패했습니다 ($fileName)."
                    )
                }

                // MediaStore가 크기를 보고한 경우 일치 여부 검증
                val reportedSize = try {
                    resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else null
                        } else null
                    }
                } catch (_: Exception) {
                    null
                }
                if (reportedSize != null && reportedSize > 0L && reportedSize != totalBytes) {
                    withContext(NonCancellable) {
                        try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                    }
                    return FileOperationOutcome(
                        success = false,
                        errorReason = FileOperationErrorReason.VERIFICATION_FAILED,
                        errorMessage = "내보낸 파일 크기 검증에 실패했습니다 ($fileName)."
                    )
                }

                FileOperationOutcome(
                    success = true,
                    bytesProcessed = copiedBytes
                )
            } catch (ce: CancellationException) {
                insertedUri?.let { uri ->
                    withContext(NonCancellable) {
                        try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                    }
                }
                throw ce
            } catch (e: Exception) {
                Log.e(TAG, "Export to $destination failed for $fileName", e)
                insertedUri?.let { uri ->
                    withContext(NonCancellable) {
                        try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                    }
                }
                FileOperationOutcome(
                    success = false,
                    errorReason = FileOperationErrorReason.IO_ERROR,
                    errorMessage = "파일 내보내기 실패 ($fileName): ${e.message ?: "입출력 오류"}"
                )
            }
        } else {
            @Suppress("DEPRECATION")
            val outDir = when (destination) {
                ExportDestination.DOWNLOADS ->
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ExportDestination.MUSIC ->
                    File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                        "krdondon_mic"
                    )
            }
            if (!outDir.exists()) {
                outDir.mkdirs()
            }

            val stagingFile = File(outDir, ".${fileName}.${System.currentTimeMillis()}.copying")
            return try {
                val copiedBytes = FileInputStream(sourceFile).use { input ->
                    FileOutputStream(stagingFile).use { out ->
                        val copied = copyStreamWithProgress(
                            input = input,
                            output = out,
                            totalBytes = totalBytes,
                            onBytesProgress = onBytesProgress
                        )
                        try {
                            out.fd.sync()
                        } catch (_: Exception) {}
                        copied
                    }
                }

                if (!stagingFile.exists() || copiedBytes != totalBytes || stagingFile.length() != totalBytes) {
                    stagingFile.delete()
                    return FileOperationOutcome(
                        success = false,
                        errorReason = FileOperationErrorReason.VERIFICATION_FAILED,
                        errorMessage = "복사된 파일 크기가 원본과 일치하지 않습니다 ($fileName)."
                    )
                }

                val targetFile = resolveUniqueTargetFile(
                    dir = outDir,
                    baseName = sourceFile.nameWithoutExtension,
                    extension = sourceFile.extension
                )
                if (!moveStagingToTarget(stagingFile, targetFile)) {
                    stagingFile.delete()
                    return FileOperationOutcome(
                        success = false,
                        errorReason = FileOperationErrorReason.IO_ERROR,
                        errorMessage = "임시 내보내기 파일을 최종 경로로 이동하지 못했습니다 ($fileName)."
                    )
                }

                try {
                    MediaScannerConnection.scanFile(
                        appContext,
                        arrayOf(targetFile.absolutePath),
                        arrayOf(mimeType),
                        null
                    )
                } catch (_: Exception) {}

                FileOperationOutcome(
                    success = true,
                    bytesProcessed = copiedBytes
                )
            } catch (ce: CancellationException) {
                withContext(NonCancellable) {
                    try { stagingFile.delete() } catch (_: Exception) {}
                }
                throw ce
            } catch (e: Exception) {
                Log.e(TAG, "Legacy export to $destination failed for $fileName", e)
                withContext(NonCancellable) {
                    try { stagingFile.delete() } catch (_: Exception) {}
                }
                FileOperationOutcome(
                    success = false,
                    errorReason = FileOperationErrorReason.IO_ERROR,
                    errorMessage = "파일 내보내기 실패 ($fileName): ${e.message ?: "입출력 오류"}"
                )
            }
        }
    }

    // ─────────────────────────────────────────────
    //  삭제 / 휴지통 / 복원
    // ─────────────────────────────────────────────
    suspend fun deleteRecordingWithOutcome(
        recording: RecordingFile,
        moveToTrash: Boolean = false,
        onFallbackCopyStarted: ((totalBytes: Long) -> Unit)? = null,
        onBytesProgress: ((copiedBytes: Long, totalBytes: Long) -> Unit)? = null
    ): FileOperationOutcome = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            withFilePathGuard(recording.filePath) {
                deleteRecordingInternalWithOutcome(
                    recording = recording,
                    moveToTrash = moveToTrash,
                    onFallbackCopyStarted = onFallbackCopyStarted,
                    onBytesProgress = onBytesProgress
                )
            }
        }
    }

    suspend fun deleteRecording(
        recording: RecordingFile,
        moveToTrash: Boolean = false
    ) {
        deleteRecordingWithOutcome(recording, moveToTrash)
    }

    private suspend fun deleteRecordingInternalWithOutcome(
        recording: RecordingFile,
        moveToTrash: Boolean,
        onFallbackCopyStarted: ((totalBytes: Long) -> Unit)? = null,
        onBytesProgress: ((copiedBytes: Long, totalBytes: Long) -> Unit)? = null
    ): FileOperationOutcome {
        val file = File(recording.filePath)
        if (!moveToTrash) {
            return try {
                val fileSize = if (file.exists()) file.length().coerceAtLeast(0L) else 0L
                if (file.exists()) {
                    var deleted = file.delete()
                    if (!deleted) {
                        deleted = try {
                            file.canonicalFile.delete()
                        } catch (_: Exception) {
                            false
                        }
                    }
                    if (!deleted && file.exists()) {
                        return FileOperationOutcome(
                            success = false,
                            errorReason = FileOperationErrorReason.IO_ERROR,
                            errorMessage = "파일을 삭제할 수 없습니다: ${recording.fileName}"
                        )
                    }
                }

                val saved = synchronized(metadataLock) {
                    val current = _recordingsFlow.value.toMutableList()
                    current.removeAll { it.id == recording.id || it.filePath == recording.filePath }
                    _recordingsFlow.value = current.sortedByDescending { it.dateCreated }

                    val currentTrash = _trashFlow.value.toMutableList()
                    currentTrash.removeAll { it.id == recording.id || it.filePath == recording.filePath }
                    _trashFlow.value = currentTrash

                    val trashOk = saveTrashMetadataLocked()
                    val mainOk = saveMetadataLocked()
                    trashOk && mainOk
                }
                if (!saved) {
                    return FileOperationOutcome(
                        success = false,
                        errorReason = FileOperationErrorReason.METADATA_ERROR,
                        errorMessage = "목록 메타데이터 저장에 실패했습니다."
                    )
                }
                FileOperationOutcome(success = true, bytesProcessed = fileSize)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.e(TAG, "Permanent delete failed for ${recording.fileName}", e)
                FileOperationOutcome(
                    success = false,
                    errorReason = FileOperationErrorReason.IO_ERROR,
                    errorMessage = "파일 삭제 중 오류(${e.message ?: "알 수 없음"})가 발생했습니다."
                )
            }
        }

        // 휴지통으로 이동
        if (!file.exists()) {
            return FileOperationOutcome(
                success = false,
                errorReason = FileOperationErrorReason.SOURCE_MISSING,
                errorMessage = "휴지통으로 이동할 원본 파일을 찾을 수 없습니다: ${recording.fileName}"
            )
        }

        val trashDir = getTrashDirectory()
        return when (
            val stage = stageMoveOrCopyFileSafely(
                sourceFile = file,
                targetDir = trashDir,
                onFallbackCopyStarted = onFallbackCopyStarted,
                onBytesProgress = onBytesProgress
            )
        ) {
            is MoveOrCopyStageResult.Failed -> {
                FileOperationOutcome(
                    success = false,
                    errorReason = stage.reason,
                    errorMessage = stage.message
                )
            }
            is MoveOrCopyStageResult.Ready -> {
                val trashFile = stage.targetFile
                val trashRecording = recording.copy(
                    fileName = trashFile.name,
                    filePath = trashFile.absolutePath
                )

                var prevMain: List<RecordingFile> = emptyList()
                var prevTrash: List<RecordingFile> = emptyList()
                val metadataSaved = synchronized(metadataLock) {
                    prevMain = _recordingsFlow.value
                    prevTrash = _trashFlow.value

                    val currentTrash = prevTrash.toMutableList()
                    currentTrash.removeAll { it.id == recording.id || it.filePath == trashFile.absolutePath }
                    currentTrash.add(0, trashRecording)
                    _trashFlow.value = currentTrash

                    val current = prevMain.toMutableList()
                    current.removeAll { it.id == recording.id || it.filePath == recording.filePath }
                    _recordingsFlow.value = current.sortedByDescending { it.dateCreated }

                    saveTrashMetadataLocked() && saveMetadataLocked()
                }

                if (!metadataSaved) {
                    synchronized(metadataLock) {
                        _recordingsFlow.value = prevMain
                        _trashFlow.value = prevTrash
                    }
                    if (stage.usedFastMove) {
                        tryFastSameFsMove(trashFile, file)
                    } else {
                        try { trashFile.delete() } catch (_: Exception) {}
                    }
                    return FileOperationOutcome(
                        success = false,
                        errorReason = FileOperationErrorReason.METADATA_ERROR,
                        errorMessage = "휴지통 메타데이터 저장에 실패했습니다. 원본 파일은 보존되었습니다."
                    )
                }

                if (!stage.usedFastMove) {
                    deleteSourceSafely(file)
                }

                FileOperationOutcome(
                    success = true,
                    usedFastMove = stage.usedFastMove,
                    bytesProcessed = stage.bytesProcessed
                )
            }
        }
    }

    suspend fun deleteRecordings(
        recordings: List<RecordingFile>,
        moveToTrash: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            var count = 0
            for (recording in recordings) {
                currentCoroutineContext().ensureActive()
                val outcome = withFilePathGuard(recording.filePath) {
                    deleteRecordingInternalWithOutcome(recording, moveToTrash)
                }
                if (outcome.success) {
                    count++
                }
            }
            count
        }
    }

    suspend fun moveRecordingsToCategoryWithOutcome(
        recordings: List<RecordingFile>,
        newCategory: String
    ): Pair<Int, FileOperationOutcome> = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            try {
                val targetIds = recordings.map { it.id }.toSet()
                var updatedCount = 0
                val saved = synchronized(metadataLock) {
                    val prev = _recordingsFlow.value
                    val updatedList = prev.map { recording ->
                        if (recording.id in targetIds) {
                            updatedCount++
                            recording.copy(category = newCategory)
                        } else {
                            recording
                        }
                    }
                    _recordingsFlow.value = updatedList
                    val ok = saveMetadataLocked()
                    if (!ok) {
                        _recordingsFlow.value = prev
                    }
                    ok
                }
                if (saved) {
                    updatedCount to FileOperationOutcome(success = true)
                } else {
                    0 to FileOperationOutcome(
                        success = false,
                        errorReason = FileOperationErrorReason.METADATA_ERROR,
                        errorMessage = "카테고리 메타데이터 저장에 실패했습니다."
                    )
                }
            } catch (e: Exception) {
                0 to FileOperationOutcome(
                    success = false,
                    errorReason = FileOperationErrorReason.IO_ERROR,
                    errorMessage = "카테고리 이동 중 오류(${e.message ?: "알 수 없음"})가 발생했습니다."
                )
            }
        }
    }

    suspend fun moveRecordingsToCategory(
        recordings: List<RecordingFile>,
        newCategory: String
    ): Int = moveRecordingsToCategoryWithOutcome(recordings, newCategory).first

    suspend fun exportRecordingsToDownloads(
        recordings: List<RecordingFile>
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            var successCount = 0
            var failCount = 0
            for (recording in recordings) {
                currentCoroutineContext().ensureActive()
                val outcome = withFilePathGuard(recording.filePath) {
                    exportRecordingInternalWithOutcome(recording, ExportDestination.DOWNLOADS)
                }
                if (outcome.success) successCount++ else failCount++
            }
            successCount to failCount
        }
    }

    suspend fun moveRecordingsToDownloads(
        recordings: List<RecordingFile>
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            var successCount = 0
            var failCount = 0
            for (recording in recordings) {
                currentCoroutineContext().ensureActive()
                val outcome = withFilePathGuard(recording.filePath) {
                    val exportResult = exportRecordingInternalWithOutcome(recording, ExportDestination.DOWNLOADS)
                    if (exportResult.success) {
                        deleteRecordingInternalWithOutcome(recording, moveToTrash = false)
                    } else {
                        exportResult
                    }
                }
                if (outcome.success) successCount++ else failCount++
            }
            successCount to failCount
        }
    }

    suspend fun moveRecordingsToMusic(
        recordings: List<RecordingFile>
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            var successCount = 0
            var failCount = 0
            for (recording in recordings) {
                currentCoroutineContext().ensureActive()
                val outcome = withFilePathGuard(recording.filePath) {
                    val exportResult = exportRecordingInternalWithOutcome(recording, ExportDestination.MUSIC)
                    if (exportResult.success) {
                        deleteRecordingInternalWithOutcome(recording, moveToTrash = false)
                    } else {
                        exportResult
                    }
                }
                if (outcome.success) successCount++ else failCount++
            }
            successCount to failCount
        }
    }

    suspend fun emptyTrashWithOutcome(
        onFileProgress: ((currentIndex: Int, totalCount: Int, fileName: String) -> Unit)? = null
    ): FileOperationOutcome = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            val trashSnapshot = synchronized(metadataLock) { _trashFlow.value.toList() }
            val trashDirs = listOf(getTrashDirectory(), getLegacyTrashDirectory())
            val filesToDelete = linkedMapOf<String, File>()

            for (item in trashSnapshot) {
                val f = File(item.filePath)
                if (f.exists()) {
                    filesToDelete[normalizePathKey(f.absolutePath)] = f
                }
            }
            for (dir in trashDirs) {
                if (dir.exists() && dir.isDirectory) {
                    dir.listFiles()?.forEach { f ->
                        if (f.isFile && f.name != ".nomedia") {
                            filesToDelete[normalizePathKey(f.absolutePath)] = f
                        }
                    }
                }
            }

            val targets = filesToDelete.values.toList()
            val totalCount = targets.size
            val deletedPaths = mutableSetOf<String>()
            val failedNames = mutableListOf<String>()
            var deletedBytes = 0L

            try {
                for ((index, file) in targets.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    onFileProgress?.invoke(index + 1, totalCount.coerceAtLeast(1), file.name)
                    val len = file.length().coerceAtLeast(0L)
                    var deleted = !file.exists() || file.delete()
                    if (!deleted) {
                        deleted = try {
                            file.canonicalFile.delete()
                        } catch (_: Exception) {
                            false
                        }
                    }
                    if (deleted || !file.exists()) {
                        deletedPaths.add(normalizePathKey(file.absolutePath))
                        deletedBytes += len
                    } else {
                        failedNames.add(file.name)
                    }
                }

                val metadataSaved = synchronized(metadataLock) {
                    _trashFlow.value = _trashFlow.value.filter { rec ->
                        val key = normalizePathKey(rec.filePath)
                        key !in deletedPaths && File(rec.filePath).exists()
                    }
                    saveTrashMetadataLocked()
                }

                if (failedNames.isNotEmpty()) {
                    FileOperationOutcome(
                        success = false,
                        errorReason = FileOperationErrorReason.IO_ERROR,
                        errorMessage = "일부 휴지통 파일을 삭제하지 못했습니다: ${failedNames.take(3).joinToString(", ")}",
                        bytesProcessed = deletedBytes
                    )
                } else if (!metadataSaved) {
                    FileOperationOutcome(
                        success = false,
                        errorReason = FileOperationErrorReason.METADATA_ERROR,
                        errorMessage = "휴지통 메타데이터 저장에 실패했습니다.",
                        bytesProcessed = deletedBytes
                    )
                } else {
                    FileOperationOutcome(success = true, bytesProcessed = deletedBytes)
                }
            } catch (ce: CancellationException) {
                withContext(NonCancellable) {
                    synchronized(metadataLock) {
                        _trashFlow.value = _trashFlow.value.filter { rec ->
                            val key = normalizePathKey(rec.filePath)
                            key !in deletedPaths && File(rec.filePath).exists()
                        }
                        saveTrashMetadataLocked()
                    }
                }
                throw ce
            } catch (e: Exception) {
                Log.e(TAG, "emptyTrash failed", e)
                FileOperationOutcome(
                    success = false,
                    errorReason = FileOperationErrorReason.IO_ERROR,
                    errorMessage = "휴지통 비우기 중 오류(${e.message ?: "알 수 없음"})가 발생했습니다."
                )
            }
        }
    }

    suspend fun emptyTrash() {
        emptyTrashWithOutcome()
    }

    suspend fun restoreFromTrashWithOutcome(
        recording: RecordingFile,
        onFallbackCopyStarted: ((totalBytes: Long) -> Unit)? = null,
        onBytesProgress: ((copiedBytes: Long, totalBytes: Long) -> Unit)? = null
    ): FileOperationOutcome = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            withFilePathGuard(recording.filePath) {
                val trashFile = File(recording.filePath)
                if (!trashFile.exists()) {
                    Log.w(TAG, "Trash file not found: ${recording.filePath}")
                    return@withFilePathGuard FileOperationOutcome(
                        success = false,
                        errorReason = FileOperationErrorReason.SOURCE_MISSING,
                        errorMessage = "휴지통에서 파일을 찾을 수 없습니다: ${recording.fileName}"
                    )
                }

                val recordingsDir = getRecordingsDirectory()
                when (
                    val stage = stageMoveOrCopyFileSafely(
                        sourceFile = trashFile,
                        targetDir = recordingsDir,
                        onFallbackCopyStarted = onFallbackCopyStarted,
                        onBytesProgress = onBytesProgress
                    )
                ) {
                    is MoveOrCopyStageResult.Failed -> {
                        FileOperationOutcome(
                            success = false,
                            errorReason = stage.reason,
                            errorMessage = stage.message
                        )
                    }
                    is MoveOrCopyStageResult.Ready -> {
                        val targetFile = stage.targetFile
                        val restoredRecording = recording.copy(
                            id = targetFile.nameWithoutExtension,
                            fileName = targetFile.name,
                            filePath = targetFile.absolutePath,
                            fileSize = targetFile.length(),
                            dateCreated = targetFile.lastModified()
                        )

                        var prevMain: List<RecordingFile> = emptyList()
                        var prevTrash: List<RecordingFile> = emptyList()
                        val metadataSaved = synchronized(metadataLock) {
                            prevMain = _recordingsFlow.value
                            prevTrash = _trashFlow.value

                            val newTrashList = prevTrash.toMutableList()
                            newTrashList.removeAll { it.filePath == recording.filePath || it.id == recording.id }
                            _trashFlow.value = newTrashList

                            val mainList = prevMain.toMutableList()
                            mainList.removeAll { it.id == restoredRecording.id || it.filePath == restoredRecording.filePath }
                            mainList.add(0, restoredRecording)
                            _recordingsFlow.value = mainList.sortedByDescending { it.dateCreated }

                            saveTrashMetadataLocked() && saveMetadataLocked()
                        }

                        if (!metadataSaved) {
                            synchronized(metadataLock) {
                                _recordingsFlow.value = prevMain
                                _trashFlow.value = prevTrash
                            }
                            if (stage.usedFastMove) {
                                tryFastSameFsMove(targetFile, trashFile)
                            } else {
                                try { targetFile.delete() } catch (_: Exception) {}
                            }
                            return@withFilePathGuard FileOperationOutcome(
                                success = false,
                                errorReason = FileOperationErrorReason.METADATA_ERROR,
                                errorMessage = "복원 메타데이터 저장에 실패했습니다. 휴지통 원본은 보존되었습니다."
                            )
                        }

                        if (!stage.usedFastMove) {
                            deleteSourceSafely(trashFile)
                        }

                        FileOperationOutcome(
                            success = true,
                            usedFastMove = stage.usedFastMove,
                            bytesProcessed = stage.bytesProcessed
                        )
                    }
                }
            }
        }
    }

    suspend fun restoreFromTrash(recording: RecordingFile) {
        restoreFromTrashWithOutcome(recording)
    }

    // ─────────────────────────────────────────────
    //  이름/카테고리 변경
    // ─────────────────────────────────────────────
    suspend fun renameRecording(recording: RecordingFile, newName: String): Boolean =
        withContext(Dispatchers.IO) {
            ActiveFileOperationTracker.withFileOperation {
                try {
                    val safeName = newName.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    if (safeName.isBlank()) return@withFileOperation false

                    val oldFile = File(recording.filePath)
                    if (!oldFile.exists()) return@withFileOperation false

                    val extension = oldFile.extension
                    val newFile = File(oldFile.parent, "$safeName.$extension")
                    if (newFile.absolutePath == oldFile.absolutePath) return@withFileOperation true
                    if (newFile.exists()) return@withFileOperation false

                    val renamed = oldFile.renameTo(newFile)
                    if (renamed) {
                        val updatedRecording = recording.copy(
                            id = safeName,
                            fileName = newFile.name,
                            filePath = newFile.absolutePath
                        )

                        synchronized(metadataLock) {
                            val current = _recordingsFlow.value.toMutableList()
                            val index = current.indexOfFirst { it.filePath == recording.filePath }
                            if (index != -1) {
                                current[index] = updatedRecording
                                _recordingsFlow.value = current.sortedByDescending { it.dateCreated }
                                saveMetadataLocked()
                            }
                        }
                    }
                    renamed
                } catch (e: Exception) {
                    e.printStackTrace()
                    false
                }
            }
        }

    suspend fun updateRecordingCategory(recordingId: String, newCategory: String) =
        withContext(Dispatchers.IO) {
            try {
                synchronized(metadataLock) {
                    val updatedList = _recordingsFlow.value.map { recording ->
                        if (recording.id == recordingId) {
                            recording.copy(category = newCategory)
                        } else {
                            recording
                        }
                    }
                    _recordingsFlow.value = updatedList
                    saveMetadataLocked()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

    suspend fun updateCategoryName(oldCategoryName: String, newName: String) =
        withContext(Dispatchers.IO) {
            try {
                synchronized(metadataLock) {
                    val updatedList = _recordingsFlow.value.map { recording ->
                        if (recording.category == oldCategoryName) {
                            recording.copy(category = newName)
                        } else {
                            recording
                        }
                    }
                    _recordingsFlow.value = updatedList
                    saveMetadataLocked()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

    fun generateFileName(): String {
        val dateFormat = SimpleDateFormat("yyMMdd_HHmmss", Locale.getDefault())
        return "음성 ${dateFormat.format(Date())}"
    }

    // ─────────────────────────────────────────────
    //  메타데이터 (JSON)
    // ─────────────────────────────────────────────
    private fun loadMetadata() {
        synchronized(metadataLock) {
            try {
                if (metadataFile.exists()) {
                    val json = metadataFile.readText()
                    if (json.isNotBlank()) {
                        val type = object : TypeToken<List<RecordingFile>>() {}.type
                        val recordings: List<RecordingFile> = gson.fromJson(json, type)
                        _recordingsFlow.value = recordings
                            .distinctBy { it.id }
                            .sortedByDescending { it.dateCreated }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun saveMetadataLocked(): Boolean {
        val tmpFile = File(appContext.filesDir, "recordings_metadata.json.tmp")
        return try {
            val json = gson.toJson(_recordingsFlow.value)
            tmpFile.writeText(json)
            if (!tmpFile.renameTo(metadataFile)) {
                metadataFile.writeText(json)
                tmpFile.delete()
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            try {
                tmpFile.delete()
            } catch (_: Exception) {}
            false
        }
    }

    private fun loadTrashMetadata() {
        synchronized(metadataLock) {
            try {
                if (trashMetadataFile.exists()) {
                    val json = trashMetadataFile.readText()
                    if (json.isNotBlank()) {
                        val type = object : TypeToken<List<RecordingFile>>() {}.type
                        val recordings: List<RecordingFile> = gson.fromJson(json, type)
                        _trashFlow.value = recordings.filter { File(it.filePath).exists() }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun saveTrashMetadataLocked(): Boolean {
        val tmpFile = File(appContext.filesDir, "trash_metadata.json.tmp")
        return try {
            val json = gson.toJson(_trashFlow.value)
            tmpFile.writeText(json)
            if (!tmpFile.renameTo(trashMetadataFile)) {
                trashMetadataFile.writeText(json)
                tmpFile.delete()
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            try {
                tmpFile.delete()
            } catch (_: Exception) {}
            false
        }
    }
}
