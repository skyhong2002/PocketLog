package tw.skyhong.pocketlog

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject

class RecordingTest {
    @Test fun exclusionsOverrideAllowlistAndAlwaysCoverSensitiveApps() {
        for (pkg in listOf("com.example.bankapp", "com.x8bit.bitwarden", "com.azure.authenticator", "tw.skyhong.pocketlog", "com.example.private")) {
            assertFalse(RecordingRules.contextAllowed(pkg, setOf(pkg), setOf("com.example.private"), "tw.skyhong.pocketlog"))
        }
        assertTrue(RecordingRules.contextAllowed("org.example.reader", setOf("org.example.reader"), emptySet(), "tw.skyhong.pocketlog"))
        assertFalse(RecordingRules.contextAllowed("org.example.other", setOf("org.example.reader"), emptySet(), "tw.skyhong.pocketlog"))
    }
    @Test fun sessionEventsSplitWithoutInventingGapsOrOngoingTime() {
        val scan = Sessions.scan(listOf(AppEvent(100, "a.app", true), AppEvent(200, "b.app", true), AppEvent(250, "a.app", false), AppEvent(300, "", false)), null, 0, 1000)
        assertEquals(listOf(Session("a.app", 100, 200), Session("b.app", 200, 300)), scan.sessions)
        assertNull(scan.openApp)
        val open = Sessions.scan(listOf(AppEvent(100, "a.app", true)), null, 0, 200)
        assertTrue(open.sessions.isEmpty())
        val closed = Sessions.scan(listOf(AppEvent(300, "a.app", false)), open.openApp, open.openStart, 400)
        assertEquals(Session("a.app", 100, 300), closed.sessions.single())
        assertEquals(closed.sessions.single().id, Session("a.app", 100, 300).id)
    }
    @Test fun longSessionsAreBoundedAndCheckpointsResumeAtBoundary() {
        val gap = RecordingRules.MAX_SESSION
        val scan = Sessions.scan(emptyList(), "a.app", 100, 100 + gap * 3 + 10)
        assertEquals(3, scan.sessions.size)
        assertTrue(scan.sessions.all { it.end - it.start == gap })
        assertEquals(100 + gap * 3, scan.openStart)
    }
    @Test fun unicodeCapDoesNotSplitSurrogatesAndTextIsDeduplicated() {
        assertEquals("a", RecordingRules.cap("a😀", 2))
        assertEquals("hello world", RecordingRules.normalize(listOf("hello  world", "hello world", "  ")))
    }
    @Test fun retryClassificationAndRetryAfterAreBounded() {
        assertTrue(RetryPolicy.permanent(401)); assertTrue(RetryPolicy.permanent(413))
        for (status in listOf(408, 425, 429, 500, 503)) assertFalse(RetryPolicy.permanent(status))
        assertEquals(86_400_000, RetryPolicy.parseDelay("999999999999"))
        assertEquals(1000, RetryPolicy.parseDelay("-1"))
        assertEquals(60_000, RetryPolicy.parseDelay("invalid"))
        assertEquals(60_000, RetryPolicy.parseDelay("Wed, 21 Oct 2015 07:28:00 GMT", java.time.Instant.parse("2015-10-21T07:27:00Z").toEpochMilli()))
    }
    private class MemoryFiles : JournalFiles {
        val data = mutableMapOf<String, ByteArray>()
        override fun names(prefix: String) = data.keys.filter { it.startsWith(prefix) }.sorted()
        override fun size(name: String) = data[name]?.size?.toLong() ?: 0
        override fun write(name: String, clear: ByteArray) { data[name] = clear.copyOf() }
        override fun read(name: String) = data[name]?.copyOf()
        override fun remove(name: String) { data.remove(name) }
    }
    @Test fun replayCheckpointOnlyTracksOneExistingArchiveAndItsScope() {
        val files = MemoryFiles()
        val now = 2_000_000_000L
        val until = now + RecordingRules.RAW_TTL
        val first = "preview_${now}_first_${now}_ctx"
        val second = "preview_${now}_second_${now}_ctx"
        val pending = "q_${now}_pending_${now}_ctx"
        val a = ReplayCheckpoint.Point(RecordingRules.digest("destination A"), 123L, .25, RecordingRules.digest("id"))
        val b = ReplayCheckpoint.Point(RecordingRules.digest("destination B"), 321L, .5)
        files.write(pending, byteArrayOf(1))
        ReplayCheckpoint.write(files, a, pending, until, now)
        ReplayCheckpoint.write(files, a, first, until, now)
        assertNull(ReplayCheckpoint.read(files, now))
        files.write(first, byteArrayOf(1))
        files.write(second, byteArrayOf(2))
        ReplayCheckpoint.write(files, a, first, until, now)
        ReplayCheckpoint.forget(files, b.key, now)
        assertEquals(a, ReplayCheckpoint.read(files, now))
        ReplayCheckpoint.write(files, b, second, until, now)
        assertEquals(1, files.names("replayposition_").size)
        assertTrue(files.size(files.names("replayposition_").single()) < 512)
        val store = LocalReplay(files)
        store.delete(LocalReplay.Ref(first, now, true))
        assertEquals(b, ReplayCheckpoint.read(files, now))
        ReplayCheckpoint.forget(files, b.key, now)
        assertNull(ReplayCheckpoint.read(files, now))
        ReplayCheckpoint.write(files, b, second, until, now)
        store.delete(LocalReplay.Ref(second, now, true))
        ReplayCheckpoint.write(files, b, second, until, now)
        assertTrue(files.names("replayposition_").isEmpty())
    }

    @Test fun savedPositionFollowsOnlyItsOwnAcknowledgedCaptureInEitherOrder() {
        val now = System.currentTimeMillis()
        val point = ReplayCheckpoint.Point(RecordingRules.digest("range"), 570_000L, .5)
        val owner = Credentials("https://example.com", "a".repeat(64))
        for (ackFirst in listOf(false, true)) {
            val files = MemoryFiles()
            val queue = JournalQueue(files) { fail("Unexpected queue loss") }
            val store = LocalReplay(files)
            repeat(2) { i ->
                val body = JSONObject().put("app", "reader").put("at_ms", now - 1000)
                    .put("image_consent", true).put("jpeg_base64", "test")
                queue.enqueue(owner, "/v1/observations", body, now + i, true)
            }
            val (first, other) = queue.entries(owner)
            val ref = LocalReplay.Ref(first.name, now - 1000, false)
            if (ackFirst) queue.acknowledge(first, true)
            else queue.reject(first)
            ReplayCheckpoint.remember(files, point.key, point, ref, now)
            if (!ackFirst) {
                assertTrue(files.names("replayposition_").isEmpty())
                queue.acknowledge(other, true)
                assertNull(ReplayCheckpoint.read(files, now))
                queue.retryRejected(owner)
                queue.acknowledge(queue.entries(owner).single(), true)
            }
            assertEquals(point, ReplayCheckpoint.read(files, now))
            assertNull(ReplayCheckpoint.read(files, now - 1000 + RecordingRules.RAW_TTL))
            store.clearCopies()
        }
    }

    @Test fun delayedReceiptCannotRestoreCancelledExpiredOrSupersededPosition() {
        val now = System.currentTimeMillis()
        val point = ReplayCheckpoint.Point(RecordingRules.digest("range"), 20L, .25)
        for (reason in listOf("no reservation", "clear", "finish", "newer", "expired", "discard", "no copy")) {
            val files = MemoryFiles()
            val store = LocalReplay(files)
            val ref = LocalReplay.Ref("q_${now}_first_${now}_ctx", now, false)
            val copy = ref.name.replaceFirst("q_", "preview_")
            files.write(ref.name, byteArrayOf(1))
            if (reason != "no reservation") store.reserve(ref.name)
            ReplayCheckpoint.remember(files, point.key, point, ref, now)
            assertTrue(files.names("replayposition_").isEmpty())
            val newer = point.copy(offset = 45)
            when (reason) {
                "clear" -> store.clearCopies()
                "finish" -> ReplayCheckpoint.remember(files, point.key, null, null, now)
                "newer" -> {
                    val next = LocalReplay.Ref("preview_${now}_second_${now}_ctx", now, true)
                    files.write(next.name, byteArrayOf(2))
                    ReplayCheckpoint.remember(files, newer.key, newer, next, now)
                }
                "discard" -> JournalQueue(files) {}.clearContexts()
            }
            files.remove(ref.name)
            if (reason != "no copy") files.write(copy, byteArrayOf(1))
            val receipt = if (reason == "expired") now + RecordingRules.RAW_TTL else now
            ReplayCheckpoint.released(files, ref.name, true, receipt)
            assertEquals(reason, if (reason == "newer") newer else null, ReplayCheckpoint.read(files, now))
            store.clearCopies()
        }
    }

    @Test fun archiveCheckpointExpiresWithCaptureOrEarlierEvictionAndClearsOnOptOut() {
        val files = MemoryFiles()
        val store = LocalReplay(files)
        val now = 2_000_000_000L
        val until = now + RecordingRules.RAW_TTL
        val copy = "preview_${now}_first_${now}_ctx"
        val point = ReplayCheckpoint.Point(RecordingRules.digest("range"), 700, .125)
        files.write(copy, byteArrayOf(1))
        ReplayCheckpoint.write(files, point, copy, until + 500, now)
        assertNotNull(ReplayCheckpoint.read(files, until - 1))
        assertNull(ReplayCheckpoint.read(files, until))
        ReplayCheckpoint.write(files, point, copy, until - 100, now)
        assertNull(ReplayCheckpoint.read(files, until - 100))
        ReplayCheckpoint.write(files, point.copy(fraction = Double.NaN), copy, until, now)
        assertNull(ReplayCheckpoint.read(files, now))
        ReplayCheckpoint.write(files, point, copy, until, now)
        repeat(256) { i -> files.write("preview_${now + i + 1}_other_${now + i + 1}_ctx", byteArrayOf(2)) }
        store.prune(now + 300)
        assertTrue(files.names("replayposition_").isEmpty())
        val newest = files.names("preview_").last()
        ReplayCheckpoint.write(files, point, newest, until, now + 300)
        assertNotNull(ReplayCheckpoint.read(files, now + 300))
        store.clearCopies()
        assertTrue(files.names("replayposition_").isEmpty())
    }

    @Test fun regroupedPlaybackNeedsTheSameIdentifiedPictureInTheNewScope() {
        val files = MemoryFiles()
        val store = LocalReplay(files)
        val now = System.currentTimeMillis()
        val from = now - 60_000
        val at = now - 10_000
        fun save(id: String, time: Long) {
            val body = JSONObject().put("app", "notes").put("at_ms", time).put("id", id)
                .put("image_consent", true).put("jpeg_base64", "test")
            store.save("q_${time}_${id}_${time}_ctx", JSONObject().put("destination", "dest").put("body", body))
        }
        save("first", from)
        save("same-a", at)
        save("same-b", at)
        val day = ReplayPeriodDay("dest", from)
        try {
            val original = store.index(from, now, now, "dest", null, emptyList(), null, preview = null)
            assertEquals(3, original.size)
            val id = checkNotNull(original.last().captureId)
            day.remember(ReplayMoment(at, "notes", null, id), .35)
            val target = checkNotNull(day.target(from, now))
            assertEquals(.35, target.fraction, 0.0)
            assertNull(ReplayPeriodDay("other", from).target(from, now))
            assertNull(ReplayPeriodDay("dest", from - 1).target(from, now))
            assertNull(day.target(from, at))
            assertFalse(target.matches(ReplayMoment(at, "other", null, id)))
            assertFalse(target.matches(ReplayMoment(at + 1, "notes", null, id)))
            assertFalse(target.matches(original[1]))
            val batches = mutableListOf<List<ReplayMoment>>()
            val previews = mutableListOf<String?>()
            fun load(bookmark: Long? = null, deleted: List<LocalReplay.Deletion> = emptyList()) =
                store.index(from, now, now, "dest", null, deleted, bookmark, playable = { batches.add(it) },
                    regrouped = target) { previews.add(it.captureId) }
            assertEquals(original.map { it.captureId }, load().map { it.captureId })
            assertEquals(id, previews.single())
            assertEquals(id, batches.first().single().captureId)
            assertTrue(batches.all { batch -> batch.any(target::matches) })
            load(from)
            assertEquals("first", previews.last())
            val deleted = LocalReplay.Deletion(at, "notes", id, "deleted")
            assertFalse(load(deleted = listOf(deleted)).any(target::matches))
            assertEquals("first", previews.last())
            day.remember(ReplayMoment(at, "notes", original.last().local, null), .5)
            assertNull(day.target(from, now))
        } finally {
            ReplayPeriodDay.clear()
        }
    }

