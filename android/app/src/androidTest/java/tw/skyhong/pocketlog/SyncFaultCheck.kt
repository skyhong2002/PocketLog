package tw.skyhong.pocketlog

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Used only by scripts/fixtures/sync-faults.py on an empty emulator-only startup sandbox. */
internal class SyncFaultCheck(private val context: Context) {
    fun run(port: Int): String = synchronized(SyncEngine.lock) {
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && context.packageName == "tw.skyhong.pocketlog.sandbox.startup")
        check(port in 1024..65535)
        val files = PrivateFiles(context)
        val store = CredentialStore(context)
        val settings = RecordingSettings(context)
        val prefs = context.getSharedPreferences("recording", Context.MODE_PRIVATE)
        check(store.load() == null && files.names("").isEmpty() && prefs.all.isEmpty() && !settings.hasUsagePermission())
        val connection = Credentials("http://127.0.0.1:$port", RecordingRules.digest(UUID.randomUUID().toString()))
        val queue = JournalQueue(context)
        val now = System.currentTimeMillis()
        fun enqueue(i: Int) {
            val at = now - 600_000 + i * 60_000
            val row = JSONObject().put("id", "sync-test-$i").put("app", "org.example.synthetic")
                .put("category", "learning").put("start_ms", at).put("end_ms", at + 30_000)
            queue.enqueue(connection, "/v1/activities", JSONObject().put("activities", JSONArray().put(row)), now - 100 + i)
        }
        try {
            settings.wifiOnly = false
            store.save(connection)
            enqueue(1)
            enqueue(2)
            // The proxy replaces the second committed response with a retryable failure.
            check(!SyncEngine.sync(context))
            val partial = SyncHealth.read(context)
            check(partial.pending == 1 && partial.lastAck >= now && SyncReason.BACKOFF in partial.reasons)
            val requests = SyncMetrics.snapshot().requests
            check(!SyncEngine.sync(context) && SyncMetrics.snapshot().requests == requests)
            Thread.sleep((partial.nextAttempt - System.currentTimeMillis()).coerceIn(0, 5_000) + 100L)
            check(SyncEngine.sync(context) && queue.counts() == (0 to 0))
            val ack = settings.lastSync
            check(SyncEngine.sync(context) && settings.lastSync == ack)
            val remote = PocketLogApi(connection).request("/v1/timeline?from_ms=${now - 900_000}&to_ms=$now")
            val activities = remote.getJSONArray("activities")
            check(activities.length() == 2)
            check((0..1).map { activities.getJSONObject(it).getString("id") }.toSet() == setOf("sync-test-1", "sync-test-2"))
            // Simulate interruption between persisting a pause and clearing pending activities.
            enqueue(3)
            settings.remotePaused = true
            check(SyncEngine.sync(context) && queue.counts() == (0 to 0) && !settings.remotePaused)
            enqueue(4)
            check(SyncEngine.sync(context) && queue.counts() == (0 to 1))
            queue.retryRejected(connection)
            check(SyncEngine.sync(context) && settings.remotePaused && queue.counts() == (0 to 0))
            check(SyncEngine.sync(context) && !settings.remotePaused)
            enqueue(5)
            queue.enqueue(connection, "/v1/cards", JSONObject().put("id", "sync-test-1")
                .put("title", "Synthetic correction").put("summary", "").put("category", "work"))
            check(SyncEngine.sync(context) && settings.isAuthRejected(connection))
            check(queue.counts() == (1 to 0) && settings.lastSync == ack)
            check(SyncReason.AUTH in SyncHealth.read(context).reasons)
            check(!settings.hasUsageGrant && !settings.hasContextGrant)
            val before = SyncMetrics.snapshot().requests
            check(SyncEngine.sync(context) && SyncMetrics.snapshot().requests == before)
            // First periodic probe still gets 401. Only the second authenticates the same key.
            check(SyncEngine.automatic(context, periodic = true) { true })
            check(settings.isAuthRejected(connection) && SyncMetrics.snapshot().requests == before + 1)
            check(queue.entries(connection).single().data.getString("path") == "/v1/cards")
            check(SyncEngine.automatic(context, periodic = true) { true })
            check(!settings.isAuthRejected(connection) && queue.counts() == (0 to 0))
            check(!settings.hasUsageGrant && !settings.hasContextGrant && !settings.hasImagesGrant && !settings.hasReplayGrant)
            val restored = PocketLogApi(connection).request("/v1/timeline?from_ms=${now - 900_000}&to_ms=$now")
            val cards = restored.getJSONArray("cards")
            check(restored.getJSONArray("activities").length() == 2)
            check((0 until cards.length()).count { cards.getJSONObject(it).optString("title") == "Synthetic correction" } == 1)
            "SYNC_FAULTS_OK partial=1 unique=2 quarantined=1 pause=cleared auth=recovered edit=1"
        } finally {
            // The precondition above requires empty, disposable storage owned only by this fixture.
            store.clear()
            files.clear()
            check(prefs.edit().clear().commit())
        }
    }
}
