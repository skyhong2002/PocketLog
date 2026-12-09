package tw.skyhong.pocketlog

import org.json.JSONArray
import org.json.JSONObject

/** Recompute changed categories from available cards; preserve known raw-app totals, never invent AI. */
internal object SavedOverview {
    fun render(base: JSONObject?, saved: JSONObject, from: Long, to: Long): JSONObject {
        if (base != null && !base.optBoolean("cached_edits") && !saved.optBoolean("pending_card_edits")) return base
        val array = saved.optJSONArray("cards") ?: JSONArray()
        val cards = (0 until array.length()).map(array::getJSONObject)
        val totals = CardCapture.categoryIntervals(cards, from, to).groupBy { it.category }
            .map { (category, ranges) -> category to ranges.sumOf { it.end - it.start } }.sortedByDescending { it.second }
        return JSONObject(base?.toString() ?: "{}")
            .put("from_ms", from).put("to_ms", to)
            .put("categories", JSONArray(totals.map { (category, duration) -> JSONObject().put("category", category).put("duration_ms", duration) }))
            .put("apps", base?.optJSONArray("apps") ?: JSONArray())
            .put("snapshot_based", true).put("snapshot_partial", !saved.optBoolean("cache_complete"))
            .put("pending_card_edits", saved.optBoolean("pending_card_edits"))
            .put("offline", base == null || base.optBoolean("offline"))
    }
}
