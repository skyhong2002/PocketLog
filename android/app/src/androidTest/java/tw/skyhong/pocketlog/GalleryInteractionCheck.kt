package tw.skyhong.pocketlog

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Matrix
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import android.widget.Button
import android.widget.GridView
import java.util.concurrent.FutureTask
import kotlin.math.abs

/** Exercises a real two-contact stream against a decoded frame through the day gallery. */
internal class GalleryInteractionCheck(private val test: Instrumentation) {
    private fun <T> onMain(block: () -> T): T {
        val task = FutureTask(block)
        test.runOnMainSync(task)
        return task.get()
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }

    private fun <T : Any> waitFor(block: () -> T?): T {
        val until = SystemClock.uptimeMillis() + 10000
        do {
            onMain(block)?.let { return it }
            SystemClock.sleep(75)
        } while (SystemClock.uptimeMillis() < until)
        error("Timed out waiting for gallery state")
    }

    private fun views() = WindowInspector.getGlobalWindowViews().asSequence().flatMap(::descendants).filter { it.isShown }
    private fun matrix(view: ScreenshotCanvas) = FloatArray(9).also { view.imageMatrix.getValues(it) }

    fun run(talkBack: Boolean, phone: Boolean): String {
        val ctx = test.targetContext
        check(ctx.packageName.endsWith(".sandbox.gallery"))
        val origin = android.net.Uri.parse(requireNotNull(CredentialStore(ctx).load()).endpoint)
        check(origin.scheme == "http" && origin.host == "127.0.0.1")
        val settings = RecordingSettings(ctx)
        val protected = settings.protectAppScreen
        settings.protectAppScreen = true
        var activity: Activity? = null
        try {
            activity = test.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val dayReplay = waitFor { views().filterIsInstance<Button>().firstOrNull { it.text == "全天回放" } }
            onMain { dayReplay.performClick() }
            val entry = waitFor {
                views().firstOrNull {
                    if (phone) it.contentDescription?.startsWith("瀏覽手機截圖，") == true
                    else it is Button && it.text == "伺服器截圖"
                }
            }
            onMain { entry.performClick() }
            val overview = waitFor { views().filterIsInstance<Button>().firstOrNull { it.text == "總覽" } }
            onMain { overview.performClick() }
            val grid = waitFor { views().filterIsInstance<GridView>().firstOrNull { it.childCount >= 3 } }
            if (talkBack) return verifyTalkBack(grid)
            onMain { grid.performItemClick(grid.getChildAt(1), 1, grid.adapter.getItemId(1)) }
            val view = waitFor { views().filterIsInstance<ScreenshotCanvas>().firstOrNull { it.drawable != null && it.width > 0 } }
            val initial = onMain { matrix(view) }
            val frame = onMain { view.drawable }
            val center = onMain {
                val pos = IntArray(2).also(view::getLocationOnScreen)
                floatArrayOf(pos[0] + view.width / 2f, pos[1] + view.height / 2f, view.width.toFloat())
            }
            pinch(center, .095f, .40f)
            val expanded = onMain { matrix(view) }
            val ratio = expanded[Matrix.MSCALE_X] / initial[Matrix.MSCALE_X]
            check(ratio > 1.5f && onMain { view.drawable === frame }) { "Two contacts failed to enlarge the same frame" }
            pinch(center, .42f, .025f)
            val contracted = onMain { matrix(view)[Matrix.MSCALE_X] }
            check(contracted < expanded[Matrix.MSCALE_X] * .8f) { "Two contacts failed to shrink the same frame" }
            if (contracted > initial[Matrix.MSCALE_X] * 1.02f) pinch(center, .42f, .025f)
            val fitted = onMain { matrix(view) }
            check(abs(fitted[Matrix.MSCALE_X] / initial[Matrix.MSCALE_X] - 1f) < .02f &&
                abs(fitted[Matrix.MTRANS_X] - initial[Matrix.MTRANS_X]) < 2f &&
                abs(fitted[Matrix.MTRANS_Y] - initial[Matrix.MTRANS_Y]) < 2f &&
                onMain { view.drawable === frame }) { "Pinch did not return to the original fit: relative scale ${fitted[0]/initial[0]}, offsets ${fitted[2]-initial[2]}, ${fitted[5]-initial[5]}" }
            return "Two contacts enlarged one decoded frame by %.2fx and returned it to fit.".format(java.util.Locale.ROOT, ratio)
        } finally {
            settings.protectAppScreen = protected
            activity?.let { active -> test.runOnMainSync { active.finish() } }
        }
    }

