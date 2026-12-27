package com.kasthuri.jarvis.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputFilter
import android.text.InputType
import android.text.Layout
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * The parts Settings, Wake by name and Your profile are built from. The approved pictures are
 * [DESIGN_WIDTH] wide, and every size here is a size in them: the page is scaled to the phone's
 * width, so lines break in the same places on every phone. The user's own text size still applies
 * on top. The screenshot test draws these same views and lays them beside the pictures.
 */
class Kit(val context: Context, width: Int = usableWidth(context)) {
    private val unit = width / DESIGN_WIDTH
    private val fontScale = context.resources.configuration.fontScale

    enum class Weight {
        REGULAR, MEDIUM, SEMIBOLD, BOLD;
        fun face(context: Context): Typeface = when (this) {
            REGULAR -> Typeface.create("sans-serif", Typeface.NORMAL)
            MEDIUM -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            SEMIBOLD -> Typeface.create("sans-serif-medium", Typeface.BOLD)
            BOLD -> Typeface.create("sans-serif", Typeface.BOLD)
        }
    }

    fun px(v: Number): Int = (v.toFloat() * unit).roundToInt()
    private fun color(hex: String) = Color.parseColor(hex)

    fun shape(fill: String, radius: Number, line: String? = null, lineWidth: Number = 0): GradientDrawable = GradientDrawable().apply {
        setColor(color(fill))
        cornerRadius = radius.toFloat() * unit
        if (line != null) setStroke(px(lineWidth).coerceAtLeast(1), color(line))
    }

    private fun pressable(base: Drawable): Drawable = RippleDrawable(ColorStateList.valueOf(color("#22FFFFFF")), base, base)

    fun wide(top: Number = 0, height: Int = WRAP_CONTENT) = LinearLayout.LayoutParams(MATCH_PARENT, height).apply { topMargin = px(top) }
    private fun box(w: Number, h: Number, start: Number = 0, top: Number = 0) =
        LinearLayout.LayoutParams(px(w), px(h)).apply { marginStart = px(start); topMargin = px(top) }
    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun line() = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    /** Words. [pitch] is the distance from one line to the next, kept below the last line too. */
    fun text(value: CharSequence, size: Number, hex: String, weight: Weight = Weight.REGULAR, pitch: Number? = null): TextView =
        TextView(context).apply {
            text = value
            style(this, size, hex, weight)
            if (pitch != null) {
                val extra = pitch.toFloat() * unit * fontScale - paint.fontMetrics.let { it.descent - it.ascent }
                setLineSpacing(extra, 1f)
                setPadding(0, 0, 0, extra.roundToInt().coerceAtLeast(0))
            }
        }

