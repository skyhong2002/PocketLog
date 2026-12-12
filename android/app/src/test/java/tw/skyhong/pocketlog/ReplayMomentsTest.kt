package tw.skyhong.pocketlog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayMomentsTest {
    private fun saved(at: Long, pending: Boolean = false) = ReplayMoment(at, "chat", LocalReplay.Ref("preview_$at", at, true, pending), null)
    private fun queued(at: Long) = ReplayMoment(at, "chat", LocalReplay.Ref("q_$at", at, false), null)
    private fun server(at: Long, app: String = "chat") = ReplayMoment(at, app, null, "id$at")

    @Test fun oneTimelineWithEachMomentOnce() {
        val merged = ReplayMoments.merge(
            listOf(saved(20_000), queued(30_000)),
            listOf(server(10_000), server(20_000), server(20_500, "other")),
        )
        assertEquals(listOf(10_000L, 20_000L, 20_500L, 30_000L), merged.map { it.at })
        val both = merged[1]
        assertEquals("id20000", both.serverId)
        assertEquals("preview_20000", both.local?.name)
    }

    @Test fun onlyCapturesWaitingToUploadAreMarked() {
        val merged = ReplayMoments.merge(
            listOf(saved(1_000), saved(2_000, pending = true), queued(3_000), saved(4_000)),
            listOf(server(4_000)),
        )
        assertEquals(listOf(false, true, true, false), merged.map { it.unsynced })
        // Saved copies and server copies are deletable; a capture waiting to upload is not.
        assertEquals(listOf(true, false, false, true), merged.map { it.removable })
        assertTrue(server(5_000).removable)
        assertFalse(server(5_000).unsynced)
    }

    @Test fun sameInstantOnAnotherDeviceIsNotTheSameCapture() {
        val phone = ReplayMoment(20, "chat", LocalReplay.Ref("q_20", 20, false), null, "second")
        val merged = ReplayMoments.merge(listOf(phone), listOf(server(20), ReplayMoment(20, "chat", null, "second")))
        assertEquals(2, merged.size)
        assertEquals("second", merged.first().serverId)
        assertFalse(merged.first().removable)
    }
}
