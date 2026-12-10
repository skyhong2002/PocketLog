package tw.skyhong.pocketlog

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/**
 * Shows the newest permitted on-device frame without waiting for any server work. With [counted] the
 * entry reads 「瀏覽 N 張截圖」 (the activity detail's single 截圖 entry); it then also checks every
 * saved frame in the range, still one at a time on [worker].
 */
internal class LocalReplayView(
    context: Context, ui: Ui, private val worker: ExecutorService,
    private val from: Long, private val to: Long, private val card: JSONObject?,
    private val destination: String?, private val label: (String, Long) -> String,
    private val counted: Boolean = false,
    openViewer: () -> Unit,
) : LinearLayout(context) {
    private val settings = RecordingSettings(context)
    private val main = Handler(Looper.getMainLooper())
    private val store = LocalReplay(PrivateFiles(context))
    private var pending: Future<*>? = null
    private var generation = 0
    private val cover = ImageView(context).apply {
        visibility = GONE
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val caption: android.widget.TextView
    private val title: android.widget.TextView
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = ui.ripple(ui.shape(Palette.PAPER, 12f, Palette.BORDER))
        clipToOutline = true; isFocusable = true
        minimumHeight = ui.dp(48)
        setPadding(ui.dp(8), 0, ui.dp(8), 0)
        addView(cover, ui.lp(ui.dp(36), ui.dp(40)))
        val info = ui.column(this, padding = 6)
        info.layoutParams = ui.lp(0, weight = 1f)
        info.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        title = ui.text(info, if (counted) "手機已保存的截圖" else "手機副本（離線可用）", if (counted) 16f else 15f, bold = true)
        caption = ui.meta(info, "讀取預覽…").apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        addView(ui.icon(R.drawable.ic_chevron, Palette.MUTED, 18))
        setOnClickListener { openViewer() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val version = ++generation
        pending = worker.submit {
            var count = 0
            val result = runCatching {
                var newest: Pair<String, android.graphics.Bitmap>? = null
                for (ref in store.candidates(from, to, System.currentTimeMillis()).asReversed()) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    if (newest != null && !counted) break
                    val frame = runCatching { store.read(ref, destination, from, to, card, System.currentTimeMillis()) }.getOrNull() ?: continue
                    count++
                    if (newest == null) newest = runCatching { label(frame.app, frame.at) to ContextImage.decodeReplay(frame.body, 160) }.getOrNull()
                }
                newest
            }
            main.post {
                val shot = result.getOrNull()
                if (version != generation || !isAttachedToWindow || !settings.localReplay) {
                    shot?.second?.recycle()
                    return@post
                }
                cover.setImageBitmap(shot?.second)
                cover.visibility = if (shot == null) GONE else VISIBLE
                caption.text = shot?.first ?: if (result.isSuccess) "這段時間沒有截圖" else "點開重新讀取"
                if (counted && result.isSuccess && count > 0) {
                    title.text = TimelineReading.browseShots(count)
                    caption.text = "手機已保存的截圖 · ${caption.text}"
                    contentDescription = "瀏覽手機截圖，共 $count 張，最近一張 ${shot?.first.orEmpty()}"
                } else contentDescription = "瀏覽手機截圖，${caption.text}"
            }
        }
    }

    override fun onDetachedFromWindow() {
        generation++; pending?.cancel(true); cover.setImageDrawable(null)
        super.onDetachedFromWindow()
    }
}
