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
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import java.util.concurrent.FutureTask
import kotlin.math.abs

/** Exercises the period replay player: playback, a real two-contact pinch, full screen and TalkBack. */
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

    private fun button(label: String) = waitFor {
        views().firstOrNull { (it is Button && it.text == label) || (it is ImageButton && it.contentDescription == label) }
    }

    fun selectSpeed(label: String) = selectMenu("播放速度 ", label)

    fun selectMenu(prefix: String, label: String) {
        val button = waitFor { views().filterIsInstance<Button>().firstOrNull { it.contentDescription?.startsWith(prefix) == true } }
        onMain { check(button.performClick()) }
        val list = waitFor {
            views().filterIsInstance<android.widget.ListView>().firstOrNull { menu ->
                descendants(menu).filterIsInstance<TextView>().any { it.text == label }
            }
        }
        onMain {
            val choice = descendants(list).filterIsInstance<TextView>().first { it.text == label }
            val index = list.getPositionForView(choice)
            check(list.performItemClick(list.getChildAt(index - list.firstVisiblePosition), index, list.adapter.getItemId(index)))
        }
        // A dismissed PopupMenu keeps its input window during the exit animation.
        waitFor { (!list.isAttachedToWindow && button.hasWindowFocus()).takeIf { it } }
        test.waitForIdleSync()
    }

    /** Opens the first period replay (one replay for every copy) and returns its picture once decoded. */
    private fun openReplay(day: Boolean): ScreenshotCanvas {
        if (day) {
            val more = waitFor { views().firstOrNull { it.contentDescription == "回放與相簿" } }
            onMain { more.performClick() }
            val option = waitFor { views().filterIsInstance<TextView>().firstOrNull { it.text == "全天回放" } }
            onMain {
                val list = option.parent as android.widget.ListView
                list.performItemClick(option, 0, 0)
            }
            val entry = waitFor { views().filterIsInstance<ReplayEntryView>().firstOrNull { it.contentDescription.contains("長度") } }
            onMain { entry.performClick() }
        } else {
            val periods = waitFor {
                views().filter { it.tag?.toString()?.startsWith("card:") == true && it.contentDescription?.contains("播放時段回放") == true }.toList().takeIf { it.isNotEmpty() }
            }
            test.sendStatus(1, Bundle().apply { putString("stream", "Found ${periods.size} periods.\n") })
            for (open in periods.take(8)) {
                val clicked = onMain { SystemClock.uptimeMillis().also { open.performClick() } }
                var decodedMs: Long? = null
                val available = waitFor {
                    if (decodedMs == null && views().filterIsInstance<ScreenshotCanvas>().any { it.drawable != null }) {
                        decodedMs = SystemClock.uptimeMillis() - clicked
                    }
                    val seek = views().filterIsInstance<SeekBar>().firstOrNull { it.contentDescription == "回放進度" }
                    when {
                        seek?.isEnabled == true -> seek.max >= 3000
                        seek == null && views().any { it.contentDescription == "收合時段回放" } -> false
                        else -> null
                    }
                }
                if (available) {
                    val decoded = decodedMs ?: waitFor {
                        views().filterIsInstance<ScreenshotCanvas>().firstOrNull { it.drawable != null }?.let {
                            SystemClock.uptimeMillis() - clicked
                        }
                    }
                    test.sendStatus(1, Bundle().apply { putString("stream", "Period click to first drawable ${decoded}ms (75ms poll).\n") })
                    break
                }
                button("收合時段回放").let { close -> onMain { close.performClick() } }
                test.waitForIdleSync()
            }
        }
        return waitFor { views().filterIsInstance<ScreenshotCanvas>().firstOrNull { it.drawable != null && it.width > 0 } }
    }

    fun run(talkBack: Boolean, day: Boolean, delayed: Boolean, date: String?): String {
        val ctx = test.targetContext
        check(ctx.packageName.endsWith(".sandbox.gallery") || ctx.packageName == "tw.skyhong.pocketlog.sandbox")
        val origin = android.net.Uri.parse(requireNotNull(CredentialStore(ctx).load()).endpoint)
        check(origin.scheme == "http" && origin.host == "127.0.0.1")
        val settings = RecordingSettings(ctx)
        val protected = settings.protectAppScreen
        settings.protectAppScreen = true
        var activity: Activity? = null
        try {
            activity = test.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (date != null) onMain {
                MainActivity::class.java.getDeclaredField("day").apply { isAccessible = true }
                    .set(activity, java.time.LocalDate.parse(date))
                MainActivity::class.java.getDeclaredMethod("home").apply { isAccessible = true }.invoke(activity)
            }
            val started = SystemClock.uptimeMillis()
            val view = openReplay(day)
            val ready = SystemClock.uptimeMillis() - started
            if (talkBack) return verifyTalkBack(view)
            // Playback advances the picture continuously, then pauses on tap like a video.
            val seek = waitFor { views().filterIsInstance<SeekBar>().firstOrNull { it.contentDescription == "回放進度" && it.isEnabled } }
            if (delayed) {
                val duration = onMain { seek.max }
                val count = onMain { views().filterIsInstance<TextView>().single { it.text.endsWith("個尚未上傳") }.text }
                check(onMain { views().any { it is ImageButton && it.contentDescription == "暫停" } })
                onMain { view.performClick() }
                val bitmap = waitFor { (view.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap }
                waitFor { (seek.max > duration).takeIf { it } }
                check(onMain { (view.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === bitmap })
                check(onMain { views().any { it is ImageButton && it.contentDescription == "播放" } })
                test.sendStatus(1, Bundle().apply {
                    putString("stream", "First frame ${ready}ms. $count. Index grew from $duration to ${seek.max}ms with pause and pixels preserved.\n")
                })
            }
            val firstFrame = onMain { (view.drawable as android.graphics.drawable.BitmapDrawable).bitmap }
            val paused = onMain { views().any { it.contentDescription == "播放" && it is ImageButton } }
            if (paused) button("播放").let { play -> onMain { play.performClick() } }
            waitFor { (seek.progress >= 1_000 && (view.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap !== firstFrame).takeIf { it } }
            onMain { view.performClick() }
            button("播放")
            onMain {
                val node = view.createAccessibilityNodeInfo()
                check(node.actionList.any { it.id == R.id.replay_zoom })
                check(view.performAccessibilityAction(R.id.replay_zoom, null) && view.enlarged)
                check(view.performAccessibilityAction(R.id.replay_zoom, null) && !view.enlarged)
                check(seek.createAccessibilityNodeInfo().stateDescription?.contains("共") == true)
                val controls = views().filterIsInstance<ImageButton>().filter { it.contentDescription == "全螢幕" || it.contentDescription == "播放" }
                controls.forEach { button ->
                    val visible = android.graphics.Rect()
                    check(button.getGlobalVisibleRect(visible) && visible.width() == button.width && visible.height() == button.height) {
                        "Playback control is clipped"
                    }
                }
            }
            val initial = onMain { matrix(view) }
            val frame = onMain { (view.drawable as android.graphics.drawable.BitmapDrawable).bitmap }
            test.sendStatus(1, Bundle().apply {
                putString("stream", "Decoded paused image dimensions ${frame.width} x ${frame.height}.\n")
            })
            val position = onMain { seek.progress }
            val normalDuration = onMain { seek.max }
            selectSpeed("慢讀 · 每張 2 秒")
            onMain {
                check(seek.max > normalDuration && seek.max % 2000 == 0)
                check((view.drawable as android.graphics.drawable.BitmapDrawable).bitmap === frame)
            }
            selectSpeed("縮時 1×")
            onMain {
                check(seek.max == normalDuration && abs(seek.progress - position) <= 1)
                check((view.drawable as android.graphics.drawable.BitmapDrawable).bitmap === frame)
            }
            test.sendStatus(1, Bundle().apply { putString("stream", "Reading mode and back preserved the paused picture and playhead.\n") })
            val center = onMain {
                val pos = IntArray(2).also(view::getLocationOnScreen)
                floatArrayOf(pos[0] + view.width / 2f, pos[1] + view.height / 2f, view.width.toFloat())
            }
            if (day) test.sendStatus(1, Bundle().apply { putString("stream", "Day replay ready in ${ready}ms, duration ${seek.max}ms.\n") })
            pinch(center, .095f, .40f)
            val expanded = onMain { matrix(view) }
            val ratio = expanded[Matrix.MSCALE_X] / initial[Matrix.MSCALE_X]
            fun sameFrame() = onMain { (view.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === frame }
            check(ratio > 1.5f && sameFrame()) {
                "Two contacts: scale=$ratio, same=${sameFrame()}, focused=${onMain { view.hasWindowFocus() }}, interactive=${ctx.getSystemService(android.os.PowerManager::class.java).isInteractive}, locked=${ctx.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked}"
            }
            pinch(center, .42f, .025f)
            val contracted = onMain { matrix(view)[Matrix.MSCALE_X] }
            check(contracted < expanded[Matrix.MSCALE_X] * .8f) { "Two contacts failed to shrink the same frame" }
            if (contracted > initial[Matrix.MSCALE_X] * 1.02f) pinch(center, .42f, .025f)
            val fitted = onMain { matrix(view) }
            check(abs(fitted[Matrix.MSCALE_X] / initial[Matrix.MSCALE_X] - 1f) < .02f &&
                abs(fitted[Matrix.MTRANS_X] - initial[Matrix.MTRANS_X]) < 2f &&
                abs(fitted[Matrix.MTRANS_Y] - initial[Matrix.MTRANS_Y]) < 2f &&
                sameFrame()) { "Pinch did not return to the original fit: relative scale ${fitted[0]/initial[0]}, offsets ${fitted[2]-initial[2]}, ${fitted[5]-initial[5]}" }
            // Full screen continues from the same moment and hands it back on exit.
            val before = onMain { seek.progress }
            val down = SystemClock.uptimeMillis()
            fun send(action: Int, x: Float) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, center[1], 0)
                try { test.sendPointerSync(event) } finally { event.recycle() }
            }
            send(MotionEvent.ACTION_DOWN, center[0])
            send(MotionEvent.ACTION_MOVE, center[0] + .25f * center[2])
            waitFor { (seek.progress > before + seek.max / 6).takeIf { it } }
            val targetTime = waitFor {
                views().filterIsInstance<TextView>().firstOrNull { it.text.matches(Regex("[0-9]{2}:[0-9]{2}:[0-9]{2}")) }
            }
            send(MotionEvent.ACTION_UP, center[0] + .25f * center[2])
            waitFor { (!targetTime.isShown).takeIf { it } }
            val at = onMain { seek.progress }
            if (day) {
                if (normalDuration - at >= 10_000) checkFastPlayback(view, seek)
                return "Day playback, pause, pinch to %.2fx, fit and horizontal scrubbing passed.".format(java.util.Locale.ROOT, ratio)
            }
            button("全螢幕").let { full -> onMain { full.performClick() } }
            val big = waitFor { views().filterIsInstance<SeekBar>().firstOrNull { it !== seek && it.isEnabled } }
            check(abs(onMain { big.progress } - at) < 50) { "Full screen did not open at the same moment" }
            button("結束全螢幕").let { exit -> onMain { exit.performClick() } }
            waitFor { views().filterIsInstance<SeekBar>().none { it !== seek }.takeIf { it } }
            return "Playback advanced and paused on tap; two contacts enlarged one decoded frame by %.2fx and returned it to fit; full screen kept the position.".format(java.util.Locale.ROOT, ratio)
        } finally {
            settings.protectAppScreen = protected
            activity?.let { active -> test.runOnMainSync { active.finish() } }
        }
    }

    /** Synthetic light and dark lists with different content, orientation and pixel count. */
    private fun sample(i: Int): Pair<String, ByteArray> {
        val landscape = i % 5 == 4
        val width = if (landscape) 1920 else if (i % 3 == 0) 810 else 1080
        val height = if (landscape) 1080 else if (width == 810) 1818 else 2424
        val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
        return try {
            val canvas = android.graphics.Canvas(bitmap)
            val dark = i % 4 >= 2
            canvas.drawColor(if (dark) 0xff18261c.toInt() else 0xfffaf8f2.toInt())
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 34f }
            repeat(height / 90) { row ->
                val y = 52f + row * 90f
                paint.color = if (dark) 0xffe1ede8.toInt() else 0xff233c32.toInt()
                canvas.drawText("Sample $i  /  Field notes  ${row + i * 7}", 48f, y, paint)
                paint.color = 0xff599a78.toInt()
                canvas.drawRect(48f, y + 12, 120f + ((row + 1) * (i + 19) * 37 % (width - 170)), y + 30, paint)
            }
            val webp = i % 2 == 0
            val format = if (webp) android.graphics.Bitmap.CompressFormat.WEBP_LOSSLESS else android.graphics.Bitmap.CompressFormat.JPEG
            val stream = java.io.ByteArrayOutputStream()
            check(bitmap.compress(format, 88, stream) && stream.size() <= RecordingRules.MAX_IMAGE_BYTES)
            (if (webp) "webp" else "jpeg") to stream.toByteArray()
        } finally { bitmap.recycle() }
    }

    /** Use separate instrumentation processes for setup and timed launch.
     * A physical device requires the separate, unpaired startup test package. */
    fun startup(action: String): String {
        val context = test.targetContext
        val dedicated = context.packageName == "tw.skyhong.pocketlog.sandbox.startup"
        check(dedicated || (context.packageName == "tw.skyhong.pocketlog.sandbox" &&
            android.os.Build.HARDWARE in setOf("ranchu", "goldfish")))
        check(CredentialStore(context).load() == null)
        if (dedicated && action != "clean") {
            check(!context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled)
            check(context.getSystemService(android.os.PowerManager::class.java).isInteractive)
            check(!context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked)
        }
        check(!RecordingSettings(context).enabled)
        val files = PrivateFiles(context)
        val store = LocalReplay(files)
        val timeline = LocalTimeline(files)
        val app = "org.example.startup"
        val id = "synthetic-startup"
        val marker = "synthetic_startup_fixture"
        val sparse = action == "seedSparse" || action == "sparse"
        val backlog = action == "seedBacklog"
        val queuedOnly = action == "seedQueued"
        if (sparse || backlog || queuedOnly) check(dedicated)
        if (action == "seed" || action == "seedPending" || action == "seedSparse" || backlog || queuedOnly) {
            check(!RecordingSettings(context).localReplay && files.size(marker) == 0L)
            check(listOf("local_timeline_", "preview_", "q_", "r_", "replayposition_").all { files.names(it).isEmpty() })
            val from = System.currentTimeMillis() - 1_210_000L
            files.write(marker, from.toString().toByteArray())
            val count = if (sparse) 60 else 121
            val visits = org.json.JSONArray()
            repeat(if (sparse) count else 1) { i ->
                val at = from + i * 10_000L
                visits.put(org.json.JSONObject().put("id", if (sparse) "$id-$i" else id).put("app", app)
                    .put("start_ms", at).put("end_ms", if (sparse) at + 10_000L else from + 1_200_001L))
            }
            timeline.recordActivities(visits)
            // The backlog precedes the displayed visit. Reuse one compressed
            // sample for its older records, with distinct encrypted envelopes.
            val repeated = if (backlog) sample(0) else null
            val older = if (backlog) 2048 else 0
            var compressed = 0L
            var encrypted = 0L
            for (i in -older until count) {
                val at = from + i * 10_000L
                val (format, bytes) = if (i < 0) checkNotNull(repeated) else sample(i)
                val image = org.json.JSONObject().put("format", format)
                    .put("base64", java.util.Base64.getEncoder().encodeToString(bytes))
                val body = org.json.JSONObject().put("id", "$id-$i").put("app", app).put("at_ms", at)
                    .put("image_consent", true).put("screenshot", image)
                val name = "q_${at}_startup_${at}_ctx"
                val target = if (sparse && i != 47) "other" else "local"
                val entry = org.json.JSONObject().put("destination", target).put("body", body)
                if (queuedOnly) {
                    entry.put("created", at).put("path", "/v1/observations")
                    val record = QueueRecord.encode(entry)
                    try {
                        check(QueueRecord.read(record).second > 0)
                        files.write(name, record)
                    } finally { record.fill(0) }
                    store.indexQueued(name, entry)
                    compressed += bytes.size
                    encrypted += files.size(name) + files.size(LocalReplay.queueIndex(name))
                } else if (backlog || action == "seedPending" && i == 57) {
                    entry.put("created", at).put("path", "/v1/observations")
                    files.write(name, entry.toString().toByteArray())
                    store.indexQueued(name, entry)
                    if (!backlog) store.reserve(name)
                } else store.save(name, entry)
            }
            if (queuedOnly) {
                check(files.names("preview_").isEmpty() && files.names("q_").size == count && encrypted > compressed)
                return "Prepared $count queued pictures. Compressed bytes=$compressed, encrypted records and indexes=$encrypted."
            }
            return "Prepared ${count + older} encrypted synthetic pictures for the next process."
        }
        val from = files.read(marker)?.let { String(it).toLong() }
        if (action == "clean" && from == null) return "No synthetic startup records."
        checkNotNull(from)
        if (action == "periods") {
            check(dedicated && files.names("q_").size == 2169)
            // Reuse seedBacklog, now with a six-hour timeline covering 2,160
            // captures. No package lookup, view creation or image decode here.
            val end = from + 121 * 10_000L
            val start = end - 6 * 3_600_000L
            val spans = org.json.JSONArray()
            repeat(12) { i ->
                val at = start + i * 1_800_000L
                spans.put(org.json.JSONObject().put("id", "visit-$i").put("app", app)
                    .put("start_ms", at).put("end_ms", at + 1_800_000L))
            }
            var reads = 0
            val day = LocalTimeline(object : JournalFiles by files {
                override fun read(name: String): ByteArray? {
                    if (name.startsWith("queuedmeta_")) reads++
                    check(!name.startsWith("q_"))
                    return files.read(name)
                }
            })
            val began = SystemClock.uptimeMillis()
            var first = 0L
            day.render(start, end, org.json.JSONObject().put("cards", spans)) { snapshot ->
                first = SystemClock.uptimeMillis() - began
                val cards = snapshot.getJSONArray("cards")
                check(reads == 12 && cards.length() == 12) { "$reads reads for ${cards.length()} synthetic periods" }
                repeat(12) { i ->
                    val card = cards.getJSONObject(i)
                    check(card.getBoolean("phone_replay") && card.getLong("phone_probe_ms") == card.getLong("start_ms"))
                }
            }
            val elapsed = SystemClock.uptimeMillis() - began
            check(first > 0 && reads == 24)
            repeat(12) { i ->
                val card = spans.getJSONObject(i)
                check(card.getLong("phone_last_ms") == card.getLong("end_ms") - 10_000L)
            }
            return "All 12 synthetic periods playable in ${first}ms (12 metadata reads), ranges in ${elapsed}ms (24 total)."
        }
        val stamp = from + 570_000L
        val pending = "q_${stamp}_startup_${stamp}_ctx"
        val name = "local_timeline_" + from / 300_000L
        if (action == "clean") {
            repeat(121) { i ->
                val at = from + i * 10_000L
                val preview = "preview_${at}_startup_${at}_ctx"
                store.delete(LocalReplay.Ref(preview, at, archive = true))
            }
            if (dedicated) {
                files.names("q_").filter { it.contains("_startup_") }.forEach {
                    files.remove(it)
                    files.remove(LocalReplay.queueIndex(it))
                }
            }
            files.remove(pending)
            files.remove(LocalReplay.queueIndex(pending))
            store.release(pending)
            val buckets = if (dedicated) files.names("local_timeline_") else listOf(name)
            for (bucket in buckets) {
                val rows = org.json.JSONArray(String(files.read(bucket) ?: continue))
                if ((0 until rows.length()).all {
                    val row = rows.getJSONObject(it)
                    val key = row.optString("id")
                    row.optString("app") == app && (key == "usage-$id" || dedicated && key.startsWith("usage-$id-"))
                }) files.remove(bucket)
            }
            RecordingSettings(context).localReplay = false
            check(files.names("replayposition_").isEmpty())
            files.remove(marker)
            return "Removed synthetic startup records."
        }
        check(action in setOf("run", "bookmark", "resume", "pinch", "sparse", "touch", "held"))
        if (action == "bookmark") RecordingSettings(context).localReplay = true
        val saved = if (action == "resume") checkNotNull(ReplayCheckpoint.read(files, System.currentTimeMillis())) else null
        if (saved != null) check(ReplayPlayer.rememberedAt(saved.key) == null)
        val began = android.os.Process.getStartUptimeMillis()
        val launch = SystemClock.uptimeMillis()
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            var first = 0L
            var second = 0L
            var previous: android.graphics.Bitmap? = null
            fun findPlay() = views().firstOrNull {
                val tag = (it.tag as? String)?.takeIf { tag -> tag.endsWith(":play") }?.removeSuffix(":play")
                (tag == "card:usage-$id" || sparse && tag?.startsWith("card:usage-$id-") == true) &&
                    it.contentDescription?.contains(if (saved == null) "播放時段回放" else "續播時段回放") == true
            }
            if (action == "touch" || action == "held") {
                check(dedicated)
                return timedPeriodTap(activity, ::findPlay, began, if (action == "held") 320L else 45L)
            }
            val play = waitFor(::findPlay)
            val card = onMain { views().single { it.tag == play.tag.toString().removeSuffix(":play") } }
            if (saved != null) check(ReplayPlayer.rememberedAt(saved.key) == 570_000L && saved.fraction == .5)
            val playerField = MainActivity::class.java.getDeclaredField("inlineReplay").apply { isAccessible = true }
            var firstTime: Long? = null
            val draw = android.view.ViewTreeObserver.OnDrawListener {
                val view = descendants(card).filterIsInstance<ScreenshotCanvas>().firstOrNull()
                val bitmap = (view?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                if (bitmap != null && bitmap !== previous && second == 0L) {
                    previous = bitmap
                    if (first == 0L) {
                        first = SystemClock.uptimeMillis()
                        firstTime = (playerField.get(activity) as? ReplayPlayer)?.currentAt()
                    } else second = SystemClock.uptimeMillis()
                }
            }
            val click = onMain {
                card.viewTreeObserver.addOnDrawListener(draw)
                SystemClock.uptimeMillis().also { check(play.performClick()) }
            }
            if (sparse) {
                waitFor { (first > 0 && descendants(card).filterIsInstance<SeekBar>().any { it.max == 1000 }).takeIf { it } }
                onMain { card.viewTreeObserver.removeOnDrawListener(draw) }
                check(firstTime == from + 470_000L)
                return "Only 48/60 eligible. Process to launch=${launch-began}ms card=${click-began}ms first=${first-began}ms clickToFirst=${first-click}ms."
            }
            waitFor { (second > 0 && descendants(card).filterIsInstance<SeekBar>().any { it.max == 32_000 }).takeIf { it } }
            // Queued captures count before pairing as well. Once acknowledged,
            // a new process should see only the saved copy.
            val queued = (0..120).count { i ->
                val at = from + i * 10_000L
                files.size("q_${at}_startup_${at}_ctx") > 0
            }
            onMain {
                card.viewTreeObserver.removeOnDrawListener(draw)
                val labels = descendants(card).filterIsInstance<TextView>()
                    .filter { it.isShown && it.text.contains("尚未上傳") }.map { it.text.toString() }.toList()
                check(labels == if (queued > 0) listOf("$queued 個尚未上傳") else emptyList())
            }
            if (action == "bookmark") {
                onMain {
                    val player = playerField.get(activity) as ReplayPlayer
                    player.pauseForDetails()
                    val seek = descendants(card).filterIsInstance<SeekBar>().single()
                    check(seek.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                        android.os.Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 16125f) }))
                    check(player.currentAt() == from + 570_000L)
                    player.dismiss()
                }
                ReplayCheckpoint.writer.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS)
                files.read(pending)?.let { bytes ->
                    check(files.names("replayposition_").isEmpty())
                    val entry = JournalQueue.Entry(pending, org.json.JSONObject(String(bytes)))
                    JournalQueue(files) { error("Could not save synthetic picture") }.acknowledge(entry, allowSavedCopy = true)
                    check(files.size(pending) == 0L && files.size("preview_${stamp}_startup_${stamp}_ctx") > 0L)
                }
                val point = checkNotNull(ReplayCheckpoint.read(files, System.currentTimeMillis()))
                check(point.offset == 570_000L && point.fraction == .5)
                return "Saved encrypted position at 16125ms and closed the card."
            }
            if (saved != null) {
                check(firstTime == from + 570_000L) { "First drawn picture differed from saved position: ${firstTime?.minus(from)}" }
                return "Another process opened the saved picture at capture 58/121."
            }
            val times = "Process to launch=${launch-began}ms card=${click-began}ms first=${first-began}ms second=${second-began}ms clickToFirst=${first-click}ms."
            if (action != "pinch") return times
            val canvas = onMain { descendants(card).filterIsInstance<ScreenshotCanvas>().single() }
            val seek = onMain { descendants(card).filterIsInstance<SeekBar>().single() }
            val center = onMain {
                val visible = android.graphics.Rect()
                check(canvas.hasWindowFocus() && canvas.getGlobalVisibleRect(visible))
                val pos = IntArray(2).also(canvas::getLocationOnScreen)
                floatArrayOf(pos[0] + canvas.width / 2f, pos[1] + canvas.height / 2f, canvas.width.toFloat())
            }
            val before = onMain { seek.progress }
            val pinchStart = SystemClock.uptimeMillis()
            pinch(center, .095f, .40f)
            val wall = SystemClock.uptimeMillis() - pinchStart
            val advanced = onMain {
                check(canvas.enlarged && (playerField.get(activity) as ReplayPlayer).isPlaying())
                seek.progress - before
            }
            check(advanced > 0)
            waitFor { (canvas.enlarged && seek.progress > before + advanced + 250).takeIf { it } }
            return "$times Pinch including idle sync=${wall}ms, playhead advanced=${advanced}ms, still enlarged after another 250ms."
        } finally { onMain { activity.finish() } }
    }

    // Time the visible card and the first submitted picture frame separately.
    // Neither timing is sampled by the general 75 ms state poll.
    private fun timedPeriodTap(activity: Activity, find: () -> View?, began: Long, hold: Long): String {
        val root = activity.window.decorView
        val ready = java.util.concurrent.CountDownLatch(1)
        val submitted = java.util.concurrent.CountDownLatch(1)
        var cardAt = 0L
        var drawn = 0L
        var committed = 0L
        var indexed = 0L
        val listener = android.view.ViewTreeObserver.OnPreDrawListener {
            if (cardAt == 0L) {
                val card = find()
                if (card != null && card.getGlobalVisibleRect(android.graphics.Rect())) {
                    cardAt = SystemClock.uptimeMillis()
                    root.viewTreeObserver.registerFrameCommitCallback { ready.countDown() }
                }
            } else if (drawn == 0L && views().filterIsInstance<ScreenshotCanvas>().any {
                    it.drawable != null && it.getGlobalVisibleRect(android.graphics.Rect())
                }) {
                drawn = SystemClock.uptimeMillis()
                root.viewTreeObserver.registerFrameCommitCallback {
                    committed = SystemClock.uptimeMillis()
                    submitted.countDown()
                }
            }
            if (indexed == 0L && cardAt > 0 && views().filterIsInstance<SeekBar>().any { it.max == 32_000 && it.isEnabled }) {
                indexed = SystemClock.uptimeMillis()
            }
            true
        }
        onMain {
            check(root.isHardwareAccelerated)
            root.viewTreeObserver.addOnPreDrawListener(listener)
            root.invalidate()
        }
        try {
            check(ready.await(10, java.util.concurrent.TimeUnit.SECONDS)) { "No visible playable card" }
            val card = onMain { checkNotNull(find()) }
            val bounds = onMain {
                android.graphics.Rect().also { check(card.hasWindowFocus() && card.getGlobalVisibleRect(it)) }
            }
            val down = SystemClock.uptimeMillis()
            fun send(action: Int): Long {
                val time = SystemClock.uptimeMillis()
                val event = MotionEvent.obtain(down, time, action, bounds.left + bounds.width() * .3f, bounds.exactCenterY(), 0)
                try { test.sendPointerSync(event) } finally { event.recycle() }
                return time
            }
            send(MotionEvent.ACTION_DOWN)
            SystemClock.sleep(hold)
            val up = send(MotionEvent.ACTION_UP)
            check(submitted.await(6, java.util.concurrent.TimeUnit.SECONDS)) {
                "No picture after tap, original card attached=${onMain { card.isAttachedToWindow }}"
            }
            check(drawn >= up && committed >= drawn)
            waitFor { views().filterIsInstance<SeekBar>().firstOrNull { indexed > 0 && it.max == 32_000 && it.progress > 0 } }
            return "Uptime offsets (ms) card=${cardAt-began} down=${down-began} up=${up-began} picture=${drawn-began} " +
                "submitted=${committed-began} releaseToCommit=${committed-up} releaseToIndex=${indexed-up}"
        } finally { onMain { root.viewTreeObserver.removeOnPreDrawListener(listener) } }
    }

    /** A full 256-capture run. Read, decrypt and decode a synthetic image for each capture. */
    fun denseReplay(legacy: Boolean, progressiveFirst: Boolean, sparse: Boolean, tail: Boolean, middle: Boolean, varied: Boolean): String {
        val context = test.targetContext
        check(context.packageName == "tw.skyhong.pocketlog.sandbox")
        val connection = CredentialStore(context).load()
        check(connection == null || android.net.Uri.parse(connection.endpoint).host == "127.0.0.1") { "Sandbox must use loopback" }
        val files = PrivateFiles(context)
        val name = "synthetic_" + java.util.UUID.randomUUID()
        val source = android.graphics.Bitmap.createBitmap(1080, 2424, android.graphics.Bitmap.Config.ARGB_8888)
        val bytes = try {
            val canvas = android.graphics.Canvas(source)
            canvas.drawColor(0xfffaf8f2.toInt())
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xff243c32.toInt()
                textSize = 34f
            }
            repeat(30) { canvas.drawText("Synthetic replay  $it    0123456789", 48f, 52f + it * 78f, paint) }
            java.io.ByteArrayOutputStream().also {
                check(source.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it))
            }.toByteArray()
        } finally { source.recycle() }
        check(bytes.size <= RecordingRules.MAX_IMAGE_BYTES) { "Synthetic JPEG too large: ${bytes.size}" }
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var dialog: ReplayPlayer? = null
        try {
            if (legacy) return legacyStart(activity, files, name + "_", bytes, progressiveFirst, sparse, tail, middle)
            val samples = List(if (varied) 32 else 1) { i ->
                val (format, pixels) = if (varied) sample(i) else "jpeg" to bytes
                files.write("${name}_$i", pixels)
                format to pixels.size
            }
            val frames = List(256) { i ->
                val index = i % samples.size
                ReplayFrame("dense-$i", i * 10_000L, "09:00:00", "Synthetic", onPhone = true) { edge ->
                    val data = checkNotNull(files.read("${name}_$index"))
                    try { ContextImage.decodeReplay(data, 0, samples[index].first, edge) } finally { data.fill(0) }
                }
            }
            onMain {
                dialog = ReplayPlayer(activity, "合成資料", { true }, { _, _ -> frames }, "無回放",
                    initialSpeed = ReplaySpeed.QUADRUPLE).also { it.show() }
            }
            val view = waitFor { views().filterIsInstance<ScreenshotCanvas>().firstOrNull { it.drawable != null && it.width > 0 } }
            val seek = waitFor { views().filterIsInstance<SeekBar>().firstOrNull { it.isEnabled && it.max == 65750 } }
            val play = button("播放")
            var previous: android.graphics.Bitmap? = null
            var changes = 0
            var longest = 0L
            var last = 0L
            val draw = android.view.ViewTreeObserver.OnDrawListener {
                val bitmap = (view.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                if (bitmap != null && bitmap !== previous) {
                    previous = bitmap
                    changes++
                    val now = SystemClock.uptimeMillis()
                    longest = maxOf(longest, now - last)
                    last = now
                }
            }
            val start = onMain {
                previous = (view.drawable as android.graphics.drawable.BitmapDrawable).bitmap
                view.viewTreeObserver.addOnDrawListener(draw)
                last = SystemClock.uptimeMillis()
                check(play.performClick())
                last
            }
            while (onMain { seek.progress < seek.max }) {
                check(SystemClock.uptimeMillis() - start < 60_000)
                SystemClock.sleep(20)
            }
            return onMain {
                view.viewTreeObserver.removeOnDrawListener(draw)
                check(changes > 0 && play.contentDescription == "重新播放")
                "Synthetic 4x: ${samples.size} inputs ${samples.minOf { it.second }}..${samples.maxOf { it.second }} bytes, 65750ms in ${SystemClock.uptimeMillis() - start}ms, $changes changes, longest draw gap ${longest}ms"
            }
        } finally {
            onMain { dialog?.dismiss(); activity.finish() }
            files.names("${name}_").forEach(files::remove)
        }
    }

    /** A separate random namespace keeps synthetic records out of the sync queue. */
    private fun legacyStart(activity: Activity, files: PrivateFiles, namespace: String, jpeg: ByteArray, progressiveFirst: Boolean, sparse: Boolean, tail: Boolean, middle: Boolean): String {
        val sandbox = object : JournalFiles {
            override fun names(prefix: String) = files.names(namespace + prefix).map { it.removePrefix(namespace) }
            override fun size(name: String) = files.size(namespace + name)
            override fun write(name: String, clear: ByteArray) = files.write(namespace + name, clear)
            override fun read(name: String) = files.read(namespace + name)
            override fun remove(name: String) = files.remove(namespace + name)
        }
        val now = System.currentTimeMillis()
        val from = now - 1_200_000
        val offset = when { middle -> 60; tail -> 119; else -> 0 }
        val encoded = java.util.Base64.getEncoder().encodeToString(jpeg)
        val host = onMain { android.widget.LinearLayout(activity).also {
            activity.addContentView(it, ViewGroup.LayoutParams(-1, -2))
        } }
        val card = org.json.JSONObject().put("id", "visit").put("app", "synthetic")
            .put("start_ms", from).put("end_ms", now + 1)
        fun run(progressive: Boolean): String {
            val legacyIndex = LocalReplay.LegacyIndex()
            val replay = LocalReplay(sandbox, legacyIndex)
            fun frame(moment: ReplayMoment) = ReplayFrame(moment.local!!.name, moment.at, "09:00", "Synthetic", onPhone = true) { edge ->
                replay.picture(moment.local, null, from, now + 1, card, System.currentTimeMillis(), edge)
            }
            var first = 0L
            var controls = 0L
            var second = 0L
            var last: android.graphics.Bitmap? = null
            val finished = java.util.concurrent.atomic.AtomicLong()
            val count = java.util.concurrent.atomic.AtomicInteger()
            lateinit var player: ReplayPlayer
            val draw = android.view.ViewTreeObserver.OnDrawListener {
                if (controls == 0L && descendants(host).filterIsInstance<SeekBar>().any { it.isEnabled && it.isShown }) {
                    controls = SystemClock.uptimeMillis()
                }
                val canvas = descendants(host).filterIsInstance<ScreenshotCanvas>().firstOrNull()
                val bitmap = (canvas?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                if (bitmap != null && bitmap !== last && second == 0L) {
                    last = bitmap
                    if (first == 0L) first = SystemClock.uptimeMillis() else second = SystemClock.uptimeMillis()
                }
            }
            fun mount(scope: org.json.JSONObject) = onMain {
                player = ReplayPlayer(activity, "合成資料", { true }, { poster, partial ->
                    val batch: (List<ReplayMoment>) -> Unit = { partial(it.map(::frame)) }
                    val list = replay.index(from, now + 1, now, null, scope, emptyList(), if (progressive) null else from,
                        playable = if (progressive) batch else null, preview = { poster(frame(it)) })
                    count.set(list.size)
                    check(list.size == if (sparse) 2 else 121)
                    finished.set(SystemClock.uptimeMillis())
                    list.map(::frame)
                }, "無回放", startPlaying = true, initialSpeed = ReplaySpeed.NORMAL)
                host.viewTreeObserver.addOnDrawListener(draw)
                SystemClock.uptimeMillis().also { player.showIn(host) {} }
            }
            val day = org.json.JSONObject().put("cards", org.json.JSONArray().put(org.json.JSONObject(card.toString())))
            val began = SystemClock.uptimeMillis()
            var start = 0L
            fun open(data: org.json.JSONObject) {
                check(data.getJSONArray("cards").getJSONObject(0).getBoolean("phone_replay"))
                check(start == 0L)
                start = mount(data.getJSONArray("cards").getJSONObject(0))
            }
            try {
                val full = LocalTimeline(sandbox, legacyIndex).render(from, now + 1, day, onPlayable = if (progressive) ::open else null)
                if (start == 0L) open(full)
                val lastAt = if (sparse) from + (offset + 1) * 10_000L else now
                check(full.getJSONArray("cards").getJSONObject(0).getLong("phone_last_ms") == lastAt)
                val deadline = start + 45_000L
                while (onMain { second == 0L || finished.get() == 0L }) {
                    if (SystemClock.uptimeMillis() > deadline) error(onMain {
                        "Legacy startup timed out. progressive=$progressive count=${count.get()} attached=${host.isAttachedToWindow} " +
                            "playing=${player.isPlaying()} first=${first > 0L} second=${second > 0L} complete=${finished.get() > 0L}"
                    })
                    SystemClock.sleep(50)
                }
                check(controls >= start)
                if (progressive) check(controls < finished.get() && second < finished.get())
                return "dayToMount=${start-began}ms first=${first-start}ms controls=${controls-start}ms " +
                    "second=${second-start}ms scan=${finished.get()-start}ms dayToSecond=${second-began}ms"
            } finally {
                if (start != 0L) onMain { host.viewTreeObserver.removeOnDrawListener(draw); player.dismiss() }
            }
        }
        try {
            repeat(121) { i ->
                val at = from + i * 10_000L
                val eligible = !sparse || i in offset..offset + 1
                val app = if (eligible) "synthetic" else "other"
                val body = org.json.JSONObject().put("id", "sample-$i").put("at_ms", at).put("app", app)
                    .put("image_consent", true).put("screenshot", org.json.JSONObject().put("format", "jpeg").put("base64", encoded))
                val envelope = org.json.JSONObject().put("destination", "local").put("path", "/v1/observations").put("body", body)
                sandbox.write("q_${at}_sample_${at}_ctx", envelope.toString().toByteArray())
            }
            val samples = listOf(progressiveFirst, !progressiveFirst).joinToString(". ") {
                (if (it) "Progressive " else "Full scan ") + run(it)
            }
            return "Synthetic legacy JPEG ${jpeg.size} bytes, sparse=$sparse, offset=$offset. $samples."
        } finally {
            sandbox.names("").forEach(sandbox::remove)
            onMain { (host.parent as ViewGroup).removeView(host) }
        }
    }

    /** Count actual changes at draw time without reading pixels or recording individual times. */
    private fun checkFastPlayback(view: ScreenshotCanvas, seek: SeekBar) {
        selectSpeed("縮時 4×")
        var previous: android.graphics.Bitmap? = null
        var changes = 0
        val draw = android.view.ViewTreeObserver.OnDrawListener {
            val bitmap = (view.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            if (bitmap != null && bitmap !== previous) {
                previous = bitmap
                changes++
            }
        }
        val play = button("播放")
        val (start, before) = onMain {
            previous = (view.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            view.viewTreeObserver.addOnDrawListener(draw)
            check(play.performClick())
            SystemClock.uptimeMillis() to seek.progress
        }
        SystemClock.sleep(2000)
        val result = onMain {
            view.viewTreeObserver.removeOnDrawListener(draw)
            val elapsed = SystemClock.uptimeMillis() - start
            val advanced = seek.progress - before
            if (play.contentDescription == "暫停") play.performClick()
            check(changes > 0 && advanced > 0) { "Fast playback did not advance" }
            "4x sample: $elapsed ms wall, $advanced ms playhead, $changes bitmap changes at draw."
        }
        test.sendStatus(1, Bundle().apply { putString("stream", "$result\n") })
        selectSpeed("縮時 1×")
    }

    fun verifyTalkBack(canvas: ScreenshotCanvas, checkMinutes: Boolean = false): String {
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
        focus(canvas)
        until("picture focus") { focused()?.contentDescription?.startsWith("回放畫面，") == true }
        // Standard injected taps skip Android’s touch-exploration filter. This CTS test API feeds TalkBack itself.
        val inject = UiAutomation::class.java.getMethod("injectInputEventToInputFilter", InputEvent::class.java)
        fun stroke(x: Float, y: Float) {
            val start = SystemClock.uptimeMillis()
            fun send(action: Int) {
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try { inject.invoke(automation, event) } finally { event.recycle() }
            }
            send(MotionEvent.ACTION_DOWN); SystemClock.sleep(45); send(MotionEvent.ACTION_UP)
        }
        fun activateControl(label: String, target: View = button(label)) {
            onMain { target.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id, null) }
            until("Off-screen control: $label") { onMain { target.getGlobalVisibleRect(android.graphics.Rect()) } }
            // Android exposes the PopupMenu row as a focusable container, with
            // its label and selection state on separate descendants.
            fun named(node: AccessibilityNodeInfo): Boolean = node.contentDescription == label || node.text == label ||
                (0 until node.childCount).any { node.getChild(it)?.let(::named) == true }
            // TalkBack can assign its initial dialog focus after the first focus
            // event. Require a stable target for a full double-tap interval.
            until("control not focused: $label") {
                if (focused()?.let(::named) != true) focus(target)
                SystemClock.sleep(android.view.ViewConfiguration.getDoubleTapTimeout().toLong() + 100)
                focused()?.let(::named) == true && onMain { target.isAccessibilityFocused }
            }
            val bounds = onMain { android.graphics.Rect().also { check(target.getGlobalVisibleRect(it)) } }
            stroke(bounds.exactCenterX(), bounds.exactCenterY())
            SystemClock.sleep(72)
            stroke(bounds.exactCenterX(), bounds.exactCenterY())
        }
        button("暫停")
        mark("Opening the period started playback with touch exploration enabled")
        val seek = waitFor { views().filterIsInstance<SeekBar>().firstOrNull { it.contentDescription == "回放進度" } }
        if (checkMinutes) {
            val stored = onMain { seek.stateDescription }
            val descriptions = mutableSetOf<String>()
            repeat(12) {
                onMain {
                    descriptions.add(seek.createAccessibilityNodeInfo().stateDescription.toString())
                    check(seek.stateDescription == stored) { "Query wrote back to the progress control" }
                    check(canvas.contentDescription == "回放畫面，播放中")
                }
                SystemClock.sleep(120)
            }
            check(descriptions.size >= 2 && descriptions.all { it.contains("共") })
            mark("12 progress node queries returned current positions without updating the stored description")
        }
        activateControl("暫停")
        button("播放")
        activateControl("播放")
        button("暫停")
        onMain {
            val node = canvas.createAccessibilityNodeInfo()
            check(node.actionList.any { it.id == R.id.replay_describe && it.label.toString().startsWith("朗讀擷取時間") })
            check(canvas.performAccessibilityAction(R.id.replay_describe, null))
        }
        until("On-demand description while playing") {
            onMain { views().filterIsInstance<TextView>().any { it.accessibilityLiveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE &&
                it.text.startsWith("回放畫面，") && it.text.contains(Regex("[0-9]{2}:[0-9]{2}:[0-9]{2}，.+")) } }
        }
        button("暫停")
        mark("Current picture description available on demand during playback")
        activateControl("暫停")
        button("播放")
        mark("TalkBack double tap played and paused the replay")
        if (checkMinutes) {
            val stamp = waitFor { views().firstOrNull { it.contentDescription == "跳至時間" } }
            activateControl("跳至時間", stamp)
            val minutes = waitFor { views().filterIsInstance<android.widget.ListView>().firstOrNull { it.count == 20 } }
            val (label, row) = onMain { minutes.adapter.getItem(1).toString() to minutes.getChildAt(1 - minutes.firstVisiblePosition) }
            activateControl(label, row)
            until("Minute selection did not reach the first picture in the second minute") {
                onMain { !minutes.isAttachedToWindow && seek.progress == 2000 && stamp.createAccessibilityNodeInfo().stateDescription == "$label，2 個尚未上傳" }
            }
            focus(stamp)
            until("Minute menu is no longer accessible") {
                focused()?.let { it.canOpenPopup() && it.contentDescription == "跳至時間" && it.stateDescription == "$label，2 個尚未上傳" } == true
            }
            mark("TalkBack opened the capture time and selected the second minute")
        }
        val before = onMain { seek.progress }
        onMain { seek.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null) }
        until("progress did not move forward") { onMain { seek.progress } > before }
        until("progress has no spoken position") { onMain { seek.stateDescription?.toString().orEmpty() }.contains("共") }
        mark("TalkBack scroll moved the progress and updated the accessible elapsed time")
        val paused = onMain { seek.progress }
        activateControl("下一張")
        until("Next picture while paused") { onMain { seek.progress == (paused / 1000 + 1) * 1000 } }
        val stepped = onMain { seek.progress }
        val speed = button("1× ▾")
        activateControl("播放速度 縮時 1×", speed)
        val menu = waitFor { views().filterIsInstance<android.widget.ListView>().firstOrNull { it.count == 5 } }
        val reading = onMain {
            val labels = descendants(menu).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            check(labels.containsAll(ReplaySpeed.entries.map { it.description }))
            val choice = descendants(menu).filterIsInstance<TextView>().first { it.text == "慢讀 · 每張 2 秒" }
            menu.getChildAt(menu.getPositionForView(choice) - menu.firstVisiblePosition)
        }
        activateControl("慢讀 · 每張 2 秒", reading)
        until("Speed selection did not update position and label") {
            onMain { !menu.isAttachedToWindow && speed.contentDescription == "播放速度 慢讀 · 每張 2 秒" && seek.progress == stepped * 2 }
        }
        focus(speed)
        until("Service cannot identify the playback speed menu") {
            focused()?.let { it.canOpenPopup() && it.contentDescription == "播放速度 慢讀 · 每張 2 秒" } == true
        }
        activateControl("全螢幕")
        val exit = button("結束全螢幕")
        until("Full screen lost the selected picture or speed") {
            onMain {
                val screen = descendants(exit.rootView)
                exit.hasWindowFocus() && screen.filterIsInstance<ScreenshotCanvas>().any { it.drawable != null } &&
                    screen.filterIsInstance<SeekBar>().any { it.progress == stepped * 2 } &&
                    screen.any { it.contentDescription == "播放速度 慢讀 · 每張 2 秒" }
            }
        }
        activateControl("結束全螢幕", exit)
        until("Full screen did not dismiss") { onMain { !exit.isAttachedToWindow } }
        until("Full screen lost paused position") { onMain { seek.progress == stepped * 2 } }
        until("Accessibility focus did not return to full screen button") { focused()?.contentDescription == "全螢幕" }
        mark("TalkBack stepped forward, chose reading speed and returned from full screen at the same picture")
        onMain { canvas.performAccessibilityAction(R.id.replay_zoom, null) }
        until("zoom action") { onMain { canvas.enlarged } }
        onMain { canvas.performAccessibilityAction(R.id.replay_zoom, null) }
        until("fit action") { onMain { !canvas.enlarged } }
        mark("TalkBack custom action zoomed in and back to fit")
        activateControl("放大畫面")
        until("Zoom button did not magnify") { onMain { canvas.enlarged } }
        activateControl("縮回全圖")
        until("Fit button did not reset zoom") { onMain { !canvas.enlarged } }
        activateControl("查看畫面資訊")
        val remove = waitFor { views().filterIsInstance<Button>().firstOrNull {
            it.contentDescription?.endsWith("刪除這張回放畫面") == true
        } }
        focus(remove)
        val expectedLabel = if (onMain { remove.isEnabled }) "刪除這張回放畫面" else "上傳完成後才能刪除這張回放畫面"
        until("Delete label not available to service") { focused()?.contentDescription == expectedLabel }
        activateControl("關閉")
        until("Picture information did not close") { onMain { !remove.isAttachedToWindow } }
        mark("TalkBack activated zoom and fit, opened picture information and focused its delete control")
        val opener = onMain {
            views().single { it.tag?.toString()?.startsWith("card:") == true && it.contentDescription?.startsWith("收合時段回放") == true }
        }
        activateControl("收合時段回放")
        until("TalkBack did not collapse the player") { onMain { !canvas.isAttachedToWindow } }
        until("Original period card did not regain accessibility focus") { onMain { opener.isAccessibilityFocused } }
        until("Accessibility service did not receive the restored card label") {
            focused()?.contentDescription?.toString()?.let { it.contains("播放時段回放") } == true
        }
        check(bound())
        return "TalkBack was active throughout. Play/pause, progress, zoom action and focus return passed."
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
