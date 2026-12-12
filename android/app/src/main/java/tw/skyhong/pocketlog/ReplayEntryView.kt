package tw.skyhong.pocketlog

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The one replay entry: a poster with a play mark, 「播放回放」, its length, where it was left and
 * how many moments are not on the server yet. It never names a source.
 */
internal open class ReplayEntryView(context: Context, protected val ui: Ui, private val rangeStart: Long, onOpen: () -> Unit) : LinearLayout(context) {
    private val poster = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val thumb: FrameLayout
    private val title: TextView
    private val caption: TextView

    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = ui.ripple(ui.shape(Palette.PAPER, 12f, Palette.BORDER))
        clipToOutline = true; isFocusable = true
        minimumHeight = ui.dp(56)
        setPadding(ui.dp(6), ui.dp(6), ui.dp(10), ui.dp(6))
        thumb = FrameLayout(context).apply {
            background = ui.shape(0xFF1B201C.toInt(), 8f)
            clipToOutline = true
            visibility = GONE
        }
        thumb.addView(poster, FrameLayout.LayoutParams(-1, -1))
        // A dark disc keeps the play mark visible on bright screens.
        thumb.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_play); imageTintList = ColorStateList.valueOf(Color.WHITE)
            background = ui.shape(0x99000000.toInt(), 14f)
            scaleType = ImageView.ScaleType.CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(ui.dp(28), ui.dp(28), Gravity.CENTER))
        addView(thumb, ui.lp(ui.dp(64), ui.dp(44)))
        val info = ui.column(this, padding = 6)
        info.layoutParams = ui.lp(0, weight = 1f)
        info.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        title = ui.text(info, TimelineReading.PLAY_REPLAY, 16f, bold = true)
        caption = ui.meta(info, "準備回放…").apply {
            maxLines = 3
        }
        setOnClickListener { onOpen() }
    }

    private var posterUntil = Long.MAX_VALUE
    private val expiry = Runnable { checkPoster() }

    fun poster(bitmap: Bitmap?, until: Long = Long.MAX_VALUE) {
        removeCallbacks(expiry)
        posterUntil = if (bitmap == null) Long.MAX_VALUE else until
        if (bitmap == null) poster.setImageDrawable(null) else poster.setImageBitmap(bitmap)
        thumb.visibility = if (bitmap == null) GONE else VISIBLE
        checkPoster()
    }

    fun limitPoster(until: Long) {
        posterUntil = minOf(posterUntil, until)
        checkPoster()
    }

    private fun checkPoster() {
        if (posterUntil == Long.MAX_VALUE) return
        removeCallbacks(expiry)
        val remaining = posterUntil - System.currentTimeMillis()
        if (remaining <= 0) poster(null) else postDelayed(expiry, remaining)
    }

    private var summaryUntil = Long.MAX_VALUE
    private var onExpiry: (() -> Unit)? = null
    private val checkSummary = Runnable {
        val remaining = summaryUntil - System.currentTimeMillis()
        if (remaining <= 0) onExpiry?.invoke() else scheduleSummaryCheck()
    }

    fun expireSummaryAt(until: Long, update: () -> Unit) {
        summaryUntil = until
        onExpiry = update
        scheduleSummaryCheck()
    }

    private fun scheduleSummaryCheck() {
        removeCallbacks(checkSummary)
        if (onExpiry != null) postDelayed(checkSummary, (summaryUntil - System.currentTimeMillis()).coerceAtLeast(1L))
    }

    private fun clearSummaryCheck() {
        onExpiry = null
        removeCallbacks(checkSummary)
    }

    /** TalkBack announces the entry as a button. */
    override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name

    /** [durationMs] null while still counting. */
    fun summary(durationMs: Long?, unsynced: Int = 0, resumeMs: Long? = null) {
        if (durationMs == null) { resume = null; clearSummaryCheck() }
        title.text = TimelineReading.PLAY_REPLAY
        caption.text = TimelineReading.replayEntryCaption(durationMs, unsynced, resumeMs)
        contentDescription = TimelineReading.replayEntryDescription(durationMs, unsynced, resumeMs)
    }

    private var resume: Triple<String, List<Long>, Int>? = null

    /** Length plus 「從 0:12 繼續」 when this range was left part-way; refreshed whenever the player closes. */
    fun summaryWithResume(key: String, times: List<Long>, unsynced: Int) {
        resume = Triple(key, times, unsynced)
        summary(ReplayTimeline(times, ReplayPlayer.sessionSpeed == ReplaySpeed.READING).duration, unsynced, resumeFor(key, times))
    }

    private fun resumeFor(key: String, times: List<Long>): Long? {
        val at = ReplayPlayer.rememberedAt(key, rangeStart) ?: return null
        val index = times.indexOfFirst { it >= at }.takeIf { it >= 0 } ?: times.lastIndex
        if (index < 0) return null
        return ReplayTimeline(times, ReplayPlayer.sessionSpeed == ReplaySpeed.READING).startOf(index)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) {
            checkPoster()
            if (onExpiry != null) checkSummary.run()
        }
        if (hasWindowFocus) resume?.let { (key, times, unsynced) -> summaryWithResume(key, times, unsynced) }
    }

    fun unavailable(text: String) {
        clearSummaryCheck()
        resume = null
        poster(null)
        title.text = "重新檢查回放"
        caption.text = text
        contentDescription = "重新檢查回放，$text"
    }

    override fun onDetachedFromWindow() {
        clearSummaryCheck()
        poster(null)
        super.onDetachedFromWindow()
    }
}
