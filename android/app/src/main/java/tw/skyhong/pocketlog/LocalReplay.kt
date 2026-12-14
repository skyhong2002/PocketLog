package tw.skyhong.pocketlog

import org.json.JSONObject
import java.io.IOException
import java.util.Base64

/**
 * Reads one encrypted frame at a time. The filename index contains no app names or screen content.
 * Each saved copy also gets a tiny encrypted sidecar (time, app, destination) so a replay can be
 * indexed without decrypting every picture.
 */
internal class LocalReplay @JvmOverloads constructor(private val files: JournalFiles, private val legacy: LegacyIndex? = null) {
    // The visible day and its player can scan the same immutable queue files
    // concurrently. Share only authenticated metadata for files lacking a
    // sidecar. Never hold a lock during decryption or cache failed lookups.
    class LegacyIndex {
        private val recent = LinkedHashMap<Pair<String?, Ref>, ReplayMoment>(16, .75f, true)

        @Synchronized fun find(destination: String?, ref: Ref) = recent[destination to ref]

        @Synchronized fun remember(destination: String?, ref: Ref, item: ReplayMoment) {
            recent[destination to ref] = item
            if (recent.size > 512) recent.remove(recent.keys.first())
        }
    }

    /** [pending]: the same capture still waits to upload, so its saved copy is not deletable on its own. */
    data class Ref(val name: String, val at: Long, val archive: Boolean, val pending: Boolean = false,
                   val exactTime: Boolean = true)

    fun save(queueName: String, entry: JSONObject) {
        val body = entry.getJSONObject("body")
        if (!hasImage(body)) return
        val name = queueName.replaceFirst("q_", PREFIX)
        val header = metadata(entry)
        // Keep the original compressed pixels. Base64 is needed on the wire only. A self-contained
        // record still works if a crash leaves the optional, separately encrypted index missing.
        val screenshot = body.optJSONObject("screenshot")
        val format = screenshot?.getString("format") ?: "legacy"
        val encoded = screenshot?.getString("base64") ?: body.getString("jpeg_base64")
        val pixels = Base64.getDecoder().decode(encoded)
        val prefix = (header.put("format", format).toString() + "\n").toByteArray()
        val bytes = prefix + pixels
        pixels.fill(0)
        try {
            files.write(name, bytes)
            // AtomicFile can report a failed rename only through the missing file.
            if (files.size(name) == 0L) throw IOException()
            try {
                files.write(name + META, prefix)
            } catch (_: IOException) {
                // The authenticated record contains this same header. A
                // missing optional index must not trigger another image write.
            }
        } finally {
            bytes.fill(0)
            prefix.fill(0)
        }
    }

    private fun metadata(entry: JSONObject): JSONObject {
        val body = entry.getJSONObject("body")
        return JSONObject().put("destination", entry.getString("destination"))
            .put("at_ms", body.getLong("at_ms")).put("id", body.opt("id") as? String).put("app", body.getString("app"))
    }

    fun indexQueued(name: String, entry: JSONObject) {
        if (!hasImage(entry.getJSONObject("body"))) return
        val bytes = metadata(entry).toString().toByteArray()
        try { files.write(queueIndex(name), bytes) } finally { bytes.fill(0) }
    }

    // A reservation consumes a saved-copy slot from capture time, without duplicating pixels.
    // Clearing copies revokes it even if the switch is later turned back on before upload.
    fun reserve(name: String) = files.write(reservation(name), byteArrayOf(1))

    fun finishUpload(name: String, entry: JSONObject, now: Long) {
        val marker = reservation(name)
        fun reserved(at: Long) = files.size(marker) > 0L && timestamp(name) > at - RecordingRules.RAW_TTL &&
            entry.getJSONObject("body").getLong("at_ms") > at - RecordingRules.RAW_TTL &&
            files.read(marker)?.singleOrNull() == 1.toByte()
        if (!reserved(now)) return
        try {
            save(name, entry)
        } catch (failure: IOException) {
            // Retry only local I/O, once, before the acknowledged queue
            // entry is released. Clearing the reservation cancels the retry.
            if (Thread.currentThread().isInterrupted) throw failure
            if (reserved(System.currentTimeMillis())) save(name, entry)
        }
    }

