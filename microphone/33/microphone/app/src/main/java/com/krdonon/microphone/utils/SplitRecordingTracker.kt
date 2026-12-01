package com.krdonon.microphone.utils

import java.io.File

/**
 * Tracks split output files across a single MediaRecorder session:
 * - MAX_FILESIZE_APPROACHING pre-registers the next part file.
 * - NEXT_OUTPUT_FILE_STARTED confirms the switch and advances part index.
 * - Stop/error cleanup deletes ONLY unstarted 0-byte pending files and never deletes recorded files.
 */
class SplitRecordingTracker(
    private val baseFile: File
) {
    private val lock = Any()

    private var currentPartIndex: Int = 1
    private var pendingPartIndex: Int? = null
    private var pendingNextFile: File? = null
    private var splitFailed: Boolean = false

    private val startedParts = linkedMapOf<Int, File>(1 to baseFile)
    private val scheduledParts = linkedMapOf<Int, File>()

    fun currentPartIndex(): Int = synchronized(lock) { currentPartIndex }

    fun hasPendingNextFile(): Boolean = synchronized(lock) { pendingNextFile != null }

    fun isSplitFailed(): Boolean = synchronized(lock) { splitFailed }

    /**
     * Prepares the next part file when MAX_FILESIZE_APPROACHING arrives.
     * Returns null if a next file is already pending.
     */
    fun prepareNextPartFile(): Pair<Int, File>? = synchronized(lock) {
        if (pendingNextFile != null) {
            return null
        }
        val nextIndex = currentPartIndex + 1
        val nextFile = createPartFile(baseFile, nextIndex)
        pendingPartIndex = nextIndex
        pendingNextFile = nextFile
        scheduledParts[nextIndex] = nextFile
        nextIndex to nextFile
    }

    /**
     * Reverts a pending file registration if setNextOutputFile() threw an exception.
     * Deletes the file only if it was never started and is 0 bytes.
     */
    fun onScheduleFailed(file: File): Boolean = synchronized(lock) {
        splitFailed = true
        if (pendingNextFile == file) {
            pendingNextFile = null
            pendingPartIndex = null
        }
        val started = startedParts.values.any { it.absolutePath == file.absolutePath }
        if (!started && file.exists() && file.length() == 0L) {
            scheduledParts.entries.removeAll { it.value.absolutePath == file.absolutePath }
            file.delete()
        } else {
            false
        }
    }

    /**
     * Confirms NEXT_OUTPUT_FILE_STARTED. Advances currentPartIndex and marks the pending file as started.
     */
    fun onNextOutputFileStarted(): Pair<Int, File>? = synchronized(lock) {
        val file = pendingNextFile ?: return null
        val index = pendingPartIndex ?: (currentPartIndex + 1)
        currentPartIndex = index
        startedParts[index] = file
        pendingNextFile = null
        pendingPartIndex = null
        index to file
    }

    fun markSplitFailed() = synchronized(lock) {
        splitFailed = true
    }

    /**
     * Cleans up ONLY unused empty split files (never started and length == 0L).
     * Never deletes any already-started or non-empty file.
     * Returns the list of deleted empty files.
     */
    fun cleanupUnusedEmptyParts(): List<File> = synchronized(lock) {
        val deleted = mutableListOf<File>()
        val startedPaths = startedParts.values.map { it.absolutePath }.toSet()

        val candidates = buildList {
            pendingNextFile?.let { add(it) }
            addAll(scheduledParts.values)
        }.distinctBy { it.absolutePath }

        for (file in candidates) {
            if (file.absolutePath !in startedPaths && file.exists() && file.length() == 0L) {
                if (file.delete()) {
                    deleted.add(file)
                }
            }
        }

        pendingNextFile = null
        pendingPartIndex = null
        deleted
    }

    /**
     * Returns all recorded part files in numeric part order (excluding missing or 0-byte unstarted files).
     */
    fun getRecordedPartFiles(): List<File> = synchronized(lock) {
        val allByIndex = linkedMapOf<Int, File>()
        allByIndex.putAll(startedParts)
        scheduledParts.forEach { (idx, file) ->
            if (file.exists() && file.length() > 0L) {
                allByIndex.putIfAbsent(idx, file)
            }
        }
        allByIndex.entries
            .sortedBy { it.key }
            .map { it.value }
            .filter { it.exists() && it.length() > 0L }
    }

    companion object {
        fun createPartFile(baseFile: File, index: Int): File {
            if (index <= 1) return baseFile
            val parent = baseFile.parentFile
            val nameWithoutExt = baseFile.nameWithoutExtension
            val ext = baseFile.extension
            val newName = if (ext.isNotEmpty()) "${nameWithoutExt}_${index}.$ext" else "${nameWithoutExt}_$index"
            return File(parent, newName)
        }
    }
}
