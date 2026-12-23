package tw.skyhong.pocketlog

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.roundToInt

/** Pure timeline arithmetic shared by native views; no Android types so it stays unit-testable. */
object TimelineMath {
    const val DAY_START_HOUR = 4
    // The server keeps the journal permanently; navigation is bounded only to keep pickers sane.
    const val HISTORY_DAYS = 3650L
    // The overview endpoint accepts at most 30 days per request.
    const val OVERVIEW_DAYS = 28L

    data class Interval(val start: Long, val end: Long)
    data class CategoryInterval(val start: Long, val end: Long, val category: String, val priority: Int, val id: String)

    /** Give each instant to the highest-priority activity, matching the overview endpoint. */
    fun categoryIntervals(intervals: List<CategoryInterval>): List<CategoryInterval> {
        data class Edge(val at: Long, val index: Int, val starts: Boolean)
        val ranked = intervals.filter { it.end > it.start }.sortedWith(
            compareByDescending<CategoryInterval> { it.priority }.thenByDescending { it.start }.thenByDescending { it.id }
        )
        val edges = ranked.flatMapIndexed { index, interval ->
            listOf(Edge(interval.start, index, true), Edge(interval.end, index, false))
        }.sortedBy { it.at }
        val active = java.util.TreeSet<Int>()
        val result = mutableListOf<CategoryInterval>()
        var previous = edges.firstOrNull()?.at ?: return emptyList()
        for ((at, index, starts) in edges) {
            if (at > previous && active.isNotEmpty()) {
                val winner = ranked[active.first()]
                val last = result.lastOrNull()
                if (last != null && last.end == previous && last.category == winner.category) {
                    result[result.lastIndex] = last.copy(end = at)
                } else {
                    result.add(winner.copy(start = previous, end = at))
                }
            }
            if (starts) active.add(index) else active.remove(index)
            previous = at
        }
        return result
    }

    fun journalDay(now: ZonedDateTime = ZonedDateTime.now()): LocalDate =
        if (now.hour < DAY_START_HOUR) now.toLocalDate().minusDays(1) else now.toLocalDate()

    fun dayStart(day: LocalDate, zone: ZoneId): Long = day.atTime(DAY_START_HOUR, 0).atZone(zone).toInstant().toEpochMilli()

    fun dayLength(day: LocalDate, zone: ZoneId): Long = dayStart(day.plusDays(1), zone) - dayStart(day, zone)

    /** A shared clock axis is truthful only when every displayed journal day lasts 24 hours. */
    fun weekUsesProgressAxis(firstDay: LocalDate, zone: ZoneId): Boolean =
        (0L..6L).any { dayLength(firstDay.plusDays(it), zone) != 86_400_000L }

    /** Position within this actual local journal day, including 23/25-hour DST boundaries. */
    fun dayFraction(day: LocalDate, zone: ZoneId, at: Long): Float =
        ((at - dayStart(day, zone)).toDouble() / dayLength(day, zone)).coerceIn(0.0, 1.0).toFloat()

    /** Journal window [04:00, next 04:00) clipped to now, so future time is never requested. */
    fun window(first: LocalDate, days: Long, zone: ZoneId, now: Long): Pair<Long, Long> =
        dayStart(first, zone) to minOf(dayStart(first.plusDays(days), zone), now)

    /** zh-TW day label, e.g. `11月16日（週一）`. */
    fun dayLabel(day: LocalDate): String = "${day.monthValue}月${day.dayOfMonth}日（${WEEKDAYS[day.dayOfWeek.value - 1]}）"
    /** Week range, e.g. `11月16日 – 22日`, or `11月30日 – 12月6日` across months. */
    fun weekLabel(first: LocalDate): String {
        val last = first.plusDays(6)
        return "${first.monthValue}月${first.dayOfMonth}日 – " + (if (last.monthValue == first.monthValue) "" else "${last.monthValue}月") + "${last.dayOfMonth}日"
    }
    fun weekdayShort(day: LocalDate): String = WEEKDAYS[day.dayOfWeek.value - 1]
    /** `16:00–16:14 · 14 分`; a range inside one minute shows only its start: `01:26 · 不到 1 分`. */
    fun rangeLabel(startClock: String, endClock: String, ms: Long): String =
        (if (ms < 60_000 || startClock == endClock) startClock else "$startClock–$endClock") + " · " + duration(ms)
    data class TimelineEntry(val interval: Interval, val canGroup: Boolean)

