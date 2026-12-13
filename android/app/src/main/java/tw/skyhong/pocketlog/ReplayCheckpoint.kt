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

    // Only in this process, while a reserved capture is still in the queue.
    private data class Pending(val record: String, val point: Point, val until: Long)
    private var waiting: Pending? = null

    private fun Point.valid() = digest.matches(key) && offset in 0..RecordingRules.CONTEXT_TTL &&
        fraction >= 0 && fraction < 1 && (tie == null || digest.matches(tie))

    @Synchronized fun remember(files: JournalFiles, key: String, point: Point?, ref: LocalReplay.Ref?, now: Long) {
        waiting = null
        if (point == null || point.key != key || !point.valid() || ref == null) {
            forget(files, key, now)
            return
        }
        val suffix = ref.name.substringAfter('_')
        val copy = "preview_$suffix"
        val until = ref.at + RecordingRules.RAW_TTL
        if (!archive.matches(copy) || until <= now) {
            forget(files, key, now)
            return
        }
        // The queue can have moved to quarantine or completed the upload while
        // this operation waited on the writer. Never persist a pending position.
        if (files.size("q_$suffix") > 0L || files.size("r_$suffix") > 0L) {
            forget(files, key, now)
            if (files.size(LocalReplay.reservation(ref.name)) > 0L || files.size(copy) > 0L) {
                waiting = Pending(name(copy), point, until)
            }
        } else if (files.size(copy) > 0L) write(files, point, copy, until, now)
        else forget(files, key, now)
    }

    @Synchronized fun released(files: JournalFiles, queueName: String, saved: Boolean, now: Long) {
        val pending = waiting ?: return
        if (pending.until <= now) { waiting = null; return }
        val copy = "preview_" + queueName.substringAfter('_')
        if (name(copy) != pending.record) return
        waiting = null
        if (saved) write(files, pending.point, copy, pending.until, now)
    }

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
        val suffix = copy.substringAfter('_')
        if (files.size("q_$suffix") > 0L || files.size("r_$suffix") > 0L) return
        val created = suffix.substringBefore('_').toLongOrNull() ?: return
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

    @Synchronized fun clear(files: JournalFiles) {
        waiting = null
        files.names(PREFIX).forEach(files::remove)
    }
}
