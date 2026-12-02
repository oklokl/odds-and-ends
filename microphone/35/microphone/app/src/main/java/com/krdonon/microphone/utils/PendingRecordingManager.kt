package com.krdonon.microphone.utils

import android.content.Context
import android.os.Environment
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.krdonon.microphone.data.model.AudioFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

enum class PendingSessionStatus {
    RECORDING,
    PENDING_SAVE,
    SAVING,
    PARTIAL_FAILED,
    FAILED
}

enum class PartValidationState {
    UNCHECKED,
    VALID,
    CORRUPTED,
    EMPTY,
    MISSING
}

data class PendingPartInfo(
    val partIndex: Int,
    val filePath: String,
    val fileSize: Long = 0L,
    val durationMs: Long = 0L,
    val isSaved: Boolean = false,
    val savedFilePath: String? = null,
    val validationState: PartValidationState = PartValidationState.UNCHECKED,
    val failureReason: String? = null
)

data class PendingRecordingSession(
    val sessionId: String,
    val baseFilePath: String,
    val status: PendingSessionStatus,
    val createdAt: Long,
    val updatedAt: Long,
    val elapsedMillis: Long = 0L,
    val targetFileName: String? = null,
    val category: String = "미지정",
    val targetFormatName: String = AudioFormat.M4A.name,
    val targetBitrateKbps: Int = 128,
    val parts: List<PendingPartInfo> = emptyList(),
    val lastErrorMessage: String? = null,
    val wasInterruptedByCrash: Boolean = false,
    val isLegacyCache: Boolean = false
) {
    val validUnsavedParts: List<PendingPartInfo>
        get() = parts.filter { !it.isSaved && it.validationState == PartValidationState.VALID }

    val corruptedParts: List<PendingPartInfo>
        get() = parts.filter { !it.isSaved && it.validationState == PartValidationState.CORRUPTED }

    val remainingUnsavedParts: List<PendingPartInfo>
        get() = parts.filter { !it.isSaved && File(it.filePath).let { f -> f.exists() && f.length() > 0L } }

    val hasRecoverableAudio: Boolean
        get() = parts.any {
            !it.isSaved && (it.validationState == PartValidationState.VALID ||
                (it.validationState == PartValidationState.UNCHECKED && File(it.filePath).let { f -> f.exists() && f.length() > 0L }))
        }
}

object PendingRecordingManager {

    private const val TAG = "PendingRecordingManager"
    private const val PENDING_DIR_NAME = "pending_recordings"
    private const val METADATA_FILE_NAME = "pending_sessions.json"

    private val lock = Any()
    private val gson = Gson()

    private var loaded = false
    private val sessions = linkedMapOf<String, PendingRecordingSession>()
    private val activeProtectedPaths = mutableSetOf<String>()

    private val _recoverableSessions = MutableStateFlow<List<PendingRecordingSession>>(emptyList())
    val recoverableSessions: StateFlow<List<PendingRecordingSession>> = _recoverableSessions.asStateFlow()

    fun getPendingDirectory(context: Context): File {
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        val pendingDir = File(baseDir, PENDING_DIR_NAME)
        if (!pendingDir.exists()) {
            pendingDir.mkdirs()
        }
        val noMedia = File(pendingDir, ".nomedia")
        if (!noMedia.exists()) {
            try {
                noMedia.createNewFile()
            } catch (_: Exception) {}
        }
        return pendingDir
    }

    fun <T> withProtectionLock(block: () -> T): T = synchronized(lock) { block() }

