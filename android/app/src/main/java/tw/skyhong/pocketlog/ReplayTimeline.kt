package tw.skyhong.pocketlog

/**
 * Maps capture times onto one continuous playback clock, so every source plays like the same video.
 * A typical period plays as a time-lapse at four captures per second. Short clips slow down
 * so even a single moment is readable. Web `replayTimeline` uses the same rules.
 */
internal class ReplayTimeline(ats: List<Long>, reading: Boolean = false) {
    private val starts: LongArray
    val duration: Long
    /** Frame under each quarter of the rail. A time-lapse can skip entire minutes. */
    val captureQuarters: List<Int>
    // One marker per 5% of the rail at most. Count every interval for
    // the spoken summary even when several markers would overlap.
    val gapMarkers: List<Int>
    val gapCount: Int
    val longestGap: Int?
    val size = ats.size
    val chapters = chapterStarts(ats)
    val jumpMs get() = if (duration < 15_000L) 1_000L else 5_000L

    init {
        starts = LongArray(ats.size)
        var clock = 0L
        for (i in ats.indices) {
            starts[i] = clock
            // Let the viewer settle on the first picture, then ease into
            // 40× without retiming earlier pictures as the index grows.
            // Add the opening allowance after rounding up each interval so
            // splitting a gap across two captures cannot shorten the clip.
            clock += when {
                reading -> 2000L
                i == 0 -> 1000L
                else -> {
                    val interval = ((ats[i] - ats[i - 1]).coerceIn(5_000L, 40_000L) + 39L) / 40L
                    minOf(1000L, interval + (openingMs.getOrNull(i - 1) ?: 0L))
                }
            }
        }
        duration = clock
        val markers = mutableMapOf<Int, Int>()
        var count = 0
        var longest: Int? = null
        fun gap(i: Int) = ats[i] - ats[i - 1]
        for (i in 1 until size) {
            if (gap(i) < GAP_MS) continue
            count++
            if (longest == null || gap(i) > gap(longest)) longest = i
            val bucket = (20 * starts[i] / duration).toInt()
            val prior = markers[bucket]
            if (prior == null || gap(i) > gap(prior)) markers[bucket] = i
        }
        gapCount = count
        longestGap = longest
        gapMarkers = markers.values.toList()
        captureQuarters = if (size < 3) emptyList() else (1..3).map { frameAt(duration * it / 4) }
            .takeIf { indices -> indices.distinctBy { ats[it] / 60_000 }.size == 3 }.orEmpty()
    }

    fun startOf(index: Int): Long = starts[index.coerceIn(0, size - 1)]

    fun fractionAt(position: Long): Double {
        val index = frameAt(position)
        return (position - starts[index]).toDouble() / holdAt(index)
    }

    fun resumeAt(index: Int, fraction: Double): Long {
        val hold = holdAt(index)
        return startOf(index) + Math.round(fraction * hold).coerceIn(0, hold - 1)
    }

    /** Transfer a position between indexes without resetting the clock within the same moment. */
    fun transfer(position: Long, updated: ReplayTimeline, target: Int, advanceAtEnd: Boolean = true): Long {
        val index = frameAt(position)
        if (!advanceAtEnd && position >= duration && target < updated.size - 1) {
            return updated.startOf(target + 1) - 1
        }
        val offset = (position - starts[index]).coerceIn(0, holdAt(index))
        return updated.startOf(target) + offset * updated.holdAt(target) / holdAt(index)
    }

    // Wait one picture at the current speed before bypassing a stalled
    // request during playback. Explicit seeks keep their exact target.
    fun stallMs(index: Int, rate: Float) = (holdAt(index) / rate).toLong().coerceIn(250L, 900L)

    private fun holdAt(index: Int) = (starts.getOrNull(index + 1) ?: duration) - starts[index]

    /** The frame on screen at playback position [position]; clamps to the first and last frame. */
    fun frameAt(position: Long): Int {
        if (size == 0) return -1
        var low = 0
        var high = size - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (starts[mid] <= position) low = mid else high = mid - 1
        }
        return low
    }

    companion object {
        const val GAP_MS = 60_000L
        private val openingMs = longArrayOf(500, 300, 150, 50)

        /** Navigation only. Keep the original activity, scope, gaps and playback clock intact. */
        private fun chapterStarts(ats: List<Long>): List<Int> = buildList {
            val minimum = 15 * 60_000L
            val maximum = minimum * 2
            if (ats.isEmpty() || ats.last() - ats.first() <= maximum) return@buildList
            var first = 0
            for (end in 1..ats.size) {
                if (end < ats.size && ats[end] - ats[end - 1] < minimum) continue
                // Balance a long run, e.g. 45 minutes becomes two roughly equal parts.
                // The last capture belongs to the last part, never to an extra sliver.
                val span = ats[end - 1] - ats[first]
                val parts = (span + maximum - 1).div(maximum).coerceAtLeast(1)
                add(first)
                var part = 1L
                for (i in first + 1 until end) {
                    if (part < parts && (ats[i] - ats[first]) * parts >= span * part) {
                        add(i)
                        part++
                    }
                }
                first = end
            }
        }

        /** 「0:07」, 「12:30」, 「1:02:03」. */
        fun clock(ms: Long): String {
            val total = (ms.coerceAtLeast(0) / 1000)
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return if (h > 0) "%d:%02d:%02d".format(java.util.Locale.ROOT, h, m, s)
            else "%d:%02d".format(java.util.Locale.ROOT, m, s)
        }

        // Use duration units to distinguish the track from HH:mm capture times.
        fun playbackTime(ms: Long): String {
            val seconds = ms.coerceAtLeast(0) / 1000
            return when {
                seconds < 60 -> "$seconds 秒"
                seconds < 3600 -> "${seconds / 60}分${(seconds % 60).toString().padStart(2, '0')}秒"
                else -> clock(ms)
            }
        }

        /** Spoken form for TalkBack: 「1 分 5 秒」. */
        fun spoken(ms: Long): String {
            val total = ms.coerceAtLeast(0) / 1000
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return buildString {
                if (h > 0) append("$h 小時 ")
                if (h > 0 || m > 0) append("$m 分 ")
                append("$s 秒")
            }
        }

        fun speedLabel(speed: Float): String = if (speed % 1f == 0f) "${speed.toInt()}×" else "$speed×"
    }
}
