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

    /**
     * Priority order: the first matching state is the only one shown. Pending local edits are not a
     * banner state: each edited card carries its own 「待同步」 chip, so the banner never appears or
     * disappears (shifting the reading position) when an edit is acknowledged.
     */
    enum class Banner { ERROR, SERVER_DOWN, OFFLINE, PARTIAL, LOADING }

    data class BannerInputs(
        /** Short reason when the read failed for a reason other than connectivity (keys, TLS…). */
        val error: String? = null,
        /** The server did not answer (network up); the phone's saved records are shown instead. */
        val serverDown: Boolean = false,
        val offline: Boolean = false,
        val partial: Boolean = false,
        val loading: Boolean = false,
    )

    data class BannerState(val kind: Banner, val text: String, val detail: String? = null, val action: String? = null)

    const val SERVER_DOWN = "伺服器沒有回應"
    const val SHOWING_SAVED = "先顯示手機上已保存的記錄"

    fun banner(dayLabel: String, inputs: BannerInputs): BannerState? = when {
        inputs.error != null -> BannerState(Banner.ERROR, "無法載入 $dayLabel", inputs.error, "重試")
        // Something is shown: a warning, not an error. 無法載入 is kept for a day that shows nothing.
        inputs.serverDown -> BannerState(Banner.SERVER_DOWN, SERVER_DOWN, SHOWING_SAVED, "重試")
        inputs.offline -> BannerState(Banner.OFFLINE, "目前離線：只顯示手機上已保存的記錄", action = "重試連線")
        inputs.partial -> BannerState(Banner.PARTIAL, PARTIAL_DAY, action = RELOAD)
        inputs.loading -> BannerState(Banner.LOADING, "正在載入 $dayLabel…")
        else -> null
    }

    /** Only a failure with nothing usable on screen is announced assertively in the error colour. */
    fun bannerIsError(state: BannerState?): Boolean = state?.kind == Banner.ERROR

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

    /** Checks for acknowledged card edits (「待同步」 chips) before giving up until resume or reload. */
    const val SYNCED_CHIPS_ATTEMPTS = 60

    /**
     * Delay before the next check for acknowledged card edits, or null to stop. Quick at first,
     * slower after a minute, 30 s while offline, and backing off after failed re-reads.
     */
    fun syncedChipsDelay(attempt: Int, networkDown: Boolean, failures: Int = 0): Long? = when {
        attempt >= SYNCED_CHIPS_ATTEMPTS -> null
        networkDown -> 30_000L
        failures > 0 -> minOf(3_000L shl minOf(failures, 5), 60_000L)
        attempt < 20 -> 3_000L
        else -> 15_000L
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

    /** 「前往最近有記錄的一天（12月5日）」, same as Web; the date part never breaks across lines. */
    fun nearestDayButton(nearest: LocalDate): String =
        "前往最近有記錄的一天（${unbreakable("${nearest.monthValue}月${nearest.dayOfMonth}日")}）"

    // ------------------------------------------------------------ day summary (component 3)

    const val NO_REPLAY_NOTE = "回放副本最多保留 24 小時，這天的卡片沒有回放"

    /** Use seconds when minute labels would hide two distinct endpoints. */
    fun phoneReplaySpan(first: String, last: String): String = when {
        first == last -> first
        first.take(5) == last.take(5) -> "$first–$last"
        else -> "${first.take(5)}–${last.take(5)}"
    }

    fun noPhoneReplay(enabled: Boolean) = if (enabled)
        "手機上沒有這天可播的畫面。離線回放最多保留最近 256 張、24 小時。每 10 秒一張約可回看 43 分鐘，頻繁切換 App 時會更短。"
    else "手機上沒有這天可播的畫面。離線回放未開啟，目前只能離線看待傳的截圖。開啟後，新截圖上傳後也會保留在手機。"

    fun noReplayNote(cards: Int, replayable: Int): String? = when {
        cards == 0 || replayable > 0 -> null
        else -> NO_REPLAY_NOTE
    }

    // ------------------------------------------------------------ line breaking

    const val NO_BREAK_SPACE = ' '
    const val WORD_JOINER = '⁠'

    /**
     * Keeps one short token (「24 小時」, 「0:31 · 從 0:05 繼續」, 「11:25:00」, 「12月10日（週四）」) on one line:
     * spaces become NO-BREAK SPACE (itself unbreakable on both sides) and a WORD JOINER goes between
     * any other adjacent characters unless both are ASCII letters or digits, which never break apart.
     * Use for visible text only; keep contentDescription plain.
     */
    fun unbreakable(token: String): String {
        val out = StringBuilder(token.length * 2)
        var previous = -1
        var index = 0
        while (index < token.length) {
            var code = token.codePointAt(index)
            index += Character.charCount(code)
            if (code == WORD_JOINER.code) continue
            if (code == ' '.code) code = NO_BREAK_SPACE.code
            val glue = previous >= 0 && previous != NO_BREAK_SPACE.code && code != NO_BREAK_SPACE.code &&
                !(asciiWord(previous) && asciiWord(code))
            if (glue) out.append(WORD_JOINER)
            out.appendCodePoint(code)
            previous = code
        }
        return out.toString()
    }

    private fun asciiWord(code: Int) = code in '0'.code..'9'.code || code in 'a'.code..'z'.code || code in 'A'.code..'Z'.code

    /** Tokens joined by 「 · 」: lines may break only between tokens. */
    fun keepTokens(vararg tokens: String): String = tokens.joinToString(" · ") { unbreakable(it) }

    /** Visible text back to plain wording (tests, labels). */
    fun plain(text: String): String = text.replace(WORD_JOINER.toString(), "").replace(NO_BREAK_SPACE, ' ')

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
        day.partial && day.recordedMs <= 0L -> "部分載入 · 時長未知"
        day.partial -> "部分載入 · 至少 ${TimelineMath.duration(day.recordedMs)}"
        day.recordedMs <= 0L -> "沒有收到記錄（不代表沒有活動）"
        day.date == day.today -> "今天 · 累積中 ${TimelineMath.duration(day.recordedMs)}"
        day.topCategories.isEmpty() -> "已記錄 ${TimelineMath.duration(day.recordedMs)}"
        else -> "已記錄 ${TimelineMath.duration(day.recordedMs)} · ${topCategoryText(day.topCategories)}"
    }

    /** Shared tie rule (Web uses the same): one → 主要為X, two tied → X、Y 並列最多, more → n 類時間相同. */
    fun topCategoryText(top: List<String>): String = when (top.size) {
        0 -> ""
        1 -> "主要為${top[0]}"
        2 -> "${top[0]}、${top[1]} 並列最多"
        else -> "${top.size} 類時間相同"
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

    /** Results read newest first (same as Web): later start first, so date groups also descend. */
    fun <T> newestFirst(items: List<T>, start: (T) -> Long, id: (T) -> String): List<T> =
        items.sortedWith(compareByDescending(start).thenByDescending(id))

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

    /** The replay entry title. There is one replay, whichever copies (phone, server) exist. */
    const val PLAY_REPLAY = "播放回放"
    const val CHECKING_SERVER = "手機上沒有這段畫面，正在查詢伺服器…"
    const val NO_REPLAY_HERE = "這段時間沒有可回放的畫面。"

    /** The only note about where a moment lives: it is not on the server yet. */
    const val UNSYNCED = "尚未上傳"

    /** 「2:06」, 「2:06 · 3 個尚未上傳 · 從 0:05 繼續」; 「準備中…」 while counting. */
    fun replayEntryCaption(durationMs: Long?, unsynced: Int = 0, resumeMs: Long? = null): String {
        if (durationMs == null) return "準備中…"
        val parts = listOfNotNull(
            ReplayTimeline.clock(durationMs),
            // The note comes before the resume hint so a narrow line never cuts it off.
            unsynced.takeIf { it > 0 }?.let { "$it 個$UNSYNCED" },
            resumeMs?.takeIf { it > 0 }?.let { "從 ${ReplayTimeline.clock(it)} 繼續" },
        )
        return keepTokens(*parts.toTypedArray())
    }

    fun replayEntryDescription(durationMs: Long?, unsynced: Int = 0, resumeMs: Long? = null): String {
        if (durationMs == null) return "$PLAY_REPLAY，準備中"
        return listOfNotNull(
            PLAY_REPLAY,
            "長度 ${ReplayTimeline.spoken(durationMs)}",
            resumeMs?.takeIf { it > 0 }?.let { "從 ${ReplayTimeline.spoken(it)} 繼續" },
            unsynced.takeIf { it > 0 }?.let { "$it 個畫面$UNSYNCED" },
        ).joinToString("，")
    }

    /** The replay control row (play, ±5 s, speed, full screen); the scroll guard keeps it in view. */
    fun lowestControl(root: android.view.View): android.view.View? {
        if (root.visibility != android.view.View.VISIBLE) return null
        if (root.tag == ReplayPlayer.CONTROLS_TAG) return root
        if (root is android.view.ViewGroup) for (i in root.childCount - 1 downTo 0) lowestControl(root.getChildAt(i))?.let { return it }
        return null
    }
}