    fun createNewSessionFile(
        context: Context,
        audioFormat: AudioFormat = AudioFormat.M4A
    ): Pair<PendingRecordingSession, File> {
        synchronized(lock) {
            ensureLoadedLocked(context)
            val pendingDir = getPendingDirectory(context)
            val now = System.currentTimeMillis()
            val sessionId = "rec_$now"
            val recExt = if (audioFormat == AudioFormat.WAV) "wav" else "m4a"
            var outputFile = File(pendingDir, "temp_recording_${now}.$recExt")
            var suffix = 1
            while (outputFile.exists() || sessions.values.any { it.baseFilePath == outputFile.absolutePath }) {
                outputFile = File(pendingDir, "temp_recording_${now}_s${suffix}.$recExt")
                suffix++
            }

            val session = PendingRecordingSession(
                sessionId = sessionId,
                baseFilePath = outputFile.absolutePath,
                status = PendingSessionStatus.RECORDING,
                createdAt = now,
                updatedAt = now,
                targetFormatName = audioFormat.name,
                parts = listOf(
                    PendingPartInfo(
                        partIndex = 1,
                        filePath = outputFile.absolutePath
                    )
                )
            )
            sessions[sessionId] = session
            activeProtectedPaths.add(outputFile.absolutePath)
            saveSessionsLocked(context)
            return session to outputFile
        }
    }

    fun ensureSessionForFile(
        context: Context,
        baseFile: File,
        status: PendingSessionStatus = PendingSessionStatus.RECORDING
    ): PendingRecordingSession {
        synchronized(lock) {
            ensureLoadedLocked(context)
            val existing = findSessionByFileLocked(baseFile)
            if (existing != null) {
                activeProtectedPaths.add(baseFile.absolutePath)
                return existing
            }
            val now = System.currentTimeMillis()
            val sessionId = "rec_${now}_${baseFile.nameWithoutExtension}"
            val discovered = discoverPartFilesForBase(baseFile).map { (idx, file) ->
                activeProtectedPaths.add(file.absolutePath)
                PendingPartInfo(
                    partIndex = idx,
                    filePath = file.absolutePath,
                    fileSize = if (file.exists()) file.length() else 0L
                )
            }.ifEmpty {
                activeProtectedPaths.add(baseFile.absolutePath)
                listOf(PendingPartInfo(partIndex = 1, filePath = baseFile.absolutePath))
            }

            val session = PendingRecordingSession(
                sessionId = sessionId,
                baseFilePath = baseFile.absolutePath,
                status = status,
                createdAt = now,
                updatedAt = now,
                parts = discovered,
                isLegacyCache = isInsideDir(baseFile, context.cacheDir)
            )
            sessions[sessionId] = session
            saveSessionsLocked(context)
            return session
        }
    }

    fun registerPartFile(context: Context, sessionId: String, partIndex: Int, file: File) {
        synchronized(lock) {
            ensureLoadedLocked(context)
            activeProtectedPaths.add(file.absolutePath)
            val session = sessions[sessionId] ?: return
            val updatedParts = session.parts.toMutableList()
            val existingIdx = updatedParts.indexOfFirst { it.partIndex == partIndex || it.filePath == file.absolutePath }
            val partInfo = PendingPartInfo(
                partIndex = partIndex,
                filePath = file.absolutePath,
                fileSize = if (file.exists()) file.length() else 0L
            )
            if (existingIdx >= 0) {
                updatedParts[existingIdx] = partInfo
            } else {
                updatedParts.add(partInfo)
            }
            sessions[sessionId] = session.copy(
                updatedAt = System.currentTimeMillis(),
                parts = updatedParts.sortedBy { it.partIndex }
            )
            saveSessionsLocked(context)
        }
    }

    fun markPartUnusedDeleted(context: Context, sessionId: String, file: File) {
        synchronized(lock) {
            ensureLoadedLocked(context)
            activeProtectedPaths.remove(file.absolutePath)
            val session = sessions[sessionId] ?: return
            val filtered = session.parts.filterNot { it.filePath == file.absolutePath }
            sessions[sessionId] = session.copy(
                updatedAt = System.currentTimeMillis(),
                parts = filtered
            )
            saveSessionsLocked(context)
        }
    }

