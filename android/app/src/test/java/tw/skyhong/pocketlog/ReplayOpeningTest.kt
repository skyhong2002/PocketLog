package tw.skyhong.pocketlog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayOpeningTest {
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