    @Test fun replayPreviewsTheBookmarkBeforeReadingEarlierEnvelopes() {
        val files = MemoryFiles()
        val queue = JournalQueue(files) {}
        val now = System.currentTimeMillis()
        val from = now - 1_200_000
        val bookmark = now - 20_000
        val other = Credentials("https://example.com", "b".repeat(64))
        for (i in 0..120) {
            val at = from + i * 10_000
            val body = JSONObject().put("app", "notes").put("at_ms", at).put("id", "note-$at")
                .put("image_consent", true).put("jpeg_base64", "test")
            queue.enqueue(if (i == 119) other else null, "/v1/observations", body, at)
        }
        // Missing sidecars require full record reads for the earlier pictures.
        files.names("q_").filter { !it.endsWith("_${bookmark}_ctx") }.forEach { files.remove(LocalReplay.queueIndex(it)) }
        val reads = mutableListOf<String>()
        val replay = LocalReplay(object : JournalFiles by files {
            override fun read(name: String): ByteArray? {
                reads.add(name)
                return files.read(name)
            }
        })
        val previews = mutableListOf<Long>()
        val moments = replay.index(from, now + 1, now, null, null, emptyList(), bookmark) {
            previews.add(it.at)
            assertEquals(1, reads.size)
            assertTrue(reads.single().endsWith("_${bookmark}_ctx"))
        }
        assertEquals(listOf(bookmark), previews)
        assertEquals((0..120).filter { it != 119 }.map { from + it * 10_000 }, moments.map { it.at })
        reads.clear()
        val batches = mutableListOf<Int>()
        replay.index(from, now + 1, now, null, null, emptyList(), from, playable = { list ->
            batches.add(list.size)
            assertEquals(2 * list.size, reads.size)
            assertEquals((0 until list.size).map { from + it * 10_000 }, list.map { it.at })
        }, preview = null)
        assertEquals(listOf(1, 2, 3, 4, 5, 13, 52), batches)
        val deleted = LocalReplay.Deletion(bookmark, "notes", "note-$bookmark", "deleted")
        previews.clear()
        replay.index(from, now + 1, now, null, null, listOf(deleted), bookmark) { previews.add(it.at) }
        assertEquals(listOf(now), previews)
        reads.clear()
        previews.clear()
        val missingTail = replay.index(from, now + 60_000, now, null, null, emptyList(), now + 30_000) {
            previews.add(it.at)
            assertEquals(2, reads.size) // absent metadata, then the latest full envelope
            assertTrue(reads.last().endsWith("_${now}_ctx"))
        }
        assertEquals(listOf(now), previews)
        assertEquals(moments.map { it.at }, missingTail.map { it.at })
        val hidden = LocalReplay.Deletion(now, "notes", "note-$now", "deleted")
        previews.clear()
        replay.index(from, now + 60_000, now, null, null, listOf(hidden), now + 30_000) { previews.add(it.at) }
        assertEquals(listOf(bookmark), previews)
    }

    @Test fun groupedReplayStartsAtVerifiedMemberAcrossUnrelatedLegacyFiles() {
        val now = System.currentTimeMillis()
        val from = now - 1_200_000
        val files = MemoryFiles()
        for (i in 60..119) {
            val at = from + i * 10_000L
            val body = JSONObject().put("app", "notes").put("at_ms", at)
                .put("image_consent", true).put("jpeg_base64", "test")
            val entry = JSONObject().put("destination", "local").put("path", "/v1/observations").put("body", body)
            files.write("q_${at}_sample_${at}_ctx", entry.toString().toByteArray())
        }
        val first = JSONObject().put("app", "other").put("start_ms", from).put("end_ms", from + 600_000)
        val second = JSONObject().put("app", "notes").put("start_ms", now - 10_000).put("end_ms", now)
        val cards = listOf(first, second)
        var preview: JSONObject? = null
        LocalTimeline(files).render(from, now, JSONObject().put("cards", JSONArray(cards))) { snapshot ->
            preview = CardCapture.periodScope(List(2) { snapshot.getJSONArray("cards").getJSONObject(it) }, "test")
        }
        for (scope in listOf(checkNotNull(preview), checkNotNull(CardCapture.periodScope(cards, "test")))) {
            assertEquals(now - 10_000, scope.getLong("phone_probe_ms"))
            var reads = 0
            val store = LocalReplay(object : JournalFiles by files {
                override fun read(name: String): ByteArray? {
                    if (name.startsWith("q_")) reads++
                    return files.read(name)
                }
            })
            var firstRead = 0
            store.index(from, now, now, null, scope, emptyList(), null) { firstRead = reads }
            assertEquals(1, firstRead)
        }
    }

    @Test fun replayListingPrefersTheQueueAndSkipsUnrelatedRecordsInOnePass() {
        val files = MemoryFiles()
        val now = System.currentTimeMillis()
        val suffix = "${now}_capture_${now}_ctx"
        val rejected = "r_${now}_second_${now}_ctx"
        val saved = "preview_${now}_third_${now}_ctx"
        for (name in listOf("preview_$suffix", "q_$suffix", "r_$suffix", rejected, saved,
                "queuedmeta_$suffix", "preview_${suffix}meta", "q_${now}_other_text_ctx", "misc_$suffix")) {
            files.write(name, byteArrayOf(1))
        }
        var passes = 0
        val replay = LocalReplay(object : JournalFiles by files {
            override fun names(prefix: String): List<String> = error("Unexpected additional directory listing")
            override fun matchingNames(accept: (String) -> Boolean): List<String> {
                passes++
                return files.matchingNames(accept)
            }
        })
        assertEquals(listOf("q_$suffix", rejected, saved), replay.candidates(now, now + 1, now).map { it.name })
        assertEquals(1, passes)
    }

    @Test fun scopedListingFiltersOtherPeriodsBeforeFileChecks() {
        val files = MemoryFiles()
        val now = System.currentTimeMillis()
        val from = now - 3_600_000L
        val to = from + 15 * 60_000L
        repeat(2160) { i ->
            val at = now - (2160 - i) * 10_000L
            files.write("q_${at}_demo_${at}_ctx", byteArrayOf(1))
        }
        val late = "r_${now}_legacy_ctx"
        files.write(late, byteArrayOf(1))
        files.write("preview_${from - 1}_legacy_ctx", byteArrayOf(1))
        files.write("q_${now - RecordingRules.CONTEXT_TTL}_expired_${from}_ctx", byteArrayOf(1))
        var accepted = 0
        val store = LocalReplay(object : JournalFiles by files {
            override fun matchingNames(accept: (String) -> Boolean) = files.matchingNames(accept).also { accepted += it.size }
            override fun read(name: String): ByteArray? = error("Listing must not read a record")
        })
        val refs = store.candidates(from, to, now)
        assertEquals(91, accepted)
        assertEquals(List(90) { from + it * 10_000L }, refs.filter { it.exactTime }.map { it.at })
        assertEquals(late, refs.single { !it.exactTime }.name)
    }

    @Test fun stalePartFallbackSkipsOtherDestinationsAppsGapsAndDeletions() {
        val now = System.currentTimeMillis()
        val card = JSONObject().put("start_ms", now - 7_200_000L).put("end_ms", now).put("app", "notes")
        val parts = CardCapture.replayParts(card)
        val store = LocalReplay(MemoryFiles())
        fun save(i: Int, target: String, app: String) {
            val at = parts[i].start
            val body = JSONObject().put("at_ms", at).put("app", app).put("id", "frame-$i")
                .put("image_consent", true).put("jpeg_base64", "test")
            store.save("q_${at}_demo_${at}_ctx", JSONObject().put("destination", target).put("body", body))
        }
        save(0, "other", "notes")
        save(1, "journal", "other")
        save(2, "journal", "notes")
        save(3, "journal", "notes")
        fun find(deleted: List<LocalReplay.Deletion> = emptyList()) =
            store.firstAvailablePart(card, parts, listOf(0, 1, 2, 3), "journal", deleted)
        assertEquals(2, find())
        card.put("capture_gaps", JSONArray().put(JSONObject().put("start_ms", parts[2].start).put("end_ms", parts[2].end)))
        assertEquals(3, find())
        assertNull(find(listOf(LocalReplay.Deletion(parts[3].start, "notes", "frame-3", "mark"))))
    }

    @Test fun damagedPartSearchChecksOtherRangesBeforeABurstAndBoundsReads() {
        val now = System.currentTimeMillis()
        val card = JSONObject().put("start_ms", now - 7_200_000L).put("end_ms", now).put("app", "notes")
        val parts = CardCapture.replayParts(card)
        val files = MemoryFiles()
        var checks = 0
        val store = LocalReplay(object : JournalFiles by files {
            override fun read(name: String): ByteArray? {
                if (name.endsWith("_ctxmeta")) checks++
                return files.read(name)
            }
        })
        fun save(i: Int, offset: Int = 0) {
            val at = parts[i].start + offset * 10_000L
            val body = JSONObject().put("at_ms", at).put("app", "notes").put("id", "frame-$i-$offset")
                .put("image_consent", true).put("jpeg_base64", "test")
            store.save("q_${at}_demo_${at}_ctx", JSONObject().put("destination", "journal").put("body", body))
        }
        repeat(90) { save(1, it) }
        save(2)
        save(3)
        val probes = mutableListOf<Long>()
        val deleted = LocalReplay.Deletion(parts[2].start, "notes", "frame-2-0", "mark")
        fun search(target: String, hit: Long) = store.firstAvailablePart(card, parts, listOf(1, 2, 3), target, listOf(deleted)) { ref, part ->
            assertTrue(ref.at in part.start until part.end)
            probes.add(ref.at)
            ref.at == hit
        }
        assertEquals(3, search("journal", parts[3].start))
        assertEquals(listOf(parts[1].start, parts[3].start), probes)
        assertEquals(3, checks)
        probes.clear()
        assertNull(search("journal", -1))
        assertEquals(12, probes.distinct().size)
        checks = 0
        probes.clear()
        assertNull(search("other", -1))
        assertTrue(probes.isEmpty())
        assertEquals(48, checks)
    }

