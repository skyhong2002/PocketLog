package tw.skyhong.pocketlog

import org.json.JSONObject

/**
 * Reads one encrypted frame at a time. The filename index contains no app names or screen content.
 * Each saved copy also gets a tiny encrypted sidecar (time, app, destination) so a replay can be
 * indexed without decrypting every picture.
 */
internal class LocalReplay(private val files: JournalFiles) {
    data class Frame(val app: String, val at: Long, val body: JSONObject)
    /** [pending]: the same capture still waits to upload, so its saved copy is not deletable on its own. */
    data class Ref(val name: String, val at: Long, val archive: Boolean, val pending: Boolean = false)

    fun save(queueName: String, entry: JSONObject) {
        val body = entry.getJSONObject("body")
        if (!hasImage(body)) return
        val media = JSONObject().put("at_ms", body.getLong("at_ms")).put("app", body.getString("app"))
            .put("screenshot", body.optJSONObject("screenshot")).put("jpeg_base64", body.opt("jpeg_base64"))
            .put("image_consent", true)
        val name = queueName.replaceFirst("q_", PREFIX)
        val bytes = JSONObject().put("destination", entry.getString("destination")).put("body", media).toString().toByteArray()
        try { files.write(name, bytes) } finally { bytes.fill(0) }
        val meta = JSONObject().put("destination", entry.getString("destination")).put("at_ms", body.getLong("at_ms"))
            .put("id", body.optString("id"))
            .put("app", body.getString("app")).toString().toByteArray()
        try { files.write(name + META, meta) } finally { meta.fill(0) }
    }

    fun prune(now: Long) {
        files.names(DELETED).filter { timestamp(it) <= now - RecordingRules.RAW_TTL }.forEach(files::remove)
        val names = files.names(PREFIX)
        names.filter { it.endsWith(META) && it.removeSuffix(META) !in names }.forEach(files::remove)
        names.filterNot { it.endsWith(META) }.sortedDescending().filter { name ->
            val at = timestamp(name)
            if (at <= now - RecordingRules.RAW_TTL || at > now + 60_000) {
                remove(name)
                false
            } else true
        }.drop(256).forEach(::remove)
    }

    private fun remove(name: String) { files.remove(name); files.remove(name + META) }

    fun clearCopies() = files.names(PREFIX).forEach(files::remove)

    fun clear() {
        clearCopies()
        files.names(DELETED).forEach(files::remove)
    }

    /**
     * Remembers that the owner deleted the moment at [at] in [app] while the server could not be told,
     * so its server copy is deleted (and never shown) once the server is reachable again.
     */
    fun markDeleted(target: String, at: Long, app: String, id: String?) {
        val bytes = JSONObject().put("at_ms", at).put("app", app).put("id", id).put("destination", target).toString().toByteArray()
        val key = RecordingRules.digest("$target\n$app\n$id")
        try { files.write("$DELETED${at}_$key", bytes) } finally { bytes.fill(0) }
    }

    data class Deletion(val at: Long, val app: String, val id: String?, val name: String) {
        fun matches(moment: ReplayMoment) = moment.at == at && moment.app == app &&
            (id == null || id == (moment.serverId ?: moment.captureId))
    }

    fun deleted(target: String, now: Long): List<Deletion> = files.names(DELETED).mapNotNull { name ->
        val bytes = files.read(name) ?: return@mapNotNull null
        try {
            val mark = JSONObject(String(bytes, Charsets.UTF_8))
            val at = mark.getLong("at_ms")
            if (at <= now - RecordingRules.RAW_TTL) { files.remove(name); return@mapNotNull null }
            if (mark.optString("destination") != target) return@mapNotNull null
            Deletion(at, mark.getString("app"), mark.optString("id").takeIf(ReplayFrames.validId::matches), name)
        } catch (_: Exception) { files.remove(name); null } finally { bytes.fill(0) }
    }

    fun forget(mark: String) { if (mark.startsWith(DELETED)) files.remove(mark) }

    /** Use the existing automatic sync, even if the owner never opens this range again. */
    fun syncDeletes(target: String, now: Long, request: (String, String) -> JSONObject) {
        val marks = deleted(target, now)
        if (marks.isEmpty()) return
        val legacy = marks.filter { it.id == null }
        val images = if (legacy.isEmpty()) emptyList() else {
            val from = legacy.minOf { it.at }
            val to = legacy.maxOf { it.at } + 1
            val scope = JSONObject().put("start_ms", from).put("end_ms", to).put("screen_derived", true)
            ReplayFrames.matching(request("/v1/replay?from_ms=$from&to_ms=$to", "GET"), scope)
        }
        var sent = 0
        for (mark in marks) {
            val id = mark.id ?: images.singleOrNull {
                it.getLong("at_ms") == mark.at && it.optString("app") == mark.app
            }?.getString("id") ?: continue
            request("/v1/replay/$id", "DELETE")
            forget(mark.name)
            if (++sent >= 4) break
        }
    }

