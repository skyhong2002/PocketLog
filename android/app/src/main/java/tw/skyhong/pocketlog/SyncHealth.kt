package tw.skyhong.pocketlog

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

internal enum class SyncReason { UNPAIRED, AUTH, PAUSED, SERVER, OFFLINE, METERED, BACKOFF, CHARGING, DOZE, POWER_SAVE, LOW_BATTERY, RUNNING }

internal data class SyncPeriod(val start: Long, val end: Long, val pending: Int, val captures: Int, val rejected: Int)

internal data class SyncSnapshot(
    val now: Long, val lastAck: Long, val pending: Int, val bytes: Long, val oldest: Long,
    val rejected: Int, val expired: Int, val replayCopies: Int, val nextAttempt: Long,
    val reasons: Set<SyncReason>, val periods: List<SyncPeriod>,
)

/** On demand only. No network, no image reads, no saved history of activity times. */
internal object SyncHealth {
    internal data class State(
        val lastAck: Long = 0, val nextAttempt: Long = 0, val expired: Int = 0,
        val paired: Boolean = true, val rejectedKey: Boolean = false, val paused: Boolean = false,
        val serverRefused: Boolean = false, val online: Boolean = true, val unmetered: Boolean = true,
        val wifiOnly: Boolean = true, val chargeOnly: Boolean = true, val charging: Boolean = false,
        val idle: Boolean = false, val powerSave: Boolean = false, val lowBattery: Boolean = false, val running: Boolean = false,
    )

    fun read(context: Context): SyncSnapshot {
        // Never queue a diagnostic behind the uploader's network lock or trigger cleanup
        // by opening this screen. A concurrent upload can change the next snapshot.
        val now = System.currentTimeMillis()
        val settings = RecordingSettings(context)
        val credentials = CredentialStore(context).load()
        val network = SyncEngine.activeNetwork(context)
        val power = context.getSystemService(PowerManager::class.java)
        return summarize(PrivateFiles(context), now, ZoneId.systemDefault(), State(
            lastAck = settings.lastSync, nextAttempt = settings.nextAttempt, expired = settings.expiredCount,
            paired = credentials != null, rejectedKey = settings.isAuthRejected(credentials),
            paused = settings.remotePaused, serverRefused = settings.controlRefused,
            online = SyncEngine.networkStatus(network, false) == null,
            unmetered = network?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true,
            wifiOnly = settings.wifiOnly, chargeOnly = settings.chargeOnly, charging = SyncEngine.charging(context),
            idle = power.isDeviceIdleMode, powerSave = power.isPowerSaveMode,
            lowBattery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?.getBooleanExtra(BatteryManager.EXTRA_BATTERY_LOW, false) == true,
            running = SyncEngine.manualProgress?.running == true,
        ))
    }

    // Read at most 192 small non-capture envelopes to locate sessions in their actual hours.
    // One request may include 50 sessions. Edits and unavailable times use enqueue time.
    private const val MAX_TIME_READS = 192
    private fun activityTimes(files: JournalFiles, name: String, created: Long): Set<Long> {
        val clear = files.read(name) ?: return emptySet()
        try {
            val record = JSONObject(String(clear, Charsets.UTF_8))
            if (record.optString("path") != "/v1/activities") return emptySet()
            val rows = record.getJSONObject("body").getJSONArray("activities")
            return buildSet {
                for (index in 0 until minOf(rows.length(), 50)) {
                    val row = rows.getJSONObject(index)
                    val start = row.getLong("start_ms")
                    val end = row.getLong("end_ms")
                    if (start >= created - RecordingRules.RAW_TTL - RecordingRules.MAX_SESSION &&
                        end <= created + 60_000 && end > start && end - start <= RecordingRules.MAX_SESSION) {
                        add(start)
                        add(end - 1)
                    }
                }
            }
        } finally { clear.fill(0) }
    }

