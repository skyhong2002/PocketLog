package tw.skyhong.pocketlog

import android.app.Activity
import android.app.Instrumentation
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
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
        return try { task.get() } catch (failure: java.util.concurrent.ExecutionException) {
            val where = failure.cause?.stackTrace?.firstOrNull { it.fileName == "ReplayContinuationCheck.kt" }
            throw IllegalStateException("Replay fixture line ${where?.lineNumber}", failure.cause)
        }
    }

    private fun waitFor(label: String, detail: () -> String = { "" }, ready: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 5000
        do {
            if (main(ready)) return
            SystemClock.sleep(30)
        } while (SystemClock.uptimeMillis() < until)
        error(main {
            val root = activity.window.decorView
            val canvases = views(root).filterIsInstance<ScreenshotCanvas>().map {
                "${it.isAttachedToWindow}/${it.width}x${it.height}/${it.drawable != null}"
            }.toList()
            val interactive = activity.getSystemService(android.os.PowerManager::class.java).isInteractive
            val locked = activity.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
            "$label (window=${root.isShown}, focus=${activity.hasWindowFocus()}, interactive=$interactive, " +
                "locked=$locked, stopped=$stopped, finishing=${activity.isFinishing}, canvases=$canvases)${detail()}"
        })
    }

    private fun views(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) yieldAll(views(root.getChildAt(i)))
    }

    // Losing focus to the player's own dialog is normal. A stopped activity
    // is a different failure, even if the expected bitmap remains attached.
    private var stopped = false
    private val lifecycle = object : android.app.Application.ActivityLifecycleCallbacks {
        override fun onActivityStopped(activity: Activity) { stopped = true }
        override fun onActivityStarted(activity: Activity) { stopped = false }
        override fun onActivityCreated(activity: Activity, state: android.os.Bundle?) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, state: android.os.Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    @Suppress("DEPRECATION") // Scoped to this disposable test process. No system settings change.
    fun run() {
        val resources = activity.resources
        val original = Configuration(resources.configuration)
        main { activity.registerActivityLifecycleCallbacks(lifecycle) }
        try {
            checkChaptersAndPoster()
            checkTailResume()
            checkTailResume(end = true)
            checkTailResume(slow = true)
            checkTailResume(slow = true, broken = 1)
            checkTailResume(slow = true, broken = 5)
            checkTailResume(slow = true, brokenAfter = true)
            checkSimultaneousResume()
            checkRegroupedResume()
            checkMiddleBookmark(seekAway = false)
            checkMiddleBookmark(seekAway = true)
            checkMiddleBookmark(seekAway = false, offlineRotation = true)
            checkQueuedRevalidation()
            checkExpiryAndRetry()
            checkMixedStart(quick = false)
            checkMixedStart(quick = true)
            checkSlowPhoneOpening(nextOnPhone = false)
            checkSlowPhoneOpening(nextOnPhone = true)
            checkSlowPhoneOpening(nextOnPhone = true, recoverFirst = true)
            checkSlowPhoneOpening(nextOnPhone = true, full = true, beforePreview = true)
            checkSlowPhoneOpening(nextOnPhone = true, full = true)
            checkSlowPhoneOpening(nextOnPhone = true, full = true, recoverFirst = true)
            checkSlowPhoneOpening(nextOnPhone = true, full = true, seekBack = true)
            checkPhoneReadLimit(readers = 1)
            checkPhoneReadLimit(readers = 2)
            checkOpeningPastBrokenPictures()
            checkOpeningPastBrokenPictures(count = 14)
            checkOpeningPastBrokenPictures(count = 25, readable = 11)
            checkOpeningPastBrokenPictures(count = 40, readable = 23)
            for (full in listOf(false, true)) {
                checkOpeningPastBrokenPictures(count = 64, readable = 48, full = full)
                checkOpeningPastBrokenPictures(count = 200, readable = 190, manual = true, full = full)
            }
            checkCancelledPartSearch()
            checkMixedStart(quick = false, lostLocal = true)
            checkMixedStart(quick = false, full = true)
            checkLargePicturePlayback()
            checkMixedResolutionZoom()
            checkProgressivePlayback()
            checkScopedReplacement()
            checkServerWait(cancel = false)
            checkServerWait(cancel = true)
            checkInterruptedOpening()
            checkSuccessfulReturn()
            checkTiedUploadReturn(saveCopy = true)
            checkTiedUploadReturn(saveCopy = false)
            checkInterruptedReturn(fullScreen = false)
            checkInterruptedReturn(fullScreen = true)
            checkValidationHandoff(verified = false)
            checkValidationHandoff(verified = true)
            checkValidationHandoff(verified = false, automatic = true)
            checkValidationHandoff(verified = false, automatic = true, background = true)
            checkValidationHandoff(verified = false, automatic = true, interrupted = true)
            checkOfflineTail()
            checkStalledConnection(false)
            checkStalledConnection(true)
            checkStalledConnection(false, paused = true)
            checkStalledConnection(false, slowPhone = true)
            checkStalledConnection(false, paused = true, slowPhone = true)
            checkStalledConnection(false, slowPhone = true, allLocal = true)
            checkStalledConnection(false, paused = true, slowPhone = true, allLocal = true)
            main { resources.updateConfiguration(Configuration(original).apply { fontScale = 2f }, null) }
            checkIndex(append = true, paused = false)
            checkIndex(append = false, paused = false)
            checkIndex(append = true, paused = true)
            checkIndex(append = true, paused = false, cancelWait = true)
            checkIndex(append = true, paused = false, bookmark = true)
            checkIndex(append = true, paused = false, bookmark = true, failOnce = true)
            checkIndex(append = true, paused = false, slow = true)
            checkIndex(append = true, paused = false, slow = true, chapters = true)
        } catch (failure: IllegalStateException) {
            // Assertions on the instrumentation thread bypass main()'s diagnostics.
            if (failure.message != "Check failed.") throw failure
            val where = failure.stackTrace.firstOrNull { it.fileName == "ReplayContinuationCheck.kt" }
            throw IllegalStateException("Replay fixture ${where?.methodName} line ${where?.lineNumber}", failure)
        } finally {
            main {
                activity.unregisterActivityLifecycleCallbacks(lifecycle)
                resources.updateConfiguration(original, null)
            }
        }
    }

    private fun checkChaptersAndPoster() {
        val host = main { LinearLayout(activity).also {
            it.orientation = LinearLayout.VERTICAL
            activity.addContentView(it, ViewGroup.LayoutParams(-1, -2))
        } }
        val entry = main {
            ReplayEntryView(activity, Ui(activity), 0L) {}.also {
                host.addView(it)
                val until = System.currentTimeMillis() + 600
                it.poster(Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888), until)
                it.summary(1000)
                it.expireSummaryAt(until) { it.unavailable("預覽畫面已到期") }
                check(views(it).filterIsInstance<android.widget.ImageView>().first().drawable != null)
            }
        }
        val frames = List(91) { i ->
            val time = "09:%02d:%02d".format(java.util.Locale.ROOT, i / 2, (i % 2) * 30)
            ReplayFrame("chapter-$i", i * 30_000L, time, "Synthetic") {
                Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
            }
        }
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ -> frames }, "無回放").also { it.showIn(host) {} }
        }
        try {
            waitFor("Chapter menu missing") { views(host).any { it.isShown && it.contentDescription == "跳至時段" } }
            GalleryInteractionCheck(test).selectMenu("跳至時段", "09:22:30–09:45:00")
            waitFor("Wrong capture after chapter jump") { !player.isPlaying() && player.currentAt() == 1_350_000L }
            waitFor("Expired poster still visible") {
                views(entry).filterIsInstance<android.widget.ImageView>().first().drawable == null &&
                    entry.contentDescription.contains("重新檢查回放")
            }
        } finally {
            main {
                player.dismiss()
                (host.parent as ViewGroup).removeView(host)
            }
        }
    }

    private fun checkMiddleBookmark(seekAway: Boolean, offlineRotation: Boolean = false) {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val gate = CountDownLatch(1)
        val key = RecordingRules.digest("middle-bookmark-$seekAway")
        val all = List(3) { i ->
            ReplayFrame("middle-$i", i * 600_000L, "09:${i}0:00", "Synthetic", onPhone = i != 1) {
                Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
            }
        }
        val seed = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ -> all }, "無回放",
                initialKey = "middle-1", memoryKey = key).also { it.showIn(host) {} }
        }
        waitFor("Middle bookmark not ready") { seed.currentAt() == all[1].at }
        main { seed.dismiss() }
        var fail = offlineRotation
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, partial ->
                partial(listOf(all.first(), all.last()))
                check(gate.await(5, TimeUnit.SECONDS))
                if (fail) { fail = false; throw ReplayOffline() }
                all
            }, "無回放", memoryKey = key).also {
                if (offlineRotation) it.reopen(ReplayPlayer.Reopen(key, true, ScreenshotCanvas.Viewport(2.5f, .5f, .5f), false))
                it.showIn(host) {}
            }
        }
        try {
            waitFor("Later phone picture not visible") {
                player.currentAt() == all[2].at && views(host).filterIsInstance<ScreenshotCanvas>().single().drawable != null
            }
            fun checkGap(count: Int, minutes: Int) {
                val seek = views(host).filterIsInstance<SeekBar>().single()
                val summary = seek.createAccessibilityNodeInfo().stateDescription.toString()
                check(summary.contains("$count 處沒有記錄，最長約 $minutes 分")) { "Gap summary missing at ${seek.max}" }
                check(seek.width > 0 && seek.height > 0)
                // Check the actual triangle under the rail, away from the thumb.
                val image = Bitmap.createBitmap(seek.width, seek.height, Bitmap.Config.ARGB_8888)
                try {
                    seek.draw(android.graphics.Canvas(image))
                    val x = seek.paddingLeft + (seek.width - seek.paddingLeft - seek.paddingRight) / (count + 1)
                    check(image.getPixel(x, seek.height - Ui(activity).dp(5)) ushr 24 != 0)
                } finally { image.recycle() }
            }
            if (!offlineRotation) main { checkGap(1, 20) }
            if (seekAway) main { check(views(host).single { it.contentDescription == "回放倒退 1 秒" }.performClick()) }
            gate.countDown()
            if (offlineRotation) {
                fun window() = android.view.inspector.WindowInspector.getGlobalWindowViews().firstOrNull { root ->
                    views(root).any { it.contentDescription == "結束全螢幕" }
                }
                waitFor("Disconnected rotation lost zoom or full screen") {
                    window()?.let { root ->
                        val picture = views(root).filterIsInstance<ScreenshotCanvas>().single()
                        picture.enlarged && picture.contentDescription.contains(all.last().time) &&
                            views(root).any { it.contentDescription == "播放" }
                    } == true
                }
                // Inspecting a substitute on the phone must not select it
                // in place of the original, still-unavailable bookmark.
                main { check(views(checkNotNull(window())).single { it.contentDescription == "查看畫面資訊" }.performClick()) }
                test.waitForIdleSync()
                main {
                    val dialog = android.view.inspector.WindowInspector.getGlobalWindowViews().single {
                        it.findViewById<View>(android.R.id.button2)?.isShown == true
                    }
                    check(dialog.findViewById<View>(android.R.id.button1).performClick())
                }
                test.waitForIdleSync()
                main { check(views(checkNotNull(window())).single { it.contentDescription == "結束全螢幕" }.performClick()) }
                waitFor("Reopened player lost retry") { window() == null }
                main { check(views(host).single { it.isShown && it.contentDescription == "重試載入其他回放畫面" }.performClick()) }
            }
            val expected = all[if (seekAway) 0 else 1]
            waitFor("Late index did not respect bookmark or manual seek") {
                views(host).filterIsInstance<SeekBar>().single().max == 3000 && player.currentAt() == expected.at &&
                    !player.isPlaying() && views(host).filterIsInstance<ScreenshotCanvas>().single().contentDescription.contains(expected.time)
            }
            main {
                checkGap(2, 10)
                check(views(host).filterIsInstance<android.widget.TextView>().any { it.isShown && it.text == "2 處沒有記錄" })
            }
        } finally {
            gate.countDown()
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkRegroupedResume() {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val at = System.currentTimeMillis() - 1000
        val day = ReplayPeriodDay("destination", at - 60_000)
        val frames = listOf("one", "two").map { id ->
            ReplayFrame("s:$id", at, "09:00", "Synthetic", moment = ReplayMoment(at, "Synthetic", null, id)) {
                Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
            }
        }
        fun open(offset: Long, initial: Long? = null) = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ -> frames }, "無回放",
                initialPosition = initial, initialSpeed = ReplaySpeed.READING,
                memoryKey = RecordingRules.digest("period-$offset"), rangeStart = at - offset,
                bookmarkWindow = (at - offset)..at, periodDay = day).also { it.showIn(host) {} }
        }
        fun expect(position: Int) = waitFor("Regrouped period did not show $position") {
            views(host).filterIsInstance<SeekBar>().single().progress == position &&
                views(host).filterIsInstance<ScreenshotCanvas>().single().contentDescription.contains("09:00")
        }
        var player = open(0, 2700L)
        try {
            expect(2700)
            main { player.dismiss() }
            player = open(1000)
            expect(2700)
            main {
                player.dismiss()
                val state = android.os.Bundle()
                ReplayPlayer.saveNavigation(state)
                ReplayPlayer.clearNavigation()
                ReplayPlayer.restoreNavigation(state)
                check(day.target(at, at + 1) == null)
            }
            player = open(2000)
            expect(0)
        } finally {
            main { player.dismiss(); ReplayPeriodDay.clear(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkSimultaneousResume() {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val key = RecordingRules.digest("same-millisecond")
        val at = System.currentTimeMillis() - 1000
        val moments = listOf("one", "two").map { id -> ReplayMoment(at, "Synthetic", null, id) }
        val frames = moments.map { moment ->
            ReplayFrame("s:${moment.serverId}", at, "09:00", "Synthetic", moment = moment) {
                Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
            }
        }
        val gate = CountDownLatch(1)
        val seed = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ -> frames }, "無回放",
                initialPosition = 2700L, initialSpeed = ReplaySpeed.READING, memoryKey = key, rangeStart = at).also { it.showIn(host) {} }
        }
        waitFor("Second tied picture not selected") { views(host).filterIsInstance<SeekBar>().single().progress == 2700 }
        val player = main {
            seed.dismiss()
            val state = android.os.Bundle()
            ReplayPlayer.saveNavigation(state)
            ReplayPlayer.clearNavigation()
            check(state.getBundle("replay_ties")?.getString(key) == RecordingRules.digest("two"))
            ReplayPlayer.restoreNavigation(state)
            check(ReplayPlayer.rememberedIndex(key, at, moments) == 1)
            check(ReplayPlayer.rememberedIndex(key, at, moments.reversed()) == 0)
            check(ReplayPlayer.rememberedIndex(key, at, moments.take(1)) == 0)
            ReplayPlayer(activity, "合成資料", { true }, { _, partial ->
                partial(frames.take(1))
                check(gate.await(5, TimeUnit.SECONDS))
                frames
            }, "無回放", memoryKey = key, rangeStart = at).also { it.showIn(host) {} }
        }
        try {
            waitFor("Tied provisional frame missing") { views(host).filterIsInstance<SeekBar>().single().max == 1000 }
            gate.countDown()
            waitFor("Tied bookmark lost on late index") {
                val seek = views(host).filterIsInstance<SeekBar>().single()
                seek.max == 1625 && seek.progress == 1219
            }
        } finally {
            gate.countDown()
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkTailResume(slow: Boolean = false, broken: Int = 0, end: Boolean = false, brokenAfter: Boolean = false) {
        val lastRead = CountDownLatch(if (slow) 1 else 0)
        val prior = Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
        val last = Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val firstRead = CountDownLatch(1)
        val key = RecordingRules.digest("synthetic-tail")
        val from = 1_800_000_000_000L
        val frames = List(if (brokenAfter) 25 else 24) { i ->
            ReplayFrame("tail-$i", from + i * 50_000, "09:00", if (i == 23) "Target" else "Preview", onPhone = slow) {
                if (i == 0) check(firstRead.await(8, TimeUnit.SECONDS))
                when (i) {
                    22 - broken -> prior
                    in 23 - broken..22 -> null
                    in 2 until 22 - broken -> error("Unnecessary earlier read")
                    23 -> { check(lastRead.await(8, TimeUnit.SECONDS)); last }
                    24 -> null
                    else -> Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
                }
            }
        }
        fun open() = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ -> frames }, "無回放",
                memoryKey = key, rangeStart = from).also { it.showIn(host) {} }
        }
        var player = open()
        try {
            waitFor("Initial frame missing") { player.currentAt() == from }
            main {
                val seek = views(host).filterIsInstance<SeekBar>().single()
                check(seek.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                    android.os.Bundle().apply {
                        putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, if (end) 24_000f else 23_700f)
                    }))
                check(player.currentAt() == frames[23].at)
                firstRead.countDown()
                player.dismiss()
                if (slow) check(player.phoneResult() == null) { "Closing before any picture cleared a previous failure" }
                val cue = checkNotNull(ReplayPlayer.cardResume(from, from + 1_200_000, 0) { key })
                check(cue.at == frames[23].at && cue.playedPercent == null)
                val state = android.os.Bundle()
                ReplayPlayer.saveNavigation(state)
                check(state.getBundle("replay_offsets")?.getLong(key) == 1_150_000L)
                ReplayPlayer.clearNavigation()
                check(ReplayPlayer.rememberedAt(key, from) == null)
                ReplayPlayer.restoreNavigation(state)
            }
            player = open()
            val expected = if (end) 23_000 else 23_700
            waitFor("Last picture fraction not restored") {
                player.currentAt() == frames[23].at && views(host).filterIsInstance<SeekBar>().single().progress == expected
            }
            if (slow) {
                fun visible() = (views(host).filterIsInstance<ScreenshotCanvas>().single().drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                fun ready() = views(host).filterIsInstance<android.widget.TextView>().any {
                    it.accessibilityLiveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE && it.text.startsWith("回放已就緒")
                }
                fun previewLabel() = views(host).filterIsInstance<android.widget.TextView>().any { it.isShown && it.text == "預覽" }
                waitFor("No offline preview before the blocked tail") { visible() === prior }
                SystemClock.sleep(1_300)
                check(main {
                    check(host.isAttachedToWindow && host.childCount > 0) {
                        "Tail host lost (attached=${host.isAttachedToWindow}, destroyed=${activity.isDestroyed}, changing=${activity.isChangingConfigurations})"
                    }
                    val seek = views(host).filterIsInstance<SeekBar>().single()
                    check(views(host).filterIsInstance<android.widget.ProgressBar>().none { it.isIndeterminate && it.isShown }) {
                        "Loading spinner obscured the decoded preview"
                    }
                    previewLabel() && seek.createAccessibilityNodeInfo().stateDescription.toString()
                        .contains("目標 09:00，Target，目前預覽 09:00，Preview")
                })
                check(main { !ready() && player.currentAt() == frames[23].at &&
                    views(host).filterIsInstance<SeekBar>().single().progress == 23_700 })
                main { check(views(host).single { it.contentDescription == "全螢幕" }.performClick()) }
                fun window() = android.view.inspector.WindowInspector.getGlobalWindowViews().firstOrNull { root ->
                    views(root).any { it.contentDescription == "結束全螢幕" }
                }
                waitFor("Full screen moved the held tail or lost its preview") {
                    val full = window() ?: return@waitFor false
                    val canvas = views(full).filterIsInstance<ScreenshotCanvas>().singleOrNull()
                    (canvas?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === prior &&
                        views(full).filterIsInstance<SeekBar>().single().progress == 23_700
                }
                main { check(views(checkNotNull(window())).single { it.contentDescription == "結束全螢幕" }.performClick()) }
                check(main { visible() === prior && !ready() && previewLabel() &&
                    views(host).filterIsInstance<SeekBar>().single().progress == 23_700 })
                main {
                    player.pauseForDetails()
                    check(player.phoneResult() == null)
                    check(checkNotNull(ReplayPlayer.cardResume(from, from + 1_200_000, 0) { key }).playedPercent == null)
                }
                lastRead.countDown()
                waitFor("Readiness did not follow the restored picture") { visible() === last && ready() && !previewLabel() }
                main {
                    player.pauseForDetails()
                    check(player.phoneResult() == ReplayPlayer.PhoneResult.CONTINUOUS)
                    val percent = if (brokenAfter) 94 else 98
                    check(ReplayPlayer.cardResume(from, from + 1_200_000, 0) { key }?.playedPercent == percent)
                }
            }
            if (brokenAfter) return // The last file is deliberately unreadable.
            main { views(host).single { it.contentDescription == "播放" }.performClick() }
            waitFor("Natural end missing") { views(host).any { it.contentDescription == "重新播放" } }
            main { player.dismiss() }
            check(ReplayPlayer.rememberedAt(key, from) == null)
        } finally {
            lastRead.countDown()
            firstRead.countDown()
            main {
                player.dismiss()
                (host.parent as ViewGroup).removeView(host)
            }
        }
    }

    private fun checkQueuedRevalidation() {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ ->
                listOf(ReplayFrame("pending", 1L, "09:00", "Synthetic", onPhone = true,
                    recheckAt = System.currentTimeMillis() + 800) {
                    reads.incrementAndGet()
                    Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
                })
            }, "無回放").also { it.showIn(host) {} }
        }
        try {
            waitFor("Pending source not rechecked at archive expiry") {
                reads.get() == 2 && player.currentAt() == 1L && views(host).filterIsInstance<ScreenshotCanvas>().single().drawable != null
            }
        } finally {
            main {
                player.dismiss()
                (host.parent as ViewGroup).removeView(host)
            }
        }
    }

    private fun checkExpiryAndRetry() {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        var attempt = 0
        fun frame(index: Long, expires: Long) = ReplayFrame("expiry-$index", index, "09:00", "Synthetic", expiresAt = expires) {
            Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
        }
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ ->
                val now = System.currentTimeMillis()
                if (++attempt == 1) listOf(frame(1, now + 1000), frame(2, now + 2000))
                else listOf(frame(3, now + 10000))
            }, "無回放").also { it.showIn(host) {} }
        }
        try {
            val canvas = main { views(host).filterIsInstance<ScreenshotCanvas>().single() }
            waitFor("First picture missing") { player.currentAt() == 1L && canvas.drawable != null }
            waitFor("Paused picture did not expire") { player.currentAt() == 2L && canvas.drawable != null }
            waitFor("Last picture did not expire") { player.currentAt() == null && canvas.drawable == null }
            main {
                val retry = views(host).filterIsInstance<android.widget.Button>().single { it.text == "重試" }
                check(retry.isShown) {
                    "Expiry retry visibility=${retry.visibility}, attached=${retry.isAttachedToWindow}, " +
                        "window=${host.windowVisibility}, focus=${activity.hasWindowFocus()}, stopped=$stopped"
                }
                check(retry.performClick())
            }
            waitFor("Empty player did not reload") { player.currentAt() == 3L && canvas.drawable != null }
        } finally {
            main {
                player.dismiss()
                (host.parent as ViewGroup).removeView(host)
            }
        }
    }

    private fun checkLargePicturePlayback() {
        val original = Bitmap.createBitmap(1440, 3200, Bitmap.Config.ARGB_8888)
        val encoded = try {
            original.eraseColor(android.graphics.Color.WHITE)
            listOf(Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.WEBP_LOSSLESS).map { codec ->
                java.io.ByteArrayOutputStream().also { check(original.compress(codec, 88, it)) }.toByteArray()
            }
        } finally { original.recycle() }
        val reads = java.util.concurrent.atomic.AtomicIntegerArray(12)
        val frames = List(reads.length()) { i ->
            ReplayFrame("large-$i", i * 50_000L, "09:%02d:00".format(i), "Synthetic", onPhone = true) { edge ->
                reads.incrementAndGet(i)
                if (i % 4 == 0) Bitmap.createBitmap(160, 320, Bitmap.Config.ARGB_8888)
                else ContextImage.decodeReplay(encoded[i % 2], 0, if (i % 2 == 0) "jpeg" else "webp", edge)
            }
        }
        val cache = ReplayCache()
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val baseline = android.os.Debug.getPss()
        var peak = baseline
        var maxCache = 0
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ -> frames }, "無回放",
                initialSpeed = ReplaySpeed.QUADRUPLE, startPlaying = true, cache = cache).also { it.showIn(host) {} }
        }
        try {
            val until = SystemClock.uptimeMillis() + 10_000
            do {
                val finished = main {
                    maxCache = maxOf(maxCache, cache.size())
                    val bar = views(host).filterIsInstance<SeekBar>().single()
                    bar.max == 12_000 && bar.progress == bar.max && !player.isPlaying()
                }
                peak = maxOf(peak, android.os.Debug.getPss())
                if (finished) break
                check(SystemClock.uptimeMillis() < until) { "4× playback stalled, reads=$reads" }
                SystemClock.sleep(50)
            } while (true)
            main {
                val canvas = views(host).filterIsInstance<ScreenshotCanvas>().single()
                check(views(host).single { it.contentDescription == "放大畫面" }.performClick())
                check(canvas.enlarged && canvas.drawable != null)
            }
            check(maxCache in 1..cache.maxSize())
            test.sendStatus(1, android.os.Bundle().apply {
                putString("stream", "4× mixed pictures, reads=$reads, sampled cache $maxCache/${cache.maxSize()} bytes, PSS $baseline to $peak KiB\n")
            })
            check(frames.indices.all { reads[it] <= 1 }) { "Repeated decode during forward playback: $reads" }
        } finally {
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
            check(cache.size() == 0)
        }
    }

    private fun checkMixedResolutionZoom() {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val images = listOf(160 to 320, 80 to 160, 320 to 160, 160 to 320).map { (w, h) ->
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        }
        val frames = images.mapIndexed { i, bitmap ->
            ReplayFrame("resolution-$i", i * 10_000L, "09:00:0$i", "Synthetic", onPhone = true) { bitmap }
        }
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ -> frames }, "無回放",
                initialSpeed = ReplaySpeed.NORMAL).also { it.showIn(host) {} }
        }
        try {
            val canvas = main { views(host).filterIsInstance<ScreenshotCanvas>().single() }
            fun visible(i: Int) = (canvas.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === images[i]
            waitFor("First portrait missing") { visible(0) && canvas.height > 0 }
            val initial = main {
                val back = views(host).single { it.contentDescription == "回放倒退 1 秒" }
                val ahead = views(host).single { it.contentDescription == "回放快轉 1 秒" }
                check(!back.isEnabled && back.stateDescription == null && ahead.isEnabled)
                check(ahead.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_J)))
                check(views(host).filterIsInstance<android.widget.TextView>().none { it.isShown && it.text.startsWith("目標 ") })
                check(views(host).single { it.contentDescription == "播放" }.performClick())
                check(views(host).single { it.contentDescription == "放大畫面" }.performClick())
                check(player.isPlaying() && canvas.enlarged)
                check(canvas.performAccessibilityAction(android.R.id.accessibilityActionScrollDown, null))
                checkNotNull(canvas.viewport()).also { check(it.y > 0.5f) }
            }
            waitFor("Smaller portrait missing") { visible(1) }
            main {
                check(views(host).single { it.contentDescription == "回放倒退 1 秒" }.isEnabled)
                val next = checkNotNull(canvas.viewport())
                check(next.scale == initial.scale && kotlin.math.abs(next.y - initial.y) < 0.001f)
                check(canvas.performClick() && !player.isPlaying() && canvas.enlarged)
                check(canvas.performClick() && player.isPlaying() && canvas.enlarged)
            }
            waitFor("Landscape missing") { visible(2) }
            main {
                val wide = checkNotNull(canvas.viewport())
                check(wide.scale == 2.5f && wide.y in 0.5f..(initial.y + 0.001f))
                check(canvas.stateDescription == "放大至 250%")
            }
            waitFor("Returning portrait missing") { visible(3) }
            main {
                val again = checkNotNull(canvas.viewport())
                check(kotlin.math.abs(again.y - initial.y) < .001f) { "Lost reading position: $initial to $again" }
                check(views(host).single { it.contentDescription == "縮回全圖" }.performClick())
                check(!canvas.enlarged && canvas.stateDescription == null)
            }
        } finally {
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkProgressivePlayback() {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val next = CountDownLatch(1)
        val scan = CountDownLatch(1)
        val server = CountDownLatch(1)
        val frames = List(121) { i ->
            ReplayFrame("partial-$i", i * 10_000L, "09:00", "Synthetic", onPhone = true) {
                Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
            }
        }
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { poster, partial ->
                poster(frames.first())
                partial(frames.take(1))
                check(next.await(6, TimeUnit.SECONDS))
                partial(frames.take(2))
                check(scan.await(6, TimeUnit.SECONDS))
                partial(frames.take(5))
                partial(frames.take(13))
                partial(frames.take(52))
                partial(frames)
                check(server.await(6, TimeUnit.SECONDS))
                frames
            }, "無回放", startPlaying = true).also { it.showIn(host) {} }
        }
        try {
            val seek = main { views(host).filterIsInstance<SeekBar>().single() }
            val canvas = main { views(host).filterIsInstance<ScreenshotCanvas>().single() }
            waitFor("First picture did not enable playback") {
                seek.max == 1000 && seek.isEnabled && player.isPlaying() && canvas.drawable != null &&
                    views(host).any { it.contentDescription == "暫停" && it.isEnabled }
            }
            val first = main {
                check(views(host).filterIsInstance<android.widget.TextView>().any { it.text == "目前可播" })
                check(seek.createAccessibilityNodeInfo().stateDescription.toString().contains("目前可播"))
                (canvas.drawable as android.graphics.drawable.BitmapDrawable).bitmap
            }
            next.countDown()
            waitFor("Playback waited for the full scan") {
                (canvas.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let { it !== first } == true
            }
            val at = main {
                check(views(host).single { it.contentDescription == "暫停" }.performClick())
                player.currentAt()
            }
            scan.countDown()
            waitFor("Later phone batches stalled on server") { seek.max == 32_000 }
            main {
                check(!player.isPlaying() && player.currentAt() == at)
                fun step(code: Int) {
                    check(seek.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)))
                    check(seek.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)))
                }
                check(views(host).single { it.contentDescription == "播放" }.performClick())
                for (i in 2..8) {
                    step(KeyEvent.KEYCODE_DPAD_RIGHT)
                    check(!player.isPlaying() && player.currentAt() == frames[i].at)
                }
                step(KeyEvent.KEYCODE_DPAD_LEFT)
                check(player.currentAt() == frames[7].at && seek.progress == 3500)
                check(views(host).single { it.contentDescription == "下一張" }.performClick())
                check(!player.isPlaying() && player.currentAt() == frames[8].at)
                check(views(host).single { it.contentDescription == "上一張" }.performClick())
                check(player.currentAt() == frames[7].at && seek.progress == 3500)
                fun end() {
                    check(seek.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                        android.os.Bundle().apply { putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, seek.max.toFloat()) }))
                    check(player.currentAt() == frames.last().at && seek.progress == seek.max)
                }
                end()
                step(KeyEvent.KEYCODE_DPAD_LEFT)
                check(player.currentAt() == frames[119].at && seek.progress == 31_500)
                end()
                check(views(host).single { it.contentDescription == "上一張" }.performClick())
                check(player.currentAt() == frames[119].at && seek.progress == 31_500)
            }
            server.countDown()
            waitFor("Completed playback range still marked provisional") {
                views(host).filterIsInstance<android.widget.TextView>().any { it.text.matches(CONDENSED) } &&
                    !seek.createAccessibilityNodeInfo().stateDescription.toString().contains("目前可播")
            }
        } finally {
            next.countDown()
            scan.countDown()
            server.countDown()
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkServerWait(cancel: Boolean) {
        val host = main { LinearLayout(activity).also {
            activity.addContentView(it, ViewGroup.LayoutParams(Ui(activity).dp(260), -2))
        } }
        val reply = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        var closed = false
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, partial ->
                partial(emptyList())
                try {
                    check(reply.await(6, TimeUnit.SECONDS))
                    listOf(ReplayFrame("server", 10_000L, "09:41", "Synthetic") {
                        reads.incrementAndGet()
                        Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
                    })
                } finally { finished.countDown() }
            }, "無回放", startPlaying = true).also { it.showIn(host) { closed = true } }
        }
        try {
            fun labels() = views(host).filterIsInstance<android.widget.TextView>().filter { it.isShown }
            waitFor("No feedback after the phone scan") {
                labels().any { it.text == TimelineReading.CHECKING_SERVER && it.height > 0 } &&
                    labels().any { it.text == "取消等候" && it.height >= Ui(activity).dp(48) }
            }
            main {
                check(!player.isPlaying() && reads.get() == 0)
                check(!views(host).filterIsInstance<SeekBar>().single().isShown)
                val message = labels().single { it.text == TimelineReading.CHECKING_SERVER }
                check(message.accessibilityLiveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE)
                if (cancel) check(labels().single { it.text == "取消等候" }.performClick())
            }
            if (cancel) {
                check(finished.await(2, TimeUnit.SECONDS))
                test.waitForIdleSync()
                main { check(closed && host.childCount == 0 && reads.get() == 0) }
            } else {
                reply.countDown()
                waitFor("The late index did not start playback") {
                    player.isPlaying() && views(host).filterIsInstance<ScreenshotCanvas>().any { it.drawable != null } &&
                        views(host).filterIsInstance<SeekBar>().single().isShown &&
                        labels().none { it.text == TimelineReading.CHECKING_SERVER || it.text == "取消等候" }
                }
            }
        } finally {
            reply.countDown()
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkInterruptedOpening() {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val gate = CountDownLatch(1)
        val first = ReplayFrame("waiting", 10_000L, "09:41", "Synthetic") {
            Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
        }
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ ->
                check(gate.await(5, TimeUnit.SECONDS))
                listOf(first)
            }, "無回放", startPlaying = true).also { it.showIn(host) {} }
        }
        try {
            main { player.background(); player.foreground() }
            gate.countDown()
            waitFor("Delayed opening never drew") {
                views(host).filterIsInstance<ScreenshotCanvas>().any { it.drawable != null }
            }
            main {
                check(!player.isPlaying() && views(host).filterIsInstance<SeekBar>().single().progress == 0)
                check(views(host).single { it.contentDescription == "播放" }.performClick())
                check(player.isPlaying())
            }
        } finally {
            gate.countDown()
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkSuccessfulReturn() {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val reads = java.util.concurrent.atomic.AtomicInteger()
        fun frame(at: Long) = ReplayFrame(at.toString(), at, "09:41", "Synthetic") {
            Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
        }
        val first = frame(20_000L)
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ ->
                if (reads.incrementAndGet() == 1) listOf(first) else listOf(frame(10_000L), first, frame(30_000L))
            }, "無回放", verifiedUploads = { error("No local receipt") }).also { it.showIn(host) {} }
        }
        try {
            val seek = main { views(host).filterIsInstance<SeekBar>().single() }
            waitFor("First index did not load") { seek.max == 1000 && player.currentAt() == first.at }
            main {
                player.background()
                player.foreground()
                check(reads.get() == 1 && !player.isPlaying())
                val cooldown = ReplayPlayer::class.java.getDeclaredField("nextReturnCheck").apply { isAccessible = true }
                check(cooldown.getLong(player) > SystemClock.elapsedRealtime())
                cooldown.setLong(player, 0)
                player.background()
                player.foreground()
            }
            waitFor("Foreground return missed newly validated pictures") { seek.max == 2300 && reads.get() == 2 }
            main {
                check(!player.isPlaying() && player.currentAt() == first.at && seek.progress == 1000)
                player.background()
                player.foreground()
                check(reads.get() == 2)
            }
        } finally { main { player.dismiss(); (host.parent as ViewGroup).removeView(host) } }
    }

    private fun checkTiedUploadReturn(saveCopy: Boolean) {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val at = System.currentTimeMillis() - 1000
        fun moment(name: String) = ReplayMoment(at, "Synthetic", LocalReplay.Ref(name, at, name.startsWith("preview_")),
            null, if (name.endsWith("_b_ctx")) "id-b" else "id-a")
        val a = moment("preview_${at}_a_ctx")
        val b = moment("q_${at}_b_ctx")
        val saved = moment("preview_${at}_b_ctx")
        val bitmapA = Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888)
        val bitmapB = Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888)
        val remote = ReplayMoment(at, "Synthetic", null, "id-b")
        val remoteBitmap = Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888)
        fun frame(m: ReplayMoment) = ReplayFrame(m.playerKey(), at, "09:41", m.app, moment = m, onPhone = m.local != null) {
            when (m) { a -> bitmapA; remote -> remoteBitmap; else -> bitmapB }
        }
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ ->
                when (reads.incrementAndGet()) {
                    1 -> listOf(frame(a), frame(b))
                    2 -> listOf(frame(a), frame(saved), ReplayFrame("third", at + 10_000L, "09:42", "Synthetic") { bitmapA })
                    else -> listOf(frame(a), frame(remote))
                }
            }, "無回放", initialPosition = 1250L, initialSpeed = ReplaySpeed.NORMAL,
                afterUpload = { old, receipt -> old.moment?.acknowledged(receipt)?.let(::frame) },
                verifiedUploads = { error("Saved locally") }).also { it.showIn(host) {} }
        }
        try {
            val seek = main { views(host).filterIsInstance<SeekBar>().single() }
            val picture = main { views(host).filterIsInstance<ScreenshotCanvas>().single() }
            val cooldown = ReplayPlayer::class.java.getDeclaredField("nextReturnCheck").apply { isAccessible = true }
            fun onB() = (picture.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === bitmapB && seek.progress == 1250
            waitFor("Pending B was not shown") { onB() }
            main { ReplayUpload.publish(ReplayUpload("${at}_b_ctx", saveCopy, false)) }
            test.waitForIdleSync()
            if (!saveCopy) {
                waitFor("An upload without retention should announce removal and show the remaining picture") {
                    (picture.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === bitmapA &&
                        views(host).filterIsInstance<android.widget.TextView>().any {
                            it.accessibilityLiveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE &&
                                it.text == "畫面已上傳，已從回放移除"
                        }
                }
                main { check(!player.isPlaying() && reads.get() == 1) }
                return
            }
            main {
                check(onB())
                cooldown.setLong(player, 0)
                player.background()
                player.foreground()
            }
            waitFor("Tied upload did not refresh") { seek.max == 2175 && reads.get() == 2 }
            main {
                check(onB() && !player.isPlaying())
                cooldown.setLong(player, 0)
                player.background()
                player.foreground()
            }
            waitFor("Server-only B lost the paused offset or reused the removed file") {
                reads.get() == 3 && !player.isPlaying() && seek.progress == 1250 &&
                    (picture.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === remoteBitmap
            }
        } finally { main { player.dismiss(); (host.parent as ViewGroup).removeView(host) } }
    }

    private fun checkInterruptedReturn(fullScreen: Boolean) {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val reads = java.util.concurrent.atomic.AtomicInteger()
        fun frame(at: Long) = ReplayFrame(at.toString(), at, "09:41", "Synthetic") {
            Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
        }
        val first = frame(20_000L)
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, partial ->
                partial(listOf(first))
                val attempt = reads.incrementAndGet()
                if (fullScreen && attempt == 1) throw ReplayOffline()
                if (!fullScreen && attempt < 4) throw java.util.concurrent.ExecutionException(java.net.SocketTimeoutException())
                listOf(first, frame(30_000L))
            }, "無回放").also { it.showIn(host) {} }
        }
        try {
            val seek = main { views(host).filterIsInstance<SeekBar>().single() }
            fun retry(root: View = host) = views(root).filterIsInstance<android.widget.Button>().single { it.contentDescription == "重試載入其他回放畫面" }
            waitFor("Interrupted first read did not offer retry") { seek.max == 1000 && retry().isShown }
            if (fullScreen) {
                test.setInTouchMode(true)
                main { check(views(host).single { it.contentDescription == "全螢幕" }.performClick()) }
                fun window() = android.view.inspector.WindowInspector.getGlobalWindowViews().asSequence().flatMap(::views)
                    .singleOrNull { it.contentDescription == "結束全螢幕" }?.rootView
                waitFor("Missing full-screen controls") { window()?.let { root ->
                    views(root).any { it.contentDescription == "播放" && it.isEnabled && it.isShown } &&
                        views(root).filterIsInstance<ScreenshotCanvas>().single().drawable != null
                } == true }
                main {
                    val root = checkNotNull(window())
                    val info = views(root).single { it.contentDescription == "查看畫面資訊" }
                    check(views(root).none { it.isShown && it.contentDescription == "重試載入其他回放畫面" })
                    check(info.tooltipText.toString().contains("重試載入") && info.stateDescription.toString().contains("離線"))
                    check((info as android.widget.ImageButton).drawable !is android.graphics.drawable.LayerDrawable)
                    check(info.performClick())
                }
                test.waitForIdleSync()
                main {
                    val dialog = android.view.inspector.WindowInspector.getGlobalWindowViews().single {
                        it.findViewById<View>(android.R.id.button2)?.isShown == true
                    }
                    check(dialog.findViewById<android.widget.TextView>(android.R.id.message).text.contains("目前離線"))
                    check(dialog.findViewById<View>(android.R.id.button2).contentDescription == "重試載入其他回放畫面")
                    check(dialog.findViewById<View>(android.R.id.button1).performClick())
                }
                test.waitForIdleSync()
                main {
                    check(views(checkNotNull(window())).single { it.contentDescription == "播放" }.performClick())
                }
                waitFor("Full-screen play did not recover the index") {
                    window()?.let { views(it).filterIsInstance<SeekBar>().single().max == 1750 } == true
                }
                main {
                    check(reads.get() == 2)
                    val root = checkNotNull(window())
                    val info = views(root).single { it.contentDescription == "查看畫面資訊" }
                    check(!retry(root).isShown && info.stateDescription == null && info.tooltipText == info.contentDescription)
                    check(views(root).single { it.contentDescription == "結束全螢幕" }.performClick())
                    check(views(host).filterIsInstance<SeekBar>().single().max == 1750)
                }
                return
            }
            main { player.background(); player.foreground() }
            waitFor("Returning did not recheck the interrupted index") { reads.get() == 2 && retry().isShown }
            main {
                check(!player.isPlaying() && seek.progress == 0)
                player.background()
                player.foreground()
                check(views(host).single { it.contentDescription == "播放" }.performClick())
                check(views(host).single { it.contentDescription == "暫停" }.performClick())
                check(retry().isShown && reads.get() == 2)
                check(retry().performClick())
            }
            waitFor("Missing feedback after an unsuccessful manual retry") {
                retry().isShown && views(host).filterIsInstance<android.widget.TextView>().any { it.isShown && it.text == "重試失敗" }
            }
            main {
                check(seek.max == 1000 && !player.isPlaying() && player.currentAt() == first.at && reads.get() == 3)
                check(retry().performClick())
            }
            waitFor("Explicit retry blocked by automatic cooldown") { seek.max == 1750 && !retry().isShown }
            main { check(!player.isPlaying() && player.currentAt() == first.at && reads.get() == 4) }
        } finally {
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkValidationHandoff(verified: Boolean, automatic: Boolean = false, background: Boolean = false, interrupted: Boolean = false) {
        val key = RecordingRules.digest("validation-$verified-$automatic-$background")
        val lookups = java.util.concurrent.atomic.AtomicInteger()
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val at = System.currentTimeMillis() - 10_000
        val queued = ReplayMoment(at, "Synthetic", LocalReplay.Ref("q_sample", at, false),
            if (verified) "sample" else null, "sample")
        val remote = ReplayMoment(at, "Synthetic", null, "sample")
        val bitmap = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
        fun frame(moment: ReplayMoment) = ReplayFrame(moment.local?.name ?: "s:sample", at, "09:00", "Synthetic",
            onPhone = moment.local != null, moment = moment) {
            if (moment.local != null) {
                started.countDown()
                check(release.await(6, TimeUnit.SECONDS))
                null
            } else {
                reads.incrementAndGet()
                bitmap
            }
        }
        var initial = true
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ ->
                listOf(frame(if (initial) queued else remote)).also { initial = false }
            }, "無回放", memoryKey = key, verifiedUploads = if (!automatic) null else {
                {
                    // Same time and app with a different ID cannot replace this capture.
                    if (lookups.incrementAndGet() == 1) {
                        if (interrupted) throw java.net.SocketTimeoutException()
                        listOf(frame(ReplayMoment(at, "Synthetic", null, "other")))
                    } else listOf(frame(remote))
                }
            }, afterUpload = { old, receipt ->
                old.moment?.acknowledged(receipt)?.let { replacement ->
                    ReplayFrame(old.key, at, "09:00", "Synthetic", moment = replacement) {
                        reads.incrementAndGet()
                        bitmap
                    }
                }
            }).also { it.showIn(host) {} }
        }
        try {
            check(started.await(5, TimeUnit.SECONDS))
            ReplayUpload.publish(ReplayUpload("sample", saved = false, replayRequested = true))
            test.waitForIdleSync()
            if (!verified) {
                main {
                    check(player.currentAt() == null && reads.get() == 0)
                    val notice = views(host).filterIsInstance<android.widget.TextView>().firstOrNull {
                        it.text.contains("尚未確認可回放")
                    }
                    check(notice?.isShown == true) {
                        "Upload notice present=${notice != null}, visibility=${notice?.visibility}, " +
                            "attached=${host.isAttachedToWindow}, window=${host.windowVisibility}, " +
                            "focus=${activity.hasWindowFocus()}, stopped=$stopped, checks=${lookups.get()}"
                    }
                    check(ReplayPlayer.rememberedAt(key) == at)
                    val retry = views(host).single { it.isShown && it.contentDescription == "重試載入其他回放畫面" }
                    if (!automatic) check(retry.performClick())
                    if (background) player.background()
                }
            }
            release.countDown()
            if (background) {
                SystemClock.sleep(1000)
                check(lookups.get() == 0 && reads.get() == 0)
                main { player.foreground() }
            }
            if (automatic) {
                waitFor("No scoped lookup") { lookups.get() == 1 }
                check(reads.get() == 0)
            }
            waitFor("Verified replacement missing") {
                val canvas = views(host).filterIsInstance<ScreenshotCanvas>().single()
                (canvas.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === bitmap && player.currentAt() == at
            }
            check(reads.get() == 1 && lookups.get() == if (automatic) 2 else 0)
            if (automatic) main {
                check(!player.isPlaying())
                check(views(host).none { it.isShown && it.contentDescription == "重試載入其他回放畫面" })
            }
        } finally {
            release.countDown()
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkScopedReplacement() {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val index = CountDownLatch(1)
        val pixels = CountDownLatch(1)
        val phone = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
        val linked = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, partial ->
                partial(listOf(ReplayFrame("phone", 1000L, "09:00:00", "Synthetic", onPhone = true) { phone }))
                check(index.await(5, TimeUnit.SECONDS))
                listOf(ReplayFrame("linked", 1000L, "09:00:00", "Synthetic") {
                    check(pixels.await(5, TimeUnit.SECONDS))
                    linked
                })
            }, "無回放").also { it.showIn(host) {} }
        }
        try {
            val canvas = main { views(host).filterIsInstance<ScreenshotCanvas>().single() }
            fun picture() = (canvas.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            waitFor("Provisional picture missing") { picture() === phone }
            index.countDown()
            waitFor("Unlinked picture still shown") { canvas.drawable == null }
            pixels.countDown()
            waitFor("Linked picture missing") { picture() === linked }
        } finally {
            index.countDown()
            pixels.countDown()
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkOfflineTail() {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val phone = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ ->
                listOf(ReplayFrame("phone", 1000L, "09:00:00", "Synthetic", onPhone = true) { phone },
                    ReplayFrame("remote", 11000L, "09:00:10", "Synthetic") { throw ReplayOffline() })
            }, "無回放", startPlaying = true).also { it.showIn(host) {} }
        }
        try {
            fun picture() = (views(host).filterIsInstance<ScreenshotCanvas>().single().drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            fun back() = views(host).filterIsInstance<android.widget.Button>().firstOrNull { it.isShown && it.text == "查看已載入的 09:00:00" }
            waitFor("Missing return to last picture") { back() != null && !player.isPlaying() }
            main {
                check(player.currentAt() == 11000L && picture() === phone)
                check(views(host).filterIsInstance<android.widget.Button>().single { it.isShown && it.text == "重試" }.performClick())
            }
            waitFor("Retry lost buffered action") { back() != null }
            main {
                check(picture() === phone)
                check(back()!!.performClick())
                check(player.currentAt() == 1000L && picture() === phone && back() == null)
            }
        } finally {
            main {
                player.dismiss()
                (host.parent as ViewGroup).removeView(host)
            }
        }
    }

    private fun checkCancelledPartSearch() {
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        var moved = false
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ ->
                listOf(ReplayFrame("broken", 10000L, "09:00:10", "Synthetic", onPhone = true) { null })
            }, "無回放", startPlaying = true).also { player ->
                player.recoverOpening(find = {
                    started.countDown()
                    try { gate.await(5, TimeUnit.SECONDS) } catch (_: InterruptedException) { stopped.countDown() }
                    2 // An uncooperative decoder can still return a match after cancellation.
                }) { moved = true }
                player.showIn(host) {}
            }
        }
        try {
            check(started.await(3, TimeUnit.SECONDS)) { "No recovery search" }
            main { player.pauseForDetails() }
            check(stopped.await(2, TimeUnit.SECONDS)) { "Search kept reading after opening details" }
            test.waitForIdleSync()
            main { check(!moved) }
        } finally {
            gate.countDown()
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkOpeningPastBrokenPictures(count: Int = 5, readable: Int = count - 1,
                                               manual: Boolean = false, full: Boolean = false) {
        val gate = CountDownLatch(1)
        val reached = CountDownLatch(1)
        val reads = java.util.concurrent.atomic.AtomicIntegerArray(count)
        val target = java.util.concurrent.atomic.AtomicInteger(readable)
        val last = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val frames = List(reads.length()) { i ->
            ReplayFrame("hole-$i", i * 10_000L, "09:%02d:%02d".format(i / 6, i % 6 * 10), "Synthetic", onPhone = true) {
                reads.incrementAndGet(i)
                when (i) {
                    0 -> {
                        check(gate.await(6, TimeUnit.SECONDS))
                        Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
                    }
                    target.get() -> { reached.countDown(); last }
                    else -> null
                }
            }
        }
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ -> frames }, "無回放",
                startPlaying = true, initialSpeed = ReplaySpeed.NORMAL).also { it.showIn(host) {} }
        }
        try {
            fun window() = android.view.inspector.WindowInspector.getGlobalWindowViews().firstOrNull { root ->
                views(root).any { it.contentDescription == "結束全螢幕" }
            }
            if (full) waitFor("Cannot expand before the first picture") {
                if (reads.get(0) == 0) return@waitFor false
                check(views(host).single { it.contentDescription == "全螢幕" }.performClick())
                true
            }
            if (manual) {
                waitFor("Missing action after bounded recovery (full=$full)") {
                    val root = if (full) window() ?: return@waitFor false else host
                    val action = views(root).filterIsInstance<android.widget.TextView>().firstOrNull {
                        it.isShown && it.text.startsWith("跳至 ")
                    } ?: return@waitFor false
                    val attempts = frames.indices.sumOf { reads.get(it) } - 1
                    check(reads.get(readable) == 0 && attempts in 24..180)
                    val firstUntried = frames.indices.first { reads.get(it) == 0 }
                    check(action.text == "跳至 ${frames[firstUntried].time}")
                    target.set(firstUntried)
                    check(action.performClick())
                    true
                }
            }
            check(reached.await(3, TimeUnit.SECONDS)) {
                main { "Opening missed target=$readable, full=$full, playing=${player.isPlaying()}, " +
                    "attached=${host.isAttachedToWindow}, window=${host.windowVisibility}, stopped=$stopped, reads=$reads" }
            }
            fun decoded(root: View) = (views(root).filterIsInstance<ScreenshotCanvas>().single().drawable
                as? android.graphics.drawable.BitmapDrawable)?.bitmap === last
            var beforeReturn = emptyMap<Int, Int>()
            if (full) waitFor("Full screen did not reach the chosen picture") {
                val root = window() ?: return@waitFor false
                if (!decoded(root)) return@waitFor false
                beforeReturn = frames.indices.associateWith { reads.get(it) }
                check(views(root).single { it.contentDescription == "結束全螢幕" }.performClick())
                true
            }
            fun visible() = decoded(host) && player.currentAt() == frames[target.get()].at
            waitFor("No picture after broken neighbours") { visible() }
            main { player.pauseForDetails() }
            check(gate.count == 1L && frames.indices.all { reads.get(it) <= 1 }) {
                val repeated = frames.indices.filter { reads.get(it) > 1 }.associateWith { beforeReturn[it] to reads.get(it) }
                "Opening gate=${gate.count}, full=$full, target=${target.get()}, duplicate reads before/after return=$repeated"
            }
            if (readable == count - 1) check(frames.indices.sumOf { reads.get(it) } == minOf(count, 13))
            gate.countDown()
            test.waitForIdleSync()
            check(main { visible() })
        } finally {
            gate.countDown()
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkPhoneReadLimit(readers: Int) {
        val start = SystemClock.uptimeMillis()
        val decoded = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
        val fourth = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val both = CountDownLatch(2)
        val third = CountDownLatch(1)
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ ->
                (1..4).map { i ->
                    ReplayFrame("busy-$i", i * 10000L, "09:00:${i * 10}", "Synthetic", onPhone = true) {
                        if (i <= 2) {
                            both.countDown()
                            check(gate.await(5, TimeUnit.SECONDS))
                            Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
                        } else {
                            if (i == 3) third.countDown() else fourth.countDown()
                            decoded
                        }
                    }
                }
            }, "無回放", readers = readers, startPlaying = true).also { it.showIn(host) {} }
        }
        try {
            check(both.await(3, TimeUnit.SECONDS)) { "No second phone read" }
            if (readers == 1) {
                check(!third.await(750, TimeUnit.MILLISECONDS)) { "Exceeded two workers" }
                gate.countDown()
                check(third.await(3, TimeUnit.SECONDS)) { "Phone prefetch did not resume" }
            } else {
                check(third.await(3, TimeUnit.SECONDS)) { "Two stalled reads blocked the first picture" }
                check(SystemClock.uptimeMillis() - start >= 900) { "Read ahead before the opening deadline" }
                fun reached(): Boolean {
                    val canvas = views(host).filterIsInstance<ScreenshotCanvas>().single()
                    return (canvas.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === decoded &&
                        player.currentAt() == 30000L
                }
                waitFor("Third phone picture not visible") { reached() }
                main { player.pauseForDetails() }
                check(fourth.count == 1L && gate.count == 1L)
                gate.countDown()
                check(fourth.await(3, TimeUnit.SECONDS)) { "Phone prefetch did not resume" }
                check(main { reached() }) { "Late phone reads displaced the preview" }
            }
        } finally {
            gate.countDown()
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkSlowPhoneOpening(nextOnPhone: Boolean, recoverFirst: Boolean = false, full: Boolean = false,
                                      seekBack: Boolean = false, beforePreview: Boolean = false) {
        val retry = CountDownLatch(1)
        val retried = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
        val second = CountDownLatch(1)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val started = java.util.concurrent.atomic.AtomicLong()
        val secondAt = java.util.concurrent.atomic.AtomicLong()
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val gate = CountDownLatch(1)
        val decoded = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ ->
                started.set(SystemClock.uptimeMillis())
                listOf(ReplayFrame("phone", 1000L, "09:00:00", "Synthetic", onPhone = true) {
                    if (reads.incrementAndGet() == 2 && seekBack) {
                        retry.countDown()
                        retried
                    } else {
                        check(gate.await(5, TimeUnit.SECONDS))
                        Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
                    }
                }, ReplayFrame("next", 11000L, "09:00:10", "Synthetic", onPhone = nextOnPhone) {
                    secondAt.set(SystemClock.uptimeMillis())
                    second.countDown()
                    decoded
                })
            }, "無回放").also { it.showIn(host) {} }
        }
        try {
            fun reached(): Boolean {
                val canvas = views(host).filterIsInstance<ScreenshotCanvas>().single()
                return (canvas.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === decoded &&
                    player.currentAt() == 11000L && !player.isPlaying() && views(host).filterIsInstance<SeekBar>().single().progress == 1000
            }
            if (beforePreview) {
                waitFor("First read never started") {
                    if (reads.get() == 0) return@waitFor false
                    check(second.count == 1L)
                    check(views(host).single { it.contentDescription == "全螢幕" }.performClick())
                    true
                }
            }
            check(second.await(3, TimeUnit.SECONDS))
            if (beforePreview) check(reads.get() == 1) { "Expanding before the preview duplicated the opening read" }
            if (nextOnPhone) {
                check(secondAt.get() - started.get() >= 400) { "Parallel phone read before stall" }
                fun preview(root: View): Boolean {
                    val canvas = views(root).filterIsInstance<ScreenshotCanvas>().singleOrNull() ?: return false
                    val seek = views(root).filterIsInstance<SeekBar>().single()
                    return (canvas.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === decoded &&
                        seek.progress == 0 &&
                        views(root).filterIsInstance<android.widget.TextView>().any { it.isShown && it.text == "預覽" } &&
                        seek.createAccessibilityNodeInfo().stateDescription.toString()
                            .contains("目標 09:00:00，Synthetic，目前預覽 09:00:10，Synthetic")
                }
                val scenario = "full=$full, recoverFirst=$recoverFirst, seekBack=$seekBack"
                if (!beforePreview) waitFor("No early phone preview ($scenario, second after ${secondAt.get() - started.get()} ms)") {
                    check(host.isAttachedToWindow && host.childCount > 0) {
                        "Opening host lost ($scenario, destroyed=${activity.isDestroyed}, changing=${activity.isChangingConfigurations})"
                    }
                    if (!preview(host) || player.currentAt() != 1000L) {
                        val after = SystemClock.uptimeMillis() - started.get()
                        val slider = views(host).filterIsInstance<SeekBar>().single()
                        check(slider.progress == 0) {
                            "Missed preview ($scenario, second=${secondAt.get() - started.get()}, observed=$after, progress=${slider.progress})"
                        }
                        return@waitFor false
                    }
                    if (full) check(views(host).single { it.contentDescription == "全螢幕" }.performClick())
                    true
                }
                if (full) {
                    fun window() = android.view.inspector.WindowInspector.getGlobalWindowViews().firstOrNull { root ->
                        views(root).any { it.contentDescription == "結束全螢幕" }
                    }
                    waitFor("Full screen advanced past the opening preview") {
                        if (window()?.let(::preview) != true) return@waitFor false
                        if (recoverFirst) {
                            // Queue the successful read before the deadline, then
                            // simulate a busy UI thread until the timer is due.
                            gate.countDown()
                            SystemClock.sleep(550)
                        }
                        true
                    }
                    if (seekBack) {
                        main {
                            val seek = views(checkNotNull(window())).filterIsInstance<SeekBar>().single()
                            fun move(to: Int) {
                                check(seek.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                                    android.os.Bundle().apply {
                                        putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, to.toFloat())
                                    }))
                                check(seek.progress == to)
                            }
                            move(1000)
                            check(reads.get() == 1)
                            move(0)
                        }
                        check(retry.await(2, TimeUnit.SECONDS)) { "Explicit return still depends on the blocked card read" }
                        fun restored(): Boolean {
                            val root = window() ?: return false
                            val seek = views(root).filterIsInstance<SeekBar>().single()
                            val canvas = views(root).filterIsInstance<ScreenshotCanvas>().single()
                            return (canvas.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === retried &&
                                seek.progress == 0 && !seek.createAccessibilityNodeInfo().stateDescription.toString().contains("預覽")
                        }
                        waitFor("Explicit return did not restore the requested picture") { restored() }
                        check(gate.count == 1L)
                        gate.countDown()
                        SystemClock.sleep(1_000)
                        main {
                            check(restored() && reads.get() == 2)
                            check(views(checkNotNull(window())).single { it.contentDescription == "結束全螢幕" }.performClick())
                            check(player.currentAt() == 1000L)
                        }
                        return
                    }
                    waitFor("Full screen did not resolve the opening preview (recoverFirst=$recoverFirst)") {
                        val root = window() ?: return@waitFor false
                        val seek = views(root).filterIsInstance<SeekBar>().single()
                        val canvas = views(root).filterIsInstance<ScreenshotCanvas>().single()
                        val bitmap = (canvas.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                        bitmap != null && (bitmap === decoded) != recoverFirst &&
                            seek.progress == (if (recoverFirst) 0 else 1000) &&
                            !seek.createAccessibilityNodeInfo().stateDescription.toString().contains("預覽")
                    }
                    check(reads.get() == 1) { "Full screen repeated the stalled phone read" }
                    if (!recoverFirst) check(SystemClock.uptimeMillis() - started.get() >= 900)
                    main { check(views(checkNotNull(window())).single { it.contentDescription == "結束全螢幕" }.performClick()) }
                }
                if (recoverFirst) {
                    gate.countDown()
                    waitFor("Responsive first phone picture did not replace the preview") {
                        val canvas = views(host).filterIsInstance<ScreenshotCanvas>().single()
                        val seek = views(host).filterIsInstance<SeekBar>().single()
                        canvas.drawable != null && (canvas.drawable as android.graphics.drawable.BitmapDrawable).bitmap !== decoded &&
                            player.currentAt() == 1000L && seek.progress == 0 &&
                            !seek.createAccessibilityNodeInfo().stateDescription.toString().contains("預覽")
                    }
                    return
                }
            }
            waitFor("Opening phone read blocked a decoded picture") { reached() }
            check(SystemClock.uptimeMillis() - started.get() >= 900) { "Lost the opening grace period" }
            check(gate.count == 1L)
            gate.countDown()
            SystemClock.sleep(200)
            check(main { reached() })
        } finally {
            gate.countDown()
            main { player.dismiss(); (host.parent as ViewGroup).removeView(host) }
        }
    }

    private fun checkMixedStart(quick: Boolean, lostLocal: Boolean = false, full: Boolean = false) {
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val gate = CountDownLatch(1)
        val phone = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
        val server = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ ->
                fun remote(): Bitmap {
                    check(gate.await(5, TimeUnit.SECONDS))
                    return server
                }
                listOf(ReplayFrame("remote", 1000L, "09:00:00", "Synthetic", onPhone = lostLocal,
                    remoteFallback = if (lostLocal) { _ -> remote() } else null) { if (lostLocal) null else remote() },
                    ReplayFrame("phone", 11000L, "09:00:10", "Synthetic", onPhone = true) { phone })
            }, "無回放").also { it.showIn(host) {} }
        }
        try {
            fun picture() = (views(host).filterIsInstance<ScreenshotCanvas>().single().drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            waitFor("Local preview missing while paused") { picture() === phone }
            check(main { player.currentAt() == 1000L && !player.isPlaying() }) { "Preview moved the initial target" }
            if (full) {
                val inline = main {
                    check(views(host).single { it.contentDescription == "全螢幕" }.performClick())
                    views(host).filterIsInstance<ScreenshotCanvas>().single()
                }
                fun windows() = android.view.inspector.WindowInspector.getGlobalWindowViews().asSequence().flatMap(::views)
                waitFor("Full screen lost local preview") {
                    windows().filterIsInstance<ScreenshotCanvas>().any {
                        it !== inline && (it.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === phone
                    }
                }
                main { check(windows().single { it.contentDescription == "結束全螢幕" }.performClick()) }
                waitFor("Full screen did not return to the local picture in the activity", detail = {
                    val dialog = windows().any { it.contentDescription == "結束全螢幕" }
                    " dialog=$dialog, phone=${picture() === phone}, positionMatches=${player.currentAt() == 11000L}"
                }) {
                    host.isShown && host.hasWindowFocus() && picture() === phone && player.currentAt() == 11000L
                }
            } else if (quick) {
                gate.countDown()
                waitFor("Responsive server did not restore the intended start") { picture() === server && player.currentAt() == 1000L }
            } else {
                waitFor("Paused start stuck on remote") { player.currentAt() == 11000L && picture() === phone && !player.isPlaying() }
                gate.countDown()
                SystemClock.sleep(200)
                check(main { player.currentAt() == 11000L && picture() === phone }) { "Late remote displaced the preview" }
            }
        } finally {
            gate.countDown()
            main {
                player.dismiss()
                (host.parent as ViewGroup).removeView(host)
            }
        }
    }

    private fun checkStalledConnection(
        lostLocal: Boolean, paused: Boolean = false, slowPhone: Boolean = false, allLocal: Boolean = false,
    ) {
        val third = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val blocked = CountDownLatch(if (slowPhone) 1 else 2)
        val destination = if (slowPhone) 30_000L else 40_000L
        fun stalled(): Bitmap {
            blocked.countDown()
            check(gate.await(8, TimeUnit.SECONDS))
            return Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
        }
        fun frame(i: Int, phone: Boolean) = ReplayFrame("stall-$i", i * 10_000L, "09:00:${i * 10}", "Synthetic",
            onPhone = phone || lostLocal, remoteFallback = if (!phone && lostLocal) { _ -> stalled() } else null) {
            if (i == 3) third.countDown()
            when {
                slowPhone && i == 2 -> stalled()
                phone || slowPhone -> Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
                lostLocal -> null
                else -> stalled()
            }
        }
        val host = main { LinearLayout(activity).also { activity.addContentView(it, ViewGroup.LayoutParams(-1, -2)) } }
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { _, _ ->
                if (slowPhone) listOf(frame(1, true), frame(2, true), frame(3, allLocal))
                else listOf(frame(1, true), frame(2, false), frame(3, false), frame(4, true))
            }, "無回放", startPlaying = !paused, readers = 2).also { it.showIn(host) {} }
        }
        try {
            if (paused) {
                waitFor("Initial paused picture missing") {
                    views(host).filterIsInstance<ScreenshotCanvas>().single().drawable != null
                }
                main { check(views(host).single { it.contentDescription == "下一張" }.performClick()) }
                val label = when {
                    allLocal -> "查看已載入的 09:00:10"
                    slowPhone -> "查看已載入的 09:00:30"
                    else -> "跳至 09:00:40"
                }
                fun skip() = views(host).filterIsInstance<android.widget.Button>()
                    .singleOrNull { it.isShown && it.text == label }
                waitFor("No way past a stalled paused seek") { skip() != null }
                if (allLocal) check(third.await(3, TimeUnit.SECONDS))
                main {
                    check(!player.isPlaying() && player.currentAt() == 20_000L)
                    if (allLocal) {
                        check(skip() != null) { "A late read changed the offered action" }
                        check(views(host).single { it.contentDescription == "下一張" }.performClick())
                    } else check(skip()!!.performClick())
                }
            }
            check(blocked.await(3, TimeUnit.SECONDS))
            val start = SystemClock.uptimeMillis()
            waitFor("Stalled reads blocked the next available picture") {
                player.currentAt() == destination && views(host).filterIsInstance<ScreenshotCanvas>().single().drawable != null
            }
            check(SystemClock.uptimeMillis() - start < 3000 && gate.count == 1L)
            if (paused) {
                gate.countDown()
                SystemClock.sleep(200)
                check(main { !player.isPlaying() && player.currentAt() == destination })
            } else check(main { views(host).filterIsInstance<android.widget.TextView>().any { it.isShown && it.text == (if (slowPhone) "略過 1 張" else "略過 2 張") } })
        } finally {
            gate.countDown()
            main {
                player.dismiss()
                (host.parent as ViewGroup).removeView(host)
            }
        }
    }

    private fun checkIndex(append: Boolean, paused: Boolean, cancelWait: Boolean = false, bookmark: Boolean = false, failOnce: Boolean = false, slow: Boolean = false, chapters: Boolean = false) {
        val gate = CountDownLatch(1)
        fun frame(at: Long) = ReplayFrame(at.toString(), at, "09:41", "Synthetic long application name", unsynced = true) {
            Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
        }
        val local = frame(20_000)
        val host = main {
            check(activity.resources.configuration.fontScale == 2f)
            LinearLayout(activity).also {
                activity.addContentView(it, ViewGroup.LayoutParams(Ui(activity).dp(260), -2))
            }
        }
        val key = if (bookmark) "test-delayed-bookmark" else null
        val scan = CountDownLatch(if (bookmark) 1 else 0)
        if (key != null) {
            val seed = main {
                ReplayPlayer(activity, "合成資料", { true }, { _, _ -> listOf(local, frame(40_000)) },
                    "無回放", initialKey = "40000", memoryKey = key).also { it.showIn(host) {} }
            }
            waitFor("Bookmark not ready") { seed.currentAt() == 40_000L }
            main { seed.dismiss(); host.removeAllViews() }
            check(ReplayPlayer.rememberedAt(key) == 40_000L)
        }
        var failed = false
        val player = main {
            ReplayPlayer(activity, "合成資料", { true }, { poster, partial ->
                if (bookmark) {
                    poster(local)
                    check(scan.await(5, TimeUnit.SECONDS))
                }
                partial(listOf(local))
                check(gate.await(8, TimeUnit.SECONDS))
                if (failOnce && !failed) {
                    failed = true
                    throw ReplayOffline()
                }
                when {
                    bookmark -> listOf(local, frame(30_000), frame(40_000))
                    chapters -> listOf(local, frame(2_720_000))
                    append -> listOf(local, frame(30_000))
                    else -> listOf(frame(10_000), local)
                }
            }, "無回放", startPlaying = true, remove = {}, memoryKey = key).also { it.showIn(host) {} }
        }
        try {
            val seek = main { views(host).filterIsInstance<SeekBar>().single() }
            if (bookmark) {
                waitFor("Earlier phone preview missing during scan") {
                    player.currentAt() == null && views(host).filterIsInstance<ScreenshotCanvas>().single().drawable != null
                }
                scan.countDown()
            }
            waitFor("Initial movie did not play") { player.isPlaying() && seek.progress > 0 }
            if (paused) {
                fun controlsTop() = IntArray(2).also { location ->
                    views(host).single { it.tag == ReplayPlayer.CONTROLS_TAG }.getLocationOnScreen(location)
                }[1]
                val before = main { controlsTop().also { check(views(host).single { it.contentDescription == "暫停" }.performClick()) } }
                test.waitForIdleSync()
                val after = main { controlsTop() }
                check(before == after) { "Large-text transport moved by ${after - before} px on pause" }
            } else waitFor("Local end was not reached") { !player.isPlaying() && seek.progress == 1000 }
            val position = main {
                if (!paused) {
                    check(views(host).filterIsInstance<android.widget.TextView>().any { it.text == "確認後續" })
                    check(views(host).filterIsInstance<android.widget.TextView>().count { it.text == "0:01" } == 2)
                    val pause = views(host).filterIsInstance<android.widget.ImageButton>().single { it.contentDescription == "取消續播" }
                    val ahead = views(host).single { it.contentDescription == "回放快轉 1 秒" }
                    check(!ahead.isEnabled && ahead.stateDescription == null)
                    check(pause.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_L)))
                    check(pause.contentDescription == "取消續播")
                    if (cancelWait) check(pause.performClick())
                }
                val texts = views(host).filterIsInstance<android.widget.TextView>()
                val count = texts.single { it.isShown && it.text == "1 個尚未上傳" }
                val caption = texts.single { it.isShown && it.text.toString() == TimelineReading.keepTokens("09:41", "Synthetic long application name") }
                check(count.lineCount == 1 && count.layout.getEllipsisCount(0) == 0)
                check(caption.layout.getEllipsisStart(0) >= TimelineReading.unbreakable("09:41").length || caption.layout.getEllipsisCount(0) == 0)
                val collapse = views(host).single { it.contentDescription == "收合時段回放" }
                fun boundsOf(view: View) = android.graphics.Rect().also {
                    view.getDrawingRect(it)
                    host.offsetDescendantRectToMyCoords(view, it)
                }
                check(boundsOf(collapse).right <= boundsOf(texts.single { it.text == "時段回放" }).left)
                val controls = views(host).single { it.tag == ReplayPlayer.CONTROLS_TAG }
                val buttons = views(controls).filter { it.isClickable }.toList()
                check(buttons.size == 5)
                for (label in listOf("−1 秒", "+1 秒")) {
                    val control = buttons.filterIsInstance<android.widget.Button>().single { it.text == label }
                    check(control.lineCount == 1 && control.layout.getLineWidth(0) <= control.width - control.paddingLeft - control.paddingRight)
                }
                val pictureActions = views(host).filter { it.contentDescription in listOf("查看畫面資訊", "放大畫面", "上一張", "下一張") }.toList()
                check(pictureActions.size == 4)
                for (button in pictureActions.filter { it.contentDescription in listOf("上一張", "下一張") }) {
                    check(button is android.widget.Button && button.text == button.contentDescription)
                    check(button.lineCount == 1 && button.layout.getEllipsisCount(0) == 0)
                }
                for (button in buttons + pictureActions) {
                    val bounds = android.graphics.Rect()
                    button.getDrawingRect(bounds)
                    host.offsetDescendantRectToMyCoords(button, bounds)
                    check(button.width >= Ui(activity).dp(48) && bounds.left >= 0 && bounds.right <= host.width) {
                        "Clipped replay control at 200%"
                    }
                }
                seek.progress
            }
            fun checkRestart() {
                val labels = views(host).filterIsInstance<android.widget.TextView>().map { it.text.toString() }.toList()
                check("確認後續" !in labels && labels.count { it == "0:01" } == 2)
                check(views(host).none { it.contentDescription == "暫停" })
                check(views(host).single { it.contentDescription == "重新播放" }.isEnabled)
            }
            if (slow) {
                val started = SystemClock.uptimeMillis()
                main { check(views(host).single { it.contentDescription == "全螢幕" }.performClick()) }
                fun windows() = android.view.inspector.WindowInspector.getGlobalWindowViews().asSequence().flatMap(::views)
                waitFor("Full screen did not inherit the wait") {
                    val close = windows().singleOrNull { it.contentDescription == "結束全螢幕" }
                    close != null && views(close.rootView).filterIsInstance<android.widget.TextView>().any { it.text == "確認後續" }
                }
                SystemClock.sleep(500)
                main { check(windows().single { it.contentDescription == "結束全螢幕" }.performClick()) }
                waitFor("Local replay unavailable while the index is stalled") {
                    host.isShown && host.hasWindowFocus() && views(host).any { it.contentDescription == "重新播放" }
                }
                check(SystemClock.uptimeMillis() - started < 1450) { "Full screen reset the wait" }
                main { checkRestart() }
            }
            gate.countDown()
            if (failOnce) {
                waitFor("Missing retry action") {
                    views(host).single { it.contentDescription == "重試載入其他回放畫面" }.isShown
                }
                main {
                    checkRestart()
                    val retryLoad = views(host).filterIsInstance<android.widget.Button>().single { it.contentDescription == "重試載入其他回放畫面" }
                    check(retryLoad.tooltipText == retryLoad.contentDescription && retryLoad.width >= Ui(activity).dp(48) &&
                        retryLoad.height >= Ui(activity).dp(48))
                    val title = views(host).filterIsInstance<android.widget.TextView>().single { it.text == "時段回放" }
                    fun requireSingleLine(text: android.widget.TextView) {
                        val bounds = android.graphics.Rect()
                        text.getDrawingRect(bounds)
                        host.offsetDescendantRectToMyCoords(text, bounds)
                        check(text.lineCount == 1 && text.layout.getEllipsisCount(0) == 0 &&
                            text.layout.getLineWidth(0) <= text.width - text.compoundPaddingLeft - text.compoundPaddingRight &&
                            bounds.left >= 0 && bounds.right <= host.width) {
                            "Header lines=${text.lineCount}, ellipsis=${text.layout.getEllipsisCount(0)}, " +
                                "width=${text.width}, text=${text.paint.measureText(text.text.toString())}"
                        }
                    }
                    check(retryLoad.text == "重試載入")
                    requireSingleLine(retryLoad)
                    requireSingleLine(title)
                    requireSingleLine(views(host).filterIsInstance<android.widget.TextView>().single {
                        it.isShown && it.text == "1 個尚未上傳"
                    })
                    for (label in listOf("查看畫面資訊", "放大畫面")) {
                        val action = views(host).filterIsInstance<android.widget.ImageButton>().single { it.contentDescription == label }
                        check(action.isShown && action.tooltipText == label && action.width >= Ui(activity).dp(48) &&
                            action.height >= Ui(activity).dp(48))
                    }
                    val caption = views(host).filterIsInstance<android.widget.TextView>().single {
                        it.isShown && it.text.toString() == TimelineReading.keepTokens("09:41", "Synthetic long application name")
                    }
                    check(caption.layout.getEllipsisCount(0) == 0 ||
                        caption.layout.getEllipsisStart(0) >= TimelineReading.unbreakable("09:41").length)
                    retryLoad.performClick()
                }
            }
            waitFor("Index extension missing") { seek.max == when { bookmark -> 2300; chapters -> 2000; else -> 1750 } }
            if (slow) waitFor("Late continuation not announced") {
                views(host).filterIsInstance<android.widget.TextView>().any {
                    it.accessibilityLiveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE && it.text == "已新增後續畫面，按播放可繼續"
                }
            }
            if (slow) SystemClock.sleep(4200)
            main {
                val continuation = views(host).filterIsInstance<android.widget.TextView>().filter { it.text == "可續播" }.toList()
                check(continuation.any { it.isShown } == slow) {
                    "Continuation expected=$slow, chapters=$chapters, labels=${continuation.size}, host=${host.isShown}, focus=${host.hasWindowFocus()}"
                }
                when {
                    failOnce -> check(!player.isPlaying() && player.currentAt() == 40_000L)
                    bookmark -> check(player.isPlaying() && player.currentAt() == 40_000L)
                    paused || cancelWait || slow -> {
                        check(!player.isPlaying() && player.currentAt() == local.at)
                        check(kotlin.math.abs(seek.progress - position) <= 1)
                    }
                    append -> check(player.isPlaying() && seek.progress >= 1000)
                    else -> check(!player.isPlaying() && seek.progress == 1750)
                }
                if (slow) {
                    check(views(host).filterIsInstance<android.widget.Button>().any { it.isShown && it.text == "跳至時段 ▾" } == chapters)
                    check(views(host).single { it.contentDescription == "播放後續畫面" }.performClick())
                    check(player.isPlaying())
                    check(views(host).filterIsInstance<android.widget.TextView>().none { it.isShown && it.text == "可續播" })
                }
            }
        } finally {
            scan.countDown()
            gate.countDown()
            main {
                player.dismiss()
                (host.parent as ViewGroup).removeView(host)
            }
        }
    }
}