    fun markRecordingStopped(
        context: Context,
        sessionId: String,
        elapsedMillis: Long,
        recordedFilesOverride: List<File> = emptyList(),
        errorMessage: String? = null
    ): PendingRecordingSession? {
        synchronized(lock) {
            ensureLoadedLocked(context)
            val session = sessions[sessionId] ?: return null
            val baseFile = File(session.baseFilePath)
            val discoveredMap = linkedMapOf<Int, File>()
            discoverPartFilesForBase(baseFile).forEach { (idx, file) ->
                discoveredMap[idx] = file
            }
            session.parts.forEach { part ->
                val f = File(part.filePath)
                if (f.exists()) {
                    discoveredMap.putIfAbsent(part.partIndex, f)
                }
            }
            recordedFilesOverride.forEachIndexed { idx, file ->
                if (file.exists() && !discoveredMap.values.any { it.absolutePath == file.absolutePath }) {
                    val partNum = extractPartIndex(baseFile, file) ?: (idx + 1)
                    discoveredMap[partNum] = file
                }
            }

            val finalParts = mutableListOf<PendingPartInfo>()
            for ((idx, file) in discoveredMap.entries.sortedBy { it.key }) {
                if (file.exists() && file.length() > 0L) {
                    activeProtectedPaths.add(file.absolutePath)
                    finalParts.add(
                        PendingPartInfo(
                            partIndex = idx,
                            filePath = file.absolutePath,
                            fileSize = file.length(),
                            validationState = PartValidationState.UNCHECKED
                        )
                    )
                } else {
                    // 0바이트 미사용 빈 분할 파일만 안전하게 제거
                    if (file.exists() && file.length() == 0L) {
                        file.delete()
                    }
                    activeProtectedPaths.remove(file.absolutePath)
                }
            }

            if (finalParts.isEmpty()) {
                sessions.remove(sessionId)
                saveSessionsLocked(context)
                refreshRecoverableFlowLocked(activeRecordingId = null, activeSavingId = null)
                return null
            }

            val updated = session.copy(
                status = PendingSessionStatus.PENDING_SAVE,
                updatedAt = System.currentTimeMillis(),
                elapsedMillis = elapsedMillis,
                parts = finalParts,
                lastErrorMessage = errorMessage
            )
            sessions[sessionId] = updated
            saveSessionsLocked(context)
            refreshRecoverableFlowLocked(activeRecordingId = null, activeSavingId = null)
            return updated
        }
    }

    fun getSession(context: Context, sessionId: String): PendingRecordingSession? {
        synchronized(lock) {
            ensureLoadedLocked(context)
            return sessions[sessionId]
        }
    }

    fun findSessionByFile(context: Context, file: File): PendingRecordingSession? {
        synchronized(lock) {
            ensureLoadedLocked(context)
            return findSessionByFileLocked(file)
        }
    }

    fun updateSessionSavingStarted(
        context: Context,
        sessionId: String,
        targetFileName: String,
        category: String,
        targetFormat: AudioFormat,
        targetBitrateKbps: Int
    ): PendingRecordingSession? {
        synchronized(lock) {
            ensureLoadedLocked(context)
            val session = sessions[sessionId] ?: return null
            val updated = session.copy(
                status = PendingSessionStatus.SAVING,
                updatedAt = System.currentTimeMillis(),
                targetFileName = targetFileName,
                category = category,
                targetFormatName = targetFormat.name,
                targetBitrateKbps = targetBitrateKbps,
                lastErrorMessage = null
            )
            updated.parts.forEach { activeProtectedPaths.add(it.filePath) }
            sessions[sessionId] = updated
            saveSessionsLocked(context)
            return updated
        }
    }

    fun markPartSaved(
        context: Context,
        sessionId: String,
        partIndex: Int,
        savedFilePath: String
    ) {
        synchronized(lock) {
            ensureLoadedLocked(context)
            val session = sessions[sessionId] ?: return
            val updatedParts = session.parts.map { part ->
                if (part.partIndex == partIndex) {
                    activeProtectedPaths.remove(part.filePath)
                    part.copy(
                        isSaved = true,
                        savedFilePath = savedFilePath,
                        failureReason = null
                    )
                } else {
                    part
                }
            }
            sessions[sessionId] = session.copy(
                updatedAt = System.currentTimeMillis(),
                parts = updatedParts
            )
            saveSessionsLocked(context)
        }
    }

