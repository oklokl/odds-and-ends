package com.krdonon.timer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockPersistReconcilerTest {

    @Test
    fun detectReboot_detectsBootCountChange() {
        assertTrue(
            ClockPersistReconciler.detectReboot(
                savedBootCount = 12,
                currentBootCount = 13,
                savedElapsedAtPersist = 1_000_000L,
                currentElapsed = 2_000_000L,
            )
        )
    }

    @Test
    fun detectReboot_detectsElapsedGoingBackwardsWhenBootCountUnavailable() {
        assertTrue(
            ClockPersistReconciler.detectReboot(
                savedBootCount = -1,
                currentBootCount = -1,
                savedElapsedAtPersist = 1_036_800_000L, // 288h uptime
                currentElapsed = 120_000L,            // 2m uptime after reboot
            )
        )
    }

    @Test
    fun detectReboot_returnsFalseWithinSameBootSession() {
        assertFalse(
            ClockPersistReconciler.detectReboot(
                savedBootCount = 12,
                currentBootCount = 12,
                savedElapsedAtPersist = 1_000_000L,
                currentElapsed = 1_500_000L,
            )
        )
    }

    @Test
    fun isElapsedTimelineStale_detects287HourBugEvenWithoutBootMarker() {
        val nowElapsed = 120_000L // 2 minutes after reboot
        val nowWall = 1_700_000_000_000L
        val fortyMinMs = 40L * 60_000L
        val twentyFourMinMs = 24L * 60_000L
        val preRebootEndElapsed = 1_036_800_000L // ~288h from previous boot
        val endWall = nowWall + twentyFourMinMs

        assertTrue(
            ClockPersistReconciler.isElapsedTimelineStale(
                savedEndElapsed = preRebootEndElapsed,
                savedEndWall = endWall,
                savedTotalDuration = fortyMinMs,
                currentElapsed = nowElapsed,
                currentWall = nowWall,
                rebooted = false,
                hasBootMarker = false,
            )
        )
    }

    @Test
    fun isElapsedTimelineStale_ignoresSmallDriftInSameBootWithMarker() {
        val nowElapsed = 5_000_000L
        val nowWall = 1_700_000_000_000L
        val total = 40L * 60_000L
        val remain = 20L * 60_000L

        assertFalse(
            ClockPersistReconciler.isElapsedTimelineStale(
                savedEndElapsed = nowElapsed + remain,
                savedEndWall = nowWall + remain + 120_000L, // e.g. NTP/user wall-clock shift
                savedTotalDuration = total,
                currentElapsed = nowElapsed,
                currentWall = nowWall,
                rebooted = false,
                hasBootMarker = true,
            )
        )
    }

    @Test
    fun reconcileCountdownEndElapsed_rebasesActiveTimerAndReturnsNullWhenExpired() {
        val nowElapsed = 120_000L
        val nowWall = 1_700_000_000_000L
        val remainingMs = 23L * 60_000L + 33_000L

        val rebased = ClockPersistReconciler.reconcileCountdownEndElapsed(
            endAtWall = nowWall + remainingMs,
            currentElapsed = nowElapsed,
            currentWall = nowWall,
        )
        assertEquals(nowElapsed + remainingMs, rebased)

        val expired = ClockPersistReconciler.reconcileCountdownEndElapsed(
            endAtWall = nowWall - 1_000L,
            currentElapsed = nowElapsed,
            currentWall = nowWall,
        )
        assertNull(expired)
    }

    @Test
    fun reconcileStopwatchBase_handlesElapsedLongerThanCurrentUptime() {
        val nowElapsed = 60_000L // 1 minute since reboot
        val nowWall = 1_700_000_660_000L
        val startWall = 1_700_000_000_000L // started 11 minutes ago before reboot

        val rebasedBase = ClockPersistReconciler.reconcileStopwatchBase(
            startWall = startWall,
            currentElapsed = nowElapsed,
            currentWall = nowWall,
        )
        // Base is -600_000 so (nowElapsed - rebasedBase) == 660_000 (11 minutes)
        assertEquals(-600_000L, rebasedBase)
        assertEquals(660_000L, nowElapsed - rebasedBase!!)

        assertNull(
            ClockPersistReconciler.reconcileStopwatchBase(
                startWall = 0L,
                currentElapsed = nowElapsed,
                currentWall = nowWall,
            )
        )
    }
}
