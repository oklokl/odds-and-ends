package com.krdondon.read.service

import android.content.Context
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.krdondon.read.util.TtsLogManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TtsWakeLockManagerTest {

    private lateinit var context: Context
    private lateinit var powerManager: PowerManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        TtsLogManager.clearAllLogs(context)
    }

    @After
    fun tearDown() {
        ShadowPowerManager.reset()
        TtsLogManager.clearAllLogs(context)
    }

    @Test
    fun `acquire renews across many timeout intervals without expiring and releases cleanly`() = runTest {
        val wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TxtReader:TestWakeLock")
        var active = true
        var fakeClockMs = 1_000L

        val manager = TtsWakeLockManager(
            wakeLock = wakeLock,
            scope = backgroundScope,
            isPlaybackActive = { active },
            timeoutMs = 1_000L,
            renewalIntervalMs = 400L,
            elapsedRealtimeMs = { fakeClockMs }
        )

        manager.acquireForPlayback("TEST_START")
        assertTrue(manager.isHeld())
        assertTrue(manager.hasActiveRenewalJob())

        // Simulate 12 renewal cycles (well beyond initial 1,000ms timeout - equivalent to >24h)
        repeat(12) {
            fakeClockMs += 400L
            advanceTimeBy(400L)
            runCurrent()
            assertTrue("WakeLock should remain held on renewal #$it", manager.isHeld())
            assertTrue(manager.hasActiveRenewalJob())
        }

        val logsAfterRenewals = TtsLogManager.getFullLogText()
        assertTrue(logsAfterRenewals.contains("event='ACQUIRED'"))
        assertTrue(logsAfterRenewals.contains("event='RENEWED'"))
        assertTrue(logsAfterRenewals.contains("renewalCount=12"))

        // Release on user stop
        active = false
        manager.release("USER_STOPPED")
        assertFalse(manager.isHeld())
        assertFalse(manager.hasActiveRenewalJob())

        val logsAfterRelease = TtsLogManager.getFullLogText()
        assertTrue(logsAfterRelease.contains("event='RELEASED', reason='USER_STOPPED'"))
    }

    @Test
    fun `reacquires wakeLock if lock was lost externally while playback is active`() = runTest {
        val wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TxtReader:TestWakeLock")
        var fakeClockMs = 5_000L

        val manager = TtsWakeLockManager(
            wakeLock = wakeLock,
            scope = backgroundScope,
            isPlaybackActive = { true },
            timeoutMs = 1_000L,
            renewalIntervalMs = 400L,
            elapsedRealtimeMs = { fakeClockMs }
        )

        manager.acquireForPlayback("TEST_START")
        assertTrue(manager.isHeld())

        // Simulate external timeout/release before renewal runs
        wakeLock.release()
        assertFalse(manager.isHeld())

        // Renewal tick runs and detects playback is still active -> reacquires
        fakeClockMs += 400L
        advanceTimeBy(400L)
        runCurrent()

        assertTrue(manager.isHeld())
        assertTrue(TtsLogManager.getFullLogText().contains("event='REACQUIRED'"))

        manager.release("TEST_END")
    }

    @Test
    fun `renewal check releases wakeLock when playback is no longer active`() = runTest {
        val wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TxtReader:TestWakeLock")
        var active = true

        val manager = TtsWakeLockManager(
            wakeLock = wakeLock,
            scope = backgroundScope,
            isPlaybackActive = { active },
            timeoutMs = 1_000L,
            renewalIntervalMs = 400L
        )

        manager.acquireForPlayback("TEST_START")
        assertTrue(manager.isHeld())

        active = false
        advanceTimeBy(400L)
        runCurrent()

        assertFalse(manager.isHeld())
        assertFalse(manager.hasActiveRenewalJob())
        assertTrue(TtsLogManager.getFullLogText().contains("reason='RENEWAL_CHECK_INACTIVE'"))
    }

    @Test
    fun `repeated acquire calls do not leak refcount or emit duplicate logs`() = runTest {
        val wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TxtReader:TestWakeLock")
        val manager = TtsWakeLockManager(
            wakeLock = wakeLock,
            scope = backgroundScope,
            isPlaybackActive = { true },
            timeoutMs = 1_000L,
            renewalIntervalMs = 400L
        )

        repeat(5) {
            manager.acquireForPlayback("RAPID_PLAY_$it")
        }
        assertTrue(manager.isHeld())
        assertTrue(manager.hasActiveRenewalJob())

        // Single release must release completely (no reference-count leak)
        manager.release("USER_STOPPED")
        assertFalse(manager.isHeld())
        assertFalse(manager.hasActiveRenewalJob())

        // Releasing again when not held must be a safe no-op
        manager.release("REDUNDANT_RELEASE")
        assertFalse(manager.isHeld())

        val acquireCount = TtsLogManager.getFullLogText()
            .lines()
            .count { it.contains("event='ACQUIRED'") }
        val releaseCount = TtsLogManager.getFullLogText()
            .lines()
            .count { it.contains("event='RELEASED'") }
        assertEquals(1, acquireCount)
        assertEquals(1, releaseCount)
    }

    @Test
    fun `null wakeLock logs error safely without crashing`() = runTest {
        val manager = TtsWakeLockManager(
            wakeLock = null,
            scope = backgroundScope,
            isPlaybackActive = { true },
            timeoutMs = 1_000L,
            renewalIntervalMs = 400L
        )

        manager.acquireForPlayback("NULL_TEST")
        assertFalse(manager.isHeld())
        manager.release("NULL_RELEASE")
        assertTrue(TtsLogManager.getFullLogText().contains("event='WAKELOCK_ERROR'"))
    }
}