    fun markPartFailed(
        context: Context,
        sessionId: String,
        partIndex: Int,
        reason: String
    ) {
        synchronized(lock) {
            ensureLoadedLocked(context)
            val session = sessions[sessionId] ?: return
            val updatedParts = session.parts.map { part ->
                if (part.partIndex == partIndex) {
                    activeProtectedPaths.add(part.filePath)
                    part.copy(
                        isSaved = false,
                        failureReason = reason
                    )
                } else {
                    part
                }
            }
            sessions[sessionId] = session.copy(
                updatedAt = System.currentTimeMillis(),
                parts = updatedParts
            )
            saveSessionsLocked(context)
        }
    }

    fun completeSessionSave(
        context: Context,
        sessionId: String,
        allSucceeded: Boolean,
        anySucceeded: Boolean,
        errorMessage: String?
    ) {
        synchronized(lock) {
            ensureLoadedLocked(context)
            val session = sessions[sessionId] ?: return
            if (allSucceeded) {
                session.parts.forEach { activeProtectedPaths.remove(it.filePath) }
                sessions.remove(sessionId)
            } else {
                val newStatus = if (anySucceeded) {
                    PendingSessionStatus.PARTIAL_FAILED
                } else {
                    PendingSessionStatus.FAILED
                }
                val refreshedParts = session.parts.map { part ->
                    if (!part.isSaved) {
                        val f = File(part.filePath)
                        if (f.exists() && f.length() > 0L) {
                            activeProtectedPaths.add(f.absolutePath)
                            part.copy(fileSize = f.length())
                        } else {
                            part
                        }
                    } else {
                        part
                    }
                }
                sessions[sessionId] = session.copy(
                    status = newStatus,
                    updatedAt = System.currentTimeMillis(),
                    parts = refreshedParts,
                    lastErrorMessage = errorMessage
                )
            }
            saveSessionsLocked(context)
            refreshRecoverableFlowLocked(activeRecordingId = null, activeSavingId = null)
        }
    }

    fun discardSession(context: Context, sessionId: String) {
        synchronized(lock) {
            ensureLoadedLocked(context)
            val session = sessions.remove(sessionId)
            if (session != null) {
                session.parts.filter { !it.isSaved }.forEach { part ->
                    val f = File(part.filePath)
                    if (f.exists()) {
                        f.delete()
                    }
                    activeProtectedPaths.remove(part.filePath)
                }
                // 미추적 분할 파일까지 일관 정리
                discoverPartFilesForBase(File(session.baseFilePath)).forEach { (_, f) ->
                    val alreadySaved = session.parts.any { it.isSaved && it.filePath == f.absolutePath }
                    if (!alreadySaved && f.exists()) {
                        f.delete()
                    }
                    activeProtectedPaths.remove(f.absolutePath)
                }
            }
            saveSessionsLocked(context)
            refreshRecoverableFlowLocked(activeRecordingId = null, activeSavingId = null)
        }
    }

    fun isFileProtected(context: Context, file: File): Boolean {
        synchronized(lock) {
            ensureLoadedLocked(context)
            val absPath = file.absolutePath
            if (absPath in activeProtectedPaths) return true

            val pendingDir = getPendingDirectory(context)
            if (isInsideDir(file, pendingDir)) return true

            // 기존 버전(cacheDir) 또는 현재 세션에 속한 미저장 녹음 파일 보호
            if (file.name.startsWith("temp_recording_")) {
                if (file.length() > 0L) return true
                // 0바이트라도 최근에 생성되었거나 세션에 속하면 보호
                val ageMs = System.currentTimeMillis() - file.lastModified()
                if (ageMs < 60_000L) return true
            }

            return sessions.values.any { session ->
                session.baseFilePath == absPath || session.parts.any { it.filePath == absPath }
            }
        }
    }

