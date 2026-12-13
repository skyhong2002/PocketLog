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

    @Test fun captureMarksFollowThePlaybackClockAcrossGapsAndSpeedChanges() {
        val garden = List(24) { it * 50_000L }
        assertEquals(listOf(6, 12, 18), ReplayTimeline(garden).captureQuarters)
        val sparse = listOf(0L, 10_000L, 20_000L, 300_000L, 600_000L, 900_000L)
        assertEquals(listOf(1, 3, 4), ReplayTimeline(sparse).captureQuarters)
        assertEquals(emptyList<Int>(), ReplayTimeline(garden.take(2)).captureQuarters)
        assertEquals(emptyList<Int>(), ReplayTimeline(List(8) { it * 5_000L }).captureQuarters)
        val dense = List(121) { it * 10_000L }
        assertEquals(listOf(25, 57, 89), ReplayTimeline(dense).captureQuarters)
        assertEquals(listOf(30, 60, 90), ReplayTimeline(dense, reading = true).captureQuarters)
    }

    @Test fun gapMarkersUseTheNextCaptureAndAlwaysIncludeTheLongestInterval() {
        val times = listOf(0L, 59_999L, 119_999L, 119_999L, 419_999L)
        val clip = ReplayTimeline(times)
        assertEquals(listOf(2, 4), clip.gapMarkers)
        assertEquals(4, clip.longestGap)
        assertEquals(2, clip.gapCount)
        assertEquals(2000L, clip.startOf(clip.gapMarkers.first()))
        assertEquals(4000L, ReplayTimeline(times, reading = true).startOf(2))
        val dense = ReplayTimeline(List(101) { it * 60_000L + if (it >= 37) 5000L else 0L })
        assertEquals(100, dense.gapCount)
        assertEquals(20, dense.gapMarkers.size)
        assertEquals(37, dense.longestGap)
        assertEquals(true, 37 in dense.gapMarkers)
        assertEquals(emptyList<Int>(), ReplayTimeline(emptyList()).gapMarkers)
    }

    @Test fun jumpsDistinguishTwoPicturesInTheSameCaptureMinute() {
        val captures = List(24) { it * 50_000L }
        val clip = ReplayTimeline(captures)
        fun seconds(position: Long) = listOf(-clip.jumpMs, 0L, clip.jumpMs).map {
            captures[clip.frameAt(position + it)] / 1000
        }
        assertEquals(listOf(350L, 600L, 850L), seconds(12_000))
        assertEquals(listOf(400L, 650L, 900L), seconds(13_000))
    }

    @Test fun tenSecondCapturesPlayAsATimeLapse() {
        val timeline = ReplayTimeline((0 until 31).map { 1_000_000L + it * 10_000L })
        assertEquals(9_500, timeline.duration)
        assertEquals(1000, timeline.jumpMs)
        assertEquals(5000, ReplayTimeline(List(60) { it * 10_000L }).jumpMs)
        assertEquals(0, timeline.frameAt(0))
        assertEquals(0, timeline.frameAt(999))
        assertEquals(1, timeline.frameAt(1000))
        assertEquals(30, timeline.frameAt(9_500))
        assertEquals(4_750, timeline.startOf(12))
    }

    @Test fun denseOpeningReachesCruiseSpeedWithoutAnAbruptJump() {
        val clip = ReplayTimeline(List(121) { it * 10_000L })
        assertEquals(listOf(1000L, 750L, 550L, 400L, 300L, 250L),
            (0..5).map { clip.startOf(it + 1) - clip.startOf(it) })
        assertEquals(32_000, clip.duration)
        assertEquals(750L, clip.stallMs(1, 1f))
        assertEquals(250L, clip.stallMs(5, 1f))
        assertEquals(250L, clip.stallMs(5, 4f))
        assertEquals(500L, clip.stallMs(5, .5f))
        assertEquals(900L, ReplayTimeline(listOf(1L), reading = true).stallMs(0, 1f))
    }

    @Test fun gapsAreCompressedAndBurstsStayVisible() {
        val timeline = ReplayTimeline(listOf(0L, 10_000L, 20_000L, 30_000L, 32_000L, 1_832_000L, 1_842_000L))
        assertEquals(listOf(0L, 1000L, 1750L, 2300L, 2700L, 2875L, 3875L), (0 until 7).map(timeline::startOf))
        assertEquals(4125, timeline.duration)
        assertEquals(4, timeline.frameAt(2874))
    }

    @Test fun addingCapturesNeverShortensTheClipOrRetimesAnAppendedPrefix() {
        val times = List(256) { it * 10_000L }
        for (count in 1..times.size) {
            val before = ReplayTimeline(times.take(count - 1))
            val after = ReplayTimeline(times.take(count))
            assertEquals(before.duration, after.startOf(count - 1))
            for (i in 0 until count - 1) assertEquals(before.startOf(i), after.startOf(i))
        }
        assertEquals(3000, ReplayTimeline(times.take(5)).duration)
        assertEquals(5000, ReplayTimeline(times.take(13)).duration)
        val mixed = listOf(0L, 1L, 2L, 3L, 10_004L, 30_005L, 60_006L, 500_000L)
        val clip = ReplayTimeline(mixed)
        for (at in mixed + listOf(15_005L, 45_007L, 400_000L)) {
            val next = ReplayTimeline((mixed + at).sorted())
            org.junit.Assert.assertTrue(next.duration >= clip.duration)
        }
    }

    @Test fun emptyAndSingleTimelines() {
        assertEquals(-1, ReplayTimeline(emptyList()).frameAt(0))
        assertEquals(0, ReplayTimeline(emptyList()).duration)
        assertEquals(1_000, ReplayTimeline(listOf(5L)).duration)
    }

    @Test fun mergedIndexKeepsTheSameMomentIncludingPartialHoldAndEnd() {
        val local = ReplayTimeline(listOf(10_000L, 20_000L, 40_000L))
        val merged = ReplayTimeline(List(5) { it * 10_000L })
        assertEquals(2116, local.transfer(1500, merged, 2))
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
        assertEquals("0 秒", ReplayTimeline.playbackTime(0))
        assertEquals("59 秒", ReplayTimeline.playbackTime(59_999))
        assertEquals("1分00秒", ReplayTimeline.playbackTime(60_000))
        assertEquals("1:02:03", ReplayTimeline.playbackTime(3_723_000))
        assertEquals("0:00", ReplayTimeline.clock(0))
        assertEquals("0:31", ReplayTimeline.clock(31_400))
        assertEquals("4:16", ReplayTimeline.clock(256_000))
        assertEquals("1:02:03", ReplayTimeline.clock(3_723_000))
        assertEquals("1 分 5 秒", ReplayTimeline.spoken(65_000))
        assertEquals("8 秒", ReplayTimeline.spoken(8_000))
        assertEquals("2×", ReplayTimeline.speedLabel(2f))
    }
}
