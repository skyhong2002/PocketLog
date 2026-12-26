package tw.skyhong.pocketlog

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.time.LocalDate
import java.time.ZoneId

class TimelineReadingTest {
    private val zone = ZoneId.of("Asia/Taipei")
    private val label = "12月10日（週四）"
    private fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test fun syncedChipChecksAreBoundedAndBackOff() {
        assertEquals(3_000L, TimelineReading.syncedChipsDelay(0, networkDown = false))
        assertEquals(15_000L, TimelineReading.syncedChipsDelay(20, networkDown = false))
        assertEquals(30_000L, TimelineReading.syncedChipsDelay(1, networkDown = true))
        assertEquals(6_000L, TimelineReading.syncedChipsDelay(1, networkDown = false, failures = 1))
        assertEquals(60_000L, TimelineReading.syncedChipsDelay(5, networkDown = false, failures = 9))
        assertNull(TimelineReading.syncedChipsDelay(TimelineReading.SYNCED_CHIPS_ATTEMPTS, networkDown = false))
    }

    @Test fun bannerShowsExactlyOneStateInPriorityOrder() {
        var inputs = TimelineReading.BannerInputs(error = "金鑰無效", serverDown = true, offline = true, partial = true, loading = true)
        val expected = listOf(
            TimelineReading.Banner.ERROR to "無法載入 $label",
            TimelineReading.Banner.SERVER_DOWN to "伺服器沒有回應",
            TimelineReading.Banner.OFFLINE to "目前離線：只顯示手機上已保存的記錄",
            TimelineReading.Banner.PARTIAL to "這天只載入了一部分，統計是下限",
            TimelineReading.Banner.LOADING to "正在載入 $label…",
        )
        val fixes = listOf<(TimelineReading.BannerInputs) -> TimelineReading.BannerInputs>(
            { it.copy(error = null) }, { it.copy(serverDown = false) }, { it.copy(offline = false) }, { it.copy(partial = false) }, { it.copy(loading = false) },
        )
        expected.forEachIndexed { index, (kind, text) ->
            val state = TimelineReading.banner(label, inputs)!!
            assertEquals(kind, state.kind)
            assertEquals(text, state.text)
            inputs = fixes[index](inputs)
        }
        assertNull(TimelineReading.banner(label, inputs))
    }

    @Test fun pendingEditsAreNeverABannerState() {
        // The per-card 「待同步」 chip is enough; the banner must not appear/disappear on sync.
        assertFalse(TimelineReading.Banner.entries.any { it.name.contains("PENDING") })
        assertNull(TimelineReading.banner(label, TimelineReading.BannerInputs()))
    }

    @Test fun serverDownWithSavedRecordsIsAWarningNotAnError() {
        val state = TimelineReading.banner(label, TimelineReading.BannerInputs(serverDown = true))!!
        assertEquals(TimelineReading.Banner.SERVER_DOWN, state.kind)
        assertEquals("伺服器沒有回應", state.text)
        assertEquals("先顯示手機上已保存的記錄", state.detail)
        assertEquals("重試", state.action)
        assertFalse(TimelineReading.bannerIsError(state))
        assertTrue(TimelineReading.bannerIsError(TimelineReading.banner(label, TimelineReading.BannerInputs(error = "金鑰無效"))))
    }

    @Test fun bannerActionsUseTheGlossary() {
        assertEquals("重試", TimelineReading.banner(label, TimelineReading.BannerInputs(error = "目前離線"))!!.action)
        assertEquals("目前離線", TimelineReading.banner(label, TimelineReading.BannerInputs(error = "目前離線"))!!.detail)
        assertEquals("重試連線", TimelineReading.banner(label, TimelineReading.BannerInputs(offline = true))!!.action)
        assertEquals("重新載入", TimelineReading.banner(label, TimelineReading.BannerInputs(partial = true))!!.action)
        assertNull(TimelineReading.banner(label, TimelineReading.BannerInputs(loading = true))!!.action)
    }

