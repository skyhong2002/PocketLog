package tw.skyhong.pocketlog

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** A new queue object simulates a restarted uploader. Only the fake disk and receipt table persist. */
class ReliabilityTest {
    private class Disk : JournalFiles {
        private val records = sortedMapOf<String, ByteArray>()
        var failRead = ""
        var failWrite = ""
        var lostRename = ""
        var interruptRemoval = ""
        var skipRemoval = false
        var listings = 0
        override fun names(prefix: String): List<String> {
            listings++
            return records.keys.filter { it.startsWith(prefix) }
        }
        override fun size(name: String) = records[name]?.size?.toLong() ?: 0L
        override fun write(name: String, clear: ByteArray) {
            if (failWrite.isNotEmpty() && name.startsWith(failWrite)) throw IOException()
            if (lostRename.isNotEmpty() && name.startsWith(lostRename)) return
            records[name] = clear.copyOf()
        }
        override fun read(name: String): ByteArray? {
            if (name == failRead) throw IOException()
            return records[name]?.copyOf()
        }
        override fun remove(name: String) {
            if (interruptRemoval.isNotEmpty() && name.startsWith(interruptRemoval)) throw IOException()
            if (!skipRemoval) records.remove(name)
        }
    }

    private val disk = Disk()
    private var now = 1_800_000_000_000L
    private val expired = mutableListOf<Int>()
    private var drops = 0
    private val owner = Credentials("https://example.invalid", "a".repeat(64))
    private fun newQueue() = JournalQueue(disk, { now }, { expired.add(it) }, { drops++ })
    private fun card(title: String) = JSONObject().put("id", "one").put("title", title)
        .put("category", "work").put("summary", "")
    private fun session(id: String, at: Long) = JSONObject().put("id", id).put("start_ms", at - 500)
        .put("end_ms", at).put("app", "org.example.fixture").put("category", "unsorted")

    @Test fun lostResponseDuringPartialUploadReplaysStableIDsAndTimelineStaysUnique() {
        val first = newQueue()
        val local = LocalTimeline(disk)
        for (id in listOf("a", "b", "c")) {
            val rows = JSONArray().put(session(id, now))
            first.enqueue(owner, "/v1/activities", JSONObject().put("activities", rows))
            local.recordActivities(rows)
            now += 1000
        }
        val requests = mutableListOf<String>()
        val receipts = linkedMapOf<String, JSONObject>()
        var online = true
        fun send(queue: JournalQueue, entry: JournalQueue.Entry, loseResponse: Boolean = false) {
            if (!online) throw IOException()
            val row = entry.data.getJSONObject("body").getJSONArray("activities").getJSONObject(0)
            val id = row.getString("id")
            requests.add(id)
            receipts.putIfAbsent(id, row)
            if (loseResponse) throw IOException()
            queue.acknowledge(entry)
        }
        val batch = first.entries(owner)
        send(first, batch[0])
        assertThrows(IOException::class.java) { send(first, batch[1], loseResponse = true) }
        online = false
        val restarted = newQueue()
        assertEquals(batch.drop(1).map { it.name }, restarted.pendingNames())
        assertThrows(IOException::class.java) { send(restarted, restarted.entries(owner).first()) }
        now += 60_000
        online = true
        restarted.entries(owner).forEach { send(restarted, it) }
        restarted.acknowledge(batch[1])
        assertEquals(listOf("a", "b", "b", "c"), requests)
        assertEquals(0 to 0, newQueue().counts())
        val visible = LocalTimeline(disk).render(now - 100_000, now, JSONObject().put("cards", JSONArray(receipts.values)))
        val cards = visible.getJSONArray("cards")
        assertEquals(listOf("a", "b", "c"), List(cards.length()) { cards.getJSONObject(it).getString("id") })
        assertEquals(0, drops)
    }

    @Test fun transientReadFailureRetainsBothEditsAndOrder() {
        val queue = newQueue()
        queue.enqueue(owner, "/v1/cards", card("first"))
        now++
        queue.enqueue(owner, "/v1/cards", card("second"))
        disk.failRead = queue.pendingNames().first()
        assertThrows(IOException::class.java) { queue.entries(owner) }
        disk.failRead = ""
        assertEquals(listOf("first", "second"), newQueue().entries(owner).map { it.data.getJSONObject("body").getString("title") })
        assertEquals(0, drops)
    }