    private fun style(view: TextView, size: Number, hex: String, weight: Weight) = view.run {
        typeface = weight.face(context)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, size.toFloat() * unit * fontScale)
        setTextColor(color(hex))
        includeFontPadding = false
        breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
        hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
    }

    private fun oneLine(view: TextView) = view.apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun View.press(does: () -> Unit) {
        isClickable = true
        isFocusable = true
        setOnClickListener { does() }
    }

    // ---- pages ----

    class Page(val root: ScrollView, val body: LinearLayout)

    /** A whole screen: the round back button, the title, and [Page.body] for the rest. */
    fun page(title: String, onBack: () -> Unit): Page {
        val body = column().apply { setPadding(px(48), px(8), px(48), px(60)) }
        body.addView(line().apply {
            addView(FrameLayout(context).apply {
                background = pressable(shape(PANEL, 50))
                contentDescription = "Back"
                addView(Mark(context, Mark.Kind.BACK, TEXT, unit), FrameLayout.LayoutParams(px(26), px(46), Gravity.CENTER))
                press(onBack)
            }, box(100, 100))
            addView(text(title, 56, TEXT, Weight.BOLD), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = px(30) })
        })
        val root = ScrollView(context).apply {
            setBackgroundColor(color(SCREEN))
            fitsSystemWindows = true
            isFillViewport = true
            addView(body)
        }
        return Page(root, body)
    }

    /** The small label over a group, like ASSISTANT. */
    fun label(value: String, top: Number): TextView = text(value, 28, MUTED, Weight.SEMIBOLD).apply {
        layoutParams = wide(top).apply { marginStart = px(20); bottomMargin = px(16) }
        if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

    /** A grey note under something. */
    fun note(value: String, top: Number, size: Number = 28): TextView = text(value, size, MUTED, pitch = size.toInt() + 12).apply {
        layoutParams = wide(top).apply { marginStart = px(20); marginEnd = px(20) }
    }

    // ---- rows ----

    /**
     * A row with what it is on the left and how it stands on the right. [badge] is the small "New",
     * [highlight] its outline, [sub] a second smaller line, [lead] a mark before the title.
     */
    fun row(
        title: String,
        value: String,
        valueHex: String = SECONDARY,
        badge: String? = null,
        highlight: Boolean = false,
        sub: String? = null,
        lead: View? = null,
        top: Number = 0,
        onClick: () -> Unit,
    ): View = line().apply {
        background = pressable(shape(PANEL, 36, LIME.takeIf { highlight }, 4))
        minimumHeight = px(if (sub != null) 130 else 118)
        setPadding(px(40), px(16), px(39), px(16))
        layoutParams = wide(top)
        press(onClick)
        if (lead != null) addView(lead)
        val head = line()
        head.addView(text(title, 36, TEXT, Weight.MEDIUM))
        if (badge != null) head.addView(text(badge, 24, LIME, Weight.SEMIBOLD).apply {
            gravity = Gravity.CENTER
            background = shape(LIME_DIM, 20)
            setPadding(px(18), 0, px(18), 0)
        }, LinearLayout.LayoutParams(WRAP_CONTENT, px(40)).apply { marginStart = px(20) })
        val words = column()
        words.addView(head)
        if (sub != null) words.addView(text(sub, 28, MUTED), wide(8))
        addView(words, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(oneLine(text(value, 32, valueHex)).apply { gravity = Gravity.END; maxWidth = px(520) },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = px(16) })
        addView(Mark(context, Mark.Kind.CHEVRON, SECONDARY, unit), box(18, 32, start = 33))
    }

    /** The round mark before a setup row: done, or still to do. */
    fun setupMark(done: Boolean): View = FrameLayout(context).apply {
        background = if (done) shape("#1F3A12", 30) else shape(AMBER_CARD, 30, AMBER, 4)
        if (done) addView(Mark(context, Mark.Kind.TICK, LIME, unit * 0.68f), FrameLayout.LayoutParams(px(40), px(32), Gravity.CENTER))
        layoutParams = box(60, 60).apply { marginEnd = px(35) }
    }

    /** A mark before a row's title, as wide as the setup marks. */
    fun leadMark(kind: Mark.Kind, hex: String): View = Mark(context, kind, hex, unit * 0.62f).apply {
        layoutParams = box(60, 60).apply { marginEnd = px(35) }
    }

    /** A row with a switch. */
    fun switchRow(title: String, on: Boolean, onChange: (Boolean) -> Unit): View = line().apply {
        background = pressable(shape(PANEL, 36))
        minimumHeight = px(118)
        setPadding(px(40), px(16), px(38), px(16))
        press { onChange(!on) }
        addView(text(title, 36, TEXT, Weight.MEDIUM), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(FrameLayout(context).apply {
            background = shape(if (on) LIME else LINE, 32)
            addView(View(context).apply { background = shape(if (on) INK else SECONDARY, 24) },
                FrameLayout.LayoutParams(px(48), px(48), Gravity.CENTER_VERTICAL).apply { marginStart = px(if (on) 56 else 8) })
        }, box(112, 64))
        // TalkBack reads it as a switch that is on or off.
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Switch::class.java.name
                info.isCheckable = true
                info.isChecked = on
                info.contentDescription = title
            }
        }
    }

    /** Several details in one panel, with a thin line between them. An empty one says Add. */
    fun group(items: List<Triple<String, String?, () -> Unit>>): View = column().apply {
        background = shape(PANEL, 36)
        clipToOutline = true
        items.forEachIndexed { i, (label, value, onClick) ->
            addView(FrameLayout(context).apply {
                background = pressable(ColorDrawable(Color.TRANSPARENT))
                minimumHeight = px(112)
                press(onClick)
                if (i > 0) addView(View(context).apply { setBackgroundColor(color(LINE)) },
                    FrameLayout.LayoutParams(MATCH_PARENT, px(2).coerceAtLeast(1), Gravity.TOP).apply { marginStart = px(40); marginEnd = px(40) })
                addView(line().apply {
                    setPadding(px(40), px(14), px(39), px(14))
                    addView(oneLine(text(label, 32, SECONDARY)))
                    addView(oneLine(text(value ?: "Add", 33, if (value != null) TEXT else LIME, Weight.MEDIUM)).apply { gravity = Gravity.END },
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = px(24) })
                    addView(Mark(context, Mark.Kind.CHEVRON, SECONDARY, unit), box(18, 32, start = 33))
                }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER_VERTICAL))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    /** One of a few choices side by side. */
    fun <T> choices(options: List<Pair<T, String>>, chosen: T, onPick: (T) -> Unit): View = line().apply {
        background = shape(PANEL, 36)
        setPadding(px(12), px(12), px(12), px(12))
        for ((option, label) in options) {
            val on = option == chosen
            addView(text(label, 32, if (on) LIME else SECONDARY, if (on) Weight.SEMIBOLD else Weight.REGULAR).apply {
                gravity = Gravity.CENTER
                background = pressable(if (on) shape(LINE, 28, LIME, 3) else shape(PANEL, 28))
                isSelected = on
                press { onPick(option) }
            }, LinearLayout.LayoutParams(0, px(94), 1f))
        }
    }

    /** A box to type in. */
    fun field(value: String, hint: String, active: Boolean = true, long: Int = 60): EditText = EditText(context).apply {
        style(this, 40, TEXT, Weight.MEDIUM)
        setHintTextColor(color(FAINT))
        this.hint = hint
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        typeface = Weight.MEDIUM.face(context)
        imeOptions = EditorInfo.IME_ACTION_DONE
        filters = arrayOf(InputFilter.LengthFilter(long))
        background = shape(PANEL, 30, if (active) LIME else LINE, 3)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = px(118)
        setPadding(px(40), 0, px(40), 0)
        setText(value)
    }

    /** A panel with a paragraph. */
    fun paragraph(value: String): View = text(value, 30, "#C9CBE0", pitch = 43).apply {
        background = shape(PANEL, 36)
        setPadding(px(40), px(36), px(40), px(24))
    }

    // ---- buttons ----

    fun button(label: String, fill: String = LIME, ink: String = INK, height: Number = 92, onClick: () -> Unit): TextView =
        text(label, 32, ink, Weight.SEMIBOLD).apply {
            gravity = Gravity.CENTER
            background = pressable(shape(fill, height.toFloat() / 2))
            minHeight = px(height)
            setPadding(px(48), 0, px(48), 0)
            press(onClick)
        }

    /** Words that can be pressed. */
    fun link(label: String, hex: String, size: Number, height: Number, onClick: () -> Unit): TextView =
        text(label, size, hex, Weight.SEMIBOLD).apply {
            gravity = Gravity.CENTER
            minHeight = px(height)
            setPadding(px(33), 0, px(33), 0)
            press(onClick)
        }

    // ---- cards ----

    /** The green card at the top of Your profile. */
    fun lockCard(title: String, body: String): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        background = shape(GREEN, 36, GREEN_LINE, 2)
        minimumHeight = px(224)
        addView(Mark(context, Mark.Kind.LOCK, LIME, unit), box(62, 84, start = 45, top = 66))
        addView(column().apply {
            addView(text(title, 36, TEXT, Weight.SEMIBOLD))
            addView(text(body, 28, GREEN_INK, pitch = 40), wide(10))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            marginStart = px(33); marginEnd = px(40); topMargin = px(30); bottomMargin = px(16)
        })
    }

    /** The green card that says whether Jarvis just heard its name. */
    fun tryCard(heard: Boolean, title: String, sub: String, body: String): View = column().apply {
        background = shape(GREEN, 36, GREEN_LINE, 2)
        minimumHeight = px(330)
        setPadding(px(40), px(44), px(40), px(40))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(FrameLayout(context).apply {
                background = if (heard) shape(LIME, 42) else shape(GREEN, 42, LIME, 5)
                addView(
                    if (heard) Mark(context, Mark.Kind.TICK, INK, unit) else Mark(context, Mark.Kind.VOICE, LIME, unit),
                    FrameLayout.LayoutParams(px(52), px(42), Gravity.CENTER),
                )
            }, box(84, 84))
            addView(column().apply {
                addView(text(title, 42, TEXT, Weight.SEMIBOLD))
                addView(text(sub, 29, GREEN_INK), wide(5))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = px(30) })
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(View(context).apply { setBackgroundColor(color(GREEN_RULE)) }, wide(33, px(2).coerceAtLeast(1)))
        addView(text(body, 30, GREEN_INK, pitch = 42), wide(25))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    /** The card for teaching the name: what to do, how many are done, and the sound as it comes in. */
    inner class TeachCard(footnote: String) {
        private val title = text("", 44, TEXT, Weight.SEMIBOLD).apply { gravity = Gravity.CENTER }
        private val sub = text("", 30, SECONDARY).apply { gravity = Gravity.CENTER }
        private val dots = line().apply { gravity = Gravity.CENTER }
        val wave = Wave(context, unit)
        val view: View = column().apply {
            background = shape(PANEL, 36)
            setPadding(px(40), px(39), px(40), px(43))
            addView(title, wide())
            addView(sub, wide(12))
            addView(dots, wide(43))
            addView(wave, wide(60, px(108)))
            addView(text(footnote, 27, MUTED).apply { gravity = Gravity.CENTER }, wide(39))
        }

        fun show(titleText: String, subText: String, done: Int, of: Int, onTap: (() -> Unit)? = null) {
            title.text = titleText
            sub.text = subText
            sub.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            dots.removeAllViews()
            for (i in 0 until of) dots.addView(FrameLayout(context).apply {
                if (i < done) {
                    background = shape(LIME, 46)
                    addView(Mark(context, Mark.Kind.TICK, INK, unit), FrameLayout.LayoutParams(px(48), px(38), Gravity.CENTER))
                } else {
                    background = shape(PANEL, 46, LIME, 5)
                    addView(text("${i + 1}", 36, LIME, Weight.SEMIBOLD), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
                }
            }, box(92, 92, start = if (i == 0) 0 else 58))
            if (onTap != null) view.press(onTap) else {
                view.setOnClickListener(null)
                view.isClickable = false
            }
        }
    }

    /** The card that asks before a saved detail goes into an app. */
    inner class FillCard(onNo: () -> Unit, onYes: () -> Unit) {
        private val title = text("", 42, AMBER, Weight.SEMIBOLD)
        private val to = text("TO", 24, MUTED, Weight.SEMIBOLD)
        private val where = oneLine(text("", 32, TEXT, Weight.MEDIUM))
        private val place = line().apply {
            addView(to)
            addView(where, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = px(17) })
        }
        val no = button("No", AMBER_DIM, TEXT, 100, onNo)
        val yes = button("Fill in", AMBER, "#1E1A0A", 100, onYes)
        private val hint = text("", 27, "#AAA48C").apply { gravity = Gravity.CENTER }
        val background: Drawable = shape(AMBER_CARD, 44, AMBER_LINE, 3)
        val view: View = column().apply {
            setPadding(px(44), px(40), px(44), px(47))
            addView(title, wide())
            addView(place, wide(5))
            addView(line().apply {
                addView(no, LinearLayout.LayoutParams(0, px(100), 1f))
                addView(yes, LinearLayout.LayoutParams(0, px(100), 1f).apply { marginStart = px(20) })
            }, wide(42))
            addView(hint, wide(42))
        }

        fun show(titleText: String, whereText: String?, noText: String, yesText: String, hintText: String, before: String = "TO") {
            title.text = titleText
            to.text = before
            to.visibility = if (before.isEmpty()) View.GONE else View.VISIBLE
            where.text = whereText.orEmpty()
            place.visibility = if (whereText == null) View.GONE else View.VISIBLE
            no.text = noText
            yes.text = yesText
            hint.text = hintText
        }
    }

    // ---- dialogs ----

    /**
     * A question's box: title, a line under it, [body], and the two buttons. Something to read has one
     * button: leave [no] or [yes] out. [long]: more than fits, so its edges fade where it goes on.
     */
    fun dialogBox(
        title: String, sub: String?, body: List<View>, no: String?, yes: String?, onNo: () -> Unit, onYes: () -> Unit,
        danger: Boolean = false, long: Boolean = false,
    ): View {
        val box = column().apply {
            background = shape(DIALOG, 48)
            setPadding(px(56), px(54), px(56), px(34))
        }
        val content = column()
        content.addView(text(title, 50, TEXT, Weight.SEMIBOLD))
        if (sub != null) content.addView(text(sub, 30, SECONDARY, pitch = 42), wide(19))
        body.forEach { content.addView(it) }
        // The scroll bar of a long one runs in the margin, beside the words.
        val aside = if (long) px(30) else 0
        box.clipToPadding = !long
        box.addView(ScrollView(context).apply {
            addView(content)
            if (long) {
                isVerticalFadingEdgeEnabled = true
                setFadingEdgeLength(px(90))
                scrollBarStyle = View.SCROLLBARS_OUTSIDE_OVERLAY
                setPaddingRelative(0, 0, aside, 0)
            }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f).apply { marginEnd = -aside })
        box.addView(line().apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            if (no != null) addView(link(no, LIME, 32, 92, onNo))
            if (yes != null) addView(
                (if (danger) button(yes, STOP, ERROR, onClick = onYes) else button(yes, onClick = onYes)).apply { minWidth = px(244) },
                LinearLayout.LayoutParams(WRAP_CONTENT, px(92)).apply { marginStart = px(33) },
            )
        }, wide(34))
        return box
    }

    /** A point in a question: a lime dot, what it is, and what it means. */
    fun point(title: String, body: String, first: Boolean): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = wide(if (first) 52 else 0)
        addView(View(context).apply { background = shape(LIME, 12) }, box(24, 24, start = 4, top = 10))
        addView(column().apply {
            addView(text(title, 34, TEXT, Weight.SEMIBOLD))
            addView(text(body, 29, "#C8CADA", pitch = 41), wide(11))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = px(36); marginEnd = px(14); bottomMargin = px(34) })
    }

    /** The colours of an [infoCard]: what stays, what goes out, what to be careful with, and the rest. */
    enum class Tone(val ink: String, val fill: String, val edge: String) {
        SAFE(LIME, GREEN, GREEN_LINE),
        OUT(AMBER, AMBER_CARD, AMBER_LINE),
        CARE(ERROR, STOP, STOP_LINE),
        PLAIN("#C9CBE0", PANEL, LINE),
    }

    /** A card in something to read: a mark and a heading in its colour, and its points set in under the heading. */
    fun infoCard(kind: Mark.Kind, title: String, points: List<Pair<String, String>>, tone: Tone): View = column().apply {
        background = shape(tone.fill, 36, tone.edge, 2)
        setPadding(px(36), px(36), px(32), px(26))
        addView(line().apply {
            addView(Mark(context, kind, tone.ink, unit * 0.62f), box(48, 56))
            addView(text(title, 37, tone.ink, Weight.SEMIBOLD).apply {
                if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = px(24) })
        })
        points.forEachIndexed { i, (head, body) ->
            addView(text(head, 32, TEXT, Weight.SEMIBOLD), wide(if (i == 0) 28 else 24).apply { marginStart = px(72) })
            addView(text(body, 29, "#C8CADA", pitch = 41), wide(9).apply { marginStart = px(72) })
        }
    }

    /** A numbered step with its own button. The one that comes [next] is lit. */
    fun step(number: Int, title: String, body: String, button: String, next: Boolean, first: Boolean, onClick: () -> Unit): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = wide(if (first) 44 else 40)
        addView(text("$number", 32, if (next) INK else SECONDARY, Weight.BOLD).apply {
            gravity = Gravity.CENTER
            background = if (next) shape(LIME, 32) else shape(PANEL, 32, LINE, 3)
        }, box(64, 64))
        addView(column().apply {
            addView(text(title, 35, TEXT, Weight.SEMIBOLD), wide(10))
            addView(text(body, 29, "#C8CADA", pitch = 41), wide(12))
            addView(
                button(button, if (next) LIME else LINE, if (next) INK else TEXT, 84, onClick),
                LinearLayout.LayoutParams(WRAP_CONTENT, px(84)).apply { topMargin = px(14) },
            )
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = px(28) })
    }

    /** How tall a dialog may be, from where it starts to the bottom of the usable screen. */
    private fun room(): Int {
        val metrics = context.getSystemService(WindowManager::class.java).currentWindowMetrics
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars())
        return metrics.bounds.height() - maxOf(px(208), bars.top) - bars.bottom
    }

    /** Shows [box] over the page, where the picture has it. A [long] one ends at the bottom of the screen and scrolls. */
    fun show(box: View, typing: Boolean = false, long: Boolean = false): Dialog = Dialog(context).apply {
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val most = if (long) room() else Int.MAX_VALUE
        setContentView(object : FrameLayout(context) {
            override fun onMeasure(width: Int, height: Int) {
                val size = View.MeasureSpec.getSize(height)
                super.onMeasure(width, if (most < size) View.MeasureSpec.makeMeasureSpec(most, View.MeasureSpec.AT_MOST) else height)
            }
        }.apply {
            setPadding(px(38), 0, px(38), px(24))
            addView(box, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
            setOnClickListener { cancel() }
        })
        box.isClickable = true
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            val bar = context.resources.getIdentifier("status_bar_height", "dimen", "android")
                .takeIf { it != 0 }?.let(context.resources::getDimensionPixelSize) ?: 0
            attributes = attributes.apply {
                width = MATCH_PARENT
                height = WRAP_CONTENT
                gravity = Gravity.TOP
                y = (px(208) - bar).coerceAtLeast(0)
            }
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(SCRIM)
            if (typing) setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        show()
    }

    companion object {
        /** How wide the approved pictures are, inside the drawn phone. */
        const val DESIGN_WIDTH = 1056f
        const val SCRIM = 0.647f

        const val SCREEN = "#0A0303"
        const val PANEL = "#1A0808"
        const val LINE = "#4A1414"
        const val DIALOG = "#1E203E"
        const val TEXT = "#F2F3FA"
        const val SECONDARY = "#A3A7C2"
        const val MUTED = "#8A8DAA"
        const val FAINT = "#6E7191"
        const val INK = "#141E0A"
        const val LIME = "#FF2A2A"
        const val LIME_DIM = "#3A0505"
        const val GREEN = "#12281A"
        const val GREEN_LINE = "#2E7846"
        const val GREEN_RULE = "#2E5A3C"
        const val GREEN_INK = "#C8E2CE"
        const val ERROR = "#FF8A8A"
        const val STOP = "#2A1620"
        const val STOP_LINE = "#5A2A38"
        const val AMBER = "#FFD54F"
        const val AMBER_CARD = "#1E1A10"
        const val AMBER_DIM = "#2E2710"
        const val AMBER_LINE = "#4A3D12"

        /** The phone's width, or the width of a large phone on a tablet or a phone on its side. */
        fun usableWidth(context: Context): Int {
            val metrics = context.resources.displayMetrics
            return minOf(metrics.widthPixels, metrics.heightPixels, (480 * metrics.density).toInt())
        }
    }
}

