package tw.skyhong.pocketlog

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.SeekBar
import android.widget.TextView
import java.util.concurrent.FutureTask

/**
 * Keyboard/D-pad walk of the fixed replay task on the synthetic sandbox: real key events
 * (Tab, Enter, D-pad left, Back) through the instrumentation input path, logging the focused
 * view after each key. Not a TalkBack voice run.
 */
internal class KeyboardTraversalCheck(private val test: Instrumentation, private val replayLabel: String) {
    private fun <T> onMain(block: () -> T): T {
        val task = FutureTask(block)
        test.runOnMainSync(task)
        return task.get()
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }

    private fun views() = WindowInspector.getGlobalWindowViews().asSequence().flatMap(::descendants).filter { it.isShown }

    private fun <T : Any> waitFor(what: String, block: () -> T?): T {
        val until = SystemClock.uptimeMillis() + 15000
        do {
            onMain(block)?.let { return it }
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < until)
        error("Timed out waiting for $what")
    }

    private fun focused(): View? = onMain { views().firstOrNull { it.isFocused } }

    private fun describe(view: View?): String = onMain {
        when (view) {
            null -> "(no focus)"
            else -> listOfNotNull(view.javaClass.simpleName, view.contentDescription?.toString(),
                (view as? TextView)?.text?.toString()?.takeIf { it.isNotBlank() })
                .distinct().joinToString(" | ").take(90)
        }
    }

    private fun screenY(view: View): Int = onMain { IntArray(2).also(view::getLocationOnScreen)[1] }

    private val log = mutableListOf<String>()

    private fun key(code: Int, label: String): View? {
        test.sendKeyDownUpSync(code)
        test.waitForIdleSync()
        SystemClock.sleep(300)
        val now = focused()
        log += "$label -> ${describe(now)}"
        return now
    }

    fun run(): String {
        val ctx = test.targetContext
        check(ctx.packageName == "tw.skyhong.pocketlog.sandbox") { "Synthetic sandbox only" }
        var activity: Activity? = null
        try {
            activity = test.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val times = Regex("[0-9]{2}:[0-9]{2}").findAll(replayLabel).map { it.value }.toList()
            require(times.size == 2)
            fun target() = views().firstOrNull { view ->
                val label = view.contentDescription?.toString().orEmpty()
                val period = Regex("([0-9]{2}:[0-9]{2})–([0-9]{2}:[0-9]{2})").find(label)
                view.tag?.toString()?.startsWith("card:") == true && label.contains("播放時段回放") &&
                    period != null && period.groupValues[1] <= times.first() && period.groupValues[2] >= times.last()
            }
            waitFor("target period") { target() }
            log += "start -> ${describe(focused())}"
            var presses = 0
            while (!onMain { target()?.isFocused == true } && presses < 220) {
                key(KeyEvent.KEYCODE_TAB, "Tab ${++presses}")
            }
            val replay = checkNotNull(focused()) { "Tab never reached $replayLabel" }
            check(onMain { replay === target() }) { "Tab never reached $replayLabel" }
            val beforeY = screenY(replay)
            log += "target replay focused after $presses Tab presses at y=$beforeY"
            key(KeyEvent.KEYCODE_ENTER, "Enter (open replay)")
            val seek = waitFor("replay slider") { views().filterIsInstance<SeekBar>().firstOrNull { it.contentDescription == "回放進度" } }
            waitFor("all frames") { seek.max.takeIf { it >= 6_000 } }
            onMain { views().firstOrNull { it.contentDescription == "暫停" }?.performClick() }
            var guard = 0
            while (focused() !== seek && guard++ < 20) key(KeyEvent.KEYCODE_TAB, "Tab to slider")
            check(focused() === seek) { "Slider not reachable by keyboard" }
            onMain { seek.progress = seek.max }
            key(KeyEvent.KEYCODE_DPAD_LEFT, "D-pad left")
            val position = waitFor("last picture before end") {
                ReplayTimeline.clock(seek.progress.toLong()).takeIf { seek.progress in (seek.max - 1000) until seek.max }
            }
            log += "elapsed -> $position; spoken -> ${onMain { seek.stateDescription }}"
            val play = waitFor("play control") { views().firstOrNull { it.contentDescription == "播放" && it.isFocusable } }
            guard = 0
            while (focused() !== play && guard++ < 10) key(KeyEvent.KEYCODE_TAB, "Tab to 播放")
            key(KeyEvent.KEYCODE_ENTER, "Enter (播放)")
            waitFor("暫停") { views().firstOrNull { it.contentDescription == "暫停" } }
            key(KeyEvent.KEYCODE_ENTER, "Enter (暫停)")
            waitFor("播放 again") { views().firstOrNull { it.contentDescription == "播放" && it.isFocused } }
            log += "play/pause toggled from the keyboard"
            key(KeyEvent.KEYCODE_BACK, "Back (collapse replay)")
            val restored = waitFor("restored replay button") {
                target()?.takeIf { it.isFocused }
            }
            SystemClock.sleep(400)
            val afterY = screenY(restored)
            log += "collapsed; replay button focused=true y=$afterY (before $beforeY)"
            check(afterY == beforeY) { "Card moved after collapse: $beforeY -> $afterY" }
            check(!activity.isFinishing) { "Back left the app instead of collapsing" }
            log += "PASS keyboard replay task"
        } catch (error: Throwable) {
            throw IllegalStateException("${error.message}\n" + log.takeLast(40).joinToString("\n"))
        } finally {
            activity?.finish()
        }
        return log.joinToString("\n")
    }
}
