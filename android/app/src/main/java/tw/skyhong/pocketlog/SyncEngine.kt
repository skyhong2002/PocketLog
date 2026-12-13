package tw.skyhong.pocketlog

import android.content.Context
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.net.NetworkCapabilities
import androidx.work.*
import org.json.JSONObject
import org.json.JSONArray
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object SyncEngine {
    val lock = Any()
    private val timelineLock = Any()
    private var timelineEpoch = 0L
    private var acceptedCardRevision = 0L
    /** Recently acknowledged card bodies by revision, replayed onto a timeline GET that spans them. */
    private val acceptedCardEdits = ArrayDeque<Pair<Long, JSONObject>>()
    @Volatile private var lastCaptureSchedule = 0L
    data class UploadProgress(val sent: Int = 0, val total: Int = 0, val running: Boolean = true, val message: String = "")
    private val manualExecutor = Executors.newSingleThreadExecutor()
    @Volatile var manualProgress: UploadProgress? = null
        private set

    @Synchronized fun uploadNow(
        context: Context,
        allowMetered: Boolean,
        shouldContinue: () -> Boolean,
        onProgress: (UploadProgress) -> Unit,
    ): Boolean {
        if (manualProgress?.running == true) return false
        val app = context.applicationContext
        fun publish(progress: UploadProgress) {
            manualProgress = progress
            onProgress(progress)
        }
        publish(UploadProgress())
        manualExecutor.execute {
            var sent = 0
            var total = 0
            val result = runCatching {
                val store = CredentialStore(app)
                val queue = JournalQueue(app)
                val (credentials, remaining) = synchronized(lock) {
                    val saved = requireNotNull(store.load())
                    queue.prune()
                    saved to queue.pendingNames().toMutableSet()
                }
                total = remaining.size
                publish(UploadProgress(sent, total))
                val api = PocketLogApi(credentials)
                val wakeLock = app.getSystemService(android.os.PowerManager::class.java)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "PocketLog:manualUpload")
                var message = ""
                do {
                    val pauseMs = synchronized(lock) {
                        if (store.load() != credentials) {
                            message = "連線已變更，已停止上傳"
                            return@synchronized null
                        }
                        val settings = RecordingSettings(app)
                        val current = networkStatus(activeNetwork(app), settings.wifiOnly && !allowMetered)
                        if (current != null && total > 0) {
                            publish(UploadProgress(sent, total, message = current))
                            return@synchronized 5_000L
                        }
                        wakeLock.acquire(60_000L)
                        val complete = try {
                            sync(app, remaining, allowMetered, api, shouldContinue) { entry ->
                                remaining.remove(entry.name)
                                publish(UploadProgress(++sent, total))
                            }
                        } finally {
                            if (wakeLock.isHeld) wakeLock.release()
                        }
                        message = settings.status()
                        // New records belong to the next batch. Missing/expired records are not acknowledgements.
                        remaining.retainAll(queue.pendingNames().toSet())
                        if (remaining.isEmpty()) return@synchronized null
                        if (message == PARTIAL_UPLOAD) return@synchronized 0L
                        val delay = settings.nextAttempt - System.currentTimeMillis()
                        if (!complete && delay > 0) {
                            publish(UploadProgress(sent, total, message = message))
                            delay
                        } else if (!complete && networkStatus(activeNetwork(app), settings.wifiOnly && !allowMetered) != null) {
                            publish(UploadProgress(sent, total, message = message))
                            5_000L
                        } else null
                    } ?: break
                    val until = android.os.SystemClock.elapsedRealtime() + pauseMs
                    while (shouldContinue()) {
                        val left = until - android.os.SystemClock.elapsedRealtime()
                        if (left <= 0) break
                        Thread.sleep(minOf(left, 1_000L))
                    }
                } while (shouldContinue())
                when {
                    !shouldContinue() -> "背景上傳已停止，待傳資料會保留"
                    sent == total && sent > 0 -> "已上傳 $sent 筆"
                    else -> message
                }
            }.getOrElse { "無法完成上傳，請再試一次" }
            publish(UploadProgress(sent, total, running = false, message = result))
            schedule(app)
        }
        return true
    }

    private const val PARTIAL_UPLOAD = "這批資料尚未傳完"

    fun activeNetwork(context: Context): NetworkCapabilities? {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)
    }

    fun networkStatus(network: NetworkCapabilities?, wifiOnly: Boolean): String? = when {
        network == null || !network.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> "等待網路連線"
        wifiOnly && !network.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> "等待 Wi‑Fi"
        else -> null
    }

    fun reschedule(context: Context) {
        val manager = WorkManager.getInstance(context)
        for (name in listOf("pocketlog-upload", "pocketlog-captures", "pocketlog-captures-backlog")) manager.cancelUniqueWork(name)
        schedule(context)
    }

    fun schedule(context: Context) {
        val settings = RecordingSettings(context)
        val constraints = Constraints.Builder().setRequiredNetworkType(network(settings)).build()
        // Metadata reads are independent of connectivity; uploads enforce network policy below.
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("pocketlog-record", ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<JournalWorker>(15, TimeUnit.MINUTES).build())
        if (CredentialStore(context).load() == null) return
        WorkManager.getInstance(context).enqueueUniqueWork("pocketlog-upload", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<JournalWorker>().setConstraints(constraints).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build())
        scheduleCaptureUpload(context, settings)
    }
    private fun network(settings: RecordingSettings) = if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
    /**
     * By default, avoid waking the device for capture uploads on battery. A large backlog
     * may also use an unmetered network. No periodic wakeup is added.
     */
    private fun scheduleCaptureUpload(context: Context, settings: RecordingSettings) {
        val manager = WorkManager.getInstance(context)
        manager.enqueueUniqueWork("pocketlog-captures", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<JournalWorker>().setConstraints(Constraints.Builder().setRequiresCharging(settings.chargeOnly).setRequiredNetworkType(network(settings)).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build())
        if (settings.chargeOnly && UploadPolicy.backlogNeedsUpload(JournalQueue(context).observationBacklog().second))
            manager.enqueueUniqueWork("pocketlog-captures-backlog", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<JournalWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build())
    }
    /** Called after each queued capture (every ten seconds at most); re-arms the charger work every few minutes. */
    fun afterCapture(context: Context) {
        val now = System.currentTimeMillis()
        if (now >= lastCaptureSchedule && now - lastCaptureSchedule < 5 * 60_000L) return
        lastCaptureSchedule = now
        if (CredentialStore(context).load() != null) scheduleCaptureUpload(context, RecordingSettings(context))
    }
    fun charging(context: Context): Boolean = context.getSystemService(BatteryManager::class.java)?.isCharging == true
    fun enqueue(context: Context, path: String, body: JSONObject) = synchronized(lock) {
        val credentials = requireNotNull(CredentialStore(context).load())
        JournalQueue(context).enqueue(credentials, path, body)
        schedule(context)
    }
    internal fun stopForRejectedCredentials(context: Context, credentials: Credentials, failure: Throwable): Boolean = synchronized(lock) {
        if (!ConnectionRejection.isKnownFailure(failure)) return@synchronized false
        RecordingSettings(context).rejectCredentials(credentials)
        LocalReplay(PrivateFiles(context)).clear()
        ReplayPlayer.clearNavigation()
        JournalQueue(context).clearCollected(); UsageCollector(context).reset()
        true
    }
    fun sync(context: Context): Boolean = synchronized(lock) {
        if (manualProgress?.running == true) return@synchronized false
        sync(context, null, false) {}
    }

    private fun sync(
        context: Context,
        manual: Set<String>?,
        allowMetered: Boolean,
        manualApi: PocketLogApi? = null,
        shouldContinue: () -> Boolean = { true },
        acknowledged: (JournalQueue.Entry) -> Unit,
    ): Boolean = synchronized(lock) {
        val settings = RecordingSettings(context)
        val credentials = CredentialStore(context).load()
        JournalQueue(context).prune()
        if (manual == null) LocalTimeline(context).prune()
        if (credentials == null) {
            UsageCollector(context).collect(null)
            return@synchronized true
        }
        val network = activeNetwork(context)
        val waitingNetwork = networkStatus(network, settings.wifiOnly && !allowMetered)
        if (waitingNetwork != null) {
            UsageCollector(context).collect(credentials)
            settings.status(waitingNetwork)
            return@synchronized true
        }
        if (System.currentTimeMillis() < settings.nextAttempt) {
            // Server backoff must not pause the existing local UsageStats cadence.
            UsageCollector(context).collect(credentials)
            settings.status("伺服器稍後再試；記錄照常進行")
            return@synchronized false
        }
        // No extra periodic worker: refresh the stop switch on the existing sync cadence.
        val api = manualApi ?: PocketLogApi(credentials)
        val control = try { api.request("/v1/collection") } catch (failure: Exception) {
            if (stopForRejectedCredentials(context, credentials, failure)) return@synchronized true
            // A transient outage is equivalent to being offline: preserve the last
            // known pause and local consent, and never upload without reading control.
            val transient = failure !is ApiFailure || !RetryPolicy.permanent(failure.status)
            if (transient) UsageCollector(context).collect(credentials)
            settings.nextAttempt = if (transient) System.currentTimeMillis() + (if (failure is ApiFailure) failure.retryMs else 60_000L) else 0L
            settings.status(if (transient) "伺服器暫時連不上；記錄已加密保存，照常進行" else "伺服器拒絕連線；請檢查網址與金鑰，尚未上傳")
            return@synchronized false
        }
        val paused = control.getBoolean("paused")
        if (manual == null) runCatching {
            LocalReplay(PrivateFiles(context)).syncDeletes(JournalQueue.destination(credentials), System.currentTimeMillis()) { path, method ->
                api.request(path, method = method)
            }
        }
        settings.confirmCollectionCredentials(credentials)
        if (paused != settings.remotePaused) {
            settings.remotePaused = paused
            UsageCollector(context).reset()
            if (paused) JournalQueue(context).clearCollected()
        }
        // Model processing is now a single server-side switch; drop any legacy per-capture grant.
        settings.forgetLegacyAiGrant()
        settings.applyScreenshotDefault()
        if (!paused) UsageCollector(context).collect(credentials)
        val queue = JournalQueue(context)
        val unmetered = requireNotNull(network).hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val captures = manual != null || !settings.chargeOnly || UploadPolicy.observations(charging(context), unmetered, queue.observationBacklog().second)
        var count = 0
        // Ten-second context needs more than a few requests per run: drain in batches of 32 for at
        // most 45 seconds. The lock is held throughout and capture enqueues wait on it, so keep
        // the run short; each capture schedules another upload and the next worker continues the FIFO.
        val deadline = android.os.SystemClock.elapsedRealtime() + if (manual == null) 45_000L else 3_000L
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            // Reading and decrypting a large capture batch can itself consume the manual slice.
            val batch = queue.entries(credentials, if (manual == null) 32 else 8, includeObservations = captures, names = manual)
            if (batch.isEmpty()) break
            for (entry in batch) {
                // Once an eligible entry has been read, attempt the first upload even when reading
                // used the entire slice. A successful acknowledgement lets the next slice continue.
                if ((manual == null || count > 0) && android.os.SystemClock.elapsedRealtime() >= deadline) break
                if (!shouldContinue()) return@synchronized false
                if (manual != null && networkStatus(activeNetwork(context), settings.wifiOnly && !allowMetered) != null) {
                    settings.status("網路已變更，請重新上傳")
                    return@synchronized false
                }
                try {
                    api.request(entry.data.getString("path"), entry.data.getJSONObject("body"))
                    if (entry.data.getString("path") == "/v1/cards") synchronized(timelineLock) {
                        if (CredentialStore(context).load() == credentials) {
                            JournalSnapshotCache(PrivateFiles(context), JournalQueue.destination(credentials)).acceptedEdit(entry.data.getJSONObject("body"))
                            acceptedCardRevision++
                            acceptedCardEdits.addLast(acceptedCardRevision to JSONObject(entry.data.getJSONObject("body").toString()))
                            while (acceptedCardEdits.size > 64) acceptedCardEdits.removeFirst()
                        }
                    }
                    queue.acknowledge(entry, allowSavedCopy = settings.localReplay); count++; acknowledged(entry)
                } catch (failure: ApiFailure) {
                    if (failure.status == 423 && entry.data.getString("path") in setOf("/v1/activities", "/v1/observations")) {
                        settings.remotePaused = true
                        queue.clearCollected()
                        UsageCollector(context).reset()
                        settings.status("伺服器已暫停記錄；尚未上傳的記錄已清除")
                        return@synchronized true
                    }
                    if (RetryPolicy.permanent(failure.status)) {
                        queue.reject(entry)
                        settings.status("有資料被伺服器拒絕（HTTP ${failure.status}），請到設定重試")
                        return@synchronized true
                    }
                    settings.nextAttempt = System.currentTimeMillis() + failure.retryMs
                    settings.status("伺服器暫時忙碌，稍後再試")
                    return@synchronized false
                } catch (_: Exception) {
                    settings.nextAttempt = System.currentTimeMillis() + 60_000
                    settings.status("連線失敗，資料仍加密保存在手機")
                    return@synchronized false
                }
            }
        }
        if (manual != null) {
            val more = queue.pendingNames().any { it in manual }
            settings.nextAttempt = 0
            if (count > 0) settings.lastSync = System.currentTimeMillis()
            settings.status(when {
                more && count > 0 -> PARTIAL_UPLOAD
                more -> "還有資料無法上傳，請稍後重試"
                paused -> "伺服器已暫停記錄"
                count > 0 -> "已送出可上傳的資料"
                else -> "沒有需要上傳的資料"
            })
            return@synchronized !more
        }
        settings.nextAttempt = 0
        settings.lastSync = System.currentTimeMillis()
        val waiting = if (captures) 0 else queue.observationBacklog().first
        val sent = if (count > 0) "已上傳 $count 筆" else "沒有需要上傳的資料"
        settings.status(if (waiting > 0) "$sent；$waiting 張截圖等充電時上傳" else sent)
        // Captures waiting for a charger are not a failure: retrying on battery would only wake the phone.
        queue.pending(includeObservations = captures) == 0
    }
    fun clearTimelineCopies(context: Context) = synchronized(lock) {
        synchronized(timelineLock) {
            timelineEpoch++
            acceptedCardEdits.clear()
            LocalTimeline(context).clear()
            LocalReplay(PrivateFiles(context)).clear()
            ReplayPlayer.clearNavigation()
            val files = PrivateFiles(context)
            files.names("cache_").forEach(files::remove)
        }
    }

    @JvmOverloads
    fun clearLocal(context: Context, afterClear: () -> Unit = {}) = synchronized(lock) {
        synchronized(timelineLock) {
            timelineEpoch++
            acceptedCardEdits.clear()
            CaptureDiagnostics.clear()
            RecordingSettings(context).apply { enabled = false; contextEnabled = false; imagesEnabled = false; localReplay = false; replayConsent = false; analysisConsent = false; forgetLegacyAiGrant(); nextAttempt = 0 }
            WorkManager.getInstance(context).cancelAllWork()
            ReplayPlayer.clearNavigation()
            synchronized(ReplayCheckpoint) {
                val files = PrivateFiles(context)
                ReplayCheckpoint.clear(files)
                files.clear()
            }
            afterClear()
        }
    }

    /** Only the selected day's existing encrypted snapshot, before starting a network read. */
    internal fun dayPreview(context: Context, path: String, connection: Credentials): JSONObject? = synchronized(timelineLock) {
        val scope = TimelineCacheScope.forPath(path)
        if (!scope.key.startsWith("timeline-day:") || CredentialStore(context).load() != connection ||
            RecordingSettings(context).isAuthRejected(connection)) return@synchronized null
        val saved = JournalSnapshotCache(PrivateFiles(context), JournalQueue.destination(connection))
            .read(scope, System.currentTimeMillis()) ?: return@synchronized null
        val edits = JournalQueue(context).pendingJournalEdits(connection)
        if (edits.isEmpty()) saved else PendingCardEdits.overlay(PendingReflections.overlay(saved, path, edits), path, edits)
    }

    fun readTimeline(context: Context, path: String): JSONObject {
        val store = CredentialStore(context)
        val files = PrivateFiles(context)
        val scope = TimelineCacheScope.forPath(path)
        val (credentials, epoch, cardRevision) = synchronized(timelineLock) {
            val saved = requireNotNull(store.load())
            Triple(saved, timelineEpoch, acceptedCardRevision)
        }
        val copies = JournalSnapshotCache(files, JournalQueue.destination(credentials))
        val name = copies.name(scope)
        val timeline = path.startsWith("/v1/timeline?")
        val queue = JournalQueue(context)
        val pendingBefore = if (timeline) queue.pendingJournalEdits(credentials) else emptyList()
        val result = runCatching {
            if (networkStatus(activeNetwork(context), wifiOnly = false) != null) throw IOException("Offline")
            PocketLogApi(credentials).request(path)
        }
        return synchronized(timelineLock) {
            check(epoch == timelineEpoch && store.load() == credentials)
            val now = System.currentTimeMillis()
            val cachedNames = files.names("cache_")
            cachedNames.filter { now - files.modifiedAt(it) >= 30L * RecordingRules.RAW_TTL }.forEach(files::remove)
            val base = result.fold({ fresh ->
                val accepted = acceptedDuringRead(timeline, path == "/v1/workspace", cardRevision, acceptedCardRevision, acceptedCardEdits)
                val response = copies.completeRead(fresh, scope, now, accepted,
                    remembered = if (accepted == null && timeline) acceptedCardEdits.filter { it.first > cardRevision }.map { it.second } else emptyList())
                val names = files.names("cache_").sortedBy(files::modifiedAt)
                var size = names.sumOf(files::size)
                var count = names.size
                for (old in names) {
                    if (count <= 30 && size <= 2 * 1024 * 1024) break
                    if (old == name) continue
                    size -= files.size(old)
                    count--
                    files.remove(old)
                }
                response
            }, { failure ->
                // Authentication errors must never silently fall back to a cached journal.
                if (failure is ApiFailure && RetryPolicy.permanent(failure.status)) throw failure
                copies.read(scope, now) ?: throw failure
            })
            if (path == "/v1/workspace") for (field in listOf("offline", "cached_at", "cached_to_ms", "cached_edits")) base.remove(field)
            // Preserve local edits spanning the GET, including uploads acknowledged during the read.
            if (!timeline) return@synchronized base
            val pendingAfter = queue.pendingJournalEdits(credentials)
            val edits = (pendingBefore + pendingAfter).distinctBy { it.name }
            if (edits.isEmpty()) base else PendingCardEdits.overlay(PendingReflections.overlay(base, path, edits), path, edits)
        }
    }

    /** Search/review reuse the same encrypted daily copies, never a second unbounded journal store. */
    internal fun cachedCards(context: Context, from: Long, to: Long): JSONObject = synchronized(timelineLock) {
        require(from >= 0 && to > from && to - from <= 30L * RecordingRules.RAW_TTL)
        val credentials = requireNotNull(CredentialStore(context).load())
        val epoch = timelineEpoch
        val files = PrivateFiles(context)
        val copies = JournalSnapshotCache(files, JournalQueue.destination(credentials))
        val pendingBefore = JournalQueue(context).pendingJournalEdits(credentials)
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        var date = TimelineMath.journalDay(Instant.ofEpochMilli(from).atZone(zone))
        val last = TimelineMath.journalDay(Instant.ofEpochMilli(to - 1).atZone(zone))
        val cards = mutableMapOf<String, Pair<Long, JSONObject>>()
        var savedDays = 0
        var complete = true
        while (date <= last) {
            val start = TimelineMath.dayStart(date, zone)
            val end = minOf(TimelineMath.dayStart(date.plusDays(1), zone), now)
            if (end <= start) break
            val path = "/v1/timeline?from_ms=$start&to_ms=$end"
            val saved = copies.read(TimelineCacheScope.forPath(path, zone, now), now)
            if (saved == null) complete = false else {
                savedDays++
                if (saved.optBoolean("truncated") || saved.optLong("cached_to_ms") < minOf(end, to)) complete = false
            }
            val merged = LocalTimeline(files).render(start, end, saved, offline = true, destination = JournalQueue.destination(credentials))
            val rows = merged.getJSONArray("cards")
            for (i in 0 until rows.length()) {
                val card = rows.getJSONObject(i)
                if (card.getLong("end_ms") <= from || card.getLong("start_ms") >= to) continue
                val id = card.getString("id")
                val at = saved?.optLong("cached_at") ?: 0
                val previous = cards[id]
                val mergedCard = if (previous == null) card else JournalSnapshotCache.merge(previous.second, card, at >= previous.first)
                if (mergedCard.optBoolean("cached_partial")) complete = false
                cards[id] = maxOf(at, previous?.first ?: 0) to mergedCard
            }
            date = date.plusDays(1)
        }
        check(epoch == timelineEpoch && CredentialStore(context).load() == credentials)
        val base = JSONObject().put("cards", JSONArray(cards.values.map { it.second }))
            .put("offline", true).put("saved_days", savedDays).put("cache_complete", complete)
        val pendingAfter = JournalQueue(context).pendingJournalEdits(credentials)
        PendingCardEdits.overlay(base, "/v1/timeline?from_ms=$from&to_ms=$to", (pendingBefore + pendingAfter).distinctBy { it.name })
    }

    /**
     * Card edits the server accepted while a read was in flight, to re-apply to its response.
     * emptyList: nothing to re-apply. null: keep the updated saved copy instead of the response —
     * overview totals cannot be recomputed locally, and when more edits were accepted than are
     * remembered the response may miss some that the saved copy already has.
     */
    internal fun acceptedDuringRead(timeline: Boolean, workspace: Boolean, readRevision: Long, currentRevision: Long,
                                    remembered: Collection<Pair<Long, JSONObject>>): List<JSONObject>? = when {
        readRevision == currentRevision || workspace -> emptyList()
        !timeline -> null
        currentRevision - readRevision > remembered.size -> null
        else -> remembered.filter { it.first > readRevision }.map { it.second }
    }
}
class JournalWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = try {
        if (SyncEngine.sync(applicationContext)) Result.success() else Result.retry()
    } catch (_: Exception) { Result.retry() }
}
