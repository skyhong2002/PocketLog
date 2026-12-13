package tw.skyhong.pocketlog

import org.json.JSONObject

/** One encrypted position, tied to an existing saved copy. It never authorizes a picture read. */
internal object ReplayCheckpoint {
    data class Point(val key: String, val offset: Long, val fraction: Double, val tie: String? = null)

    val writer = java.util.concurrent.Executors.newSingleThreadExecutor()
    private const val PREFIX = "replayposition_"
    private val digest = Regex("[0-9a-f]{64}")
    private val archive = Regex("preview_[a-zA-Z0-9_-]{1,140}_ctx")
    private fun name(copy: String) = PREFIX + RecordingRules.digest(copy)

    private fun Point.valid() = digest.matches(key) && offset in 0..RecordingRules.CONTEXT_TTL &&
        fraction >= 0 && fraction < 1 && (tie == null || digest.matches(tie))

    @Synchronized fun read(files: JournalFiles, now: Long): Point? {
        val record = files.names(PREFIX).singleOrNull() ?: return null
        val bytes = files.read(record) ?: return null
        try {
            val data = JSONObject(String(bytes, Charsets.UTF_8))
            val copy = data.getString("copy")
            val until = data.getLong("until")
            if (!archive.matches(copy) || name(copy) != record || files.size(copy) == 0L ||
                until <= now || until > now + RecordingRules.RAW_TTL + 60_000) {
                files.remove(record)
                return null
            }
            return Point(data.getString("key"), data.getLong("offset"), data.getDouble("fraction"),
                data.optString("tie").takeIf { it.isNotEmpty() }).takeIf { it.valid() }
        } finally { bytes.fill(0) }
    }

    @Synchronized fun write(files: JournalFiles, point: Point, copy: String, expiresAt: Long, now: Long) {
        if (!archive.matches(copy) || !point.valid() || files.size(copy) == 0L) return
        val created = copy.substringAfter('_').substringBefore('_').toLongOrNull() ?: return
        val until = minOf(expiresAt, created + RecordingRules.RAW_TTL)
        if (until <= now || until > now + RecordingRules.RAW_TTL + 60_000) return
        val record = name(copy)
        val data = JSONObject().put("copy", copy).put("until", until).put("key", point.key)
            .put("offset", point.offset).put("fraction", point.fraction).put("tie", point.tie)
        val bytes = data.toString().toByteArray()
        try {
            files.names(PREFIX).filterNot { it == record }.forEach(files::remove)
            files.write(record, bytes)
        } finally { bytes.fill(0) }
    }

    @Synchronized fun forget(files: JournalFiles, key: String, now: Long) {
        if (read(files, now)?.key == key) clear(files)
    }

    @Synchronized fun removeCopy(files: JournalFiles, copy: String) {
        files.remove(copy)
        if (copy.endsWith("_ctx")) files.remove(name(copy))
    }

    @Synchronized fun clear(files: JournalFiles) = files.names(PREFIX).forEach(files::remove)
}
