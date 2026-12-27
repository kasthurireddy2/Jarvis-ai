package com.kasthuri.jarvis.ui

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import androidx.core.content.ContextCompat
import com.kasthuri.jarvis.R

/**
 * Help text with bold headings, numbered steps and space between sections, for a dialog's
 * message. Uses the app's own colours: headings in the main text colour, steps numbered in lime.
 */
class RichHelp(private val context: Context) {
    private val out = SpannableStringBuilder()
    private val primary = ContextCompat.getColor(context, R.color.text_primary)
    private val secondary = ContextCompat.getColor(context, R.color.text_secondary)
    private val lime = ContextCompat.getColor(context, R.color.lime)
    private val stepIndent = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 22f, context.resources.displayMetrics).toInt()

    fun heading(text: String): RichHelp {
        if (out.isNotEmpty()) gap(0.9f)
        span(text, StyleSpan(Typeface.BOLD), ForegroundColorSpan(primary))
        out.append("\n")
        gap(0.35f)
        return this
    }

    fun para(text: String): RichHelp {
        span(text, ForegroundColorSpan(secondary))
        out.append("\n")
        return this
    }

    fun steps(items: List<String>): RichHelp {
        items.forEachIndexed { i, item ->
            if (i > 0) gap(0.4f)
            val start = out.length
            span("${i + 1}", StyleSpan(Typeface.BOLD), ForegroundColorSpan(lime))
            out.append("\t")
            span(item, ForegroundColorSpan(secondary))
            out.append("\n")
            // Wrapped lines line up under the step's words, not under its number.
            out.setSpan(LeadingMarginSpan.Standard(0, stepIndent), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.setSpan(android.text.style.TabStopSpan.Standard(stepIndent), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return this
    }

    /** A little space before the next line. */
    fun space(): RichHelp {
        gap(0.6f)
        return this
    }

    fun build(): CharSequence = out.trimEnd('\n')

    /** An empty line [scale] times the normal height. */
    private fun gap(scale: Float) {
        val start = out.length
        out.append("\n")
        out.setSpan(RelativeSizeSpan(scale), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun span(text: String, vararg spans: Any) {
        val start = out.length
        out.append(text)
        spans.forEach { out.setSpan(it, start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }
}
