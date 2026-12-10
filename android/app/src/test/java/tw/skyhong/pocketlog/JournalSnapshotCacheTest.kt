package tw.skyhong.pocketlog

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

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

    private fun edit(title: String) = JSONObject().put("id", "same").put("title", title).put("summary", "保留修正").put("category", "learning")
    private fun first(data: JSONObject) = data.getJSONArray("cards").getJSONObject(0)

    @Test fun getStartedBeforeAnAcknowledgedEditKeepsTheFreshTimelineResponseWithTheEdit() {
        val files = Memory(); val cache = JournalSnapshotCache(files, "a")
        cache.completeRead(JSONObject().put("cards", JSONArray().put(card())), scope, now)
        val accepted = edit("已接受修正")
        cache.acceptedEdit(accepted)
        // The server's newer answer (a new card, a server-only field) predates the accepted edit.
        val fresh = JSONObject().put("cards", JSONArray().put(card()).put(card(40, 50).put("id", "new"))).put("truncated", false)
        val result = cache.completeRead(fresh, scope, now + 10, listOf(accepted))
        assertEquals(2, result.getJSONArray("cards").length())
        assertEquals("已接受修正", first(result).getString("title"))
        assertEquals("user", first(result).getString("source"))
        // The server answered: this is not an offline / 伺服器沒有回應 view.
        assertFalse(result.optBoolean("offline")); assertFalse(result.has("cached_at"))
        val saved = cache.read(scope, now + 20)!!
        assertEquals(2, saved.getJSONArray("cards").length())
        assertEquals("已接受修正", first(saved).getString("title"))
        assertEquals(now + 10, JSONObject(String(files.files.getValue(cache.name(scope)))).getLong("at"))
        val foreign = cache.envelope(fresh, scope, now).put("destination", "other")
        files.write(cache.name(scope), foreign.toString().toByteArray())
        assertNull(cache.read(scope, now + 1))
    }

    @Test fun overviewReadSpanningAnAcknowledgedEditUsesTheSavedCopyWithoutTheOfflineMarker() {
        val files = Memory(); val cache = JournalSnapshotCache(files, "a")
        val overview = TimelineCacheScope("overview-day:0:100", 0, 100)
        val stale = JSONObject().put("cards", JSONArray().put(card()))
        cache.completeRead(stale, overview, now)
        cache.acceptedEdit(edit("已接受修正"))
        val result = cache.completeRead(stale, overview, now + 10, null)
        assertEquals("已接受修正", first(result).getString("title"))
        assertTrue(result.getBoolean("cached_edits"))
        assertFalse(result.optBoolean("offline")); assertFalse(result.has("cached_at"))
        assertEquals(now, JSONObject(String(files.files.getValue(cache.name(overview)))).getLong("at"))
    }

    @Test fun aGenuineReadFailureStillShowsTheSavedCopyAsOffline() {
        val files = Memory(); val cache = JournalSnapshotCache(files, "a")
        cache.completeRead(JSONObject().put("cards", JSONArray().put(card())), scope, now)
        val saved = cache.read(scope, now + 20)!!
        assertTrue(saved.getBoolean("offline"))
        assertEquals(now, saved.getLong("cached_at"))
        assertEquals(100, saved.getLong("cached_to_ms"))
    }

    @Test fun legacyCopiesWithoutScopeReceiveAnAcknowledgedEdit() {
        val zone = ZoneId.of("Asia/Taipei")
        val date = LocalDate.of(2026, 12, 7)
        val from = TimelineMath.dayStart(date, zone)
        val to = TimelineMath.dayStart(date.plusDays(1), zone)
        val clock = to + 3_600_000
        val files = Memory(); val cache = JournalSnapshotCache(files, "a")
        val day = TimelineCacheScope.forPath("/v1/timeline?from_ms=$from&to_ms=$to", zone, clock)
        val week = TimelineCacheScope.forPath("/v1/overview?from_ms=$from&to_ms=${TimelineMath.dayStart(date.plusDays(7), zone)}", zone, date.plusDays(8).atStartOfDay(zone).toInstant().toEpochMilli())
        assertEquals("overview-week", week.key.substringBefore(':'))
        // Written by the previous app version: no destination or scope metadata.
        for ((target, end) in listOf(day to to, week to requireNotNull(week.to))) {
            val legacy = JSONObject().put("at", clock).put("data", JSONObject().put("cards", JSONArray().put(card(from + 10, from + 30))))
                .put("requested_to_ms", end)
            files.write(cache.name(target), legacy.toString().toByteArray())
        }
        cache.acceptedEdit(edit("舊副本修正"), zone)
        val saved = cache.read(day, clock + 1)!!
        assertEquals("舊副本修正", first(saved).getString("title"))
        assertFalse(first(saved).has("pending_edit"))
        val upgraded = JSONObject(String(files.files.getValue(cache.name(day))))
        assertEquals(day.key, upgraded.getString("scope")); assertEquals("a", upgraded.getString("destination"))
        assertEquals(clock, upgraded.getLong("at"))
        val weekly = JSONObject(String(files.files.getValue(cache.name(week))))
        assertEquals("舊副本修正", first(weekly.getJSONObject("data")).getString("title"))
        assertTrue(weekly.getBoolean("edited_cards"))
        // Another destination's legacy copy is never touched: its name digest does not match.
        JournalSnapshotCache(files, "b").acceptedEdit(edit("他處修正"), zone)
        assertEquals("舊副本修正", first(cache.read(day, clock + 1)!!).getString("title"))
    }

    @Test fun overflowWithoutASavedCopyStillAppliesTheRememberedEdits() {
        // More edits were accepted than remembered (accepted == null) and no saved copy exists for
        // this scope: the fresh response must still carry the edits that are remembered.
        val cache = JournalSnapshotCache(Memory(), "dest-overflow")
        val result = cache.completeRead(JSONObject().put("cards", JSONArray().put(card())), scope, 1_000, null, listOf(edit("記得的修正")))
        assertEquals("記得的修正", first(result).getString("title"))
        assertFalse(result.optBoolean("offline"))
    }
}
