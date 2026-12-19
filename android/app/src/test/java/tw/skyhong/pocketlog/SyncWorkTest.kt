package tw.skyhong.pocketlog

import org.junit.Assert.*
import org.junit.Test
import tw.skyhong.pocketlog.SyncWork.Trigger.*

class SyncWorkTest {
    @Test fun keepTheChargerAndLargeBacklogAlternativesWithoutIdenticalJobs() {
        val limit = UploadPolicy.BACKLOG_BYTES
        for (wifiOnly in listOf(true, false)) {
            // A launch/refresh already armed a general worker. Captures can independently re-arm it.
            assertEquals(emptyList<SyncWork.Trigger>(), SyncWork.captureTriggers(false, wifiOnly, limit + 1, true))
            assertEquals(listOf(GENERAL), SyncWork.captureTriggers(false, wifiOnly, 0, false))
            assertEquals(emptyList<SyncWork.Trigger>(), SyncWork.captureTriggers(true, wifiOnly, 0, true))
            assertEquals(listOf(CHARGER), SyncWork.captureTriggers(true, wifiOnly, limit, true))
            assertEquals(listOf(CHARGER, BACKLOG), SyncWork.captureTriggers(true, wifiOnly, limit + 1, false))
        }
        assertEquals(listOf(CHARGER), SyncWork.captureTriggers(true, true, limit + 1, true))
        assertEquals(listOf(CHARGER, BACKLOG), SyncWork.captureTriggers(true, false, limit + 1, true))
    }

    @Test fun rearmUsesElapsedTimeIncludingDeepSleepAndAllowsFirstCaptureAfterRestart() {
        assertTrue(SyncWork.due(null, 10))
        assertFalse(SyncWork.due(10, 10))
        assertFalse(SyncWork.due(10, 300_009))
        assertTrue(SyncWork.due(10, 300_010))
        assertTrue(SyncWork.due(300_010, 1))
        assertFalse(SyncWork.longBackoff(60_000))
        assertTrue(SyncWork.longBackoff(60_001))
    }

    @Test fun explicitRetrySharesAnExistingLongServerWait() {
        val scheduled = mutableSetOf(DEFERRED)
        scheduled.add(SyncWork.retryTrigger(240_000))
        assertEquals(setOf(DEFERRED), scheduled)
        assertEquals(GENERAL, SyncWork.retryTrigger(60_000))
        assertEquals(GENERAL, SyncWork.retryTrigger(0))
    }

    @Test fun metricsKeepOnlyTotalsAndPeakUntilReset() {
        SyncMetrics.reset()
        SyncMetrics.pending(128)
        SyncMetrics.pending(2)
        SyncMetrics.worker()
        SyncMetrics.retry()
        SyncMetrics.batch()
        SyncMetrics.request()
        SyncMetrics.read()
        SyncMetrics.write()
        val before = SyncMetrics.snapshot()
        SyncMetrics.reset()
        assertEquals(SyncMetrics.Snapshot(1, 1, 1, 1, 1, 1, 128), before)
        assertEquals(SyncMetrics.Snapshot(0, 0, 0, 0, 0, 0, 0), SyncMetrics.snapshot())
    }
}
