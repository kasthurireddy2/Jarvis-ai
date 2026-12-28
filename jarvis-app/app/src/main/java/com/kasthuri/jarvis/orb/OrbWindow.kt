package com.kasthuri.jarvis.orb

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import com.kasthuri.jarvis.R
import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.Phase
import com.kasthuri.jarvis.data.AppSettings
import kotlin.math.roundToInt
import kotlin.math.sin

/** Jarvis orb: a draggable animated deep blue arc orb shown while a session runs. */
internal class OrbWindow(private val context: Context, private val onBroken: (String) -> Unit) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val settings = AppSettings(context)
    private val density = context.resources.displayMetrics.density
    private var view: OrbView? = null
    private val params = WindowManager.LayoutParams(
        (96 * density).roundToInt(), (96 * density).roundToInt(),
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.LEFT; title = "Jarvis orb" }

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
    fun stepAside(away: Boolean) { view?.visibility = if (away) View.INVISIBLE else View.VISIBLE }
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
    private val density = context.resources.displayMetrics.density
    private val orbBitmap = runCatching {
        BitmapFactory.decodeResource(context.resources, R.drawable.logo)
    }.getOrNull()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(64, 46, 155, 255) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
        strokeWidth = 3f * density; color = Color.rgb(56, 189, 248)
    }
    private val ringSoft = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
        strokeWidth = 2f * density; color = Color.argb(170, 46, 155, 255)
    }
    private val core = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(11, 61, 145) }
    private val coreLight = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(125, 211, 252) }
    private var phase = Phase.LISTENING
    private var confirming = false
    private var tick = 0f
    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 6000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { tick = it.animatedValue as Float; invalidate() }
    }

    fun setStatus(status: AgentStatus) {
        phase = status.phase
        confirming = status.countdown != null
        animator.duration = when {
            confirming -> 1800
            phase == Phase.ACTING || phase == Phase.THINKING -> 3000
            else -> 6000
        }
        invalidate()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (!animator.isStarted) animator.start() }
    override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f; val cy = height / 2f
        val base = minOf(width, height) * 0.36f
        val pulse = 1f + 0.06f * sin(Math.toRadians((tick * 2).toDouble())).toFloat()
        val r = base * pulse
        canvas.drawCircle(cx, cy, r * 1.32f, glow)
        // User orb image, clipped to a circle so no square edges show.
        val bmp = orbBitmap
        if (bmp != null) {
            val clip = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clip)
            canvas.drawBitmap(bmp, null, RectF(cx - r, cy - r, cx + r, cy + r), bitmapPaint)
            canvas.restore()
        } else {
            canvas.drawCircle(cx, cy, r, core)
            canvas.drawCircle(cx, cy, r * 0.42f, coreLight)
        }
        // Rotating arc rings, original arc orb style, deep blue only.
        ring.color = if (confirming) Color.rgb(125, 211, 252) else Color.rgb(56, 189, 248)
        val outer = RectF(cx - r * 1.18f, cy - r * 1.18f, cx + r * 1.18f, cy + r * 1.18f)
        canvas.drawArc(outer, tick, 100f, false, ring)
        canvas.drawArc(outer, tick + 180f, 100f, false, ring)
        val inner = RectF(cx - r * 1.05f, cy - r * 1.05f, cx + r * 1.05f, cy + r * 1.05f)
        canvas.drawArc(inner, -tick * 1.4f, 70f, false, ringSoft)
        canvas.drawArc(inner, -tick * 1.4f + 180f, 70f, false, ringSoft)
    }
}