    @Test fun failedRetryNeverDestroysTheOnlyQuarantinedCopy() {
        val queue = newQueue()
        queue.enqueue(owner, "/v1/cards", card("keep"))
        val entry = queue.entries(owner).single()
        queue.reject(entry)
        disk.failWrite = "q_"
        assertThrows(IOException::class.java) { queue.retryRejected(owner) }
        disk.failWrite = ""
        disk.lostRename = "q_"
        assertThrows(IOException::class.java) { queue.retryRejected(owner) }
        disk.lostRename = ""
        assertEquals(0 to 1, newQueue().counts())
        queue.retryRejected(owner)
        assertEquals(entry.name, queue.entries(owner).single().name)
        assertEquals(0, drops)
    }

    @Test fun silentDeleteFailureStopsThePassInsteadOfLoopingOnAnAck() {
        val queue = newQueue()
        queue.enqueue(owner, "/v1/cards", card("accepted"))
        val entry = queue.entries(owner).single()
        disk.skipRemoval = true
        assertThrows(IOException::class.java) { queue.acknowledge(entry) }
        disk.skipRemoval = false
        queue.acknowledge(entry)
        assertTrue(queue.pendingNames().isEmpty())
    }

    @Test fun interruptionBetweenCopyAndDeleteRequiresExplicitRetryAfterRestart() {
        for (interrupted in listOf("q_", "r_")) {
            val queue = newQueue()
            queue.enqueue(owner, "/v1/cards", card("edit"))
            val entry = queue.entries(owner).single()
            if (interrupted == "r_") queue.reject(entry)
            disk.interruptRemoval = interrupted
            assertThrows(IOException::class.java) {
                if (interrupted == "r_") queue.retryRejected(owner) else queue.reject(entry)
            }
            disk.interruptRemoval = ""
            val restarted = newQueue()
            assertTrue(restarted.pendingJournalEdits(owner).isEmpty())
            assertTrue(restarted.entries(owner).isEmpty())
            assertEquals(0 to 1, restarted.counts())
            restarted.retryRejected(owner)
            assertEquals(entry.name, restarted.entries(owner).single().name)
            restarted.acknowledge(entry)
            assertEquals(0 to 0, restarted.counts())
        }
    }

    @Test fun expiryAcrossBatchAndClockChangesCannotResurrectEntries() {
        val queuedAt = now
        val queue = newQueue()
        repeat(3) { queue.enqueue(owner, "/v1/cards", card("edit")) }
        queue.enqueue(owner, "/v1/observations", JSONObject().put("id", "capture"))
        val edits = queue.pendingJournalEdits(owner)
        queue.reject(edits.last())
        now += RecordingRules.RAW_TTL - 1
        val batch = queue.entries(owner)
        assertTrue(queue.eligible(edits.first()))
        now++
        assertFalse(queue.eligible(edits.first()))
        queue.retryRejected(owner)
        assertEquals(listOf(1, 2), expired)
        assertTrue(queue.pendingJournalEdits(owner).isEmpty())
        val capture = batch.single { it.name.endsWith("_ctx") }
        assertTrue(queue.eligible(capture))
        now = queuedAt + RecordingRules.CONTEXT_TTL
        assertFalse(queue.eligible(capture))
        assertEquals(listOf(1, 2, 1), expired)
        now = queuedAt
        queue.reject(capture)
        queue.acknowledge(capture, true)
        assertEquals(0 to 0, newQueue().counts())
        queue.enqueue(owner, "/v1/cards", card("future"))
        now -= 60_001
        assertEquals(0 to 0, newQueue().counts())
        now += 60_001
        assertTrue(newQueue().entries(owner).isEmpty())
        assertEquals(1, drops)
        assertEquals(4, expired.sum())
    }

    @Test fun pauseClearsQuarantinedAndPendingCapturesDespiteLateResponses() {
        val queue = newQueue()
        queue.enqueue(owner, "/v1/activities", JSONObject().put("activities", JSONArray().put(session("sample", now))))
        val image = JSONObject().put("id", "sample").put("app", "org.example.fixture").put("at_ms", now)
            .put("image_consent", true).put("screenshot", JSONObject().put("format", "webp").put("base64", "AQID"))
        queue.enqueue(owner, "/v1/observations", image, saveLocalReplay = true)
        val batch = queue.entries(owner)
        queue.reject(batch.single { it.name.endsWith("_ctx") })
        queue.clearCollected()
        batch.forEach {
            queue.reject(it)
            queue.acknowledge(it, allowSavedCopy = true)
        }
        newQueue().retryRejected(owner)
        assertTrue(disk.names("").isEmpty())
    }