    @Test fun failureReasonIsShortOnlyForConnectivityProblems() {
        assertEquals("目前離線", TimelineReading.failureReason(IOException(), networkDown = true))
        assertEquals("伺服器沒有回應", TimelineReading.failureReason(SocketTimeoutException(), false))
        assertEquals("伺服器沒有回應", TimelineReading.failureReason(ConnectException(), false))
        assertEquals("伺服器沒有回應", TimelineReading.failureReason(ApiFailure(503, 0), false))
        // Key and permission failures keep their specific recovery text.
        assertNull(TimelineReading.failureReason(ApiFailure(401, 0), false))
    }

    @Test fun nearestRecordedDayUsesOnlyEarlierKnownCardsWithinTheLookback() {
        val selected = LocalDate.of(2026, 12, 10)
        val starts = listOf(
            at(LocalDate.of(2026, 12, 6), 9),
            at(LocalDate.of(2026, 12, 8), 14),
            at(LocalDate.of(2026, 12, 11), 2), // 02:00 on Dec 11 belongs to the Dec 10 journal day: not earlier.
            at(LocalDate.of(2026, 12, 12), 9), // later days never count.
        )
        assertEquals(LocalDate.of(2026, 12, 8), TimelineReading.nearestRecordedDay(selected, starts, zone))
        assertNull(TimelineReading.nearestRecordedDay(selected, emptyList(), zone))
        assertNull(TimelineReading.nearestRecordedDay(selected, listOf(at(LocalDate.of(2026, 11, 20), 9)), zone))
    }

    @Test fun nearestRecordedDayRespectsTheFourAmBoundary() {
        val selected = LocalDate.of(2026, 12, 10)
        // 03:30 on Dec 10 is still the Dec 9 journal day.
        assertEquals(LocalDate.of(2026, 12, 9), TimelineReading.nearestRecordedDay(selected, listOf(at(selected, 3, 30)), zone))
    }

    @Test fun weeklySnapshotsDistinguishUnreadablePartialAndCompleteDays() {
        fun snapshot(count: Int = 0) = JSONObject().put("cards", JSONArray(List(count) { JSONObject() }))
        assertNull(weeklySnapshot(snapshot().put("server_unreachable", true), 100))
        assertNull(weeklySnapshot(snapshot().put("cached_to_ms", 99), 100))
        val local = snapshot(1).apply { getJSONArray("cards").getJSONObject(0).put("local_record", true) }
        for (data in listOf(local, JSONObject(local.toString()).put("cached_to_ms", 100),
                snapshot(1).put("server_unreachable", true), snapshot(1).put("cached_to_ms", 99),
                snapshot(1).put("truncated", true))) {
            val partial = requireNotNull(weeklySnapshot(data, 100))
            assertTrue(partial.getBoolean("truncated"))
            assertEquals(1, partial.getJSONArray("cards").length())
        }
        for (data in listOf(snapshot(), snapshot(1).put("offline", true).put("cached_to_ms", 100))) {
            assertFalse(requireNotNull(weeklySnapshot(data, 100)).optBoolean("truncated"))
        }
    }

    @Test fun weekRowStatusUsesTheExactSharedWording() {
        val today = LocalDate.of(2026, 12, 10)
        fun status(date: LocalDate, available: Boolean = true, partial: Boolean = false, ms: Long = 0, top: List<String> = emptyList()) =
            TimelineReading.weekRowStatus(TimelineReading.WeekDay(date, today, available, partial, ms, top))
        val hour = 3_600_000L
        assertEquals("已記錄 2 小時 · 主要為工作", status(today.minusDays(1), ms = 2 * hour, top = listOf("工作")))
        assertEquals("已記錄 2 小時 · 工作、學習 並列最多", status(today.minusDays(1), ms = 2 * hour, top = listOf("工作", "學習")))
        assertEquals("已記錄 2 小時 · 3 類時間相同", status(today.minusDays(1), ms = 2 * hour, top = listOf("工作", "學習", "休息")))
        assertEquals("部分載入 · 至少 1 小時 30 分", status(today.minusDays(2), partial = true, ms = 90 * 60_000L))
        assertEquals("部分載入 · 時長未知", status(today, partial = true))
        assertEquals("今天 · 累積中 45 分", status(today, ms = 45 * 60_000L, top = listOf("工作")))
        assertEquals("沒有收到記錄（不代表沒有活動）", status(today.minusDays(3)))
        assertEquals("沒有收到記錄（不代表沒有活動）", status(today))
        assertEquals("尚未到來", status(today.plusDays(1)))
        // An unreadable day is unknown, never zero.
        assertEquals("暫時讀不到這天的記錄", status(today.minusDays(4), available = false))
    }