    fun release(name: String) = files.remove(reservation(name))

    fun prune(now: Long) {
        files.names(DELETED).filter { timestamp(it) <= now - RecordingRules.RAW_TTL }.forEach(files::remove)
        val names = files.names(PREFIX).toSet()
        names.filter { it.endsWith(META) && it.removeSuffix(META) !in names }.forEach(files::remove)
        // A crash after writing the archive can leave its reservation alongside it.
        names.filter { it.endsWith(HOLD) && it.removeSuffix(HOLD) in names }.forEach(files::remove)
        names.filterNot { it.endsWith(META) || it.endsWith(HOLD) && it.removeSuffix(HOLD) in names }.sortedDescending().filter { name ->
            val at = timestamp(name)
            if (at <= now - RecordingRules.RAW_TTL || at > now + 60_000) {
                remove(name)
                false
            } else true
        }.drop(256).forEach(::remove)
    }

    private fun remove(name: String) { ReplayCheckpoint.removeCopy(files, name); files.remove(name + META) }

    fun clearCopies() {
        files.names(PREFIX).forEach(files::remove)
        ReplayCheckpoint.clear(files)
    }

    fun clear() {
        clearCopies()
        files.names(DELETED).forEach(files::remove)
    }

    /**
     * Remembers that the owner deleted the moment at [at] in [app] while the server could not be told,
     * so its server copy is deleted (and never shown) once the server is reachable again.
     */
    fun markDeleted(target: String, at: Long, app: String, id: String) {
        require(ReplayFrames.validId.matches(id))
        val bytes = JSONObject().put("at_ms", at).put("app", app).put("id", id).put("destination", target).toString().toByteArray()
        val key = RecordingRules.digest("$target\n$app\n$id")
        try { files.write("$DELETED${at}_$key", bytes) } finally { bytes.fill(0) }
    }

    data class Deletion(val at: Long, val app: String, val id: String, val name: String) {
        fun matches(moment: ReplayMoment) = moment.at == at && moment.app == app && id == moment.deletionId
    }

    fun deleted(target: String, now: Long): List<Deletion> = files.names(DELETED).mapNotNull { name ->
        val bytes = files.read(name) ?: return@mapNotNull null
        try {
            val mark = JSONObject(String(bytes, Charsets.UTF_8))
            val at = mark.getLong("at_ms")
            if (at <= now - RecordingRules.RAW_TTL) { files.remove(name); return@mapNotNull null }
            if (mark.optString("destination") != target) return@mapNotNull null
            // Older unaddressed marks expire normally. A time and an app cannot name a picture.
            val id = mark.opt("id") as? String ?: return@mapNotNull null
            if (!ReplayFrames.validId.matches(id)) return@mapNotNull null
            Deletion(at, mark.getString("app"), id, name)
        } catch (_: Exception) { files.remove(name); null } finally { bytes.fill(0) }
    }

    fun forget(mark: String) { if (mark.startsWith(DELETED)) files.remove(mark) }

    /** Use the existing automatic sync, even if the owner never opens this range again. */
    fun syncDeletes(target: String, now: Long, request: (String, String) -> JSONObject) {
        for (mark in deleted(target, now).take(4)) {
            request("/v1/replay/${mark.id}", "DELETE")
            forget(mark.name)
        }
    }

    /** Deletes one saved copy (never a capture still waiting to upload). */
    fun delete(ref: Ref) { if (ref.archive && !ref.pending && ref.name.startsWith(PREFIX)) remove(ref.name) }