    /** Split each run into balanced reading periods, keeping whole original records and real gaps. */
    fun displayGroups(entries: List<TimelineEntry>): List<List<Int>> {
        val minute = 60_000L
        val minimum = 15 * minute
        val maximum = 30 * minute
        val groups = mutableListOf<List<Int>>()
        var start = 0
        while (start < entries.size) {
            var stop = start + 1
            var runEnd = entries[start].interval.end
            while (entries[start].canGroup && stop < entries.size && entries[stop].canGroup &&
                entries[stop].interval.start - runEnd < minimum) {
                runEnd = maxOf(runEnd, entries[stop].interval.end)
                stop++
            }
            if (runEnd - entries[start].interval.start <= maximum || start + 1 == stop) {
                groups += (start until stop).toList()
            } else {
                // Choose cuts for the entire run. A locally balanced first cut can strand
                // a short period later, e.g. 15 + 4 + 12 + 19 minutes. Prefer fewer short
                // periods, then fewer cuts, then more even spans.
                val n = stop - start
                val short = IntArray(n + 1)
                val count = IntArray(n + 1)
                val cost = LongArray(n + 1)
                val cut = IntArray(n)
                for (i in n - 1 downTo 0) {
                    val from = entries[start + i].interval.start
                    var until = from
                    for (j in i + 1..n) {
                        until = maxOf(until, entries[start + j - 1].interval.end)
                        val length = until - from
                        if (length > maximum && j > i + 1) break
                        val shorts = short[j] + if (length < minimum) 1 else 0
                        val groupsNeeded = count[j] + 1
                        val score = cost[j] + length * length
                        if (cut[i] == 0 || shorts < short[i] || (shorts == short[i] &&
                            (groupsNeeded < count[i] || (groupsNeeded == count[i] && score < cost[i])))) {
                            short[i] = shorts
                            count[i] = groupsNeeded
                            cost[i] = score
                            cut[i] = j
                        }
                    }
                }
                var i = 0
                while (i < n) {
                    groups += (start + i until start + cut[i]).toList()
                    i = cut[i]
                }
            }
            start = stop
        }
        return groups
    }

    data class AxisGeometry(val ticks: List<Int>, val blocks: List<Int>)

    /** Place readable cards within their start hour, extending that hour only when needed. */
    fun readableAxis(ticks: List<Long>, blocks: List<Pair<Interval, Int>>, scale: Int, inset: Int, gap: Int): AxisGeometry {
        val positions = mutableListOf<Int>()
        val starts = mutableListOf<Int>()
        var top = inset
        var index = 0
        ticks.zipWithNext().forEach { (from, to) ->
            starts.add(top)
            var free = top + gap
            while (index < blocks.size && blocks[index].first.start < to) {
                val (interval, height) = blocks[index++]
                val at = maxOf(free, top + timeOffset(from, interval.start, scale))
                positions.add(at)
                free = at + height + gap
            }
            top = maxOf(free, top + timeOffset(from, to, scale))
        }
        starts.add(top)
        return AxisGeometry(starts, positions)
    }

    /** The hours worth drawing: from the one where the day's first record starts to the one where its last record ends. */
    fun recordedHours(ticks: List<Long>, records: List<Interval>): List<Long> {
        if (records.isEmpty() || ticks.size < 2) return ticks
        val first = ticks.indexOfLast { it <= records.minOf(Interval::start) }.coerceIn(0, ticks.size - 2)
        val end = records.maxOf(Interval::end)
        val last = ticks.indexOfFirst { it >= end }.let { if (it < 0) ticks.lastIndex else it }.coerceAtLeast(first + 1)
        return ticks.subList(first, last + 1)
    }

    /** Elapsed time on a linear axis, including across midnight and DST changes. */
    fun timeOffset(from: Long, at: Long, hourHeight: Int): Int =
        ((at - from).coerceAtLeast(0).toDouble() * hourHeight / 3_600_000).roundToInt()

    /** Compact hours for the week bars: `4.1 時`. */
    fun hours(ms: Long): String = "%.1f 時".format(java.util.Locale.ROOT, ms.coerceAtLeast(0) / 3_600_000.0)
    private val WEEKDAYS = listOf("週一", "週二", "週三", "週四", "週五", "週六", "週日")
    fun weekStart(day: LocalDate): LocalDate = day.minusDays((day.dayOfWeek.value - DayOfWeek.MONDAY.value).toLong())

    fun inHistory(day: LocalDate, today: LocalDate): Boolean = day <= today && day >= today.minusDays(HISTORY_DAYS)

    /** Longest continuous span after merging touching or overlapping intervals. */
    fun longestMerged(intervals: List<Interval>): Long {
        var longest = 0L; var start = 0L; var end = Long.MIN_VALUE
        for (item in intervals.sortedBy { it.start }) {
            if (item.start > end) { start = item.start; end = item.end } else end = maxOf(end, item.end)
            longest = maxOf(longest, end - start)
        }
        return longest
    }

    /** Union length, so overlapping cards are not double counted in a "tracked" total. */
    fun covered(intervals: List<Interval>): Long {
        var total = 0L; var start = 0L; var end = Long.MIN_VALUE
        for (item in intervals.sortedBy { it.start }) {
            if (item.start > end) { if (end > start) total += end - start; start = item.start; end = item.end } else end = maxOf(end, item.end)
        }
        if (end > start) total += end - start
        return total
    }

    /** Elapsed coverage inside one journal day, including variable-length DST days. */
    fun coveredInDay(day: LocalDate, zone: ZoneId, intervals: List<Interval>): Long {
        val start = dayStart(day, zone)
        val end = dayStart(day.plusDays(1), zone)
        return covered(intervals.map { Interval(maxOf(it.start, start), minOf(it.end, end)) })
    }

    fun duration(ms: Long): String {
        val minutes = (ms.coerceAtLeast(0) + 30_000) / 60_000
        return when {
            ms < 60_000 -> "不到 1 分"
            minutes < 60 -> "$minutes 分"
            minutes % 60 == 0L -> "${minutes / 60} 小時"
            else -> "${minutes / 60} 小時 ${minutes % 60} 分"
        }
    }

    /** Fraction for progress bars; zero goals render as "no goal" rather than dividing by zero. */
    fun progress(value: Long, goal: Long): Float = if (goal <= 0) 0f else (value.toFloat() / goal).coerceIn(0f, 1f)
}
