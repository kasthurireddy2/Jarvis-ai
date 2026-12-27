package com.kasthuri.jarvis.ui

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.graphics.PorterDuff
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.kasthuri.jarvis.R
import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.Approval
import com.kasthuri.jarvis.agent.Phase
import com.kasthuri.jarvis.agent.Risk
import com.kasthuri.jarvis.agent.StepProgress

/**
 * The floating banner at the top of the screen while a session runs. It has four looks:
 * - a pill that says what Jarvis is doing, with a step bar when the goal has several steps;
 * - a card that asks before a step that sends, calls, pays or deletes, with No and Send;
 * - a card that hands a part of the task over ("Your turn"), with Stop and Carry on;
 * - the older amber countdown pill, for people who turned asking off.
 *
 * With the Pill or Island style from Settings, a small [CompactBar] stands in for the first look
 * while nothing needs an answer. The full bar comes back by itself for a countdown, a question or a
 * "your turn" card, and when the user taps the small bar to open it.
 */
class StatusOverlay(
    private val context: Context,
    private val onStop: () -> Unit,
    private val onCancel: () -> Unit,
    private val onApprove: () -> Unit = {},
    private val onResume: () -> Unit = {},
    private val onOpenSettings: () -> Unit = {},
    /** Opens the type bar. Null hides the keyboard button. */
    private val onKeyboard: (() -> Unit)? = null,
    /** The mute button. Null hides it. */
    private val onMute: (() -> Unit)? = null,
    private val style: BarStyle = BarStyle.FULL,
) {
    private enum class Look { PILL, COUNTDOWN, ASK, YOUR_TURN }

    private val wm = context.getSystemService(WindowManager::class.java)
    private var root: LinearLayout? = null
    private lateinit var row: LinearLayout
    private lateinit var icon: ImageView
    private lateinit var label: TextView
    private lateinit var detail: TextView
    private lateinit var heard: TextView
    private lateinit var keyboard: TextView
    private lateinit var mute: ImageView
    private lateinit var button: TextView
    private lateinit var steps: LinearLayout
    private lateinit var card: LinearLayout
    private lateinit var cardTitle: TextView
    private lateinit var cardWhere: TextView
    private lateinit var cardBody: TextView
    private lateinit var cardList: TextView
    /** Stands in for [card] when the question is whether a saved detail may go into an app. */
    private lateinit var fill: Kit.FillCard
    private val kit = Kit(context)
    private lateinit var no: TextView
    private lateinit var yes: TextView
    private lateinit var hint: TextView
    private var look = Look.PILL
    /** A short notice over the bar, like "Free brain is busy", shown until [noticeUntil]. */
    private var noticeTitle = ""
    private var noticeDetail = ""
    private var noticeUntil = 0L
    /** The "add a key" card stays up until then, or until a button on it is tapped. */
    private var settingsUntil = 0L
    private var last: AgentStatus = AgentStatus.listening
    private var muted = false
    private var compact: CompactBar? = null
    /** The user tapped the small bar to see the full one. */
    private var opened = false
    /** TalkBack is on: the small bar says what Jarvis is doing, not just "Open the full bar". */
    private var screenReader = false

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
    private fun color(hex: String) = Color.parseColor(hex)

    private fun shape(fill: String, stroke: String?, radius: Int, oval: Boolean = false) = GradientDrawable().apply {
        shape = if (oval) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
        if (!oval) cornerRadius = dp(radius).toFloat()
        setColor(color(fill))
        if (stroke != null) setStroke(dp(1), color(stroke))
    }

    fun show() {
        if (root != null) return
        icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_voice)
            background = shape(LIME, null, 0, oval = true)
            setPadding(dp(7), dp(7), dp(7), dp(7))
        }
        label = text(15f, TEXT, bold = true)
        detail = text(12f, MUTED, bold = false)
        heard = text(12f, SECONDARY, bold = false)
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // TalkBack reads the status and the step in one go.
            isScreenReaderFocusable = true
            addView(label)
            addView(detail)
            addView(heard)
        }
        mute = ImageView(context).apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Mute"
            visibility = if (onMute == null) View.GONE else View.VISIBLE
            setOnClickListener { onMute?.invoke() }
        }
        styleMute()
        ScreenReader.button(mute)
        keyboard = TextView(context).apply {
            text = "\u2328"
            gravity = Gravity.CENTER
            textSize = 16f
            setTextColor(color(SECONDARY))
            background = shape(LINE, null, 0, oval = true)
            contentDescription = "Type instead"
            visibility = if (onKeyboard == null) View.GONE else View.VISIBLE
            setOnClickListener { onKeyboard?.invoke() }
        }
        ScreenReader.button(keyboard)
        button = pillButton().apply {
            setOnClickListener { if (look == Look.COUNTDOWN) onCancel() else onStop() }
        }
        ScreenReader.button(button)
        row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(icon, LinearLayout.LayoutParams(dp(32), dp(32)))
            addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
                marginEnd = dp(8)
            })
            addView(mute, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(8) })
            addView(keyboard, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(8) })
            addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        steps = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
        }
        // The coloured step bar: TalkBack reads "Step 2 of 4" with the status instead.
        ScreenReader.skip(steps)
        card = buildCard()
        fill = kit.FillCard(onNo = { onCancel() }, onYes = { onApprove() })
        fill.view.visibility = View.GONE
        ScreenReader.button(fill.no)
        ScreenReader.button(fill.yes)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(row)
            addView(steps, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4)).apply {
                topMargin = dp(10)
                marginStart = dp(8)
                marginEnd = dp(8)
                bottomMargin = dp(2)
            })
            addView(card)
            addView(fill.view)
        }
        val params = WindowManager.LayoutParams(
            barWidth(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                // A tap outside the opened bar folds it back into the pill or island.
                (if (style == BarStyle.FULL) 0 else WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(34)
        }
        if (style != BarStyle.FULL) {
            box.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_OUTSIDE && opened) fold()
                false
            }
            icon.setOnClickListener { if (opened) fold() }
            icon.contentDescription = "Make the bar small"
            ScreenReader.button(icon)
            compact = CompactBar(context, style, onOpen = { open() }, onMute = onMute, onStop = onStop)
        } else {
            ScreenReader.skip(icon)
        }
        wm.addView(box, params)
        root = box
        update(AgentStatus.listening)
        updateHeard("")
    }

    private fun buildCard(): LinearLayout {
        cardTitle = text(17f, AMBER, bold = true)
        cardWhere = text(13f, "#E9E2C2", bold = true)
        cardBody = text(15f, TEXT, bold = false).apply { maxLines = 4 }
        cardList = text(13f, SECONDARY, bold = false).apply {
            maxLines = 8
            setLineSpacing(dp(4).toFloat(), 1f)
        }
        no = cardButton()
        yes = cardButton()
        no.setOnClickListener {
            when {
                look == Look.ASK -> onCancel()
                last.opensSettings -> {
                    settingsUntil = 0L
                    onStop()
                    update(AgentStatus.listening)
                }
                else -> onStop()
            }
        }
        yes.setOnClickListener {
            when {
                look == Look.ASK -> onApprove()
                last.opensSettings -> {
                    settingsUntil = 0L
                    update(AgentStatus.listening)
                    onOpenSettings()
                }
                else -> onResume()
            }
        }
        ScreenReader.button(no)
        ScreenReader.button(yes)
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(no, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) })
            addView(yes, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(6) })
        }
        hint = text(11f, "#B3A97F", bold = false).apply { gravity = Gravity.CENTER }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(8), dp(6), dp(8), dp(4))
            addView(cardTitle)
            addView(cardWhere, margins(top = 6))
            addView(cardBody, margins(top = 12))
            addView(cardList, margins(top = 10))
            addView(buttons, margins(top = 16))
            addView(hint, margins(top = 10))
        }
    }

    private fun margins(top: Int) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        .apply { topMargin = dp(top) }

    fun keepScreenOn(enabled: Boolean) {
        root?.keepScreenOn = enabled
        compact?.keepScreenOn(enabled)
    }

    /** Out of the way while Jarvis touches the screen, so the app under it takes the touch. */
    fun stepAside(away: Boolean) {
        StepAside.set(wm, root, away)
        compact?.stepAside(away)
    }

    fun hide() {
        keepScreenOn(false)
        compact?.hide()
        compact = null
        root?.let { wm.removeView(it) }
        root = null
    }

    /** The mute button was pressed: shows the crossed mic and "Muted" until it's pressed again. */
    fun setMuted(on: Boolean) {
        if (muted == on) return
        muted = on
        if (root == null) return
        styleMute()
        update(last)
    }

    /** TalkBack turned on or off. Only changes what the small bar tells TalkBack. */
    fun setScreenReader(on: Boolean) {
        screenReader = on
        compact?.setScreenReader(on)
    }

    /**
     * Puts TalkBack's focus on No while the card asks before a step, so the first thing a blind user
     * hears is No and a stray double-tap answers no. Only called while TalkBack is on.
     */
    fun focusNo(): Boolean {
        if (root == null || look != Look.ASK) return false
        val no = if (fill.view.visibility == View.VISIBLE) fill.no else no
        no.post { no.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
        return true
    }

    /** The phone's own island shows a song or a call: Jarvis's island moves below it. */
    fun setPhoneIsland(on: Boolean) {
        compact?.setPhoneIsland(on)
    }

    private fun open() {
        opened = true
        update(last)
    }

    private fun fold() {
        opened = false
        update(last)
    }

    private fun styleMute() {
        mute.setImageResource(if (muted) R.drawable.ic_mic_off else R.drawable.ic_mic)
        mute.setColorFilter(color(if (muted) BG else SECONDARY), PorterDuff.Mode.SRC_IN)
        mute.background = shape(if (muted) TEXT else LINE, null, 0, oval = true)
        mute.contentDescription = if (muted) "Unmute" else "Mute"
    }

    /** With the Pill or Island style: the full bar only when something needs it or the user opened it. */
    private fun place(box: LinearLayout) {
        val small = compact ?: return
        val full = look != Look.PILL || opened || noticeShowing()
        box.visibility = if (full) View.VISIBLE else View.GONE
        small.update(last, muted)
        small.setShown(!full)
    }

    /**
     * Shows [title] and [detail] on the bar for a few seconds, over whatever it shows, then goes back.
     * For the one time a brain switches: "Free brain is busy · Using your paid DeepSeek…".
     */
    fun notice(title: String, detail: String) {
        noticeTitle = title
        noticeDetail = detail
        noticeUntil = android.os.SystemClock.uptimeMillis() + NOTICE_MS
        update(last)
        root?.postDelayed({ update(last) }, NOTICE_MS + 50)
    }

    private fun noticeShowing() = android.os.SystemClock.uptimeMillis() < noticeUntil

    fun update(status: AgentStatus) {
        val now = android.os.SystemClock.uptimeMillis()
        if (status.opensSettings) {
            settingsUntil = now + SETTINGS_HOLD_MS
            root?.postDelayed({ if (last.opensSettings && android.os.SystemClock.uptimeMillis() >= settingsUntil) update(AgentStatus.listening) }, SETTINGS_HOLD_MS + 50)
        } else if (now < settingsUntil && last.opensSettings && status.phase == Phase.LISTENING && status.progress == null && status.approval == null) {
            // Back to listening right after the task ended: keep the "add a key" card up a while.
            return
        } else if (!status.opensSettings) {
            settingsUntil = 0L
        }
        last = status
        val box = root ?: return
        val approval = status.approval
        look = when {
            approval != null -> Look.ASK
            status.canResume || status.opensSettings -> Look.YOUR_TURN
            status.phase == Phase.CONFIRMING -> Look.COUNTDOWN
            else -> Look.PILL
        }
        frame(box, filling = approval?.risk == Risk.FILL)
        when (look) {
            Look.ASK -> if (approval != null) if (approval.risk == Risk.FILL) showFill(box, approval) else showAsk(box, approval)
            Look.YOUR_TURN -> showYourTurn(box, status)
            Look.COUNTDOWN -> showCountdown(box, status)
            Look.PILL -> showPill(box, status)
        }
        showSteps(if (look == Look.PILL) status.progress else null)
        heard.visibility = if (look != Look.PILL || heard.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        place(box)
    }

    private fun showPill(box: LinearLayout, status: AgentStatus) {
        if (noticeShowing()) {
            showNotice(box)
            return
        }
        val progress = status.progress
        box.background = shape(SURFACE, LINE, if (progress != null) 26 else 30)
        row.visibility = View.VISIBLE
        card.visibility = View.GONE
        icon.visibility = View.VISIBLE
        if (muted) {
            icon.setImageResource(R.drawable.ic_mic_off)
            icon.setColorFilter(color(SECONDARY), PorterDuff.Mode.SRC_IN)
            icon.background = shape(MUTED_FILL, null, 0, oval = true)
        } else {
            icon.setImageResource(R.drawable.ic_voice)
            icon.clearColorFilter()
            icon.background = shape(LIME, null, 0, oval = true)
        }
        // Waiting for words while muted: say so, and how to turn the mic back on.
        val mutedIdle = muted && progress == null && status.phase == Phase.LISTENING
        label.text = if (mutedIdle) "Muted" else progress?.label ?: status.label
        label.setTextColor(
            color(
                when (status.phase) {
                    Phase.ERROR -> ERROR
                    Phase.DONE -> LIME
                    else -> TEXT
                }
            )
        )
        detail.setTextColor(color(MUTED))
        detail.text = if (progress != null) {
            listOf(progress.current, status.label).filter { it.isNotEmpty() }.joinToString("  \u00B7  ")
        } else if (mutedIdle) {
            "Tap the mic to listen again"
        } else {
            status.detail
        }
        detail.visibility = if (detail.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        keyboard.visibility = if (onKeyboard == null) View.GONE else View.VISIBLE
        mute.visibility = if (onMute == null) View.GONE else View.VISIBLE
        button.text = "Stop"
        button.setTextColor(color(ERROR))
        button.background = shape(STOP_BG, null, 18)
    }

    /** A brain switch: amber switch mark, what happened, and which brain carries on. */
    private fun showNotice(box: LinearLayout) {
        box.background = shape(SURFACE, AMBER_LINE, 30)
        row.visibility = View.VISIBLE
        card.visibility = View.GONE
        icon.visibility = View.VISIBLE
        icon.setImageResource(R.drawable.ic_switch)
        icon.clearColorFilter()
        icon.background = shape("#33291A", null, 0, oval = true)
        label.text = noticeTitle
        label.setTextColor(color(TEXT))
        detail.text = noticeDetail
        detail.setTextColor(color(MUTED))
        detail.visibility = if (noticeDetail.isEmpty()) View.GONE else View.VISIBLE
        keyboard.visibility = View.GONE
        mute.visibility = View.GONE
        button.text = "Stop"
        button.setTextColor(color(ERROR))
        button.background = shape(STOP_BG, null, 18)
    }

    private fun showCountdown(box: LinearLayout, status: AgentStatus) {
        box.background = shape(AMBER_BG, AMBER_LINE, 22)
        row.visibility = View.VISIBLE
        card.visibility = View.GONE
        icon.visibility = View.GONE
        keyboard.visibility = View.GONE
        mute.visibility = View.GONE
        label.text = status.lines.goingAhead(status.detail, status.countdown ?: 3) + "…"
        label.setTextColor(color(AMBER))
        detail.setTextColor(color("#D9CFA6"))
        detail.text = status.detail
        detail.visibility = if (status.detail.isEmpty()) View.GONE else View.VISIBLE
        button.text = status.lines.cancelLabel
        button.setTextColor(color("#1E1A10"))
        button.background = shape(AMBER, null, 18)
    }

    private fun showAsk(box: LinearLayout, a: Approval) {
        box.background = shape(AMBER_BG, AMBER_LINE, 24)
        row.visibility = View.GONE
        card.visibility = View.VISIBLE
        cardTitle.setTextColor(color(AMBER))
        hint.visibility = View.VISIBLE
        cardTitle.text = a.title
        cardWhere.text = a.where?.let { if (a.lines.telugu) a.lines.toWhom(it) else "TO  $it" }.orEmpty()
        cardWhere.visibility = if (a.where == null) View.GONE else View.VISIBLE
        val body = a.body?.let { "\u201C$it\u201D" } ?: a.warning
        cardBody.text = body.orEmpty()
        cardBody.setTextColor(color(TEXT))
        cardBody.background = shape("#2A2414", null, 14)
        cardBody.setPadding(dp(14), dp(12), dp(14), dp(12))
        cardBody.visibility = if (body == null) View.GONE else View.VISIBLE
        cardList.visibility = View.GONE
        styleButton(no, a.lines.noLabel, fill = "#2E2715", ink = "#E9E2C2", stroke = AMBER_LINE)
        styleButton(yes, a.yesLabel, fill = AMBER, ink = "#1E1A10", stroke = null)
        hint.text = when {
            muted -> a.lines.tapYesOrNo(a.yesLabel)
            else -> a.lines.sayYesOrNo(a.yesLabel)
        }
    }

    /** "Fill in your phone number?", as in its approved picture. */
    private fun showFill(box: LinearLayout, a: Approval) {
        box.background = fill.background
        row.visibility = View.GONE
        card.visibility = View.GONE
        fill.show(
            a.title,
            a.where?.let { if (a.lines.telugu) a.lines.toWhom(it) else it },
            a.lines.noLabel, a.yesLabel, a.lines.fillHint(muted),
            before = if (a.lines.telugu) "" else "TO",
        )
    }

    /** The fill card has its own margins and place; everything else keeps the bar's. */
    private fun frame(box: LinearLayout, filling: Boolean) {
        if ((fill.view.visibility == View.VISIBLE) == filling) return
        fill.view.visibility = if (filling) View.VISIBLE else View.GONE
        if (filling) box.setPadding(0, 0, 0, 0) else box.setPadding(dp(12), dp(10), dp(12), dp(10))
        val params = box.layoutParams as? WindowManager.LayoutParams ?: return
        params.width = if (filling) kit.px(1000) else barWidth()
        params.y = if (filling) kit.px(94) else dp(34)
        wm.updateViewLayout(box, params)
    }

    private fun barWidth() = (context.resources.displayMetrics.widthPixels * 0.92).toInt()

    private fun showYourTurn(box: LinearLayout, status: AgentStatus) {
        box.background = shape(SURFACE, LINE, 24)
        row.visibility = View.GONE
        card.visibility = View.VISIBLE
        cardTitle.text = status.label
        cardWhere.visibility = View.GONE
        cardBody.text = status.detail
        cardBody.setTextColor(color(SECONDARY))
        cardBody.background = null
        cardBody.setPadding(0, 0, 0, 0)
        cardBody.visibility = if (status.detail.isEmpty()) View.GONE else View.VISIBLE
        cardList.text = status.checklist.joinToString("\n") { (step, done) -> (if (done) "\u2713  " else "\u25CB  ") + step }
        cardList.visibility = if (status.checklist.isEmpty()) View.GONE else View.VISIBLE
        if (status.opensSettings) {
            cardTitle.setTextColor(color(TEXT))
            styleButton(no, "Stop", fill = MUTED_FILL, ink = TEXT, stroke = null)
            styleButton(yes, "Open Settings", fill = LIME, ink = BG, stroke = null)
            hint.text = ""
            hint.visibility = View.GONE
            return
        }
        cardTitle.setTextColor(color(AMBER))
        hint.visibility = View.VISIBLE
        styleButton(no, status.lines.stopLabel, fill = STOP_BG, ink = ERROR, stroke = null)
        styleButton(yes, status.lines.carryOnLabel, fill = LIME, ink = BG, stroke = null)
        hint.text = if (muted) status.lines.carryOnHintMuted else status.lines.carryOnHint
    }

    private fun showSteps(progress: StepProgress?) {
        if (progress == null || progress.total < 2) {
            steps.visibility = View.GONE
            return
        }
        steps.visibility = View.VISIBLE
        steps.removeAllViews()
        for (i in 0 until progress.total) {
            val fill = when {
                i < progress.at -> LIME
                i == progress.at -> AMBER
                else -> LINE
            }
            steps.addView(
                View(context).apply { background = shape(fill, null, 2) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (i > 0) marginStart = dp(6)
                },
            )
        }
    }

    fun updateHeard(text: String) {
        if (root == null) return
        if (text.isNotEmpty()) compact?.heard()
        heard.text = if (text.isEmpty()) "" else "\u201C$text\u201D"
        heard.visibility = if (text.isEmpty() || look != Look.PILL) View.GONE else View.VISIBLE
    }

    private fun styleButton(view: TextView, text: String, fill: String, ink: String, stroke: String?) {
        view.text = text
        view.setTextColor(color(ink))
        view.background = shape(fill, stroke, 21)
    }

    private fun pillButton() = TextView(context).apply {
        gravity = Gravity.CENTER
        textSize = 13f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setPadding(dp(16), dp(8), dp(16), dp(8))
    }

    private fun cardButton() = TextView(context).apply {
        gravity = Gravity.CENTER
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private fun text(size: Float, hex: String, bold: Boolean) = TextView(context).apply {
        textSize = size
        setTextColor(color(hex))
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private companion object {
        const val BG = "#0A0303"
        const val NOTICE_MS = 6_000L
        const val SETTINGS_HOLD_MS = 20_000L
        const val SURFACE = "#F214162B"
        const val LINE = "#4A1414"
        const val TEXT = "#F2F3FA"
        const val SECONDARY = "#A3A7C2"
        const val MUTED = "#8A8DAA"
        const val LIME = "#FF2A2A"
        const val ERROR = "#FF8A8A"
        const val STOP_BG = "#2A1620"
        const val AMBER = "#FFD54F"
        const val AMBER_BG = "#F21E1A10"
        const val AMBER_LINE = "#4A3D12"
        const val MUTED_FILL = "#33375E"
    }
}
