package tw.skyhong.pocketlog

import android.content.Context
import android.content.SharedPreferences
import android.app.AppOpsManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings

class RecordingSettings(private val context: Context) {
    private val prefs = context.getSharedPreferences("recording", Context.MODE_PRIVATE)
    val revision: Long get() = prefs.getLong("revision", 0)
    // Fail closed if a consent change cannot be persisted. Caller holds SyncEngine.lock.
    private fun update(editor: SharedPreferences.Editor) { check(editor.putLong("revision", revision + 1).commit()) }
    fun isAuthRejected(credentials: Credentials?): Boolean = ConnectionRejection.matches(prefs.getString("rejected_destination", null), credentials)
    // Caller holds SyncEngine.lock. Store no endpoint/key; never restore any consent on recovery.
    fun rejectCredentials(credentials: Credentials) = update(prefs.edit()
        .remove("rejection_clean").remove("next").remove("next_elapsed").remove("next_boot").remove("control_refused")
        .putString("rejected_destination", JournalQueue.destination(credentials))
        .putBoolean("enabled", false).putBoolean("context", false).putBoolean("analysis", false)
        .putBoolean("images", false).putBoolean("local_replay", false).putBoolean("replay", false).remove("continuous_context").also(::forgetLegacyAi)
        .putString("status", "金鑰已過期、撤銷或失效，已停止擷取；請重新設定連線"))
    // Per-capture model grants were replaced by the server's automatic summary switch.
    private fun forgetLegacyAi(editor: SharedPreferences.Editor) {
        editor.remove("external_ai").remove("ai_renewal").remove("ai_verified").remove("ai_provider_id")
    }
    fun forgetLegacyAiGrant() { if (prefs.contains("external_ai") || prefs.contains("ai_provider_id")) update(prefs.edit().also(::forgetLegacyAi)) }
    // Screenshots became part of screen context by default (owner decision 2026-11-16). Once per
    // install, an existing context grant also turns screenshots on; later explicit choices stick.
    // Caller holds SyncEngine.lock.
    fun applyScreenshotDefault() {
        if (prefs.getBoolean("images_default_v1", false)) return
        val editor = prefs.edit().putBoolean("images_default_v1", true)
        if (hasContextGrant) editor.putBoolean("images", true)
        update(editor)
    }
    internal val rejectionClean: Boolean get() = prefs.getBoolean("rejection_clean", false)
    internal fun rejectionCleaned() { check(prefs.edit().putBoolean("rejection_clean", true).commit()) }
    fun confirmCollectionCredentials(credentials: Credentials) { if (isAuthRejected(credentials)) clearRejectedCredentials() }
    fun clearRejectedCredentials() { if (prefs.contains("rejected_destination")) update(prefs.edit().remove("rejected_destination").remove("rejection_clean")) }
    // Saved choices remain reviewable/revocable while upstream recording is paused.
    // Capture code must continue using the gated properties below.
    val hasUsageGrant: Boolean get() = prefs.getBoolean("enabled", false)
    val hasContextGrant: Boolean get() = prefs.getBoolean("context", false)
    val hasImagesGrant: Boolean get() = prefs.getBoolean("images", false)
    val hasReplayGrant: Boolean get() = prefs.getBoolean("replay", false)
    var enabled: Boolean
        get() = hasUsageGrant && !remotePaused
        set(value) = update(prefs.edit().putBoolean("enabled", value))
    // Remote resume only releases this gate; it never changes local consent bits.
    var remotePaused: Boolean
        get() = prefs.getBoolean("remote_paused", false)
        set(value) { if (value != remotePaused) update(prefs.edit().putBoolean("remote_paused", value)) }
    var contextEnabled: Boolean
        get() = enabled && hasContextGrant
        set(value) {
            val editor = prefs.edit().putBoolean("context", value)
            if (!value) editor.remove("continuous_context")
            update(editor)
        }
    val hasContinuousGrant: Boolean get() = prefs.getBoolean("continuous_context", false)
    var continuousContext: Boolean
        get() = contextEnabled && hasContinuousGrant
        set(value) {
            require(!value || contextEnabled)
            update(prefs.edit().putBoolean("continuous_context", value))
        }
    fun grantContinuousContext(images: Boolean) {
        require(enabled)
        update(prefs.edit().putBoolean("context", true).putBoolean("analysis", true)
            .putBoolean("images", images).putBoolean("continuous_context", true))
    }
    var analysisConsent: Boolean
        get() = contextEnabled && prefs.getBoolean("analysis", false)
        set(value) = update(prefs.edit().putBoolean("analysis", value))
    var imagesEnabled: Boolean
        get() = contextEnabled && hasImagesGrant
        set(value) = update(prefs.edit().putBoolean("images", value))
    var privacyShield: Boolean
        get() = prefs.getBoolean("privacy_shield", true)
        set(value) = update(prefs.edit().putBoolean("privacy_shield", value))
    var localReplay: Boolean
        get() = prefs.getBoolean("local_replay", false)
        set(value) = update(prefs.edit().putBoolean("local_replay", value))
    var replayConsent: Boolean
        get() = imagesEnabled && hasReplayGrant
        set(value) = update(prefs.edit().putBoolean("replay", value))
    // PocketLog's own FLAG_SECURE: an explicit display preference, off by default (owner, 2026-11-17).
    // Not a capture consent, so it does not bump [revision].
    var protectAppScreen: Boolean
        get() = prefs.getBoolean("protect_app_screen", false)
        set(value) { check(prefs.edit().putBoolean("protect_app_screen", value).commit()) }
    var chargeOnly: Boolean
        get() = prefs.getBoolean("charge_only", true)
        set(value) { check(prefs.edit().putBoolean("charge_only", value).commit()) }

