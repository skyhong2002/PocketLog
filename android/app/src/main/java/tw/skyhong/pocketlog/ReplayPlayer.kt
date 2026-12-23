package tw.skyhong.pocketlog

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.util.concurrent.Executors

internal class ReplayOffline : java.io.IOException() {
    companion object {
        const val HINT = "手機未保留這段回放。連線後可重試。"
    }
}

internal enum class ReplaySpeed(val rate: Float) {
    READING(1f), HALF(.5f), NORMAL(1f), DOUBLE(2f), QUADRUPLE(4f);

    val label get() = if (this == READING) "慢讀" else ReplayTimeline.speedLabel(rate)
    val menuLabel get() = "$label ▾"
    val description get() = if (this == READING) "慢讀 · 每張 2 秒" else "縮時 $label"
}

/** One moment of a replay, oldest first. [read] rechecks availability whenever pixels are requested. */
internal class ReplayFrame @JvmOverloads constructor(
    val key: String, val at: Long, val time: String, val app: String,
    /** False for a phone capture still waiting to upload: only saved copies can be deleted. */
    val removable: Boolean = true,
    /** Not on the server yet: the one place a replay says anything about where a moment lives. */
    val unsynced: Boolean = false,
    val onPhone: Boolean = false,
    val expiresAt: Long = Long.MAX_VALUE,
    // After the shorter archive lifetime, require a fresh queue read even on cache hits.
    val recheckAt: Long = Long.MAX_VALUE,
    val moment: ReplayMoment? = null,
    activityDescription: () -> String? = { null },
    val remoteFallback: ((Int) -> Bitmap?)? = null,
    val read: (Int) -> Bitmap?,
) {
    // Resolve the matching visit only when the viewer requests picture information.
    val activityDescription by lazy(activityDescription)
}

