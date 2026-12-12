package tw.skyhong.pocketlog

import kotlin.math.abs

/**
 * One moment of a replay. The phone may hold it (saved copy or a capture still waiting to upload),
 * the server may hold it, or both: the replay is one timeline either way.
 */
internal class ReplayMoment(val at: Long, val app: String, val local: LocalReplay.Ref?, val serverId: String?) {
    /** Still waiting to upload: the only thing a replay ever says about where a moment lives. */
    val unsynced get() = local != null && serverId == null && (!local.archive || local.pending)

    /** A capture waiting to upload is not deletable on its own; any saved copy is. */
    val removable get() = serverId != null || (local != null && local.archive && !local.pending)
}

internal object ReplayMoments {
    /** Phone and server copies of one capture share its capture time and app. */
    private const val SAME_MOMENT_MS = 1_000L

    /** Merges both copies into one time-ordered list; a moment held by both appears once. */
    fun merge(local: List<ReplayMoment>, server: List<ReplayMoment>): List<ReplayMoment> {
        val remaining = server.sortedBy { it.at }.toMutableList()
        val merged = local.sortedBy { it.at }.map { phone ->
            val match = remaining.firstOrNull { abs(it.at - phone.at) < SAME_MOMENT_MS && it.app == phone.app }
            if (match == null) phone else {
                remaining.remove(match)
                ReplayMoment(phone.at, phone.app, phone.local, match.serverId)
            }
        }
        return (merged + remaining).sortedBy { it.at }
    }
}
