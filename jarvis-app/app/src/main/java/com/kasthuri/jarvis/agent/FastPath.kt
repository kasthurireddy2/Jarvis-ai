package com.kasthuri.jarvis.agent

/**
 * Plain "open X" and "search for Y on X" requests don't need the model: the app can open the
 * app, or its search results, straight away. Anything longer or less clear goes to the model.
 */
object FastPath {

    sealed interface Ask {
        data class Open(val app: String) : Ask
        data class Search(val app: String, val query: String) : Ask
    }

    private val openers = listOf("open", "launch", "start")
    private val fillers = setOf(
        "please", "hey", "ok", "okay", "now", "just", "bro", "jarvis", "can", "could", "you", "the", "app",
        "uh", "um", "umm", "uhm", "hmm", "ah", "so", "well", "yeah", "yes", "alright", "right", "would", "will",
        "kindly", "go", "ahead", "and", "for", "me", "quickly", "fast", "real", "quick", "my",
    )
    /** Said before a command and meaning nothing for it: "uh okay can you please". */
    private val leadFillers = fillers + setOf("i", "want", "to", "need", "like", "d", "let", "s", "lets")
    /** "Search for X in this app" names no app: the model works out what is meant. */
    private val notAnApp = setOf("this", "that", "here", "it", "my", "phone", "the", "screen", "page", "there", "chat")

    /** Words that mean there's more to do than one open or one search. */
    private val more = setOf("then", "after", "also", "split", "send", "message", "call", "book", "buy", "pay", "order", "tell", "read", "check", "share", "post")

    private val splitter = Regex("[^\\p{L}\\p{M}\\p{N}+#&'\u200C\u200D]+")

    fun parse(text: String): Ask? = english(text) ?: telugu(text)

    /** Telugu puts the verb last: "YouTube open cheyyi", "YouTube lo paatalu search cheyyi". */
    private val doVerbs = setOf("cheyi", "chey", "cheyandi", "cheyu", "cheyara", "chesey", "cheseyi", "chesi", "cheyali", "kotu")
    /** "Do it", as Telugu says it to someone. [word] is loose, see [Telugu.loose]. */
    fun isDo(word: String) = word in doVerbs

    private val openWords = setOf("open", "opan", "opn")
    private val openVerbs = setOf("teruvu", "teravu", "teruchu", "terachu", "tericheyi", "teravandi", "teruvandi")
    private val searchWords = setOf("search", "serch", "sarch", "sech", "serh")
    private val searchVerbs = setOf("vetuku", "vetaku", "vetukandi", "vetakandi", "vetiki")
    private val playWords = setOf("play", "ple", "pley")
    private val teluguFillers = setOf("konchem", "dayachesi", "plis", "pliz", "please", "bro", "ra", "andi", "oka", "sari", "ipudu", "now", "just")
    private val objectMarks = setOf("ni", "nu")
    /** "This", "that", "here" in Telugu: no app is named. */
    private val teluguNotAnApp = setOf("idi", "adi", "dini", "dani", "ikada", "akada", "i", "a", "na", "ma", "ee", "aa")
    private val teluguMore = setOf("tarvata", "taruvata", "mariyu", "kuda", "pampu", "pampandi", "pampi", "kal", "call", "mesej", "message", "buk", "book", "pe", "pay", "kone", "konu")

    private fun telugu(text: String): Ask? {
        val original = text.split(splitter).filter { it.isNotEmpty() && Telugu.loose(it).isNotEmpty() }.toMutableList()
        var loose = original.map { Telugu.loose(it) }
        // Drop politeness at either end.
        while (loose.isNotEmpty() && loose.first() in teluguFillers) { original.removeAt(0); loose = loose.drop(1) }
        while (loose.isNotEmpty() && loose.last() in teluguFillers) { original.removeAt(original.lastIndex); loose = loose.dropLast(1) }
        if (loose.size < 2 || loose.size > 12) return null
        if (loose.any { it in teluguMore }) return null
        var end = loose.size
        val endsWithDo = loose.last() in doVerbs
        if (endsWithDo) end--
        if (end < 2) return null
        fun appBefore(to: Int): String? {
            var stop = to
            if (stop > 0 && loose[stop - 1] in objectMarks) stop--
            if (stop < 1 || stop > 4) return null
            val name = original.subList(0, stop)
            if (name.all { Telugu.loose(it).let { w -> w in notAnApp || w in teluguFillers || w in teluguNotAnApp } }) return null
            return name.joinToString(" ")
        }
        val verb = loose[end - 1]
        if (verb in openWords && endsWithDo || verb in openVerbs) return appBefore(end - 1)?.let { Ask.Open(it) }
        val isSearch = (verb in searchWords && endsWithDo) || verb in searchVerbs
        val isPlay = verb in playWords && endsWithDo
        if (!isSearch && !isPlay) return null
        val at = (0 until end - 1).firstOrNull { loose[it] == "lo" } ?: return null
        if (at < 1 || at > 3 || at + 1 >= end - 1) return null
        val app = original.subList(0, at).joinToString(" ")
        if (original.subList(0, at).all { Telugu.loose(it).let { w -> w in notAnApp || w in teluguNotAnApp } }) return null
        if (isPlay && Telugu.skeleton(app) != Telugu.skeleton("youtube")) return null
        return Ask.Search(app, original.subList(at + 1, end - 1).joinToString(" "))
    }