    @Test fun sparseHintRequiresVerifiedBoundsAndUsesOnlyAnUpperBoundOnDensity() {
        val files = MemoryFiles()
        val replay = LocalReplay(files)
        val now = System.currentTimeMillis()
        val from = now - 1_200_000L
        val card = JSONObject().put("app", "notes").put("start_ms", from).put("end_ms", now)
        val data = JSONObject().put("cards", JSONArray().put(card))
        var reads = 0
        val day = LocalTimeline(object : JournalFiles by files {
            override fun read(name: String): ByteArray? {
                if (name.endsWith("_ctxmeta")) reads++
                return files.read(name)
            }
        })
        fun save(at: Long, target: String) {
            val body = JSONObject().put("at_ms", at).put("app", "notes").put("image_consent", true).put("jpeg_base64", "test")
            replay.save("q_${at}_sample_${at}_ctx", JSONObject().put("destination", target).put("body", body))
        }
        save(from, "local")
        save(now - 10_000L, "journal")
        day.render(from, now, data, destination = "journal")
        assertEquals(2, reads)
        assertTrue(card.getBoolean("phone_sparse"))
        day.render(from, now, data, destination = "other")
        assertFalse(card.has("phone_sparse"))
        assertEquals(from, card.getLong("phone_last_ms"))
        day.render(from, now, data, destination = "journal")
        assertTrue(card.getBoolean("phone_sparse"))
        // An unrelated or broken interior record cannot turn a sparse
        // 20-minute visit into a dense one. Its pixels stay unopened.
        save(from + 600_000L, "other")
        reads = 0
        day.render(from, now, data, destination = "journal")
        assertEquals(2, reads)
        assertTrue(card.getBoolean("phone_sparse"))
        for (i in 1..19) save(from + i * 50_000L, "local")
        reads = 0
        day.render(from, now, data, destination = "journal")
        assertEquals(3, reads) // The first interior sidecar matches. Stop refining.
        assertFalse(card.has("phone_sparse"))
    }

    @Test fun groupedSparseHintCountsAllAppsAndRespectsUnknownBounds() {
        val files = MemoryFiles()
        val store = LocalReplay(files)
        val end = System.currentTimeMillis()
        val start = end - 1_200_000L
        val visits = listOf("a", "b").mapIndexed { i, app ->
            val at = if (i == 0) start else end - 1
            val body = JSONObject().put("at_ms", at).put("app", app).put("image_consent", true).put("jpeg_base64", "test")
            store.save("q_${at}_sample_${at}_ctx", JSONObject().put("destination", "local").put("body", body))
            JSONObject().put("app", app).put("start_ms", start + i * 600_000L).put("end_ms", start + (i + 1) * 600_000L)
        }
        LocalTimeline(files).render(start, end, JSONObject().put("cards", JSONArray(visits)))
        assertTrue(CardCapture.sparsePeriod(visits, start, end - 1))
        visits.last().put("phone_candidate_limit", 21)
        assertFalse(CardCapture.sparsePeriod(visits, start, end - 1))
        visits.last().remove("phone_candidate_limit")
        assertFalse(CardCapture.sparsePeriod(visits, start, end - 1))
    }

    @Test fun sparseVisitWithTwentyOtherAppCapturesUsesOnlyEnoughSidecarsToProveTheGap() {
        val files = MemoryFiles()
        val replay = LocalReplay(files)
        val now = System.currentTimeMillis()
        val from = now - 1_200_000L
        val card = JSONObject().put("app", "notes").put("start_ms", from).put("end_ms", now)
        val data = JSONObject().put("cards", JSONArray().put(card))
        val reads = mutableListOf<String>()
        val day = LocalTimeline(object : JournalFiles by files {
            override fun read(name: String): ByteArray? {
                if (name.startsWith("preview_")) reads.add(name)
                return files.read(name)
            }
        })
        fun save(at: Long, app: String) {
            val body = JSONObject().put("at_ms", at).put("app", app).put("image_consent", true).put("jpeg_base64", "test")
            replay.save("q_${at}_sample_${at}_ctx", JSONObject().put("destination", "local").put("body", body))
        }
        save(from, "notes")
        save(now - 1, "notes")
        for (i in 1..20) save(from + i * 50_000L, "other")
        day.render(from, now, data)
        assertTrue(card.optBoolean("phone_sparse"))
        assertEquals(4, reads.size)
        assertTrue(reads.all { it.endsWith("_ctxmeta") })
        // No extra picture reads to refine a hint when an interior sidecar is missing.
        files.remove(reads[2])
        reads.clear()
        day.render(from, now, data)
        assertTrue(reads.all { it.endsWith("_ctxmeta") })
        assertFalse(card.optBoolean("phone_sparse"))
    }

    @Test fun offCentreOfflineGapUsesOnlyExistingCandidateTimes() {
        val now = System.currentTimeMillis()
        val from = now - 1_200_000L
        val files = MemoryFiles()
        val replay = LocalReplay(files)
        val card = JSONObject().put("app", "notes").put("start_ms", from).put("end_ms", now)
            .put("screen_derived", true)
        val data = JSONObject().put("cards", JSONArray().put(card))
        var reads = 0
        val day = LocalTimeline(object : JournalFiles by files {
            override fun read(name: String): ByteArray? {
                if (name.startsWith("preview_")) reads++
                return files.read(name)
            }
        })
        fun save(i: Int) {
            val at = from + i * 30_000L
            val body = JSONObject().put("at_ms", at).put("app", "notes").put("image_consent", true).put("jpeg_base64", "test")
            replay.save("q_${at}_gap_${at}_ctx", JSONObject().put("destination", "local").put("body", body))
        }
        for (i in 0..39) if (i !in 4..8) save(i)
        day.render(from, now, data)
        assertEquals(2, reads)
        assertTrue(card.optBoolean("phone_time_gap"))
        assertFalse(card.optBoolean("phone_sparse"))
        // Like the playback track, count a gap of exactly one minute.
        save(5)
        save(7)
        day.render(from, now, data)
        assertTrue(card.optBoolean("phone_time_gap"))
        assertEquals(4, reads)
        // Once all intervals are shorter, clear the old flag.
        for (i in listOf(4, 6, 8)) save(i)
        day.render(from, now, data)
        assertFalse(card.has("phone_time_gap"))
        assertEquals(6, reads)
    }

    @Test fun anotherAppCannotHideAnOffCentreBreakSuggestedByLocalObservations() {
        val now = System.currentTimeMillis()
        val from = now - 1_200_000L
        val files = MemoryFiles()
        val replay = LocalReplay(files)
        val reads = mutableListOf<String>()
        val day = LocalTimeline(object : JournalFiles by files {
            override fun read(name: String): ByteArray? {
                if (name.startsWith("preview_")) reads.add(name)
                return files.read(name)
            }
        })
        val card = JSONObject().put("app", "notes").put("start_ms", from).put("end_ms", now)
        val data = JSONObject().put("cards", JSONArray().put(card))
        fun save(i: Int, app: String, observe: Boolean = true) {
            val at = from + i * 10_000L
            val body = JSONObject().put("at_ms", at).put("app", app).put("id", "sample-$i")
                .put("image_consent", true).put("jpeg_base64", "test")
            replay.save("q_${at}_gap_${at}_ctx", JSONObject().put("destination", "local").put("body", body))
            if (observe && app == "notes") day.recordObservation(body)
        }
        for (i in 0..119) save(i, if (i in 18..42) "other" else "notes")
        day.render(from, now, data)
        assertTrue(card.optBoolean("phone_gap"))
        assertFalse(card.has("phone_time_gap"))
        assertEquals(8, reads.size) // Two endpoints and six candidates inside the quiet minute.
        assertTrue(reads.all { it.endsWith("_ctxmeta") })
        // Missing observations alone cannot prove a gap. Refill the files
        // without changing the local observation timestamps.
        for (i in 18..42) save(i, "notes", observe = false)
        reads.clear()
        day.render(from, now, data)
        assertFalse(card.has("phone_gap"))
        assertTrue(reads.size <= 14 && reads.all { it.endsWith("_ctxmeta") })
        // Unknown metadata also cannot establish a gap or trigger a pixel read.
        for (i in 18..42) save(i, "other", observe = false)
        val missing = from + 300_000L
        files.remove("preview_${missing}_gap_${missing}_ctxmeta")
        reads.clear()
        day.render(from, now, data)
        assertFalse(card.has("phone_gap"))
        assertTrue(reads.size <= 14 && reads.all { it.endsWith("_ctxmeta") })
    }

    @Test fun offlineMiddleGapRequiresEvidenceWithinTheSharedDailyBudget() {
        val now = System.currentTimeMillis()
        val from = now - 1_200_000L
        val files = MemoryFiles()
        val replay = LocalReplay(files)
        val visits = List(4) { JSONObject().put("app", "notes").put("start_ms", from).put("end_ms", now) }
        val data = JSONObject().put("cards", JSONArray(visits))
        val reads = mutableListOf<String>()
        val day = LocalTimeline(object : JournalFiles by files {
            override fun read(name: String): ByteArray? {
                if (name.startsWith("preview_")) reads.add(name)
                return files.read(name)
            }
        })
        fun save(at: Long, app: String) {
            val body = JSONObject().put("at_ms", at).put("app", app).put("image_consent", true).put("jpeg_base64", "test")
            replay.save("q_${at}_middle_${at}_ctx", JSONObject().put("destination", "local").put("body", body))
        }
        save(from, "notes")
        save(now - 1, "notes")
        repeat(40) { save(from + it * 30_000L + 15_000L, "other") }
        day.render(from, now, data)
        assertTrue(visits.first().optBoolean("phone_gap"))
        assertTrue(reads.size <= 14 && reads.all { it.endsWith("_ctxmeta") })
        save(from + 600_000L, "notes")
        day.render(from, now, data)
        assertTrue(visits.none { it.has("phone_gap") })
        save(from + 600_000L, "other")
        files.remove("preview_${from + 600_000L}_middle_${from + 600_000L}_ctxmeta")
        reads.clear()
        day.render(from, now, data)
        assertTrue(visits.none { it.has("phone_gap") })
        assertTrue(reads.all { it.endsWith("_ctxmeta") })
    }

    @Test fun indexedDayPublishesVerifiedCardsBeforeFinishingALongRangeCheck() {
        val now = System.currentTimeMillis()
        val from = now - 1_200_000L
        for ((count, skipped) in listOf(4 to 0, 60 to 0, 60 to 12, 60 to 13, 60 to 47, 60 to 58, 60 to 59)) {
            val files = MemoryFiles()
            val replay = LocalReplay(files)
            val visits = List(count) { i ->
                val at = from + i * 10_000L
                val body = JSONObject().put("at_ms", at).put("app", "notes").put("image_consent", true).put("jpeg_base64", "test")
                val target = if (i == 1 || i < skipped || skipped > 12 && i > skipped) "other" else "local"
                replay.save("q_${at}_demo_${at}_ctx", JSONObject().put("destination", target).put("body", body))
                JSONObject().put("id", "card-$i").put("app", "notes").put("start_ms", at).put("end_ms", at + 10_000)
                    .put("phone_replay", true).put("phone_last_ms", at).put("phone_sparse", true)
            }
            var reads = 0
            val day = LocalTimeline(object : JournalFiles by files {
                override fun read(name: String): ByteArray? {
                    if (name.endsWith("_ctxmeta")) reads++
                    return files.read(name)
                }
            })
            val previews = mutableListOf<JSONObject>()
            val checking = mutableListOf<JSONObject>()
            day.render(from, now, JSONObject().put("cards", JSONArray(visits)), onChecking = {
                assertEquals(12, reads)
                checking.add(it)
            }) {
                assertEquals(when (skipped) { 0 -> 12; 13, 58 -> 16; 47 -> 38; else -> 14 }, reads)
                previews.add(it)
            }
            assertEquals(count, reads)
            if (skipped == 0) assertTrue(checking.isEmpty()) else {
                val provisional = checking.single()
                assertFalse(provisional.getBoolean("phone_scan_complete"))
                val rows = provisional.getJSONArray("cards")
                assertEquals(count, rows.length())
                repeat(count) { i ->
                    val card = rows.getJSONObject(i)
                    assertFalse(card.has("phone_replay") || card.has("phone_last_ms") || card.has("phone_probe_ms"))
                    assertFalse(card.has("phone_sparse"))
                }
            }
            if (count == 4) assertTrue(previews.isEmpty()) else {
                val partial = previews.single().getJSONArray("cards")
                assertEquals(from + skipped * 10_000L, partial.getJSONObject(skipped).getLong("phone_probe_ms"))
                repeat(count) { i ->
                    val card = partial.getJSONObject(i)
                    val expected = when (skipped) {
                        0 -> i in 0..11 && i != 1
                        12 -> i == 12 || i == 59
                        else -> i == skipped
                    }
                    assertEquals(expected, card.getBoolean("phone_replay"))
                    assertFalse(card.has("phone_last_ms"))
                    assertFalse(card.has("phone_sparse"))
                }
            }
            assertFalse(visits[1].getBoolean("phone_replay"))
            val last = if (skipped > 12) skipped else count - 1
            assertEquals(from + last * 10_000L, visits[last].getLong("phone_last_ms"))
        }
    }

