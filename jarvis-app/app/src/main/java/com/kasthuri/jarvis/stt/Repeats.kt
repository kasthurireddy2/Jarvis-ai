package com.kasthuri.jarvis.stt

/**
 * The on-device model sometimes says one phrase over and over when it hears part of a sentence:
 * "Open camera. Open camera. Open camera." This keeps one copy of any phrase of two or more words
 * that repeats straight after itself, and of a single word that repeats four or more times. A word
 * said twice or three times ("no no", "very very") is left alone, because people do say that.
 */
object Repeats {
    private const val LONGEST = 8
    private const val SINGLE_LOOP = 4

    fun collapse(text: String): String {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size < 2) return text.trim()
        val out = words.toMutableList()
        var changed = true
        while (changed) {
            changed = false
            val keys = out.map(::key)
            loop@ for (n in minOf(LONGEST, keys.size / 2) downTo 1) {
                var i = 0
                while (i + 2 * n <= keys.size) {
                    val gram = keys.subList(i, i + n)
                    // A run of one word is judged as single words, so "no no no no" isn't read as "no no" twice.
                    val oneWord = n >= 2 && gram.all { it == gram[0] }
                    if (!oneWord && same(keys, i, i + n, n) && gram.any { it.isNotEmpty() }) {
                        var copies = 2
                        while (i + (copies + 1) * n <= keys.size && same(keys, i, i + copies * n, n)) copies++
                        if (n >= 2 || copies >= SINGLE_LOOP) {
                            // Keep the last copy: it carries the sentence's own ending punctuation.
                            repeat((copies - 1) * n) { out.removeAt(i) }
                            changed = true
                            break@loop
                        }
                    }
                    i++
                }
            }
        }
        return out.joinToString(" ")
    }

    private fun same(keys: List<String>, a: Int, b: Int, n: Int): Boolean {
        for (k in 0 until n) if (keys[a + k] != keys[b + k]) return false
        return true
    }

    private fun key(word: String) = word.lowercase().filter { it.isLetterOrDigit() }
}
