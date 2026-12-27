package com.kasthuri.jarvis.agent

/** Keeps what Jarvis says short and plain: no dashes, no leading "Done", one short line. */
object Replies {
    const val MAX_CHARS = 160

    private val dash = Regex("\\s*[\u2014\u2013]\\s*|\\s+-\\s+")
    private val leadingDone = Regex("^(done|all done|ok|okay)\\s*[.,!:]\\s*", RegexOption.IGNORE_CASE)

    fun clean(text: String): String {
        var t = text.trim().replace(dash, ". ")
        t = t.replace(Regex("\\.\\s*\\.+"), ".")
        t = capitalizeSentences(t)
        val stripped = t.replace(leadingDone, "")
        if (stripped.isNotBlank()) t = stripped.replaceFirstChar { it.uppercaseChar() }
        if (t.length > MAX_CHARS) {
            val cut = t.take(MAX_CHARS)
            val end = cut.lastIndexOf(' ').takeIf { it > MAX_CHARS / 2 } ?: MAX_CHARS
            t = cut.take(end).trimEnd(',', ';', ':', ' ') + "\u2026"
        }
        return t
    }

    private fun capitalizeSentences(t: String): String {
        val out = StringBuilder(t)
        var i = 0
        while (i < out.length - 2) {
            if (out[i] == '.' && out[i + 1] == ' ' && out[i + 2].isLowerCase()) out.setCharAt(i + 2, out[i + 2].uppercaseChar())
            i++
        }
        return out.toString()
    }
}
