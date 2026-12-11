package tw.skyhong.pocketlog

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/**
 * The one replay entry for either source: a poster with a play mark, 「播放回放」 and its length.
 * Phone and server entries only differ in the quiet source word.
 */
internal open class ReplayEntryView(context: Context, protected val ui: Ui, onOpen: () -> Unit) : LinearLayout(context) {
    private val poster = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val title: TextView
    private val caption: TextView

    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = ui.ripple(ui.shape(Palette.PAPER, 12f, Palette.BORDER))
        clipToOutline = true; isFocusable = true
        minimumHeight = ui.dp(56)
        setPadding(ui.dp(6), ui.dp(6), ui.dp(10), ui.dp(6))
        val thumb = FrameLayout(context).apply { background = ui.shape(0xFF1B201C.toInt(), 8f); clipToOutline = true }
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
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        setOnClickListener { onOpen() }
    }

    fun poster(bitmap: Bitmap?) { poster.setImageBitmap(bitmap) }

    /** TalkBack announces the entry as a button. */
    override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name

    /** [durationMs] null while still counting; [source] is 「手機」 or 「伺服器」. */
    fun summary(durationMs: Long?, source: String, resumeMs: Long? = null) {
        title.text = TimelineReading.PLAY_REPLAY
        caption.text = TimelineReading.replayEntryCaption(durationMs, source, resumeMs)
        contentDescription = TimelineReading.replayEntryDescription(durationMs, source, resumeMs)
    }

    private var resume: Triple<String, List<Long>, String>? = null

    /** Length plus 「從 0:12 繼續」 when this range was left part-way; refreshed whenever the player closes. */
    fun summaryWithResume(key: String, times: List<Long>, source: String) {
        resume = Triple(key, times, source)
        summary(ReplayTimeline(times).duration, source, resumeFor(key, times))
    }

    private fun resumeFor(key: String, times: List<Long>): Long? {
        val at = ReplayPlayer.rememberedAt(key) ?: return null
        val index = times.indexOfFirst { it >= at }.takeIf { it >= 0 } ?: return null
        return ReplayTimeline(times).startOf(index)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) resume?.let { (key, times, source) -> summaryWithResume(key, times, source) }
    }

    fun unavailable(text: String) {
        caption.text = text
        contentDescription = "${TimelineReading.PLAY_REPLAY}，$text"
    }

    override fun onDetachedFromWindow() {
        poster.setImageDrawable(null)
        super.onDetachedFromWindow()
    }
}

/**
 * Phone copy entry. Shows the first permitted on-device moment as its poster without waiting for any
 * server work, then the replay length once every saved moment in the range is checked, one at a time
 * on [worker].
 */
internal class LocalReplayView(
    context: Context, ui: Ui, private val worker: ExecutorService,
    private val from: Long, private val to: Long, private val card: JSONObject?,
    private val destination: String?,
    openViewer: () -> Unit,
) : ReplayEntryView(context, ui, openViewer) {
    private val settings = RecordingSettings(context)
    private val main = Handler(Looper.getMainLooper())
    private val store = LocalReplay(PrivateFiles(context))
    private var pending: Future<*>? = null
    private var generation = 0

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val version = ++generation
        summary(null, SOURCE)
        pending = worker.submit {
            val times = ArrayList<Long>()
            val result = runCatching {
                for (ref in store.candidates(from, to, System.currentTimeMillis())) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val (at, _) = runCatching { store.moment(ref, destination, from, to, card, System.currentTimeMillis()) }.getOrNull() ?: continue
                    if (times.isEmpty()) {
                        val shot = runCatching {
                            store.read(ref, destination, from, to, card, System.currentTimeMillis())?.let { ContextImage.decodeReplay(it.body, 160) }
                        }.getOrNull()
                        main.post { if (version == generation && isAttachedToWindow && settings.localReplay) poster(shot) }
                    }
                    times += at
                }
            }
            main.post {
                if (version != generation || !isAttachedToWindow || !settings.localReplay) return@post
                when {
                    result.isFailure -> unavailable("點開重新讀取")
                    times.isEmpty() -> unavailable(TimelineReading.NO_REPLAY_HERE)
                    else -> summaryWithResume("replay:$from:$to", times, SOURCE)
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        generation++; pending?.cancel(true)
        super.onDetachedFromWindow()
    }

    companion object { const val SOURCE = "手機" }
}
