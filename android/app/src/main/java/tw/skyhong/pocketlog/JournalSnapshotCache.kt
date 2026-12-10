package tw.skyhong.pocketlog

import org.json.JSONObject
import org.json.JSONArray

/** Existing encrypted cache format and limits, with enough ownership metadata for acknowledged edits. */
internal class JournalSnapshotCache(private val files: JournalFiles, private val destination: String) {
    companion object {
        /** Join touching day clips of one card, never bridge a span absent from both copies. */
        fun merge(first: JSONObject, second: JSONObject, secondIsNewer: Boolean): JSONObject {
            val result = JSONObject((if (secondIsNewer) second else first).toString())
            if (first.getLong("end_ms") < second.getLong("start_ms") || second.getLong("end_ms") < first.getLong("start_ms"))
                return result.put("cached_partial", true)
            result.put("start_ms", minOf(first.getLong("start_ms"), second.getLong("start_ms")))
                .put("end_ms", maxOf(first.getLong("end_ms"), second.getLong("end_ms")))
            val starts = listOf(first, second).map { it.optLong("stored_start_ms", it.getLong("start_ms")) }
            if (starts.min() < result.getLong("start_ms")) result.put("stored_start_ms", starts.min())
            val gaps = listOf(first, second).flatMap { card ->
                card.optJSONArray("capture_gaps")?.let { array -> (0 until array.length()).map(array::getJSONObject) }.orEmpty()
            }.distinctBy { it.getLong("start_ms") to it.getLong("end_ms") }.sortedBy { it.getLong("start_ms") }
            result.put("capture_gaps", JSONArray(gaps))
            return result
        }
    }
    fun name(scope: TimelineCacheScope) = "cache_" + RecordingRules.digest(destination + scope.key)

    fun envelope(data: JSONObject, scope: TimelineCacheScope, now: Long): JSONObject =
        JSONObject().put("at", now).put("data", data).put("destination", destination).put("scope", scope.key)
            .apply { scope.to?.let { put("requested_to_ms", it) } }

    /** Caller serializes this with ACK updates; an older in-flight response cannot undo one. */
    fun completeRead(fresh: JSONObject, scope: TimelineCacheScope, now: Long, acceptedDuringRead: Boolean): JSONObject {
        // The server did answer: the updated saved copy stands in for a possibly stale response,
        // but it is not an offline / server-failure view.
        if (acceptedDuringRead) return read(scope, now)?.apply { remove("offline"); remove("cached_at") } ?: fresh
        val bytes = envelope(fresh, scope, now).toString().toByteArray()
        try { files.write(name(scope), bytes) } finally { bytes.fill(0) }
        return fresh
    }

    fun read(scope: TimelineCacheScope, now: Long): JSONObject? {
        val name = name(scope)
        val bytes = runCatching { files.read(name) }.getOrNull() ?: return null
        return try {
            val copy = JSONObject(String(bytes, Charsets.UTF_8))
            if ((copy.has("destination") && copy.optString("destination") != destination) ||
                (copy.has("scope") && copy.optString("scope") != scope.key)) return null
            val at = copy.optLong("at")
            val to = copy.optLong("requested_to_ms").takeIf { copy.has("requested_to_ms") }
            val data = copy.optJSONObject("data")
            if (now - at >= 30L * RecordingRules.RAW_TTL || at > now + 60_000 || !scope.accepts(to) || data == null) return null
            // Upgrade only metadata of a known destination-scoped name; retain its original age.
            if (!copy.has("destination") || !copy.has("scope")) {
                copy.put("destination", destination).put("scope", scope.key)
                val upgraded = copy.toString().toByteArray()
                try { runCatching { files.write(name, upgraded) } } finally { upgraded.fill(0) }
            }
            data.put("offline", true).put("cached_at", at)
                .put("cached_edits", copy.optBoolean("edited_cards"))
                .apply { to?.let { put("cached_to_ms", it) } }
        } catch (_: Exception) { null } finally { bytes.fill(0) }
    }

    /** The server has accepted these exact fields. Keep saved copies from reverting after ACK. */
    fun acceptedEdit(body: JSONObject) {
        val id = body.getString("id")
        for (name in files.names("cache_")) {
            val bytes = runCatching { files.read(name) }.getOrNull() ?: continue
            var updated: ByteArray? = null
            try {
                val copy = JSONObject(String(bytes, Charsets.UTF_8))
                val scope = copy.optString("scope")
                if (copy.optString("destination") != destination || name != "cache_" + RecordingRules.digest(destination + scope)) continue
                val data = copy.optJSONObject("data") ?: continue
                var changed = scope.startsWith("overview-") || scope.startsWith("/v1/overview?")
                if (changed) copy.put("edited_cards", true)
                val cards = data.optJSONArray("cards")
                if (cards != null) for (i in 0 until cards.length()) {
                    val card = cards.getJSONObject(i)
                    if (card.optString("id") == id) {
                        for (field in listOf("title", "summary", "category")) card.put(field, body.getString(field))
                        card.put("source", "user").remove("pending_edit")
                        changed = true
                    }
                }
                if (changed) {
                    updated = copy.toString().toByteArray()
                }
            } catch (_: Exception) {
                // An unreadable copy is not the authoritative accepted write. It can be fetched again.
            } finally { bytes.fill(0) }
            // A failed durable update keeps the queue entry for an idempotent retry.
            // It must not be mistaken for a malformed optional cache copy above.
            updated?.let { clear -> try { files.write(name, clear) } finally { clear.fill(0) } }
        }
    }
}
