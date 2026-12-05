package tw.skyhong.pocketlog

import android.content.Context
import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import org.json.JSONObject

/** Compact timeline cover and the expanded, manually controlled screenshot sequence. */
internal class LocalReplayView(
    context: Context, private val ui: Ui, private val worker: ExecutorService,
    private val from: Long, private val to: Long, private val card: JSONObject?,
    private val destination: String?, private val label: (String, Long) -> String,
    private val openViewer: (() -> Unit)? = null,
) : LinearLayout(context) {
    private val settings = RecordingSettings(context)
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val store = LocalReplay(PrivateFiles(context))
    private var refs = emptyList<LocalReplay.Ref>()
    private var index = -1
    private var first = 0
    private var last = -1
    private var playing = false
    private var pending: Future<*>? = null
    private var generation = 0
    private val advance = Runnable { seek(index + 1, 1) }
    private val cover = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = ui.shape(Palette.CANVAS, 10f, Palette.BORDER)
        clipToOutline = true
    }
    private val caption: android.widget.TextView
    private val controls: LinearLayout
    private val previous: android.widget.Button
    private val play: android.widget.Button
    private val next: android.widget.Button

    init {
        orientation = VERTICAL
        val compact = openViewer != null
        val row = LinearLayout(context).apply {
            orientation = if (compact) HORIZONTAL else VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        addView(row, ui.lp())
        row.addView(cover, if (compact) ui.lp(ui.dp(60), ui.dp(54)) else ui.lp(height = (resources.displayMetrics.heightPixels * .43f).toInt()))
        cover.visibility = GONE
        val info = ui.column(row, padding = 8)
        if (compact) {
            minimumHeight = ui.dp(52)
            row.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            ui.text(info, "手機截圖回看", 15f, Palette.INK, bold = true)
            isFocusable = true
            background = ui.ripple(ui.shape(Palette.PAPER, 12f, Palette.BORDER))
            setOnClickListener { openViewer?.invoke() }
        }
        caption = ui.meta(info, "正在開啟手機預覽…")
        controls = ui.horizontal(this, 4)
        previous = ui.button(controls, "上一張", Ui.Tone.OUTLINE, 1f) { stopPlayback(); seek(index - 1, -1) }
        play = ui.button(controls, "播放", Ui.Tone.PRIMARY, 1f) {
            if (playing) stopPlayback() else {
                playing = true
                seek(if (index >= last) first else index + 1, 1)
            }
        }
        next = ui.button(controls, "下一張", Ui.Tone.OUTLINE, 1f) { stopPlayback(); seek(index + 1, 1) }
        controls.visibility = GONE
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        reload()
    }

    private fun reload() {
        val version = ++generation
        pending?.cancel(true)
        index = -1
        if (!settings.localReplay) { caption.text = "手機截圖預覽已關閉"; return }
        pending = worker.submit {
            val list = runCatching { store.candidates(from, to, System.currentTimeMillis()) }
            main.post {
                if (!current(version)) return@post
                if (list.isFailure) { caption.text = "無法讀取手機截圖，請重新開啟預覽。"; return@post }
                refs = list.getOrThrow()
                first = 0
                last = refs.lastIndex
                seek(last, -1)
            }
        }
    }

    private fun current(version: Int) = isAttachedToWindow && generation == version && settings.localReplay

    private fun seek(start: Int, step: Int) {
        val version = ++generation
        pending?.cancel(true)
        removeCallbacks(advance)
        val items = refs
        previous.isEnabled = false
        next.isEnabled = false
        play.text = if (playing) "暫停" else "播放"
        pending = worker.submit {
            var pos = start
            var pixels: Bitmap? = null
            var description: String? = null
            while (pos in items.indices && !Thread.currentThread().isInterrupted) {
                val frame = runCatching { store.read(items[pos], destination, from, to, card, System.currentTimeMillis()) }.getOrNull()
                if (frame != null) {
                    pixels = runCatching { ContextImage.decodeReplay(frame.body, if (openViewer != null) 160 else 1280) }.getOrNull()
                    if (pixels != null) { description = label(frame.app, frame.at); break }
                }
                pos += step
            }
            // Activity-owned Handler also runs when the view has detached, so stale pixels can be released.
            main.post {
                if (!current(version)) { pixels?.recycle(); return@post }
                if (pixels == null) {
                    if (index < 0) {
                        caption.text = if (card == null) "這一天沒有可預覽的手機截圖" else "這段活動沒有可預覽的手機截圖"
                        contentDescription = caption.text
                    } else if (step > 0) last = index else first = index
                    stopPlayback()
                } else {
                    if (start == last && step < 0) last = pos
                    if (start == first && step > 0) first = pos
                    index = pos
                    cover.setImageBitmap(pixels)
                    cover.visibility = VISIBLE
                    cover.contentDescription = "$description 的截圖"
                    caption.text = description
                    if (openViewer != null) contentDescription = "開啟手機截圖回看，$description"
                    if (playing && index < last) postDelayed(advance, 1000) else stopPlayback()
                }
                controls.visibility = if (openViewer == null && index >= 0) VISIBLE else GONE
                previous.isEnabled = index > first
                next.isEnabled = index in 0 until last
                play.isEnabled = index >= 0 && first < last
            }
        }
    }

    private fun stopPlayback() {
        playing = false
        removeCallbacks(advance)
        play.text = "播放"
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (!isAttachedToWindow) return
        if (visibility == View.VISIBLE) {
            reload()
        } else {
            generation++
            pending?.cancel(true)
            stopPlayback()
            cover.setImageDrawable(null)
            cover.visibility = GONE
            controls.visibility = GONE
        }
    }

    override fun onDetachedFromWindow() {
        generation++
        pending?.cancel(true)
        stopPlayback()
        cover.setImageDrawable(null)
        super.onDetachedFromWindow()
    }
}