    fun scanRecoverableSessions(
        context: Context,
        activeRecordingSessionId: String? = null,
        activeSavingSessionId: String? = null
    ): List<PendingRecordingSession> {
        val snapshotToValidate: List<PendingRecordingSession>
        synchronized(lock) {
            ensureLoadedLocked(context)

            // 1) pending_recordings 폴더 및 기존 cacheDir의 미추적 파일 스캔
            val dirsToScan = listOf(getPendingDirectory(context), context.cacheDir)
            for (dir in dirsToScan) {
                val files = dir.listFiles { f ->
                    f.isFile && f.name.startsWith("temp_recording_") &&
                        f.extension.lowercase() in listOf("m4a", "mp3", "wav")
                }?.sortedBy { it.name } ?: continue

                // 베이스 파일 우선 그룹화 (숫자 파트 _2, _3 등은 베이스에 병합)
                val baseFiles = files.filter { extractPartSuffixFromStandalone(it) == null }
                val orphanPartFiles = files.filter { extractPartSuffixFromStandalone(it) != null }

                for (baseFile in baseFiles) {
                    if (findSessionByFileLocked(baseFile) == null) {
                        val isActiveFile = sessions.values.any {
                            (it.sessionId == activeRecordingSessionId || it.sessionId == activeSavingSessionId) &&
                                (it.baseFilePath == baseFile.absolutePath || it.parts.any { p -> p.filePath == baseFile.absolutePath })
                        }
                        if (!isActiveFile && baseFile.length() > 0L) {
                            ensureSessionForFile(context, baseFile, PendingSessionStatus.PENDING_SAVE)
                        }
                    }
                }

                // 만약 1번 파트가 이미 저장되어 삭제되고 _2, _3 파트만 남은 경우 복구 세션 생성
                for (partFile in orphanPartFiles) {
                    if (findSessionByFileLocked(partFile) == null && partFile.length() > 0L) {
                        val suffixInfo = extractPartSuffixFromStandalone(partFile)
                        if (suffixInfo != null) {
                            val (baseNameWithoutPart, partIdx) = suffixInfo
                            val siblingBase = File(partFile.parentFile, "$baseNameWithoutPart.${partFile.extension}")
                            val existingBaseSession = findSessionByFileLocked(siblingBase)
                            if (existingBaseSession != null) {
                                registerPartFile(context, existingBaseSession.sessionId, partIdx, partFile)
                            } else {
                                val now = partFile.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                                val sid = "rec_orphan_${now}_${partFile.nameWithoutExtension}"
                                val newSession = PendingRecordingSession(
                                    sessionId = sid,
                                    baseFilePath = siblingBase.absolutePath,
                                    status = PendingSessionStatus.PENDING_SAVE,
                                    createdAt = now,
                                    updatedAt = System.currentTimeMillis(),
                                    parts = listOf(
                                        PendingPartInfo(
                                            partIndex = partIdx,
                                            filePath = partFile.absolutePath,
                                            fileSize = partFile.length()
                                        )
                                    ),
                                    wasInterruptedByCrash = true,
                                    isLegacyCache = isInsideDir(partFile, context.cacheDir)
                                )
                                sessions[sid] = newSession
                                activeProtectedPaths.add(partFile.absolutePath)
                            }
                        }
                    }
                }
            }

            // 2) 비정상 종료로 RECORDING / SAVING 상태로 남아있는 세션 전환
            val toRemove = mutableListOf<String>()
            for ((sid, session) in sessions) {
                if (sid == activeRecordingSessionId || sid == activeSavingSessionId) continue

                val baseFile = File(session.baseFilePath)
                val discovered = discoverPartFilesForBase(baseFile)
                val partMap = linkedMapOf<Int, PendingPartInfo>()
                session.parts.forEach { partMap[it.partIndex] = it }
                discovered.forEach { (idx, f) ->
                    val existing = partMap[idx]
                    if (existing == null && f.exists() && f.length() > 0L) {
                        partMap[idx] = PendingPartInfo(
                            partIndex = idx,
                            filePath = f.absolutePath,
                            fileSize = f.length()
                        )
                    }
                }

                val cleanedParts = partMap.values
                    .sortedBy { it.partIndex }
                    .filter { it.isSaved || File(it.filePath).exists() }

                val hasUnsavedBytes = cleanedParts.any {
                    !it.isSaved && File(it.filePath).let { f -> f.exists() && f.length() > 0L }
                }

                if (!hasUnsavedBytes) {
                    // 0바이트만 남아있으면 빈 파일 정리 후 세션 제거
                    cleanedParts.filter { !it.isSaved }.forEach {
                        val f = File(it.filePath)
                        if (f.exists() && f.length() == 0L) f.delete()
                        activeProtectedPaths.remove(it.filePath)
                    }
                    toRemove.add(sid)
                } else {
                    val crashed = session.status == PendingSessionStatus.RECORDING ||
                        session.status == PendingSessionStatus.SAVING ||
                        session.wasInterruptedByCrash
                    val nextStatus = when {
                        session.parts.any { it.isSaved } -> PendingSessionStatus.PARTIAL_FAILED
                        session.status == PendingSessionStatus.FAILED -> PendingSessionStatus.FAILED
                        else -> PendingSessionStatus.PENDING_SAVE
                    }
                    sessions[sid] = session.copy(
                        status = nextStatus,
                        parts = cleanedParts,
                        wasInterruptedByCrash = crashed
                    )
                }
            }
            toRemove.forEach { sessions.remove(it) }
            saveSessionsLocked(context)

            snapshotToValidate = sessions.values
                .filter { it.sessionId != activeRecordingSessionId && it.sessionId != activeSavingSessionId }
                .toList()
        }

        // 파일 유효성 검사는 lock 밖에서 I/O 수행
        val validatedMap = linkedMapOf<String, PendingRecordingSession>()
        for (session in snapshotToValidate) {
            val validatedParts = session.parts.map { part ->
                if (part.isSaved) {
                    part
                } else {
                    val file = File(part.filePath)
                    when {
                        !file.exists() -> part.copy(
                            fileSize = 0L,
                            validationState = PartValidationState.MISSING
                        )
                        file.length() == 0L -> part.copy(
                            fileSize = 0L,
                            validationState = PartValidationState.EMPTY
                        )
                        else -> {
                            if (file.extension.equals("wav", ignoreCase = true)) {
                                AudioValidationHelper.repairInterruptedWavHeaderIfNeeded(file)
                            }
                            val result = AudioValidationHelper.validateAudioFile(file)
                            if (result.isValid) {
                                part.copy(
                                    fileSize = file.length(),
                                    durationMs = result.durationMs,
                                    validationState = PartValidationState.VALID
                                )
                            } else {
                                part.copy(
                                    fileSize = file.length(),
                                    durationMs = result.durationMs,
                                    validationState = PartValidationState.CORRUPTED,
                                    failureReason = result.errorMessage ?: "손상된 오디오 파일"
                                )
                            }
                        }
                    }
                }
            }
            validatedMap[session.sessionId] = session.copy(parts = validatedParts)
        }

        synchronized(lock) {
            for ((sid, validated) in validatedMap) {
                val current = sessions[sid] ?: continue
                if (sid == activeRecordingSessionId || sid == activeSavingSessionId) continue
                // 저장 도중 상태가 바뀌지 않았으면 검증 결과 반영
                if (current.updatedAt == validated.updatedAt) {
                    sessions[sid] = validated
                }
            }
            saveSessionsLocked(context)
            return refreshRecoverableFlowLocked(activeRecordingSessionId, activeSavingSessionId)
        }
    }