    @Test fun firstIndexedPreviewSpansTheDayAndVerifiesEachProposedPeriod() {
        val files = MemoryFiles()
        val store = LocalReplay(files)
        val now = System.currentTimeMillis()
        val from = now - 6 * 3_600_000L
        val visits = List(2160) { i ->
            val at = from + i * 10_000L
            val name = "q_${at}_demo_${at}_ctx"
            val body = JSONObject().put("at_ms", at).put("app", "notes").put("image_consent", true).put("jpeg_base64", "test")
            val entry = JSONObject().put("destination", if (i == 180) "other" else "local").put("body", body)
            files.write(name, entry.toString().toByteArray())
            store.indexQueued(name, entry)
            JSONObject().put("id", "card-$i").put("app", if (i == 360) "other" else "notes")
                .put("start_ms", at).put("end_ms", at + 10_000L).put("phone_replay", true)
        }
        var reads = 0
        val timeline = LocalTimeline(object : JournalFiles by files {
            override fun read(name: String): ByteArray? {
                if (name.startsWith("queuedmeta_")) reads++
                check(!name.startsWith("q_"))
                return files.read(name)
            }
        })
        var previews = 0
        val cached = JSONObject().put("cards", JSONArray(visits)).put("phone_scan_complete", true)
        val day = timeline.render(from, now, cached) { snapshot ->
            assertFalse(snapshot.getBoolean("phone_scan_complete"))
            previews++
            assertEquals(if (previews == 1) 12 else 14, reads)
            val cards = snapshot.getJSONArray("cards")
            val playable = visits.indices.filter { cards.getJSONObject(it).getBoolean("phone_replay") }
            val starts = (0 until 2160 step 180).toList() - setOf(180, 360)
            assertEquals(if (previews == 1) starts else (starts + listOf(181, 361)).sorted(), playable)
            assertEquals(now - 1_800_000L, cards.getJSONObject(1980).getLong("phone_probe_ms"))
            assertFalse(cards.getJSONObject(1980).has("phone_last_ms"))
        }
        assertTrue(day.getBoolean("phone_scan_complete"))
        assertEquals(2, previews)
        assertEquals(2160, reads)
        assertEquals(listOf(180, 360), visits.indices.filterNot { visits[it].getBoolean("phone_replay") })
    }

    @Test fun additionalPeriodsAndLaterMatchesDoNotWaitForTheFullPass() {
        val files = MemoryFiles()
        val store = LocalReplay(files)
        val now = System.currentTimeMillis()
        val from = now - 13 * 1_800_000L
        val visits = List(13) { i ->
            val start = from + i * 1_800_000L
            repeat(if (i == 4) 180 else 10) { j ->
                val at = start + j * 10_000L
                val name = "q_${at}_demo_${at}_ctx"
                val eligible = when (i) {
                    0 -> j == 2
                    1 -> j == 9
                    2 -> false
                    3 -> j == 4
                    4 -> j == 90
                    else -> true
                }
                val body = JSONObject().put("at_ms", at).put("app", "notes").put("image_consent", true).put("jpeg_base64", "test")
                val entry = JSONObject().put("destination", if (eligible) "local" else "other").put("body", body)
                files.write(name, entry.toString().toByteArray())
                store.indexQueued(name, entry)
            }
            JSONObject().put("id", "card-$i").put("app", "notes").put("start_ms", start).put("end_ms", start + 1_800_000L)
        }
        val reads = mutableSetOf<String>()
        val day = LocalTimeline(object : JournalFiles by files {
            override fun read(name: String): ByteArray? {
                if (name.startsWith("queuedmeta_")) check(reads.add(name))
                check(!name.startsWith("q_"))
                return files.read(name)
            }
        })
        val previews = mutableListOf<JSONArray>()
        day.render(from, now, JSONObject().put("cards", JSONArray(visits))) { snapshot ->
            assertTrue(reads.size <= 48)
            previews.add(snapshot.getJSONArray("cards"))
        }
        assertEquals(2, previews.size)
        assertFalse(previews.first().getJSONObject(0).getBoolean("phone_replay"))
        val second = previews.last()
        assertEquals(from + 20_000L, second.getJSONObject(0).getLong("phone_probe_ms"))
        assertEquals(from + 1_890_000L, second.getJSONObject(1).getLong("phone_probe_ms"))
        assertEquals(from + 5_440_000L, second.getJSONObject(3).getLong("phone_probe_ms"))
        assertEquals(from + 8_100_000L, second.getJSONObject(4).getLong("phone_probe_ms"))
        assertEquals(listOf(2), visits.indices.filterNot { second.getJSONObject(it).getBoolean("phone_replay") })
    }

    @Test fun overlappingPeriodsNeedTheirOwnVerifiedPicture() {
        val files = MemoryFiles()
        val store = LocalReplay(files)
        val now = System.currentTimeMillis()
        val from = now - 3_600_000L
        for (i in 0 until 60) {
            val at = from + i * 60_000L
            val name = "q_${at}_demo_${at}_ctx"
            val body = JSONObject().put("at_ms", at).put("app", if (i == 1) "calendar" else "notes")
                .put("image_consent", true).put("jpeg_base64", "test")
            val entry = JSONObject().put("destination", "local").put("body", body)
            files.write(name, entry.toString().toByteArray())
            store.indexQueued(name, entry)
        }
        val visits = listOf("notes", "calendar", "absent").map { app ->
            JSONObject().put("app", app).put("source", "user").put("start_ms", from).put("end_ms", from + 1_200_000L)
        }
        val snapshots = mutableListOf<List<Boolean>>()
        LocalTimeline(files).render(from, now, JSONObject().put("cards", JSONArray(visits))) { preview ->
            val cards = preview.getJSONArray("cards")
            snapshots.add(visits.indices.map { cards.getJSONObject(it).getBoolean("phone_replay") })
        }
        assertEquals(listOf(listOf(true, false, false), listOf(true, true, false)), snapshots)
    }

    @Test fun indexedTailProbesStayBoundedAndCannotEnableAnUnrelatedVisit() {
        val now = System.currentTimeMillis()
        val from = now - 1_200_000L
        for (readableTail in listOf(false, true)) {
            val files = MemoryFiles()
            val replay = LocalReplay(files)
            repeat(100) { i ->
                val at = from + i * 10_000L
                val body = JSONObject().put("at_ms", at).put("app", "notes").put("image_consent", true).put("jpeg_base64", "test")
                val target = if (readableTail && i == 99) "local" else "other"
                replay.save("q_${at}_demo_${at}_ctx", JSONObject().put("destination", target).put("body", body))
            }
            var reads = 0
            val day = LocalTimeline(object : JournalFiles by files {
                override fun read(name: String): ByteArray? {
                    if (name.endsWith("_ctxmeta")) reads++
                    return files.read(name)
                }
            })
            val visit = JSONObject().put("app", "notes").put("start_ms", from).put("end_ms", from + 400_000L)
                .put("phone_replay", true).put("phone_last_ms", now)
            day.render(from, now, JSONObject().put("cards", JSONArray().put(visit))) {
                fail("An out-of-range picture cannot make a visit playable")
            }
            assertFalse(visit.getBoolean("phone_replay"))
            assertFalse(visit.has("phone_last_ms"))
            assertEquals(40 + if (readableTail) 1 else 24, reads)
        }
    }

    @Test fun earlyMatchDoesNotHideTheNextSparseVisitUntilTheCompleteScan() {
        val now = System.currentTimeMillis()
        val from = now - 2_400_000
        val files = MemoryFiles()
        for (i in 0 until 240) {
            val at = from + i * 10_000L
            val app = when (i) { 0 -> "first"; 180 -> "middle"; else -> "other" }
            val body = JSONObject().put("app", app).put("at_ms", at).put("image_consent", true).put("jpeg_base64", "test")
            val entry = JSONObject().put("destination", "local").put("path", "/v1/observations").put("body", body)
            files.write("q_${at}_sample_${at}_ctx", entry.toString().toByteArray())
        }
        val visits = listOf("first", "middle").mapIndexed { i, app ->
            JSONObject().put("app", app).put("start_ms", from + i * 1_200_000L).put("end_ms", from + (i + 1) * 1_200_000L)
        }
        var reads = 0
        val day = LocalTimeline(object : JournalFiles by files {
            override fun read(name: String): ByteArray? {
                if (name.startsWith("q_")) reads++
                return files.read(name)
            }
        })
        val previews = mutableListOf<List<Boolean>>()
        day.render(from, now, JSONObject().put("cards", JSONArray(visits))) { snapshot ->
            assertTrue(reads <= 6)
            val cards = snapshot.getJSONArray("cards")
            previews.add(List(2) { cards.getJSONObject(it).getBoolean("phone_replay") })
        }
        assertEquals(listOf(listOf(true, false), listOf(true, true)), previews)
        assertEquals(from + 1_800_000L, visits.last().getLong("phone_first_ms"))
    }

    @Test fun sparseLegacyDayAndControlsDoNotWaitForUnrelatedEnvelopes() {
        val now = System.currentTimeMillis()
        val from = now - 1_200_000
        for ((skip, matches) in (0..4).map { 0 to it } + listOf(2 to 2, 60 to 1, 60 to 2, 119 to 2, 120 to 1,
                17 to 1, 77 to 2, 103 to 1)) {
            val files = MemoryFiles()
            for (i in 0..120) {
                val at = from + i * 10_000L
                val body = JSONObject().put("app", if (i in skip until skip + matches) "notes" else "other").put("at_ms", at)
                    .put("image_consent", true).put("jpeg_base64", "test")
                val entry = JSONObject().put("destination", "local").put("path", "/v1/observations").put("body", body)
                files.write("q_${at}_sample_${at}_ctx", entry.toString().toByteArray())
            }
            var reads = 0
            val counted = object : JournalFiles by files {
                override fun read(name: String): ByteArray? {
                    if (name.startsWith("q_")) reads++
                    return files.read(name)
                }
            }
            val card = JSONObject().put("id", "visit").put("app", "notes").put("start_ms", from).put("end_ms", now + 1)
            var early: JSONObject? = null
            val legacyIndex = LocalReplay.LegacyIndex()
            val day = LocalTimeline(counted, legacyIndex)
            val suggested = skip in listOf(17, 77, 103)
            if (suggested || matches == 0) {
                // A text-only observation comes first. Even a timestamp that
                // matches a filename must not bypass the app check.
                day.recordObservation(JSONObject().put("id", "text").put("app", "notes").put("at_ms", from + 1))
                day.recordObservation(JSONObject().put("id", "hint").put("app", "notes")
                    .put("at_ms", from + (if (matches == 0) 17 else skip) * 10_000L))
            }
            day.render(from, now + 1, JSONObject().put("cards", JSONArray().put(card))) { snapshot ->
                assertTrue("skip=$skip reads=$reads", reads <= when {
                    skip >= 119 -> 3
                    suggested -> 2
                    skip == 60 -> 6
                    else -> 5
                })
                val preview = snapshot.getJSONArray("cards").getJSONObject(0)
                assertTrue(preview.getBoolean("phone_replay"))
                assertEquals(from + skip * 10_000L, preview.getLong("phone_probe_ms"))
                early = preview
            }
            assertEquals(matches > 0, early != null)
            assertEquals(matches > 0, card.getBoolean("phone_replay"))
            assertFalse(early?.has("phone_last_ms") == true)
            assertFalse(card.has("phone_probe_ms"))
            if (matches > 0) assertEquals(from + (skip + matches - 1) * 10_000L, card.getLong("phone_last_ms"))
            assertTrue(reads <= 121)
            reads = 0
            val batches = mutableListOf<Int>()
            LocalReplay(counted).index(from, now + 1, now, null, early ?: card, emptyList(), null, playable = {
                assertEquals(it.size, reads)
                batches.add(it.size)
            }, preview = null)
            assertEquals((1..matches).toList(), batches)
            assertEquals(121, reads)
            // The same screen can reuse the day's envelope checks. After
            // one complete index even rejected apps cost no further reads.
            val player = LocalReplay(counted, legacyIndex)
            reads = 0
            assertEquals(matches, player.index(from, now + 1, now, null, card, emptyList(), null, preview = null).size)
            assertTrue(reads <= matches)
            reads = 0
            assertEquals(matches, player.index(from, now + 1, now, null, card, emptyList(), null, preview = null).size)
            assertEquals(0, reads)
        }
    }

