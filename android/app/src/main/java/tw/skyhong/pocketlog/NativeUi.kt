package tw.skyhong.pocketlog

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView

/** PocketLog sage/paper palette from docs/UI_GUIDELINES.md. Text pairs meet WCAG AA on paper. */
object Palette {
    const val CANVAS = 0xFFF8F7F2.toInt()
    const val PAPER = 0xFFFFFEFA.toInt()
    const val ACCENT = 0xFF31634F.toInt()
    const val ACCENT_DARK = 0xFF214C3E.toInt()
    const val ACCENT_SOFT = 0xFFE0EEE5.toInt()
    const val INK = 0xFF243930.toInt()
    const val MUTED = 0xFF506058.toInt()
    const val BORDER = 0xFFE3E4DA.toInt()
    const val HAIRLINE = 0xFFEBECE3.toInt()
    const val DANGER = 0xFFA3352C.toInt()
    const val DANGER_SOFT = 0xFFFAE9E6.toInt()
    const val WARN_SOFT = 0xFFFAF0D9.toInt()
    const val WARN_INK = 0xFF684C12.toInt()
    const val FALLBACK_CATEGORY = 0xFFB1A797.toInt()
    /** Off-state switch outline/thumb: 4.6:1 against paper. */
    const val SWITCH_OFF = 0xFF6B776D.toInt()
    /** Lighter off-state thumb, still 3.2:1 against paper. */
    const val SWITCH_THUMB_OFF = 0xFF89938B.toInt()

    /** Mixes a category color toward paper for readable dark text on a tinted card. */
    fun tint(color: Int, amount: Float): Int {
        fun mix(a: Int, b: Int) = (a * amount + b * (1 - amount)).toInt()
        return Color.rgb(mix(Color.red(color), Color.red(PAPER)), mix(Color.green(color), Color.green(PAPER)), mix(Color.blue(color), Color.blue(PAPER)))
    }
    fun darken(color: Int, factor: Float) = Color.rgb((Color.red(color) * factor).toInt(), (Color.green(color) * factor).toInt(), (Color.blue(color) * factor).toInt())
    fun parse(value: String?): Int = runCatching { Color.parseColor(requireNotNull(value)) }.getOrDefault(FALLBACK_CATEGORY)
}

/**
 * Small builder for platform Views. Sizes use dp/sp so system font scale and display density apply;
 * interactive controls keep a 48 dp minimum target.
 */
class Ui(val context: Context) {
    enum class Tone { PRIMARY, TONAL, OUTLINE, TEXT, DANGER, CHIP }
    enum class Kind { INFO, WARN, ERROR, SUCCESS }
    enum class Field { TEXT, MULTILINE, NUMBER, SECRET, URL }

