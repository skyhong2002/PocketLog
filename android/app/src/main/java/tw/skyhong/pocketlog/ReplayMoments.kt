package tw.skyhong.pocketlog

/**
 * One moment of a replay. The phone may hold it (saved copy or a capture still waiting to upload),
 * the server may hold it, or both: the replay is one timeline either way.
 */
internal class ReplayMoment(val at: Long, val app: String, val local: LocalReplay.Ref?, val serverId: String?, val captureId: String? = null) {
    // A local capture keeps its identity through quarantine, retry and
    // archival. An unrelated picture at the same millisecond has its own suffix.
    fun playerKey() = local?.let { "phone_" + it.name.substringAfter('_') } ?: "s:$serverId"

    // A refreshed scope can replace a phone file with a validated server
    // picture (or vice versa). Never match anonymous legacy files by time.
    fun sameCapture(other: ReplayMoment): Boolean {
        val id = captureId ?: serverId ?: return false
        return at == other.at && app == other.app && id == (other.captureId ?: other.serverId)
    }

    // A regrouped period can inherit a position only from an identified
    // capture. App names and observation IDs stay out of navigation state.
    fun periodIdentity() = (captureId ?: serverId)?.let { RecordingRules.digest("$it\n$app") }

    // Only used to disambiguate captures with the same time. A saved copy
    // and its queued predecessor have the same suffix, even on old phones.
    fun bookmarkDigest() = (captureId ?: serverId ?: local?.name?.substringAfter('_'))?.let(RecordingRules::digest)

    /** Still waiting to upload: the only thing a replay ever says about where a moment lives. */
    val unsynced get() = local != null && serverId == null && (!local.archive || local.pending)

    val expiresAt get() = at + if (local?.archive == false) RecordingRules.CONTEXT_TTL else RecordingRules.RAW_TTL

    fun acknowledged(receipt: ReplayUpload): ReplayMoment? {
        val ref = local ?: return this
        if (ref.archive || ref.name.substringAfter('_') != receipt.suffix) return this
        val saved = if (receipt.saved) ref.copy(name = "preview_" + receipt.suffix, archive = true, pending = false) else null
        // A receipt confirms upload, not validation or card membership. Only the
        // scoped server index can establish a readable replacement.
        if (saved == null && serverId == null) return null
        return ReplayMoment(at, app, saved, serverId, captureId)
    }

    val deletionId get() = if (local != null) captureId else serverId

    /** A capture waiting to upload is not deletable on its own; any saved copy is. */
    val removable get() = local?.let { it.archive && !it.pending } ?: (serverId != null)
}

/** One process-only hint for an automatic period whose grouping changed.
 * The day digest includes the destination. Only the relative time and
 * digests survive closing the player. Never included in task or disk state. */
internal class ReplayPeriodDay(destination: String?, private val start: Long) {
    private val key = RecordingRules.digest("$destination\n$start")
    private data class Last(val day: String, val offset: Long, val identity: String, val fraction: Double)
    data class Target(val at: Long, val identity: String, val fraction: Double) {
        fun matches(moment: ReplayMoment?) = moment?.at == at && moment.periodIdentity() == identity
    }

    fun remember(moment: ReplayMoment?, fraction: Double) {
        last = moment?.periodIdentity()?.let { Last(key, moment.at - start, it, fraction) }
    }

    fun target(from: Long, to: Long): Target? {
        val point = last?.takeIf { it.day == key } ?: return null
        val at = start + point.offset
        return if (at in from until to) Target(at, point.identity, point.fraction) else null
    }

    companion object {
        @Volatile private var last: Last? = null
        fun clear() { last = null }
    }
}

internal object ReplayMoments {
    /** Merges both copies into one time-ordered list; a moment held by both appears once. */
    fun merge(local: List<ReplayMoment>, server: List<ReplayMoment>, linked: Boolean = false): List<ReplayMoment> {
        // For an explicitly linked visit the scoped index can disambiguate simultaneous
        // captures. No server evidence exists for a phone-only instant or pending upload.
        val links = if (linked) server.groupBy { it.at to it.app } else emptyMap()
        val remaining = server.sortedBy { it.at }.toMutableList()
        val merged = local.sortedBy { it.at }.mapNotNull { phone ->
            if (linked && !phone.unsynced && phone.captureId != null &&
                links[phone.at to phone.app]?.none { it.serverId == phone.captureId } == true) return@mapNotNull null
            // A scoped or truncated index can contain only B even when the phone has A and B.
            // Never give an unidentified old copy a remote fallback or deletion target.
            val match = phone.captureId?.let { id ->
                remaining.singleOrNull { it.at == phone.at && it.app == phone.app && it.serverId == id }
            }
            if (match == null) phone else {
                remaining.remove(match)
                ReplayMoment(phone.at, phone.app, phone.local, match.serverId, phone.captureId)
            }
        }
        return (merged + remaining).sortedBy { it.at }
    }
}

/** Only active views listen. No image, text, credential or persistent upload history. */
internal data class ReplayUpload(val suffix: String, val saved: Boolean, val replayRequested: Boolean) {
    companion object {
        // Rapid checks for an upload that just missed a validation pass,
        // then cover the worker's one-minute maintenance interval.
        private val delays = longArrayOf(750, 2_250, 6_000, 20_000, 36_000)
        fun verificationDelay(attempt: Int) = delays.getOrNull(attempt)

        // Only a missing or interrupted connection uses the remaining
        // attempts. HTTP responses, TLS and validation errors stop here.
        fun interruptedLookup(error: Throwable) = error is ReplayOffline || error is java.net.SocketException ||
            error is java.net.SocketTimeoutException || error is java.net.UnknownHostException

        private val listeners = java.util.concurrent.CopyOnWriteArraySet<(ReplayUpload) -> Unit>()
        fun observe(callback: (ReplayUpload) -> Unit) { listeners.add(callback) }
        fun forget(callback: (ReplayUpload) -> Unit) { listeners.remove(callback) }
        fun publish(receipt: ReplayUpload) { listeners.forEach { it(receipt) } }
    }
}
