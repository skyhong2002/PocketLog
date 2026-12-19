package tw.skyhong.pocketlog

import android.content.Context
import android.os.SystemClock
import androidx.work.*
import java.util.concurrent.TimeUnit

/** Keep existing work names so a pending job survives an upgrade. */
internal object SyncWork {
    internal enum class Trigger(val workName: String) {
        GENERAL("pocketlog-upload"),
        CHARGER("pocketlog-captures"),
        BACKLOG("pocketlog-captures-backlog"),
        DEFERRED("pocketlog-deferred"),
    }

    private const val TRIGGER = "upload-trigger"
    private var lastCaptureSchedule: Long? = null

    fun reschedule(context: Context) {
        val manager = WorkManager.getInstance(context)
        for (trigger in Trigger.entries) manager.cancelUniqueWork(trigger.workName)
        schedule(context)
    }

    fun schedule(context: Context) {
        // UsageStats, expiry and the pause check must still run without any pending uploads.
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("pocketlog-record", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<JournalWorker>(15, TimeUnit.MINUTES).build())
        requestUpload(context, captureOnly = false)
    }

    fun awaitCharging(context: Context) = enqueue(context, Trigger.CHARGER, RecordingSettings(context).wifiOnly)

    fun longBackoff(delayMs: Long) = delayMs > 60_000L

    fun isDeferred(input: Data) = input.getString(TRIGGER) == Trigger.DEFERRED.workName

    /** Coalesce workers that encounter a long Retry-After into one network-constrained wakeup. */
    fun defer(context: Context, delayMs: Long) {
        enqueue(context, Trigger.DEFERRED, RecordingSettings(context).wifiOnly, delayMs)
    }

    private fun enqueue(context: Context, trigger: Trigger, wifiOnly: Boolean, delayMs: Long = 0L) {
        val network = if (wifiOnly || trigger == Trigger.BACKLOG) NetworkType.UNMETERED else NetworkType.CONNECTED
        val constraints = Constraints.Builder().setRequiredNetworkType(network)
            .setRequiresCharging(trigger == Trigger.CHARGER).build()
        WorkManager.getInstance(context).enqueueUniqueWork(trigger.workName, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<JournalWorker>()
                .setInputData(workDataOf(TRIGGER to trigger.workName))
                .setConstraints(constraints)
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build())
    }

    /** Additional triggers for queued captures, sharing the general worker for identical constraints. */
    internal fun captureTriggers(chargeOnly: Boolean, wifiOnly: Boolean, bytes: Long, generalRunning: Boolean): List<Trigger> {
        if (!chargeOnly) return if (generalRunning) emptyList() else listOf(Trigger.GENERAL)
        if (bytes == 0L) return emptyList()
        // The general worker already waits for an unmetered network when wifiOnly is set.
        return if (UploadPolicy.backlogNeedsUpload(bytes) && !(generalRunning && wifiOnly)) {
            listOf(Trigger.CHARGER, Trigger.BACKLOG)
        } else listOf(Trigger.CHARGER)
    }

    private fun armCaptures(context: Context, settings: RecordingSettings, generalRunning: Boolean) {
        val chargeOnly = settings.chargeOnly
        val wifiOnly = settings.wifiOnly
        val bytes = if (chargeOnly) JournalQueue(context).observationBacklog().second else 0L
        for (trigger in captureTriggers(chargeOnly, wifiOnly, bytes, generalRunning)) enqueue(context, trigger, wifiOnly)
    }

    /** Called under the sync lock. Scan the queue on the worker thread, never during UI startup.
     * An earlier worker may already have drained these captures while the constraint was pending.
     */
    fun shouldRun(context: Context, input: Data): Boolean = when (input.getString(TRIGGER)) {
        Trigger.GENERAL.workName, Trigger.DEFERRED.workName -> {
            val settings = RecordingSettings(context)
            val active = !isDeferred(input) || settings.hasRetry || JournalQueue(context).pendingNames().isNotEmpty()
            if (active && settings.nextAttempt <= System.currentTimeMillis()) {
                armCaptures(context, settings, generalRunning = true)
            }
            active
        }
        Trigger.CHARGER.workName -> JournalQueue(context).pendingNames().any { it.endsWith("_ctx") }
        Trigger.BACKLOG.workName -> UploadPolicy.backlogNeedsUpload(JournalQueue(context).observationBacklog().second)
        else -> true // Periodic and already scheduled jobs from earlier app versions.
    }

    internal fun due(last: Long?, elapsed: Long): Boolean =
        last == null || elapsed < last || elapsed - last >= 5 * 60_000L

    /** Called under the sync lock after a durable capture. Wall clock corrections cannot re-arm this gate. */
    fun afterCapture(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (!due(lastCaptureSchedule, now)) return
        lastCaptureSchedule = now
        requestUpload(context, captureOnly = true)
    }

    private fun requestUpload(context: Context, captureOnly: Boolean) {
        val settings = RecordingSettings(context)
        val credentials = CredentialStore(context).load() ?: return
        if (settings.isAuthRejected(credentials)) return
        val delayMs = settings.nextAttempt - System.currentTimeMillis()
        when {
            longBackoff(delayMs) -> defer(context, delayMs)
            captureOnly -> armCaptures(context, settings, generalRunning = false)
            else -> enqueue(context, Trigger.GENERAL, settings.wifiOnly)
        }
    }
}
