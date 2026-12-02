package com.krdonon.microphone.utils

import com.krdonon.microphone.service.FileOperationManager
import com.krdonon.microphone.service.PlaybackStateManager
import com.krdonon.microphone.service.RecordingSaveManager
import com.krdonon.microphone.service.RecordingStateManager
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tracks active recording, playback, saving/conversion, copy, move, and batch file operations
 * so cache cleanup is safely deferred whenever any protected workflow is running.
 */
object ActiveFileOperationTracker {

    private val activeFileOperations = AtomicInteger(0)

    fun beginFileOperation() {
        activeFileOperations.incrementAndGet()
        AutoCacheCleanupManager.onOperationStateChanged()
    }

    fun endFileOperation() {
        val current = activeFileOperations.decrementAndGet()
        if (current < 0) {
            activeFileOperations.set(0)
        }
        AutoCacheCleanupManager.onOperationStateChanged()
    }

    inline fun <T> withFileOperation(block: () -> T): T {
        beginFileOperation()
        return try {
            block()
        } finally {
            endFileOperation()
        }
    }

    fun hasActiveFileOperations(): Boolean = activeFileOperations.get() > 0

    fun isAnyProtectedWorkActive(): Boolean {
        return RecordingStateManager.isRecording.value ||
            RecordingStateManager.isPaused.value ||
            RecordingStateManager.isFinalizing.value ||
            PlaybackStateManager.isPlaying.value ||
            PlaybackStateManager.currentRecording.value != null ||
            RecordingSaveManager.isSaving.value ||
            FileOperationManager.isOperating.value ||
            hasActiveFileOperations()
    }
}