/** The small drawn marks, in the pictures' own strokes. */
class Mark(context: Context, private val kind: Kind, hex: String, private val unit: Float) : View(context) {
    enum class Kind { BACK, CHEVRON, TICK, LOCK, VOICE, OUT, SHIELD, EYE }

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor(hex)
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(hex) }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(unit, unit)
        fun lines(width: Float, vararg p: Float) {
            stroke.strokeWidth = width
            canvas.drawPath(Path().apply {
                moveTo(p[0], p[1])
                for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1])
            }, stroke)
        }
        when (kind) {
            Kind.BACK -> lines(6f, 10f, -20f, -10f, 0f, 10f, 20f)
            Kind.CHEVRON -> lines(4f, -7f, -14f, 7f, 0f, -7f, 14f)
            Kind.TICK -> lines(6.5f, -21f, 0f, -5f, 15.5f, 21f, -14.5f)
            Kind.VOICE -> {
                lines(6f, -14f, -9f, -14f, 9f)
                lines(6f, 0f, -18f, 0f, 18f)
                lines(6f, 14f, -9f, 14f, 9f)
            }
            Kind.OUT -> {
                lines(8f, -26f, 26f, 24f, -24f)
                lines(8f, -10f, -26f, 26f, -26f, 26f, 10f)
            }
            Kind.SHIELD -> {
                stroke.strokeWidth = 7f
                canvas.drawPath(Path().apply {
                    moveTo(0f, -38f)
                    lineTo(30f, -26f)
                    lineTo(30f, 0f)
                    cubicTo(30f, 20f, 16f, 32f, 0f, 39f)
                    cubicTo(-16f, 32f, -30f, 20f, -30f, 0f)
                    lineTo(-30f, -26f)
                    close()
                }, stroke)
                lines(7f, 0f, -14f, 0f, 6f)
                canvas.drawCircle(0f, 17f, 4.5f, fill)
            }
            Kind.EYE -> {
                stroke.strokeWidth = 7f
                canvas.drawPath(Path().apply {
                    moveTo(-36f, 0f)
                    quadTo(0f, -46f, 36f, 0f)
                    quadTo(0f, 46f, -36f, 0f)
                    close()
                }, stroke)
                canvas.drawCircle(0f, 0f, 9f, fill)
            }
            Kind.LOCK -> {
                // The body, 62 wide, and a shackle 40 wide over it.
                canvas.drawRoundRect(-31f, -6f, 31f, 40f, 7.4f, 7.4f, fill)
                stroke.strokeWidth = 8f
                canvas.drawPath(Path().apply {
                    moveTo(-15.8f, 0f)
                    lineTo(-15.8f, -20.5f)
                    arcTo(-15.8f, -36.3f, 15.8f, -4.7f, 180f, 180f, false)
                    lineTo(15.8f, 0f)
                }, stroke)
            }
        }
        canvas.restore()
    }
}

/** The bars that move with the user's voice while they teach the name. */
class Wave(context: Context, private val unit: Float) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(Kit.LIME) }
    /** 0 when it's quiet, 1 at the loudest. */
    var level = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        for (i in 0 until BARS) {
            val half = (8 + 46 * kotlin.math.abs(kotlin.math.sin(i * 0.9)) * kotlin.math.sin(Math.PI * i / (BARS - 1)) * level).toFloat() * unit
            val x = width / 2f + (i - BARS / 2) * 20 * unit
            canvas.drawRect(x - 4 * unit, height / 2f - half, x + 4 * unit, height / 2f + half, paint)
        }
    }

    private companion object {
        const val BARS = 33
    }
}
