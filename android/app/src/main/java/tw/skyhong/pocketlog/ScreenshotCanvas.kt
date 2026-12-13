package tw.skyhong.pocketlog

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView
import kotlin.math.abs

/** At fit, a horizontal swipe turns the page. When enlarged, dragging moves the image. */
internal class ScreenshotCanvas(context: Context, private val turn: (Int) -> Unit, private val onZoom: (Boolean) -> Unit) : ImageView(context) {
    private var zoom = 1f
    private var left = 0f
    private var top = 0f
    private var multiTouch = false
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            magnify(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    })
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onDoubleTap(e: MotionEvent): Boolean { toggleZoom(e.x, e.y); return true }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean = performClick()
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            if (zoom > 1 && !pinch.isInProgress) { left -= dx; top -= dy; position() }
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        isFocusable = true
    }
    private var downX = 0f
    private var downY = 0f
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = event.x; downY = event.y; multiTouch = false
        }
        if (event.pointerCount > 1) multiTouch = true
        if (zoom > 1f || multiTouch) parent?.requestDisallowInterceptTouchEvent(true)
        pinch.onTouchEvent(event)
        gestures.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP && zoom == 1f && !multiTouch) {
            val dx = event.x - downX
            if (abs(dx) > resources.displayMetrics.density * 40 && abs(dx) > 1.5f * abs(event.y - downY))
                turn(if (dx < 0) 1 else -1)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
    fun toggleZoom(x: Float = width / 2f, y: Float = height / 2f) = magnify(if (zoom > 1f) 1f else 2.5f, x, y)

    private fun magnify(target: Float, x: Float, y: Float) {
        if (drawable == null) return
        val next = target.coerceIn(1f, 6f)
        left = x - (x - left) * next / zoom
        top = y - (y - top) * next / zoom
        zoom = next
        position()
        contentDescription = if (zoom > 1f) "截圖影像，已放大，可拖曳查看" else "截圖影像"
        onZoom(zoom > 1f)
    }

    var onPosition: ((Float, Float) -> Unit)? = null
    val isEnlarged get() = zoom > 1f

    /** Align the visible viewport with an edge or centre without a drag gesture. */
    fun alignTo(x: Float, y: Float) {
        val image = drawable ?: return
        if (!isEnlarged) return
        val scale = minOf(width.toFloat() / image.intrinsicWidth, height.toFloat() / image.intrinsicHeight) * zoom
        left = (width - image.intrinsicWidth * scale) * x
        top = (height - image.intrinsicHeight * scale) * y
        position()
    }

    fun show(bitmap: Bitmap?, retainZoom: Boolean = false) {
        if (bitmap == null) setImageDrawable(null) else setImageBitmap(bitmap)
        if (retainZoom && isEnlarged) {
            position()
            return
        }
        zoom = 1f
        position()
        contentDescription = "截圖影像"
        onZoom(false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Keep the same image point centred as the inline viewer expands.
        val image = drawable
        if (zoom > 1f && image != null && oldw > 0 && oldh > 0) {
            fun fit(width: Int, height: Int) = minOf(width.toFloat() / image.intrinsicWidth, height.toFloat() / image.intrinsicHeight)
            val ratio = fit(w, h) / fit(oldw, oldh)
            left = w / 2f - (oldw / 2f - left) * ratio
            top = h / 2f - (oldh / 2f - top) * ratio
        }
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
        if (isEnlarged) onPosition?.invoke(if (w > width) left / (width - w) else .5f, if (h > height) top / (height - h) else .5f)
        imageMatrix = Matrix().apply { setScale(scale, scale); postTranslate(left, top) }
    }
}
