package com.kasthuri.jarvis.stt.core

/**
 * Tiny readers for the model packs' JSON files, so the speech core needs no JSON library and
 * runs the same on the phone and in plain JVM checks.
 */
internal object Json {

    /**
     * The numbers of a JSON file holding an array of numbers, an array of arrays of numbers, or
     * an object whose first such value is one of those. Null when there is none.
     */
    fun numberRows(text: String): List<FloatArray>? {
        val start = text.indexOf('[')
        if (start < 0) return null
        val rows = ArrayList<FloatArray>()
        var depth = 0
        var current: ArrayList<Float>? = null
        var flat: ArrayList<Float>? = null
        var i = start
        val number = StringBuilder()
        fun flush() {
            if (number.isEmpty()) return
            val v = number.toString().toFloatOrNull()
            number.setLength(0)
            if (v != null) (current ?: flat)?.add(v)
        }
        while (i < text.length) {
            val c = text[i]
            when {
                c == '[' -> {
                    depth++
                    if (depth == 1) flat = ArrayList()
                    if (depth == 2) current = ArrayList()
                    if (depth > 2) return null
                }
                c == ']' -> {
                    flush()
                    if (depth == 2) {
                        rows.add(current!!.toFloatArray())
                        current = null
                    }
                    depth--
                    if (depth == 0) {
                        if (rows.isEmpty() && flat != null) rows.add(flat!!.toFloatArray())
                        return rows
                    }
                }
                c == ',' || c.isWhitespace() -> flush()
                c.isDigit() || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E' -> number.append(c)
                else -> return null
            }
            i++
        }
        return null
    }

    /** Every "token": id pair of a tokenizer.json "vocab" object. */
    fun vocab(text: String): Map<Int, String> {
        val key = text.indexOf("\"vocab\"")
        require(key >= 0) { "tokenizer has no vocab" }
        var i = text.indexOf('{', key) + 1
        val out = HashMap<Int, String>(40_000)
        while (i < text.length) {
            while (i < text.length && (text[i].isWhitespace() || text[i] == ',')) i++
            if (i >= text.length || text[i] == '}') break
            val (token, next) = string(text, i)
            i = next
            while (text[i] != ':') i++
            i++
            while (text[i].isWhitespace()) i++
            val begin = i
            while (i < text.length && (text[i].isDigit() || text[i] == '-')) i++
            out[text.substring(begin, i).toInt()] = token
        }
        return out
    }

    /** Ids of the tokenizer's special added tokens ("special": true). */
    fun specialIds(text: String): Set<Int> {
        val at = text.indexOf("\"added_tokens\"")
        if (at < 0) return emptySet()
        val end = text.indexOf(']', at)
        if (end < 0) return emptySet()
        val part = text.substring(at, end)
        val ids = HashSet<Int>()
        Regex("\\{[^{}]*\\}").findAll(part).forEach { m ->
            val body = m.value
            if (body.contains("\"special\": true") || body.contains("\"special\":true")) {
                Regex("\"id\"\\s*:\\s*(\\d+)").find(body)?.let { ids.add(it.groupValues[1].toInt()) }
            }
        }
        return ids
    }

    /** A JSON string starting at [at] (its opening quote), and the index after it. */
    fun string(text: String, at: Int): Pair<String, Int> {
        require(text[at] == '"')
        val out = StringBuilder()
        var i = at + 1
        while (true) {
            val c = text[i]
            when (c) {
                '"' -> return out.toString() to (i + 1)
                '\\' -> {
                    val e = text[i + 1]
                    when (e) {
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        'r' -> out.append('\r')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'u' -> {
                            out.append(text.substring(i + 2, i + 6).toInt(16).toChar())
                            i += 4
                        }
                        else -> out.append(e)
                    }
                    i += 2
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
    }
}