    private fun verifyTalkBack(grid: GridView): String {
        val service = test.targetContext.getSystemService(AccessibilityManager::class.java)
        fun bound() = service.isTouchExplorationEnabled && service
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN)
            .any { it.id.startsWith("com.google.android.marvin.talkback/") }
        check(bound()) { "TalkBack and touch exploration must be active on the test phone" }
        val automation = test.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun focused() = automation.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
        fun focus(view: View) = onMain {
            view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
        fun until(label: String, predicate: () -> Boolean) {
            val limit = SystemClock.uptimeMillis() + 5000
            do { if (predicate()) return; SystemClock.sleep(80) } while (SystemClock.uptimeMillis() < limit)
            error(label)
        }
        fun mark(label: String) = test.sendStatus(1, Bundle().apply { putString("stream", label + "\n") })
        val tiles = onMain { (0..1).map { grid.getChildAt(it) } }
        val labels = onMain { tiles.map { it.contentDescription.toString() } }
        focus(tiles[0])
        until("initial tile focus") { focused()?.contentDescription == labels[0] }
        val center = onMain {
            val pos = IntArray(2).also(grid::getLocationOnScreen)
            floatArrayOf(pos[0] + grid.width / 2f, pos[1] + grid.height / 2f, grid.width.toFloat())
        }
        // Standard injected taps skip Android’s touch-exploration filter. This CTS test API feeds TalkBack itself.
        val inject = UiAutomation::class.java.getMethod("injectInputEventToInputFilter", InputEvent::class.java)
        fun stroke(from: Float, to: Float, duration: Int) {
            val start = SystemClock.uptimeMillis()
            fun send(action: Int, offset: Float) {
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                    center[0] + center[2] * offset, center[1], 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try { inject.invoke(automation, event) } finally { event.recycle() }
            }
            send(MotionEvent.ACTION_DOWN, from)
            for (step in 1..6) {
                SystemClock.sleep((duration / 6).toLong())
                send(MotionEvent.ACTION_MOVE, from + (to - from) * step / 6)
            }
            send(MotionEvent.ACTION_UP, to)
        }
        fun right() = stroke(-.18f, .18f, 105)
        fun activate() {
            stroke(0f, 0f, 45); SystemClock.sleep(72); stroke(0f, 0f, 45)
        }
        right()
        until("TalkBack right swipe did not reach second tile") { focused()?.contentDescription == labels[1] }
        mark("Right swipe moved TalkBack focus to the adjacent thumbnail")
        activate()
        waitFor { views().filterIsInstance<ScreenshotCanvas>().firstOrNull { it.drawable != null } }
        until("Opening a tile did not focus its position") { focused()?.contentDescription?.contains("第 2 張") == true }
        mark("Double tap opened the selected image and focused its position")
        SystemClock.sleep(5500) // Allow the real speech engine to finish the entry announcement.
        fun button(label: String) = waitFor { views().filterIsInstance<Button>().firstOrNull { it.text == label } }
        fun activateButton(label: String) {
            focus(button(label))
            until("button not focused: "+ label) { focused()?.text == label }
            activate()
        }
        activateButton("放大")
        button("縮回")
        activateButton("縮回")
        button("放大")
        activateButton("上一張")
        waitFor { views().firstOrNull { it.contentDescription?.contains("第 3 張") == true } }
        activateButton("下一張")
        waitFor { views().firstOrNull { it.contentDescription?.contains("第 2 張") == true } }
        mark("TalkBack activated zoom, fit and both page controls")
        activateButton("下一張")
        waitFor { views().firstOrNull { it.contentDescription?.contains("第 1 張") == true } }
        activateButton("播放")
        button("暫停")
        activateButton("暫停")
        button("播放")
        mark("TalkBack activated chronological playback and pause")
        activateButton("總覽")
        until("Back did not restore the selected tile's TalkBack focus") { focused()?.contentDescription == labels[1] }
        check(bound())
        return "TalkBack was active throughout. Focus, filtered swipe, double tap, reader controls and focus return passed."
    }

    private fun pinch(center: FloatArray, start: Float, end: Float) {
        val down = SystemClock.uptimeMillis()
        val props = Array(2) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        fun send(action: Int, n: Int, span: Float) {
            val coords = Array(2) { i -> MotionEvent.PointerCoords().apply {
                x = center[0] + (if (i == 0) -1 else 1) * center[2] * span
                y = center[1]; pressure = 1f; size = .15f
            } }
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, n, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { test.sendPointerSync(event) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, 1, start)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, start)
        for (step in 1..24) {
            SystemClock.sleep(14)
            send(MotionEvent.ACTION_MOVE, 2, start + (end - start) * step / 24)
        }
        send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, end)
        send(MotionEvent.ACTION_UP, 1, end)
        test.waitForIdleSync()
    }
}