    @Test fun onlyPastAndTodayRowsOpen() {
        val today = LocalDate.of(2026, 12, 10)
        fun day(date: LocalDate, available: Boolean = true) = TimelineReading.WeekDay(date, today, available, false, 0)
        assertTrue(TimelineReading.weekRowOpens(day(today)))
        assertTrue(TimelineReading.weekRowOpens(day(today.minusDays(1), available = false)))
        assertFalse(TimelineReading.weekRowOpens(day(today.plusDays(1))))
    }

    @Test fun searchBoundaryLabelAppearsOnlyBeforeFourAm() {
        val early = at(LocalDate.of(2026, 12, 9), 3, 55)
        assertEquals("在 12月8日 的時間軸", TimelineReading.boundaryLabel(early, zone))
        assertNull(TimelineReading.boundaryLabel(at(LocalDate.of(2026, 12, 9), 4, 0), zone))
        assertEquals(LocalDate.of(2026, 12, 8), TimelineReading.timelineDay(early, zone))
    }

    @Test fun searchWordingAndWiderRange() {
        assertEquals("找到 3 張活動卡", TimelineReading.searchHeading(3))
        assertEquals(30L, TimelineReading.widerSearchDays(1))
        assertEquals(30L, TimelineReading.widerSearchDays(7))
        assertNull(TimelineReading.widerSearchDays(30))
    }

    @Test fun reviewPartialBannerOffersReload() {
        assertNull(TimelineReading.reviewPartialBanner(0, weekly = true))
        val week = TimelineReading.reviewPartialBanner(2, weekly = true)!!
        assertEquals("這週有 2 天未完整載入，每日時數是下限", week.text)
        assertEquals("重新載入", week.action)
        val day = TimelineReading.reviewPartialBanner(1, weekly = false)!!
        assertEquals("這天只載入了一部分，統計是下限", day.text)
        assertEquals(TimelineReading.Banner.PARTIAL, day.kind)
        assertEquals("重新載入", day.action)
    }

    @Test fun savedCopyIsOfflineOnlyWhenTheNetworkIsDown() {
        assertEquals("離線 · 手機已保存", TimelineReading.savedCopyLabel(serverDown = false))
        assertEquals("伺服器沒有回應 · 手機已保存", TimelineReading.savedCopyLabel(serverDown = true))
        assertEquals("離線中：顯示手機上的副本。", TimelineReading.savedReviewNotice(serverDown = false))
        assertEquals("伺服器沒有回應：顯示手機上的副本。", TimelineReading.savedReviewNotice(serverDown = true))
        assertEquals("離線 · 僅查手機已保存的 8 日；未下載的記錄不在結果中。", TimelineReading.savedSearchNote(8, networkDown = true))
        assertEquals("伺服器沒有回應 · 僅查手機已保存的 8 日；未下載的記錄不在結果中。", TimelineReading.savedSearchNote(8, networkDown = false))
    }

    @Test fun offlineNoResultsNeverOffersAWiderSearch() {
        val offline = TimelineReading.noResultsNext(7, savedOnly = true, savedDays = 8, networkDown = true)
        assertNull(offline.widerDays)
        assertEquals("離線時只搜尋手機已保存的 8 日；連線後可搜尋更早的記錄", offline.note)
        val serverDown = TimelineReading.noResultsNext(1, savedOnly = true, savedDays = 3, networkDown = false)
        assertNull(serverDown.widerDays)
        assertTrue(serverDown.note!!.contains("手機已保存的 3 日"))
        // Online behaviour is unchanged: shorter ranges offer 改搜最近 30 天, 30 days offers nothing.
        assertEquals(TimelineReading.NoResultsNext(widerDays = 30), TimelineReading.noResultsNext(7, false, 0, false))
        assertEquals(TimelineReading.NoResultsNext(), TimelineReading.noResultsNext(30, false, 0, false))
    }