    fun discoverPartFilesForBase(baseFile: File): List<Pair<Int, File>> {
        val parent = baseFile.parentFile ?: return if (baseFile.exists()) listOf(1 to baseFile) else emptyList()
        val ext = baseFile.extension
        val baseName = baseFile.nameWithoutExtension
        val prefix = "${baseName}_"

        val result = mutableListOf<Pair<Int, File>>()
        if (baseFile.exists()) {
            result.add(1 to baseFile)
        }

        val extras = parent.listFiles { f ->
            f.isFile &&
                f.extension.equals(ext, ignoreCase = true) &&
                f.nameWithoutExtension.startsWith(prefix) &&
                f.nameWithoutExtension.removePrefix(prefix).toIntOrNull()?.let { it >= 2 } == true
        }?.mapNotNull { f ->
            val partNum = f.nameWithoutExtension.removePrefix(prefix).toIntOrNull()
            if (partNum != null && partNum >= 2) partNum to f else null
        }?.sortedBy { it.first } ?: emptyList()

        result.addAll(extras)
        return result.sortedBy { it.first }
    }

    private fun extractPartIndex(baseFile: File, partFile: File): Int? {
        if (partFile.absolutePath == baseFile.absolutePath) return 1
        val prefix = "${baseFile.nameWithoutExtension}_"
        if (!partFile.nameWithoutExtension.startsWith(prefix)) return null
        return partFile.nameWithoutExtension.removePrefix(prefix).toIntOrNull()
    }

