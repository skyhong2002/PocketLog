package tw.skyhong.pocketlog

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AcceptedDuringReadTest {
    private fun edits(from: Long, to: Long) = ArrayDeque((from..to).map { it to JSONObject().put("id", "c$it") })

    @Test fun nothingAcceptedDuringTheReadReappliesNothing() {
        assertEquals(emptyList<JSONObject>(), SyncEngine.acceptedDuringRead(true, false, 5, 5, edits(1, 5)))
    }

    @Test fun workspaceReadsNeverReapplyCardEdits() {
        assertEquals(emptyList<JSONObject>(), SyncEngine.acceptedDuringRead(false, true, 1, 9, edits(1, 9)))
    }

    @Test fun overviewKeepsTheUpdatedSavedCopy() {
        assertNull(SyncEngine.acceptedDuringRead(false, false, 1, 3, edits(1, 3)))
    }

    @Test fun timelineReappliesOnlyEditsAcceptedAfterTheReadStarted() {
        val accepted = SyncEngine.acceptedDuringRead(true, false, 3, 5, edits(1, 5))!!
        assertEquals(listOf("c4", "c5"), accepted.map { it.getString("id") })
    }

    @Test fun moreThanSixtyFourEditsDuringOneReadKeepTheSavedCopy() {
        // 70 edits were accepted while the read was in flight, but only the last 64 are remembered:
        // the response cannot be completed from memory, so the saved copy (which has all 70) wins.
        val remembered = edits(7, 70)
        assertEquals(64, remembered.size)
        assertNull(SyncEngine.acceptedDuringRead(true, false, 0, 70, remembered))
    }

    @Test fun exactlySixtyFourEditsDuringOneReadAreAllReapplied() {
        val accepted = SyncEngine.acceptedDuringRead(true, false, 6, 70, edits(7, 70))!!
        assertEquals(64, accepted.size)
        assertEquals("c7", accepted.first().getString("id"))
        assertEquals("c70", accepted.last().getString("id"))
    }
}