    /** Deletes one saved copy (never a capture still waiting to upload). */
    fun delete(ref: Ref) { if (ref.archive && !ref.pending && ref.name.startsWith(PREFIX)) remove(ref.name) }

    fun candidates(from: Long, to: Long, now: Long): List<Ref> {
        val seen = mutableSetOf<String>()
        val queued = (files.names("q_") + files.names("r_")).mapTo(HashSet()) { it.substringAfter('_') }
        return (files.names(PREFIX) + files.names("q_") + files.names("r_")).mapNotNull { name ->
            if (!name.endsWith("_ctx") || name.endsWith("_text_ctx")) return@mapNotNull null
            val archive = name.startsWith(PREFIX)
            val created = timestamp(name)
            val ttl = if (archive) RecordingRules.RAW_TTL else RecordingRules.CONTEXT_TTL
            if (created <= now - ttl || created > now + 60_000) return@mapNotNull null
            val captureTime = name.substringBeforeLast("_ctx").substringAfterLast('_').toLongOrNull()
            // Older queue names only carry enqueue time. Inspect the authenticated capture time on read.
            if (captureTime != null && captureTime !in from until to) return@mapNotNull null
            if (captureTime == null && (created < from || from >= to)) return@mapNotNull null
            if (!seen.add(name.substringAfter('_'))) return@mapNotNull null
            Ref(name, captureTime ?: created, archive, archive && name.substringAfter('_') in queued)
        }.sortedBy { it.at }
    }

    /**
     * Time and app of a frame for the replay index, from the small sidecar when there is one; the same
     * checks as [read], without decrypting the picture. Falls back to [read] for older copies.
     */
    fun moment(ref: Ref, destination: String?, from: Long, to: Long, card: JSONObject?, now: Long): ReplayMoment? {
        fun index(at: Long, app: String, data: JSONObject) = ReplayMoment(at, app, ref, null,
            data.optString("id").takeIf(ReplayFrames.validId::matches))
        val bytes = (if (ref.archive) files.read(ref.name + META) else null)
            ?: return read(ref, destination, from, to, card, now)?.let { index(it.at, it.app, it.body) }
        return try {
            if (timestamp(ref.name) <= now - RecordingRules.RAW_TTL) return null
            val meta = JSONObject(String(bytes, Charsets.UTF_8))
            val target = meta.getString("destination")
            if (target != "local" && target != destination) return null
            val at = meta.getLong("at_ms")
            val app = meta.getString("app")
            if (at !in from until to || at <= now - RecordingRules.RAW_TTL || !allowed(card, app, at)) null else index(at, app, meta)
        } finally { bytes.fill(0) }
    }

    fun read(ref: Ref, destination: String?, from: Long, to: Long, card: JSONObject?, now: Long): Frame? {
        val ttl = if (ref.archive) RecordingRules.RAW_TTL else RecordingRules.CONTEXT_TTL
        if (timestamp(ref.name) <= now - ttl) return null
        val bytes = files.read(ref.name) ?: return null
        return try {
            val entry = JSONObject(String(bytes, Charsets.UTF_8))
            val target = entry.getString("destination")
            if (target != "local" && target != destination) return null
            if (!ref.archive && entry.optString("path") != "/v1/observations") return null
            val body = entry.getJSONObject("body")
            val at = body.getLong("at_ms")
            val app = body.getString("app")
            if (at !in from until to || at <= now - ttl || !hasImage(body)) return null
            if (!allowed(card, app, at)) return null
            Frame(app, at, body)
        } finally { bytes.fill(0) }
    }

    private fun allowed(card: JSONObject?, app: String, at: Long) = card == null ||
        ((card.optBoolean("screen_derived") || app == card.optString("app")) &&
            CardCapture.intervals(card).any { at in it.start until it.end })

    companion object {
        private const val PREFIX = "preview_"
        private const val META = "meta"
        private const val DELETED = "replaydeleted_"
        private fun timestamp(name: String) = name.substringAfter('_').substringBefore('_').toLongOrNull() ?: 0L
        fun hasImage(body: JSONObject) = body.optBoolean("image_consent") && !body.optBoolean("protected_screen") &&
            (body.optJSONObject("screenshot") != null || body.optString("jpeg_base64").isNotEmpty())
    }
}