    /** English command words written in Telugu script ("ఓపెన్" for "open"). */
    private fun asEnglish(loose: String): String = when (loose) {
        in openWords -> "open"
        in searchWords -> "search"
        in playWords -> "play"
        "and", "end" -> "and"
        else -> loose
    }

    private fun english(text: String): Ask? {
        val all = text.split(splitter).filter { it.isNotEmpty() }
        val skip = all.indexOfFirst { it.lowercase() !in leadFillers }
        if (skip < 0) return null
        // "... for me please", "... right now": trailing politeness changes nothing either.
        val original = all.drop(skip).dropLastWhile { it.lowercase() in fillers }
        val words = original.map { if (Telugu.has(it)) asEnglish(Telugu.loose(it)) else it.lowercase() }
        fun said(from: Int, to: Int) = original.subList(from, to).joinToString(" ")
        /** The app's name as said, without filler words. */
        fun name(from: Int, to: Int) = original.subList(from, to).filter { it.lowercase() !in fillers }
        if (words.size < 2 || words.size > 12) return null
        if (words.any { it in more }) return null

        // "search for Y on X", "search Y in X", "play Y on YouTube"
        if (words[0] == "search" || words[0] == "play") {
            val start = if (words.getOrNull(1) == "for") 2 else 1
            val at = (words.size - 1 downTo start + 1).firstOrNull { words[it] == "on" || words[it] == "in" } ?: return null
            if (at == words.lastIndex) return null
            val app = name(at + 1, words.size)
            if (app.isEmpty() || app.size > 3 || app.all { it.lowercase() in notAnApp }) return null
            val youtube = app.joinToString("").lowercase() == "youtube" || Telugu.skeleton(app.joinToString("")) == Telugu.skeleton("youtube")
            if (words[0] == "play" && !youtube) return null
            return Ask.Search(app.joinToString(" "), said(start, at))
        }

        if (words[0] !in openers) return null
        val rest = words.drop(1)
        val and = rest.indexOf("and")
        if (and < 0) {
            val app = name(1, words.size)
            if (app.isEmpty() || app.size > 4 || app.all { it.lowercase() in notAnApp }) return null
            return Ask.Open(app.joinToString(" "))
        }
        // "open X and search for Y", with nothing after Y
        val app = name(1, 1 + and)
        val tail = rest.drop(and + 1)
        if (app.isEmpty() || app.size > 3 || tail.isEmpty() || "and" in tail) return null
        if (tail[0] != "search") return null
        val from = 1 + and + 1 + if (tail.getOrNull(1) == "for") 2 else 1
        if (from >= words.size) return null
        return Ask.Search(app.joinToString(" "), said(from, words.size))
    }

    /** A word that is about nothing by itself: politeness, "this", "what". */
    fun saysLittle(word: String) = word in leadFillers || word in teluguFillers || word in here || word in notAnApp || word in teluguNotAnApp || word in Utterance.questionStarts || word in Utterance.prepositions

    /** Words that point at what's on screen now: opening another app first would lose it. */
    private val here = setOf("this", "that", "it", "these", "those", "here", "screen", "above", "current", "share", "forward")
    private val leadMarks = setOf("on", "in", "using", "via")
    private val doWords = setOf(
        "order", "search", "find", "look", "play", "watch", "listen", "book", "buy", "show", "check", "get",
        "message", "call", "send", "text", "browse", "track", "add", "open", "start", "put", "read",
    )

    /**
     * The app a longer request ends with ("order me something on Swiggy"), so it can be opened
     * while the model is still to be asked: one round of the model saved. Null when the request
     * names no app at its end, or points at what's on screen now.
     */
    fun leadApp(text: String): String? {
        val original = text.split(splitter).filter { it.isNotEmpty() }
        val words = original.map { it.lowercase() }
        if (words.size < 4 || words.size > 30) return null
        if (words.any { it in here }) return null
        // Only a real request: something to do in the app. A misheard scrap like "Michael in the
        // notes" names an app but asks for nothing, and must never open one.
        if (words.none { it in doWords }) return null
        val trimmed = words.dropLastWhile { it in fillers || it == "please" }
        val at = (trimmed.size - 2 downTo maxOf(1, trimmed.size - 4)).firstOrNull { trimmed[it] in leadMarks } ?: return null
        val name = original.subList(at + 1, trimmed.size).filter { it.lowercase() !in fillers }
        if (name.isEmpty() || name.size > 3 || name.all { it.lowercase() in notAnApp }) return null
        return name.joinToString(" ")
    }
}