    var wifiOnly: Boolean
        get() = prefs.getBoolean("wifi", true)
        set(value) { check(prefs.edit().putBoolean("wifi", value).commit()) }
    var exclusions: Set<String>
        get() = prefs.getStringSet("excluded", emptySet())!!.toSet()
        set(value) = update(prefs.edit().putStringSet("excluded", value))
    var allowed: Set<String>
        get() = prefs.getStringSet("allowed", emptySet())!!.toSet()
        set(value) = update(prefs.edit().putStringSet("allowed", value))
    @Suppress("DEPRECATION")
    fun hasUsagePermission(): Boolean = context.getSystemService(AppOpsManager::class.java)
        .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    fun dropped(): Int = prefs.getInt("dropped", 0)
    fun drop() { check(prefs.edit().putInt("dropped", (dropped().toLong() + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).commit()) }
    fun status(value: String) { check(prefs.edit().putString("status", value).commit()) }
    fun status(): String = prefs.getString("status", "尚未同步")!!
    // Old last_sync included empty control checks. Only a real upload ACK can set this value.
    var lastSync: Long
        get() = prefs.getLong("last_ack", 0)
        set(value) { check(prefs.edit().putLong("last_ack", value).commit()) }
    internal val expiredCount: Int get() = prefs.getInt("expired", 0)
    internal fun expired(count: Int) {
        fun add(old: Int) = (old.toLong() + count).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        check(prefs.edit().putInt("expired", add(expiredCount)).putInt("dropped", add(dropped())).commit())
    }
    internal var controlRefused: Boolean
        get() = prefs.getBoolean("control_refused", false)
        set(value) { if (controlRefused != value) check(prefs.edit().putBoolean("control_refused", value).commit()) }

    private fun boot() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    internal val hasRetry: Boolean get() = prefs.getLong("next", 0) != 0L
    var nextAttempt: Long
        get() {
            val wall = prefs.getLong("next", 0)
            if (wall == 0L) return 0L
            val boot = boot()
            return RetryPolicy.deadline(wall, prefs.getLong("next_elapsed", 0),
                boot >= 0 && boot == prefs.getInt("next_boot", -1), System.currentTimeMillis(), SystemClock.elapsedRealtime())
        }
        set(value) {
            if (value == 0L && prefs.getLong("next", 0) == 0L) return
            val edit = prefs.edit().putLong("next", value)
            if (value == 0L) edit.remove("next_elapsed").remove("next_boot")
            else edit.putLong("next_elapsed", SystemClock.elapsedRealtime() +
                (value - System.currentTimeMillis()).coerceIn(0L, RecordingRules.RAW_TTL)).putInt("next_boot", boot())
            check(edit.commit())
        }

    internal fun clearSyncHistory() {
        nextAttempt = 0L
        check(prefs.edit().remove("last_sync").remove("last_ack").remove("control_refused")
            .remove("expired").remove("status").commit())
    }
}
