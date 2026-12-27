package tw.skyhong.pocketlog

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt
import tw.skyhong.pocketlog.Ui.Field
import tw.skyhong.pocketlog.Ui.Kind
import tw.skyhong.pocketlog.Ui.Tone
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URISyntaxException
import java.net.UnknownHostException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import javax.net.ssl.SSLException

/**
 * Native PocketLog shell with exactly three destinations: 時間軸, 回顧 and 設定.
 * Pages are built from platform Views via [Ui]; no WebView, no new dependencies.
 */
/** Deadline for adding server moments to an already playable local index. */
private const val SERVER_INDEX_WAIT_MS = 20_000L
// A long visit may have up to 50 parts. Bound automatic player
// openings (including their server lookups) to the first three.
private const val MAX_AUTOMATIC_PARTS = 3
/** App lists show this many entries in place; the rest are one tap away in a recycled list. */
private const val INLINE_TARGETS = 6
/** Neutral marker for a merged card that spans categories; no default category uses this color. */
private const val MIXED_CATEGORY = 0xFF6B776D.toInt()
/** Tag of the switch in the capture consent that decides whether screenshots are included. */
private const val CAPTURE_IMAGES = "capture-images"

class MainActivity : Activity() {
    private enum class Tab(val label: String, val icon: Int) {
        TIMELINE("時間軸", R.drawable.ic_nav_timeline), REVIEW("回顧", R.drawable.ic_nav_weekly), SETTINGS("設定", R.drawable.ic_nav_settings)
    }

    private lateinit var ui: Ui
    private lateinit var shell: LinearLayout
    private lateinit var header: LinearLayout
    private lateinit var headerDivider: View
    private lateinit var timelineDateBar: LinearLayout
    /** Short date/period that the sticky header shows once the page is scrolled. */
    private var headerSubtitle: TextView? = null
    private lateinit var scroll: ScrollView
    private lateinit var page: LinearLayout
    private lateinit var statusStrip: LinearLayout
    private lateinit var statusSpinner: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var navBar: LinearLayout
    private lateinit var navRow: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    /** Update checks and downloads never wait behind journal reads. */
    private val statusExecutor = Executors.newSingleThreadExecutor()
    private val uploadStatusExecutor = Executors.newSingleThreadExecutor()
    private val timelinePreviewExecutor = Executors.newSingleThreadExecutor()
    private val localMediaExecutor = Executors.newSingleThreadExecutor()
    private val remotePosterExecutor = Executors.newSingleThreadExecutor()
    private val updateExecutor = Executors.newSingleThreadExecutor()
    private var updateChecking = false
    private val appNames = LocalAppNames()
    private val appIcons = android.util.LruCache<String, Bitmap>(LocalAppNames.MAX_PACKAGES)
    private val fallbackIcons = android.util.LruCache<String, Bitmap>(LocalAppNames.MAX_PACKAGES)
    private var busy = false
    @Volatile private var generation = 0
    private var statusVersion = 0
    private var navWanted = false
    private var inlineZoomed = false
    private var returningToEmptyDay = false
    private var barsBottom = 0
    private var imeBottom = 0
    private var back: (() -> Unit)? = null
    private val backCallback = OnBackInvokedCallback { handleBack() }
    private var backRegistered = false
    private var refreshOnResume: (() -> Unit)? = null
    /** Inline replay's follow-up scrolling: told each scroll position, or null when the user drags the list. */
    private var replayScrollGuard: ((Int?) -> Unit)? = null
    private var timelineWatch: TimelineUpdateWatch? = null
    private var uploadUpdates: SyncHealthViewUpdates? = null
    @Volatile private var visible = false
    private var tab = Tab.TIMELINE
    private var restoreTab: Tab? = null
    private var categoryFilter: String? = null
    private var breakdownOpen = false
    private var timelineList = true

    private var credentials: Credentials? = null
    private var workspace: JSONObject? = null
    /** Last known server state of automatic AI summaries; null until read (or offline). */
    private var aiAutomatic: Boolean? = null
    private var aiConfigured: Boolean? = null
    /** Visible result of the last 測試並儲存, shown once on the AI page. */
    private var aiResult: Pair<String, Kind>? = null
    private var day = TimelineMath.journalDay()
    private var retryingDay: LocalDate? = null
    private var loaded: JSONObject? = null
    private var replayDialog: ReplayPlayer? = null
    private var inlineReplay: ReplayPlayer? = null
    // In-memory only. Preserve a failed read across day redraws without
    // retaining a picture, a raw identifier or a reason for the failure.
    private var lastUnreadablePeriod: String? = null
    @Volatile private var legacyIndex = LocalReplay.LegacyIndex()
    private var reopenPeriod: ReplayPlayer.Reopen? = null
    private var partPicker: AlertDialog? = null
    private class DeferredTimeline(val slot: LinearLayout, val data: JSONObject, val watch: () -> Unit)
    private var afterReplay: DeferredTimeline? = null
    private var albumDialog: AlertDialog? = null
    private var activityDetail: android.app.Dialog? = null
    private var reviewWeekly = false
    private var questionDrafts = EditorDrafts(20, 1000)
    /** One conversation per reviewed period (day or week), kept in memory only. */
    private var conversations = linkedMapOf<String, String>()
    private var pendingAsk: JSONObject? = null
    private var pendingBrief: JSONObject? = null
    /** Unsaved app lists, in memory only. [allowed] is null when only exclusions were being edited. */
    private class AppListDraft(val allowed: String?, val excluded: String, val beforeConsent: Boolean)
    private var appListDraft: AppListDraft? = null
    /** Fixed action below the scrolling page; [screen] removes it. */
    private var appListActions: View? = null
    private var exportBytes: ByteArray? = null
    private data class RetainedEditors(val questions: EditorDrafts, val conversations: LinkedHashMap<String, String>, val weekly: Boolean, val ask: JSONObject?, val brief: JSONObject?, val export: ByteArray?, val positions: Map<String, Int>, val replay: ReplayPlayer.Reopen?, val lists: AppListDraft?, val classes: ClassificationDraft?)
    /** Unsaved categories and rules, kept in memory only. [collect] writes the fields on screen back into [draft]. */
    private class ClassificationDraft(val draft: JSONObject, val baseline: JSONObject, val collect: () -> Unit = {})
    /** Set while the editor, its preview or its conflict page is open. [screen] ends it with the page it belongs to. */
    private var classificationDraft: ClassificationDraft? = null
    private fun clearDrafts() { appListDraft = null; classificationDraft = null; lastUnreadablePeriod = null; searchOrigin = null; lastSearch = null; timelineBack = null; pendingCardFocus = null; questionDrafts.clear(); conversations.clear(); categoryFilter = null; readingPositions.clear(); readingAnchors.clear(); readingKey = null; readingReady = false; exportBytes?.fill(0); exportBytes = null }
    private val baseCategories = listOf("unsorted", "work", "learning", "communication", "social_media", "entertainment", "news_reading", "life_admin", "rest", "idle", "distraction")
    private val categoryLabels = listOf("未分類", "工作", "學習", "溝通", "社群", "娛樂", "新聞／閱讀", "生活事務", "休息", "閒置", "分心")
    // Server defaults (server/src/workspace.rs) so offline pages still distinguish categories by color.
    private val defaultColors = listOf("#b1a797", "#b9a4ed", "#315980", "#e4be7c", "#e69c9c", "#d4a9c8", "#9bbce1", "#b4c493", "#80bda1", "#92949e", "#e6a98a")
    /** Named swatches: the shared defaults, then darker choices that stand out on paper. */
    private val colorChoices = listOf("沙灰", "薰衣草紫", "靛藍", "麥金", "珊瑚粉", "藕紫", "天空藍", "草葉綠", "薄荷綠", "霧灰", "杏橘").zip(defaultColors) +
        listOf("松綠" to "#31634f", "海藍" to "#3f6fa8", "葡萄紫" to "#7a5bb0", "磚紅" to "#b4534a", "琥珀棕" to "#a8741a")
    private val categories: List<String> get() = workspace?.optJSONArray("categories")?.let { styles -> (0 until styles.length()).map { styles.getJSONObject(it).getString("id") } } ?: baseCategories
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val promise = "記錄使用時段，由你選擇哪些 app 可以記下畫面。"
    private val captureHours = RecordingRules.CONTEXT_TTL / 3_600_000L
    private val pendingHours = RecordingRules.RAW_TTL / 3_600_000L
    /** How long unsent data waits on this phone. Separate from the timeline, the server and replay copies. */
    private val pendingLimit = "手機尚未上傳的畫面擷取最多保留 $captureHours 小時，其他待傳資料最多 $pendingHours 小時。過期不再補傳。"

    // ---------------------------------------------------------------- lifecycle and shell

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        state?.let(ReplayPlayer::restoreNavigation)
        (lastNonConfigurationInstance as? RetainedEditors)?.let {
            questionDrafts = it.questions; conversations = it.conversations; reviewWeekly = it.weekly
            pendingAsk = it.ask; pendingBrief = it.brief; exportBytes = it.export
            readingPositions.putAll(it.positions)
            reopenPeriod = it.replay
            appListDraft = it.lists
            classificationDraft = it.classes
            if (reopenPeriod != null) handler.postDelayed({ reopenPeriod = null }, 30_000)
        }
        applyScreenProtection()
        window.setDecorFitsSystemWindows(false)
        ui = Ui(this)
        restoreTab = state?.getString("tab")?.let { name -> Tab.entries.firstOrNull { it.name == name } }
        state?.getString("day")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.takeIf { TimelineMath.inHistory(it, journalDay()) }?.let { day = it }
        reviewWeekly = state?.getBoolean("review_weekly", reviewWeekly) ?: reviewWeekly
        categoryFilter = state?.getString("category_filter")?.take(80)
        timelineList = state?.getBoolean("timeline_list", true) ?: true
        buildShell()
        boot()
    }

    override fun onRetainNonConfigurationInstance(): Any {
        // Transfer the confirmed snapshot in memory only; the old Activity must not wipe it.
        val pendingExport = exportBytes; exportBytes = null
        rememberReadingPosition()
        return RetainedEditors(questionDrafts, conversations, reviewWeekly, pendingAsk, pendingBrief, pendingExport, readingPositions.toMap(),
            replayDialog?.recreationState(), appListDraft,
            // Collect now: the new Activity must not hold on to these fields.
            classificationDraft?.let { it.collect(); ClassificationDraft(it.draft, it.baseline) })
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        // Do not let a late day response open a player over a new interaction.
        reopenPeriod = null
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        // Only navigation state; never journal content or credentials.
        out.putString("tab", tab.name); out.putString("day", day.toString()); out.putBoolean("review_weekly", reviewWeekly)
        categoryFilter?.let { out.putString("category_filter", it) }
        out.putBoolean("timeline_list", timelineList)
        ReplayPlayer.saveNavigation(out)
    }

    override fun onStart() {
        super.onStart()
        visible = true
        timelineWatch?.resume()
        uploadUpdates?.start()
        autoUpdateCheck()
    }

    override fun onStop() {
        visible = false
        albumDialog?.dismiss()
        // Every replay pauses and stays, like a video app, whether in a card or in its own window.
        replayDialog?.background(rotating = isChangingConfigurations)
        timelineWatch?.pause()
        uploadUpdates?.stop()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        replayDialog?.foreground()
        // Observe permission restoration before the next normal scan; never query old events here.
        statusExecutor.execute {
            runCatching { synchronized(SyncEngine.lock) {
                // Upgrade path: existing screen-context grants include screenshots by default.
                RecordingSettings(this).applyScreenshotDefault()
                UsageCollector(this@MainActivity).reconcilePermission()
            } }
                .onFailure { runOnUiThread { if (!isDestroyed) notice("無法更新權限狀態，請稍後再同步一次。", Kind.ERROR) } }
        }
        // Returning from Android permission screens: show the new permission state.
        val refresh = refreshOnResume ?: return
        if (busy) return
        val y = scroll.scrollY
        refresh(); scroll.post { scroll.scrollTo(0, y) }
    }

    /** PocketLog's own screen protection is an optional setting, off by default. */
    private fun applyScreenProtection() {
        if (RecordingSettings(this).protectAppScreen) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    // The list's touch listener only observes drags and never consumes them, so clicks are unaffected.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun buildShell() {
        shell = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Palette.CANVAS) }
        header = LinearLayout(this@MainActivity).apply {
            setBackgroundColor(Palette.CANVAS)
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ui.dp(52)
            setPadding(ui.dp(8), ui.dp(2), ui.dp(12), ui.dp(2))
        }
        shell.addView(header, ui.lp())
        timelineDateBar = ui.column().apply {
            setPadding(ui.dp(16), 0, ui.dp(16), 0)
            visibility = View.GONE
        }
        shell.addView(timelineDateBar, ui.lp())
        // A divider appears once content scrolls under the header, so text is never visually cut.
        headerDivider = View(this@MainActivity).apply { setBackgroundColor(Palette.BORDER); visibility = View.INVISIBLE }
        shell.addView(headerDivider, ui.lp(height = 1))
        scroll = ScrollView(this@MainActivity).apply {
            isFillViewport = true
            isNestedScrollingEnabled = true
            clipToPadding = false
            // Keep the focus indication on the individual control, not a tint over the entire page.
            setDefaultFocusHighlightEnabled(false)
        }
        scroll.setOnScrollChangeListener { _, _, y, _, _ ->
            headerDivider.visibility = if (y > 0) View.VISIBLE else View.INVISIBLE
            header.elevation = if (y > 0) ui.dp(3).toFloat() else 0f
            replayScrollGuard?.invoke(y)
        }
        // Observe drags only (never consume them) so an automatic scroll never fights the reader.
        scroll.setOnTouchListener { _, event ->
            if (event.actionMasked == android.view.MotionEvent.ACTION_MOVE) replayScrollGuard?.invoke(null)
            false
        }
        // Generous bottom room so the last row always clears the bottom navigation and gesture bar.
        page = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(96)) }
        scroll.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // Keep a readable column on tablets and landscape; phones keep the 16 dp gutter.
        scroll.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val side = maxOf(ui.dp(16), (right - left - ui.dp(720)) / 2)
            if (page.paddingLeft != side) page.post {
                page.setPadding(side, page.paddingTop, side, page.paddingBottom)
                timelineDateBar.setPadding(side, 0, side, 0)
                appListActions?.let { it.setPadding(side, it.paddingTop, side, it.paddingBottom) }
            }
        }
        shell.addView(scroll, ui.lp(height = 0, weight = 1f))

        statusStrip = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10)); minimumHeight = ui.dp(48)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setOnClickListener { if (!busy) visibility = View.GONE }
        }
        statusSpinner = ProgressBar(this@MainActivity).apply { isIndeterminate = true; indeterminateTintList = ColorStateList.valueOf(Palette.ACCENT_DARK); visibility = View.GONE }
        statusStrip.addView(statusSpinner, LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)).apply { marginEnd = ui.dp(12) })
        statusText = ui.text(statusStrip, "", 14f).apply { layoutParams = ui.lp(0, weight = 1f) }
        shell.addView(statusStrip, ui.lp().apply { setMargins(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(8)) })

        navBar = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Palette.PAPER) }
        navBar.addView(View(this@MainActivity).apply { setBackgroundColor(Palette.BORDER) }, ui.lp(height = 1))
        navRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(ui.dp(4), 0, ui.dp(4), 0) }
        navBar.addView(navRow, ui.lp())
        shell.addView(navBar, ui.lp())

        // targetSdk 36 is edge-to-edge: pad for status/navigation bars, cutouts and the keyboard.
        shell.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            barsBottom = bars.bottom; imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
            view.setPadding(bars.left, bars.top, bars.right, 0)
            applyBottomInsets()
            WindowInsets.CONSUMED
        }
        setContentView(shell)
    }

    private fun applyBottomInsets() {
        val keyboard = imeBottom > barsBottom
        val showNav = navWanted && !keyboard && !inlineZoomed
        navBar.visibility = if (showNav) View.VISIBLE else View.GONE
        navBar.setPadding(0, 0, 0, barsBottom)
        shell.setPadding(shell.paddingLeft, shell.paddingTop, shell.paddingRight, when { keyboard -> imeBottom; showNav -> 0; else -> barsBottom })
    }

    private fun renderNav() {
        navRow.removeAllViews()
        Tab.entries.forEach { item ->
            val on = item == tab
            val cell = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; minimumHeight = ui.dp(64)
                setPadding(ui.dp(6), ui.dp(8), ui.dp(6), ui.dp(8)); isClickable = true; isFocusable = true; background = ui.ripple(null, 16f)
                isSelected = on; contentDescription = item.label + if (on) "，目前頁面" else ""
                setOnClickListener { if (!busy) { timelineBack = null; go(item) } else notice("請等目前的操作完成", Kind.WARN) }
            }
            val pill = FrameLayout(this@MainActivity).apply { if (on) background = ui.shape(Palette.ACCENT_SOFT, 16f); setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(4)) }
            pill.addView(ui.icon(item.icon, if (on) Palette.ACCENT_DARK else Palette.MUTED).apply { layoutParams = FrameLayout.LayoutParams(ui.dp(24), ui.dp(24)) })
            cell.addView(pill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            cell.addView(ui.text(null, item.label, 12f, if (on) Palette.ACCENT_DARK else Palette.MUTED, bold = on).apply {
                gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ui.dp(4) })
            navRow.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    /**
     * Starts a new page. Bumping [generation] discards results of loads started by the previous page.
     * Root tabs return to the timeline on Back; sub-pages pass their own [back].
     */
    private val readingPositions = linkedMapOf<String, Int>()
    /** First visible card per reading position, so a re-render keeps that card where it was on screen. */
    private val readingAnchors = mutableMapOf<String, Pair<String, Int>>()
    private var readingKey: String? = null
    private var readingReady = false
    private var pendingCardFocus: String? = null
    private var pendingCardWindowY: Int? = null
    private var pendingCardAccessibilityFocus = false
    private var detailHadAccessibilityFocus = false
    /** Set by [home]; redraws the timeline's single status banner from [loaded]. */
    private var timelineBanner: (() -> Unit)? = null
    /** The capture status line (目前：…), placed inside the day summary or the empty-day card. */
    private var captureStatus: LinearLayout? = null
    /** Quiet entrance to 同步診斷. Shown only while [uploadPanel] has nothing to report. */
    private var syncEntry: Button? = null
    /** Renames the jump control when the category breakdown opens or closes above the cards. */
    private var refreshJump: (() -> Unit)? = null
    /** Back from a timeline opened by a search result or a week row returns there. */
    private var timelineBack: (() -> Unit)? = null
        set(value) {
            field = value
            searchHitId = null
        }
    // Unlike one-shot focus restoration, the visit survives local and server redraws.
    private var searchHitId: String? = null

    private fun rememberReadingPosition() {
        if (readingReady) readingKey?.let { key ->
            readingPositions.remove(key)
            readingPositions[key] = scroll.scrollY
            visibleCardAnchor()?.let { readingAnchors[key] = it } ?: readingAnchors.remove(key)
            if (readingPositions.size > 40) readingPositions.remove(readingPositions.keys.first())
            readingAnchors.keys.retainAll(readingPositions.keys)
        }
    }

    /** Tag and offset from the viewport top of the first card (tag `card:…`) still visible on screen. */
    private fun visibleCardAnchor(root: View = page): Pair<String, Int>? {
        val top = scroll.scrollY
        if (top <= 0) return null
        val bounds = android.graphics.Rect()
        var best: Pair<String, Int>? = null
        var bestTop = Int.MAX_VALUE
        fun walk(view: View) {
            if (!view.isShown) return
            val tag = view.tag as? String
            if (tag != null && tag.startsWith("card:")) {
                view.getDrawingRect(bounds)
                scroll.offsetDescendantRectToMyCoords(view, bounds)
                if (bounds.bottom > top && bounds.top < bestTop) { bestTop = bounds.top; best = tag to (bounds.top - top) }
                return
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        walk(root)
        return best
    }

    /** Scrolls so the anchored card is back at its old on-screen offset; false when it is gone. */
    private fun scrollToAnchor(anchor: Pair<String, Int>?): Boolean {
        val (tag, offset) = anchor ?: return false
        val view = page.findViewWithTag<View>(tag)?.takeIf { it.isShown } ?: return false
        val bounds = android.graphics.Rect()
        view.getDrawingRect(bounds)
        scroll.offsetDescendantRectToMyCoords(view, bounds)
        scroll.scrollTo(0, (bounds.top - offset).coerceAtLeast(0))
        return true
    }

    private fun restoreReadingPosition() {
        if (readingReady) return
        val token = generation
        val key = readingKey ?: return
        val position = readingPositions[key]
        val anchor = readingAnchors[key]
        scroll.post {
            if (token == generation && key == readingKey) {
                // Banners or cards above may have changed height since: keep the first visible card in place.
                if (position != null && !scrollToAnchor(anchor)) scroll.scrollTo(0, position)
                pendingCardFocus?.let { id ->
                    page.findViewWithTag<View>("card:$id")?.let { card ->
                        card.requestFocusFromTouch()
                        if (pendingCardAccessibilityFocus) card.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
                        pendingCardWindowY?.let { oldY ->
                            val location = IntArray(2); card.getLocationOnScreen(location)
                            scroll.scrollBy(0, location[1] - oldY)
                        }
                    }
                    pendingCardFocus = null
                    pendingCardWindowY = null
                }
                readingReady = true
            }
        }
    }

    private fun screen(title: String, subtitle: String? = null, tab: Tab? = null, back: (() -> Unit)? = null, nav: Boolean = true, logo: Boolean = false,
                       action: Triple<Int, String, () -> Unit>? = null, refresh: (() -> Unit)? = null, positionKey: String? = null): LinearLayout {
        classificationDraft = null
        rememberReadingPosition()
        // Without touch mode, removing a focused field moves focus to a button in the same pass. Android
        // then keeps the keyboard open, and its inset, over a page that has nothing to type in.
        (currentFocus as? EditText)?.let {
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0)
        }
        readingKey = positionKey
        readingReady = false
        legacyIndex = LocalReplay.LegacyIndex()
        // A restored period can only belong to the first timeline after boot.
        if (restoreTab != Tab.TIMELINE) reopenPeriod = null
        generation++
        appListActions?.let(shell::removeView); appListActions = null
        partPicker?.dismiss(); partPicker = null
        afterReplay = null
        timelineBanner = null; captureStatus = null; syncEntry = null; refreshJump = null
        uploadUpdates?.stop(); uploadUpdates = null
        timelineWatch?.close(); timelineWatch = null
        if (tab != null) this.tab = tab
        refreshOnResume = refresh
        inlineZoomed = false
        returningToEmptyDay = false
        header.visibility = View.VISIBLE
        header.removeAllViews()
        timelineDateBar.removeAllViews(); timelineDateBar.visibility = View.GONE
        when {
            back != null -> header.addView(iconButton(R.drawable.ic_back, "返回") { handleBack() })
            logo -> header.addView(ui.logo(36).apply { (layoutParams as LinearLayout.LayoutParams).setMargins(ui.dp(8), 0, ui.dp(12), 0) })
            else -> header.addView(View(this@MainActivity), LinearLayout.LayoutParams(ui.dp(8), 1))
        }
        val titles = ui.column(header).apply {
            // The back button's focus circle must not touch the title.
            layoutParams = ui.lp(0, weight = 1f).apply { if (back != null) marginStart = ui.dp(8) }
        }
        ui.text(titles, title, if (resources.configuration.fontScale > 2f) 18f else 22f, bold = true).apply { tag = "screen-title"; isAccessibilityHeading = true; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        headerSubtitle = ui.text(titles, subtitle ?: "", 14f, Palette.INK, bold = true).apply { visibility = if (subtitle != null) View.VISIBLE else View.GONE }
        if (action != null) header.addView(iconButton(action.first, action.second, action.third))
        page.setPadding(page.paddingLeft, ui.dp(8), page.paddingRight, page.paddingBottom)
        page.removeAllViews(); scroll.scrollTo(0, 0); headerDivider.visibility = View.INVISIBLE
        if (!busy) statusStrip.visibility = View.GONE
        navWanted = nav; applyBottomInsets(); if (nav) renderNav()
        setBack(back ?: if (nav && this.tab != Tab.TIMELINE) ({ go(Tab.TIMELINE) }) else null)
        return page
    }

    private fun go(target: Tab) = when (target) { Tab.TIMELINE -> home(); Tab.REVIEW -> review(); Tab.SETTINGS -> settings() }

    private fun iconButton(res: Int, label: String, onClick: () -> Unit) = ImageButton(this@MainActivity).apply {
        setImageResource(res); imageTintList = ColorStateList.valueOf(Palette.INK); background = ui.ripple(null, 24f)
        contentDescription = label; scaleType = ImageView.ScaleType.CENTER
        layoutParams = LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)); setOnClickListener { if (!busy) onClick() }
    }

    private fun setBack(action: (() -> Unit)?) {
        back = action
        updateBackHandler()
    }
    private fun updateBackHandler() {
        val handlesBack = back != null || inlineReplay != null
        if (handlesBack && !backRegistered) { onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback); backRegistered = true }
        else if (!handlesBack && backRegistered) { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback); backRegistered = false }
    }
    private fun handleBack() {
        when {
            busy -> notice("請等目前的操作完成", Kind.WARN)
            inlineReplay != null -> inlineReplay?.dismiss()
            else -> back?.invoke()
        }
    }
    // The manifest opts Android 14/15 into OnBackInvokedCallback too, so gesture and
    // button Back both reach backCallback; with none registered the system default applies.

    // ---------------------------------------------------------------- status, loading and actions

    private val hideStatus = Runnable { if (!busy) statusStrip.visibility = View.GONE }

    private fun notice(message: String, kind: Kind = Kind.SUCCESS) {
        statusVersion++
        handler.removeCallbacks(hideStatus)
        statusSpinner.visibility = View.GONE
        val (fill, ink) = when (kind) {
            Kind.SUCCESS, Kind.INFO -> Palette.ACCENT_SOFT to Palette.ACCENT_DARK
            Kind.WARN -> Palette.WARN_SOFT to Palette.WARN_INK
            Kind.ERROR -> Palette.DANGER_SOFT to Palette.DANGER
        }
        statusStrip.background = ui.shape(fill, 14f); statusText.setTextColor(ink); statusText.text = message
        statusStrip.contentDescription = if (kind == Kind.ERROR) "錯誤：$message" else message
        statusStrip.visibility = View.VISIBLE
        if (kind == Kind.SUCCESS || kind == Kind.INFO) handler.postDelayed(hideStatus, 6_000)
    }

    private fun showBusy(message: String) {
        handler.removeCallbacks(hideStatus)
        statusSpinner.visibility = View.VISIBLE
        statusStrip.background = ui.shape(Palette.PAPER, 14f, Palette.BORDER); statusText.setTextColor(Palette.INK); statusText.text = message
        statusStrip.contentDescription = message; statusStrip.visibility = View.VISIBLE
        navRow.alpha = .55f
    }

    /** User-facing failure text. Never includes response bodies, tokens or journal content. */
    private fun describe(error: Throwable): String = when (error) {
        is ApiProtocolFailure -> error.reason.message
        is ApiFailure -> when (error.status) {
            401 -> "伺服器不接受這把金鑰：可能打錯、過期或已撤銷。請到「設定 → 連線」更換。"
            403 -> "這把金鑰沒有這個權限。手機請使用「日誌（手機 app）」金鑰。"
            404 -> "伺服器沒有這項功能，請更新 PocketLog 伺服器。"
            409 -> "資料剛在其他裝置改過，請重新整理後再試。"
            413 -> "內容太大，伺服器不接受。"
            423 -> "伺服器已暫停記錄。"
            429 -> "太頻繁或已達用量上限，請稍後再試。"
            in 500..599 -> "伺服器暫時無法處理（HTTP ${error.status}），請稍後再試。"
            else -> "伺服器拒絕這個請求（HTTP ${error.status}）。"
        }
        is UnknownHostException -> "找不到伺服器。請檢查網址，並確認手機已連上網路；使用 VPN／私人網路時請確認已連線。"
        is SSLException -> "無法驗證伺服器的 HTTPS 憑證。PocketLog 只接受系統信任的憑證。"
        is SocketTimeoutException -> "連線逾時，伺服器可能離線或網路太慢。"
        is ConnectException -> "連不上伺服器。請確認服務正在執行、連接埠正確。"
        is IOException -> "網路連線失敗，資料仍加密保存在手機。"
        is org.json.JSONException -> "伺服器回應缺少這項功能需要的資料，請更新 PocketLog 伺服器。"
        else -> "無法完成，請檢查網路與伺服器。"
    }

    /** Reads for the current page. Stale results are dropped; failures become an inline retry state. */
    private fun <T> load(slot: LinearLayout, message: String, work: () -> T, render: (T) -> Unit) {
        val token = generation
        slot.removeAllViews(); ui.spinnerRow(slot, message)
        executor.execute {
            if (token != generation) return@execute
            val result = runCatching(work)
            runOnUiThread {
                if (token != generation || isDestroyed || isFinishing) return@runOnUiThread
                slot.removeAllViews()
                result.mapCatching { render(it); if (token == generation) restoreReadingPosition() }.onFailure { error ->
                    slot.removeAllViews()
                    ui.empty(slot, "無法載入", describe(error), "重試") { load(slot, message, work, render) }
                }
            }
        }
    }

    /** One mutation at a time; navigation waits so completion handlers always apply to their own page. */
    private fun <T> task(message: String = "處理中…", work: () -> T, failed: ((Throwable) -> Unit)? = null, discard: ((T) -> Unit)? = null, done: (T) -> Unit) {
        if (busy) { notice("上一個操作還在處理中", Kind.WARN); return }
        busy = true; showBusy(message)
        executor.execute {
            val result = runCatching(work)
            runOnUiThread {
                busy = false; navRow.alpha = 1f; statusSpinner.visibility = View.GONE
                if (isDestroyed || isFinishing) {
                    result.onSuccess { discard?.invoke(it) }
                    return@runOnUiThread
                }
                val error = result.exceptionOrNull()
                if (error != null) { notice(describe(error), Kind.ERROR); failed?.invoke(error); return@runOnUiThread }
                val before = statusVersion; statusStrip.visibility = View.GONE
                val thrown = runCatching { @Suppress("UNCHECKED_CAST") done(result.getOrNull() as T) }.exceptionOrNull()
                if (thrown != null) notice(describe(thrown), Kind.ERROR) else if (statusVersion == before) notice("已完成")
            }
        }
    }

    private fun dialog() = AlertDialog.Builder(this)
    /** Dialog windows do not inherit the Activity's flags; apply the optional protection before showing. */
    private fun protect(dialog: AlertDialog) { if (RecordingSettings(this).protectAppScreen) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    private fun AlertDialog.Builder.showSecure(): AlertDialog = create().also { protect(it); it.show() }
    /** Confirmation whose cancel path also runs [cancel], so a switch that asked can snap back. */
    private fun confirm(title: String, message: String, positive: String, cancel: () -> Unit = {}, ok: () -> Unit) {
        dialog().setTitle(title).setMessage(message).setNegativeButton("取消") { _, _ -> cancel() }.setOnCancelListener { cancel() }
            .setPositiveButton(positive) { _, _ -> ok() }.showSecure()
    }
    /** Same contract for grouped content. The bar stays visible, so it is clear that there is more to read. */
    private fun confirm(title: String, content: View, positive: String, cancel: () -> Unit = {}, ok: () -> Unit) {
        val scrolling = ScrollView(this).apply {
            isScrollbarFadingEnabled = false
            // Opening with a keyboard must start at the top, not at the first button further down.
            descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            // The platform highlight greys out everything behind the text. Outline the scrolling area instead.
            defaultFocusHighlightEnabled = false
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), ui.shape(Color.TRANSPARENT, 4f, Palette.ACCENT, 2f))
            }
            addView(content)
        }
        dialog().setTitle(title).setView(scrolling).setNegativeButton("取消") { _, _ -> cancel() }.setOnCancelListener { cancel() }
            .setPositiveButton(positive) { _, _ -> ok() }.showSecure().apply {
                // Give both choices the same target and visual weight for an informed decision.
                for (id in listOf(AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_POSITIVE)) {
                    getButton(id).apply {
                        background = ui.ripple(ui.shape(Palette.ACCENT_SOFT, 24f), 24f)
                        setTextColor(Palette.ACCENT_DARK)
                        minimumHeight = ui.dp(48)
                        setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(8))
                        // Filled buttons need a gap, so a tap meant for one cannot land on the other.
                        if (id == AlertDialog.BUTTON_POSITIVE) (layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                            it.marginStart = ui.dp(12)
                            layoutParams = it
                        }
                    }
                }
            }
    }

    // ---------------------------------------------------------------- shared formatting

    private fun api() = PocketLogApi(requireNotNull(credentials))
    private fun journalDay() = TimelineMath.journalDay()
    private fun range(first: LocalDate, days: Long = 1) = TimelineMath.window(first, days, zone, System.currentTimeMillis())
    private fun dayPath(selected: LocalDate = day) = range(selected).let { "/v1/timeline?from_ms=${it.first}&to_ms=${it.second}" }
    private fun dateTitle(d: LocalDate): String = TimelineMath.dayLabel(d)
    private fun md(d: LocalDate): String = TimelineMath.dayLabel(d)
    private fun compactDay(d: LocalDate): String =
        "${d.monthValue}/${d.dayOfMonth}  ${TimelineMath.weekdayShort(d)}"
    private fun visibleTime(value: String): String = if (resources.configuration.fontScale <= 1.3f) value
        else value.split(" · ").joinToString(" · ") { TimelineReading.unbreakable(it) }
    private fun relative(d: LocalDate): String = when (val diff = ChronoUnit.DAYS.between(d, journalDay())) { 0L -> "今天"; 1L -> "昨天"; else -> "$diff 天前" }
    private fun clock(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
    private fun stamp(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
    private fun host(): String = credentials?.endpoint?.removePrefix("https://")?.removePrefix("http://") ?: "未連線"
    private fun style(id: String): JSONObject? = workspace?.optJSONArray("categories")?.let { s -> (0 until s.length()).map { s.getJSONObject(it) }.firstOrNull { it.optString("id") == id } }
    private fun label(id: String): String = style(id)?.optString("name")?.takeIf { it.isNotBlank() } ?: categoryLabels.getOrElse(baseCategories.indexOf(id)) { id }
    private fun colorFor(id: String): Int = style(id)?.let { Palette.parse(it.optString("color")) } ?: Palette.parse(defaultColors.getOrNull(baseCategories.indexOf(id)))
    /** Only exceptions are shown on cards; the normal `AI 整理` is not. */
    private fun sourceException(card: JSONObject): String? = when {
        card.optBoolean("pending_edit") -> "你改過"
        else -> when (card.optString("source")) { "user" -> "你改過"; "ai" -> null; "local_excerpt" -> "畫面文字"; else -> null }
    }
    /** `待同步` is a warning chip so an unsynced edit is never mistaken for a saved one. */
    private fun badgeKind(text: String) = when (text) { "AI 整理中" -> Ui.Badge.ACCENT; "受保護畫面", "待同步" -> Ui.Badge.AMBER; else -> Ui.Badge.NEUTRAL }
    /** True when a card began on the previous journal day and is shown from this day's 04:00. */
    private fun continued(card: JSONObject): Boolean {
        val start = card.getLong("start_ms")
        return card.optLong("stored_start_ms", start) < start && range(TimelineSearch.resultDate(start, zone)).first == start
    }
    /**
     * Exception badges only (round 6): 接續前一天, then at most one capture/source exception (while AI is
     * still working only `AI 整理中`), then 待同步 whenever an edit has not reached the server yet.
     */
    private fun badges(card: JSONObject): List<String> = listOfNotNull(
        "接續前一天".takeIf { continued(card) },
        when {
            card.optBoolean("pending_context") -> "AI 整理中"
            CardCapture.gaps(card).isNotEmpty() -> "中間無擷取"
            card.optBoolean("protected_screen") -> "受保護畫面"
            else -> sourceException(card)
        },
        "待同步".takeIf { card.optBoolean("pending_edit") },
    )
    private fun cardSummary(card: JSONObject): String =
        card.optString("summary").takeUnless { card.optString("source") == "app_only" }.orEmpty()
    /** `01:26–01:40 · 14 分`, or `01:26 · 不到 1 分` for a zero-length range. */
    private fun cardTime(card: JSONObject, withContinuation: Boolean = true): String {
        val start = card.getLong("start_ms")
        val end = card.getLong("end_ms")
        if (CardCapture.gaps(card).isEmpty()) return (if (withContinuation && continued(card)) "接續前一天 · " else "") + TimelineMath.rangeLabel(clock(start), clock(end), end - start)
        val recorded = CardCapture.intervals(card).sumOf { it.end - it.start }
        return "${clock(start)}–${clock(end)} · 已擷取 ${CardCapture.duration(recorded)}"
    }
    private fun sourceClock(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone)
        .format(DateTimeFormatter.ofPattern("HH:mm:ss"))
    private fun lastSyncText(ms: Long): String = when {
        ms <= 0 -> "尚無成功上傳的紀錄"
        Instant.ofEpochMilli(ms).atZone(zone).toLocalDate() == LocalDate.now(zone) -> "上次成功上傳 ${clock(ms)}"
        else -> "上次成功上傳 ${Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().let { "${it.monthValue}月${it.dayOfMonth}日" }} ${clock(ms)}"
    }
    private fun cardsOf(data: JSONObject?): List<JSONObject> = data?.optJSONArray("cards")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
    private fun cardTitle(card: JSONObject): String = appNames.title(card).ifBlank { appNames.name(card.optString("app")) }.ifBlank { "活動" }
    private fun readJournal(path: String): JSONObject {
        check(Looper.myLooper() != Looper.getMainLooper())
        val scope = TimelineCacheScope.forPath(path)
        val from = scope.from.takeIf { path.startsWith("/v1/timeline?") }
        val to = scope.to.takeIf { path.startsWith("/v1/timeline?") }
        val local = if (from != null && to != null) LocalTimeline(PrivateFiles(this), legacyIndex) else null
        val overview = path.startsWith("/v1/overview?") && scope.from != null
        var unavailable: Exception? = null
        val remote = if (credentials == null && local != null) null else try {
            SyncEngine.readTimeline(this, path)
        } catch (failure: Exception) {
            if ((local == null && !overview) || (failure is ApiFailure && RetryPolicy.permanent(failure.status))) throw failure
            unavailable = failure
            null
        }
        val data = if (local != null) {
            local.render(requireNotNull(from), requireNotNull(to), remote, offline = remote?.optBoolean("offline") != false,
                preview = usagePreview(to), destination = credentials?.let(JournalQueue::destination)).also { if (remote == null && unavailable != null) it.put("server_unreachable", true) }
        } else if (overview) {
            val periodFrom = requireNotNull(scope.from)
            val periodTo = requireNotNull(scope.to)
            if (remote == null) {
                val saved = SyncEngine.cachedCards(this, periodFrom, periodTo)
                if (saved.optInt("saved_days") == 0 && cardsOf(saved).isEmpty()) throw requireNotNull(unavailable)
                SavedOverview.render(null, saved, periodFrom, periodTo)
            } else if (remote.optBoolean("cached_edits") || pendingCardEdits()) {
                // Saved copies only recompute totals around edits; a failure there keeps the server's totals.
                runCatching { SavedOverview.render(remote, SyncEngine.cachedCards(this, periodFrom, periodTo), periodFrom, periodTo) }
                    .getOrDefault(remote)
            } else remote
        } else requireNotNull(remote)
        val apps = data.optJSONArray("apps")
        val packages = cardsOf(data).asSequence().map { it.optString("app") } +
            (0 until (apps?.length() ?: 0)).asSequence().map { apps!!.getJSONObject(it).optString("app") }
        prepareApps(packages)
        return data
    }

    /** Card edits still in the local queue; reads the queue without holding the timeline lock. */
    private fun pendingCardEdits(): Boolean = credentials?.let { connection ->
        runCatching { JournalQueue(this).pendingJournalEdits(connection).any { it.data.optString("path") == "/v1/cards" } }.getOrDefault(true)
    } ?: false

    private fun usagePreview(to: Long): List<Session> =
        if (to >= System.currentTimeMillis() - 60_000) UsageCollector(this).preview() else emptyList()

    private fun prepareApps(packages: Sequence<String>) {
        check(Looper.myLooper() != Looper.getMainLooper())
        appNames.prepare(packages) { app ->
            val info = packageManager.getApplicationInfo(app, android.content.pm.PackageManager.ApplicationInfoFlags.of(0))
            if (appIcons.get(app) == null) runCatching {
                val size = ui.dp(28)
                val icon = packageManager.getApplicationIcon(info)
                val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                icon.setBounds(0, 0, size, size)
                icon.draw(Canvas(bitmap))
                appIcons.put(app, bitmap)
            }
            packageManager.getApplicationLabel(info).toString()
        }
    }

    private fun appColor(app: String, category: String): Int {
        if (app.isBlank()) return colorFor(category)
        val hash = app.hashCode().toUInt() * 0x9e3779b9u
        return Color.HSVToColor(floatArrayOf((hash shr 16).toFloat() * (360f / 65536f), .53f, .70f))
    }

    private fun appTitle(parent: LinearLayout, app: String, title: CharSequence, category: String, size: Float, bold: Boolean, titleLines: Int = 2) {
        val row = ui.horizontal(parent, 8).apply {
            if (parent.orientation == LinearLayout.HORIZONTAL) layoutParams = ui.lp(0, weight = 1f)
        }
        if (app.isNotBlank()) {
            val bitmap = appIcons.get(app)
            val icon = if (bitmap != null) ImageView(this).apply { setImageBitmap(bitmap) } else TextView(this).apply {
                val name = appNames.name(app)
                text = name.substring(0, name.offsetByCodePoints(0, 1))
                textSize = 13f
                includeFontPadding = false
                gravity = Gravity.CENTER
                setTextColor(Palette.INK)
                background = ui.shape(Palette.tint(appColor(app, category), .20f), 7f)
            }
            icon.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            val edge = if (icon is TextView) maxOf(ui.dp(24), icon.lineHeight + ui.dp(6)) else ui.dp(24)
            row.addView(icon, LinearLayout.LayoutParams(edge, edge))
        }
        ui.text(row, title, size, bold = bold).apply {
            maxLines = titleLines
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = ui.lp(0, weight = 1f)
        }
    }

    private fun intervals(list: List<JSONObject>) = list.flatMap(CardCapture::intervals)
    private fun categoryIntervals(list: List<JSONObject>) = CardCapture.categoryIntervals(list)
    private fun totals(list: List<JSONObject>): List<Pair<String, Long>> =
        categoryIntervals(list).groupBy { it.category }
            .map { (id, rows) -> id to rows.sumOf { it.end - it.start } }.sortedByDescending { it.second }
    private fun watcher(after: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = after(s?.toString().orEmpty())
    }
    private fun version(): String = BuildConfig.VERSION_NAME.removeSuffix("-sandbox")
    private fun wrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun step(parent: ViewGroup, number: String, title: String, detail: String) {
        val row = ui.horizontal(parent, 12).apply { gravity = Gravity.TOP; setPadding(0, ui.dp(6), 0, ui.dp(6)); isScreenReaderFocusable = true; contentDescription = "$number. $title。$detail" }
        row.addView(TextView(this@MainActivity).apply {
            text = number; gravity = Gravity.CENTER; textSize = 14f; setTextColor(Palette.ACCENT_DARK); typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = ui.shape(Palette.ACCENT_SOFT, 14f); minWidth = ui.dp(28); minHeight = ui.dp(28); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, wrap())
        val column = ui.column(row).apply { layoutParams = ui.lp(0, weight = 1f) }
        ui.text(column, title, 16f, bold = true).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        ui.meta(column, detail, top = 2).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Adds [content] collapsed behind a toggle that keeps focus. Returns an action that opens it. */
    private fun expandable(parent: ViewGroup, label: String, content: View, spoken: String = label): () -> Unit {
        val toggle = ui.button(parent, label, Tone.TEXT) {}
        parent.addView(content, ui.lp())
        fun show(open: Boolean) {
            content.visibility = if (open) View.VISIBLE else View.GONE
            toggle.text = if (open) "$label ▴" else "$label ▾"
            toggle.contentDescription = spoken
            toggle.stateDescription = if (open) "已展開" else "已收合"
        }
        toggle.setOnClickListener { show(content.visibility != View.VISIBLE) }
        show(false)
        return { show(true) }
    }

    /** Callout card with a recovery action, for permission/paused/offline states. */
    private fun callout(parent: ViewGroup, message: String, kind: Kind, action: String?, onAction: (() -> Unit)?) {
        val (fill, ink) = when (kind) { Kind.WARN -> Palette.WARN_SOFT to Palette.WARN_INK; Kind.ERROR -> Palette.DANGER_SOFT to Palette.DANGER; else -> Palette.ACCENT_SOFT to Palette.ACCENT_DARK }
        val box = ui.column(parent).apply { background = ui.shape(fill, 14f); setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(6)); (layoutParams as LinearLayout.LayoutParams).bottomMargin = ui.dp(12) }
        ui.text(box, message, 14f, ink)
        if (action != null && onAction != null) ui.button(box, action, Tone.TEXT) { onAction() }.apply {
            layoutParams = wrap(); setPadding(0, ui.dp(8), ui.dp(8), ui.dp(8))
        }
    }

    private fun bar(fraction: Float, color: Int): View = object : View(this) {
        private val track = ui.shape(Palette.HAIRLINE, 4f)
        private val fill = ui.shape(color, 4f)
        override fun onDraw(canvas: android.graphics.Canvas) {
            track.setBounds(0, 0, width, height); track.draw(canvas)
            val end = (width * fraction.coerceIn(0f, 1f)).toInt()
            if (end <= 0) return
            val right = end.coerceAtLeast(height)
            fill.setBounds(0, 0, right, height); fill.draw(canvas)
        }
    }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** A destructive or account-changing row: warning colour, chevron, always behind a confirmation. */
    private fun dangerRow(parent: ViewGroup, title: String, detail: String?, onClick: () -> Unit) =
        ui.row(parent, title, detail) { onClick() }.also { row -> ((row.getChildAt(0) as LinearLayout).getChildAt(0) as TextView).setTextColor(Palette.DANGER) }

    /** Low-emphasis text action (e.g. delete); the caller confirms. */
    private fun quietAction(parent: ViewGroup, label: String, color: Int = Palette.MUTED, bold: Boolean = false, onClick: () -> Unit): Button =
        ui.button(parent, label, Tone.TEXT) { onClick() }.apply {
            setTextColor(color); textSize = 14f; layoutParams = wrap(); setPadding(ui.dp(4), ui.dp(8), ui.dp(12), ui.dp(8))
            typeface = if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        }

    /** Bottom sheet with a drag handle; drag down or tap outside to close. A tap on the handle calls performClick. */
    @SuppressLint("ClickableViewAccessibility")
    private fun sheet(content: View, activityLabel: String? = null): android.app.Dialog {
        val dialog = android.app.Dialog(this)
        val maxHeight = (resources.displayMetrics.heightPixels * if (resources.configuration.fontScale > 1.3f) .94f else .85f).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Palette.PAPER); val r = ui.dp(24).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(0, 0, 0, ui.dp(16))
        }
        val handleArea = FrameLayout(this).apply {
            minimumHeight = ui.dp(48); isClickable = true; isFocusable = true; contentDescription = "關閉"
            setOnClickListener { dialog.dismiss() }
        }
        handleArea.addView(iconButton(R.drawable.ic_close, "關閉") { dialog.dismiss() }, FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = ui.dp(8) })
        val compactDetail = activityLabel != null && resources.configuration.fontScale > 2f
        val contextLabel = activityLabel?.let {
            ui.text(null, if (compactDetail) it.substringBefore(" · ") else it, 13f, Palette.ACCENT_DARK, bold = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                visibility = if (compactDetail) View.VISIBLE else View.INVISIBLE
                contentDescription = it
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                handleArea.addView(this, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL).apply {
                    marginStart = ui.dp(16); marginEnd = ui.dp(60)
                })
            }
        }
        var downY = 0f
        handleArea.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { downY = event.rawY; true }
                android.view.MotionEvent.ACTION_MOVE -> { root.translationY = (event.rawY - downY).coerceAtLeast(0f); true }
                android.view.MotionEvent.ACTION_UP -> {
                    val moved = event.rawY - downY
                    if (moved > ui.dp(96) || kotlin.math.abs(moved) < ui.dp(8)) { if (kotlin.math.abs(moved) < ui.dp(8)) view.performClick() else dialog.dismiss() }
                    else root.animate().translationY(0f).setDuration(150).start()
                    true
                }
                else -> { root.animate().translationY(0f).setDuration(150).start(); false }
            }
        }
        root.addView(handleArea, ui.lp())
        val scroller = object : ScrollView(this) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                val limit = maxHeight - ui.dp(64)
                val available = if (MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED) limit
                    else minOf(limit, MeasureSpec.getSize(heightSpec))
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(available.coerceAtLeast(0), MeasureSpec.AT_MOST))
            }
        }
        scroller.addView(content)
        if (contextLabel != null) {
            contextLabel.minimumHeight = ui.dp(48)
            contextLabel.gravity = Gravity.CENTER_VERTICAL
            contextLabel.isFocusable = true
            contextLabel.setOnClickListener {
                scroller.scrollTo(0, 0)
                content.findViewWithTag<View>("activity-title")?.requestFocusFromTouch()
            }
            contextLabel.tooltipText = "回到完整標題"
            contextLabel.contentDescription = "$activityLabel，回到完整標題"
            scroller.setOnScrollChangeListener { _, _, y, _, _ ->
                contextLabel.visibility = if (compactDetail || y > ui.dp(48)) View.VISIBLE else View.INVISIBLE
            }
        }
        root.addView(scroller, ui.lp())
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            if (RecordingSettings(this@MainActivity).protectAppScreen) addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        dialog.show()
        return dialog
    }

    private fun chipRow(parent: ViewGroup): LinearLayout {
        val scroller = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(ui.dp(24)) }
        val row = ui.horizontal(null, 6)
        scroller.addView(row); parent.addView(scroller, ui.lp(top = 4, bottom = 4))
        return row
    }

    /** ‹ date › grouped together, plus a compact 今天 when another period is shown. The date opens a picker. */
    private fun dateNav(parent: ViewGroup, step: Long = 1, label: String = dateTitle(day), onChange: (LocalDate) -> Unit) {
        val today = journalDay(); val earliest = today.minusDays(TimelineMath.HISTORY_DAYS)
        fun target(delta: Long) = day.plusDays(delta).coerceIn(earliest, today)
        fun samePeriod(d: LocalDate) = if (step == 7L) TimelineMath.weekStart(d) == TimelineMath.weekStart(day) else d == day
        val row = ui.horizontal(parent, 0).apply { (layoutParams as LinearLayout.LayoutParams).bottomMargin = ui.dp(4) }
        val prev = target(-step); val next = target(step)
        val unit = if (step == 7L) "週" else "天"
        row.addView(iconButton(R.drawable.ic_back, "前一$unit") { onChange(prev) }.apply { if (samePeriod(prev)) { isEnabled = false; alpha = .25f; contentDescription = "前一$unit（已到最早日期）" } })
        val large = resources.configuration.fontScale > 1.3f
        val dateLabel = when {
            !large -> TimelineReading.unbreakable(label)
            step == 7L -> TimelineMath.weekStart(day).let { first ->
                "${first.monthValue}/${first.dayOfMonth} – ${first.plusDays(6).monthValue}/${first.plusDays(6).dayOfMonth}"
            }
            else -> "${day.monthValue}/${day.dayOfMonth}"
        }
        ui.button(row, dateLabel, Tone.TEXT) { chooseDate(it, onChange) }.apply {
            layoutParams = ui.lp(0, weight = 1f)
            setPadding(0, 0, 0, 0)
            setTextColor(Palette.INK)
            textSize = if (large) 14f else 16f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            contentDescription = "$label，選擇日期"
        }
        row.addView(iconButton(R.drawable.ic_chevron, "後一$unit") { onChange(next) }.apply { if (samePeriod(next)) { isEnabled = false; alpha = .25f; contentDescription = "後一$unit（已是最新）" } })
        if (!samePeriod(today)) ui.button(row, if (step == 7L) "本週" else "今天", Tone.TEXT) { onChange(today) }.apply {
            layoutParams = wrap(); setPadding(ui.dp(8), 0, ui.dp(8), 0); textSize = 14f
        }
    }

    private fun chooseDate(origin: View, onChange: (LocalDate) -> Unit) {
        val today = journalDay()
        val earliest = today.minusDays(TimelineMath.HISTORY_DAYS)
        DatePickerDialog(this@MainActivity, { _, y, m, d ->
            val picked = LocalDate.of(y, m + 1, d)
            if (TimelineMath.inHistory(picked, today)) onChange(picked) else notice("只能查看最近 10 年", Kind.WARN)
        }, day.year, day.monthValue - 1, day.dayOfMonth).apply {
            setOnCancelListener {
                origin.post { if (origin.isAttachedToWindow) origin.requestFocusFromTouch() }
            }
            datePicker.minDate = earliest.atStartOfDay(zone).toInstant().toEpochMilli()
            datePicker.maxDate = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        }.show()
    }

    // ---------------------------------------------------------------- first run, connection and onboarding

    private fun boot() {
        val unsaved = classificationDraft
        val body = screen("PocketLog", "私人活動日誌", nav = false, logo = true)
        // Still loading. Another rotation here must find the draft too.
        classificationDraft = unsaved
        val slot = ui.column(body)
        val fresh = lastNonConfigurationInstance == null
        load(slot, "開啟加密的連線資料…", {
            val saved = CredentialStore(this@MainActivity).load()
            if (fresh && RecordingSettings(this@MainActivity).localReplay) runCatching {
                ReplayCheckpoint.read(PrivateFiles(this@MainActivity), System.currentTimeMillis())
                    ?.let(ReplayPlayer::restoreCheckpoint)
            }
            saved
        }) { saved ->
            credentials = saved
            SyncEngine.schedule(this@MainActivity)
            // Rotation or a theme change must not drop an unsaved list.
            appListDraft?.let { draft ->
                appListEditor(exclusionsOnly = draft.allowed == null, manual = draft.beforeConsent) {
                    if (draft.beforeConsent) autoRecordFlow(0) { settings() } else settings()
                }
            } ?: unsaved?.let { categoryRulesEditor(it.draft, it.baseline) } ?: go(restoreTab ?: Tab.TIMELINE)
            restoreTab = null
        }
        // Recovery path if Keystore or the stored connection cannot be read.
        ui.button(body, "打不開？重設這支手機的資料與連線", Tone.TEXT) { confirmReset() }
    }

    private fun confirmReset(title: String = "重設這支手機？", message: String = "金鑰失效或連線資料損毀時使用。會停止記錄、刪除還沒上傳的資料，然後重新連線。伺服器上的記錄不會被刪除。") {
        dialog().setTitle(title).setMessage(message).setNegativeButton("取消", null).setPositiveButton("清除並重新設定") { _, _ ->
            task("清除這支手機的資料…", { SyncEngine.clearLocal(this@MainActivity) { CredentialStore(this@MainActivity).clear(); RecordingSettings(this@MainActivity).clearRejectedCredentials() } }) {
                clearDrafts(); credentials = null; workspace = null; loaded = null; aiAutomatic = null; aiConfigured = null; setup(); notice("已清除這支手機的連線與待上傳資料；伺服器上的記錄仍保留。", Kind.INFO)
            }
        }.showSecure()
    }

    private fun parseConnection(rawUrl: String, rawToken: String): Credentials {
        val url = rawUrl.trim().let { if (it.isNotEmpty() && "://" !in it) "https://$it" else it }
        require(url.isNotEmpty()) { "請填寫伺服器網址。" }
        val endpoint = try { EndpointPolicy.normalize(url) }
        catch (e: URISyntaxException) { throw IllegalArgumentException("網址格式不正確。") }
        catch (e: IllegalArgumentException) { throw IllegalArgumentException("網址：${e.message ?: "格式不正確"}。只填 https://主機:連接埠（VPN／私人網路可用 http://），不含路徑。") }
        val key = rawToken.filterNot(Char::isWhitespace)
        require(key.isNotEmpty()) { "請貼上裝置金鑰。" }
        require(key.length == 64) { "金鑰應該是 64 個字元，目前是 ${key.length} 個。請確認完整複製。" }
        require(EndpointPolicy.validToken(key)) { "金鑰只能包含 0–9 與 a–f。" }
        return Credentials(endpoint, key)
    }

    private fun setup() {
        workspace = null
        val body = screen("連接你的伺服器", null, nav = false, back = { home() })
        ui.card(body).apply {
            ui.heading(this, "從網站取得裝置金鑰")
            ui.body(this, "開啟「設定 → 連線與裝置 → 管理裝置金鑰」，建立「日誌」金鑰。請勿使用網站的 Owner 金鑰。")
            ui.meta(this, "連線後，會依上傳設定傳送仍在期限內的資料。$pendingLimit", top = 6)
        }
        val form = ui.card(body)
        val endpoint = ui.field(form, "伺服器網址", "https://your-server.example", Field.URL)
        val httpWarning = ui.text(form, "這個連線沒有 HTTPS，資料保護依賴你的 VPN／私人網路", 13f, Palette.WARN_INK, top = 4).apply { visibility = View.GONE }
        endpoint.addTextChangedListener(watcher { httpWarning.visibility = if (it.trim().startsWith("http://", ignoreCase = true)) View.VISIBLE else View.GONE })
        val token = ui.field(form, "裝置金鑰", "貼上 64 個字元的金鑰", Field.SECRET)
        val counter = ui.meta(form, "已輸入 0 / 64 字元", top = 4)
        token.addTextChangedListener(watcher { value ->
            val n = value.count { !it.isWhitespace() }
            counter.text = if (n == 64) "長度正確（64 字元）" else "已輸入 $n / 64 字元"
        })
        val error = ui.banner(form, "", Kind.ERROR, 0).apply { visibility = View.GONE; (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(12); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE }
        fun fail(message: String) { error.text = message; error.visibility = View.VISIBLE }
        ui.button(form, "驗證並連線") {
            val candidate = try { parseConnection(endpoint.text.toString(), token.text.toString()) } catch (e: IllegalArgumentException) { fail(e.message ?: "請檢查網址與金鑰。"); return@button }
            error.visibility = View.GONE
            task("正在確認伺服器與金鑰…", {
                synchronized(SyncEngine.lock) {
                    PocketLogApi(candidate).verifyConnection(dayPath())
                    val store = CredentialStore(this@MainActivity)
                    check(store.load() == null)
                    store.save(candidate)
                    RecordingSettings(this@MainActivity).clearRejectedCredentials()
                }
            }, failed = { fail(describe(it)) }) {
                clearDrafts(); credentials = candidate; token.text.clear(); SyncEngine.schedule(this@MainActivity); notice("已連線到 ${host()}"); enterWorkspace()
            }
        }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(12) }
        ui.meta(form, "金鑰加密保存在這支手機，只放在連線標頭，不會出現在網址裡。公開網路上的伺服器一定要用 https。", top = 8)
        val help = ui.column(null)
        ui.button(body, "不知道網址或金鑰在哪裡？", Tone.TEXT) {
            help.visibility = if (help.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            if (help.visibility == View.VISIBLE) help.announceForAccessibility("說明已展開")
        }.apply { contentDescription = "展開或收起：如何取得伺服器網址與裝置金鑰" }
        body.addView(help, ui.lp())
        help.visibility = View.GONE
        ui.card(help).apply {
            step(this, "1", "伺服器網址", "也就是瀏覽器打開 PocketLog 網站的位址，例如 https://journal.example:12446 或 http://100.64.0.1:12446。只填到連接埠，不含路徑。手機也要連得到：在 VPN／私人網路（例如 Tailscale、ZeroTier、Headscale、WireGuard、區網） 裡請先讓手機加入同一個網路。")
            step(this, "2", "裝置金鑰", "在網站「設定 → 連線與裝置 → 管理裝置金鑰」建立一把「日誌（手機 app）」金鑰，複製 64 個字元。金鑰只顯示一次，可以單獨撤銷。")
        }
    }

    private fun enterWorkspace() {
        val body = screen("PocketLog", host(), nav = false, logo = true)
        val slot = ui.column(body)
        load(slot, "讀取設定…", { SyncEngine.readTimeline(this, "/v1/workspace") }) {
            workspace = it
            if (it.optInt("onboarding_version") >= 1) go(restoreTab ?: Tab.TIMELINE).also { restoreTab = null } else onboarding(0)
        }
        ui.button(body, "離線開啟時間軸", Tone.TEXT) { go(restoreTab ?: Tab.TIMELINE) }
        ui.meta(body, pendingLimit)
    }

    /** Three skippable steps: the promise, connect AI, start recording. */
    private fun onboarding(step: Int, exit: (() -> Unit)? = null) {
        val body = screen("開始使用", "${step + 1} / 3", nav = false, back = if (step > 0) ({ onboarding(step - 1, exit) }) else exit)
        val dots = ui.horizontal(body, 6).apply { (layoutParams as LinearLayout.LayoutParams).bottomMargin = ui.dp(16); contentDescription = "第 ${step + 1} 步，共 3 步"; isFocusable = true }
        repeat(3) { i -> dots.addView(View(this@MainActivity).apply { background = ui.shape(if (i <= step) Palette.ACCENT else Palette.BORDER, 3f) }, LinearLayout.LayoutParams(0, ui.dp(6), 1f)) }
        fun later() = if (exit != null) exit() else finishOnboarding { home() }
        when (step) {
            0 -> {
                val intro = ui.card(body).apply {
                    ui.text(this, promise, 20f, bottom = 12).isAccessibilityHeading = true
                    ui.heading(this, "會記下")
                    ui.point(this, "使用時段", "未排除的 app。")
                    ui.point(this, "畫面文字和截圖", "另行授權後，僅限所選 app。")
                    ui.meta(this, "完成介紹不會開始記錄。", top = 8)
                }
                val sections = ui.flow(intro)
                ui.card(body).apply {
                    jumpChip(sections, "不會記下什麼", ui.heading(this, "不會記下"))
                    neverCaptured(this)
                    ui.meta(this, "想避免日誌出現在截圖或最近使用的應用程式預覽中，可到「設定 → 手機資料」開啟防止截圖。", top = 8)
                }
                ui.card(body).apply {
                    jumpChip(sections, "保存多久", ui.heading(this, "保存多久"))
                    ui.point(this, "尚未上傳", pendingLimit)
                    ui.point(this, "手機時間軸", "最多 30 天，不含截圖。")
                    ui.point(this, "伺服器", "長期保存，可從設定刪除。空間不足時先刪最舊的截圖。")
                    ui.point(this, "回放副本", "另外開啟後才會保存，最多 24 小時。")
                }
                footer { ui.actions(this, "稍後再說" to Tone.OUTLINE, "繼續" to Tone.PRIMARY) { if (it == 0) later() else onboarding(1, exit) } }
            }
            1 -> {
                ui.card(body).apply {
                    ui.text(this, "連接你的 AI", 20f, bottom = 8).isAccessibilityHeading = true
                    ui.body(this, "AI 是選用功能。開啟自動整理後，伺服器才會把畫面文字和適用的截圖傳給你選的服務，費用由提供者計算。")
                    if (credentials == null) ui.meta(this, "連接私人伺服器後，可到「設定 → AI」設定。", top = 8)
                    else ui.button(this, "設定 AI", Tone.TONAL) { aiSettings { onboarding(1, exit) } }
                }
                footer { ui.actions(this, "略過介紹" to Tone.OUTLINE, "繼續" to Tone.PRIMARY) { if (it == 0) later() else onboarding(2, exit) } }
            }
            else -> {
                ui.card(body).apply {
                    ui.text(this, "開始自動記錄", 20f, bottom = 8).isAccessibilityHeading = true
                    ui.body(this, "使用時段需要「使用情況存取」。如果還想記錄畫面，再選擇 app、確認範圍並允許「輔助使用」。隨時可在「設定 → 記錄」關閉。")
                }
                footer { ui.actions(this, "稍後再說" to Tone.OUTLINE, "開始" to Tone.PRIMARY) { index ->
                    if (exit != null) { if (index == 0) exit() else autoRecordFlow(0, exit); return@actions }
                    finishOnboarding { if (index == 0) home() else autoRecordFlow(0) { home() } }
                } }
            }
        }
    }

    private fun finishOnboarding(next: () -> Unit) {
        val current = workspace ?: run { next(); return }
        if (current.optInt("onboarding_version") >= 1) { next(); return }
        val updated = JSONObject(current.toString()).put("onboarding_version", 1)
        task("儲存…", { api().request("/v1/workspace", updated, "PUT") }, failed = { next() }) { workspace = it; next() }
    }

    // ---------------------------------------------------------------- 時間軸

    private fun dayReplayScope(selected: LocalDate): JSONObject {
        val end = TimelineMath.dayStart(selected.plusDays(1), zone)
        return JSONObject().put("start_ms", TimelineMath.dayStart(selected, zone))
            .put("end_ms", minOf(end, System.currentTimeMillis())).put("replay_day_end_ms", end)
            .put("screen_derived", true).put("capture_gaps", JSONArray()).put("title", "${dateTitle(selected)} 全天")
    }

    // Rebuild the scope from the new day or its fresh activity list. Never
    // carry a card, credentials, a prepared index or pixels through rotation.
    private fun restoreStandalone(scope: JSONObject): Boolean {
        val state = reopenPeriod?.takeIf { it.standalone } ?: return false
        val from = scope.getLong("start_ms")
        val to = scope.getLong("end_ms")
        if (from >= to || state.key != replayKey(from, to, scope)) return false
        val token = generation
        handler.post {
            if (reopenPeriod !== state || token != generation || !visible || busy || isFinishing ||
                isDestroyed || replayDialog != null || state.key != replayKey(from, to, scope)) return@post
            reopenPeriod = null
            openReplay(replayPlayer(from, to, scope).also { it.reopen(state) })
        }
        return true
    }

    private fun home() {
        loaded = null
        val selected = day
        val returnTo = timelineBack
        val body = screen("時間軸", null, Tab.TIMELINE,
            back = returnTo?.let { target -> { timelineBack = null; target() } },
            action = Triple(R.drawable.ic_sync, "重新整理") {
                SyncEngine.schedule(this@MainActivity)
                home()
            }, positionKey = if (returnTo == null) "timeline:$selected:$timelineList" else "visit:$selected:$timelineList")
        header.addView(iconButton(R.drawable.ic_search, if (credentials != null) "搜尋活動" else "搜尋活動，需要先連線") {
            if (credentials != null) openSearch() else searchNeedsConnection()
        }, header.childCount - 1)
        timelineDateBar.visibility = View.VISIBLE
        dateNav(timelineDateBar) { day = it; home() }
        // The date row already has room around its text. Leave the rest of the first screen to the cards.
        (timelineDateBar.getChildAt(0).layoutParams as LinearLayout.LayoutParams).bottomMargin = 0
        page.setPadding(page.paddingLeft, 0, page.paddingRight, page.paddingBottom)
        if (reopenPeriod?.standalone == true) restoreStandalone(dayReplayScope(selected))
        header.addView(iconButton(R.drawable.ic_more, "回放與相簿") {
            val settings = RecordingSettings(this)
            val offline = if (settings.localReplay) "離線回放 · 已開啟" else "離線回放 · 未開啟"
            dialog().setTitle("回放與相簿").setItems(arrayOf("全天回放", "手機相簿", offline)) { _, which ->
                if (which == 2) {
                    inlineReplay?.pauseForDetails()
                    toggleLocalReplay(settings, cancel = {}) {
                        home()
                    }
                } else if (which == 0) {
                    val sources = ui.column().apply { setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(8)) }
                    val owner = sheet(sources)
                    activityDetail = owner
                    val dispose = screenshotSection(sources, owner, dayReplayScope(selected), "全天回放")
                    owner.setOnDismissListener {
                        dispose()
                        if (activityDetail === owner) activityDetail = null
                    }
                } else {
                    val picker = Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
                        .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                    @Suppress("DEPRECATION")
                    runCatching { startActivityForResult(picker, 21) }.onFailure { notice("無法開啟系統相簿。", Kind.WARN) }
                }
            }.setNegativeButton("取消", null).showSecure()
        })
        val token = generation
        val connection = credentials
        // Component 2: one status slot directly below the date bar.
        val banner = ui.column(body)
        var serverError: String? = null
        var serverLoading = connection != null
        timelineBanner = {
            val data = loaded
            val preview = data?.optBoolean("local_preview") == true
            // "offline" on a loaded day means it came from the saved copy. With the network up
            // that is a server failure, not being offline: say so and offer 重試.
            val savedCopy = connection != null && data != null && data.optBoolean("offline") && !preview
            val down = networkDown()
            val serverDown = savedCopy && !down
            // Connectivity failures while something is shown are a warning, not 無法載入 (that is the
            // error page, when nothing can be shown). Pending edits are shown per card (「待同步」 chip).
            val connectivity = serverError == TimelineReading.SERVER_DOWN || serverError == "目前離線"
            statusBanner(banner, TimelineReading.banner(TimelineReading.unbreakable(if (resources.configuration.fontScale > 1.3f) compactDay(selected) else dateTitle(selected)), TimelineReading.BannerInputs(
                error = serverError?.takeUnless { connectivity },
                serverDown = serverDown || (connectivity && !down),
                offline = (savedCopy && !serverDown) || (connectivity && down),
                partial = data?.optBoolean("truncated") == true,
                loading = serverLoading,
            ))) { home() }
        }
        // Drawn now, placed by renderTimeline inside the day summary (or the empty-day card).
        val status = ui.column(null)
        captureStatus = ui.horizontal(null, 4).apply { addView(status, ui.lp(0, weight = 1f)) }
        uploadPanel(ui.column(body))
        val slot = ui.column(body)
        fun wholeDayFailed(reason: String) {
            loaded = null
            headerSubtitle?.visibility = View.GONE
            serverError = null
            timelineWatch?.close(); timelineWatch = null
            slot.removeAllViews()
            errorPage(slot, selected, reason) { home() }
            attachSyncEntry(slot)
            timelineBanner?.invoke()
        }
        /**
         * Once every pending card edit of this day is acknowledged, read the day once more so the
         * 「待同步」 chips clear. Only the local queue is polled; one bounded read per acknowledgement.
         * Bounded by [TimelineReading.syncedChipsDelay]; resume starts a new chain, ending older ones.
         */
        var chipChain = 0
        fun clearSyncedChips(data: JSONObject, attempt: Int = 0, failures: Int = 0, chain: Int = ++chipChain) {
            if (connection == null || !data.optBoolean("pending_card_edits")) return
            val delay = TimelineReading.syncedChipsDelay(attempt, networkDown(), failures) ?: return
            fun current() = chain == chipChain && token == generation && !isDestroyed && loaded === data
            fun again(failed: Boolean = false) = clearSyncedChips(data, attempt + 1, if (failed) failures + 1 else 0, chain)
            handler.postDelayed({
                if (!current()) return@postDelayed
                // Never rebuild under an open replay, dialog or editor; check again later.
                if (busy || inlineReplay != null || !visible || !hasWindowFocus()) { again(); return@postDelayed }
                uploadStatusExecutor.execute {
                    val waiting = runCatching {
                        JournalQueue(this).pendingJournalEdits(connection).any { it.data.optString("path") == "/v1/cards" }
                    }.getOrDefault(true)
                    if (waiting) { handler.post { if (current()) again() }; return@execute }
                    executor.execute {
                        if (token != generation) return@execute
                        val fresh = runCatching { readJournal(dayPath(selected)) }
                        handler.post {
                            if (!current()) return@post
                            fresh.onSuccess { next ->
                                // Nothing could be read: keep the chips and try again later.
                                if (next.optBoolean("server_unreachable") && cardsOf(next).isEmpty()) { again(failed = true); return@onSuccess }
                                replaceTimeline(slot, next) { startTimelineWatch(slot, next); clearSyncedChips(next) }
                            }.onFailure { again(failed = true) }
                        }
                    }
                }
            }, delay)
        }
        refreshOnResume = {
            statusLine(status)
            val previous = loaded
            // A past day is not re-rendered on resume: restart its bounded check for synced edits.
            if (previous != null && selected != journalDay()) clearSyncedChips(previous)
            if (previous != null && selected == journalDay()) {
                timelinePreviewExecutor.execute {
                    val (from, to) = range(selected)
                    val refreshed = runCatching {
                        val server = JSONObject(previous.toString())
                            .put("cards", JSONArray(cardsOf(previous).filterNot { it.optBoolean("local_record") }))
                        LocalTimeline(PrivateFiles(this), legacyIndex).render(from, to, server, offline = previous.optBoolean("offline"), preview = usagePreview(to),
                            destination = connection?.let(JournalQueue::destination))
                            .also { data -> prepareApps(cardsOf(data).asSequence().map { it.getString("app") }) }
                    }
                    handler.post {
                        if (token != generation || isDestroyed || loaded !== previous) return@post
                        refreshed.onSuccess { data ->
                            replaceTimeline(slot, data) {
                                if (!data.optBoolean("local_preview")) { startTimelineWatch(slot, data); clearSyncedChips(data) }
                            }
                        }
                    }
                }
            }
        }
        // Component 7: skeleton cards plus the banner's loading state (with a progress indicator).
        skeletons(slot)
        attachSyncEntry(slot)
        timelineBanner?.invoke()
        timelinePreviewExecutor.execute {
            val (from, to) = range(selected)
            var early: JSONObject? = null
            fun prepareDay(data: JSONObject) {
                data.put("local_preview", connection != null)
                prepareApps(cardsOf(data).asSequence().map { it.getString("app") })
            }
            fun showPreview(snapshot: JSONObject) {
                prepareDay(snapshot)
                handler.post {
                    if (token != generation || isDestroyed) return@post
                    if (early == null) {
                        early = snapshot
                        slot.removeAllViews()
                        renderTimeline(slot, snapshot)
                    } else if (loaded === early && inlineReplay == null && partPicker == null) {
                        // Only advance the displayed preview when it can be installed.
                        // Otherwise the final scan would no longer match loaded.
                        early = snapshot
                        replaceTimeline(slot, snapshot) {}
                    }
                }
            }
            val local = runCatching {
                val saved = connection?.let {
                    runCatching { SyncEngine.dayPreview(this, "/v1/timeline?from_ms=$from&to_ms=$to", it) }.getOrNull()
                }
                LocalTimeline(PrivateFiles(this), legacyIndex).render(from, to, saved, offline = connection == null || saved != null, preview = usagePreview(to),
                    destination = connection?.let(JournalQueue::destination), onChecking = ::showPreview,
                    onPlayable = ::showPreview).also(::prepareDay)
            }
            handler.post {
                if (token != generation || isDestroyed) return@post
                if (early == null) {
                    slot.removeAllViews()
                    local.onSuccess { renderTimeline(slot, it) }.onFailure {
                        if (connection == null) errorPage(slot, selected, "無法讀取手機上的時間軸") { home() } else skeletons(slot)
                        attachSyncEntry(slot)
                    }
                } else if (loaded === early) {
                    local.onSuccess { replaceTimeline(slot, it) {} }
                }
                if (connection == null) return@post
                executor.execute {
                    if (token != generation) return@execute
                    val result = runCatching { readJournal(dayPath(selected)) }
                    handler.post {
                        if (token != generation || isDestroyed) return@post
                        serverLoading = false
                        result.onSuccess { data ->
                            if (data.optBoolean("server_unreachable") && cardsOf(data).isEmpty() && cardsOf(loaded).isNotEmpty()) {
                                serverError = TimelineReading.SERVER_DOWN
                                timelineBanner?.invoke()
                                return@onSuccess
                            }
                            if (data.optBoolean("server_unreachable") && cardsOf(data).isEmpty()) {
                                // Nothing on the server, nothing saved: say so instead of an empty day.
                                wholeDayFailed(if (networkDown()) "目前離線" else "伺服器沒有回應")
                                return@onSuccess
                            }
                            val hadRecords = cardsOf(loaded).isNotEmpty()
                            if (hadRecords) replaceTimeline(slot, data) { startTimelineWatch(slot, data) }
                            else {
                                slot.removeAllViews()
                                renderTimeline(slot, data)
                                startTimelineWatch(slot, data)
                            }
                            clearSyncedChips(data)
                            statusLine(status, query = false)
                        }.onFailure {
                            val reason = TimelineReading.failureReason(it, networkDown()) ?: describe(it)
                            if (it is ApiFailure && RetryPolicy.permanent(it.status) && loaded?.has("cached_at") == true) {
                                afterReplay = null
                                replayDialog?.dismiss()
                                wholeDayFailed(reason)
                            } else if (cardsOf(loaded).isEmpty()) wholeDayFailed(reason)
                            else { serverError = reason; timelineBanner?.invoke() }
                        }
                    }
                }
            }
        }
        statusLine(status) { latest ->
            val previous = workspace?.optLong("revision")
            workspace = latest
            val data = loaded
            if (data != null && previous != latest.optLong("revision")) {
                replaceTimeline(slot, data) { startTimelineWatch(slot, data) }
            }
        }
    }

    /** Single status slot (component 2): exactly one state, error > server down > offline > partial > loading. */
    private fun statusBanner(slot: LinearLayout, state: TimelineReading.BannerState?, onAction: () -> Unit) {
        slot.removeAllViews()
        slot.accessibilityLiveRegion = if (TimelineReading.bannerIsError(state)) View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
            else View.ACCESSIBILITY_LIVE_REGION_POLITE
        if (state == null) { slot.visibility = View.GONE; return }
        slot.visibility = View.VISIBLE
        val loading = state.kind == TimelineReading.Banner.LOADING
        val (fill, ink) = when (state.kind) {
            TimelineReading.Banner.ERROR -> Palette.DANGER_SOFT to Palette.DANGER
            TimelineReading.Banner.SERVER_DOWN, TimelineReading.Banner.OFFLINE, TimelineReading.Banner.PARTIAL -> Palette.WARN_SOFT to Palette.WARN_INK
            TimelineReading.Banner.LOADING -> 0xFFFFF4DF.toInt() to Palette.INK
        }
        val stackAction = state.action != null && resources.configuration.run { screenWidthDp < 350 || (fontScale > 1.3f && !(state.kind == TimelineReading.Banner.PARTIAL && state.text.length <= 14)) }
        val row = (if (stackAction) ui.column(slot, spacing = 4) else ui.horizontal(slot, 10)).apply {
            background = ui.shape(fill, if (loading) 18f else 14f)
            setPadding(ui.dp(14), ui.dp(8), ui.dp(6), ui.dp(8)); minimumHeight = ui.dp(48)
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = ui.dp(12)
            if (loading && resources.configuration.fontScale <= 2f) {
                // Same height as the day total that replaces it.
                minimumHeight = ui.dp(if (resources.configuration.fontScale > 1.3f) 72 else 60)
                tag = "loading-overview"
            }
        }
        if (loading) row.addView(ProgressBar(this).apply {
            isIndeterminate = true; indeterminateTintList = ColorStateList.valueOf(Palette.ACCENT_DARK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)))
        val texts = ui.column(row).apply { if (!stackAction) layoutParams = ui.lp(0, weight = 1f) }
        val message = ui.text(texts, state.text, if (loading && resources.configuration.fontScale <= 1.3f) 17f else 14f, ink, bold = loading || TimelineReading.bannerIsError(state))
        message.contentDescription = TimelineReading.plain(state.text)
        if (loading && tab == Tab.TIMELINE) {
            val token = generation
            message.postDelayed({
                if (message.isAttachedToWindow && token == generation) {
                    val waiting = TimelineReading.plain(state.text).removeSuffix("…") + "，可切換日期"
                    message.text = waiting
                    message.contentDescription = waiting
                }
            }, 3500)
        }
        state.detail?.let { ui.text(texts, it, 13f, ink, top = 2) }
        state.action?.let { label ->
            ui.button(row, label, Tone.TEXT) { onAction() }.apply {
                layoutParams = wrap().apply { if (stackAction) gravity = Gravity.END }
                setTextColor(ink)
                setPadding(ui.dp(12), 0, ui.dp(12), 0)
            }
        }
    }

    /** Three placeholder cards while a day loads; hidden from TalkBack, the banner announces loading. */
    private fun skeletons(slot: LinearLayout) {
        // At the largest font size the date banner fills the compact summary slot.
        if (resources.configuration.fontScale <= 2f) ui.column(slot, padding = 8).apply {
            minimumHeight = ui.dp(if (resources.configuration.fontScale > 1.3f) 36 else 48)
            gravity = Gravity.CENTER_VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            ui.horizontal(this, 10).apply {
                addView(View(this@MainActivity).apply { background = ui.shape(Palette.HAIRLINE, 8f) }, ui.lp(ui.dp(72), ui.dp(16)))
                addView(View(this@MainActivity).apply { background = ui.shape(0xFFF3E6CE.toInt(), 8f) }, ui.lp(0, ui.dp(12), weight = 1f))
                addView(View(this@MainActivity).apply { background = ui.shape(Palette.HAIRLINE, 8f) }, ui.lp(ui.dp(88), ui.dp(16)))
            }
            // Today also has the phone status row below the categories.
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = ui.dp(when {
                resources.configuration.fontScale > 1.3f -> 16
                day == journalDay() -> 36
                else -> 0
            })
        }
        if (resources.configuration.fontScale > 2f) {
            ui.horizontal(slot, 10).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                repeat(2) { addView(View(this@MainActivity).apply { background = ui.shape(Palette.HAIRLINE, 12f) }, ui.lp(0, ui.dp(52), weight = 1f, bottom = 12)) }
            }
        }
        ui.horizontal(slot, 10).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            repeat(2) {
                addView(View(this@MainActivity).apply { background = ui.shape(Palette.HAIRLINE, 12f) },
                    if (resources.configuration.fontScale > 1.3f) ui.lp(0, ui.dp(44), weight = 1f, top = 8, bottom = 12)
                    else ui.lp(0, ui.dp(48), weight = 1f, bottom = 6))
            }
        }
        repeat(3) { index ->
            ui.column(slot).apply {
                if (index == 0) tag = "timeline-placeholder"
                minimumHeight = ui.dp(when {
                    resources.configuration.fontScale > 2f -> 432
                    resources.configuration.fontScale > 1.3f -> 165
                    else -> 112
                })
                gravity = Gravity.TOP
                background = ui.shape(Palette.PAPER, 16f, Palette.BORDER)
                setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
                (layoutParams as LinearLayout.LayoutParams).bottomMargin = ui.dp(8)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                val big = resources.configuration.fontScale > 2f
                val lines = if (big) listOf(.9f to 42, .55f to 42, .8f to 32, .45f to 32, .6f to 44, .9f to 34, .7f to 34)
                    else listOf(.55f to 14, .35f to 10, .85f to 10)
                for ((fraction, barHeight) in lines) {
                    addView(object : View(this@MainActivity) {
                        private val shape = ui.shape(Palette.HAIRLINE, 5f)
                        override fun onDraw(canvas: android.graphics.Canvas) {
                            shape.setBounds(0, 0, (width * fraction).toInt(), height); shape.draw(canvas)
                        }
                    }, ui.lp(height = ui.dp(barHeight), top = if (big) 12 else 4, bottom = if (big) 10 else 4))
                }
            }
        }
    }

    /** Component 7: the whole day failed and nothing is saved, so the error is the page. */
    private fun errorPage(slot: LinearLayout, failed: LocalDate, reason: String, retry: () -> Unit) {
        val large = resources.configuration.fontScale > 1.3f
        val repeated = retryingDay == failed
        val title = if (repeated) "重試後仍無法載入" else "無法載入"
        ui.card(slot, padding = if (large) 10 else 24).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
            if (!large) addView(ui.icon(R.drawable.ic_warning, Palette.DANGER, 32).apply {
                (layoutParams as LinearLayout.LayoutParams).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = ui.dp(8) }
            })
            ui.text(this, if (resources.configuration.fontScale > 2f) title else if (large) "$title ${failed.monthValue}/${failed.dayOfMonth}" else "$title ${TimelineReading.unbreakable(dateTitle(failed))}", 18f, bold = true, bottom = 6).apply {
                gravity = Gravity.CENTER; isAccessibilityHeading = true; contentDescription = "$title ${dateTitle(failed)}"
            }
            ui.text(this, reason, 14f, Palette.MUTED).gravity = Gravity.CENTER
            ui.meta(this, "這支手機沒有當天的副本", top = 2).gravity = Gravity.CENTER
            ui.text(this, if (repeated) "請檢查網路與 VPN。" else "請確認網路。", 14f, top = 6).gravity = Gravity.CENTER
            val retryLabel = "重試 ${failed.monthValue}/${failed.dayOfMonth}"
            fun retryDay() { retryingDay = failed; retry() }
            val retryButton = ui.button(this, retryLabel, Tone.PRIMARY) { retryDay() }.apply {
                layoutParams = wrap().apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(14) }
                contentDescription = "重試載入${dateTitle(failed)}"
                // Keep keyboard retry available when an earlier request failed again.
                post { if (isAttachedToWindow && !isInTouchMode) requestFocus() }
            }
            run {
                val steps = ui.column(null)
                // One retry at a time: beside the reason, or after the steps while they are open.
                val help = ui.button(this, "連線說明 ▾", Tone.TEXT) { control ->
                    val open = steps.visibility == View.GONE
                    steps.visibility = if (open) View.VISIBLE else View.GONE
                    (control as Button).text = if (open) "收合說明 ▴" else "連線說明 ▾"
                    control.contentDescription = if (open) "收合說明，返回重試按鈕" else "連線說明，查看連線檢查步驟"
                    control.stateDescription = if (open) "已展開" else "已收合"
                    if (open) {
                        control.requestFocusFromTouch()
                        retryButton.visibility = View.GONE
                        control.post {
                            if (control.isAttachedToWindow) {
                                val rect = android.graphics.Rect()
                                control.getDrawingRect(rect)
                                scroll.offsetDescendantRectToMyCoords(control, rect)
                                scroll.scrollTo(0, rect.top)
                            }
                        }
                    } else {
                        retryButton.visibility = View.VISIBLE
                        retryButton.requestFocusFromTouch()
                    }
                }
                help.contentDescription = "連線說明，查看連線檢查步驟"
                help.tag = "connection-help"
                help.stateDescription = "已收合"
                listOf("確認手機已連上網路。", "若伺服器在私人網路，連上所需的 VPN 或 Wi‑Fi。", "確認 PocketLog 伺服器已啟動，再重試。").forEachIndexed { index, step ->
                    val number = "${index + 1}. "
                    ui.body(steps, "", top = 4).apply {
                        // Wrapped lines start under the text, not under the number.
                        text = android.text.SpannableString(number + step).apply {
                            setSpan(android.text.style.LeadingMarginSpan.Standard(0, paint.measureText(number).toInt()), 0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                }
                ui.button(steps, retryLabel, Tone.PRIMARY) { retryDay() }.apply {
                    tag = "retry-after-help"
                    layoutParams = wrap().apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(12) }
                    contentDescription = "重試載入${dateTitle(failed)}"
                }
                steps.visibility = View.GONE
                addView(steps, ui.lp())
            }
            findNearestRecordedDay(failed) { nearest ->
                if (nearest != null && isAttachedToWindow && failed == day) {
                    ui.button(this, "查看手機已保存的 ${nearest.monthValue}/${nearest.dayOfMonth}", Tone.TEXT) {
                        day = nearest; home()
                    }.layoutParams = wrap().apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(4) }
                }
            }
        }
    }

    /** True when the phone itself has no usable network (as opposed to the server not answering). */
    private fun networkDown() = SyncEngine.networkStatus(SyncEngine.activeNetwork(this), false) != null

    /**
     * Moves the capture status line into [parent] (the day summary or the empty-day card). Only on
     * today: on a past day 「目前：…」 would read like a description of that day.
     */
    private fun attachCaptureStatus(parent: LinearLayout, top: Int = 6) {
        if (day != journalDay()) return
        val line = captureStatus ?: return
        (line.parent as? ViewGroup)?.removeView(line)
        parent.addView(line, ui.lp(top = top))
    }

    /**
     * Puts the quiet 同步診斷 entrance beside today's phone status, or after everything else in [slot].
     * Call after every redraw of [slot]. A queue, a rejection or a failure uses the row above the summary.
     */
    private fun attachSyncEntry(slot: LinearLayout) {
        val entry = syncEntry ?: return
        (entry.parent as? ViewGroup)?.removeView(entry)
        val beside = captureStatus?.takeIf { line ->
            resources.configuration.fontScale <= 1.3f && generateSequence(line.parent) { it.parent }.any { it === slot }
        }
        if (beside != null) beside.addView(entry, wrap())
        else slot.addView(entry, wrap().apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(4) })
    }

    private data class SearchResult(
        val cards: List<JSONObject>,
        val scanned: Int,
        val cursor: TimelineSearch.Cursor?,
        val offline: Boolean = false,
        val savedDays: Int = 0,
        /** Saved-copy result because the phone had no network (rather than the server not answering). */
        val networkDown: Boolean = false,
    )

    /** A finished search kept in memory so Back from a result's timeline returns to the same list. */
    private data class SearchState(val query: String, val days: Long, val category: String?, val from: Long, val to: Long, val result: SearchResult)
    private var lastSearch: SearchState? = null
    private data class SearchOrigin(val day: LocalDate, val filter: String?, val list: Boolean, val breakdown: Boolean)
    private var searchOrigin: SearchOrigin? = null
    private val searchDays = listOf(1L, 7L, 30L)

    private fun searchNeedsConnection() {
        val body = screen("搜尋活動", null, Tab.TIMELINE, back = { home() })
        callout(body, "搜尋需要先連接伺服器，並在這支手機設定裝置金鑰。手機上的記錄仍可在時間軸依日期查看。", Kind.INFO, "連接伺服器") { setup() }
    }

    /** Opens the dedicated search screen with an empty form. */
    private fun openSearch() {
        searchOrigin = SearchOrigin(day, categoryFilter, timelineList, breakdownOpen)
        searchScreen("", 7, null, null)
    }

    /**
     * Dedicated search screen (component 8): 返回 + 搜尋活動, no date pager, the bounded form above its
     * results. Raw observations and screenshots are never queried. Returns the results slot.
     */
    private fun searchScreen(query: String, days: Long, category: String?, window: Pair<Long, Long>?): LinearLayout {
        val body = screen("搜尋活動", null, Tab.TIMELINE, back = {
            searchOrigin?.let {
                day = it.day
                categoryFilter = it.filter
                timelineList = it.list
                breakdownOpen = it.breakdown
            }
            searchOrigin = null
            home()
        }, positionKey = "search:$query:$days:$category")
        val refine = if (window == null) null else ui.button(body, "", Tone.CHIP) {}
        val form = ui.card(body)
        refine?.apply {
            val condition = (if (days == 1L) "最近 24 小時" else "最近 $days 天") + (category?.let { " · ${label(it)}" } ?: "")
            fun expand(open: Boolean) {
                form.visibility = if (open) View.VISIBLE else View.GONE
                text = if (open) "收合條件 ▴" else if (resources.configuration.fontScale > 1.3f && category == null) "${if (days == 1L) "24 小時" else "近 $days 天"} · 改條件 ▾" else "$condition · 修改條件 ▾"
                contentDescription = if (open) "收合條件" else "$condition，修改條件"
                stateDescription = if (open) "已展開" else "已收合"
            }
            expand(false)
            setOnClickListener { expand(form.visibility != View.VISIBLE) }
        }
        val field = ui.field(form, "關鍵字", "應用程式、標題或摘要", value = query).apply {
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        if (refine != null) {
            header.addView(iconButton(R.drawable.ic_edit, "修改搜尋條件，$query，指定 $days 天") {
                if (!form.isShown) refine.performClick()
                field.requestFocusFromTouch()
                scroll.post { if (field.isAttachedToWindow) scroll.scrollTo(0, 0) }
            }.apply { tag = "refine-search" })
        }
        val initial = searchDays.indexOf(days).coerceAtLeast(0)
        val twoColumns = resources.configuration.run { screenWidthDp >= 380 && fontScale <= 1.05f }
        val options = if (twoColumns) ui.horizontal(form, 8) else form
        fun option() = if (twoColumns) ui.column(options).apply { layoutParams = ui.lp(0, weight = 1f) } else form
        val range = ui.spinner(option(), "搜尋範圍", listOf("最近 24 小時", "最近 7 天", "最近 30 天"), initial)
        val categoryIds = listOf<String?>(null) + categories
        val picker = ui.spinner(option(), "分類（選填）", categoryIds.map { it?.let(::label) ?: "全部分類" }, categoryIds.indexOf(category).coerceAtLeast(0))
        val scope = ui.meta(form, window?.let { searchScope(days, it.first, it.second) } ?: searchScope(days), top = 4)
        if (!twoColumns) {
            form.removeView(scope)
            form.addView(scope, form.indexOfChild(range) + 1)
        }
        ui.meta(form, "只搜尋應用程式、標題和摘要。最新結果在前，時間軸以 04:00 換日。", top = 2)
        range.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                scope.text = if (position == initial && window != null) searchScope(days, window.first, window.second)
                    else searchScope(searchDays[position.coerceIn(0, 2)])
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        fun submit() {
            val normalized = runCatching { TimelineSearch.normalizeQuery(field.text.toString()) }.getOrElse {
                field.error = "關鍵字最多 ${TimelineSearch.MAX_QUERY_CHARS} 字。"; field.requestFocus(); return
            }
            if (normalized == null) { field.error = "請輸入關鍵字。"; field.requestFocus(); return }
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(field.windowToken, 0)
            startSearch(normalized, searchDays[range.selectedItemPosition.coerceIn(0, 2)],
                categoryIds[picker.selectedItemPosition.coerceIn(0, categoryIds.lastIndex)])
        }
        field.setOnEditorActionListener { _, action, _ -> if (action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) { submit(); true } else false }
        // Once results (or 改搜最近 30 天) are shown, the form's button steps down so one filled button remains.
        ui.button(form, "搜尋", if (window == null) Tone.PRIMARY else Tone.TONAL) { submit() }.layoutParams = ui.lp(top = 12)
        if (query.isEmpty()) field.post {
            if (field.isAttachedToWindow && field.requestFocus())
                getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(field, 0)
        }
        return ui.column(body)
    }

    private fun searchScope(days: Long, requestFrom: Long? = null, requestTo: Long? = null): String {
        val to = requestTo ?: System.currentTimeMillis()
        val from = requestFrom ?: to - days * 86_400_000L
        val format = DateTimeFormatter.ofPattern("yyyy/M/d HH:mm")
        fun date(at: Long) = Instant.ofEpochMilli(at).atZone(zone).format(format)
        return "以現在為準：${date(from)} 至 ${date(to)}"
    }

    private fun startSearch(query: String, days: Long, category: String?, existing: List<JSONObject> = emptyList(), cursor: TimelineSearch.Cursor? = null, scanned: Int = 0, rangeFrom: Long? = null, rangeTo: Long? = null) {
        val to = rangeTo ?: System.currentTimeMillis()
        val from = rangeFrom ?: to - days * 86_400_000L
        val slot = searchScreen(query, days, category, from to to)
        load(slot, if (existing.isEmpty()) "搜尋中…" else "繼續搜尋…", {
            fetchSearch(from, to, TimelineSearch.Request(query, category, cursor), existing, scanned)
        }) { result ->
            if (result == null) {
                lastSearch = null
                ui.empty(slot, "搜尋期間活動已更新", "先前結果已清除，請用原本的條件重新搜尋。", "重新搜尋") {
                    startSearch(query, days, category, rangeFrom = from, rangeTo = to)
                }.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                return@load
            }
            val state = SearchState(query, days, category, from, to, result)
            lastSearch = state
            renderSearch(slot, state, announce = true)
        }
    }

    /** Back from a result's timeline: same list, same scroll position, focus on the opened result. */
    private fun showSearch(state: SearchState, focusId: String?, accessibilityFocus: Boolean) {
        val slot = searchScreen(state.query, state.days, state.category, state.from to state.to)
        pendingCardFocus = focusId
        pendingCardWindowY = null
        pendingCardAccessibilityFocus = accessibilityFocus
        renderSearch(slot, state, announce = false)
        restoreReadingPosition()
    }

    /** Opening a result goes to that day's timeline with that card focused. */
    private fun openSearchResult(card: JSONObject) {
        val state = lastSearch ?: return
        val id = card.getString("id")
        val focused = page.findViewWithTag<View>("card:$id")?.isAccessibilityFocused == true
        val target = TimelineReading.timelineDay(card.getLong("start_ms"), zone)
        if (!TimelineMath.inHistory(target, journalDay())) return
        rememberReadingPosition()
        day = target
        if (categoryFilter != card.optString("category")) categoryFilter = null
        timelineList = true
        pendingCardFocus = id
        pendingCardWindowY = null
        pendingCardAccessibilityFocus = focused
        timelineBack = { showSearch(lastSearch ?: state, id, focused) }
        searchHitId = id
        home()
    }

    private fun fetchSearch(from: Long, to: Long, request: TimelineSearch.Request, existing: List<JSONObject>, scannedBefore: Int): SearchResult? {
        val cards = existing.toMutableList()
        var cursor = request.cursor
        var scanned = scannedBefore
        var requests = 0
        val target = existing.size + TimelineSearch.MAX_RESULTS
        val connection = requireNotNull(credentials)
        val queue = JournalQueue(this)
        val recording = RecordingSettings(this)
        if (recording.isAuthRejected(connection)) throw ApiFailure(401, 0)
        val filterOnServer = queue.pendingJournalEdits(connection).none { it.data.optString("path") == "/v1/cards" }
        fun saved(): SearchResult {
            val data = SyncEngine.cachedCards(this, from, to)
            val page = TimelineSearch.localPage(cardsOf(data), from, to, request.copy(cursor = cursor), target - cards.size)
            val found = (cards + page.cards).distinctBy { it.getString("id") }
            prepareApps(found.asSequence().map { it.optString("app") })
            return SearchResult(found, scanned + page.scanned, page.cursor, offline = true, savedDays = data.optInt("saved_days"), networkDown = networkDown())
        }
        if (cursor?.epoch == TimelineSearch.LOCAL_EPOCH || networkDown()) return saved()
        while (cursor != null || requests == 0) {
            if (requests >= TimelineSearch.MAX_REQUESTS || cards.size >= target) break
            // Pending fields can create a new match. Read bounded derived-card pages without
            // server text/category filters, overlay the intentions, then apply the same filters.
            val path = TimelineSearch.path(from, to, request.copy(cursor = cursor), target - cards.size, filterOnServer)
            val data = try { SyncEngine.searchPage(this, connection, path, from, to) }
            catch (failure: Exception) {
                // A changed projection expires the whole read. Retrying this cursor cannot succeed.
                if (failure is ApiFailure && failure.status == 409 && cursor != null) return null
                if (failure is ApiFailure && RetryPolicy.permanent(failure.status)) throw failure
                return saved()
            }
            requests++
            scanned += data.optInt("scanned")
            cards += cardsOf(data).filter { TimelineSearch.matches(it, request) }
            val next = data.optJSONObject("next_cursor")
            cursor = next?.let { TimelineSearch.Cursor(it.getLong("after_start_ms"), it.getString("after_id"), data.getLong("journal_epoch")) }
        }
        val found = cards.take(target)
        prepareApps(found.asSequence().map { it.optString("app") })
        return SearchResult(found, scanned, cursor)
    }

    private fun renderSearch(slot: LinearLayout, state: SearchState, announce: Boolean) {
        val (query, days, category, from, to, result) = state
        val empty = result.cards.isEmpty() && result.cursor == null
        fun showRange(parent: LinearLayout = slot) {
            val format = DateTimeFormatter.ofPattern("M/d HH:mm").withZone(zone)
            val interval = listOf(from, to).joinToString(" 至 ") { TimelineReading.unbreakable(format.format(Instant.ofEpochMilli(it))) }
            ui.meta(parent, if (result.offline) "指定範圍 $interval" else interval, bottom = 4).apply { contentDescription = searchScope(days, from, to) }
        }
        // An empty saved-copy search explains its limit inside the no-results card instead.
        val savedCompact = result.offline && resources.configuration.fontScale > 2f
        if (result.offline && !empty && !savedCompact) {
            val limit = TimelineReading.savedSearchNote(result.savedDays, result.networkDown)
            val short = if (result.networkDown) "離線" else "伺服器未回應"
            val scope = "指定 $days 天，只查手機已存的 ${result.savedDays} 天"
            val message = "$short，$scope"
            ui.banner(slot, message, Kind.WARN, bottom = 4)
                .apply { contentDescription = "指定 $days 天，$limit"; setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6)) }
        }
        if (empty) {
            ui.meta(slot, "「$query」", bottom = 6)
            showRange()
            ui.card(slot, Palette.PAPER, 20).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                val title = ui.text(this, "沒有符合結果", 17f, bold = true, bottom = 6).apply {
                    gravity = Gravity.CENTER; isAccessibilityHeading = true; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                }
                if (!result.offline) ui.meta(this, "已查完 · ${result.scanned}\u00a0筆", bottom = 4).gravity = Gravity.CENTER
                val next = TimelineReading.noResultsNext(days, result.offline, result.savedDays, result.networkDown)
                // Saved copy only: a wider range cannot reach unsaved days, so no 改搜 button.
                next.note?.let { ui.text(this, it, 14f, Palette.INK, top = 8).gravity = Gravity.CENTER }
                next.widerDays?.let { wider ->
                    ui.button(this, "改搜 $wider\u00a0天", Tone.PRIMARY) { startSearch(query, wider, category) }
                        .layoutParams = wrap().apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(12) }
                }
                if (announce) announceHeading(title)
            }
            return
        }
        // Results heading: announced after a new search (focus moves there under TalkBack).
        val largeResults = resources.configuration.fontScale > 1.3f
        val compactHeading = resources.configuration.fontScale > 2f && query.length <= 4 && result.cards.size < 10
        val summary = when {
            compactHeading -> "$query · ${result.cards.size} 張"
            largeResults -> "符合 ${result.cards.size} 張"
            else -> TimelineReading.searchHeading(result.cards.size)
        }
        val heading = ui.text(slot, summary, if (compactHeading) 14f else 17f, bold = true, top = 8, bottom = 2).apply {
            isAccessibilityHeading = true
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        if (!compactHeading) ui.meta(slot, "「$query」", bottom = 2).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        val progress = when {
            result.cursor != null -> "尚未查完"
            result.offline -> "副本已查完"
            else -> "已查完"
        }
        val deferScope = (result.offline && largeResults) || resources.configuration.fontScale > 2f
        fun scopeDetails(parent: LinearLayout) {
            if (result.offline && resources.configuration.fontScale > 2f)
                ui.meta(parent, TimelineReading.savedSearchNote(result.savedDays, result.networkDown))
            showRange(parent)
            ui.meta(parent, (if (deferScope) "" else "$progress · ") + "檢查 ${result.scanned}\u00a0筆", bottom = 4)
        }
        if (!deferScope) scopeDetails(slot) else {
            val info = ui.column(null).apply { visibility = View.GONE }
            val label = when {
                savedCompact -> "僅查手機 ${result.savedDays} 天"
                result.cursor != null -> "尚未查完"
                result.offline -> "副本查完 · 範圍"
                else -> "已查完 · 看範圍"
            }
            ui.button(slot, "$label ▾", Tone.TEXT) { control ->
                val open = info.visibility == View.GONE
                info.visibility = if (open) View.VISIBLE else View.GONE
                (control as Button).text = if (open) "$label ▴" else "$label ▾"
                control.stateDescription = if (open) "已展開" else "已收合"
            }.apply {
                contentDescription = "$progress，查詢範圍與筆數"
                if (savedCompact) {
                    contentDescription = "指定 $days 天，${TimelineReading.savedSearchNote(result.savedDays, result.networkDown)}，$contentDescription"
                    background = ui.ripple(ui.shape(Palette.WARN_SOFT, 12f), 12f)
                    setTextColor(Palette.WARN_INK)
                }
                textSize = 13f
                setPadding(0, 0, 0, 0)
                stateDescription = "已收合"
            }
            scopeDetails(info)
            slot.addView(info, ui.lp())
        }
        if (announce) announceHeading(heading)
        // Newest first, same as Web: date groups descend and so do cards within a day.
        var groupDay: LocalDate? = null
        TimelineReading.newestFirst(result.cards, { it.getLong("start_ms") }, { it.getString("id") }).forEach { card ->
            val date = TimelineSearch.resultDate(card.getLong("start_ms"), zone)
            if (groupDay != date) {
                ui.text(slot, compactDay(date), 13f, Palette.MUTED, bold = true, top = 4, bottom = 4).isAccessibilityHeading = true
                groupDay = date
            }
            cardRow(slot, card, query)
        }
        result.cursor?.let { next ->
            ui.button(slot, "繼續搜尋", Tone.OUTLINE) { startSearch(query, days, category, result.cards, next, result.scanned, from, to) }.apply {
                layoutParams = wrap(); setPadding(ui.dp(18), 0, ui.dp(18), 0)
            }
        }
    }

    /** Moves TalkBack focus to a freshly shown heading so its text is read; no-op without a screen reader. */
    private fun announceHeading(view: View) {
        val token = generation
        if (getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isTouchExplorationEnabled != true) return
        view.post {
            if (token == generation && view.isAttachedToWindow)
                view.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
    }

    private fun accessibilityServiceOn(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val ours = ComponentName(this, ContextService::class.java)
        return enabled.split(':').any { it.equals(ours.flattenToString(), true) || it.equals(ours.flattenToShortString(), true) }
    }

    /**
     * The one tappable capture status line, drawn small and muted inside the day summary (component 3).
     * Local state renders at once; AI status follows.
     */
    private fun statusLine(parent: LinearLayout, query: Boolean = true, workspaceUpdated: ((JSONObject) -> Unit)? = null) {
        val token = generation
        val s = RecordingSettings(this)
        fun draw() {
            val pending = if (day == journalDay()) cardsOf(loaded).count { it.optBoolean("pending_context") } else 0
            val inputs = StatusLine.Inputs(s.isAuthRejected(credentials), s.remotePaused, s.hasUsageGrant, s.hasUsagePermission(), s.contextEnabled,
                accessibilityServiceOn(), aiConfigured, aiAutomatic, pending,
                contextPending = day == journalDay() && loaded?.optBoolean("context_pending") == true)
            val state = StatusLine.select(inputs)
            parent.removeAllViews()
            val warn = StatusLine.needsAction(state)
            val quiet = state == StatusLine.State.NOT_STARTED
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ui.dp(48)
                setPadding(0, ui.dp(4), 0, ui.dp(4))
                background = ui.ripple(null, 10f)
                isClickable = true; isFocusable = true
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                setOnClickListener { if (!busy) openStatus(state) }
            }
            row.addView(View(this).apply { background = ui.shape(if (quiet) Palette.MUTED else if (warn) Palette.WARN_INK else Palette.ACCENT, 4f) }, LinearLayout.LayoutParams(ui.dp(8), ui.dp(8)).apply { marginEnd = ui.dp(8) })
            val text = if (quiet) "自動記錄未開啟" else "手機目前：${StatusLine.text(state, inputs)}"
            ui.text(row, text, 13f, if (warn) Palette.WARN_INK else Palette.MUTED).layoutParams = ui.lp(0, weight = 1f)
            row.addView(ui.icon(R.drawable.ic_chevron, Palette.MUTED, 18))
            row.contentDescription = text
            parent.addView(row, ui.lp())
        }
        draw()
        if (!query) return
        val connection = credentials ?: return
        statusExecutor.execute {
            if (token != generation) return@execute
            val ai = runCatching { PocketLogApi(connection).request("/v1/ai") }.getOrNull()
            runOnUiThread {
                // The line can still be detached while the day loads; it is placed into the summary later.
                if (token == generation && !isDestroyed) {
                    if (ai != null) rememberAi(ai)
                    draw()
                }
            }
            if (workspaceUpdated != null && token == generation) {
                val latest = runCatching { SyncEngine.readTimeline(this, "/v1/workspace") }.getOrNull()
                runOnUiThread {
                    if (latest != null && token == generation && !isDestroyed) workspaceUpdated(latest)
                }
            }
        }
    }

    /** [quiet] means nothing waits, nothing was rejected and there is no result to read. */
    private class UploadSummary(val label: String, val canUpload: Boolean, val retryAt: Long, val quiet: Boolean, val warn: Boolean)

    /** Queue status above the day. With nothing to report it collapses into [syncEntry]. */
    private fun uploadPanel(parent: LinearLayout) {
        val stacked = resources.configuration.run { fontScale > 1.3f || screenWidthDp < 360 }
        val row = if (stacked) ui.column(parent) else ui.horizontal(parent, 4)
        val message = ui.button(row, "同步診斷", Tone.TEXT, if (stacked) 0f else 1f) {
            if (!busy) syncHealth { home() }
        }.apply {
            textSize = 14f; isSingleLine = false; gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(6))
            setCompoundDrawablesRelative(null, null, scaled(R.drawable.ic_chevron, 18, Palette.ACCENT_DARK), null)
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            parent.addView(this, ui.lp(height = ui.dp(8), top = 6, bottom = 6))
            visibility = View.GONE
        }
        val action = ui.button(row, if (credentials == null) "連接伺服器" else "立即上傳", Tone.TEXT) {
            if (!busy) {
                if (credentials == null) setup() else startManualUpload()
            }
        }.apply {
            visibility = View.GONE
            if (!stacked) layoutParams = wrap()
            setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(6))
        }
        (row.layoutParams as LinearLayout.LayoutParams).bottomMargin = ui.dp(4)
        val entry = ui.button(null, "同步診斷", Tone.TEXT) {
            if (!busy) syncHealth { home() }
        }.apply {
            textSize = 13f; isSingleLine = false
            setPadding(ui.dp(8), ui.dp(6), 0, ui.dp(6))
            setCompoundDrawablesRelative(null, null, scaled(R.drawable.ic_chevron, 18, Palette.ACCENT_DARK), null)
        }
        syncEntry = entry
        // Hide the children, not [parent]: an empty column still reports its height to the scroll correction below.
        row.visibility = View.GONE
        fun showPanel(open: Boolean, warn: Boolean = false) {
            val focused = if (open) entry.isFocused else message.isFocused
            row.visibility = if (open) View.VISIBLE else View.GONE
            entry.visibility = if (open) View.GONE else View.VISIBLE
            row.background = if (warn) ui.shape(Palette.WARN_SOFT, 14f) else null
            row.setPadding(ui.dp(if (warn) 8 else 0), 0, ui.dp(if (warn) 4 else 0), 0)
            message.setTextColor(if (warn) Palette.WARN_INK else Palette.ACCENT_DARK)
            if (focused) (if (open) message else entry).requestFocus()
        }
        val session = generation
        var uploadLaidOut = false
        parent.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (uploadLaidOut && session == generation && readingReady && top < scroll.scrollY)
                scroll.scrollBy(0, (bottom - top) - (oldBottom - oldTop))
            uploadLaidOut = true
        }
        fun draw() {
            if (session != generation || !parent.isAttachedToWindow || isDestroyed || !visible) return
            val connection = credentials
            val progress = SyncEngine.manualProgress?.takeIf { connection != null }
            val settings = RecordingSettings(this)
            val running = progress?.running == true
            bar.visibility = if (running) View.VISIBLE else View.GONE
            if (progress != null && running) {
                bar.isIndeterminate = progress.total == 0
                bar.max = progress.total.coerceAtLeast(1)
                bar.progress = progress.sent
                action.visibility = View.GONE
                showPanel(true)
                message.text = if (progress.total == 0) "同步診斷 · 正在準備上傳…" else listOfNotNull(
                    "同步診斷 · 已送達 ${progress.sent} / ${progress.total} 筆",
                    progress.message.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                return
            }
            uploadStatusExecutor.execute {
                if (session != generation || !visible) return@execute
                val summary = runCatching {
                    val files = PrivateFiles(this)
                    val now = System.currentTimeMillis()
                    val names = files.matchingNames {
                        (it.startsWith("q_") || it.startsWith("r_")) && JournalQueue.inWindow(it, now)
                    }.toSet()
                    val queued = names.filter { it.startsWith("q_") && "r_${it.substringAfter('_')}" !in names }
                    val rejected = names.count { it.startsWith("r_") }
                    val network = SyncEngine.activeNetwork(this)
                    val retryAt = settings.nextAttempt
                    val reason = when {
                        connection == null -> "尚未連線"
                        settings.isAuthRejected(connection) -> "金鑰失效"
                        settings.controlRefused -> "伺服器拒絕連線"
                        queued.isEmpty() -> null
                        retryAt > now -> "等候重試"
                        else -> SyncEngine.networkStatus(network, settings.wifiOnly)?.let {
                            if (it == "等待 Wi‑Fi") "等待不計流量的網路" else it
                        } ?: if (
                            settings.chargeOnly && !SyncEngine.charging(this) && queued.any { it.endsWith("_ctx") } &&
                            !UploadPolicy.observations(false, network?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true,
                                queued.filter { it.endsWith("_ctx") }.sumOf(files::size))
                        ) "擷取等待充電" else null
                    }
                    val status = listOfNotNull("同步診斷", "待傳 ${queued.size} 筆".takeIf { queued.isNotEmpty() },
                        "隔離 $rejected 筆".takeIf { rejected > 0 }, reason).joinToString(" · ")
                    val result = progress?.let {
                        if (it.total > 0 && it.sent < it.total) "已送達 ${it.sent} / ${it.total} 筆 · ${it.message}" else it.message
                    }
                    val limit = pendingLimit.takeIf { connection == null && queued.isNotEmpty() }
                    val label = listOfNotNull(status, limit, result?.takeIf { it.isNotBlank() }).joinToString("\n")
                    val rejectedKey = settings.isAuthRejected(connection)
                    UploadSummary(label, queued.isNotEmpty() && !rejectedKey, retryAt,
                        quiet = queued.isEmpty() && rejected == 0 && (reason == null || connection == null) && result.isNullOrBlank(),
                        warn = rejected > 0 || rejectedKey || (connection != null && settings.controlRefused))
                }.getOrDefault(UploadSummary("同步診斷 · 暫時讀不到待傳狀態", false, 0L, quiet = false, warn = true))
                handler.post {
                    if (session != generation || !parent.isAttachedToWindow || isDestroyed || !visible ||
                        SyncEngine.manualProgress?.running == true) return@post
                    message.text = summary.label
                    entry.text = if (connection == null) "同步診斷 · 未連線" else "同步診斷"
                    action.visibility = if (summary.canUpload && summary.retryAt == 0L) View.VISIBLE else View.GONE
                    showPanel(!summary.quiet, summary.warn)
                    uploadUpdates?.refreshAtDeadline(if (summary.canUpload) summary.retryAt else 0L)
                }
            }
        }
        uploadUpdates = SyncHealthViewUpdates(this, handler, ::draw).also { if (visible) it.start() }
    }

    private fun syncHealth(back: () -> Unit) {
        val refresh = { syncHealth(back) }
        val body = screen("同步診斷", tab = tab, back = back, nav = false,
            action = Triple(R.drawable.ic_sync, "重新檢查同步狀態", refresh), refresh = refresh)
        val view = SyncHealthView(ui)
        view.loading(body)
        val session = generation
        // Never queue local diagnostics behind a server read on the main request executor.
        uploadStatusExecutor.execute {
            if (session != generation) return@execute
            val snapshot = runCatching { SyncHealth.read(this) }
            handler.post {
                if (session != generation || isFinishing || isDestroyed) return@post
                body.removeAllViews()
                snapshot.fold({ data ->
                    view.render(body, data, { if (!busy) setup() }, { if (!busy) settings() },
                        { if (!busy) recordingAdvanced() }, { if (!busy) home() }) {
                        if (!busy) confirm("重試被拒絕的資料？",
                            "如曾再編輯同一活動，較舊的修正可能覆蓋新內容。仍在保留期內的隔離資料會回到待傳佇列，依原有條件上傳。",
                            "重試") { retryRejected(refresh) }
                    }
                }, { view.failed(body, refresh) })
            }
        }
    }

    private fun retryRejected(refresh: () -> Unit) {
        val target = credentials ?: return
        task("重試中…", {
            synchronized(SyncEngine.lock) {
                val settings = RecordingSettings(this)
                if (CredentialStore(this).load() != target || settings.isAuthRejected(target) || settings.remotePaused ||
                    settings.controlRefused || SyncEngine.manualProgress?.running == true) return@synchronized false
                JournalQueue(this).retryRejected(target)
                // The regular worker will respect backoff, network policy, charging and remote pause.
                SyncWork.retryRejected(this)
                true
            }
        }) { scheduled ->
            refresh()
            if (scheduled) notice("已檢查隔離資料，仍在保留期內的項目會依設定排程。", Kind.INFO)
            else notice("狀態已變更，請重新檢查同步條件。", Kind.WARN)
        }
    }

    private fun startManualUpload() {
        val s = RecordingSettings(this)
        if (s.isAuthRejected(credentials) || s.nextAttempt > System.currentTimeMillis()) {
            syncHealth { home() }
            return
        }
        val network = SyncEngine.activeNetwork(this)
        when (SyncEngine.networkStatus(network, s.wifiOnly)) {
            "等待網路連線" -> notice("目前沒有網路。$pendingLimit", Kind.WARN)
            "等待 Wi‑Fi" -> confirm("這次使用計量網路？", "目前的網路按流量計費，截圖可能耗用較多流量。只有這次手動上傳會使用這個網路，自動上傳仍依原本設定。", "開始上傳") {
                launchUploadService(allowMetered = true)
            }
            else -> launchUploadService(allowMetered = false)
        }
    }

    private fun launchUploadService(allowMetered: Boolean) {
        val requested = android.Manifest.permission.POST_NOTIFICATIONS
        val prefs = getPreferences(MODE_PRIVATE)
        runCatching {
            startForegroundService(Intent(this, UploadService::class.java).putExtra(UploadService.ALLOW_METERED, allowMetered))
        }.onSuccess {
            if (checkSelfPermission(requested) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                !prefs.getBoolean("asked_upload_notifications", false)) {
                prefs.edit().putBoolean("asked_upload_notifications", true).apply()
                requestPermissions(arrayOf(requested), 1847)
            }
        }.onFailure {
            notice("無法啟動背景上傳，請在時間軸再試一次", Kind.ERROR)
        }
    }

    private fun rememberAi(config: JSONObject) {
        aiConfigured = config.optBoolean("available") && config.optBoolean("enabled")
        aiAutomatic = aiConfigured == true && config.optBoolean("auto_summarize")
    }

    private fun openStatus(state: StatusLine.State) = when (state) {
        StatusLine.State.KEY_REJECTED -> connectionRecovery()
        StatusLine.State.NOT_STARTED -> autoRecordFlow(0) { home() }
        StatusLine.State.NEEDS_USAGE_ACCESS -> startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        StatusLine.State.NEEDS_ACCESSIBILITY -> if (RecordingSettings(this).run { contextEnabled && effectiveAllowedCount(this) > 0 }) startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) else autoRecordFlow(2) { home() }
        StatusLine.State.AI_MISSING, StatusLine.State.AI_OFF -> aiSettings { home() }
        else -> settings()
    }

    private fun startTimelineWatch(slot: LinearLayout, data: JSONObject, checkRead: () -> JSONObject = { api().request(dayPath()) }, reloadRead: () -> JSONObject = { readJournal(dayPath()) }) {
        timelineWatch?.close(); timelineWatch = null
        if (credentials == null || day != journalDay() || data.optBoolean("pending_card_edits")) return
        val selected = day
        val token = generation
        val box = ui.column(null).apply {
            background = ui.shape(Palette.ACCENT_SOFT, 14f)
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(6))
            visibility = View.GONE
        }
        val message = ui.text(box, "", 14f, Palette.ACCENT_DARK).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        var state = TimelineUpdateWatch.State.CURRENT
        ui.button(box, "載入最新活動", Tone.TEXT) {
            if (state == TimelineUpdateWatch.State.ROLLOVER) { day = journalDay(); home() }
            else reloadTimeline(slot, checkRead, reloadRead)
        }
        slot.addView(box, 0, ui.lp(bottom = 12))
        fun current() = token == generation && selected == day && slot.isAttachedToWindow && !isDestroyed && !isFinishing
        fun eligible(): Boolean {
            if (!current() || !visible || busy || !hasWindowFocus() || currentFocus is EditText) return false
            val manager = getSystemService(android.net.ConnectivityManager::class.java)
            val network = manager?.getNetworkCapabilities(manager.activeNetwork) ?: return false
            return network.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                (!RecordingSettings(this@MainActivity).wifiOnly || network.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
        }
        timelineWatch = TimelineUpdateWatch(handler, executor, selected, data, ::eligible,
            checkRead, { next ->
                if (!current()) return@TimelineUpdateWatch
                state = next
                val previousHeight = if (box.visibility == View.VISIBLE) box.height + (box.layoutParams as LinearLayout.LayoutParams).bottomMargin else 0
                val preserve = slot.top + box.top < scroll.scrollY
                val outerY = scroll.scrollY
                message.text = when (next) {
                    TimelineUpdateWatch.State.UPDATED -> "活動或整理狀態有更新。"
                    TimelineUpdateWatch.State.FAILED -> "暫時無法檢查新活動，目前內容仍保留。"
                    TimelineUpdateWatch.State.ROLLOVER -> "新的一天開始了。"
                    TimelineUpdateWatch.State.CURRENT -> ""
                }
                box.visibility = if (next == TimelineUpdateWatch.State.CURRENT) View.GONE else View.VISIBLE
                (box.getChildAt(1) as Button).text = if (next == TimelineUpdateWatch.State.ROLLOVER) "前往今天" else "載入最新活動"
                box.post {
                    if (current() && preserve) {
                        val height = if (box.visibility == View.VISIBLE) box.height + (box.layoutParams as LinearLayout.LayoutParams).bottomMargin else 0
                        scroll.scrollTo(0, outerY + height - previousHeight)
                    }
                }
            })
        if (visible) timelineWatch?.resume()
    }

    private fun reloadTimeline(slot: LinearLayout, checkRead: () -> JSONObject, reloadRead: () -> JSONObject) {
        if (busy) return
        task("正在更新活動…", reloadRead, failed = { error ->
            if (error is ApiFailure && error.status in setOf(401, 403)) {
                loaded = null
                timelineWatch?.close()
                timelineWatch = null
                slot.removeAllViews()
                errorPage(slot, day, describe(error)) { home() }
                attachSyncEntry(slot)
                timelineBanner?.invoke()
            }
        }) { fresh ->
            replaceTimeline(slot, fresh) { startTimelineWatch(slot, fresh, checkRead, reloadRead) }
        }
    }

    private fun refreshAfterReplay() {
        if (inlineReplay != null || partPicker != null) return
        val refresh = afterReplay
        afterReplay = null
        refresh?.let { replaceTimeline(it.slot, it.data, it.watch) }
    }

    private fun replaceTimeline(slot: LinearLayout, data: JSONObject, watch: () -> Unit) {
        if ((inlineReplay != null || partPicker != null) && slot.isAttachedToWindow) {
            // Keep the picker or player attached to its current card. A local refresh must
            // never overwrite an already arrived server snapshot while both are deferred.
            val pending = afterReplay?.data
            if (pending != null && data === loaded) return
            if (pending != null && !pending.optBoolean("local_preview") && data.optBoolean("local_preview")) return
            afterReplay = DeferredTimeline(slot, data, watch)
            return
        }
        val oldY = scroll.scrollY
        // Prefer the first visible card (it may move when a banner or chip above changes height),
        // then the hour axis, then raw scrollY.
        val card = if (readingReady) visibleCardAnchor() else null
        val oldAxis = slot.findViewWithTag<DayTimelineView>("day-axis")
        val anchor = oldAxis?.scrollAnchor(oldY - slot.top - (oldAxis.parent as View).top - oldAxis.top)
        // Keep keyboard and TalkBack focus on the same card (or the same control inside it)
        // when a background refresh, such as a synced edit, rebuilds the list.
        val focused = slot.findFocus()
        val focusedCard = focused?.let(::cardTagOf)
        val focusedControl = (focused as? TextView)?.takeIf { it !is EditText && cardTagOf(it) != null && it.tag !is String }?.text?.toString()
        val accessibilityFocused = focused?.isAccessibilityFocused == true
        val syncFocused = focused != null && focused === syncEntry
        slot.removeAllViews()
        renderTimeline(slot, data, false)
        watch()
        slot.post {
            if (!slot.isAttachedToWindow) return@post
            if (!scrollToAnchor(card)) {
                val axis = slot.findViewWithTag<DayTimelineView>("day-axis")
                val y = if (axis != null && anchor != null) slot.top + (axis.parent as View).top + axis.top + axis.scrollPosition(anchor) else oldY
                scroll.scrollTo(0, y)
            }
            restoreReadingPosition()
            if (focusedCard != null) {
                val cardView = slot.findViewWithTag<View>(focusedCard)
                // A play control can be replaced by the one for a known range, or be gone once the day is checked.
                val owner = focusedCard.replace(cardControl, "")
                val target = focusedControl?.let { label -> cardView?.let { findControl(it, label) } }
                    ?: sequenceOf(focusedCard, "$owner:primary", "$owner:play", owner)
                        .firstNotNullOfOrNull { tag -> slot.findViewWithTag<View>(tag)?.takeIf { it.isShown } }
                if (target != null && (target.requestFocus() || target.requestFocusFromTouch()) && accessibilityFocused)
                    target.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
            } else if (syncFocused) syncEntry?.takeIf { it.isShown }?.let { it.requestFocus() || it.requestFocusFromTouch() }
        }
    }

    /** Tag suffix of a control inside a card, as opposed to the card itself. */
    private val cardControl = Regex(":(play|primary|choose)$")

    private fun cardTagOf(view: View): String? {
        var current: View? = view
        while (current != null) {
            (current.tag as? String)?.takeIf { it.startsWith("card:") }?.let { return it }
            current = current.parent as? View
        }
        return null
    }

    private fun findControl(root: View, label: String): View? {
        if (root is TextView && root !is EditText && root.isFocusable && root.text?.toString() == label) return root
        if (root is ViewGroup) for (i in 0 until root.childCount) findControl(root.getChildAt(i), label)?.let { return it }
        return null
    }

    private fun renderTimeline(slot: LinearLayout, data: JSONObject) = renderTimeline(slot, data, true)

    private fun renderTimeline(slot: LinearLayout, data: JSONObject, jumpToActivity: Boolean) {
        retryingDay = null
        loaded = data
        val preview = data.optBoolean("local_preview")
        val offline = data.optBoolean("offline") && !preview
        headerSubtitle?.apply {
            // An unpaired phone is a local journal, even with a working network.
            text = when {
                preview && data.has("cached_at") -> "已儲存的時間軸 · 更新中"
                offline && credentials == null -> "僅限這支手機"
                offline -> TimelineReading.savedCopyLabel(serverDown = !networkDown())
                else -> ""
            }
            visibility = if (text.isNotEmpty()) View.VISIBLE else View.GONE
        }
        // Offline, partial, loading and pending-sync states share the single banner above (component 2).
        timelineBanner?.invoke()
        val list = cardsOf(data)
        if (reopenPeriod?.standalone == true) list.firstOrNull(::restoreStandalone)
        if (list.isEmpty()) {
            // An empty local preview is not an empty day: keep the loading skeleton until the server answers.
            if (preview) skeletons(slot) else emptyDay(slot, data.optBoolean("context_pending"), offline)
            attachSyncEntry(slot)
            // A temporary empty offline copy cannot replace the saved server reading position.
            if (!preview && !offline) restoreReadingPosition()
            return
        }
        val parts = totals(list)
        val jump = daySummary(slot, list, parts, data, offline)
        timelineContent(slot, list, jumpToActivity, preview, jump, parts.toMap())
        attachSyncEntry(slot)
    }

    private fun daySummary(slot: LinearLayout, list: List<JSONObject>, parts: List<Pair<String, Long>>, data: JSONObject, offline: Boolean): Button {
        val tracked = TimelineMath.covered(intervals(list))
        val veryLarge = resources.configuration.fontScale > 2f
        val large = resources.configuration.fontScale > 1.3f
        if (!veryLarge) ui.landscape(slot, TimelineMath.duration(tracked), if (large) "僅計記錄 · 04:00 起算" else "04:00 起算 · 僅計記錄時段")
        val breakdown = ui.column(slot)
        val summary = ui.column(null)
        val strip = ui.horizontal(breakdown, 8)
        if (veryLarge) {
            val total = ui.column(null).apply {
                background = ui.shape(0xFFFFF4DF.toInt(), 16f)
                setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
            }
            ui.text(total, "已記錄 " + TimelineMath.duration(tracked).replace(" ", ""), 14f, bold = true)
                .isAccessibilityHeading = true
            ui.meta(total, "").tag = "activity-count"
            breakdown.addView(total, 0, ui.lp(bottom = 4))
        }
        val colors = parts.map { colorFor(it.first) to it.second }
        val total = parts.sumOf { it.second }
        var overlapNote: View? = null
        var digest: View? = null
        lateinit var toggle: View
        lateinit var caption: TextView
        fun updateBreakdown() {
            digest?.visibility = if (breakdownOpen) View.GONE else View.VISIBLE
            overlapNote?.visibility = if (breakdownOpen) View.GONE else View.VISIBLE
            summary.visibility = if (breakdownOpen) View.VISIBLE else View.GONE
            caption.text = when {
                veryLarge -> if (breakdownOpen) "明細 ▴" else "明細 ▾"
                breakdownOpen -> "收合分類 ▴"
                large -> "明細 ▾"
                else -> "分類明細 ▾"
            }
            val action = if (breakdownOpen) "收合分類明細" else if (large) "展開分類明細與記錄狀態" else "展開分類明細"
            toggle.contentDescription = when {
                veryLarge -> "僅計記錄時段，${TimelineMath.duration(tracked)}，$action"
                // The bar and its words are part of this control, so it also reads them.
                !large && !breakdownOpen -> listOfNotNull(action, digest?.contentDescription).joinToString("，")
                else -> action
            }
            toggle.stateDescription = if (breakdownOpen) "已展開" else "已收合"
            refreshJump?.invoke()
        }
        if (large) {
            toggle = ui.button(strip, "", if (veryLarge) Tone.CHIP else Tone.TEXT) {
                breakdownOpen = !breakdownOpen
                updateBreakdown()
            }.apply {
                caption = this
                layoutParams = if (veryLarge) ui.lp(0, weight = 1f) else wrap()
                textSize = if (veryLarge) 13f else 14f
                setPadding(ui.dp(4), 0, ui.dp(4), 0)
            }
            summary.addView(CategoryBarView(this, colors), ui.lp(bottom = 8))
            if (total > 0) digest = categoryDigest(breakdown, parts, total, if (veryLarge) 1 else 2)
        } else {
            // One 48 dp control: the stacked bar with its words underneath.
            val block = ui.column(strip).apply {
                layoutParams = ui.lp(0, weight = 1f)
                minimumHeight = ui.dp(48); gravity = Gravity.CENTER_VERTICAL
                setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
                background = ui.ripple(null, 12f)
                isClickable = true; isFocusable = true
                setOnClickListener {
                    breakdownOpen = !breakdownOpen
                    updateBreakdown()
                }
            }
            toggle = block
            val line = ui.horizontal(block, 8).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
            line.addView(CategoryBarView(this, colors), ui.lp(0, weight = 1f))
            caption = ui.text(line, "", 13f, Palette.ACCENT_DARK, bold = true).apply { layoutParams = wrap() }
            val roomy = resources.configuration.run { screenWidthDp / fontScale >= 400f }
            if (total > 0) digest = categoryDigest(block, parts, total, if (roomy) 3 else 2).apply {
                isScreenReaderFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                (layoutParams as LinearLayout.LayoutParams).apply { topMargin = ui.dp(3); bottomMargin = 0 }
            }
        }
        updateBreakdown()
        val jump = ui.button(strip, "到首張", if (veryLarge) Tone.TONAL else Tone.TEXT) {}.apply {
            layoutParams = if (large) ui.lp(0, weight = 1f) else wrap()
            textSize = 14f
            setPadding(ui.dp(4), 0, ui.dp(4), 0)
        }
        breakdown.addView(summary, ui.lp(bottom = 8))
        colors.forEachIndexed { index, (color, duration) ->
            val name = label(parts[index].first)
            val share = categoryShare(duration, total)
            val item = ui.horizontal(summary, 8).apply {
                isScreenReaderFocusable = true
                contentDescription = "$name，${TimelineMath.duration(duration)}，占 $share"
            }
            item.addView(ui.swatch(color, 14))
            ui.text(item, name, 14f).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                .layoutParams = ui.lp(0, weight = 1f, top = 4, bottom = 4)
            ui.text(item, TimelineMath.duration(duration) + if (large) "" else " · $share", 14f, Palette.MUTED)
                .apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }.layoutParams = wrap()
        }
        val byCategory = parts.toMap()
        val raw = list.groupBy { it.getString("category") }.mapValues { (_, rows) ->
            intervals(rows).sumOf { it.end - it.start }
        }
        val overlap = raw.values.sum() - tracked
        if (overlap > 0L) {
            val affected = raw.keys.filter { raw.getValue(it) > (byCategory[it] ?: 0L) }.singleOrNull()
            val prefix = affected?.let { "${label(it)}計入 ${visibleTime(TimelineMath.duration(byCategory[it] ?: 0L))}，扣除" } ?: "已扣除"
            val deduction = if (veryLarge && affected != null) {
                val kept = byCategory[affected] ?: 0L
                "${label(affected)}計入 ${if (kept == 0L) "0 分" else visibleTime(TimelineMath.duration(kept))}\n扣除重疊"
            } else "${prefix}重疊"
            overlapNote = ui.meta(breakdown, "$deduction ${visibleTime(TimelineMath.duration(overlap))}", bottom = 4).apply {
                visibility = if (breakdownOpen) View.GONE else View.VISIBLE
            }
            for ((id, ms) in raw) {
                val kept = byCategory[id] ?: 0L
                if (ms > kept) ui.meta(summary, "${label(id)} ${TimelineMath.duration(ms)}，扣除重疊 ${TimelineMath.duration(ms - kept)}，計入 ${if (kept == 0L) "0 分" else TimelineMath.duration(kept)}。", top = 4)
            }
            val rule = ui.meta(null, "重疊時段只算一次，依序採用手動修正、畫面記錄、摘要、App 使用時段。同級時採用較晚開始的活動。")
            rule.visibility = View.GONE
            ui.button(summary, "如何計算重疊？ ▾", Tone.TEXT) {
                rule.visibility = if (rule.visibility == View.GONE) View.VISIBLE else View.GONE
                (it as Button).text = if (rule.visibility == View.VISIBLE) "收合計算方式 ▴" else "如何計算重疊？ ▾"
            }
            summary.addView(rule, ui.lp())
        }
        val now = System.currentTimeMillis()
        val detail = if (large) summary else breakdown
        with(breakdown) {
            val recent = list.any { ReplayFrames.window(it, now) != null }
            // Only a finished phone scan can establish absence. The
            // provisional list intentionally contains no playback hints.
            if ((offline || !recent) && data.optBoolean("phone_scan_complete")) {
                val onPhone = list.count { it.optBoolean("phone_replay") }
                if (offline && recent) {
                    val settings = RecordingSettings(this@MainActivity)
                    if (onPhone == 0) ui.meta(this, TimelineReading.noPhoneReplay(settings.localReplay), top = 2)
                    else if (!settings.localReplay) ui.meta(this, "待傳畫面可直接播放。新截圖上傳後預設不留在手機。", top = 2)
                    if (!settings.localReplay) ui.button(this, "設定離線回放", Tone.TEXT) {
                        if (!busy && !settings.localReplay) toggleLocalReplay(settings, cancel = {}) { home() }
                    }.layoutParams = wrap()
                } else TimelineReading.noReplayNote(list.size, onPhone)?.let { ui.meta(this, it, top = 2) }
            }
        }
        val periods = intervals(list)
        if (periods.isNotEmpty()) {
            val first = periods.minOf { it.start }
            val last = periods.maxOf { it.end }
            ui.meta(summary, "首筆 ${clock(first)} · 末筆結束 ${clock(last)}", bottom = 4)
        }
        if (large) ui.meta(summary, "共 ${list.size} 筆，空白時段不代表沒有活動。", bottom = 4)
        attachCaptureStatus(detail, top = if (large) 6 else 0)
        return jump
    }

    private fun categoryShare(ms: Long, total: Long): String {
        val percent = (ms.toDouble() / total.coerceAtLeast(1) * 100).roundToInt()
        return if (percent == 0 && ms > 0) "<1%" else "$percent%"
    }

    /** The stacked bar in words, so the collapsed summary never relies on color alone. */
    private fun categoryDigest(parent: ViewGroup, parts: List<Pair<String, Long>>, total: Long, count: Int): View {
        val top = parts.take(count)
        val rest = parts.size - top.size
        return ui.flow(parent, 10).apply {
            isScreenReaderFocusable = true
            contentDescription = "主要分類：" + top.joinToString("、") { (id, ms) -> "${label(id)} ${categoryShare(ms, total)}" } +
                if (rest > 0) "，另有 $rest 類" else ""
            for ((id, ms) in top) ui.text(this, "", 13f).apply {
                // Names can be 40 characters long; the share must stay visible.
                val name = TextUtils.ellipsize(label(id), paint, ui.sp(104f), TextUtils.TruncateAt.END)
                text = "$name ${categoryShare(ms, total)}"
                setCompoundDrawablesRelativeWithIntrinsicBounds(ui.swatchShape(colorFor(id), 12), null, null, null)
                compoundDrawablePadding = ui.dp(4)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }.layoutParams = wrap()
            if (rest > 0) ui.meta(this, "另 $rest 類").apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                .layoutParams = wrap()
        }
    }

    private fun timelineContent(slot: LinearLayout, list: List<JSONObject>, jumpToActivity: Boolean, preview: Boolean, jump: Button, kept: Map<String, Long>) {
        val present = list.map { it.getString("category") }.distinct()
        // A category total belongs to a specific card only when it is the sole card of that category.
        val categoryCounts = list.groupingBy { it.getString("category") }.eachCount()
        val compact = resources.configuration.run { screenWidthDp >= 350 && fontScale <= 1.2f }
        val tools = ui.horizontal(slot, 8)
        if (compact) {
            val modes = ui.column(tools).apply { layoutParams = ui.lp(0, weight = 1f) }
            ui.segmented(modes, listOf("清單", "時間表"), if (timelineList) 0 else 1, "時間軸呈現方式") {
                timelineList = it == 0
                home()
            }
        } else {
            val target = if (timelineList) "時間表" else "清單"
            ui.button(tools, if (resources.configuration.fontScale > 2f) "看$target" else "切至$target", Tone.CHIP) {
                timelineList = !timelineList
                home()
            }.apply {
                setPadding(0, ui.dp(4), 0, ui.dp(4))
                textSize = 13f
                layoutParams = ui.lp(0, weight = if (resources.configuration.fontScale > 2f) 1.25f else 1.15f)
                contentDescription = "目前為${if (timelineList) "清單" else "時間表"}，切換至$target"
            }
        }
        if (categoryFilter.let { it != null && it !in present }) categoryFilter = null
        (tools.layoutParams as LinearLayout.LayoutParams).bottomMargin = ui.dp(6)
        lateinit var filter: Button
        val from = TimelineMath.dayStart(day, zone)
        val to = TimelineMath.dayStart(day.plusDays(1), zone)
        val axis = DayTimelineView(this).apply { tag = "day-axis" }
        val content = ui.column(slot)
        var shown = emptyList<JSONObject>()
        val hourMs = 3_600_000L
        val allHours = (generateSequence(from) { (it + hourMs).takeIf { next -> next < to } } + sequenceOf(to)).toList()
        // A morning without records would otherwise fill the whole first screen with empty lines.
        val hours = TimelineMath.recordedHours(allHours, intervals(list))
        fun unrecorded(start: Long, end: Long) = "${clock(start)}–${if (end == to) "隔天 " else ""}${clock(end)} 未記錄"
        for (at in hours) {
            val tick = ui.text(null, clock(at), 13f, Palette.MUTED).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                contentDescription = if (at == to) "隔天 ${clock(at)}" else clock(at)
                isAccessibilityHeading = true
                if (at < to) setOnClickListener {
                    val rows = shown.filter { it.getLong("start_ms") < at + hourMs && it.getLong("end_ms") > at }
                    if (rows.isNotEmpty()) hourDetails(clock(at), rows)
                }
            }
            axis.addTick(at, tick)
        }
        fun draw() {
            shown = list.filter { categoryFilter == null || it.getString("category") == categoryFilter }
            val entries = shown.map(CardCapture::timelineEntry)
            // The list and the time grid must expose the same playable intervals, including app switches.
            // Keep the matched activity individually focusable without splitting other playback periods.
            val target = searchHitId ?: pendingCardFocus
            val groups = TimelineMath.displayGroups(entries).flatMap { members ->
                val cards = members.map(shown::get)
                if (target != null && cards.any { it.getString("id") == target }) cards.map { listOf(it) }
                else listOf(cards)
            }
            refreshJump = {
                jump.text = when {
                    groups.isEmpty() -> "0 張"
                    resources.configuration.fontScale > 1.3f -> "到首張"
                    breakdownOpen -> "首張 ↓ · 共 ${groups.size} 張"
                    else -> "共 ${groups.size} 張"
                }
            }
            refreshJump?.invoke()
            jump.isEnabled = groups.isNotEmpty()
            jump.contentDescription = "跳至第一張活動卡，共 ${groups.size} 張，包含 ${shown.size} 筆紀錄"
            var firstCard: View? = null
            jump.setOnClickListener {
                firstCard?.let { card ->
                    card.requestFocusFromTouch()
                    if (jump.isAccessibilityFocused) card.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
                    val bounds = android.graphics.Rect()
                    card.getDrawingRect(bounds)
                    scroll.offsetDescendantRectToMyCoords(card, bounds)
                    scroll.scrollTo(0, (bounds.top - ui.dp(8)).coerceAtLeast(0))
                }
            }
            filter.text = "${categoryFilter?.let(::label) ?: "全部分類"} ▾"
            filter.contentDescription = "依分類篩選，${filter.text}"
            if (!compact) {
                val prefix = categoryFilter?.let(::label)
                if (resources.configuration.fontScale > 2f) {
                    slot.findViewWithTag<TextView>("activity-count")?.text = "04:00 起算 · ${groups.size} 張"
                    filter.text = "${prefix ?: "全分類"}▾"
                } else filter.text = "${prefix ?: "全分類"} · ${groups.size} 張 ▾"
                filter.contentDescription = "依分類篩選，${categoryFilter?.let(::label) ?: "全部分類"}，共 ${groups.size} 張"
            }
            val windows = groups.map { cards ->
                TimelineMath.Interval(cards.first().getLong("start_ms").coerceAtMost(to - 1),
                    cards.maxOf { it.getLong("end_ms") })
            }
            content.removeAllViews()
            if (timelineList) {
                var divided = false
                var previousEnd = Long.MIN_VALUE
                val midnight = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                groups.forEachIndexed { index, cards ->
                    if (!divided && cards.first().getLong("start_ms") >= midnight) {
                        ui.groupLabel(content, "隔天凌晨")
                        divided = true
                    }
                    val start = cards.first().getLong("start_ms")
                    if (categoryFilter == null && index > 0 && start - previousEnd >= (if (groups.size <= 5) 60_000L else hourMs / 2))
                        ui.meta(content, "${clock(previousEnd)}–${clock(start)} 未記錄 ${visibleTime(TimelineMath.duration(start - previousEnd))}", bottom = 8).gravity = Gravity.CENTER
                    previousEnd = maxOf(previousEnd, cards.maxOf { it.getLong("end_ms") })
                    val only = cards.singleOrNull()?.getString("category")
                    val credited = if (only != null && categoryCounts[only] == 1) kept[only] ?: 0L else null
                    val card = timelineBlock(cards, credited)
                    if (index == 0) firstCard = card
                    if (compact) {
                        ui.timelineRow(content, card, cards.map { it.getString("category") }.distinct().map(::colorFor), index == 0, index == groups.lastIndex)
                    } else content.addView(card, ui.lp(bottom = 8))
                }
                if (categoryFilter == null) ui.meta(content, "空白時段沒有記錄，不代表沒有活動。", top = 6).gravity = Gravity.CENTER
            } else {
                val blocks = groups.map { timelineBlock(it) }
                firstCard = blocks.firstOrNull()
                axis.setBlocks(windows, blocks)
                if (hours.first() > from) ui.meta(content, unrecorded(from, hours.first()), top = 4)
                content.addView(axis, ui.lp())
                // Hours that have not happened yet are not a gap in the record.
                if (hours.last() < to && to <= System.currentTimeMillis()) ui.meta(content, unrecorded(hours.last(), to), bottom = 4)
            }
            if (shown.isEmpty()) ui.empty(content, "這個分類沒有活動卡", "其他分類仍有記錄。", "顯示全部分類") { categoryFilter = null; draw() }
        }
        filter = ui.button(tools, "", Tone.CHIP) {
            val options = listOf<String?>(null) + present
            dialog().setTitle("顯示哪個分類")
                .setSingleChoiceItems(options.map { it?.let(::label) ?: "全部" }.toTypedArray(), options.indexOf(categoryFilter).coerceAtLeast(0)) { d, which ->
                    categoryFilter = options[which]; d.dismiss(); draw()
                }.setNegativeButton("取消", null).showSecure()
        }.apply {
            layoutParams = if (compact) ui.lp(ui.dp(120)) else ui.lp(0, weight = 1f)
            if (compact) setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(6))
            else { setPadding(0, ui.dp(4), 0, ui.dp(4)); textSize = 13f }
        }
        draw()
        if (!timelineList && jumpToActivity && list.isNotEmpty() && page.indexOfChild(slot) >= 0) {
            val anchor = if (day == journalDay()) list.last() else list.first()
            val start = anchor.getLong("start_ms")
            val hour = from + ((start - from).coerceAtLeast(0) / hourMs) * hourMs
            val token = generation
            axis.post {
                if (token == generation && axis.isAttachedToWindow && scroll.scrollY == 0) {
                    scroll.scrollTo(0, slot.top + content.top + axis.top + axis.y(hour) - ui.dp(24))
                }
            }
        }
        if (jumpToActivity && !preview) restoreReadingPosition()
    }

    private fun timelineIcon(app: String, category: String): Bitmap? {
        if (app.isBlank()) return null
        appIcons.get(app)?.let { return it }
        fallbackIcons.get(app)?.let { return it }
        val size = ui.dp(18)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Palette.tint(appColor(app, category), .25f)
        val radius = ui.dp(5).toFloat()
        canvas.drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), radius, radius, paint)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = size * .64f
        paint.color = Palette.INK
        val name = appNames.name(app)
        canvas.drawText(name.substring(0, name.offsetByCodePoints(0, 1)),
            size / 2f, (size - paint.ascent() - paint.descent()) / 2f, paint)
        fallbackIcons.put(app, bitmap)
        return bitmap
    }

    /** Colors along a merged card, each ending at its fraction of the period. Time without a record stays neutral. */
    private fun categoryShares(cards: List<JSONObject>, start: Long, end: Long): List<Pair<Float, Int>> {
        fun fraction(at: Long) = ((at - start).toDouble() / (end - start).coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
        val shares = mutableListOf<Pair<Float, Int>>()
        var reached = start
        for ((span, color) in cards.flatMap { card -> CardCapture.intervals(card).map { it to colorFor(card.getString("category")) } }.sortedBy { it.first.start }) {
            if (span.end <= reached) continue
            if (span.start > reached) shares += fraction(span.start) to Palette.BORDER
            shares += fraction(span.end) to color
            reached = span.end
        }
        if (reached < end) shares += 1f to Palette.BORDER
        return shares
    }

    private fun timelineBlock(cards: List<JSONObject>) = timelineBlock(cards, null)

    private fun timelineBlock(cards: List<JSONObject>, credited: Long?): View {
        val first = cards.first()
        val single = cards.size == 1
        val start = first.getLong("start_ms")
        val end = cards.maxOf { it.getLong("end_ms") }
        val apps = cards.map { it.optString("app") }.distinct()
        val app = apps.singleOrNull().orEmpty()
        val names = apps.take(2).joinToString("、", transform = appNames::name)
        val title = when {
            single -> cardTitle(first)
            cards.map(::cardTitle).distinct().size == 1 -> cardTitle(first)
            // What was done reads better than the app name, which repeats on every card of a busy day.
            else -> cardTitle(cards.maxBy { card -> CardCapture.intervals(card).sumOf { it.end - it.start } })
        }
        val otherTitles = if (single) 0 else cards.map(::cardTitle).distinct().size - 1
        val shownTitle = if (otherTitles > 0) "$title，另\u00a0$otherTitles\u00a0項" else title
        val kinds = cards.map { it.getString("category") }.distinct()
        val category = kinds.singleOrNull()
        val summary = if (single) cardSummary(first) else cards.map(::cardTitle).distinct().filter { it != title }.let { others ->
            if (others.isEmpty()) "" else "另有：" + others.take(2).joinToString("、") + if (others.size > 2) "等 ${others.size} 項" else ""
        }
        // Line 2 (component 4): time · duration, category chip and exception badges only. The app name
        // stays in the detail and the accessibility label.
        val badgeList = if (single) badges(first) else listOfNotNull(
            if (cards.any { it.optBoolean("pending_context") }) "AI 整理中" else if (cards.any { it.optBoolean("protected_screen") }) "受保護畫面" else null,
            "待同步".takeIf { cards.any { it.optBoolean("pending_edit") } },
        )
        val time = if (single) {
            val raw = cardTime(first, withContinuation = false)
            val duration = CardCapture.intervals(first).sumOf { it.end - it.start }
            if (credited != null && credited < duration) {
                val amount = if (credited == 0L) "0 分" else TimelineMath.duration(credited)
                "$raw · 扣除重疊 ${TimelineMath.duration(duration - credited)}，計入 $amount"
            } else raw
        } else "${clock(start)}–${clock(end)} · 已記錄 ${CardCapture.duration(TimelineMath.covered(intervals(cards)))} · ${cards.size} 筆"
        val chip = category?.takeUnless { it == "unsorted" }
        // The count comes first, so shortening a long name never hides that the card is mixed.
        val mixed = if (kinds.size < 2) null else "混合 ${kinds.size} 類：" + kinds.take(2).joinToString("、") {
            val name = label(it)
            if (name.length > 6) RecordingRules.cap(name, 5) + "…" else name
        } + if (kinds.size > 2) "等" else ""
        val spokenCategory = if (mixed != null) "混合 ${kinds.size} 類：${kinds.joinToString("、") { label(it) }}" else chip?.let(::label)
        val phoneReplay = cards.any { it.optBoolean("phone_replay") }
        // Only an in-progress phone pass can offer this action. A tap runs
        // the normal scoped lookup immediately, without claiming a match or
        // disclosing any unverified queue filename or destination.
        val scanning = loaded?.opt("phone_scan_complete") == false &&
            end > System.currentTimeMillis() - RecordingRules.CONTEXT_TTL && cards.any { !it.optBoolean("protected_screen") }
        val checking = !phoneReplay && scanning
        val firstPicture = cards.minOf { it.optLong("phone_first_ms", Long.MAX_VALUE) }
        val lastPicture = cards.maxOf { it.optLong("phone_last_ms", Long.MIN_VALUE) }
        // Only a completed local lookup has both bounds. A provisional first hit
        // is enough to play, but cannot establish the extent of the replay.
        val scope = if (single) first else CardCapture.periodScope(cards, "時段 ${clock(start)}–${clock(end)}")
        val offline = loaded?.optBoolean("offline") == true
        fun offlineRange(confirmedGap: Boolean = false): Pair<String?, String?> = when {
            checking -> "確認回放中" to null
            !offline -> null to null
            firstPicture == lastPicture -> "離線畫面 ${sourceClock(firstPicture)}" to null
            firstPicture < lastPicture -> {
                val firstTime = sourceClock(firstPicture)
                val lastTime = sourceClock(lastPicture)
                val sparse = CardCapture.sparsePeriod(cards, firstPicture, lastPicture)
                val gap = confirmedGap || cards.any { it.optBoolean("phone_time_gap") } || (single && first.optBoolean("phone_gap")) ||
                    (scope != null && CardCapture.hasReplayGap(scope, firstPicture, lastPicture))
                val label = when {
                    sparse -> "離線畫面較少"
                    gap -> "離線有空檔"
                    else -> "離線畫面"
                }
                val bounds = "$label，最早 $firstTime，最晚 $lastTime"
                // Keep the capture times visible when the range is clipped.
                val visible = if (firstPicture / 60_000 == start / 60_000 && lastPicture / 60_000 == (end - 1) / 60_000)
                    if (sparse || gap) label else "有離線畫面"
                else "$label ${TimelineReading.phoneReplaySpan(firstTime, lastTime)}"
                visible to bounds
            }
            !phoneReplay && loaded?.optBoolean("phone_scan_complete") == true &&
                cards.any { it.optBoolean("has_replay") && ReplayFrames.window(it, System.currentTimeMillis()) != null } ->
                "離線無畫面" to null
            else -> null to null
        }
        val (replayRange, bounds) = offlineRange()
        val spokenRange = bounds ?: replayRange
        fun metadata(range: String?) = (listOfNotNull(time, spokenCategory, range) + badgeList).joinToString(" · ")
        val appName = if (apps.size > 1) "${names}${if (apps.size > 2) "等 ${apps.size} 個 App" else ""}"
            else app.takeIf { it.isNotBlank() }?.let(appNames::name)?.takeIf { it != title }
        // Short label: the full summary stays in the detail sheet, which every card opens.
        fun describe(range: String?) = TimelineReading.cardDescription(shownTitle, appName, metadata(range), summary, listOf("開啟活動詳情"))
        val categoryColor = category?.let(::colorFor) ?: MIXED_CATEGORY
        val fill = if (timelineList) Palette.PAPER else Palette.tint(categoryColor, .20f)
        val stripe = categoryColor
        val surface = if (timelineList) ui.shape(fill, 16f, Palette.BORDER)
            else LayerDrawable(arrayOf(if (mixed == null) ui.shape(stripe, 9f) else ui.stripes(categoryShares(cards, start, end), 9f), InsetDrawable(ui.shape(fill, 7f), ui.dp(4), 0, 0, 0)))
        return ui.column(null).apply card@{
            tag = "card:${first.getString("id")}"
            background = ui.cardRipple(surface, if (timelineList) 16f else 9f)
            setPadding(ui.dp(13), ui.dp(8), ui.dp(10), ui.dp(8))
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            contentDescription = describe(spokenRange)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            // Text on the left, playback on the right. The two areas have separate targets.
            val face = ui.horizontal(this, 8).apply { gravity = Gravity.TOP }
            val texts = ui.column(face).apply { layoutParams = ui.lp(0, weight = 1f) }
            val row = ui.horizontal(texts, 6)
            val enlarged = timelineList && resources.configuration.fontScale > 1.3f
            if (resources.configuration.fontScale <= 1.3f) timelineIcon(app, category ?: "unsorted")?.let { bitmap ->
                row.addView(ImageView(this@MainActivity).apply {
                    setImageBitmap(bitmap)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(ui.dp(17), ui.dp(17)))
            }
            ui.text(row, "$shownTitle\u00a0›", 16f, bold = true).apply {
                layoutParams = ui.lp(0, weight = 1f)
                maxLines = if (enlarged && resources.configuration.fontScale <= 2f) 3 else 2
                ellipsize = TextUtils.TruncateAt.END
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val remoteReplay = loaded?.optBoolean("offline") != true && loaded?.optBoolean("local_preview") != true &&
                cards.any { it.optBoolean("has_replay", !it.optBoolean("local_record")) }
            val playable = phoneReplay || (scope != null && remoteReplay && ReplayFrames.window(scope, System.currentTimeMillis()) != null)
            // Retain the period, category and any warnings while the player replaces the preview.
            val preview = mutableListOf<View>()
            var availability: TextView? = null
            ui.flow(texts, 6).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                (layoutParams as LinearLayout.LayoutParams).apply { topMargin = ui.dp(2); bottomMargin = 0 }
                val fields = when {
                    time.contains(" · 扣除重疊") -> time.split(" · 扣除重疊", limit = 2).let { listOf(it.first(), "扣除重疊${it.last()}") }
                    enlarged -> time.split(" · ")
                    else -> listOf(time)
                }
                for ((index, part) in fields.withIndex()) ui.text(this, visibleTime(part), 13f, if (index == 0) Palette.ACCENT_DARK else Palette.MUTED, bold = index == 0).apply {
                    if (index > 0) setPadding(ui.dp(6), 0, 0, 0)
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                if (mixed != null) categoryChip(this, mixed, MIXED_CATEGORY)
                else if (chip != null) categoryChip(this, chip)
                if (replayRange != null) preview += ui.badge(this, replayRange).also { availability = it }
                badgeList.forEach { ui.badge(this, it, badgeKind(it)) }
            }
            if (summary.isNotBlank()) preview += ui.text(this, summary, 14f, Palette.MUTED, top = 4).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            setOnClickListener {
                if (busy) return@setOnClickListener
                inlineReplay?.pauseForDetails()
                if (single) cardDetail(first) else hourDetails("${clock(start)}–${clock(end)}", cards)
            }
            if (scope != null && (checking || playable)) {
                val action = if (checking) "查找並播放這個時段的回放" else "播放時段回放"
                // Large text, or a narrow schedule column, needs the full width for the title and time.
                val below = resources.configuration.run { fontScale > 1.3f || (!timelineList && screenWidthDp < 360) }
                val play = ui.button(if (below) this else face, "回放", Tone.TONAL) {}.apply {
                    tag = "${this@card.tag}:play"
                    layoutParams = wrap().apply { if (below) topMargin = ui.dp(6) }
                    textSize = 14f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    compoundDrawablePadding = ui.dp(4)
                    setPadding(ui.dp(12), 0, ui.dp(14), 0)
                }
                bindPeriodReplay(this, play, "${clock(start)}–${clock(end)}", action, scope, remoteReplay, preview, scanning, phoneReplay) { result ->
                    // Use the scoped index from playback only on this card.
                    // No extra reads or changes to the journal snapshot.
                    if (result == ReplayPlayer.PhoneResult.UNREADABLE) {
                        availability?.text = "上次無法讀取"
                        contentDescription = describe("上次無法讀取")
                    } else {
                        val (range, spoken) = offlineRange(confirmedGap = result == ReplayPlayer.PhoneResult.GAP)
                        availability?.text = range
                        contentDescription = describe(spoken ?: range)
                    }
                }
            }
        }
    }

    /**
     * Playback for one card. [play] opens and collapses the player in place; the card itself keeps
     * opening the details. [period] and [playAction] form the spoken label of [play].
     */
    private fun bindPeriodReplay(card: LinearLayout, play: Button, period: String, playAction: String,
                                 scope: JSONObject, includeRemote: Boolean,
                                 preview: List<View>, scanning: Boolean, phoneReplay: Boolean,
                                 updateAvailability: (ReplayPlayer.PhoneResult) -> Unit) {
        val host = ui.column(null)
        var phoneResult: ReplayPlayer.PhoneResult? = null
        var refreshParts: (() -> Unit)? = null
        var selectedPart: Int? = null
        var active: ReplayPlayer? = null
        // Reading position before the first open, so collapsing returns to where the reader started.
        var originY = -1
        fun indices(name: String): Set<Int> = scope.optJSONArray(name)?.let { list ->
            (0 until list.length()).map { list.optInt(it, -1) }.toSet()
        }.orEmpty()
        val phone = indices("phone_parts").toMutableSet()
        val remote = if (includeRemote) indices("replay_parts") else emptySet()
        val parts = CardCapture.replayParts(scope)
        val offlineCard = parts.isEmpty() && phoneReplay && !includeRemote && !scanning
        /** Label of [play]. [choice] names the range or position a tap will start from, when it is known. */
        fun paintPlay(choice: String? = null) {
            val open = active != null
            // The open player has its own close button. Beside the text, keep the space so the title does not wrap again.
            // On its own row, or when another button had already replaced this one, there is no space to keep.
            play.visibility = when {
                !open -> View.VISIBLE
                play.parent === card || play.visibility == View.GONE -> View.GONE
                else -> View.INVISIBLE
            }
            val retry = phoneResult == ReplayPlayer.PhoneResult.UNREADABLE
            play.text = when {
                open -> "收合"
                retry -> "重試"
                choice?.contains("續播") == true -> "續播"
                else -> "回放"
            }
            play.setCompoundDrawablesRelative(scaled(if (open) R.drawable.ic_close else if (retry) R.drawable.ic_restart else R.drawable.ic_play,
                16, Palette.ACCENT_DARK), null, null, null)
            play.contentDescription = when {
                open -> "收合時段回放，$period"
                retry -> "$period，重試播放時段回放"
                choice == null -> "$period，$playAction"
                playAction == "播放時段回放" -> "$period，$choice"
                else -> "$period，$playAction，$choice"
            }
        }
        fun periodDigest() = replayKey(scope.getLong("start_ms"), scope.getLong("end_ms"), scope)
        if (offlineCard && lastUnreadablePeriod != null && lastUnreadablePeriod == periodDigest()) {
            phoneResult = ReplayPlayer.PhoneResult.UNREADABLE
            updateAvailability(ReplayPlayer.PhoneResult.UNREADABLE)
        }
        fun available(cutoff: Long) = parts.indices.filter { i ->
            i in phone || (i in remote && parts[i].end > cutoff)
        }
        fun partRange(i: Int) = JSONObject(scope.toString()).put("start_ms", parts[i].start).put("end_ms", parts[i].end)
            .put("replay_part_index", i).put("replay_part_origin", scope.getLong("start_ms"))
        fun open(range: JSONObject, trigger: View, restored: ReplayPlayer.Reopen? = null,
                 alternatives: List<Int> = emptyList(), tried: Set<Int> = emptySet()) {
            if (!host.isAttachedToWindow || busy) return
            val start = range.getLong("start_ms")
            val end = range.getLong("end_ms")
            val returnY = if (active != null && originY >= 0) originY else scroll.scrollY
            originY = returnY
            val token = generation
            val returnAccessibilityFocus = trigger.isAccessibilityFocused ||
                getSystemService(android.view.accessibility.AccessibilityManager::class.java).isTouchExplorationEnabled
            val keyboardFocus = trigger.isFocused
            // One replay for the period: the phone's and the server's moments on one timeline.
            reopenPeriod = null
            val periodDay = if (!range.has("replay_part_index") && CardCapture.timelineEntry(range).canGroup)
                ReplayPeriodDay(credentials?.let(JournalQueue::destination), TimelineMath.dayStart(day, zone)) else null
            // The card's availability snapshot can outlive a queue acknowledgement
            // or archive eviction. Only an implicit choice may move to another part.
            val connection = credentials
            val selected = range.optInt("replay_part_index", -1)
            fun switchPart(next: Int, automatic: Boolean) {
                val attempted = tried + selected
                val remaining = if (automatic && attempted.size + 1 < MAX_AUTOMATIC_PARTS) alternatives - next else emptyList()
                open(partRange(next), trigger, alternatives = remaining, tried = attempted)
            }
            lateinit var browser: ReplayPlayer
            browser = replayPlayer(start, end, range, periodDay = periodDay,
                onLocalMiss = if (alternatives.isEmpty()) null else { store, target, deleted ->
                    val next = store.firstAvailablePart(scope, parts, alternatives, target, deleted)
                    runOnUiThread {
                        if (active === browser && token == generation && credentials == connection &&
                            visible && !busy && host.isAttachedToWindow && browser.awaitingFirstPlay()) {
                            phone.remove(range.getInt("replay_part_index"))
                            refreshParts?.invoke()
                            if (next != null) switchPart(next, automatic = true)
                        }
                    }
                })
            // A readable header can outlive the pixels. Never send a
            // failed opening back to a range already tried by this tap.
            if (selected in parts.indices) {
                val other = parts.indices.firstOrNull { it != selected && it !in tried && it in phone }
                if (other != null) {
                    val label = "改播 ${clock(parts[other].start)}–${clock(parts[other].end)}"
                    browser.offerOtherPart(label) {
                        if (active === browser && token == generation && credentials == connection && visible)
                            switchPart(other, automatic = false)
                    }
                }
                if (alternatives.isNotEmpty()) browser.recoverOpening(find = {
                    val store = LocalReplay(PrivateFiles(this), legacyIndex)
                    val target = connection?.let(JournalQueue::destination)
                    val deleted = target?.let { store.deleted(it, System.currentTimeMillis()) }.orEmpty()
                    store.firstAvailablePart(scope, parts, alternatives, target, deleted) { ref, part ->
                        // A small decode is only a selection hint. The new
                        // player rechecks the range before showing any pixels.
                        runCatching {
                            store.picture(ref, target, part.start, part.end, scope, System.currentTimeMillis(), 96)
                                ?.also { it.recycle() } != null
                        }.getOrDefault(false)
                    }
                }) { next ->
                    if (active === browser && token == generation && credentials == connection && visible)
                        switchPart(next, automatic = true)
                }
            }
            if (restored != null) browser.reopen(restored)
            replayDialog?.dismiss()
            active = browser
            selectedPart = selected.takeIf { it in parts.indices }
            refreshParts?.invoke()
            replayDialog = browser
            inlineReplay = browser
            updateBackHandler()
            paintPlay()
            preview.forEach { it.visibility = View.GONE }
            browser.showIn(host, onZoomMode = { enlarged ->
                if (generation == token && inlineReplay === browser && inlineZoomed != enlarged) {
                    replayScrollGuard?.invoke(null)
                    inlineZoomed = enlarged
                    header.visibility = if (enlarged) View.GONE else View.VISIBLE
                    timelineDateBar.visibility = header.visibility
                    applyBottomInsets()
                }
            }) {
                if (inlineReplay === browser && inlineZoomed) {
                    inlineZoomed = false
                    header.visibility = View.VISIBLE
                    timelineDateBar.visibility = View.VISIBLE
                    applyBottomInsets()
                }
                if (replayDialog === browser) replayDialog = null
                if (inlineReplay === browser) { inlineReplay = null; updateBackHandler() }
                active = null
                host.removeAllViews()
                preview.forEach { it.visibility = View.VISIBLE }
                if (offlineCard && credentials == connection && token == generation) {
                    browser.phoneResult()?.let { result ->
                        if (result == ReplayPlayer.PhoneResult.UNREADABLE) lastUnreadablePeriod = periodDigest()
                        else if (lastUnreadablePeriod != null && lastUnreadablePeriod == periodDigest()) lastUnreadablePeriod = null
                        phoneResult = result
                        updateAvailability(result)
                    }
                }
                paintPlay()
                if (phoneResult != ReplayPlayer.PhoneResult.UNREADABLE) refreshParts?.invoke()
                scroll.post {
                    if (token == generation && host.isAttachedToWindow && active == null) {
                        originY = -1
                        scroll.scrollTo(0, returnY)
                        // Finishing the day scan can swap the control that opened the player for the other one.
                        val origin = sequenceOf(trigger, card.findViewWithTag<View>("${card.tag}:primary"), play)
                            .firstOrNull { it?.isShown == true } ?: card
                        origin.requestFocusFromTouch()
                        refreshAfterReplay()
                        // The collapse and any deferred timeline refresh both change the view tree.
                        // Restore accessibility focus on the laid-out card, including its replacement.
                        if (returnAccessibilityFocus) scroll.postOnAnimation {
                            if (token == generation && inlineReplay == null) {
                                val target = if (origin.isShown) origin else scroll.findViewWithTag<View>(origin.tag)
                                    ?.takeIf { it.isShown } ?: scroll.findViewWithTag<View>(card.tag)
                                target?.let(::announceHeading)
                            }
                        }
                    }
                }
            }
            // Move keyboard or accessibility focus into the panel when opened from a play control.
            if (keyboardFocus || returnAccessibilityFocus) host.post {
                if (token == generation && active === browser && host.requestFocus(View.FOCUS_DOWN) && returnAccessibilityFocus)
                    host.findFocus()?.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
            }
            // Bring the whole card (its lines 1-3 plus the panel) under the date bar so
            // the screenshot and its controls start in the first viewport.
            scroll.post {
                if (token == generation && active === browser && card.isAttachedToWindow) {
                    val bounds = android.graphics.Rect()
                    card.getDrawingRect(bounds)
                    scroll.offsetDescendantRectToMyCoords(card, bounds)
                    val cardTop = (bounds.top - ui.dp(8)).coerceAtLeast(0)
                    // Where our own smooth scroll ends (ScrollView clamps to its range the same way).
                    var requested = 0
                    var reached = false
                    fun follow(y: Int) {
                        val range = maxOf(0, (scroll.getChildAt(0)?.height ?: 0) - (scroll.height - scroll.paddingTop - scroll.paddingBottom))
                        requested = y.coerceIn(0, range)
                        reached = scroll.scrollY == requested
                        if (returnAccessibilityFocus || !android.animation.ValueAnimator.areAnimatorsEnabled()) scroll.scrollTo(0, y)
                        else scroll.smoothScrollTo(0, y)
                        // smoothScrollTo can jump synchronously (within 250 ms of the last scroll);
                        // record that our own target is already reached.
                        if (scroll.scrollY == requested) reached = true
                    }
                    follow(cardTop)
                    // With large text the panel can be taller than the viewport: once the control
                    // row (倒退／播放／快轉／速度／全螢幕) exists, it must end clear of the bottom navigation.
                    // The row is built after the screenshot index loads, so wait for it.
                    val until = android.os.SystemClock.uptimeMillis() + 5_000
                    var applied = cardTop
                    var stopped = false
                    lateinit var guard: (Int?) -> Unit
                    val listener = object : View.OnLayoutChangeListener {
                        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                            if (stopped || returnAccessibilityFocus || token != generation || active !== browser || android.os.SystemClock.uptimeMillis() > until) {
                                stopped = true
                                host.removeOnLayoutChangeListener(this)
                                if (replayScrollGuard === guard) replayScrollGuard = null
                                return
                            }
                            // The panel keeps growing while the screenshot loads; re-check on every
                            // layout for a few seconds and only ever scroll further down.
                            val control = TimelineReading.lowestControl(host) ?: return
                            host.post {
                                if (stopped || token != generation || active !== browser || !control.isAttachedToWindow) return@post
                                val row = android.graphics.Rect()
                                control.getDrawingRect(row)
                                scroll.offsetDescendantRectToMyCoords(control, row)
                                // Visible bottom = the lower of the scroll view's bottom and the navigation
                                // bar's top on screen (the bar can overlap the list at large text sizes).
                                val scrollTop = IntArray(2).also(scroll::getLocationOnScreen)[1]
                                val navTop = if (navBar.visibility == View.VISIBLE) IntArray(2).also(navBar::getLocationOnScreen)[1] else Int.MAX_VALUE
                                val visibleHeight = minOf(scroll.height, navTop - scrollTop)
                                val needed = row.bottom + ui.dp(if (resources.configuration.fontScale > 2f) 4 else 12) - visibleHeight
                                if (needed > applied) { applied = needed; follow(needed) }
                            }
                        }
                    }
                    // A drag, or any scroll once our own target was reached, is the reader's: stop following.
                    guard = { y ->
                        if (y == null || (reached && y != requested)) {
                            stopped = true
                            host.removeOnLayoutChangeListener(listener)
                            if (replayScrollGuard === guard) replayScrollGuard = null
                        } else if (y == requested) reached = true
                    }
                    replayScrollGuard = guard
                    host.addOnLayoutChangeListener(listener)
                    host.requestLayout()
                }
            }
        }
        fun restoreIfMatching(range: JSONObject, trigger: View) {
            val state = reopenPeriod?.takeUnless { it.standalone } ?: return
            if (state.key != replayKey(range.getLong("start_ms"), range.getLong("end_ms"), range)) return
            card.post {
                if (reopenPeriod === state && visible && !isDestroyed && replayDialog == null && card.isAttachedToWindow)
                    open(range, trigger, state)
            }
        }
        // A network connection cannot prove the journal is reachable. Show the
        // same immediate choice on the card that tapping it will actually open.
        data class Selection(val target: Int?, val resume: Boolean, val last: Int?, val alternatives: List<Int>)
        fun recentParts(now: Long) = parts.indices.filter { parts[it].end > now - RecordingRules.CONTEXT_TTL }
        fun select(now: Long, current: List<Int> = available(now - RecordingRules.RAW_TTL)): Selection {
            val cutoff = now - RecordingRules.RAW_TTL
            fun remembered(choices: List<Int>) = ReplayPlayer.rememberedPart(scope.getLong("start_ms"), parts, choices,
                eligible = { i, at -> i in phone || at > cutoff || (scanning && current.isEmpty()) }) { i ->
                replayKey(parts[i].start, parts[i].end, partRange(i))
            }
            // A published hit can disappear before the day scan verifies its
            // siblings. A main-card miss can still search those recent ranges.
            val recent = if (scanning) recentParts(now) else emptyList()
            if (scanning && current.isEmpty() && parts.isNotEmpty()) {
                // Preserve the segment key even before a phone match. The
                // ordinary local miss path verifies siblings before switching.
                val resume = remembered(recent)
                val target = resume ?: recent.firstOrNull()
                return Selection(target, resume != null, resume, recent.filter { it != target })
            }
            val local = current.filter { it in phone }
            val last = remembered(current)
            val resume = if (local.isEmpty() || last == null || last in phone) last else remembered(local)
            val target = resume ?: local.firstOrNull() ?: current.firstOrNull()
            val alternatives = if (scanning) recent else local
            return Selection(target, resume != null, last, alternatives.filter { it != target })
        }
        fun openPrimary(trigger: View) {
            val choice = select(System.currentTimeMillis())
            open(choice.target?.let(::partRange) ?: scope, trigger, alternatives = choice.alternatives)
        }
        paintPlay()
        val now = System.currentTimeMillis()
        val initial = available(now - RecordingRules.RAW_TTL)
        // A hit in one part does not finish the phone scan for its
        // siblings. Offer an explicit, scoped search without claiming
        // that any particular unverified range contains a picture.
        val unresolved = if (scanning) recentParts(now).filter { it !in initial } else emptyList()
        if (initial.isNotEmpty() || unresolved.isNotEmpty()) {
            val row = ui.flow(card, 6)
            fun rangeLabel(i: Int) = "${clock(parts[i].start)}–${clock(parts[i].end)}"
            fun connectionHint(i: Int) = if (i in phone) "" else " · 需連線"
            val primary = ui.button(row, "", Tone.CHIP, onClick = ::openPrimary).apply {
                tag = "${card.tag}:primary"
                setCompoundDrawablesRelative(scaled(R.drawable.ic_play, 14, Palette.ACCENT_DARK), null, null, null)
                compoundDrawablePadding = ui.dp(4)
            }
            fun canCheckPhone(index: Int?): Boolean {
                if (!scanning) return if (index == null) phone.isNotEmpty() else index in phone
                // A finished scan can rule out a queued picture only for the
                // exact visit. Changed bounds imply different part numbers.
                val day = afterReplay?.data?.takeIf { it.optBoolean("phone_scan_complete") } ?: return true
                val id = scope.optString("id").ifBlank { return true }
                val latest = cardsOf(day).singleOrNull {
                    it.optString("id") == id && it.optString("app") == scope.optString("app") &&
                        it.optLong("start_ms") == scope.getLong("start_ms") && it.optLong("end_ms") == scope.getLong("end_ms")
                }?.optJSONArray("phone_parts") ?: return true
                return if (index == null) latest.length() > 0 else (0 until latest.length()).any { latest.optInt(it) == index }
            }
            val chooser = ui.button(row, "選擇時段 ▾", Tone.CHIP) { trigger ->
                // Keep explicit selection separate from automatic recovery.
                // Even a provisional card offers every recent range here.
                val at = System.currentTimeMillis()
                val current = available(at - RecordingRules.RAW_TTL)
                val last = select(at, current).last
                val ranges = (current + unresolved).sorted()
                val choices = ranges.map { i ->
                    if (i in unresolved) "查找 ${rangeLabel(i)}"
                    else (if (i == last) "上次 " else "") + rangeLabel(i) + connectionHint(i)
                } + "完整回放"
                val picker = dialog().setTitle("選擇時段").setItems(choices.toTypedArray()) { _, which ->
                    // The menu may have stayed open past the server cutoff.
                    // A phone match or unfinished scan can still find queued captures.
                    val index = ranges.getOrNull(which)
                    val range = index?.let(::partRange) ?: scope
                    val end = range.getLong("end_ms")
                    val now = System.currentTimeMillis()
                    if (end <= now - RecordingRules.RAW_TTL && (end <= now - RecordingRules.CONTEXT_TTL ||
                            !canCheckPhone(index))) {
                        refreshParts?.invoke()
                        notice("這個時段已超過回放保存期限。", Kind.INFO)
                    } else open(range, trigger)
                }.setNegativeButton("取消", null).showSecure()
                partPicker = picker
                picker.setOnDismissListener {
                    if (partPicker === picker) {
                        partPicker = null
                        refreshAfterReplay()
                    }
                }
            }.apply { tag = "${card.tag}:choose" }
            refreshParts = {
                val at = System.currentTimeMillis()
                val current = available(at - RecordingRules.RAW_TTL)
                val choice = select(at, current)
                val target = choice.target?.takeIf { active == null && it in current }
                primary.visibility = if (target == null) View.GONE else View.VISIBLE
                // The button naming the range replaces the general one, so a card never has two ways to start.
                if (active == null) paintPlay()
                if (target != null) {
                    val action = if (choice.resume) "續播" else "播放"
                    val label = "$action ${rangeLabel(target)}"
                    primary.text = label + connectionHint(target)
                    primary.contentDescription = "$label 時段回放" + if (target in phone) "" else "，需連線"
                    paintPlay(primary.contentDescription.toString())
                    // Last, because painting shows the general button again.
                    play.visibility = View.GONE
                }
                val selected = if (active == null) null else selectedPart?.let(::rangeLabel) ?: "完整回放"
                chooser.text = "${selected ?: "選擇時段"} ▾"
                chooser.contentDescription = if (selected == null) "選擇時段" else "選擇時段，目前為$selected"
            }
            refreshParts()
            if (reopenPeriod != null) for (i in initial + unresolved) restoreIfMatching(partRange(i), chooser)
        } else if (parts.isEmpty() && (phoneReplay || !scanning)) {
            // Use the capture minute, which stays meaningful at every speed
            // and does not require reading a picture index on the UI thread.
            val from = scope.getLong("start_ms")
            val to = scope.getLong("end_ms")
            val ttl = if (phoneReplay) RecordingRules.CONTEXT_TTL else RecordingRules.RAW_TTL
            var cue: View? = null
            refreshParts = {
                cue?.let { card.removeView(it) }
                cue = null
                if (active == null && phoneResult != ReplayPlayer.PhoneResult.UNREADABLE) {
                    val point = ReplayPlayer.cardResume(from, to, System.currentTimeMillis() - ttl) { replayKey(from, to, scope) }
                    if (point != null) {
                        val minute = clock(point.at)
                        cue = ui.horizontal(null, 10).apply {
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                            val label = if (point.playedPercent == null) "從 $minute 續播" else "續播 · 上次 $minute"
                            ui.text(this, label, 13f, Palette.ACCENT_DARK, bold = true).layoutParams = wrap()
                            point.playedPercent?.let { percent ->
                                addView(ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                                    isIndeterminate = false
                                    progressTintList = ColorStateList.valueOf(Palette.ACCENT_DARK)
                                    progressBackgroundTintList = ColorStateList.valueOf(Palette.SWITCH_THUMB_OFF)
                                    progress = percent
                                }, ui.lp(0, ui.dp(4), weight = 1f))
                            }
                            card.addView(this, ui.lp(top = 6))
                        }
                        val resume = point.playedPercent?.let { "續播時段回放，上次停在 $minute，已播 $it%" }
                            ?: "從 $minute 續播時段回放"
                        paintPlay(resume)
                    }
                }
            }
            refreshParts()
        }
        card.addView(host, ui.lp())
        restoreIfMatching(scope, play)
        play.setOnClickListener {
            val player = active
            if (player != null) player.dismiss() else openPrimary(play)
        }
    }

    private fun hourDetails(hour: String, cards: List<JSONObject>) {
        val content = ui.column(null).apply { setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(8)) }
        ui.heading(content, hour)
        ui.meta(content, "已記錄 ${CardCapture.duration(TimelineMath.covered(intervals(cards)))} · ${cards.size} 筆活動")
        lateinit var detail: android.app.Dialog
        val scope = CardCapture.periodScope(cards, "時段 $hour")
        val replaySlot = ui.column(content)
        val mixed = cards.map { it.getString("category") }.distinct().size > 1
        var coveredUntil = cards.first().getLong("start_ms")
        cards.forEach { card ->
            val start = card.getLong("start_ms")
            if (start - coveredUntil >= 60_000) ui.meta(content, "${clock(coveredUntil)}–${clock(start)} 無記錄", top = 6)
            coveredUntil = maxOf(coveredUntil, card.getLong("end_ms"))
            val range = cardTime(card) + if (mixed) " · ${label(card.getString("category"))}" else ""
            ui.row(content, cardTitle(card), range) { detail.dismiss(); cardDetail(card) }
        }
        detail = sheet(content)
        if (scope != null) {
            replaySlot.setPadding(0, ui.dp(8), 0, ui.dp(8))
            val dispose = screenshotSection(replaySlot, detail, scope, heading = null)
            detail.setOnDismissListener { dispose() }
        }
    }

    /**
     * Empty day (component 6). A past (or offline) day offers 前往最近有記錄的一天 from already saved data;
     * today with nothing yet keeps the start-recording onboarding card.
     */
    private fun emptyDay(slot: LinearLayout, contextPending: Boolean, offline: Boolean) {
        val s = RecordingSettings(this)
        val selected = day
        ui.card(slot).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            if (contextPending) {
                ui.text(this, "畫面已收到，活動卡待整理", 17f, bold = true, bottom = 6).gravity = Gravity.CENTER
                ui.meta(this, "整理完成後，可重新載入時間軸查看活動卡。").gravity = Gravity.CENTER
                attachCaptureStatus(this)
                return@apply
            }
            if (selected != journalDay() || (offline && (credentials != null || s.hasUsageGrant))) {
                val date = "${selected.monthValue}/${selected.dayOfMonth}"
                ui.text(this, if (offline || credentials == null) "$date 手機${if (resources.configuration.fontScale > 2f) "\n" else ""}無記錄" else "$date 沒有記錄", 16f, bold = true, bottom = 6).apply {
                    gravity = Gravity.CENTER; isAccessibilityHeading = true
                }
                ui.meta(this, if (offline && credentials != null) "尚無法確認這天的完整記錄。"
                    else "仍可能有活動。").gravity = Gravity.CENTER
                val primary = ui.column(this)
                if (credentials != null) ui.button(this, "看本週回顧", Tone.TEXT) { reviewWeekly = true; timelineBack = null; go(Tab.REVIEW) }
                    .layoutParams = wrap().apply { gravity = Gravity.CENTER_HORIZONTAL }
                findNearestRecordedDay(selected) { nearest ->
                    if (!primary.isAttachedToWindow || selected != day) return@findNearestRecordedDay
                    if (nearest == null && credentials == null) {
                        val first = maxOf(selected.minusDays(TimelineReading.NEAREST_LOOKBACK_DAYS), journalDay().minusDays(TimelineMath.HISTORY_DAYS))
                        val last = selected.minusDays(1)
                        if (first <= last) {
                            val searched = "${first.monthValue}/${first.dayOfMonth}–${last.monthValue}/${last.dayOfMonth}"
                            ui.meta(primary, if (resources.configuration.fontScale > 1.3f) "$searched\n前 ${selected.toEpochDay() - first.toEpochDay()} 天也無記錄" else "前 ${selected.toEpochDay() - first.toEpochDay()} 天（$searched）手機也無記錄", top = 8).apply {
                                gravity = Gravity.CENTER
                                contentDescription = "手機沒有 $first 至 $last 的記錄副本。"
                            }
                        }
                        ui.button(primary, "檢查記錄設定", Tone.PRIMARY) {
                            go(Tab.SETTINGS)
                            setBack {
                                home()
                                returningToEmptyDay = true
                            }
                        }.apply {
                            layoutParams = wrap().apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(8) }
                            if (returningToEmptyDay) {
                                returningToEmptyDay = false
                                post { if (isAttachedToWindow) requestFocusFromTouch() }
                            }
                        }
                        ui.button(primary, "查看其他日期", Tone.TEXT) { origin ->
                            chooseDate(origin) { day = it; home() }
                        }.layoutParams = wrap().apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(4) }
                        return@findNearestRecordedDay
                    }
                    val previous = selected.minusDays(1)
                    if (nearest == null && !TimelineMath.inHistory(previous, journalDay())) return@findNearestRecordedDay
                    ui.button(primary, if (nearest != null) TimelineReading.nearestDayButton(nearest) else "看前一天", Tone.PRIMARY) {
                        day = nearest ?: previous; home()
                    }.apply {
                        layoutParams = wrap().apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(12) }
                        if (nearest != null) contentDescription = "前往最近有記錄的一天：${dateTitle(nearest)}"
                    }
                }
                return@apply
            }
            val firstRun = credentials == null && !s.hasUsageGrant && !s.remotePaused
            ui.text(this, if (firstRun) "在手機上開始記錄" else "今天還沒有活動卡", 18f, bold = true, bottom = 8).apply {
                gravity = Gravity.CENTER
                isAccessibilityHeading = true
            }
            if (firstRun) ui.body(this, "可先記錄 app 使用時段，稍後再連接伺服器。畫面文字與截圖需要另外授權。", bottom = 8)
            if (firstRun) ui.meta(this, pendingLimit, bottom = 12)
            fun action(label: String, onClick: () -> Unit) = ui.button(this, label, Tone.PRIMARY) { onClick() }.apply {
                layoutParams = wrap().apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(4) }
            }
            when {
                s.isAuthRejected(credentials) -> action("重新連線") { connectionRecovery() }
                s.remotePaused -> action("查看記錄設定") { settings() }
                !s.hasUsageGrant -> action("開始記錄") { autoRecordFlow(0) { home() } }
                credentials == null || loaded?.optBoolean("offline") == true || loaded?.optBoolean("local_preview") == true -> ui.meta(this, "記錄會顯示在這裡。請確認已允許使用情況存取。").gravity = Gravity.CENTER
                aiConfigured == false -> action("設定 AI") { aiSettings { home() } }
                else -> ui.meta(this, "收到記錄後，活動卡會出現在這裡。可在同步診斷查看待傳時段。").gravity = Gravity.CENTER
            }
            if (firstRun) ui.button(this, "已有伺服器，前往連線", Tone.TEXT) { setup() }
            else attachCaptureStatus(this)
        }
    }

    /**
     * Nearest earlier day with cards among already saved data only: the encrypted daily copies and
     * phone records for at most [TimelineReading.NEAREST_LOOKBACK_DAYS] days. No network request.
     */
    private fun findNearestRecordedDay(selected: LocalDate, done: (LocalDate?) -> Unit) {
        val token = generation
        val connection = credentials
        timelinePreviewExecutor.execute {
            val found = runCatching {
                val from = TimelineMath.dayStart(selected.minusDays(TimelineReading.NEAREST_LOOKBACK_DAYS), zone)
                val to = minOf(TimelineMath.dayStart(selected, zone), System.currentTimeMillis())
                if (to <= from) return@runCatching null
                val known = if (connection != null) SyncEngine.cachedCards(this, from, to) else LocalTimeline(this).render(from, to)
                TimelineReading.nearestRecordedDay(selected, cardsOf(known).map { it.getLong("start_ms") }, zone)
            }.getOrNull()
            handler.post { if (token == generation && !isDestroyed && !isFinishing) done(found) }
        }
    }

    /** Category stripes stay consistent with timeline cards; icons identify apps. */
    private fun cardRow(parent: LinearLayout, c: JSONObject, query: String) {
        fun matched(value: String, excerpt: Boolean = false): CharSequence {
            val index = value.indexOf(query, ignoreCase = true)
            if (index < 0 || query.isBlank()) return value
            val start = if (excerpt && index > 12) value.offsetByCodePoints(index, -6) else 0
            val prefix = if (start > 0) "…" else ""
            val offset = prefix.length + index - start
            return android.text.SpannableString(prefix + value.substring(start)).apply {
                setSpan(android.text.style.BackgroundColorSpan(0xFFFFE3A8.toInt()), offset,
                    offset + query.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        val title = cardTitle(c)
        val app = c.optString("app")
        val category = c.getString("category")
        val showCategory = !c.optBoolean("pending_context") && (category != "unsorted" || c.optString("source") != "app_only")
        val row = LinearLayout(this).apply {
            tag = "card:${c.getString("id")}"
            orientation = LinearLayout.HORIZONTAL; minimumHeight = ui.dp(56)
            isClickable = true; isFocusable = true; clipToOutline = true
            background = ui.cardRipple(ui.shape(Palette.PAPER, 14f, Palette.BORDER), 14f)
            setOnClickListener { if (!busy) openSearchResult(c) }
        }
        // Inset and rounded, so the color never cuts across the card's corners or border.
        row.addView(View(this).apply { background = ui.shape(colorFor(category), 2f) },
            LinearLayout.LayoutParams(ui.dp(4), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                marginStart = ui.dp(10); topMargin = ui.dp(12); bottomMargin = ui.dp(12)
            })
        val column = ui.column(row).apply { layoutParams = ui.lp(0, weight = 1f); setPadding(ui.dp(10), ui.dp(8), ui.dp(12), ui.dp(10)) }
        // Same order as timeline cards: title, then time · duration · category (+ badges), then summary.
        val veryLarge = resources.configuration.fontScale > 2f
        if (veryLarge) ui.text(column, matched(title), 16f, bold = true).apply { maxLines = 4; ellipsize = TextUtils.TruncateAt.END }
        else appTitle(column, app, matched(title), category, 17f, bold = true, titleLines = 4)
        val summary = cardSummary(c)
        val summaryMatch = summary.isNotBlank() && query.isNotBlank() && summary.contains(query, ignoreCase = true)
        fun showSummary() {
            if (summary.isNotBlank()) ui.text(column, matched(summary, excerpt = true), 14f, Palette.MUTED, top = 4).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        }
        if (summaryMatch) showSummary()
        if (app.contains(query, ignoreCase = true) && app != title) ui.meta(column, matched(app), top = 2)
        val meta = ui.flow(column, 6).apply { (layoutParams as LinearLayout.LayoutParams).apply { topMargin = ui.dp(2); bottomMargin = 0 } }
        val time = "${compactDay(TimelineSearch.resultDate(c.getLong("start_ms"), zone))} · ${cardTime(c, withContinuation = false)}"
        val interval = cardTime(c, withContinuation = false)
        val resultDate = TimelineSearch.resultDate(c.getLong("start_ms"), zone)
        // Change only the fixed title, so a returned card keeps its exact location.
        val pageTitle = header.findViewWithTag<TextView>("screen-title")
        row.setOnFocusChangeListener { _, focused ->
            if (pageTitle != null) {
                val date = "${resultDate.monthValue}/${resultDate.dayOfMonth}"
                val term = query.ifBlank { "搜尋" }
                pageTitle.textSize = if (veryLarge) 15f else 20f
                pageTitle.maxLines = if (focused && veryLarge) 2 else 1
                pageTitle.ellipsize = TextUtils.TruncateAt.END
                pageTitle.text = when {
                    !focused -> "搜尋活動"
                    veryLarge -> "$date\n$term"
                    else -> "$date · $term"
                }
                pageTitle.contentDescription = if (focused) "搜尋活動，${dateTitle(resultDate)}，$term" else "搜尋活動"
            }
        }
        val parts = if (veryLarge) interval.split(" · ", limit = 2) else listOf(interval)
        ui.text(meta, visibleTime(parts.first()), 13f, Palette.ACCENT_DARK, bold = true).apply {
            tag = "search-interval"
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        if (parts.size == 2) ui.meta(meta, parts.last())
        if (showCategory) categoryChip(meta, category).tag = "search-category"
        val badges = badges(c)
        badges.forEach { ui.badge(meta, it, badgeKind(it)) }
        if (!summaryMatch) showSummary()
        // 04:00 boundary: a result dated by its calendar day can live on the previous day's timeline.
        val boundary = TimelineReading.boundaryLabel(c.getLong("start_ms"), zone)
        if (boundary != null) ui.text(column, boundary, 13f, Palette.ACCENT_DARK, top = 2)
        row.addView(ui.icon(R.drawable.ic_chevron, Palette.ACCENT_DARK, 20).apply {
            (layoutParams as LinearLayout.LayoutParams).apply { gravity = Gravity.CENTER_VERTICAL; marginEnd = ui.dp(8) }
        })
        row.contentDescription = TimelineReading.cardDescription(title, null,
            (listOfNotNull(time, label(category).takeIf { showCategory }) + badges).joinToString(" · "), summary, listOfNotNull(boundary, "在時間軸開啟"))
        parent.addView(row, ui.lp(bottom = 12))
    }

    /** Soft category chip with a colour dot. */
    private fun categoryChip(parent: ViewGroup, id: String): TextView = categoryChip(parent, label(id), colorFor(id))

    /** Long names end in an ellipsis; the card's own label still reads them in full. */
    private fun categoryChip(parent: ViewGroup, value: String, color: Int): TextView = TextView(this).apply {
        text = value; textSize = 12f; setTextColor(Palette.INK)
        maxLines = if (resources.configuration.fontScale > 1.3f) 2 else 1; ellipsize = TextUtils.TruncateAt.END
        background = ui.shape(Palette.tint(color, .22f), 10f); setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
        setCompoundDrawablesRelativeWithIntrinsicBounds(dot(color, 6), null, null, null); compoundDrawablePadding = ui.dp(4)
        parent.addView(this, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun dot(color: Int, size: Int) = android.graphics.drawable.GradientDrawable().apply {
        shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(color); setSize(ui.dp(size), ui.dp(size))
    }

    /**
     * Card detail sheet, spec order: title → App · 時間 · 時長 → summary → one disclaimer line
     * (ai/local_excerpt only) → category chips → 修改文字.
     */
    private fun cardDetail(card: JSONObject) {
        detailHadAccessibilityFocus = page.findViewWithTag<View>("card:${card.getString("id")}")?.isAccessibilityFocused == true
        val large = resources.configuration.fontScale > 1.3f
        val inset = ui.dp(if (large) 12 else 20)
        val content = ui.column(null).apply { setPadding(inset, 0, inset, ui.dp(8)) }
        val app = card.optString("app")
        val title = cardTitle(card)
        val appName = appNames.name(app)
        val compact = resources.configuration.fontScale > 2f
        val interval = if (compact) "${clock(card.getLong("start_ms"))}–${clock(card.getLong("end_ms"))}" else visibleTime(cardTime(card))
        val source = listOfNotNull(appName.takeIf { app.isNotBlank() && it != title }, interval).joinToString(" · ")
        if (large) {
            ui.text(content, title, 17f, bold = true).apply {
                isAccessibilityHeading = true
                tag = "activity-title"
                breakStrategy = android.graphics.text.LineBreaker.BREAK_STRATEGY_BALANCED
                setLineSpacing(0f, 1.02f)
            }
            if (!compact) ui.text(content, source, 13f, Palette.ACCENT_DARK, top = 4)
        } else {
            appTitle(content, app, title, card.getString("category"), 19f, bold = true, titleLines = Int.MAX_VALUE)
            ui.text(content, source, 14f, Palette.INK, top = 4)
        }
        val activityLabel = if (compact) "$interval · $title · ${cardTime(card)}" else "${clock(card.getLong("start_ms"))} · $title"
        val aiSummary = card.optString("source") == "ai"
        if (compact) {
            val credit = listOfNotNull(appName.takeIf { app.isNotBlank() && it != title }, "AI 待核對".takeIf { aiSummary })
            if (credit.isNotEmpty()) ui.meta(content, credit.joinToString(" · "), top = 4)
        } else if (aiSummary) ui.meta(content, "AI 整理，可能有誤，請核對。", top = 4)
        val gaps = CardCapture.gaps(card)
        if (gaps.isNotEmpty()) {
            ui.text(content, "無擷取時段（${gaps.size} 段）", 13f, Palette.MUTED, top = 4).isAccessibilityHeading = true
            for (gap in gaps) {
                ui.meta(content, "${sourceClock(gap.start)}–${sourceClock(gap.end)}（${CardCapture.duration(gap.end - gap.start)}）")
            }
        }
        val summary = card.optString("summary")
        val actions = ui.column(null)
        if (card.optBoolean("local_record")) {
            summary.takeIf { it.isNotBlank() }?.let { ui.body(content, it, top = 8) }
            // A phone-only record: the same 回放 entry (only phone copies exist).
            val shots = ui.column(content).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(14) }
            ui.heading(shots, "回放")
            replayEntry(shots, card.getLong("start_ms"), card.getLong("end_ms"), card)
            activityDetail?.dismiss()
            activityDetail = sheet(content, activityLabel)
            return
        }
        val copy = cardSummary(card)
        lateinit var detail: android.app.Dialog
        val shortcuts = if (copy.length <= 160) actions else if (resources.configuration.screenWidthDp >= 360) ui.horizontal(content, 4) else content
        val briefActions = large && shortcuts !== actions
        quietAction(shortcuts, "修改文字", Palette.ACCENT_DARK) {
            detail.dismiss()
            editCardText(card)
        }.apply {
            if (briefActions) {
                text = "編輯"
                contentDescription = "編輯，修改文字"
                layoutParams = ui.lp(0, weight = 1f)
            } else {
                setCompoundDrawablesRelative(scaled(R.drawable.ic_edit, 18, Palette.ACCENT_DARK), null, null, null)
                compoundDrawablePadding = ui.dp(6)
            }
        }
        if (copy.length > 160) quietAction(shortcuts, "前往分類 ↓", Palette.ACCENT_DARK) {
            actions.findViewWithTag<Button>("selected-category")?.let { selected ->
                selected.requestFocusFromTouch()
                val scroller = content.parent as? ScrollView ?: return@let
                val bounds = android.graphics.Rect()
                selected.getDrawingRect(bounds)
                scroller.offsetDescendantRectToMyCoords(selected, bounds)
                scroller.scrollTo(0, maxOf(actions.top, bounds.centerY() - scroller.height / 2))
            }
        }.apply {
            if (briefActions) {
                text = "分類 ↓"
                contentDescription = "前往分類"
                layoutParams = ui.lp(0, weight = 1f)
            }
        }
        if (copy.isNotBlank()) ui.body(content, copy, top = 8).tag = "detail-copy"
        if (card.optBoolean("pending_context")) {
            ui.meta(content, "AI 整理中｜伺服器已收到畫面，仍有資料待整理。", top = 4)
        }
        when (card.optString("source")) {
            "local_excerpt" -> ui.meta(content, "來源為畫面文字摘錄。", top = 4)
            "user" -> ui.meta(content, "你改過這張卡片。", top = 4)
        }
        if (card.optBoolean("protected_screen")) {
            ui.meta(content, "受保護的畫面只依 App 名稱與畫面文字整理。", top = 4)
        }
        val replay = ui.column(content).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(14)
        }
        content.addView(actions, ui.lp())
        ui.text(actions, "分類", 15f, Palette.INK, bold = true, top = 12).isAccessibilityHeading = true
        ui.text(actions, "你選的分類會優先於自動分類。點一下就會儲存。", 13f, Palette.MUTED, bottom = 4)
        val current = card.getString("category")
        // Compact wrapping chips keep the detail sheet short on phones and desktop widths.
        val ids = (categories + current).distinct()
        val chips = ui.flow(actions, 6)
        ids.forEach { id ->
            val on = id == current
            ui.button(chips, label(id), Tone.CHIP) {
                if (!on) saveCard(card, cardTitleForSave(card), summary, id) { detail.dismiss() }
            }.apply {
                textSize = 13f; gravity = Gravity.CENTER
                background = ui.ripple(ui.shape(if (on) Palette.ACCENT_SOFT else Palette.PAPER, 20f, Palette.BORDER), 20f)
                setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(4))
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                setTextColor(if (on) Palette.ACCENT_DARK else Palette.INK)
                if (on) typeface = android.graphics.Typeface.DEFAULT_BOLD
                if (on) {
                    tag = "selected-category"
                    text = "✓ ${label(id)}"
                }
                isSelected = on; contentDescription = "${label(id)}，${if (on) "目前分類" else "改成這個分類"}"
            }
        }
        activityDetail?.dismiss()
        detail = sheet(content, activityLabel)
        activityDetail = detail
        val dispose = screenshotSection(replay, detail, card)
        detail.setOnDismissListener {
            dispose()
            if (activityDetail === detail) activityDetail = null
        }
    }

    private fun cardTitleForSave(card: JSONObject) = RecordingRules.cap(cardTitle(card), 200)

    private fun saveCard(card: JSONObject, title: String, summary: String, category: String, after: () -> Unit) {
        val body = JSONObject().put("id", card.getString("id")).put("title", title).put("summary", summary).put("category", category)
        val location = IntArray(2)
        val oldY = page.findViewWithTag<View>("card:${card.getString("id")}")?.let { it.getLocationOnScreen(location); location[1] }
        task("儲存中…", { SyncEngine.enqueue(this@MainActivity, "/v1/cards", body) }) {
            lastSearch = lastSearch?.let { state ->
                state.copy(result = state.result.copy(cards = TimelineSearch.applyEdit(state.result.cards, body, TimelineSearch.Request(state.query, state.category))))
            }
            pendingCardFocus = card.getString("id")
            pendingCardWindowY = oldY
            pendingCardAccessibilityFocus = detailHadAccessibilityFocus
            after()
            home()
            notice(if (category != card.getString("category")) "已改成「${label(category)}」" else "已儲存修改")
        }
    }

    private fun editCardText(card: JSONObject) {
        val content = ui.column(null, 20)
        val title = ui.field(content, "標題", "", Field.TEXT, cardTitleForSave(card)).apply {
            setHorizontallyScrolling(false)
            maxLines = 3
            setSelection(0)
        }
        val summary = ui.field(content, "摘要", "", Field.MULTILINE, card.optString("summary")).apply { maxLines = 6 }
        ui.button(content, "展開摘要欄", Tone.TEXT) { button ->
            val expanded = summary.maxLines == 6
            summary.maxLines = if (expanded) Int.MAX_VALUE else 6
            (button as Button).text = if (expanded) "縮小摘要欄" else "展開摘要欄"
            button.stateDescription = if (expanded) "已展開" else "已收合"
            summary.requestFocusFromTouch()
            summary.post { summary.bringPointIntoView(summary.selectionStart.coerceAtLeast(0)) }
        }.layoutParams = wrap()
        val original = ui.column(null)
        val changes = ui.column(original)
        val largeChanges = resources.configuration.fontScale > 1.3f
        val editorHeader = (if (largeChanges) ui.column(null) else ui.horizontal(null, 8)).apply {
            setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(4))
        }
        val nextChange = ui.button(null, "下一處", Tone.TONAL) {}.apply {
            tag = "next-change"
            visibility = View.GONE
            setPadding(ui.dp(8), 0, ui.dp(8), 0)
        }
        val sourceSnippet = ui.meta(null, "").apply {
            tag = "source-snippet"
            visibility = View.GONE
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        fun renderChanges() {
            changes.removeAllViews()
            nextChange.setOnClickListener(null)
            sourceSnippet.visibility = View.GONE
            sourceSnippet.text = ""
            val edits = textChanges(card.optString("summary"), summary.text.toString())
            nextChange.visibility = if (edits.size > 1) View.VISIBLE else View.GONE
            if (edits.isEmpty()) return
            var current = 0
            fun updateShortcut() {
                val label = if (current == edits.lastIndex) "回首處" else "下一處"
                val target = (current + 1) % edits.size
                nextChange.contentDescription = "$label，第 ${target + 1} 處，共 ${edits.size} 處"
                nextChange.text = "${current + 1}/${edits.size}  $label"
                nextChange.textSize = 13f
            }
            val source = card.optString("summary").codePoints().toArray()
            fun locate(index: Int) {
                current = index
                updateShortcut()
                val change = edits[index]
                val left = maxOf(0, change.start - 4)
                val right = minOf(source.size, change.start + change.removed.codePointCount(0, change.removed.length) + 4)
                val passage = if (source.isEmpty()) "空白" else String(source, left, right - left)
                sourceSnippet.text = "原文　$passage"
                sourceSnippet.visibility = View.VISIBLE
                summary.requestFocusFromTouch()
                val start = summary.text.toString().offsetByCodePoints(0, edits[index].draftStart)
                summary.setSelection(start)
                summary.post { if (summary.isAttachedToWindow && summary.length() >= start) summary.bringPointIntoView(start) }
            }
            updateShortcut()
            nextChange.setOnClickListener { locate((current + 1) % edits.size) }
            ui.heading(changes, "${edits.size} 處變更", top = 4).tag = "change-count"
            val draft = summary.text.toString()
            val chars = draft.codePoints().toArray()
            for ((index, edit) in edits.take(20).withIndex()) {
                val startAt = edit.draftStart
                val endAt = startAt + edit.added.codePointCount(0, edit.added.length)
                val prefix = String(chars, maxOf(0, startAt - 5), minOf(5, startAt))
                val suffix = String(chars, endAt, minOf(5, chars.size - endAt))
                fun passage(label: String, word: String) {
                    val snippet = android.text.SpannableStringBuilder("$label　$prefix")
                    snippet.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, label.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    snippet.setSpan(android.text.style.ForegroundColorSpan(Palette.ACCENT_DARK), 0, label.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    snippet.append(word, android.text.style.BackgroundColorSpan(0xFFFFE3A8.toInt()), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    snippet.append(suffix)
                    ui.body(changes, snippet, top = 6)
                }
                if (edit.removed.isNotEmpty()) passage("刪除", edit.removed)
                if (edit.added.isNotEmpty()) passage("新增", edit.added)
                ui.button(changes, "定位第 ${edit.draftStart + 1} 字", Tone.TEXT) {
                    locate(index)
                }.tag = "locate-$index"
            }
            if (edits.size > 20) ui.meta(changes, "列出前 20 處，下方可查閱完整原文。")
        }
        // Coalesce typing bursts before rebuilding the bounded comparison and its controls.
        val refreshComparison = Runnable {
            if (original.isShown) renderChanges()
        }
        ui.button(content, "對照原文", Tone.TEXT) { button ->
            val show = original.visibility == View.GONE
            original.visibility = if (show) View.VISIBLE else View.GONE
            if (!show) {
                summary.removeCallbacks(refreshComparison)
                nextChange.visibility = View.GONE
                nextChange.setOnClickListener(null)
                sourceSnippet.visibility = View.GONE
                sourceSnippet.text = ""
            }
            if (show) {
                renderChanges()
                button.requestFocusFromTouch()
                button.windowInsetsController?.hide(WindowInsets.Type.ime())
                // Focus the first actual change so a resizing dialog keeps it visible.
                val target = changes.findViewWithTag<Button>("locate-0") ?: button
                original.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                    override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, oldRight: Int, ob: Int) {
                        v.removeOnLayoutChangeListener(this)
                        target.post {
                            if (target.isAttachedToWindow && original.isShown) {
                                target.requestFocusFromTouch()
                                (content.parent as ScrollView).scrollTo(0, button.top)
                            }
                        }
                    }
                })
            }
            (button as Button).text = if (show) "收合原文" else "對照原文"
            button.stateDescription = if (show) "已展開" else "已收合"
        }.apply { layoutParams = wrap(); tag = "compare-summary" }
        ui.heading(original, "原文")
        ui.text(original, cardTitleForSave(card), 15f, bold = true)
        ui.body(original, card.optString("summary"), top = 4)
        original.visibility = View.GONE
        content.addView(original, ui.lp())
        val lengthHint = ui.meta(content, "", top = 4)
        content.removeView(lengthHint)
        content.addView(lengthHint, content.indexOfChild(summary) + 1)
        fun updateLengths() {
            val t = title.text.toString(); val s = summary.text.toString()
            lengthHint.text = "標題 ${t.codePointCount(0, t.length)} / 200 字 · 摘要 ${s.codePointCount(0, s.length)} / 1000 字"
        }
        title.addTextChangedListener(watcher { title.error = null; updateLengths() })
        summary.addTextChangedListener(watcher {
            summary.error = null
            updateLengths()
            if (original.visibility == View.VISIBLE) {
                // Old offsets are unsafe as soon as the draft changes.
                nextChange.visibility = View.GONE
                sourceSnippet.visibility = View.GONE
                changes.removeAllViews()
                summary.removeCallbacks(refreshComparison)
                summary.postDelayed(refreshComparison, 150)
            }
        })
        updateLengths()
        ui.meta(content, "你改過的文字會優先於 AI；離線時先加密存在手機。", top = 8)
        val viewport = ScrollView(this@MainActivity).apply {
            addView(content)
            // A long field may begin above the visible area as the IME comes up.
            // Reveal its active line again once the resized dialog has laid out.
            addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (bottom - top < oldBottom - oldTop) post {
                    val field = findFocus() as? EditText
                    if (isAttachedToWindow && field != null) field.bringPointIntoView(field.selectionEnd.coerceAtLeast(0))
                }
            }
        }
        val start = clock(card.getLong("start_ms"))
        fun fieldTitle(name: String) = if (resources.configuration.fontScale > 2f) "修改$name" else "修改$name（$start 的活動）"
        val editorTitle = ui.text(editorHeader, fieldTitle("標題"), 16f, bold = true).apply {
            tag = "editor-heading"
            layoutParams = if (largeChanges) ui.lp() else ui.lp(0, weight = 1f)
            isAccessibilityHeading = true
        }
        editorHeader.addView(nextChange, if (largeChanges) ui.lp() else wrap())
        val editorHeading = ui.column(null).apply {
            addView(editorHeader)
            addView(sourceSnippet, ui.lp().apply { marginStart = ui.dp(16); marginEnd = ui.dp(16) })
        }
        val editor = dialog().setCustomTitle(editorHeading).setView(viewport)
            .setNegativeButton("取消", null).setPositiveButton("儲存", null).create()
        title.setOnFocusChangeListener { _, active -> if (active) editorTitle.text = fieldTitle("標題") }
        summary.setOnFocusChangeListener { _, active -> if (active) editorTitle.text = fieldTitle("摘要") }
        protect(editor)
        @Suppress("DEPRECATION")
        editor.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        editor.show()
        activityDetail = editor
        // Some floating windows report IME insets before applying ADJUST_RESIZE.
        // Cap the dialog itself when the window manager leaves it behind the IME.
        val window = requireNotNull(editor.window)
        val decor = window.decorView
        val usable = android.graphics.Rect()
        val originalHeight = window.attributes.height
        var capped = false
        val fitEditor = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            val ime = decor.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
            decor.getWindowVisibleDisplayFrame(usable)
            val space = usable.height()
            if (ime && space > 0 && (capped || decor.height > space)) {
                if (window.attributes.height != space) window.setLayout(window.attributes.width, space)
                capped = true
            } else if (!ime && capped) {
                window.setLayout(window.attributes.width, originalHeight)
                capped = false
            }
        }
        decor.viewTreeObserver.addOnGlobalLayoutListener(fitEditor)
        editor.setOnDismissListener {
            if (decor.viewTreeObserver.isAlive) decor.viewTreeObserver.removeOnGlobalLayoutListener(fitEditor)
            if (activityDetail === editor) activityDetail = null
        }
        title.requestFocusFromTouch()
        title.setSelection(0)
        editor.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            setTextColor(android.graphics.Color.WHITE)
            background = ui.ripple(ui.shape(Palette.ACCENT, 16f), 16f)
            setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(4))
        }.setOnClickListener {
            val t = title.text.toString(); val s = summary.text.toString()
            val titleError = when {
                t.isBlank() -> "請填寫標題。"
                t.codePointCount(0, t.length) > 200 -> "標題超過 200 字。"
                t.contains('\u0000') -> "標題含有無法儲存的字元。"
                else -> null
            }
            val summaryError = when {
                s.codePointCount(0, s.length) > 1000 -> "摘要超過 1000 字。"
                s.contains('\u0000') -> "摘要含有無法儲存的字元。"
                else -> null
            }
            title.error = titleError; summary.error = summaryError
            if (titleError != null || summaryError != null) { (if (titleError != null) title else summary).requestFocus(); return@setOnClickListener }
            if (busy) { notice("上一個操作還在處理中，請稍後再儲存。", Kind.WARN); return@setOnClickListener }
            saveCard(card, t, s, card.getString("category")) { editor.dismiss() }
        }
    }

    /**
     * The replay index for a range: the phone's saved or pending captures and the server's copies
     * merged onto one clock, so there is a single replay whatever is reachable. The server list is
     * read in parallel and given a few seconds; without it the phone's moments play alone.
     */
    private fun replayScope(from: Long, to: Long, card: JSONObject?) =
        card ?: JSONObject().put("start_ms", from).put("end_ms", to).put("screen_derived", true)
            .put("capture_gaps", org.json.JSONArray())

    private fun replayMoments(from: Long, to: Long, card: JSONObject?, store: LocalReplay, connection: Credentials?,
                              previewAt: Long?, progressive: Boolean = false, regrouped: ReplayPeriodDay.Target? = null, localReady: (List<ReplayMoment>) -> Unit = {},
                              onLocalMiss: ((LocalReplay, String?, List<LocalReplay.Deletion>) -> Unit)? = null,
                              preview: ((ReplayMoment) -> Unit)? = null): List<ReplayMoment> {
        val target = connection?.let(JournalQueue::destination)
        val now = System.currentTimeMillis()
        val scope = replayScope(from, to, card)
        val window = if (connection != null) ReplayFrames.window(scope, now) else null
        val pool = if (window != null && !networkDown()) Executors.newSingleThreadExecutor() else null
        try {
            val remote = pool?.submit<List<JSONObject>> { ReplayFrames.matching(PocketLogApi(connection!!).request(window!!), scope) }
            // Captures waiting to upload are always part of the replay (they are on the phone anyway);
            // 離線回放 only decides whether saved copies are also kept after upload.
            val deleted = target?.let { store.deleted(it, now) }.orEmpty()
            val local = store.index(from, to, now, target, card, deleted, previewAt,
                playable = if (progressive) localReady else null, regrouped = regrouped, preview = preview)
            if (local.isEmpty()) onLocalMiss?.invoke(store, target, deleted)
            // Play immediately. Keep the in-flight request alive for the API's connect + read budget.
            if (window != null && remote == null) {
                if (local.isNotEmpty()) localReady(local)
                throw ReplayOffline()
            }
            // An empty result here means the scoped phone scan finished.
            // The server may still have pictures, even on an unvalidated LAN.
            val published = remote?.isDone == false
            if (published) localReady(local)
            val listed = try {
                remote?.get(SERVER_INDEX_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (failure: Exception) {
                // A partial index remains playable but must never be handed off as a complete one.
                if (!published && local.isNotEmpty() && !Thread.currentThread().isInterrupted) localReady(local)
                throw failure
            }
            // Reconciliation runs on the normal sync cadence, never in the playback path.
            val server = listed.orEmpty().mapNotNull { item ->
                val moment = ReplayMoment(item.getLong("at_ms"), item.getString("app"), null, item.getString("id"))
                moment.takeUnless { deleted.any { mark -> mark.matches(moment) } }
            }
            return ReplayMoments.merge(local, server, linked = card?.optBoolean("replay_linked") == true)
        } finally { pool?.shutdownNow() }
    }

    private fun replayKey(from: Long, to: Long, card: JSONObject?) = RecordingRules.digest(listOf(
        // Extending the same activity must not change its position. Unidentified ranges
        // still need both bounds, and today's bookmark belongs to the whole journal day.
        credentials?.let(JournalQueue::destination), card?.optLong("replay_part_origin", from) ?: from,
        when {
            card?.has("replay_day_end_ms") == true -> card.getLong("replay_day_end_ms")
            card?.has("replay_part_index") == true -> "part-${card.getInt("replay_part_index")}"
            !card?.optString("id").isNullOrBlank() -> "card"
            card?.has("replay_members") == true -> card.getJSONArray("replay_members")
            else -> to
        },
        card?.optString("id"), card?.optString("app"), card?.optBoolean("replay_linked"),
        card?.optBoolean("screen_derived"), card?.optJSONArray("capture_gaps"),
    ).joinToString("\n"))

    private fun localPicture(moment: ReplayMoment, from: Long, to: Long, card: JSONObject?, store: LocalReplay,
                             edge: Int, connection: Credentials?): Bitmap? {
        if (credentials != connection) return null
        val ref = moment.local ?: return null
        return store.picture(ref, connection?.let(JournalQueue::destination), from, to, card, System.currentTimeMillis(), edge)
    }

    private fun remotePicture(moment: ReplayMoment, edge: Int, connection: Credentials?): Bitmap? {
        if (connection == null || credentials != connection || moment.at <= System.currentTimeMillis() - RecordingRules.RAW_TTL) return null
        val id = moment.serverId ?: return null
        if (networkDown()) throw ReplayOffline()
        return ContextImage.decodeReplay(PocketLogApi(connection).request("/v1/replay/$id"), edge)
    }

    /** The one replay player for a range, whichever copies exist. */
    private fun replayPlayer(from: Long, to: Long, card: JSONObject?, prepared: List<ReplayMoment>? = null,
                             periodDay: ReplayPeriodDay? = null,
                             onLocalMiss: ((LocalReplay, String?, List<LocalReplay.Deletion>) -> Unit)? = null,
                             onRemoved: () -> Unit = {}): ReplayPlayer {
        val connection = credentials
        val store = LocalReplay(PrivateFiles(this), legacyIndex)
        fun frame(moment: ReplayMoment, key: String = moment.playerKey()): ReplayFrame {
            return ReplayFrame(key, moment.at, sourceClock(moment.at), appNames.name(moment.app),
                moment.removable, moment.unsynced, onPhone = moment.local != null,
                expiresAt = moment.expiresAt, moment = moment, activityDescription = {
                    card?.let { CardCapture.replayDescription(it, moment.at, moment.app, appNames.name(moment.app)) }
                },
                recheckAt = if (moment.local?.archive == false) moment.at + RecordingRules.RAW_TTL else Long.MAX_VALUE,
                remoteFallback = if (moment.local != null && connection != null && moment.serverId != null)
                    { edge -> remotePicture(moment, edge, connection) } else null) { edge ->
                if (moment.local == null) remotePicture(moment, edge, connection)
                else localPicture(moment, from, to, card, store, edge, connection)
            }
        }
        fun verifiedUploads(target: Credentials): List<ReplayFrame> {
            if (target != credentials || networkDown()) throw ReplayOffline()
            val scope = replayScope(from, to, card)
            val window = ReplayFrames.window(scope, System.currentTimeMillis()) ?: throw ReplayOffline()
            val listed = ReplayFrames.matching(PocketLogApi(target).request(window), scope)
            val deleted = store.deleted(JournalQueue.destination(target), System.currentTimeMillis())
            return listed.mapNotNull { item ->
                val moment = ReplayMoment(item.getLong("at_ms"), item.getString("app"), null, item.getString("id"))
                if (deleted.any { it.matches(moment) }) null else frame(moment)
            }
        }
        val key = replayKey(from, to, card)
        val origin = card?.optLong("replay_part_origin", from) ?: from
        // A retry must re-read availability after uploads, expiry or validation.
        var initial = prepared
        var firstMiss = onLocalMiss
        return ReplayPlayer(this, card?.let(::cardTitle) ?: dateTitle(day),
            allowed = { !isFinishing && credentials == connection },
            load = { poster, partial ->
                val index = initial.also { initial = null } ?: replayMoments(from, to, card, store, connection,
                    previewAt = ReplayPlayer.rememberedAt(key, origin)?.takeIf { it in from until to },
                    progressive = true, regrouped = periodDay?.target(from, to),
                    onLocalMiss = firstMiss.also { firstMiss = null },
                    localReady = { partial(it.map(::frame)) }, preview = { poster(frame(it)) })
                index.map(::frame)
            }, emptyHint = emptyReplayHint(card), startPlaying = true, readers = 2, memoryKey = key,
            rangeStart = origin,
            bookmarkWindow = from until to, periodDay = periodDay,
            checkpoint = if (!RecordingSettings(this).localReplay) null else { point, moment ->
                // Serialize with opt-out, credential rejection and reset. No disk I/O on the UI thread.
                val context = applicationContext
                val ref = moment?.local?.copy(at = moment.at)
                ReplayCheckpoint.writer.execute {
                    runCatching {
                        synchronized(ReplayCheckpoint) {
                            if (!RecordingSettings(context).localReplay) return@synchronized
                            ReplayCheckpoint.remember(PrivateFiles(context), key, point, ref, System.currentTimeMillis())
                        }
                    }
                }
            },
            afterUpload = { old, receipt ->
                old.moment?.acknowledged(receipt)?.let { frame(it, old.key) }
            },
            // After upload only recheck the scoped server index. No full
            // phone rescan, and no pixel request based on a receipt alone.
            verifiedUploads = connection?.let { { verifiedUploads(it) } },
            // Only an identified capture can authorize deleting a server copy.
            remove = { frame ->
                val moment = frame.moment
                if (moment != null) {
                    check(moment.removable && credentials == connection)
                    val id = moment.deletionId
                    if (connection != null && id != null) {
                        val told = !networkDown() &&
                            runCatching { PocketLogApi(connection).request("/v1/replay/$id", method = "DELETE") }.isSuccess
                        if (!told) store.markDeleted(JournalQueue.destination(connection), moment.at, moment.app, id)
                    }
                    moment.local?.let(store::delete)
                }
            }, onRemoved = onRemoved)
    }

    private fun emptyReplayHint(card: JSONObject?) = when {
        card?.optBoolean("protected_screen") == true -> "這段沒有可回放的畫面，部分畫面可能受保護。"
        card?.optBoolean("pending_context") == true -> "目前沒有可回放的畫面。剛記錄的畫面可能仍在處理。"
        else -> TimelineReading.NO_REPLAY_HERE
    }

    /**
     * The one replay entry for a range: poster, 「播放回放」, its length, where it was left and how many
     * moments are still waiting to upload. The same entry online and offline.
     */
    private fun replayEntry(parent: LinearLayout, from: Long, to: Long, card: JSONObject?) {
        val store = LocalReplay(PrivateFiles(this), legacyIndex)
        lateinit var load: () -> Unit
        val connection = credentials
        val key = replayKey(from, to, card)
        var prepared: List<ReplayMoment>? = null
        var expires = 0L
        var revision = 0
        var checkAgain = false
        val entry = ReplayEntryView(this, ui, from) {
            if (credentials == connection && checkAgain) load()
            else if (credentials == connection) {
                val ready = prepared?.takeIf { android.os.SystemClock.elapsedRealtime() < expires &&
                    (!networkDown() || it.all { moment -> moment.local != null }) }
                prepared = null
                openReplay(replayPlayer(from, to, card, ready) { load() })
            }
        }
        var pendingCover: java.util.concurrent.Future<*>? = null
        var displayed: List<ReplayMoment> = emptyList()
        var posterMoment: ReplayMoment? = null
        val uploads = mutableMapOf<String, ReplayUpload>()
        var indexing = false
        fun reconcile(moment: ReplayMoment): ReplayMoment? {
            val ref = moment.local ?: return moment
            val receipt = uploads[ref.name.substringAfter('_')] ?: return moment
            return moment.acknowledged(receipt)
        }
        fun showPoster(moment: ReplayMoment, image: Bitmap) {
            val current = reconcile(moment)?.takeIf { it.expiresAt > System.currentTimeMillis() } ?: return
            posterMoment = current
            entry.poster(image, current.expiresAt)
        }
        var replacement: java.util.concurrent.Future<*>? = null
        fun summarize(list: List<ReplayMoment>) {
            val now = System.currentTimeMillis()
            displayed = list.filter { it.expiresAt > now }
            checkAgain = displayed.isEmpty()
            prepared = null
            replacement?.cancel(true)
            val cover = posterMoment
            if (cover == null || cover.expiresAt <= now ||
                (cover.local != null && displayed.none { it.local == cover.local })) {
                posterMoment = null
                entry.poster(null)
            }
            if (checkAgain) {
                entry.unavailable(emptyReplayHint(card))
                return
            }
            entry.summaryWithResume(key, displayed, displayed.count { it.unsynced })
            entry.expireSummaryAt(displayed.minOf { it.expiresAt }) {
                if (entry.isAttachedToWindow && !isFinishing && credentials == connection) summarize(displayed)
            }
            // An upload or expiry can remove the cover while other phone pictures remain.
            // Never start another network request or interrupt the in-flight index to replace it.
            if (posterMoment != null) return
            val snapshot = displayed
            val request = revision
            replacement = timelinePreviewExecutor.submit {
                for (candidate in snapshot) {
                    if (Thread.currentThread().isInterrupted) break
                    if (candidate.local == null) continue
                    val image = runCatching { localPicture(candidate, from, to, card, store, 160, connection) }.getOrNull() ?: continue
                    runOnUiThread {
                        if (request == revision && entry.isAttachedToWindow && credentials == connection &&
                            !isFinishing && displayed === snapshot && posterMoment == null) showPoster(candidate, image)
                    }
                    break
                }
            }
        }
        val upload: (ReplayUpload) -> Unit = { receipt ->
            handler.post {
                if (entry.isAttachedToWindow && credentials == connection) {
                    if (indexing) uploads[receipt.suffix] = receipt
                    val previous = posterMoment
                    if (previous != null) {
                        posterMoment = previous.acknowledged(receipt)
                        if (posterMoment !== previous) entry.limitPoster(posterMoment?.expiresAt ?: 0L)
                    }
                    if (displayed.any { it.local?.name?.substringAfter('_') == receipt.suffix }) {
                        summarize(displayed.mapNotNull { it.acknowledged(receipt) })
                    }
                }
            }
        }
        entry.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = ReplayUpload.observe(upload)
            override fun onViewDetachedFromWindow(view: View) {
                revision++
                ReplayUpload.forget(upload)
                pendingCover?.cancel(true)
                replacement?.cancel(true)
                prepared = null
            }
        })
        parent.addView(entry, ui.lp(bottom = 4))
        load = {
            val request = ++revision
            indexing = true
            uploads.clear()
            displayed = emptyList()
            posterMoment = null
            checkAgain = false
            prepared = null
            entry.poster(null)
            entry.summary(null)
            fun current() = request == revision && entry.isAttachedToWindow && !isFinishing && credentials == connection
            pendingCover?.cancel(true)
            replacement?.cancel(true)
            pendingCover = localMediaExecutor.submit {
                fun cover(moment: ReplayMoment) = runCatching { localPicture(moment, from, to, card, store, 160, connection) }.getOrNull()
                var first: ReplayMoment? = null
                var hasLocal = false
                val result = runCatching {
                    val previewAt = ReplayPlayer.rememberedAt(key, from)?.takeIf { it in from until to }
                    replayMoments(from, to, card, store, connection, previewAt, localReady = { local ->
                        hasLocal = local.isNotEmpty()
                        runOnUiThread {
                            if (current()) {
                                if (local.isEmpty()) entry.checkingServer()
                                else summarize(local.mapNotNull(::reconcile))
                            }
                        }
                    }) { moment ->
                        cover(moment)?.let { image ->
                            first = moment
                            runOnUiThread { if (current()) showPoster(moment, image) }
                        }
                    }
                }
                runOnUiThread {
                    if (!current()) return@runOnUiThread
                    indexing = false
                    result.onSuccess { index ->
                        summarize(index.mapNotNull(::reconcile))
                        val moments = displayed
                        if (moments.isEmpty()) return@onSuccess
                        prepared = moments
                        expires = android.os.SystemClock.elapsedRealtime() + 5_000
                        entry.postDelayed({ if (request == revision) prepared = null }, 5_000)
                        val start = moments[ReplayPlayer.rememberedIndex(key, from, moments) ?: 0]
                        if (start.local == null || first != null && first.local != start.local) pendingCover = remotePosterExecutor.submit poster@{
                            val image = cover(start) ?: runCatching { remotePicture(start, 160, connection) }.getOrNull() ?: return@poster
                            runOnUiThread { if (current() && start in displayed) showPoster(start, image) }
                        }
                    }.onFailure {
                        if (!hasLocal) {
                            checkAgain = true
                            entry.unavailable(if (it is ReplayOffline) ReplayOffline.HINT else "暫時無法讀取回放")
                        }
                    }
                    uploads.clear()
                }
            }
        }
        load()
    }

    private fun openReplay(browser: ReplayPlayer) {
        reopenPeriod = null
        replayDialog?.dismiss()
        replayDialog = browser
        browser.setOnDismissListener { if (replayDialog === browser) replayDialog = null }
        browser.show()
    }

    private fun toggleLocalReplay(settings: RecordingSettings, cancel: (() -> Unit)? = null, after: () -> Unit) {
        val enabled = settings.localReplay
        val title = if (enabled) "關閉離線回放？" else "開啟離線回放？"
        val message = if (enabled) "會刪除手機上的回看副本與續播位置。待上傳的擷取資料會保留。" else
            "只適用於之後擷取的截圖，不會開啟擷取或補回舊畫面。待上傳的畫面本來就能回放。開啟後，上傳完成也會在手機加密保留最近 256 張，最多 24 小時。最後一次續播位置會隨對應副本移除。每 10 秒一張時約能回看 43 分鐘，切換 App 頻繁時會更短。"
        confirm(title, message, if (enabled) "關閉並刪除" else "開啟回放", cancel ?: after) {
            // The timeline shortcut can be used during inline playback.
            // Release its pixels and any delayed redraw before changing retention.
            afterReplay = null
            replayDialog?.dismiss()
            lastUnreadablePeriod = null
            task("更新離線回放…", { synchronized(SyncEngine.lock) {
                settings.localReplay = !enabled
                if (enabled) {
                    LocalReplay(PrivateFiles(this)).clearCopies()
                    ReplayPlayer.clearNavigation()
                }
            } }, failed = { after() }) { after() }
        }
    }

    /** The activity detail's 回放 section: one entry for the activity, whichever copies exist. */
    private fun screenshotSection(panel: LinearLayout, @Suppress("UNUSED_PARAMETER") owner: android.app.Dialog, card: JSONObject, heading: String? = "回放"): () -> Unit {
        heading?.let { ui.heading(panel, it) }
        replayEntry(ui.column(panel), card.getLong("start_ms"), card.getLong("end_ms"), card)
        return {}
    }

    // ---------------------------------------------------------------- 回顧

    private data class ReviewData(val overview: JSONObject, val ai: JSONObject?, val briefs: JSONObject?, val days: List<Pair<LocalDate, JSONObject?>>, val conversation: JSONObject?)
    private fun periodKey(weekly: Boolean) = if (weekly) "w:${TimelineMath.weekStart(day)}" else "d:$day"

    private fun reviewBody(weekly: Boolean, first: LocalDate): LinearLayout {
        val span = if (weekly) TimelineMath.weekLabel(first) else dateTitle(day)
        val body = screen("回顧", null, Tab.REVIEW, positionKey = "review:$first:$weekly")
        timelineDateBar.visibility = View.VISIBLE
        val inline = resources.configuration.run { screenWidthDp >= 350 && fontScale <= 1.2f }
        val modes = ui.column(if (inline) header else body)
        if (inline) modes.layoutParams = ui.lp(ui.dp(148))
        ui.segmented(modes, listOf("日", "週"), if (weekly) 1 else 0, "回顧範圍") { reviewWeekly = it == 1; review() }
        dateNav(timelineDateBar, if (weekly) 7 else 1, span) { day = it; review() }
        return ui.column(body)
    }

    private fun review() {
        if (credentials == null) {
            val body = screen("回顧", null, Tab.REVIEW)
            callout(body, "連接伺服器後，這裡會顯示日誌回顧。手機上的記錄可以在時間軸查看。", Kind.INFO, "連接伺服器") { setup() }
            return
        }
        val weekly = reviewWeekly
        val first = if (weekly) TimelineMath.weekStart(day) else day
        val slot = reviewBody(weekly, first)
        val (from, to) = range(first, if (weekly) 7 else 1)
        val key = periodKey(weekly)
        load(slot, "整理這段時間…", {
            val api = api()
            val overview = readJournal("/v1/overview?from_ms=$from&to_ms=$to")
            val ai = runCatching { api.request("/v1/ai") }.getOrNull()
            val briefs = runCatching { api.request("/v1/briefs?from_ms=$from&to_ms=$to") }.getOrNull()
            val today = journalDay()
            val dates = if (weekly) (0L..6L).map { first.plusDays(it) } else listOf(first)
            val days = dates.map { d ->
                d to if (!TimelineMath.inHistory(d, today)) null else runCatching {
                    val (start, end) = range(d)
                    val data = readJournal("/v1/timeline?from_ms=$start&to_ms=$end")
                    if (weekly) weeklySnapshot(data, end) else data
                }.getOrNull()
            }
            val conversation = conversations[key]?.let { id -> runCatching { api.request("/v1/conversations/$id") }.getOrNull() }
            ReviewData(overview, ai, briefs, days, conversation)
        }) { data ->
            data.ai?.let(::rememberAi)
            renderReview(slot, data, weekly, from, to, key)
        }
    }

    private fun renderReview(slot: LinearLayout, data: ReviewData, weekly: Boolean, from: Long, to: Long, key: String) {
        if (data.overview.optBoolean("offline")) ui.banner(slot, TimelineReading.savedReviewNotice(serverDown = !networkDown()), Kind.WARN)
        // Partial days are lower bounds; 重新載入 reads the day (or week) again.
        val today = journalDay()
        val partialDays = data.days.count { (date, snapshot) ->
            snapshot?.optBoolean("truncated") ?: (weekly && TimelineMath.inHistory(date, today))
        }
        TimelineReading.reviewPartialBanner(partialDays, weekly)?.let { state ->
            val warning = if (resources.configuration.fontScale > 2f && weekly) state.copy(text = "$partialDays 天未載全", action = "重載") else state
            statusBanner(ui.column(slot), warning) { review() }
        }
        if (data.overview.optBoolean("snapshot_based")) ui.banner(slot, "分類統計已套用手機上的修正，僅計算已保存的活動卡。未下載的記錄不在統計中。", Kind.INFO)
        val ai = data.ai
        val aiOn = ai?.optBoolean("enabled") == true
        val aiHost = AiProviders.host(ai?.optString("endpoint"))
        val period = if (weekly) "這週" else if (day == journalDay()) "今天" else "這天"

        val categoryTotals = data.overview.optJSONArray("categories") ?: JSONArray()
        val rows = (0 until categoryTotals.length()).map {
            categoryTotals.getJSONObject(it).let { total -> total.getString("category") to total.getLong("duration_ms") }
        }.filter { it.second > 0 }
        if (weekly) ui.card(slot).apply {
            if (resources.configuration.fontScale <= 2f) ui.heading(this, "每日記錄比較") else accessibilityPaneTitle = "每日記錄比較"
            val rows = weekBars(this, data.days)
            // Today is still accumulating and partial days are lower bounds: neither counts.
            TimelineReading.weekAverage(rows)?.let { ui.text(this, TimelineReading.weekAverageText(it), 14f, Palette.INK, top = 8) }
        }

        ui.card(slot).apply {
            ui.heading(this, "時間分配")
            ui.meta(this, "僅計算收到的活動卡，未記錄時段不在比例中。", bottom = 8)
            if (partialDays > 0) ui.meta(this, "依期間彙總；每日卡片尚未載齊，不能與每日列的下限直接相加比較。", bottom = 8)
            if (rows.isEmpty()) ui.body(this, "這段時間沒有收到活動記錄；不代表沒有活動。") else categoryDistribution(this, rows)
        }

        // AI 回顧
        ui.card(slot).apply {
            if (aiOn || ai == null) ui.heading(this, "AI 回顧")
            when {
                ai == null -> ui.text(this, "目前讀不到 AI 設定（可能離線）。", 14f, Palette.MUTED)
                !aiOn -> {
                    ui.row(this, "AI 回顧", "尚未設定 AI，點此設定", divider = false) { aiSettings { review() } }
                }
                else -> {
                    val kind = if (weekly) "weekly" else "daily"
                    val rows = data.briefs?.optJSONArray("briefs") ?: JSONArray()
                    val brief = (0 until rows.length()).map { rows.getJSONObject(it) }.lastOrNull { it.optString("kind") == kind }
                    fun destination() {
                        ui.meta(this, "產生回顧會把這段時間的活動卡送到 $aiHost（${ai.optString("model")}），不含截圖。", top = 8)
                    }
                    if (brief != null) {
                        ui.body(this, brief.getString("text"), top = 4)
                        ui.text(this, "AI 產生，可能有誤，請對照時間軸。", 13f, Palette.MUTED, top = 8)
                        destination()
                        val actions = ui.horizontal(this, 8).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(8) }
                        ui.button(actions, "重新產生", Tone.OUTLINE) { generateBrief(weekly, ai, from, to, fresh = true) }.layoutParams = wrap()
                        actions.addView(View(this@MainActivity), ui.lp(0, 1, weight = 1f))
                        quietAction(actions, "刪除") {
                            confirm("刪除這份回顧？", "只刪除這份 AI 回顧，活動卡不受影響。無法復原。", "刪除") {
                                task("刪除中…", { api().request("/v1/briefs/${brief.getString("id")}", method = "DELETE") }) { review(); notice("已刪除") }
                            }
                        }
                    } else {
                        ui.body(this, if (data.briefs == null) "目前讀不到已保存的回顧。" else if (weekly) "還沒有這週的回顧。" else "還沒有${period}的回顧。")
                        destination()
                        ui.button(this, "產生 AI 回顧") { generateBrief(weekly, ai, from, to, fresh = false) }.layoutParams = wrap().apply { topMargin = ui.dp(10); bottomMargin = ui.dp(6) }
                    }
                }
            }
        }


        ui.card(slot).apply {
            ui.heading(this, if (weekly) "這週的活動時段" else "當天的活動時段")
            activityTracks(this, data.days, weekly)
        }

        // 常用 app and 主題
        val apps = data.overview.optJSONArray("apps") ?: JSONArray()
        if (apps.length() > 0) ui.card(slot).apply {
            ui.heading(this, "常用應用程式")
            if (partialDays > 0) ui.meta(this, "App 使用時間依期間彙總，不是每日已載入卡片的合計。", bottom = 8)
            for (i in 0 until minOf(5, apps.length())) {
                val a = apps.getJSONObject(i)
                val row = ui.horizontal(this, 8).apply { minimumHeight = ui.dp(36) }
                val app = a.getString("app")
                appTitle(row, app, appNames.name(app), "unsorted", 15f, bold = false)
                ui.text(row, TimelineMath.duration(a.getLong("duration_ms")), 14f, Palette.INK).apply { gravity = Gravity.END }.layoutParams = wrap()
            }
        }
        val keywords = data.overview.optJSONArray("title_keywords") ?: JSONArray()
        // Topics only when the server's model labelled them; local keywords are just card titles.
        if (keywords.length() > 0 && data.overview.optString("keyword_mode") in setOf("model", "mixed")) ui.card(slot).apply {
            ui.heading(this, "主題")
            val chips = ui.flow(this, 6)
            for (i in 0 until minOf(12, keywords.length())) ui.pill(chips, keywords.getJSONArray(i).getString(0), true)
        }

        // 問 AI
        ui.card(slot).apply {
            ui.heading(this, "問 AI")
            if (!aiOn) { ui.text(this, if (ai == null) "目前讀不到 AI 設定。" else "設定 AI 之後，可以問這段時間的事。", 14f, Palette.MUTED); return@apply }
            val answers = ui.column(this)
            val turns = data.conversation?.optJSONArray("turns") ?: JSONArray()
            if (turns.length() == 0) ui.text(answers, "問題和回答會出現在這裡。", 14f, Palette.MUTED, bottom = 4)
            for (i in 0 until turns.length()) turns.getJSONObject(i).let { bubble(answers, it.getString("question"), true); bubble(answers, it.getString("answer"), false) }
            // The send icon sits inside the input.
            val input = FrameLayout(this@MainActivity)
            addView(input, ui.lp(top = 4))
            val question = ui.field(input, null, "問問這段時間…", Field.MULTILINE, questionDrafts[key] ?: "").apply {
                minLines = 1; maxLines = 5; setPadding(ui.dp(14), ui.dp(12), ui.dp(52), ui.dp(12))
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            question.filters = arrayOf(android.text.InputFilter.LengthFilter(1000))
            question.addTextChangedListener(watcher { questionDrafts.put(key, it) })
            input.addView(iconButton(R.drawable.ic_send, "問 AI") { ask(question, answers, ai, from, to, key) }.apply {
                imageTintList = ColorStateList.valueOf(android.graphics.Color.WHITE)
                background = ui.ripple(android.graphics.drawable.InsetDrawable(android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Palette.ACCENT) }, ui.dp(6)), 24f)
            }, FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = ui.dp(2) })
            // Example chips in one horizontally scrollable row, smaller than the input.
            val examples = chipRow(this)
            (if (weekly) listOf("這週花最多時間在哪？", "這週學了什麼？", "這週有哪些分心的時段？") else listOf("今天花最多時間在哪？", "今天學了什麼？", "有哪些分心的時段？")).forEach { sample ->
                ui.button(examples, sample, Tone.CHIP) {
                    question.setText(sample)
                    question.setSelection(question.length())
                    question.requestFocusFromTouch()
                }.apply {
                    layoutParams = wrap(); textSize = 12.5f; setPadding(ui.dp(14), 0, ui.dp(14), 0)
                    background = ui.ripple(android.graphics.drawable.InsetDrawable(ui.shape(Palette.PAPER, 16f, Palette.BORDER), 0, ui.dp(8), 0, ui.dp(8)), 16f)
                }
            }
            // Keep "（不含截圖）" together with a no-break joiner between its characters.
            ui.text(this, "會把問題和這段時間的活動卡送到 $aiHost" + "（不含截圖）。".toList().joinToString("\u2060"), 13f, Palette.MUTED, top = 2)
            if (turns.length() > 0) quietAction(this, "開始新的對話", Palette.ACCENT_DARK) { conversations.remove(key); review() }
        }
    }

    private fun categoryDistribution(parent: LinearLayout, totals: List<Pair<String, Long>>) {
        val sum = totals.sumOf { it.second }
        val sideBySide = resources.configuration.screenWidthDp >= 340 && resources.configuration.fontScale <= 1.2f
        val layout = if (sideBySide) ui.horizontal(parent, 12) else parent
        val ringSize = ui.dp(128)
        layout.addView(CategoryRing(this, totals.map { colorFor(it.first) to it.second }),
            LinearLayout.LayoutParams(ringSize, ringSize).apply { gravity = Gravity.CENTER })
        val list = ui.column(layout)
        if (sideBySide) list.layoutParams = ui.lp(0, weight = 1f)
        totals.forEach { (category, ms) ->
            val share = categoryShare(ms, sum)
            val row = ui.horizontal(list, 8).apply {
                minimumHeight = ui.dp(44); setPadding(0, ui.dp(4), 0, ui.dp(4))
                isScreenReaderFocusable = true
                contentDescription = "${label(category)}，${TimelineMath.duration(ms)}，占 $share"
            }
            row.addView(ui.swatch(colorFor(category), 14))
            val column = ui.column(row).apply {
                layoutParams = ui.lp(0, weight = 1f)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            ui.text(column, label(category), 14f, bold = true)
            ui.text(column, "${TimelineMath.duration(ms)} · $share", 13f, Palette.MUTED)
        }
    }

    private fun activityTracks(parent: LinearLayout, days: List<Pair<LocalDate, JSONObject?>>, weekly: Boolean) {
        val date = days.first().first
        val showProgress = if (weekly) TimelineMath.weekUsesProgressAxis(date, zone) else TimelineMath.dayLength(date, zone) != 86_400_000L
        val labels = if (showProgress) listOf("04:00", "¼", "½", "¾", "04:00") else listOf("04:00", "10:00", "16:00", "22:00", "04:00")
        val axis = ui.horizontal(parent, 8).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        axis.addView(View(this), ui.lp(ui.dp(76), 1))
        val ticks = ui.horizontal(axis, 0).apply { layoutParams = ui.lp(0, weight = 1f) }
        labels.forEachIndexed { index, text ->
            ui.text(ticks, text, 13f, Palette.MUTED).apply {
                maxLines = 1
                gravity = when (index) { 0 -> Gravity.START; labels.lastIndex -> Gravity.END; else -> Gravity.CENTER }
                layoutParams = ui.lp(0, weight = if (index == 0 || index == labels.lastIndex) .5f else 1f)
            }
        }

        fun track(name: String, d: LocalDate, marked: List<TimelineMath.CategoryInterval>, available: Boolean, details: String) {
            val row = ui.horizontal(parent, 8).apply {
                minimumHeight = ui.dp(30)
                isScreenReaderFocusable = true
                contentDescription = "$name，$details"
            }
            ui.text(row, name, 14f).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                .layoutParams = ui.lp(ui.dp(76))
            val spans = marked.map {
                ChartSpan(TimelineMath.dayFraction(d, zone, it.start), TimelineMath.dayFraction(d, zone, it.end), colorFor(it.category))
            }
            row.addView(ActivityTrack(this, spans, available), ui.lp(0, ui.dp(24), weight = 1f))
        }

        val today = journalDay()
        val categoryIds = linkedSetOf<String>()
        days.forEach { (d, data) ->
            val available = data != null
            val marked = categoryIntervals(cardsOf(data))
            categoryIds += marked.map { it.category }
            if (weekly) {
                val partial = data?.optBoolean("truncated") == true
                val detail = when {
                    d > today -> "尚未到來"
                    !available -> "暫時讀不到記錄"
                    partial && marked.isEmpty() -> "時長未知"
                    marked.isEmpty() -> "沒有記錄"
                    else -> marked.groupBy { it.category }.entries.joinToString("，") { (id, entries) ->
                        "${label(id)} ${TimelineMath.duration(entries.sumOf { it.end - it.start })}"
                    }
                }
                val dayLabel = TimelineMath.weekdayShort(d)
                val suffix = when {
                    d > today -> "\n未到"
                    !available -> "\n缺資料"
                    partial -> "\n部分載入"
                    else -> ""
                }
                track(dayLabel + suffix, d, marked, available, detail)
            } else if (marked.isEmpty()) {
                ui.body(parent, if (available) "這天沒有活動。" else "暫時讀不到這天的記錄。")
            } else {
                marked.groupBy { it.category }.forEach { (id, entries) ->
                    val detail = entries.take(5).joinToString("、") { "${clock(it.start)}–${clock(it.end)}" } +
                        if (entries.size > 5) "，共 ${entries.size} 段" else ""
                    track(label(id), d, entries, true, detail)
                }
            }
        }
        if (weekly && categoryIds.isNotEmpty()) {
            val legend = ui.flow(parent, 10)
            categoryIds.forEach { id ->
                ui.text(legend, label(id), 13f).apply {
                    setCompoundDrawablesRelativeWithIntrinsicBounds(ui.swatchShape(colorFor(id), 12), null, null, null)
                    compoundDrawablePadding = ui.dp(4)
                }.layoutParams = wrap()
            }
        }
        if (days.any { (_, data) -> data?.optBoolean("truncated") == true }) ui.meta(parent, "部分活動未載入，圖表只顯示已載入的時段。", top = 4)
        if (showProgress) ui.meta(parent, "夏令時間切換日使用當天經過的時間比例。", top = 4)
    }

    /**
     * Week review (component 9): one legend line, then seven rows with identical structure — date, bar,
     * status text, chevron. Past days and today are one button each; opening a day and pressing Back
     * returns here with the scroll position restored and focus on the originating row.
     */
    private fun weekBars(parent: LinearLayout, days: List<Pair<LocalDate, JSONObject?>>): List<TimelineReading.WeekDay> {
        val today = journalDay()
        val large = resources.configuration.run { fontScale > 1.3f || screenWidthDp < 350 }
        val chartDays = days.map { (date, data) -> WeekDurationDay(date, data != null, intervals(cardsOf(data)), data?.optBoolean("truncated") == true) }
        val amounts = chartDays.map { if (it.available && it.date <= today) TimelineMath.coveredInDay(it.date, zone, it.intervals) else 0L }
        val hour = 3_600_000L
        val maximum = maxOf(1L, ((amounts.maxOrNull() ?: 0L) + hour - 1) / hour) * hour
        ui.meta(parent, "滿格 ${TimelineMath.duration(maximum)}" + if (chartDays.any { it.partial }) {
            if (resources.configuration.fontScale > 2f) "" else " · 斜線為部分載入"
        } else "")
        val list = ui.column(parent).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(8) }
        val rows = chartDays.mapIndexed { index, entry ->
            val data = days.first { it.first == entry.date }.second
            val ranked = totals(cardsOf(data)).filter { it.second > 0 }
            val top = ranked.filter { it.second == ranked.firstOrNull()?.second }.map { label(it.first) }
            val row = TimelineReading.WeekDay(entry.date, today, entry.available, entry.partial, amounts[index], top)
            val status = TimelineReading.weekRowStatus(row)
            val opens = TimelineReading.weekRowOpens(row)
            if (index > 0) list.addView(View(this).apply { setBackgroundColor(Palette.HAIRLINE) }, ui.lp(height = 1))
            val tag = "week:${entry.date}"
            val view = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ui.dp(52)
                setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8))
                this.tag = "card:$tag"
                contentDescription = "${md(entry.date)}，$status"
                if (opens) {
                    isClickable = true; isFocusable = true; background = ui.cardRipple(ui.shape(Palette.PAPER, 12f), 12f)
                    setOnClickListener {
                        if (busy) return@setOnClickListener
                        val focused = isAccessibilityFocused
                        val weekly = reviewWeekly
                        val origin = day
                        timelineBack = {
                            day = origin; reviewWeekly = weekly
                            pendingCardFocus = tag; pendingCardWindowY = null; pendingCardAccessibilityFocus = focused
                            review()
                        }
                        day = entry.date
                        home()
                    }
                } else isScreenReaderFocusable = true
            }
            val compact = resources.configuration.fontScale > 2f
            val wide = resources.configuration.run { screenWidthDp >= 380 && fontScale <= 1.05f }
            val stack = ui.column(view).apply { layoutParams = ui.lp(0, weight = 1f) }
            val texts = (if (wide) ui.horizontal(stack, 8) else ui.column(stack)).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            val ongoing = compact && row.date == today && row.available && !row.partial && row.recordedMs > 0
            val dateLabel = when {
                compact -> "${entry.date.monthValue}/${entry.date.dayOfMonth}" + if (ongoing) " 今天" else " 週${TimelineMath.weekdayShort(entry.date).last()}"
                large -> compactDay(entry.date)
                else -> md(entry.date)
            }
            ui.text(texts, TimelineReading.unbreakable(dateLabel), if (compact) 13f else 14f,
                if (entry.date == today) Palette.ACCENT_DARK else Palette.INK, bold = true).apply {
                if (ongoing) this.tag = "week-ongoing"
                if (wide) layoutParams = ui.lp(ui.dp(116))
            }
            if (compact && entry.partial) ui.meta(stack, "斜線為部分載入", top = 4)
            if (entry.date <= today && entry.available) stack.addView(WeekDurationBar(this, amounts[index], maximum, entry.partial), ui.lp(top = 5))
            val visibleStatus = if (compact && row.date < today && row.available && row.recordedMs > 0) {
                (if (row.partial) "至少 " else "") + TimelineMath.duration(row.recordedMs)
            } else if (ongoing) {
                "累計 ${TimelineMath.duration(row.recordedMs)}"
            } else status
            ui.text(texts, visibleStatus.replace(" 小時", "\u00a0小\u2060時").replace(" 分", "\u00a0分"), 13f, if (entry.partial) Palette.WARN_INK else Palette.MUTED).apply {
                if (wide) layoutParams = ui.lp(0, weight = 1f)
                if (compact) this.tag = if (entry.partial) "week-partial" else "week-duration"
            }
            if (opens) view.addView(ui.icon(R.drawable.ic_chevron, Palette.MUTED, 20).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = ui.dp(6) })
            list.addView(view, ui.lp())
            row
        }
        if (large) {
            ui.meta(parent, "滿格 ${TimelineMath.duration(maximum)}", top = 4).tag = "week-scale-end"
            if (chartDays.any { it.partial }) ui.meta(parent, "斜線為部分載入，時數為下限。", top = 4)
        }
        return rows
    }

    private fun bubble(parent: LinearLayout, value: String, mine: Boolean) {
        if (!mine) ui.text(parent, "AI 回答，請核對", 12f, Palette.MUTED, top = 8)
        parent.addView(ui.text(null, value, 15f, if (mine) android.graphics.Color.WHITE else Palette.INK).apply {
            background = ui.shape(if (mine) Palette.ACCENT else Palette.CANVAS, 16f); setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
            contentDescription = (if (mine) "你：" else "AI：") + value
        }, wrap().apply {
            gravity = if (mine) Gravity.END else Gravity.START; topMargin = ui.dp(if (mine) 12 else 4)
            if (mine) marginStart = ui.dp(40) else marginEnd = ui.dp(40)
        })
    }

    private fun generateBrief(weekly: Boolean, ai: JSONObject, from: Long, to: Long, fresh: Boolean) {
        val kind = if (weekly) "weekly" else "daily"
        val provider = ai.getString("provider_id")
        // One identity per attempt so a retry replays instead of calling the model twice.
        val request = pendingBrief?.takeIf { !fresh && it.optLong("from_ms") == from && it.optLong("to_ms") == to && it.optString("kind") == kind && it.optString("provider_id") == provider }
            ?: JSONObject().put("id", UUID.randomUUID().toString()).put("from_ms", from).put("to_ms", to).put("kind", kind).put("provider_id", provider).put("consent", true).also { pendingBrief = it }
        task("AI 正在整理…", { api().request("/v1/briefs", request) }, failed = { error ->
            if (error is ApiFailure && error.status == 409) { pendingBrief = null; notice("AI 設定剛改過，請再按一次。", Kind.WARN); review() }
        }) { pendingBrief = null; review(); notice("AI 回顧完成，請核對。") }
    }

    private fun ask(question: EditText, answers: LinearLayout, ai: JSONObject, from: Long, to: Long, key: String) {
        val text = question.text.toString().trim()
        if (text.isBlank()) { notice("請輸入問題", Kind.WARN); return }
        val conversation = conversations.getOrPut(key) { UUID.randomUUID().toString() }
        val provider = ai.getString("provider_id")
        val asked = RecordingRules.cap(text, 1000)
        // Reuse the request id when retrying the same question so the server can replay the answer.
        val request = pendingAsk?.takeIf { it.optString("conversation_id") == conversation && it.optString("question") == asked && it.optLong("from_ms") == from && it.optString("provider_id") == provider }
            ?: JSONObject().put("conversation_id", conversation).put("request_id", UUID.randomUUID().toString()).put("question", asked)
                .put("from_ms", from).put("to_ms", to).put("provider_id", provider).put("consent", true).also { pendingAsk = it }
        val token = generation
        task("等待 AI 回答…", { api().request("/v1/ask", request) }, failed = { error ->
            if (error is ApiFailure && error.status == 409) { pendingAsk = null; notice("AI 設定或這段對話剛改過，請重新整理後再問。", Kind.WARN) }
        }) { result ->
            pendingAsk = null
            questionDrafts.removeIfUnchanged(key, question.text.toString())
            if (token != generation) return@task
            question.text.clear()
            bubble(answers, asked, true); bubble(answers, result.getString("answer"), false)
            notice("AI 已回答，請核對。")
        }
    }

    // ---------------------------------------------------------------- 設定

    private fun effectiveAllowedCount(settings: RecordingSettings): Int = capturePackages(settings).size

    private fun recordingSummary(s: RecordingSettings): String = when {
        s.isAuthRejected(credentials) -> "金鑰失效，已停止"
        s.remotePaused -> "這支手機已暫停，原授權仍保留"
        !s.hasUsageGrant -> "自動記錄已關閉"
        !s.hasUsagePermission() -> "尚未允許使用情況存取"
        s.contextEnabled && !accessibilityServiceOn() -> "輔助使用未開啟，無法記錄畫面"
        s.contextEnabled && effectiveAllowedCount(s) == 0 -> "尚無可記錄畫面的 app，只記錄使用時段"
        s.contextEnabled -> "記錄 ${effectiveAllowedCount(s)} 個 app 的畫面文字${if (s.imagesEnabled) "與截圖" else ""}"
        else -> "只記錄 app 使用時段"
    }

    private fun settings() {
        val s = RecordingSettings(this@MainActivity)
        val body = screen("設定", null, Tab.SETTINGS, refresh = { settings() })
        if (s.isAuthRejected(credentials)) connectionRecoveryCallout(body)
        fun pad(view: View) = view.setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10))

        ui.groupLabel(body, "記錄")
        ui.card(body, padding = 8).apply {
            ui.switchRow(this, "自動記錄", recordingSummary(s), s.hasUsageGrant) { on ->
                if (busy) { settings(); return@switchRow }
                if (on) autoRecordFlow(0) { settings() } else confirm("停止自動記錄？", "之後不再記錄 app 使用時段、畫面文字和截圖。${clearsPending}待傳的使用時段會保留。", "停止", { settings() }) { stopRecording(s) }
            }.also(::pad)
            if (s.hasUsageGrant && !s.remotePaused) {
                val missing = nextStep(s)
                // The one missing step, aligned with the other rows; only its title is tinted.
                missing?.let { (title, action) ->
                    val optional = !s.contextEnabled && s.hasUsagePermission()
                    val hint = if (optional) "選用，目前只記錄 app 使用時段" else "自動記錄已開啟，還差這一步"
                    val row = ui.row(this, title, hint) { action() }
                    if (!optional) warnTitle(row)
                }
                val permissionMissing = missing != null && (missing.first != "選擇要記錄的 app" || !accessibilityServiceOn())
                val imageHint = when {
                    !permissionMissing -> "和畫面文字一起記錄"
                    s.hasImagesGrant && s.hasContextGrant -> "已保留授權，需先${missing!!.first}。可在此撤回。"
                    else -> "需要先${missing!!.first}"
                }
                ui.switchRow(this, "截圖", imageHint, s.hasImagesGrant && s.hasContextGrant) { on ->
                    if (busy) { settings(); return@switchRow }
                    toggleImages(s, on)
                }.apply { pad(this); isEnabled = !permissionMissing || isChecked }
                if (s.contextEnabled) {
                    ui.switchRow(this, "連續畫面記錄", "保留未變動的擷取，讓 AI 看見同一活動持續多久", s.continuousContext) { on ->
                        if (busy || on == s.continuousContext) { settings(); return@switchRow }
                        fun save() = task("更新記錄方式…", { synchronized(SyncEngine.lock) { s.continuousContext = on; if (!on) JournalQueue(this@MainActivity).clearContexts() } }, failed = { settings() }) { settings(); notice(if (on) "已開啟連續畫面記錄" else "已關閉連續畫面記錄，待傳畫面已刪除") }
                        if (on) confirm("保留未變動的畫面？", "仍只記錄你允許的 app，頻率不變，但相同的畫面文字與截圖也會保存。這可能增加耗電、儲存與上傳量；既有隱私篩選及 AI 開關不變。", "同意", { settings() }) { save() }
                        else confirm("關閉連續畫面記錄？", "之後會略過沒有變動的畫面，其他記錄設定不變。$clearsPending", "關閉", { settings() }) { save() }
                    }.also(::pad)
                }
                ui.row(this, "記錄哪些 app", "記錄 ${effectiveAllowedCount(s)} 個 · 排除 ${s.exclusions.size} 個") { appListsPage() }
            } else ui.row(this, "排除的 app", "已排除 ${s.exclusions.size} 個 · ${if (s.hasUsageGrant) "恢復記錄後套用" else "可在開始記錄前設定"}") {
                appListEditor(exclusionsOnly = true) { settings() }
            }
            if (credentials != null) ui.switchRow(this, "暫停所有裝置", if (s.remotePaused) "伺服器已拒收。離線手機若錯過暫停，恢復後可能補傳期限內的資料" else "伺服器立即拒收，手機下次同步才會停止。離線手機之後可能補傳期限內的資料", s.remotePaused) { on ->
                if (busy || on == s.remotePaused) { settings(); return@switchRow }
                manageRemotePause(s)
            }.also(::pad)
            ui.row(this, "進階", "畫面記錄、回放、上傳與權限") { recordingAdvanced() }
        }

        if (credentials == null) {
            ui.groupLabel(body, "連線與裝置")
            ui.card(body, padding = 8).apply {
                ui.row(this, "連接伺服器", "手機尚未上傳的畫面擷取最多保留 $captureHours 小時，其他待傳資料 $pendingHours 小時。過期不再補傳") { setup() }
                ui.row(this, "同步診斷", "查看待傳時段、保留期限與過期筆數") { syncHealth { settings() } }
            }
            localDataSettings(body, s)
            ui.groupLabel(body, "說明")
            ui.card(body, padding = 8).apply {
                ui.row(this, "使用說明", "記錄方式、權限與常見問題") { helpPage() }
                ui.row(this, "查看介紹", "記錄範圍與隱私") { onboarding(0) { settings() } }
                updateRows(this)
            }
            return
        }

        ui.groupLabel(body, "AI")
        ui.card(body, padding = 8).apply {
            val slot = ui.column(this)
            load(slot, "讀取 AI 設定…", { api().request("/v1/ai") }) { config ->
                rememberAi(config)
                val enabled = config.optBoolean("available") && config.optBoolean("enabled")
                val provider = AiProviders.detect(config.optString("protocol"), config.optString("endpoint")).short
                ui.row(slot, if (!config.optBoolean("available")) "伺服器還不支援在 app 裡設定 AI" else if (enabled) provider else "尚未設定 AI",
                    if (enabled) "${config.optString("model")} · 自動整理${if (config.optBoolean("auto_summarize")) "開啟" else "關閉"}" else "選一個 AI 服務並貼上金鑰") { aiSettings { settings() } }
            }
        }

        ui.groupLabel(body, "分類")
        ui.card(body, padding = 8).apply {
            val styles = workspace?.optJSONArray("categories")
            val rules = workspace?.optJSONArray("rules")
            ui.row(this, "分類與規則", if (styles != null) "${styles.length()} 個分類 · ${rules?.length() ?: 0} 條自動規則" else "名稱、顏色與自動分類") { categoriesPage() }
        }

        ui.groupLabel(body, "連線與裝置")
        ui.card(body, padding = 8).apply {
            ui.row(this, "已連線到你的伺服器", host(), onClick = null)
            if (EndpointPolicy.isPlainHttp(credentials?.endpoint)) {
                // Its own row with a warning icon.
                val warning = ui.horizontal(this, 10).apply {
                    minimumHeight = ui.dp(48); setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10)); background = ui.shape(Palette.WARN_SOFT, 12f)
                    (layoutParams as LinearLayout.LayoutParams).apply { topMargin = ui.dp(4); bottomMargin = ui.dp(4) }
                }
                warning.addView(ui.icon(R.drawable.ic_warning, Palette.WARN_INK, 20))
                ui.text(warning, "這個連線沒有 HTTPS，資料保護依賴你的 VPN／私人網路", 14f, Palette.WARN_INK).layoutParams = ui.lp(0, weight = 1f)
            }
            ui.row(this, "同步診斷", lastSyncText(s.lastSync)) { syncHealth { settings() } }
            val sync = ui.column(this)
            load(sync, "讀取同步狀態…", { synchronized(SyncEngine.lock) { val q = JournalQueue(this@MainActivity); q.counts().second } }) { rejected ->
                if (rejected > 0) {
                    ui.meta(sync, "有 $rejected 筆已隔離，可在「同步診斷」重試。", top = 8)
                    dangerRow(sync, "刪除被拒絕的資料", "無法復原") {
                        confirm("刪除被拒絕的資料？", "這些資料不會再上傳。", "刪除") {
                            task("刪除中…", { synchronized(SyncEngine.lock) { JournalQueue(this@MainActivity).clearRejected() } }) { settings(); notice("已刪除") }
                        }
                    }
                }
            }
            ui.row(this, "更換伺服器或金鑰", "換成另一台伺服器或新的裝置金鑰") {
                confirmReset("更換連線？", "會停止記錄，刪除這支手機還沒上傳的資料，然後重新輸入網址與金鑰。伺服器上的記錄不會被刪除。")
            }
        }

        ui.groupLabel(body, "資料")
        ui.card(body, padding = 8).apply {
            val storage = ui.column(this)
            load(storage, "讀取儲存空間…", { api().request("/v1/storage") }) { info -> storageRows(storage, info) }
            ui.row(this, "匯出這一天", "${md(day)}的活動卡，存成檔案") { export() }
            // Destructive actions last, separated, low emphasis, each behind a 無法復原 confirmation.
            addView(View(this@MainActivity).apply { setBackgroundColor(Palette.HAIRLINE) }, ui.lp(height = 1, top = 8))
            ui.text(this, "刪除", 13f, Palette.MUTED, top = 16, bottom = 2).setPadding(ui.dp(4), 0, ui.dp(4), 0)
            val deletes = ui.column(this)
            quietAction(deletes, "清除這支手機的資料", Palette.INK) {
                confirmReset("清除這支手機的資料？", "會停止記錄並刪除這支手機還沒上傳的資料。伺服器上的記錄仍保留。無法復原。")
            }
            quietAction(deletes, "永久刪除伺服器上的全部記錄", Palette.DANGER) {
                confirm("永久刪除全部記錄？", "會刪除伺服器上的全部記錄，並停止這支手機的記錄、清除待傳資料。其他手機仍可能上傳。備份、匯出檔與已送到 AI 的內容不會一併刪除。無法復原。", "全部刪除") {
                    task("刪除中…", { SyncEngine.clearLocal(this@MainActivity) { api().request("/v1/journal", method = "DELETE") } }) { clearDrafts(); settings(); notice("已刪除伺服器上的全部記錄，記錄已停止。", Kind.INFO) }
                }
            }
        }

        localDataSettings(body, s)
        ui.groupLabel(body, "說明")
        ui.card(body, padding = 8).apply {
            ui.row(this, "使用說明", "沒有活動時怎麼辦、目前限制") { helpPage() }
            ui.row(this, "重新看一次介紹", null) { onboarding(0) { settings() } }
            updateRows(this)
        }
    }

    private fun localDataSettings(body: LinearLayout, s: RecordingSettings) {
        ui.groupLabel(body, "手機資料")
        ui.card(body, padding = 8).apply {
            ui.switchRow(this, "防止截圖這個應用程式", "開啟後會阻擋日誌截圖、錄影和最近使用的應用程式預覽。", s.protectAppScreen) { on ->
                task("更新…", { s.protectAppScreen = on }) { applyScreenProtection() }
            }.setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10))
            dangerRow(this, "清除手機上的時間軸", "刪除本機保留的文字、回看副本與時間軸快取") {
                confirm("清除手機上的時間軸？", "待上傳的記錄與伺服器上的資料會保留。", "清除") {
                    task("清除中…", { SyncEngine.clearTimelineCopies(this@MainActivity) }) {
                        settings(); notice("已清除手機上的時間軸")
                    }
                }
            }
            if (credentials == null) dangerRow(this, "清除這支手機的資料", "停止記錄並刪除待傳資料") { confirmReset() }
        }
    }

    /** 設定 › 說明: 檢查更新 (current version + last result) and 自動檢查更新; test builds never contact GitHub. */
    private fun updateRows(parent: LinearLayout) {
        if (!BuildConfig.UPDATE_CHECK) {
            ui.row(parent, "版本 ${version()}", "測試版不會自動更新", onClick = null)
            return
        }
        val updater = AppUpdater(this)
        val result = updater.lastResult.ifBlank { "還沒檢查" }
        ui.row(parent, "檢查更新", "目前版本 ${version()} · $result", chevron = false) { manualUpdateCheck() }.also { trailing(it, R.drawable.ic_sync) }
        ui.switchRow(parent, "自動檢查更新", "開啟 app 時檢查，最多每 12 小時一次；只連到 GitHub", updater.autoCheck) { on -> updater.autoCheck = on }
            .setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10))
    }

    /** Replaces a row's chevron with an action icon (e.g. 立即同步, 檢查更新). */
    private fun trailing(row: LinearLayout, icon: Int) = row.addView(ui.icon(icon, Palette.ACCENT_DARK, 20).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = ui.dp(8) })

    /** A tinted icon with explicit bounds, for setCompoundDrawablesRelative (not the intrinsic-size variant). */
    private fun scaled(res: Int, size: Int, tint: Int) = getDrawable(res)?.mutate()?.apply { setTint(tint); setBounds(0, 0, ui.dp(size), ui.dp(size)) }

    private fun warnTitle(row: LinearLayout) = ((row.getChildAt(0) as LinearLayout).getChildAt(0) as TextView).setTextColor(Palette.WARN_INK)

    /** The one missing step while 自動記錄 is on, as a clear next action (never contradictory rows). */
    private fun nextStep(s: RecordingSettings): Pair<String, () -> Unit>? = when {
        !s.hasUsagePermission() -> "開啟使用情況存取" to { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        !s.contextEnabled -> "開啟畫面記錄" to { autoRecordFlow(2) { settings() } }
        effectiveAllowedCount(s) == 0 -> "選擇要記錄的 app" to { autoRecordFlow(2) { settings() } }
        !accessibilityServiceOn() -> "開啟輔助使用" to { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        else -> null
    }

    /** Why 保存截圖供回看 cannot work right now, with the one action that leads out of it. */
    private fun replayBlocker(s: RecordingSettings, again: () -> Unit): Triple<String, String, () -> Unit>? = when {
        s.isAuthRejected(credentials) -> Triple("金鑰失效，記錄已停止", "重新連線", { connectionRecovery() })
        s.remotePaused -> Triple("所有裝置已暫停記錄", "前往暫停設定", { settings() })
        !s.hasUsageGrant -> Triple("自動記錄已關閉", "設定自動記錄", { autoRecordFlow(0, again) })
        !s.hasContextGrant -> Triple("尚未同意畫面記錄", "設定畫面記錄", { autoRecordFlow(2, again) })
        !s.hasImagesGrant -> Triple("截圖已關閉", "前往截圖設定", { settings() })
        effectiveAllowedCount(s) == 0 -> Triple("沒有可記錄畫面的 app", "選擇要記錄的 app", { autoRecordFlow(2, again) })
        !s.hasUsagePermission() -> Triple("尚未允許使用情況存取", "開啟使用情況存取", { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })
        !accessibilityServiceOn() -> Triple("輔助使用未開啟", "開啟輔助使用", { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        credentials == null -> Triple("尚未連接伺服器", "連接伺服器", { setup() })
        else -> null
    }

    /** 設定 › 記錄 › 進階: independent consents as switches, permissions as navigation rows. */
    private fun recordingAdvanced() {
        val s = RecordingSettings(this)
        val body = screen("進階", "記錄", tab = Tab.SETTINGS, back = { settings() }, refresh = { recordingAdvanced() })
        fun pad(view: View) = view.setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10))
        val again = { recordingAdvanced() }
        ui.card(body, padding = 8).apply {
            val contextHint = when {
                s.remotePaused && s.hasContextGrant -> "已暫停，目前不會記錄。原授權仍保留，可在此撤回。"
                s.hasContextGrant && !s.hasUsageGrant -> "自動記錄已關閉，目前不會記錄。原授權仍保留，可在此撤回。"
                s.hasContextGrant -> "已同意記錄${captureScope(s)}。關閉會全部停止，並刪除所有待傳畫面。"
                else -> "包含畫面文字、截圖和連續畫面。同意後可在「設定 → 記錄」分別關閉截圖和連續畫面。"
            }
            ui.switchRow(this, "畫面記錄", contextHint, s.hasContextGrant) { _ ->
                if (busy) { again(); return@switchRow }
                toggleContext(s, after = again)
            }.apply { pad(this); isEnabled = !s.remotePaused || s.hasContextGrant }
            ui.switchRow(this, "離線回放", "加密保留最近 256 張與最後續播位置，最多 24 小時。每 10 秒一張約可回看 43 分鐘", s.localReplay) { _ ->
                if (!busy) toggleLocalReplay(s, after = again)
            }.also(::pad)
            val blocked = replayBlocker(s, again)
            val replayHint = when {
                blocked == null -> "在伺服器另存最近 256 張截圖，最多 24 小時。在活動卡按「回放」觀看"
                s.hasReplayGrant -> "目前未生效：${blocked.first}。已保留授權，可在此撤回。"
                s.imagesEnabled -> "${blocked.first}。可先設定，之後才會在伺服器另存回放副本，最多 24 小時。"
                else -> "${blocked.first}。開啟後會在伺服器另存截圖供回放，最多 24 小時。"
            }
            ui.switchRow(this, "保存截圖供回看", replayHint, s.hasReplayGrant) { _ ->
                if (busy) { again(); return@switchRow }
                toggleReplay(s, again)
            }.apply { pad(this); isEnabled = s.imagesEnabled || s.hasReplayGrant }
            blocked?.let { (reason, action, open) ->
                ui.row(this, action, divider = false) { if (!busy) open() }.apply {
                    contentDescription = "$action。保存截圖供回看目前無法使用，$reason"
                    ((getChildAt(0) as LinearLayout).getChildAt(0) as TextView).setTextColor(Palette.ACCENT_DARK)
                }
            }
            ui.switchRow(this, "略過疑似密碼的畫面", "畫面出現疑似金鑰、token 或長數字時整個略過", s.privacyShield) { _ ->
                if (busy) { again(); return@switchRow }
                privacyShieldDialog(s, again)
            }.also(::pad)
            ui.switchRow(this, "充電時自動上傳截圖", "畫面擷取最多等 $captureHours 小時，過期不再補傳。待傳超過 256 MiB 且網路不計量時也會上傳。可從時間軸手動上傳", s.chargeOnly) { on ->
                if (on == s.chargeOnly) return@switchRow
                task("更新…", { synchronized(SyncEngine.lock) { s.chargeOnly = on }; SyncEngine.reschedule(this@MainActivity) }, failed = { again() }) { again() }
            }.also(::pad)
            ui.switchRow(this, "只用 Wi‑Fi 等不計流量的網路上傳", "依 Android 判定，計量 Wi‑Fi 也會等候", s.wifiOnly) { checked ->
                if (checked == s.wifiOnly) return@switchRow
                task("更新…", { synchronized(SyncEngine.lock) { s.wifiOnly = checked }; SyncEngine.reschedule(this@MainActivity) }, failed = { again() }) { notice(if (checked) "只用不計流量的網路上傳" else "也會用計量網路上傳") }
            }.also(::pad)
        }
        ui.groupLabel(body, "Android 權限")
        ui.card(body, padding = 8).apply {
            ui.row(this, "使用情況存取", if (s.hasUsagePermission()) "已允許" else "尚未允許") { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            ui.row(this, "輔助使用", if (accessibilityServiceOn()) "已開啟" else "尚未開啟") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val last = CaptureDiagnostics.snapshot()
        if (last.atMs != null) ui.card(body, padding = 8).apply { ui.row(this, "最近一次記錄", "${clock(last.atMs)} · ${last.outcome.title}") { captureDiagnostics { recordingAdvanced() } } }
    }

    private fun connectionRecoveryCallout(parent: ViewGroup) {
        callout(parent, "伺服器曾拒絕這把金鑰，記錄已停止。手機會定期重驗。待傳編輯最多保留 $pendingHours 小時，更換連線會立即刪除。", Kind.ERROR, "重新連線") { connectionRecovery() }
    }

    private fun connectionRecovery() {
        confirmReset("更換失效的連線？", "請先在網站「設定 → 連線與裝置 → 管理裝置金鑰」建立新的手機金鑰。\n\n繼續會停止記錄、刪除這支手機還沒上傳的資料，再重新輸入網址與金鑰。伺服器上的記錄不會被刪除。\n\n若先不更換，待傳編輯最多保留 $pendingHours 小時，過期不再補傳。")
    }

    private fun stopRecording(s: RecordingSettings) {
        task("停止記錄…", { synchronized(SyncEngine.lock) { UsageCollector(this@MainActivity).reset(); s.enabled = false; JournalQueue(this@MainActivity).clearContexts() } }) {
            SyncEngine.schedule(this@MainActivity); settings(); notice("已停止記錄，待傳的畫面文字和截圖已刪除。")
        }
    }

    /**
     * 自動記錄 guided sequence: explain → 使用情況存取 → choose apps → review the scope → done.
     * Screen recording is granted only by 同意 in the dialog that follows the review, never on a page.
     * Each step is one screen with one main button; the underlying consents stay independent.
     * Steps 2 and 3 both show whichever is missing: without a recordable app there is no consent button,
     * and with a saved list nobody has to choose again.
     */
    private fun autoRecordFlow(step: Int, done: () -> Unit) {
        val s = RecordingSettings(this)
        val count = effectiveAllowedCount(s)
        val (title, position) = when (step) {
            0 -> "自動記錄" to null
            1 -> "允許使用情況存取" to "1 / 3"
            2, 3 -> if (count == 0) "選擇要記錄的 app" to "2 / 3" else (if (s.hasContextGrant) "允許輔助使用" else "核對畫面記錄範圍") to "3 / 3"
            else -> "開始記錄了" to null
        }
        val body = screen(title, position, nav = false, back = {
            if (step in 1..3 && s.enabled && s.hasUsagePermission()) {
                confirm("離開自動記錄設定？", "已同意的記錄會繼續。可在「設定 → 記錄」停止。", "離開並繼續記錄", ok = done)
            } else done()
        }, refresh = { autoRecordFlow(step, done) })
        fun next() = autoRecordFlow(step + 1, done)
        // Choosing only saves the list. It never grants anything or opens Android settings.
        fun chooser(label: String, tone: Tone) = ui.button(body, label, tone) {
            task("讀取已安裝的 app…", { installedApps() }) { apps ->
                AppPicker.show(this@MainActivity, apps, s.allowed, AppPicker.Purpose.CAPTURE) { chosen ->
                    if (chosen != s.allowed) saveAppLists(s, chosen, null) {
                        autoRecordFlow(2, done)
                        notice(if (s.hasContextGrant) "已儲存選擇" else "已儲存選擇，尚未同意記錄畫面", Kind.INFO)
                    } else if (chosen.isEmpty()) notice("還沒有選擇 app", Kind.WARN)
                }
            }
        }
        fun usageOnly() {
            ui.button(body, "只記錄 app 使用時段", Tone.TEXT) {
                if (!s.hasContextGrant) autoRecordFlow(4, done)
                else disableContext(s, { autoRecordFlow(step, done) }) { autoRecordFlow(4, done) }
            }
        }
        when (step) {
            0 -> {
                if (s.isAuthRejected(credentials)) { connectionRecoveryCallout(body); return }
                val intro = ui.card(body).apply {
                    ui.text(this, promise, 18f, bold = true, bottom = 6)
                    ui.point(this, "這一步", when {
                        s.hasUsageGrant -> "已同意記錄使用時段。接著確認權限，再決定是否記錄畫面。"
                        s.hasContextGrant -> "恢復記錄使用時段，並沿用先前同意的畫面記錄。"
                        else -> "只同意記錄未排除 app 的使用時段。畫面要先選 app，再另外同意。"
                    })
                    // Queued data expires. This stays on the first screen, where the fixed button can already be pressed.
                    ui.meta(this, pendingLimit, top = 4)
                }
                val sections = ui.flow(intro)
                ui.card(body).apply {
                    jumpChip(sections, "記錄範圍", ui.heading(this, "會記下"))
                    ui.point(this, "使用時段", "未排除的 app。")
                    if (s.hasContextGrant) ui.point(this, captureScope(s), "沿用先前的同意，在所選 app 使用中，每 10 秒及切換 app 時記錄。" +
                        if (s.hasContinuousGrant) "未變動的畫面也會保留。" else "")
                    else ui.point(this, "畫面文字和截圖", "這一步不會開啟，之後核對範圍時再列出細節。")
                    ui.heading(this, "不會記下", top = 12)
                    // Screen limits belong to the screen consent; they apply here only when that is already granted.
                    if (s.hasContextGrant) neverCaptured(this)
                    else ui.point(this, "已排除的 app", "無法辨識所有敏感 app，請自行加入排除清單。")
                }
                ui.card(body).apply {
                    jumpChip(sections, "保存多久", ui.heading(this, "保存多久"))
                    retentionNotes(this)
                    ui.point(this, "AI 自動整理", "開啟後，伺服器會把內容傳給你選的服務。")
                    ui.point(this, "耗電", "全天耗電量仍待量測。")
                }
                if (s.remotePaused) { callout(body, "伺服器已暫停所有裝置，請先在「設定 → 記錄 → 暫停所有裝置」恢復。", Kind.WARN, "前往設定") { settings() }; return }
                if (!s.hasUsageGrant) {
                    savedCaptureDisclosure(s).trim().takeIf { it.isNotEmpty() }?.let { ui.meta(body, it) }
                    val resumed = capturePackages(s)
                    if (s.hasContextGrant && resumed.isNotEmpty()) {
                        val list = ui.card(body).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(12) }
                        load(list, "讀取 app 名稱…", { captureTargets(resumed) }) { captureTargetList(list, it, "恢復後會記錄畫面的 app") }
                    }
                    if (s.hasContextGrant) ui.button(body, "先關閉畫面記錄", Tone.TEXT) {
                        val back = { autoRecordFlow(0, done) }
                        disableContext(s, back, back)
                    }
                    jumpChip(sections, "排除 app", ui.groupLabel(body, "開始前，排除不想記錄的 app"))
                    ui.button(body, "先設定排除清單（已排除 ${s.exclusions.size} 個）", Tone.TONAL) {
                        task("讀取已安裝的 app…", { installedApps() }) { apps ->
                            AppPicker.show(this@MainActivity, apps, s.exclusions, AppPicker.Purpose.EXCLUDE) { chosen ->
                                task("儲存…", { synchronized(SyncEngine.lock) {
                                    check(!s.hasUsageGrant)
                                    s.exclusions = chosen
                                } }) { autoRecordFlow(0, done); notice("已儲存排除清單，尚未開始記錄") }
                            }
                        }
                    }
                    ui.button(body, "手動輸入要排除的套件", Tone.TEXT) {
                        appListEditor(exclusionsOnly = true, manual = true) { autoRecordFlow(0, done) }
                    }
                }
                footer {
                    // The button is reachable before scrolling, so what it starts and deletes is stated beside it.
                    if (!s.hasUsageGrant) ui.meta(this, startNotice(s, s.hasUsagePermission()), top = 4)
                    ui.button(this, "同意並繼續") {
                    if (s.hasUsageGrant) { next(); return@button }
                    task("開始記錄…", { synchronized(SyncEngine.lock) { require(!s.remotePaused && !s.isAuthRejected(credentials)); UsageCollector(this@MainActivity).reset(); s.enabled = true; JournalQueue(this@MainActivity).clearContexts() } }) {
                        SyncEngine.schedule(this@MainActivity); next()
                    }
                } }
            }
            1 -> {
                val granted = s.hasUsagePermission()
                ui.card(body).apply {
                    ui.body(this, "Android 需要你允許「使用情況存取」，PocketLog 才知道你什麼時候用了哪個 app。")
                    ui.meta(this, "在接下來的畫面找到 PocketLog，打開開關後按返回。", top = 8)
                }
                if (granted) { ui.banner(body, "已允許。", Kind.SUCCESS); ui.button(body, "繼續") { next() } }
                else ui.button(body, "開啟 Android 設定") { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            }
            2, 3 -> if (count == 0) {
                ui.card(body).apply {
                    ui.body(this, if (s.hasContextGrant) "先選擇 app，才能繼續設定。先前的畫面記錄同意仍有效，權限已開啟時，儲存後會立即記錄所選 app。"
                        else "先選擇願意記錄畫面的 app，下一步再決定是否同意。儲存選擇不會開始記錄畫面。")
                    ui.meta(this, "會排除已辨識的銀行、密碼管理及驗證器 app。請另行排除未辨識的敏感 app。未排除的 app 仍會記錄使用時段。", top = 8)
                }
                ui.meta(body, if (s.allowed.isEmpty()) "還沒有選擇 app。" else "所選 app 都已排除，無法記錄畫面。請改選其他 app，或檢查排除清單。", bottom = 8)
                    .setPadding(ui.dp(4), 0, ui.dp(4), 0)
                chooser(if (s.allowed.isEmpty()) "選擇 app" else "修改選擇", Tone.PRIMARY)
                ui.button(body, "檢查排除清單（已排除 ${s.exclusions.size} 個）", Tone.TONAL) {
                    appListEditor(exclusionsOnly = true) { autoRecordFlow(2, done) }
                }
                usageOnly()
            } else {
                val scope = ui.card(body)
                load(scope, "讀取 app 名稱…", { captureTargets(capturePackages(s)) }) {
                    captureTargetList(scope, it, if (s.hasContextGrant) "會記錄畫面的 app" else "你選擇的 app")
                    if (!s.hasContextGrant) ui.meta(scope, "尚未同意，現在不會記錄畫面。", top = 6)
                }
                chooser("修改選擇", Tone.TONAL)
                ui.card(body).apply {
                    (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(8)
                    if (s.contextEnabled && accessibilityServiceOn()) {
                        ui.body(this, "你已同意記錄${captureScope(s)}，可在設定調整或關閉。")
                    } else if (s.hasContextGrant) {
                        ui.body(this, "「輔助使用」讓 PocketLog 讀取所選 app 的畫面。你已同意記錄${captureScope(s)}，可在設定調整或關閉。")
                        ui.meta(this, "在接下來的畫面點「PocketLog」，打開後按返回。Android 會顯示一段標準警告。", top = 8)
                    } else {
                        ui.heading(this, "同意前先知道")
                        ui.point(this, "受保護的畫面", "不會截圖，但仍會記下看得到的文字。")
                        ui.point(this, "耗電", "全天耗電量尚未實測。")
                        ui.meta(this, "接著會列出記錄內容、保存多久和隱私限制，看完再決定。打開說明不會開始記錄。", top = 8)
                    }
                }
                if (accessibilityServiceOn() && s.contextEnabled) {
                    ui.banner(body, "「輔助使用」已開啟，不用再到 Android 設定。", Kind.SUCCESS)
                    ui.button(body, "繼續") { autoRecordFlow(4, done) }
                } else ui.button(body, if (s.hasContextGrant) "開啟 Android 設定" else "查看並決定是否同意") {
                    if (s.hasContextGrant) startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    else toggleContext(s, inSetup = true) {
                        // Cancelling leaves the grant off and returns here. With every permission in place, agreeing finishes the setup.
                        val complete = s.contextEnabled && !s.remotePaused && accessibilityServiceOn() && s.hasUsagePermission()
                        autoRecordFlow(if (complete) 4 else step, done)
                    }
                }
                usageOnly()
            }
            else -> {
                ui.card(body).apply {
                    ui.text(this, recordingSummary(s), 18f, bold = true, bottom = 8)
                    ui.body(this, "手機會在背景記錄，時間軸可以查看本機文字。" + if (credentials == null) "連接伺服器後，只會傳送仍在期限內的資料。" else "")
                    ui.meta(this, "隨時可以在「設定 → 記錄」調整或關閉。", top = 8)
                }
                ui.button(body, "完成") { done() }
            }
        }
    }

    private fun installedApps(): List<AppPicker.App> =
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), android.content.pm.PackageManager.ResolveInfoFlags.of(0))
            .take(AppPicker.MAX_APPS).map { AppPicker.App(it.activityInfo.packageName, RecordingRules.cap(it.loadLabel(packageManager).toString(), 80)) }
            .distinctBy { it.packageName }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })

    /** Packages whose screen would be recorded as soon as every grant is on. */
    private fun capturePackages(s: RecordingSettings): List<String> {
        val allowed = s.allowed
        val exclusions = s.exclusions
        return allowed.filter { RecordingRules.contextAllowed(it, allowed, exclusions, packageName) }
    }

    /** [label] is null when Android has no name for the package, so consent never shows a guessed one. */
    private data class CaptureTarget(val packageName: String, val label: String?)

    private fun captureTargets(packages: List<String>): List<CaptureTarget> {
        check(Looper.myLooper() != Looper.getMainLooper())
        // Line breaks and direction controls in a label could disguise the package below it.
        val unsafe = Regex("[\\p{Cc}\\s\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]+")
        return packages.map { app ->
            val label = runCatching {
                val info = packageManager.getApplicationInfo(app, android.content.pm.PackageManager.ApplicationInfoFlags.of(0))
                packageManager.getApplicationLabel(info).toString()
            }.getOrNull()?.replace(unsafe, " ")?.trim()?.let { RecordingRules.cap(it, 80) }?.takeIf { it.isNotBlank() && it != app }
            CaptureTarget(app, label)
        }.sortedWith(compareBy<CaptureTarget>({ it.label == null }, { it.label?.lowercase(Locale.ROOT) }, { it.packageName }))
    }

    /**
     * Name above package for every target. A long list opens in its own scrolling dialog.
     * [brief] keeps more than two apps to one line each, so the terms below them stay on the first screen.
     * One line per app also keeps a label from posing as two.
     */
    private fun captureTargetList(parent: ViewGroup, targets: List<CaptureTarget>, title: String, brief: Boolean = false) {
        val shared = targets.mapNotNull { it.label?.lowercase(Locale.ROOT) }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        fun name(target: CaptureTarget): String {
            val label = target.label ?: return "無法讀取名稱"
            return if (label.lowercase(Locale.ROOT) in shared) "$label（有同名 app）" else label
        }
        fun TextView.show(target: CaptureTarget) {
            val name = name(target)
            text = android.text.SpannableString("$name\n${target.packageName}").apply {
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, name.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.ForegroundColorSpan(Palette.MUTED), name.length + 1, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.RelativeSizeSpan(.87f), name.length + 1, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            contentDescription = "$name，套件 ${target.packageName}"
        }
        val heading = "$title（${targets.size} 個）"
        ui.heading(parent, heading)
        val unknown = targets.count { it.label == null }
        if (unknown > 0) ui.meta(parent, "$unknown 個讀不到名稱，可能已移除。請核對套件名稱。", bottom = 4)
        if (shared.isNotEmpty()) ui.meta(parent, "有 app 名稱相同，請用套件名稱分辨。", bottom = 4)
        val short = brief && targets.size > 2
        if (short) targets.take(4).forEach { target ->
            // Without a unique name, only the package tells the apps apart.
            ui.text(parent, target.label?.takeUnless { it.lowercase(Locale.ROOT) in shared } ?: target.packageName, 15f, bold = true).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                contentDescription = "${name(target)}，套件 ${target.packageName}"
            }
        } else targets.take(INLINE_TARGETS).forEach { ui.text(parent, "", 15f, top = 4, bottom = 4).show(it) }
        if (short || targets.size > INLINE_TARGETS) ui.button(parent, "查看全部 ${targets.size} 個 app", Tone.TONAL) {
            val list = android.widget.ListView(this).apply {
                divider = null
                adapter = object : android.widget.ArrayAdapter<CaptureTarget>(this@MainActivity, android.R.layout.simple_list_item_1, targets) {
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                        (super.getView(position, convertView, parent) as TextView).apply {
                            textSize = 15f; setTextColor(Palette.INK)
                            setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(8))
                            show(targets[position])
                        }
                }
            }
            dialog().setTitle(heading).setView(list).setPositiveButton("返回", null).showSecure()
        }
    }

    /** A shortcut in the opening summary to a section further down the same page. */
    private fun jumpChip(row: FlowRow, label: String, section: View) {
        ui.button(row, "$label ↓", Tone.CHIP) {
            // Input focus follows the tap, so a keyboard or screen reader continues from the section.
            section.isFocusable = true
            section.isFocusableInTouchMode = true
            section.requestFocus()
            val bounds = android.graphics.Rect()
            section.getDrawingRect(bounds)
            scroll.offsetDescendantRectToMyCoords(section, bounds)
            scroll.smoothScrollTo(0, (bounds.top - ui.dp(24)).coerceAtLeast(0))
        }.contentDescription = "跳到$label"
    }

    private fun neverCaptured(parent: ViewGroup) {
        ui.point(parent, "鎖定畫面和輸入欄", "略過 Android 標示有密碼或輸入欄的畫面。無法辨識所有敏感內容，例如圖片中的密碼。")
        ui.point(parent, "已排除的 app", "無法辨識所有敏感 app，請自行加入排除清單。")
        ui.point(parent, "受保護畫面的截圖", "若允許記錄畫面，仍可能保留文字。")
    }

    /**
     * Four limits that are easy to confuse: unsent data, this phone's text timeline, the server's journal
     * and the separately enabled replay copies. [s] adds what this phone has already agreed to.
     */
    private fun retentionNotes(parent: ViewGroup, s: RecordingSettings? = null) {
        fun box(title: String, term: String, long: Boolean, vararg details: String) {
            val box = ui.column(parent).apply {
                background = ui.shape(Palette.CANVAS, 12f, Palette.BORDER)
                setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(10))
                (layoutParams as LinearLayout.LayoutParams).apply { topMargin = ui.dp(4); bottomMargin = ui.dp(8) }
            }
            ui.flow(box, 8).apply {
                ui.text(this, title, 15f, bold = true).layoutParams = wrap()
                ui.pill(this, term, long)
            }
            details.forEach { ui.text(box, it, 14f, top = 2) }
        }
        box("手機尚未上傳", "畫面 $captureHours 小時，其他 $pendingHours 小時", false,
            "畫面文字和截圖最多等 $captureHours 小時上傳，使用時段和編輯等其他資料最多 $pendingHours 小時。過期不再補傳，空間不足時會更早刪除最舊的畫面。")
        box("手機時間軸", "最多 30 天", false,
            "只留使用時段和部分畫面文字，不含截圖。這裡看得到，不代表還能上傳。")
        box("已上傳的記錄和一般截圖", "伺服器長期保存", true,
            "可從設定刪除。超過空間上限時，從最舊的截圖開始刪除，文字保留。")
        val copies = "到期或超過張數會自動刪除，不影響一般截圖。"
        if (s == null) box("回放副本", "最多 24 小時", false, "另外開啟後才會保存，用來播放時段。手機和伺服器各保留最近 256 張。", copies)
        else box("回放副本", "最多 24 小時", false,
            if (s.hasReplayGrant) "伺服器：先前的授權仍保留。記錄截圖時才會恢復另存最近 256 張供回看。"
            else "伺服器：目前關閉。另外開啟「保存截圖供回看」才會另存。",
            if (s.localReplay) "手機：離線回放已開啟，上傳後仍加密保留最近 256 張。" else "手機：離線回放目前關閉，上傳後不另存。",
            copies)
    }

    /**
     * The whole screen-context disclosure. Everything that decides the answer comes first: apps, capture,
     * retention, AI and limits. The remaining detail expands in place, so 同意 never needs another screen.
     */
    private fun contextDisclosure(s: RecordingSettings, targets: List<CaptureTarget>): View = ui.column().apply {
        setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(8))
        if (targets.isEmpty()) {
            ui.heading(this, "會記錄畫面的 app（0 個）")
            ui.body(this, "目前沒有可擷取的 app。選擇後才會記錄畫面。")
        } else captureTargetList(this, targets, "會記錄畫面的 app", brief = true)
        lateinit var describe: (Boolean) -> Unit
        ui.switchRow(this, "也記錄截圖", "關閉就只記下畫面文字。", true) { describe(it) }.tag = CAPTURE_IMAGES
        val captured = ui.point(this, "擷取", "")
        ui.point(this, "受保護的畫面", "不會截圖，但仍會記下看得到的文字。")
        ui.point(this, "耗電", "全天耗電量尚未實測，用量可能增加。")
        ui.point(this, "期限", "未上傳的畫面最多在手機保留 $captureHours 小時，過期不再補傳。上傳後由伺服器長期保存。")
        val sent = ui.point(this, "AI", "")
        val limits = ui.point(this, "限制", "")
        // Every sentence names what this choice records, so the terms never describe the other one.
        describe = { images ->
            val what = if (images) "畫面文字和截圖" else "畫面文字"
            captured.text = ui.pointText("擷取", "所選 app 在前景時，每 10 秒及切換 app 時記下$what。未變動的畫面也會保留。")
            sent.text = ui.pointText("AI", "伺服器開啟自動整理時，會把${if (images) "畫面文字和適用的截圖" else what}傳給你設定的 AI 服務。")
            limits.text = ui.pointText("限制", "無法辨識所有敏感內容，${if (images) "文字和截圖都" else "文字"}可能含私人內容。請只選你願意記錄的 app。")
        }
        describe(true)
        // This grant is restored by the same tap, so it cannot wait inside the collapsed detail.
        if (s.hasReplayGrant) ui.point(this, "回放副本", "記錄截圖時，先前的授權會恢復，伺服器另存最近 256 張截圖，最多 24 小時。")
        if (targets.isNotEmpty()) ui.body(this, when {
            !accessibilityServiceOn() -> "按「同意」後會開啟 Android「輔助使用」設定。開齊權限後立即開始記錄。"
            s.hasUsagePermission() -> "Android 權限已開齊，按「同意」後立即開始記錄，不會再開啟系統設定。"
            else -> "「輔助使用」已開啟。按「同意」後，允許「使用情況存取」就會立即開始記錄。"
        }, top = 8)
        ui.meta(this, "之後可在「設定 → 記錄」分別關閉截圖和連續畫面，或在「進階」全部關閉。", top = 4)
        val detail = ui.column().apply {
            ui.heading(this, "截圖", top = 4)
            ui.point(this, "截圖大小", "每張最多 300 KB，優先保留原始尺寸。")
            ui.heading(this, "隱私限制", top = 16)
            ui.point(this, "會略過", "鎖定畫面和已辨識的輸入欄位畫面。圖片中的密碼等內容可能無法辨識。")
            ui.heading(this, "保存多久", top = 16)
            retentionNotes(this, s)
        }
        expandable(this, "完整說明", detail, "完整說明，包含隱私限制和各項保存期限")
    }

    /** What agreeing to usage periods does at once. With Android's permission already on, nothing else stands in between. */
    private fun startNotice(s: RecordingSettings, permitted: Boolean): String =
        (if (permitted) "「使用情況存取」已允許，按下後立即開始記錄未排除的 app" else "按下後，允許「使用情況存取」就會開始記錄未排除的 app") +
            (if (s.hasContextGrant) "，並恢復先前同意的${captureScope(s)}" else "") + "。" + clearsPending

    /** Disclose retained independent choices before releasing an upstream capture gate. */
    private fun savedCaptureDisclosure(s: RecordingSettings): String {
        if (!s.hasContextGrant) return ""
        val saved = buildList {
            add("畫面文字（${effectiveAllowedCount(s)} 個 app）")
            if (s.hasImagesGrant) add("截圖")
            if (s.hasContinuousGrant) add("連續畫面記錄")
            if (s.hasImagesGrant && s.hasReplayGrant) add("保存截圖供回看")
        }
        return "\n\n恢復後會沿用這支手機已同意的：" + saved.joinToString("、") + "。若只想記錄使用時段，請先到「設定 → 進階」關閉「畫面記錄」。"
    }

    /** Appended to every confirmation whose action calls [JournalQueue.clearContexts]. */
    private val clearsPending = "這支手機所有待傳的畫面文字和截圖都會刪除，已上傳的記錄不受影響。"

    private fun captureScope(s: RecordingSettings): String = listOfNotNull("畫面文字", "截圖".takeIf { s.hasImagesGrant },
        "連續畫面".takeIf { s.hasContinuousGrant }).joinToString("、")

    private fun manageRemotePause(s: RecordingSettings, after: () -> Unit = { settings() }) {
        task("讀取狀態…", {
            val control = api().request("/v1/collection")
            val targets = if (control.getBoolean("paused") && s.hasUsageGrant && s.hasContextGrant)
                captureTargets(capturePackages(s)) else emptyList()
            control to targets
        }, failed = { after() }) { (control, targets) ->
            val paused = !control.getBoolean("paused")
            // Another device may have changed the server since this phone last synced.
            val stale = if (paused == s.remotePaused) "伺服器已在別處${if (paused) "恢復" else "暫停"}記錄，這支手機還沒同步。\n\n" else ""
            val message = stale +
                if (paused) "伺服器會拒收新的記錄，並刪除還沒整理的畫面文字和截圖。這支手機待傳的使用時段、畫面文字和截圖也會刪除。\n\n其他手機下次連線才會停止。離線手機若到恢復後才連線，可能補傳暫停期間仍在期限內的記錄。"
                else "每台裝置會依自己原本的設定繼續記錄。暫停期間一直離線的手機可能沒收到暫停，連線後可能補傳仍在期限內的記錄。" +
                    if (s.hasUsageGrant) savedCaptureDisclosure(s) else "這支手機的自動記錄仍維持關閉。"
            fun applyChange() {
                task("更新…", {
                    synchronized(SyncEngine.lock) {
                        val result = api().request("/v1/collection", JSONObject(control.toString()).put("paused", paused), "PUT")
                        SyncEngine.applyCollectionState(this@MainActivity, paused); result
                    }
                }, failed = { after() }) { after(); notice(if (paused) "已暫停所有裝置" else "已恢復記錄") }
            }
            if (targets.isEmpty()) {
                confirm(if (paused) "暫停所有裝置？" else "恢復所有裝置？", message, if (paused) "暫停" else "恢復", after, ::applyChange)
            } else {
                val detail = ui.column().apply {
                    setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(8))
                    ui.body(this, message, bottom = 12)
                    captureTargetList(this, targets, "這支手機會記錄畫面的 app")
                }
                confirm("恢復所有裝置？", detail, "恢復", after, ::applyChange)
            }
        }
    }

    private fun disableContext(s: RecordingSettings, cancel: () -> Unit, after: () -> Unit) {
        val effect = if (s.contextEnabled) "畫面文字、截圖和連續畫面都會停止，只記錄 app 使用時段。" else "會撤回保留的授權。恢復記錄後只記錄 app 使用時段。"
        confirm("關閉畫面記錄？", "$effect${clearsPending}手機時間軸已有的文字摘要和回放副本仍會保留。", "關閉", cancel) {
            task("關閉中…", {
                synchronized(SyncEngine.lock) {
                    s.contextEnabled = false
                    s.analysisConsent = false
                    JournalQueue(this@MainActivity).clearContexts()
                }
            }, failed = { cancel() }) { after(); notice("已關閉畫面記錄，待傳畫面已刪除") }
        }
    }

    private fun toggleContext(s: RecordingSettings, inSetup: Boolean = false, after: () -> Unit = { settings() }) {
        if (s.hasContextGrant) return disableContext(s, after, after)
        if (s.isAuthRejected(credentials)) { connectionRecovery(); return }
        if (!s.enabled) { autoRecordFlow(0) { settings() }; return }
        val allowed = s.allowed
        val exclusions = s.exclusions
        val token = generation
        val selected = allowed.filter { RecordingRules.contextAllowed(it, allowed, exclusions, packageName) }
        // Consent always names its apps, so an empty or fully excluded list goes to the picker first.
        if (selected.isEmpty()) {
            if (inSetup) after() else autoRecordFlow(2, after)
            notice("請先選擇要記錄畫面的 app", Kind.INFO)
            return
        }
        fun ask(targets: List<CaptureTarget>) {
          val terms = contextDisclosure(s, targets)
          confirm("開啟畫面記錄？", terms, "同意", after) {
            val images = terms.findViewWithTag<android.widget.Switch>(CAPTURE_IMAGES).isChecked
            task("開啟中…", { synchronized(SyncEngine.lock) {
                check(s.allowed == allowed && s.exclusions == exclusions)
                s.grantContinuousContext(images)
            } }, failed = { after() }) {
                after()
                // Android settings only when something is still missing there.
                when {
                    !accessibilityServiceOn() -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    s.remotePaused -> notice("已同意。所有裝置目前暫停，恢復後才會開始記錄。", Kind.WARN)
                    s.hasUsagePermission() -> notice(if (images) "已同意，開始記錄所選 app 的畫面文字和截圖。" else "已同意，開始記錄所選 app 的畫面文字，不含截圖。")
                    else -> notice("已同意。還要允許「使用情況存取」，才會開始記錄。", Kind.WARN)
                }
            }
          }
        }
        task("讀取 app 名稱…", { captureTargets(selected) }, failed = { after() }) { targets ->
            if (generation != token) return@task
            notice("尚未開啟畫面記錄，請先確認範圍。", Kind.INFO)
            ask(targets)
        }
    }

    private fun toggleImages(s: RecordingSettings, on: Boolean) {
        if (!on) {
            val replay = if (s.hasReplayGrant) "「保存截圖供回看」的授權會保留，重新開啟截圖後恢復生效。" else ""
            confirm("關閉截圖？", "之後不會再截圖，畫面文字授權不變。$clearsPending$replay", "關閉", { settings() }) {
                task("關閉截圖…", { synchronized(SyncEngine.lock) { s.imagesEnabled = false; JournalQueue(this@MainActivity).clearContexts() } }, failed = { settings() }) { settings(); notice("已關閉截圖，待傳的畫面文字和截圖已刪除。") }
            }
            return
        }
        val replay = s.hasReplayGrant
        val hint = if (replay) "也會恢復在伺服器保存截圖供回看（最多 24 小時、256 張）。" else ""
        confirm("開啟截圖？", "在已允許的 app 中，每 10 秒及切換 app 時，會一併記錄截圖。截圖可能含有私人內容，連線後依設定上傳。$hint", "開啟", { settings() }) {
            task("開啟截圖…", { synchronized(SyncEngine.lock) {
                require(s.contextEnabled && s.hasReplayGrant == replay)
                s.imagesEnabled = true
            } }, failed = { settings() }) { settings(); notice("已開啟截圖") }
        }
    }

    private fun toggleReplay(s: RecordingSettings, after: () -> Unit) {
        if (s.hasReplayGrant) {
            confirm("關閉保存截圖供回看？", "之後不再於伺服器另存截圖。${clearsPending}伺服器已有的回看副本會在 24 小時內到期。", "關閉", after) {
                task("關閉中…", { synchronized(SyncEngine.lock) { s.replayConsent = false; JournalQueue(this@MainActivity).clearContexts() } }, failed = { after() }) { after(); notice("已關閉保存截圖供回看，待傳畫面已刪除") }
            }
            return
        }
        if (s.isAuthRejected(credentials)) { connectionRecovery(); return }
        if (!s.imagesEnabled) { after(); notice("請先開啟截圖", Kind.WARN); return }
        confirm("保存截圖供回看？", "之後的截圖會在伺服器另外保存一份截圖（最多 24 小時、256 張），可以從活動卡打開回看。可能包含私人內容。關閉時不會刪除已保存的截圖，它們會自然到期。\n\n開啟時，$clearsPending", "同意", after) {
            task("更新…", { synchronized(SyncEngine.lock) { require(s.imagesEnabled); s.replayConsent = true; JournalQueue(this@MainActivity).clearContexts() } }, failed = { after() }) { after(); notice("已開啟保存截圖供回看") }
        }
    }

    private fun privacyShieldDialog(s: RecordingSettings, after: () -> Unit) {
        confirm("略過疑似密碼的畫面", "開啟時，畫面文字出現疑似 API 金鑰、token、密碼或 13–19 位長數字時，整個畫面都不記錄。這是保守的文字檢查，可能誤判，也認不出只在圖片裡的秘密。Android 標示有密碼或輸入欄位的畫面仍會略過。\n\n${if (s.privacyShield) "關閉" else "開啟"}時，$clearsPending",
            if (s.privacyShield) "關閉檢查" else "開啟檢查", after) {
            task("更新…", { synchronized(SyncEngine.lock) { s.privacyShield = !s.privacyShield; JournalQueue(this@MainActivity).clearContexts() } }, failed = { after() }) { after(); notice(if (s.privacyShield) "已開啟檢查" else "已關閉檢查", Kind.INFO) }
        }
    }

    private fun appListsPage() = appListEditor(exclusionsOnly = false) { settings() }

    /**
     * Edits a draft; only 儲存 writes it. [exclusionsOnly] is used before consent and while the server is
     * paused, and never changes the capture allowlist, a grant or the pause itself.
     */
    private fun appListEditor(exclusionsOnly: Boolean, manual: Boolean = false, back: () -> Unit) {
        val s = RecordingSettings(this@MainActivity)
        val draft = appListDraft?.takeIf { (it.allowed == null) == exclusionsOnly }
        appListDraft = draft
        val savedAllowed = s.allowed
        val savedExcluded = s.exclusions
        var leave = back
        // No tabs here: every way out passes the unsaved-changes check.
        val body = screen(if (exclusionsOnly) "排除的 app" else "記錄哪些 app", "儲存後才會生效", tab = Tab.SETTINGS, nav = false, back = { leave() })
        val subtitle = headerSubtitle
        if (exclusionsOnly) ui.banner(body, when {
            !s.hasUsageGrant -> "儲存清單不會開始記錄，也不會開啟任何授權。"
            s.remotePaused -> "記錄目前暫停。儲存清單不會恢復記錄，恢復後才會套用。"
            else -> "儲存後立即套用，不會開啟任何授權。"
        })
        var allowed: EditText? = null
        var allowedSummary: TextView? = null
        var suggest: View? = null
        if (!exclusionsOnly) ui.card(body).apply {
            ui.heading(this, "要記錄畫面的 app")
            ui.meta(this, "只有這些 app 會被記下畫面文字，以及你開啟的截圖。")
            allowedSummary = ui.body(this, "", top = 8, bottom = 4)
            ui.button(this, "選擇可記錄畫面的 app", Tone.TONAL) { allowed?.let { chooseApps(it, suggest = false) } }
            suggest = ui.button(this, "查看預勾的建議清單", Tone.TEXT) { allowed?.let { chooseApps(it, suggest = true) } }
        }
        val excludedSummary: TextView
        val excluded: EditText
        ui.card(body).apply {
            ui.heading(this, if (exclusionsOnly) "完全不記錄" else "排除的 app")
            ui.meta(this, "連使用時段也不記，並優先於記錄清單。已辨識的銀行、密碼管理與驗證器 app 會自動排除，其他敏感 app 請自行加入。")
            excludedSummary = ui.body(this, "", top = 8, bottom = 4)
            ui.button(this, "選擇要排除的 app", Tone.TONAL) { page.findViewWithTag<EditText>("excluded-packages")?.let { chooseApps(it, suggest = false) } }
        }
        val toggle = ui.button(body, "", Tone.TEXT) {}
        val advanced = ui.card(body).apply {
            ui.meta(this, "每行一個完整套件名稱，大小寫有別。選擇器沒列出的 app 可在這裡加入。")
            if (!exclusionsOnly) allowed = ui.field(this, "記錄畫面的套件", "例如 org.example.reader", Field.MULTILINE, draft?.allowed ?: savedAllowed.sorted().joinToString("\n"))
            excluded = ui.field(this, "排除的套件", "例如 com.example.private", Field.MULTILINE, draft?.excluded ?: savedExcluded.sorted().joinToString("\n"))
            excluded.tag = "excluded-packages"
        }
        fun expand(open: Boolean) {
            advanced.visibility = if (open) View.VISIBLE else View.GONE
            toggle.text = if (open) "收合手動輸入 ▴" else "手動輸入套件名稱 ▾"
            toggle.contentDescription = "手動輸入套件名稱"
            toggle.stateDescription = if (open) "已展開" else "已收合"
        }
        fun parse(field: EditText?): Set<String>? = runCatching { RecordingRules.packages(field?.text?.toString().orEmpty()) }.getOrNull()
        // A field with an error stays open so the error remains visible.
        toggle.setOnClickListener { expand(advanced.visibility != View.VISIBLE || listOfNotNull(allowed, excluded).any { parse(it) == null }) }
        fun dirty() = parse(excluded) != savedExcluded || (!exclusionsOnly && parse(allowed) != savedAllowed)
        fun summary(packages: Set<String>?): String = when {
            packages == null -> "套件名稱格式有誤，請在手動輸入中修正。"
            packages.isEmpty() -> "尚未選擇"
            else -> "已選 ${packages.size} 個：" + packages.map { appNames.name(it) }.sorted().take(3).joinToString("、") + if (packages.size > 3) "…" else ""
        }
        val token = generation
        val labelled = mutableSetOf<String>()
        fun update() {
            val out = parse(excluded)
            // Device labels are read off the main thread, once per package; known names show until then.
            val fresh = (out.orEmpty() + parse(allowed).orEmpty()) - labelled
            if (fresh.isNotEmpty()) {
                labelled += fresh
                executor.execute {
                    runCatching { prepareApps(fresh.asSequence()) }
                    runOnUiThread { if (token == generation && !isDestroyed) update() }
                }
            }
            excludedSummary.text = summary(out)
            allowedSummary?.let { view ->
                val chosen = parse(allowed)
                val blocked = chosen?.count { !RecordingRules.contextAllowed(it, chosen, out ?: savedExcluded, packageName) } ?: 0
                view.text = summary(chosen) + if (blocked > 0) "\n其中 $blocked 個已排除，不會記錄畫面。" else ""
            }
            suggest?.visibility = if (allowed?.text.isNullOrBlank()) View.VISIBLE else View.GONE
            val changed = dirty()
            subtitle?.text = if (changed) "有未儲存的變更" else "儲存後才會生效"
            appListDraft = if (changed) AppListDraft(allowed?.text?.toString(), excluded.text.toString(), manual) else null
        }
        for (field in listOfNotNull(allowed, excluded)) {
            field.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            field.addTextChangedListener(watcher { field.error = null; update() })
        }
        expand(manual || listOfNotNull(allowed, excluded).any { parse(it) == null })
        update()
        fun close(message: String?) { appListDraft = null; back(); if (message != null) notice(message) }
        fun save() {
            val invalid = listOfNotNull(allowed, excluded).firstOrNull { parse(it) == null }
            if (invalid != null) {
                val message = "請輸入完整的套件名稱，例如 com.example.app"
                expand(true); invalid.error = message; invalid.requestFocus(); notice(message, Kind.WARN)
                return
            }
            val newExcluded = requireNotNull(parse(excluded))
            val newAllowed = if (exclusionsOnly) null else requireNotNull(parse(allowed))
            when {
                !dirty() -> close("清單沒有變更")
                s.hasUsageGrant -> saveAppLists(s, newAllowed, newExcluded) { close("已儲存") }
                exclusionsOnly -> commitAppLists({
                    check(!s.hasUsageGrant)
                    s.exclusions = newExcluded
                }) { close("已儲存排除清單，尚未開始記錄") }
                else -> saveAppLists(s, newAllowed, newExcluded) { close("已儲存") }
            }
        }
        leave = {
            if (!dirty()) close(null)
            else dialog().setTitle("要儲存變更嗎？").setMessage("清單還沒儲存。不儲存就離開，這次修改不會保留。")
                .setPositiveButton("儲存") { _, _ -> save() }
                .setNegativeButton("不儲存") { _, _ -> close(null) }
                .setNeutralButton("繼續編輯", null).showSecure()
        }
        footer { ui.button(this, "儲存") { if (!busy) save() } }
    }

    /** Actions that stay below the scrolling page. [screen] removes them with the page they belong to. */
    private fun footer(build: LinearLayout.() -> Unit) {
        // On a short screen with large text a fixed bar would cover most of what it asks about. End the page with it instead.
        if (resources.configuration.run { screenHeightDp / fontScale < 400f }) {
            ui.column(page).build()
            return
        }
        val bar = ui.column().apply {
            setBackgroundColor(Palette.CANVAS); setPadding(page.paddingLeft, ui.dp(4), page.paddingRight, ui.dp(8))
            build()
        }
        appListActions = bar
        shell.addView(bar, shell.indexOfChild(scroll) + 1, ui.lp())
    }

    /** [allowed] is null when only exclusions change. Neither list grants or resumes anything. */
    private fun saveAppLists(s: RecordingSettings, allowed: Set<String>?, exclusions: Set<String>?, after: () -> Unit) {
        val excluded = exclusions ?: s.exclusions
        val chosen = allowed ?: s.allowed
        val scope = when {
            s.hasContextGrant -> "儲存後允許記錄 ${chosen.count { RecordingRules.contextAllowed(it, chosen, excluded, packageName) }} 個 app 的畫面。" +
                if (s.remotePaused) "目前暫停中，恢復後才會生效。" else ""
            allowed != null -> "這次只儲存選擇，另行同意後才會記錄畫面。"
            else -> ""
        }
        confirm(if (allowed == null) "儲存排除清單？" else "儲存新的記錄範圍？", "$scope${clearsPending}包括其他 app 的待傳畫面。", "儲存") {
            commitAppLists({
                if (exclusions != null) s.exclusions = exclusions
                if (allowed != null) s.allowed = allowed
                JournalQueue(this@MainActivity).clearContexts()
                if (exclusions != null) UsageCollector(this@MainActivity).reset()
            }, after)
        }
    }

    // Both the pre-consent and confirmed paths submit a snapshot, possibly waiting behind a sync.
    private fun commitAppLists(write: () -> Unit, after: () -> Unit) {
        val unlock = if (busy) ({}) else lockPage()
        task("儲存…", { synchronized(SyncEngine.lock, write) }, failed = { unlock() }) { after() }
    }

    private fun chooseApps(field: EditText, suggest: Boolean) {
        // Views belong to the main thread, including validation of a manually edited list.
        val initial = try {
            RecordingRules.packages(field.text.toString())
        } catch (_: IllegalArgumentException) {
            val message = "請輸入完整的套件名稱，例如 com.example.app"
            field.error = message
            field.requestFocus()
            notice(message, Kind.WARN)
            return
        }
        field.error = null
        task("讀取已安裝的 app…", { installedApps() }) { apps ->
            val start = if (suggest && initial.isEmpty()) RecordingRules.suggested(apps.map { it.packageName }, RecordingSettings(this).exclusions, packageName) else initial
            AppPicker.show(this@MainActivity, apps, start) { chosen ->
                field.setText(chosen.sorted().joinToString("\n"))
                notice("已填入清單，按「儲存」後才會生效", Kind.INFO)
            }
            notice("選好後記得按「儲存」", Kind.INFO)
        }
    }

    private fun helpPage() {
        val body = screen("說明", null, tab = Tab.SETTINGS, back = { settings() }, refresh = { helpPage() })
        val s = RecordingSettings(this@MainActivity)
        ui.card(body, padding = 8).apply {
            ui.row(this, "伺服器", host(), onClick = null)
            ui.row(this, "記錄", recordingSummary(s), onClick = null)
            CaptureDiagnostics.snapshot().let { last -> if (last.atMs != null) ui.row(this, "最近一次記錄", "${clock(last.atMs)} · ${last.outcome.title}") { captureDiagnostics { helpPage() } } }
            ui.row(this, lastSyncText(s.lastSync), s.status()) { syncHealth { helpPage() } }
        }
        ui.groupLabel(body, "時間軸沒有活動時")
        ui.card(body).apply {
            step(this, "1", "確認自動記錄", "在「設定 → 記錄」開啟自動記錄並允許使用情況存取。Android 約每 15 分鐘整理一次使用時段。")
            step(this, "2", "檢查畫面授權", "需要畫面文字或截圖時，再選擇 app 並開啟輔助使用。排除清單優先。")
            step(this, "3", "查看同步診斷", "手機會依設定上傳，也可在時間軸手動上傳。${pendingLimit}更換 AI 後須重新開啟自動整理。")
            ui.button(this, "查看同步診斷", Tone.TONAL) { syncHealth { helpPage() } }
        }
        ui.groupLabel(body, "目前限制")
        ui.card(body).apply {
            ui.meta(this, "手機在擷取前排除敏感畫面，沒有截圖自動遮罩，請不要允許敏感 app。受保護的畫面（例如影片、銀行 app）Android 不提供截圖，只會記錄文字。全天耗電量仍待實機量測。")
            ui.button(this, "使用文件與原始碼（GitHub）", Tone.OUTLINE) { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/skyhong2002/PocketLog"))) }
        }
    }

    private fun captureDiagnostics(back: () -> Unit) {
        val body = screen("最近一次記錄", "只在這支手機，不含畫面內容", tab, back = back, action = Triple(R.drawable.ic_sync, "重新檢查", { captureDiagnostics(back) }), refresh = { captureDiagnostics(back) })
        val settings = RecordingSettings(this)
        if (settings.isAuthRejected(credentials)) connectionRecoveryCallout(body)
        else if (!settings.contextEnabled || !settings.hasUsagePermission() || !accessibilityServiceOn())
            callout(body, recordingSummary(settings), Kind.INFO, "前往設定") { settings() }
        else if (effectiveAllowedCount(settings) == 0) callout(body, "還沒有選擇要記錄的 app，或全部都被排除。", Kind.WARN, "選擇 app") { appListsPage() }
        val state = CaptureDiagnostics.snapshot()
        ui.card(body).apply {
            ui.text(this, state.outcome.title, 19f, bold = true)
            ui.meta(this, state.atMs?.let { stamp(it) } ?: "這次開啟 app 之後還沒有結果", top = 4)
            ui.body(this, state.outcome.detail, top = 12)
            ui.heading(this, "最近一次保存", top = 16)
            ui.body(this, state.lastQueuedMs?.let { stamp(it) } ?: "還沒有", top = 6)
        }
        ui.card(body).apply {
            ui.heading(this, "哪些畫面會略過？")
            ui.body(this, "沒有在「記錄哪些 app」裡的 app、排除的 app、鎖定畫面，以及有密碼或輸入欄位的畫面（包含搜尋列和訊息輸入框）。關閉連續畫面記錄時，才會略過相同畫面。", top = 8)
            ui.body(this, "受保護的畫面（例如影片、銀行 app）Android 不提供截圖，PocketLog 不會繞過，只記錄 app 名稱與畫面文字。", top = 10)
            ui.meta(this, "這頁只保留這次開啟 app 期間的一個結果，不保存 app 名稱、畫面文字或圖片，也不會上傳。", top = 12)
        }
    }

    // ---------------------------------------------------------------- AI settings

    private fun aiSettings(back: () -> Unit) {
        val body = screen("AI", "整理截圖、產生回顧、回答問題", tab = null, back = back, nav = false)
        val slot = ui.column(body)
        load(slot, "讀取 AI 設定…", { api().request("/v1/ai") }) { config -> renderAiForm(slot, config, back) }
    }

    private fun aiState(config: JSONObject): String =
        if (config.optBoolean("enabled")) "已連接：${AiProviders.detect(config.optString("protocol"), config.optString("endpoint")).short} · ${config.optString("model")}" else "尚未設定 AI"

    /**
     * Order: AI 服務 → (API 網址 for 自訂) → 金鑰 → 模型 + 載入模型清單 → 讓 AI 看截圖 → 測試並儲存 → 自動化.
     */
    private fun renderAiForm(slot: LinearLayout, config: JSONObject, back: () -> Unit) {
        if (!config.optBoolean("available")) { ui.empty(slot, "伺服器還不支援在 app 裡設定 AI", "請先更新 PocketLog 伺服器。"); return }
        val enabled = config.optBoolean("enabled")
        rememberAi(config)
        val saved = if (enabled) AiProviders.detect(config.optString("protocol"), config.optString("endpoint")) else AiProviders.Preset.OPENAI
        headerSubtitle?.apply { text = aiState(config); visibility = View.VISIBLE }
        val presets = AiProviders.Preset.entries
        var current = saved
        val form = ui.card(slot)
        ui.text(form, "AI 服務", 14f, Palette.INK, bold = true, bottom = 4)
        val grid = ui.column(form)
        val providerHint = ui.text(form, "", 13f, Palette.MUTED, top = 2)
        val endpointStart = form.childCount
        val endpoint = ui.field(form, "API 網址", "http://127.0.0.1:8317/v1", Field.URL, if (enabled && saved.needsEndpoint) config.optString("endpoint").removeSuffix("/chat/completions") else "",
            help = "填到 /v1 就好，伺服器會自動加上 /chat/completions。公開網路要用 https。")
        val endpointViews = (endpointStart until form.childCount).map { form.getChildAt(it) }
        val key = ui.field(form, "API 金鑰", "", Field.SECRET)
        val keyLink = quietAction(form, "", Palette.ACCENT_DARK) { current.keyUrl?.let { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(it))) } }.apply {
            setPadding(0, ui.dp(8), ui.dp(12), ui.dp(8)); paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            setCompoundDrawablesRelative(null, null, scaled(R.drawable.ic_external, 16, Palette.ACCENT_DARK), null); compoundDrawablePadding = ui.dp(4)
        }
        val model = ui.field(form, "模型", "", Field.TEXT, if (enabled) config.optString("model") else saved.suggestedModel, help = "已填入建議的模型，可以改，或載入清單選擇。")
        fun requestBase(preset: AiProviders.Preset): JSONObject? {
            val url = runCatching { preset.endpoint(model.text.toString().ifBlank { preset.suggestedModel.ifBlank { "model" } }, endpoint.text.toString()) }.getOrNull() ?: return null
            return JSONObject().put("protocol", preset.protocol).put("endpoint", url).also { if (key.text.isNotBlank()) it.put("api_key", key.text.toString().trim()) }
        }
        lateinit var loadModels: Button
        loadModels = ui.button(form, "載入模型清單", Tone.OUTLINE) {
            val request = requestBase(current) ?: run { notice("請先檢查 API 網址。", Kind.WARN); return@button }
            loadModels.isEnabled = false; loadModels.text = "載入中…"
            fun restore() { loadModels.isEnabled = true; loadModels.text = "載入模型清單" }
            task("讀取模型清單…", { try { api().request("/v1/ai/models", request) } finally { request.remove("api_key") } }, failed = { error ->
                restore()
                notice(when ((error as? ApiFailure)?.status) {
                    429 -> "伺服器正在測試 AI，請稍後再試。"
                    502 -> "讀不到模型清單，請確認網址與金鑰；也可以直接輸入模型名稱。"
                    404 -> "伺服器還不支援載入模型清單，請直接輸入模型名稱。"
                    else -> describe(error)
                }, Kind.WARN)
            }) { response ->
                restore()
                val list = response.optJSONArray("models") ?: JSONArray()
                val ids = (0 until list.length()).map { list.getString(it) }
                if (ids.isEmpty()) { notice("沒有找到模型，請直接輸入模型名稱。", Kind.WARN); return@task }
                dialog().setTitle("選擇模型").setItems(ids.toTypedArray()) { _, which -> model.setText(ids[which]) }.setNegativeButton("取消", null).showSecure()
            }
        }.apply { layoutParams = wrap().apply { topMargin = ui.dp(4); bottomMargin = ui.dp(12) } }
        val savedImages = if (enabled) config.optBoolean("image_support") else saved.vision
        lateinit var unsavedNote: TextView
        fun unsaved(on: Boolean) { unsavedNote.visibility = if (on == savedImages) View.GONE else View.VISIBLE }
        val images = ui.switchRow(form, "讓 AI 看截圖", "開啟後，若另行同意自動整理，畫面文字與截圖都可能傳給這項服務。只想傳文字可關閉。", if (enabled) config.optBoolean("image_support") else saved.vision) { unsaved(it) }
        unsavedNote = ui.text(form, "尚未儲存。按「測試並儲存」後才會生效。", 13f, Palette.WARN_INK, bottom = 8).apply {
            visibility = View.GONE; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val buttons = mutableListOf<Button>()
        var refreshNote: () -> Unit = {}
        fun paint() {
            presets.forEachIndexed { i, preset ->
                val on = preset == current
                // Rounded-rectangle tiles (12 dp); selection is a tonal fill, never a dark outline.
                buttons[i].background = ui.ripple(ui.shape(if (on) Palette.ACCENT_SOFT else Palette.PAPER, 12f, if (on) null else Palette.BORDER), 12f)
                buttons[i].setTextColor(Palette.ACCENT_DARK)
                buttons[i].typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                val name = (if (on) "✓ " else "") + preset.short
                buttons[i].text = if (preset.needsEndpoint) android.text.SpannableString("$name\nOpenAI 相容（CLIProxyAPI、LiteLLM、Ollama…）").apply {
                    setSpan(android.text.style.RelativeSizeSpan(.75f), name.length + 1, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(android.text.style.ForegroundColorSpan(Palette.MUTED), name.length + 1, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else name
                buttons[i].isSelected = on; buttons[i].contentDescription = preset.label + if (on) "，已選取" else ""
            }
            providerHint.visibility = View.GONE
            keyLink.text = "取得 ${current.short} API 金鑰"
            keyLink.visibility = if (current.keyUrl != null) View.VISIBLE else View.GONE
            key.hint = when {
                enabled && config.optBoolean("has_key") && current == saved -> "已儲存金鑰 ••••，貼上新的會取代"
                current.needsEndpoint -> "代理不需要金鑰可留白"
                else -> "貼上金鑰"
            }
            endpointViews.forEach { it.visibility = if (current.needsEndpoint) View.VISIBLE else View.GONE }
            refreshNote()
        }
        // Equal-width two-column grid, text left-aligned, ✓ on the selected tile.
        var gridRow: LinearLayout? = null
        presets.forEachIndexed { index, preset ->
            if (index % 2 == 0) gridRow = ui.horizontal(grid, 8).apply { (layoutParams as LinearLayout.LayoutParams).bottomMargin = ui.dp(8) }
            buttons += ui.button(gridRow, preset.short, Tone.CHIP, 1f) {
                if (preset == current) return@button
                // Keep a typed model; replace an untouched suggestion with the new provider's one.
                if (model.text.isBlank() || model.text.toString() == current.suggestedModel || (enabled && model.text.toString() == config.optString("model"))) model.setText(preset.suggestedModel)
                images.isChecked = preset.vision
                current = preset; paint()
            }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(ui.dp(14), ui.dp(10), ui.dp(12), ui.dp(10)) }
        }
        if (presets.size % 2 == 1) gridRow?.addView(View(this), ui.lp(0, 1, weight = 1f))
        paint()
        ui.text(form, "儲存時只用固定文字測試，不含日誌。金鑰加密傳到你的伺服器，不會傳回手機。API 費用由你自己的帳號支付。", 13f, Palette.MUTED, top = 8)
        ui.button(form, "測試並儲存") {
            val preset = current
            val url = runCatching { preset.endpoint(model.text.toString(), endpoint.text.toString()) }.getOrNull()
            if (url == null) { notice(if (model.text.isBlank()) "請填寫模型" else "請檢查 API 網址：公開網路要用 https，不能包含金鑰或查詢參數。", Kind.WARN); return@button }
            val request = JSONObject().put("protocol", preset.protocol).put("endpoint", url).put("model", model.text.toString().trim())
                .put("response_format", config.optString("response_format").ifBlank { "json_schema" }).put("image_support", images.isChecked)
            if (key.text.isNotBlank()) request.put("api_key", key.text.toString().trim())
            confirm("儲存並測試？", "設定會存到你的伺服器，並送一段固定的測試文字到 ${AiProviders.host(url)}（不含你的記錄）。儲存後「自動整理活動」會先關閉，確認沒問題後再打開。", "儲存並測試") {
                // Do not keep the key in the editor across the network call or Activity destruction.
                key.text.clear()
                task("儲存並測試…", {
                    synchronized(SyncEngine.lock) {
                        val api = api()
                        val stored = try { api.request("/v1/ai", request, "PUT") } finally { request.remove("api_key") }
                        // The probe is bound to the identity just saved; a changed provider returns 409 and is not retried.
                        val test: Throwable? = if (!stored.optBoolean("probe_provider_binding")) UnsupportedOperationException()
                            else runCatching { api.request("/v1/ai/test", JSONObject().put("provider_id", stored.getString("provider_id"))) }.exceptionOrNull()
                        stored to test
                    }
                }, failed = { error -> aiResult = "沒有儲存：${describe(error)}" to Kind.ERROR; aiSettings(back) }) { (_, test) ->
                    aiResult = when {
                        test == null -> "✓ 測試成功，已儲存。可以打開下方的「自動整理活動」。" to Kind.SUCCESS
                        test is UnsupportedOperationException -> "已儲存，但伺服器版本較舊，無法測試；請更新伺服器。" to Kind.WARN
                        test is ApiFailure && test.status == 409 -> "設定剛被其他裝置改過，沒有測試。請核對後再試。" to Kind.WARN
                        else -> "已儲存，但測試失敗：${describe(test)}" to Kind.ERROR
                    }
                    aiSettings(back)
                }
            }
        }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(12) }
        val testNote = ui.text(form, "", 13f, Palette.MUTED, top = 4)
        fun updateTestNote() {
            val target = AiProviders.host(runCatching { current.endpoint(model.text.toString().ifBlank { current.suggestedModel.ifBlank { "model" } }, endpoint.text.toString()) }.getOrNull())
            testNote.text = if (target.isBlank()) "會送一段固定的測試文字（不含你的記錄）。" else "會送一段固定的測試文字到 $target（不含你的記錄）。"
        }
        updateTestNote()
        endpoint.addTextChangedListener(watcher { updateTestNote() })
        refreshNote = { updateTestNote() }
        aiResult?.let { (message, kind) -> ui.banner(form, message, kind, 0).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(8); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE } }
        aiResult = null
        if (enabled) {
            // Final 停用 AI row: destructive text with a divider above it.
            form.addView(View(this).apply { setBackgroundColor(Palette.HAIRLINE) }, ui.lp(height = 1, top = 16))
            form.apply {
              quietAction(this, "停用 AI", Palette.DANGER) {
                confirm("停用 AI？", "會刪除伺服器上的 AI 設定與金鑰，無法復原。已送出的請求無法撤回，已產生的活動卡與回顧會保留。", "停用並刪除") {
                    task("停用 AI…", { synchronized(SyncEngine.lock) { api().request("/v1/ai", method = "DELETE") } }) { aiConfigured = false; aiAutomatic = false; aiSettings(back); notice("已停用並刪除金鑰") }
                }
              }
              ui.text(this, "停用後不再整理新截圖，也不能產生回顧或問 AI。", 13f, Palette.MUTED)
            }
            ui.groupLabel(slot, "自動化")
            // Same 16 dp padding as the form so every switch ends on one trailing keyline.
            ui.card(slot).apply {
                ui.text(this, "使用已儲存的服務。開關各自生效，不需再按儲存。", 14f, Palette.ACCENT_DARK, bottom = 8)
                aiSwitches(this, config) { aiSettings(back) }
            }
        }
        // Room below the last action so it is never half-cut by the gesture bar.
        View(this).also { slot.addView(it, ui.lp(height = ui.dp(48))) }
    }

    private fun aiSwitches(parent: LinearLayout, config: JSONObject, after: () -> Unit) {
        val target = AiProviders.host(config.optString("endpoint"))
        val auto = config.optBoolean("auto_summarize")
        val scope = if (config.optBoolean("image_support")) "畫面文字與截圖" else "畫面文字，不含截圖"
        val destination = "$target（${config.optString("model")}）"
        ui.switchRow(parent, "自動整理活動", "開啟後，所有裝置新上傳及待整理的內容會送到 $destination。範圍為$scope。", auto) { on ->
            if (busy) { after(); return@switchRow }
            fun commit() = task(if (on) "開啟中…" else "關閉中…", {
                api().request("/v1/ai/auto", JSONObject().put("provider_id", config.getString("provider_id")).put("enabled", on), "PUT")
            }, failed = { error ->
                when ((error as? ApiFailure)?.status) {
                    401, 403 -> notice("這把金鑰不能變更 AI 設定，請改用網站。", Kind.WARN)
                    409 -> { notice("AI 設定剛被改過，已重新載入。", Kind.WARN); after() }
                    else -> after()
                }
            }) { aiAutomatic = on; after(); notice(if (on) "已開啟自動整理" else "已關閉自動整理") }
            if (on) confirm("開啟自動整理？", "所有裝置新上傳及待整理的內容會送到 $destination。範圍為$scope。也會傳送活動標題以整理主題。API 費用由你支付；已送出的內容無法撤回。換了 AI 設定後會自動關閉。", "開啟", { after() }) { commit() }
            else commit()
        }
        val schedule = ui.column(parent)
        load(schedule, "讀取回顧排程…", { api().request("/v1/briefs/schedule") }) { current ->
            val on = current.optBoolean("enabled") && current.optString("provider_id") == config.optString("provider_id") && (current.optBoolean("daily") || current.optBoolean("weekly"))
            ui.switchRow(schedule, "每天自動產生回顧", if (on) "每天 ${"%02d:%02d".format(Locale.ROOT, current.optInt("minute_of_day") / 60, current.optInt("minute_of_day") % 60)} 產生前一天的回顧" else "關閉中：可在「回顧」手動產生", on) { enable ->
                if (busy) { after(); return@switchRow }
                val request = JSONObject(current.toString()).put("enabled", enable).put("provider_id", config.optString("provider_id"))
                    .put("timezone", current.optString("timezone").ifBlank { zone.id })
                if (enable) request.put("daily", true).put("weekly", true)
                fun commit() = task("更新…", { api().request("/v1/briefs/schedule", request, "PUT") }, failed = { error ->
                    if ((error as? ApiFailure)?.status == 409) notice("排程剛被改過，已重新載入。", Kind.WARN)
                    after()
                }) { after(); notice(if (enable) "已開啟每天自動產生回顧" else "已關閉自動回顧") }
                if (enable) confirm("每天自動產生回顧？", "每天會把前一天（週一另外加上上一週）的活動卡送到 $target 產生回顧，回顧保存 30 天。只送活動卡，不送截圖或畫面文字。API 費用由你支付。", "開啟", { after() }) { commit() }
                else commit()
            }
        }
    }

    /** Server capture budget: oldest screenshots are removed first; text is kept. */
    private fun storageRows(parent: LinearLayout, info: JSONObject) {
        val gib = 1024.0 * 1024 * 1024
        // Under 1 GB: whole MB; otherwise GB with one decimal.
        fun size(bytes: Long) = if (bytes >= gib) "%.1f GB".format(Locale.ROOT, bytes / gib) else "%.0f MB".format(Locale.ROOT, bytes / (1024.0 * 1024))
        val used = info.optLong("used_bytes"); val limit = info.optLong("limit_bytes")
        val textOnly = if (info.isNull("text_only_before_ms")) null else info.optLong("text_only_before_ms")
        ui.row(parent, "伺服器空間", "已用 ${size(used)} / ${size(limit)}", onClick = null)
        parent.addView(bar(if (limit > 0) used.toFloat() / limit else 0f, Palette.ACCENT), ui.lp(height = ui.dp(6), bottom = 8).apply { marginStart = ui.dp(4); marginEnd = ui.dp(4) })
        if (textOnly != null) ui.meta(parent, "${dateTitle(Instant.ofEpochMilli(textOnly).atZone(ZoneId.systemDefault()).toLocalDate())} 以前的截圖已因空間上限刪除，文字保留。", top = 4, bottom = 4).setPadding(ui.dp(4), 0, ui.dp(4), 0)
        ui.row(parent, "空間上限", "超過時從最舊的截圖開始刪除，文字永久保留") { storageLimitDialog(info) }
    }

    private fun storageLimitDialog(info: JSONObject) {
        val gib = 1024L * 1024 * 1024
        val min = info.optLong("min_limit_bytes", gib); val max = info.optLong("max_limit_bytes", 1024 * gib)
        val field = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText((info.optLong("limit_bytes", 10 * gib) / gib).toString())
            hint = "GB"
        }
        dialog().setTitle("伺服器空間上限（GB）").setMessage("可設定 ${min / gib}–${max / gib} GB。調低後，伺服器會刪除最舊的截圖直到低於上限，無法復原。").setView(field)
            .setNegativeButton("取消", null).setPositiveButton("儲存") { _, _ ->
                val value = field.text.toString().toLongOrNull()?.times(gib)
                if (value == null || value < min || value > max) { notice("請輸入 ${min / gib}–${max / gib} 之間的整數", Kind.WARN); return@setPositiveButton }
                task("更新…", {
                    api().request("/v1/storage", JSONObject().put("revision", info.getLong("revision")).put("limit_bytes", value), "PUT")
                }, failed = { error ->
                    when ((error as? ApiFailure)?.status) {
                        409 -> { notice("空間設定剛在其他裝置改過，已重新載入。", Kind.WARN); settings() }
                        401, 403 -> notice("這把金鑰不能變更空間設定。", Kind.WARN)
                    }
                }) { settings(); notice("已更新空間上限") }
            }.showSecure()
    }

    private fun export() {
        task("讀取這一天…", { CardCapture.withoutReplayHints(readJournal(dayPath())) }) { data ->
            dialog().setTitle("匯出 ${md(day)}").setMessage("檔案含這天的活動卡標題與摘要。請存到你信任的位置；匯出的檔案不受 app 加密保護。")
                .setNegativeButton("取消", null).setPositiveButton("選擇位置") { _, _ ->
                    exportBytes?.fill(0); exportBytes = data.toString(2).toByteArray()
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply { type = "application/json"; addCategory(Intent.CATEGORY_OPENABLE); putExtra(Intent.EXTRA_TITLE, "pocketlog-$day.json") }, 20)
                }.showSecure()
        }
    }

    // ---------------------------------------------------------------- in-app updates (release builds only)

    /** On foreground, at most every 12 h, when enabled; never on sandbox/debug builds. */
    private fun autoUpdateCheck() {
        if (!BuildConfig.UPDATE_CHECK || updateChecking) return
        val updater = AppUpdater(this)
        if (!Updates.due(updater.autoCheck, System.currentTimeMillis(), updater.lastCheck)) return
        updateChecking = true
        updateExecutor.execute {
            val release = runCatching { updater.check() }.getOrNull()
            runOnUiThread {
                updateChecking = false
                if (release != null && release.versionCode != updater.skippedCode && visible && !busy && !isFinishing) offerUpdate(release)
            }
        }
    }

    private fun manualUpdateCheck() {
        if (!BuildConfig.UPDATE_CHECK) return
        task("檢查更新…", { AppUpdater(this).check() }, failed = { error -> AppUpdater(this).lastResult = error.message ?: "檢查沒有完成"; notice(error.message ?: "檢查沒有完成", Kind.WARN) }) { release ->
            if (release == null) { notice("已是最新版", Kind.INFO); if (tab == Tab.SETTINGS) settings() } else offerUpdate(release)
        }
    }

    /** 有新版本 dialog: plain-text notes (never HTML or links), 稍後 / 略過這個版本 / 更新. */
    private fun offerUpdate(release: Updates.Release) {
        val notes = TextView(this).apply {
            text = release.notes.ifBlank { "這個版本沒有附說明。" }; textSize = 14f; setTextColor(Palette.INK); setTextIsSelectable(false)
            autoLinkMask = 0; linksClickable = false; setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(8))
        }
        dialog().setTitle("有新版本 ${release.version}").setView(ScrollView(this).apply { addView(notes) })
            .setNegativeButton("稍後", null)
            .setNeutralButton("略過這個版本") { _, _ -> AppUpdater(this).skippedCode = release.versionCode }
            .setPositiveButton("更新") { _, _ -> startUpdate(release) }.showSecure()
    }

    private fun startUpdate(release: Updates.Release) {
        if (!packageManager.canRequestPackageInstalls()) {
            dialog().setTitle("允許安裝更新").setMessage("Android 需要你允許 PocketLog 安裝更新。接下來的畫面打開「允許這個來源」，返回後再按一次更新。")
                .setNegativeButton("取消", null).setPositiveButton("前往設定") { _, _ ->
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:$packageName")))
                }.showSecure()
            return
        }
        val updater = AppUpdater(this)
        var cancelled = false
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; isIndeterminate = true }
        val label = ui.text(null, "下載中…", 14f, Palette.INK)
        val box = ui.column(null).apply { setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0); addView(label); addView(bar, ui.lp(top = 8)) }
        val progress = dialog().setTitle("更新 ${release.version}").setView(box).setCancelable(false)
            .setNegativeButton("取消") { _, _ -> cancelled = true }.showSecure()
        updateExecutor.execute {
            val result = runCatching {
                val file = updater.download(release, { cancelled }) { done, total ->
                    runOnUiThread {
                        if (total > 0) { bar.isIndeterminate = false; bar.progress = (done * 1000 / total).toInt() }
                        val shown = "下載中… ${done / (1024 * 1024)} / ${if (total > 0) "${total / (1024 * 1024)} MB" else "? MB"}"
                        label.text = shown
                    }
                }
                updater.install(file)
            }
            runOnUiThread {
                if (progress.isShowing) progress.dismiss()
                result.exceptionOrNull()?.let { error ->
                    val message = (error as? UpdateFailure)?.message ?: "更新沒有完成，請稍後再試"
                    updater.lastResult = message; updater.cleanup()
                    if (!isFinishing) notice(message, if (message == AppUpdater.CANCELLED) Kind.INFO else Kind.ERROR)
                } ?: notice("檢查碼正確，請在 Android 的畫面確認安裝。", Kind.INFO)
            }
        }
    }

    // ---------------------------------------------------------------- categories and rules

    private fun categoriesPage(retained: JSONObject? = null) {
        val body = screen("分類", "網站與手機共用", tab = Tab.SETTINGS, back = { settings() })
        val slot = ui.column(body)
        val render: (JSONObject) -> Unit = { current ->
            if (retained == null) workspace = current
            val styles = current.getJSONArray("categories")
            ui.card(slot).apply {
                for (i in 0 until styles.length()) {
                    val c = styles.getJSONObject(i)
                    val row = ui.horizontal(this, 10).apply { minimumHeight = ui.dp(36) }
                    row.addView(ui.swatch(Palette.parse(c.optString("color")), 12))
                    ui.text(row, c.getString("name"), 15f).layoutParams = ui.lp(0, weight = 1f)
                }
                val rules = current.optJSONArray("rules")?.length() ?: 0
                ui.meta(this, if (rules == 0) "還沒有自動分類規則。" else "$rules 條自動分類規則。", top = 8)
                ui.button(this, "編輯分類與自動規則", Tone.TONAL) { categoryRulesEditor(JSONObject(current.toString())) }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(12) }
            }
        }
        if (retained != null) render(retained)
        else load(slot, "讀取分類…", { api().request("/v1/workspace") }, render)
    }

    private fun categoryRulesEditor(draft: JSONObject) = categoryRulesEditor(draft, JSONObject(draft.toString()))

    private fun categoryRulesEditor(draft: JSONObject, baseline: JSONObject, continuation: Pair<String, String>? = null) {
        val capture = mutableListOf<() -> Unit>()
        fun remember() = capture.forEach { it() }
        fun leave() {
            remember()
            // Compare what this page edits. The rest of the workspace never changes here.
            fun edited(value: JSONObject) = value.getJSONArray("categories").toString() + (value.optJSONArray("rules") ?: JSONArray())
            if (edited(draft) == edited(baseline)) categoriesPage()
            else dialog().setTitle("放棄還沒儲存的修改？").setNegativeButton("繼續編輯", null).setPositiveButton("放棄") { _, _ -> categoriesPage() }.showSecure()
        }
        // The tab bar would leave without asking. Back and 取消 both check the draft first.
        val body = screen("分類與自動規則", "儲存後同步到網站", tab = Tab.SETTINGS, nav = false, back = ::leave)
        classificationDraft = ClassificationDraft(draft, baseline, ::remember)
        ui.banner(body, "規則由上往下套用，第一個符合的生效；同時填 app 和關鍵字時兩個都要符合。你手動選的分類永遠優先。還有活動在用的分類不能移除。")
        // Rebuilding keeps captured drafts; stable IDs keep the next action in view.
        val editorGeneration = generation
        fun continueAt(id: String, action: String, view: View) {
            if (continuation != (id to action)) return
            body.post {
                if (generation != editorGeneration || !view.isAttachedToWindow) return@post
                view.isFocusableInTouchMode = true
                view.requestFocus()
                view.requestRectangleOnScreen(android.graphics.Rect(0, 0, view.width, view.height), true)
            }
        }
        val styles = draft.getJSONArray("categories")
        val rules = draft.optJSONArray("rules") ?: JSONArray().also { draft.put("rules", it) }
        val colorFields = mutableListOf<Pair<EditText, () -> Unit>>()
        ui.button(body, "試算規則（不儲存）", Tone.TONAL) {
            remember()
            rulePreview(JSONObject(draft.toString())) { categoryRulesEditor(draft, baseline) }
        }
        ui.groupLabel(body, "分類")
        for (i in 0 until styles.length()) {
            val c = styles.getJSONObject(i)
            val card = ui.card(body, padding = 12)
            val custom = c.getString("id").startsWith("custom_")
            val top = ui.horizontal(card, 8)
            val nameLabel = ui.text(top, "名稱", 14f, bold = true).apply { layoutParams = wrap() }
            ui.meta(top, if (custom) "自訂分類" else "內建分類").layoutParams = ui.lp(0, weight = 1f)
            // Name and color share one row. The code field holds the draft and opens from the color list.
            val stacked = resources.configuration.run { fontScale > 1.3f || screenWidthDp < 350 }
            // The margin belongs to the row: a child's own top margin would push it past the edge of a centered row.
            val fields = (if (stacked) ui.column(card) else ui.horizontal(card, 8)).apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(6)
            }
            val name = ui.field(fields, null, "最多 40 字", Field.TEXT, c.getString("name")).apply {
                layoutParams = if (stacked) ui.lp() else ui.lp(0, weight = 1f)
                // The visible label names this field, so the hint must not replace its text for a screen reader.
                contentDescription = null
                nameLabel.labelFor = id
            }
            continueAt(c.getString("id"), "name", name)
            val manual = ui.column(card)
            val color = ui.field(manual, "色碼", "#RRGGBB", Field.TEXT, c.getString("color"), help = "# 加六位色碼，例如 #80bda1")
            manual.visibility = View.GONE
            val openManual = { manual.visibility = View.VISIBLE }
            val picker = ui.button(fields, "", Tone.TONAL) {
                chooseColor(name.text.toString().trim(), color) {
                    openManual()
                    color.post {
                        if (!color.isAttachedToWindow) return@post
                        color.requestFocusFromTouch()
                        color.setSelection(color.text.length)
                    }
                }
            }.apply {
                layoutParams = if (stacked) ui.lp(top = 6) else wrap()
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                compoundDrawablePadding = ui.dp(8)
                setPadding(ui.dp(12), ui.dp(6), ui.dp(14), ui.dp(6))
            }
            colorFields += color to openManual
            fun valid(code: String) = Regex("#[0-9a-fA-F]{6}").matches(code)
            fun describeColor() {
                val code = color.text.toString().trim()
                val shown = colorChoices.firstOrNull { it.second.equals(code, ignoreCase = true) }?.first ?: if (valid(code)) "自訂顏色" else "色碼有誤"
                picker.text = "$shown ▾"
                picker.contentDescription = "$shown · 更換顏色，${name.text.toString().trim()}"
                picker.setCompoundDrawablesRelativeWithIntrinsicBounds(ui.swatchShape(Palette.parse(code), 22), null, null, null)
            }
            describeColor()
            if (!valid(color.text.toString().trim())) openManual()
            name.addTextChangedListener(watcher { describeColor() })
            color.addTextChangedListener(watcher {
                color.error = null
                describeColor()
            })
            capture.add { c.put("name", name.text.toString().trim()).put("color", color.text.toString().trim()) }
            if (custom) ui.button(top, "移除這個分類", Tone.TEXT) {
                remember(); styles.remove(i)
                for (j in rules.length() - 1 downTo 0) if (rules.getJSONObject(j).getString("category") == c.getString("id")) rules.remove(j)
                val next = if (styles.length() > 0) styles.getJSONObject(i.coerceAtMost(styles.length() - 1)).getString("id") else "categories"
                categoryRulesEditor(draft, baseline, next to when { next == "categories" -> "add"; next.startsWith("custom_") -> "remove"; else -> "name" })
            }.apply {
                layoutParams = wrap(); textSize = 14f
                setPadding(ui.dp(8), 0, ui.dp(4), 0)
                contentDescription = "移除這個分類，${c.getString("name")}"
                continueAt(c.getString("id"), "remove", this)
            }
        }
        ui.button(body, "新增分類", Tone.TONAL) {
            if (styles.length() >= 40) { notice("最多 40 個分類", Kind.WARN); return@button }
            remember()
            val id = "custom_" + UUID.randomUUID().toString().replace("-", "")
            styles.put(JSONObject().put("id", id).put("name", "新分類").put("color", "#9bbce1").put("role", "neutral"))
            categoryRulesEditor(draft, baseline, id to "name")
        }.also { continueAt("categories", "add", it) }
        ui.groupLabel(body, "自動分類規則")
        val ids = (0 until styles.length()).map { styles.getJSONObject(it).getString("id") }
        if (rules.length() == 0) ui.meta(body, "還沒有規則。沒有符合規則的活動使用 AI 或預設分類。", bottom = 8)
        for (i in 0 until rules.length()) {
            val r = rules.getJSONObject(i)
            val card = ui.card(body)
            val enabled = ui.switchRow(card, "規則 ${i + 1}", "啟用", r.optBoolean("enabled", true)) {}
            val app = ui.field(card, "app 套件名稱", "留白表示所有 app", Field.TEXT, r.optString("app").takeUnless { it == "null" } ?: "")
            continueAt(r.getString("id"), "app", app)
            ui.button(card, "從已安裝的 app 選擇", Tone.TONAL) { chooseRuleApp(app) }
            val keyword = ui.field(card, "標題包含", "留白表示不限", Field.TEXT, r.optString("title_contains").takeUnless { it == "null" } ?: "")
            val category = ui.spinner(card, "套用分類", (0 until styles.length()).map { styles.getJSONObject(it).getString("name") }, ids.indexOf(r.getString("category")).coerceAtLeast(0))
            capture.add { r.put("enabled", enabled.isChecked).put("app", app.text.toString().trim().ifBlank { null } ?: JSONObject.NULL).put("title_contains", keyword.text.toString().trim().ifBlank { null } ?: JSONObject.NULL).put("category", ids[category.selectedItemPosition]) }
            val labels = if (i > 0) arrayOf("上移" to Tone.OUTLINE, "刪除規則" to Tone.DANGER) else arrayOf("刪除規則" to Tone.DANGER)
            ui.actions(card, *labels) { index ->
                remember()
                if (i > 0 && index == 0) {
                    val previous = rules.getJSONObject(i - 1); rules.put(i - 1, r); rules.put(i, previous)
                    categoryRulesEditor(draft, baseline, r.getString("id") to if (i > 1) "up" else "delete")
                } else {
                    rules.remove(i)
                    val next = if (rules.length() > 0) rules.getJSONObject(i.coerceAtMost(rules.length() - 1)).getString("id") else "rules"
                    categoryRulesEditor(draft, baseline, next to if (next == "rules") "add" else "delete")
                }
            }.forEachIndexed { index, button -> continueAt(r.getString("id"), if (i > 0 && index == 0) "up" else "delete", button) }
        }
        ui.button(body, "新增規則", Tone.TONAL) {
            if (rules.length() >= 32) { notice("最多 32 條規則", Kind.WARN); return@button }
            remember()
            val id = UUID.randomUUID().toString()
            rules.put(JSONObject().put("id", id).put("category", ids.first()).put("app", JSONObject.NULL).put("title_contains", JSONObject.NULL).put("enabled", true))
            categoryRulesEditor(draft, baseline, id to "app")
        }.also { continueAt("rules", "add", it) }
        footer { ui.actions(this, "取消" to Tone.OUTLINE, "儲存" to Tone.PRIMARY) { index ->
            if (index == 0) { leave(); return@actions }
            // Same rule as the server, checked here so the field can show what to fix.
            colorFields.firstOrNull { (field, _) -> !Regex("#[0-9a-fA-F]{6}").matches(field.text.toString().trim()) }?.let { (invalid, open) ->
                val message = "請輸入 # 加六位色碼，例如 #80bda1"
                open()
                // A field that was collapsed needs its layout before it can take focus and place the error.
                invalid.post {
                    if (!invalid.isAttachedToWindow) return@post
                    invalid.error = message
                    invalid.requestFocusFromTouch()
                }
                notice(message, Kind.WARN)
                return@actions
            }
            remember()
            saveClassification(draft, baseline)
        } }
    }

    /** Every choice has a name and a code beside its color. Choosing only fills [field]; [manual] shows it for typing. 儲存 still decides. */
    private fun chooseColor(category: String, field: EditText, manual: () -> Unit) {
        val current = field.text.toString().trim()
        val listed = colorChoices.indexOfFirst { it.second.equals(current, ignoreCase = true) }
        val custom = listed < 0 && Regex("#[0-9a-fA-F]{6}").matches(current)
        val choices = if (custom) listOf("目前的顏色" to current) + colorChoices else colorChoices
        val adapter = object : android.widget.ArrayAdapter<Pair<String, String>>(this, android.R.layout.simple_list_item_single_choice, choices) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as android.widget.CheckedTextView).apply {
                    val (name, code) = choices[position]
                    text = android.text.SpannableString("$name  $code").apply {
                        setSpan(android.text.style.ForegroundColorSpan(Palette.MUTED), name.length, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setSpan(android.text.style.RelativeSizeSpan(.85f), name.length, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    contentDescription = if (custom && position == 0) "$name $code" else name
                    textSize = 16f; setTextColor(Palette.INK); minimumHeight = ui.dp(56)
                    checkMarkTintList = ColorStateList.valueOf(Palette.ACCENT)
                    setCompoundDrawablesRelativeWithIntrinsicBounds(ui.swatchShape(Palette.parse(code), 28), null, null, null)
                    compoundDrawablePadding = ui.dp(12)
                }
        }
        dialog().setTitle(if (category.isBlank()) "選擇顏色" else "「$category」的顏色")
            .setSingleChoiceItems(adapter, if (custom) 0 else listed) { d, which -> field.setText(choices[which].second); d.dismiss() }
            .setNeutralButton("輸入色碼") { _, _ -> manual() }
            .setNegativeButton("取消", null).showSecure()
    }

    private fun chooseRuleApp(field: EditText) {
        val token = generation
        fun current() = token == generation && field.isAttachedToWindow && !isDestroyed && !isFinishing
        task("讀取已安裝的 app…", { installedApps() }) { apps ->
            if (!current()) return@task
            RuleAppPicker.show(this@MainActivity, apps) { chosen ->
                if (current()) {
                    field.setText(chosen)
                    field.error = null
                    field.setSelection(field.text.length)
                }
            }.setOnDismissListener {
                field.post {
                    if (current()) {
                        field.requestFocus()
                        field.requestRectangleOnScreen(android.graphics.Rect(0, 0, field.width, field.height), true)
                    }
                }
            }
        }
    }

    private fun saveClassification(draft: JSONObject, baseline: JSONObject) {
        val payload = JSONObject(draft.toString())
        // The request holds a copy. Input accepted after this point would vanish with the page once the save succeeds.
        val unlock = if (busy) ({}) else lockPage()
        task("儲存分類與規則…", { api().request("/v1/workspace", payload, "PUT") }, failed = { error ->
            unlock()
            if (error is ApiFailure && error.status == 409) classificationRecovery(draft, baseline, payload.getLong("revision"))
        }) { workspace = it; categoriesPage(); notice("已儲存，網站也會看到") }
    }

    /** Disables every control on this page and its fixed actions. The result enables the same ones again and returns the focus. */
    private fun lockPage(): () -> Unit {
        val focused = currentFocus
        val locked = mutableListOf<View>()
        fun lock(view: View) {
            if (view.isEnabled && (view.isClickable || view.isFocusable)) { view.isEnabled = false; locked += view }
            if (view is ViewGroup) for (i in 0 until view.childCount) lock(view.getChildAt(i))
        }
        lock(page)
        appListActions?.let(::lock)
        return {
            locked.forEach { it.isEnabled = true }
            if (focused != null && focused in locked && focused.isAttachedToWindow) focused.requestFocus()
        }
    }

    private fun classificationRecovery(draft: JSONObject, baseline: JSONObject, attemptedRevision: Long) {
        val body = screen("分類草稿還在", "尚未儲存", tab = Tab.SETTINGS, nav = false, back = { categoryRulesEditor(draft, baseline) })
        classificationDraft = ClassificationDraft(draft, baseline)
        ui.banner(body, "你的分類與規則草稿還保留在這裡。看過最新設定後再決定；離開這個畫面或關閉 app 前請先儲存。")
        ui.button(body, "回到草稿", Tone.OUTLINE) { categoryRulesEditor(draft, baseline) }
        val slot = ui.column(body)
        load(slot, "讀取最新設定…", { api().request("/v1/workspace") }) { latest ->
            val kind = ClassificationRecovery.kind(baseline, draft, latest, attemptedRevision)
            if (kind == ClassificationRecovery.Kind.SAVED) {
                workspace = latest
                categoriesPage()
                notice("已儲存，網站也會看到")
                return@load
            }
            val card = ui.card(slot)
            when (kind) {
                ClassificationRecovery.Kind.SAVED -> Unit
                ClassificationRecovery.Kind.USED -> {
                    ui.heading(card, "分類還有活動在用")
                    ui.body(card, "移除的分類還有活動在用。請還原分類，或先把那些活動改到其他分類。其他修改都還在。")
                    val categories = draft.getJSONArray("categories")
                    val existing = (0 until categories.length()).map { categories.getJSONObject(it).getString("id") }.toSet()
                    val remote = latest.getJSONArray("categories")
                    val removed = (0 until remote.length()).map { remote.getJSONObject(it) }.filter { it.getString("id") !in existing }
                    if (removed.isNotEmpty()) ui.button(card, "還原移除的分類，保留其他修改", Tone.TONAL) {
                        if (categories.length() + removed.size > 40) { notice("還原後超過 40 個分類，請先移除沒用到的新分類。", Kind.WARN); return@button }
                        removed.forEach { categories.put(JSONObject(it.toString())) }
                        categoryRulesEditor(draft, baseline)
                        notice("已還原分類，請檢查後再儲存。", Kind.INFO)
                    }
                }
                ClassificationRecovery.Kind.OTHER -> {
                    ui.heading(card, "其他設定改過了，分類沒變")
                    ui.body(card, "網站上的分類與規則沒有變，只有其他設定改過。可以直接再儲存你的草稿。")
                    ui.button(card, "再儲存一次") { saveClassification(ClassificationRecovery.candidate(draft, latest), baseline) }
                }
                ClassificationRecovery.Kind.CLASSIFICATION -> {
                    ui.heading(card, "網站上的分類也改過了")
                    ui.body(card, "你的草稿還沒覆蓋網站上的版本。比較之後可以回去編輯，或用你的草稿取代。")
                    val remote = latest.getJSONArray("categories")
                    ui.groupLabel(card, "網站上的分類")
                    for (i in 0 until remote.length()) remote.getJSONObject(i).let { c -> ui.body(card, "${c.getString("name")} · ${c.getString("color")}") }
                    val rules = latest.optJSONArray("rules") ?: JSONArray()
                    ui.groupLabel(card, "網站上的規則")
                    if (rules.length() == 0) ui.meta(card, "沒有規則。")
                    for (i in 0 until rules.length()) {
                        val r = rules.getJSONObject(i)
                        val target = (0 until remote.length()).map { remote.getJSONObject(it) }.firstOrNull { it.getString("id") == r.getString("category") }?.getString("name") ?: r.getString("category")
                        ui.body(card, "${i + 1}. ${if (r.getBoolean("enabled")) "啟用" else "停用"} · ${r.optString("app").takeUnless { it == "null" || it.isBlank() } ?: "所有 app"} · ${r.optString("title_contains").takeUnless { it == "null" || it.isBlank() } ?: "所有標題"} → $target")
                    }
                    ui.button(card, "用我的草稿取代", Tone.DANGER) {
                        confirm("取代網站上的分類與規則？", "會用你的草稿取代剛讀到的分類與規則，其他設定保留。不會刪除活動；還有活動在用的分類仍不能移除。", "取代") {
                            saveClassification(ClassificationRecovery.candidate(draft, latest), baseline)
                        }
                    }
                }
            }
            ui.button(slot, "重新讀取最新設定", Tone.OUTLINE) { classificationRecovery(draft, baseline, attemptedRevision) }
        }
    }

    private fun rulePreview(draft: JSONObject, back: () -> Unit) {
        val unsaved = classificationDraft
        val body = screen("試算規則", "確認結果後再回去儲存", tab = Tab.SETTINGS, nav = false, back = back)
        // The editor collected its fields before opening this page.
        classificationDraft = unsaved?.let { ClassificationDraft(it.draft, it.baseline) }
        val token = generation
        ui.banner(body, "用還沒儲存的規則試算一個例子。不會儲存設定、不會加入記錄，也不會用到 AI。")
        val styles = draft.getJSONArray("categories")
        val ids = (0 until styles.length()).map { styles.getJSONObject(it).getString("id") }
        val form = ui.card(body)
        val app = ui.field(form, "app 套件名稱", "例如 org.mozilla.firefox", Field.TEXT, help = "要和規則完全相同（區分大小寫）。")
        val title = ui.field(form, "活動標題", "例如 閱讀 Kotlin 文件", Field.TEXT, help = "關鍵字不分大小寫，可以留白。")
        app.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        app.filters = arrayOf(android.text.InputFilter.LengthFilter(200))
        title.filters = arrayOf(android.text.InputFilter.LengthFilter(200))
        val baseline = ui.spinner(form, "沒有符合規則時的分類", (0 until styles.length()).map { styles.getJSONObject(it).getString("name") }, ids.indexOf("unsorted").coerceAtLeast(0))
        val result = ui.body(form, "", top = 12).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        var attempt = 0
        fun invalidate() {
            attempt++
            if (result.text.isNotEmpty()) result.text = "例子改過了，請重新試算。"
        }
        app.addTextChangedListener(watcher { app.error = null; invalidate() })
        title.addTextChangedListener(watcher { title.error = null; invalidate() })
        baseline.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = invalidate()
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = invalidate()
        }
        ui.button(form, "試算", Tone.PRIMARY) {
            if (busy) { notice("上一次試算還在處理中", Kind.INFO); return@button }
            val sampleApp = app.text.toString().trim()
            val sampleTitle = title.text.toString()
            if (!Regex("[A-Za-z0-9._-]{1,200}").matches(sampleApp)) {
                app.error = "請填完整的套件名稱，只能有英數字、點、底線或連字號。"; app.requestFocus(); return@button
            }
            if (sampleTitle.any { it.isISOControl() }) { title.error = "標題不能包含控制字元。"; title.requestFocus(); return@button }
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(app.windowToken, 0)
            val request = JSONObject().put("workspace", JSONObject(draft.toString())).put("sample", JSONObject()
                .put("app", sampleApp).put("title", sampleTitle).put("category", ids[baseline.selectedItemPosition]).put("edited", false))
            val revision = ++attempt
            result.text = "試算中…"
            task("試算規則…", { api().request("/v1/workspace/preview", request, "POST") }, failed = { error ->
                if (token == generation && revision == attempt) result.text = when {
                    error is ApiFailure && error.status == 404 -> "伺服器還不支援試算，請更新伺服器。分類仍可正常儲存。"
                    error is ApiFailure && error.status == 400 -> "規則或例子還不完整，請檢查 app、關鍵字與分類。"
                    else -> "試算沒有完成，請檢查連線後再試。"
                }
            }) { response ->
                if (token != generation || revision != attempt) return@task
                val category = response.getString("category")
                val name = (0 until styles.length()).map { styles.getJSONObject(it) }.firstOrNull { it.getString("id") == category }?.getString("name") ?: category
                val rules = draft.optJSONArray("rules") ?: JSONArray()
                val matched = response.optString("matched_rule_id")
                val index = (0 until rules.length()).firstOrNull { rules.getJSONObject(it).getString("id") == matched }
                val why = index?.let { "符合第 ${it + 1} 條規則，後面的規則不再套用。" } ?: "沒有符合任何啟用的規則，使用原本的分類。"
                result.text = "會分到「$name」\n$why\n這只是試算，回到編輯頁按「儲存」才會生效。"
                result.post { if (token == generation && revision == attempt) result.requestRectangleOnScreen(android.graphics.Rect(0, 0, result.width, result.height), false) }
            }
        }
    }

    // ---------------------------------------------------------------- document picker result

    private fun showAlbumMedia(uri: android.net.Uri) {
        albumDialog?.dismiss()
        val panel = ui.column(null, padding = 12)
        val preview = dialog().setTitle("手機相簿").setView(panel).setNegativeButton("關閉", null).create()
        val status = ui.meta(panel, "正在開啟預覽…")
        var video: android.widget.VideoView? = null
        var photo: ImageView? = null
        var pending: java.util.concurrent.Future<*>? = null
        preview.setOnDismissListener {
            pending?.cancel(true)
            video?.stopPlayback()
            photo?.setImageDrawable(null)
            if (albumDialog === preview) albumDialog = null
        }
        protect(preview)
        albumDialog = preview
        preview.show()
        val height = (resources.displayMetrics.heightPixels * .5f).toInt()
        pending = localMediaExecutor.submit {
            val media = runCatching {
                val mime = contentResolver.getType(uri).orEmpty()
                if (mime.startsWith("video/")) null else {
                    require(mime.startsWith("image/"))
                    android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                        val longest = maxOf(info.size.width, info.size.height)
                        decoder.setTargetSampleSize(((longest.toLong() + 1599) / 1600).toInt().coerceAtLeast(1))
                    }
                }
            }
            runOnUiThread {
                if (!preview.isShowing || albumDialog !== preview || isDestroyed) {
                    media.getOrNull()?.recycle()
                    return@runOnUiThread
                }
                media.onFailure { status.text = "無法讀取這個檔案，請從相簿重新選取。" }.onSuccess { image ->
                    if (image != null) {
                        status.visibility = View.GONE
                        photo = ImageView(this).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            contentDescription = "選取的相片"
                            setImageBitmap(image)
                            panel.addView(this, ui.lp(height = height))
                        }
                    } else {
                        val player = android.widget.VideoView(this)
                        video = player
                        val frame = FrameLayout(this)
                        frame.addView(player, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
                        panel.addView(frame, ui.lp(height = height))
                        val time = ui.meta(panel, "").apply { gravity = Gravity.END }
                        val seek = android.widget.SeekBar(this).apply {
                            contentDescription = "影片進度"
                            isEnabled = false
                            panel.addView(this, ui.lp(height = ui.dp(48)))
                        }
                        fun timestamp(ms: Int) = android.text.format.DateUtils.formatElapsedTime(ms.coerceAtLeast(0) / 1000L)
                        fun showTime(position: Int) {
                            time.text = "${timestamp(position)} / ${timestamp(player.duration)}"
                            seek.stateDescription = time.text
                        }
                        val progress = object : Runnable {
                            override fun run() {
                                if (!preview.isShowing || !player.isPlaying) return
                                seek.progress = player.currentPosition
                                showTime(seek.progress)
                                seek.postDelayed(this, 500)
                            }
                        }
                        seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                            override fun onStartTrackingTouch(bar: android.widget.SeekBar) { bar.removeCallbacks(progress) }
                            override fun onStopTrackingTouch(bar: android.widget.SeekBar) { bar.post(progress) }
                            override fun onProgressChanged(bar: android.widget.SeekBar, value: Int, user: Boolean) {
                                if (user) { player.seekTo(value); showTime(value) }
                            }
                        })
                        val playback = ui.button(panel, "播放影片", Tone.PRIMARY) {
                            if (player.isPlaying) player.pause() else player.start()
                            (it as Button).text = if (player.isPlaying) "暫停影片" else "播放影片"
                            seek.removeCallbacks(progress)
                            seek.post(progress)
                        }.apply { isEnabled = false }
                        player.setOnPreparedListener { prepared ->
                            if (prepared.videoWidth > 0) {
                                val width = panel.width - panel.paddingLeft - panel.paddingRight
                                if (width > 0) frame.layoutParams = ui.lp(height = (width.toLong() * prepared.videoHeight / prepared.videoWidth).coerceIn(1L, height.toLong()).toInt())
                            }
                            player.seekTo(1)
                            status.visibility = View.GONE
                            seek.max = player.duration.coerceAtLeast(1)
                            showTime(0)
                            seek.isEnabled = player.duration > 0
                            playback.isEnabled = true
                        }
                        player.setOnCompletionListener {
                            seek.progress = seek.max
                            showTime(seek.max)
                            playback.text = "重播影片"
                        }
                        player.setOnErrorListener { _, _, _ ->
                            status.visibility = View.VISIBLE
                            status.text = "這部影片無法播放，請選擇手機上可讀取的影片。"
                            frame.visibility = View.GONE
                            playback.visibility = View.GONE
                            seek.visibility = View.GONE
                            time.visibility = View.GONE
                            true
                        }
                        player.setVideoURI(uri)
                    }
                }
            }
        }
    }

    @Deprecated("Legacy result API for the platform Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 21) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri?.scheme == "content") showAlbumMedia(uri)
            return
        }
        if (requestCode != 20) return
        val bytes = exportBytes ?: run {
            if (resultCode == RESULT_OK) notice("匯出內容因 app 重新啟動而移除，請再匯出一次。", Kind.WARN)
            return
        }
        exportBytes = null
        if (resultCode != RESULT_OK || data?.data == null) { bytes.fill(0); return }
        if (busy) { bytes.fill(0); notice("上一個操作還在處理中，這次沒有匯出，請稍後再試。", Kind.WARN); return }
        task("匯出中…", { try { contentResolver.openOutputStream(requireNotNull(data.data), "wt").use { requireNotNull(it).write(bytes) } } finally { bytes.fill(0) } }, failed = {
            notice("匯出沒有完成。請檢查儲存位置與空間後再試；目的地可能留下不完整的檔案。", Kind.ERROR)
        }) { notice("已匯出。請妥善保管這個檔案。") }
    }

    override fun onDestroy() {
        uploadUpdates?.stop(); uploadUpdates = null
        timelineWatch?.close(); timelineWatch = null
        albumDialog?.dismiss(); albumDialog = null
        partPicker?.dismiss(); partPicker = null
        replayDialog?.dismiss(); replayDialog = null
        activityDetail?.dismiss(); activityDetail = null
        handler.removeCallbacksAndMessages(null)
        if (backRegistered) onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback)
        executor.shutdown(); statusExecutor.shutdown(); uploadStatusExecutor.shutdown(); timelinePreviewExecutor.shutdown(); localMediaExecutor.shutdownNow(); remotePosterExecutor.shutdownNow(); updateExecutor.shutdown(); exportBytes?.fill(0); if (!isChangingConfigurations) clearDrafts(); pendingAsk = null; pendingBrief = null; credentials = null
        super.onDestroy()
    }
}
