package tw.skyhong.pocketlog

/**
 * Fixed-size, process-local counters. No identifiers, timestamps, storage, or upload.
 * File and API counts cover the whole app, including browsing and gzip fallback.
 */
internal object SyncMetrics {
    data class Snapshot(
        val workers: Long,
        val batches: Long,
        val retries: Long,
        val requests: Long,
        val reads: Long,
        val writes: Long,
        val peakPendingBytes: Long,
    )

    private var workers = 0L
    private var batches = 0L
    private var retries = 0L
    private var requests = 0L
    private var reads = 0L
    private var writes = 0L
    private var peakPendingBytes = 0L

    @Synchronized fun worker() { workers++ }
    @Synchronized fun batch() { batches++ }
    @Synchronized fun retry() { retries++ }
    @Synchronized fun request() { requests++ }
    @Synchronized fun read() { reads++ }
    @Synchronized fun write() { writes++ }
    @Synchronized fun pending(bytes: Long) { peakPendingBytes = maxOf(peakPendingBytes, bytes) }

    @Synchronized fun snapshot(observedPendingBytes: Long = 0L): Snapshot {
        // A diagnostic can observe a retained queue before this process runs its first prune.
        pending(observedPendingBytes)
        return Snapshot(workers, batches, retries, requests, reads, writes, peakPendingBytes)
    }

    @Synchronized fun reset() {
        workers = 0L
        batches = 0L
        retries = 0L
        requests = 0L
        reads = 0L
        writes = 0L
        peakPendingBytes = 0L
    }
}
