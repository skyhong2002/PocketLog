package tw.skyhong.pocketlog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayMomentsTest {
    private fun saved(at: Long, pending: Boolean = false) = ReplayMoment(at, "chat", LocalReplay.Ref("preview_$at", at, true, pending), null, "id$at")
    private fun queued(at: Long) = ReplayMoment(at, "chat", LocalReplay.Ref("q_$at", at, false), null)
    private fun server(at: Long, app: String = "chat") = ReplayMoment(at, app, null, "id$at")

    @Test fun sourceChangePreservesOnlyAnIdentifiedCaptureAtTheSameTimeAndApp() {
        val phone = saved(20)
        val remote = server(20)
        assertTrue(phone.sameCapture(remote))
        assertTrue(remote.sameCapture(phone))
        assertFalse(phone.sameCapture(server(20, "other")))
        assertFalse(phone.sameCapture(ReplayMoment(21, "chat", null, "id20")))
        assertFalse(phone.sameCapture(ReplayMoment(20, "chat", null, "id-other")))
        assertFalse(queued(20).sameCapture(remote))
        assertFalse(queued(20).sameCapture(queued(20)))
    }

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

    @Test fun oldArchiveCannotClaimAnotherCapturesServerIdEvenWithOnlyOneRemoteCandidate() {
        fun legacy(name: String) = ReplayMoment(20, "chat", LocalReplay.Ref(name, 20, true), null)
        val a = legacy("preview_a")
        val b = legacy("preview_b")
        val identified = saved(20)
        val remote = server(20)
        for (phone in listOf(listOf(a), listOf(a, b), listOf(a, identified), listOf(identified, a))) {
            val merged = ReplayMoments.merge(phone, listOf(remote), linked = true)
            assertEquals(phone.count { it.captureId == null } + 1, merged.size)
            assertEquals(1, merged.count { it.deletionId == "id20" })
            assertEquals(identified.local.takeIf { identified in phone }, merged.single { it.serverId == "id20" }.local)
            for (old in merged.filter { it === a || it === b }) {
                assertEquals(null, old.serverId)
                assertEquals(null, old.deletionId)
                assertFalse(LocalReplay.Deletion(20, "chat", "id20", "mark").matches(old))
            }
        }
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

    @Test fun linkedCardDisambiguatesSimultaneousSavedCapturesWithoutDroppingPendingOnes() {
        fun capture(id: String, at: Long = 20, pending: Boolean = false) =
            ReplayMoment(at, "chat", LocalReplay.Ref(id, at, !pending), null, id)
        val phone = listOf(capture("id20"), capture("unrelated"), capture("pending", pending = true), capture("later", 30))
        val linked = ReplayMoments.merge(phone, listOf(server(20)), linked = true)
        assertEquals(listOf("id20", "pending", "later"), linked.map { it.local?.name })
        assertEquals("id20", linked.first().serverId)
        assertEquals(phone.size, ReplayMoments.merge(phone, listOf(server(20))).size)
        assertEquals(phone, ReplayMoments.merge(phone, emptyList(), linked = true))
        assertEquals(phone.size + 1, ReplayMoments.merge(phone, listOf(server(20, "other")), linked = true).size)
    }

    @Test fun onlyInterruptedConnectionsContinueTheVerificationBudget() {
        assertTrue(ReplayUpload.interruptedLookup(ReplayOffline()))
        assertTrue(ReplayUpload.interruptedLookup(java.net.SocketTimeoutException()))
        assertTrue(ReplayUpload.interruptedLookup(java.net.ConnectException()))
        assertTrue(ReplayUpload.interruptedLookup(java.net.UnknownHostException()))
        assertFalse(ReplayUpload.interruptedLookup(javax.net.ssl.SSLHandshakeException("test")))
        assertFalse(ReplayUpload.interruptedLookup(ApiFailure(401, 60_000)))
        assertFalse(ReplayUpload.interruptedLookup(ApiFailure(429, 60_000)))
        assertFalse(ReplayUpload.interruptedLookup(IllegalArgumentException()))
    }

    @Test fun verificationHasAFastStartAndSpansOneMaintenanceInterval() {
        val delays = (0..4).map { checkNotNull(ReplayUpload.verificationDelay(it)) }
        assertTrue(delays.first() in 1..1000L)
        assertTrue(delays.sum() in 60_000L..70_000L)
        assertEquals(null, ReplayUpload.verificationDelay(5))
    }

    @Test fun uploadConsentCannotStandInForTheVerifiedServerIndex() {
        val item = ReplayMoment(20, "chat", LocalReplay.Ref("q_20", 20, false), null, "id20")
        val receipt = ReplayUpload("20", saved = false, replayRequested = true)
        assertEquals(null, item.acknowledged(receipt))
        val saved = checkNotNull(item.acknowledged(receipt.copy(saved = true)))
        assertEquals("preview_20", saved.local?.name)
        assertEquals(null, saved.serverId)
        val verified = ReplayMoments.merge(listOf(item), listOf(server(20)), linked = true).single()
        val handedOff = checkNotNull(verified.acknowledged(receipt))
        assertEquals(null, handedOff.local)
        assertEquals("id20", handedOff.serverId)
        assertTrue(handedOff.removable)
        assertFalse(handedOff.unsynced)
    }

    @Test fun sameInstantOnAnotherDeviceIsNotTheSameCapture() {
        val phone = ReplayMoment(20, "chat", LocalReplay.Ref("q_20", 20, false), null, "second")
        val merged = ReplayMoments.merge(listOf(phone), listOf(server(20), ReplayMoment(20, "chat", null, "second")))
        assertEquals(2, merged.size)
        assertEquals("second", merged.first().serverId)
        assertFalse(merged.first().removable)
    }
}
