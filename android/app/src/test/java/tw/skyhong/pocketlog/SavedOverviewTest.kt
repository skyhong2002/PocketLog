package tw.skyhong.pocketlog

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SavedOverviewTest {
    @Test fun savedCorrectionUsesSameIntervalPriorityWithoutInventingRawAppOrAiFields() {
        val rows = JSONArray()
            .put(JSONObject().put("id", "raw").put("start_ms", 0).put("end_ms", 100).put("category", "work").put("source", "app_only"))
            .put(JSONObject().put("id", "corrected").put("start_ms", 20).put("end_ms", 50).put("category", "learning").put("source", "user"))
        val saved = JSONObject().put("cards", rows).put("pending_card_edits", true).put("cache_complete", true)
        val base = JSONObject().put("apps", JSONArray().put(JSONObject().put("app", "reader").put("duration_ms", 120)))
        val overview = SavedOverview.render(base, saved, 10, 80)
        val totals = overview.getJSONArray("categories")
        val byCategory = (0 until totals.length()).associate { totals.getJSONObject(it).let { c -> c.getString("category") to c.getLong("duration_ms") } }
        assertEquals(mapOf("work" to 40L, "learning" to 30L), byCategory)
        assertEquals(120, overview.getJSONArray("apps").getJSONObject(0).getLong("duration_ms"))
        assertFalse(overview.has("brief")); assertTrue(overview.getBoolean("pending_card_edits"))
        assertEquals(0, SavedOverview.render(null, saved, 10, 80).getJSONArray("apps").length())
    }
}