    private val metrics = context.resources.displayMetrics
    fun dp(value: Float): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, metrics).toInt()
    fun dp(value: Int): Int = dp(value.toFloat())
    fun sp(value: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, metrics)

    fun shape(fill: Int, radius: Float = 16f, stroke: Int? = null, strokeWidth: Float = 1f) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(strokeWidth).coerceAtLeast(1), stroke)
    }
    fun ripple(content: Drawable?, radius: Float = 16f): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x22243930), content, shape(Color.BLACK, radius))

    fun cardRipple(surface: Drawable, radius: Float): Drawable = ripple(StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), shape(Palette.PAPER, radius, Palette.ACCENT, 3f))
        addState(intArrayOf(), surface)
    }, radius)

    fun lp(width: Int = ViewGroup.LayoutParams.MATCH_PARENT, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT, top: Int = 0, bottom: Int = 0, weight: Float = 0f) =
        LinearLayout.LayoutParams(width, height, weight).apply { topMargin = dp(top); bottomMargin = dp(bottom) }

    fun column(parent: ViewGroup? = null, padding: Int = 0, spacing: Int = 0): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
        if (spacing > 0) { showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE; dividerDrawable = GradientDrawable().apply { setSize(1, dp(spacing)); setColor(Color.TRANSPARENT) } }
        parent?.addView(this, lp())
    }
    fun horizontal(parent: ViewGroup? = null, spacing: Int = 8): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        if (spacing > 0) { showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE; dividerDrawable = GradientDrawable().apply { setSize(dp(spacing), 1); setColor(Color.TRANSPARENT) } }
        parent?.addView(this, lp())
    }

    fun text(parent: ViewGroup?, value: CharSequence, size: Float = 15f, color: Int = Palette.INK, bold: Boolean = false, top: Int = 0, bottom: Int = 0): TextView =
        TextView(context).apply {
            text = value; textSize = size; setTextColor(color); setLineSpacing(0f, if (resources.configuration.fontScale > 2f) 1.03f else 1.18f)
            if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            parent?.addView(this, lp(top = top, bottom = bottom))
        }
    fun pageTitle(parent: ViewGroup?, value: String) = text(parent, value, 26f).apply { isAccessibilityHeading = true }
    fun heading(parent: ViewGroup?, value: String, top: Int = 0) = text(parent, value, 18f, bold = true, top = top, bottom = 4).apply { isAccessibilityHeading = true }
    fun body(parent: ViewGroup?, value: CharSequence, top: Int = 0, bottom: Int = 0) = text(parent, value, 15f, top = top, bottom = bottom)
    fun meta(parent: ViewGroup?, value: CharSequence, top: Int = 0, bottom: Int = 0) = text(parent, value, 13f, Palette.MUTED, top = top, bottom = bottom)
    /** One scannable fact: a bold lead and its explanation, with a hanging bullet. Read as a single item. */
    fun point(parent: ViewGroup, lead: String, detail: String): TextView = text(parent, pointText(lead, detail), 15f, top = 4)
    fun pointText(lead: String, detail: String): CharSequence = android.text.SpannableString("$lead：$detail").apply {
        setSpan(android.text.style.BulletSpan(dp(8), Palette.ACCENT, dp(2)), 0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, lead.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    /** Group label above a set of cards, like a settings section title. */
    fun groupLabel(parent: ViewGroup, value: String) = text(parent, value, 16f, Palette.ACCENT_DARK, bold = true, top = 12, bottom = 8).apply {
        isAccessibilityHeading = true; setPadding(dp(4), 0, dp(4), 0)
    }

    fun card(parent: ViewGroup, fill: Int = Palette.PAPER, padding: Int = 16, bottom: Int = 12): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; background = shape(fill, 18f, Palette.BORDER)
        setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
        parent.addView(this, lp(bottom = bottom))
    }

    private val landscapeArt by lazy(LazyThreadSafetyMode.NONE) {
        BitmapFactory.decodeResource(context.resources, R.drawable.dawn)
    }

    /** Two lines of text in the light half of the landscape, so the activity cards start on the first screen. */
    fun landscape(parent: ViewGroup, title: String, detail: String) {
        if (context.resources.configuration.fontScale > 1.3f) {
            val copy = card(parent, fill = 0xFFFFF4DF.toInt(), padding = 12, bottom = 4)
            text(copy, detail, 13f, Palette.ACCENT_DARK)
            text(copy, title.replace(" 小時", "\u00a0小時").replace(" 分", "\u00a0分"), 18f,
                bold = true).isAccessibilityHeading = true
            return
        }
        val row = object : LinearLayout(context) {
            private val art = landscapeArt
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            private val radius = dp(18).toFloat()

            init {
                setWillNotDraw(false)
                minimumHeight = dp(60)
                gravity = Gravity.CENTER_VERTICAL
            }

            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                // Fit to the bottom right, trimming only empty sky above the birds.
                // Extend the paper edge when text grows.
                val scale = minOf(w.toFloat() / art.width, h * 1.12f / art.height)
                paint.shader.setLocalMatrix(Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(w - art.width * scale, h - art.height * scale)
                })
            }

            override fun onDraw(canvas: Canvas) {
                canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
            }
        }
        val copy = column(row).apply {
            layoutParams = lp(0, weight = .56f)
            setPadding(dp(16), dp(6), 0, dp(6))
        }
        row.addView(View(context), lp(0, 1, weight = .44f))
        text(copy, TimelineReading.unbreakable(title), 20f, bold = true).isAccessibilityHeading = true
        text(copy, detail, 13f, Palette.ACCENT_DARK, top = 1)
        parent.addView(row, lp(bottom = 2))
    }

    /** A rounded surface in hard-edged vertical bands. Each band ends at its fraction of the height. */
    fun stripes(bands: List<Pair<Float, Int>>, radius: Float): GradientDrawable = GradientDrawable().apply {
        orientation = GradientDrawable.Orientation.TOP_BOTTOM
        cornerRadius = dp(1) * radius
        var from = 0f
        val stops = bands.flatMap { (to, color) -> listOf(from to color, to to color).also { from = to } }
        setColors(stops.map { it.second }.toIntArray(), stops.map { it.first }.toFloatArray())
    }

    /** The marker is decorative. The card still announces its time and category as one unit. */
    fun timelineRow(parent: LinearLayout, card: View, colors: List<Int>, first: Boolean, last: Boolean) {
        val rail = object : View(context) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(canvas: Canvas) {
                val x = dp(6).toFloat()
                val y = dp(23).toFloat()
                paint.color = Palette.BORDER
                paint.strokeWidth = dp(2).toFloat()
                canvas.drawLine(x, if (first) y else 0f, x, if (last) y else height.toFloat(), paint)
                paint.color = Palette.CANVAS
                canvas.drawCircle(x, y, dp(8).toFloat(), paint)
                val r = dp(if (colors.size > 1) 6 else 5).toFloat()
                // One sector per category, starting at the top. The chip on the card names them.
                val sweep = 360f / colors.size
                colors.forEachIndexed { i, color ->
                    paint.color = color
                    canvas.drawArc(x - r, y - r, x + r, y + r, -90f + i * sweep, sweep, true, paint)
                }
            }
        }
        horizontal(parent, 0).apply {
            gravity = Gravity.TOP
            addView(rail, lp(dp(21), ViewGroup.LayoutParams.MATCH_PARENT))
            addView(card, lp(0, weight = 1f, bottom = 8))
        }
    }

    fun button(parent: ViewGroup?, label: String, tone: Tone = Tone.PRIMARY, weight: Float = 0f, onClick: (View) -> Unit): Button = Button(context).apply {
        text = label; isAllCaps = false; textSize = 15f; stateListAnimator = null; elevation = 0f
        minHeight = dp(48); minimumHeight = dp(48); minWidth = dp(48); minimumWidth = dp(48)
        setPadding(dp(18), dp(10), dp(18), dp(10)); gravity = Gravity.CENTER
        val (fill, stroke, ink) = when (tone) {
            Tone.PRIMARY -> Triple(Palette.ACCENT, null, Color.WHITE)
            Tone.TONAL -> Triple(Palette.ACCENT_SOFT, null, Palette.ACCENT_DARK)
            Tone.OUTLINE -> Triple(Palette.PAPER, Palette.BORDER, Palette.INK)
            Tone.TEXT -> Triple(Color.TRANSPARENT, null, Palette.ACCENT_DARK)
            Tone.DANGER -> Triple(Palette.DANGER_SOFT, null, Palette.DANGER)
            Tone.CHIP -> Triple(Palette.PAPER, Palette.BORDER, Palette.ACCENT_DARK)
        }
        if (tone == Tone.CHIP) { textSize = 14f; setPadding(dp(14), dp(6), dp(14), dp(6)) }
        background = ripple(shape(fill, 24f, stroke), 24f); setTextColor(ink)
        if (tone == Tone.PRIMARY || tone == Tone.DANGER) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setOnClickListener { onClick(it) }
        parent?.addView(this, if (weight > 0f) lp(0, weight = weight) else lp(top = 4, bottom = 4))
    }
    /** Up to two side-by-side actions; text wraps instead of truncating under large font scales. */
    fun actions(parent: ViewGroup, vararg items: Pair<String, Tone>, onClick: (Int) -> Unit): List<Button> {
        val row = horizontal(parent, 8).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(8) }
        return items.mapIndexed { index, (label, tone) -> button(row, label, tone, 1f) { onClick(index) } }
    }

    fun banner(parent: ViewGroup, value: CharSequence, kind: Kind = Kind.INFO, bottom: Int = 12): TextView {
        val (fill, ink) = when (kind) {
            Kind.INFO -> Palette.ACCENT_SOFT to Palette.ACCENT_DARK
            Kind.SUCCESS -> Palette.ACCENT_SOFT to Palette.ACCENT_DARK
            Kind.WARN -> Palette.WARN_SOFT to Palette.WARN_INK
            Kind.ERROR -> Palette.DANGER_SOFT to Palette.DANGER
        }
        return text(parent, value, 14f, ink, bottom = bottom).apply {
            background = shape(fill, 12f); setPadding(dp(14), dp(12), dp(14), dp(12))
        }
    }

    fun pill(parent: ViewGroup?, value: String, on: Boolean): TextView = TextView(context).apply {
        text = value; textSize = 12f; setTextColor(if (on) Palette.ACCENT_DARK else Palette.MUTED)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        background = shape(if (on) Palette.ACCENT_SOFT else Palette.HAIRLINE, 12f); setPadding(dp(10), dp(4), dp(10), dp(4))
        parent?.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** Quiet outlined label for exceptions on cards (畫面文字, AI 整理中, 受保護畫面…). */
    enum class Badge { ACCENT, AMBER, NEUTRAL }
    /** Soft-filled card badge: `AI 整理中` accent, `受保護畫面` amber, everything else neutral. */
    fun badge(parent: ViewGroup?, value: String, kind: Badge = Badge.NEUTRAL): TextView = TextView(context).apply {
        text = value; textSize = 12f
        val (fill, ink) = when (kind) { Badge.ACCENT -> Palette.ACCENT_SOFT to Palette.ACCENT_DARK; Badge.AMBER -> Palette.WARN_SOFT to Palette.WARN_INK; Badge.NEUTRAL -> Palette.HAIRLINE to Palette.MUTED }
        setTextColor(ink); background = shape(fill, 10f); setPadding(dp(8), dp(2), dp(8), dp(2))
        parent?.addView(this, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** A row that wraps its children onto new lines instead of clipping them. */
    fun flow(parent: ViewGroup?, gap: Int = 8): FlowRow = FlowRow(context, dp(gap), dp(gap)).also { parent?.addView(it, lp(top = 4, bottom = 4)) }

    fun icon(res: Int, tint: Int = Palette.INK, size: Int = 24): ImageView = ImageView(context).apply {
        setImageResource(res); imageTintList = ColorStateList.valueOf(tint)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /**
     * Tappable navigation row: title, optional description and status pill, chevron. The whole row is
     * one accessible button with a combined label.
     */
    fun row(parent: ViewGroup, title: String, detail: String? = null, state: Pair<String, Boolean>? = null, divider: Boolean = true, chevron: Boolean = true, onClick: (() -> Unit)?): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(56)
            setPadding(dp(4), dp(10), dp(4), dp(10))
            if (onClick != null) { isClickable = true; isFocusable = true; background = ripple(null, 12f); setOnClickListener { onClick() } }
        }
        val texts = column(row).apply { layoutParams = lp(0, weight = 1f) }
        text(texts, title, 16f, bold = detail != null)
        if (detail != null) meta(texts, detail, top = 2)
        if (state != null) pill(row, state.first, state.second).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
        if (onClick != null && chevron) row.addView(icon(R.drawable.ic_chevron, Palette.MUTED, 20).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6) })
        row.contentDescription = listOfNotNull(title, state?.first, detail).joinToString("，")
        if (divider && parent.childCount > 0 && parent.getChildAt(parent.childCount - 1).tag in setOf(ROW_TAG, SWITCH_TAG)) parent.addView(View(context).apply { setBackgroundColor(Palette.HAIRLINE) }, lp(height = 1))
        row.tag = ROW_TAG
        parent.addView(row, lp())
        return row
    }

    fun field(parent: ViewGroup, label: String?, hint: String = "", kind: Field = Field.TEXT, value: String? = null, help: String? = null): EditText {
        val title = label?.let { text(parent, it, 14f, Palette.INK, bold = true, top = 8, bottom = 6) }
        val edit = EditText(context).apply {
            this.hint = hint; textSize = 16f; setTextColor(Palette.INK); setHintTextColor(Palette.MUTED)
            isSaveEnabled = false; importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            minHeight = dp(48); minimumHeight = dp(48); setPadding(dp(14), dp(12), dp(14), dp(12))
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(Palette.PAPER, 12f, Palette.ACCENT, 2f))
                addState(intArrayOf(), shape(Palette.PAPER, 12f, Palette.SWITCH_OFF))
            }
            inputType = when (kind) {
                Field.TEXT -> InputType.TYPE_CLASS_TEXT
                Field.MULTILINE -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                Field.NUMBER -> InputType.TYPE_CLASS_NUMBER
                Field.SECRET -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                Field.URL -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            if (kind == Field.MULTILINE) { minLines = 3; gravity = Gravity.TOP or Gravity.START; isSingleLine = false }
            if (value != null) setText(value)
            id = View.generateViewId()
        }
        if (title != null) title.labelFor = edit.id else edit.contentDescription = hint
        parent.addView(edit, lp(top = if (title == null) 8 else 0))
        if (help != null) meta(parent, help, top = 4)
        return edit
    }

    fun spinner(parent: ViewGroup, label: String?, values: List<String>, selected: Int = 0): Spinner {
        val title = label?.let { text(parent, it, 14f, Palette.INK, bold = true, top = 8, bottom = 6) }
        return Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, values)
            setSelection(selected.coerceIn(0, (values.size - 1).coerceAtLeast(0))); minimumHeight = dp(48)
            id = View.generateViewId(); title?.labelFor = id
            if (label != null) contentDescription = label
            parent.addView(this, lp())
        }
    }

    fun checkbox(parent: ViewGroup, label: String, checked: Boolean = false): CheckBox = CheckBox(context).apply {
        text = label; isChecked = checked; textSize = 15f; setTextColor(Palette.INK); minHeight = dp(48)
        buttonTintList = ColorStateList.valueOf(Palette.ACCENT); setPadding(dp(6), dp(8), 0, dp(8))
        parent.addView(this, lp())
    }

    @Suppress("UseSwitchCompatOrMaterialCode") // Platform widget on purpose: no AppCompat/Material dependency.
    fun switchRow(parent: ViewGroup, label: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit): Switch = Switch(context).apply {
        text = if (detail == null) label else android.text.SpannableString("$label\n$detail").apply {
            setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, label.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.RelativeSizeSpan(.9f), label.length + 1, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.ForegroundColorSpan(Palette.MUTED), label.length + 1, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        textSize = 15f; setTextColor(Palette.INK); isChecked = checked; minHeight = dp(56)
        // Wrapped descriptions need the same breathing room as navigation rows.
        setPadding(0, dp(10), 0, dp(10))
        // Off: outlined track and grey thumb (>= 3:1 against paper). On: filled accent track, white thumb.
        // Draw beneath the inset thumb too, or the platform cuts a crescent out of the track.
        splitTrack = false
        switchMinWidth = dp(52)
        switchPadding = dp(12)
        thumbTintList = null; trackTintList = null
        trackDrawable = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), shape(Palette.HAIRLINE, 16f, Palette.BORDER, 2f).apply { setSize(dp(52), dp(32)); setPadding(dp(4), 0, dp(4), 0) })
            addState(intArrayOf(android.R.attr.state_checked), shape(Palette.ACCENT, 16f).apply { setSize(dp(52), dp(32)); setPadding(dp(4), 0, dp(4), 0) })
            addState(intArrayOf(), shape(Palette.PAPER, 16f, Palette.SWITCH_OFF, 2f).apply { setSize(dp(52), dp(32)); setPadding(dp(4), 0, dp(4), 0) })
        }
        // Material 3 proportions: 24 dp thumb when on, 16 dp when off, both centred in the 32 dp track.
        // InsetDrawable reports padding as part
        // of the slide range, pushing a checked thumb past the right edge on Android 16.
        fun knob(color: Int, size: Int) = android.graphics.drawable.LayerDrawable(arrayOf(
            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        )).apply {
            setLayerSize(0, dp(size), dp(size))
            setLayerGravity(0, Gravity.CENTER)
        }
        thumbDrawable = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), knob(Palette.BORDER, 16))
            addState(intArrayOf(android.R.attr.state_checked), knob(Color.WHITE, 24))
            addState(intArrayOf(), knob(Palette.SWITCH_THUMB_OFF, 16))
        }
        setOnCheckedChangeListener { _, value -> onChange(value) }
        if (parent.childCount > 0 && parent.getChildAt(parent.childCount - 1).tag in setOf(ROW_TAG, SWITCH_TAG)) parent.addView(View(context).apply { setBackgroundColor(Palette.HAIRLINE) }, lp(height = 1))
        tag = SWITCH_TAG
        parent.addView(this, lp())
    }

    /** Single-choice segmented control; each segment is a 48 dp button announcing its selected state. */
    /** Returns a getter for the current choice; selection updates in place so accessibility focus stays put. */
    fun segmented(parent: ViewGroup, options: List<String>, selected: Int, description: String, onSelect: (Int) -> Unit = {}): () -> Int {
        var current = selected
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; background = shape(Palette.HAIRLINE, 16f)
        }
        val segments = options.map { option ->
            TextView(context).apply {
                text = option; textSize = 14f; gravity = Gravity.CENTER; minHeight = dp(48)
                isClickable = true; isFocusable = true
                bar.addView(this, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        fun paint() = segments.forEachIndexed { index, view ->
            val on = index == current
            view.setTextColor(if (on) Color.WHITE else Palette.MUTED)
            view.typeface = Typeface.create(Typeface.DEFAULT, if (on) Typeface.BOLD else Typeface.NORMAL)
            // The pill is drawn inside the 48 dp target, so the bar itself needs no extra height.
            view.background = ripple(if (on) InsetDrawable(shape(Palette.ACCENT, 13f), dp(4)) else null, 16f)
            // An inset background replaces the padding, so set it afterwards.
            view.setPadding(dp(8), dp(6), dp(8), dp(6))
            view.isSelected = on
            view.contentDescription = "$description：${options[index]}${if (on) "，已選取" else ""}"
        }
        segments.forEachIndexed { index, view -> view.setOnClickListener { if (index != current) { current = index; paint(); onSelect(index) } } }
        paint()
        parent.addView(bar, lp())
        return { current }
    }

    fun progress(parent: ViewGroup, fraction: Float, color: Int = Palette.ACCENT, description: String? = null): View = object : View(context) {
        private val track = shape(Palette.HAIRLINE, 6f)
        private val fill = shape(color, 6f)
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(10))
        override fun onDraw(canvas: android.graphics.Canvas) {
            track.setBounds(0, 0, width, height); track.draw(canvas)
            val end = (width * fraction.coerceIn(0f, 1f)).toInt()
            if (end > 0) { fill.setBounds(0, 0, end.coerceAtLeast(height), height); fill.draw(canvas) }
        }
    }.also {
        if (description == null) it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO else it.contentDescription = description
        parent.addView(it, lp(top = 6, bottom = 6))
    }

    fun stat(parent: ViewGroup, label: String, value: String, detail: String?, weight: Float = 1f): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; background = shape(Palette.CANVAS, 14f); setPadding(dp(14), dp(12), dp(14), dp(12))
        text(this, label, 13f, Palette.MUTED)
        text(this, value, 22f, Palette.ACCENT_DARK, top = 2)
        if (detail != null) text(this, detail, 12f, Palette.MUTED, top = 2)
        isFocusable = true; contentDescription = listOfNotNull(label, value, detail).joinToString("，")
        parent.addView(this, if (weight > 0f) lp(0, weight = weight) else lp(bottom = 8))
    }

    fun spinnerRow(parent: ViewGroup, value: String): LinearLayout = horizontal(parent, 12).apply {
        setPadding(0, dp(8), 0, dp(8))
        addView(ProgressBar(context).apply { isIndeterminate = true; indeterminateTintList = ColorStateList.valueOf(Palette.ACCENT_DARK) }, LinearLayout.LayoutParams(dp(32), dp(32)))
        text(this, value, 15f, Palette.MUTED).layoutParams = lp(0, weight = 1f)
    }

    /** A real empty state with an explanation and, when possible, a recovery action. */
    fun empty(parent: ViewGroup, title: String, detail: String, action: String? = null, onAction: (() -> Unit)? = null): LinearLayout = card(parent, Palette.PAPER, 20).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        text(this, title, 17f, bold = true, bottom = 6).gravity = Gravity.CENTER
        text(this, detail, 14f, Palette.MUTED).gravity = Gravity.CENTER
        if (action != null && onAction != null) button(this, action, Tone.TONAL) { onAction() }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12); gravity = Gravity.CENTER_HORIZONTAL }
        }
    }

    /** Category key. The outline keeps pale user colors visible on paper without changing them. */
    fun swatchShape(color: Int, size: Int): GradientDrawable = shape(color, size / 2f, Palette.SWITCH_OFF).apply { setSize(dp(size), dp(size)) }
    fun swatch(color: Int, size: Int = 10): View = View(context).apply {
        background = swatchShape(color, size); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    /** Brand mark decoded at small size; the 1024 px source would waste memory as a header image. */
    fun logo(size: Int): ImageView = ImageView(context).apply {
        val options = BitmapFactory.Options().apply { inSampleSize = (1024 / dp(size).coerceAtLeast(1)).coerceIn(1, 16).takeHighestOneBit() }
        setImageBitmap(BitmapFactory.decodeResource(resources, R.drawable.ic_launcher_art, options))
        scaleType = ImageView.ScaleType.CENTER_CROP
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, view.width * .24f)
        }
        clipToOutline = true; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    companion object { private const val ROW_TAG = "pocketlog-row"; private const val SWITCH_TAG = "pocketlog-switch" }
}

