package com.krdonon.microphone.data.repository

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

    private sealed class SinglePartOutcome {
        data class Success(val recording: RecordingFile) : SinglePartOutcome()
        data class Failure(val reason: SaveFailureReason, val message: String) : SinglePartOutcome()
    }

    init {
        loadMetadata()
        loadTrashMetadata()
    }

    companion object {
        private const val TAG = "RecordingRepository"
        private const val COPY_BUFFER_SIZE = 65_536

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

    fun getTrashDirectory(): File {
        val trashDir = File(appContext.filesDir, "trash")
        if (!trashDir.exists()) {
            trashDir.mkdirs()
        }
        return trashDir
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
        var candidate = File(dir, "$baseName.$extension")
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${baseName}_$counter.$extension")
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

    // ─────────────────────────────────────────────
    //  내보내기: 앱 전용 폴더 → 공개 Music 폴더
    // ─────────────────────────────────────────────
    suspend fun exportRecordingToMusic(recording: RecordingFile): Boolean =
        withContext(Dispatchers.IO) {
            ActiveFileOperationTracker.withFileOperation {
                exportRecordingToMusicInternal(recording)
            }
        }

    private fun exportRecordingToMusicInternal(recording: RecordingFile): Boolean {
        return try {
            val sourceFile = File(recording.filePath)
            if (!sourceFile.exists()) {
                return false
            }

            val fileName = sourceFile.name
            val extension = sourceFile.extension.lowercase(Locale.getDefault())
            val mimeType = when (extension) {
                "m4a" -> "audio/mp4"
                "mp3" -> "audio/mpeg"
                "wav" -> "audio/wav"
                else -> "audio/*"
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                    put(
                        MediaStore.Audio.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_MUSIC + "/krdondon_mic"
                    )
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }

                val resolver = appContext.contentResolver
                val collection = MediaStore.Audio.Media.getContentUri(
                    MediaStore.VOLUME_EXTERNAL_PRIMARY
                )

                val uri = resolver.insert(collection, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        sourceFile.inputStream().use { input ->
                            input.copyTo(out)
                        }
                    }
                    values.clear()
                    values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    true
                } else {
                    false
                }
            } else {
                @Suppress("DEPRECATION")
                val musicDir =
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
                val outDir = File(musicDir, "krdondon_mic")
                if (!outDir.exists()) {
                    outDir.mkdirs()
                }
                val targetFile = File(outDir, fileName)
                sourceFile.copyTo(targetFile, overwrite = true)
                true
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    // ─────────────────────────────────────────────
    //  내보내기: 앱 전용 폴더 → 공개 Download 폴더
    // ─────────────────────────────────────────────
    suspend fun exportRecordingToDownloads(recording: RecordingFile): Boolean =
        withContext(Dispatchers.IO) {
            ActiveFileOperationTracker.withFileOperation {
                exportRecordingToDownloadsInternal(recording)
            }
        }

    private fun exportRecordingToDownloadsInternal(recording: RecordingFile): Boolean {
        return try {
            val sourceFile = File(recording.filePath)
            if (!sourceFile.exists()) {
                return false
            }

            val fileName = sourceFile.name
            val extension = sourceFile.extension.lowercase(Locale.getDefault())
            val mimeType = when (extension) {
                "m4a" -> "audio/mp4"
                "mp3" -> "audio/mpeg"
                "wav" -> "audio/wav"
                else -> "audio/*"
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS
                    )
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }

                val resolver = appContext.contentResolver
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI

                val uri = resolver.insert(collection, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        sourceFile.inputStream().use { input ->
                            input.copyTo(out)
                        }
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    true
                } else {
                    false
                }
            } else {
                @Suppress("DEPRECATION")
                val downloadDir =
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val targetFile = File(downloadDir, fileName)
                sourceFile.copyTo(targetFile, overwrite = true)
                true
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    // ─────────────────────────────────────────────
    //  삭제 / 휴지통 / 복원
    // ─────────────────────────────────────────────
    suspend fun deleteRecording(
        recording: RecordingFile,
        moveToTrash: Boolean = false
    ) = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            deleteRecordingInternal(recording, moveToTrash)
        }
    }

    private fun deleteRecordingInternal(
        recording: RecordingFile,
        moveToTrash: Boolean
    ) {
        try {
            val file = File(recording.filePath)

            if (moveToTrash) {
                if (file.exists()) {
                    val trashDir = getTrashDirectory()
                    val trashFile = File(trashDir, file.name)

                    file.copyTo(trashFile, overwrite = true)
                    val deleted = file.delete()
                    if (!deleted) {
                        try {
                            file.canonicalFile.delete()
                        } catch (_: Exception) {}
                    }

                    val trashRecording = recording.copy(filePath = trashFile.absolutePath)

                    synchronized(metadataLock) {
                        val currentTrash = _trashFlow.value.toMutableList()
                        currentTrash.removeAll { it.id == recording.id || it.filePath == trashFile.absolutePath }
                        currentTrash.add(0, trashRecording)
                        _trashFlow.value = currentTrash
                    }
                }

                synchronized(metadataLock) {
                    val current = _recordingsFlow.value.toMutableList()
                    current.removeAll { it.id == recording.id || it.filePath == recording.filePath }
                    _recordingsFlow.value = current.sortedByDescending { it.dateCreated }

                    saveTrashMetadataLocked()
                    saveMetadataLocked()
                }
            } else {
                if (file.exists()) {
                    val deleted = file.delete()
                    if (!deleted) {
                        try {
                            file.canonicalFile.delete()
                        } catch (_: Exception) {}
                    }
                }

                synchronized(metadataLock) {
                    val current = _recordingsFlow.value.toMutableList()
                    current.removeAll { it.id == recording.id || it.filePath == recording.filePath }
                    _recordingsFlow.value = current.sortedByDescending { it.dateCreated }

                    val currentTrash = _trashFlow.value.toMutableList()
                    currentTrash.removeAll { it.id == recording.id || it.filePath == recording.filePath }
                    _trashFlow.value = currentTrash

                    saveTrashMetadataLocked()
                    saveMetadataLocked()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    suspend fun deleteRecordings(
        recordings: List<RecordingFile>,
        moveToTrash: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            var count = 0
            for (recording in recordings) {
                deleteRecordingInternal(recording, moveToTrash)
                count++
            }
            count
        }
    }

    suspend fun moveRecordingsToCategory(
        recordings: List<RecordingFile>,
        newCategory: String
    ): Int = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            val targetIds = recordings.map { it.id }.toSet()
            var updatedCount = 0
            synchronized(metadataLock) {
                val updatedList = _recordingsFlow.value.map { recording ->
                    if (recording.id in targetIds) {
                        updatedCount++
                        recording.copy(category = newCategory)
                    } else {
                        recording
                    }
                }
                _recordingsFlow.value = updatedList
                saveMetadataLocked()
            }
            updatedCount
        }
    }

    suspend fun exportRecordingsToDownloads(
        recordings: List<RecordingFile>
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            var successCount = 0
            var failCount = 0
            for (recording in recordings) {
                if (exportRecordingToDownloadsInternal(recording)) {
                    successCount++
                } else {
                    failCount++
                }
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
                if (exportRecordingToDownloadsInternal(recording)) {
                    deleteRecordingInternal(recording, moveToTrash = false)
                    successCount++
                } else {
                    failCount++
                }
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
                if (exportRecordingToMusicInternal(recording)) {
                    deleteRecordingInternal(recording, moveToTrash = false)
                    successCount++
                } else {
                    failCount++
                }
            }
            successCount to failCount
        }
    }

    suspend fun emptyTrash() = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            try {
                val trashDir = getTrashDirectory()
                val trashFiles = trashDir.listFiles() ?: emptyArray()
                trashFiles.forEach { it.delete() }

                synchronized(metadataLock) {
                    _trashFlow.value = emptyList()
                    saveTrashMetadataLocked()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    suspend fun restoreFromTrash(recording: RecordingFile) = withContext(Dispatchers.IO) {
        ActiveFileOperationTracker.withFileOperation {
            try {
                val trashFile = File(recording.filePath)
                if (!trashFile.exists()) {
                    Log.w(TAG, "Trash file not found: ${recording.filePath}")
                    return@withFileOperation
                }

                val recordingsDir = getRecordingsDirectory()
                var targetFile = File(recordingsDir, trashFile.name)

                var counter = 1
                while (targetFile.exists()) {
                    val nameWithoutExt = trashFile.nameWithoutExtension
                    val ext = trashFile.extension
                    targetFile = File(recordingsDir, "${nameWithoutExt}_$counter.$ext")
                    counter++
                }

                trashFile.copyTo(targetFile, overwrite = true)
                trashFile.delete()

                val restoredRecording = recording.copy(
                    filePath = targetFile.absolutePath,
                    dateCreated = targetFile.lastModified()
                )

                synchronized(metadataLock) {
                    val newTrashList = _trashFlow.value.toMutableList()
                    newTrashList.removeAll { it.filePath == recording.filePath }
                    _trashFlow.value = newTrashList

                    val mainList = _recordingsFlow.value.toMutableList()
                    mainList.add(0, restoredRecording)
                    _recordingsFlow.value = mainList.sortedByDescending { it.dateCreated }

                    saveTrashMetadataLocked()
                    saveMetadataLocked()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Restore from trash failed", e)
            }
        }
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

    private fun saveTrashMetadataLocked() {
        val tmpFile = File(appContext.filesDir, "trash_metadata.json.tmp")
        try {
            val json = gson.toJson(_trashFlow.value)
            tmpFile.writeText(json)
            if (!tmpFile.renameTo(trashMetadataFile)) {
                trashMetadataFile.writeText(json)
                tmpFile.delete()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            try {
                tmpFile.delete()
            } catch (_: Exception) {}
        }
    }
}