    fun candidates(from: Long, to: Long, now: Long): List<Ref> {
        val seen = mutableSetOf<String>()
        fun captureTime(name: String) = name.substringBeforeLast("_ctx").substringAfterLast('_').toLongOrNull()
        // PrivateFiles tests the predicate before checking the file type
        // and sorting. Skip other periods before doing any per-file I/O.
        val (saved, pending) = files.matchingNames { name ->
            if (!name.endsWith("_ctx") || name.endsWith("_text_ctx")) return@matchingNames false
            val ttl = when {
                name.startsWith(PREFIX) -> RecordingRules.RAW_TTL
                name.startsWith("q_") || name.startsWith("r_") -> RecordingRules.CONTEXT_TTL
                else -> return@matchingNames false
            }
            val created = timestamp(name)
            if (created <= now - ttl || created > now + 60_000) return@matchingNames false
            // Legacy names have only enqueue time. Keep later enqueues
            // until the authenticated record supplies their capture time.
            captureTime(name)?.let { it in from until to } ?: (created >= from && from < to)
        }.partition { it.startsWith(PREFIX) }
        // Prefer the queue even for legacy captures with a second saved copy. Its
        // independent 72-hour lifetime survives expiry or eviction of that copy.
        return (pending + saved).mapNotNull { name ->
            if (!seen.add(name.substringAfter('_'))) return@mapNotNull null
            val at = captureTime(name)
            Ref(name, at ?: timestamp(name), name.startsWith(PREFIX), exactTime = at != null)
        }.sortedBy { it.at }
    }

