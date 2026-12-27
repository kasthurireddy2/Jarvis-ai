package com.kasthuri.jarvis.model

import com.kasthuri.jarvis.agent.Consent

enum class Dir { UP, DOWN, LEFT, RIGHT }

/** What a remembered fact is about. */
enum class FactKind { PERSON, APP, HABIT }

sealed interface Move {
    /** A move that only talks or keeps track: it never touches the phone. */
    sealed interface Talk : Move

    /**
     * [to] is who a sensitive move reaches, as the model read it from the screen. [self] is
     * whether the user meant themselves, as the model understood the whole request. [again]: the
     * user has come back to a step they said no to, by the model's reading of their latest words.
     */
    data class Tap(val id: Int, val sensitive: Boolean = false, val to: String? = null, val self: Boolean = false, val again: Boolean = false) : Move
    data class TapAt(val gx: Int, val gy: Int, val sensitive: Boolean = false, val to: String? = null, val self: Boolean = false, val again: Boolean = false) : Move
    data class Type(
        val text: String, val submit: Boolean = false, val sensitive: Boolean = false, val to: String? = null, val self: Boolean = false,
        val again: Boolean = false, val left: String? = null,
    ) : Move
    data class Scroll(val dir: Dir) : Move
    data class Launch(val app: String) : Move
    /** Open an app straight on its search results, for apps that support a search link. */
    data class Search(val app: String, val query: String, val left: String? = null) : Move
    data class Split(val app: String) : Move
    data object Back : Move
    data object Home : Move
    data object Recents : Move
    data class Pause(val ms: Long) : Move
    /** The model's short plan for the task, said out loud and kept for later rounds. */
    data class Plan(val text: String) : Talk
    data class Reply(val text: String) : Talk
    data class Finish(val note: String) : Talk
    /** A goal with several parts, split into steps that are done in order. */
    data class Steps(val list: List<String>) : Talk
    /** The current step is done; the next one starts. */
    data class StepDone(val note: String) : Talk
    /** A part only the user can do: Jarvis waits until they say "carry on". */
    data class YourTurn(val text: String) : Talk
    /** Something about the user worth keeping, like who "Amma" is in WhatsApp. [asked]: the user said to remember it. */
    data class Remember(val kind: FactKind, val said: String, val means: String, val app: String?, val asked: Boolean) : Talk
    /** The user asked to forget what was kept about [said]. */
    data class Forget(val said: String) : Talk
    /** Which of the phone's two guesses of the sentence the model goes by, counted from 1. */
    data class HeardAs(val guess: Int) : Talk
    /** What the user's answer to a question means. Only ever the reply to a request with [PlanRequest.answer]. */
    data class Answered(val means: Consent.Meaning) : Talk
    /** The model wants a screenshot with the next screen, to see what the element list doesn't show. */
    data object Look : Talk

    val markedSensitive: Boolean
        get() = when (this) {
            is Tap -> sensitive
            is TapAt -> sensitive
            is Type -> sensitive
            else -> false
        }

    /** Who a sensitive move reaches, when the model said so. */
    val recipient: String?
        get() = when (this) {
            is Tap -> to
            is TapAt -> to
            is Type -> to
            else -> null
        }?.trim()?.takeIf { it.isNotEmpty() }?.take(40)

    /** The user wants this to go to themselves, by the model's understanding of the request. */
    val forSelf: Boolean
        get() = when (this) {
            is Tap -> self
            is TapAt -> self
            is Type -> self
            else -> false
        }

    /**
     * The words of a search whose results are all the user asked for, by the model's own reading of
     * the goal: it named nothing that is left to do. Null when there is more, or it didn't say.
     */
    val lastSearch: String?
        get() = when (this) {
            is Search -> query.takeIf { left?.isBlank() == true }
            is Type -> text.takeIf { submit && !sensitive && left?.isBlank() == true }
            else -> null
        }

    /** The user asks after all for what they refused, by the model's understanding of their latest words. */
    val wantedAgain: Boolean
        get() = when (this) {
            is Tap -> again
            is TapAt -> again
            is Type -> again
            else -> false
        }

    val label: String
        get() = when (this) {
            is Tap, is TapAt -> "Tapping"
            is Type -> if (submit) "Typing and sending" else "Typing"
            is Scroll -> "Scrolling"
            is Launch -> "Opening $app"
            is Search -> "Searching $app"
            is Split -> "Splitting screen with $app"
            Back -> "Going back"
            Home -> "Going home"
            Recents -> "Opening recent apps"
            is Pause -> "Waiting"
            is Plan -> "Planning"
            is Reply -> "Answer"
            is Finish -> "Done"
            is Steps -> "Planning"
            is StepDone -> "Next step"
            is YourTurn -> "Your turn"
            is Remember -> "Remembering"
            is Forget -> "Forgetting"
            is HeardAs, is Answered -> "Listening"
            Look -> "Looking"
        }
}