    @Test fun sharedLegacyIndexCannotGrantAccessToAnotherDestinationOrMissingPixels() {
        val files = MemoryFiles()
        val now = System.currentTimeMillis()
        val name = "q_${now}_old_ctx"
        val body = JSONObject().put("id", "capture").put("app", "notes").put("at_ms", now)
            .put("image_consent", true).put("jpeg_base64", "test")
        val entry = JSONObject().put("destination", "first").put("path", "/v1/observations").put("body", body)
        files.write(name, entry.toString().toByteArray())
        val store = LocalReplay(files, LocalReplay.LegacyIndex())
        val ref = store.candidates(now, now + 1, now).single()
        assertNotNull(store.moment(ref, "first", now, now + 1, null, now))
        assertNull(store.moment(ref, "second", now, now + 1, null, now))
        assertNull(store.moment(ref, "first", now + 1, now + 2, null, now))
        assertNull(store.moment(ref, "first", now, now + 1, null, now + RecordingRules.CONTEXT_TTL))
        body.put("image_consent", false)
        files.write(name, entry.toString().toByteArray())
        assertNull(store.withFrame(ref, "first", now, now + 1, null, now) { _, _, _ -> true })
        files.remove(name)
        assertNull(store.moment(ref, "first", now, now + 1, null, now))
    }

    @Test fun offlineCardRechecksCollisionHintsBeforePreviewAndPixelRead() {
        val files = MemoryFiles()
        val now = System.currentTimeMillis()
        val store = LocalReplay(files)
        val queue = JournalQueue(files) {}
        val from = now - 1000
        // Rust checks the same response through the authenticated timeline route.
        val fixture = checkNotNull(javaClass.getResourceAsStream("/linked-day.json")).bufferedReader().use { JSONObject(it.readText()) }
        val visit = fixture.getJSONArray("cards").getJSONObject(0)
        for (field in listOf("start_ms", "end_ms")) visit.put(field, from + visit.getLong(field))
        val scope = TimelineCacheScope.forPath("/v1/timeline?from_ms=$from&to_ms=$now")
        JournalSnapshotCache(files, "owner").completeRead(fixture, scope, now)
        val day = checkNotNull(JournalSnapshotCache(files, "owner").read(scope, now))
        val card = day.getJSONArray("cards").getJSONObject(0)
        fun add(id: String) {
            queue.enqueue(null, "/v1/observations", JSONObject().put("id", id).put("app", "chat")
                .put("at_ms", from).put("image_consent", true).put("jpeg_base64", "test"), from)
        }
        add("unrelated")
        val ref = store.candidates(from, now, now).single()
        assertNull(store.moment(ref, null, from, now, card, now))
        assertNull(store.withFrame(ref, null, from, now, card, now) { _, _, _ -> true })
        assertNotNull(store.moment(ref, null, from, now, null, now))
        val timeline = LocalTimeline(files)
        timeline.render(from, now, day)
        assertFalse(card.getBoolean("phone_replay"))
        add("matching")
        timeline.render(from, now, day)
        assertTrue(card.getBoolean("phone_replay"))
        assertEquals("matching", store.index(from, now, now, null, card, emptyList(), from, preview = null).single().captureId)
        assertFalse(CardCapture.withoutReplayHints(day).toString().contains("replay_exclusions"))
        assertTrue(card.has("replay_exclusions"))
        assertFalse(CardCapture.excludes(JSONObject(card.toString()).put("id", "other"), "unrelated"))
    }

    @Test fun localPreviewRetainsOnlyApprovedCopiesAndReadsLegacyPendingFramesInScope() {
        val files = MemoryFiles()
        val queue = JournalQueue(files) {}
        val replay = LocalReplay(files)
        val now = System.currentTimeMillis()
        val owner = Credentials("https://example.com", "a".repeat(64))
        val target = JournalQueue.destination(owner)
        fun body(at: Long) = JSONObject().put("app", "reader").put("at_ms", at)
            .put("image_consent", true).put("screenshot", JSONObject().put("format", "webp").put("base64", "test"))
        queue.enqueue(owner, "/v1/observations", body(now - 10), now, true)
        queue.enqueue(owner, "/v1/observations", body(now - 20), now - 1)
        val legacy = files.names("q_").first()
        files.data["q_${now}_old_ctx"] = files.data.remove(legacy)!!
        val refs = replay.candidates(now - 20, now + 1, now)
        assertEquals(2, refs.size)
        val card = JSONObject().put("app", "reader").put("start_ms", now - 21).put("end_ms", now)
            .put("capture_gaps", JSONArray().put(JSONObject().put("start_ms", now - 20).put("end_ms", now - 10)))
        assertEquals(listOf(now - 10), refs.mapNotNull { replay.withFrame(it, target, now - 20, now, card, now) { body, _, _ -> body.getLong("at_ms") } })
        assertTrue(refs.all { replay.withFrame(it, "other", now - 20, now, null, now) { _, _, _ -> true } == null })
        val waiting = replay.candidates(now - 20, now, now).single { it.at == now - 10 }
        assertFalse(waiting.archive)
        assertTrue(replay.moment(waiting, target, now - 20, now, card, now)!!.unsynced)
        replay.delete(waiting)
        assertTrue(files.names("preview_").isNotEmpty())
        queue.entries(owner).forEach { queue.acknowledge(it, allowSavedCopy = true) }
        val saved = replay.candidates(now - 20, now, now).single()
        assertTrue(saved.archive)
        assertEquals(now - 10, replay.withFrame(waiting, target, now - 20, now, null, now) { body, _, _ -> body.getLong("at_ms") })
        assertEquals(now - 10, replay.withFrame(saved, target, now - 20, now, null, now) { body, _, _ -> body.getLong("at_ms") })
        // The index reads the small sidecar and applies the same destination, range and card checks.
        assertEquals(now - 10 to "reader", replay.moment(saved, target, now - 20, now, card, now)?.let { it.at to it.app })
        assertNull(replay.moment(saved, "other", now - 20, now, null, now))
        assertNull(replay.moment(saved, target, now - 20, now, JSONObject(card.toString()).put("app", "other"), now))
        assertNull(replay.moment(saved, target, now - 20, now, null, now + RecordingRules.RAW_TTL))
        assertNull(replay.withFrame(saved, target, now - 20, now, null, now + RecordingRules.RAW_TTL) { _, _, _ -> true })
        replay.prune(now + RecordingRules.RAW_TTL)
        assertTrue(files.names("preview_").isEmpty())
    }

    @Test fun malformedLookupDoesNotHideTheOnlySavedOrQueuedPicture() {
        val now = System.currentTimeMillis()
        val name = "q_${now}_old_${now}_ctx"
        val card = JSONObject().put("app", "reader").put("start_ms", now).put("end_ms", now + 1)
        val body = JSONObject().put("id", "picture").put("app", "reader").put("at_ms", now)
            .put("image_consent", true).put("jpeg_base64", "AQID")
        val entry = JSONObject().put("destination", "owner").put("path", "/v1/observations").put("body", body)
        for (saved in listOf(false, true)) {
            val files = MemoryFiles()
            val reads = mutableListOf<String>()
            val replay = LocalReplay(object : JournalFiles by files {
                override fun read(name: String): ByteArray? {
                    reads.add(name)
                    return files.read(name)
                }
            })
            if (saved) replay.save(name, entry) else files.write(name, entry.toString().toByteArray())
            val ref = replay.candidates(now, now + 1, now).single()
            val lookup = if (saved) ref.name + "meta" else LocalReplay.queueIndex(ref.name)
            val meta = JSONObject().put("destination", "owner").put("app", "reader")
            fun index(owner: String) = replay.index(now, now + 1, now, owner, card, emptyList(), null, preview = null)
            for (bad in listOf(meta.toString(), "{", JSONObject(meta.toString()).put("at_ms", "invalid").toString())) {
                files.write(lookup, bad.toByteArray())
                reads.clear()
                assertEquals("picture", index("owner").single().captureId)
                assertEquals(listOf(lookup, ref.name), reads)
                assertTrue(index("other").isEmpty())
                reads.clear()
                assertNull(replay.moment(ref, "owner", now, now + 1, card, now, indexOnly = true))
                assertEquals(listOf(lookup), reads)
            }
            // An intact index rejecting the current scope must not trigger a full read.
            files.write(lookup, meta.put("at_ms", now).toString().toByteArray())
            reads.clear()
            assertTrue(index("other").isEmpty())
            assertEquals(listOf(lookup), reads)
        }
    }

    @Test fun damagedPendingRecordDoesNotHideItsValidSavedCopy() {
        val now = System.currentTimeMillis()
        val suffix = "${now}_old_ctx"
        val name = "q_$suffix"
        val files = MemoryFiles()
        val card = JSONObject().put("start_ms", now).put("end_ms", now + 1).put("app", "reader")
        val body = JSONObject().put("app", "reader").put("at_ms", now).put("id", "example")
            .put("image_consent", true).put("jpeg_base64", "AQID")
        val entry = JSONObject().put("destination", "owner").put("body", body).put("path", "/v1/observations")
        files.write(name, byteArrayOf(0))
        val broken = object : JournalFiles by files {
            override fun read(name: String): ByteArray? = when (name) {
                "q_$suffix" -> throw javax.crypto.AEADBadTagException()
                "r_$suffix" -> throw java.io.IOException()
                else -> files.read(name)
            }
        }
        for (source in listOf(broken, files)) {
            val store = LocalReplay(source, LocalReplay.LegacyIndex())
            store.save(name, entry)
            val ref = store.candidates(now, now + 1, now).single()
            fun index(target: String, time: Long = now) =
                store.index(now, now + 1, time, target, card, emptyList(), null, preview = null)
            assertTrue(index("owner").single().unsynced)
            assertTrue(index("other").isEmpty())
            assertTrue(index("owner", now + RecordingRules.RAW_TTL).isEmpty())
            assertArrayEquals(byteArrayOf(1, 2, 3), store.withFrame(ref, "owner", now, now + 1, card, now) { _, data, offset ->
                data.copyOfRange(offset, data.size)
            })
            card.put("app", "other")
            assertTrue(index("owner").isEmpty())
            card.put("app", "reader")
            store.clearCopies()
            assertTrue(index("owner").isEmpty())
            assertTrue(files.size(name) > 0)
        }
    }

