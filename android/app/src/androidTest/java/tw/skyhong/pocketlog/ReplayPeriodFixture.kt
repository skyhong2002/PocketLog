package tw.skyhong.pocketlog

import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.time.ZonedDateTime
import java.util.concurrent.FutureTask

/** 45 分縮成 10 秒, or the plain words for less than a minute. */
internal val CONDENSED = Regex("縮時播放|(\\d+ 小時)?( ?\\d+ 分)?縮成 .+秒")

/** Disposable emulator only. Render a real period card and open encrypted synthetic captures. */
internal class ReplayPeriodFixture(private val test: Instrumentation) {
    private fun <T> main(block: () -> T): T {
        val task = FutureTask(block)
        test.runOnMainSync(task)
        return try { task.get() } catch (error: java.util.concurrent.ExecutionException) {
            // Inlined helpers report line numbers past the end of the file. List the callers too, with the reason.
            val lines = error.cause?.stackTrace?.filter { it.fileName == "ReplayPeriodFixture.kt" }?.take(5)?.map { it.lineNumber }
            throw IllegalStateException("Period fixture lines $lines: ${error.cause?.message}", error.cause)
        }
    }

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(views(view.getChildAt(i)))
    }

    // A known segment replaces the general play button. Exercise only the visible target.
    // While the player is open its own close button is the only control that ends playback.
    private fun playback(card: View): View = (views(card).singleOrNull {
        it.visibility == View.VISIBLE && (it.tag == "${card.tag}:play" || it.tag == "${card.tag}:primary")
    } ?: views(card).single { it.isShown && it.contentDescription == "收合時段回放" }).also { check(it.isClickable && it.isEnabled) }

    private fun checkLargePicture() {
        val original = Bitmap.createBitmap(1440, 3200, Bitmap.Config.ARGB_8888)
        try {
            original.eraseColor(android.graphics.Color.WHITE)
            Canvas(original).drawText("Garden notes", 80f, 320f, Paint().apply { textSize = 42f })
            val budget = (Runtime.getRuntime().maxMemory() / 96).coerceIn(1_000_000L, 3_000_000L)
            for ((format, codec) in listOf("jpeg" to Bitmap.CompressFormat.JPEG, "webp" to Bitmap.CompressFormat.WEBP_LOSSLESS)) {
                val stream = java.io.ByteArrayOutputStream()
                val prefix = if (format == "webp") 13 else 0
                stream.write(ByteArray(prefix))
                check(original.compress(codec, 88, stream))
                val bytes = stream.toByteArray()
                for (edge in listOf(96, 160)) {
                    val cover = ContextImage.decodeReplay(bytes, prefix, format, edge)
                    try { check(cover.height <= edge && cover.width in 1..edge) } finally { cover.recycle() }
                }
                val picture = ContextImage.decodeReplay(bytes, prefix, format, 2560)
                try {
                    val pixels = picture.width.toLong() * picture.height
                    check(picture.height <= 2560 && pixels <= budget && picture.byteCount <= budget * 4)
                    check(pixels >= minOf(2560L * 1152, budget) * 99 / 100) {
                        "$format scaled to ${picture.width}x${picture.height} with $budget pixels available"
                    }
                    test.sendStatus(1, android.os.Bundle().apply {
                        putString("stream", "$format replay ${picture.width}x${picture.height}, ${picture.byteCount} bytes, budget $budget pixels\n")
                    })
                } finally { picture.recycle() }
            }
        } finally { original.recycle() }
    }

    private fun note(step: Int): JSONObject {
        val image = Bitmap.createBitmap(400, 760, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(0xfffaf8f2.toInt())
        paint.color = 0xff265845.toInt()
        canvas.drawRect(0f, 0f, 400f, 166f, paint)
        paint.color = 0xffffffff.toInt()
        paint.textSize = 19f
        canvas.drawText("週末計畫   /   花園筆記", 28f, 59f, paint)
        paint.textSize = 34f
        canvas.drawText("春季播種清單", 28f, 123f, paint)
        listOf("鬆土和施肥", "準備育苗盤", "浸泡種子", "播種與覆土", "澆水", "記錄發芽日期").forEachIndexed { i, text ->
            val y = 226f + i * 74f
            paint.color = if (i < step) 0xff447e56.toInt() else 0xffdddcd3.toInt()
            canvas.drawCircle(43f, y - 8, 14f, paint)
            paint.color = 0xff243c32.toInt()
            paint.textSize = 23f
            canvas.drawText(text, 78f, y, paint)
            paint.color = 0xffdeded8.toInt()
            canvas.drawRect(28f, y + 27, 372f, y + 28, paint)
        }
        return try { checkNotNull(ContextImage.encode(image)) } finally { image.recycle() }
    }

    private fun cancelOfflineShortcut() {
        val settings = RecordingSettings(test.targetContext)
        val saved = settings.localReplay
        val recording = settings.enabled
        fun visible() = android.view.inspector.WindowInspector.getGlobalWindowViews()
            .asSequence().flatMap(::views).filter { it.isShown }
        test.waitForIdleSync()
        main { check(visible().single { it.contentDescription == "回放與相簿" }.performClick()) }
        test.waitForIdleSync()
        main {
            val label = if (saved) "離線回放 · 已開啟" else "離線回放 · 未開啟"
            val menu = visible().filterIsInstance<android.widget.ListView>().single { it.adapter.count == 3 }
            val option = views(menu).filterIsInstance<TextView>().single { it.text == label }
            check(menu.getPositionForView(option) == 2)
            check(menu.performItemClick(menu.getChildAt(2 - menu.firstVisiblePosition), 2, menu.adapter.getItemId(2)))
        }
        test.waitForIdleSync()
        main {
            val title = if (saved) "關閉離線回放？" else "開啟離線回放？"
            check(visible().filterIsInstance<TextView>().any { it.text == title })
            check(visible().filterIsInstance<android.widget.Button>().single { it.text == "取消" }.performClick())
        }
        test.waitForIdleSync()
        check(settings.localReplay == saved && settings.enabled == recording)
    }

    private fun cancelEmptyDayShortcut(activity: MainActivity, snapshot: JSONObject) {
        val settings = RecordingSettings(activity)
        check(!settings.localReplay)
        val recording = settings.enabled
        val slot = main {
            val page = MainActivity::class.java.getDeclaredField("page").apply { isAccessible = true }.get(activity) as LinearLayout
            page.removeAllViews()
            val slot = Ui(activity).column(page)
            val render = MainActivity::class.java.getDeclaredMethod("renderTimeline", LinearLayout::class.java, JSONObject::class.java,
                java.lang.Boolean.TYPE).apply { isAccessible = true }
            snapshot.put("offline", true)
            for (complete in listOf(null, false, true)) {
                slot.removeAllViews()
                val day = JSONObject(snapshot.toString()).put("phone_scan_complete", complete)
                render.invoke(activity, slot, day, false)
                val labels = views(slot).filterIsInstance<TextView>().map { it.text.toString() }.toList()
                check(("確認回放中" in labels) == (complete == false))
                check(("設定離線回放" in labels) == (complete == true))
                check((TimelineReading.noPhoneReplay(false) in labels) == (complete == true))
                check(TimelineReading.NO_REPLAY_NOTE !in labels)
            }
            // Give the same shortcut once per day, even if a picture is available.
            slot.removeAllViews()
            val available = JSONObject(snapshot.toString()).put("phone_scan_complete", true)
            available.getJSONArray("cards").getJSONObject(0).put("phone_replay", true)
            render.invoke(activity, slot, available, false)
            val labels = views(slot).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            check(TimelineReading.noPhoneReplay(false) !in labels && labels.any { it.startsWith("待傳畫面可直接播放") })
            slot
        }
        test.waitForIdleSync()
        main {
            check(views(slot).filterIsInstance<android.widget.Button>().single { it.text == "設定離線回放" && it.isShown }.performClick())
        }
        test.waitForIdleSync()
        main {
            val dialog = android.view.inspector.WindowInspector.getGlobalWindowViews().single { root ->
                views(root).filterIsInstance<TextView>().any { it.text == "開啟離線回放？" }
            }
            check(views(dialog).filterIsInstance<TextView>().any { it.text.contains("只適用於之後擷取的截圖") })
            check(views(dialog).filterIsInstance<android.widget.Button>().single { it.text == "取消" }.performClick())
        }
        test.waitForIdleSync()
        check(!settings.localReplay && settings.enabled == recording)
    }

    private fun checkUnreadableCard(activity: android.app.Activity, parent: LinearLayout, period: JSONObject,
                                    files: PrivateFiles, file: String) {
        val at = period.getLong("start_ms")
        val single = JSONObject(period.toString()).put("id", "unreadable").put("end_ms", at + 49_000L)
            .put("phone_last_ms", at)
        fun buildCard() = main {
            val render = MainActivity::class.java.getDeclaredMethod("timelineBlock", List::class.java).apply { isAccessible = true }
            val loaded = MainActivity::class.java.getDeclaredField("loaded").apply { isAccessible = true }
            val before = loaded.get(activity)
            loaded.set(activity, JSONObject().put("offline", true).put("phone_scan_complete", true))
            try { (render.invoke(activity, listOf(single)) as View).also { parent.addView(it, 0, Ui(activity).lp()) } }
            finally { loaded.set(activity, before) }
        }
        var card = buildCard()
        fun labels() = views(card).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }.toList()
        fun open(repaired: Boolean) {
            main { check(playback(card).performClick()) }
            val by = SystemClock.uptimeMillis() + 5000
            while (!main {
                if (repaired) views(card).filterIsInstance<ScreenshotCanvas>().any { it.drawable != null }
                else "重試" in labels() && views(card).none { it.contentDescription == "暫停" }
            }) {
                check(SystemClock.uptimeMillis() < by) { "Missing card result (repaired=$repaired)" }
                SystemClock.sleep(30)
            }
            main { check(playback(card).performClick()) }
            test.waitForIdleSync()
        }
        val original = checkNotNull(files.read(file))
        try {
            test.waitForIdleSync()
            main { check(labels().any { it.startsWith("離線畫面 ") }) }
            files.write(file, byteArrayOf(1, 2))
            open(repaired = false)
            main {
                check("上次無法讀取" in labels())
                parent.removeView(card)
            }
            card = buildCard()
            test.waitForIdleSync()
            main {
                check("上次無法讀取" in labels())
                check(card.contentDescription.contains("上次無法讀取") && playback(card).contentDescription.endsWith("重試播放時段回放"))
                check(labels().none { it.contains("續播") || it.startsWith("離線畫面 ") })
            }
        } finally {
            try { files.write(file, original) } finally { original.fill(0) }
        }
        open(repaired = true)
        main {
            check(labels().any { it.startsWith("離線畫面 ") })
            check(labels().none { it.contains("上次無法讀取") })
            check(!playback(card).contentDescription.contains("重試播放"))
            parent.removeView(card)
        }
        card = buildCard()
        test.waitForIdleSync()
        main {
            check(labels().any { it.startsWith("離線畫面 ") })
            check(!playback(card).contentDescription.contains("重試播放"))
            parent.removeView(card)
        }
    }

    fun run(talkBack: Boolean): String {
        val ctx = test.targetContext
        check(android.os.Build.HARDWARE in setOf("ranchu", "goldfish") && ctx.packageName == "tw.skyhong.pocketlog.sandbox")
        check(CredentialStore(ctx).load() == null)
        if (!talkBack) checkLargePicture()
        val files = PrivateFiles(ctx)
        val now = ZonedDateTime.now()
        val latest = now.minusMinutes(30)
        val start = latest.withMinute(if (latest.minute < 30) 0 else 30).withSecond(0).withNano(0).toInstant().toEpochMilli()
        val end = start + 20 * 60_000
        val replay = LocalReplay(files)
        check(replay.candidates(start, end, System.currentTimeMillis()).isEmpty())
        val connection = Credentials("https://127.0.0.1:1", RecordingRules.digest(java.util.UUID.randomUUID().toString()))
        val app = "org.example.notes"
        val queue = JournalQueue(files) { error("Fixture dropped") }
        val saved = mutableListOf<String>()
        val destination = JournalQueue.destination(connection)
        fun pending() = queue.entries(connection).filter {
            it.data.optString("destination") == destination &&
                it.data.optJSONObject("body")?.optString("id") in setOf("demo-22", "demo-23", "landscape-0", "landscape-1", "older-queued")
        }
        val notes = List(7, ::note)
        var replacement: android.app.Activity? = null
        val activity = test.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            if (!talkBack) cancelOfflineShortcut()
            for (i in 0 until 24) {
                val at = start + i * 50_000L
                val body = JSONObject().put("id", "demo-$i").put("app", app).put("at_ms", at)
                    .put("image_consent", true).put("replay_consent", i == 22).put("screenshot", notes[i / 4])
                if (i < 22) {
                    val name = "q_${at}_demo_${at}_ctx"
                    saved.add(name.replaceFirst("q_", "preview_"))
                    replay.save(name, JSONObject().put("destination", JournalQueue.destination(connection)).put("body", body))
                } else queue.enqueue(connection, "/v1/observations", body, at, saveLocalReplay = i == 23)
            }
            check(pending().size == 2)
            val period = JSONObject().put("id", "garden").put("app", app).put("start_ms", start).put("end_ms", end)
                .put("category", "learning").put("source", "user").put("title", "整理花園筆記").put("summary", "安排週末的播種工作")
            // An upgrade can leave a corrupt queue envelope next to an
            // independently encrypted, still readable copy of the same capture.
            if (!talkBack) {
                val broken = saved.first().replaceFirst("preview_", "q_")
                check(files.size(broken) == 0L)
                try {
                    files.write(broken, byteArrayOf(0))
                    val at = System.currentTimeMillis()
                    val item = replay.index(start, start + 1, at, destination, period, emptyList(), null, preview = null).single()
                    val ref = checkNotNull(item.local)
                    check(ref.name == broken && item.unsynced && !item.removable)
                    val image = checkNotNull(replay.picture(ref, destination, start, start + 1, period, at, 512))
                    try { check(image.width > 0 && image.height > 0) } finally { image.recycle() }
                } finally { files.remove(broken) }
                val header = saved.first() + "meta"
                val original = checkNotNull(files.read(header))
                try {
                    files.write(header, JSONObject().put("app", app).put("destination", destination).toString().toByteArray())
                    val at = System.currentTimeMillis()
                    val item = replay.index(start, start + 1, at, destination, period, emptyList(), null, preview = null).single()
                    check(item.at == start && item.local?.archive == true)
                    checkNotNull(replay.picture(checkNotNull(item.local), destination, start, start + 1, period, at, 512)).recycle()
                } finally {
                    try { files.write(header, original) } finally { original.fill(0) }
                }
            }
            val snapshot = JSONObject().put("cards", org.json.JSONArray().put(period))
            if (!talkBack) cancelEmptyDayShortcut(activity as MainActivity, JSONObject(snapshot.toString()))
            val date = TimelineMath.journalDay(java.time.Instant.ofEpochMilli(start).atZone(now.zone))
            val dayFrom = TimelineMath.dayStart(date, now.zone)
            val dayTo = minOf(TimelineMath.dayStart(date.plusDays(1), now.zone), System.currentTimeMillis())
            val path = "/v1/timeline?from_ms=$dayFrom&to_ms=$dayTo"
            val scopeKey = TimelineCacheScope.forPath(path)
            val cache = JournalSnapshotCache(files, destination)
            try {
                CredentialStore(ctx).save(connection)
                cache.completeRead(snapshot, scopeKey, System.currentTimeMillis())
                val initial = checkNotNull(SyncEngine.dayPreview(ctx, path, connection))
                check(SyncEngine.dayPreview(ctx, path, connection.copy(token = "0".repeat(64))) == null)
                val preview = LocalTimeline(files).render(dayFrom, dayTo, initial, destination = destination)
                val preloaded = preview.getJSONArray("cards").getJSONObject(0)
                check(preloaded.getString("id") == "garden" && preloaded.getBoolean("phone_replay"))
            } finally {
                CredentialStore(ctx).clear()
                files.remove(cache.name(scopeKey))
            }
            LocalTimeline(files).render(start, end, snapshot, destination = destination)
            check(period.getBoolean("phone_replay")) { "Offline period has no replay hint" }
            val card = main {
                fun field(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
                val page = field("page").get(activity) as LinearLayout
                page.removeAllViews()
                field("credentials").set(activity, connection)
                val replayKey = MainActivity::class.java.getDeclaredMethod("replayKey",
                    java.lang.Long.TYPE, java.lang.Long.TYPE, JSONObject::class.java).apply { isAccessible = true }
                val scope = JSONObject().put("screen_derived", true).put("replay_day_end_ms", end)
                fun key(until: Long) = replayKey.invoke(activity, start, until, scope)
                check(key(start + 60_000) == key(start + 120_000))
                scope.remove("replay_day_end_ms")
                check(key(start + 60_000) != key(start + 120_000))
                scope.put("id", "growing")
                val bookmark = key(end)
                check(bookmark == key(end + 120_000))
                scope.put("replay_part_origin", start).put("replay_part_index", 1)
                fun second(length: Long) = replayKey.invoke(activity, start + length / 2, start + length, scope)
                check(second(2_700_000) == second(2_760_000))
                scope.remove("replay_part_origin")
                scope.remove("replay_part_index")
                scope.put("id", "different")
                check(bookmark != key(end + 120_000))
                val method = MainActivity::class.java.getDeclaredMethod("timelineBlock", List::class.java).apply { isAccessible = true }
                val initial = field("loaded").get(activity)
                field("loaded").set(activity, JSONObject().put("local_preview", true))
                // A cached server flag alone must never offer Play while offline or still probing.
                val empty = JSONObject(period.toString()).put("phone_replay", false).put("has_replay", true)
                empty.remove("phone_first_ms")
                empty.remove("phone_last_ms")
                fun verifyDetailsOnly(showOfflineHint: Boolean = false) {
                    val unavailable = method.invoke(activity, listOf(empty)) as View
                    check(unavailable.isClickable && unavailable.contentDescription.contains("開啟活動詳情"))
                    check(!unavailable.contentDescription.contains("播放時段回放"))
                    check(unavailable.contentDescription.contains("離線無畫面") == showOfflineHint)
                    check(views(unavailable).filterIsInstance<TextView>().any { it.text == "離線無畫面" } == showOfflineHint)
                    check(views(unavailable).none { it.tag == "${unavailable.tag}:play" || it.tag == "${unavailable.tag}:primary" })
                }
                verifyDetailsOnly()
                val offline = JSONObject().put("offline", true)
                field("loaded").set(activity, offline)
                verifyDetailsOnly()
                offline.put("phone_scan_complete", false)
                empty.put("protected_screen", true)
                verifyDetailsOnly()
                empty.remove("protected_screen")
                empty.remove("has_replay")
                val checking = method.invoke(activity, listOf(JSONObject(empty.toString()))) as View
                check(playback(checking).contentDescription.contains("查找並播放這個時段的回放"))
                check(!checking.contentDescription.contains("離線無畫面"))
                check(views(checking).filterIsInstance<TextView>().any { it.text == "確認回放中" })
                check(checking.isClickable && checking.contentDescription.endsWith("開啟活動詳情"))
                empty.put("has_replay", true)
                offline.put("phone_scan_complete", true)
                verifyDetailsOnly(showOfflineHint = true)
                empty.remove("has_replay")
                verifyDetailsOnly()
                empty.put("has_replay", false)
                verifyDetailsOnly()
                empty.put("has_replay", true).put("end_ms", start - 2 * RecordingRules.RAW_TTL)
                    .put("start_ms", start - 3 * RecordingRules.RAW_TTL)
                verifyDetailsOnly()
                val verified = method.invoke(activity, listOf(period)) as View
                check(verified.contentDescription.contains("離線畫面，最早 ") && verified.contentDescription.contains("，最晚 "))
                check(views(verified).filterIsInstance<TextView>().any { it.text == "有離線畫面" })
                val few = JSONObject(period.toString()).put("phone_sparse", true)
                val sparse = method.invoke(activity, listOf(few)) as View
                check(views(sparse).filterIsInstance<TextView>().any { it.text == "離線畫面較少" })
                check(sparse.contentDescription.contains("離線畫面較少，最早 ") && sparse.contentDescription.contains("，最晚 "))
                val gap = method.invoke(activity, listOf(JSONObject(period.toString()).put("phone_gap", true))) as View
                check(views(gap).filterIsInstance<TextView>().any { it.text == "離線有空檔" })
                check(gap.contentDescription.contains("離線有空檔，最早 ") && gap.contentDescription.contains("，最晚 "))
                val pair = listOf(start, end - 1).mapIndexed { i, at ->
                    JSONObject(period.toString()).put("id", "part-$i").put("source", "app_only")
                        .put("start_ms", start + i * 600_000L).put("end_ms", start + (i + 1) * 600_000L)
                        .put("phone_first_ms", at).put("phone_last_ms", at).put("phone_candidate_limit", 1)
                }
                val grouped = method.invoke(activity, pair) as View
                check(views(grouped).filterIsInstance<TextView>().any { it.text == "離線畫面較少" })
                check(grouped.contentDescription.contains("離線畫面較少，最早 "))
                pair.first().put("phone_candidate_limit", 30).put("phone_time_gap", true)
                val interrupted = method.invoke(activity, pair) as View
                check(views(interrupted).filterIsInstance<TextView>().any { it.text == "離線有空檔" })
                val clipped = JSONObject(period.toString()).put("phone_first_ms", start + 120_000)
                val partial = method.invoke(activity, listOf(clipped)) as View
                check(views(partial).filterIsInstance<TextView>().single { it.text.startsWith("離線畫面 ") }.text.contains("–"))
                // Open the actual encrypted period through the unverified path
                // with no stale probe, time bounds or server availability flags.
                val card = if (talkBack) verified else checking
                field("loaded").set(activity, initial)
                Ui(activity).column(page).addView(card, Ui(activity).lp())
                card
            }
            test.waitForIdleSync()
            main {
                check(playback(card).height >= Ui(activity).dp(48))
                check(card.isClickable && card.contentDescription.endsWith("開啟活動詳情"))
                if (talkBack) {
                    if (!playback(card).isAccessibilityFocused) check(playback(card).performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))
                    check(playback(card).performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
                } else check(playback(card).performClick())
            }
            val deadline = SystemClock.uptimeMillis() + 10_000
            while (SystemClock.uptimeMillis() < deadline) {
                val ready = main {
                    val seek = views(card).filterIsInstance<SeekBar>().firstOrNull()
                    seek?.max == 24000 && seek.progress >= 500 &&
                        views(card).filterIsInstance<ScreenshotCanvas>().any { it.drawable != null }
                }
                if (ready) break
                SystemClock.sleep(50)
            }
            val picture = main {
                check(views(card).filterIsInstance<TextView>().any { it.isShown && it.text == "2 個尚未上傳" })
                views(card).filterIsInstance<ScreenshotCanvas>().single { it.drawable != null }
            }
            if (talkBack) {
                main {
                    check(views(card).filterIsInstance<SeekBar>().single().progress >= 500)
                    check(views(card).any { it.isShown && it.contentDescription == "暫停" })
                    check(views(card).any { it.isShown && it.contentDescription == "下一張" })
                }
                return GalleryInteractionCheck(test).verifyTalkBack(picture, checkMinutes = true)
            }
            main {
                check(views(card).filterIsInstance<TextView>().none {
                    it.isShown && (it.text == "有離線畫面" || it.text == "安排週末的播種工作")
                })
                val info = picture.createAccessibilityNodeInfo()
                check(info.actionList.any { it.id == R.id.replay_describe && it.label == "朗讀擷取時間、App 與活動說明" })
                check(picture.performAccessibilityAction(R.id.replay_describe, null))
                check(views(card).none { it.contentDescription == "刪除這張回放畫面" })
                check(views(card).none { it.isShown && it.contentDescription == "重試載入其他回放畫面" })
            }
            test.waitForIdleSync()
            fun playBounds() = android.graphics.Rect().also { bounds ->
                val button = views(card).single { it.contentDescription in listOf("播放", "暫停") }
                check(button.getGlobalVisibleRect(bounds))
            }
            // The quarter labels occupy the top 16 dp, above the track.
            fun labelInk(seek: SeekBar): Int {
                val strip = Bitmap.createBitmap(seek.width, Ui(activity).dp(16), Bitmap.Config.ARGB_8888)
                return try {
                    seek.draw(Canvas(strip))
                    val pixels = IntArray(strip.width * strip.height)
                    strip.getPixels(pixels, 0, strip.width, 0, 0, strip.width, strip.height)
                    pixels.count { it ushr 24 != 0 }
                } finally { strip.recycle() }
            }
            val running = main {
                check(views(card).filterIsInstance<TextView>().any {
                    it.accessibilityLiveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE &&
                        it.text.matches(Regex("回放畫面，[0-9]{2}:[0-9]{2}:[0-9]{2}，Notes。活動說明，整理花園筆記，安排週末的播種工作"))
                }) { "No on-demand picture announcement" }
                check(views(card).any { it.contentDescription == "暫停" })
                // The picture steps keep their place beside the jumps during playback.
                check(views(card).count { it.isShown && it.contentDescription in listOf("上一張", "下一張") } == 2)
                for ((action, delta) in listOf("倒退" to -5000, "快轉" to 5000)) {
                    val button = views(card).single { it.contentDescription == "回放$action 5 秒" } as TextView
                    check(button.isShown && button.text.toString() == "${if (delta < 0) "−5" else "+5"} 秒")
                    check(button.stateDescription == null)
                }
                val collapse = views(card).single { it.contentDescription == "收合時段回放" }
                val caption = views(card).filterIsInstance<TextView>().single { it.text == "2 個尚未上傳" }
                fun top(view: View) = IntArray(2).also { view.getLocationOnScreen(it) }[1]
                check(top(caption) in top(collapse) until top(picture) && caption.lineCount == 1) {
                    "Width=${picture.width}, density=${picture.resources.displayMetrics.density}, caption=${caption.paint.measureText("999 個尚未上傳")}, collapse=${top(collapse)}, stamp=${top(caption)}, stage=${top(picture)}, lines=${caption.lineCount}"
                }
                val output = Bitmap.createBitmap(card.width, card.height, Bitmap.Config.ARGB_8888)
                card.draw(Canvas(output))
                File(ctx.getExternalFilesDir(null), "synthetic-period.png").outputStream().use {
                    check(output.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                output.recycle()
                val before = playBounds()
                val row = views(card).single { it.tag == ReplayPlayer.CONTROLS_TAG }
                val bounds = android.graphics.Rect().also { check(row.getGlobalVisibleRect(it)) }
                check(kotlin.math.abs(before.centerX() - bounds.centerX()) <= 1)
                val seek = views(card).filterIsInstance<SeekBar>().single()
                val playingInk = labelInk(seek)
                picture.performClick()
                check(labelInk(seek) == playingInk) { "Pause alone revealed the capture minutes" }
                check(seek.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, android.os.Bundle().apply {
                    putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 12000f)
                }))
                before
            }
            test.waitForIdleSync()
            SystemClock.sleep(350)
            main {
                check(running == playBounds()) { "Pause moved the transport from $running to ${playBounds()}" }
                val seek = views(card).filterIsInstance<SeekBar>().single()
                check(seek.progress == 12000)
                check(views(card).filterIsInstance<android.widget.Button>().any {
                    it.isShown && it.text == "重試載入" && it.lineCount == 1 && it.contentDescription == "重試載入其他回放畫面" && it.tooltipText == it.contentDescription &&
                        it.width >= Ui(activity).dp(48) && it.height >= Ui(activity).dp(48)
                })
                val transport = views(card).single { it.tag == ReplayPlayer.CONTROLS_TAG }
                val collapse = views(card).single { it.contentDescription == "收合時段回放" }
                for (view in listOf(collapse, picture, transport)) {
                    val visible = android.graphics.Rect()
                    check(view.getGlobalVisibleRect(visible) && visible.height() == view.height) {
                        "Inline viewport clips ${view.javaClass.simpleName}: ${visible.height()} of ${view.height}"
                    }
                }
                check(views(card).count { it.isShown && it.contentDescription in listOf("上一張", "下一張") } == 2)
            }
            // Five playback seconds here span five pictures, or 250 seconds of capture time.
            val tooltip = main {
                val forward = views(card).single { it.contentDescription == "回放快轉 5 秒" }
                check(forward.performLongClick()) { "Jump control did not consume the long press" }
                forward.tooltipText
            }
            test.waitForIdleSync()
            main {
                check(android.view.inspector.WindowInspector.getGlobalWindowViews().any { window ->
                    views(window).filterIsInstance<TextView>().any { it.isShown && it.text == tooltip }
                }) { "Jump destination tooltip missing" }
                check(views(card).filterIsInstance<SeekBar>().single().progress == 12000)
                fun jump(label: String, index: Int) {
                    val button = views(card).single { it.contentDescription == label }
                    val time = java.time.Instant.ofEpochMilli(start + index * 50_000L).atZone(now.zone)
                        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
                    check(button.tooltipText == "$label，目標擷取時間 $time")
                    check(button.createAccessibilityNodeInfo().stateDescription == "目標擷取時間 $time")
                    check((button as TextView).text.toString().endsWith(" 秒")) { "Jump label mixes two kinds of time: ${button.text}" }
                    check(button.performClick())
                    check(views(card).filterIsInstance<TextView>().single { it.text == "目標 $time" }.isShown)
                    check(views(card).filterIsInstance<SeekBar>().single().progress == index * 1000)
                }
                jump("回放快轉 5 秒", 17)
                jump("回放倒退 5 秒", 12)
            }
            // A vertical drag that curves sideways should still scroll the surrounding list.
            // Exercise the real parent, including its opportunity to intercept the first move.
            main {
                val scroll = generateSequence(picture.parent) { it.parent }.filterIsInstance<android.widget.ScrollView>().first()
                val seek = views(card).filterIsInstance<SeekBar>().single()
                val y = scroll.scrollY
                val bounds = android.graphics.Rect()
                check(picture.getGlobalVisibleRect(bounds))
                val origin = IntArray(2)
                scroll.getLocationOnScreen(origin)
                val now = SystemClock.uptimeMillis()
                fun move(action: Int, dx: Float, dy: Float) {
                    val motion = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action,
                        bounds.exactCenterX() - origin[0] + dx * bounds.width(),
                        bounds.exactCenterY() - origin[1] + dy * bounds.height(), 0)
                    try { check(scroll.dispatchTouchEvent(motion)) } finally { motion.recycle() }
                }
                val sign = if (scroll.canScrollVertically(1)) -1f else 1f
                move(MotionEvent.ACTION_DOWN, 0f, 0f)
                move(MotionEvent.ACTION_MOVE, .02f, .08f * sign)
                move(MotionEvent.ACTION_MOVE, .13f, .12f * sign)
                move(MotionEvent.ACTION_MOVE, .22f, .21f * sign)
                move(MotionEvent.ACTION_CANCEL, .22f, .21f * sign)
                check(scroll.scrollY != y && seek.progress == 12000) { "List gesture moved playhead or failed to scroll" }
                scroll.scrollTo(0, y)
                val pausedInk = labelInk(seek)
                move(MotionEvent.ACTION_DOWN, 0f, 0f)
                move(MotionEvent.ACTION_MOVE, .16f, .06f)
                move(MotionEvent.ACTION_MOVE, .25f, .16f)
                check(scroll.scrollY == y && seek.progress in 17900..18100) { "Picture gesture lost to list" }
                fun hasHint() = views(card).filterIsInstance<TextView>().any { it.isShown && it.text.endsWith("上移可微調") }
                check(hasHint())
                check(labelInk(seek) > pausedInk) { "Scrub did not reveal capture minutes" }
                val beforeFine = seek.progress
                move(MotionEvent.ACTION_MOVE, .25f, -.28f)
                check(seek.progress == beforeFine)
                check(views(card).filterIsInstance<TextView>().any { it.isShown && it.text.startsWith("微調 · ") })
                move(MotionEvent.ACTION_MOVE, 0f, -.28f)
                check(seek.progress in beforeFine - 1520..beforeFine - 1480)
                val afterFine = seek.progress
                move(MotionEvent.ACTION_MOVE, 0f, 0f)
                check(seek.progress == afterFine && !hasHint())
                check(views(card).filterIsInstance<TextView>().none { it.isShown && it.text.startsWith("微調 · ") })
                move(MotionEvent.ACTION_MOVE, -.25f, 0f)
                check(seek.progress in afterFine - 6020..afterFine - 5980)
                move(MotionEvent.ACTION_UP, -.25f, 0f)
                check(labelInk(seek) == pausedInk) { "Scrub left capture minutes visible" }
                move(MotionEvent.ACTION_DOWN, 0f, 0f)
                move(MotionEvent.ACTION_MOVE, .1f, 0f)
                check(!hasHint())
                move(MotionEvent.ACTION_UP, .1f, 0f)
                check(seek.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, android.os.Bundle().apply {
                    putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 12000f)
                }))
            }
            // A missed tap on the transport must not activate the enclosing card.
            main {
                val label = views(card).filterIsInstance<TextView>().single { it.text.matches(CONDENSED) }
                val bounds = android.graphics.Rect()
                label.getDrawingRect(bounds)
                (card as ViewGroup).offsetDescendantRectToMyCoords(label, bounds)
                val now = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val tap = MotionEvent.obtain(now, now, action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
                    try { check(card.dispatchTouchEvent(tap)) } finally { tap.recycle() }
                }
            }
            test.waitForIdleSync()
            main {
                check(picture.isAttachedToWindow)
                check(views(card).single { it.contentDescription == "查看畫面資訊" }.performClick())
            }
            test.waitForIdleSync()
            main {
                val dialog = android.view.inspector.WindowInspector.getGlobalWindowViews().single { view ->
                    views(view).filterIsInstance<TextView>().any { it.text == "畫面資訊" }
                }
                check(views(dialog).filterIsInstance<TextView>().any { it.text.startsWith("回放畫面，") && it.text.contains("Notes。活動說明，整理花園筆記，安排週末的播種工作") && it.text.contains("重新開啟 App") &&
                    it.text.contains("點倍速選「慢讀」") && it.text.contains("長按可查看目標擷取時間") })
                val delete = views(dialog).filterIsInstance<android.widget.Button>().single { it.text == "刪除這張" }
                check(delete.isEnabled && delete.createAccessibilityNodeInfo().contentDescription == "刪除這張回放畫面")
                check(views(dialog).filterIsInstance<TextView>().single { it.text == "關閉" }.performClick())
            }
            test.waitForIdleSync()
            main {
                val stamp = views(card).single { it.contentDescription == "跳至時間" }
                val node = stamp.createAccessibilityNodeInfo()
                check(node.canOpenPopup() && node.isClickable && node.stateDescription?.endsWith("，2 個尚未上傳") == true)
                check(stamp.width >= Ui(activity).dp(48) && stamp.height >= Ui(activity).dp(48))
                check(views(stamp).filterIsInstance<TextView>().any { it.text.contains("▾") } && stamp.performClick())
            }
            test.waitForIdleSync()
            main {
                val menu = android.view.inspector.WindowInspector.getGlobalWindowViews()
                    .flatMap { views(it).filterIsInstance<android.widget.ListView>().toList() }.single { it.count == 20 }
                // The first picture in minute one is at 01:40. Skip 00:50,
                // which belongs to the same minute as the first picture.
                val time = java.time.Instant.ofEpochMilli(start + 100_000L).atZone(now.zone)
                    .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
                check(menu.adapter.getItem(1).toString() == time)
                check(menu.performItemClick(menu.getChildAt(1), 1, menu.adapter.getItemId(1)))
            }
            test.waitForIdleSync()
            main {
                val seek = views(card).filterIsInstance<SeekBar>().single()
                check(seek.progress == 2000 && views(card).any { it.contentDescription == "播放" })
                check(seek.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                    android.os.Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 12000f) }))
            }
            val restoredTime = SystemClock.uptimeMillis() + 5000
            while (!main { views(card).any { it.contentDescription == "放大畫面" && it.isEnabled } }) {
                check(SystemClock.uptimeMillis() < restoredTime)
                SystemClock.sleep(40)
            }
            main {
                val zoom = views(card).single { it.contentDescription == "放大畫面" }
                check(zoom.performClick() && picture.enlarged && zoom.contentDescription == "縮回全圖")
                val pan = views(card).single { it.contentDescription == "向下查看" }
                val center = checkNotNull(picture.viewport())
                check(pan.isShown && pan.performClick() && checkNotNull(picture.viewport()).y > center.y)
                check(pan.isEnabled && pan.performClick() && !pan.isEnabled)
                check(views(card).single { it.contentDescription == "向上查看" }.isEnabled)
                check(zoom.performClick() && !picture.enlarged && !pan.isShown)
            }
            val controls = GalleryInteractionCheck(test)
            val position = main { views(card).filterIsInstance<SeekBar>().single().progress }
            val original = main { (picture.drawable as android.graphics.drawable.BitmapDrawable).bitmap }
            controls.selectSpeed("慢讀 · 每張 2 秒")
            main {
                val seek = views(card).filterIsInstance<SeekBar>().single()
                check(views(card).filterIsInstance<TextView>().any { it.isShown && it.text == "每張 2 秒" })
                check(views(card).filterIsInstance<TextView>().any { it.isShown && it.text == "慢讀 ▾" })
                check(seek.max == 48000 && seek.progress == position * 2 && (picture.drawable as android.graphics.drawable.BitmapDrawable).bitmap === original)
                val index = ((seek.progress + 5000) / 2000).coerceAtMost(23)
                val time = java.time.Instant.ofEpochMilli(start + index * 50_000L).atZone(now.zone)
                    .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
                val forward = views(card).single { it.contentDescription == "回放快轉 5 秒" }
                check(forward.createAccessibilityNodeInfo().stateDescription == "目標擷取時間 $time")
                check((forward as TextView).text.toString() == "+5 秒")
                check(forward.lineCount == 1 && forward.layout.getLineWidth(0) <= forward.width - forward.paddingLeft - forward.paddingRight)
            }
            controls.selectSpeed("縮時 1×")
            main {
                val seek = views(card).filterIsInstance<SeekBar>().single()
                check(views(card).filterIsInstance<TextView>().any { it.isShown && it.text.matches(CONDENSED) })
                check(seek.max == 24000 && seek.progress == position && (picture.drawable as android.graphics.drawable.BitmapDrawable).bitmap === original)
            }
            // Preserve the actual part of the image being read across both changes of window.
            val initial = main {
                picture.toggleZoom()
                check(picture.performAccessibilityAction(android.R.id.accessibilityActionScrollDown, null))
                check(views(card).single { it.contentDescription == "全螢幕" }.performClick())
                checkNotNull(picture.viewport())
            }
            fun windows() = android.view.inspector.WindowInspector.getGlobalWindowViews().asSequence().flatMap(::views)
            val until = SystemClock.uptimeMillis() + 5_000
            while (SystemClock.uptimeMillis() < until && !main {
                windows().filterIsInstance<ScreenshotCanvas>().any { it !== picture && it.width > 0 && it.enlarged }
            }) SystemClock.sleep(50)
            test.waitForIdleSync()
            fun checkRetryNotice(root: View, expected: Boolean) {
                val info = views(root).single { it.contentDescription == "查看畫面資訊" } as android.widget.ImageButton
                val paused = views(root).any { it.isShown && it.contentDescription == "播放" }
                val dot = expected && !paused
                val notice = if (dot) "尚未確認是否有其他畫面，可重試載入" else null
                check(info.createAccessibilityNodeInfo().stateDescription == notice)
                check((info.drawable is android.graphics.drawable.LayerDrawable) == dot)
                val retry = views(root).filterIsInstance<android.widget.ImageButton>().singleOrNull {
                    it.isShown && it.contentDescription == "重試載入其他回放畫面"
                }
                check((retry != null) == (expected && paused))
                if (retry != null) {
                    check(retry.tooltipText == retry.contentDescription && retry.isClickable)
                    check(retry.width >= Ui(activity).dp(48) && retry.height >= Ui(activity).dp(48))
                    check(retry.parent === info.parent && retry.right <= info.left && retry.top == info.top)
                    check(info.paddingTop == info.paddingBottom && retry.paddingTop == retry.paddingBottom)
                    check(info.height == retry.height && info.bottom == retry.bottom)
                }
            }
            fun retryFromInfo() {
                test.waitForIdleSync()
                main {
                    // The inline player behind both dialogs retains its own retry.
                    val retry = windows().filterIsInstance<android.widget.Button>().singleOrNull {
                        it.id == android.R.id.button2 && it.isShown && it.contentDescription == "重試載入其他回放畫面"
                    }
                    checkNotNull(retry) { "Missing picture information retry" }
                    val message = retry.rootView.findViewById<TextView>(android.R.id.message)
                    check(message.text.contains("回放清單未更新。點「重試載入」可查詢其他畫面，不會重新上傳截圖。"))
                    check(retry.text == "重試載入" && retry.performClick())
                }
            }
            fun tapControl(bounds: android.graphics.Rect) {
                val down = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val tap = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
                    try { test.sendPointerSync(tap) } finally { tap.recycle() }
                }
                test.waitForIdleSync()
            }
            fun verify(expected: ScreenshotCanvas.Viewport, actual: ScreenshotCanvas.Viewport) {
                check(expected.scale == actual.scale && kotlin.math.abs(expected.y - actual.y) < .02f &&
                    kotlin.math.abs(expected.x - actual.x) < .02f) { "Viewport changed: $expected to $actual" }
            }
            val panUp = main {
                val large = windows().filterIsInstance<ScreenshotCanvas>().single { it !== picture && it.enlarged }
                check(large.stateDescription == "放大至 250%")
                verify(initial, checkNotNull(large.viewport()))
                val up = views(large.rootView).single { it.contentDescription == "向上查看" }
                android.graphics.Rect().also { check(up.getGlobalVisibleRect(it)) }
            }
            // Use touch, since a keyboard-focused control should stay visible.
            tapControl(panUp)
            val changed = main {
                val large = windows().filterIsInstance<ScreenshotCanvas>().single { it !== picture && it.enlarged }
                check(large.isInTouchMode)
                checkNotNull(large.viewport()).also { check(it.y < initial.y) }
            }
            val enlargedBounds = main {
                val large = windows().filterIsInstance<ScreenshotCanvas>().single { it !== picture && it.enlarged }
                android.graphics.Rect().also { check(large.getGlobalVisibleRect(it)) }
            }
            SystemClock.sleep(3800)
            main {
                val large = windows().filterIsInstance<ScreenshotCanvas>().single { it !== picture && it.enlarged }
                check(large.height > enlargedBounds.height() && large.height >= large.rootView.height * .9f) {
                    "Paused portrait did not expand from ${enlargedBounds.height()} to full height: ${large.height}"
                }
                check(views(large.rootView).none { it.isShown && it.contentDescription == "向下查看" })
                test.sendStatus(1, android.os.Bundle().apply {
                    putString("stream", "Paused enlarged portrait: ${enlargedBounds.height()} to ${large.height} px\n")
                })
            }
            tapControl(enlargedBounds)
            main {
                val root = windows().single { it.contentDescription == "結束全螢幕" }.rootView
                check(views(root).single { it.contentDescription == "向下查看" }.isShown)
                check(views(root).single { it.contentDescription == "播放" }.isShown)
                check(views(root).filterIsInstance<SeekBar>().single().progress == position)
                check(windows().single { it.contentDescription == "結束全螢幕" }.performClick())
            }
            test.waitForIdleSync()
            main {
                verify(changed, checkNotNull(picture.viewport()))
                check(views(card).single { it.contentDescription == "播放" }.performClick())
            }
            SystemClock.sleep(1350)
            main {
                check(views(card).filterIsInstance<SeekBar>().single().progress > position + 1000)
                verify(changed, checkNotNull(picture.viewport()))
                check(views(card).single { it.contentDescription == "暫停" }.performClick())
                picture.toggleZoom()
                check(views(card).single { it.contentDescription == "全螢幕" }.performClick())
            }
            test.waitForIdleSync()
            SystemClock.sleep(500)
            main {
                val large = windows().filterIsInstance<ScreenshotCanvas>().single { it !== picture && it.drawable != null }
                check(!large.enlarged)
                val root = large.rootView
                val title = views(root).filterIsInstance<TextView>().single { it.isShown && it.text == "整理花園筆記" }
                check(title.layout.getEllipsisCount(0) == 0)
                val count = views(root).filterIsInstance<TextView>().single { it.isShown && it.text == "2 個尚未上傳" }
                check(count.lineCount == 1 && count.layout.getEllipsisCount(0) == 0)
                val fullZoom = views(root).single { it.isShown && it.contentDescription == "放大畫面" }
                val top = IntArray(2)
                fullZoom.getLocationOnScreen(top)
                val bottom = top[1] + fullZoom.height
                large.getLocationOnScreen(top)
                check(bottom <= top[1])
                val insets = root.rootWindowInsets
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                val cutout = insets.getInsets(android.view.WindowInsets.Type.displayCutout())
                val close = views(root).single { it.contentDescription == "結束全螢幕，返回卡片" }
                check(close.tooltipText == close.contentDescription && views(root).none { it.contentDescription == "關閉回放" })
                val closeTop = IntArray(2).also(close::getLocationOnScreen)[1]
                check(closeTop == maxOf(bars.top, cutout.top))
                check(top[1] - closeTop == close.height && fullZoom.height == close.height) {
                    "Period caption did not fit in one safe row"
                }
                test.sendStatus(1, android.os.Bundle().apply {
                    putString("stream", "Portrait height=${root.height}, bars=${bars.top}, cutout=${cutout.top}, " +
                        "padding=${root.paddingTop}, close=$closeTop, picture=${top[1]}, height=${large.height}, " +
                        "caption focus=${views(root).single { it.contentDescription == "跳至時間" }.hasFocus()}\n")
                })
                check(views(root).none { it.contentDescription == "刪除這張回放畫面" })
                check(views(root).none { it is android.widget.Button && it.isShown && it.contentDescription == "重試載入其他回放畫面" })
                checkRetryNotice(root, true)
                val output = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(output))
                File(ctx.getExternalFilesDir(null), "synthetic-full.png").outputStream().use {
                    check(output.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                output.recycle()
                val play = views(root).single { it.contentDescription == "播放" }
                large.height to android.graphics.Rect().also { check(play.getGlobalVisibleRect(it)) }
            }.let { (before, bounds) ->
                val progressBeforeRetry = main {
                    val root = windows().single { it.contentDescription == "結束全螢幕" }.rootView
                    check(views(root).single { it.isShown && it.contentDescription == "重試載入其他回放畫面" }.performClick())
                    views(root).filterIsInstance<SeekBar>().single().progress
                }
                val retryDeadline = SystemClock.uptimeMillis() + 5000
                while (!main {
                    val root = windows().single { it.contentDescription == "結束全螢幕" }.rootView
                    check(views(root).filterIsInstance<SeekBar>().single().progress == progressBeforeRetry)
                    views(root).filterIsInstance<TextView>().any { it.isShown && it.text == "重試失敗" }
                }) {
                    check(SystemClock.uptimeMillis() < retryDeadline) { "No full-screen retry result" }
                    SystemClock.sleep(30)
                }
                tapControl(bounds)
                SystemClock.sleep(3800)
                main {
                    val large = windows().filterIsInstance<ScreenshotCanvas>().single { it !== picture }
                    check(large.height > before && large.height >= large.rootView.height * .9f) {
                        "Hidden controls still occupy space: $before to ${large.height} of ${large.rootView.height}"
                    }
                    check(large.performClick())
                    check(views(large.rootView).single { it.contentDescription == "結束全螢幕" }.performClick())
                }
            }
            controls.selectSpeed("縮時 2×")
            main {
                check(playback(card).performClick())
                check(playback(card).performClick())
            }
            val deadlineSpeed = SystemClock.uptimeMillis() + 5000
            while (!main { views(card).any { it.isShown && it.contentDescription == "播放速度 縮時 2×" } }) {
                check(SystemClock.uptimeMillis() < deadlineSpeed) { "Speed was reset on reopen" }
                SystemClock.sleep(50)
            }
            val last = pending().single { it.data.getJSONObject("body").getString("id") == "demo-23" }
            val lastDeadline = SystemClock.uptimeMillis() + 5000
            while (!main { views(card).filterIsInstance<SeekBar>().any { it.max == 24_000 } }) {
                check(SystemClock.uptimeMillis() < lastDeadline)
                SystemClock.sleep(50)
            }
            main {
                views(card).firstOrNull { it.contentDescription == "暫停" }?.performClick()
                check(views(card).filterIsInstance<SeekBar>().single().performAccessibilityAction(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, android.os.Bundle().apply {
                        putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 23_700f)
                    }))
            }
            while (!main { views(card).any { it.isEnabled && it.contentDescription in listOf("放大畫面", "縮回全圖") } }) {
                check(SystemClock.uptimeMillis() < lastDeadline) { "Pending picture not shown" }
                SystemClock.sleep(50)
            }
            main { check(views(card).single { it.contentDescription == "查看畫面資訊" }.performClick()) }
            test.waitForIdleSync()
            main { check(windows().any { it.contentDescription == "上傳完成後才能刪除這張回放畫面" && !it.isEnabled }) }
            saved.add(last.name.replaceFirst("q_", "preview_"))
            queue.acknowledge(last, allowSavedCopy = true)
            test.waitForIdleSync()
            main {
                check(views(card).filterIsInstance<TextView>().any { it.isShown && it.text == "1 個尚未上傳" })
                check(windows().any { it.contentDescription == "刪除這張回放畫面" && it.isEnabled })
                check(windows().filterIsInstance<android.widget.Button>().single { it.text == "關閉" }.performClick())
                check(views(card).filterIsInstance<SeekBar>().single().progress == 23_700)
            }
            // Server replay requested for the first picture, but the server has not
            // listed a validated replacement. Neither entry may assume one exists.
            val detail = main {
                val method = MainActivity::class.java.getDeclaredMethod("replayEntry", LinearLayout::class.java,
                    java.lang.Long.TYPE, java.lang.Long.TYPE, JSONObject::class.java).apply { isAccessible = true }
                val page = card.parent as LinearLayout
                method.invoke(activity, page, start + 22 * 50_000, end, null)
                views(page).filterIsInstance<ReplayEntryView>().single()
            }
            fun cover() = (views(detail).filterIsInstance<android.widget.ImageView>().first().drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            val coverDeadline = SystemClock.uptimeMillis() + 6000
            while (!main { cover() != null && detail.contentDescription.contains("尚未上傳") }) {
                check(SystemClock.uptimeMillis() < coverDeadline) { "Pending cover missing" }
                SystemClock.sleep(50)
            }
            val before = main { cover() }
            queue.acknowledge(pending().single())
            while (!main { cover() != null && cover() !== before && !detail.contentDescription.contains("尚未上傳") }) {
                check(SystemClock.uptimeMillis() < coverDeadline) { "Saved picture did not replace the removed cover" }
                SystemClock.sleep(50)
            }
            main { (detail.parent as ViewGroup).removeView(detail) }
            test.waitForIdleSync()
            main {
                check(views(card).filterIsInstance<TextView>().none { it.isShown && it.text.contains("尚未上傳") })
                check(views(card).filterIsInstance<SeekBar>().single().max == 23_000)
            }
            // A completed day lookup must leave the active player alone,
            // then replace the provisional card as soon as it collapses.
            val slot = main {
                val slot = card.parent as LinearLayout
                MainActivity::class.java.getDeclaredMethod("replaceTimeline", LinearLayout::class.java,
                    JSONObject::class.java, Function0::class.java).apply { isAccessible = true }
                    .invoke(activity, slot, snapshot, {})
                check(card.isAttachedToWindow && views(card).filterIsInstance<SeekBar>().single().max == 23_000)
                check(playback(card).performClick())
                slot
            }
            test.waitForIdleSync()
            val completeCard = main {
                val result = views(slot).single { it.tag == "card:garden" }
                check(result !== card && !card.isAttachedToWindow)
                val restored = views(result).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }.toList()
                check("有離線畫面" in restored && "安排週末的播種工作" in restored)
                val resume = restored.single { it.startsWith("續播 · 上次 ") }.removePrefix("續播 · 上次 ")
                val progress = views(result).filterIsInstance<android.widget.ProgressBar>().single { it.isShown }
                check(progress.progress in 90..99 && progress.width > 0 && !progress.isClickable)
                check("確認回放中" !in restored && playback(result).contentDescription.endsWith("續播時段回放，上次停在 $resume，已播 ${progress.progress}%"))
                val output = Bitmap.createBitmap(result.width, result.height, Bitmap.Config.ARGB_8888)
                result.draw(Canvas(output))
                File(ctx.getExternalFilesDir(null), "synthetic-offline-card.png").outputStream().use {
                    check(output.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                output.recycle()
                result
            }
            check(pending().isEmpty())
            // The old day still has both endpoints, but picture 22 was
            // removed during upload. Only playback knows about the gap.
            main { check(playback(completeCard).performClick()) }
            val settled = SystemClock.uptimeMillis() + 5000
            while (!main {
                views(completeCard).filterIsInstance<SeekBar>().any { it.max == 23_000 } &&
                    views(completeCard).filterIsInstance<ScreenshotCanvas>().any { it.drawable != null } &&
                    views(completeCard).filterIsInstance<TextView>().any { it.text == "1 處沒有記錄" }
            }) {
                check(SystemClock.uptimeMillis() < settled) { "Missing offline gap after upload" }
                SystemClock.sleep(30)
            }
            main {
                views(completeCard).firstOrNull { it.contentDescription == "暫停" }?.performClick()
                val seek = views(completeCard).filterIsInstance<SeekBar>().single()
                check(seek.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                    android.os.Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 12_000f) }))
            }
            val middleDeadline = SystemClock.uptimeMillis() + 5000
            while (!main { views(completeCard).any { it.isEnabled && it.contentDescription == "放大畫面" } }) {
                check(SystemClock.uptimeMillis() < middleDeadline) { "Missing picture before the gap" }
                SystemClock.sleep(30)
            }
            test.waitForIdleSync()
            main {
                val seek = views(completeCard).filterIsInstance<SeekBar>().single()
                val durations = views(completeCard).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }.toList()
                check("已播\n12 秒" in durations && "全長\n23 秒" in durations)
                check(seek.progress == 12_000 && seek.createAccessibilityNodeInfo().stateDescription.toString().contains("1 處沒有記錄"))
                check(views(completeCard).filterIsInstance<TextView>().any { it.isShown && it.text == "1 處沒有記錄" })
                // Picture 22 was removed. Its successor now starts at 22 of 23 seconds.
                val rail = Bitmap.createBitmap(seek.width, seek.height, Bitmap.Config.ARGB_8888)
                try {
                    seek.draw(Canvas(rail))
                    val x = seek.paddingLeft + (seek.width - seek.paddingLeft - seek.paddingRight) * 22 / 23
                    val y = seek.height - Ui(activity).dp(5)
                    check(rail.getPixel(x, y) ushr 24 != 0 && rail.getPixel(seek.width / 2, y) ushr 24 == 0) {
                        "Missing or misplaced offline gap marker"
                    }
                } finally { rail.recycle() }
                val output = Bitmap.createBitmap(completeCard.width, completeCard.height, Bitmap.Config.ARGB_8888)
                completeCard.draw(Canvas(output))
                File(ctx.getExternalFilesDir(null), "synthetic-gaps.png").outputStream().use {
                    check(output.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                output.recycle()
                // Seek away from the middle and close before a new bitmap can appear.
                check(seek.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                    android.os.Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 5000f) }))
                check(playback(completeCard).performClick())
                val labels = views(completeCard).filterIsInstance<TextView>().map { it.text.toString() }.toList()
                check("離線有空檔" in labels && "有離線畫面" !in labels)
                check(completeCard.contentDescription.contains("離線有空檔，最早 "))
                val resume = labels.single { it.startsWith("從 ") && it.endsWith(" 續播") }
                check(playback(completeCard).contentDescription.endsWith("${resume}時段回放"))
                check(views(completeCard).none { it is android.widget.ProgressBar })
            }
            checkUnreadableCard(activity, slot, period, files, saved.first())
            val long = JSONObject(period.toString()).put("id", "long").put("start_ms", end - 2_700_000L)
            val longerDay = JSONObject().put("cards", org.json.JSONArray().put(long))
            LocalTimeline(files).render(end - 2_700_000L, end, longerDay, destination = destination)
            check(long.getJSONArray("phone_parts").toString() == "[1]")
            // The old server list advertises part zero even though the
            // loopback destination is unavailable. Only part one is local.
            long.put("has_replay", true).put("replay_parts", org.json.JSONArray().put(0))
            fun rebuild(previous: View, checking: Boolean = false, firstPartOnly: Boolean = false,
                        extended: Boolean = false, many: Boolean = false, damaged: Boolean = false,
                        expiringAt: Long? = null) = main {
                val page = previous.parent as LinearLayout
                page.removeView(previous)
                val method = MainActivity::class.java.getDeclaredMethod("timelineBlock", List::class.java).apply { isAccessible = true }
                val loaded = MainActivity::class.java.getDeclaredField("loaded").apply { isAccessible = true }
                val before = loaded.get(activity)
                val input = if (expiringAt != null) JSONObject(long.toString()).apply {
                    val split = expiringAt - RecordingRules.RAW_TTL
                    put("id", "expiring")
                    put("start_ms", split - 1_350_000L)
                    put("end_ms", split + 1_350_000L)
                    put("replay_parts", org.json.JSONArray(listOf(0, 1)))
                    remove("phone_parts")
                    remove("phone_replay")
                    remove("phone_first_ms")
                    remove("phone_last_ms")
                } else if (damaged) JSONObject(long.toString()).apply {
                    put("id", "damaged")
                    put("start_ms", end - 7_200_000L)
                    put("phone_parts", org.json.JSONArray(listOf(0, 1, 2, 3)))
                    remove("replay_parts")
                } else if (many) JSONObject(long.toString()).apply {
                    put("id", "many")
                    put("start_ms", end - 14_400_000L)
                    put("phone_parts", org.json.JSONArray().put(7))
                    put("replay_parts", org.json.JSONArray((0..6).toList()))
                } else if (checking) JSONObject(long.toString()).apply {
                    remove("phone_parts")
                    remove("phone_replay")
                    remove("phone_first_ms")
                    remove("phone_last_ms")
                    if (extended) put("start_ms", end - 5_400_000L)
                    if (firstPartOnly) {
                        put("phone_replay", true)
                        put("phone_parts", org.json.JSONArray().put(0))
                    }
                } else long
                loaded.set(activity, JSONObject().put("offline", checking).put("local_preview", checking)
                    .put("phone_scan_complete", !checking))
                val fresh = try { method.invoke(activity, listOf(input)) as View } finally { loaded.set(activity, before) }
                page.addView(fresh, Ui(activity).lp())
                fresh
            }
            // A remote-only part crosses its retention cutoff with
            // the picker still open. It must not open an empty player.
            val expires = System.currentTimeMillis() + 2500L
            val expiring = rebuild(completeCard, expiringAt = expires)
            test.waitForIdleSync()
            fun expiringPrimary() = views(expiring).single { it.tag == "card:expiring:primary" } as TextView
            val beforeExpiry = main {
                check(views(expiring).single { it.tag == "card:expiring:choose" }.performClick())
                expiringPrimary().text.toString()
            }
            test.waitForIdleSync()
            val idleMenu = main {
                windows().filterIsInstance<android.widget.ListView>().single { it.isShown }.also {
                    check(it.count == 3 && beforeExpiry == "播放 ${it.getItemAtPosition(0)}")
                }
            }
            SystemClock.sleep((expires - System.currentTimeMillis() + 10L).coerceAtLeast(0L))
            main {
                val nextLabel = idleMenu.getItemAtPosition(1)
                check(idleMenu.performItemClick(idleMenu.getChildAt(0), 0, idleMenu.getItemIdAtPosition(0)))
                check(views(expiring).none { it is ScreenshotCanvas }) { "Expired part opened a player" }
                val primary = expiringPrimary()
                check(primary.isShown && primary.text == "播放 $nextLabel") {
                    "Expiry primary shown=${primary.isShown}, attached=${primary.isAttachedToWindow}, " +
                        "window=${primary.windowVisibility}, focus=${primary.hasWindowFocus()}, " +
                        "labelMatches=${primary.text == "播放 $nextLabel"}"
                }
                check(windows().filterIsInstance<TextView>().any { it.isShown && it.text == "這個時段已超過回放保存期限。" })
            }
            test.waitForIdleSync()
            // While a provisional menu is open, a second preview can
            // precede the completed scan. Neither may detach the picker.
            val oldSplit = System.currentTimeMillis() - 120_000L
            val split = oldSplit - RecordingRules.RAW_TTL
            fun selectAfterScan(previous: View, queued: Boolean): View {
                val provisional = rebuild(previous, checking = true, expiringAt = oldSplit)
                test.waitForIdleSync()
                main { check(views(provisional).single { it.tag == "card:expiring:choose" }.performClick()) }
                test.waitForIdleSync()
                val day = JSONObject(snapshot.toString()).put("local_preview", true)
                day.getJSONArray("cards").put(JSONObject(period.toString()).apply {
                    put("id", "expiring")
                    put("start_ms", split - 1_350_000L)
                    put("end_ms", split + 1_350_000L)
                })
                val completed = LocalTimeline(files).render(split - 1_350_000L, end, day, destination = destination)
                val parts = completed.getJSONArray("cards").getJSONObject(0).getJSONArray("phone_parts")
                check(parts.toString() == if (queued) "[0]" else "[]")
                main {
                    val list = windows().filterIsInstance<android.widget.ListView>().single { it.isShown }
                    check(list.getItemAtPosition(0).toString().startsWith("查找 "))
                    val replace = MainActivity::class.java.getDeclaredMethod("replaceTimeline", LinearLayout::class.java,
                        JSONObject::class.java, Function0::class.java).apply { isAccessible = true }
                    replace.invoke(activity, slot, JSONObject(completed.toString()).put("phone_scan_complete", false), {})
                    replace.invoke(activity, slot, completed, {})
                    check(provisional.isAttachedToWindow && list.isShown)
                    check(list.performItemClick(list.getChildAt(0), 0, list.getItemIdAtPosition(0)))
                    if (!queued) check(views(provisional).none { it is ScreenshotCanvas }) { "Ignored completed scan" }
                }
                if (queued) {
                    val deadline = SystemClock.uptimeMillis() + 5000
                    while (!main { views(provisional).filterIsInstance<ScreenshotCanvas>().any { it.drawable != null } }) {
                        check(SystemClock.uptimeMillis() < deadline) { "Missed queued picture after 24 hours" }
                        SystemClock.sleep(40)
                    }
                    main { check(playback(provisional).performClick()) }
                }
                test.waitForIdleSync()
                return main {
                    check(!provisional.isAttachedToWindow)
                    val loaded = MainActivity::class.java.getDeclaredField("loaded").apply { isAccessible = true }
                    check(loaded.get(activity) === completed)
                    views(slot).single { it.tag == "card:garden" }
                }
            }
            val emptyRange = selectAfterScan(expiring, queued = false)
            val older = split - 60_000L
            queue.enqueue(connection, "/v1/observations", JSONObject().put("id", "older-queued").put("app", app)
                .put("at_ms", older).put("image_consent", true).put("screenshot", notes[0]))
            val refreshed = selectAfterScan(emptyRange, queued = true)
            queue.acknowledge(pending().single())
            // A late day scan must not detach a three-range picker or
            // steal the selected part while its player is open.
            val searching = rebuild(refreshed, checking = true, extended = true)
            test.waitForIdleSync()
            main {
                check(!views(searching).single { it.tag == "card:long:primary" }.isShown)
                check(views(searching).single { it.tag == "card:long:choose" }.performClick())
            }
            test.waitForIdleSync()
            main {
                val choices = windows().filterIsInstance<android.widget.ListView>().single { it.isShown }
                check(choices.count == 4 && choices.getItemAtPosition(3) == "完整回放")
                MainActivity::class.java.getDeclaredMethod("replaceTimeline", LinearLayout::class.java,
                    JSONObject::class.java, Function0::class.java).apply { isAccessible = true }
                    .invoke(activity, slot, snapshot, {})
                check(searching.isAttachedToWindow)
                check(choices.performItemClick(choices.getChildAt(2), 2, choices.getItemIdAtPosition(2)))
            }
            test.waitForIdleSync()
            val pickerBy = SystemClock.uptimeMillis() + 5000
            while (!main { views(searching).filterIsInstance<ScreenshotCanvas>().any { it.drawable != null } }) {
                check(SystemClock.uptimeMillis() < pickerBy) { "Selected part lost during timeline refresh" }
                SystemClock.sleep(40)
            }
            main { check(playback(searching).performClick()) }
            test.waitForIdleSync()
            val afterSearch = main {
                check(!searching.isAttachedToWindow)
                views(slot).single { it.tag == "card:garden" }
            }
            // Eight ranges share one picker. The final range is available
            // locally, while the first seven only have server hints.
            val many = rebuild(afterSearch, many = true)
            test.waitForIdleSync()
            main {
                val primary = views(many).single { it.tag == "card:many:primary" } as TextView
                val chooser = views(many).single { it.tag == "card:many:choose" }
                check(primary.text.startsWith("播放 ") && !primary.text.contains("需連線"))
                check(playback(many) === primary && primary.contentDescription == "${primary.text} 時段回放")
                check(views(many).none { (it.tag as? String)?.startsWith("card:many:part:") == true })
                check(chooser.height >= Ui(activity).dp(48) && chooser.performClick())
            }
            test.waitForIdleSync()
            val menu = main {
                val list = windows().filterIsInstance<android.widget.ListView>().single { it.isShown }
                check(list.count == 9 && list.getItemAtPosition(8) == "完整回放")
                repeat(7) { check(list.getItemAtPosition(it).toString().endsWith("需連線")) }
                check(!list.getItemAtPosition(7).toString().contains("需連線"))
                list.setSelection(7)
                list
            }
            test.waitForIdleSync()
            main { check(menu.performItemClick(menu.getChildAt(7 - menu.firstVisiblePosition), 7, menu.getItemIdAtPosition(7))) }
            val untilPicture = SystemClock.uptimeMillis() + 5000
            while (!main { views(many).filterIsInstance<ScreenshotCanvas>().any { it.drawable != null } }) {
                check(SystemClock.uptimeMillis() < untilPicture) { "No local picture from the eight-part picker" }
                SystemClock.sleep(50)
            }
            main { check(playback(many).performClick()) }
            test.waitForIdleSync()
            main { check((views(many).single { it.tag == "card:many:primary" } as TextView).text.startsWith("續播 ")) }
            // The first three half hours have verified headers but unreadable
            // pixels. A single tap should reach the intact fourth range.
            val damaged = listOf(end - 7_000_000L, end - 5_000_000L, end - 3_000_000L).mapIndexed { i, at ->
                val name = "q_${at}_damaged_${at}_ctx"
                val archive = name.replaceFirst("q_", "preview_")
                saved.add(archive)
                val body = JSONObject().put("id", "damaged-$i").put("app", app).put("at_ms", at)
                    .put("image_consent", true).put("screenshot", notes[0])
                replay.save(name, JSONObject().put("destination", destination).put("body", body))
                files.write(archive, byteArrayOf(1, 2))
                LocalReplay.Ref(archive, at, archive = true)
            }
            val fourParts = rebuild(many, damaged = true)
            test.waitForIdleSync()
            main {
                val primary = views(fourParts).single { it.tag == "card:damaged:primary" } as TextView
                check(primary.text.startsWith("播放 ") && primary.performClick())
            }
            val fourthBy = SystemClock.uptimeMillis() + 5000
            while (!main { views(fourParts).filterIsInstance<ScreenshotCanvas>().any { it.drawable != null } }) {
                check(SystemClock.uptimeMillis() < fourthBy) { "No picture after three unreadable ranges" }
                SystemClock.sleep(40)
            }
            main {
                check(playback(fourParts).performClick())
                val primary = views(fourParts).single { it.tag == "card:damaged:primary" } as TextView
                check(primary.text.startsWith("續播 "))
            }
            damaged.forEach(replay::delete)
            var longCard = rebuild(fourParts)
            test.waitForIdleSync()
            fun primary() = views(longCard).single { it.tag == "card:long:primary" } as TextView
            fun chooser() = views(longCard).single { it.tag == "card:long:choose" } as TextView
            fun rangeLabel(i: Int): String {
                fun time(at: Long) = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                val left = end - (2 - i) * 1_350_000L
                return "${time(left)}–${time(left + 1_350_000L)}"
            }
            fun menu(index: Int? = null): List<String> {
                main { check(chooser().isShown && chooser().performClick()) }
                test.waitForIdleSync()
                return main {
                    val list = windows().filterIsInstance<android.widget.ListView>().single { it.isShown }
                    val items = List(list.count) { list.getItemAtPosition(it).toString() }
                    check(items.last() == "完整回放")
                    if (index == null) {
                        check(windows().filterIsInstance<android.widget.Button>().single { it.isShown && it.text == "取消" }.performClick())
                    } else {
                        val pos = if (index < 0) items.lastIndex else index
                        check(list.performItemClick(list.getChildAt(pos), pos, list.getItemIdAtPosition(pos)))
                    }
                    items
                }.also {
                    // At 2× a one-picture range can finish before the
                    // main queue becomes idle after dismissing the picker.
                    if (index == null) test.waitForIdleSync()
                }
            }
            fun resumePart(lastNeedsConnection: Boolean = false): Int? {
                if (lastNeedsConnection) check(menu().first() == "上次 ${rangeLabel(0)} · 需連線")
                return main {
                    val button = primary()
                    check(button.visibility == View.VISIBLE && chooser().text == "選擇時段 ▾")
                    check(button.contentDescription == "${button.text} 時段回放")
                    check(playback(longCard) === button && longCard.contentDescription.endsWith("開啟活動詳情"))
                    if (button.text.startsWith("續播 ")) (0..1).single { button.text == "續播 ${rangeLabel(it)}" }
                    else null
                }
            }
            check(resumePart() == null)
            fun openLong(from: Long, to: Long = end, selection: Int? = null) {
                if (selection != null) menu(selection)
                main {
                    if (selection == null) check(playback(longCard).performClick())
                    val label = when {
                        selection == -1 -> "完整回放"
                        from == end - 2_700_000L -> rangeLabel(0)
                        else -> rangeLabel(1)
                    }
                    check(!primary().isShown && chooser().text == "$label ▾")
                    check(chooser().contentDescription == "選擇時段，目前為$label")
                    val player = MainActivity::class.java.getDeclaredField("inlineReplay").apply {
                        isAccessible = true
                    }.get(activity) as ReplayPlayer
                    val window = ReplayPlayer::class.java.getDeclaredField("bookmarkWindow").apply {
                        isAccessible = true
                    }.get(player)
                    check(window == (from until to))
                    check(playback(longCard).contentDescription.startsWith("收合時段回放"))
                }
                val until = SystemClock.uptimeMillis() + 5000
                // Close on an indexed picture, in the same UI turn as
                // the check. A poster alone cannot create a resume point.
                while (!main {
                    if (views(longCard).filterIsInstance<ScreenshotCanvas>().none { it.drawable != null && it.isEnabled })
                        return@main false
                    val seek = views(longCard).filterIsInstance<SeekBar>().single()
                    check(seek.isEnabled && seek.progress < seek.max) { "Range ended before collapse" }
                    check(playback(longCard).performClick())
                    true
                }) {
                    check(SystemClock.uptimeMillis() < until) {
                        main {
                            val seek = views(longCard).filterIsInstance<SeekBar>().singleOrNull()
                            "No picture for selection=$selection, offset=${from - end}, shown=${longCard.isShown}, " +
                                "focus=${longCard.hasWindowFocus()}, enabled=${seek?.isEnabled}, progress=${seek?.progress}"
                        }
                    }
                    SystemClock.sleep(25)
                }
                test.waitForIdleSync()
            }
            main {
                check(primary().text == "播放 ${rangeLabel(1)}")
                check(chooser().height >= Ui(activity).dp(48))
            }
            check(menu(0).first() == "${rangeLabel(0)} · 需連線")
            main { check(playback(longCard).performClick()) }
            check(resumePart() == null) // An unavailable request never started.
            // Start without a bookmark or hints. The first half is empty,
            // so the first visible picture must come from the second half.
            longCard = rebuild(longCard, checking = true)
            test.waitForIdleSync()
            openLong(end - 2_700_000L, end - 1_350_000L)
            longCard = rebuild(longCard)
            test.waitForIdleSync()
            check(resumePart() == 1)
            openLong(end - 1_350_000L)
            check(resumePart() == 1)
            // A provisional card without part hints reuses the same segment
            // window and bookmark. It must not default to all 45 minutes.
            longCard = rebuild(longCard, checking = true)
            test.waitForIdleSync()
            main { check(playback(longCard).contentDescription.contains("查找並播放")) }
            openLong(end - 1_350_000L)
            longCard = rebuild(longCard)
            test.waitForIdleSync()
            // Switch to the entire activity without collapsing the player.
            main {
                check(primary().performClick())
                check(!primary().isShown && chooser().text == "${rangeLabel(1)} ▾")
            }
            openLong(end - 2_700_000L, selection = -1)
            // Both parts are now on the phone. Rebuilding must retain the
            // second part's position even with an earlier playable choice.
            val earlier = end - 2_000_000L
            val extra = "q_${earlier}_earlier_${earlier}_ctx"
            val body = JSONObject().put("id", "earlier").put("app", app).put("at_ms", earlier)
                .put("image_consent", true).put("screenshot", notes[0])
            saved.add(extra.replaceFirst("q_", "preview_"))
            replay.save(extra, JSONObject().put("destination", destination).put("body", body))
            LocalTimeline(files).render(end - 2_700_000L, end, longerDay, destination = destination)
            check(long.getJSONArray("phone_parts").length() == 2)
            // The scan has only published part zero so far. The other
            // part can already be searched directly, without claiming a hit.
            longCard = rebuild(longCard, checking = true, firstPartOnly = true)
            test.waitForIdleSync()
            main { check(primary().text == "播放 ${rangeLabel(0)}") }
            check(menu()[1] == "查找 ${rangeLabel(1)}")
            openLong(end - 1_350_000L, selection = 1)
            // The scan still advertises only part zero. Evict its one
            // picture without refreshing. Only the unverified half can play.
            replay.delete(LocalReplay.Ref(extra.replaceFirst("q_", "preview_"), earlier, archive = true))
            openLong(end - 2_700_000L, end - 1_350_000L)
            replay.save(extra, JSONObject().put("destination", destination).put("body", body))
            longCard = rebuild(longCard)
            test.waitForIdleSync()
            check(resumePart() == 1)
            openLong(end - 1_350_000L)
            openLong(end - 2_700_000L, end - 1_350_000L, selection = 0)
            check(resumePart() == 0)
            // A readable header does not guarantee the pixels will decode.
            // The card may recover once without another tap. Choosing a
            // labeled range directly must instead wait for an explicit switch.
            fun breakFirst() = files.write(extra.replaceFirst("q_", "preview_"), byteArrayOf(1, 2))
            breakFirst()
            openLong(end - 2_700_000L, end - 1_350_000L)
            check(resumePart() == 1)
            replay.save(extra, JSONObject().put("destination", destination).put("body", body))
            openLong(end - 2_700_000L, end - 1_350_000L, selection = 0)
            check(resumePart() == 0)
            breakFirst()
            menu(0)
            val offerBy = SystemClock.uptimeMillis() + 5000
            fun alternative() = views(longCard).filterIsInstance<android.widget.Button>()
                .singleOrNull { it.isShown && it.text.startsWith("改播 ") }
            while (!main { alternative() != null }) {
                check(SystemClock.uptimeMillis() < offerBy) { "Unreadable first part had no alternative" }
                SystemClock.sleep(40)
            }
            main {
                check(views(longCard).filterIsInstance<ScreenshotCanvas>().none { it.drawable != null })
                check(checkNotNull(alternative()).performClick())
            }
            val recoveredBy = SystemClock.uptimeMillis() + 5000
            while (!main { views(longCard).filterIsInstance<ScreenshotCanvas>().any { it.drawable != null } }) {
                check(SystemClock.uptimeMillis() < recoveredBy) { "Other range did not supply a picture" }
                SystemClock.sleep(40)
            }
            main { check(playback(longCard).performClick()) }
            check(resumePart() == 1)
            replay.save(extra, JSONObject().put("destination", destination).put("body", body))
            openLong(end - 2_700_000L, end - 1_350_000L, selection = 0)
            check(resumePart() == 0)
            // Evict the last watched picture. Its time button still identifies
            // the advertised server part, but the main card must not wait for it.
            replay.delete(LocalReplay.Ref(extra.replaceFirst("q_", "preview_"), earlier, archive = true))
            // Do not refresh the card. A stale automatic choice should now
            // switch to part one even though part zero was last watched.
            main { check(playback(longCard).performClick()) }
            val fallbackDeadline = SystemClock.uptimeMillis() + 5_000
            while (!main { views(longCard).filterIsInstance<ScreenshotCanvas>().any { it.drawable != null } }) {
                check(SystemClock.uptimeMillis() < fallbackDeadline) { "Stale main card missed the surviving phone part" }
                SystemClock.sleep(40)
            }
            main {
                check(!primary().isShown && chooser().text == "${rangeLabel(1)} ▾")
                check(playback(longCard).performClick())
            }
            check(resumePart() == 1)
            check(menu().first().endsWith(" · 需連線"))
            // Repeat with an explicit time and a rebuilt list. Explicit
            // choices still go to their requested window.
            replay.save(extra, JSONObject().put("destination", destination).put("body", body))
            openLong(end - 2_700_000L, end - 1_350_000L, selection = 0)
            check(resumePart(lastNeedsConnection = true) == 1)
            replay.delete(LocalReplay.Ref(extra.replaceFirst("q_", "preview_"), earlier, archive = true))
            LocalTimeline(files).render(end - 2_700_000L, end, longerDay, destination = destination)
            check(long.getJSONArray("phone_parts").toString() == "[1]")
            longCard = rebuild(longCard)
            test.waitForIdleSync()
            check(resumePart(lastNeedsConnection = true) == 1)
            openLong(end - 1_350_000L)
            check(resumePart() == 1)
            // Two fresh captures near the end of this part are still queued
            // through rotation. Neither replaces the paused reading position.
            repeat(2) { i ->
                val at = start + 1_080_000L + i * 30_000L
                val queued = JSONObject().put("id", "landscape-$i").put("app", app).put("at_ms", at)
                    .put("image_consent", true).put("screenshot", notes[5])
                // These arrive after demo-23. Backdating the queue clock
                // to capture time would prune that later saved copy.
                queue.enqueue(connection, "/v1/observations", queued, saveLocalReplay = false)
            }
            check(pending().size == 2 && replay.candidates(start, end, System.currentTimeMillis()).size == 25)
            main {
                val jump = primary()
                check(jump.isShown && jump.height >= Ui(activity).dp(48))
                check(jump.performClick())
            }
            val openedBy = SystemClock.uptimeMillis() + 5000
            // A poster can appear before the seek bar is enabled and
            // before layout gives zoom a nonzero viewport.
            while (!main {
                views(longCard).filterIsInstance<ScreenshotCanvas>().any {
                    it.drawable != null && it.width > 0 && it.height > 0
                } && views(longCard).filterIsInstance<SeekBar>().any { it.isEnabled && it.max >= 2350 } &&
                    views(longCard).filterIsInstance<TextView>().any { it.isShown && it.text == "2 個尚未上傳" }
            }) {
                check(SystemClock.uptimeMillis() < openedBy) {
                    main {
                        val pictures = views(longCard).filterIsInstance<ScreenshotCanvas>()
                            .map { "${it.drawable != null}/${it.width}x${it.height}" }.toList()
                        val bars = views(longCard).filterIsInstance<SeekBar>().map { "${it.isEnabled}/${it.max}" }.toList()
                        val pendingLabels = views(longCard).filterIsInstance<TextView>()
                            .filter { it.text.endsWith("個尚未上傳") }.map { "${it.text}/${it.isShown}" }.toList()
                        "Long card shortcut attached=${longCard.isAttachedToWindow}, pictures=$pictures, bars=$bars, pending=$pendingLabels"
                    }
                }
                SystemClock.sleep(50)
            }
            check(long.getLong("start_ms") == end - 2_700_000L)
            main {
                views(longCard).firstOrNull { it.contentDescription == "暫停" }?.performClick()
                val seek = views(longCard).filterIsInstance<SeekBar>().single()
                check(seek.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                    android.os.Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 2_350f) }))
            }
            val preparedBy = SystemClock.uptimeMillis() + 5000
            while (!main { views(longCard).any { it.contentDescription == "放大畫面" && it.isEnabled } }) {
                check(SystemClock.uptimeMillis() < preparedBy)
                SystemClock.sleep(40)
            }
            main {
                check(views(longCard).filterIsInstance<SeekBar>().single().progress == 2350)
                check(views(longCard).single { it.contentDescription == "放大畫面" }.performClick())
                checkNotNull(views(longCard).filterIsInstance<ScreenshotCanvas>().single().readingPoint)
                check(views(longCard).single { it.contentDescription == "全螢幕" }.performClick())
            }
            fun restoredFull() = windows().firstOrNull { it.contentDescription == "結束全螢幕" }?.rootView?.let { window ->
                views(window).filterIsInstance<SeekBar>().single().progress == 2350 &&
                    views(window).filterIsInstance<ScreenshotCanvas>().single().enlarged &&
                    views(window).any { it.contentDescription == "播放" }
            } == true
            while (!main { restoredFull() }) {
                check(SystemClock.uptimeMillis() < preparedBy) { "Full-screen state not ready" }
                SystemClock.sleep(40)
            }
            // Earlier menu checks use keyboard focus. Rotate as a touch
            // reader first, then check keyboard navigation separately.
            test.setInTouchMode(true)
            val monitor = test.addMonitor(MainActivity::class.java.name, null, false)
            main { activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            val next = try { checkNotNull(test.waitForMonitorWithTimeout(monitor, 10_000)) }
                finally { test.removeMonitor(monitor) }
            replacement = next
            val restoredBy = SystemClock.uptimeMillis() + 8000
            fun field(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
            while (!main { field("generation").getInt(next) >= 2 }) {
                check(SystemClock.uptimeMillis() < restoredBy)
                SystemClock.sleep(40)
            }
            // Rebind the same synthetic activity without persisting test credentials.
            main {
                check(next.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
                check(!longCard.isAttachedToWindow)
                check(field("reopenPeriod").get(next) != null) { "Lost active period" }
                field("credentials").set(next, connection)
                val page = field("page").get(next) as LinearLayout
                val method = MainActivity::class.java.getDeclaredMethod("timelineBlock", List::class.java).apply { isAccessible = true }
                page.addView(method.invoke(next, listOf(long)) as View, Ui(next).lp())
            }
            while (!main { restoredFull() }) {
                check(SystemClock.uptimeMillis() < restoredBy) { "Recreated period lost full screen, zoom or position" }
                SystemClock.sleep(40)
            }
            main {
                val window = windows().single { it.contentDescription == "結束全螢幕" }.rootView
                val stage = views(window).filterIsInstance<ScreenshotCanvas>().single()
                check(window.width > window.height && stage.height >= window.height * .8f)
                val info = views(window).single { it.contentDescription == "查看畫面資訊" }
                check(window.isInTouchMode && views(window).none { it is android.widget.Button && it.isShown && it.contentDescription == "重試載入其他回放畫面" }) {
                    "Landscape retry, touch=${window.isInTouchMode}, focus=${window.findFocus()?.javaClass?.simpleName}, info=${info.tooltipText}"
                }
                checkRetryNotice(window, true)
                val pendingLabel = views(window).filterIsInstance<TextView>().single { it.isShown && it.text == "2 個尚未上傳" }
                val bounds = android.graphics.Rect()
                check(pendingLabel.getGlobalVisibleRect(bounds) && bounds.height() == pendingLabel.height &&
                    pendingLabel.lineCount == 1 && pendingLabel.layout.getEllipsisCount(0) == 0)
                val menu = views(window).single { it.contentDescription == "跳至時間" }
                check(menu.createAccessibilityNodeInfo().stateDescription?.endsWith("，2 個尚未上傳") == true)
                val transport = views(window).single { it.tag == ReplayPlayer.CONTROLS_TAG }
                val panel = android.graphics.Rect()
                val pictureBounds = android.graphics.Rect()
                check(transport.getGlobalVisibleRect(panel) && stage.getGlobalVisibleRect(pictureBounds))
                check(pictureBounds.right <= panel.left && pictureBounds.width() >= window.width * .6f)
                fun visibleButton(name: String) = android.graphics.Rect().also { bounds ->
                    val button = views(window).single { it.contentDescription == name && it.isShown }
                    check(button.getGlobalVisibleRect(bounds) && bounds.width() == button.width && bounds.height() == button.height) {
                        "Landscape control clipped: $name"
                    }
                }
                val play = visibleButton("播放")
                val clearance = Ui(next).dp(4)
                fun inRow(names: List<String>) = names.map(::visibleButton).zipWithNext()
                    .all { (a, b) -> a.right <= b.left && a.top < b.bottom && b.top < a.bottom }
                val jumps = listOf("回放倒退 5 秒", "播放", "回放快轉 5 秒")
                val pictures = listOf("上一張", "下一張")
                // One row in order around play. A narrow side panel moves both picture steps to the row above, never one.
                check(inRow(listOf(pictures[0]) + jumps + pictures[1]) ||
                    inRow(jumps) && inRow(pictures) && visibleButton(pictures[0]).bottom <= play.top) { "Transport order" }
                check(play.left - visibleButton("回放倒退 5 秒").right >= clearance)
                check(visibleButton("回放快轉 5 秒").left - play.right >= clearance)
                for (prefix in listOf("已播\n", "全長\n")) {
                    val clock = views(window).filterIsInstance<TextView>().single { it.isShown && it.text.startsWith(prefix) }
                    val rect = android.graphics.Rect()
                    val inset = (12 * window.resources.displayMetrics.density).toInt()
                    check(clock.getGlobalVisibleRect(rect) && rect.height() == clock.height &&
                        rect.left >= panel.left + inset && rect.right <= panel.right - inset) { "Clock clipped or too close to panel edge" }
                }
                test.sendStatus(1, android.os.Bundle().apply {
                    putString("stream", "Landscape width=${window.width}, picture=${pictureBounds.width()}, panel=${panel.width()}\n")
                })
                val output = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
                window.draw(Canvas(output))
                File(ctx.getExternalFilesDir(null), "synthetic-landscape.png").outputStream().use {
                    check(output.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                output.recycle()
            }
            // Landscape keeps the drag alternative in the existing clock
            // row. Opening and closing it must preserve the reading point.
            fun panControl(label: String) = main {
                val root = windows().single { it.contentDescription == "結束全螢幕" }.rootView
                val control = views(root).single { it.isShown && it.contentDescription == label }
                android.graphics.Rect().also {
                    check(control.getGlobalVisibleRect(it) && it.width() >= Ui(next).dp(48) && it.height() >= Ui(next).dp(48))
                }
            }
            val beforePan = main {
                val root = windows().single { it.contentDescription == "結束全螢幕" }.rootView
                check(views(root).none { it.isShown && it.contentDescription == "向下查看" })
                checkNotNull(views(root).filterIsInstance<ScreenshotCanvas>().single().viewport())
            }
            // The failed loopback retry must not rename the pan action.
            val landscapeRetryPosition = main {
                val root = windows().single { it.contentDescription == "結束全螢幕" }.rootView
                views(root).filterIsInstance<SeekBar>().single().progress
            }
            tapControl(panControl("查看畫面資訊"))
            retryFromInfo()
            val retryBy = SystemClock.uptimeMillis() + 5000
            while (!main {
                val window = windows().single { it.contentDescription == "結束全螢幕" }.rootView
                check(views(window).filterIsInstance<SeekBar>().single().progress == landscapeRetryPosition)
                val labels = views(window).filterIsInstance<TextView>()
                labels.any { it.isShown && !it.isClickable && it.text == "重試失敗" } &&
                    labels.any { it.isShown && it.text == "平移 ▾" && it.contentDescription == "展開平移按鈕" }
            }) {
                check(SystemClock.uptimeMillis() < retryBy) { "Retry notice replaced the pan control" }
                SystemClock.sleep(30)
            }
            tapControl(panControl("展開平移按鈕"))
            panControl("向下查看")
            tapControl(panControl("收合平移按鈕"))
            main {
                val root = windows().single { it.contentDescription == "結束全螢幕" }.rootView
                check(views(root).none { it.isShown && it.contentDescription == "向下查看" })
                verify(beforePan, checkNotNull(views(root).filterIsInstance<ScreenshotCanvas>().single().viewport()))
            }
            // Play while enlarged. The first tap after the side panel hides
            // must restore its controls without pausing or dropping zoom.
            val landscape = main {
                val window = windows().single { it.contentDescription == "結束全螢幕" }.rootView
                check(views(window).single { it.contentDescription == "跳至時間" }.requestFocusFromTouch())
                views(window).filterIsInstance<ScreenshotCanvas>().single()
            }
            // A keyboard user must keep the focused menu after the normal
            // hide delay. performClick alone would leave keyboard focus here.
            SystemClock.sleep(3600)
            val landscapePlay = main {
                val window = landscape.rootView
                check(!window.isInTouchMode && window.findFocus()?.contentDescription == "跳至時間")
                checkRetryNotice(window, false)
                check(views(window).any { it.isShown && it.contentDescription == "重試載入其他回放畫面" })
                val play = views(window).single { it.contentDescription == "播放" }
                android.graphics.Rect().also { check(play.getGlobalVisibleRect(it)) }
            }
            tapControl(landscapePlay)
            main {
                check(landscape.isInTouchMode && views(landscape.rootView).any { it.contentDescription == "暫停" })
                checkRetryNotice(landscape.rootView, true)
                check(views(landscape.rootView).none { it.isShown && it.contentDescription == "重試載入其他回放畫面" })
                check(views(landscape.rootView).filterIsInstance<TextView>().any { it.isShown && it.text == "2 個尚未上傳" })
            }
            for ((index, item) in pending().withIndex()) {
                queue.acknowledge(item)
                val by = SystemClock.uptimeMillis() + 2500
                var observed = ""
                while (!main {
                    val window = landscape.rootView
                    val hint = views(window).filterIsInstance<TextView>().singleOrNull { it.isShown && it.text.contains("尚未上傳") }
                    val spoken = views(window).single { it.contentDescription == "跳至時間" }.createAccessibilityNodeInfo().stateDescription.toString()
                    val duration = views(window).filterIsInstance<SeekBar>().single().max
                    observed = "visible=${hint?.text}, menu=$spoken, duration=$duration"
                    if (index == 0) hint?.text == "1 個尚未上傳" && spoken.endsWith("，1 個尚未上傳")
                    else hint == null && !spoken.contains("尚未上傳") && duration == 23_000
                }) {
                    check(SystemClock.uptimeMillis() < by) { "Landscape acknowledgement ${index + 1}, $observed" }
                    SystemClock.sleep(40)
                }
            }
            check(pending().isEmpty())
            test.sendStatus(1, android.os.Bundle().apply { putString("stream", "Landscape pending count and accessible time menu: 2, 1, none during playback.\n") })
            val expandedBy = SystemClock.uptimeMillis() + 6500
            while (!main { landscape.width >= landscape.rootView.width * .9f }) {
                check(SystemClock.uptimeMillis() < expandedBy) {
                    main {
                        val window = landscape.rootView
                        "Zoomed playback did not reclaim the side panel, touch=${window.isInTouchMode}, " +
                            "focus=${window.findFocus()?.javaClass?.simpleName}, enlarged=${landscape.enlarged}, " +
                            "playing=${views(window).any { it.contentDescription == "暫停" }}"
                    }
                }
                SystemClock.sleep(50)
            }
            main { check(landscape.enlarged && landscape.performClick()) }
            test.waitForIdleSync()
            main {
                check(landscape.enlarged && landscape.width < landscape.rootView.width * .8f)
                check(views(landscape.rootView).single { it.contentDescription == "暫停" }.performClick())
            }
            val pausedAt = main { views(landscape.rootView).filterIsInstance<SeekBar>().single().progress }
            val readingBy = SystemClock.uptimeMillis() + 6500
            while (!main { landscape.width >= landscape.rootView.width * .9f }) {
                check(SystemClock.uptimeMillis() < readingBy) { "Paused zoom still occupied by controls" }
                SystemClock.sleep(50)
            }
            main { check(landscape.enlarged && landscape.performClick()) }
            test.waitForIdleSync()
            main {
                check(landscape.enlarged && landscape.width < landscape.rootView.width * .8f)
                check(views(landscape.rootView).any { it.contentDescription == "播放" && it.isShown })
                check(views(landscape.rootView).filterIsInstance<SeekBar>().single().progress == pausedAt)
            }
            // Exercise both standalone entry paths through real Activity
            // recreation. Bind only synthetic scopes and loopback credentials.
            val dayScope = MainActivity::class.java.getDeclaredMethod("dayReplayScope", java.time.LocalDate::class.java)
                .apply { isAccessible = true }
            val restore = MainActivity::class.java.getDeclaredMethod("restoreStandalone", JSONObject::class.java)
                .apply { isAccessible = true }
            val entry = MainActivity::class.java.getDeclaredMethod("replayEntry", LinearLayout::class.java,
                java.lang.Long.TYPE, java.lang.Long.TYPE, JSONObject::class.java).apply { isAccessible = true }
            fun standalone() = windows().firstOrNull { it.contentDescription == "關閉回放" }?.rootView
            fun await(label: String, condition: () -> Boolean) {
                val deadline = SystemClock.uptimeMillis() + 8000
                while (!main(condition)) {
                    check(SystemClock.uptimeMillis() < deadline) { label }
                    SystemClock.sleep(40)
                }
            }
            for (wholeDay in listOf(false, true)) {
                val host = checkNotNull(replacement)
                main {
                    (field("replayDialog").get(host) as ReplayPlayer).dismiss()
                    val panel = field("page").get(host) as LinearLayout
                    panel.removeAllViews()
                    val scope = if (wholeDay) dayScope.invoke(host, date) as JSONObject else period
                    entry.invoke(host, panel, scope.getLong("start_ms"), scope.getLong("end_ms"), scope)
                    check(views(panel).filterIsInstance<ReplayEntryView>().single().performClick())
                }
                await("Standalone player did not open with 23 pictures (day=$wholeDay)") {
                    standalone()?.let { w -> views(w).filterIsInstance<SeekBar>().single().max == 23000 } == true
                }
                main {
                    val window = checkNotNull(standalone())
                    views(window).firstOrNull { it.contentDescription == "暫停" }?.performClick()
                    check(views(window).filterIsInstance<SeekBar>().single().performAccessibilityAction(
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                        android.os.Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 5_350f) }))
                }
                await("Standalone seek never settled") {
                    standalone()?.let { w -> views(w).any { it.contentDescription == "放大畫面" && it.isEnabled } } == true
                }
                val rotation = test.addMonitor(MainActivity::class.java.name, null, false)
                main {
                    check(views(checkNotNull(standalone())).single { it.contentDescription == "放大畫面" }.performClick())
                    host.requestedOrientation = if (wholeDay) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                val fresh = try { checkNotNull(test.waitForMonitorWithTimeout(rotation, 10_000)) }
                    finally { test.removeMonitor(rotation) }
                replacement = fresh
                await("Standalone recreation did not finish boot") { field("generation").getInt(fresh) >= 2 }
                main {
                    val state = field("reopenPeriod").get(fresh) as ReplayPlayer.Reopen
                    check(state.standalone && !state.full && !state.playing)
                    val dayCard = dayScope.invoke(fresh, date) as JSONObject
                    val target = if (wholeDay) dayCard else JSONObject(period.toString())
                    check(restore.invoke(fresh, target) == false)
                    field("credentials").set(fresh, connection)
                    check(restore.invoke(fresh, if (wholeDay) period else dayCard) == false)
                    check(restore.invoke(fresh, target) == true)
                }
                await("Standalone rotation lost pause, zoom or progress (day=$wholeDay)") {
                    standalone()?.let { w ->
                        views(w).filterIsInstance<ScreenshotCanvas>().single().enlarged &&
                            views(w).filterIsInstance<SeekBar>().single().progress == 5350 &&
                            views(w).any { it.contentDescription == "播放" }
                    } == true
                }
            }
            return "Rotated standalone activity and day players at 5350 ms with zoom and pause. Rotated paused part to landscape at 2350 ms in zoomed full screen. Long card default period, whole activity, direct jump, cached preview and two live upload handoffs passed. Zoomed playback and speed on reopen passed. Full-screen zoom and pan round trip passed. 20-minute card opened, 22 saved + 2 queued. Reading mode 24s to 48s and back preserved the paused picture and playhead."
        } catch (failure: IllegalStateException) {
            val where = failure.stackTrace.firstOrNull { it.fileName == "ReplayPeriodFixture.kt" }
            throw IllegalStateException("Period check line ${where?.lineNumber}", failure)
        } finally {
            main { (replacement ?: activity).finish() }
            pending().forEach(queue::acknowledge)
            saved.forEach { files.remove(it); files.remove(it + "meta") }
        }
    }
}
