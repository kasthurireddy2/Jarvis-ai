package com.kasthuri.jarvis.agent

/**
 * Telugu speech comes back in Telugu script, often with English words written in it
 * ("యూట్యూబ్ ఓపెన్ చెయ్యి" for "open YouTube"). To match app names and the instant commands,
 * this writes Telugu script in rough Latin letters and compares words by their consonants.
 */
object Telugu {

    private val vowels = mapOf(
        'అ' to "a", 'ఆ' to "aa", 'ఇ' to "i", 'ఈ' to "ii", 'ఉ' to "u", 'ఊ' to "uu", 'ఋ' to "ru",
        'ఎ' to "e", 'ఏ' to "ee", 'ఐ' to "ai", 'ఒ' to "o", 'ఓ' to "oo", 'ఔ' to "au",
    )
    private val signs = mapOf(
        'ా' to "aa", 'ి' to "i", 'ీ' to "ii", 'ు' to "u", 'ూ' to "uu", 'ృ' to "ru",
        'ె' to "e", 'ే' to "ee", 'ై' to "ai", 'ొ' to "o", 'ో' to "oo", 'ౌ' to "au",
    )
    private val consonants = mapOf(
        'క' to "k", 'ఖ' to "kh", 'గ' to "g", 'ఘ' to "gh", 'ఙ' to "n",
        'చ' to "ch", 'ఛ' to "chh", 'జ' to "j", 'ఝ' to "jh", 'ఞ' to "n",
        'ట' to "t", 'ఠ' to "th", 'డ' to "d", 'ఢ' to "dh", 'ణ' to "n",
        'త' to "t", 'థ' to "th", 'ద' to "d", 'ధ' to "dh", 'న' to "n",
        'ప' to "p", 'ఫ' to "f", 'బ' to "b", 'భ' to "bh", 'మ' to "m",
        'య' to "y", 'ర' to "r", 'ఱ' to "r", 'ల' to "l", 'వ' to "v", 'శ' to "sh", 'ష' to "sh",
        'స' to "s", 'హ' to "h", 'ళ' to "l", 'ౘ' to "ts", 'ౙ' to "dz",
    )
    private const val VIRAMA = '్'
    private const val ANUSVARA = 'ం'
    private const val VISARGA = 'ః'
    private val lipSounds = setOf('ప', 'ఫ', 'బ', 'భ', 'మ')

    fun has(text: String): Boolean = text.any { it in '\u0C00'..'\u0C7F' }

    /** [text] with its Telugu script written in Latin letters. Other text is kept as it is. */
    fun toLatin(text: String): String {
        if (!has(text)) return text
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val next = text.getOrNull(i + 1)
            when {
                c in consonants -> {
                    out.append(consonants.getValue(c))
                    when {
                        next == VIRAMA -> i++
                        next != null && next in signs -> {
                            out.append(signs.getValue(next))
                            i++
                        }
                        else -> out.append('a')
                    }
                }
                c in vowels -> out.append(vowels.getValue(c))
                c in signs -> out.append(signs.getValue(c))
                c == ANUSVARA -> out.append(if (next == null || !next.isLetter() || next in lipSounds) 'm' else 'n')
                c == VISARGA -> out.append('h')
                c in '౦'..'౯' -> out.append('0' + (c - '౦'))
                c == '\u200C' || c == '\u200D' || c == VIRAMA -> Unit
                else -> out.append(c)
            }
            i++
        }
        return out.toString()
    }

    /** A word with doubled letters made single, so "cheyyi", "cheeyi" and "cheyi" are one word. */
    fun loose(word: String): String {
        val w = toLatin(word).lowercase()
        val out = StringBuilder()
        for (c in w) if (out.isEmpty() || out.last() != c) out.append(c)
        return out.toString()
    }

    /** The words of [text], in Latin letters, loose. */
    fun words(text: String): List<String> = Words.of(toLatin(text)).map { loose(it) }

    /**
     * Whether [text] has one of these [english] words, in either script: "WhatsApp", "వాట్సాప్",
     * or with a Telugu ending joined on, "వాట్సాప్‌లో".
     */
    fun mentions(text: String, english: Set<String>): Boolean = Words.of(text).any { word ->
        if (!has(word)) return@any word in english
        val sound = skeleton(word)
        english.any { e -> skeleton(e).let { it.length >= 3 && sound.startsWith(it) && sound.length - it.length <= 2 } }
    }

    /**
     * A word's consonants, so an English word and its Telugu spelling meet: "youtube" and
     * "yuutyuub" both give "ytb", "back" and "byaak" both give "bk".
     */
    fun skeleton(text: String): String {
        val s = AppMatch.sound(toLatin(text)).replace('c', 'k')
        if (s.isEmpty()) return ""
        val out = StringBuilder()
        out.append(if (s[0] in "aeiou") 'V' else s[0])
        for (i in 1 until s.length) {
            val ch = s[i]
            if (ch in "aeiouyh") continue
            // "w" after a vowel is part of the vowel ("down", "show"), as Telugu spells it.
            if (ch == 'v' && s[i - 1] in "aeiou" && s.getOrNull(i + 1)?.let { it in "aeiou" } != true) continue
            if (out.last() != ch) out.append(ch)
        }
        return out.toString()
    }
}
