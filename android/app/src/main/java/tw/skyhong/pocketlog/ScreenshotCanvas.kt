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
    private val describePicture: () -> Boolean,
    private val hasActivityDescription: () -> Boolean,
    private val onScrub: (Float?, Boolean) -> Unit,
    private val undoFirstTap: () -> Unit,
    private val onZoom: (Boolean) -> Unit,
) : ImageView(context) {
    data class Viewport(val scale: Float, val x: Float, val y: Float)

    // A wide frame can temporarily fit an entire axis. Keep the reader's
    // chosen point distinct from the center we can actually display.
    var readingPoint: Viewport? = null
        private set

    private var zoom = 1f
    private var left = 0f
    private var top = 0f
    val enlarged get() = zoom > 1f
    var onPanBoundsChanged: (() -> Unit)? = null

    fun canPan(action: Int) = enlarged && drawable != null && when (action) {
        android.R.id.accessibilityActionScrollLeft -> left < -.5f
        android.R.id.accessibilityActionScrollUp -> top < -.5f
        android.R.id.accessibilityActionScrollRight -> left + scaledWidth > width + .5f
        android.R.id.accessibilityActionScrollDown -> top + scaledHeight > height + .5f
        else -> false
    }

    var canLiftToScrub = false
        private set
    private var scrubbing = false
    private var fine = false
    private var scrolling = false
    private var multiple = false
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            magnify(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
        override fun onScaleEnd(detector: ScaleGestureDetector) {
            // A few pixels of residual zoom would steal the next horizontal scrub as a pan.
            if (zoom in 1f..1.06f) magnify(1f, detector.focusX, detector.focusY)
        }
    })
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onDoubleTap(e: MotionEvent): Boolean {
            undoFirstTap()
            toggleZoom(e.x, e.y)
            return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean = if (multiple) true else performClick()
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            if (zoom > 1 && !pinch.isInProgress) {
                left -= dx; top -= dy; position()
                parent?.requestDisallowInterceptTouchEvent(true)
            } else if (!multiple && !scrolling && a != null && width > 0) {
                // Commit once, after GestureDetector has crossed the touch slop.
                // A sideways drift during a list scroll must not seek the movie.
                if (!scrubbing && kotlin.math.abs(b.y - a.y) >= kotlin.math.abs(b.x - a.x)) {
                    scrolling = true
                    parent?.requestDisallowInterceptTouchEvent(false)
                } else {
                    // Only a horizontal gesture already in progress can
                    // switch to fine seeking. Leave vertical list scrolls alone.
                    fine = scrubbing && a.y - b.y >= (if (fine) 40 else 64) * resources.displayMetrics.density
                    scrubbing = true
                    onScrub((b.x - a.x) / width, fine)
                }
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
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            canLiftToScrub = event.rawY >= 64 * resources.displayMetrics.density
            multiple = false
            scrolling = false
            // Give the first diagonal move to the direction test above, even inside ScrollView.
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (event.pointerCount > 1) {
            multiple = true
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        pinch.onTouchEvent(event)
        gestures.onTouchEvent(event)
        if (scrubbing && (multiple || event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)) {
            scrubbing = false
            fine = false
            onScrub(null, false)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, tapLabel()))
        if (drawable != null) {
            val description = if (hasActivityDescription()) "朗讀擷取時間、App 與活動說明" else "朗讀擷取時間與 App"
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.replay_describe, description))
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.replay_zoom, if (enlarged) "縮回全圖" else "放大畫面"))
        }
        if (enlarged) {
            if (canPan(android.R.id.accessibilityActionScrollLeft)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT)
            if (canPan(android.R.id.accessibilityActionScrollUp)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP)
            if (canPan(android.R.id.accessibilityActionScrollRight)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT)
            if (canPan(android.R.id.accessibilityActionScrollDown)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN)
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (action == R.id.replay_describe) return drawable != null && describePicture()
        if (action == R.id.replay_zoom) { toggleZoom(); return true }
        if (enlarged) {
            when (action) {
                android.R.id.accessibilityActionScrollLeft -> left += width / 2f
                android.R.id.accessibilityActionScrollRight -> left -= width / 2f
                android.R.id.accessibilityActionScrollUp -> top += height / 2f
                android.R.id.accessibilityActionScrollDown -> top -= height / 2f
                else -> return super.performAccessibilityAction(action, arguments)
            }
            position()
            return true
        }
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
        if (bitmap == null) {
            setImageDrawable(null)
            readingPoint = null
            stateDescription = null
            if (enlarged) {
                zoom = 1f
                onZoom(false)
            }
            return
        }
        // Keep the same point in the picture at the center even when the next
        // capture has a different resolution. Clamp each axis to the new bounds.
        setImageBitmap(bitmap)
        position(readingPoint)
    }

    fun viewport(): Viewport? {
        if (!enlarged || drawable == null || scaledWidth <= 0 || scaledHeight <= 0) return null
        return Viewport(zoom, (width / 2f - left) / scaledWidth, (height / 2f - top) / scaledHeight)
    }

    fun restore(view: Viewport?) {
        if (drawable == null) return
        zoom = view?.scale ?: 1f
        position(view)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        position(readingPoint)
    }

    private var scaledWidth = 0f
    private var scaledHeight = 0f

    private fun position(view: Viewport? = null) {
        val image = drawable ?: return
        if (width <= 0 || height <= 0) {
            readingPoint = view
            return
        }
        val scale = minOf(width.toFloat() / image.intrinsicWidth, height.toFloat() / image.intrinsicHeight) * zoom
        val w = image.intrinsicWidth * scale
        val h = image.intrinsicHeight * scale
        view?.let {
            left = width / 2f - it.x * w
            top = height / 2f - it.y * h
        }
        scaledWidth = w
        scaledHeight = h
        stateDescription = if (enlarged) "放大至 ${(zoom * 100).toInt()}%" else null
        left = if (w <= width) (width - w) / 2 else left.coerceIn(width - w, 0f)
        top = if (h <= height) (height - h) / 2 else top.coerceIn(height - h, 0f)
        readingPoint = view ?: viewport()
        imageMatrix = Matrix().apply { setScale(scale, scale); postTranslate(left, top) }
        if (enlarged) onPanBoundsChanged?.invoke()
    }
}
