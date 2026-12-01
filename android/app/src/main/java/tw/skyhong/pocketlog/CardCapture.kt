package tw.skyhong.pocketlog

import org.json.JSONObject

internal object CardCapture {
    fun timelineEntry(card: JSONObject): TimelineMath.TimelineEntry {
        val span = TimelineMath.Interval(card.getLong("start_ms"), card.getLong("end_ms"))
        val canGroup = card.optString("source") == "app_only" &&
            !card.optBoolean("pending_edit") && span.end - span.start <= 120_000
        return TimelineMath.TimelineEntry(span, canGroup)
    }

    fun gaps(card: JSONObject): List<TimelineMath.Interval> {
        val gaps = card.optJSONArray("capture_gaps") ?: return emptyList()
        val from = card.getLong("start_ms")
        val to = card.getLong("end_ms")
        return (0 until gaps.length()).mapNotNull { index ->
            val item = gaps.optJSONObject(index) ?: return@mapNotNull null
            val start = maxOf(from, item.optLong("start_ms", to))
            val end = minOf(to, item.optLong("end_ms", from))
            TimelineMath.Interval(start, end).takeIf { start < end }
        }.sortedBy { it.start }
    }

    fun intervals(card: JSONObject): List<TimelineMath.Interval> = buildList {
        var start = card.getLong("start_ms")
        for (gap in gaps(card)) {
            if (gap.start > start) add(TimelineMath.Interval(start, gap.start))
            start = maxOf(start, gap.end)
        }
        val end = card.getLong("end_ms")
        if (start < end) add(TimelineMath.Interval(start, end))
    }

    fun duration(ms: Long): String {
        val seconds = ms / 1000
        if (ms > 0 && seconds == 0L) return "不到 1 秒"
        val minutes = seconds / 60
        return listOfNotNull(
            "$minutes 分".takeIf { minutes > 0 },
            "${seconds % 60} 秒".takeIf { seconds % 60 > 0 || minutes == 0L },
        ).joinToString(" ")
    }
}
