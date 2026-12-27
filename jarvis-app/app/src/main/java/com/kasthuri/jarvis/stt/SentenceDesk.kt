package com.kasthuri.jarvis.stt

import com.kasthuri.jarvis.agent.Consent
import com.kasthuri.jarvis.agent.Echo
import com.kasthuri.jarvis.agent.FastPath
import com.kasthuri.jarvis.agent.Question
import com.kasthuri.jarvis.agent.QuickCommand
import com.kasthuri.jarvis.agent.SameWords
import com.kasthuri.jarvis.agent.SecondEar
import com.kasthuri.jarvis.agent.ShortWords
import com.kasthuri.jarvis.stt.core.GeminiEar

/**
 * Takes each finished sentence from the on-device models to the brain.
 *
 * A short, safe command ("open Swiggy", "stop", "yes") goes on at once on the model's words.
 * Anything else is heard again by Gemini. While Gemini listens, [onWaiting] tells the brain the
 * phone's own guesses, so it can plan ahead; the sentence itself goes on, through [onFinal], only
 * when Gemini has answered or failed. Everything here runs on the main thread except the hearing
 * itself, which [background] runs one sentence at a time.
 */
class SentenceDesk(
    /** Null when there's no Google key. */
    private val hear: ((FloatArray, List<String>, List<String>, Question?) -> GeminiEar.Result)?,
    private val background: (() -> Unit) -> Unit,
    private val main: (() -> Unit) -> Unit,
    private val clock: () -> Long,
    private val apps: () -> List<String>,
    private val muted: () -> Boolean,
    /** Whether these words are Jarvis's own voice. Only looks. */
    private val soundsLikeMe: (String, List<String>) -> Boolean,
    /** The same check on words about to be acted on: other words while it speaks stop the voice. */
    private val ownVoice: (String, List<String>) -> Boolean,
    /** Gemini is listening to this sentence; the last value is false when it may be Jarvis's own voice. */
    private val onWaiting: (Long, List<String>, Boolean) -> Unit,
    /** The sentence that was waiting won't come: it wasn't for Jarvis, or it was dropped. */
    private val onUnheard: (Long) -> Unit,
    private val onFinal: (String, List<String>, SecondEar?) -> Unit,
    private val onNote: (String) -> Unit,
    /** What Jarvis is waiting for an answer to, so Gemini can hear the sentence as that answer. */
    private val question: () -> Question? = { null },
    /** Whether these words are only the agent's name: answered at once, with nothing to check. */
    private val justMyName: (String) -> Boolean = { false },
    /** Whether a sentence is for Jarvis at all, when it only answers to its name. */
    private val heeds: (List<String>, Boolean) -> Boolean = { _, _ -> true },
    /** A sentence without the name that calls Jarvis: "Bob, open YouTube" is as quick as "open YouTube". */
    private val unaddressed: (String) -> String = { it },
    /**
     * Whether a sentence without the name takes up the task that has just ended; the second value is false
     * when only the words matter any more, not the moment. See [afterthoughts].
     */
    private val aboutTheTask: (List<String>, Boolean) -> Boolean = { _, _ -> false },
) {
    companion object {
        /** After a used-up free allowance or no internet, Gemini rests a while. */
        const val EAR_REST_MS = 60_000L
        /** Under 0.4 s of sound is a click or a breath, not worth asking Gemini about. */
        const val MIN_EAR_SAMPLES = 6_400
        /** Said while an earlier sentence is still being checked, these take that sentence back. */
        private val takesBack = setOf(QuickCommand.STOP, QuickCommand.NO, QuickCommand.WAIT)
    }

    private var count = 0L
    /** Sentences Gemini is still listening to, in the order they were said. */
    private val waiting = LinkedHashMap<Long, String>()
    /**
     * Sentences said without the name right after a task, about that task by the phone's words ("send it in
     * English"). Each has to be heard by Gemini as well, meant for Jarvis, and still about the task then.
     */
    private val afterthoughts = mutableSetOf<Long>()
    private var fails = 0
    private var restUntil = 0L

    /**
     * One finished sentence: [text] is the words of the model that was picked, [other] the other
     * model's. [english] and [telugu] are the same two by model.
     */
    fun sentence(audio: FloatArray, text: String, other: String?, english: String? = null, telugu: String? = null,
        /** What Jarvis was saying when this sentence began, or null when it was quiet. */
        over: String? = null,
        /** The sound of the agent's name is in it, whatever was written down. */
        named: Boolean = false,
        /** It began after quiet and ended by itself. A piece of talk that goes on and on doesn't. */
        whole: Boolean = true,
    ) {
        val lines = guesses(english, telugu).ifEmpty { guesses(text, other) }
        if (!muted() && !soundsLikeMe(text, listOfNotNull(other))) {
            val all = listOfNotNull(text, other, english, telugu).distinct()
            if (!named && whole && audio.size >= MIN_EAR_SAMPLES && hear != null && clock() >= restUntil && aboutTheTask(all, true)) {
                onNote("Said without the name, but about the task that just ended: checking")
                val id = ++count
                afterthoughts.add(id)
                listen(id, audio, text, other, lines, null, overVoice = over != null, tell = false)
                return
            }
            if (!heeds(all, named)) {
                onFinal("", emptyList(), null)
                return
            }
        }
        val asked = question()
        if (asked != null) {
            val both = listOfNotNull(text.takeIf { it.isNotBlank() }, other?.takeIf { it.isNotBlank() })
            if (over != null && both.any { Echo.mightBe(it, over) }) {
                onNote("Ignored, it could be my own voice asking: $text")
                return
            }
            // The phone's own words settle it, in either language's line: no need to ask anyone.
            // Unless one line says yes and the other no.
            both.takeIf { asked.settles(it) != null }?.firstOrNull { asked.settles(it) == Consent.Answer.NO || asked.button(it) != null }?.let { answer ->
                deliver(answer, both - answer, SecondEar(++count, both, overVoice = over != null))
                return
            }
        }
        val torn = asked != null && asked.settles(text) != null && asked.settles(listOfNotNull(text, other)) == null
        val name = if (asked == null && !quick(text)) listOfNotNull(text, other).firstOrNull { justMyName(it) } else null
        if (name != null) {
            deliver(name, listOfNotNull(text, other) - name, null)
            return
        }
        if (audio.size < MIN_EAR_SAMPLES || (quick(text) && !torn)) {
            if (waiting.isNotEmpty() && QuickCommand.match(unaddressed(text)) in takesBack && !muted() && !soundsLikeMe(text, listOfNotNull(other))) {
                dropWaiting("you said \u201C${text.trim()}\u201D")
            }
            deliver(text, listOfNotNull(other), if (asked != null) SecondEar(++count, lines, overVoice = over != null) else null)
            return
        }
        val id = ++count
        val hear = hear?.takeIf { clock() >= restUntil }
        if (hear == null) {
            deliver(text, listOfNotNull(other), SecondEar(id, lines, overVoice = over != null))
            return
        }
        // Words said over the question need Gemini's ear: what the phone wrote may be the question itself.
        val mayPlan = (asked == null || over == null) && !muted() && !soundsLikeMe(text, listOfNotNull(other))
        listen(id, audio, text, other, lines, asked, overVoice = over != null, mayPlan = mayPlan)
    }

    private fun listen(
        id: Long, audio: FloatArray, text: String, other: String?, lines: List<String>, asked: Question?, overVoice: Boolean, mayPlan: Boolean = false,
        /** Whether the agent hears that a sentence is on its way, which lets it take others without the name. */
        tell: Boolean = true,
    ) {
        val hear = hear ?: return
        waiting[id] = text
        if (tell) onWaiting(id, lines, mayPlan)
        val names = apps()
        background {
            val result = hear(audio, lines, names, asked)
            main { answered(id, text, other, lines, result, overVoice) }
        }
    }

    /** Forgets the sentences Gemini is still listening to: the user pressed Stop or took them back. */
    fun dropWaiting(why: String) {
        for ((id, text) in waiting.toList()) {
            waiting.remove(id)
            onNote("Dropped \u201C$text\u201D: $why before it was checked")
            onUnheard(id)
        }
    }

    private fun answered(id: Long, text: String, other: String?, lines: List<String>, result: GeminiEar.Result, overVoice: Boolean) {
        // Taken back while Gemini was listening: its words come too late.
        val afterthought = afterthoughts.remove(id)
        if (waiting.remove(id) == null) return
        if (afterthought) {
            val said = (result as? GeminiEar.Result.Heard)?.takeIf { it.forMe && aboutTheTask(listOf(it.said), false) }
            if (said == null) {
                val heard = (result as? GeminiEar.Result.Heard)?.let { "Gemini heard \u201C${it.said}\u201D" + if (it.forMe) "" else ", not meant for me" }
                onNote("Ignored: not plainly about the task (${heard ?: "Gemini didn't answer"})")
                onFinal("", emptyList(), null)
                return
            }
            onNote("Gemini heard: \u201C${said.said}\u201D in ${said.ms} ms")
            deliver(said.said, emptyList(), SecondEar(id, lines, answered = true, ms = said.ms, overVoice = overVoice, telugu = said.telugu, afterthought = true))
            return
        }
        when (result) {
            is GeminiEar.Result.Heard -> {
                fails = 0
                onNote("Gemini heard: \u201C${result.said}\u201D in ${result.ms} ms" + if (!result.forMe) ", not meant for me" else "")
                when {
                    !result.forMe -> {
                        onNote("Ignored: it didn't sound like it was meant for me")
                        onUnheard(id)
                        onFinal("", emptyList(), null)
                    }
                    result.said.isBlank() -> deliver(text, listOfNotNull(other), SecondEar(id, lines, ms = result.ms, overVoice = overVoice))
                    else -> deliver(
                        result.said, listOfNotNull(text.takeIf { it.isNotBlank() }, other),
                        SecondEar(id, lines, answered = true, sameAs = result.sameAs, ms = result.ms, means = result.means, overVoice = overVoice, telugu = result.telugu),
                    )
                }
            }
            is GeminiEar.Result.Failed -> {
                onNote("Gemini couldn't hear this one (${result.why}), so the on-device words are used for it")
                // Only a used-up allowance or no internet stops the asking for a while. A slow
                // answer is one slow answer: the next sentence asks again.
                if (result.kind == GeminiEar.Trouble.NETWORK) fails++
                if (GeminiEar.rests(result.kind, fails)) {
                    restUntil = clock() + EAR_REST_MS
                    fails = 0
                    onNote(
                        if (result.kind == GeminiEar.Trouble.QUOTA) "Google's free allowance is used up for now, so for a minute only the on-device model hears you"
                        else "No internet, so for a minute only the on-device model hears you"
                    )
                }
                deliver(
                    text, listOfNotNull(other),
                    SecondEar(
                        id, lines,
                        slow = result.kind == GeminiEar.Trouble.SLOW, quotaUsedUp = result.kind == GeminiEar.Trouble.QUOTA,
                        today = result.today, overVoice = overVoice,
                    ),
                )
            }
        }
    }

    private fun deliver(text: String, others: List<String>, ear: SecondEar?) {
        if (muted()) {
            onNote("Ignored: the mic was muted")
            ear?.let { onUnheard(it.sentence) }
            return
        }
        val t = Repeats.collapse(text)
        if (t.isEmpty()) {
            ear?.let { onUnheard(it.sentence) }
            onFinal("", emptyList(), null)
            return
        }
        val rest = others.map { Repeats.collapse(it) }
        if (ownVoice(t, rest)) {
            onNote("Ignored while speaking: $t")
            ear?.let { onUnheard(it.sentence) }
            return
        }
        onFinal(t, rest.filter { it.isNotEmpty() && it != t }.distinct(), ear)
    }

    private fun guesses(vararg texts: String?): List<String> {
        val out = mutableListOf<String>()
        for (t in texts) {
            val line = Repeats.collapse(t.orEmpty()).trim()
            if (line.isNotEmpty() && out.none { SameWords.same(it, line) }) out.add(line)
        }
        return out
    }

    /** Words that are safe and quick to act on at once, even from the on-device model. */
    private fun quick(said: String): Boolean {
        if (said.isBlank()) return false
        val text = unaddressed(said)
        return QuickCommand.match(text) != null || FastPath.parse(text) != null ||
            Consent.parse(text) != null || ShortWords.onlyFiller(text)
    }
}
