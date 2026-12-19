package tw.skyhong.pocketlog

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncHealthViewTextTest {
    private val zone = ZoneId.of("Asia/Taipei")
    private val now = Instant.parse("2026-12-19T19:20:00Z").toEpochMilli()
    private val empty = SyncSnapshot(now, 0, 0, 0, 0, 0, 0, 0, 0, emptySet(), emptyList())
    private val pending = empty.copy(lastAck = now - 3_600_000, pending = 4, bytes = 1_572_864,
        oldest = now - 185 * 60_000, nextAttempt = now + 90_000, rejected = 1)
    private fun text(state: SyncSnapshot) = SyncHealthViewText(state, zone)

    @Test fun emptyNeverInfersSuccessFromCopiesOrExpiredData() {
        val copy = text(empty.copy(replayCopies = 256, expired = 10, rejected = 1))
        assertEquals("目前沒有待傳資料", copy.total)
        assertNull(copy.oldest)
        assertEquals("尚無成功上傳的紀錄", copy.lastAck)
        assertFalse(text(empty).canRetryRejected)
    }

    @Test fun absoluteDeadlineAndAckAreDistinctFromQueueAge() {
        val copy = text(pending)
        assertEquals("待傳 4 筆 · 1.5 MiB", copy.total)
        assertEquals("最久等候　3 小時 5 分鐘", copy.oldest)
        assertTrue(copy.lastAck.contains("2026/12/20 02:20:00"))
        assertTrue(copy.reason(SyncReason.BACKOFF).contains("2026/12/20 03:21:30"))
        assertEquals("最久等候　不到 1 分鐘", text(pending.copy(oldest = now)).oldest)
        val skew = text(pending.copy(oldest = now + 1, lastAck = now + 60_000))
        assertTrue(skew.lastAck.contains("請檢查手機時間"))
        assertTrue(skew.oldest!!.contains("請檢查手機時間"))
    }

    @Test fun noAutomaticRetryPromiseForRejectedOrCredentialFailure() {
        for (reason in listOf(SyncReason.AUTH, SyncReason.UNPAIRED, SyncReason.PAUSED, SyncReason.SERVER, SyncReason.RUNNING)) {
            assertFalse(reason.name, text(pending.copy(reasons = setOf(reason))).canRetryRejected)
        }
        val copy = text(pending.copy(reasons = setOf(SyncReason.BACKOFF, SyncReason.METERED, SyncReason.OFFLINE)))
        assertTrue(copy.canRetryRejected) // Only requeue via normal scheduling.
        assertTrue(copy.reason(SyncReason.AUTH).contains("清除待傳資料"))
        assertFalse(copy.reason(SyncReason.SERVER).contains("失效"))
        assertTrue(copy.reason(SyncReason.METERED).contains("不計流量"))
        assertTrue(copy.reason(SyncReason.CHARGING).contains("256 MiB"))
        assertTrue(copy.reason(SyncReason.PAUSED).contains("手動編輯仍可同步"))
        assertEquals(SyncReason.entries.size, SyncReason.entries.map(copy::reason).toSet().size)
    }

    @Test fun periodCountsAndDatesUseFourAmDayWithoutDoubleCountingQuarantine() {
        val start = now - 20 * 60_000
        val period = SyncPeriod(start, start + 3_600_000, pending = 3, captures = 2, rejected = 1)
        val copy = text(pending.copy(reasons = setOf(SyncReason.CHARGING)))
        assertTrue(text(pending.copy(periods = listOf(period))).hasToday)
        assertFalse(text(pending.copy(periods = listOf(period.copy(start = start - 86_400_000)))).hasToday)
        assertEquals("今天 · 12月19日", copy.dayLabel(period))
        assertEquals("23:00–次日 00:00", copy.range(period.copy(start = start - 14_400_000, end = start - 10_800_000)))
        assertEquals("次日 03:00–04:00", copy.range(period))
        assertEquals("待傳 3 筆 · 其中 2 筆擷取等充電 · 隔離 1 筆", copy.counts(period))
        assertEquals("隔離 1 筆", copy.counts(period.copy(pending = 0, captures = 0)))
        assertEquals("12月20日", copy.dayLabel(period.copy(start = period.end)))
        assertFalse(text(pending).counts(period).contains("充電"))
    }

    @Test fun repeatedHourIsUnambiguousWhenClocksGoBack() {
        val start = Instant.parse("2026-11-01T05:00:00Z").toEpochMilli()
        val first = SyncPeriod(start, start + 3_600_000, 1, 0, 0)
        val second = first.copy(start = first.end, end = first.end + 3_600_000)
        val copy = SyncHealthViewText(pending, ZoneId.of("America/New_York"))
        assertTrue(copy.range(first).contains("01:00 -04:00"))
        assertTrue(copy.range(second).contains("01:00 -05:00"))
    }

    @Test fun smallPayloadsNeverRoundDownToZero() {
        assertEquals("1 B", SyncHealthViewText.size(1))
        assertEquals("1.0 KiB", SyncHealthViewText.size(1024))
    }
}
