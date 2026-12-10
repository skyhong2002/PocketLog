package tw.skyhong.pocketlog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import org.json.JSONArray
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class TimelineSearchTest {
    @Test fun searchUsesActualDateWhileTimelineKeepsTheFourAmJournalBoundary() {
        val zone = ZoneId.of("Asia/Taipei")
        val at = 1796759700000L // 2026-12-09 03:55, before that journal day's04:00 start.
        assertEquals(LocalDate.of(2026, 12, 9), TimelineSearch.resultDate(at, zone))
        assertEquals(LocalDate.of(2026, 12, 8), TimelineMath.journalDay(Instant.ofEpochMilli(at).atZone(zone)))
    }
    private fun card(id: String, start: Long, title: String = "合成筆記") = JSONObject()
        .put("id", id).put("start_ms", start).put("end_ms", start + 100)
        .put("title", title).put("summary", "摘要 %_ 不作萬用字元").put("app", "org.example.Notes").put("category", "work")

    @Test fun rawLocalCaptureIsNeverPartOfCardSearch() {
        val raw = card("capture-raw", 10).put("summary", "raw-only-needle").put("local_record", true)
        for (query in listOf("raw-only-needle", "Notes", "合成")) {
            assertTrue(TimelineSearch.localPage(listOf(raw), 0, 1000, TimelineSearch.Request(query, null)).cards.isEmpty())
        }
    }

    @Test fun editingTheFiftyThirdResultRetainsLoadedResultsAndUsesPendingFields() {
        val rows = (0..52).map { card("id-$it", it.toLong()) }
        val edit = JSONObject().put("id", "id-52").put("title", "合成：手機修正").put("summary", "摘要").put("category", "learning")
        val updated = TimelineSearch.applyEdit(rows, edit, TimelineSearch.Request("合成", null))
        assertEquals(53, updated.size)
        assertEquals("合成：手機修正", updated.last().getString("title"))
        assertTrue(updated.last().getBoolean("pending_edit"))
        assertEquals("合成筆記", rows.last().getString("title"))
        val fresh = JSONObject().put("cards", JSONArray(rows))
        val pending = JournalQueue.Entry("q_1", JSONObject().put("path", "/v1/cards").put("body", edit))
        val visible = PendingCardEdits.overlay(fresh, "/v1/timeline?from_ms=0&to_ms=1000", listOf(pending)).getJSONArray("cards")
        val corrected = (0 until visible.length()).map(visible::getJSONObject).filter { TimelineSearch.matches(it, TimelineSearch.Request("手機修正", "learning")) }
        assertEquals(listOf("id-52"), corrected.map { it.getString("id") })
        assertEquals("/v1/activities?from_ms=0&to_ms=1000&limit=49", TimelineSearch.path(0, 1000, TimelineSearch.Request("手機修正", "learning"), 49, false))
    }

    @Test fun savedSearchUsesLiteralUnicodeFieldsFiltersAndStablePages() {
        val rows = (0..51).map { card("id-${it.toString().padStart(2, '0')}", 10) }.reversed()
        val first = TimelineSearch.localPage(rows, 0, 1000, TimelineSearch.Request("合成", "work"))
        assertEquals(50, first.cards.size)
        assertEquals("id-00", first.cards.first().getString("id"))
        val last = TimelineSearch.localPage(rows, 0, 1000, TimelineSearch.Request("合成", "work", first.cursor))
        assertEquals(listOf("id-50", "id-51"), last.cards.map { it.getString("id") })
        assertNull(last.cursor)
        assertEquals(52, first.scanned + last.scanned)
        assertEquals(50, TimelineSearch.localPage(rows, 0, 1000, TimelineSearch.Request("NOTES", null)).cards.size)
        assertTrue(TimelineSearch.localPage(rows, 0, 1000, TimelineSearch.Request("不存在", null)).cards.isEmpty())
        assertTrue(TimelineSearch.localPage(rows, 0, 1000, TimelineSearch.Request("合成", "rest")).cards.isEmpty())
        assertEquals(1, TimelineSearch.localPage(listOf(card("literal", 10)), 0, 1000, TimelineSearch.Request("%_", null)).cards.size)
    }

    @Test fun clippedCopiesKeepStoredKeyOrderAndHalfOpenWindow() {
        val crossing = card("crossing", 100).put("stored_start_ms", 1)
        val later = card("later", 50)
        val page = TimelineSearch.localPage(listOf(later, crossing, card("edge", 200)), 100, 200, TimelineSearch.Request("合成", null), 1)
        assertEquals("crossing", page.cards.single().getString("id"))
        assertEquals(1L, page.cursor!!.startMs)
        val next = TimelineSearch.localPage(listOf(later, crossing), 100, 200, TimelineSearch.Request("合成", null, page.cursor))
        assertEquals("later", next.cards.single().getString("id"))
        assertEquals(100L, next.cards.single().getLong("start_ms"))
    }
    @Test fun blankQueryIsOmittedAndWhitespaceIsTrimmed() {
        assertNull(TimelineSearch.normalizeQuery("   "))
        assertEquals("閱讀 報告", TimelineSearch.normalizeQuery("  閱讀 報告  "))
    }

    @Test fun queryLengthUsesCodePoints() {
        assertEquals("😀".repeat(100), TimelineSearch.normalizeQuery("😀".repeat(100)))
        runCatching { TimelineSearch.normalizeQuery("😀".repeat(101)) }
            .onSuccess { error("expected a length failure") }
            .onFailure { assertTrue(it is IllegalArgumentException) }
    }

    @Test fun pathEncodesQueryCategoryAndCursorWithoutRawSpaces() {
        val path = TimelineSearch.path(10, 20, TimelineSearch.Request(
            query = "報告 1+1",
            category = "news_reading",
            cursor = TimelineSearch.Cursor(30, "id/with space", 7),
        ))
        assertEquals(
            "/v1/activities?from_ms=10&to_ms=20&limit=50&q=%E5%A0%B1%E5%91%8A%201%2B1&category=news_reading" +
                "&after_start_ms=30&after_id=id%2Fwith%20space&epoch=7",
            path,
        )
    }
}
