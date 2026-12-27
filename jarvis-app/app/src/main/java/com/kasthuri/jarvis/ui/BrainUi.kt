package com.kasthuri.jarvis.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.kasthuri.jarvis.R

/**
 * The look of the AI brain screens, drawn in code so it matches the approved mockups: rows, option
 * cards with chips, numbered steps, notes and buttons, and dialogs that hold them. Settings and its
 * screenshot test both build from here, so what the test shows is what the phone shows.
 */
class BrainUi(val context: Context) {

    enum class Tone { LIME, AMBER, RED, NEUTRAL }

    data class Chip(val text: String, val tone: Tone)

    enum class ButtonStyle { FILLED, TONAL, TEXT }

    fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    fun color(hex: String): Int = Color.parseColor(hex)

    fun shape(fill: String, stroke: String? = null, radius: Int = 16, strokeDp: Int = 1, oval: Boolean = false): GradientDrawable =
        GradientDrawable().apply {
            shape = if (oval) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
            if (!oval) cornerRadius = dp(radius).toFloat()
            setColor(color(fill))
            if (stroke != null) setStroke(dp(strokeDp), color(stroke))
        }

    private fun pressable(base: Drawable): Drawable = RippleDrawable(ColorStateList.valueOf(color("#22FFFFFF")), base, null)

