package tw.skyhong.pocketlog

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import org.json.JSONObject
import java.time.LocalDate

data class WeekDurationDay(val date: LocalDate, val available: Boolean, val intervals: List<TimelineMath.Interval>, val partial: Boolean = false)

/** A local fallback or shorter snapshot proves presence only. Never count it as a complete day. */
internal fun weeklySnapshot(data: JSONObject, requestedTo: Long): JSONObject? {
    val cards = data.getJSONArray("cards")
    val incomplete = data.optBoolean("server_unreachable") || data.optLong("cached_to_ms", requestedTo) < requestedTo
    if (cards.length() == 0) return if (incomplete) null else data
    if (!incomplete && (0 until cards.length()).any { !cards.getJSONObject(it).optBoolean("local_record") }) return data
    return data.put("truncated", true)
}

/** The date, accessible status and bar share a single interactive row. */
@SuppressLint("ViewConstructor")
class WeekDurationBar(context: Context, private val duration: Long, private val scale: Long, private val partial: Boolean) : View(context) {
    private val ui = Ui(context)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stripe = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.PAPER
        strokeWidth = ui.dp(2).toFloat()
    }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), ui.dp(8))

    override fun onDraw(canvas: Canvas) {
        val end = width * duration.toFloat() / scale
        val h = height.toFloat()
        fill.color = Palette.HAIRLINE
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, fill)
        if (duration <= 0) return
        fill.color = if (partial) Palette.WARN_INK else Palette.ACCENT
        canvas.drawRoundRect(0f, 0f, end, h, h / 2, h / 2, fill)
        if (partial) {
            var x = 0f
            while (x + h < end) {
                canvas.drawLine(x, h, x + h, 0f, stripe)
                x += ui.dp(7)
            }
        }
    }
}
