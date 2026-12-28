package com.kasthuri.jarvis.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.kasthuri.jarvis.R
import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.Phase
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/**
 * The small form of the status bar, for the Pill and Island styles in Settings. It shows only while
 * nothing needs an answer: [StatusOverlay] swaps in the full bar for a countdown, a question or a
 * "your turn" card, and when the user taps this to open it.
 *
 * - Pill: status circle, mute and stop; drag it anywhere, tap the circle to open the full bar.
 * - Island: a black pill drawn around the selfie camera; tap it to open the full bar.
 */
internal class CompactBar(
    private val context: Context,
    private val style: BarStyle,
    private val onOpen: () -> Unit,
    private val onMute: (() -> Unit)?,
    private val onStop: () -> Unit,
) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private var root: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var shown = false

    // Pill parts.
    private var dot: ImageView? = null
    private var mute: ImageView? = null

    // Island parts.
    private var islandDot: ImageView? = null
    private var gapView: View? = null
    private var right: FrameLayout? = null
    private var wave: Wave? = null
    private var words: TextView? = null
    private var leftSide: FrameLayout? = null

    private var status: AgentStatus = AgentStatus.listening
    private var muted = false
    private var phoneIsland = false
    private var keepOn = false
    /** TalkBack is on: the circle and the island also say what Jarvis is doing. */
    private var screenReader = false

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
    private fun color(hex: String) = Color.parseColor(hex)
    private fun oval(fill: String) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color(fill))
    }
    private fun rounded(fill: String, stroke: String?, radiusPx: Float) = GradientDrawable().apply {
        cornerRadius = radiusPx
        setColor(color(fill))
        if (stroke != null) setStroke(dp(1), color(stroke))
    }

    /** Shows or hides the small bar; built the first time it shows. */
    fun setShown(on: Boolean) {
        if (on == shown && (root != null || !on)) return
        shown = on
        if (on) {
            if (root == null) build()
            root?.visibility = View.VISIBLE
            render()
        } else {
            root?.visibility = View.GONE
            wave?.running = false
        }
    }

    fun update(status: AgentStatus, muted: Boolean) {
        this.status = status
        this.muted = muted
        if (shown) render()
    }

    /** Words were heard: the island's bars jump for a moment. */
    fun heard() {
        wave?.bump()
    }

    /** The phone's own island is showing a song or a call: move below it, or back up. */
    fun setPhoneIsland(on: Boolean) {
        if (phoneIsland == on) return
        phoneIsland = on
        if (style == BarStyle.ISLAND && root != null) render()
    }

    fun setScreenReader(on: Boolean) {
        if (screenReader == on) return
        screenReader = on
        if (shown) render()
    }

    /** What the circle or the island tells TalkBack. Without TalkBack it stays as it always was. */
    private fun description(fixed: String): String {
        if (!screenReader) return fixed
        val what = when {
            muted -> "muted"
            else -> status.progress?.current?.takeIf { it.isNotBlank() } ?: status.label
        }
        return "Jarvis, $what. Open the full bar"
    }

    fun keepScreenOn(enabled: Boolean) {
        keepOn = enabled
        root?.keepScreenOn = enabled && shown
    }

    fun stepAside(away: Boolean) = StepAside.set(wm, root, away)

    fun hide() {
        wave?.running = false
        root?.let {
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        root = null
        params = null
        shown = false
    }

    // ---- building ----

    private fun build() {
        if (style == BarStyle.ISLAND) buildIsland() else buildPill()
    }

    private fun overlayParams(flags: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or flags,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private fun buildPill() {
        val circle = ImageView(context).apply {
            setPadding(dp(7), dp(7), dp(7), dp(7))
            contentDescription = PILL_DESCRIPTION
        }
        val micButton = ImageView(context).apply {
            setPadding(dp(7), dp(7), dp(7), dp(7))
            contentDescription = "Mute"
            visibility = if (onMute == null) View.GONE else View.VISIBLE
        }
        val stop = FrameLayout(context).apply {
            background = oval(STOP_BG)
            contentDescription = "Stop"
            addView(View(context).apply { background = rounded(ERROR, null, dp(2).toFloat()) }, FrameLayout.LayoutParams(dp(10), dp(10), Gravity.CENTER))
        }
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(SURFACE, LINE, dp(22).toFloat())
            setPadding(dp(6), dp(6), dp(6), dp(6))
            addView(circle, LinearLayout.LayoutParams(dp(32), dp(32)))
            addView(micButton, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(6) })
            addView(stop, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(6) })
        }
        dot = circle
        mute = micButton
        val p = overlayParams(0)
        val metrics = context.resources.displayMetrics
        bar.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val where = pillAt
        p.x = where?.first ?: (metrics.widthPixels - bar.measuredWidth - dp(12))
        p.y = where?.second ?: dp(34)
        clamp(p, bar.measuredWidth, bar.measuredHeight)
        params = p
        draggable(bar, p) {}
        draggable(circle, p) { onOpen() }
        draggable(micButton, p) { onMute?.invoke() }
        draggable(stop, p) { onStop() }
        // TalkBack's double-tap is a click, not a touch: the same actions, for screen readers only.
        // A finger's tap never reaches these, because the touch handler above takes it.
        circle.setOnClickListener { onOpen() }
        micButton.setOnClickListener { onMute?.invoke() }
        stop.setOnClickListener { onStop() }
        ScreenReader.button(circle)
        ScreenReader.button(micButton)
        ScreenReader.button(stop)
        wm.addView(bar, p)
        root = bar
    }

    private fun buildIsland() {
        val circle = ImageView(context).apply { setPadding(dp(5), dp(5), dp(5), dp(5)) }
        val left = FrameLayout(context).apply {
            addView(circle, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = dp(6) })
        }
        val gap = View(context)
        val waveView = Wave(context)
        val text = TextView(context).apply {
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(color(TEXT))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
        }
        val side = FrameLayout(context).apply {
            addView(waveView, FrameLayout.LayoutParams(dp(30), dp(18), Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = dp(10) })
            addView(text, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = dp(12) })
        }
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = ISLAND_DESCRIPTION
            addView(left)
            addView(gap)
            addView(side)
            setOnClickListener { onOpen() }
        }
        ScreenReader.button(pill)
        // One stop for TalkBack: the island's description says it all.
        ScreenReader.skip(left)
        ScreenReader.skip(side)
        islandDot = circle
        leftSide = left
        gapView = gap
        right = side
        wave = waveView
        words = text
        // Over the status bar and the camera cutout, so the island can sit around the camera.
        val p = overlayParams(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        params = p
        wm.addView(pill, p)
        root = pill
    }

    // ---- showing the status ----

    private fun render() {
        val view = root ?: return
        view.keepScreenOn = keepOn && shown
        if (style == BarStyle.ISLAND) renderIsland(view) else renderPill()
    }

    private fun renderPill() {
        val circle = dot ?: return
        styleCircle(circle)
        val said = description(PILL_DESCRIPTION)
        if (circle.contentDescription != said) circle.contentDescription = said
        val m = mute ?: return
        m.setImageResource(if (muted) R.drawable.ic_mic_off else R.drawable.ic_mic)
        m.setColorFilter(color(if (muted) BG else SECONDARY), PorterDuff.Mode.SRC_IN)
        m.background = oval(if (muted) TEXT else LINE)
        m.contentDescription = if (muted) "Unmute" else "Mute"
    }

    /** Lime with the voice mark normally; grey with a crossed mic while muted; red on a problem. */
    private fun styleCircle(circle: ImageView) {
        when {
            muted -> {
                circle.setImageResource(R.drawable.ic_mic_off)
                circle.setColorFilter(color(SECONDARY), PorterDuff.Mode.SRC_IN)
                circle.background = oval(MUTED_FILL)
            }
            status.phase == Phase.ERROR -> {
                circle.setImageResource(R.drawable.ic_voice)
                circle.clearColorFilter()
                circle.background = oval(ERROR)
            }
            else -> {
                circle.setImageResource(R.drawable.ic_voice)
                circle.clearColorFilter()
                circle.background = oval(LIME)
            }
        }
    }

    private fun renderIsland(view: View) {
        val circle = islandDot ?: return
        val text = words ?: return
        val bars = wave ?: return
        styleCircle(circle)
        val said = description(ISLAND_DESCRIPTION)
        if (view.contentDescription != said) view.contentDescription = said
        val listening = !muted && status.phase in setOf(Phase.LISTENING, Phase.IDLE) && status.progress == null
        val line = when {
            muted -> "Muted"
            listening -> ""
            else -> status.progress?.current?.takeIf { it.isNotBlank() } ?: status.label
        }
        text.text = line
        text.setTextColor(color(if (muted) SECONDARY else if (status.phase == Phase.ERROR) ERROR else TEXT))
        text.visibility = if (line.isEmpty()) View.GONE else View.VISIBLE
        bars.visibility = if (listening) View.VISIBLE else View.GONE
        bars.running = listening && shown

        val spot = spot()
        val height = spot.height
        // Each side as wide as the wider of the two, so the gap stays centred on the camera.
        val textWidth = if (line.isEmpty()) 0 else (text.paint.measureText(line) + dp(24)).toInt().coerceAtMost(dp(150))
        val sideWidth = max(dp(if (spot.gap > 0) 52 else 46), max(dp(30) + dp(16), textWidth))
        (leftSide?.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(0, 0)).let { lp ->
            lp.width = sideWidth
            lp.height = height
            leftSide?.layoutParams = lp
        }
        (right?.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(0, 0)).let { lp ->
            lp.width = sideWidth
            lp.height = height
            right?.layoutParams = lp
        }
        (gapView?.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(0, 0)).let { lp ->
            lp.width = if (spot.gap > 0) spot.gap else dp(8)
            lp.height = height
            gapView?.layoutParams = lp
        }
        view.background = rounded(ISLAND_BG, ISLAND_LINE, height / 2f)
        val width = 2 * sideWidth + (if (spot.gap > 0) spot.gap else dp(8))
        val p = params ?: return
        p.x = spot.centerX - width / 2
        p.y = spot.top
        try {
            wm.updateViewLayout(view, p)
        } catch (_: Exception) {
        }
    }

    private fun spot(): IslandSpot.Spot {
        val metrics = context.resources.displayMetrics
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        val cuts = display?.cutout?.boundingRects.orEmpty().map { IslandSpot.Cut(it.left, it.top, it.right, it.bottom) }
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBar = if (id > 0) context.resources.getDimensionPixelSize(id) else dp(24)
        val width = display?.let {
            val size = android.graphics.Point()
            @Suppress("DEPRECATION")
            it.getRealSize(size)
            size.x
        } ?: metrics.widthPixels
        return IslandSpot.place(width, statusBar, cuts, metrics.density, phoneIsland)
    }

    // ---- dragging the pill ----

    private fun clamp(p: WindowManager.LayoutParams, w: Int, h: Int) {
        val metrics = context.resources.displayMetrics
        p.x = p.x.coerceIn(0, max(0, metrics.widthPixels - w))
        p.y = p.y.coerceIn(0, max(0, metrics.heightPixels - h))
    }

    /** A drag anywhere on the pill moves it; a tap without moving runs [onTap]. */
    private fun draggable(view: View, p: WindowManager.LayoutParams, onTap: () -> Unit) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        view.setOnTouchListener { v, e ->
            val bar = root ?: return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = p.x
                    startY = p.y
                    dragging = false
                    v.isPressed = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        v.isPressed = false
                    }
                    if (dragging) {
                        p.x = startX + dx.toInt()
                        p.y = startY + dy.toInt()
                        clamp(p, bar.width, bar.height)
                        try {
                            wm.updateViewLayout(bar, p)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    if (dragging) pillAt = p.x to p.y else onTap()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    true
                }
                else -> false
            }
        }
    }

    /** Moving bars on the island while Jarvis listens; they jump when words are heard. */
    private class Wave(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(LIME)
            strokeCap = Paint.Cap.ROUND
        }
        private var phase = 0f
        private var level = 0.25f
        private var lastBump = 0L
        private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1200
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                val since = SystemClock.elapsedRealtime() - lastBump
                level = if (since < 900) 1f - since / 1800f else 0.25f
                invalidate()
            }
        }

        var running = false
            set(value) {
                if (field == value) return
                field = value
                if (value) animator.start() else animator.cancel()
            }

        fun bump() {
            lastBump = SystemClock.elapsedRealtime()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            animator.cancel()
        }

        override fun onDraw(canvas: Canvas) {
            val bars = 6
            val step = width / bars.toFloat()
            paint.strokeWidth = step * 0.5f
            val mid = height / 2f
            for (i in 0 until bars) {
                val wobble = 0.35f + 0.65f * abs(sin((phase * 2 * Math.PI + i * 0.9).toFloat()))
                val h = max(paint.strokeWidth, height * level * wobble)
                val x = step * i + step / 2
                canvas.drawLine(x, mid - h / 2, x, mid + h / 2, paint)
            }
        }
    }

    private companion object {
        /** Where the user last dragged the pill, kept while the app runs. */
        var pillAt: Pair<Int, Int>? = null

        const val PILL_DESCRIPTION = "Open the full bar"
        const val ISLAND_DESCRIPTION = "Jarvis. Tap to open the full bar"

        const val BG = "#04101F"
        const val SURFACE = "#F20A2547"
        const val LINE = "#17457A"
        const val TEXT = "#EAF4FF"
        const val SECONDARY = "#A9C6E8"
        const val LIME = "#2E9BFF"
        const val ERROR = "#7DD3FC"
        const val STOP_BG = "#102A4A"
        const val MUTED_FILL = "#33375E"
        const val ISLAND_BG = "#FF000000"
        const val ISLAND_LINE = "#24252E"
    }
}
