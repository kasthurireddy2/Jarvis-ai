package com.kasthuri.jarvis.profile

import com.kasthuri.jarvis.model.AnswerCheck
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Screen

/**
 * Keeps the user's profile on the phone. Everything on its way to an AI service or into the
 * session log passes through [hide], which swaps each saved detail for its label, like
 * [phone number]. What the AI writes back passes through [reveal], which puts the detail in just
 * before the phone types or says it.
 *
 * It finds a detail however it's spaced or capitalised. It can't find one that is cut short,
 * written another way, or part of a picture; the profile page says so. A single short word, such as
 * a first name, is swapped only where it stands alone in a text box, because elsewhere it is as
 * likely to be someone or something else ("Ravi" the contact).
 */
class Veil(private val profile: Profile) {
    private class Rule(val detail: Detail, val find: Regex, /** Too common a word to swap wherever it stands. */ val common: Boolean)

    // The longest first, so an address isn't broken up by a shorter detail inside it.
    private val rules = profile.all.sortedByDescending { it.value.length }.map { Rule(it, pattern(it.value), common(it.value)) }

    val isEmpty: Boolean get() = rules.isEmpty()

    /** The labels of the saved details, as the AI is told about them. */
    val tokens: List<String> get() = profile.all.map { it.token }

    /** [text] with every saved detail in it replaced by its label. */
    fun hide(text: String): String {
        if (rules.isEmpty() || text.isEmpty()) return text
        var out = text
        for (r in rules) if (!r.common) out = r.find.replace(out, Regex.escapeReplacement(r.detail.token))
        return out
    }

    /**
     * Like [hide], but single words too. For Jarvis's own words and notes, where the user's name is
     * the user's: the session log, and what the AI is told it said and did.
     */
    fun hideOwn(text: String): String {
        if (rules.isEmpty() || text.isEmpty()) return text
        var out = hide(text)
        for (r in rules) if (r.common && r.detail.value.length >= MIN_OWN) out = r.find.replace(out, Regex.escapeReplacement(r.detail.token))
        return out
    }

    /** Like [hide], for the text in a box the user fills in: there even a single word is swapped when it is all there is. */
    fun hideInBox(text: String): String {
        // A box reads as its value alone, or as its label, a colon and the value.
        var from = 0
        while (true) {
            val value = text.substring(from).trim()
            rules.firstOrNull { it.find.matchEntire(value) != null }?.let { return text.substring(0, from) + it.detail.token }
            from = text.indexOf(": ", from).takeIf { it >= 0 }?.plus(2) ?: return hide(text)
        }
    }

    /** [text] with the labels the AI wrote replaced by the details themselves. */
    fun reveal(text: String): String {
        if ('[' !in text) return text
        var out = text
        for (d in profile.all) out = out.replace(d.token, d.value, ignoreCase = true)
        return out
    }

    /** The saved details [text] asks for by label. */
    fun asked(text: String): List<Detail> = if ('[' !in text) emptyList() else profile.all.filter { text.contains(it.token, ignoreCase = true) }

    /** Labels the AI wrote for details the user hasn't saved. */
    fun missing(text: String): List<Detail> =
        if ('[' !in text) emptyList() else Profile.fields.filter { f -> text.contains(f.token, ignoreCase = true) && profile.all.none { it.id == f.id } }

    /** A move the user hears or reads, with the details put in. Moves that act on an app keep their labels until they run. */
    fun reveal(move: Move): Move = when (move) {
        is Move.Reply -> move.copy(text = reveal(move.text))
        is Move.Finish -> move.copy(note = reveal(move.note))
        is Move.Plan -> move.copy(text = reveal(move.text))
        is Move.YourTurn -> move.copy(text = reveal(move.text))
        is Move.StepDone -> move.copy(note = reveal(move.note))
        is Move.Steps -> move.copy(list = move.list.map(::reveal))
        else -> move
    }

    private fun hide(move: Move): Move = when (move) {
        is Move.Tap -> move.copy(to = move.to?.let(::hide))
        is Move.TapAt -> move.copy(to = move.to?.let(::hide))
        is Move.Type -> move.copy(text = hideOwn(move.text), to = move.to?.let(::hide))
        is Move.Search -> move.copy(query = hideOwn(move.query))
        is Move.Reply -> move.copy(text = hideOwn(move.text))
        is Move.Finish -> move.copy(note = hideOwn(move.note))
        is Move.Plan -> move.copy(text = hideOwn(move.text))
        is Move.YourTurn -> move.copy(text = hideOwn(move.text))
        is Move.StepDone -> move.copy(note = hideOwn(move.note))
        is Move.Steps -> move.copy(list = move.list.map(::hideOwn))
        is Move.Remember -> move.copy(said = hide(move.said), means = hide(move.means))
        is Move.Forget -> move.copy(said = hide(move.said))
        else -> move
    }

