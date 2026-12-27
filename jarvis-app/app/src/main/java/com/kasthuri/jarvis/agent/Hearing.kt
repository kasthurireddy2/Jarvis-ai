package com.kasthuri.jarvis.agent

/**
 * The speech recognizer returns a few guesses for each sentence, best first. Its first guess
 * is often a near miss for app names and short commands ("Google pay" for "Google Play",
 * "scroll update" for "scroll up"). This picks the guess that makes the most sense here: one
 * that is a known command, or names an app that is actually on the phone.
 */
object Hearing {

    /** Words of the instant commands and of the moves people ask for most. */
    private val vocabulary = setOf(
        "open", "launch", "close", "search", "scroll", "up", "down", "back", "home", "stop", "wait", "call",
        "message", "send", "play", "split", "screen", "type", "tap", "go", "everything", "all",
    )

    fun pick(guesses: List<String>, apps: List<AppMatch.App>): String {
        val options = guesses.map { it.trim() }.filter { it.isNotEmpty() }
        if (options.size <= 1) return options.firstOrNull().orEmpty()
        val scored = options.mapIndexed { i, g -> g to score(g, apps) - i * 0.5 }
        return scored.maxByOrNull { it.second }!!.first
    }

    fun score(guess: String, apps: List<AppMatch.App>): Double {
        var s = 0.0
        if (QuickCommand.match(guess) != null) s += 3
        when (val ask = FastPath.parse(guess)) {
            is FastPath.Ask.Open -> if (AppMatch.find(ask.app, apps) is AppMatch.Result.Found) s += 3
            is FastPath.Ask.Search -> if (AppMatch.find(ask.app, apps) is AppMatch.Result.Found) s += 3
            null -> Unit
        }
        val words = Words.of(guess)
        val appWords = apps.flatMap { Words.of(it.label) }.filter { it.length >= 3 }.toSet()
        s += words.count { it in vocabulary } * 0.25
        s += words.count { it in appWords } * 0.5
        return s
    }

    /** Short phrases the recognizer is told to expect: app names and command words. */
    fun biasing(apps: List<AppMatch.App>, limit: Int = 100): List<String> {
        val commands = listOf("scroll up", "scroll down", "go back", "go home", "close it", "close everything", "stop", "wait", "go on")
        return (commands + apps.map { it.label }.filter { it.length in 2..40 }).distinct().take(limit)
    }
}