    fun text(value: CharSequence, size: Float, hex: String, medium: Boolean = false, bold: Boolean = false): TextView =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color(hex))
            typeface = when {
                bold -> Typeface.create("sans-serif-medium", Typeface.BOLD)
                medium -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
                else -> Typeface.create("sans-serif", Typeface.NORMAL)
            }
            setLineSpacing(dp(2).toFloat(), 1f)
        }

    private fun wide(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        }

    private fun wrap(start: Int = 0, end: Int = 0, top: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(start)
            marginEnd = dp(end)
            topMargin = dp(top)
        }

    /** A small caps label over a group of rows, like SETUP. */
    fun label(value: String): TextView = text(value.uppercase(), 12f, FAINT, medium = true).apply {
        letterSpacing = 0.12f
        layoutParams = wide(top = 16, bottom = 10).apply { marginStart = dp(8) }
    }

    /**
     * A Settings row. [badge] is a small lime chip after the title (New), [sub] a second smaller line,
     * [highlight] a lime outline for the row that matters on this screen, [done] the check or to-do
     * circle the other setup rows use.
     */
    fun row(
        title: String,
        value: String,
        valueHex: String = MUTED,
        sub: String? = null,
        badge: String? = null,
        highlight: Boolean = false,
        done: Boolean? = null,
        onClick: () -> Unit,
    ): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pressable(shape(ROW, if (highlight) LIME else null, 16, strokeDp = 2))
            minimumHeight = dp(58)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            layoutParams = wide(bottom = 8)
        }
        if (done != null) {
            val mark = FrameLayout(context).apply {
                background = context.getDrawable(if (done) R.drawable.bg_check else R.drawable.bg_todo)
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(14) }
            }
            if (done) mark.addView(ImageView(context).apply { setImageResource(R.drawable.ic_check) })
            row.addView(mark)
        }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val head = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(text(title, 15f, TEXT, medium = true))
        if (badge != null) head.addView(chip(Chip(badge, Tone.LIME)).apply { layoutParams = wrap(start = 8) })
        texts.addView(head)
        if (sub != null) texts.addView(text(sub, 12f, MUTED).apply { layoutParams = wrap(top = 2) })
        row.addView(texts)
        row.addView(text(value, 13f, valueHex).apply { layoutParams = wrap(start = 8) })
        row.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_chevron)
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginStart = dp(10) }
        })
        return row
    }

    fun chip(c: Chip): TextView {
        val (fill, ink) = when (c.tone) {
            Tone.LIME -> LIME_DIM to LIME
            Tone.AMBER -> AMBER_DIM to AMBER
            Tone.RED -> RED_DIM to RED
            Tone.NEUTRAL -> NEUTRAL_CHIP to NEUTRAL_INK
        }
        return text(c.text, 12f, ink, bold = true).apply {
            background = shape(fill, null, 10)
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }
    }

    fun chips(list: List<Chip>): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        list.forEachIndexed { i, c -> addView(chip(c).apply { layoutParams = wrap(start = if (i == 0) 0 else 6) }) }
    }

    /** A round choice mark: lime ring with a dot when chosen, a grey ring when not. */
    fun radio(selected: Boolean, size: Int = 22): View = FrameLayout(context).apply {
        background = shape(if (selected) "#00000000" else "#00000000", if (selected) LIME else RING, 0, strokeDp = 2, oval = true)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        if (selected) {
            addView(View(context).apply { background = shape(LIME, null, 0, oval = true) },
                FrameLayout.LayoutParams(dp(size - 10), dp(size - 10), Gravity.CENTER))
        }
    }

    /** One choice in a picker, as a card: the chosen one has a lime outline. */
    fun option(
        title: String,
        body: String?,
        chips: List<Chip>,
        note: String?,
        selected: Boolean,
        small: Boolean = false,
        onClick: () -> Unit,
    ): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pressable(shape(if (selected) CARD else CARD, if (selected) LIME else CARD_LINE, 18, strokeDp = if (selected) 2 else 1))
            setPadding(dp(16), dp(if (small) 12 else 16), dp(16), dp(if (small) 12 else 18))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            layoutParams = wide(bottom = 12)
        }
        card.addView(radio(selected).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(if (small) 1 else 2) })
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) }
        }
        col.addView(text(title, if (small) 16f else 19f, TEXT, medium = true))
        if (body != null) col.addView(text(body, if (small) 12f else 14f, if (small) MUTED else TEXT).apply { layoutParams = wide(top = if (small) 2 else 6) })
        if (chips.isNotEmpty()) col.addView(this.chips(chips).apply { layoutParams = wide(top = 8) })
        if (note != null) col.addView(text(note, 13f, MUTED).apply { layoutParams = wide(top = 12) })
        card.addView(col)
        return card
    }

    /** A model in the main or backup picker: no card, a radio, the name, a cost chip and a line under it. */
    fun modelOption(name: String, chip: Chip?, note: String?, selected: Boolean, onClick: () -> Unit): View {
        val line = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pressable(ColorDrawable(Color.TRANSPARENT))
            setPadding(0, dp(10), 0, dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            layoutParams = wide()
        }
        line.addView(radio(selected).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(1) })
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) }
        }
        col.addView(text(name, 16f, TEXT, medium = true))
        if (chip != null) col.addView(this.chip(chip).apply { layoutParams = wrap(top = 5) })
        if (note != null) col.addView(text(note, 12f, MUTED).apply { layoutParams = wide(top = if (chip != null) 8 else 3) })
        line.addView(col)
        return line
    }

    /** A numbered step with a lime number in a circle. */
    fun step(number: Int, value: String): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = wide(bottom = 14)
        addView(text("$number", 13f, BG, bold = true).apply {
            gravity = Gravity.CENTER
            background = shape(LIME, null, 0, oval = true)
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
        })
        addView(text(value, 15f, TEXT).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) }
        })
    }

    fun button(label: String, style: ButtonStyle, onClick: () -> Unit): TextView =
        text(label, if (style == ButtonStyle.TEXT) 15f else 15f, when (style) {
            ButtonStyle.FILLED -> BG
            ButtonStyle.TONAL -> TEXT
            ButtonStyle.TEXT -> LIME
        }, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(if (style == ButtonStyle.TEXT) 12 else 20), dp(10), dp(if (style == ButtonStyle.TEXT) 12 else 20), dp(10))
            background = pressable(
                when (style) {
                    ButtonStyle.FILLED -> shape(LIME, null, 24)
                    ButtonStyle.TONAL -> shape(BUTTON, null, 24)
                    ButtonStyle.TEXT -> shape("#00000000", null, 24)
                }
            )
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    /** A wide button that fills the dialog's width. */
    fun wideButton(label: String, style: ButtonStyle, top: Int = 0, onClick: () -> Unit): TextView =
        button(label, style, onClick).apply { layoutParams = wide(top = top) }

    /** A tinted note: amber for a warning, green for good news. */
    fun note(body: String, tone: Tone, title: String? = null): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val (fill, line, ink) = when (tone) {
            Tone.AMBER -> Triple(AMBER_NOTE, AMBER_LINE, AMBER_INK)
            else -> Triple(GREEN_NOTE, GREEN_LINE, TEXT)
        }
        background = shape(fill, line, 16)
        setPadding(dp(18), dp(16), dp(18), dp(16))
        layoutParams = wide(top = 4, bottom = 8)
        if (title != null) addView(text(title, 17f, TEXT, medium = true).apply { layoutParams = wide(bottom = 6) })
        addView(text(body, 14f, ink))
    }

    /** A key box with a Paste button beside it. */
    fun keyField(hint: String): Pair<View, EditText> {
        val field = EditText(context).apply {
            this.hint = hint
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            // A password box turns monospace; keep the app's own font, as in the mockup.
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            textSize = 15f
            setTextColor(color(TEXT))
            setHintTextColor(color(FAINT))
            background = shape(FIELD, CARD_LINE, 14)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
        }
        val paste = button("Paste", ButtonStyle.TONAL) {
            val clip = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
            val pasted = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
            if (pasted.isNotBlank()) field.setText(pasted.trim())
        }.apply {
            background = pressable(shape(BUTTON, null, 14))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(52)).apply { marginStart = dp(10) }
        }
        val holder = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = wide(top = 12, bottom = 12)
            addView(field)
            addView(paste)
        }
        return holder to field
    }

    /** The buttons at the foot of a dialog, to the right. */
    fun buttons(vararg views: View): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        layoutParams = wide(top = 14)
        views.forEachIndexed { i, v -> addView(v, wrap(start = if (i == 0) 0 else 8)) }
    }

    /**
     * A dialog's box: title, optional line under it, the body (scrolls when tall) and the buttons.
     * [icon] is a small round mark before the title, for warnings.
     */
    fun box(title: String, subtitle: String?, body: List<View>, footer: View?, icon: View? = null): LinearLayout {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(DIALOG, null, 28)
            setPadding(dp(24), dp(24), dp(24), dp(18))
        }
        val head = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (icon != null) head.addView(icon)
        head.addView(text(title, 23f, TEXT, medium = true).apply { layoutParams = wrap(start = if (icon != null) 14 else 0) })
        box.addView(head)
        if (subtitle != null) box.addView(text(subtitle, 14f, SECONDARY).apply { layoutParams = wide(top = 6) })
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(18), 0, 0)
            body.forEach { addView(it) }
        }
        box.addView(ScrollView(context).apply {
            isFillViewport = false
            addView(content)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (footer != null) box.addView(footer)
        return box
    }

    /** The red "!" mark for a warning dialog's title. */
    fun warningMark(): View = text("!", 16f, RED, bold = true).apply {
        gravity = Gravity.CENTER
        background = shape(RED_DIM, null, 0, oval = true)
        layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
    }

    /** Shows [box] as a dialog over the screen, 16 dp from each side. */
    fun show(box: View): Dialog = Dialog(context).apply {
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val frame = FrameLayout(context).apply {
            setPadding(dp(16), dp(24), dp(16), dp(24))
            addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        setContentView(frame)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.6f)
        }
        show()
    }

    companion object {
        const val BG = "#0A0303"
        const val ROW = "#1A0808"
        const val DIALOG = "#20223F"
        const val CARD = "#1C1E38"
        const val CARD_LINE = "#2E3156"
        const val FIELD = "#141629"
        const val BUTTON = "#2C2F57"
        const val RING = "#8A8DAA"
        const val TEXT = "#F2F3FA"
        const val SECONDARY = "#A3A7C2"
        const val MUTED = "#8A8DAA"
        const val FAINT = "#6E7191"
        const val LIME = "#FF2A2A"
        const val LIME_DIM = "#3A0505"
        const val AMBER = "#FFD54F"
        const val AMBER_DIM = "#3A3112"
        const val AMBER_NOTE = "#2E2914"
        const val AMBER_LINE = "#4A3D12"
        const val AMBER_INK = "#F2E7BF"
        const val RED = "#FF8A8A"
        const val RED_DIM = "#3A1A22"
        const val NEUTRAL_CHIP = "#2F3258"
        const val NEUTRAL_INK = "#C9CBE0"
        const val GREEN_NOTE = "#132A1E"
        const val GREEN_LINE = "#2E6B3E"
    }
}
