package tw.skyhong.pocketlog

import org.junit.Assert.assertEquals
import org.junit.Test

class ReplayTimelineTest {
    @Test fun tenSecondCapturesPlayOneSecondEach() {
        val timeline = ReplayTimeline((0 until 31).map { 1_000_000L + it * 10_000L })
        assertEquals(31_000, timeline.duration)
        assertEquals(0, timeline.frameAt(0))
        assertEquals(0, timeline.frameAt(999))
        assertEquals(1, timeline.frameAt(1_000))
        assertEquals(30, timeline.frameAt(31_000))
        assertEquals(12_000, timeline.startOf(12))
    }

    @Test fun gapsAreCompressedAndBurstsStayVisible() {
        // 2 s burst, then a 30-minute gap, then a normal capture.
        val timeline = ReplayTimeline(listOf(0L, 2_000L, 1_802_000L, 1_812_000L))
        assertEquals(listOf(0L, 200L, 1_200L, 2_200L), (0 until 4).map(timeline::startOf))
        assertEquals(3_200, timeline.duration)
        assertEquals(1, timeline.frameAt(500))
    }

    @Test fun emptyAndSingleTimelines() {
        assertEquals(-1, ReplayTimeline(emptyList()).frameAt(0))
        assertEquals(0, ReplayTimeline(emptyList()).duration)
        assertEquals(1_000, ReplayTimeline(listOf(5L)).duration)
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
