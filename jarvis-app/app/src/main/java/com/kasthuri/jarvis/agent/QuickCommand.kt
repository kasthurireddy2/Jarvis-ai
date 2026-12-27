package com.kasthuri.jarvis.agent

enum class QuickCommand {
    STOP, HOME, BACK, SCROLL_DOWN, SCROLL_UP, CLOSE_ALL, CLOSE_APP, WAIT, RESUME, NO, QUIET, TALK;

    companion object {
        private val fillers = setOf("please", "hey", "ok", "okay", "now", "just", "um", "uh", "jarvis", "bro")
        private val phrases = mapOf(
            STOP to setOf("stop", "stop it", "cancel", "cancel that", "never mind", "nevermind", "abort", "enough"),
            HOME to setOf("home", "go home", "home screen", "go to home", "go to the home screen"),
            BACK to setOf("back", "go back"),
            SCROLL_DOWN to setOf("scroll down", "scroll", "down"),
            SCROLL_UP to setOf("scroll up", "up"),
            CLOSE_ALL to setOf(
                "close everything", "close all", "close all apps", "close all the apps", "close the apps",
                "clear everything", "clear all", "clear all apps", "clear all the apps", "close all windows",
            ),
            CLOSE_APP to setOf(
                "close it", "close this", "close this app", "close the app", "close app", "close that", "close that app",
                "exit", "exit the app", "exit this app", "quit", "quit the app", "quit this app",
            ),
            WAIT to setOf(
                "wait", "wait a sec", "wait a second", "wait a minute", "wait a moment", "hold on", "hold on a sec",
                "hold on a second", "one second", "one sec", "a second", "hang on", "give me a second",
            ),
            QUIET to setOf(
                "be quiet", "stop talking", "don't talk", "don t talk", "quiet", "silence", "mute", "shut up",
                "stop speaking", "no voice", "talk less",
            ),
            TALK to setOf(
                "talk to me", "speak", "speak up", "talk", "start talking", "unmute", "talk back", "speak to me",
                "voice on",
            ),
            RESUME to setOf(
                "go on", "carry on", "continue", "keep going", "go ahead", "resume", "done", "i'm done", "i m done",
                "i am done", "i did it", "i've done it", "i ve done it", "finished", "i'm finished", "i m finished",
            ),
            NO to setOf("no", "no no", "not that", "not this", "wrong", "that's wrong", "that s wrong", "that is wrong", "nope"),
        )

        /** Telugu words for the instant commands, written loosely in Latin letters (see [Telugu.loose]). */
        private val telugu = mapOf(
            STOP to setOf("apu", "apey", "apeyi", "apandi", "stop cheyi", "chalu", "cancel cheyi", "stap", "stop"),
            HOME to setOf("home ki velu", "hom ki velu", "hom", "home"),
            BACK to setOf("venaki", "venaki velu", "back velu", "back ki velu", "venakaki", "byak", "bak", "byak velu"),
            SCROLL_DOWN to setOf("kindiki", "kindaki"),
            SCROLL_UP to setOf("paiki", "piki"),
            CLOSE_APP to setOf("muyi", "museyi", "musey", "close cheyi", "muyu"),
            CLOSE_ALL to setOf("anni muyi", "anni museyi", "anni close cheyi", "motam museyi", "anni clear cheyi"),
            WAIT to setOf("agu", "agandi", "oka nimisham", "oka nimisham agu", "konchem agu", "ok nimisham", "oka seconu"),
            RESUME to setOf("konasaginchu", "kanivu", "continue cheyi", "kaniyi", "ayipoyindi", "aypoyindi", "chesanu"),
            NO to setOf("vadu", "kadu", "adi kadu", "vadu vadu", "kadu kadu", "ala kadu"),
            QUIET to setOf("matladaku", "maatladaku", "nisabdanga undu", "matladakandi"),
            TALK to setOf("matladu", "matladandi", "naatho matladu", "natho matladu"),
        )
        private val teluguFillers = setOf("bro", "ra", "andi", "please", "plis", "konchem", "ok", "okay")

        /** A word that adds nothing to a command. */
        fun filler(word: String): Boolean = word in fillers || Telugu.loose(word) in teluguFillers

        fun match(utterance: String): QuickCommand? {
            val kept = Words.of(utterance).filter { it !in fillers }
            val collapsed = kept.filterIndexed { i, w -> i == 0 || kept[i - 1] != w }.joinToString(" ")
            if (collapsed.isEmpty()) return null
            phrases.entries.firstOrNull { collapsed in it.value }?.key?.let { return it }
            return matchTelugu(utterance)
        }

        /** What to act on when the user meant to go on with a task but was only half written down. */
        const val CARRY_ON = "carry on"
        private const val CUT_MIN = 6

        /**
         * The command [utterance] is the first half of, when a speech model lost its end ("కొనసాగ" for
         * "కొనసాగించు"). Null when it's too short to tell or could be the start of two commands.
         */
        fun begun(utterance: String): QuickCommand? {
            val said = Words.of(utterance).joinToString(" ")
            // Telugu writes the vowel "a" after a consonant that lost the rest of its word.
            val loose = Telugu.words(utterance).joinToString(" ").removeSuffix("a")
            fun starts(phrase: String, by: String) = by.length >= CUT_MIN && by.length < phrase.length && by.length * 2 >= phrase.length && phrase.startsWith(by)
            return entries.filter { c -> phrases[c].orEmpty().any { starts(it, said) } || telugu[c].orEmpty().any { starts(it, loose) } }.singleOrNull()
        }

        private fun matchTelugu(utterance: String): QuickCommand? {
            val loose = Telugu.words(utterance).filter { it !in teluguFillers }
            if (loose.isEmpty() || loose.size > 4) return null
            val said = loose.joinToString(" ")
            telugu.entries.firstOrNull { said in it.value }?.key?.let { return it }
            // English commands written in Telugu script, like "స్క్రోల్ డౌన్" for "scroll down".
            if (!Telugu.has(utterance)) return null
            val shape = loose.map { Telugu.skeleton(it) }
            if (shape.joinToString("").length < 3) return null
            return phrases.entries.firstOrNull { (_, set) ->
                set.any { phrase -> Words.of(phrase).map { Telugu.skeleton(it) } == shape }
            }?.key
        }
    }
}