    @Test fun damagedPendingReadKeepsTheErrorWhenNoCopyCanRecoverIt() {
        val now = System.currentTimeMillis()
        val ref = LocalReplay.Ref("q_${now}_old_ctx", now, false)
        for (failure in listOf(java.io.IOException(), java.io.InterruptedIOException(), InterruptedException())) {
            val attempts = mutableListOf<String>()
            val store = LocalReplay(object : JournalFiles by MemoryFiles() {
                override fun read(name: String): ByteArray? {
                    attempts.add(name)
                    if (name == ref.name) throw failure
                    return null
                }
            })
            val result = runCatching { store.withFrame(ref, null, now, now + 1, null, now) { _, _, _ -> true } }
            assertSame(failure, result.exceptionOrNull())
            assertEquals(if (failure is InterruptedException || failure is java.io.InterruptedIOException) 1 else 3, attempts.size)
        }
    }

    @Test fun offlineSlotsUseTheQueueUntilAcknowledgementAndClearingRevokesPendingSaves() {
        val files = MemoryFiles()
        val owner = Credentials("https://example.com", "a".repeat(64))
        val target = JournalQueue.destination(owner)
        val queue = JournalQueue(files) { error("Unexpected drop") }
        val replay = LocalReplay(files)
        val now = System.currentTimeMillis()
        val encoded = java.util.Base64.getEncoder().encodeToString(ByteArray(200_000) { it.toByte() })
        val body = JSONObject().put("id", "observation").put("app", "reader").put("at_ms", now)
            .put("image_consent", true).put("screenshot", JSONObject().put("format", "jpeg").put("base64", encoded))
        queue.enqueue(owner, "/v1/observations", body, now, true)
        assertTrue(files.data.values.sumOf { it.size } < 201_000)
        val ref = replay.candidates(now, now + 1, now).single()
        fun read(at: Long) = replay.withFrame(ref, target, now, now + 1, null, at) { data, _, _ -> data.getString("id") }
        queue.reject(queue.entries(owner).single())
        assertEquals("observation", read(now))
        queue.retryRejected(owner)
        queue.acknowledge(queue.entries(owner).single(), allowSavedCopy = true)
        assertTrue(files.data.values.sumOf { it.size } < 201_000)
        assertEquals("observation", read(now))
        assertNull(read(now + RecordingRules.RAW_TTL))
        queue.enqueue(owner, "/v1/observations", body, now, true)
        val second = queue.entries(owner).single()
        replay.save(second.name, second.data) // Existing double copy on upgrade.
        val old = replay.candidates(now, now + 1, now).single { !it.archive }
        replay.clearCopies()
        assertEquals("observation", replay.withFrame(old, target, now, now + 1, null, now + RecordingRules.RAW_TTL) { data, _, _ -> data.getString("id") })
        queue.acknowledge(second, allowSavedCopy = true)
        assertTrue(files.data.isEmpty())
        queue.enqueue(owner, "/v1/observations", body, now, true)
        queue.acknowledge(queue.entries(owner).single(), allowSavedCopy = false)
        assertTrue(files.data.isEmpty())
    }

    @Test fun acknowledgedPictureRetriesLocalIoOnlyWhileReserved() {
        val now = System.currentTimeMillis()
        val owner = Credentials("https://example.com", "a".repeat(64))
        val body = JSONObject().put("id", "sample").put("app", "reader").put("at_ms", now)
            .put("image_consent", true).put("jpeg_base64", "AQID")
        fun checkWrite(fault: String, writes: Int, retained: Boolean, losses: Int) {
            val disk = MemoryFiles()
            var attempts = 0
            var drops = 0
            val files = object : JournalFiles by disk {
                override fun write(name: String, clear: ByteArray) {
                    if (name.startsWith("preview_") && name.endsWith("_ctx")) {
                        attempts++
                        assertEquals(1, disk.names("q_").size)
                        if (fault == "revoked") LocalReplay(disk).clearCopies()
                        if (fault == "rename" && attempts == 1) return
                        if (fault == "persistent" || (attempts == 1 && fault in listOf("once", "revoked")))
                            throw java.io.IOException()
                    }
                    if (fault == "index" && name.endsWith("_ctxmeta")) throw java.io.IOException()
                    disk.write(name, clear)
                }
            }
            val queue = JournalQueue(files) { drops++ }
            queue.enqueue(owner, "/v1/observations", body, now, saveLocalReplay = true)
            val entry = queue.entries(owner).single()
            queue.acknowledge(entry, allowSavedCopy = true)
            assertEquals(fault, writes, attempts)
            assertEquals(fault, losses, drops)
            assertTrue(queue.pendingNames().isEmpty())
            assertEquals(0L, disk.size(LocalReplay.reservation(entry.name)))
            val replay = LocalReplay(files)
            val ref = replay.candidates(now, now + 1, now).singleOrNull()
            assertEquals(fault, retained, ref != null)
            if (ref != null) {
                assertEquals(fault != "index", replay.hasIndex(ref))
                val target = JournalQueue.destination(owner)
                assertEquals("reader", replay.moment(ref, target, now, now + 1, null, now)?.app)
                assertNull(replay.moment(ref, "other", now, now + 1, null, now))
                assertArrayEquals(byteArrayOf(1, 2, 3), replay.withFrame(ref, target, now, now + 1, null, now) {
                    _, bytes, offset -> bytes.copyOfRange(offset, bytes.size)
                })
            }
        }
        checkWrite("once", 2, true, 0)
        checkWrite("rename", 2, true, 0)
        checkWrite("index", 1, true, 0)
        checkWrite("revoked", 1, false, 0)
        checkWrite("persistent", 2, false, 1)
    }

    @Test fun reservationsCompeteWithArchivesForTheSameSlotsAndExpireFromCapture() {
        val files = MemoryFiles()
        val replay = LocalReplay(files)
        val now = System.currentTimeMillis()
        val body = JSONObject().put("app", "reader").put("at_ms", now)
            .put("image_consent", true).put("jpeg_base64", "test")
        val data = JSONObject().put("destination", "local").put("body", body)
        val oldest = "q_${now}_first_${now}_ctx"
        replay.reserve(oldest)
        for (i in 1..256) replay.reserve("q_${now + i}_other_${now + i}_ctx")
        replay.prune(now + 256)
        replay.finishUpload(oldest, data, now + 256)
        assertEquals(256, files.data.size)
        assertTrue(replay.candidates(now, now + 300, now + 256).isEmpty())
        replay.finishUpload("q_${now + 1}_other_${now + 1}_ctx", data, now + RecordingRules.RAW_TTL)
        assertEquals(256, files.data.size)
        replay.prune(now + RecordingRules.RAW_TTL + 256)
        assertTrue(files.data.isEmpty())
    }

    @Test fun compactQueueReplaysRawPixelsAndRestoresTheUploadAfterRetry() {
        val now = System.currentTimeMillis()
        val owner = Credentials("https://example.com", "a".repeat(64))
        val other = owner.copy(token = "b".repeat(64))
        val files = MemoryFiles()
        val queue = JournalQueue(files) { error("Unexpected drop") }
        val replay = LocalReplay(files)
        for ((format, length) in listOf("jpeg" to 200_000, "webp" to RecordingRules.MAX_IMAGE_BYTES)) {
            val pixels = ByteArray(length) { it.toByte() }
            val encoded = java.util.Base64.getEncoder().encodeToString(pixels)
            val body = JSONObject().put("id", "sample").put("app", "notes").put("at_ms", now)
                .put("text", "園藝\n筆記").put("image_consent", true).put("replay_consent", false)
                .put("screenshot", JSONObject().put("format", format).put("base64", encoded))
            val original = body.toString()
            queue.enqueue(owner, "/v1/observations", body, now)
            assertEquals(original, body.toString())
            val ref = replay.candidates(now, now + 1, now).single()
            assertTrue(files.data.values.sumOf { it.size } in length..length + 1024)
            assertTrue(queue.entries(other).isEmpty())
            val target = JournalQueue.destination(owner)
            fun verifyImage() {
                assertArrayEquals(pixels, replay.withFrame(ref, target, now, now + 1, null, now) { header, bytes, offset ->
                    assertTrue(offset > 0)
                    assertEquals("", header.getJSONObject("screenshot").getString("base64"))
                    bytes.copyOfRange(offset, bytes.size)
                })
                assertNull(replay.withFrame(ref, "wrong", now, now + 1, null, now) { _, _, _ -> true })
                assertNull(replay.withFrame(ref, target, now, now + 1, null, now + RecordingRules.CONTEXT_TTL) { _, _, _ -> true })
            }
            verifyImage()
            val entry = queue.entries(owner).single()
            assertEquals(original, entry.data.getJSONObject("body").toString())
            queue.reject(entry)
            queue.retryRejected(other)
            assertEquals(0 to 1, queue.counts())
            verifyImage()
            queue.retryRejected(owner)
            assertEquals(original, queue.entries(owner).single().data.getJSONObject("body").toString())
            verifyImage()
            // Existing JSON uploads still work without rewriting any files.
            files.write(entry.name, entry.data.toString().toByteArray())
            assertEquals(original, queue.entries(owner).single().data.getJSONObject("body").toString())
            assertEquals(0, replay.withFrame(ref, target, now, now + 1, null, now) { _, _, offset -> offset })
            queue.acknowledge(entry)
            assertTrue(files.data.isEmpty())
        }
    }

    @Test fun compactReplayKeepsExactImageAndQueuedIndexFollowsRetries() {
        val files = MemoryFiles()
        val owner = Credentials("https://example.com", "a".repeat(64))
        val target = JournalQueue.destination(owner)
        val queue = JournalQueue(files) { error("Unexpected drop") }
        val replay = LocalReplay(files)
        val now = System.currentTimeMillis()
        val encoded = java.util.Base64.getEncoder().encodeToString(ByteArray(200_000) { it.toByte() })
        val body = JSONObject().put("id", "observation").put("app", "reader").put("at_ms", now)
            .put("image_consent", true).put("screenshot", JSONObject().put("format", "jpeg").put("base64", encoded))
        queue.enqueue(owner, "/v1/observations", body, now)
        val entry = queue.entries(owner).single()
        val index = LocalReplay.queueIndex(entry.name)
        assertTrue(files.size(index) in 1..512)
        queue.reject(entry)
        val rejected = replay.candidates(now, now + 1, now).single()
        assertEquals("observation", replay.moment(rejected, target, now, now + 1, null, now)?.captureId)
        assertNull(replay.moment(rejected, "different", now, now + 1, null, now))
        queue.retryRejected(owner)
        queue.acknowledge(queue.entries(owner).single())
        assertTrue(files.data.isEmpty())
        replay.save(entry.name, entry.data)
        val saved = replay.candidates(now, now + 1, now).single()
        assertTrue(files.data.values.sumOf { it.size } < 201_000)
        files.remove(saved.name + "meta")
        assertEquals("observation", replay.moment(saved, target, now, now + 1, null, now)?.captureId)
        fun readImage() = replay.withFrame(saved, target, now, now + 1, null, now) { header, bytes, offset ->
            if (offset == 0) header.getJSONObject("screenshot").getString("base64")
            else java.util.Base64.getEncoder().encodeToString(bytes.copyOfRange(offset, bytes.size))
        }
        assertEquals(encoded, readImage())
        files.write(saved.name, entry.data.toString().toByteArray())
        assertEquals(encoded, readImage())
    }

    @Test fun unidentifiedDeletionNeverResolvesToAnotherPictureDuringSync() {
        val files = MemoryFiles()
        val replay = LocalReplay(files)
        val now = System.currentTimeMillis()
        for ((i, id) in listOf(null, JSONObject.NULL, "", "bad/id").withIndex()) {
            val mark = JSONObject().put("destination", "owner").put("app", "notes").put("at_ms", now).put("id", id)
            files.write("replaydeleted_${now}_$i", mark.toString().toByteArray())
        }
        assertTrue(replay.deleted("owner", now).isEmpty())
        replay.syncDeletes("owner", now) { _, _ -> error("Unidentified mark attempted remote lookup or delete") }
        replay.prune(now + RecordingRules.RAW_TTL)
        assertTrue(files.data.isEmpty())
    }