    /** On a stale main-card choice, stop at the first verified sibling.
     * Only the selected part gets a player, its own index and bookmark. */
    fun firstAvailablePart(card: JSONObject, parts: List<TimelineMath.Interval>, alternatives: List<Int>,
                           target: String?, deleted: List<Deletion>,
                           readable: ((Ref, TimelineMath.Interval) -> Boolean)? = null): Int? {
        val now = System.currentTimeMillis()
        val from = parts[alternatives.first()].start
        val to = parts[alternatives.last()].end
        fun part(at: Long) = alternatives.firstOrNull { at in parts[it].start until parts[it].end }
        val refs = candidates(from, to, now)
        // For a failed decode, spread the bounded search across ranges.
        // Use filenames only to schedule work. Legacy entries may belong
        // to any range, so recheck the authenticated time in every case.
        val ordered = if (readable == null) refs else {
            val first = mutableSetOf<Int>()
            val (heads, rest) = refs.partition { ref -> part(ref.at)?.let(first::add) == true }
            heads + rest
        }
        var checked = 0
        var probes = 0
        for (ref in ordered) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            if (ref.exactTime && part(ref.at) == null) continue
            if (readable != null && ++checked > MAX_PART_CHECKS) break
            val item = runCatching { moment(ref, target, from, to, card, now) }.getOrNull() ?: continue
            if (deleted.any { it.matches(item) }) continue
            val i = part(item.at) ?: continue
            if (readable == null || readable(ref, parts[i])) return i
            if (++probes >= MAX_PART_PROBES) break
        }
        return null
    }

    /** Start the preview at the bookmark, then fill in the earlier part of the timeline.
     * A filename is only a scheduling hint. Every candidate still passes the usual checks. */
    fun index(from: Long, to: Long, now: Long, target: String?, card: JSONObject?, deleted: List<Deletion>,
              previewAt: Long?, playable: ((List<ReplayMoment>) -> Unit)? = null,
              regrouped: ReplayPeriodDay.Target? = null, preview: ((ReplayMoment) -> Unit)?): List<ReplayMoment> {
        val refs = candidates(from, to, now)
        // Try the bookmark and its successors first, then work back from the
        // closest earlier capture if none of them are eligible on this phone.
        // A day preview may already have located the only eligible capture
        // after a long unrelated prefix. Prefer an explicit resume position.
        val hint = card?.optLong("phone_probe_ms", card.optLong("phone_first_ms", from))
        fun checked(ref: Ref) = runCatching { moment(ref, target, from, to, card, now) }.getOrNull()
            ?.takeUnless { item -> deleted.any { it.matches(item) } }
        // A regrouped period must prove the exact picture is still available.
        // On a miss, keep the normal first picture rather than seeking by time.
        val preferred = if (previewAt == null && regrouped != null) refs.asSequence()
            .filter { it.exactTime && it.at == regrouped.at }
            .mapNotNull(::checked).firstOrNull(regrouped::matches) else null
        val start = previewAt ?: preferred?.at ?: hint?.takeIf { it in from until to } ?: from
        val earlier = refs.indexOfFirst { it.at >= start }.let { if (it < 0) refs.size else it }
        val normal = (earlier until refs.size).asSequence() + (earlier - 1 downTo 0).asSequence()
        var poster = preview
        val moments = mutableListOf<ReplayMoment>()
        // Enable controls on the first match. Even a short clip may be followed
        // by many unrelated legacy envelopes. Publish the first few
        // individually, then grow the batches geometrically.
        var batch = 1
        // Preview the chosen capture first, but don't reorder simultaneous
        // captures in the timeline or publish a batch without that capture.
        if (preferred != null) {
            poster?.invoke(preferred)
            poster = null
            if (refs.size > 1) playable?.invoke(listOf(preferred))
        }
        var waiting = preferred != null
        for (i in normal) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val ref = refs[i]
            val item = if (preferred != null && preferred.local == ref) {
                waiting = false
                preferred
            } else checked(ref) ?: continue
            if (item.at >= start || i < earlier) {
                poster?.invoke(item)
                poster = null
            }
            moments.add(item)
            if (playable != null && moments.size >= batch && moments.size < refs.size && !waiting &&
                (preferred == null || moments.size > 1)) {
                playable(moments.sortedBy { it.at })
                batch = when { moments.size < 5 -> moments.size + 1; moments.size < 13 -> 13; else -> moments.size * 4 }
            }
        }
        return moments.sortedBy { it.at }
    }

    private fun indexName(ref: Ref) = if (ref.archive) ref.name + META else queueIndex(ref.name)

    fun hasIndex(ref: Ref) = files.size(indexName(ref)) > 0

    /**
     * Time and app of a frame for the replay index, from the small sidecar when there is one; the same
     * checks as [picture], without decrypting the picture. Older copies use their full envelope.
     */
    fun moment(ref: Ref, destination: String?, from: Long, to: Long, card: JSONObject?, now: Long,
               indexOnly: Boolean = false): ReplayMoment? {
        fun index(at: Long, app: String, data: JSONObject) = ReplayMoment(at, app, ref, null,
            (data.opt("id") as? String)?.takeIf(ReplayFrames.validId::matches))
        val ttl = if (ref.archive) RecordingRules.RAW_TTL else RecordingRules.CONTEXT_TTL
        if (timestamp(ref.name) <= now - ttl) return null
        val bytes = runCatching { files.read(indexName(ref)) }.getOrNull()
        if (bytes != null) {
            // A readable but incomplete lookup is no more authoritative
            // than a missing one. Valid out-of-scope metadata still rejects
            // the capture without touching the larger record.
            val meta = try {
                JSONObject(String(bytes, Charsets.UTF_8)).takeIf {
                    it.opt("destination") is String && it.opt("app") is String &&
                        (it.opt("at_ms") is Long || it.opt("at_ms") is Int)
                }
            } catch (_: org.json.JSONException) { null } finally { bytes.fill(0) }
            if (meta != null) {
                val target = meta.getString("destination")
                if (target != "local" && target != destination) return null
                val at = meta.getLong("at_ms")
                val app = meta.getString("app")
                if (at !in from until to || at <= now - ttl || !allowed(card, app, at, meta.optString("id"))) return null
                return index(at, app, meta)
            }
        }
        if (indexOnly) return null
        val item = legacy?.find(destination, ref)?.takeIf { files.size(ref.name) > 0 }
            ?: readAvailable(ref) { source ->
                readFrame(source, destination, from, to, null, now) { body, _, _ ->
                    index(body.getLong("at_ms"), body.getString("app"), body)
                }?.also {
                    // A fallback copy can expire or be cleared while a broken
                    // queue file still exists. Never cache it under that file.
                    if (source == ref && legacy != null && files.size(ref.name) > 0)
                        legacy.remember(destination, ref, it)
                }
            } ?: return null
        return item.takeIf { it.at in from until to && it.at > now - ttl && allowed(card, it.app, it.at, it.captureId) }
    }

    fun picture(ref: Ref, destination: String?, from: Long, to: Long, card: JSONObject?, now: Long, edge: Int) =
        withFrame(ref, destination, from, to, card, now) { body, bytes, offset ->
            if (offset == 0) ContextImage.decodeReplay(body, edge)
            else {
                val format = (body.optJSONObject("screenshot") ?: body).getString("format")
                ContextImage.decodeReplay(bytes, offset, format.takeUnless { it == "legacy" }, edge)
            }
        }

    // The compressed bytes stay in the decrypted buffer only for the duration of this call.
    // Old archives and old queue entries use the original JSON envelope (offset zero).
    internal fun <T> withFrame(ref: Ref, destination: String?, from: Long, to: Long, card: JSONObject?, now: Long,
                              consume: (JSONObject, ByteArray, Int) -> T): T? {
        return readAvailable(ref) { readFrame(it, destination, from, to, card, now, consume) }
    }

    // A legacy capture can have both a queue record and an independent saved copy.
    // Each candidate goes through readFrame with its own authentication and TTL.
    private fun <T> readAvailable(ref: Ref, read: (Ref) -> T?): T? {
        if (ref.archive) return read(ref)
        var failure: Exception? = null
        fun attempt(source: Ref): T? = try {
            read(source)
        } catch (e: Exception) {
            if (Thread.currentThread().isInterrupted || e is java.io.InterruptedIOException ||
                (e !is IOException && e !is java.security.GeneralSecurityException &&
                    e !is org.json.JSONException && e !is IllegalArgumentException)) throw e
            if (failure == null) failure = e
            null
        }
        attempt(ref)?.let { return it }
        // The queue can move to quarantine or be acknowledged during playback.
        val suffix = ref.name.substringAfter('_')
        val other = if (ref.name.startsWith("r_")) "q_" else "r_"
        attempt(ref.copy(name = other + suffix))?.let { return it }
        attempt(ref.copy(name = PREFIX + suffix, archive = true))?.let { return it }
        // Preserve the player's distinction between unreadable and unavailable.
        failure?.let { throw it }
        return null
    }

    private fun <T> readFrame(ref: Ref, destination: String?, from: Long, to: Long, card: JSONObject?, now: Long,
                              consume: (JSONObject, ByteArray, Int) -> T): T? {
        val ttl = if (ref.archive) RecordingRules.RAW_TTL else RecordingRules.CONTEXT_TTL
        if (timestamp(ref.name) <= now - ttl) return null
        val bytes = files.read(ref.name) ?: return null
        return try {
            val (entry, offset) = if (ref.archive) {
                val start = bytes.indexOf(10) + 1
                JSONObject(String(bytes, 0, if (start > 0) start - 1 else bytes.size, Charsets.UTF_8)) to start
            } else QueueRecord.read(bytes)
            val target = entry.getString("destination")
            if (target != "local" && target != destination) return null
            if (!ref.archive && entry.optString("path") != "/v1/observations") return null
            val body = if (ref.archive && offset > 0) entry else entry.getJSONObject("body")
            val at = body.getLong("at_ms")
            val app = body.getString("app")
            if (at !in from until to || at <= now - ttl || !allowed(card, app, at, body.optString("id"))) return null
            if (offset == 0 && !hasImage(body)) return null
            consume(body, bytes, offset)
        } finally { bytes.fill(0) }
    }

    private fun allowed(card: JSONObject?, app: String, at: Long, id: String?) = card == null ||
        ((card.optBoolean("screen_derived") || app == card.optString("app")) &&
            CardCapture.intervals(card).any { at in it.start until it.end } &&
            !CardCapture.excludes(card, id))

    companion object {
        private const val MAX_PART_CHECKS = 48
        private const val MAX_PART_PROBES = 12
        const val QUEUE_META = "queuedmeta_"
        fun queueIndex(name: String) = QUEUE_META + name.substringAfter('_')
        private const val PREFIX = "preview_"
        private const val META = "meta"
        private const val HOLD = "hold"
        fun reservation(name: String) = PREFIX + name.substringAfter('_') + HOLD
        private const val DELETED = "replaydeleted_"
        private fun timestamp(name: String) = name.substringAfter('_').substringBefore('_').toLongOrNull() ?: 0L
        fun hasImage(body: JSONObject) = body.optBoolean("image_consent") && !body.optBoolean("protected_screen") &&
            (body.optJSONObject("screenshot") != null || body.optString("jpeg_base64").isNotEmpty())
    }
}
