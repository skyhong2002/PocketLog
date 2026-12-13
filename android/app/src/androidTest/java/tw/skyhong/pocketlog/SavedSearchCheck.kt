package tw.skyhong.pocketlog

import android.app.Activity
import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/** Exercise the actual form, keyboard action and saved-copy fallback on an empty emulator. */
internal class SavedSearchCheck(private val test: Instrumentation, private val activity: Activity) {
    private val context = test.targetContext
    private fun awaitView(label: String, matches: (View) -> Boolean) {
        repeat(60) {
            var found = false
            test.runOnMainSync { found = matches(activity.window.decorView) }
            if (found) return
            Thread.sleep(100)
        }
        error("Missing $label in search form")
    }

    fun run(): String {
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && context.packageName.endsWith(".climb"))
        val files = PrivateFiles(context)
        val settings = RecordingSettings(context)
        val store = CredentialStore(context)
        check(!settings.hasUsageGrant && !settings.hasContextGrant && store.load() == null)
        check(files.names("cache_").isEmpty() && files.names("q_").isEmpty())
        val credentials = MainActivity::class.java.getDeclaredField("credentials").apply { isAccessible = true }
        check(credentials.get(activity) == null)
        val connection = Credentials("https://127.0.0.1:1", RecordingRules.digest(java.util.UUID.randomUUID().toString()))
        val copies = JournalSnapshotCache(files, JournalQueue.destination(connection))
        val zone = ZoneId.systemDefault()
        val yesterday = TimelineMath.journalDay().minusDays(1)
        val from = TimelineMath.dayStart(yesterday, zone)
        val to = TimelineMath.dayStart(yesterday.plusDays(1), zone)
        val scope = TimelineCacheScope.forPath("/v1/timeline?from_ms=$from&to_ms=$to")
        val cards = JSONArray().put(JSONObject().put("id", "synthetic-query")
            .put("start_ms", from + 60000L).put("end_ms", from + 120000L)
            .put("category", "work").put("app", "org.example.notes")
            .put("title", "園藝筆記").put("source", "ai").put("summary", "種子清單"))
        try {
            copies.completeRead(JSONObject().put("cards", cards), scope, System.currentTimeMillis())
            store.save(connection)
            test.runOnMainSync { credentials.set(activity, connection) }
            awaitView("query focus") { it.findFocus() is EditText }
            val search = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            val query = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "種子") }
            var submitted = false
            test.runOnMainSync {
                val input = activity.currentFocus as? EditText ?: return@runOnMainSync
                input.onEditorAction(search)
                submitted = input.error != null && input.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SET_TEXT, query)
                if (submitted) input.onEditorAction(search)
            }
            check(submitted) { "Missing query validation or IME action" }
            awaitView("saved copy notice and summary match") { root ->
                val notice = arrayListOf<View>()
                root.findViewsWithText(notice, "僅查手機已保存的 1 日", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                notice.any { it.isShown } && root.findViewWithTag<View>("card:synthetic-query")?.isClickable == true
            }
            return "Native View actions passed: empty editor search, validation, accessibility SET_TEXT, IME_ACTION_SEARCH, loopback unavailable, saved-only notice and summary match.\n"
        } finally {
            test.runOnMainSync { credentials.set(activity, null) }
            if (store.load() == connection) store.clear()
            files.remove(copies.name(scope))
        }
    }
}
