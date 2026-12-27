package com.kasthuri.jarvis.stt.core

import com.kasthuri.jarvis.agent.Telugu
import com.kasthuri.jarvis.agent.Words

/**
 * Word error rate: how many words were wrong, missing or extra, out of the words said. Scored
 * two ways: by the words exactly (in the same script), and by sound, so "youtube" typed in
 * English letters matches "యూట్యూబ్" written by the Telugu model.
 */
object Score {

    class Result(val exact: Double, val bySound: Double)

    fun wer(expected: String, heard: String): Result {
        // Lower case first, so "YouTube" stays one word.
        val want = Words.of(expected.lowercase())
        val got = Words.of(heard.lowercase())
        return Result(rate(want, got), rate(want.map(::sound), got.map(::sound)))
    }

    /** A word by its consonants, the same in Telugu and Latin letters (see [Telugu.skeleton]). */
    fun sound(word: String): String = Telugu.skeleton(word).ifEmpty { Telugu.loose(word) }

    private fun rate(want: List<String>, got: List<String>): Double {
        if (want.isEmpty()) return if (got.isEmpty()) 0.0 else 1.0
        return distance(want, got).toDouble() / want.size
    }

    private fun distance(a: List<String>, b: List<String>): Int {
        var prev = IntArray(b.size + 1) { it }
        for (i in 1..a.size) {
            val cur = IntArray(b.size + 1)
            cur[0] = i
            for (j in 1..b.size) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.size]
    }
}