    /** Counts are requests, never frames or individual sessions. */
    internal fun summarize(files: JournalFiles, now: Long, zone: ZoneId, state: State): SyncSnapshot {
        val hours = sortedMapOf<Long, SyncPeriod>()
        fun hour(time: Long) = Instant.ofEpochMilli(time).atZone(zone).truncatedTo(ChronoUnit.HOURS).toInstant().toEpochMilli()
        var pending = 0
        var rejected = 0
        var bytes = 0L
        var oldest = 0L
        var captures = 0
        var captureBytes = 0L
        var reads = 0
        val names = files.matchingNames { name ->
            name.startsWith("q_") || name.startsWith("r_") || name.startsWith(LocalReplay.QUEUE_META) ||
                name.startsWith("preview_") && name.endsWith("_ctx")
        }.toSet()
        var unpruned = 0
        var copies = 0
        for (name in names) {
            if (name.startsWith(LocalReplay.QUEUE_META)) continue
            val suffix = name.substringAfter('_')
            val at = suffix.substringBefore('_').toLongOrNull() ?: continue
            if (at > now + 60_000) continue
            if (name.startsWith("preview_")) {
                if (at > now - RecordingRules.RAW_TTL && "q_$suffix" !in names && "r_$suffix" !in names) copies++
                continue
            }
            val capture = name.endsWith("_ctx")
            val quarantine = name.startsWith("r_")
            if (!quarantine && "r_$suffix" in names) continue
            val size = files.size(name)
            if (size == 0L) continue // Acknowledged or cleared after listing.
            if (at <= now - JournalQueue.lifetime(name)) {
                unpruned++
                continue
            }
            if (quarantine) rejected++ else {
                pending++
                if (oldest == 0L || at < oldest) oldest = at
                bytes += size
                if (capture) {
                    captures++
                    captureBytes += size
                    val index = LocalReplay.queueIndex(name)
                    if (index in names) bytes += files.size(index)
                }
            }
            val times = when {
                capture -> {
                    val captured = name.removeSuffix("_ctx").substringAfterLast('_').toLongOrNull()
                    setOf(captured?.takeIf { it in (at - RecordingRules.CONTEXT_TTL)..(at + 60_000) } ?: at)
                }
                reads < MAX_TIME_READS && size in 1..65_600 -> {
                    reads++
                    try { activityTimes(files, name, at) } catch (_: Exception) { emptySet() }
                }
                else -> emptySet()
            }
            for (start in times.ifEmpty { setOf(at) }.mapTo(mutableSetOf(), ::hour)) {
                val period = hours[start] ?: SyncPeriod(start, start + 3_600_000L, 0, 0, 0)
                hours[start] = if (quarantine) period.copy(rejected = period.rejected + 1)
                else period.copy(pending = period.pending + 1, captures = period.captures + if (capture) 1 else 0)
            }
        }
        val reasons = buildSet {
            if (state.paused) add(SyncReason.PAUSED)
            when {
                !state.paired -> add(SyncReason.UNPAIRED)
                state.rejectedKey -> add(SyncReason.AUTH)
                state.serverRefused -> add(SyncReason.SERVER)
            }
            if (pending > 0 && state.paired && !state.rejectedKey) {
                if (!state.online) add(SyncReason.OFFLINE)
                else if (state.wifiOnly && !state.unmetered) add(SyncReason.METERED)
                if (state.nextAttempt > now) add(SyncReason.BACKOFF)
                if (captures > 0 && state.chargeOnly &&
                    !UploadPolicy.observations(state.charging, state.unmetered, captureBytes)) add(SyncReason.CHARGING)
                if (state.idle) add(SyncReason.DOZE)
                if (state.powerSave) add(SyncReason.POWER_SAVE)
                if (state.lowBattery) add(SyncReason.LOW_BATTERY)
                if (state.running) add(SyncReason.RUNNING)
            }
        }
        val expired = (state.expired.toLong() + unpruned).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return SyncSnapshot(now, state.lastAck, pending, bytes, oldest, rejected, expired, copies,
            state.nextAttempt, reasons, hours.values.toList())
    }
}
