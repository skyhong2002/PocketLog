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

/** Shows the newest permitted on-device frame without waiting for any server work. */
internal class LocalReplayView(
    context: Context, ui: Ui, private val worker: ExecutorService,
    private val from: Long, private val to: Long, private val card: JSONObject?,
    private val destination: String?, private val label: (String, Long) -> String,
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
        ui.text(info, "手機副本（離線可用）", 15f, bold = true)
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
            val result = runCatching {
                store.candidates(from, to, System.currentTimeMillis()).asReversed().firstNotNullOfOrNull { ref ->
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val frame = runCatching { store.read(ref, destination, from, to, card, System.currentTimeMillis()) }.getOrNull()
                        ?: return@firstNotNullOfOrNull null
                    runCatching { label(frame.app, frame.at) to ContextImage.decodeReplay(frame.body, 160) }.getOrNull()
                }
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
                contentDescription = "瀏覽手機截圖，${caption.text}"
            }
        }
    }

    override fun onDetachedFromWindow() {
        generation++; pending?.cancel(true); cover.setImageDrawable(null)
        super.onDetachedFromWindow()
    }
}
