package com.krdonon.microphone.utils

import android.content.Context
import android.os.Environment
import android.util.Log
import java.io.File

data class CacheCleanResult(
    val deletedFileCount: Int,
    val freedBytes: Long,
    val skippedDueToBusy: Boolean,
    val remainingCacheBytes: Long
)

object CacheCleaner {

    private const val TAG = "CacheCleaner"
    private const val GENERAL_CACHE_DIR_NAME = "general_cache"

    /**
     * 앱이 직접 관리하는 일반 임시 캐시 및 WebView/HTTP 등 명시적으로 지정된 비녹음 캐시 하위 폴더만
     * 삭제 대상으로 허용한다.
     * - cacheDir 루트의 알 수 없는 파일이나 기존 버전 temp_recording_* 파일은 절대 삭제하지 않는다.
     * - filesDir, shared_prefs, databases, datastore, app_webview, pending_recordings,
     *   krdondon_mic, trash 경로는 절대 접근/삭제하지 않는다.
     */
    private val ALLOWLISTED_CACHE_SUBDIR_NAMES = setOf(
        GENERAL_CACHE_DIR_NAME,
        "WebView",
        "org.chromium.android_webview",
        "webview",
        "http_cache",
        "okhttp"
    )

    private val PROTECTED_AUDIO_EXTENSIONS = setOf(
        "m4a", "mp3", "wav", "aac", "pcm", "3gp", "amr", "ogg", "flac", "converting", "copying"
    )

    private val PROTECTED_CONFIG_EXTENSIONS = setOf(
        "preferences_pb", "db", "db-wal", "db-shm", "db-journal", "xml", "json"
    )