    private fun hide(e: Element): Element {
        val name = if (e.editable) hideInBox(e.name) else hide(e.name)
        return if (name == e.name) e else e.copy(name = name)
    }

    /**
     * Everything an AI service gets, with labels in place of the details. [cover] paints over parts
     * of the screenshot; without a covered picture, none is sent.
     */
    fun hide(req: PlanRequest, cover: (ByteArray, List<Element>, Screen) -> ByteArray?): PlanRequest {
        if (rules.isEmpty()) return req
        val s = req.screen
        val elements = s.elements.map(::hide)
        val parts = s.parts.map(::hide)
        val hidden = s.elements.filterIndexed { i, e -> elements[i] !== e } + s.parts.filterIndexed { i, e -> parts[i] !== e }
        val jpeg = if (s.jpeg != null && hidden.isNotEmpty()) cover(s.jpeg, hidden, s) else s.jpeg
        return req.copy(
            goal = hide(req.goal),
            history = req.history.map { (move, outcome) -> hide(move) to hideOwn(outcome) },
            screen = Screen(s.widthPx, s.heightPx, elements, hide(s.appLabel), s.pkg, s.keyboard, jpeg, s.takenAt, s.pkgs, s.look, s.hiddenNote, s.busy, parts),
            turns = req.turns.map { it.copy(text = hideOwn(it.text)) },
            left = req.left.map(::hideOwn),
            earlier = req.earlier.map(::hideOwn),
            plan = req.plan?.let(::hideOwn),
            beenHere = req.beenHere?.let(::hideOwn),
            alsoHeard = req.alsoHeard.map(::hide),
            guesses = req.guesses.map(::hide),
            memory = req.memory.map(::hide),
            steps = req.steps.map(::hideOwn),
            answer = req.answer?.let { AnswerCheck(hideOwn(it.question), hideOwn(it.step), it.lines.map(::hide)) },
            profile = tokens,
        )
    }

    companion object {
        val NONE = Veil(Profile())

        /** A run of digits this long, whatever is between them, is a number and not a count. */
        private const val MIN_DIGITS = 6
        private const val COMMON_LENGTH = 5
        private const val MIN_OWN = 3

        private fun digitsOf(value: String) = value.filter(Char::isDigit)
        private fun isNumber(value: String) = digitsOf(value).length >= MIN_DIGITS && value.none(Char::isLetter)

        /** Finds [value] whatever its capitals, and whatever spaces or marks stand between its words or digits. */
        private fun pattern(value: String): Regex {
            if (isNumber(value)) {
                // The country code may be written or left out, on either side.
                val digits = digitsOf(value).let { if (it.length > 10) it.takeLast(10) else it }
                val between = "[\\s().\\-\\u00A0\\u2010-\\u2015]*"
                return Regex("(?<!\\d)\\(?(?:\\+?\\d{1,3}$between|0)?" + digits.toList().joinToString(between) + "(?!\\d)")
            }
            val words = Regex("[\\p{L}\\p{M}\\p{N}]+").findAll(value).map { Regex.escape(it.value) }.toList()
            // Marks that hold an address together, such as the @ of an email, must be there; commas and spaces may differ.
            if ('@' in value || words.isEmpty()) return Regex(edge(value, Regex.escape(value)), RegexOption.IGNORE_CASE)
            return Regex(edge(value, words.joinToString("[\\s,./#\\-\\u00A0]+")), RegexOption.IGNORE_CASE)
        }

        private fun edge(value: String, body: String): String {
            val before = if (value.first().isLetterOrDigit()) "(?<![\\p{L}\\p{M}\\p{N}])" else ""
            val after = if (value.last().isLetterOrDigit()) "(?![\\p{L}\\p{M}\\p{N}])" else ""
            return before + body + after
        }

        /** One word without digits, or anything very short, is found in too many places that aren't the user's. */
        private fun common(value: String): Boolean =
            !isNumber(value) && '@' !in value && (value.length < COMMON_LENGTH || value.none { it.isWhitespace() || it.isDigit() })
    }
}