    @Test fun cardDescriptionKeepsOnlyTheStartOfTheSummary() {
        val long = "在 Android Studio 修正時間軸卡片的無障礙標籤，".repeat(15)
        assertTrue(long.length > 300)
        val spoken = TimelineReading.spokenSummary(long)
        assertTrue(spoken.endsWith("…"))
        assertTrue(spoken.codePointCount(0, spoken.length) <= TimelineReading.SPOKEN_SUMMARY_CHARS + 1)
        assertTrue(long.startsWith(spoken.removeSuffix("…")))
        assertEquals("短摘要", TimelineReading.spokenSummary("  短摘要 "))
        assertEquals("a b", TimelineReading.spokenSummary("a\n  b"))
        // Code points, never half a surrogate pair.
        val emoji = "\uD83D\uDE00".repeat(70)
        assertEquals("\uD83D\uDE00".repeat(60) + "…", TimelineReading.spokenSummary(emoji))
        val description = TimelineReading.cardDescription("修正標籤", "Android Studio", "08:00–08:12 · 12 分 · 工作 · 你改過", long, listOf("開啟活動詳情"))
        assertEquals("修正標籤，Android Studio，08:00–08:12 · 12 分 · 工作 · 你改過，$spoken，開啟活動詳情", description)
        assertEquals("修正標籤，08:00，開啟活動詳情",
            TimelineReading.cardDescription("修正標籤", null, "08:00", "", listOf("開啟活動詳情")))
    }

    @Test fun weekAverageExcludesTodayPartialAndUnknownDays() {
        val today = LocalDate.of(2026, 12, 10)
        val hour = 3_600_000L
        fun day(offset: Long, ms: Long, available: Boolean = true, partial: Boolean = false) =
            TimelineReading.WeekDay(today.plusDays(offset), today, available, partial, ms)
        val week = listOf(
            day(-3, 2 * hour), day(-2, 4 * hour),
            day(-1, 9 * hour, partial = true), // lower bound only
            day(-4, 0), // 沒有收到記錄: not zero activity
            day(-5, 5 * hour, available = false), // unreadable
            day(0, 10 * hour), // today is still accumulating
            day(1, 0),
        )
        val average = TimelineReading.weekAverage(week)!!
        assertEquals(2, average.days)
        assertEquals(3 * hour, average.averageMs)
        assertTrue(average.excludesToday)
        assertEquals("平均（不含今天）3 小時 · 依 2 天計算，不含未記錄及部分載入日", TimelineReading.weekAverageText(average))
        // A past week has no today to exclude.
        val past = TimelineReading.weekAverage(listOf(TimelineReading.WeekDay(today.minusDays(8), today, true, false, hour)))!!
        assertEquals("平均 1 小時 · 依 1 天計算，不含未記錄及部分載入日", TimelineReading.weekAverageText(past))
        assertNull(TimelineReading.weekAverage(listOf(day(0, 10 * hour), day(-1, hour, partial = true))))
    }

    @Test fun oneReplayNeverNamesASource() {
        assertEquals("0:31", TimelineReading.plain(TimelineReading.replayEntryCaption(31_000)))
        assertEquals("2:06 · 3 個尚未上傳 · 從 0:05 繼續",
            TimelineReading.plain(TimelineReading.replayEntryCaption(126_000, unsynced = 3, resumeMs = 5_000)))
        assertEquals("準備中…", TimelineReading.replayEntryCaption(null))
        assertEquals("播放回放，長度 1 分 5 秒", TimelineReading.replayEntryDescription(65_000))
        assertEquals("播放回放，長度 1 分 5 秒，2 個畫面尚未上傳", TimelineReading.replayEntryDescription(65_000, unsynced = 2))
        for (text in listOf(TimelineReading.replayEntryCaption(31_000, 1, 1_000), TimelineReading.replayEntryDescription(31_000, 1, 1_000))) {
            assertFalse(text.contains("手機") || text.contains("伺服器"))
        }
    }

    @Test fun tieWordingFollowsTheSharedRule() {
        assertEquals("主要為工作", TimelineReading.topCategoryText(listOf("工作")))
        assertEquals("工作、學習 並列最多", TimelineReading.topCategoryText(listOf("工作", "學習")))
        assertEquals("3 類時間相同", TimelineReading.topCategoryText(listOf("工作", "學習", "休息")))
        assertEquals("4 類時間相同", TimelineReading.topCategoryText(listOf("工作", "學習", "休息", "娛樂")))
        assertEquals("", TimelineReading.topCategoryText(emptyList()))
    }

