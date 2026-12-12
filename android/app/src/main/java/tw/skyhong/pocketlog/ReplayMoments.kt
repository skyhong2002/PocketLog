package tw.skyhong.pocketlog

/**
 * One moment of a replay. The phone may hold it (saved copy or a capture still waiting to upload),
 * the server may hold it, or both: the replay is one timeline either way.
 */
internal class ReplayMoment(val at: Long, val app: String, val local: LocalReplay.Ref?, val serverId: String?, val captureId: String? = null) {
    /** Still waiting to upload: the only thing a replay ever says about where a moment lives. */
    val unsynced get() = local != null && serverId == null && (!local.archive || local.pending)

    /** A capture waiting to upload is not deletable on its own; any saved copy is. */
    val removable get() = local?.let { it.archive && !it.pending } ?: (serverId != null)
}

internal object ReplayMoments {
    /** Merges both copies into one time-ordered list; a moment held by both appears once. */
    fun merge(local: List<ReplayMoment>, server: List<ReplayMoment>): List<ReplayMoment> {
        val remaining = server.sortedBy { it.at }.toMutableList()
        val merged = local.sortedBy { it.at }.map { phone ->
            // Older archives lack observation IDs. Avoid conflating simultaneous captures on two devices.
            val match = remaining.singleOrNull { it.at == phone.at && it.app == phone.app &&
                (phone.captureId == null || it.serverId == phone.captureId) }
            if (match == null) phone else {
                remaining.remove(match)
                ReplayMoment(phone.at, phone.app, phone.local, match.serverId)
            }
        }
        return (merged + remaining).sortedBy { it.at }
    }
}
