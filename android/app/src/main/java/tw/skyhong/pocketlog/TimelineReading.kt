package tw.skyhong.pocketlog

import java.net.ConnectException
import java.net.SocketTimeoutException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Pure wording and selection rules for the round-6 reading model (docs/ux/timeline-review/round6/DESIGN.md).
 * No Android types, so the shared vocabulary stays unit-testable.
 */
object TimelineReading {
    /** At most this many earlier saved days are inspected for 前往最近有記錄的一天. */
    const val NEAREST_LOOKBACK_DAYS = 7L
    const val WIDEST_SEARCH_DAYS = 30L

    // ------------------------------------------------------------ status banner (component 2)

    /** Priority order: the first matching state is the only one shown. */
    enum class Banner { ERROR, OFFLINE, PARTIAL, LOADING, PENDING }

    data class BannerInputs(
        /** Short reason when the server read failed but something is still shown. */
        val error: String? = null,
        val offline: Boolean = false,
        val partial: Boolean = false,
        val loading: Boolean = false,
        val pendingEdits: Int = 0,
    )

    data class BannerState(val kind: Banner, val text: String, val detail: String? = null, val action: String? = null)

    fun banner(dayLabel: String, inputs: BannerInputs): BannerState? = when {
        inputs.error != null -> BannerState(Banner.ERROR, "無法載入 $dayLabel", inputs.error, "重試")
        inputs.offline -> BannerState(Banner.OFFLINE, "目前離線：只顯示手機上已保存的記錄", action = "重試連線")
        inputs.partial -> BannerState(Banner.PARTIAL, PARTIAL_DAY, action = RELOAD)
        inputs.loading -> BannerState(Banner.LOADING, "正在載入 $dayLabel…")
        inputs.pendingEdits > 0 -> BannerState(Banner.PENDING, "${inputs.pendingEdits} 項修改待同步")
        else -> null
    }

    const val PARTIAL_DAY = "這天只載入了一部分，統計是下限"
    const val RELOAD = "重新載入"

    /** Review partial banner: the day view reuses the timeline wording, the week counts its partial days. */
    fun reviewPartialBanner(partialDays: Int, weekly: Boolean): BannerState? = when {
        partialDays <= 0 -> null
        weekly -> BannerState(Banner.PARTIAL, "這週有 $partialDays 天只載入了一部分，統計是下限", action = RELOAD)
        else -> BannerState(Banner.PARTIAL, PARTIAL_DAY, action = RELOAD)
    }

    /**
     * Label for a view built from the phone's saved copy. 「離線」 only when the network is really down
     * (or no server is configured); with the network up the server failed to answer.
     */
    fun savedCopyLabel(serverDown: Boolean): String = if (serverDown) "伺服器沒有回應 · 手機已保存" else "離線 · 手機已保存"

    /** Review screen equivalent of [savedCopyLabel]. */
    fun savedReviewNotice(serverDown: Boolean): String =
        if (serverDown) "伺服器沒有回應：顯示手機上的副本。" else "離線中：顯示手機上的副本。"

    /** One-line reason for 無法載入; null means the caller's detailed explanation is more useful (keys, TLS…). */
    fun failureReason(error: Throwable, networkDown: Boolean): String? = when {
        networkDown -> "目前離線"
        error is SocketTimeoutException || error is ConnectException -> "伺服器沒有回應"
        error is ApiFailure && error.status in 500..599 -> "伺服器沒有回應"
        else -> null
    }

    // ------------------------------------------------------------ empty day (component 6)

    /** Journal day (04:00 boundary) that contains [at]. */
    fun timelineDay(at: Long, zone: ZoneId): LocalDate = TimelineMath.journalDay(Instant.ofEpochMilli(at).atZone(zone))

    /**
     * Nearest earlier journal day that has at least one card among already known data. Unknown data
     * is never treated as an empty day: callers fall back to 看前一天 when this returns null.
     */
    fun nearestRecordedDay(selected: LocalDate, cardStarts: Iterable<Long>, zone: ZoneId,
                           earliest: LocalDate = selected.minusDays(NEAREST_LOOKBACK_DAYS)): LocalDate? =
        cardStarts.asSequence().map { timelineDay(it, zone) }.filter { it < selected && it >= earliest }.maxOrNull()

    // ------------------------------------------------------------ week rows (component 9)

    data class WeekDay(
        val date: LocalDate,
        val today: LocalDate,
        /** False when the day could not be read; unknown is never reported as zero. */
        val available: Boolean,
        val partial: Boolean,
        val recordedMs: Long,
        /** Top category labels; ties share the first place. */
        val topCategories: List<String> = emptyList(),
    )

    fun weekRowStatus(day: WeekDay): String = when {
        day.date > day.today -> "尚未到來"
        !day.available -> "暫時讀不到這天的記錄"
        day.partial -> "部分載入 · 至少 ${TimelineMath.duration(day.recordedMs)}"
        day.recordedMs <= 0L -> "沒有收到記錄（不代表沒有活動）"
        day.date == day.today -> "今天 · 累積中 ${TimelineMath.duration(day.recordedMs)}"
        day.topCategories.isEmpty() -> "已記錄 ${TimelineMath.duration(day.recordedMs)}"
        else -> "已記錄 ${TimelineMath.duration(day.recordedMs)} · 主要為${day.topCategories.joinToString("、")}"
    }