    @Test fun unbreakableJoinsEveryCharacterOfAToken() {
        val nbsp = '\u00A0'; val wj = '\u2060'
        assertEquals("24${nbsp}小${wj}時", TimelineReading.unbreakable("24 小時"))
        assertEquals("12${wj}月${wj}10${wj}日${wj}（${wj}週${wj}四${wj}）", TimelineReading.unbreakable("12月10日（週四）"))
        assertEquals("11${wj}:${wj}25${wj}:${wj}00", TimelineReading.unbreakable("11:25:00"))
        assertEquals("第${nbsp}7${nbsp}/${nbsp}12${nbsp}張", TimelineReading.unbreakable("第 7 / 12 張"))
        // Idempotent, and plain() gives back the original wording for labels and tests.
        assertEquals(TimelineReading.unbreakable("24 小時"), TimelineReading.unbreakable(TimelineReading.unbreakable("24 小時")))
        for (token in listOf("24 小時", "第 7 / 12 張", "11:25:00", "12月10日（週四）", "😀😀")) {
            assertEquals(token, TimelineReading.plain(TimelineReading.unbreakable(token)))
        }
        // Surrogate pairs are never split by a joiner.
        assertEquals("\uD83D\uDE00$wj\uD83D\uDE00", TimelineReading.unbreakable("\uD83D\uDE00\uD83D\uDE00"))
        // Only the separator between tokens keeps ordinary spaces.
        assertEquals("11:25:00 · 第 7 / 12 張", TimelineReading.plain(TimelineReading.keepTokens("11:25:00", "第 7 / 12 張")))
        assertEquals(2, TimelineReading.keepTokens("11:25:00", "第 7 / 12 張").count { it == ' ' })
    }

    @Test fun nearestDayButtonNamesTheDate() {
        assertEquals("前往最近有記錄的一天（12月5日）", TimelineReading.plain(TimelineReading.nearestDayButton(LocalDate.of(2026, 12, 5))))
    }

    @Test fun noReplayNoteOnlyWhenCardsExistAndNoneReplay() {
        assertEquals("回放副本最多保留 24 小時，這天的卡片沒有回放", TimelineReading.noReplayNote(cards = 5, replayable = 0))
        assertNull(TimelineReading.noReplayNote(cards = 5, replayable = 1))
        assertNull(TimelineReading.noReplayNote(cards = 0, replayable = 0))
    }

    @Test fun recentOfflineNoteExplainsTheActualSetting() {
        assertTrue(TimelineReading.noPhoneReplay(false).contains("新截圖"))
        assertTrue(TimelineReading.noPhoneReplay(true).contains("256 張"))
        assertTrue(TimelineReading.noPhoneReplay(true).contains("每 10 秒一張約可回看 43 分鐘"))
        assertFalse(TimelineReading.noPhoneReplay(false).contains("43 分鐘"))
    }

    @Test fun shortOfflineRangesDoNotCollapseToAMinute() {
        assertEquals("08:00:09", TimelineReading.phoneReplaySpan("08:00:09", "08:00:09"))
        assertEquals("08:00:09–08:00:59", TimelineReading.phoneReplaySpan("08:00:09", "08:00:59"))
        assertEquals("23:59–00:01", TimelineReading.phoneReplaySpan("23:59:55", "00:01:15"))
    }

    @Test fun searchResultsReadNewestFirst() {
        data class Hit(val start: Long, val id: String)
        val dec8 = at(LocalDate.of(2026, 12, 8), 9)
        val dec9a = at(LocalDate.of(2026, 12, 9), 9)
        val dec9b = at(LocalDate.of(2026, 12, 9), 15)
        val hits = listOf(Hit(dec8, "a"), Hit(dec9a, "b"), Hit(dec9b, "c"), Hit(dec9b, "d"))
        val ordered = TimelineReading.newestFirst(hits, { it.start }, { it.id }).map { it.id }
        assertEquals(listOf("d", "c", "b", "a"), ordered)
        // Date groups therefore descend too.
        val days = TimelineReading.newestFirst(hits, { it.start }, { it.id }).map { TimelineSearch.resultDate(it.start, zone) }.distinct()
        assertEquals(listOf(LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 8)), days)
    }
}
