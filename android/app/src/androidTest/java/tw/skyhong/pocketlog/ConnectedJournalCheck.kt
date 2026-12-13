package tw.skyhong.pocketlog

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.Instrumentation
import android.os.Build
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ScrollView
import java.util.UUID

/** Disposable emulator build only. The host supplies an isolated synthetic parity gateway via reverse forwarding. */
internal class ConnectedJournalCheck(private val test: Instrumentation, private val activity: Activity) {
    private val root get() = activity.window.decorView
    private val cardId = "card:d0-c12"
    private fun field(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
    private fun dialog() = field("activityDetail").get(activity) as? Dialog
    private fun target() = root.findViewWithTag<View>(cardId)
    private fun scroll() = field("scroll").get(activity) as ScrollView
    private fun action(label: String, view: View = root): View? {
        val choices = arrayListOf<View>()
        view.findViewsWithText(choices, label, View.FIND_VIEWS_WITH_TEXT or View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        return choices.firstOrNull { it.isClickable && it.isEnabled && it.isShown }
    }
    private fun await(label: String, condition: () -> Boolean) {
        repeat(100) {
            var found = false
            test.runOnMainSync { found = condition() }
            if (found) return
            Thread.sleep(100)
        }
        error("Missing synthetic journal step $label")
    }

    fun run(): String {
        val context = test.targetContext
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && context.packageName == "tw.skyhong.pocketlog.climbapi")
        val settings = RecordingSettings(context)
        val files = PrivateFiles(context)
        val store = CredentialStore(context)
        check(!settings.hasUsageGrant && !settings.hasContextGrant && store.load() == null)
        check(listOf("cache_", "q_", "preview_", "local_timeline_").all { files.names(it).isEmpty() })
        val credentials = field("credentials")
        val connection = Credentials("http://127.0.0.1:18798", RecordingRules.digest(UUID.randomUUID().toString()))
        val marker = "合成出貨清單已確認"
        check(credentials.get(activity) == null)
        try {
            store.save(connection)
            test.runOnMainSync {
                credentials.set(activity, connection)
                MainActivity::class.java.getDeclaredMethod("home").apply { isAccessible = true }.invoke(activity)
            }
            val selectedDay = field("day")
            val today = selectedDay.get(activity) as java.time.LocalDate
            await("slow timeline prompt") {
                val prompts = arrayListOf<View>()
                root.findViewsWithText(prompts, "可切換日期", View.FIND_VIEWS_WITH_TEXT)
                prompts.singleOrNull()?.isShown == true && action("前一天") != null
            }
            val switchStarted = android.os.SystemClock.elapsedRealtime()
            test.runOnMainSync {
                check(action("前一天")!!.performClick())
                check(selectedDay.get(activity) == today.minusDays(1))
            }
            val dateChanged = android.os.SystemClock.elapsedRealtime() - switchStarted
            // The single journal executor delivers today's delayed response before yesterday's.
            // No card from the discarded read may appear on the new day.
            await("different day after delayed response") {
                check(selectedDay.get(activity) == today.minusDays(1) && target() == null)
                root.findViewWithTag<View>("card:d-1-c0")?.isLaidOut == true && action("後一天") != null
            }
            val previousReady = android.os.SystemClock.elapsedRealtime() - switchStarted
            test.runOnMainSync { check(action("後一天")!!.performClick()) }
            await("timeline") { selectedDay.get(activity) == today && target()?.isLaidOut == true && action("搜尋活動") != null }
            var origin = 0
            test.runOnMainSync {
                scroll().scrollTo(0, 350)
                origin = scroll().scrollY
                check(origin > 0 && action("搜尋活動")!!.performClick())
            }
            await("search") { root.findFocus() is EditText }
            test.runOnMainSync {
                val input = root.findFocus() as EditText
                input.setText("核對出貨")
                input.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
            }
            await("result") { target()?.isLaidOut == true && action("修改條件") != null }
            test.runOnMainSync { check(target().performClick()) }
            await("timeline focus") { target()?.isFocused == true && action("搜尋活動") != null }
            test.runOnMainSync { check(target().performClick()) }
            await("detail") { dialog()?.window?.decorView?.let { action("修改文字", it) } != null }
            test.runOnMainSync { check(action("修改文字", dialog()!!.window!!.decorView)!!.performClick()) }
            await("editor") { dialog()?.currentFocus is EditText }
            test.runOnMainSync {
                val editor = dialog() as AlertDialog
                val title = editor.currentFocus as EditText
                check(title.text.startsWith("核對出貨"))
                title.setText("")
                val save = editor.getButton(AlertDialog.BUTTON_POSITIVE)
                check(save.performClick() && title.error != null && editor.isShowing)
                title.setText(marker)
                check(save.performClick())
            }
            await("saved") { dialog() == null && target()?.contentDescription?.contains(marker) == true }
            SyncEngine.sync(context)
            check(JournalQueue(context).pendingJournalEdits(connection).isEmpty()) { "Edit awaiting acknowledgement" }
            test.runOnMainSync { check(action("返回")!!.performClick()) }
            await("updated search") { action("修改條件") != null && target() == null }
            test.runOnMainSync { check(action("返回")!!.performClick()) }
            await("return to saved card") {
                target()?.contentDescription?.contains(marker) == true && scroll().scrollY == origin && action("搜尋活動") != null
            }
            check(!settings.hasUsageGrant && !settings.hasContextGrant)
            return "Connected synthetic journal passed: slow prompt, previous day during delayed response, yesterday card with no stale target, return to today, timeline search, title match, open focused result, invalid empty title, corrected save, queue acknowledgement, match removed, two returns, original timeline Y $origin restored. Date changed in ${dateChanged}ms, previous card observed at ${previousReady}ms after switch. No capture grants.\n"
        } finally {
            test.runOnMainSync { credentials.set(activity, null) }
            if (store.load() == connection) store.clear()
        }
    }
}