    data class WeekAverage(val days: Int, val averageMs: Long, val excludesToday: Boolean)

    /**
     * Average over complete past days only: today is still accumulating, partial days are lower bounds,
     * unreadable or unrecorded days are unknown, never zero. Null when nothing qualifies.
     */
    fun weekAverage(days: List<WeekDay>): WeekAverage? {
        val counted = days.filter { it.date < it.today && it.available && !it.partial && it.recordedMs > 0 }
        if (counted.isEmpty()) return null
        return WeekAverage(counted.size, counted.sumOf { it.recordedMs } / counted.size, days.any { it.date == it.today })
    }

    fun weekAverageText(average: WeekAverage): String =
        "${if (average.excludesToday) "平均（不含今天）" else "平均 "}${TimelineMath.duration(average.averageMs)} · " +
            "依 ${average.days} 天計算，不含未記錄及部分載入日"

    /** Past days and today open the timeline; future rows are not buttons. */
    fun weekRowOpens(day: WeekDay): Boolean = day.date <= day.today

    // ------------------------------------------------------------ search (component 8)

    fun searchHeading(count: Int): String = "找到 $count 張活動卡"

    /** 「在 12月8日 的時間軸」 when the 04:00 boundary puts a result on another timeline day than its date. */
    fun boundaryLabel(at: Long, zone: ZoneId): String? {
        val timeline = timelineDay(at, zone)
        return if (timeline == TimelineSearch.resultDate(at, zone)) null else "在 ${timeline.monthValue}月${timeline.dayOfMonth}日 的時間軸"
    }

    /** No results in a shorter range offers one wider, still bounded, search. */
    fun widerSearchDays(days: Long): Long? = if (days < WIDEST_SEARCH_DAYS) WIDEST_SEARCH_DAYS else null

    /** Note above saved-copy search results; 離線 only when the network is really down. */
    fun savedSearchNote(savedDays: Int, networkDown: Boolean): String =
        "${if (networkDown) "離線" else "伺服器沒有回應"} · 僅查手機已保存的 $savedDays 日；未下載的記錄不在結果中。"

    /** What an empty result offers: a wider online search, or (saved copy only) an honest note and no button. */
    data class NoResultsNext(val widerDays: Long? = null, val note: String? = null)

    fun noResultsNext(days: Long, savedOnly: Boolean, savedDays: Int, networkDown: Boolean): NoResultsNext = when {
        // A wider range cannot read more than the days already saved on the phone.
        savedOnly && networkDown -> NoResultsNext(note = "離線時只搜尋手機已保存的 $savedDays 日；連線後可搜尋更早的記錄")
        savedOnly -> NoResultsNext(note = "伺服器沒有回應，只搜尋了手機已保存的 $savedDays 日；稍後再搜尋可查更早的記錄")
        else -> NoResultsNext(widerDays = widerSearchDays(days))
    }

    // ------------------------------------------------------------ card accessibility (component 4)

    /** Spoken summary length; the full text stays in the detail sheet. */
    const val SPOKEN_SUMMARY_CHARS = 60

    /** First [SPOKEN_SUMMARY_CHARS] characters (code points, whitespace collapsed) plus 「…」 when cut. */
    fun spokenSummary(summary: String, max: Int = SPOKEN_SUMMARY_CHARS): String {
        val text = summary.replace(Regex("\\s+"), " ").trim()
        if (text.codePointCount(0, text.length) <= max) return text
        return text.substring(0, text.offsetByCodePoints(0, max)).trimEnd() + "…"
    }

    /** Card label: title, app, time · duration · category · badges, short summary, then trailing hints. */
    fun cardDescription(title: String, app: String?, meta: String, summary: String, trailing: List<String> = emptyList()): String =
        (listOfNotNull(title, app, meta, spokenSummary(summary)) + trailing).filter { it.isNotBlank() }.joinToString("，")

    // ------------------------------------------------------------ replay (component 5)

    /** Footer source switch, shared by the in-card replay and the detail sheet's 截圖 section. */
    fun replaySourceSwitch(phone: Boolean, offline: Boolean): String = when {
        phone && offline -> "伺服器截圖（需連線）"
        phone -> "改看伺服器截圖"
        else -> "改看手機截圖"
    }

    /** Primary 截圖 entry in the activity detail, same text for either source. */
    fun browseShots(count: Int, more: Boolean = false): String = "瀏覽 $count${if (more) "+" else ""} 張截圖"

    /** 「11:25:00 · 第 7 / 12 張」; `+` marks a total that is still being read. */
    fun replayPosition(time: String, number: Int, total: Int, complete: Boolean): String =
        "$time · 第 $number / $total${if (complete) "" else "+"} 張"
}
