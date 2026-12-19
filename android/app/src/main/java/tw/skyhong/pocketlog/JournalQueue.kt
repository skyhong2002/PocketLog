package tw.skyhong.pocketlog

import android.content.Context
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import javax.crypto.AEADBadTagException

class JournalQueue internal constructor(
    private val files: JournalFiles,
    private val clock: () -> Long,
    private val expired: (Int) -> Unit,
    private val dropped: () -> Unit,
) {
    internal constructor(files: JournalFiles, dropped: () -> Unit) :
        this(files, System::currentTimeMillis, { count -> repeat(count) { dropped() } }, dropped)
    constructor(context: Context) : this(PrivateFiles(context), System::currentTimeMillis,
        { count -> RecordingSettings(context).expired(count) }, { RecordingSettings(context).drop() })
    data class Entry(val name: String, val data: JSONObject)
    companion object {
        fun destination(c: Credentials) = RecordingRules.digest(c.endpoint + "\n" + c.token)
        private const val CONTEXT_PATH = "/v1/observations"
        private const val LOCAL_DESTINATION = "local"
        private const val CONTEXT_SUFFIX = "_ctx"
        internal fun lifetime(name: String) =
            if (name.endsWith(CONTEXT_SUFFIX)) RecordingRules.CONTEXT_TTL else RecordingRules.RAW_TTL

        internal fun inWindow(name: String, now: Long): Boolean {
            val at = name.substringAfter('_').substringBefore('_').toLongOrNull() ?: return false
            return at > now - lifetime(name) && at <= now + 60_000
        }
    }
    @JvmOverloads fun enqueue(credentials: Credentials?, path: String, body: JSONObject, now: Long = clock(), saveLocalReplay: Boolean = false) {
        require(path in setOf("/v1/activities", "/v1/checkins", "/v1/observations", "/v1/reflections", "/v1/cards"))
        require(body.toString().toByteArray().size <= RecordingRules.MAX_UPLOAD_BODY)
        val entry = JSONObject().put("destination", credentials?.let(::destination) ?: LOCAL_DESTINATION).put("created", now).put("path", path).put("body", body)
        // The name marks screen context so journal-edit reads never decrypt large thumbnails.
        val suffix = when {
            path != CONTEXT_PATH -> ""
            LocalReplay.hasImage(body) -> "_${body.getLong("at_ms")}$CONTEXT_SUFFIX"
            else -> "_text$CONTEXT_SUFFIX"
        }
        val name = "q_${now}_${UUID.randomUUID()}$suffix"
        val clear = QueueRecord.encode(entry)
        try { writeEntry(name, clear) } finally { clear.fill(0) }
        if (path == CONTEXT_PATH && LocalReplay.hasImage(body)) {
            val replay = LocalReplay(files)
            // A missing lookup record only makes replay slower. The queue is already durable.
            runCatching { replay.indexQueued(name, entry) }
            if (saveLocalReplay) try { replay.reserve(name) } catch (_: Exception) { dropped() }
        }
        prune(now)
    }
    // AtomicFile can finish without throwing if the final rename failed.
    private fun writeEntry(name: String, bytes: ByteArray) {
        files.write(name, bytes)
        if (files.size(name) == 0L) throw IOException()
    }

    private fun readEntry(name: String): ByteArray? {
        // Transient storage or KeyStore failures must leave the queue intact and stop
        // this pass. Skipping a failed read could send a newer edit before an older one.
        return try { files.read(name) } catch (failure: Exception) {
            if (failure !is AEADBadTagException && failure !is IllegalArgumentException) throw failure
            discard(name)
            dropped()
            null
        }
    }

    /** Upload order; screen captures are left out while they wait for a charger. */
    @JvmOverloads fun entries(credentials: Credentials, limit: Int = 32, includeObservations: Boolean = true, names: Set<String>? = null): List<Entry> =
        readEntries(credentials, limit, skipObservations = !includeObservations, names = names)
    // Timeline reads need all retained writes, including edits behind the upload batch.
    internal fun pendingReflections(credentials: Credentials): List<Entry> =
        readEntries(credentials, RecordingRules.MAX_QUEUE_RECORDS, setOf("/v1/reflections"))
    /** Read-only snapshot for timeline reads. An upload can acknowledge a file while we read it. */
    internal fun pendingJournalEdits(credentials: Credentials, now: Long = clock()): List<Entry> {
        val target = destination(credentials)
        val editPaths = setOf("/v1/reflections", "/v1/cards")
        return files.names("q_").asSequence().filter { name ->
            val at = name.split('_', limit = 3).getOrNull(1)?.toLongOrNull() ?: 0
            !name.endsWith(CONTEXT_SUFFIX) && at > now - RecordingRules.RAW_TTL && at <= now + 60_000
        }.mapNotNull { name ->
            val bytes = runCatching { files.read(name) }.getOrNull() ?: return@mapNotNull null
            try {
                val data = JSONObject(String(bytes, Charsets.UTF_8))
                if (data.optString("destination") == target && data.optString("path") in editPaths &&
                    files.size(name.replaceFirst("q_", "r_")) == 0L) {
                    Entry(name, data)
                } else null
            } catch (_: Exception) { null } finally { bytes.fill(0) }
        }.take(RecordingRules.MAX_QUEUE_RECORDS).toList()
    }
    private fun readEntries(credentials: Credentials, limit: Int, paths: Set<String>? = null, skipObservations: Boolean = false, names: Set<String>? = null): List<Entry> {
        prune()
        val target = destination(credentials)
        val skipContext = skipObservations || (paths != null && CONTEXT_PATH !in paths)
        // Decrypt lazily and stop at the limit: a day of thumbnails can be hundreds of megabytes.
        return files.names("q_").asSequence().filter { names == null || it in names }.filterNot { skipContext && it.endsWith(CONTEXT_SUFFIX) }.mapNotNull { name ->
            val bytes = readEntry(name) ?: return@mapNotNull null
            try {
                val (data, offset) = QueueRecord.read(bytes)
                if (!matchesDestination(data, target) || (paths != null && data.optString("path") !in paths)) return@mapNotNull null
                QueueRecord.restoreImage(data, bytes, offset)
                Entry(name, data)
            } catch (_: Exception) { discard(name); dropped(); null } finally { bytes.fill(0) }
        }.take(limit).toList()
    }
    // Local captures can only exist before the first connection. Replacing a connection clears the queue.
    private fun matchesDestination(data: JSONObject, target: String): Boolean =
        data.optString("destination").let { it == target || it == LOCAL_DESTINATION }

    fun pendingNames(): List<String> = files.names("q_")

    private fun removeEntry(name: String) {
        files.remove(name)
        // AtomicFile.delete can fail silently. Do not immediately resend or report a completed move.
        if (files.size(name) > 0L) throw IOException()
    }

    private fun discard(name: String, allowSavedCopy: Boolean = false) {
        removeEntry(name)
        if (name.endsWith(CONTEXT_SUFFIX)) {
            files.remove(LocalReplay.queueIndex(name))
            LocalReplay(files).release(name)
            // A failed bookmark must never turn a successful upload into a retry.
            runCatching { ReplayCheckpoint.released(files, name, allowSavedCopy, clock()) }
        }
    }
    fun acknowledge(entry: Entry) = acknowledge(entry, allowSavedCopy = false)

    internal fun acknowledge(entry: Entry, allowSavedCopy: Boolean) {
        // A repeated or late receipt cannot create a replay or notify listeners twice.
        if (files.size(entry.name) == 0L) return
        if (allowSavedCopy && entry.name.endsWith(CONTEXT_SUFFIX)) {
            // Save only the explicitly reserved, still eligible pictures before releasing the queue.
            try { LocalReplay(files).finishUpload(entry.name, entry.data, clock()) }
            catch (_: Exception) { dropped() }
        }
        discard(entry.name, allowSavedCopy)
        if (entry.name.endsWith(CONTEXT_SUFFIX) && LocalReplay.hasImage(entry.data.getJSONObject("body"))) {
            val suffix = entry.name.substringAfter('_')
            ReplayUpload.publish(ReplayUpload(suffix, files.size("preview_$suffix") > 0L,
                entry.data.getJSONObject("body").optBoolean("replay_consent")))
        }
    }
    fun reject(entry: Entry) {
        // A late failure must never recreate a removed, revoked or expired upload.
        if (!eligible(entry)) return
        val bytes = QueueRecord.encode(entry.data)
        try { writeEntry(entry.name.replaceFirst("q_", "r_"), bytes) } finally { bytes.fill(0) }
        removeEntry(entry.name)
    }
    fun counts(): Pair<Int, Int> { prune(); return files.names("q_").size to files.names("r_").size }
    /** Queued screen captures and their encrypted size, from file names and sizes only (nothing decrypted). */
    fun observationBacklog(): Pair<Int, Long> {
        val names = files.names("q_").filter { it.endsWith(CONTEXT_SUFFIX) }
        return names.size to names.sumOf { files.size(it) }
    }
    /** Pending uploads, optionally without the screen captures that are waiting for a charger. */
    fun pending(includeObservations: Boolean): Int { prune(); return files.names("q_").count { includeObservations || !it.endsWith(CONTEXT_SUFFIX) } }
    fun clearRejected() {
        files.names("r_").forEach { name ->
            removeEntry(name.replaceFirst("r_", "q_"))
            discard(name)
        }
    }
    fun retryRejected(c: Credentials) {
        prune()
        val target = destination(c)
        files.names("r_").forEach { name ->
            val bytes = readEntry(name) ?: return@forEach
            try {
                val data = try { QueueRecord.read(bytes).first } catch (_: Exception) {
                    discard(name); dropped(); return@forEach
                }
                if (matchesDestination(data, target)) {
                    // Keep the quarantined original on any failure to commit the new file.
                    writeEntry(name.replaceFirst("r_", "q_"), bytes)
                    removeEntry(name)
                }
            } finally { bytes.fill(0) }
        }
    }
    fun clearContexts() = clearPaths(setOf(CONTEXT_PATH))
    fun clearCollected() = clearPaths(setOf(CONTEXT_PATH, "/v1/activities"))
    private fun clearPaths(paths: Set<String>) {
        (files.names("q_") + files.names("r_")).forEach { name ->
            if (CONTEXT_PATH in paths && name.endsWith(CONTEXT_SUFFIX)) { discard(name); return@forEach }
            val bytes = runCatching { files.read(name) }.getOrNull()
            if (bytes == null) { discard(name); dropped(); return@forEach }
            try { if (QueueRecord.read(bytes).first.getString("path") in paths) discard(name) }
            catch (_: Exception) { discard(name); dropped() }
            finally { bytes.fill(0) }
        }
    }
    private fun retained(name: String, now: Long, onExpiry: () -> Unit): Boolean {
        val at = name.substringAfter('_').substringBefore('_').toLongOrNull()
        val ttl = lifetime(name)
        if (at != null && at > now - ttl && at <= now + 60_000) return true
        discard(name)
        if (at != null && at <= now - ttl) onExpiry() else dropped()
        return false
    }

    /** Called under the upload lock just before sending. A batch can straddle a TTL boundary. */
    internal fun eligible(entry: Entry, now: Long = clock()): Boolean =
        files.size(entry.name) > 0L && retained(entry.name, now) { expired(1) }

    fun prune(now: Long = clock()) {
        LocalReplay(files).prune(now)
        val names = files.matchingNames {
            it.startsWith("q_") || it.startsWith("r_") || it.startsWith(LocalReplay.QUEUE_META)
        }
        val indexes = names.filterTo(mutableSetOf()) { it.startsWith(LocalReplay.QUEUE_META) }
        // A crash between writing and deleting during quarantine or retry can leave
        // both names. Keep the rejected copy until an explicit retry completes.
        val quarantined = names.asSequence().filter { it.startsWith("r_") }
            .map { it.replaceFirst("r_", "q_") }.toHashSet()
        var expiredCount = 0
        val kept = names.filter { name ->
            if (name in indexes) return@filter false
            if (name in quarantined) {
                removeEntry(name) // Keep the shared replay index and reservation.
                return@filter false
            }
            retained(name, now) { expiredCount++ }
        }
        if (expiredCount > 0) expired(expiredCount)
        // Queue and quarantine share an index across moves. A crash can leave an orphan.
        val orphans = indexes.toMutableSet()
        fun size(name: String): Long {
            val bytes = files.size(name)
            if (indexes.isEmpty() || !name.endsWith(CONTEXT_SUFFIX)) return bytes
            val index = LocalReplay.queueIndex(name)
            orphans.remove(index)
            return bytes + if (index in indexes) files.size(index) else 0L
        }
        var pendingBytes = 0L
        var total = kept.sumOf { name ->
            val bytes = size(name)
            if (name.startsWith("q_")) pendingBytes += bytes
            bytes
        }
        orphans.forEach(files::remove)
        var count = kept.size
        // Over the byte or record cap, drop the oldest screen captures before any app session or edit.
        fun overLimit() = total > RecordingRules.MAX_QUEUE_BYTES || count > RecordingRules.MAX_QUEUE_RECORDS
        if (overLimit()) {
            val oldest = compareBy<String> { !it.endsWith(CONTEXT_SUFFIX) }.thenBy { it.substringAfter('_') }
            for (name in kept.sortedWith(oldest)) {
                if (!overLimit()) break
                val bytes = size(name)
                total -= bytes
                if (name.startsWith("q_")) pendingBytes -= bytes
                count--; discard(name); dropped()
            }
        }
        SyncMetrics.pending(pendingBytes)
    }
}