    /**
     * 일반 임시 캐시 전용 디렉터리 (보호 대상 녹음 저장 경로와 완전히 분리됨).
     */
    fun getGeneralCacheDir(context: Context): File {
        val dir = File(context.cacheDir, GENERAL_CACHE_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    /**
     * 하위 호환용 진입점:
     * 기존 녹음 임시 파일 자동 삭제 로직은 제거되었으며, 안전한 일반 임시 캐시만 정리한다.
     */
    fun cleanRecordingCache(context: Context) {
        cleanGeneralCache(context)
    }

    /**
     * 현재 삭제 가능한 일반 임시 캐시 용량(바이트)을 계산한다.
     * 실제 삭제 가능한 대상과 동일한 기준으로 합산한다.
     */
    fun getGeneralCacheSizeBytes(context: Context): Long {
        return PendingRecordingManager.withProtectionLock {
            calculateGeneralCacheSizeLocked(context)
        }
    }

    /**
     * 삭제 대상으로 명확하게 지정된 일반 임시 캐시만 안전하게 삭제한다.
     * 녹음/일시정지/재생/변환/저장/복사/이동 작업이 진행 중이면 정리를 보류한다.
     */
    fun cleanGeneralCache(context: Context): CacheCleanResult {
        return PendingRecordingManager.withProtectionLock {
            if (ActiveFileOperationTracker.isAnyProtectedWorkActive()) {
                val remaining = calculateGeneralCacheSizeLocked(context)
                Log.d(TAG, "Deferred general cache cleanup because a protected operation is active")
                return@withProtectionLock CacheCleanResult(
                    deletedFileCount = 0,
                    freedBytes = 0L,
                    skippedDueToBusy = true,
                    remainingCacheBytes = remaining
                )
            }

            val allowlistedDirs = resolveAllowlistedGeneralCacheDirs(context)
            val protectedRoots = resolveProtectedRoots(context)

            var deletedCount = 0
            var freedBytes = 0L

            for (cacheRoot in allowlistedDirs) {
                if (!cacheRoot.exists() || !cacheRoot.isDirectory) continue
                if (isInsideAnyRoot(cacheRoot, protectedRoots)) continue

                val stats = cleanDirectoryBottomUpLocked(
                    context = context,
                    dir = cacheRoot,
                    rootDir = cacheRoot,
                    protectedRoots = protectedRoots
                )
                deletedCount += stats.first
                freedBytes += stats.second
            }

            val remaining = calculateGeneralCacheSizeLocked(context)
            Log.d(
                TAG,
                "General cache cleanup finished: deleted=$deletedCount, freed=${StorageSpaceHelper.formatBytes(freedBytes)}, remaining=${StorageSpaceHelper.formatBytes(remaining)}"
            )

            CacheCleanResult(
                deletedFileCount = deletedCount,
                freedBytes = freedBytes,
                skippedDueToBusy = false,
                remainingCacheBytes = remaining
            )
        }
    }

    private fun calculateGeneralCacheSizeLocked(context: Context): Long {
        val allowlistedDirs = resolveAllowlistedGeneralCacheDirs(context)
        val protectedRoots = resolveProtectedRoots(context)
        var total = 0L
        for (dir in allowlistedDirs) {
            if (!dir.exists() || !dir.isDirectory) continue
            if (isInsideAnyRoot(dir, protectedRoots)) continue
            total += sumDeletableFilesLocked(context, dir, protectedRoots)
        }
        return total
    }

    private fun sumDeletableFilesLocked(
        context: Context,
        dir: File,
        protectedRoots: List<File>
    ): Long {
        val children = dir.listFiles() ?: return 0L
        var sum = 0L
        for (child in children) {
            if (isInsideAnyRoot(child, protectedRoots)) continue
            if (child.isDirectory) {
                sum += sumDeletableFilesLocked(context, child, protectedRoots)
            } else if (child.isFile && isExplicitlyDeletableGeneralCacheFileLocked(context, child, protectedRoots)) {
                sum += child.length().coerceAtLeast(0L)
            }
        }
        return sum
    }

    private fun cleanDirectoryBottomUpLocked(
        context: Context,
        dir: File,
        rootDir: File,
        protectedRoots: List<File>
    ): Pair<Int, Long> {
        val children = dir.listFiles() ?: return 0 to 0L
        var deletedCount = 0
        var freedBytes = 0L

        for (child in children) {
            if (isInsideAnyRoot(child, protectedRoots)) continue
            if (child.isDirectory) {
                val subStats = cleanDirectoryBottomUpLocked(context, child, rootDir, protectedRoots)
                deletedCount += subStats.first
                freedBytes += subStats.second

                // 허용된 일반 캐시 하위 폴더가 완전히 비었을 때만 폴더 정리 (루트 general_cache 자체는 유지 가능)
                if (child.canonicalPathSafe() != rootDir.canonicalPathSafe() &&
                    child.listFiles().isNullOrEmpty()
                ) {
                    child.delete()
                }
            } else if (child.isFile && isExplicitlyDeletableGeneralCacheFileLocked(context, child, protectedRoots)) {
                val size = child.length().coerceAtLeast(0L)
                if (child.delete()) {
                    deletedCount++
                    freedBytes += size
                }
            }
        }
        return deletedCount to freedBytes
    }

    private fun isExplicitlyDeletableGeneralCacheFileLocked(
        context: Context,
        file: File,
        protectedRoots: List<File>
    ): Boolean {
        if (!file.exists() || !file.isFile) return false
        if (isInsideAnyRoot(file, protectedRoots)) return false

        // 보호 대상 녹음 파일, 미저장 파일, 기존 버전 cacheDir 녹음 파일 여부 확인
        if (PendingRecordingManager.isFileProtected(context, file)) return false

        val nameLower = file.name.lowercase()
        if (nameLower.startsWith("temp_recording_")) return false

        val extLower = file.extension.lowercase()
        if (extLower in PROTECTED_AUDIO_EXTENSIONS) return false
        if (extLower in PROTECTED_CONFIG_EXTENSIONS) return false

        return true
    }

    private fun resolveAllowlistedGeneralCacheDirs(context: Context): List<File> {
        val cacheRoots = listOfNotNull(context.cacheDir, context.externalCacheDir)
        val result = mutableListOf<File>()
        for (base in cacheRoots) {
            for (subName in ALLOWLISTED_CACHE_SUBDIR_NAMES) {
                val candidate = File(base, subName)
                if (candidate.exists() && candidate.isDirectory) {
                    result.add(candidate)
                }
            }
        }
        return result.distinctBy { it.canonicalPathSafe() }
    }

    private fun resolveProtectedRoots(context: Context): List<File> {
        val roots = mutableListOf<File>()
        roots.add(context.filesDir)
        roots.add(PendingRecordingManager.getPendingDirectory(context))
        val musicDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
        if (musicDir != null) {
            roots.add(File(musicDir, "krdondon_mic"))
            roots.add(File(musicDir, "pending_recordings"))
            roots.add(File(musicDir, "trash"))
        }
        roots.add(File(context.filesDir, "trash"))
        val dataDir = context.dataDir
        if (dataDir != null) {
            roots.add(File(dataDir, "shared_prefs"))
            roots.add(File(dataDir, "databases"))
            roots.add(File(dataDir, "app_webview"))
            roots.add(File(dataDir, "no_backup"))
        }
        return roots.distinctBy { it.canonicalPathSafe() }
    }

    private fun isInsideAnyRoot(file: File, roots: List<File>): Boolean {
        val targetPath = file.canonicalPathSafe()
        return roots.any { root ->
            val rootPath = root.canonicalPathSafe()
            targetPath == rootPath || targetPath.startsWith(rootPath + File.separator)
        }
    }

    private fun File.canonicalPathSafe(): String {
        return try {
            canonicalPath
        } catch (_: Exception) {
            absolutePath
        }
    }
}