    @Test fun localPreviewNeverIncludesProtectedOrTextOnlyFramesAndCapsSavedCopies() {
        val files = MemoryFiles()
        val replay = LocalReplay(files)
        val now = System.currentTimeMillis()
        val body = JSONObject().put("image_consent", true).put("jpeg_base64", "test")
            .put("app", "reader").put("at_ms", now)
        val entry = JSONObject().put("body", body).put("destination", "local")
        body.put("protected_screen", true)
        replay.save("q_${now}_private_ctx", entry)
        assertTrue(files.data.isEmpty())
        body.remove("protected_screen")
        for (i in 0..256) replay.save("q_${now + i}_sample_${now + i}_ctx", entry)
        replay.prune(now + 256)
        // 256 pictures, each with its small time/app sidecar.
        assertEquals(512, files.data.size)
        assertFalse(files.data.containsKey("preview_${now}_sample_${now}_ctx"))
        assertFalse(files.data.containsKey("preview_${now}_sample_${now}_ctxmeta"))
        // A moment deleted while the server was unreachable is remembered until it is reconciled.
        replay.markDeleted("owner", now + 5, "reader", "record")
        assertTrue(replay.deleted("other", now).isEmpty())
        assertTrue(replay.deleted("owner", now + RecordingRules.RAW_TTL + 6).isEmpty())
        replay.markDeleted("owner", now + 5, "reader", "record")
        replay.clearCopies()
        runCatching { replay.syncDeletes("owner", now) { _, _ -> error("offline") } }
        assertEquals("record", replay.deleted("owner", now).single().id)
        replay.syncDeletes("owner", now) { path, method ->
            assertEquals("DELETE", method)
            assertEquals("/v1/replay/record", path)
            JSONObject()
        }
        assertTrue(replay.deleted("owner", now).isEmpty())
        replay.clear()
        assertTrue(files.data.isEmpty())
    }

    @Test fun twoHoursOfflineExposeOnlyRetainedRangesAndRemoveExpiredHints() {
        val files = MemoryFiles()
        val replay = LocalReplay(files)
        val now = System.currentTimeMillis()
        val start = now - 7_200_000
        for (i in 0 until 720) {
            val at = start + i * 10_000L
            val body = JSONObject().put("at_ms", at).put("app", "notes")
                .put("image_consent", true).put("jpeg_base64", "test")
            replay.save("q_${at}_demo_${at}_ctx", JSONObject().put("destination", "local").put("body", body))
        }
        replay.prune(now)
        val cards = JSONArray(List(4) { i ->
            JSONObject().put("id", "period-$i").put("app", "notes")
                .put("start_ms", start + i * 1_800_000L).put("end_ms", start + (i + 1) * 1_800_000L)
        })
        val day = JSONObject().put("cards", cards)
        val local = LocalTimeline(files)
        local.render(start, now, day)
        assertEquals(listOf(false, false, true, true), (0..3).map { cards.getJSONObject(it).getBoolean("phone_replay") })
        assertEquals(now - 256 * 10_000, cards.getJSONObject(2).getLong("phone_first_ms"))
        assertEquals(now - 10_000, cards.getJSONObject(3).getLong("phone_last_ms"))
        replay.prune(now + RecordingRules.RAW_TTL)
        local.render(start, now, day)
        assertFalse(cards.getJSONObject(2).has("phone_first_ms"))
        assertFalse(cards.getJSONObject(3).getBoolean("phone_replay"))
    }

    @Test fun legacyReplayHintChecksCaptureTimeAndDestination() {
        val files = MemoryFiles()
        val now = System.currentTimeMillis()
        val body = JSONObject().put("app", "notes").put("at_ms", now - 150)
            .put("image_consent", true).put("jpeg_base64", "test")
        val entry = JSONObject().put("path", "/v1/observations").put("destination", "original").put("body", body)
        files.write("q_${now}_legacy_ctx", entry.toString().toByteArray())
        val cards = JSONArray(List(2) { i -> JSONObject().put("app", "notes").put("id", "period-$i")
            .put("start_ms", now - 200 + i * 100).put("end_ms", now - 100 + i * 100) })
        fun flags(target: String): List<Boolean> {
            LocalTimeline(files).render(now - 200, now, JSONObject().put("cards", cards), destination = target)
            return (0..1).map { cards.getJSONObject(it).getBoolean("phone_replay") }
        }
        assertEquals(listOf(false, false), flags("other"))
        assertEquals(listOf(true, false), flags("original"))
    }

    @Test fun lastCaptureIsIncludedWhenOnlyTheFinalObservationHasAPicture() {
        val files = MemoryFiles()
        val local = LocalTimeline(files)
        val at = System.currentTimeMillis() - 1000
        val first = JSONObject().put("id", "text").put("app", "notes").put("at_ms", at - 10_000)
        val last = JSONObject().put("id", "picture").put("app", "notes").put("at_ms", at)
            .put("image_consent", true).put("jpeg_base64", "test")
        local.recordObservation(first)
        local.recordObservation(last)
        JournalQueue(files) {}.enqueue(null, "/v1/observations", last, at)
        val cards = local.render(at - 11_000, at + 1).getJSONArray("cards")
        assertEquals(1, cards.length())
        val card = cards.getJSONObject(0)
        assertEquals(at + 1, card.getLong("end_ms"))
        assertTrue(card.getBoolean("phone_replay"))
        assertEquals(at, card.getLong("phone_last_ms"))
        val replay = LocalReplay(files)
        val from = card.getLong("start_ms")
        val to = card.getLong("end_ms")
        assertEquals(at, replay.moment(replay.candidates(from, to, at).single(), null, from, to, card, at)?.at)
    }

    @Test fun longCardOffersOnlyPartsWithMatchingPhonePictures() {
        val files = MemoryFiles()
        val queue = JournalQueue(files) {}
        val now = System.currentTimeMillis()
        val from = now - 2_700_000
        val card = JSONObject().put("id", "long").put("app", "notes").put("start_ms", from).put("end_ms", now)
        val middle = from + 1_350_000
        val parts = CardCapture.replayParts(card)
        assertEquals(listOf(TimelineMath.Interval(from, middle), TimelineMath.Interval(middle, now)), parts)
        fun save(at: Long, app: String) {
            val body = JSONObject().put("app", app).put("at_ms", at).put("image_consent", true).put("jpeg_base64", "test")
            queue.enqueue(null, "/v1/observations", body, at)
        }
        fun available(): String {
            LocalTimeline(files).render(from, now, JSONObject().put("cards", JSONArray().put(card)))
            return card.getJSONArray("phone_parts").toString()
        }
        save(from, "unrelated")
        save(middle, "notes")
        assertEquals("[1]", available())
        save(middle - 1, "notes")
        assertEquals("[0,1]", available())
        card.put("capture_gaps", JSONArray().put(JSONObject().put("start_ms", middle).put("end_ms", now)))
        assertEquals("[0]", available())
    }

    @Test fun offlineReplayPresenceFollowsQueueAndSkipsGaps() {
        val files = MemoryFiles()
        val local = LocalTimeline(files)
        val queue = JournalQueue(files) { error("Unexpected drop") }
        val now = System.currentTimeMillis()
        val card = JSONObject().put("id", "synthetic").put("app", "notes")
            .put("start_ms", now - 100).put("end_ms", now)
        val snapshot = JSONObject().put("cards", JSONArray().put(card))
        fun playable() = local.render(now - 100, now, snapshot).getJSONArray("cards")
            .getJSONObject(0).getBoolean("phone_replay")
        assertFalse(playable())
        val body = JSONObject().put("app", "notes").put("at_ms", now - 30)
            .put("image_consent", true).put("jpeg_base64", "test")
        queue.enqueue(null, "/v1/observations", body, now)
        assertTrue(playable())
        card.put("app", "other")
        assertFalse(playable())
        card.put("screen_derived", true)
        assertTrue(playable())
        card.remove("screen_derived")
        card.put("app", "notes")
        card.put("capture_gaps", JSONArray().put(JSONObject().put("start_ms", now - 30).put("end_ms", now)))
        assertFalse(playable())
        card.remove("capture_gaps")
        queue.clearContexts()
        assertFalse(playable())
        assertTrue(files.names(LocalReplay.QUEUE_META).isEmpty())
    }

    @Test fun offlineTimelineRetainsTextAfterTheFirstServerAcknowledgesTheScreenshot() {
        val files = MemoryFiles()
        val queue = JournalQueue(files) {}
        val local = LocalTimeline(files)
        val credentials = Credentials("https://example.com", "a".repeat(64))
        val now = System.currentTimeMillis()
        val capture = JSONObject().put("id", "shot").put("app", "org.example.reader").put("at_ms", now)
            .put("text", "讀到這一頁").put("screenshot", "private image")
        queue.enqueue(null, "/v1/observations", capture, now)
        local.recordObservation(capture)
        val first = queue.entries(credentials).single()
        assertEquals("private image", first.data.getJSONObject("body").getString("screenshot"))
        queue.acknowledge(first)
        assertEquals(0, queue.pending(true))
        val saved = local.render(now - 60_000, now + 1).getJSONArray("cards").getJSONObject(0)
        assertEquals("讀到這一頁", saved.getString("summary"))
        assertTrue(saved.getBoolean("local_record"))
        assertFalse(saved.has("screenshot"))
        assertFalse(files.data.values.any { String(it).contains("private image") })
    }

    @Test fun offlineTimelineUsesCachedCardsForCoveredTimeAndShowsNewLocalSessions() {
        val local = LocalTimeline(MemoryFiles())
        val now = System.currentTimeMillis()
        fun activity(id: String, start: Long, end: Long) = JSONObject().put("id", id)
            .put("app", "org.example.reader").put("start_ms", start).put("end_ms", end)
        local.recordActivities(JSONArray().put(activity("old", now - 40, now - 20)).put(activity("new", now - 10, now)))
        val cached = JSONObject().put("cards", JSONArray().put(activity("server", now - 45, now - 15)))
        val cards = local.render(now - 60_000, now + 1, cached).getJSONArray("cards")
        assertEquals(listOf("server", "usage-new"), (0 until cards.length()).map { cards.getJSONObject(it).getString("id") })
    }

    @Test fun savedSessionIsSplitAtTheJournalBoundaryWithoutChangingItsIdentity() {
        val local = LocalTimeline(MemoryFiles())
        val boundary = TimelineMath.dayStart(java.time.LocalDate.of(2026, 12, 9), java.time.ZoneId.of("Asia/Taipei"))
        val start = boundary - 5 * 60_000L
        val end = boundary + 10 * 60_000L
        local.recordActivities(JSONArray().put(JSONObject().put("id", "crossing").put("app", "org.example.reader")
            .put("start_ms", start).put("end_ms", end)))

        val before = local.render(start, boundary).getJSONArray("cards").getJSONObject(0)
        val after = local.render(boundary, end).getJSONArray("cards").getJSONObject(0)
        assertEquals(boundary, before.getLong("end_ms"))
        assertEquals(boundary, after.getLong("start_ms"))
        assertEquals(start, after.getLong("stored_start_ms"))
        assertEquals(before.getString("id"), after.getString("id"))
        assertEquals(start, local.render(start, end).getJSONArray("cards").getJSONObject(0).getLong("start_ms"))
    }

