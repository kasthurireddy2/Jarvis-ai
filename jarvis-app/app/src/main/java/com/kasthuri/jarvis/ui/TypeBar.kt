package com.kasthuri.jarvis.ui

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A small bar at the bottom of the screen for typing a command over any app. It takes the
 * keyboard only while it is open, and it closes before the command runs, so Jarvis never
 * works on its own bar.
 */
class TypeBar(private val context: Context, private val onSubmit: (String) -> Unit) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private var root: View? = null
    private var field: EditText? = null

    val showing: Boolean get() = root != null

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    private fun shape(fill: String, stroke: String?, radius: Int, oval: Boolean = false) = GradientDrawable().apply {
        shape = if (oval) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
        if (!oval) cornerRadius = dp(radius).toFloat()
        setColor(Color.parseColor(fill))
        if (stroke != null) setStroke(dp(1), Color.parseColor(stroke))
    }

    fun toggle() = if (showing) hide() else show()

    fun show() {
        if (root != null) return
        val input = EditText(context).apply {
            hint = "Type a command\u2026"
            setHintTextColor(Color.parseColor("#6E7191"))
            setTextColor(Color.parseColor("#F2F3FA"))
            textSize = 15f
            background = shape("#0A0303", "#FF2A2A", 22)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            maxLines = 1
            setOnEditorActionListener { _, action, event ->
                val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (action == EditorInfo.IME_ACTION_SEND || enter) {
                    submit()
                    true
                } else {
                    false
                }
            }
        }
        val send = TextView(context).apply {
            text = "\u2191"
            gravity = Gravity.CENTER
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#0A0303"))
            background = shape("#FF2A2A", null, 0, oval = true)
            contentDescription = "Send command"
            setOnClickListener { submit() }
        }
        val close = TextView(context).apply {
            text = "\u00D7"
            gravity = Gravity.CENTER
            textSize = 20f
            setTextColor(Color.parseColor("#A3A7C2"))
            contentDescription = "Close"
            setOnClickListener { hide() }
        }
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = shape("#F214162B", "#4A1414", 0)
            setPadding(dp(8), dp(10), dp(12), dp(10))
            addView(close, LinearLayout.LayoutParams(dp(36), dp(44)))
            addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
            addView(send, LinearLayout.LayoutParams(dp(44), dp(44)))
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Focusable, so the keyboard can type into it; touches outside still reach the app.
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        wm.addView(bar, params)
        root = bar
        field = input
        input.requestFocus()
        input.post {
            context.getSystemService(InputMethodManager::class.java)?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun submit() {
        val text = field?.text?.toString()?.trim().orEmpty()
        hide()
        if (text.isNotEmpty()) onSubmit(text)
    }

    /** Out of the way while Jarvis touches the screen, so the app under it takes the touch. */
    fun stepAside(away: Boolean) = StepAside.set(wm, root, away)

    fun hide() {
        val view = root ?: return
        field?.let { context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0) }
        wm.removeView(view)
        root = null
        field = null
    }
}