/** Decoded pictures shared by an in-card player and its full-screen view. */
internal class ReplayCache : LruCache<String, Bitmap>(
    (Runtime.getRuntime().maxMemory() / 8).coerceIn(16L * 1024 * 1024, 48L * 1024 * 1024).toInt(),
) {
    // Shared by the card and dialog. A small picture between large ones
    // must not expand the read window and evict the next picture.
    var largestPictureBytes = 0
        private set

    fun store(key: String, picture: Bitmap) {
        largestPictureBytes = maxOf(largestPictureBytes, picture.byteCount)
        put(key, picture)
    }

    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

/**
 * The one replay player for every source. Phone copies and server copies go through the same
 * index → continuous playback clock → picture pipeline, so they look and behave identically:
 * a video frame, a continuous progress bar with elapsed/total time, play/pause, ±1 or 5 s, speed and
 * full screen. Pictures are decoded one at a time, a few ahead of the playhead, and the previous
 * picture stays on screen until the next is ready.
 */
internal class ReplayPlayer(
    private val activity: Activity,
    private val heading: String,
    private val allowed: () -> Boolean,
    private val load: (poster: (ReplayFrame) -> Unit, partial: (List<ReplayFrame>) -> Unit) -> List<ReplayFrame>,
    private val emptyHint: String,
    private val initialKey: String? = null,
    private val initialPosition: Long? = null,
    startPlaying: Boolean = false,
    initialSpeed: ReplaySpeed = sessionSpeed,
    private val remove: ((ReplayFrame) -> Unit)? = null,
    /** Where this replay was last left, so leaving the app and coming back resumes there. */
    private val memoryKey: String? = null,
    private val rangeStart: Long = 0L,
    private val bookmarkWindow: LongRange? = null,
    private val checkpoint: ((ReplayCheckpoint.Point?, ReplayMoment?) -> Unit)? = null,
    private val periodDay: ReplayPeriodDay? = null,
    /** Pictures read at once: 2 for the server (network), 1 for the phone (local decrypt). */
    private val readers: Int = 1,
    private val onRemoved: () -> Unit = {},
    private val afterUpload: ((ReplayFrame, ReplayUpload) -> ReplayFrame?)? = null,
    private val verifiedUploads: (() -> List<ReplayFrame>)? = null,
    private val cache: ReplayCache = ReplayCache(),
    /** Set when this dialog is the full-screen view of an in-card player: position, playing, speed, removed keys and viewport. */
    private val onExitFullscreen: ((Long, Boolean, ReplaySpeed, Set<String>, ScreenshotCanvas.Viewport?) -> Unit)? = null,
) : Dialog(activity, android.R.style.Theme_Material_NoActionBar) {
    private val ui = Ui(activity)
    private val main = Handler(Looper.getMainLooper())
    private val expiry = Runnable { checkExpiry() }
    private val indexWorker = Executors.newSingleThreadExecutor()
    private val parallelReads = readers.coerceIn(1, 2)
    private val imageWorker = Executors.newFixedThreadPool(parallelReads + 1)
    private var frames: List<ReplayFrame> = emptyList()
    private var timeline = ReplayTimeline(emptyList())
    private val failed = mutableMapOf<String, Boolean>() // key -> true when reading threw (vs expired/removed)
    private val removedKeys = mutableSetOf<String>()
    private val inflight = mutableSetOf<String>()
    private val missingLocal = mutableSetOf<String>()
    private val rechecked = mutableSetOf<String>()
    private fun local(frame: ReplayFrame) = frame.onPhone && frame.key !in missingLocal
    private val localReads = mutableSetOf<String>()
    private var slowPhoneRead: String? = null
    // Returning to the card can race the UI callback for a full-screen
    // prefetch. Skip speculative duplicates until that result arrives.
    private val returningReads = mutableMapOf<ReplayFrame, ReplayPlayer>()
    private var returnToCard: ReplayPlayer? = null
    private var indexed = false
    private var announcedReady = false
    private data class IndexUpdate(val frames: List<ReplayFrame>, val partial: Boolean)
    private var deferredIndex: IndexUpdate? = null
    private lateinit var gapHint: TextView
    private lateinit var stageNotice: TextView
    private var transientNotice: String? = null
    private lateinit var chapters: android.widget.Button
    private fun showingPreview() = opening.active && shownBitmap != null && shown in frames.indices && shown != wanted
    private val clearGap = Runnable {
        transientNotice = null
        gapHint.text = when {
            showingPreview() -> "預覽"
            resumeAfterIndex -> "確認後續"
            continuationKey != null -> "可續播"
            awaitingIndex -> "目前可播"
            timeline.gapCount > 0 -> "${timeline.gapCount} 處空檔"
            speed == ReplaySpeed.READING -> "每張 2 秒"
            else -> "縮時播放"
        }
        updatePanControls()
    }
    private lateinit var pending: TextView
    private var awaitingIndex = false
    // A visual cue for the last playback only. The percentage is never
    // used to seek, checkpointed or restored from task state.
    private data class Bookmark(val time: Long, val digest: String? = null, val fraction: Double = 0.0,
                                val playedPercent: Int? = null) {
        fun exact(frames: List<ReplayFrame>) = frames.indexOfFirst {
            it.at == time && (digest == null || it.moment?.bookmarkDigest() == digest)
        }
    }
    private var pendingBookmark: Bookmark? = null
    // Bound the wait at the local end independently of the network deadline.
    // Full screen inherits the same deadline. A later index can still extend the paused replay.
    private var timedOutTail: String? = null
    // A late continuation belongs to this paused capture. Its cue
    // stays with the controls until the viewer plays or moves.
    private var continuationKey: String? = null
        set(value) {
            if (field == value) return
            field = value
            if (::gapHint.isInitialized) clearGap.run()
        }
    private val stopWaiting = Runnable {
        timedOutTail = frames.lastOrNull()?.key
        waitUntil = 0L
        announce("已播完手機上的畫面")
    }
    private val resumeAfterIndex get() = waitUntil != 0L
    private var waitUntil = 0L
        set(value) {
            if (field == value) return
            field = value
            main.removeCallbacks(stopWaiting)
            if (value != 0L) main.postAtTime(stopWaiting, value)
            if (::seek.isInitialized) {
                if (value != 0L) announce("已播完，正在確認是否有後續畫面")
                clearGap.run()
                renderClock()
            }
        }
    private var closed = false
    private var inlineZoom: ((Boolean) -> Unit)? = null
    private var inlineClosed: (() -> Unit)? = null
    private var inline = false
    private var position = 0L
    private var playing = false
    private var dragging = false
    private var resumeAfterDrag = false
    private var scrubOrigin = 0L
    private var scrubAnchor = 0f
    private var fineScrub = false
    private var showFineHint = false
    private var speed = initialSpeed
    private var shown = -1
    private var wanted = -1
    private var lastTick = 0L
    private var localDelay = 0L
    private var bufferingSince = 0L
    private val opening = ReplayOpening()
    private var retryingTail: String? = null
    private var confirmation: AlertDialog? = null
    private var fullscreen: ReplayPlayer? = null
    private val navigateBack = OnBackInvokedCallback { dismiss() }

    // Built in [build]; dark for full screen, the card palette inline.
    private lateinit var root: LinearLayout
    private lateinit var stage: FrameLayout
    private lateinit var canvas: ScreenshotCanvas
    private var restoreView: Pair<String, ScreenshotCanvas.Viewport?>? = null
    private lateinit var labels: LinearLayout
    private lateinit var stamp: TextView
    private lateinit var scrubTime: TextView
    private val clearJump = Runnable { if (!dragging) scrubTime.visibility = View.GONE }
    private lateinit var fade: ImageView
    private lateinit var info: LinearLayout
    private lateinit var directions: LinearLayout
    private lateinit var panToggle: android.widget.Button
    private var panExpanded = false
    private lateinit var details: ImageButton
    private var retryButton: ImageButton? = null
    private var pictureInfo: AlertDialog? = null
    private lateinit var zoom: ImageButton
    private lateinit var bar: LinearLayout
    private var sidePanel: android.widget.ScrollView? = null
    private var chromeHidden = false
    private var shownBitmap: Bitmap? = null
        set(value) {
            field = value
            if (value == null) {
                pictureInfo?.dismiss()
                if (::details.isInitialized) details.isEnabled = false
            }
        }
    private var backgrounded = false
    // Only a Play action or an already playing full-screen handoff requests a start.
    // Consume it once. Later list refreshes must not restart a paused player.
    private var playWhenReady = startPlaying
    private data class Tap(val time: Long, val position: Long, val playing: Boolean)
    private var tapUndo: Tap? = null
    // Rechecked when it fires: TalkBack or keyboard focus may have arrived during the delay.
    private var touching = false
    private fun canHideChrome(): Boolean {
        if (touching || dragging || backgrounded || assisted()) return false
        if (!canvas.enlarged) return playing
        // An enlarged picture can use the full window even while paused.
        return !resumeAfterIndex && shownBitmap != null &&
            pictureInfo?.isShowing != true && confirmation?.isShowing != true && overlay.visibility != View.VISIBLE
    }
    private val hideChrome = Runnable { if (canHideChrome()) setChrome(false) }
    private lateinit var announcer: TextView
    private var playIcon = 0
    private lateinit var overlay: LinearLayout
    private lateinit var spinner: ProgressBar
    private lateinit var message: TextView
    private lateinit var retry: android.widget.Button
    private lateinit var seek: SeekBar
    private var captureMarks = emptyList<String>()
    private lateinit var times: LinearLayout
    private lateinit var steps: LinearLayout
    private lateinit var elapsed: TextView
    private lateinit var total: TextView
    private lateinit var controls: LinearLayout
    private lateinit var play: ImageButton
    private lateinit var rewind: android.widget.Button
    private lateinit var forward: android.widget.Button
    private lateinit var previousPicture: android.widget.Button
    private lateinit var nextPicture: android.widget.Button
    private lateinit var speedButton: android.widget.Button
    private var fullButton: ImageButton? = null
    private lateinit var refresh: android.widget.Button
    private var retryIndex: ((Boolean) -> Unit)? = null
    private var offlineIndex = false
    private var retryOnReturn: (() -> Unit)? = null
    private var nextReturnCheck = 0L
    private var retryAction: (() -> Unit)? = null
    private lateinit var buffered: android.widget.Button

    private val tick = object : Runnable {
        override fun run() {
            if (!playing || closed) return
            val now = SystemClock.uptimeMillis()
            advance((now - lastTick).coerceAtMost(250))
            lastTick = now
            if (playing) main.postDelayed(this, if (speed == ReplaySpeed.QUADRUPLE) 16L else FRAME_MS)
        }
    }

    init {
        window?.apply {
            if (RecordingSettings(activity).protectAppScreen) addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setLayout(-1, -1)
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(STAGE))
            decorView.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        setOnShowListener {
            if (closed) return@setOnShowListener
            build(dark = true)
            setContentView(root)
            if (onExitFullscreen != null) {
                // A paused picture may never redraw after switching from touch
                // to keyboard. Keep retry reachable as focus enters the controls.
                root.viewTreeObserver.addOnGlobalFocusChangeListener { _, _ ->
                    if (!closed && retryIndex != null) updateRetry()
                }
            }
            // Full screen hides the system bars like a video player; a swipe brings them back briefly.
            window?.insetsController?.let {
                it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                it.hide(android.view.WindowInsets.Type.systemBars())
            }
            start()
        }
    }

    /**
     * The stage caption shows hours and minutes only, so it never ticks in 10-second steps or jumps
     * back on pause; the exact second stays in the spoken labels.
     */
    private fun updateCaption(frame: ReplayFrame) {
        val time = frame.time.take(5) + if (labels.isClickable) " ▾" else ""
        val label = TimelineReading.keepTokens(time, frame.app)
        if (stamp.text != label) stamp.text = label
    }

    private fun spoken(frame: ReplayFrame) =
        (if (showingPreview()) "預覽畫面，" else "回放畫面，") + "${frame.time}，${frame.app}" + if (frame.unsynced) "，${TimelineReading.UNSYNCED}" else ""

    /** Capture time on screen now, handed to the other source when switching. */
    fun currentAt(): Long? = frames.getOrNull(timeline.frameAt(position))?.at?.takeIf { indexed }
    // Refine the current card only after a settled phone-only lookup.
    // A single slow read or speculative miss cannot establish a failure.
    enum class PhoneResult { UNREADABLE, GAP, CONTINUOUS }
    fun phoneResult(): PhoneResult? {
        if (!indexed || loading || awaitingIndex || frames.isEmpty() || frames.any { !it.onPhone }) return null
        return when {
            frames.all { it.key in failed && it.key !in missingLocal && it.key !in inflight } -> PhoneResult.UNREADABLE
            !announcedReady -> null
            timeline.gapCount > 0 -> PhoneResult.GAP
            else -> PhoneResult.CONTINUOUS
        }
    }

    fun isPlaying() = playing
    fun awaitingFirstPlay() = usable() && !backgrounded && !indexed && playWhenReady

    private var otherPart: Pair<String, () -> Unit>? = null
    private var automaticPart: (() -> Unit)? = null
    private var partProbe: java.util.concurrent.Future<*>? = null

    fun offerOtherPart(label: String, open: () -> Unit) {
        otherPart = label to open
    }

    fun recoverOpening(find: () -> Int?, open: (Int) -> Unit) {
        automaticPart = {
            // Do not queue this behind a server lookup. Dismissal stops
            // the image workers, and user input supersedes the search.
            partProbe = imageWorker.submit {
                val next = runCatching(find).getOrNull()
                main.post {
                    if (partProbe == null) return@post
                    partProbe = null
                    if (next != null && usable() && !backgrounded && !playing && !dragging &&
                        !announcedReady && shownBitmap == null && fullscreen == null &&
                        frames.isNotEmpty() && frames.all { it.onPhone && it.key in failed }) open(next)
                }
            }
        }
    }

    private fun cancelRecovery() {
        automaticPart = null
        partProbe?.cancel(true)
        partProbe = null
    }

    private fun clockFor(list: List<ReplayFrame>) =
        ReplayTimeline(list.map { it.at }, reading = speed == ReplaySpeed.READING)

    // Activity recreation keeps only navigation data. Images, views and
    // readers always belong to the old Activity and are released on destroy.
    data class Reopen(val key: String, val full: Boolean, val viewport: ScreenshotCanvas.Viewport?, val playing: Boolean,
                      val standalone: Boolean = false)
    private var reopening: Reopen? = null
    private var continueAfterRotation = false

    fun recreationState(): Reopen? {
        val key = memoryKey ?: return null
        val top = fullscreen ?: this
        if (closed || !top.indexed || top.frames.isEmpty() || top.confirmation?.isShowing == true) return null
        return Reopen(key, top !== this, top.canvas.readingPoint, continueAfterRotation, standalone = !inline)
    }

    fun reopen(state: Reopen) {
        check(state.key == memoryKey)
        reopening = state
        playWhenReady = false
    }

    fun background(rotating: Boolean = false) {
        continueAfterRotation = rotating && (fullscreen ?: this).playing
        backgrounded = true
        main.removeCallbacks(verify)
        fullscreen?.background()
        pauseForDetails()
    }

    fun pauseForDetails() {
        cancelRecovery()
        timedOutTail = null
        resumeAfterDrag = false
        waitUntil = 0L
        playWhenReady = false
        if (playing) pause(announce = false, keepBookmark = true)
        remember()
    }

    fun foreground() {
        if (closed) return
        val returning = backgrounded
        backgrounded = false
        fullscreen?.foreground()
        if (returning && onExitFullscreen == null) retryOnReturn?.invoke()
        expireFrames()
        // A normal foreground return can restart validation without autoplay.
        scheduleVerification()
    }

    private fun bookmark() = memoryKey?.let { positions.get(it) }
        ?.let { it.copy(time = it.time + rangeStart) }
        ?.takeIf { bookmarkWindow == null || it.time in bookmarkWindow }

    private fun remember() {
        val source = fullscreen?.takeIf { it.indexed } ?: this
        if (memoryKey == null || !source.indexed || source.frames.isEmpty()) return
        // A failed read must not replace a previous bookmark or create a
        // resume cue for a picture that the viewer never saw. Pending seeks
        // still survive rotation, even before the first decode completes.
        val index = source.timeline.frameAt(source.position)
        val frame = source.frames[index]
        val displayed = source.shown == index && source.shownBitmap != null && !source.showingPreview()
        val atEnd = source.position >= source.timeline.duration
        if (source.pendingBookmark == null && frame.key in source.failed) return
        if (source.pendingBookmark == null && atEnd && displayed) {
            positions.remove(memoryKey)
            if (periodDay != null) ReplayPeriodDay.clear()
            checkpoint?.invoke(null, null)
            return
        }
        val point = source.pendingBookmark ?: run {
            val tied = source.frames.getOrNull(index - 1)?.at == frame.at || source.frames.getOrNull(index + 1)?.at == frame.at
            // Preserve the requested position through a slow seek, but only
            // credit progress for the actual picture on the stage.
            val percent = if (displayed)
                (100 * source.position / source.timeline.duration).toInt().coerceIn(0, 99) else null
            Bookmark(frame.at, if (tied) frame.moment?.bookmarkDigest() else null,
                // A seek to the end can finish before the last picture arrives.
                // Give that picture its full hold when the viewer comes back.
                if (atEnd) 0.0 else source.timeline.fractionAt(source.position), percent)
        }
        val offset = point.time - rangeStart
        positions.put(memoryKey, point.copy(time = offset))
        if (periodDay != null && (source.pendingBookmark != null || source.dragging)) ReplayPeriodDay.clear()
        if (source.pendingBookmark == null && !source.dragging) {
            periodDay?.remember(frame.moment?.takeIf { point.playedPercent != null }, point.fraction)
            checkpoint?.invoke(ReplayCheckpoint.Point(memoryKey, offset, point.fraction, point.digest), frame.moment)
        }
    }

    /** Mount the player inside one expanded timeline period; collapsed cards read nothing. */
    fun showIn(host: LinearLayout, onZoomMode: ((Boolean) -> Unit)? = null, onClose: () -> Unit) {
        inline = true
        inlineClosed = onClose
        inlineZoom = onZoomMode
        build(dark = false)
        // Leave room for the actual caption, progress and transport rows, including
        // wrapping, zoom controls and the space outside the list occupied by navigation.
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (stage.layoutParams.height <= 0 || closed) return@addOnLayoutChangeListener
            val list = generateSequence(root.parent) { it.parent }.filterIsInstance<android.widget.ScrollView>().firstOrNull()
                ?: return@addOnLayoutChangeListener
            if (list.height <= 0) return@addOnLayoutChangeListener
            val room = list.height - ui.dp(24) - (root.height - stage.height)
            val height = minOf(stageHeight(), maxOf(ui.dp(160), room))
            if (height != stage.layoutParams.height) stage.layoutParams = stage.layoutParams.apply { this.height = height }
        }
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                main.post { if (!root.isAttachedToWindow && !closed) dismiss() }
            }
        })
        host.addView(root, ui.lp())
        start()
    }

    private fun build(dark: Boolean) {
        val ink = if (dark) Color.WHITE else Palette.INK
        val muted = if (dark) 0xCCFFFFFF.toInt() else Palette.MUTED
        root = ui.column(null).apply {
            if (dark) setBackgroundColor(STAGE) else {
                setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4))
                background = ui.shape(Palette.PAPER, 10f)
            }
            accessibilityPaneTitle = if (dark) "$heading · 回放" else null
            // Full screen: a tap anywhere (including the dark bands) brings hidden controls back. A touch
            // listener, not a click listener, so TalkBack does not merge the player into one item.
            if (!dark) {
                // Empty space between controls belongs to the player, not the clickable card.
                // Let the parent ScrollView intercept a vertical swipe as usual.
                setOnTouchListener { _, _ -> true }
            } else setOnTouchListener { _, event ->
                if (chromeHidden && event.actionMasked == android.view.MotionEvent.ACTION_UP) { setChrome(true); true } else chromeHidden
            }
        }
        // Keep secondary actions in the header so the entire track is available for seeking.
        bar = ui.horizontal(root, 4).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (dark) setPadding(ui.dp(8), 0, ui.dp(8), 0)
        }
        val closeLabel = when {
            !dark -> "收合時段回放"
            onExitFullscreen != null -> "結束全螢幕，返回卡片"
            else -> "關閉回放"
        }
        icon(bar, R.drawable.ic_close, closeLabel, ink) { dismiss() }.apply { tooltipText = closeLabel }
        val headingGroup = ui.horizontal(bar, if (inline) 0 else 4).apply { layoutParams = ui.lp(0, weight = 1f) }
        val title = ui.text(headingGroup, if (dark) heading else "時段回放", 15f, ink, bold = true).apply {
            layoutParams = ui.lp(0, weight = 1f)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            isAccessibilityHeading = true
        }
        refresh = ui.button(headingGroup, "重試載入", Ui.Tone.TEXT) { retryLoading() }.apply {
            textSize = 14f
            setTextColor(ink)
            setPadding(ui.dp(6), 0, ui.dp(6), 0)
            contentDescription = "重試載入其他回放畫面"
            tooltipText = contentDescription
            setOnKeyListener { _, code, event -> code != KeyEvent.KEYCODE_SPACE && key(code, event) }
            visibility = View.GONE
        }
        // Allow a late retry action to move below the heading at large font sizes.
        val retryWidth = maxOf(ui.dp(48), kotlin.math.ceil(refresh.paint.measureText(refresh.text.toString())).toInt() + ui.dp(14))
        refresh.layoutParams = ui.lp(retryWidth)
        val headingWidth = title.paint.measureText("時段回放") + ui.dp(6) + retryWidth
        headingGroup.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val stack = right - left < headingWidth
            if (stack != (headingGroup.orientation == LinearLayout.VERTICAL)) {
                headingGroup.orientation = if (stack) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                title.layoutParams = if (stack) ui.lp() else ui.lp(0, weight = 1f)
            }
        }
        // 2. The picture: a dark video stage, with the capture moment as a quiet caption.
        stage = FrameLayout(activity).apply {
            background = ui.shape(STAGE, if (dark) 0f else 10f); clipToOutline = true
        }
        canvas = ScreenshotCanvas(activity, onTap = { tapped() }, onScrub = ::scrub, undoFirstTap = ::undoFirstTap,
            describePicture = ::describePicture,
            hasActivityDescription = { frames.getOrNull(shown)?.activityDescription != null },
            tapLabel = { if (resumeAfterIndex) "取消續播" else if (playing) "暫停" else if (position >= timeline.duration && frames.isNotEmpty()) "重新播放" else "播放" }) { enlarged ->
            if (::zoom.isInitialized) labelZoom(enlarged)
            if (!inline) setChrome(true)
        }
        canvas.contentDescription = "正在載入回放"
        canvas.setOnKeyListener { _, code, event -> key(code, event) }
        stage.addView(canvas, FrameLayout.LayoutParams(-1, -1))
        // The outgoing picture fades over the incoming one, so playback reads as motion, not slides.
        fade = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        stage.addView(fade, FrameLayout.LayoutParams(-1, -1))
        fun stageLabel() = TextView(activity).apply {
            gravity = Gravity.CENTER
            textSize = 15f
            setTextColor(Color.WHITE)
            background = ui.shape(0xDF101710.toInt(), 12f)
            setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        // Keep status out of the names of the chapter and pan controls.
        stageNotice = stageLabel().apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES }
        stage.addView(stageNotice, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = ui.dp(8)
        })
        // Keep the requested capture time separate, even if decoding trails the finger.
        scrubTime = stageLabel()
        stage.addView(scrubTime, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = ui.dp(8)
        })
        overlay = ui.column(null).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = ui.shape(Palette.PAPER, 12f, Palette.BORDER)
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(6))
            visibility = View.GONE
        }
        spinner = ProgressBar(activity).apply {
            isIndeterminate = true; indeterminateTintList = ColorStateList.valueOf(Palette.ACCENT_DARK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            this@ReplayPlayer.overlay.addView(this, LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = ui.dp(6) })
        }
        message = ui.meta(overlay, "").apply { gravity = Gravity.CENTER }
        retry = ui.button(overlay, "重試", Ui.Tone.OUTLINE) { retryAction?.invoke() }.apply {
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(4) }
        }

        buffered = ui.button(overlay, "", Ui.Tone.OUTLINE) {}.apply { visibility = View.GONE }

        stage.addView(overlay, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply { setMargins(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12)) })
        root.addView(stage, if (dark) ui.lp(height = 0, weight = 1f) else ui.lp(height = stageHeight(), top = ui.dp(2)))
        // Captions and actions get their own space, leaving every corner readable.
        info = ui.horizontal(null, 6).apply { setPadding(ui.dp(8), 0, ui.dp(4), 0) }
        root.addView(info, root.indexOfChild(stage), ui.lp())
        // The two caption lines share one touch target, so a retry can
        // wrap the pending count without moving the playback controls.
        labels = ui.horizontal(info, 4).apply {
            layoutParams = ui.lp(0, weight = 1f)
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ui.dp(48)
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (host.isClickable) {
                        info.className = android.widget.Button::class.java.name
                        info.setCanOpenPopup(true)
                        val time = frames.getOrNull(shown)?.time
                        info.stateDescription = if (time != null && pending.visibility == View.VISIBLE)
                            "$time，${pending.text}" else time
                    }
                }
            }
        }
        val caption = ui.column(labels).apply { layoutParams = ui.lp(0, weight = 1f) }
        val compactTitle = if (onExitFullscreen != null) ui.text(caption, heading, 14f, ink, bold = true).apply {
            visibility = View.GONE
            maxLines = 1
            includeFontPadding = false
            ellipsize = android.text.TextUtils.TruncateAt.END
            // The dialog already supplies the full title as its pane name.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        } else null
        stamp = ui.text(caption, "", 13f, muted).apply {
            includeFontPadding = false
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        pending = ui.text(labels, "", 12f, muted).apply {
            layoutParams = ui.lp(-2)
            visibility = View.GONE
        }
        val actions = ui.horizontal(info, 0).apply {
            layoutParams = ui.lp(-2)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        // Keep information and zoom in fixed positions. The retry target
        // appears to their left only when another lookup could help.
        if (onExitFullscreen != null && refresh.paint.fontSpacing <= ui.dp(22)) {
            retryButton = icon(actions, R.drawable.ic_refresh_list, "重試載入其他回放畫面", ink) { retryLoading() }.apply {
                tooltipText = contentDescription
                visibility = View.GONE
            }
        }
        details = icon(actions, R.drawable.ic_replay_info, "查看畫面資訊", ink) { showPictureInfo() }.apply {
            tooltipText = contentDescription
        }
        zoom = icon(actions, R.drawable.ic_replay_zoom_in, "放大畫面", ink) {
            tapUndo = null
            canvas.toggleZoom()
        }.apply { tooltipText = contentDescription }
        val actionWidth = ui.dp(if (retryButton == null) 96 else 144)
        val config = activity.resources.configuration
        val landscape = dark && config.screenWidthDp >= 560 && config.screenHeightDp <= 500 && config.screenWidthDp > config.screenHeightDp
        if (inline || (onExitFullscreen != null && !landscape)) {
            // The card already has a heading. In portrait full screen, put
            // it above the capture time within the same 48 dp touch target.
            val captionWidth = maxOf(stamp.paint.measureText("00:00 ▾ · Notes"), pending.paint.measureText("999 個尚未上傳"))
            val compactWidth = ui.dp(48) + ui.dp(4) + ui.dp(6) + actionWidth + retryWidth + captionWidth
            bar.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
                val compact = right - left - bar.paddingLeft - bar.paddingRight >= compactWidth
                if (compact != (info.parent === headingGroup)) {
                    (info.parent as ViewGroup).removeView(info)
                    title.visibility = if (compact) View.GONE else View.VISIBLE
                    compactTitle?.visibility = if (compact) View.VISIBLE else View.GONE
                    if (compact) {
                        info.setPadding(0, 0, 0, 0)
                        headingGroup.addView(info, 0, ui.lp(0, weight = 1f))
                    } else {
                        info.setPadding(ui.dp(8), 0, ui.dp(4), 0)
                        root.addView(info, root.indexOfChild(stage), ui.lp())
                    }
                }
            }
        }
        info.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            // Keep the time and the upload count legible even with a long
            // app name. At large font sizes move the actions below both.
            val available = right - left - info.paddingLeft - info.paddingRight
            val countWidth = pending.paint.measureText("999 個尚未上傳")
            val lineWidth = stamp.paint.measureText("00:00 ▾ · Notes") + ui.dp(4) + countWidth
            val stackActions = available < maxOf(countWidth, stamp.paint.measureText("00:00 ▾ · App")) + ui.dp(6) + actionWidth
            val stackLabels = (if (stackActions) available else available - ui.dp(6) - actionWidth) < lineWidth
            if (stackActions != (info.orientation == LinearLayout.VERTICAL)) {
                info.orientation = if (stackActions) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                labels.layoutParams = if (stackActions) ui.lp() else ui.lp(0, weight = 1f)
                actions.layoutParams = ui.lp(if (stackActions) -1 else -2)
            }
            if (stackLabels != (labels.orientation == LinearLayout.VERTICAL)) {
                labels.orientation = if (stackLabels) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                caption.layoutParams = if (stackLabels) ui.lp() else ui.lp(0, weight = 1f)
            }
        }
        // Keep a single-tap alternative to dragging a magnified picture.
        directions = ui.horizontal(root, 0).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        fun panButton(rotation: Float, label: String, action: Int) {
            icon(directions, R.drawable.ic_pan, label, ink) {
                canvas.performAccessibilityAction(action, null)
            }.apply {
                this.rotation = rotation
                tag = action
            }
        }
        panButton(180f, "向左查看", android.R.id.accessibilityActionScrollLeft)
        panButton(-90f, "向上查看", android.R.id.accessibilityActionScrollUp)
        panButton(90f, "向下查看", android.R.id.accessibilityActionScrollDown)
        panButton(0f, "向右查看", android.R.id.accessibilityActionScrollRight)
        canvas.onPanBoundsChanged = {
            for (i in 0 until directions.childCount) {
                val button = directions.getChildAt(i)
                button.isEnabled = canvas.canPan(button.tag as Int)
                button.alpha = if (button.isEnabled) 1f else .35f
            }
        }
        // 3. Continuous progress with elapsed and total time under its ends.
        // Draw within the existing target. The slider still owns the whole
        // gesture, and its accessible value already names the exact capture.
        seek = object : SeekBar(activity) {
            private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = muted
                textAlign = Paint.Align.CENTER
                textSize = ui.sp(13f)
            }
            private val baseline = ui.dp(2) - mark.ascent()
            private val spacing = mark.measureText("00:00") + ui.dp(8)
            private val gapMark = android.graphics.Path().apply {
                moveTo(0f, 0f)
                lineTo(ui.dp(4).toFloat(), ui.dp(6).toFloat())
                lineTo(-ui.dp(4).toFloat(), ui.dp(6).toFloat())
                close()
            }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                if (!isEnabled) return
                val rail = width - paddingLeft - paddingRight
                for (index in timeline.gapMarkers) {
                    val fraction = timeline.startOf(index).toFloat() / timeline.duration
                    val x = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) 1 - fraction else fraction
                    canvas.save()
                    canvas.translate(paddingLeft + rail * x, height - ui.dp(9).toFloat())
                    canvas.drawPath(gapMark, mark)
                    canvas.restore()
                }
                // Keep the track fixed. Only reveal the scale while seeking.
                if (!dragging && !isFocused) return
                val step = rail / 4f
                if (step < spacing || baseline + mark.descent() > ui.dp(18)) return
                captureMarks.forEachIndexed { i, label ->
                    val quarter = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) 3 - i else i + 1
                    canvas.drawText(label, paddingLeft + quarter * step, baseline, mark)
                }
            }
        }.apply {
            setPaddingRelative(paddingStart, ui.dp(10), paddingEnd, 0)
            contentDescription = "回放進度"
            // The platform track applies an additional translucent mask
            // even to an opaque background tint. Draw both rails at full opacity.
            val played = if (dark) Color.WHITE else 0xFF173A2A.toInt()
            val remaining = 0xFF778A7D.toInt()
            progressDrawable = LayerDrawable(arrayOf(
                ui.shape(remaining, 2f),
                ClipDrawable(ui.shape(played, 2f), Gravity.START, ClipDrawable.HORIZONTAL)
            )).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
                for (i in 0..1) {
                    setLayerHeight(i, ui.dp(4))
                    setLayerGravity(i, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL)
                }
            }
            progressTintList = ColorStateList.valueOf(played)
            progressBackgroundTintList = ColorStateList.valueOf(remaining)
            thumbTintList = ColorStateList.valueOf(played)
            isEnabled = false
            setOnKeyListener { _, code, event ->
                if (frames.isEmpty() || !event.hasNoModifiers() ||
                    (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    key(code, event)
                } else {
                    // A one-second jump can skip several dense pictures.
                    // Pause here so a single press reliably selects one.
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        stepPicture(if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
                    }
                    true
                }
            }
            // While playing the spoken position is not refreshed every frame; refresh it on focus.
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    // A node query must not trigger another state-change event.
                    progressDescription()?.let { info.stateDescription = it }
                }
            }
        }
        root.addView(seek, ui.lp(height = ui.dp(48), top = 2))
        times = ui.column(root)
        val clocks = ui.horizontal(times, 0)
        // Keep picture-by-picture navigation in a separate pair when the rail is narrow.
        steps = ui.horizontal(times, 10).apply { visibility = View.GONE }
        fun clock(label: String) = ui.text(clocks, "$label\n0 秒", 13f, muted).apply {
            gravity = Gravity.CENTER
            layoutParams = ui.lp(-2)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        fun pictureButton(label: String, delta: Int) = ui.button(clocks, label, Ui.Tone.TEXT) { stepPicture(delta) }.apply {
            layoutParams = ui.lp(-2)
            contentDescription = label
            textSize = 14f
            setTextColor(ink)
            // Inset the visual button without shrinking the 48 dp touch target.
            val side = ui.dp(4)
            val inset = (ui.dp(48) - lineHeight - ui.dp(8)).coerceIn(0, ui.dp(14)) / 2
            val fill = if (dark) 0x20FFFFFF else Palette.ACCENT_SOFT
            background = ui.ripple(android.graphics.drawable.InsetDrawable(ui.shape(fill, 12f), side, inset, side, inset), 18f)
            setPadding(side + ui.dp(8), 0, side + ui.dp(8), 0)
        }
        elapsed = clock("已播")
        previousPicture = pictureButton("上一張", -1)
        gapHint = ui.text(clocks, "縮時播放", 13f, muted).apply {
            layoutParams = ui.lp(0, weight = 1f)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        panToggle = ui.button(clocks, "平移 ▾", Ui.Tone.TEXT) {
            panExpanded = !panExpanded
            updatePanControls()
        }.apply {
            layoutParams = ui.lp(0, weight = 1f)
            setPadding(0, 0, 0, 0)
            setTextColor(ink)
            visibility = View.GONE
        }
        chapters = ui.button(clocks, "跳至時段 ▾", Ui.Tone.TEXT) { chooseChapter() }.apply {
            layoutParams = ui.lp(0, weight = 1f)
            setPadding(0, 0, 0, 0)
            setTextColor(ink)
            contentDescription = "跳至時段"
            visibility = View.GONE
        }
        nextPicture = pictureButton("下一張", 1)
        total = clock("全長")
        // Move only the two actions together at narrow widths. A change of playback
        // state must never move the control under a finger or accessibility focus.
        val shortClocks = 2 * elapsed.paint.measureText("00 秒")
        val longClocks = 2 * elapsed.paint.measureText("00分00秒")
        val middleRoom = chapters.paint.measureText("跳至時段 ▾") + ui.dp(14)
        val stepRoom = 2 * (previousPicture.paint.measureText("上一張") + ui.dp(26))
        times.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val width = right - left
            val clockRoom = middleRoom + if (timeline.duration < 60_000) shortClocks else longClocks
            // The landscape transport is flush with the display edge, even when the rail is narrow.
            val minimum = ui.dp(if (landscape) 14 else 4)
            val preferred = maxOf(minimum, seek.paddingStart, seek.paddingEnd)
            val inset = if (width >= clockRoom + stepRoom + 2 * preferred) preferred else minimum
            if (clocks.paddingLeft != inset) clocks.setPadding(inset, 0, inset, 0)
            val stack = width - 2 * inset < clockRoom + stepRoom
            if (stack != (steps.visibility == View.VISIBLE)) {
                val from = if (stack) clocks else steps
                from.removeView(previousPicture)
                from.removeView(nextPicture)
                if (stack) {
                    steps.addView(previousPicture, ui.lp(0, weight = 1f))
                    steps.addView(nextPicture, ui.lp(0, weight = 1f))
                } else {
                    clocks.addView(previousPicture, 1, ui.lp(-2))
                    clocks.addView(nextPicture, clocks.childCount - 1, ui.lp(-2))
                }
                steps.visibility = if (stack) View.VISIBLE else View.GONE
                updatePictureSteps()
            }
        }
        // 4. Keep Play over the middle of the track. Preserve the two-row
        // layout if large text leaves too little space on either side.
        controls = ui.horizontal(root, 0).apply {
            gravity = Gravity.CENTER_VERTICAL
            tag = CONTROLS_TAG
            // Playback seconds and their destinations form one group, separate from picture steps.
            val inset = if (dark) ui.dp(4) else 0
            setPadding(inset, ui.dp(5), inset, ui.dp(if (dark) 8 else 5))
            background = ui.shape(if (dark) 0x10FFFFFF else 0x0931634F, 16f)
        }
        val speedSlot = ui.horizontal(controls, 0).apply {
            layoutParams = ui.lp(0, weight = 1f)
        }
        val transport = ui.horizontal(controls, 0).apply {
            layoutParams = ui.lp(-2)
        }
        fun jumpButton(sign: Int) = ui.button(transport, jumpLabel(sign * timeline.jumpMs / 1000), Ui.Tone.TEXT) {
            jump(sign * timeline.jumpMs)
        }.apply {
            setTextColor(ink)
            textSize = 14f
            setPadding(ui.dp(3), 0, ui.dp(3), 0)
            maxLines = 2
            val primary = listOf(-5L, -1L, 1L, 5L).maxOf { paint.measureText(jumpLabel(it)) }
            val width = if (paint.fontSpacing * 2 <= ui.dp(42)) {
                maxOf(primary, paint.measureText("擷取 00:00") * .86f)
            } else primary
            layoutParams = ui.lp(maxOf(ui.dp(48), width.toInt() + ui.dp(7)), ui.dp(48))
            setOnKeyListener { _, code, event -> code != KeyEvent.KEYCODE_SPACE && key(code, event) }
        }
        rewind = jumpButton(-1)
        play = icon(transport, R.drawable.ic_play, "播放", if (dark) STAGE else Color.WHITE, size = 56,
            fill = if (dark) Color.WHITE else Palette.ACCENT_DARK) { toggle() }
        forward = jumpButton(1)
        val options = ui.horizontal(controls, 0).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = ui.lp(0, weight = 1f)
        }
        speedButton = ui.button(speedSlot, speed.menuLabel, Ui.Tone.TEXT) { chooseSpeed() }.apply {
            layoutParams = LinearLayout.LayoutParams(-2, ui.dp(48)); setTextColor(ink)
            setPadding(ui.dp(4), 0, ui.dp(4), 0)
            isSingleLine = true
            contentDescription = "播放速度 ${speed.description}"
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.setCanOpenPopup(true)
                }
            }
            setOnKeyListener { _, code, event -> code != KeyEvent.KEYCODE_SPACE && key(code, event) }
        }
        if (!dark) {
            fullButton = icon(options, R.drawable.ic_fullscreen, "全螢幕", ink) { openFullscreen() }
        }
        else if (onExitFullscreen != null) icon(options, R.drawable.ic_fullscreen_exit, "結束全螢幕", ink) { dismiss() }
        // Reserve enough room for the widest speed before a change of speed can clip full screen.
        val widest = ReplaySpeed.entries.maxOf { speedButton.paint.measureText(it.menuLabel) }
        val speedWidth = maxOf(ui.dp(48), widest.toInt() + ui.dp(9))
        controls.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val room = right - left - controls.paddingLeft - controls.paddingRight
            val available = room - rewind.layoutParams.width - ui.dp(56) - forward.layoutParams.width - 2 * speedWidth
            val narrow = available < ui.dp(10)
            // Never put a destination minute against the play circle, even in the side panel.
            val gap = if (narrow) ui.dp(8) else minOf(ui.dp(12), available / 2)
            val playParams = play.layoutParams as LinearLayout.LayoutParams
            if (playParams.leftMargin != gap) {
                playParams.leftMargin = gap
                playParams.rightMargin = gap
                play.layoutParams = playParams
            }
            if (narrow != (speedButton.parent === options)) {
                (speedButton.parent as ViewGroup).removeView(speedButton)
                speedSlot.visibility = if (narrow) View.GONE else View.VISIBLE
                options.layoutParams = if (narrow) ui.lp() else ui.lp(0, weight = 1f)
                (if (narrow) options else speedSlot).addView(speedButton, 0)
            }
            controls.orientation = if (narrow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            controls.gravity = Gravity.CENTER
            options.gravity = if (narrow) Gravity.CENTER else Gravity.END or Gravity.CENTER_VERTICAL
        }
        // On short landscape screens, a vertical stack leaves very little
        // room for the picture. Keep the controls beside it and scroll them
        // independently if large text needs more than the available height.
        if (landscape) {
            root.orientation = LinearLayout.HORIZONTAL
            stage.layoutParams = ui.lp(0, height = -1, weight = 1f)
            val panel = ui.column().apply { gravity = Gravity.CENTER_VERTICAL }
            for (view in listOf(bar, info, directions, seek, times, controls)) {
                root.removeView(view)
                panel.addView(view)
            }
            sidePanel = android.widget.ScrollView(activity).apply {
                isFillViewport = true
                addView(panel)
                val width = (config.screenWidthDp / 3).coerceIn(280, 336)
                root.addView(this, ui.lp(ui.dp(width), height = -1))
            }
        }
        announcer = TextView(activity).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setTextColor(Color.TRANSPARENT); textSize = 1f
        }
        root.addView(announcer, LinearLayout.LayoutParams(1, 1))
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {
                startDrag()
            }
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) seekTo(progress.toLong(), announce = !dragging)
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                endDrag()
            }
        })
        updateControls()
    }

    private fun startDrag() {
        main.removeCallbacks(clearJump)
        dragging = true
        seek.invalidate()
        scrubOrigin = position
        scrubAnchor = 0f
        fineScrub = false
        resumeAfterDrag = playing
        pause(announce = false)
    }

    private fun endDrag() {
        dragging = false
        seek.invalidate()
        fineScrub = false
        showFineHint = false
        scrubTime.visibility = View.GONE
        applyDeferredIndex()
        if (resumeAfterDrag && position < timeline.duration) resume() else {
            // A long stationary drag can outlast the delayed loading hint.
            if (spinner.visibility == View.VISIBLE && !ready(wanted)) offerWhileWaiting(wanted)
            updateRetry()
            updatePictureSteps()
            updateJumpHints()
            describe()
        }
    }

    /** Dragging across the picture traverses the clip. Pinching and panning stay with the canvas. */
    private fun scrub(fraction: Float?, fine: Boolean) {
        if (!indexed || frames.isEmpty()) return
        if (fraction == null) { endDrag(); return }
        if (!dragging) {
            showFineHint = !fineHintSeen && timeline.duration >= 15_000 && canvas.canLiftToScrub &&
                canvas.height >= ui.dp(160) && canvas.width >= ui.dp(200)
            startDrag()
        }
        if (fine) {
            showFineHint = false
            fineHintSeen = true
        }
        // Anchor at the playhead when switching precision, even at the ends.
        // Match Web and cap the fine range at six playback seconds per width.
        if (fineScrub != fine) {
            scrubOrigin = position
            scrubAnchor = fraction
            fineScrub = fine
        }
        val span = if (fine) minOf(6_000L, timeline.duration / 4) else timeline.duration
        seekTo(scrubOrigin + ((fraction - scrubAnchor) * span).toLong(), announce = false)
        seek.progress = position.toInt()
    }

    private fun icon(parent: ViewGroup, res: Int, label: String, tint: Int, size: Int = 48, fill: Int? = null, onClick: () -> Unit) =
        ImageButton(activity).apply {
            setImageResource(res); imageTintList = ColorStateList.valueOf(tint)
            background = ui.ripple(fill?.let { ui.shape(it, size / 2f) }, size / 2f)
            contentDescription = label; scaleType = ImageView.ScaleType.CENTER
            setOnClickListener { onClick() }
            setOnKeyListener { _, code, event -> code != KeyEvent.KEYCODE_SPACE && key(code, event) }
            parent.addView(this, LinearLayout.LayoutParams(ui.dp(size), ui.dp(size)))
        }

    private fun key(code: Int, event: KeyEvent): Boolean {
        if (frames.isEmpty()) return false
        if (canvas.enlarged && canvas.hasFocus()) {
            val action = when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> android.R.id.accessibilityActionScrollLeft
                KeyEvent.KEYCODE_DPAD_RIGHT -> android.R.id.accessibilityActionScrollRight
                KeyEvent.KEYCODE_DPAD_UP -> android.R.id.accessibilityActionScrollUp
                KeyEvent.KEYCODE_DPAD_DOWN -> android.R.id.accessibilityActionScrollDown
                else -> null
            }
            if (action != null) {
                if (event.action == KeyEvent.ACTION_DOWN) canvas.performAccessibilityAction(action, null)
                return true
            }
        }
        if (event.action != KeyEvent.ACTION_UP) return false
        return when (code) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_K -> { toggle(); true }
            KeyEvent.KEYCODE_J -> { jump(-timeline.jumpMs); true }
            KeyEvent.KEYCODE_L -> { jump(timeline.jumpMs); true }
            KeyEvent.KEYCODE_Z -> { canvas.toggleZoom(); true }
            KeyEvent.KEYCODE_I -> describePicture()
            else -> false
        }
    }

    // ------------------------------------------------------------------ loading

    private fun usable() = !closed && (if (inline) root.isAttachedToWindow else isShowing) &&
        !activity.isDestroyed && allowed()

    // A queue acknowledgement can race the local poster, the full index and a late remote
    // response. Only keep receipts until that in-flight load has delivered its last list.
    private val receipts = mutableMapOf<String, ReplayUpload>()
    private var loading = false
    private var checkingServer = false
    private val showServerWait = Runnable {
        if (usable() && loading && !indexed && frames.isEmpty()) {
            checkingServer = true
            compactStage()
            updateControls()
            status(TimelineReading.CHECKING_SERVER)
            buffered.text = "取消等候"
            buffered.setOnClickListener { dismiss() }
            buffered.visibility = View.VISIBLE
        }
    }
    // Only keep identifiers for consented uploads while this player is open.
    // One scoped index read covers the whole batch, including full screen.
    private data class Upload(val id: String, val at: Long, val app: String)
    private val validating = mutableSetOf<Upload>()
    private var checking = false
    private var attempt = 0
    private val verify = Runnable { checkUploads() }

    private fun scheduleVerification() {
        if (verifiedUploads == null || onExitFullscreen != null || loading || checking || backgrounded ||
            validating.isEmpty() || main.hasCallbacks(verify)) return
        val delay = ReplayUpload.verificationDelay(attempt) ?: return
        main.postDelayed(verify, delay)
    }

    private fun checkUploads() {
        val lookup = verifiedUploads ?: return
        if (!usable() || backgrounded || loading || checking) return
        val now = System.currentTimeMillis()
        validating.removeAll { it.at + RecordingRules.RAW_TTL <= now }
        if (validating.isEmpty()) return
        checking = true
        attempt++
        indexWorker.execute {
            val result = runCatching(lookup)
            main.post {
                checking = false
                if (!usable() || backgrounded || loading) return@post
                val listed = result.getOrElse { failure ->
                    if (ReplayUpload.interruptedLookup(failure)) scheduleVerification()
                    return@post
                }
                val matches = takeVerifiedUploads(listed)
                if (matches.isNotEmpty()) {
                    val current = deferredIndex?.frames ?: frames
                    val merged = (current + matches).distinctBy { it.key }.sortedBy { it.at }
                    if (validating.isEmpty()) offerRetry(action = null)
                    extend(merged)
                }
                scheduleVerification()
            }
        }
    }

    private fun takeVerifiedUploads(list: List<ReplayFrame>) = list.filter { item ->
        val moment = item.moment ?: return@filter false
        val id = moment.serverId ?: return@filter false
        item.expiresAt > System.currentTimeMillis() && validating.remove(Upload(id, moment.at, moment.app))
    }

    private fun reconciled(frame: ReplayFrame): ReplayFrame? {
        if (receipts.isEmpty() || frame.moment?.local?.archive != false) return frame
        val receipt = receipts[frame.key.substringAfter('_')] ?: return frame
        val replacement = afterUpload?.invoke(frame, receipt)
        if (replacement == null && receipt.replayRequested && verifiedUploads != null &&
            frame.at + RecordingRules.RAW_TTL > System.currentTimeMillis()) {
            frame.moment.captureId?.let { id ->
                if (validating.add(Upload(id, frame.at, frame.moment.app))) {
                    attempt = 0
                    scheduleVerification()
                }
            }
        }
        return replacement
    }
    private val uploadListener: (ReplayUpload) -> Unit = { receipt ->
        main.post {
            if (!usable()) return@post
            receipts[receipt.suffix] = receipt
            deferredIndex = deferredIndex?.let { it.copy(frames = it.frames.mapNotNull(::reconciled)) }
            val index = frames.indexOfFirst { it.moment?.local?.archive == false && it.key.substringAfter('_') == receipt.suffix }
            if (index >= 0) {
                val previous = frames[index]
                val updated = reconciled(previous)
                if (updated == null || updated.expiresAt <= System.currentTimeMillis()) {
                    val pending = updated == null && receipt.replayRequested && previous.at + RecordingRules.RAW_TTL > System.currentTimeMillis()
                    expireFrames(previous.key, pending)
                    if (pending && onExitFullscreen == null && !loading) {
                        offerRetry {
                            offerRetry(action = null)
                            restoreStage()
                            start()
                        }
                    }
                } else {
                    frames = frames.toMutableList().apply { set(index, updated) }
                    failed.remove(previous.key)
                    missingLocal.remove(previous.key)
                    setRange()
                    if (index == wanted && index != shown) want(index)
                    updateControls()
                    if (!playing && index == shown) canvas.contentDescription = spoken(updated)
                }
            }
            if (!loading) receipts.clear()
        }
    }

    private fun start(manualRetry: Boolean = false) {
        if (partProbe != null) cancelRecovery()
        if (afterUpload != null) ReplayUpload.observe(uploadListener)
        main.removeCallbacks(verify)
        loading = true
        if (frames.isEmpty()) {
            // A full-screen snapshot inherits the owner's retry action and budget.
            if (onExitFullscreen == null) offerRetry(action = null)
            indexed = false
            status("正在載入回放…", loading = true)
            updateControls()
        }
        indexWorker.execute {
            val result = runCatching {
                load({ frame ->
                    // The local index may offer an earlier picture when the bookmark
                    // is beyond the last phone capture. Keep the bookmark for the full index.
                    main.post { if (usable() && !indexed) reconciled(frame)?.let(::poster) }
                }, { local ->
                    main.post {
                        if (!usable()) return@post
                        // Only an explicitly empty phone index represents a
                        // local miss. Receipts can also remove a partial list.
                        if (local.isEmpty() && !indexed && frames.isEmpty()) {
                            main.postDelayed(showServerWait, BUFFER_HINT_MS)
                            return@post
                        }
                        val list = local.mapNotNull(::reconciled)
                        if (list.isEmpty()) return@post
                        if (!indexed) {
                            awaitingIndex = true
                            loaded(list)
                        } else if (awaitingIndex) {
                            extend(list, partial = true)
                        }
                    }
                })
            }
            main.post {
                if (!usable()) return@post
                main.removeCallbacks(showServerWait)
                checkingServer = false
                loading = false
                result.onSuccess { input ->
                    val list = input.mapNotNull(::reconciled)
                    if (validating.isNotEmpty()) takeVerifiedUploads(list)
                    if (indexed && (frames.isNotEmpty() || pendingBookmark != null)) extend(list)
                    else loaded(list.filterNot { it.key in removedKeys })
                    applyDeferredIndex()
                    if (validating.isNotEmpty()) {
                        offerRetry { manual -> offerRetry(action = null); restoreStage(); start(manual) }
                        scheduleVerification()
                    } else if (verifiedUploads != null && list.isNotEmpty()) {
                        // A different device may upload more pictures after a successful read.
                        // Only a later Play or foreground return can request a fresh index.
                        nextReturnCheck = SystemClock.elapsedRealtime() + 15_000L
                        retryOnReturn = ::refreshOnReturn
                        fullscreen?.retryOnReturn = retryOnReturn
                    }
                }.onFailure {
                    if (indexed && frames.isNotEmpty()) {
                        val failure = if (it is java.util.concurrent.ExecutionException) it.cause ?: it else it
                        finishLocalPlayback(manualRetry, offline = failure is ReplayOffline)
                        if (ReplayUpload.interruptedLookup(failure)) {
                            retryOnReturn = ::refreshOnReturn
                            fullscreen?.retryOnReturn = retryOnReturn
                        }
                    } else {
                        indexed = true
                        updateControls()
                        compactStage()
                        val hint = if (it is ReplayOffline) ReplayOffline.HINT else "暫時無法讀取回放。請稍後再試。"
                        status(hint, retry = { restoreStage(); start() })
                    }
                }
                receipts.clear()
            }
        }
    }

    // The owning player shares one budget across full-screen transitions.
    private fun refreshOnReturn() {
        val now = SystemClock.elapsedRealtime()
        if (!usable() || backgrounded || loading || checking || validating.isNotEmpty() || now < nextReturnCheck ||
            confirmation?.isShowing == true || fullscreen?.confirmation?.isShowing == true ||
            SyncEngine.networkStatus(SyncEngine.activeNetwork(activity), false) != null) return
        nextReturnCheck = now + 15_000L
        retryIndex?.invoke(false) ?: start()
    }

    private fun offerRetry(offline: Boolean = false, action: ((Boolean) -> Unit)?) {
        offlineIndex = offline
        retryOnReturn = null
        retryIndex = action
        if (::refresh.isInitialized) updateRetry()
        fullscreen?.offerRetry(offline, action)
    }

    private fun retryLoading() {
        val retry = retryIndex ?: return
        clearGap.run()
        retry(true)
    }

    // A failed list refresh need not interrupt reading in either orientation.
    // Keep a direct retry for blocked playback and assistive input.
    private fun retryInInfo() = onExitFullscreen != null &&
        shownBitmap != null && shown in frames.indices && shown == wanted

    private fun updateRetry() {
        val inInfo = retryIndex != null && retryInInfo()
        val direct = retryIndex != null && (assisted() || shownBitmap == null ||
            (!playing && (!inInfo || (!offlineIndex && retryButton == null))))
        val quickRetry = inInfo && !offlineIndex && !direct && !playing && !dragging
        retryButton?.visibility = if (quickRetry) View.VISIBLE else View.GONE
        refresh.visibility = if (direct) View.VISIBLE else View.GONE
        pictureInfo?.getButton(AlertDialog.BUTTON_NEGATIVE)?.visibility = if (inInfo) View.VISIBLE else View.GONE
        if (::details.isInitialized) {
            val hint = if (inInfo) "查看畫面資訊或重試載入其他回放畫面" else details.contentDescription
            if (details.tooltipText != hint) {
                details.tooltipText = hint
                pictureInfo?.let { dialog -> frames.getOrNull(shown)?.let { dialog.setMessage(pictureDetails(it)) } }
            }
            val notice = when {
                !inInfo || direct || quickRetry -> null
                offlineIndex -> "目前離線，連線後可重試載入其他畫面"
                else -> "尚未確認是否有其他畫面，可重試載入"
            }
            if (details.stateDescription != notice) {
                details.stateDescription = notice
                details.setImageResource(if (notice == null || offlineIndex) R.drawable.ic_replay_info else R.drawable.ic_replay_info_notice)
            }
        }
    }

    private fun finishLocalPlayback(manualRetry: Boolean, offline: Boolean) {
        fullscreen?.finishLocalPlayback(manualRetry, offline)
        offerRetry(offline) { manual ->
            offerRetry(action = null)
            start(manual)
        }
        // A failed fetch says nothing about a server-only bookmark. Retry or reopen
        // can still resolve it unless the user explicitly changes position.
        awaitingIndex = false
        if (resumeAfterIndex) announce("後續片段尚未載入，可重試")
        waitUntil = 0L
        // A full-screen dialog can receive the parent's index failure
        // before its posted show listener builds and labels the controls.
        if (!::gapHint.isInitialized) return
        restoreReopenedView()
        clearGap.run()
        if (manualRetry) {
            showGap("重試失敗")
            announce("暫時無法載入其他畫面，可繼續播放已載入的部分。")
        }
        if (!playing) describe()
    }

    private fun applyDeferredIndex() {
        if (!indexed || dragging) return
        val update = deferredIndex ?: return
        deferredIndex = null
        extend(update.frames, update.partial)
    }

    /** Late network results can insert moments on either side of the current picture. Keep the
     * current capture and its fractional hold, including while paused, zoomed or in full screen. */
    private fun extend(list: List<ReplayFrame>, partial: Boolean = false) {
        if (!indexed || dragging) {
            deferredIndex = IndexUpdate(list, partial)
            return
        }
        if (!partial && awaitingIndex) {
            awaitingIndex = false
            clearGap.run()
        }
        fullscreen?.extend(list, partial)
        val now = System.currentTimeMillis()
        val next = list.filter { it.key !in removedKeys && it.expiresAt > now }
        if (next.isEmpty()) {
            if (frames.isEmpty() && validating.isNotEmpty()) {
                status("畫面已上傳，尚未確認可回放。")
                return
            }
            pause(announce = false)
            dropFrames(frames.mapTo(mutableSetOf()) { it.key })
            return
        }
        if (frames.isEmpty()) {
            restoreStage()
            status()
        }
        val bookmark = pendingBookmark
        val anchor = frames.getOrNull(timeline.frameAt(position))
        val visibleKey = frames.getOrNull(shown)?.key
        val updated = clockFor(next)
        val destination = next.indexOfFirst { it.key == anchor?.key }.takeIf { it >= 0 }
            // Keep the offset, but let reconcileShown clear the old pixels
            // and require a normal read through the new source's key.
            ?: anchor?.moment?.let { previous ->
                next.indexOfFirst { it.moment?.sameCapture(previous) == true }.takeIf { it >= 0 }
            }
            ?: next.indexOfFirst { it.at >= (anchor?.at ?: Long.MIN_VALUE) }.takeIf { it >= 0 }
            ?: next.lastIndex
        // A later local capture is only a provisional start. If the full index
        // also lacks the actual bookmark, keep the current capture and its hold.
        val restored = bookmark?.exact(next)?.takeIf { it >= 0 }
        // Only an unattended timeout leaves a continuation to offer. An
        // earlier insertion or a replacement of the tail is not an append.
        val offerContinuation = timedOutTail != null && timedOutTail == anchor?.key &&
            next[destination].key == timedOutTail && destination < next.lastIndex && restored == null &&
            position >= timeline.duration && !backgrounded && fullscreen == null
        if (offerContinuation) continuationKey = timedOutTail
        if (!partial || offerContinuation) timedOutTail = null
        if (restored != null || (!partial && validating.none { it.at == bookmark?.time })) pendingBookmark = null
        position = when {
            restored != null -> updated.resumeAt(restored, bookmark.fraction)
            anchor == null -> 0
            // Only a natural end crosses into newly appended footage. Cancelling the
            // wait or dragging to the end keeps the last picture visible.
            else -> timeline.transfer(position, updated, destination, advanceAtEnd = resumeAfterIndex)
        }
        frames = next
        timeline = updated
        reconcileShown(visibleKey)
        failed.clear()
        missingLocal.clear()
        setRange()
        if (restored != null) prepareOpening(next[restored])
        render()
        updateControls()
        if (resumeAfterIndex && position < timeline.duration && !backgrounded && fullscreen == null) {
            resume()
        } else if (!playing && !(partial && resumeAfterIndex && position >= timeline.duration)) {
            if (resumeAfterIndex) announce("播放結束")
            waitUntil = 0L
            describe()
            if (offerContinuation) {
                announce("已新增後續畫面，按播放可繼續")
            }
        }
    }

    /** Without a picture the in-card stage shrinks to its message, so no large empty box remains. */
    private fun compactStage() {
        if (!inline) return
        stage.layoutParams = (stage.layoutParams as LinearLayout.LayoutParams).apply { height = LinearLayout.LayoutParams.WRAP_CONTENT }
        stage.background = null
        stage.minimumHeight = ui.dp(72)
    }

    private fun restoreStage() {
        if (!inline) return
        stage.layoutParams = (stage.layoutParams as LinearLayout.LayoutParams).apply { height = stageHeight() }
        stage.background = ui.shape(STAGE, 10f)
    }

    private fun stageHeight() = ui.dp(minOf(560, activity.resources.configuration.screenHeightDp * 64 / 100))

    private fun scheduleExpiry() {
        main.removeCallbacks(expiry)
        val next = frames.minOfOrNull {
            if (it.key in rechecked) it.expiresAt else minOf(it.expiresAt, it.recheckAt)
        } ?: return
        if (next != Long.MAX_VALUE) main.postDelayed(expiry, (next - System.currentTimeMillis()).coerceAtLeast(1L))
    }

    // Handler delays exclude deep sleep. Check again when returning to the app.
    fun checkExpiry() {
        if (closed) return
        fullscreen?.checkExpiry()
        expireFrames()
    }

    private fun expireFrames(removed: String? = null, pendingValidation: Boolean = false) {
        val now = System.currentTimeMillis()
        val expired = frames.filter { it.key == removed || it.expiresAt <= now }.mapTo(mutableSetOf()) { it.key }
        val due = frames.filter { it.recheckAt <= now && rechecked.add(it.key) }.mapTo(mutableSetOf()) { it.key }
        due.forEach(cache::remove)
        if (frames.getOrNull(shown)?.key in due) {
            shown = -1
            shownBitmap = null
            canvas.show(null)
            stamp.visibility = View.GONE
            fade.animate().cancel()
            fade.setImageDrawable(null)
            fade.visibility = View.GONE
        }
        if (expired.isEmpty()) {
            if (frames.getOrNull(wanted)?.key in due) want(wanted)
            return scheduleExpiry()
        }
        val anchor = frames.getOrNull(timeline.frameAt(position))
        val visible = frames.getOrNull(shown)
        if (anchor != null && anchor.key in expired) {
            val reason = when {
                anchor.key != removed || anchor.expiresAt <= now -> "原畫面已到期"
                pendingValidation -> "畫面已上傳，尚未確認可回放"
                else -> "畫面已上傳，已從回放移除"
            }
            announce(reason)
        }
        val remaining = frames.filterNot { it.key in expired }
        expired.forEach(cache::remove)
        confirmation?.dismiss()
        fade.animate().cancel()
        fade.setImageDrawable(null)
        fade.visibility = View.GONE
        if (pendingValidation && anchor != null && anchor.key == removed && (!playing || remaining.isEmpty())) {
            pendingBookmark = Bookmark(anchor.at, anchor.moment?.bookmarkDigest(), timeline.fractionAt(position))
            remember()
        }
        if (remaining.isEmpty()) {
            if (!pendingValidation) memoryKey?.let(positions::remove)
            pause(announce = false, keepBookmark = pendingValidation)
            dropFrames(expired)
            if (pendingValidation) {
                // A verified index already in flight can still name this same capture.
                removed?.let(removedKeys::remove)
                status("畫面已上傳，尚未確認可回放。")
            }
            return
        }
        val target = remaining.indexOfFirst { it.key == anchor?.key }
        val next = clockFor(remaining)
        position = if (target >= 0) timeline.transfer(position, next, target) else {
            val after = remaining.indexOfFirst { it.at >= (anchor?.at ?: 0L) }
            next.startOf(if (after >= 0) after else remaining.lastIndex)
        }
        timeline = next
        frames = remaining
        shown = remaining.indexOfFirst { it.key == visible?.key }
        if (shown < 0) {
            shownBitmap = null
            canvas.show(null)
            stamp.visibility = View.GONE
        }
        setRange()
        render()
        if (!playing) describe()
    }

    private fun poster(frame: ReplayFrame) {
        if (frame.expiresAt <= System.currentTimeMillis() || frame.key in removedKeys) return
        frames = listOf(frame)
        timeline = ReplayTimeline(listOf(frame.at))
        scheduleExpiry()
        want(0)
    }

    // A scoped index can disqualify a provisional picture. Clear it before
    // waiting for the replacement, even if the capture times are identical.
    private fun reconcileShown(key: String?) {
        shown = frames.indexOfFirst { it.key == key }
        if (shown >= 0 || key == null) return
        cache.remove(key)
        confirmation?.dismiss()
        fade.animate().cancel()
        fade.setImageDrawable(null)
        fade.visibility = View.GONE
        shownBitmap = null
        canvas.show(null)
        canvas.contentDescription = "正在載入回放…"
        stamp.visibility = View.GONE
    }

    // A new period has no exact range bookmark. Use only a picture already
    // in its opening index. A later refresh must not interrupt playback.
    private fun regroupedPosition(list: List<ReplayFrame>): Long? {
        val window = bookmarkWindow ?: return null
        val target = periodDay?.target(window.first, window.last + 1) ?: return null
        val index = list.indexOfFirst { target.matches(it.moment) }
        return if (index >= 0) timeline.resumeAt(index, target.fraction) else null
    }

    private fun loaded(input: List<ReplayFrame>) {
        val now = System.currentTimeMillis()
        val list = input.filter { it.expiresAt > now && it.key !in removedKeys }
        indexed = true
        val keep = frames.getOrNull(shown)?.key
        if (inline && frames.isEmpty() && list.isNotEmpty()) restoreStage()
        frames = list
        timeline = clockFor(list)
        reconcileShown(keep)
        if (list.isEmpty()) {
            main.removeCallbacks(expiry)
            shownBitmap = null
            canvas.contentDescription = emptyHint
            canvas.show(null); stamp.visibility = View.GONE
            compactStage()
            showEmpty()
            updateControls()
            return
        }
        position = when {
            initialPosition != null -> initialPosition.coerceIn(0, timeline.duration)
            initialKey != null -> list.indexOfFirst { it.key == initialKey }.takeIf { it >= 0 }?.let(timeline::startOf) ?: 0L
            else -> bookmark()
                ?.let { point ->
                    val match = point.exact(list)
                    if (awaitingIndex && match < 0) pendingBookmark = point
                    if (match >= 0) timeline.resumeAt(match, point.fraction)
                    else timeline.startOf(list.indexOfFirst { it.at >= point.time }.takeIf { it >= 0 } ?: list.lastIndex)
                } ?: regroupedPosition(list) ?: 0L
        }
        setRange()
        clearGap.run()
        status()
        // A warm detail index can start on a server-only picture just as connectivity fails.
        // Race a local preview without changing the chosen start on a healthy connection.
        if (initialPosition == null && initialKey == null) prepareOpening(list[timeline.frameAt(position)])
        else opening.target?.let(::scheduleOpeningDeadline)
        render()
        if (playWhenReady) resume() else {
            // The index is enough to seek, even if the first decode is still blocked.
            updateControls()
            describe()
        }
    }

    // ------------------------------------------------------------------ pictures

    private fun ready(index: Int) = index == shown && shownBitmap != null ||
        (frames.getOrNull(index)?.key?.let { cache.get(it) != null || it in failed } ?: true)

    /** Ask for the picture at [index]; it appears now if decoded, otherwise as soon as it is. */
    private fun want(index: Int) {
        if (index !in frames.indices) return
        wanted = index
        val frame = frames[index]
        if (frame.key != opening.target?.key) opening.resolve()
        val bitmap = if (index == shown) shownBitmap else cache.get(frame.key)
        when {
            bitmap != null -> display(index, bitmap)
            frame.key in failed && !playing -> unavailable(index)
            else -> {
                pictureInfo?.getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled = false
                zoom.isEnabled = false
                if (!playing) {
                    status()
                    val start = opening.target
                    main.postDelayed({
                        if (!usable() || playing || index != wanted || frames.getOrNull(index)?.key != frame.key || ready(index)) return@postDelayed
                        if (opening.target !== start || showingPreview()) return@postDelayed
                        status("", loading = true)
                        if (!dragging) offerWhileWaiting(index)
                    }, BUFFER_HINT_MS)
                }
            }
        }
        pump()
    }

    private fun jumpLabel(seconds: Long) = if (seconds < 0) "−${-seconds} 秒" else "+$seconds 秒"

    /** Keep the platform step for other keys when AbsSeekBar changes its range. */
    private fun setRange() {
        openingCandidates = null
        clearJump.run()
        if (continuationKey != null) {
            val index = timeline.frameAt(position)
            if (index !in 0 until frames.lastIndex || frames[index].key != continuationKey) continuationKey = null
        }
        scheduleExpiry()
        chapters.visibility = if (timeline.chapters.size > 1) View.VISIBLE else View.GONE
        if (transientNotice == null) clearGap.run() else updatePanControls()
        // A late index can add a minute or introduce chapters without changing the visible picture.
        val minutes = frames.isNotEmpty() && timeline.chapters.size < 2 &&
            frames.first().at / 60_000 != frames.last().at / 60_000
        labels.apply {
            if (minutes) setOnClickListener {
                pause(keepBookmark = true)
                chooseChapter(byMinute = true)
            } else setOnClickListener(null)
            isClickable = minutes
            isFocusable = minutes
            importantForAccessibility = if (minutes) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
            contentDescription = if (minutes) "跳至時間" else null
            tooltipText = contentDescription
        }
        frames.getOrNull(shown)?.let {
            updateCaption(it)
            pictureInfo?.setMessage(pictureDetails(it))
        }
        val step = timeline.jumpMs / 1000
        jumpBackIndex = -1
        rewind.contentDescription = "回放倒退 $step 秒"
        forward.contentDescription = "回放快轉 $step 秒"
        updateJumpHints()
        val count = frames.count { it.unsynced }
        pending.text = "$count 個${TimelineReading.UNSYNCED}"
        pending.visibility = if (count > 0) View.VISIBLE else View.GONE
        pending.importantForAccessibility = if (minutes) View.IMPORTANT_FOR_ACCESSIBILITY_NO else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        captureMarks = timeline.captureQuarters.map { frames[it].time.take(5) }
        seek.invalidate()
        seek.max = timeline.duration.toInt()
        seek.keyProgressIncrement = 1000
    }

    /** Cleared first, so the same words (「播放結束」 twice) are announced again. */
    private fun announce(text: String) {
        if (!::announcer.isInitialized) return
        announcer.text = ""
        main.post { if (!closed) announcer.text = text }
        // Cleared afterwards, so a screen reader swiping by does not find an old message.
        main.postDelayed({ if (!closed && announcer.text == text) announcer.text = "" }, 4_000)
    }

    private fun tapped() {
        if (frames.isEmpty()) return
        // Full screen first brings back hidden controls, like a video player.
        if (chromeHidden) { setChrome(true); return }
        tapUndo = Tap(SystemClock.uptimeMillis(), position, playing)
        toggle()
    }

    // A single tap responds immediately. Only an actual double tap undoes it.
    private fun undoFirstTap() {
        val tap = tapUndo ?: return
        tapUndo = null
        if (SystemClock.uptimeMillis() - tap.time >= DOUBLE_TAP_MS || backgrounded || frames.isEmpty()) return
        pause(announce = false)
        seekTo(tap.position, announce = false)
        if (tap.playing) resume()
    }

    /** TalkBack is exploring, or a keyboard user is on a control: controls must stay put. */
    private fun assisted(): Boolean {
        val exploring = activity.getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
        val keyboard = ::root.isInitialized && root.findFocus()?.let { it !== canvas } == true && !root.isInTouchMode
        return exploring || keyboard
    }

    // In a full-screen dialog, never move the side panel under a held
    // finger. Restart the timeout after a scrub, pinch or pan ends.
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            touching = true
            main.removeCallbacks(hideChrome)
        }
        val handled = super.dispatchTouchEvent(event)
        if (event.actionMasked == android.view.MotionEvent.ACTION_UP || event.actionMasked == android.view.MotionEvent.ACTION_CANCEL) {
            touching = false
            if (!closed && !chromeHidden && ::canvas.isInitialized && (playing || canvas.enlarged))
                scheduleHide()
        }
        return handled
    }

    /** Full screen only: controls fade during playback or enlarged reading. */
    private fun setChrome(visible: Boolean) {
        main.removeCallbacks(hideChrome)
        if (inline || !::bar.isInitialized) return
        chromeHidden = !visible
        if (::gapHint.isInitialized) updateStageNotice()
        val chrome = sidePanel?.let { listOf<View>(it) } ?: listOfNotNull(
            bar, seek, times, controls, info, directions.takeIf { canvas.enlarged }
        )
        for (view in chrome) {
            view.animate().cancel()
            if (visible) { view.visibility = View.VISIBLE; view.animate().alpha(1f).setDuration(150).start() }
            else view.animate().alpha(0f).setDuration(250).withEndAction { if (chromeHidden) view.visibility = View.GONE }.start()
        }
        if (visible && !touching) scheduleHide()
    }

    private fun scheduleHide() {
        main.removeCallbacks(hideChrome)
        if (!playing && !canvas.enlarged) return
        // Never hide controls from TalkBack users: hidden views leave the accessibility tree.
        // The system "time to take action" setting (and Switch/Voice Access) can lengthen the delay.
        val delay = activity.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            ?.getRecommendedTimeoutMillis(CHROME_MS.toInt(), android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS)?.toLong() ?: CHROME_MS
        if (!assisted()) main.postDelayed(hideChrome, delay)
    }

    // In a short side panel use the existing status slot. Keep the
    // chapter picker and direct panning actions available on long days.
    private fun updatePanControls() {
        val compact = sidePanel != null && canvas.enlarged && chapters.visibility == View.GONE &&
            !showingPreview() && !resumeAfterIndex && !awaitingIndex
        panToggle.visibility = if (compact) View.VISIBLE else View.GONE
        gapHint.visibility = if (!compact && chapters.visibility == View.GONE) View.VISIBLE else View.GONE
        updateStageNotice()
        directions.visibility = if (canvas.enlarged && (!compact || panExpanded) &&
            (!chromeHidden || sidePanel != null)) View.VISIBLE else View.GONE
        if (compact) {
            panToggle.text = if (panExpanded) "平移 ▴" else "平移 ▾"
            panToggle.contentDescription = if (panExpanded) "收合平移按鈕" else "展開平移按鈕"
        }
    }

    private fun labelZoom(enlarged: Boolean) {
        inlineZoom?.invoke(enlarged)
        if (!enlarged) panExpanded = false
        updatePanControls()
        if (!enlarged) {
            directions.animate().cancel()
            directions.alpha = 1f
        }
        zoom.setImageResource(if (enlarged) R.drawable.ic_replay_zoom_out else R.drawable.ic_replay_zoom_in)
        zoom.contentDescription = if (enlarged) "縮回全圖" else "放大畫面"
        zoom.tooltipText = zoom.contentDescription
    }

    private fun updateStageNotice() {
        val notice = transientNotice ?: when {
            showingPreview() -> "預覽"
            resumeAfterIndex -> "確認後續"
            continuationKey != null && !chromeHidden -> "可續播"
            else -> null
        }
        val visible = notice != null && gapHint.visibility != View.VISIBLE
        if (visible) stageNotice.text = notice
        stageNotice.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun showGap(message: String) {
        transientNotice = message
        gapHint.text = message
        updateStageNotice()
        main.removeCallbacks(clearGap)
        main.postDelayed(clearGap, 1_100)
    }

    private fun display(index: Int, bitmap: Bitmap) {
        // ImageView reuses its BitmapDrawable, so keep the outgoing Bitmap itself for the fade.
        if (index == wanted) {
            val replacingPreview = showingPreview()
            opening.resolve()
            if (replacingPreview) {
                clearGap.run()
                describe()
            }
            retryingTail = null
        }
        val previous = shownBitmap
        if (playing && previous != null && previous !== bitmap && shown >= 0 && shown != index && !canvas.enlarged &&
            android.animation.ValueAnimator.areAnimatorsEnabled()) {
            fade.animate().cancel()
            fade.setImageBitmap(previous); fade.alpha = 1f; fade.visibility = View.VISIBLE
            fade.animate().alpha(0f).setDuration((FADE_MS / speed.rate).toLong()).withEndAction {
                fade.setImageDrawable(null); fade.visibility = View.GONE
            }.start()
        }
        if (index != shown) {
            pictureInfo?.dismiss()
            val gap = frames.getOrNull(index - 1)?.let { frames[index].at - it.at } ?: 0L
            if (gap >= ReplayTimeline.GAP_MS && index == shown + 1 && playing) {
                showGap("跳過 ${TimelineMath.duration(gap)}")
            } else if (!playing || index != shown + 1) clearGap.run()
        }
        shown = index
        shownBitmap = bitmap
        if (previous !== bitmap) canvas.show(bitmap)
        val frame = frames[index]
        restoreView?.let { (key, view) ->
            restoreView = null
            if (key == frame.key) {
                tapUndo = null
                canvas.restore(view)
                labelZoom(canvas.enlarged)
                if (!inline && canvas.enlarged) setChrome(true)
            }
        }
        restoreReopenedView()
        updateCaption(frame)
        stamp.visibility = View.VISIBLE
        // An index enables seeking before the first picture can be read.
        // Only announce the first successful display of the requested picture.
        if (indexed && index == wanted && !announcedReady && onExitFullscreen == null) {
            announcedReady = true
            announce(if (awaitingIndex) "已可播放，正在確認其他畫面" else "回放已就緒，長度 ${ReplayTimeline.spoken(timeline.duration)}")
        }
        // Not refreshed every second while playing, so TalkBack does not keep re-reading the picture.
        canvas.contentDescription = if (playing) "回放畫面，播放中" else spoken(frame)
        if (retryAction != null || overlay.visibility == View.VISIBLE) status()
        bufferingSince = 0L
        updateControls()
    }

    private fun restoreReopenedView() {
        val state = reopening ?: return
        val frame = frames.getOrNull(shown) ?: return
        if (!indexed || shown != wanted || shownBitmap == null || backgrounded) return
        if (pendingBookmark != null && awaitingIndex) return
        // If the server failed, restore the window on the available phone
        // picture but keep the original bookmark paused for a later retry.
        reopening = null
        canvas.restore(state.viewport)
        labelZoom(canvas.enlarged)
        main.post {
            if (usable() && !backgrounded && !dragging && fullscreen == null && frames.getOrNull(shown)?.key == frame.key) {
                if (state.playing && pendingBookmark == null && !assisted() && android.animation.ValueAnimator.areAnimatorsEnabled()) resume()
                if (state.full) openFullscreen()
            }
        }
    }

    private fun unavailable(index: Int, keepLast: Boolean = false) {
        clearJump.run()
        val frame = frames[index]
        // An explicit seek must never present another capture as its result.
        val visible = frames.getOrNull(shown)?.takeIf { keepLast && shown != index && shownBitmap != null }
        if (visible == null) {
            shown = -1
            shownBitmap = null
            canvas.show(null); stamp.visibility = View.GONE
            canvas.contentDescription = "回放畫面，${frame.time}，無法顯示"
        } else {
            canvas.contentDescription = spoken(visible)
        }
        val reason = if (failed[frame.key] == true) "暫時無法載入" else "已到期或移除"
        status("${frame.time} $reason", retry = {
            cancelRecovery()
            retryingTail = frame.key.takeIf { visible != null }
            failed.remove(frame.key)
            missingLocal.remove(frame.key)
            status("正在載入…", loading = true)
            want(wanted)
        })
        offerPicture(index, visible)
        if (indexed && !announcedReady && shownBitmap == null && buffered.visibility != View.VISIBLE) {
            otherPart?.let { (label, open) ->
                buffered.text = label
                buffered.visibility = View.VISIBLE
                buffered.setOnClickListener { if (usable() && !playing && !backgrounded) open() }
            }
        }
        updateControls()
    }

    private fun offerWhileWaiting(index: Int) {
        lendIdleSlot(index)
        if (opening.active || index != wanted || ready(index)) return
        val frame = frames[index]
        status("${frame.time} 載入中", loading = true)
        offerPicture(index, decodedOnly = local(frame))
    }

    // Offer an explicit seek even when the next phone copy is outside
    // the automatic decode window.
    private fun offerPicture(index: Int, visible: ReplayFrame? = null, decodedOnly: Boolean = false) {
        fun available(i: Int): ReplayFrame? = frames[i].takeIf {
            it.key !in failed && ((!decodedOnly && local(it)) || cache.get(it.key) != null)
        }
        val choice = visible ?: (index + 1..frames.lastIndex).firstNotNullOfOrNull(::available)
            ?: (index - 1 downTo 0).firstNotNullOfOrNull(::available) ?: return
        offerJump(choice, visible != null)
    }

    private fun offerJump(choice: ReplayFrame, visible: Boolean = false) {
        buffered.text = if (visible || cache.get(choice.key) != null) "查看已載入的 ${choice.time}" else "跳至 ${choice.time}"
        buffered.visibility = View.VISIBLE
        overlay.background = ui.shape(Palette.PAPER, 12f, Palette.BORDER)
        buffered.setOnClickListener {
            checkExpiry()
            val target = frames.indexOfFirst { it.key == choice.key }
            if (target < 0 || !usable()) return@setOnClickListener
            if (playing && opening.active) pause(announce = false)
            if (!playing) seekTo(timeline.startOf(target), announce = true)
        }
    }

    private fun offerOpeningJump(start: ReplayOpening.Target) {
        val key = start.jumpKey ?: return
        if (buffered.visibility == View.VISIBLE || opening.target !== start ||
            frames.getOrNull(wanted)?.key != start.key || showingPreview()) return
        val choice = frames.firstOrNull { it.key == key && local(it) && it.key !in failed } ?: return
        status("${frames[wanted].time} 載入中", loading = true)
        offerJump(choice)
    }

    private fun prepareOpening(first: ReplayFrame) {
        if ((frames.size <= 1 && !awaitingIndex) || frames.none(::local)) return
        val start = opening.begin(first.key, SystemClock.uptimeMillis() + LOCAL_FALLBACK_MS)
        if (local(first)) main.postDelayed({
            if (usable() && opening.target === start) lendIdleSlot(wanted)
        }, BUFFER_HINT_MS)
        scheduleOpeningDeadline(start)
    }

    private fun scheduleOpeningDeadline(start: ReplayOpening.Target) {
        main.postAtTime({ if (usable() && opening.target === start) pump() }, start.deadline)
    }

    // A bookmark can also be the last usable phone capture when later
    // files are missing. The card knows which reads failed. Its dialog
    // shares that decision, but still checks its own index before display.
    private fun needsPriorPreview(): Boolean {
        val start = opening.target ?: return false
        if (wanted <= 0 || frames[wanted].key != start.key) return false
        if (wanted == frames.lastIndex) return true
        if (opening.followingCard) return start.previewEarlier
        if (slowPhoneRead != start.key) return false
        start.previewEarlier = (wanted + 1..frames.lastIndex).all { frames[it].key in failed }
        return start.previewEarlier
    }

    // Never request a server picture or move the bookmark for this preview.
    private fun priorPhonePicture(decoded: Boolean): Int? {
        val start = opening.target ?: return null
        val limit = if (SystemClock.uptimeMillis() < start.deadline) PREFETCH else ReplayOpening.INITIAL
        return (wanted - 1 downTo maxOf(0, wanted - limit)).firstOrNull { i ->
            val frame = frames[i]
            local(frame) && frame.key !in failed && (!decoded || cache.get(frame.key) != null)
        }
    }

    // Rebuild on index changes, not on every failed decode. This only
    // caches indices. Availability and expiry are checked at read time.
    private var openingCandidates: Pair<Int, List<Int>>? = null

    private fun openingAlternatives(): List<Int> {
        openingCandidates?.let { (first, indices) -> if (first == wanted) return indices }
        return ReplayOpening.alternatives(wanted, frames.lastIndex) { frames[it].onPhone }
            .also { openingCandidates = wanted to it }
    }

    /** Only during initial loading. An explicit seek always waits at its requested position. */
    private fun openingPreview() {
        val start = opening.target ?: return
        val key = start.key
        if (frames[wanted].key != key) return
        // Keep the requested start during the grace period. A phone
        // picture decoded by the spare worker can already act as a poster.
        val phoneBusy = local(frames[wanted]) && key !in failed
        val index = if (phoneBusy) {
            val waiting = SystemClock.uptimeMillis() < start.deadline
            if (waiting && slowPhoneRead != key && opening.cardRead != key) return
            if (needsPriorPreview()) {
                val prior = priorPhonePicture(decoded = true) ?: return
                if (shown != prior) cache.get(frames[prior].key)?.let {
                    display(prior, it)
                    clearGap.run()
                    describe()
                }
                return
            }
            // Keep the usual preview window until the deadline. After it,
            // broken neighbours must not hide a readable phone picture.
            // If all three nearby reads have already failed, use the
            // rest of the grace period to find a poster. Still wait for
            // the original deadline before moving playback or extending.
            val nearbyFailed = waiting && (wanted + 1..minOf(frames.lastIndex, wanted + PREFETCH))
                .all { frames[it].key in failed }
            val nearby = if (waiting && !nearbyFailed) (wanted + 1..minOf(frames.lastIndex, wanted + PREFETCH)).toList()
                else openingAlternatives()
            nearby.firstOrNull {
                (local(frames[it]) || (!waiting && it <= wanted + PREFETCH)) && cache.get(frames[it].key) != null
            } ?: run {
                if (waiting && !nearbyFailed) return
                // Reuse the spare slot after a decode failure. A second
                // stalled read can still borrow a third worker if available.
                if (canLendWorker() && slowPhoneRead == key &&
                    inflight.size < parallelReads + 1) {
                    val next = nearby.indexOfFirst { i ->
                        local(frames[i]) && !ready(i) && frames[i].key !in inflight
                    }
                    if (waiting && (next !in 0 until ReplayOpening.INITIAL || localReads.size != 1)) return
                    val extend = !waiting && localReads.size == 1 && (fullscreen ?: this).playing
                    if (next >= 0 && start.takeSlot(next < ReplayOpening.INITIAL, extend, SystemClock.uptimeMillis())) {
                        read(frames[nearby[next]])
                    } else if (localReads.size == 1 && (next >= 0 || frames.lastIndex - wanted > nearby.size)) {
                        val untried = (wanted + 1..frames.lastIndex).firstOrNull { i ->
                            local(frames[i]) && !ready(i) && frames[i].key !in inflight
                        }
                        start.jumpKey = untried?.let { frames[it].key }
                    }
                }
                offerOpeningJump(start)
                return
            }
        } else {
            (wanted + 1..frames.lastIndex).firstOrNull { local(frames[it]) && frames[it].key !in failed }
                ?: (wanted - 1 downTo 0).firstOrNull { local(frames[it]) && frames[it].key !in failed }
        }
        if (index == null) {
            opening.resolve()
            if (key in failed && !playing) unavailable(wanted)
            return
        }
        val preview = frames[index]
        val bitmap = if (shown == index) shownBitmap else cache.get(preview.key)
        if (bitmap == null) {
            if (localReads.isEmpty() && preview.key !in inflight) read(preview)
            return
        }
        if (key in failed || SystemClock.uptimeMillis() >= start.deadline) {
            announcedReady = true // The jump announcement identifies the first visible picture.
            opening.resolve()
            position = timeline.startOf(index)
            wanted = index
            display(index, bitmap)
            renderClock()
            describe()
            showGap("跳至 ${preview.time}")
            announce("原畫面尚未載入，跳至 ${preview.time}")
            lastTick = SystemClock.uptimeMillis()
        } else if (shown != index) {
            display(index, bitmap)
            clearGap.run()
            describe()
        }
    }

    // Until the dialog seeks or the target resolves, the card owns both
    // the original phone read and any speculative work for that opening.
    private fun canLendWorker(): Boolean {
        if (backgrounded || dragging) return false
        val dialog = fullscreen ?: return true
        return dialog.opening.followingCard && dialog.opening.target === opening.target &&
            !dialog.backgrounded && !dialog.dragging
    }

    // A slow local read can borrow an unused worker until that read returns.
    // Keep normal phone prefetch serial and never enqueue beyond the pool size.
    private fun lendIdleSlot(index: Int) {
        if (!canLendWorker() || slowPhoneRead != null ||
            index != wanted || index !in frames.indices || !local(frames[index]) || ready(index)) return
        slowPhoneRead = localReads.singleOrNull() ?: return
        pump()
    }

    /** Decode the wanted picture first, then a few ahead of it. */
    private fun pump() {
        if (closed || wanted !in frames.indices) return
        openingPreview()
        // After the dialog takes over playback, let it own prefetch too.
        if (opening.followingCard || (fullscreen != null && !opening.active)) return
        // Read further ahead at higher speeds, so 4× keeps pace on a slow connection too.
        // Bounded by what the cache can hold (so prefetch never evicts what it just read) and only
        // one ahead while paused.
        val bytes = cache.largestPictureBytes
        val fits = if (bytes > 0) (cache.maxSize() / bytes - 1).coerceAtLeast(1) else PREFETCH
        val ahead = when {
            // A paused dialog that sought away from the card's blocked
            // opening only needs the selected picture. Let the card prefetch
            // its neighbour on return, or resume prefetch on Play.
            !playing && opening.cardRead != null -> 0
            !playing -> 1
            opening.active && slowPhoneRead != null -> minOf(PREFETCH, fits)
            else -> minOf((PREFETCH * speed.rate).toInt(), fits)
        }
        val prior = if (shown < 0 && slowPhoneRead != null && needsPriorPreview())
            priorPhonePicture(decoded = false) else null
        val window = if (prior != null) wanted downTo prior else wanted..minOf(frames.lastIndex, wanted + ahead)
        // Keep one slot for the phone. A pair of slow network reads must never block
        // a seek to a saved picture or the next available local moment.
        for (i in window) {
            if (i < wanted && i != prior) continue
            val frame = frames[i]
            if (i != wanted && frame in returningReads) continue
            if (ready(i) || frame.key in inflight || frame.key == opening.cardRead) continue
            if (inflight.size >= parallelReads + 1) break
            val available = if (local(frame)) {
                localReads.isEmpty() || (canLendWorker() &&
                    slowPhoneRead != null && localReads.singleOrNull() == slowPhoneRead)
            } else inflight.size - localReads.size < parallelReads
            if (!available) continue
            // Count early previews too, including prefetch before the
            // opening deadline. A new index must not restart the budget.
            val start = opening.target
            if (i > wanted && local(frame) && start != null && start.key == slowPhoneRead &&
                !start.takeSlot(early = true, extend = false, now = SystemClock.uptimeMillis())) continue
            read(frame)
        }
    }

    private fun read(frame: ReplayFrame) {
        inflight += frame.key
        val phone = local(frame)
        val beforeRecheck = frame.key !in rechecked
        if (phone) localReads.add(frame.key)
        val decode = if (phone) frame.read else frame.remoteFallback ?: frame.read
        imageWorker.execute {
            val result = runCatching { decode(EDGE) }
            val interrupted = Thread.currentThread().isInterrupted
            main.post {
                inflight -= frame.key
                if (phone) localReads.remove(frame.key)
                if (slowPhoneRead == frame.key) slowPhoneRead = null
                val card = returnToCard
                if (closed && phone && card != null && card.returningReads.remove(frame, this)) {
                    if (!interrupted && result.isSuccess && card.usable() && frame in card.frames &&
                        frame.key !in card.inflight && frame.key !in card.failed &&
                        card.local(frame) && card.cache.get(frame.key) == null) {
                        card.completeRead(frame, true, beforeRecheck, result)
                    }
                    return@post
                }
                completeRead(frame, phone, beforeRecheck, result)
                // Notify the dialog in the same main-thread turn. Posting
                // again lets an overdue fallback overtake a timely decode.
                fullscreen?.finishCardRead(frame.key)
            }
        }
    }

    private fun completeRead(frame: ReplayFrame, phone: Boolean, beforeRecheck: Boolean, result: Result<Bitmap?>) {
        val bitmap = result.getOrNull()
        if (!usable()) return
        val index = frames.indexOfFirst { it.key == frame.key }
        val now = System.currentTimeMillis()
        if (frame.expiresAt <= now || index < 0 || beforeRecheck && frame.recheckAt <= now) {
            checkExpiry()
            pump()
            return
        }
        if (phone && bitmap == null && frames[index] !== frame && frames[index].moment?.local?.archive != false) {
            // The queue disappeared while this read was running. Retry
            // against the replacement already confirmed by the receipt.
            pump()
            return
        }
        if (phone && bitmap == null && frames[index].remoteFallback != null) {
            // Sync removed the local file. Queue the network retry against the remote
            // budget, leaving this slot available for the next phone picture.
            missingLocal += frame.key
            pump()
            return
        }
        if (bitmap == null) failed[frame.key] = result.isFailure else cache.store(frame.key, bitmap)
        if (index == wanted) {
            if (bitmap != null) display(index, bitmap)
            else if (!playing && !opening.active) unavailable(index, keepLast = retryingTail == frame.key)
        } else if (bitmap != null && !playing && !dragging && spinner.isShown &&
            !buffered.isShown && !ready(wanted)) {
            offerWhileWaiting(wanted)
        }
        pump()
    }

    // ------------------------------------------------------------------ playback clock

    private fun advance(dt: Long) {
        if (frames.isEmpty() || !indexed) return
        // Keep fractional ticks at slow speed. At high speed a decrypt finishing just
        // after a tick should not permanently push every subsequent picture back.
        val elapsed = if (speed == ReplaySpeed.HALF) {
            (lastTick + dt) / 2 - lastTick / 2
        } else (dt * speed.rate).toLong()
        val recover = if (wanted == shown) localDelay else 0L
        var next = (position + elapsed + recover).coerceAtMost(timeline.duration)
        localDelay -= recover
        val requested = timeline.frameAt(next)
        var target = requested
        // Skip pictures that cannot be read while playing, like dropped video frames.
        while (target < frames.lastIndex && frames[target].key in failed && target != shown) target++
        if (target != requested) next = maxOf(next, timeline.startOf(target))
        // Stop at an unavailable tail without treating it as a completed replay.
        if (target == frames.lastIndex && target != shown && frames[target].key in failed) {
            position = timeline.startOf(target)
            wanted = target
            // A failed bookmark near the tail must not skip earlier usable
            // pictures. Recover only if every phone picture here failed.
            val switch = if (!announcedReady && shownBitmap == null && pendingBookmark == null &&
                frames.all { it.onPhone && it.key in failed }) automaticPart else null
            pause()
            renderClock()
            switch?.invoke()
            return
        }
        if (target != shown && !ready(target) && !opening.active && bufferingSince != 0L &&
            SystemClock.uptimeMillis() - bufferingSince >= timeline.stallMs(target, speed.rate)) {
            // Borrow a free worker when possible, but only skip once the
            // next picture is decoded. Keep the slow read for later scrubbing.
            val phoneBusy = local(frames[target])
            if (phoneBusy) lendIdleSlot(target)
            // Limit repeated cache probes to the prefetch window when a phone
            // read stalls. A distant frame left by an old seek can be hours away.
            val last = if (phoneBusy) minOf(frames.lastIndex, target + (PREFETCH * speed.rate).toInt()) else frames.lastIndex
            val following = (target + 1..last).firstOrNull {
                val frame = frames[it]
                frame.key !in failed && ((!phoneBusy && local(frame)) || cache.get(frame.key) != null)
            }
            if (following != null) {
                val frame = frames[following]
                if (cache.get(frame.key) != null) {
                    target = following
                    next = timeline.startOf(target)
                } else if (localReads.isEmpty() && frame.key !in inflight) read(frame)
            }
        }
        if (target != shown && !ready(target)) {
            // Buffering: hold at the start of the picture we are waiting for.
            val held = minOf(next, timeline.startOf(target)).coerceAtLeast(position)
            // Recover at most one tick, only on phone reads. Never catch up a long stall.
            localDelay = if (local(frames[target])) {
                minOf(localDelay + next - held, (16 * speed.rate).toLong())
            } else 0L
            next = held
            if (bufferingSince == 0L) bufferingSince = SystemClock.uptimeMillis()
            else if (!showingPreview() && SystemClock.uptimeMillis() - bufferingSince > BUFFER_HINT_MS &&
                overlay.visibility != View.VISIBLE) status("", loading = true)
        }
        position = next
        if (target != wanted || (target != shown && ready(target))) want(target)
        if (target > requested) {
            showGap("略過 ${target - requested} 張")
            announce("略過 ${target - requested} 張尚未載入的畫面")
        }
        if (position >= timeline.duration) {
            position = timeline.duration
            if (awaitingIndex) {
                pause(announce = false, keepBookmark = true)
                waitUntil = SystemClock.uptimeMillis() + timeline.duration.coerceIn(1_000L, 4_000L)
            } else {
                pause(keepBookmark = retryIndex != null)
                announce("播放結束")
            }
        }
        renderClock()
    }

    private fun seekTo(to: Long, announce: Boolean) {
        continuationKey = null
        cancelRecovery()
        timedOutTail = null
        if (transientNotice != null) clearGap.run()
        clearJump.run()
        reopening = null
        val leavingPreview = showingPreview()
        val destination = to.coerceIn(0, timeline.duration)
        opening.seek(frames.getOrNull(timeline.frameAt(destination))?.key)
        if (leavingPreview) clearGap.run()
        retryingTail = null
        localDelay = 0L
        pendingBookmark = null
        waitUntil = 0L
        position = destination
        render()
        if (announce) describe()
    }

    private fun stepPicture(delta: Int) {
        if (!indexed || frames.isEmpty()) return
        val current = timeline.frameAt(position)
        val target = current + delta
        pause(announce = false)
        seekTo(if (target >= frames.size) timeline.duration else timeline.startOf(target), announce = true)
        frames.getOrNull(target)?.let { announce("第 ${target + 1} 張，${it.time}") }
    }

    // Keep the visible destinations current while playing, but only
    // update spoken target times once the playback clock is stationary.
    private var jumpBackIndex = -1
    private var jumpAheadIndex = -1
    private var jumpPaused = false

    private fun updateJumpHints() {
        if (!indexed || frames.isEmpty()) return
        val paused = !playing && !dragging && !resumeAfterIndex
        val before = timeline.frameAt(position - timeline.jumpMs)
        val after = timeline.frameAt(position + timeline.jumpMs)
        // A jump to an endpoint may leave both target pictures unchanged.
        if (jumpBackIndex == before && jumpAheadIndex == after && jumpPaused == paused &&
            rewind.isEnabled == (position > 0) && forward.isEnabled == (position < timeline.duration)) return
        jumpBackIndex = before
        jumpAheadIndex = after
        jumpPaused = paused
        val back = frames[before]
        val ahead = frames[after]
        // Add the capture minute only when the two destinations differ by
        // at least a minute. Keep the same button bounds at every text size.
        val showMinutes = ahead.at - back.at >= 60_000 &&
            rewind.paint.fontSpacing * 2 <= ui.dp(42) &&
            rewind.paint.measureText("擷取 00:00") * .86f <= rewind.layoutParams.width - rewind.paddingLeft - rewind.paddingRight
        fun hint(button: android.widget.Button, delta: Long, frame: ReplayFrame) {
            button.isEnabled = if (delta < 0) position > 0 else position < timeline.duration
            button.alpha = if (button.isEnabled) 1f else .45f
            // Keep the visible action in playback-time units. The destination
            // capture time is a secondary label so it cannot be mistaken for
            // the amount of time the movie moves.
            val label = jumpLabel(delta / 1000)
            val minute = if (showMinutes) "擷取 ${frame.time.take(5)}" else null
            val text = if (minute == null) label else "$label\n$minute"
            if (!button.text.contentEquals(text)) {
                button.text = if (minute == null) label else android.text.SpannableString(text).apply {
                    val flags = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    setSpan(android.text.style.RelativeSizeSpan(.86f), label.length + 1, length, flags)
                    setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, label.length, flags)
                    val color = if (inline) Palette.MUTED else 0xCCFFFFFF.toInt()
                    setSpan(android.text.style.ForegroundColorSpan(color), label.length + 1, length, flags)
                }
            }
            val target = if (paused && button.isEnabled) "目標擷取時間 ${frame.time}" else null
            if (button.stateDescription != target) button.stateDescription = target
            val tooltip = if (target == null) button.contentDescription else "${button.contentDescription}，$target"
            if (button.tooltipText != tooltip) button.tooltipText = tooltip
        }
        hint(rewind, -timeline.jumpMs, back)
        hint(forward, timeline.jumpMs, ahead)
    }

    private fun jump(delta: Long) {
        if (frames.isEmpty() || !indexed || (delta < 0 && position <= 0) ||
            (delta > 0 && position >= timeline.duration)) return
        if (playing) setChrome(true)
        seekTo(position + delta, announce = !playing)
        // Playback seconds can span minutes of captures. Name the target
        // even if its pixels are still loading or playback has moved on.
        val frame = frames[timeline.frameAt(position)]
        if (!dragging && frame.key !in failed) {
            scrubTime.text = "目標 ${frame.time}"
            scrubTime.visibility = View.VISIBLE
            main.removeCallbacks(clearJump)
            main.postDelayed(clearJump, 1_300)
            announce("目標擷取時間 ${frame.time}")
        }
        if (playing) lastTick = SystemClock.uptimeMillis()
    }

    private fun render() {
        if (frames.isEmpty()) return
        want(timeline.frameAt(position))
        renderClock()
    }

    private fun renderClock() {
        updateJumpHints()
        if (dragging) {
            val target = timeline.frameAt(position)
            val frame = frames.getOrNull(target)
            if (frame == null || frame.key in failed) {
                scrubTime.visibility = View.GONE
            } else {
                // The stage itself is the preview. Never identify older pixels as the target.
                val time = if (shown == target && shownBitmap != null) frame.time else "尋找 ${frame.time}…"
                val label = when {
                    fineScrub -> "微調 · $time"
                    showFineHint -> {
                        fineHintSeen = true
                        "$time\n上移可微調"
                    }
                    else -> time
                }
                if (scrubTime.text != label) scrubTime.text = label
                scrubTime.visibility = View.VISIBLE
            }
        } else seek.progress = position.toInt()
        val index = timeline.frameAt(position)
        previousPicture.isEnabled = index > 0
        nextPicture.isEnabled = index < frames.lastIndex
        previousPicture.alpha = if (previousPicture.isEnabled) 1f else .35f
        nextPicture.alpha = if (nextPicture.isEnabled) 1f else .35f
        val clock = "已播\n" + ReplayTimeline.playbackTime(position)
        if (elapsed.text != clock) elapsed.text = clock
        val length = "全長\n" + ReplayTimeline.playbackTime(timeline.duration)
        if (total.text != length) total.text = length
        updatePlayIcon()
    }

    // Report what is actually visible, even when the next picture is still buffering.
    private fun pictureText(frame: ReplayFrame) = listOfNotNull(spoken(frame), frame.activityDescription).joinToString("。")

    private fun gapSummary() = timeline.longestGap?.let { i ->
        val length = TimelineMath.duration(frames[i].at - frames[i - 1].at)
        "${timeline.gapCount} 處空檔，最長約 $length"
    }

    private fun pictureDetails(frame: ReplayFrame): String {
        val saved = frame.moment?.local?.let { it.archive && !it.pending } == true
        val note = if (checkpoint != null && saved)
            "停在這張離開時，手機可加密記住最後一個續播位置。移除副本時也會清除位置。"
        else "收合後可在這次使用期間續播。重新開啟 App 可能會從頭播放。"
        val pace = if (speed == ReplaySpeed.READING) "慢讀時每張停留 2 秒。" else
            "縮時播放會跳過空檔。點倍速選「慢讀」，每張可看 2 秒。"
        val notice = when {
            retryIndex == null || !retryInInfo() -> ""
            offlineIndex -> "目前離線。連線後點「重試載入」可查詢其他畫面。\n\n"
            else -> "回放清單未更新。點「重試載入」可查詢其他畫面，不會重新上傳截圖。\n\n"
        }
        val gaps = timeline.longestGap?.let { i ->
            "進度條下的三角形標示相隔至少一分鐘的畫面。共${gapSummary()}（${frames[i - 1].time}–${frames[i].time}）。\n\n"
        }.orEmpty()
        return pictureText(frame) + "\n\n" + notice + gaps + pace + "快轉和倒退以播放時間計算，暫停時長按可查看目標擷取時間。" +
            "在畫面上橫拖可找時間，手指往上移再橫拖可微調。" + note
    }

    private fun showPictureInfo() {
        // Looking up an unavailable bookmark through this dialog is not a seek.
        pause(keepBookmark = true)
        val frame = frames.getOrNull(shown) ?: return
        if (frame.expiresAt <= System.currentTimeMillis()) return checkExpiry()
        val builder = AlertDialog.Builder(activity).setTitle("畫面資訊").setMessage(pictureDetails(frame))
            .setPositiveButton("關閉", null)
        if (onExitFullscreen != null) builder.setNegativeButton("重試載入") { _, _ ->
            if (usable() && retryInInfo() && frames[shown].key == frame.key) retryLoading()
        }
        if (remove != null) builder.setNeutralButton("刪除這張") { _, _ ->
            if (usable() && shown == wanted && frames.getOrNull(shown)?.key == frame.key) confirmRemoval()
        }
        val dialog = builder.create()
        pictureInfo = dialog
        if (RecordingSettings(activity).protectAppScreen) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnDismissListener { if (pictureInfo === dialog) pictureInfo = null }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.contentDescription = refresh.contentDescription
        updateRetry()
        updatePictureRemoval()
    }

    private fun updatePictureRemoval() {
        if (remove == null) return
        val button = pictureInfo?.getButton(AlertDialog.BUTTON_NEUTRAL) ?: return
        val frame = frames.getOrNull(shown)
        button.isEnabled = shown == wanted && frame?.removable == true
        button.contentDescription = if (frame?.removable == false) "上傳完成後才能刪除這張回放畫面" else "刪除這張回放畫面"
    }

    private fun describePicture(): Boolean {
        val frame = frames.getOrNull(shown) ?: return false
        announce(pictureText(frame))
        return true
    }

    /** What TalkBack says for the progress bar; not refreshed every tick while playing. */
    private fun progressDescription(): String? {
        val frame = frames.getOrNull(timeline.frameAt(position)) ?: return null
        val length = if (awaitingIndex) "目前可播共" else "共"
        val target = "${frame.time}，${frame.app}"
        val capture = if (showingPreview()) "目標 $target，目前預覽 ${frames[shown].time}，${frames[shown].app}" else target
        val gaps = if (playing) "" else gapSummary()?.let { "，$it" }.orEmpty()
        return "${ReplayTimeline.spoken(position)}，$length ${ReplayTimeline.spoken(timeline.duration)}，$capture$gaps"
    }

    private fun describe() {
        progressDescription()?.let { seek.stateDescription = it }
    }

    private fun toggle() {
        reopening = null
        pendingBookmark = null
        if (playing || resumeAfterIndex) pause() else {
            resume()
            retryOnReturn?.invoke()
        }
    }

    private fun resume() {
        if (partProbe != null) cancelRecovery()
        continuationKey = null
        timedOutTail = null
        if (frames.isEmpty() || !indexed || closed) return
        if (transientNotice != null) clearGap.run()
        waitUntil = 0L
        playWhenReady = false
        if (position >= timeline.duration) seekTo(0, announce = false)
        playing = true
        if (buffered.visibility == View.VISIBLE || spinner.visibility == View.VISIBLE) status()
        opening.target?.let(::offerOpeningJump)
        frames.getOrNull(shown)?.let { updateCaption(it) }
        lastTick = SystemClock.uptimeMillis()
        canvas.contentDescription = "回放畫面，播放中"
        canvas.keepScreenOn = true // the screen stays on while a replay plays, like a video
        setChrome(true)
        main.removeCallbacks(tick); main.post(tick)
        updateControls()
    }

    private fun pause(announce: Boolean = true, keepBookmark: Boolean = false) {
        cancelRecovery()
        timedOutTail = null
        if (!keepBookmark) pendingBookmark = null
        waitUntil = 0L
        val was = playing
        playing = false
        localDelay = 0L
        fade.animate().cancel()
        fade.setImageDrawable(null)
        fade.visibility = View.GONE
        if (::canvas.isInitialized) canvas.keepScreenOn = false
        if (chromeHidden || was) setChrome(true)
        bufferingSince = 0L
        main.removeCallbacks(tick)
        if (overlay.visibility == View.VISIBLE && retryAction == null && message.text.isEmpty()) status()
        if (was && frames.getOrNull(wanted)?.key in failed) unavailable(wanted, keepLast = wanted == frames.lastIndex && !dragging)
        else if (was && !dragging && indexed && !ready(wanted)) want(wanted)
        // Paused, the caption shows the real capture time of the picture on screen.
        frames.getOrNull(shown)?.let {
            canvas.contentDescription = spoken(it)
            updateCaption(it)
        }
        if (::play.isInitialized) updateControls()
        if (was && announce) describe()
    }

    private fun chooseChapter(byMinute: Boolean = false) {
        // Short clips list the first actual capture in each occupied minute.
        // Long replays already have a chapter menu on the playback clock.
        val starts = if (byMinute) frames.indices.distinctBy { frames[it].at / 60_000 } else timeline.chapters
        val menu = android.widget.PopupMenu(activity, if (byMinute) labels else chapters)
        val keys = starts.map { frames[it].key }
        val current = timeline.frameAt(position)
        starts.forEachIndexed { n, first ->
            val last = (starts.getOrNull(n + 1) ?: frames.size) - 1
            val label = if (byMinute || first == last) frames[first].time else "${frames[first].time}–${frames[last].time}"
            menu.menu.add(0, n, android.view.Menu.NONE, label).apply {
                isCheckable = true
                isChecked = current in first..last
            }
        }
        menu.setOnMenuItemClickListener { item ->
            // An index refresh or expiry can move the target while the menu is open.
            val index = frames.indexOfFirst { it.key == keys[item.itemId] }
            if (!closed && index >= 0) {
                seekTo(timeline.startOf(index), announce = true)
                lastTick = SystemClock.uptimeMillis()
                announce("跳至 ${frames[index].time}")
            } else if (!closed) announce("原畫面已到期或移除")
            true
        }
        main.removeCallbacks(hideChrome)
        menu.setOnDismissListener { if (!closed && !inline) scheduleHide() }
        menu.show()
    }

    private fun chooseSpeed() {
        val menu = android.widget.PopupMenu(activity, speedButton)
        for (choice in ReplaySpeed.entries) {
            menu.menu.add(0, choice.ordinal, android.view.Menu.NONE, choice.description).apply {
                isCheckable = true
                isChecked = choice == speed
            }
        }
        menu.setOnMenuItemClickListener { item ->
            if (!closed && frames.isNotEmpty()) {
                sessionSpeed = ReplaySpeed.entries[item.itemId]
                changeSpeed(sessionSpeed)
                announce("播放速度 ${speed.description}")
            }
            true
        }
        main.removeCallbacks(hideChrome)
        menu.setOnDismissListener { if (!closed && !inline) scheduleHide() }
        menu.show()
    }

    private fun changeSpeed(choice: ReplaySpeed) {
        if (choice == speed) return
        val switchClock = speed == ReplaySpeed.READING || choice == ReplaySpeed.READING
        speed = choice
        clearGap.run()
        localDelay = 0L
        speedButton.text = speed.menuLabel
        speedButton.contentDescription = "播放速度 ${speed.description}"
        if (switchClock && frames.isNotEmpty()) {
            val next = clockFor(frames)
            position = timeline.transfer(position, next, timeline.frameAt(position))
            timeline = next
            setRange()
            renderClock()
            describe()
        }
        lastTick = SystemClock.uptimeMillis()
    }

    /** Play, pause, or replay from the start once the end is reached, like a video player. */
    private fun updatePlayIcon() {
        if (!::play.isInitialized) return
        val atEnd = indexed && frames.isNotEmpty() && position >= timeline.duration
        val icon = when { playing || resumeAfterIndex -> R.drawable.ic_pause; atEnd -> R.drawable.ic_restart; else -> R.drawable.ic_play }
        val label = when {
            resumeAfterIndex -> "取消續播"
            playing -> "暫停"
            atEnd -> "重新播放"
            continuationKey != null -> "播放後續畫面"
            else -> "播放"
        }
        if (play.contentDescription != label) play.contentDescription = label
        if (icon == playIcon) return
        playIcon = icon
        play.setImageResource(icon)
    }

    // Reserve the buttons' measured bounds while playing. At large text sizes
    // keep the separate row usable rather than leaving an empty strip.
    private fun updatePictureSteps() {
        if (dragging) return
        val visibility = if (!playing || assisted() || steps.visibility == View.VISIBLE) View.VISIBLE else View.INVISIBLE
        previousPicture.visibility = visibility
        nextPicture.visibility = visibility
    }

    private fun updateControls() {
        updateRetry()
        updatePictureSteps()
        val ready = indexed && frames.isNotEmpty()
        canvas.isEnabled = ready
        canvas.importantForAccessibility = if (ready) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val show = when {
            checkingServer || (indexed && !ready) -> View.GONE
            chromeHidden && sidePanel == null -> View.GONE
            else -> View.VISIBLE
        }
        seek.visibility = show; times.visibility = show; controls.visibility = show
        info.visibility = show
        details.isEnabled = ready && shownBitmap != null && shown in frames.indices
        labels.isEnabled = !labels.isClickable || details.isEnabled
        zoom.isEnabled = ready && shown >= 0 && shown == wanted
        seek.isEnabled = ready
        for (button in listOfNotNull(play, speedButton, fullButton)) {
            button.isEnabled = ready
            button.alpha = if (ready) 1f else .45f
        }
        updatePictureRemoval()
        if (ready) renderClock()
        if (!ready) {
            rewind.isEnabled = false
            forward.isEnabled = false
            rewind.alpha = .45f
            forward.alpha = .45f
            scrubTime.visibility = View.GONE
            previousPicture.isEnabled = false
            nextPicture.isEnabled = false
            elapsed.text = "已播\n0 秒"
            total.text = if (indexed) "全長\n0 秒" else ""
        }
        updatePlayIcon()
    }

    private fun status(text: String = "", retry: (() -> Unit)? = null, loading: Boolean = false) {
        if (!::overlay.isInitialized) return
        buffered.visibility = View.GONE
        buffered.setOnClickListener(null)
        retryAction = retry
        message.accessibilityLiveRegion = if (retry != null || (text.isNotEmpty() && !loading)) View.ACCESSIBILITY_LIVE_REGION_POLITE else View.ACCESSIBILITY_LIVE_REGION_NONE
        message.text = text
        message.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        this.retry.visibility = if (retry != null) View.VISIBLE else View.GONE
        spinner.visibility = if (loading) View.VISIBLE else View.GONE
        overlay.background = if (text.isEmpty() && retry == null) null else ui.shape(Palette.PAPER, 12f, Palette.BORDER)
        overlay.visibility = if (text.isEmpty() && retry == null && !loading) View.GONE else View.VISIBLE
        updatePlayIcon()
    }

    // ------------------------------------------------------------------ full screen and removal

    private fun finishCardRead(key: String) {
        if (opening.finishCardRead(key)) {
            if (usable() && frames.getOrNull(wanted)?.key == key) want(wanted)
        } else if (opening.followingCard && usable()) {
            // The card may just have put a neighbouring preview in the shared cache.
            pump()
        }
    }

    // The card and the dialog share decoded pixels. Carry failed phone
    // reads over too, but only for the very same indexed file. A new
    // source, a recheck or a retry in progress must get its own result.
    private fun inheritPhoneFailures(other: ReplayPlayer, snapshot: List<ReplayFrame> = frames) {
        if (other.failed.isEmpty() && failed.isEmpty()) return
        val same = other.frames.toHashSet()
        for (frame in snapshot) {
            val key = frame.key
            if (frame !in same || !local(frame) || !other.local(frame) ||
                key in inflight || key in other.inflight || (key in rechecked) != (key in other.rechecked)) continue
            if (key !in failed && key !in other.failed) continue
            if (cache.get(key) != null) failed.remove(key)
            else other.failed[key]?.let { failed[key] = it }
        }
    }

    private fun openFullscreen() {
        if (!indexed || frames.isEmpty() || fullscreen != null) return
        val bookmark = pendingBookmark
        val continueUntil = waitUntil
        val endedOn = timedOutTail
        val resumeThere = playing
        // A local preview is only a placeholder while the phone reads
        // the requested picture. Keep the playhead and original deadline.
        val preview = showingPreview() && local(frames[shown])
        val start = opening.target?.takeIf { local(frames[wanted]) && (preview || it.key in localReads) }
        val startAt = if (preview && start == null) timeline.startOf(shown) else position
        val restoreAccessibility = fullButton?.isAccessibilityFocused == true
        val restoreKeyboard = fullButton?.isFocused == true
        pause(announce = false)
        val snapshot = frames.toList()
        val view = ReplayPlayer(activity, heading, allowed, { _, _ -> snapshot }, emptyHint,
            initialPosition = startAt, startPlaying = resumeThere, initialSpeed = speed, checkpoint = checkpoint,
            remove = remove, onRemoved = onRemoved, cache = cache, readers = readers, afterUpload = afterUpload,
            onExitFullscreen = { at, wasPlaying, chosenSpeed, removed, viewport ->
                val unplayed = fullscreen?.pendingBookmark
                val lastKey = fullscreen?.let { it.frames.getOrNull(it.shown)?.key }
                val waitingUntil = fullscreen?.waitUntil ?: 0L
                val endedInFullscreen = fullscreen?.timedOutTail
                val continuedInFullscreen = fullscreen?.continuationKey
                val stillOpening = start != null && fullscreen?.opening?.target === start && opening.target === start
                fullscreen?.let { dialog ->
                    inheritPhoneFailures(dialog)
                    returningReads.clear()
                    if (dialog.localReads.isNotEmpty()) {
                        dialog.returnToCard = this
                        for (frame in dialog.frames) {
                            if (frame.key in dialog.localReads && frame in frames) returningReads[frame] = dialog
                        }
                    }
                }
                fullscreen = null
                if (usable()) {
                    changeSpeed(chosenSpeed)
                    if (removed.isNotEmpty()) dropFrames(removed)
                    if (frames.isNotEmpty()) {
                        restoreView = lastKey?.let { it to viewport }
                        if (stillOpening && at == position && removed.isEmpty()) render()
                        else seekTo(at, announce = false)
                        if (continuedInFullscreen != null) {
                            val index = timeline.frameAt(position)
                            if (index < frames.lastIndex && frames[index].key == continuedInFullscreen) {
                                continuationKey = continuedInFullscreen
                                updatePlayIcon()
                            }
                        }
                        pendingBookmark = unplayed
                        if (awaitingIndex) {
                            timedOutTail = endedInFullscreen
                            waitUntil = waitingUntil
                        }
                        if (wasPlaying) resume() else describe()
                        // This callback runs before Dialog.dismiss removes the window.
                        // Wait for the activity to own focus again before returning it.
                        val button = fullButton
                        if (button != null && (restoreKeyboard || restoreAccessibility)) {
                            val until = SystemClock.uptimeMillis() + 1_000
                            fun restoreFocus() {
                                if (closed || fullscreen != null || !button.isShown) return
                                if (!button.hasWindowFocus()) {
                                    if (SystemClock.uptimeMillis() < until) button.postOnAnimation(::restoreFocus)
                                    return
                                }
                                if (restoreKeyboard) button.requestFocus()
                                if (restoreAccessibility) button.performAccessibilityAction(
                                    android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
                            }
                            button.postOnAnimation(::restoreFocus)
                        }
                    }
                }
            })
        view.inheritPhoneFailures(this, snapshot)
        if (start != null) view.opening.follow(start, start.key in localReads)
        view.restoreView = frames.getOrNull(shown)?.let { it.key to canvas.readingPoint }
        view.pendingBookmark = bookmark
        view.offerRetry(offlineIndex, retryIndex)
        view.retryOnReturn = retryOnReturn
        view.continuationKey = continuationKey
        view.timedOutTail = endedOn
        view.waitUntil = continueUntil
        view.awaitingIndex = awaitingIndex
        fullscreen = view
        view.show()
    }

    private fun dropFrames(keys: Set<String>) {
        removedKeys += keys
        val keep = frames.filterNot { it.key in keys }
        keys.forEach(cache::remove)
        frames = keep
        timeline = clockFor(keep)
        shownBitmap = null
        canvas.show(null)
        stamp.visibility = View.GONE
        shown = -1; wanted = -1
        setRange()
        if (keep.isEmpty()) {
            position = 0
            canvas.contentDescription = emptyHint
            compactStage()
            showEmpty()
        }
        updateControls()
    }

    private fun showEmpty() {
        if (inline) status(emptyHint, retry = { restoreStage(); start() })
        else status(emptyHint)
    }

    private fun confirmRemoval() {
        val action = remove ?: return
        val frame = frames.getOrNull(shown)?.takeIf { it.removable && it.expiresAt > System.currentTimeMillis() } ?: return
        pause()
        val localOnly = frame.moment?.let { it.local != null && it.deletionId == null } == true
        val warning = if (localOnly) "這張舊畫面沒有識別碼。只會刪除手機上 ${frame.time} 的副本，無法復原。"
            else "刪除 ${frame.time} 的回放畫面，無法復原。"
        confirmation = AlertDialog.Builder(activity).setTitle(if (localOnly) "刪除手機上的副本？" else "刪除這張回放畫面？")
            .setMessage(warning)
            .setNegativeButton("取消", null).setPositiveButton("刪除") { _, _ ->
                if (!usable()) return@setPositiveButton
                indexWorker.execute {
                    val result = runCatching { action(frame) }
                    main.post {
                        if (!usable()) return@post
                        if (result.isFailure) { status("刪除未完成，請稍後再試。", retry = { status() }); return@post }
                        val index = frames.indexOfFirst { it.key == frame.key }
                        dropFrames(setOf(frame.key))
                        onRemoved()
                        if (frames.isNotEmpty()) seekTo(timeline.startOf(index), announce = true)
                        announce(if (localOnly) "已刪除手機上的副本" else "已刪除回放畫面")
                    }
                }
            }.create().also {
                if (RecordingSettings(activity).protectAppScreen) it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                it.show()
            }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, navigateBack)
    }

    override fun onDetachedFromWindow() {
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(navigateBack)
        super.onDetachedFromWindow()
    }

    override fun dismiss() {
        if (!closed) {
            // A full-screen view hands its position back first, so that is what gets remembered.
            fullscreen?.dismiss()
            dragging = false
            applyDeferredIndex()
            val wasPlaying = playing
            main.removeCallbacks(hideChrome)
            main.removeCallbacks(clearGap)
            main.removeCallbacks(clearJump)
            main.removeCallbacks(expiry)
            main.removeCallbacks(stopWaiting)
            main.removeCallbacks(showServerWait)
            main.removeCallbacks(verify)
            validating.clear()
            returningReads.clear()
            remember()
            ReplayUpload.forget(uploadListener)
            closed = true; confirmation?.dismiss(); fullscreen?.dismiss()
            playing = false; main.removeCallbacks(tick)
            imageWorker.shutdownNow(); indexWorker.shutdownNow()
            val viewport = if (::canvas.isInitialized) canvas.readingPoint else null
            if (::canvas.isInitialized) { canvas.show(null); fade.animate().cancel(); fade.setImageDrawable(null) }
            shownBitmap = null
            // The shared cache belongs to the in-card player; a full-screen view leaves it warm.
            if (onExitFullscreen == null) cache.evictAll()
            val onClose = inlineClosed
            if (onClose != null) {
                inlineClosed = null
                inlineZoom = null
                (root.parent as? ViewGroup)?.removeView(root)
                onClose()
                return
            }
            onExitFullscreen?.invoke(position, wasPlaying, speed, removedKeys.toSet(), viewport)
        }
        super.dismiss()
    }

    companion object {
        const val CONTROLS_TAG = "replay-controls"
        private var fineHintSeen = false

        /** Where a replay of this range was left (capture time), for 「從 0:12 繼續」 on its entry. */
        fun rememberedAt(key: String, from: Long = 0L): Long? = positions.get(key)?.time?.plus(from)

        // Rendering a day must not change which bookmark is most recent.
        data class CardResume(val at: Long, val playedPercent: Int?)
        fun cardResume(from: Long, to: Long, cutoff: Long, key: () -> String): CardResume? {
            if (positions.size() == 0) return null
            val point = positions.snapshot()[key()] ?: return null
            val at = from + point.time
            if (at !in from until to || at <= cutoff) return null
            return CardResume(at, point.playedPercent)
        }

        // Inspect in recency order without promoting every part on a list
        // rebuild. A growing visit can move the old capture outside its part.
        fun rememberedPart(origin: Long, parts: List<TimelineMath.Interval>, choices: List<Int>,
                           eligible: (Int, Long) -> Boolean, key: (Int) -> String): Int? {
            if (choices.isEmpty()) return null
            val keys = mutableMapOf<Int, String>()
            for ((digest, point) in positions.snapshot().entries.toList().asReversed()) {
                val at = origin + point.time
                val part = choices.firstOrNull { at in parts[it].start until parts[it].end } ?: continue
                if (eligible(part, at) && keys.getOrPut(part) { key(part) } == digest) return part
            }
            return null
        }

        fun rememberedIndex(key: String, from: Long, moments: List<ReplayMoment>): Int? {
            val point = positions.get(key) ?: return null
            val at = from + point.time
            if (point.digest != null) {
                val exact = moments.indexOfFirst { it.at == at && it.bookmarkDigest() == point.digest }
                if (exact >= 0) return exact
            }
            return moments.indexOfFirst { it.at >= at }.takeIf { it >= 0 } ?: moments.lastIndex
        }
        fun rememberedPosition(key: String, from: Long, moments: List<ReplayMoment>, timeline: ReplayTimeline): Long? {
            val index = rememberedIndex(key, from, moments)?.takeIf { it >= 0 } ?: return null
            val point = positions.get(key) ?: return null
            val item = moments[index]
            val exact = item.at == point.time + from && (point.digest == null || point.digest == item.bookmarkDigest())
            return if (exact) timeline.resumeAt(index, point.fraction) else timeline.startOf(index)
        }

        @Volatile var sessionSpeed = ReplaySpeed.NORMAL
            private set

        // Navigation state only. Keys are destination-scoped digests, values are
        // relative offsets with a digest only for ties. No raw IDs, capture
        // times, app names or pictures.
        fun clearNavigation() {
            positions.evictAll()
            ReplayPeriodDay.clear()
            sessionSpeed = ReplaySpeed.NORMAL
        }

        fun restoreCheckpoint(point: ReplayCheckpoint.Point) {
            if (positions.get(point.key) == null) positions.put(point.key, Bookmark(point.offset, point.tie, point.fraction))
        }

        fun saveNavigation(out: android.os.Bundle) {
            val offsets = android.os.Bundle()
            val ties = android.os.Bundle()
            val fractions = android.os.Bundle()
            positions.snapshot().forEach { (key, point) ->
                if (key.length == 64 && point.time in 0..RecordingRules.CONTEXT_TTL) {
                    offsets.putLong(key, point.time)
                    if (point.fraction > 0.0) fractions.putDouble(key, point.fraction)
                    point.digest?.let { ties.putString(key, it) }
                }
            }
            out.putBundle("replay_offsets", offsets)
            if (!fractions.isEmpty) out.putBundle("replay_fractions", fractions)
            if (!ties.isEmpty) out.putBundle("replay_ties", ties)
            out.putString("replay_speed", sessionSpeed.name)
        }

        fun restoreNavigation(state: android.os.Bundle) {
            sessionSpeed = ReplaySpeed.entries.firstOrNull { it.name == state.getString("replay_speed") } ?: ReplaySpeed.NORMAL
            val offsets = state.getBundle("replay_offsets") ?: return
            for (key in offsets.keySet().take(32)) {
                val offset = offsets.getLong(key, -1L)
                if (key.length == 64 && offset in 0..RecordingRules.CONTEXT_TTL && positions.get(key) == null) {
                    val tie = state.getBundle("replay_ties")?.getString(key)?.takeIf { it.length == 64 }
                    val fraction = state.getBundle("replay_fractions")?.getDouble(key)?.takeIf { it >= 0 && it < 1 } ?: 0.0
                    positions.put(key, Bookmark(offset, tie, fraction))
                }
            }
        }
        private const val STAGE = 0xFF1B201C.toInt()
        private const val FRAME_MS = 33L
        private const val FADE_MS = 90f
        private const val DOUBLE_TAP_MS = 400L
        private const val CHROME_MS = 3_000L
        private val positions = LruCache<String, Bookmark>(32)
        private const val PREFETCH = 3
        private const val EDGE = 2560
        private const val LOCAL_FALLBACK_MS = 900L
        private const val BUFFER_HINT_MS = 400L
    }
}