/** Lays children out left to right and wraps to a new line when the width runs out; lines are vertically centred. */
@SuppressLint("ViewConstructor") // Built in code only, like the other native views.
class FlowRow(context: Context, private val hGap: Int, private val vGap: Int) : ViewGroup(context) {
    private fun lines(maxWidth: Int): List<List<View>> {
        val out = mutableListOf<MutableList<View>>(mutableListOf())
        var x = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            if (out.last().isNotEmpty() && x + child.measuredWidth > maxWidth) { out += mutableListOf<View>(); x = 0 }
            out.last() += child; x += child.measuredWidth + hGap
        }
        return out.filter { it.isNotEmpty() }
    }
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        val inner = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        for (i in 0 until childCount) getChildAt(i).let { if (it.visibility != GONE) it.measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)) }
        val rows = lines(inner)
        val height = rows.sumOf { row -> row.maxOf { it.measuredHeight } } + vGap * (rows.size - 1).coerceAtLeast(0)
        setMeasuredDimension(width, height + paddingTop + paddingBottom)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var y = paddingTop
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        for (row in lines(r - l - paddingLeft - paddingRight)) {
            val lineHeight = row.maxOf { it.measuredHeight }
            var x = paddingLeft
            for (child in row) {
                val top = y + (lineHeight - child.measuredHeight) / 2
                val left = if (rtl) r - l - x - child.measuredWidth else x
                child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
                x += child.measuredWidth + hGap
            }
            y += lineHeight + vGap
        }
    }
}
