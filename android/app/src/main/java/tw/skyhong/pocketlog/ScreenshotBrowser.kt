package tw.skyhong.pocketlog

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Newest first in the gallery. Each handle rechecks availability when pixels are requested. */
internal class ScreenshotFrame(val key: String, val time: String, val app: String, val read: (Int) -> Bitmap?)

/** A session-scoped gallery for either source. Local indexes can yield verified rows incrementally. */
internal class ScreenshotBrowser(
    private val activity: Activity, private val source: String, private val allowed: () -> Boolean,
    private val load: () -> Iterator<ScreenshotFrame>, private val initial: String? = null,
    private val emptyHint: String, private val pageSize: Int = 24,
    private val remove: ((ScreenshotFrame) -> Unit)? = null, private val onRemoved: () -> Unit = {},
) : Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar) {
    private val ui = Ui(activity)
    private val main = Handler(Looper.getMainLooper())
    private val indexWorker = Executors.newSingleThreadExecutor()
    private val imageWorker = Executors.newSingleThreadExecutor()
    private val thumbs = java.util.concurrent.ThreadPoolExecutor(2, 2, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
        java.util.concurrent.LinkedBlockingQueue())
    private val cache = object : LruCache<String, Bitmap>(3 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val items = mutableListOf<ScreenshotFrame>()
    private var iterator: Iterator<ScreenshotFrame>? = null // indexWorker only
    private var fetching = false
    private var end = false
    private var closed = false
    private var inlineClosed: (() -> Unit)? = null
    private var current = -1
    private var requested = 0
    private var retryIndex = false
    private var initialKey = initial
    private var openPlayer = true
    private var dragging = false
    private var loadingFrame = false
    private var playing = false
    private var startAtOldest = false
    private val navigateBack = OnBackInvokedCallback { leavePage() }
    private var confirmation: AlertDialog? = null
    private var pending: Future<*>? = null
    private var gridTop = 0
    private var gridOffset = 0
    private var gridVisible = 1
    private var openedTileKey: String? = null
    private val accessibility = activity.getSystemService(AccessibilityManager::class.java)
    private val root = ui.column(null, padding = 10).apply {
        setBackgroundColor(Palette.PAPER)
        accessibilityPaneTitle = "$source · 截圖總覽"
    }
    private val bar = ui.horizontal(root, 2)
    private val back = ui.button(bar, "關閉", Ui.Tone.TEXT) { leavePage() }.apply { layoutParams = ui.lp(-2) }
    private val title = ui.text(bar, "截圖總覽", 18f, bold = true).apply {
        gravity = Gravity.CENTER; layoutParams = ui.lp(0, weight = 1f); isAccessibilityHeading = true
    }
    private val zoom = ui.button(bar, "放大", Ui.Tone.TEXT) { stop(); canvas.toggleZoom() }.apply { layoutParams = ui.lp(-2) }
    private val sourceLabel = ui.meta(root, source, bottom = 4)
    private val grid = GridView(activity).apply {
        numColumns = GridView.AUTO_FIT; columnWidth = ui.dp(96)
        stretchMode = GridView.STRETCH_COLUMN_WIDTH
        horizontalSpacing = ui.dp(6); verticalSpacing = ui.dp(8)
    }
    private val reader = ui.column(null)
    private var inlineZoom: android.widget.Button? = null
    /** Inline only: loading/error state drawn inside the screenshot frame. */
    private var inlineOverlay: LinearLayout? = null
    private var inlineSpinner: ProgressBar? = null
    private val canvas: ScreenshotCanvas = ScreenshotCanvas(activity, { delta -> move(delta) }, { enlarged ->
        zoom.text = if (enlarged) "縮回" else "放大"
        inlineZoom?.text = if (enlarged) "顯示全圖" else "放大"
        if (enlarged) stop()
    }).apply {
        setBackgroundColor(Palette.CANVAS)
        contentDescription = "截圖影像"
    }
    private val caption = ui.text(reader, "", 15f, bold = true).apply {
        gravity = Gravity.CENTER
        isAccessibilityHeading = true
    }
    private val seek = SeekBar(activity).apply {
        contentDescription = "回放進度"
        reader.addView(this, ui.lp(height = ui.dp(48)))
    }
    private val range = ui.horizontal(reader)
    private val firstTime = ui.meta(range, "").apply { layoutParams = ui.lp(0, weight = 1f) }
    private val lastTime = ui.meta(range, "").apply { layoutParams = ui.lp(-2) }
    private val controls = ui.horizontal(reader, 4)
    private val prev = ui.button(controls, "上一張", Ui.Tone.OUTLINE, 1f) { move(-1) }
    private val play = ui.button(controls, "播放", Ui.Tone.TONAL, 1f) {
        if (playing) stop() else {
            playing = true
            if (current == 0 && !end) {
                startAtOldest = true
                updateControls()
                status("正在尋找第一張截圖…", loading = true)
                fetch()
            } else showFrame(if (current == 0) items.lastIndex else current - 1)
        }
    }
    private val next = ui.button(controls, "下一張", Ui.Tone.OUTLINE, 1f) { move(1) }
    private val delete = ui.button(reader, "刪除這張截圖", Ui.Tone.TEXT) { confirmRemoval() }
    private val message = ui.meta(root, "").apply { gravity = Gravity.CENTER }
    private val retry = ui.button(root, "重試", Ui.Tone.OUTLINE) {
        if (retryIndex || current < 0) fetch() else showFrame(current)
    }
    private val adapter = Tiles()
    private val advance = Runnable { if (playing && current > 0) showFrame(current - 1) }

    init {
        root.addView(grid, ui.lp(height = 0, weight = 1f))
        root.addView(reader, ui.lp(height = 0, weight = 1f))
        reader.addView(canvas, 0, ui.lp(height = 0, weight = 1f))
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {
                dragging = true
                stop()
            }
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser && (!dragging || !loadingFrame)) seekToThumb()
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                dragging = false
                seekToThumb()
            }
        })
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, index, _ ->
            openedTileKey = items.getOrNull(index)?.key
            gridVisible = grid.childCount.coerceAtLeast(1)
            gridTop = grid.firstVisiblePosition; gridOffset = grid.getChildAt(0)?.top ?: 0
            showFrame(index)
        }
        grid.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView, state: Int) {}
            override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {
                if (total > 0 && visible > 0 && first + visible >= total - 3 && !end && !fetching && !retryIndex && current < 0) fetch()
            }
        })
        window?.apply {
            if (RecordingSettings(activity).protectAppScreen) addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setLayout(-1, -1)
            decorView.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        setOnShowListener { setContentView(root); startPlayer() }
    }

    /**
     * Mount the same player inside one expanded timeline period. No media is read by collapsed cards.
     * Round-6 order: header, bounded screenshot frame, centred position, slider with its end times,
     * 上一張／播放／下一張／放大; the caller appends the source switch below.
     */
    fun showIn(host: LinearLayout, sourceStatus: String, onClose: () -> Unit) {
        inlineClosed = onClose
        bar.visibility = View.GONE
        sourceLabel.visibility = View.GONE
        val inset = ui.dp(8)
        root.setPadding(inset, inset, inset, inset)
        root.background = ui.shape(Palette.PAPER, 10f)
        reader.layoutParams = ui.lp()
        // 1. Header: source on the left, 收合 on the right.
        val inlineHeader = ui.horizontal(null, 8)
        ui.meta(inlineHeader, sourceStatus).apply {
            layoutParams = ui.lp(0, weight = 1f)
            contentDescription = TimelineReading.plain(sourceStatus)
        }
        ui.button(inlineHeader, "收合", Ui.Tone.TEXT) { dismiss() }.apply {
            layoutParams = ui.lp(-2)
            contentDescription = "收合時段回放"
        }
        reader.addView(inlineHeader, 0, ui.lp())
        // 2. Screenshot frame first, bounded so the controls stay in the first viewport.
        val compactHeight = ui.dp(minOf(220, activity.resources.configuration.screenHeightDp * 6 / 25))
        val frame = FrameLayout(activity).apply { background = ui.shape(Palette.CANVAS, 8f); clipToOutline = true }
        reader.removeView(canvas)
        frame.addView(canvas, FrameLayout.LayoutParams(-1, -1))
        val overlay = ui.column(null).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = ui.shape(Palette.PAPER, 12f, Palette.BORDER)
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(6))
            visibility = View.GONE
        }
        inlineSpinner = ProgressBar(activity).apply {
            isIndeterminate = true; indeterminateTintList = android.content.res.ColorStateList.valueOf(Palette.ACCENT_DARK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            overlay.addView(this, LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = ui.dp(6) })
        }
        root.removeView(message); root.removeView(retry)
        overlay.addView(message, ui.lp(-2))
        overlay.addView(retry, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(4) })
        inlineOverlay = overlay
        frame.addView(overlay, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply { setMargins(inset, inset, inset, inset) })
        reader.addView(frame, 1, ui.lp(height = compactHeight))
        // 3–4. Position, slider, then the start and end times directly under the slider's ends.
        caption.setPadding(0, ui.dp(8), 0, 0)
        range.setPadding(seek.paddingStart, 0, seek.paddingEnd, 0)
        // 5. Four equal controls; tighter padding keeps 顯示全圖 on one line at normal text size.
        inlineZoom = ui.button(controls, "放大", Ui.Tone.OUTLINE, 1f) { stop(); canvas.toggleZoom() }
        for (button in listOf(prev, play, next, inlineZoom!!)) button.setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10))
        (controls.layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(4)
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                main.post { if (!root.isAttachedToWindow && !closed) dismiss() }
            }
        })
        host.addView(root, ui.lp())
        startPlayer()
    }

    private fun startPlayer() { overview(); grid.visibility = View.GONE; fetch() }

    private fun usable() = !closed && (if (inlineClosed != null) root.isAttachedToWindow else isShowing) &&
        !activity.isDestroyed && allowed()
    private fun status(text: String = "", again: Boolean = false, indexError: Boolean = false, error: Boolean = again,
                       loading: Boolean = false, announce: Boolean = error) {
        retryIndex = indexError
        message.accessibilityLiveRegion = if (announce) View.ACCESSIBILITY_LIVE_REGION_POLITE else View.ACCESSIBILITY_LIVE_REGION_NONE
        message.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        message.text = text
        retry.visibility = if (again) View.VISIBLE else View.GONE
        inlineSpinner?.visibility = if (loading) View.VISIBLE else View.GONE
        inlineOverlay?.visibility = if (text.isEmpty() && !again) View.GONE else View.VISIBLE
    }

    private fun fetch() {
        if (fetching || end || !usable()) return
        fetching = true
        if (current < 0) status("正在讀取截圖…", loading = true, announce = true)
        val limit = if (openPlayer && initialKey == null) 1 else pageSize
        indexWorker.execute {
            val page = runCatching {
                val stream = iterator ?: load().also { iterator = it }
                val batch = ArrayList<ScreenshotFrame>(limit)
                while (batch.size < limit && !Thread.currentThread().isInterrupted && stream.hasNext()) batch += stream.next()
                batch
            }
            main.post {
                if (!usable()) return@post
                fetching = false
                page.onFailure { stop(); status("暫時無法讀取$source。請稍後再試。", true, indexError = true) }
                    .onSuccess { batch ->
                        end = batch.size < limit
                        items.addAll(batch)
                        adapter.notifyDataSetChanged()
                        if (openPlayer) {
                            val target = initialKey?.let { key -> items.indexOfFirst { it.key == key } } ?: 0
                            if (target in items.indices || end) {
                                openPlayer = false
                                initialKey = null
                                if (items.isEmpty()) overview() else showFrame(target.coerceAtLeast(0))
                            } else fetch()
                        } else if (current < 0) {
                            status(if (items.isEmpty()) emptyHint else "")
                        } else if (startAtOldest) {
                            if (end) { startAtOldest = false; showFrame(items.lastIndex) } else fetch()
                        } else { updateCaption(); updateControls(); if (!end) fetch() }
                    }
            }
        }
    }

    private fun focusAfterLayout(target: () -> View?) {
        if (accessibility?.isTouchExplorationEnabled != true) return
        root.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                root.viewTreeObserver.removeOnPreDrawListener(this)
                if (usable()) target()?.performAccessibilityAction(
                    AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null,
                )
                return true
            }
        })
    }

    private fun overview(restoreFocus: Boolean = false) {
        val returnKey = openedTileKey ?: items.getOrNull(current)?.key
        openedTileKey = null
        dragging = false
        loadingFrame = false
        stop(); pending?.cancel(true); requested++
        current = -1
        canvas.show(null)
        reader.visibility = if (inlineClosed == null) View.GONE else View.VISIBLE; zoom.visibility = View.GONE
        grid.visibility = if (inlineClosed == null) View.VISIBLE else View.GONE
        back.text = "關閉"; title.text = "截圖總覽"
        title.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        status(if (items.isEmpty() && end) emptyHint else "")
        if (inlineClosed != null) updateControls()
        grid.setSelectionFromTop(gridTop.coerceAtMost(items.lastIndex).coerceAtLeast(0), gridOffset)
        if (restoreFocus) focusAfterLayout {
            if (current >= 0) null
            else (0 until grid.childCount)
                .mapNotNull { grid.getChildAt(it) as? Tile }
                .firstOrNull { it.key == returnKey } ?: title
        }
    }

    private fun seekToThumb() {
        val index = items.lastIndex - seek.progress
        if (end && index in items.indices && index != current) {
            stop()
            showFrame(index, manual = !dragging, scrubbing = true)
        }
    }

    private fun showFrame(index: Int, manual: Boolean = false, scrubbing: Boolean = false) {
        val item = items.getOrNull(index) ?: return
        val entering = current < 0
        val generation = ++requested
        current = index
        loadingFrame = true
        if (openedTileKey == null && index !in gridTop until gridTop + gridVisible) {
            gridTop = index; gridOffset = 0
        }
        pending?.cancel(true); main.removeCallbacks(advance)
        if (!scrubbing && !playing) canvas.show(null)
        canvas.visibility = View.VISIBLE
        grid.visibility = View.GONE; reader.visibility = View.VISIBLE; zoom.visibility = View.VISIBLE
        back.text = "總覽"; title.text = item.time
        title.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        updateCaption(announce = manual)
        if (entering) focusAfterLayout { caption.takeIf { current >= 0 } }
        status(if (canvas.drawable == null) "開啟截圖…" else "", loading = canvas.drawable == null)
        updateControls()
        pending = imageWorker.submit {
            val result = runCatching { item.read(RecordingRules.MAX_IMAGE_EDGE) }
            main.post {
                val pixels = result.getOrNull()
                if (!usable() || generation != requested) { pixels?.recycle(); return@post }
                loadingFrame = false
                if (pixels == null) {
                    stop()
                    canvas.show(null)
                    // Inline keeps the bounded frame so the error sits inside it and the slider does not jump.
                    if (inlineClosed == null) canvas.visibility = View.GONE
                    status(if (result.isFailure) "這張截圖暫時無法載入" else "這張截圖已到期或移除。", true)
                } else {
                    canvas.show(pixels); status()
                    if (playing && current > 0) main.postDelayed(advance, 1000) else stop()
                }
                updateControls()
                if (dragging) seekToThumb()
            }
        }
        if (!end) fetch()
    }

    private fun updateCaption(announce: Boolean = false) {
        val item = items.getOrNull(current) ?: return
        caption.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
        caption.text = if (inlineClosed != null) TimelineReading.replayPosition(item.time, items.size - current, items.size, end) else
            "${item.app}  ·  ${current + 1} / ${items.size}${if (end) "" else "+"}"
        if (announce) caption.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        val total = if (end) "共 ${items.size} 張" else "目前已讀取 ${items.size} 張"
        caption.contentDescription = "${item.time}，${item.app}，第 ${if (inlineClosed != null) items.size - current else current + 1} 張，$total"
    }

    private fun move(direction: Int) {
        stop()
        showFrame(current - direction, manual = true)
    }

    private fun updateControls() {
        seek.max = items.lastIndex.coerceAtLeast(0)
        seek.isEnabled = end && items.size > 1
        if (!dragging) seek.progress = items.lastIndex - current
        seek.stateDescription = items.getOrNull(current)?.time
        firstTime.text = items.lastOrNull()?.time?.let(TimelineReading::unbreakable)
        lastTime.text = items.firstOrNull()?.time?.let(TimelineReading::unbreakable)
        range.visibility = if (seek.isEnabled) View.VISIBLE else View.GONE
        seek.visibility = if (items.size > 1) View.VISIBLE else View.GONE
        controls.visibility = if (inlineClosed != null && current < 0) View.GONE else View.VISIBLE
        caption.visibility = if (current < 0) View.GONE else View.VISIBLE
        prev.isEnabled = current < items.lastIndex; next.isEnabled = current > 0
        play.isEnabled = items.size > 1 && (playing || !loadingFrame && canvas.drawable != null)
        zoom.isEnabled = !loadingFrame && canvas.drawable != null
        inlineZoom?.isEnabled = zoom.isEnabled
        play.text = if (playing) "暫停" else "播放"
        for (button in listOfNotNull(prev, next, play, inlineZoom)) button.alpha = if (button.isEnabled) 1f else .45f
        delete.visibility = if (remove == null || inlineClosed != null) View.GONE else View.VISIBLE
    }

    private fun stop() { if (startAtOldest) status(); startAtOldest = false; playing = false; main.removeCallbacks(advance); play.text = "播放" }
    private fun leavePage() { if (current >= 0) overview(restoreFocus = true) else dismiss() }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, navigateBack)
    }

    override fun onDetachedFromWindow() {
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(navigateBack)
        super.onDetachedFromWindow()
    }

    private fun confirmRemoval() {
        val action = remove ?: return
        val item = items.getOrNull(current) ?: return
        stop()
        confirmation = AlertDialog.Builder(activity).setTitle("刪除這張截圖？")
            .setMessage("從伺服器刪除 ${item.time} 的這張截圖，無法復原。")
            .setNegativeButton("取消", null).setPositiveButton("刪除") { _, _ ->
                if (!usable()) return@setPositiveButton
                indexWorker.execute {
                    val result = runCatching { action(item) }
                    main.post {
                        if (!usable()) return@post
                        if (result.isFailure) { status("刪除未完成，請稍後再試。", error = true); return@post }
                        items.remove(item); cache.remove(item.key); onRemoved()
                        adapter.notifyDataSetChanged(); overview()
                    }
                }
            }.create().also {
                if (RecordingSettings(activity).protectAppScreen) it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                it.show()
            }
    }

    override fun dismiss() {
        if (!closed) {
            closed = true; confirmation?.dismiss(); stop()
            imageWorker.shutdownNow(); indexWorker.shutdownNow(); thumbs.shutdownNow()
            canvas.show(null); grid.adapter = null; cache.evictAll()
            val onClose = inlineClosed
            if (onClose != null) {
                inlineClosed = null
                (root.parent as? ViewGroup)?.removeView(root)
                onClose()
                return
            }
        }
        super.dismiss()
    }

    private inner class Tile : LinearLayout(activity) {
        val picture = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val time: TextView
        val app: TextView
        var job: Future<*>? = null
        var key = ""
        init {
            orientation = VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            background = ui.shape(Palette.CANVAS, 10f); clipToOutline = true
            addView(picture, ui.lp(height = ui.dp(142)))
            time = ui.text(this, "", 13f, Palette.INK, bold = true).apply { gravity = Gravity.CENTER; minHeight = ui.dp(22) }
            app = ui.meta(this, "", bottom = 4).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            time.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            app.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    private inner class Tiles : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, reused: View?, parent: ViewGroup): View {
            val tile = reused as? Tile ?: Tile()
            val item = items[position]
            if (tile.key == item.key) return tile
            tile.job?.cancel(true)
            thumbs.purge()
            tile.key = item.key; tile.time.text = item.time; tile.app.text = item.app
            tile.contentDescription = "${item.time}，${item.app}，開啟截圖"
            val cached = cache.get(item.key)
            tile.picture.visibility = View.VISIBLE
            tile.picture.setImageBitmap(cached)
            if (cached == null && !closed) tile.job = thumbs.submit {
                val pixels = runCatching { item.read(240) }.getOrNull()
                main.post {
                    if (!usable()) { pixels?.recycle(); return@post }
                    if (pixels != null) cache.put(item.key, pixels)
                    if (tile.key == item.key) {
                        tile.picture.setImageBitmap(pixels)
                        tile.picture.visibility = if (pixels == null) View.GONE else View.VISIBLE
                    }
                }
            }
            return tile
        }
    }
}
