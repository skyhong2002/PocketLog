package tw.skyhong.pocketlog

import android.app.Activity
import android.app.Instrumentation
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Emulated narrow period, using the production player with a gated second index. */
internal class ReplayContinuationCheck(private val test: Instrumentation, private val activity: Activity) {
    private fun <T> main(block: () -> T): T {
        val task = FutureTask(block)
        test.runOnMainSync(task)
        return task.get()
    }

    private fun waitFor(label: String, ready: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 5000
        do {
            if (main(ready)) return
            SystemClock.sleep(30)
        } while (SystemClock.uptimeMillis() < until)
        error(label)
    }

    private fun views(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) yieldAll(views(root.getChildAt(i)))
    }

    @Suppress("DEPRECATION") // Scoped to this disposable test process. No system settings change.
    fun run() {
        val resources = activity.resources
        val original = Configuration(resources.configuration)
        try {
            main { resources.updateConfiguration(Configuration(original).apply { fontScale = 2f }, null) }
            checkIndex(append = true, paused = false)
            checkIndex(append = false, paused = false)
            checkIndex(append = true, paused = true)
        } finally {
            main { resources.updateConfiguration(original, null) }
        }
    }

    private fun checkIndex(append: Boolean, paused: Boolean) {
        val gate = CountDownLatch(1)
        fun frame(at: Long) = ReplayFrame(at.toString(), at, "09:41", "Synthetic") {
            Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
        }
        val local = frame(20_000)
        val host = main {
            check(activity.resources.configuration.fontScale == 2f)
            LinearLayout(activity).also {
                activity.addContentView(it, ViewGroup.LayoutParams(Ui(activity).dp(260), -2))
            }
        }
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, partial ->
                partial(listOf(local))
                check(gate.await(8, TimeUnit.SECONDS))
                if (append) listOf(local, frame(30_000)) else listOf(frame(10_000), local)
            }, "無回放", startPlaying = true, remove = {}).also { it.showIn(host) {} }
        }
        try {
            val seek = main { views(host).filterIsInstance<SeekBar>().single() }
            waitFor("Initial movie did not play") { player.isPlaying() && seek.progress > 0 }
            if (paused) main { views(host).single { it.contentDescription == "暫停" }.performClick() }
            else waitFor("Local end was not reached") { !player.isPlaying() && seek.progress == 1000 }
            val position = main {
                val controls = views(host).single { it.tag == ReplayPlayer.CONTROLS_TAG }
                val buttons = views(controls).filter { it.isClickable }.toList()
                check(buttons.size == 5)
                for (button in buttons) {
                    val bounds = android.graphics.Rect()
                    button.getDrawingRect(bounds)
                    host.offsetDescendantRectToMyCoords(button, bounds)
                    check(button.width >= Ui(activity).dp(48) && bounds.left >= 0 && bounds.right <= host.width) {
                        "Clipped replay control at 200%"
                    }
                }
                seek.progress
            }
            gate.countDown()
            waitFor("Index extension missing") { seek.max == 2000 }
            main {
                when {
                    paused -> check(!player.isPlaying() && seek.progress == position)
                    append -> check(player.isPlaying() && seek.progress >= 1000)
                    else -> check(!player.isPlaying() && seek.progress == 2000)
                }
            }
        } finally {
            gate.countDown()
            main {
                player.dismiss()
                (host.parent as ViewGroup).removeView(host)
            }
        }
    }
}
