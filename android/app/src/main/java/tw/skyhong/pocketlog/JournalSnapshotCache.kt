package tw.skyhong.pocketlog

import org.json.JSONObject
import org.json.JSONArray
import java.time.Instant
import java.time.ZoneId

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

    /**
     * Caller serializes this with ACK updates; an older in-flight response cannot undo one.
     * [accepted] lists card edits the server acknowledged while this GET was in flight, or is
     * null when some were acknowledged but cannot be replayed onto the response (overview totals).
     */
    fun completeRead(fresh: JSONObject, scope: TimelineCacheScope, now: Long, accepted: List<JSONObject>? = emptyList(),
                     remembered: List<JSONObject> = emptyList()): JSONObject {
        // The server did answer: the updated saved copy stands in for a possibly stale response,
        // but it is not an offline / server-failure view. Without a usable saved copy, apply
        // whatever accepted edits are still remembered to the fresh response instead.
        if (accepted == null) return read(scope, now)?.apply { remove("offline"); remove("cached_at") }
            ?: if (remembered.isEmpty()) fresh else JSONObject(fresh.toString()).also { data -> remembered.forEach { applyEdit(data, it) } }
        // Keep the fresh response, re-applying acknowledged fields a GET started earlier may predate.
        val response = if (accepted.isEmpty()) fresh else JSONObject(fresh.toString()).also { data -> accepted.forEach { applyEdit(data, it) } }
        val bytes = envelope(response, scope, now).toString().toByteArray()
        try { files.write(name(scope), bytes) } finally { bytes.fill(0) }
        return response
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

    internal fun applyEdit(data: JSONObject, body: JSONObject): Boolean {
        val id = body.getString("id")
        val cards = data.optJSONArray("cards") ?: return false
        var changed = false
        for (i in 0 until cards.length()) {
            val card = cards.getJSONObject(i)
            if (card.optString("id") == id) {
                for (field in listOf("title", "summary", "category")) card.put(field, body.getString(field))
                card.put("source", "user").remove("pending_edit")
                changed = true
            }
        }
        return changed
    }

    /** Copies written before scope metadata existed: recover their native day/week key from the requested end. */
    private fun legacyScope(name: String, copy: JSONObject, zone: ZoneId): String? {
        if (!copy.has("requested_to_ms")) return null
        val to = copy.optLong("requested_to_ms")
        val day = TimelineMath.journalDay(Instant.ofEpochMilli(to - 1).atZone(zone))
        val week = TimelineMath.weekStart(day)
        val dayRange = "${TimelineMath.dayStart(day, zone)}:${TimelineMath.dayStart(day.plusDays(1), zone)}"
        val weekRange = "${TimelineMath.dayStart(week, zone)}:${TimelineMath.dayStart(week.plusDays(7), zone)}"
        return listOf("timeline-day:$dayRange", "overview-day:$dayRange", "overview-week:$weekRange")
            .firstOrNull { name == name(TimelineCacheScope(it)) }
    }

    /** The server has accepted these exact fields. Keep saved copies from reverting after ACK. */
    fun acceptedEdit(body: JSONObject, zone: ZoneId = ZoneId.systemDefault()) {
        for (name in files.names("cache_")) {
            val bytes = runCatching { files.read(name) }.getOrNull() ?: continue
            var updated: ByteArray? = null
            try {
                val copy = JSONObject(String(bytes, Charsets.UTF_8))
                if (copy.has("destination") && copy.optString("destination") != destination) continue
                val scope = if (copy.has("scope")) copy.optString("scope") else legacyScope(name, copy, zone) ?: continue
                if (name != name(TimelineCacheScope(scope))) continue
                // Upgrade a legacy copy in place, as read() does; the name digest proved its owner.
                copy.put("destination", destination).put("scope", scope)
                val data = copy.optJSONObject("data") ?: continue
                var changed = scope.startsWith("overview-") || scope.startsWith("/v1/overview?")
                if (changed) copy.put("edited_cards", true)
                if (applyEdit(data, body)) changed = true
                if (changed) {
                    updated = copy.toString().toByteArray()
                }
            } catch (_: Exception) {
                // An unreadable copy is not the authoritative accepted write. It can be fetched again.
            } finally { bytes.fill(0) }
            // The server already accepted the edit. Invalidate just this stale derived
            // copy if it cannot be updated. A network retry could overwrite a newer edit.
            updated?.let { clear ->
                try { files.write(name, clear) }
                catch (_: Exception) { files.remove(name) }
                finally { clear.fill(0) }
            }
        }
    }
}
