package tw.skyhong.pocketlog

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class JournalSnapshotCacheTest {
    private class Memory : JournalFiles {
        val files = mutableMapOf<String, ByteArray>()
        override fun names(prefix: String) = files.keys.filter { it.startsWith(prefix) }
        override fun size(name: String) = files[name]?.size?.toLong() ?: 0
        override fun write(name: String, clear: ByteArray) { files[name] = clear.copyOf() }
        override fun read(name: String) = files[name]?.copyOf()
        override fun remove(name: String) { files.remove(name) }
    }
    private fun card(start: Long = 10, end: Long = 30) = JSONObject().put("id", "same")
        .put("start_ms", start).put("end_ms", end).put("title", "原標題").put("summary", "摘要").put("category", "work")
    private val scope = TimelineCacheScope("timeline-day:0:100", 0, 100)
    private val now = 1_000_000L

    @Test fun copiesAreDestinationBoundAndRetainAgeAndRequestedCoverage() {
        val files = Memory(); val a = JournalSnapshotCache(files, "a"); val b = JournalSnapshotCache(files, "b")
        val envelope = a.envelope(JSONObject().put("cards", JSONArray().put(card())), scope, now)
        files.write(a.name(scope), envelope.toString().toByteArray())
        assertNotNull(a.read(scope, now + 1))
        assertNull(b.read(scope, now + 1))
        assertNull(a.read(scope.copy(to = 90), now + 1))
        assertNull(a.read(scope, now + 30 * RecordingRules.RAW_TTL))
        assertEquals(now, JSONObject(String(files.files.getValue(a.name(scope)))).getLong("at"))
    }

    @Test fun anAcknowledgedEditUpdatesOnlyOwnedCopiesAndSurvivesQueueRemoval() {
        val files = Memory(); val a = JournalSnapshotCache(files, "a"); val b = JournalSnapshotCache(files, "b")
        for (cache in listOf(a, b)) files.write(cache.name(scope), cache.envelope(JSONObject().put("cards", JSONArray().put(card())), scope, now).toString().toByteArray())
        a.acceptedEdit(JSONObject().put("id", "same").put("title", "手動修正").put("summary", "保留修正").put("category", "learning"))
        assertEquals("手動修正", a.read(scope, now + 1)!!.getJSONArray("cards").getJSONObject(0).getString("title"))
        assertEquals("原標題", b.read(scope, now + 1)!!.getJSONArray("cards").getJSONObject(0).getString("title"))
        assertEquals(now, JSONObject(String(files.files.getValue(a.name(scope)))).getLong("at"))
    }

    @Test fun adjacentDayClipsJoinWithTheirGapsButMissingSpansAreNeverInvented() {
        val first = card(10, 20).put("capture_gaps", JSONArray().put(JSONObject().put("start_ms", 12).put("end_ms", 14)))
        val second = card(20, 30).put("stored_start_ms", 10).put("title", "新標題")
        val merged = JournalSnapshotCache.merge(first, second, true)
        assertEquals(10, merged.getLong("start_ms")); assertEquals(30, merged.getLong("end_ms"))
        assertEquals("新標題", merged.getString("title")); assertEquals(1, merged.getJSONArray("capture_gaps").length())
        val incomplete = JournalSnapshotCache.merge(first, card(25, 30), true)
        assertTrue(incomplete.getBoolean("cached_partial")); assertEquals(25, incomplete.getLong("start_ms"))
    }

    @Test fun getStartedBeforeAnAcknowledgedEditCannotReplaceTheUpdatedSavedCopy() {
        val files = Memory(); val cache = JournalSnapshotCache(files, "a")
        val stale = JSONObject().put("cards", JSONArray().put(card()))
        cache.completeRead(stale, scope, now, false)
        cache.acceptedEdit(JSONObject().put("id", "same").put("title", "已接受修正").put("summary", "保留修正").put("category", "learning"))
        val result = cache.completeRead(stale, scope, now + 10, true)
        assertEquals("已接受修正", result.getJSONArray("cards").getJSONObject(0).getString("title"))
        // The server answered: this is not an offline / 伺服器沒有回應 view.
        assertFalse(result.optBoolean("offline"))
        assertTrue(cache.read(scope, now + 20)!!.getBoolean("offline"))
        assertEquals("已接受修正", cache.read(scope, now + 20)!!.getJSONArray("cards").getJSONObject(0).getString("title"))
        assertEquals(now, JSONObject(String(files.files.getValue(cache.name(scope)))).getLong("at"))
        val foreign = cache.envelope(stale, scope, now).put("destination", "other")
        files.write(cache.name(scope), foreign.toString().toByteArray())
        assertNull(cache.read(scope, now + 1))
    }
}
