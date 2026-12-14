package tw.skyhong.pocketlog

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplayFramesTest {
    private val card = JSONObject().put("start_ms", 1000).put("end_ms", 2000).put("app", "com.discord")

    @Test fun includesOnlyMatchingFramesInsideTheActivity() {
        fun frame(id: String, at: Long, app: String = "com.discord") = JSONObject()
            .put("id", id).put("at_ms", at).put("app", app)
        val images = JSONArray(listOf(
            frame("second", 1400), frame("first", 1000), frame("outside", 2000),
            frame("missing", 1500).put("id", JSONObject.NULL), frame("number", 1600).put("id", 12),
            frame("wrong-app", 1200, "com.android.chrome"), frame("../bad", 1600), frame("second", 1400),
        ))
        val items = ReplayFrames.matching(JSONObject().put("images", images), card)
        assertEquals(listOf("first", "second"), items.map { it.getString("id") })
    }

    @Test fun avoidsExpiredRequestsWithAGracePeriodForClockSkew() {
        assertNull(ReplayFrames.window(card, 2000 + 86_460_001L))
        assertEquals("/v1/replay?from_ms=1000&to_ms=2000",
            ReplayFrames.window(card, 2000 + 86_460_000L))
    }

    @Test fun linkedReplaySpansAppsAndLegacyReplayExcludesGaps() {
        val card = JSONObject()
            .put("id", "screen-fixture")
            .put("start_ms", 0)
            .put("end_ms", 190_000)
            .put("app", "org.example.first")
            .put("screen_derived", true)
            .put("capture_gaps", JSONArray().put(JSONObject().put("start_ms", 10_000).put("end_ms", 180_000)))
        val replay = JSONObject().put("images", JSONArray(listOf(
            JSONObject().put("id", "first").put("at_ms", 0).put("app", "org.example.first"),
            JSONObject().put("id", "gap").put("at_ms", 10_000).put("app", "org.example.first"),
            JSONObject().put("id", "second").put("at_ms", 180_000).put("app", "org.example.second"),
        )))
        val captured = CardCapture.intervals(card)
        assertEquals(20_000L, TimelineMath.covered(captured))
        assertEquals("20 秒", CardCapture.duration(TimelineMath.covered(captured)))
        assertEquals(listOf("first", "second"), ReplayFrames.matching(replay, card).map { it.getString("id") })
        card.put("replay_linked", true)
        assertEquals("/v1/replay?from_ms=0&to_ms=190000&card_id=screen-fixture", ReplayFrames.window(card, 190_000))
        val linked = JSONObject().put("images", JSONArray().put(replay.getJSONArray("images").getJSONObject(2)))
        assertEquals(listOf("second"), ReplayFrames.matching(linked, card).map { it.getString("id") })
    }
}
