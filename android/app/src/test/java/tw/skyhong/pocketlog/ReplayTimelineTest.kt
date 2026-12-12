package tw.skyhong.pocketlog

import org.junit.Assert.assertEquals
import org.junit.Test

class ReplayTimelineTest {
    @Test fun longClipsOfferBalancedJumpsWithoutEmptyTimeRanges() {
        val ats = List(271) { it * 10_000L }
        assertEquals(emptyList<Int>(), ReplayTimeline(ats.take(181)).chapters)
        assertEquals(listOf(0, 135), ReplayTimeline(ats).chapters)
        assertEquals(listOf(0, 135), ReplayTimeline(ats, reading = true).chapters)
        assertEquals(listOf(0, 135, 271), ReplayTimeline(ats + 7_200_000L).chapters)
        assertEquals(listOf(0, 1), ReplayTimeline(listOf(0L, 86_399_000L)).chapters)
    }

    @Test fun tenSecondCapturesPlayAsATimeLapse() {
        val timeline = ReplayTimeline((0 until 31).map { 1_000_000L + it * 10_000L })
        assertEquals(7_750, timeline.duration)
        assertEquals(1000, timeline.jumpMs)
        assertEquals(5000, ReplayTimeline(List(60) { it * 10_000L }).jumpMs)
        assertEquals(0, timeline.frameAt(0))
        assertEquals(0, timeline.frameAt(249))
        assertEquals(1, timeline.frameAt(250))
        assertEquals(30, timeline.frameAt(7_750))
        assertEquals(3_000, timeline.startOf(12))
    }

    @Test fun gapsAreCompressedAndBurstsStayVisible() {
        // 2 s burst, then a 30-minute gap, then a normal capture.
        val timeline = ReplayTimeline(listOf(0L, 2_000L, 1_802_000L, 1_812_000L))
        assertEquals(listOf(0L, 500L, 1_500L, 2_500L), (0 until 4).map(timeline::startOf))
        assertEquals(3_500, timeline.duration)
        assertEquals(1, timeline.frameAt(500))
    }

    @Test fun emptyAndSingleTimelines() {
        assertEquals(-1, ReplayTimeline(emptyList()).frameAt(0))
        assertEquals(0, ReplayTimeline(emptyList()).duration)
        assertEquals(1_000, ReplayTimeline(listOf(5L)).duration)
    }

    @Test fun mergedIndexKeepsTheSameMomentIncludingPartialHoldAndEnd() {
        val local = ReplayTimeline(listOf(10_000L, 20_000L, 40_000L))
        val merged = ReplayTimeline(List(5) { it * 10_000L })
        assertEquals(1250, local.transfer(1500, merged, 2))
        assertEquals(merged.duration, local.transfer(local.duration, merged, 4))
    }

    @Test fun cancellingTheWaitKeepsTheLastPictureAfterAnAppend() {
        val before = ReplayTimeline(listOf(1L))
        val after = ReplayTimeline(listOf(1L, 10_001L))
        assertEquals(0, after.frameAt(before.transfer(before.duration, after, 0, advanceAtEnd = false)))
        assertEquals(1, after.frameAt(before.transfer(before.duration, after, 0)))
    }

    @Test fun readingModeHoldsEachMomentForTwoSecondsAndKeepsThePlayhead() {
        val times = List(24) { it * 50_000L }
        val normal = ReplayTimeline(times)
        val reading = ReplayTimeline(times, reading = true)
        assertEquals(24_000, normal.duration)
        assertEquals(48_000, reading.duration)
        assertEquals(11, reading.frameAt(23_999))
        assertEquals(12, reading.frameAt(24_000))
        assertEquals(25_000, normal.transfer(12_500, reading, 12))
        assertEquals(12_500, reading.transfer(25_000, normal, 12))
    }

    @Test fun clockAndSpokenFormats() {
        assertEquals("0:00", ReplayTimeline.clock(0))
        assertEquals("0:31", ReplayTimeline.clock(31_400))
        assertEquals("4:16", ReplayTimeline.clock(256_000))
        assertEquals("1:02:03", ReplayTimeline.clock(3_723_000))
        assertEquals("1 分 5 秒", ReplayTimeline.spoken(65_000))
        assertEquals("8 秒", ReplayTimeline.spoken(8_000))
        assertEquals("2×", ReplayTimeline.speedLabel(2f))
    }
}
