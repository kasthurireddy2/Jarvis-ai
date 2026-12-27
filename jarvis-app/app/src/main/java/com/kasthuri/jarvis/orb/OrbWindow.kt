package com.kasthuri.jarvis.orb

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.data.AppSettings
import kotlin.math.roundToInt

/** Jarvis Ultron orb: a small draggable red status orb shown while a session runs. */
internal class OrbWindow(private val context: Context, private val onBroken: (String) -> Unit) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val settings = AppSettings(context)
    private val density = context.resources.displayMetrics.density
    private var view: OrbView? = null
    private var aside = false
    private val params = WindowManager.LayoutParams(
        (84 * density).roundToInt(), (84 * density).roundToInt(),
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.LEFT; title = "Jarvis Ultron orb" }

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (view != null) return
        val metrics = wm.currentWindowMetrics.bounds
        params.x = ((metrics.width() - params.width) * settings.toyX).roundToInt()
        params.y = ((metrics.height() - params.height) * settings.toyY).roundToInt()
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        val orb = OrbView(context)
        orb.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        orb.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (e.rawX - downX).roundToInt()
                    params.y = startY + (e.rawY - downY).roundToInt()
                    runCatching { wm.updateViewLayout(v, params) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val b = wm.currentWindowMetrics.bounds
                    settings.toyX = if (b.width() > params.width) params.x.toFloat() / (b.width() - params.width) else 0.86f
                    settings.toyY = if (b.height() > params.height) params.y.toFloat() / (b.height() - params.height) else 0.72f
                    true
                }
                else -> false
            }
        }
        try { wm.addView(orb, params); view = orb } catch (e: Exception) { onBroken(e.message ?: "orb failed") }
    }
    fun hide() { view?.let { runCatching { wm.removeViewImmediate(it) } }; view = null }
    fun status(status: AgentStatus) { view?.setStatus(status) }
    fun stepAside(away: Boolean) { aside = away; view?.visibility = if (away) View.INVISIBLE else View.VISIBLE }
    fun caught(x: Float, y: Float): Boolean = false
    fun unseen(on: Boolean, gone: () -> Unit): Boolean {
        val v = view ?: return false
        v.alpha = if (on) 0f else 1f
        if (on) v.postDelayed(gone, 48)
        return true
    }
    fun refit() { /* position is share based; next show uses the new screen size */ }
}

private class OrbView(context: Context) : View(context) {
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f; color = Color.rgb(255, 42, 42) }
    private val core = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(180, 0, 0) }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 255, 42, 42) }
    private var confirming = false
    fun setStatus(status: AgentStatus) { confirming = status.countdown != null; invalidate() }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f; val cy = height / 2f; val r = minOf(width, height) * 0.34f
        canvas.drawCircle(cx, cy, r * 1.35f, glow)
        canvas.drawCircle(cx, cy, r, core)
        ring.color = if (confirming) Color.rgb(255, 180, 0) else Color.rgb(255, 42, 42)
        canvas.drawCircle(cx, cy, r * 1.08f, ring)
        canvas.drawArc(cx - r * 1.25f, cy - r * 1.25f, cx + r * 1.25f, cy + r * 1.25f, -35f, 110f, false, ring)
        canvas.drawArc(cx - r * 1.25f, cy - r * 1.25f, cx + r * 1.25f, cy + r * 1.25f, 145f, 110f, false, ring)
    }
}
