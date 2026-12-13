package com.krdondon.read.service

import android.os.PowerManager
import android.os.SystemClock
import com.krdondon.read.util.TtsLogManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 장시간 TTS 백그라운드 재생을 위한 PARTIAL_WAKE_LOCK 수명 관리 클래스.
 *
 * - setReferenceCounted(false)를 적용하여 중복 획득으로 인한 참조 카운트 누적,
 *   단일 release() 호출 시 해제 누락, 이전 타임아웃 콜백에 의한 예기치 않은 해제를 방지합니다.
 * - 무한정 acquire() 대신 유한 타임아웃(기본 2시간)을 사용하며, 만료 전(기본 1시간 주기)에
 *   실제 재생 상태를 검사하여 안전하게 유지 시간을 갱신하거나 필요 시 재획득합니다.
 * - 단일 갱신 코루틴 Job만 유지하여 중복 검사 Job 생성을 방지합니다.
 */
class TtsWakeLockManager(
    private val wakeLock: PowerManager.WakeLock?,
    private val scope: CoroutineScope,
    private val isPlaybackActive: () -> Boolean,
    private val timeoutMs: Long = DEFAULT_WAKE_LOCK_TIMEOUT_MS,
    private val renewalIntervalMs: Long = DEFAULT_RENEWAL_INTERVAL_MS,
    private val elapsedRealtimeMs: () -> Long = { SystemClock.elapsedRealtime() }
) {
    companion object {
        const val DEFAULT_WAKE_LOCK_TIMEOUT_MS = 2 * 60 * 60 * 1000L // 2시간
        const val DEFAULT_RENEWAL_INTERVAL_MS = 60 * 60 * 1000L    // 1시간
    }

    private var renewalJob: Job? = null
    private var acquiredAtMs: Long = 0L
    private var lastRenewedAtMs: Long = 0L
    private var renewalCount: Int = 0

    init {
        require(timeoutMs > 0L) { "timeoutMs must be positive" }
        require(renewalIntervalMs in 1L until timeoutMs) {
            "renewalIntervalMs ($renewalIntervalMs) must be in 1 until timeoutMs ($timeoutMs)"
        }
        try {
            wakeLock?.setReferenceCounted(false)
        } catch (e: Exception) {
            TtsLogManager.logError("WAKELOCK", "event='WAKELOCK_ERROR', operation='SET_REFERENCE_COUNTED'", e)
        }
    }

    fun isHeld(): Boolean {
        return try {
            wakeLock?.isHeld == true
        } catch (e: Exception) {
            TtsLogManager.logError("WAKELOCK", "event='WAKELOCK_ERROR', operation='IS_HELD'", e)
            false
        }
    }

    fun hasActiveRenewalJob(): Boolean = renewalJob?.isActive == true

    fun acquireForPlayback(reason: String) {
        val lock = wakeLock
        if (lock == null) {
            TtsLogManager.logError("WAKELOCK", "event='WAKELOCK_ERROR', operation='ACQUIRE_NULL', reason='$reason'")
            return
        }

        try {
            val currentlyHeld = isHeld()
            if (!currentlyHeld) {
                lock.acquire(timeoutMs)
                val now = elapsedRealtimeMs()
                acquiredAtMs = now
                lastRenewedAtMs = now
                renewalCount = 0
                TtsLogManager.log(
                    "WAKELOCK",
                    "event='ACQUIRED', reason='$reason', timeoutMs=$timeoutMs, renewalIntervalMs=$renewalIntervalMs"
                )
            } else if (renewalJob?.isActive != true) {
                lock.acquire(timeoutMs)
                val now = elapsedRealtimeMs()
                if (acquiredAtMs == 0L) {
                    acquiredAtMs = now
                }
                lastRenewedAtMs = now
                renewalCount++
                val heldDurationMs = (now - acquiredAtMs).coerceAtLeast(0L)
                TtsLogManager.log(
                    "WAKELOCK",
                    "event='RENEWED', reason='$reason', renewalCount=$renewalCount, heldDurationMs=$heldDurationMs, timeoutMs=$timeoutMs"
                )
            }
            ensureRenewalJobRunning()
        } catch (e: Exception) {
            TtsLogManager.logError("WAKELOCK", "event='WAKELOCK_ERROR', operation='ACQUIRE', reason='$reason'", e)
        }
    }

    fun release(reason: String) {
        renewalJob?.cancel()
        renewalJob = null

        val lock = wakeLock ?: return
        try {
            if (isHeld()) {
                val heldDurationMs = if (acquiredAtMs > 0L) {
                    (elapsedRealtimeMs() - acquiredAtMs).coerceAtLeast(0L)
                } else {
                    0L
                }
                val totalRenewals = renewalCount
                lock.release()
                acquiredAtMs = 0L
                lastRenewedAtMs = 0L
                renewalCount = 0
                TtsLogManager.log(
                    "WAKELOCK",
                    "event='RELEASED', reason='$reason', totalRenewals=$totalRenewals, heldDurationMs=$heldDurationMs"
                )
            }
        } catch (e: Exception) {
            TtsLogManager.logError("WAKELOCK", "event='WAKELOCK_ERROR', operation='RELEASE', reason='$reason'", e)
        }
    }

    private fun ensureRenewalJobRunning() {
        if (renewalJob?.isActive == true) return
        renewalJob = scope.launch {
            while (isActive) {
                delay(renewalIntervalMs)
                if (!isActive) break
                performRenewalCheck()
            }
        }
    }

    internal fun performRenewalCheck() {
        if (!isPlaybackActive()) {
            release("RENEWAL_CHECK_INACTIVE")
            return
        }

        val lock = wakeLock
        if (lock == null) {
            TtsLogManager.logError("WAKELOCK", "event='WAKELOCK_ERROR', operation='RENEW_NULL'")
            return
        }

        try {
            val wasHeld = isHeld()
            lock.acquire(timeoutMs)
            val now = elapsedRealtimeMs()
            if (acquiredAtMs == 0L) {
                acquiredAtMs = now
            }
            lastRenewedAtMs = now
            renewalCount++
            val heldDurationMs = (now - acquiredAtMs).coerceAtLeast(0L)

            if (wasHeld) {
                TtsLogManager.log(
                    "WAKELOCK",
                    "event='RENEWED', renewalCount=$renewalCount, heldDurationMs=$heldDurationMs, timeoutMs=$timeoutMs"
                )
            } else {
                TtsLogManager.log(
                    "WAKELOCK",
                    "event='REACQUIRED', reason='EXPIRED_OR_LOST_WHILE_PLAYING', renewalCount=$renewalCount, heldDurationMs=$heldDurationMs, timeoutMs=$timeoutMs"
                )
            }
        } catch (e: Exception) {
            TtsLogManager.logError("WAKELOCK", "event='WAKELOCK_ERROR', operation='RENEW_OR_REACQUIRE'", e)
        }
    }
}
