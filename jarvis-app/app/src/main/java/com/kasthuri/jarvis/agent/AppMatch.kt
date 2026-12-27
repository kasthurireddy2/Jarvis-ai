package com.kasthuri.jarvis.agent

/**
 * Finds an installed app from the name the user said. Speech often gets unusual app names a
 * little wrong ("dharshan" for "darshan"), so besides exact and prefix matches this
 * compares names by how they sound, and allows a few letters to differ on long names.
 */
object AppMatch {

    data class App(val label: String, val pkg: String)

    sealed interface Result {
        data class Found(val app: App) : Result
        data class Unsure(val choices: List<App>) : Result
        data object None : Result
    }

    /** Other names people use for common apps, by package, because their labels differ by phone. */
    private val aliases = mapOf(
        "com.google.android.apps.nbu.paisa.user" to setOf("googlepay", "gpay", "gpe", "tez"),
        "com.android.vending" to setOf("playstore", "googleplay", "googleplaystore", "play"),
        "com.google.android.apps.maps" to setOf("googlemaps", "googlemap", "maps", "map"),
        "com.whatsapp" to setOf("whatsapp", "watsapp", "whatsup"),
        "com.phonepe.app" to setOf("phonepe", "phonepay"),
        "net.one97.paytm" to setOf("paytm", "paytym"),
        "com.google.android.youtube" to setOf("youtube", "yt"),
        "com.google.android.dialer" to setOf("phone", "dialer", "phoneapp"),
    )

    /** Words people add after an app's name that aren't part of it. */
    private val trailing = setOf("app", "apps", "application", "map", "please", "bro", "now", "ni", "nu", "yap", "yaap")

    fun find(said: String, apps: List<App>): Result {
        val telugu = Telugu.has(said)
        val words = Words.of(Telugu.toLatin(said))
        if (words.isEmpty() || apps.isEmpty()) return Result.None
        val tries = buildList {
            add(words)
            var w = words
            while (w.size > 1 && w.last() in trailing) {
                w = w.dropLast(1)
                add(w)
            }
        }
        for (t in tries) exact(t.joinToString(""), apps)?.let { return it }
        for (t in tries) {
            val r = closest(t.joinToString(""), apps)
            if (r != Result.None) return r
        }
        if (telugu) for (t in tries) {
            val r = bySkeleton(t.joinToString(""), apps)
            if (r != Result.None) return r
        }
        return Result.None
    }

    /** An English app name written in Telugu script: compare the consonants only. */
    private fun bySkeleton(want: String, apps: List<App>): Result {
        val w = Telugu.skeleton(want)
        if (w.length < 3) return Result.None
        fun names(app: App) = listOf(app.label) + aliases[app.pkg].orEmpty()
        val same = apps.filter { app -> names(app).any { Telugu.skeleton(it) == w } }.distinctBy { it.pkg }
        val near = same.ifEmpty {
            if (w.length < 5) emptyList()
            else apps.filter { app -> names(app).any { distance(Telugu.skeleton(it), w) <= 1 } }.distinctBy { it.pkg }
        }
        return when (near.size) {
            0 -> Result.None
            1 -> Result.Found(near.first())
            else -> {
                val sorted = near.sortedBy { it.label.length }
                Result.Unsure(sorted.take(3))
            }
        }
    }

    /** The installed apps whose names are nearest to any word or pair of words in [text]. */
    fun nearest(text: String, apps: List<App>, limit: Int): List<App> {
        val words = Words.of(Telugu.toLatin(text))
        if (words.isEmpty()) return emptyList()
        val grams = buildList {
            for (n in 1..3) for (i in 0..words.size - n) add(words.subList(i, i + n).joinToString(""))
        }.filter { it.length >= 3 }.distinct()
        // Only short words, like a lone "ఆ": nothing long enough to compare with an app's name.
        if (grams.isEmpty()) return emptyList()
        return apps.mapNotNull { app ->
            val have = sound(app.label)
            if (have.length < 2) return@mapNotNull null
            val best = grams.minOf { g -> ratio(sound(g), have) }
            if (best <= 0.4) app to best else null
        }.sortedWith(compareBy({ it.second }, { it.first.label.length })).take(limit).map { it.first }
    }

    private fun exact(want: String, apps: List<App>): Result? {
        if (want.isEmpty()) return null
        apps.firstOrNull { aliases[it.pkg]?.contains(want) == true }?.let { return Result.Found(it) }
        val ranked = apps.mapNotNull { app ->
            val have = squash(app.label)
            val score = when {
                have == want -> 0
                have.startsWith(want) && want.length >= 3 -> 1
                want.startsWith(have) && have.length >= 3 && want.length - have.length <= 3 -> 2
                have.contains(want) && want.length >= 4 -> 3
                else -> null
            }
            score?.let { it to app }
        }
        val bestScore = ranked.minOfOrNull { it.first } ?: return null
        val top = ranked.filter { it.first == bestScore }.map { it.second }.distinctBy { it.pkg }.sortedBy { it.label.length }
        if (bestScore == 0) return Result.Found(top.first())
        val shortest = squash(top.first().label)
        // "youtub" fits both YouTube and YouTube Music: the shorter one is the one meant.
        return if (top.all { squash(it.label).startsWith(shortest) }) Result.Found(top.first()) else Result.Unsure(top.take(3))
    }

    private fun closest(want: String, apps: List<App>): Result {
        val w = sound(want)
        if (w.length < 4) return Result.None
        val scored = apps.mapNotNull { app ->
            val have = sound(app.label)
            if (have.isEmpty()) return@mapNotNull null
            val d = distance(w, have)
            if (d <= allowed(maxOf(w.length, have.length))) app to d else null
        }.sortedBy { it.second }
        if (scored.isEmpty()) return Result.None
        val best = scored.first()
        val ties = scored.filter { it.second == best.second }.map { it.first }.distinctBy { it.pkg }
        return if (ties.size == 1) Result.Found(best.first) else Result.Unsure(ties.take(3))
    }

    /** Letters that may differ: none on short names, about one in four on long ones. */
    private fun allowed(length: Int): Int = if (length < 6) 0 else length / 4

    private fun ratio(a: String, b: String): Double =
        if (a.isEmpty() || b.isEmpty()) 1.0 else distance(a, b).toDouble() / maxOf(a.length, b.length)

    fun squash(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** A rough spelling-by-sound, so "ee" and "i", or "w" and "v", count as the same. */
    fun sound(s: String): String {
        var t = squash(s)
        for ((from, to) in digraphs) t = t.replace(from, to)
        for ((from, to) in singles) t = t.replace(from, to)
        val out = StringBuilder()
        for (c in t) if (out.isEmpty() || out.last() != c) out.append(c)
        return out.toString()
    }

    private val digraphs = listOf(
        "ch" to "c", "sh" to "s", "th" to "t", "dh" to "d", "bh" to "b", "kh" to "k", "gh" to "g",
        "ph" to "f", "ck" to "k", "ee" to "i", "ea" to "i", "oo" to "u", "ou" to "u",
    )
    private val singles = listOf("w" to "v", "y" to "i", "z" to "s", "q" to "k")

    /** How many letters must change to turn [a] into [b]. */
    fun distance(a: String, b: String): Int {
        if (a == b) return 0
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val t = prev
            prev = cur
            cur = t
        }
        return prev[b.length]
    }
}
