package tw.skyhong.pocketlog

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView

/**
 * The replay picture. A tap plays or pauses (like a video), pinch or double-tap zooms, and dragging
 * moves an enlarged picture. TalkBack gets the same zoom as a custom action.
 */
internal class ScreenshotCanvas(
    context: Context, private val onTap: () -> Unit, private val tapLabel: () -> String = { "播放或暫停" },
    private val onZoom: (Boolean) -> Unit,
) : ImageView(context) {
    private var zoom = 1f
    private var left = 0f
    private var top = 0f
    val enlarged get() = zoom > 1f
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            magnify(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    })
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onDoubleTap(e: MotionEvent): Boolean { toggleZoom(e.x, e.y); return true }
        // Play/pause answers the first tap at once, like a video; a double tap then zooms (and pauses).
        // While enlarged a single tap does nothing, so a double tap reliably returns to the whole picture.
        override fun onSingleTapUp(e: MotionEvent): Boolean = if (zoom > 1f) true else performClick()
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            if (zoom > 1 && !pinch.isInProgress) {
                left -= dx; top -= dy; position()
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        isFocusable = true
        setOnClickListener { onTap() }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.pointerCount > 1) parent?.requestDisallowInterceptTouchEvent(true)
        pinch.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, tapLabel()))
        if (drawable != null) info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.replay_zoom, if (enlarged) "縮回全圖" else "放大畫面"))
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (action == R.id.replay_zoom) { toggleZoom(); return true }
        return super.performAccessibilityAction(action, arguments)
    }

    fun toggleZoom(x: Float = width / 2f, y: Float = height / 2f) = magnify(if (zoom > 1f) 1f else 2.5f, x, y)

    private fun magnify(target: Float, x: Float, y: Float) {
        if (drawable == null) return
        val next = target.coerceIn(1f, 6f)
        left = x - (x - left) * next / zoom
        top = y - (y - top) * next / zoom
        zoom = next
        position()
        onZoom(zoom > 1f)
    }

    /** Swaps the picture. The previous one stays until the next is ready, so playback never flashes. */
    fun show(bitmap: Bitmap?) {
        val sameShape = bitmap != null && drawable?.let { it.intrinsicWidth == bitmap.width && it.intrinsicHeight == bitmap.height } == true
        if (bitmap == null) setImageDrawable(null) else setImageBitmap(bitmap)
        if (!sameShape || zoom == 1f) {
            val was = zoom > 1f
            zoom = 1f
            if (was) onZoom(false)
        }
        position()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        position()
    }

    private fun position() {
        val image = drawable ?: return
        if (width <= 0 || height <= 0) return
        val scale = minOf(width.toFloat() / image.intrinsicWidth, height.toFloat() / image.intrinsicHeight) * zoom
        val w = image.intrinsicWidth * scale
        val h = image.intrinsicHeight * scale
        left = if (w <= width) (width - w) / 2 else left.coerceIn(width - w, 0f)
        top = if (h <= height) (height - h) / 2 else top.coerceIn(height - h, 0f)
        imageMatrix = Matrix().apply { setScale(scale, scale); postTranslate(left, top) }
    }
}
