package tw.skyhong.pocketlog

import com.sun.net.httpserver.HttpServer
import androidx.work.ExistingWorkPolicy
import java.io.File
import java.net.InetSocketAddress
import java.util.PriorityQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Deterministic replay of one-time work only. Simulated dispatch and backoff, real JournalQueue,
 * temporary synthetic files and HTTP requests to loopback. No battery or OS wakeup measurement.
 */
class SyncWorkReplayTest {
    @get:Rule val temp = TemporaryFolder()

    private class Disk(private val dir: File) : JournalFiles {
        override fun names(prefix: String) = dir.list()!!.filter { it.startsWith(prefix) }.sorted()
        override fun size(name: String) = File(dir, name).length()
        override fun read(name: String) = File(dir, name).takeIf { it.isFile }?.readBytes()?.also { SyncMetrics.read() }
        override fun write(name: String, clear: ByteArray) {
            File(dir, name).writeBytes(clear)
            SyncMetrics.write()
        }
        override fun remove(name: String) { File(dir, name).delete() }
    }

    @Test fun compareIdleRefreshAndReconnectAfterRateLimit() {
        val idle = replay(baseline = true, records = 0)
        val idleNow = replay(baseline = false, records = 0)
        assertEquals(12L, idle.workers)
        assertEquals(6L, idleNow.workers)
        assertEquals(idle.workers, idle.requests)
        assertEquals(idleNow.workers, idleNow.requests)
        val old = replay(baseline = true, records = 65)
        val current = replay(baseline = false, records = 65)
        assertEquals(8L, old.workers)
        assertEquals(2L, current.workers)
        assertEquals(6L, old.retries)
        assertEquals(0L, current.retries)
        assertEquals(68L, old.requests)
        assertEquals(67L, current.requests)
        for (run in listOf(old, current)) {
            assertEquals(3L, run.batches)
            assertEquals(65L, run.reads)
            assertEquals(65L, run.writes)
            assertTrue(run.peakPendingBytes > 0L)
        }
        assertEquals(old.peakPendingBytes, current.peakPendingBytes)
    }

    @Test fun updatedServerDeadlineLeavesOneFutureDispatchWithoutExponentialRetry() {
        for ((initial, updated) in listOf(3_600_000L to 120_000L, 120_000L to 3_600_000L)) {
            val pending = mutableListOf(initial)
            fun schedule(delay: Long, continuing: Boolean) {
                assertTrue(SyncWork.longBackoff(delay))
                when (SyncWork.deferredPolicy(continuing)) {
                    ExistingWorkPolicy.REPLACE -> pending.clear()
                    ExistingWorkPolicy.APPEND_OR_REPLACE -> assertTrue(continuing)
                    else -> fail("Stale timer kept")
                }
                pending.add(delay)
            }
            schedule(updated, false)
            assertEquals(updated, pending.removeAt(0))
            schedule(initial, true)
            assertEquals(listOf(initial), pending)
        }
    }

    private data class Dispatch(val at: Long, val retryAfter: Long = 60_000L)

    private fun replay(baseline: Boolean, records: Int): SyncMetrics.Snapshot {
        val rejectFirst = AtomicBoolean(records > 0)
        val accepted = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/collection") { exchange ->
            if (rejectFirst.getAndSet(false)) {
                exchange.responseHeaders.add("Retry-After", "240")
                exchange.sendResponseHeaders(429, -1)
            } else {
                val body = """{"paused":false}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            exchange.close()
        }
        server.createContext("/v1/activities") { exchange ->
            exchange.requestBody.use { it.readBytes() }
            accepted.incrementAndGet()
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        SyncMetrics.reset()
        try {
            var now = 1_800_000_000_000L
            val key = Credentials("http://127.0.0.1:${server.address.port}", "a".repeat(64))
            val api = PocketLogApi(key)
            val queue = JournalQueue(Disk(temp.newFolder()), { now }, { fail() }, { fail() })
            repeat(records) { index ->
                val row = JSONObject().put("id", index).put("start_ms", now - 1000).put("end_ms", now)
                queue.enqueue(key, "/v1/activities", JSONObject().put("activities", JSONArray().put(row)))
                now += 1000
            }
            var retryAt = 0L
            var deferred = 0
            repeat(if (records == 0) 6 else 1) {
                val jobs = PriorityQueue(compareBy(Dispatch::at))
                jobs.add(Dispatch(now))
                // a26074c schedules a second immediately eligible job on charge, even with zero captures.
                val extra = if (baseline) 1 else SyncWork.captureTriggers(records == 0, true, 0, true).size
                repeat(extra) { jobs.add(Dispatch(now)) }
                while (jobs.isNotEmpty()) {
                    val job = jobs.remove()
                    now = job.at
                    SyncMetrics.worker()
                    if (now >= retryAt) {
                        try { check(!api.request("/v1/collection").getBoolean("paused")) }
                        catch (error: ApiFailure) {
                            assertEquals(429, error.status)
                            retryAt = now + error.retryMs
                        }
                    }
                    if (now < retryAt) {
                        if (!baseline && SyncWork.longBackoff(retryAt - now)) {
                            deferred++
                            jobs.add(Dispatch(retryAt))
                        } else {
                            SyncMetrics.retry()
                            jobs.add(Dispatch(now + job.retryAfter, job.retryAfter * 2))
                        }
                        continue
                    }
                    while (true) {
                        val batch = queue.entries(key)
                        if (batch.isEmpty()) break
                        SyncMetrics.batch()
                        for (entry in batch) {
                            api.request(entry.data.getString("path"), entry.data.getJSONObject("body"))
                            queue.acknowledge(entry)
                        }
                    }
                }
            }
            assertTrue(queue.pendingNames().isEmpty())
            assertEquals(records, accepted.get())
            return SyncMetrics.snapshot().also {
                println("SYNC_REPLAY baseline=$baseline records=$records deferred=$deferred $it")
            }
        } finally {
            server.stop(0)
            SyncMetrics.reset()
        }
    }
}