    private fun extractPartSuffixFromStandalone(file: File): Pair<String, Int>? {
        val name = file.nameWithoutExtension
        val lastUnderscore = name.lastIndexOf('_')
        if (lastUnderscore <= 0 || lastUnderscore >= name.length - 1) return null
        val suffix = name.substring(lastUnderscore + 1)
        val partNum = suffix.toIntOrNull() ?: return null
        if (partNum < 2 || partNum > 999) return null
        val base = name.substring(0, lastUnderscore)
        // temp_recording_<timestamp> 자체가 숫자이므로 base가 "temp_recording_<timestamp>" 형태인지 확인
        if (!base.startsWith("temp_recording_")) return null
        return base to partNum
    }

    private fun findSessionByFileLocked(file: File): PendingRecordingSession? {
        val absPath = file.absolutePath
        return sessions.values.firstOrNull { session ->
            session.baseFilePath == absPath || session.parts.any { it.filePath == absPath }
        }
    }

    private fun refreshRecoverableFlowLocked(
        activeRecordingId: String?,
        activeSavingId: String?
    ): List<PendingRecordingSession> {
        val list = sessions.values
            .filter {
                it.sessionId != activeRecordingId &&
                    it.sessionId != activeSavingId &&
                    it.status != PendingSessionStatus.RECORDING &&
                    it.parts.any { p -> !p.isSaved && File(p.filePath).let { f -> f.exists() && f.length() > 0L } }
            }
            .sortedByDescending { it.createdAt }
        _recoverableSessions.value = list
        return list
    }

    private fun ensureLoadedLocked(context: Context) {
        if (loaded) return
        loaded = true
        val metadataFile = File(context.filesDir, METADATA_FILE_NAME)
        try {
            if (metadataFile.exists()) {
                val json = metadataFile.readText()
                if (json.isNotBlank()) {
                    val type = object : TypeToken<List<PendingRecordingSession>>() {}.type
                    val parsed: List<PendingRecordingSession>? = gson.fromJson(json, type)
                    parsed?.forEach { session ->
                        sessions[session.sessionId] = session
                        session.parts.filter { !it.isSaved }.forEach { part ->
                            activeProtectedPaths.add(part.filePath)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load pending_sessions.json", e)
        }
    }

    private fun saveSessionsLocked(context: Context) {
        val metadataFile = File(context.filesDir, METADATA_FILE_NAME)
        val tmpFile = File(context.filesDir, "$METADATA_FILE_NAME.tmp")
        try {
            val json = gson.toJson(sessions.values.toList())
            tmpFile.writeText(json)
            if (!tmpFile.renameTo(metadataFile)) {
                metadataFile.writeText(json)
                tmpFile.delete()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save pending_sessions.json", e)
            try {
                tmpFile.delete()
            } catch (_: Exception) {}
        }
    }

    private fun isInsideDir(file: File, dir: File): Boolean {
        return try {
            val fileCanonical = file.canonicalPath
            val dirCanonical = dir.canonicalPath
            fileCanonical == dirCanonical || fileCanonical.startsWith(dirCanonical + File.separator)
        } catch (_: Exception) {
            file.parentFile?.absolutePath == dir.absolutePath
        }
    }
}
