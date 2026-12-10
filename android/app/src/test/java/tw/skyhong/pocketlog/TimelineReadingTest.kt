package tw.skyhong.pocketlog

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

    @Test fun bannerShowsExactlyOneStateInPriorityOrder() {
        var inputs = TimelineReading.BannerInputs(error = "伺服器沒有回應", offline = true, partial = true, loading = true, pendingEdits = 2)
        val expected = listOf(
            TimelineReading.Banner.ERROR to "無法載入 $label",
            TimelineReading.Banner.OFFLINE to "目前離線：只顯示手機上已保存的記錄",
            TimelineReading.Banner.PARTIAL to "這天只載入了一部分，統計是下限",
            TimelineReading.Banner.LOADING to "正在載入 $label…",
            TimelineReading.Banner.PENDING to "2 項修改待同步",
        )
        val fixes = listOf<(TimelineReading.BannerInputs) -> TimelineReading.BannerInputs>(
            { it.copy(error = null) }, { it.copy(offline = false) }, { it.copy(partial = false) }, { it.copy(loading = false) }, { it.copy(pendingEdits = 0) },
        )
        expected.forEachIndexed { index, (kind, text) ->
            val state = TimelineReading.banner(label, inputs)!!
            assertEquals(kind, state.kind)
            assertEquals(text, state.text)
            inputs = fixes[index](inputs)
        }
        assertNull(TimelineReading.banner(label, inputs))
    }

    @Test fun bannerActionsUseTheGlossary() {
        assertEquals("重試", TimelineReading.banner(label, TimelineReading.BannerInputs(error = "目前離線"))!!.action)
        assertEquals("目前離線", TimelineReading.banner(label, TimelineReading.BannerInputs(error = "目前離線"))!!.detail)
        assertEquals("重試連線", TimelineReading.banner(label, TimelineReading.BannerInputs(offline = true))!!.action)
        assertNull(TimelineReading.banner(label, TimelineReading.BannerInputs(partial = true))!!.action)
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

    @Test fun weekRowStatusUsesTheExactSharedWording() {
        val today = LocalDate.of(2026, 12, 10)
        fun status(date: LocalDate, available: Boolean = true, partial: Boolean = false, ms: Long = 0, top: List<String> = emptyList()) =
            TimelineReading.weekRowStatus(TimelineReading.WeekDay(date, today, available, partial, ms, top))
        val hour = 3_600_000L
        assertEquals("已記錄 2 小時 · 主要為工作", status(today.minusDays(1), ms = 2 * hour, top = listOf("工作")))
        assertEquals("已記錄 2 小時 · 主要為工作、學習", status(today.minusDays(1), ms = 2 * hour, top = listOf("工作", "學習")))
        assertEquals("部分載入 · 至少 1 小時 30 分", status(today.minusDays(2), partial = true, ms = 90 * 60_000L))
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

    @Test fun replayPositionMatchesTheSpec() {
        assertEquals("11:25:00 · 第 7 / 12 張", TimelineReading.replayPosition("11:25:00", 7, 12, true))
        assertEquals("11:25:00 · 第 7 / 12+ 張", TimelineReading.replayPosition("11:25:00", 7, 12, false))
    }
}
