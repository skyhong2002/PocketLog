package tw.skyhong.pocketlog

import org.json.JSONObject

/** Reads one encrypted frame at a time. The filename index contains no app names or screen content. */
internal class LocalReplay(private val files: JournalFiles) {
    data class Frame(val app: String, val at: Long, val body: JSONObject)
    data class Ref(val name: String, val at: Long, val archive: Boolean)

    fun save(queueName: String, entry: JSONObject) {
        val body = entry.getJSONObject("body")
        if (!hasImage(body)) return
        val media = JSONObject().put("at_ms", body.getLong("at_ms")).put("app", body.getString("app"))
            .put("screenshot", body.optJSONObject("screenshot")).put("jpeg_base64", body.opt("jpeg_base64"))
            .put("image_consent", true)
        val bytes = JSONObject().put("destination", entry.getString("destination")).put("body", media).toString().toByteArray()
        try { files.write(queueName.replaceFirst("q_", PREFIX), bytes) } finally { bytes.fill(0) }
    }

    fun prune(now: Long) {
        files.names(PREFIX).sortedDescending().filter { name ->
            val at = timestamp(name)
            if (at <= now - RecordingRules.RAW_TTL || at > now + 60_000) {
                files.remove(name)
                false
            } else true
        }.drop(256).forEach(files::remove)
    }

    fun clear() = files.names(PREFIX).forEach(files::remove)

    fun candidates(from: Long, to: Long, now: Long): List<Ref> {
        val seen = mutableSetOf<String>()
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
            Ref(name, captureTime ?: created, archive)
        }.sortedBy { it.at }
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
            if (card != null && ((!card.optBoolean("screen_derived") && app != card.optString("app")) ||
                    CardCapture.intervals(card).none { at in it.start until it.end })) return null
            Frame(app, at, body)
        } finally { bytes.fill(0) }
    }

    companion object {
        private const val PREFIX = "preview_"
        private fun timestamp(name: String) = name.substringAfter('_').substringBefore('_').toLongOrNull() ?: 0L
        fun hasImage(body: JSONObject) = body.optBoolean("image_consent") && !body.optBoolean("protected_screen") &&
            (body.optJSONObject("screenshot") != null || body.optString("jpeg_base64").isNotEmpty())
    }
}
