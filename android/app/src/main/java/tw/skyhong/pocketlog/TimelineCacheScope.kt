package tw.skyhong.pocketlog

import java.time.Instant
import java.time.ZoneId

/** Native day/week reads share bounded snapshots; arbitrary queries keep their exact identity. */
internal data class TimelineCacheScope(val key: String, val from: Long? = null, val to: Long? = null) {
    fun accepts(cachedTo: Long?): Boolean = from == null || (cachedTo != null && cachedTo > from && cachedTo <= requireNotNull(to))

    companion object {
        fun forPath(path: String, zone: ZoneId = ZoneId.systemDefault(), now: Long = System.currentTimeMillis()): TimelineCacheScope {
            val exact = TimelineCacheScope(path)
            val match = Regex("^/v1/(timeline|overview)\\?from_ms=([0-9]+)&to_ms=([0-9]+)$").matchEntire(path) ?: return exact
            val kind = match.groupValues[1]
            val from = match.groupValues[2].toLongOrNull() ?: return exact
            val to = match.groupValues[3].toLongOrNull() ?: return exact
            val day = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
            if (from != TimelineMath.dayStart(day, zone)) return exact
            var end = TimelineMath.dayStart(day.plusDays(1), zone)
            if (to <= from || to > now) return exact
            val today = TimelineMath.journalDay(Instant.ofEpochMilli(now).atZone(zone))
            val weekly = kind == "overview" && to > end && day == TimelineMath.weekStart(day)
            if (weekly) end = TimelineMath.dayStart(day.plusDays(7), zone)
            if (to > end || (to != end && if (weekly) TimelineMath.weekStart(today) != day else day != today)) return exact
            return TimelineCacheScope("$kind-${if (weekly) "week" else "day"}:$from:$end", from, to)
        }
    }
}
