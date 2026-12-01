package com.krdonon.microphone.service

/**
 * MediaRecorder 및 AudioRecord가 활성 녹음 중 시스템 오디오 WakeLock(AudioIn / MmapCapture)을
 * 자체적으로 유지하는 전제 하에, 시스템 오디오 WakeLock이 아직 잡히지 않았거나 막 해제되는
 * 짧은 전환 구간(시작, 재개, 종료/오류/저장공간·배터리 보호 마무리)에서만 제한된 타임아웃의
 * PARTIAL_WAKE_LOCK을 안전하게 획득·해제하는 컨트롤러.
 *
 * - 유휴/일시정지/정상 녹음 유지 구간에서는 중복 앱 WakeLock을 유지하지 않는다.
 * - 모든 획득은 유한 타임아웃(timeoutMs)을 강제하며 try-finally로 즉시 해제한다.
 * - Android Vitals Excessive / Stuck Partial Wake Lock 기준을 준수한다.
 */
class RecordingWakeLockController(
    private val defaultTimeoutMs: Long = STARTUP_WAKE_LOCK_TIMEOUT_MS,
    private val onError: ((message: String, error: Throwable) -> Unit)? = null,
    private val wakeLockAdapter: WakeLockAdapter
) {
    interface WakeLockAdapter {
        fun isHeld(): Boolean
        fun acquire(timeoutMs: Long)
        fun release()
    }

    private val lock = Any()

    init {
        require(defaultTimeoutMs > 0L) { "defaultTimeoutMs must be > 0" }
    }

    fun acquire(timeoutMs: Long = defaultTimeoutMs): Boolean {
        require(timeoutMs > 0L) { "timeoutMs must be > 0" }
        synchronized(lock) {
            return try {
                wakeLockAdapter.acquire(timeoutMs)
                true
            } catch (t: Throwable) {
                onError?.invoke("Failed to acquire WakeLock", t)
                false
            }
        }
    }

    fun release() {
        synchronized(lock) {
            try {
                wakeLockAdapter.release()
            } catch (t: Throwable) {
                onError?.invoke("Failed to release WakeLock", t)
            }
        }
    }

    fun isHeld(): Boolean {
        synchronized(lock) {
            return try {
                wakeLockAdapter.isHeld()
            } catch (t: Throwable) {
                onError?.invoke("Failed to check WakeLock state", t)
                false
            }
        }
    }

    inline fun <T> withWakeLock(timeoutMs: Long = DEFAULT_TRANSITION_TIMEOUT_MS, block: () -> T): T {
        acquire(timeoutMs)
        return try {
            block()
        } finally {
            release()
        }
    }

    companion object {
        const val STARTUP_WAKE_LOCK_TIMEOUT_MS = 30_000L
        const val RESUME_WAKE_LOCK_TIMEOUT_MS = 15_000L
        const val FINALIZE_WAKE_LOCK_TIMEOUT_MS = 60_000L
        const val DEFAULT_TRANSITION_TIMEOUT_MS = STARTUP_WAKE_LOCK_TIMEOUT_MS
    }
}
