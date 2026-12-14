package tw.skyhong.pocketlog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayOpeningTest {
    @Test fun recoveryChecksNearbyPicturesAndSamplesBeforeFillingHoles() {
        for (count in 0..256) {
            val result = ReplayOpening.alternatives(20, 20 + count) { true }
            assertEquals(minOf(count, ReplayOpening.LIMIT), result.size)
            assertEquals(result.distinct(), result)
            assertTrue(result.all { it in 21..20 + count })
            if (count > 0) assertEquals(20 + count, result.take(12).last())
        }
        val result = ReplayOpening.alternatives(20, 44) { true }
        assertEquals((21..30).toList() + listOf(37, 44), result.take(12))
        assertEquals((31..43).toList() - 37, result.drop(12))
    }

    @Test fun fillingHolesSkipsServerOnlyPictures() {
        val mixed = ReplayOpening.alternatives(10, 200) { it > 150 }
        assertEquals((151 until 200).toList(), mixed.drop(12))
        assertEquals(12, ReplayOpening.alternatives(10, 200) { false }.size)
    }

    @Test fun extraSearchTimeDoesNotRestartOnFullscreenOrAfterTimeout() {
        val card = ReplayOpening()
        val start = card.begin("first", 900)
        assertTrue(start.canExtend(950))
        val dialog = ReplayOpening().apply { follow(start, reading = true) }
        assertTrue(requireNotNull(dialog.target).canExtend(1349))
        assertFalse(start.canExtend(1350))
        assertFalse(start.canExtend(2300))
        assertTrue(card.begin("first", 2500).canExtend(2600))
    }

    @Test fun changingCandidatesAndEnteringFullScreenCannotResetTheReadLimit() {
        val start = ReplayOpening().begin("first", 900)
        repeat(24) { assertTrue(start.takeSlot(early = true, extend = false, now = 900)) }
        assertFalse(start.takeSlot(early = true, extend = false, now = 901))
        val dialog = ReplayOpening().apply { follow(start, reading = true) }
        repeat(156) { assertTrue(dialog.target!!.takeSlot(early = false, extend = true, now = 902)) }
        assertFalse(start.takeSlot(early = true, extend = true, now = 903))
    }

    @Test fun pauseAndTimeoutStopNewReadsEvenWhenTheIndexGrows() {
        val start = ReplayOpening().begin("first", 900)
        assertFalse(start.takeSlot(early = false, extend = false, now = 901))
        assertTrue(start.takeSlot(early = false, extend = true, now = 1400))
        assertFalse(start.takeSlot(early = false, extend = false, now = 1401))
        assertFalse(start.takeSlot(early = false, extend = true, now = 1800))
    }

    @Test fun repeatingTheSameBookmarkInvalidatesTheEarlierTimer() {
        val card = ReplayOpening()
        val first = card.begin("first", 900)
        card.begin("first", 900)
        assertNotSame(first, card.target)
        card.resolve()
        assertFalse(card.active)
    }

    @Test fun sharingTheDeadlineDoesNotShareThePlayhead() {
        val card = ReplayOpening()
        val dialog = ReplayOpening()
        dialog.follow(card.begin("first", 900), reading = true)
        assertSame(card.target, dialog.target)
        assertTrue(dialog.followingCard)
        assertFalse(dialog.finishCardRead("next"))
        assertTrue(dialog.followingCard)
        dialog.seek("next")
        assertFalse(dialog.followingCard)
        assertEquals("first", dialog.cardRead)
        dialog.seek("first")
        assertNull(dialog.cardRead)
        assertFalse(dialog.finishCardRead("first"))
        assertTrue(card.active)
    }

    @Test fun originalReadFinishesBeforeTheDialogReceivesItsIndex() {
        val card = ReplayOpening()
        val dialog = ReplayOpening()
        dialog.follow(card.begin("first", 900), reading = true)
        card.resolve()
        assertTrue(dialog.finishCardRead("first"))
        assertFalse(dialog.followingCard)
        assertEquals(900L, dialog.target?.deadline)
        assertFalse(dialog.finishCardRead("first"))
    }
}
