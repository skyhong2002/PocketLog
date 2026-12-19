package tw.skyhong.pocketlog

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class SyncHealthTest {
    private val zone = ZoneId.of("Asia/Taipei")
    private val now = Instant.parse("2026-12-20T04:10:00+08:00").toEpochMilli()
    private val hour = 3_600_000L

    private class Synthetic : JournalFiles {
        val sizes = mutableMapOf<String, Long>()
        val contents = mutableMapOf<String, String>()
        var reads = 0
        override fun names(prefix: String) = sizes.keys.filter { it.startsWith(prefix) }.sorted()
        override fun size(name: String) = sizes[name] ?: 0L
        override fun read(name: String): ByteArray? {
            if (name.endsWith("_ctx") || name.startsWith("preview_")) fail("Read an image or capture")
            reads++
            return contents[name]?.toByteArray()
        }
        override fun remove(name: String) = fail("Mutation")
        override fun write(name: String, clear: ByteArray) = fail("Mutation")
    }

    private val files = Synthetic()
    private fun snapshot(state: SyncHealth.State = SyncHealth.State()) = SyncHealth.summarize(files, now, zone, state)

    @Test fun distinctBatchesAndRealSessionHoursAcrossTheJournalBoundary() {
        val at = now - 60_000
        val batch = "q_${at}_opaque"
        val capture = "q_${now}_pic_${now - hour}_ctx"
        val index = LocalReplay.queueIndex(capture)
        files.sizes.putAll(mapOf(batch to 500L, capture to 10_000L, index to 99L, "r_${now}_text_ctx" to 123L,
            "preview_${now}_one_ctx" to 300L, "preview_${now}_one_ctxmeta" to 30L,
            "preview_${now}_two_ctxhold" to 20L, capture.replaceFirst("q_", "preview_") to 10_000L))
        val rows = JSONArray()
        repeat(2) {
            rows.put(JSONObject().put("start_ms", now - 900_000).put("end_ms", now - 420_000)
                .put("app", "org.example.sensitive").put("id", "private-id"))
        }
        files.contents[batch] = JSONObject().put("path", "/v1/activities")
            .put("body", JSONObject().put("activities", rows)).toString()
        val summary = snapshot(SyncHealth.State(lastAck = now - hour, expired = 3))
        assertEquals(1, files.reads)
        assertEquals(2, summary.pending)
        assertEquals(10_599L, summary.bytes)
        assertEquals(at, summary.oldest)
        assertEquals(1, summary.rejected)
        assertEquals(1, summary.replayCopies)
        assertEquals(3, summary.expired)
        assertEquals(now - hour, summary.lastAck)
        val four = now - 600_000
        assertEquals(listOf(SyncPeriod(four - hour, four, 2, 1, 0), SyncPeriod(four, four + hour, 1, 0, 1)), summary.periods)
        assertFalse(summary.toString().contains("sensitive"))
        assertFalse(summary.toString().contains("private-id"))
        assertFalse(summary.toString().contains("opaque"))
    }

    @Test fun allApplicableGatesAreShownButDozeAndSaverAreAdvisory() {
        val name = "q_${now}_text_ctx"
        files.sizes[name] = UploadPolicy.BACKLOG_BYTES
        val metered = SyncHealth.State(online = true, unmetered = false, idle = true, powerSave = true, nextAttempt = now + hour)
        assertEquals(setOf(SyncReason.METERED, SyncReason.BACKOFF, SyncReason.CHARGING, SyncReason.DOZE, SyncReason.POWER_SAVE),
            snapshot(metered).reasons)
        assertEquals(setOf(SyncReason.OFFLINE), snapshot(SyncHealth.State(online = false, charging = true)).reasons)
        assertEquals(setOf(SyncReason.CHARGING), snapshot().reasons)
        assertEquals(setOf(SyncReason.LOW_BATTERY), snapshot(SyncHealth.State(lowBattery = true, chargeOnly = false)).reasons)
        files.sizes[name] = UploadPolicy.BACKLOG_BYTES + 1
        assertTrue(snapshot().reasons.isEmpty())
        assertEquals(setOf(SyncReason.CHARGING), snapshot(SyncHealth.State(unmetered = false, wifiOnly = false)).reasons)
        assertEquals(setOf(SyncReason.AUTH), snapshot(metered.copy(rejectedKey = true)).reasons)
        assertEquals(setOf(SyncReason.UNPAIRED), snapshot(metered.copy(paired = false)).reasons)
    }

    @Test fun firstDiagnosticAfterProcessRestartCountsRetainedBytesWithoutPruning() {
        val capture = "q_${now}_image_ctx"
        files.sizes[capture] = 120_000L
        files.sizes[LocalReplay.queueIndex(capture)] = 420L
        files.sizes["r_${now}_rejected_ctx"] = 90L
        SyncMetrics.reset()
        try {
            assertEquals(120_420L, SyncMetrics.snapshot(snapshot().bytes).peakPendingBytes)
            files.sizes.clear()
            assertEquals(120_420L, SyncMetrics.snapshot(snapshot().bytes).peakPendingBytes)
            assertEquals(0, files.reads)
        } finally { SyncMetrics.reset() }
    }

    @Test fun emptyQueueDoesNotInventSuccessOrUploadGates() {
        val state = snapshot(SyncHealth.State(nextAttempt = now + hour, online = false))
        assertTrue(state.reasons.isEmpty())
        assertEquals(0L, state.lastAck)
        assertEquals(0L, state.oldest)
        assertEquals(listOf<SyncPeriod>(), state.periods)
        assertEquals(setOf(SyncReason.PAUSED), snapshot(SyncHealth.State(paused = true)).reasons)
        assertEquals(setOf(SyncReason.SERVER), snapshot(SyncHealth.State(serverRefused = true)).reasons)
    }

    @Test fun readOnlySnapshotSeparatesExpiryAndInterruptedQuarantineWithoutCleaningTheQueue() {
        val yesterday = now - RecordingRules.RAW_TTL
        files.sizes.putAll(mapOf(
            "q_${yesterday}_old" to 500L, "r_${yesterday}_old" to 500L,
            "q_${yesterday}_still_ctx" to 700L, "preview_${yesterday}_gone_ctx" to 700L,
            "q_${now}_moved" to 500L, "r_${now}_moved" to 500L,
            "q_${now}_gone" to 0L, "q_${now + 60001}_future" to 99L,
        ))
        val result = snapshot(SyncHealth.State(expired = 10))
        assertEquals(11, result.expired)
        assertEquals(1, result.rejected)
        assertEquals(1, result.pending)
        assertEquals(700L, result.bytes)
        assertEquals(0, result.replayCopies)
        assertEquals(8, files.sizes.size)
    }

    @Test fun noContentProbesBeyondTheFixedLimit() {
        repeat(1_000) { files.sizes["q_${now}_$it"] = 123 }
        assertEquals(1_000, snapshot().periods.single().pending)
        assertEquals(192, files.reads)
    }

    @Test fun elapsedBackoffSurvivesWallJumpsAndFallsBackOnlyAfterReboot() {
        val deadline = now + hour
        for (jump in listOf(-2 * hour, 0L, 2 * hour)) {
            assertEquals(now + jump + hour - 50L, RetryPolicy.deadline(deadline, hour + 150, true, now + jump, 200))
            assertEquals(0L, RetryPolicy.deadline(deadline, hour + 150, true, now + jump, hour + 150))
        }
        assertEquals(deadline, RetryPolicy.deadline(deadline, 0, false, now, 40))
        assertEquals(0L, RetryPolicy.deadline(deadline, 0, false, now - RecordingRules.RAW_TTL, 40))
    }
}