    @Test fun duplicateCaptureAckOnlyPublishesOnceAndCannotRestoreAClearedReplay() {
        val queue = newQueue()
        val image = JSONObject().put("id", "sample").put("app", "org.example.fixture").put("at_ms", now)
            .put("image_consent", true).put("screenshot", JSONObject().put("format", "webp").put("base64", "AQID"))
        queue.enqueue(owner, "/v1/observations", image, saveLocalReplay = true)
        val capture = queue.entries(owner).single()
        var published = 0
        val listener: (ReplayUpload) -> Unit = { if (it.suffix == capture.name.substringAfter('_')) published++ }
        ReplayUpload.observe(listener)
        try {
            queue.acknowledge(capture, allowSavedCopy = true)
            val replay = LocalReplay(disk)
            assertTrue(replay.candidates(now, now + 1, now).single().archive)
            replay.clearCopies()
            newQueue().acknowledge(capture, allowSavedCopy = true)
            assertTrue(disk.names("").isEmpty())
            assertEquals(1, published)
        } finally { ReplayUpload.forget(listener) }
    }

    @Test fun revocationDiscardsUnreadableCollectionEvenWhenUploadWouldRetryTheRead() {
        val queue = newQueue()
        queue.enqueue(owner, "/v1/activities", JSONObject().put("activities", JSONArray().put(session("sample", now))))
        val activity = queue.entries(owner).single()
        now++
        queue.enqueue(owner, "/v1/cards", card("explicit"))
        disk.failRead = activity.name
        assertThrows(IOException::class.java) { queue.entries(owner) }
        queue.clearCollected()
        disk.failRead = ""
        queue.reject(activity)
        val restarted = newQueue()
        restarted.retryRejected(owner)
        assertEquals("/v1/cards", restarted.entries(owner).single().data.getString("path"))
        assertEquals(1, drops)
    }

    @Test fun onlyCurrentIntentOverlaysAnAcknowledgedEditAcrossAStaleReadAndRestart() {
        val queue = newQueue()
        val cache = JournalSnapshotCache(disk, JournalQueue.destination(owner))
        val scope = TimelineCacheScope("timeline-day:1:5", 1, 5)
        val path = "/v1/timeline?from_ms=1&to_ms=5"
        fun old() = JSONObject().put("cards", JSONArray().put(card("old")))
        cache.completeRead(old(), scope, now)
        queue.enqueue(owner, "/v1/cards", card("accepted"))
        val first = queue.entries(owner).single()
        val accepted = first.data.getJSONObject("body")
        // The GET began before the ACK and returns a snapshot missing both edits.
        cache.acceptedEdit(accepted)
        queue.acknowledge(first)
        now++
        queue.enqueue(owner, "/v1/cards", card("second"))
        cache.completeRead(old(), scope, now, listOf(accepted))
        fun visible() = PendingCardEdits.overlay(cache.read(scope, now)!!, path, newQueue().pendingJournalEdits(owner))
            .getJSONArray("cards").getJSONObject(0)
        val pending = visible()
        assertEquals("second", pending.getString("title"))
        assertTrue(pending.getBoolean("pending_edit"))
        now += RecordingRules.RAW_TTL
        newQueue().prune()
        val saved = visible()
        assertEquals("accepted", saved.getString("title"))
        assertFalse(saved.optBoolean("pending_edit"))
    }

    @Test fun cacheWriteFailureAfterCommitInvalidatesOnlyTheStaleCopyWithoutResending() {
        val queue = newQueue()
        val cache = JournalSnapshotCache(disk, JournalQueue.destination(owner))
        val scope = TimelineCacheScope("timeline-day:1:5", 1, 5)
        val other = TimelineCacheScope("timeline-day:6:10", 6, 10)
        for (day in listOf(scope, other)) {
            cache.completeRead(JSONObject().put("cards", JSONArray().put(card("old"))), day, now)
        }
        queue.enqueue(owner, "/v1/cards", card("accepted"))
        val entry = queue.entries(owner).single()
        disk.failWrite = cache.name(scope)
        cache.acceptedEdit(entry.data.getJSONObject("body"))
        queue.acknowledge(entry)
        assertTrue(newQueue().entries(owner).isEmpty())
        assertNull(cache.read(scope, now))
        assertEquals("accepted", cache.read(other, now)!!.getJSONArray("cards").getJSONObject(0).getString("title"))
    }

    @Test fun pruneListsQueueQuarantineAndIndexesTogether() {
        val queue = newQueue()
        queue.enqueue(owner, "/v1/cards", card("a"))
        disk.listings = 0
        queue.prune()
        // Two replay scans plus one combined queue scan. No payload reads are needed.
        assertEquals(3, disk.listings)
    }
}