    @Test fun coveredPreviewCannotLeaveAPhantomCardOutsideTheRequestedWindow() {
        val local = LocalTimeline(MemoryFiles())
        val app = "org.example.reader"
        val preview = listOf(Session(app, 50, 250))
        val server = JSONObject().put("id", "synced").put("app", app).put("start_ms", 100).put("end_ms", 200)
        val cached = JSONObject().put("cards", JSONArray().put(server))
        val cards = local.render(100, 200, cached, preview = preview).getJSONArray("cards")
        assertEquals(1, cards.length())
        assertEquals("synced", cards.getJSONObject(0).getString("id"))
    }

    @Test fun currentUsageAppearsBeforeServerCardsAndOnlyTheirCoveredTimeIsReplaced() {
        val local = LocalTimeline(MemoryFiles())
        val now = System.currentTimeMillis()
        val scan = SessionScan(emptyList(), "org.example.reader", now - 100)
        val preview = scan.withOngoing(now)
        assertTrue(scan.sessions.isEmpty())
        val first = local.render(now - 200, now, preview = preview).getJSONArray("cards").getJSONObject(0)
        assertEquals("app_only", first.getString("source"))
        assertEquals(now, first.getLong("end_ms"))
        val server = JSONObject().put("id", "ai").put("app", "org.example.reader")
            .put("start_ms", now - 80).put("end_ms", now - 30)
        val merged = local.render(now - 200, now, JSONObject().put("cards", JSONArray().put(server)),
            preview = preview).getJSONArray("cards")
        assertEquals(3, merged.length())
        assertEquals(now - 80, merged.getJSONObject(0).getLong("end_ms"))
        assertEquals("ai", merged.getJSONObject(1).getString("id"))
        assertEquals(now - 30, merged.getJSONObject(2).getLong("start_ms"))
        assertEquals(now, merged.getJSONObject(2).getLong("end_ms"))
    }

    @Test fun dayflowCaptureGapsKeepLocalAppUsageVisible() {
        val local = LocalTimeline(MemoryFiles())
        val now = System.currentTimeMillis()
        val server = JSONObject().put("id", "dayflow").put("app", "org.example.reader")
            .put("start_ms", now - 100).put("end_ms", now)
            .put("capture_gaps", JSONArray().put(JSONObject().put("start_ms", now - 70).put("end_ms", now - 20)))
        val day = JSONObject().put("cards", JSONArray().put(server))
        val preview = SessionScan(emptyList(), "org.example.reader", now - 100).withOngoing(now)
        val cards = local.render(now - 200, now, day, preview = preview).getJSONArray("cards")
        assertEquals(2, cards.length())
        assertEquals(server, cards.getJSONObject(0))
        val gap = cards.getJSONObject(1)
        assertEquals(now - 70, gap.getLong("start_ms"))
        assertEquals(now - 20, gap.getLong("end_ms"))
        assertEquals("app_only", gap.getString("source"))
        assertTrue(gap.getBoolean("local_record"))
    }

    @Test fun queuesAreDestinationBoundQuarantinedAndExpireOnFailure() {
        val files = MemoryFiles(); var dropped = 0
        val queue = JournalQueue(files) { dropped++ }
        val a = Credentials("https://example.com", "a".repeat(64))
        val b = Credentials("https://example.com", "b".repeat(64))
        val now = System.currentTimeMillis()
        queue.enqueue(a, "/v1/checkins", JSONObject().put("id", "stable"), now)
        assertTrue(queue.entries(b).isEmpty())
        val entry = queue.entries(a).single()
        queue.reject(entry)
        assertEquals(0 to 1, queue.counts())
        queue.retryRejected(b); assertEquals(0 to 1, queue.counts())
        queue.retryRejected(a); assertEquals(1 to 0, queue.counts())
        assertEquals("stable", queue.entries(a).single().data.getJSONObject("body").getString("id"))
        queue.reject(queue.entries(a).single())
        queue.prune(now + RecordingRules.RAW_TTL)
        assertEquals(0 to 0, queue.counts()); assertEquals(1, dropped)
    }
    @Test fun corruptEntriesCannotBlockQueueAndRevocationRemovesOnlyContexts() {
        val files = MemoryFiles(); var dropped = 0
        val queue = JournalQueue(files) { dropped++ }
        val a = Credentials("https://example.com", "a".repeat(64))
        val now = System.currentTimeMillis()
        files.data["q_${now}_broken"] = "malformed".toByteArray()
        queue.enqueue(a, "/v1/checkins", JSONObject().put("id", "mood"), now)
        queue.enqueue(a, "/v1/observations", JSONObject().put("id", "context"), now)
        assertEquals(2, queue.entries(a).size); assertEquals(1, dropped)
        queue.clearContexts()
        assertEquals("/v1/checkins", queue.entries(a).single().data.getString("path"))
    }
    @Test fun sharedPauseClearsCapturedQueuesIncludingQuarantineButKeepsExplicitJournal() {
        val files=MemoryFiles();val queue=JournalQueue(files){}
        val c=Credentials("https://example.com","a".repeat(64))
        queue.enqueue(c,"/v1/activities",JSONObject().put("id","capture"))
        queue.reject(queue.entries(c).single())
        queue.enqueue(c,"/v1/observations",JSONObject().put("id","context"))
        queue.enqueue(c,"/v1/checkins",JSONObject().put("id","explicit"))
        queue.clearCollected()
        assertEquals(1 to 0,queue.counts())
        assertEquals("/v1/checkins",queue.entries(c).single().data.getString("path"))
    }

    @Test fun captureCadenceIsTenSecondsWithFiveSecondSwitchGap() {
        assertEquals(0L, RecordingRules.nextCaptureDelay(1_000_000, 0, appSwitch = false))
        assertEquals(10_000L, RecordingRules.nextCaptureDelay(1_000_000, 1_000_000, appSwitch = false))
        assertEquals(4_000L, RecordingRules.nextCaptureDelay(1_006_000, 1_000_000, appSwitch = false))
        assertEquals(5_000L, RecordingRules.nextCaptureDelay(1_000_000, 1_000_000, appSwitch = true))
        assertEquals(0L, RecordingRules.nextCaptureDelay(1_010_000, 1_000_000, appSwitch = true))
        // A clock moved backwards never stalls capture.
        assertEquals(0L, RecordingRules.nextCaptureDelay(900_000, 1_000_000, appSwitch = true))
    }
    @Test fun imageBoundsFitTheServerContract() {
        assertEquals(4096, RecordingRules.MAX_IMAGE_EDGE)
        assertEquals(8_500_000, RecordingRules.MAX_IMAGE_PIXELS)
        assertTrue((RecordingRules.MAX_IMAGE_BYTES + 2) / 3 * 4 <= RecordingRules.MAX_IMAGE_BASE64)
        assertTrue(RecordingRules.MAX_IMAGE_BASE64 + 4 * RecordingRules.MAX_TEXT + 1024 <= RecordingRules.MAX_UPLOAD_BODY)
        assertTrue(ScreenChange.isMostlyBlack(IntArray(100) { 0xff000000.toInt() }))
        assertFalse(ScreenChange.isMostlyBlack(IntArray(100) { if (it < 10) 0xffffffff.toInt() else 0xff000000.toInt() }))
    }
    @Test fun largeContextUploadsFitAndJournalReadsSkipThem() {
        val files = MemoryFiles(); val queue = JournalQueue(files) {}
        val c = Credentials("https://example.com", "a".repeat(64))
        val now = System.currentTimeMillis()
        queue.enqueue(c, "/v1/observations", JSONObject().put("id", "shot").put("jpeg_base64", "A".repeat(RecordingRules.MAX_IMAGE_BASE64)), now)
        queue.enqueue(c, "/v1/reflections", JSONObject().put("id", "note"), now + 1)
        var reads = 0
        val counting = object : JournalFiles by files { override fun read(name: String): ByteArray? { reads++; return files.read(name) } }
        assertEquals("note", JournalQueue(counting) {}.pendingReflections(c).single().data.getJSONObject("body").getString("id"))
        assertEquals(1, reads)
        assertEquals(1, JournalQueue(counting) {}.entries(c, 1).size)
        queue.clearContexts()
        assertEquals(1 to 0, queue.counts())
    }
    @Test fun capturesWaitThreeDaysWhileOtherWritesKeepTheirDay() {
        val files = MemoryFiles(); var dropped = 0
        val queue = JournalQueue(files) { dropped++ }
        val c = Credentials("https://example.com", "a".repeat(64))
        val now = System.currentTimeMillis()
        queue.enqueue(c, "/v1/observations", JSONObject().put("id", "shot"), now)
        queue.enqueue(c, "/v1/activities", JSONObject().put("id", "session"), now)
        queue.prune(now + RecordingRules.RAW_TTL)
        assertEquals("/v1/observations", queue.entries(c).single().data.getString("path"))
        assertEquals(1, dropped)
        queue.prune(now + RecordingRules.CONTEXT_TTL - 1)
        assertEquals(1 to 0, queue.counts())
        queue.prune(now + RecordingRules.CONTEXT_TTL)
        assertEquals(0 to 0, queue.counts()); assertEquals(2, dropped)
        assertEquals(72 * 60 * 60 * 1000L, RecordingRules.CONTEXT_TTL)
    }
    @Test fun capturesWaitingForChargerAreSkippedWithoutBlockingOtherUploads() {
        val files = MemoryFiles(); val queue = JournalQueue(files) {}
        val c = Credentials("https://example.com", "a".repeat(64))
        val now = System.currentTimeMillis()
        queue.enqueue(c, "/v1/observations", JSONObject().put("id", "shot"), now)
        queue.enqueue(c, "/v1/cards", JSONObject().put("id", "edit"), now + 1)
        var reads = 0
        val counting = object : JournalFiles by files { override fun read(name: String): ByteArray? { reads++; return files.read(name) } }
        assertEquals("/v1/cards", JournalQueue(counting) {}.entries(c, 32, includeObservations = false).single().data.getString("path"))
        assertEquals(1, reads)
        assertEquals(2, queue.entries(c, 32, includeObservations = true).size)
        assertEquals(1, queue.pending(includeObservations = false))
        assertEquals(2, queue.pending(includeObservations = true))
        val (count, bytes) = queue.observationBacklog()
        assertEquals(1, count); assertTrue(bytes > 0)
    }
    @Test fun overTheByteCapOldCapturesGoBeforeAppSessions() {
        val files = MemoryFiles(); val queue = JournalQueue(files) {}
        val c = Credentials("https://example.com", "a".repeat(64))
        val now = System.currentTimeMillis()
        queue.enqueue(c, "/v1/activities", JSONObject().put("id", "oldest"), now)
        queue.enqueue(c, "/v1/observations", JSONObject().put("id", "shot"), now + 1)
        // Report the capture as huge so the queue is over its byte cap.
        val shot = files.data.keys.single { it.endsWith("_ctx") }
        val big = object : JournalFiles by files {
            // The post-delete check must see the file disappear, just like AtomicFile.
            override fun size(name: String) =
                if (name == shot && name in files.data) RecordingRules.MAX_QUEUE_BYTES + 1 else files.size(name)
        }
        JournalQueue(big) {}.prune(now + 2)
        assertFalse(files.data.containsKey(shot))
        assertEquals("/v1/activities", queue.entries(c).single().data.getString("path"))
    }
    @Test fun suggestedAppsAreInstalledAndNeverSensitiveOrExcluded() {
        val installed = listOf("com.android.chrome", "notion.id", "com.x8bit.bitwarden", "com.example.bankapp", "com.google.android.youtube", "tw.skyhong.pocketlog")
        assertEquals(setOf("com.android.chrome", "notion.id"), RecordingRules.suggested(installed, setOf("com.google.android.youtube"), "tw.skyhong.pocketlog"))
        assertTrue(RecordingRules.suggested(emptyList(), emptySet(), "tw.skyhong.pocketlog").isEmpty())
    }
}
