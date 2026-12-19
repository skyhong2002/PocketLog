package tw.skyhong.pocketlog

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

object RetryPolicy {
    /** On this boot, wall-clock changes cannot bypass or prolong a server delay. Legacy
     * and rebooted timers use wall time, discarding impossible deadlines over one day away. */
    internal fun deadline(wall: Long, elapsed: Long, sameBoot: Boolean, now: Long, uptime: Long): Long {
        val remaining = if (sameBoot) elapsed - uptime else wall - now
        return if (remaining in 1..RecordingRules.RAW_TTL) now + remaining else 0L
    }

    fun permanent(status: Int) = status in 400..499 && status !in setOf(408, 425, 429)
    fun parseDelay(value: String, now: Long = System.currentTimeMillis()): Long {
        val seconds = value.trim().toLongOrNull()
        val delay = if (seconds != null) seconds.coerceIn(1, 86400) * 1000 else
            runCatching { ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - now }.getOrDefault(60_000)
        return delay.coerceIn(1000, 86_400_000)
    }
}
