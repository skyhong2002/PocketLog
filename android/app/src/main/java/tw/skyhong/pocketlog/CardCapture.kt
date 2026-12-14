package tw.skyhong.pocketlog

import org.json.JSONObject

internal object CardCapture {
    fun categoryIntervals(cards: List<JSONObject>, from: Long = Long.MIN_VALUE, to: Long = Long.MAX_VALUE) =
        TimelineMath.categoryIntervals(cards.flatMap { card ->
            val source = card.optString("source")
            val priority = when {
                source == "user" -> 3
                card.optBoolean("screen_derived") -> 2
                source == "ai" || source == "local_excerpt" -> 1
                else -> 0
            }
            intervals(card).mapNotNull {
                val start = maxOf(from, it.start); val end = minOf(to, it.end)
                if (start >= end) null else TimelineMath.CategoryInterval(start, end, card.getString("category"), priority, card.getString("id"))
            }
        })

    /** Non-destructive playback ranges. See journal::replay_availability and replayParts. */
    fun replayParts(card: JSONObject): List<TimelineMath.Interval> {
        val from = card.getLong("start_ms")
        val length = card.getLong("end_ms") - from
        val maximum = 30 * 60_000L
        if (length <= maximum || length > 25 * 3_600_000L) return emptyList()
        val count = ((length + maximum - 1) / maximum).toInt()
        return List(count) { i -> TimelineMath.Interval(from + length * i / count, from + length * (i + 1) / count) }
    }

    /** Only validated pictures known to belong outside this linked card. */
    fun excludes(card: JSONObject, captureId: String?): Boolean {
        val hints = card.optJSONArray("replay_exclusions") ?: return false
        if (!card.optBoolean("replay_linked") || captureId.isNullOrBlank()) return false
        val digest = RecordingRules.digest(card.getString("id") + "\n" + captureId)
        return (0 until minOf(256, hints.length())).any { hints.optString(it) == digest }
    }

    fun withoutReplayHints(data: JSONObject): JSONObject {
        val cards = data.optJSONArray("cards") ?: return data
        if ((0 until cards.length()).none { cards.optJSONObject(it)?.has("replay_exclusions") == true }) return data
        return JSONObject(data.toString()).apply {
            val copy = getJSONArray("cards")
            for (i in 0 until copy.length()) copy.optJSONObject(i)?.remove("replay_exclusions")
        }
    }

    fun timelineEntry(card: JSONObject): TimelineMath.TimelineEntry {
        val span = TimelineMath.Interval(card.getLong("start_ms"), card.getLong("end_ms"))
        val canGroup = card.optString("source") != "user" && !card.optBoolean("pending_edit") &&
            gaps(card).none { it.end - it.start >= 15 * 60_000 } && span.end - span.start <= 30 * 60_000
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

    // A different app may cover the gap in one visit. Check the merged
    // playback scope, and leave clipped starts and ends to the range label.
    fun hasReplayGap(scope: JSONObject, first: Long, last: Long) = gaps(scope).any {
        first < it.start && it.end <= last && it.end - it.start >= ReplayTimeline.GAP_MS
    }

    // A group can include other apps and overlapping intervals. Counting
    // every candidate, even twice, can only make this hint more conservative.
    fun sparsePeriod(cards: List<JSONObject>, first: Long, last: Long): Boolean {
        if (cards.size == 1) return cards.first().optBoolean("phone_sparse")
        if (last <= first || cards.any { !it.has("phone_candidate_limit") }) return false
        val maximum = cards.sumOf { it.getInt("phone_candidate_limit").toLong() }
        return maximum >= 2 && last - first >= (maximum - 1) * 60_000L
    }

    /** A period gallery covers recorded instants only. Activity-specific source links stay on each record. */
    fun periodScope(cards: List<JSONObject>, title: String): JSONObject? {
        val ranges = cards.flatMap(::intervals).sortedBy { it.start }
        val first = ranges.firstOrNull() ?: return null
        var end = first.end
        val gaps = org.json.JSONArray()
        for (range in ranges.drop(1)) {
            if (end < range.start) gaps.put(JSONObject().put("start_ms", end).put("end_ms", range.start))
            end = maxOf(end, range.end)
        }
        return JSONObject().put("start_ms", first.start).put("end_ms", end).put("capture_gaps", gaps)
            .put("screen_derived", true).put("title", title)
            .put("replay_activities", org.json.JSONArray(cards)).apply {
                // Keep the earliest verified member's read-order hint across
                // grouping. The player rechecks every file against this scope.
                cards.mapNotNull { member ->
                    val at = member.optLong("phone_probe_ms", member.optLong("phone_first_ms", Long.MIN_VALUE))
                    at.takeIf { intervals(member).any { span -> at in span.start until span.end } }
                }.minOrNull()?.let { put("phone_probe_ms", it) }
                val ids = cards.map { it.optString("id") }
                if (ids.all { it.isNotBlank() }) put("replay_members", org.json.JSONArray(ids))
            }
    }

    /** Activity copy already available to the reader. Avoid guessing when visits overlap. */
    fun replayDescription(card: JSONObject, at: Long, app: String, appName: String): String? {
        val members = card.optJSONArray("replay_activities")
        val candidates = if (members == null) sequenceOf(card) else (0 until members.length()).asSequence()
            .mapNotNull(members::optJSONObject)
        val match = candidates.singleOrNull { member ->
            member.optString("app") == app && intervals(member).any { at in it.start until it.end }
        } ?: return null
        if (match.optString("source") == "app_only") return null
        val title = match.optString("title").takeUnless { it == app || it == appName }
        val text = listOfNotNull(title, match.optString("summary")).filter { it.isNotBlank() }.distinct().joinToString("，")
        return TimelineReading.spokenSummary(text).takeIf { it.isNotBlank() }?.let { "活動說明，$it" }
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
