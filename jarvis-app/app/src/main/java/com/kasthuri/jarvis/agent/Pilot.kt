package com.kasthuri.jarvis.agent

import android.os.SystemClock
import com.kasthuri.jarvis.memory.Fact
import com.kasthuri.jarvis.memory.Memory
import com.kasthuri.jarvis.memory.Recall
import com.kasthuri.jarvis.profile.Detail
import com.kasthuri.jarvis.profile.Veil
import com.kasthuri.jarvis.model.AnswerCheck
import com.kasthuri.jarvis.model.Anchor
import com.kasthuri.jarvis.model.Brief
import com.kasthuri.jarvis.model.Dir
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.MoveCodec
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.PlannerException
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.model.Turn
import com.kasthuri.jarvis.phone.PaymentPolicy
import com.kasthuri.jarvis.phone.PhoneControl
import com.kasthuri.jarvis.phone.PhoneException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Flies the phone for the user. Speech arrives through [onHeard]; each goal becomes a mission
 * that runs in rounds: capture the screen, stream a plan from the model, carry the moves out.
 * Everything here runs on the main thread.
 */
class Pilot(
    private val phone: PhoneControl,
    private val planner: Planner,
    private val scope: CoroutineScope,
    private val onStatus: (AgentStatus) -> Unit,
    private val log: (String) -> Unit,
    private val selfPkg: String,
    private val onStep: (String, String) -> Unit = { _, _ -> },
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    /** Says something out loud: answers and short notes on what it's doing. */
    private val speak: (String) -> Unit = {},
    /** Ask for a yes before a send, call, post or delete. False keeps the older short countdown. */
    private val askFirst: Boolean = true,
    /** What Jarvis remembers about the user, kept on the phone. */
    private val memory: Recall = Recall.None,
    /** A goal with several steps ended: a title and one line per step, for a notification. */
    private val onGoalEnd: (String, List<String>) -> Unit = { _, _ -> },
    private val askTimeoutMs: Long = ASK_TIMEOUT_MS,
    /** Whether the brain may plan while Gemini is still listening. */
    private val gate: EarlyGate = EarlyGate(sharedKey = false, clock = clock),
    /** The user's saved details: moves carry only their labels until they run. */
    private val veil: () -> Veil = { Veil.NONE },
    /** The name the user gave the agent, null when they gave none. */
    private val agentName: () -> String? = { null },
    /** What to call the user, when they said. */
    private val userName: () -> String? = { null },
    /** The phone is playing a video or music, whose words can't be told from the user's. */
    private val playing: () -> Boolean = { false },
    /** What the apps on the phone are called. */
    private val appNames: () -> List<String> = { emptyList() },
    /** The user said stop: quit the whole session at once, not just the task. */
    private val onQuit: () -> Unit = {},
) {
    companion object {
        /** Rounds for one task (or one step of a longer goal) with no finish: then it stops and says what got done. */
        const val MAX_ROUNDS = 12
        /** Rounds in a row where the screen didn't change at all before the mission gives up. */
        const val MAX_STUCK_ROUNDS = 4
        /** After this many rounds that changed nothing, the stronger (backup) model is asked first. */
        const val STRONGER_AFTER = 2
        const val MAX_EARLY_ROUNDS = 4
        const val MAX_MOVES = 30
        const val COUNTDOWN_SECONDS = 3
        const val AMEND_WINDOW_MS = 6000L
        const val RESULT_HOLD_MS = 1500L
        const val MIN_WORDS_TO_START = 3
        /** How long to wait for the rest of a sentence that stopped on a word like "the" or "open". */
        const val LINGER_MS = 2000L
        /** The model's pauses are capped: the app already waits for the screen to settle. */
        const val FIRST_PAUSE_MS = 250L
        const val MAX_PAUSE_MS = 600L
        const val ANSWER_HOLD_MS = 3000L
        /** After the voice starts, how long to wait for words before deciding it was only noise. */
        const val VOICE_GRACE_MS = 2500L
        /** The longest the work stays frozen on half-heard words without a full sentence. */
        const val MAX_HUSH_MS = 8000L
        /** After a pause that turned out to be noise, more noise is ignored for this long. */
        const val NOISE_QUIET_MS = 5000L
        /** After a question or its name, how long the user may take to answer without saying the name again. */
        const val REPLY_WINDOW_MS = 10_000L
        /** After a task, how long a correction of it can come without the name. */
        const val AFTERTHOUGHT_MS = 20_000L
        const val AFTERTHOUGHT_WORDS = 12
        /** After a "no", the next sentence still counts as a fix to the same task for this long. */
        const val FIX_WINDOW_MS = 30_000L
        /** Finished tasks stay in the model's view for this long, so "close it" or "I asked you to" make sense. */
        const val EARLIER_KEEP_MS = 30 * 60_000L
        const val EARLIER_MAX = 8
        /** Coming back to the exact same screen this many times means it's going round in circles. */
        const val MAX_VISITS = 3
        /** At most this many recent app cards are swiped away by "close everything". */
        const val MAX_CARDS = 12
        /** A reply that says nearly the same as the last one, this soon, isn't spoken again. */
        const val REPEAT_QUIET_MS = 20_000L
        /** Rounds in a row on a screen that shows the assistant almost nothing before handing back. */
        const val MAX_HIDDEN_ROUNDS = 2
        /** After typing with submit, how long to wait for the results before looking again. */
        const val SUBMIT_WAIT_MS = 2000L
        /** With fewer named elements than this, the model gets a screenshot too. */
        const val IMAGE_MIN_NAMED = 4
        const val MAX_APPS_SHOWN = 8
        /** How many turns of the talk go along with a request, and how much of each. */
        const val MAX_TURNS = 8
        const val TURN_LENGTH = 160
        const val NOTHING_CHANGED = "but nothing changed on screen"
        /** How long a sensitive step waits for the user's yes before it is dropped. */
        const val ASK_TIMEOUT_MS = 30_000L
        /** How long the offer to remember something stays up after a task. */
        const val REMEMBER_ASK_MS = 20_000L
        /** How long a task that handed over to the user can still be picked up with "carry on". */
        const val PAUSE_KEEP_MS = 10 * 60_000L
        /** A goal with several steps gets [MAX_ROUNDS] and [MAX_MOVES] per step, and these in all. */
        const val MAX_GOAL_ROUNDS = 60
        private const val SYSTEM_UI = "com.android.systemui"
        const val MAX_GOAL_MOVES = 90
        /** At most this many things learned in one task are offered to remember. */
        const val MAX_PROPOSALS = 2
        /** Once Gemini has answered, how long an early plan may take to say which guess it went by, and to give its first move. */
        const val EARLY_GUESS_WAIT_MS = 800L
        const val EARLY_MOVE_WAIT_MS = 2500L
        /** An answer read as a yes from the phone's written lines alone waits this long for Gemini, who hears the sound of it. */
        /** The longest an answer's meaning may take before it counts as unclear. */
        const val MEANING_WAIT_MS = 4000L
        /** Questions about a send in one task without a yes, before Jarvis says what is missing and waits. */
        const val MAX_ASKS = 3
        /** How long a message may take to leave its box, and, once the box is empty, to show in the chat. */
        const val LEAVES_BOX_MS = 2500L
        const val SHOWS_MS = 1000L
        /** How long to wait for a search's results before the brain is asked to look. */
        const val RESULTS_MS = 800L
        /** After a step, how long the screen may take to answer it at all, and an empty page with a spinner to fill. */
        const val ANSWER_MS = 900L
        const val LOAD_MS = 4000L
        const val LAND_LOOK_MS = 100L
        /** A page that shows this many things can be worked with, spinner or not. */
        const val USABLE = 12
        /** While the brain plans, pages are watched this long after a step, and looked at this often. */
        const val WATCH_MS = 6000L
        const val WATCH_LOOK_MS = 200L
        /** A step planned on a page with nothing between its bars waits this long after that page opened, in case it fills. */
        const val HOLLOW_MS = 1500L
        /** A look at the screen that is younger than this still counts as now. */
        const val SEEN_FRESH_MS = 300L
        /** After one step, how many times a plan gives way to a new one because the page came up only then. */
        const val MAX_LOOK_AGAINS = 2
        /** How a sent message stands in the history. */
        const val SENT = "ok, sent"
        /** The same for sends that were stopped before asking: the wrong chat, or not a message at all. */
        const val MAX_WRONG_SENDS = 3
        const val VOICE_TAIL_MS = 600L
        /** How long a question waits past its end for an answer whose meaning is still being worked out. */
        const val ANSWER_GRACE_MS = 6000L
        /** After a tap that opens a text box, how often and how long to look for it. */
        const val BOX_TRIES = 4
        const val BOX_WAIT_MS = 200L

        private val rememberWords = setOf("remember", "gurtu", "gurthu", "gurtupetuko", "gurthupetuko")
        private val forgetWords = setOf("forget", "marchipo", "marchipondi", "delete", "erase")

        private fun secs(ms: Long) = String.format(java.util.Locale.US, "%.1fs", ms / 1000.0)
    }

    private class Mission {
        val earlier = mutableListOf<String>()
        var hearing = ""
        var final = true
        /**
         * While the user is still saying "open X…": the app the model already chose. Later words that
         * still start with "open" reuse it instead of asking the model again.
         */
        var heldOpen: Move.Launch? = null
        val history = mutableListOf<Pair<Move, String>>()
        var endedAt: Long? = null
        var cancelled = false
        var answer: String? = null
        var note = ""
        /** The start of a sentence that ended too early, kept until the rest arrives. */
        var lead = ""
        var problem: String? = null
        /** [problem] as the user reads it, when that differs. */
        var problemShown: String? = null
        var lastStep: String? = null
        /** What was done, in words, for the "earlier" summary. */
        val steps = mutableListOf<String>()
        var typed: String? = null
        var opened: String? = null
        /** The user asked about Jarvis's own work: moves other than reply and finish are skipped. */
        var askOnly = false
        /** A plain "open X" or "search for Y on X" that runs without the model. */
        var fast: FastPath.Ask? = null
        /** The app a longer request ends with, opened before the model is asked. */
        var leadApp: String? = null
        /** The model asked to see the screen: the next screen goes with a screenshot. */
        var wantLook = false
        /** Rounds in a row that changed nothing. */
        var stuckRounds = 0
        /** The user said "no": the next sentence fixes this task, even a little later. */
        var waitingFix = false
        /** It gave up and asked for another way: what the user says next is that. */
        var asksBack = false
        /** Its latest sentence came without the agent's name after it had ended, so it may still not be about it. */
        var afterthought = false
        /** When the task ended before that sentence, kept so that what turns out to be other talk changes nothing. */
        var overSince: Long? = null
        /** Finish was refused once because the screen hadn't changed yet. */
        var finishChecked = false
        /** The finish that waited for a check, and the tap it followed, so that tap isn't simply repeated. */
        var heldFinish: String? = null
        var heldAfter: Pair<Move, Screen>? = null
        /** Other guesses the recognizer made for the latest sentence. */
        var alsoHeard: List<String> = emptyList()
        /** The latest sentence as both speech models wrote it, until the brain says which one it goes by. */
        var guesses: List<String> = emptyList()
        /** A plan made while Gemini was still listening to this task's sentence, if it still fits. */
        var early: Early? = null
        /** When the task began or last touched the phone: pages are still coming up for a while after that. */
        var actedAt = 0L
        /** The last step brought up another page, and that page may still fill. */
        var newPage = false
        /** Plans dropped since the last step because the page only came up while they were made. */
        var lookAgains = 0
        /** A plan for a page that came up while the brain was still busy with the empty one. */
        var ahead: Ahead? = null
        /** What the last steps touched, for the log. */
        val touched = mutableListOf<String>()
        /** From here on in [history], a search that comes a second time is a circle. */
        var circlesFrom = 0
        /** One search was already done a second time, after the task had lost its results. */
        var redone = false
        /** What was said between the moves in [history]. */
        val turns = mutableListOf<Turn>()
        /** What the latest request opened and went back from. */
        val left = mutableListOf<String>()
        /** What it told the user when it last stopped short, until it gets something done again. */
        var stoppedWith: String? = null
        /** It was about to say that very line again, and was sent back once. */
        var saidTwice = false
        /** The newest tap, on the screen it was made on, and where in [history] the round after it begins. */
        var tapped: Pair<Move, Screen>? = null
        var roundFrom = 0
        /** Taps already questioned once for hitting the same place again. */
        val questioned = mutableSetOf<String>()
        /** It stopped for something only the user can do, and not because it was stuck. */
        var theirPart = false
        /** The model's own short plan for the task, kept from round to round. */
        var plan: String? = null
        /** Summaries of tasks finished a little before this one. */
        var before: List<String> = emptyList()
        /** The package where [typed] was typed: a Send button elsewhere doesn't send it. */
        var typedIn: String? = null
        /** The latest sentence was typed, not spoken. */
        var typedGoal = false
        /** The goal's parts, when it has several, and the one being worked on. */
        val goalSteps = mutableListOf<String>()
        var stepAt = 0
        /** When the task handed over to the user and waits for "carry on". */
        var pausedAt: Long? = null
        /** Questions asked since the last yes. */
        var asks = 0
        /** Sends stopped before asking, since the user last spoke. */
        var wrongSends = 0
        /** The chat whose name the user didn't say, once the brain was told so. */
        var unnamed: String? = null
        /** The step the user has just corrected: it isn't put to them again as it was. */
        var corrected: String? = null
        /** The step the user has said no to: it comes back only when they ask for it after all. */
        var refused: String? = null
        /** The messages that went out in this task, by [sendKey], as the user hears of them. */
        val sent = mutableMapOf<String, Pair<String, String>>()
        /** How many sentences the user had said when the last one went. */
        var sentAt = -1
        /** The last act was a send that can't be seen in the chat, so "done" needs a look first. */
        var unseenSend = false
        /** The brain tried to send one of [sent] once more, and was told so. */
        var toldSent = false
        /** The saved details the user agreed to put into an app in this task, with the app. */
        val filled = mutableSetOf<String>()
        /** The user means themselves in this task: the brain said so, or they agreed to their own chat. */
        var toSelf = false
        /** Things learned during the task, offered to remember once it's done. */
        val proposals = mutableListOf<Fact>()

        /** The language of what the user asked, for everything Jarvis itself says and shows about it. */
        var lines: Lines = EnglishLines
        /** [steps] and [note] as the user reads them, when they aren't in the task's language already. */
        val stepsShown = mutableListOf<String>()
        var noteShown: String? = null

        /** How it ended, as the user reads it. A note the brain wrote in English for a Telugu task gives way to the last step. */
        fun result(): String = answer ?: noteShown ?: if (lines.fits(note)) note else stepsShown.lastOrNull().orEmpty()

        /** The user has spoken: what was done before is no circle any more when it's done again. */
        fun newTry() {
            circlesFrom = history.size
            redone = false
            // The words before these are known by now: the brain may have picked one of two guesses.
            val last = turns.indexOfLast { it.byUser }
            if (last >= 0) earlier.lastOrNull()?.let { turns[last] = turns[last].copy(text = it.take(TURN_LENGTH)) }
            turns.add(Turn(history.size, byUser = true, hearing.take(TURN_LENGTH)))
            while (turns.size > MAX_TURNS) turns.removeAt(0)
            left.clear()
            questioned.clear()
            saidTwice = false
        }

        /** The user was told [text]: whatever they say next can be about that. */
        fun told(text: String) {
            if (text.isNotBlank()) turns.add(Turn(history.size, byUser = false, text.take(TURN_LENGTH)))
        }

        fun goal(): String = (earlier + hearing).filter { it.isNotBlank() }.joinToString("\n")
    }

    /** What a new sentence would add to: an early plan fits only while this is unchanged. */
    private data class Basis(val adds: Mission?, val done: Int, val goal: String, val before: Any?)

    /**
     * A plan the brain makes from the phone's own guesses while Gemini still listens to the
     * sentence. Its moves only pile up in [moves]; nothing reads them, and so nothing happens on
     * the phone, until Gemini has answered and the words turned out the same.
     */
    private class Early(val sentence: Long, val lines: List<String>, val basis: Basis, val startedAt: Long) {
        val moves = Channel<Move>(Channel.UNLIMITED)
        var job: Job? = null
        /** The screen it was planned on. */
        var screen: Screen? = null
        var firstMoveAt: Long? = null
        var answeredAt = 0L
        /** False when Gemini gave no words, so any of the phone's guesses will do. */
        var checked = false
        /** The guesses that say what Gemini heard, and those of them that spell it the same too. */
        var right: Set<Int> = emptySet()
        var exact: Set<Int> = emptySet()
        var heard = ""
        /** The guess the plan says it went by, as an index. */
        var by: Int? = null

        /**
         * Words this move would type or search for that Gemini spelled another way: the plan read them
         * from a guess with the same sound ("రవి" for "Ravi"), and an app's search needs the right letters.
         */
        fun misspells(move: Move): Boolean {
            val text = when (move) {
                is Move.Type -> move.text
                is Move.Search -> move.query
                else -> return false
            }
            if (!checked || (by?.let { it in exact } ?: (exact.size == lines.size))) return false
            return !AppMatch.squash(heard).contains(AppMatch.squash(text))
        }
    }

    /** The plan for [screen], a page that came up while the plan before it was still being made. */
    private class Ahead(val screen: Screen) {
        val moves = Channel<Move>(Channel.UNLIMITED)
        var job: Job? = null
    }

    private enum class RoundEnd { THINK_AGAIN, FINISHED, STEP_DONE, LOOK_AGAIN, PAGE_CAME, WAIT_FOR_SPEECH }

    /** Moves in the current step, and in the whole goal. */
    private class Budget {
        var moves = 0
        var total = 0
    }

    /** The brain keeps sending what has gone out already: the task is done. Both say what went, in English and as the user reads it. */
    private class AlreadySent(message: String, val shown: String) : Exception(message)

    /** The user has to take over. The message is for the log and the brain; [shown] is what the user reads and hears. */
    private class HandBack(message: String, val shown: String, val theirPart: Boolean = false) : Exception(message)

    /** What was said after the task had nothing to do with it. */
    private class NotAboutIt(why: String = "that wasn't about the task") : Exception(why)

    private fun Mission.gaveUp(why: String) = Halt(EnglishLines.gaveUp, why, lines.gaveUp, lines.gaveUpAloud)

    private fun Mission.handBack(why: Lines.() -> String) = HandBack(EnglishLines.why(), lines.why())

    private var mission: Mission? = null
    private var live: Mission? = null
    private var job: Job? = null
    private var runToken = 0
    private var running: Int? = null
    private var countingDown = false
    /** Set while a step waits for the user's yes or no. */
    private var asking: CompletableDeferred<Boolean>? = null
    private var asked: Approval? = null
    /** The step [asked] is about. */
    private var askedMove: Move? = null
    private var askUntil = 0L
    /** The user was already told once that their answer couldn't be made out. */
    private var toldUnclear = false

    /** An answer that isn't a plain yes or no, while its meaning is worked out from the phone's written lines. */
    private class Answering(val about: CompletableDeferred<Boolean>, val at: Long) {
        val meaning = CompletableDeferred<Consent.Meaning>()
        /** The same, for whoever doesn't wait for it. */
        var read: Consent.Meaning? = null
        var job: Job? = null
    }
    private val answering = LinkedHashMap<Long, Answering>()
    /** Answers whose meaning is being waited for: the question's time doesn't run out meanwhile. */
    private var weighing = 0
    private var lastStatus: AgentStatus? = null
    private var linger: Job? = null
    private val speechTick = MutableStateFlow(0L)

    /** Closed while the user is talking: no new move starts until it opens again. */
    private val hush = MutableStateFlow(false)
    private var hushTimer: Job? = null
    /** "Wait" or "hold on": stays closed until "go on" or a new request. */
    private var holdOn = false
    private var noiseQuietUntil = 0L

    private class Past(val mission: Any, val text: String, val at: Long)
    private val past = ArrayDeque<Past>()
    private var appList: List<AppMatch.App>? = null
    /** The recognizer's other guesses for the sentence that was just finished. */
    private var nextAlso: List<String> = emptyList()

    /** The plan being made for the sentence Gemini is listening to now. */
    private var early: Early? = null
    /** The early plan for the sentence being handled, until a task takes it. */
    private var offered: Early? = null
    /** Sentences Gemini is still listening to. */
    private val beingChecked = LinkedHashSet<Long>()
    /** The phone's guesses for the sentence being handled, when Gemini gave no words for it. */
    private var nextGuesses: List<String> = emptyList()
    /** Gemini heard the sentence being handled as Telugu, though it may have written it in English letters. */
    private var nextTelugu = false

    /** False when the phone has no Telugu voice: replies are then in English. */
    var speaksTelugu = true
    private var toldNoTelugu = false

    /** True while a task is being carried out. */
    val busy: Boolean get() = running != null

    /**
     * The mute button. No words come while it's on, so a sentence being spoken ends with the words
     * already heard, and a countdown becomes a question on the card (a "stop" can't be heard).
     */
    var muted = false
        set(value) {
            if (field == value) return
            field = value
            log(if (value) "Mic muted" else "Mic on again")
            if (value) endSentence()
        }

    /**
     * TalkBack (or another screen reader that explores by touch) is on. A blind user can't find
     * Cancel within a short countdown, so a step that needs a yes always asks on the card instead,
     * where no answer is a no.
     */
    @Volatile
    var screenReader = false

    /** Nothing more is coming for the sentence being spoken: go on with what was already heard. */
    private fun endSentence() {
        linger?.cancel()
        linger = null
        val bound = live?.takeIf { it === mission && !it.cancelled }
        live = null
        if (bound != null && !bound.final) settle(bound)
        release()
        tick()
    }

    /** A task handed a part over to the user and waits for "carry on". */
    val waitingOnUser: Boolean get() = resumable() != null

    /** Whether Jarvis talks back. "Be quiet" turns it off, "talk to me" turns it on. */
    var talking = true
        private set
    private var lastSaid = ""
    private var lastSaidAt = 0L

    /** [always]: a question is asked out loud each time, also when it is the same as the one before. */
    private fun say(text: String, always: Boolean = false) {
        val t = text.trim()
        if (!talking || t.isEmpty()) return
        // The same message again a few seconds later is noise: say it once.
        if (!always && (Echo.sameMessage(t, lastSaid) && now() - lastSaidAt < REPEAT_QUIET_MS)) return
        lastSaid = t
        lastSaidAt = now()
        speak(t)
    }

    /**
     * The language to answer [said] in: the one it was spoken in, by Gemini's ear, or else the one
     * whose letters it is written in. A word or two without Telugu letters ("stop", an app's name)
     * doesn't change the language [before] of the task it belongs to.
     */
    private fun linesFor(said: String, before: Lines = EnglishLines): Lines = when {
        !speaksTelugu -> EnglishLines
        Telugu.has(said) || nextTelugu -> TeluguLines
        before.telugu && Words.of(said).size <= 2 -> before
        else -> EnglishLines
    }

    /** The same for an instant command, which goes with the task it interrupts. */
    private fun linesNow(said: String = ""): Lines {
        val m = mission
        val current = m != null && (running != null || m.pausedAt != null || m.endedAt?.let { now() - it < FIX_WINDOW_MS } == true)
        return linesFor(said, if (current) m!!.lines else EnglishLines)
    }

    /** The language of the task at hand, for lines said about it from outside, like a change of brain. */
    val lines: Lines get() = linesNow()

    /** The last instant command and how it went, for "did you…?" right after it. */
    private var quickResult: String? = null
    private var quickAt = 0L

    private fun quickDone(result: String) {
        quickResult = result
        quickAt = now()
    }

    init {
        show(AgentStatus.listening)
    }

    private fun now() = clock()

    // ---- speech in ----

    /**
     * Gemini is listening to a sentence the phone's models wrote down as [lines]. The brain starts
     * planning on them now, unless [mayPlan] is false. Only a plan: no move, no words, no change
     * to a task comes from it before the sentence itself arrives in [onHeard].
     */
    fun onGuess(sentence: Long, lines: List<String>, mayPlan: Boolean = true) {
        val first = beingChecked.isEmpty()
        beingChecked.add(sentence)
        gate.asked()
        asking?.let { about ->
            // Not a new task: the answer to what Jarvis has just asked.
            if (mayPlan && lines.isNotEmpty()) weigh(sentence, lines, about)
            return
        }
        val why = when {
            !mayPlan || lines.isEmpty() -> return
            !first || early != null -> "an earlier sentence is still being checked"
            running != null || live != null || asking != null || countingDown || holdOn -> "a task is running"
            lines.any { needsNoBrain(unaddressed(it)) || named?.alone(it) == true } || lines.all(Utterance::unfinished) -> return
            else -> gate.closed()
        }
        if (why != null) {
            log("Thinking after listening this time: $why")
            return
        }
        val basis = basis()
        if ((basis.adds?.stuckRounds ?: 0) >= STRONGER_AFTER || basis.adds?.askOnly == true || basis.adds?.wantLook == true) return
        val e = Early(sentence, lines, basis, now())
        early = e
        log("Thinking while Gemini listens: planning on ${lines.joinToString(" or ") { "\u201C$it\u201D" }}")
        e.job = scope.launch {
            try {
                planEarly(e)
                e.moves.close()
            } catch (c: CancellationException) {
                e.moves.close()
                throw c
            } catch (x: Exception) {
                e.moves.close(x)
            }
        }
    }

    /** The sentence Gemini was listening to won't come: it wasn't meant for Jarvis, or it was taken back. */
    fun onUnheard(sentence: Long) {
        beingChecked.remove(sentence)
        answering.remove(sentence)?.job?.cancel()
        early?.takeIf { it.sentence == sentence }?.let {
            early = null
            it.job?.cancel()
            if (it.screen != null) gate.thrownAway()
        }
    }

    /** Sentences the app answers or carries out by itself: nothing to plan. */
    private fun needsNoBrain(line: String): Boolean =
        QuickCommand.match(line) != null || FastPath.parse(line) != null || FastPath.leadApp(line) != null ||
            ShortWords.onlyFiller(line) || StatusQuestion.matches(line) ||
            StatusQuestion.aboutTheAssistant(line) || StatusQuestion.aboutMyRequests(line)

    private suspend fun planEarly(e: Early) {
        phone.waitQuiet()
        val screen = phone.capture(includeImage = false)
        // A picture, a PIN screen or a hidden screen needs the full round.
        if (needsPicture(screen, e.basis.adds) || screen.namedCount < 2 || Guard.handBack(screen)) {
            throw PlannerException("this screen needs a closer look")
        }
        e.screen = screen
        val task = e.basis.adds
        val soFar = e.basis.goal
        val all = (listOf(soFar) + e.lines).filter { it.isNotBlank() }.joinToString("\n")
        val one = e.lines.size == 1
        val apps = appList ?: phone.installedApps()
        val request = PlanRequest(
            goal = if (one) all else soFar, speaking = false, history = task?.history?.toList().orEmpty(), screen = screen,
            apps = AppMatch.nearest(all, apps, MAX_APPS_SHOWN).map { it.label },
            earlier = task?.before ?: earlierTasks(), plan = task?.plan,
            allApps = if (!Telugu.mentions(all, appWords)) emptyList() else apps.map { it.label }.sorted().take(150),
            guesses = if (one) emptyList() else e.lines, englishOnly = !speaksTelugu,
            memory = memory.relevant(all).map { it.line }, steps = task?.goalSteps?.toList().orEmpty(), stepAt = task?.stepAt ?: 0,
            learning = memory.learning, agentName = agentName(),
        )
        gate.asked()
        try {
            planner.draft(request) { move ->
                if (e.firstMoveAt == null && move !is Move.HeardAs) e.firstMoveAt = now()
                e.moves.send(move)
            }
        } catch (x: PlannerException) {
            val why = x.message.orEmpty()
            when {
                why.contains("limit is used up") -> gate.refused(today = why.contains("today's free"))?.let(log)
                // Planning twice reserves credit twice for a moment, which a low balance can't cover.
                why.contains("credits are too low") -> gate.lowCredit()?.let(log)
            }
            throw x
        }
    }

    /** Drops the early plan, if there is one. [why] goes to the log; [misfit] when the plan itself was no use. */
    private fun dropEarly(e: Early?, why: String, misfit: Boolean = false) {
        if (e == null) return
        e.job?.cancel()
        // Only a request that was really sent counts against early planning.
        if (misfit && e.screen != null) gate.thrownAway()
        log("Early plan dropped, nothing was done on it: $why")
    }

    /** Whether the early plan for the sentence that just came can go with it. */
    private fun checkEarly(heard: String, ear: SecondEar?): Early? {
        val e = early ?: return null
        early = null
        if (ear == null || ear.sentence != e.sentence) {
            dropEarly(e, "something else came first")
            return null
        }
        e.answeredAt = now()
        e.checked = ear.answered
        e.heard = heard
        e.right = if (ear.answered) SameWords.matching(heard, ear) else e.lines.indices.toSet()
        e.exact = e.right.filter { SameWords.same(heard, e.lines[it]) }.toSet()
        if (e.right.isEmpty()) {
            val claim = if (ear.sameAs > 0) " (it takes guess ${ear.sameAs} for the same, but the sounds differ)" else ""
            dropEarly(e, "Gemini heard other words than the phone$claim, so planning again", misfit = true)
            return null
        }
        return e
    }

    fun onHeard(text: String, final: Boolean, alsoHeard: List<String> = emptyList(), ear: SecondEar? = null) {
        if (!final) {
            if (!missesName(listOf(text))) hear(unaddressed(text), final = false, alsoHeard)
            return
        }
        if (ear != null && beingChecked.remove(ear.sentence)) {
            gate.heard(ear, together = early?.sentence == ear.sentence)?.let(log)
        }
        val answer = ear?.let { answering.remove(it.sentence) }
        spokenIn(ear) {
            if (asking != null && answered(text.trim(), alsoHeard, ear, answer)) return@spokenIn
            answer?.job?.cancel()
            if (text.isNotBlank()) calledAt = null
            if (ear?.afterthought == true) {
                val m = mission?.takeIf { !it.cancelled && it.endedAt != null && running == null }
                if (m == null) log("Ignored: something else has started since") else {
                    log("Taken as a correction of the task that just ended")
                    m.afterthought = true
                    m.overSince = m.endedAt
                    heardLine(text.trim(), linesFor(text, m.lines))
                    begin(text.trim(), final = true)
                }
                tick()
                return@spokenIn
            }
            // The user is plainly talking to it now, so what they said before was meant for it too.
            if (text.isNotBlank()) mission?.afterthought = false
            if (called(text, alsoHeard, ear)) return@spokenIn
            offered = checkEarly(text, ear)
            hear(unaddressed(text), final = true, alsoHeard.map(::unaddressed))
            dropEarly(offered, "it wasn't needed")
            offered = null
        }
    }

    /** Handles a sentence with what [ear] knows of it: its language, and the guesses for it when Gemini gave no words. */
    private fun spokenIn(ear: SecondEar?, handle: () -> Unit) {
        nextTelugu = ear?.telugu == true
        nextGuesses = if (ear != null && !ear.answered && ear.lines.size > 1) ear.lines.map(::unaddressed) else emptyList()
        try {
            handle()
        } finally {
            nextTelugu = false
            nextGuesses = emptyList()
        }
    }

    private var nameFor: Pair<String, AgentName>? = null

    /** The agent's name, ready to look for in what is said. */
    private val named: AgentName?
        get() {
            val name = agentName()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return (nameFor?.takeIf { it.first == name } ?: (name to AgentName(name)).also { nameFor = it }).second
        }

    /** [line] without the agent's name, where the name only calls it. */
    fun unaddressed(line: String): String = named?.without(line) ?: line

    /** Whether [line] only calls the agent, going by what is being talked about now. */
    fun justMyName(line: String): Boolean {
        val name = named ?: return false
        if (live != null || asking != null) return false
        return !awaitsReply() && name.alone(line)
    }

    /** The task isn't over between the two of them: it waits for the user's part, for a correction, or for the answer to its question. */
    private fun awaitsReply(): Boolean {
        val m = mission ?: return false
        if (running != null || m.cancelled) return false
        val ended = m.endedAt ?: return false
        return resumable() === m || (m.waitingFix && now() - ended < FIX_WINDOW_MS) ||
            ((m.asksBack || m.answer?.trimEnd()?.endsWith("?") == true) && sinceSpoken(ended) < REPLY_WINDOW_MS)
    }

    /** How long the user has had to reply to what was said at [at]: the time Jarvis itself still spoke doesn't count. */
    private fun sinceSpoken(at: Long): Long = if (saying != null) 0 else now() - maxOf(at, quietSince)

    /** One of these ways of writing a sentence calls the agent by its name. */
    fun callsMe(lines: List<String>): Boolean = named?.let { name -> lines.any(name::calls) } == true

    /** Its name was called with nothing after it, so the next sentence is for it. */
    private var calledAt: Long? = null

    fun calledByName() {
        calledAt = now()
    }

    /** A command is being carried out without a task: closing the apps. */
    private var closing = false

    /** In the middle of something nobody has to say the name: a task runs, or waits for the user. */
    private fun inTheMiddle(lines: List<String>): Boolean =
        // A correction that isn't sure yet to be one opens nothing for other talk, but it can be stopped.
        (running != null && (mission?.afterthought != true || lines.any { QuickCommand.match(it) != null })) || asking != null || countingDown || holdOn || closing || live != null || beingChecked.isNotEmpty() || awaitsReply() ||
            calledAt?.let { sinceSpoken(it) < REPLY_WINDOW_MS } == true ||
            // Its voice can always be stopped.
            (saying != null && lines.any { QuickCommand.match(it).let { c -> c == QuickCommand.STOP || c == QuickCommand.QUIET } })

    /**
     * Whether these words need the name and none of them has it. Someone who gave the agent a name wants it
     * to start something only when called. Without a name this is never so.
     */
    fun missesName(lines: List<String>): Boolean {
        val name = named ?: return false
        return !inTheMiddle(lines) && lines.none(name::calls)
    }

    /**
     * Whether words without the name take up the task that has just ended: they come soon after it, the phone
     * isn't playing anything, and they share a word with it that says something. The app's name isn't
     * such a word: every video asks to be followed on one. With [now] false only the words are looked at.
     */
    fun aboutTheTask(lines: List<String>, now: Boolean): Boolean {
        val m = mission ?: return false
        if (named == null || m.cancelled || inTheMiddle(lines) || !missesName(lines)) return false
        if (now && (playing() || m.endedAt?.let { sinceSpoken(it) < AFTERTHOUGHT_MS } != true)) return false
        return Afterthought.about(m.goal(), lines.filter { Words.of(it).size <= AFTERTHOUGHT_WORDS }, appNames() + listOfNotNull(m.opened))
    }

    /**
     * Whether a finished sentence is for the agent. [lines] are the phone's ways of writing it, and
     * [byVoice] says that the name's own sound was in it. One that isn't is dropped here, on the phone.
     */
    fun heeds(lines: List<String>, byVoice: Boolean = false): Boolean {
        val name = named ?: return true
        if (missesName(lines) && !byVoice) {
            // How it began shows a name written down wrong, and no more of other people's talk than that.
            val began = lines.filter { it.isNotBlank() }.joinToString(" or ") { "\u201C${Words.of(it).take(2).joinToString(" ")}\u2026\u201D" }
            log("Ignored: \u201C${agentName()}\u201D wasn't said, and nothing was going on. It began $began")
            return false
        }
        if (byVoice && lines.none(name::calls)) log("Heard \u201C${agentName()}\u201D by its sound")
        calledAt = null
        return true
    }

    /**
     * The user only called the agent by its name: it answers at once and leaves everything as it is, a
     * running task too. False when they said more, or when the name may be the answer to a question
     * ("Who should I message?"), as a contact can have the same name.
     */
    private fun called(text: String, others: List<String>, ear: SecondEar?): Boolean {
        // With Gemini's words there is one text to go by. Without them either of the phone's two may have it.
        val heard = justMyName(text) || (ear?.answered != true && !needsNoBrain(text) && others.any(::justMyName))
        if (!heard) return false
        if (countingDown) abandonCountdown()
        dropEarly(early, "you only called me")
        early = null
        val l = linesNow(text)
        val answer = l.called(userName())
        log("Heard: $text (my name)")
        say(answer, always = true)
        calledByName()
        release()
        tick()
        return true
    }

    private fun hear(text: String, final: Boolean, alsoHeard: List<String>) {
        val heard = if (final) shortCommand(text.trim()) else text.trim()
        if (final) nextAlso = alsoHeard.filter { !Words.same(it, heard) }.take(3)
        if (final && !speaksTelugu && !toldNoTelugu && (Telugu.has(heard) || nextTelugu)) {
            toldNoTelugu = true
            say("This phone has no Telugu voice, so I'll answer in English.")
        }
        if (asking != null) {
            // Only a whole sentence answers: "yes" can't be judged from its first sound.
            return
        } else if (countingDown) {
            abandonCountdown()
        }
        linger?.cancel()
        linger = null
        val bound = live?.takeIf { it === mission && !it.cancelled }
        val said = if (bound != null) Utterance.join(bound.lead, heard) else heard

        if (!final) {
            if (heard.isEmpty()) return
            if (bound != null) {
                bound.hearing = said
            } else {
                // "Stop…", "wait…", "not that…" while a task runs: freeze it until the sentence is complete.
                if (running != null && ShortWords.startsAHold(heard)) hushNow(MAX_HUSH_MS)
                // Only "open X…" can act before the sentence ends, so only that starts early:
                // asking the AI about anything else mid-sentence costs time and does nothing.
                // Not while an earlier sentence is still being checked: that one comes first.
                if (beingChecked.isEmpty() && Words.of(heard).size >= MIN_WORDS_TO_START && startsWithOpen(heard) && QuickCommand.match(heard) == null &&
                    !StatusQuestion.matches(heard) && !Utterance.startsAsQuestion(heard)
                ) {
                    begin(heard, final = false)
                }
            }
            tick()
            return
        }

        live = null
        if (bound == null && ShortWords.onlyFiller(heard)) {
            // "Uh", "okay", "hmm": nothing to do, and the work carries on.
            log("Ignored: $heard")
            release()
            tick()
            return
        }
        sentence(heard, said, bound, typed = false)
        tick()
    }

    /**
     * A lone word the speech model got wrong: taken as the short command it sounds like, when
     * the word means nothing here (not a command, not a yes or no, not an app on the phone).
     */
    private fun shortCommand(heard: String): String {
        val paused = resumable() != null
        // With no word from Gemini, "carry on" can stand in the other model's line, or be cut off at its end.
        if (paused && asking == null) nextGuesses.firstOrNull { QuickCommand.match(it) == null && QuickCommand.begun(it) == QuickCommand.RESUME }?.let { line ->
            log("Heard \u201C$line\u201D as the start of \u201Ccarry on\u201D")
            return QuickCommand.CARRY_ON
        }
        if (paused && asking == null) nextGuesses.firstOrNull { QuickCommand.match(it) == QuickCommand.RESUME }?.let { return it }
        val expected = ShortWords.expected(asking = asking != null, paused = paused)
        val apps = appList.orEmpty()
        val meant = ShortWords.soundsLike(heard, expected) { word ->
            QuickCommand.match(word) != null || Consent.parse(word) != null ||
                (apps.isNotEmpty() && AppMatch.find(word, apps) is AppMatch.Result.Found)
        } ?: return heard
        log("Heard \u201C$heard\u201D as one unclear word, taken as \u201C$meant\u201D")
        return meant
    }

    /** A command typed instead of spoken. It is always a whole sentence and needs no guessing. */
    fun onTyped(text: String) {
        if (text.isBlank() || (asking == null && called(text.trim(), emptyList(), null))) return
        val typed = if (asking == null) unaddressed(text.trim()) else text.trim()
        dropEarly(early, "a typed command came first")
        early = null
        if (asking != null) {
            if (answered(typed, emptyList(), null, null, typed = true)) return
        } else if (countingDown) {
            abandonCountdown()
        }
        linger?.cancel()
        linger = null
        live = null
        nextAlso = emptyList()
        sentence(typed, typed, null, typed = true)
        tick()
    }

    /** A finished sentence, heard or typed: a command, a question, or a task. */
    private fun sentence(heard: String, said: String, bound: Mission?, typed: Boolean) {
        val command = if (bound == null || bound.lead.isEmpty()) QuickCommand.match(heard) else null
        when {
            command != null -> quick(command, heard)
            heard.isEmpty() -> {
                if (bound != null) settle(bound) else release()
            }
            bound == null && StatusQuestion.matches(heard) -> {
                answerStatus(heard)
                release()
            }
            // Its word list is English: "Ravi to" is a whole phrase in Telugu ("with Ravi").
            // The other model's line can be the one that was said, so both have to stop short.
            !typed && !nextTelugu && Utterance.unfinished(said) && nextGuesses.all(Utterance::unfinished) -> hold(bound, said)
            bound != null -> {
                heardLine(said, linesFor(said, bound.lines))
                bound.hearing = said
                bound.lines = linesFor(said, bound.lines)
                bound.guesses = if (typed || nextGuesses.size < 2) emptyList() else nextGuesses.map { Utterance.join(bound.lead, it) }
                bound.lead = ""
                bound.final = true
                bound.alsoHeard = nextAlso
                // A fresh "open X and search for Y" that started early can still take the quick path.
                val fresh = bound.earlier.isEmpty() && bound.history.all { it.first is Move.Launch }
                val ask = if (fresh) FastPath.parse(said) else null
                if (ask != null) {
                    bound.fast = ask
                    start(bound)
                } else if (running == null) {
                    start(bound)
                }
            }
            else -> {
                heardLine(heard, linesFor(heard), typed)
                begin(heard, final = true, typed = typed)
            }
        }
    }

    /** What is being asked, for whoever has to make sense of the answer. Null when nothing is. */
    val question: Question? get() = asked?.takeIf { asking != null }?.let { Question(it.question, it.about, it.yesLabel, it.lines.noLabel) }

    private var saying: String? = null
    private var quietSince = -1_000_000L

    /** Jarvis's voice says [text] now, or has gone quiet. */
    fun voice(text: String?) {
        if (text == null) quietSince = now()
        saying = text
    }

    /** The step in plain English, with who it reaches. */
    private val Approval.about: String
        get() = summary + (to?.let { ", to $it" } ?: "") + (app?.let { ", in $it" } ?: "")

    /**
     * The user said or typed something while a step waits for their yes. The question stays open
     * until the meaning is known. False when it is another command altogether, which drops the step.
     */
    private fun answered(text: String, others: List<String>, ear: SecondEar?, by: Answering?, typed: Boolean = false): Boolean {
        val waiting = asking ?: return false
        // Gemini judged the sound itself: a lone odd word isn't turned into a yes by what it resembles.
        val heard = if (typed || ear?.means != null) text else shortCommand(text)
        if (heard.isEmpty()) return true
        // An answer to an earlier question can take this one back, but never approve it.
        val late = by != null && by.about !== waiting
        val others = if (ear?.answered == true) emptyList() else others
        val question = question ?: return false
        // The phone's own recognizer can't tell when a sentence began, so what comes right after the voice counts as over it.
        val over = !typed && (ear?.overVoice ?: (saying != null || now() - quietSince < VOICE_TAIL_MS))
        if (over && Echo.mightBe(heard, lastSaid)) {
            log("Ignored, it could be my own voice asking: $heard")
            return true
        }
        // A no in either line counts, unless the other line says yes: then only the sound can tell.
        val plain = question.settles(listOf(heard) + others)?.takeIf { it == Consent.Answer.NO || question.settles(heard) != null }
        val sure = when (plain) {
            Consent.Answer.YES -> Consent.Meaning.YES
            Consent.Answer.NO -> Consent.Meaning.NO
            null -> null
        }
        val lines = ear?.lines?.ifEmpty { null } ?: (listOf(heard) + others)
        when {
            sure != null -> {
                by?.job?.cancel()
                meant(sure, heard, lines, waiting, late, typed)
            }
            QuickCommand.match(heard) != null || FastPath.parse(heard) != null -> {
                by?.job?.cancel()
                abandonCountdown()
                return false
            }
            ShortWords.onlyFiller(heard) -> log("Ignored: $heard")
            // Nobody could be asked about the sound, but both phone models wrote the button's word, badly.
            !typed && !over && ear?.answered != true && question.soundsLikeYes(lines) -> {
                by?.job?.cancel()
                log("Both speech models came close to the button's word")
                meant(Consent.Meaning.YES, heard, lines, waiting, late, typed)
            }
            ear?.means != null -> {
                by?.job?.cancel()
                // The brain read the phone's lines in the meantime. If it found a change in them, a yes isn't
                // clear enough: the user's words go to the task, and the step as it then is is asked about.
                val torn = ear.means == Consent.Meaning.YES && by?.read == Consent.Meaning.CHANGE
                val means = if (torn) Consent.Meaning.CHANGE else ear.means.backed(question, lines + heard)
                meant(means.unlessOver(over), heard, listOf(heard), waiting, late, typed, sure = !torn)
            }
            else -> {
                val a = by ?: weigh(--typedAnswers, lines, waiting)
                weighing++
                scope.launch {
                    try {
                        val left = a.at + MEANING_WAIT_MS - now()
                        val read = withTimeoutOrNull(left.coerceAtLeast(1)) { a.meaning.await() } ?: Consent.Meaning.UNCLEAR
                        val meaning = read.backed(question, lines)
                        if (asking === waiting) spokenIn(ear) { meant(meaning.unlessOver(over), heard, lines, waiting, late, typed) }
                    } finally {
                        weighing--
                    }
                }
            }
        }
        return true
    }

    /** A yes that had to be worked out from words said over Jarvis's own voice isn't sure enough. */
    private fun Consent.Meaning.unlessOver(over: Boolean) = if (over && this == Consent.Meaning.YES) Consent.Meaning.UNCLEAR else this

    /** An AI's yes counts only when the words themselves bear it out. Otherwise the question is asked once more. */
    private fun Consent.Meaning.backed(question: Question, lines: List<String>): Consent.Meaning {
        if (this != Consent.Meaning.YES || question.backsAYes(lines)) return this
        log("Taken for a yes, but nothing in the words says so: not counted")
        return Consent.Meaning.UNCLEAR
    }

    /** Numbers for answers that came without one of their own, apart from the listener's. */
    private var typedAnswers = 0L

    /**
     * Asks the brain what an answer means, from the lines the phone wrote down, while Gemini listens
     * to the sound of it. Written lines can turn a yes into a no ("ఆ పంపు" came with "Aapam tu."), so
     * this counts only once Gemini has failed or gave no words, and is then there without more waiting.
     */
    private fun weigh(sentence: Long, lines: List<String>, about: CompletableDeferred<Boolean>): Answering {
        val a = Answering(about, now())
        val approval = asked
        a.job = scope.launch {
            val meaning = try {
                meaningOf(lines, approval)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                log("Couldn't work out the answer from the phone's words: ${e.message?.take(80)}")
                Consent.Meaning.UNCLEAR
            }
            a.read = meaning
            a.meaning.complete(meaning)
        }
        if (sentence > 0) answering[sentence] = a
        return a
    }

    private suspend fun meaningOf(lines: List<String>, approval: Approval?): Consent.Meaning {
        approval ?: return Consent.Meaning.UNCLEAR
        val nothing = Screen(0, 0, emptyList(), "", "", keyboard = false, jpeg = null, takenAt = 0)
        val request = PlanRequest("", speaking = false, history = emptyList(), screen = nothing, answer = AnswerCheck(approval.question, approval.about, lines))
        var meaning = Consent.Meaning.UNCLEAR
        gate.asked()
        planner.plan(request) { if (it is Move.Answered) meaning = it.means }
        return meaning
    }

    /** Acts on what the answer means. Only a yes to this very question lets the step run. */
    private fun meant(
        meaning: Consent.Meaning, heard: String, lines: List<String>, waiting: CompletableDeferred<Boolean>, late: Boolean, typed: Boolean,
        sure: Boolean = true,
    ) {
        val how = if (typed) "Typed" else "Heard"
        when (meaning) {
            Consent.Meaning.YES -> when {
                late -> log("Ignored, it answered an earlier question: $heard")
                else -> {
                    log("$how: $heard (yes)")
                    waiting.complete(true)
                }
            }
            Consent.Meaning.NO -> {
                log("$how: $heard (no)")
                waiting.complete(false)
            }
            Consent.Meaning.CHANGE -> {
                log("$how: $heard (not that: a change)")
                correct(heard, lines, waiting, typed, sure)
            }
            Consent.Meaning.UNCLEAR -> {
                log("$how: $heard (not clear, still waiting for an answer)")
                if (late || toldUnclear) return
                toldUnclear = true
                askUntil = now() + askTimeoutMs
                asked?.let { say(it.lines.didntCatch(it.yesLabel), always = true) }
            }
        }
    }

    /**
     * The user wants the step done another way: it's dropped, and their words go on as a correction of
     * the same task. When that isn't [sure], the very same step may be asked about once more.
     */
    private fun correct(heard: String, lines: List<String>, waiting: CompletableDeferred<Boolean>, typed: Boolean, sure: Boolean) {
        val m = mission
        val move = askedMove
        val step = asked?.let(::stepKey)
        if (asked?.risk == Risk.REMEMBER || m == null || move == null) {
            waiting.complete(false)
        } else {
            m.history.add(move to "not done: the user corrected it, do what their LATEST words say")
            abandonCountdown()
        }
        linger?.cancel()
        linger = null
        live = null
        nextAlso = lines.filter { !Words.same(it, heard) }.take(3)
        sentence(heard, heard, null, typed)
        if (m != null && mission === m && sure) m.corrected = step
        tick()
    }

    /** What a step does and to whom, to tell whether it is the same one again. */
    private fun stepKey(a: Approval) = "${a.summary} ${a.to.orEmpty()}"

    private fun heardLine(text: String, l: Lines, typed: Boolean = false) {
        val what = if (typed) "Typed" else "Heard"
        log("$what: $text")
        onStep(l.head(what), text)
    }

    /** The sentence stopped on a word that needs more after it: act on safe moves only and wait for the rest. */
    private fun hold(bound: Mission?, said: String) {
        log("Heard: $said (waiting for the rest)")
        val m = if (bound != null) {
            bound.hearing = said
            bound.lines = linesFor(said, bound.lines)
            bound.final = false
            bound
        } else {
            begin(said, final = false)
        }
        m.lead = said
        live = m
        linger = scope.launch {
            delay(LINGER_MS)
            if (m === mission && !m.cancelled && !m.final) {
                live = null
                settle(m)
                tick()
            }
        }
    }

    /** Nothing more is coming: treat what was heard as the whole sentence. */
    private fun settle(m: Mission) {
        val wasHeld = m.lead.isNotEmpty()
        m.lead = ""
        m.final = true
        if (wasHeld) {
            heardLine(m.hearing, m.lines)
            if (running == null && !m.cancelled && m === mission) start(m)
        }
    }

    private fun report(): MissionReport? = mission?.let {
        MissionReport(
            goal = it.goal(),
            running = running != null && !it.cancelled,
            lastStep = it.lastStep,
            result = it.answer ?: it.note,
            problem = it.problem ?: if (it.cancelled) "it was stopped" else null,
            typed = it.typed,
            opened = it.opened,
        )
    }

    // ---- barge-in ----

    /** The microphone heard a voice start. */
    fun onVoice() {
        // A voice alone doesn't pause the work any more: most of what's said while it works is
        // "uh", "okay" or a remark. The work pauses when the words start a stop or a correction.
    }

    /** Freezes the work; it opens again by itself after [ms] unless words or a command keep it closed. */
    private fun hushNow(ms: Long) {
        if (!hush.value) log("Listening: paused the work")
        hush.value = true
        show(AgentStatus.listening)
        hushTimer?.cancel()
        hushTimer = scope.launch {
            delay(ms)
            if (!holdOn) {
                hush.value = false
                log("Listening: no words heard, carrying on")
                // Only noise: don't let the same noise freeze the work again straight away.
                if (ms == VOICE_GRACE_MS) noiseQuietUntil = now() + NOISE_QUIET_MS
            }
        }
    }

    private fun release() {
        hushTimer?.cancel()
        hushTimer = null
        if (!holdOn) hush.value = false
    }

    private suspend fun awaitGate() {
        if (hush.value) hush.first { !it }
    }

    /** "What are you doing?" or "did you book it?": answered from what was done, without the model. */
    private fun answerStatus(heard: String) {
        heardLine(heard, EnglishLines)
        val missionAt = mission?.endedAt ?: if (running != null) now() else 0L
        val quick = quickResult?.takeIf { quickAt >= missionAt }
        val text = quick ?: StatusQuestion.answer(report(), heard)
        say(text)
        log("Answer: $text")
        onStep("Answered", text)
        show(AgentStatus(Phase.DONE, "Answer", text))
        if (running == null) {
            scope.launch {
                delay(ANSWER_HOLD_MS)
                if (running == null && lastStatus?.detail == text) show(AgentStatus.listening)
            }
        }
    }

    /** The No or Cancel button: drops the step that waits for a yes or counts down. */
    fun cancelCountdown() {
        val waiting = asking
        if (waiting != null) waiting.complete(false) else if (countingDown) halt(linesNow()) { cancelled }
    }

    /** The Send, Call or Yes button on the card that asks before a step. */
    fun approve() {
        asking?.complete(true)
    }

    /** The Carry on button: the user did their part of the task. */
    fun resume() {
        resumePaused("Carry on")
    }

    private fun resumable(): Mission? = mission?.takeIf { m ->
        val at = m.pausedAt
        at != null && !m.cancelled && running == null && now() - at < PAUSE_KEEP_MS
    }

    /** Picks up a task that handed a part over to the user. False when none is waiting. */
    private fun resumePaused(heard: String): Boolean {
        val m = resumable() ?: return false
        log("Command: $heard")
        onStep(m.lines.head("Carry on"), m.goalSteps.getOrNull(m.stepAt) ?: "")
        m.pausedAt = null
        m.earlier.add(m.hearing)
        m.hearing = (if (m.theirPart) "I've done my part. " else "") + "Carry on from where you stopped."
        m.newTry()
        // "Carry on" asks nothing, so stopping for the very same thing is a fair answer to it.
        m.saidTwice = true
        m.final = true
        m.endedAt = null
        m.answer = null
        m.problem = null
        m.problemShown = null
        m.waitingFix = false
        m.finishChecked = false
        m.heldAfter = null
        m.noteShown = null
        m.fast = null
        m.askOnly = false
        say(m.lines.carryingOn)
        start(m)
        return true
    }

    /** Stop means quit: cancel everything and end the session immediately. */
    fun stop() {
        shutdown()
        onQuit()
    }

    fun shutdown() {
        mission?.cancelled = true
        asking?.complete(false)
        asking = null
        asked = null
        countingDown = false
        running = null
        live = null
        linger?.cancel()
        linger = null
        dropEarly(early, "stopped")
        early = null
        job?.cancel()
        job = null
    }

    // ---- missions ----

    private fun begin(heard: String, final: Boolean, typed: Boolean = false): Mission {
        val current = mission
        val recentlyEnded = current != null && takesMore(current)
        val basis = if (offered != null) basis() else null
        val idle = running == null
        val question = final && (StatusQuestion.aboutTheAssistant(heard) || StatusQuestion.aboutMyRequests(heard))
        // A question about earlier work starts afresh, so the finished task shows in its EARLIER list
        // instead of the question being read as a change to that task.
        val asksAfresh = question && idle && current?.askOnly != true
        val amending = current != null && !current.cancelled && (running != null || recentlyEnded) && !asksAfresh
        val target = if (amending && current != null) {
            current.earlier.add(current.hearing)
            current.hearing = heard
            current.final = final
            current.heldOpen = null
            current.endedAt = null
            current.answer = null
            current.problem = null
            current.problemShown = null
            current.waitingFix = false
            current.asksBack = false
            current.finishChecked = false
            current.heldAfter = null
            current.pausedAt = null
            current.newTry()
            current.typedGoal = typed
            current.noteShown = null
            current.wrongSends = 0
            current.toldSent = false
            current.unnamed = null
            current.corrected = null
            // Two guesses and no word yet on which was said: the task keeps its language until the brain tells.
            if (nextGuesses.size < 2) current.lines = linesFor(heard, current.lines)
            current
        } else {
            Mission().also {
                it.hearing = heard
                it.final = final
                it.before = earlierTasks()
                it.typedGoal = typed
                it.lines = linesFor(heard)
                appList = null
                mission = it
            }
        }
        target.alsoHeard = if (final) nextAlso else emptyList()
        target.guesses = if (final && !typed) nextGuesses else emptyList()
        // "Earlier," or "after that" right after such a question goes with the question.
        val followsQuestion = amending && current?.askOnly == true && Words.of(heard).size <= 4
        target.askOnly = final && idle && (question || followsQuestion)
        target.fast = if (final && idle && !target.askOnly && !target.afterthought) FastPath.parse(heard) else null
        target.leadApp = if (final && idle && !target.askOnly && !target.afterthought && target.fast == null && target.history.isEmpty()) {
            FastPath.leadApp(heard)
        } else {
            null
        }
        if (!final) live = target
        val e = offered
        if (e != null && final && idle && e.basis == basis && !target.askOnly && target.fast == null && target.leadApp == null) {
            offered = null
            target.early = e
        }
        start(target)
        return target
    }

    /** A task that ended a moment ago, or waits for the user's part, takes what they say next as part of it. */
    private fun takesMore(m: Mission): Boolean {
        val window = if (m.waitingFix) FIX_WINDOW_MS else AMEND_WINDOW_MS
        if (m.afterthought) return true
        return m.endedAt?.let { now() - it < window } == true || resumable() === m
    }

    /** What the next sentence would add to, were it to come now with nothing running. */
    private fun basis(): Basis {
        val adds = mission?.takeIf { !it.cancelled && takesMore(it) }
        return Basis(adds, adds?.history?.size ?: 0, adds?.goal().orEmpty(), past.lastOrNull())
    }

    private fun start(m: Mission) {
        holdOn = false
        release()
        val token = ++runToken
        running = token
        replaceJob { run(m, token) }
    }

    private fun replaceJob(block: suspend () -> Unit) {
        val previous = job
        previous?.cancel()
        job = scope.launch {
            previous?.join()
            block()
        }
    }

    private fun halt(l: Lines, title: Lines.() -> String) {
        dropEarly(early, "stopped")
        early = null
        mission?.cancelled = true
        holdOn = false
        release()
        linger?.cancel()
        live = null
        running = null
        countingDown = false
        log(EnglishLines.title())
        replaceJob {
            show(AgentStatus(Phase.DONE, l.title()), l)
            delay(RESULT_HOLD_MS)
            show(AgentStatus.listening)
        }
    }

    private fun abandonCountdown() {
        asking = null
        asked = null
        askedMove = null
        countingDown = false
        running = null
        mission?.endedAt = now()
        log("Cancelled the sensitive step")
        val l = linesNow()
        replaceJob {
            show(AgentStatus(Phase.DONE, l.cancelled), l)
            delay(RESULT_HOLD_MS)
            show(AgentStatus.listening)
        }
    }

    private fun quick(command: QuickCommand, heard: String) {
        val l = linesNow(heard)
        when (command) {
            QuickCommand.STOP -> {
                log("Command: $heard")
                stop()
                return
            }
            QuickCommand.QUIET -> {
                log("Command: $heard")
                say(l.quietNow)
                talking = false
                return
            }
            QuickCommand.TALK -> {
                log("Command: $heard")
                talking = true
                lastSaid = ""
                say(l.talkNow)
                return
            }
            QuickCommand.WAIT -> {
                log("Command: $heard")
                if (running != null) {
                    say(l.waitingAloud)
                    holdOn = true
                    hushNow(Long.MAX_VALUE)
                    show(AgentStatus(Phase.LISTENING, l.waiting, l.waitingHint), l)
                }
                return
            }
            QuickCommand.RESUME -> {
                if (holdOn) {
                    log("Command: $heard")
                    holdOn = false
                    say(l.carryingOn)
                    release()
                } else if (!Echo.isEcho(heard, lastSaid) && resumePaused(heard)) {
                    return
                } else if (Words.of(heard).let { w -> w.size <= 3 && w.any { it == "done" || it == "finished" } }) {
                    // "Done?" with nothing waiting for the user: they're asking whether it's done.
                    answerStatus(heard)
                    if (running == null) release()
                } else {
                    heardLine(heard, linesFor(heard))
                    begin(heard, final = true)
                }
                return
            }
            QuickCommand.NO -> {
                log("Command: $heard")
                holdOn = false
                release()
                val m = mission
                val recent = m?.endedAt?.let { now() - it < FIX_WINDOW_MS } == true
                if (m != null && !m.cancelled && (running != null || recent)) {
                    m.waitingFix = true
                    m.endedAt = now()
                    running = null
                    say(l.insteadAloud)
                    replaceJob {
                        show(AgentStatus(Phase.LISTENING, l.okay, l.instead), l)
                    }
                }
                return
            }
            else -> Unit
        }
        holdOn = false
        release()
        mission?.cancelled = true
        live = null
        running = null
        countingDown = false
        val move = when (command) {
            QuickCommand.HOME -> Move.Home
            QuickCommand.BACK -> Move.Back
            QuickCommand.SCROLL_DOWN -> Move.Scroll(Dir.DOWN)
            QuickCommand.SCROLL_UP -> Move.Scroll(Dir.UP)
            else -> null
        }
        log("Command: $heard")
        if (command == QuickCommand.CLOSE_ALL) {
            replaceJob { whileClosing { closeAll(heard, l) } }
            return
        }
        if (command == QuickCommand.CLOSE_APP) {
            replaceJob { whileClosing { closeApp(heard, l) } }
            return
        }
        if (move == null) return
        replaceJob {
            show(AgentStatus(Phase.ACTING, l.label(move), heard), l)
            try {
                phone.perform(move, phone.capture(includeImage = false))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                show(couldnt(e, l), l)
            }
            delay(RESULT_HOLD_MS)
            show(AgentStatus.listening)
        }
    }

    /** The phone's own reason is in English, so a Telugu command shows only that it didn't work. */
    private fun couldnt(e: Exception, l: Lines): AgentStatus {
        log("${EnglishLines.couldnt}: ${e.message}")
        return AgentStatus(Phase.ERROR, l.couldnt, if (l.telugu) "" else e.message ?: "")
    }

    private suspend fun whileClosing(work: suspend () -> Unit) {
        closing = true
        try {
            work()
        } finally {
            closing = false
        }
    }

    /** "Close everything": the recent apps screen, then its Clear all button (with the countdown), then home. */
    private suspend fun closeAll(heard: String, l: Lines) {
        show(AgentStatus(Phase.ACTING, l.closingApps, heard), l)
        var result: Lines.() -> String = { wentHome }
        var closed = false
        try {
            phone.perform(Move.Recents, phone.capture(includeImage = false))
            phone.waitQuiet()
            val recents = phone.capture(includeImage = false)
            val clear = RecentsScreen.clearAll(recents)
            if (clear != null) {
                val tap = Move.Tap(clear.id)
                Guard.review(tap, recents)?.let { confirm(it.copy(lines = l)) }
                phone.perform(tap, recents)
                result = { closedAll }
                closed = true
                phone.waitQuiet()
            } else {
                log("No Clear all button on the recent apps screen. It showed: ${RecentsScreen.describe(recents)}")
                // Some phones have no button that the screen reader can see: swipe the cards away one by one.
                confirm(Approval(Risk.DESTROY, l.closeAllTarget, app = l.recentApps, lines = l))
                val swiped = phone.dismissRecentCards(selfPkg, MAX_CARDS)
                log("Swiped away $swiped app cards")
                if (swiped > 0) {
                    result = { closed(swiped) }
                    closed = true
                }
            }
            phone.perform(Move.Home, phone.capture(includeImage = false))
            fun Lines.aloud() = if (closed) "${result()}." else couldntClose
            say(l.aloud())
            quickDone((if (closed) "Yes. " else "No. ") + EnglishLines.aloud())
            log("Done: ${EnglishLines.result()}")
            onStep(l.head("Done"), l.result())
            show(AgentStatus(Phase.DONE, l.doneTitle, l.result()), l)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Declined) {
            say(if (e.timedOut) l.leftOpenNoAnswer else l.leftOpenAloud)
            show(AgentStatus(Phase.DONE, l.leftOpen), l)
        } catch (e: Exception) {
            show(couldnt(e, l), l)
        }
        delay(RESULT_HOLD_MS)
        show(AgentStatus.listening)
    }

    /** "Close it": closes the app in front through the recent apps screen, never Jarvis itself. */
    private suspend fun closeApp(heard: String, l: Lines) {
        show(AgentStatus(Phase.ACTING, l.closingTheApp, heard), l)
        try {
            phone.closeFrontApp(selfPkg)
            say(l.closedOne)
            quickDone("Yes, I closed the app.")
            log("Done: Closed the app")
            onStep(l.head("Done"), l.closedTheApp)
            show(AgentStatus(Phase.DONE, l.doneTitle, l.closedTheApp), l)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            show(couldnt(e, l), l)
        }
        delay(RESULT_HOLD_MS)
        show(AgentStatus.listening)
    }

    /** One line about a task for the model's EARLIER list. */
    private fun summary(m: Mission): String {
        val said = (m.earlier + m.hearing).filter { it.isNotBlank() }.joinToString(" / ") { it.trim() }.take(200)
        val did = m.steps.takeLast(6).joinToString(", ").ifEmpty { "nothing on screen" }
        val result = (m.answer ?: m.note).takeIf { it.isNotBlank() }?.let { "; result: ${it.take(100)}" }.orEmpty()
        val problem = m.problem?.let { "; problem: ${it.take(80)}" }.orEmpty()
        return "the user said \u201C$said\u201D; you did: $did$result$problem"
    }

    private fun remembered(m: Mission) {
        past.removeAll { it.mission === m }
        // A question about earlier work is not itself a request to list later.
        if (m.askOnly) return
        past.addLast(Past(m, summary(m), now()))
        while (past.size > EARLIER_MAX) past.removeFirst()
    }

    private fun earlierTasks(): List<String> {
        val t = now()
        return past.filter { t - it.at <= EARLIER_KEEP_MS }.takeLast(EARLIER_MAX).mapIndexed { i, p ->
            val mins = (t - p.at) / 60_000
            "${i + 1}. (${if (mins < 1) "just now" else "$mins min ago"}) ${p.text}"
        }
    }

    private suspend fun run(m: Mission, token: Int) {
        var finished = false
        try {
            try {
                fly(m)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw if (m.afterthought && e !is NotAboutIt) NotAboutIt("it couldn't be checked (${e.message})") else e
            }
            if (m.afterthought) throw NotAboutIt()
            finished = true
            val result = m.answer ?: m.note
            m.told(result)
            m.stoppedWith = null
            val parts = m.goalSteps.size
            if (m.answer == null) say(if (parts > 1) m.lines.doneAll(parts) else m.lines.done)
            log("Done" + if (result.isNotEmpty()) ": $result" else "")
            onStep(m.lines.head("Done"), m.result())
            show(AgentStatus(Phase.DONE, m.lines.doneTitle, m.result()), m.lines)
        } catch (e: CancellationException) {
            throw e
        } catch (e: NotAboutIt) {
            // As if it had never been said: no word, and the task stays as it ended.
            log("Ignored: ${e.message}")
            m.hearing = m.earlier.removeLastOrNull() ?: m.hearing
            m.turns.indexOfLast { it.byUser }.takeIf { it >= 0 }?.let { m.turns.removeAt(it) }
        } catch (e: HandBack) {
            val text = e.message ?: ""
            m.problem = "it needs you: $text"
            m.pausedAt = now()
            m.theirPart = e.theirPart
            m.told(text)
            m.stoppedWith = text
            // No "carry on" or "done" in it: Jarvis's own voice must not pick the task up again.
            say(m.lines.yourTurnAloud(e.shown))
            log("Your turn: $text")
            onStep(m.lines.head("Your turn"), e.shown)
            show(AgentStatus(Phase.DONE, m.lines.yourTurn, e.shown, canResume = true, checklist = checklist(m)), m.lines)
        } catch (e: Declined) {
            val what = e.approval.summary
            m.problem = if (e.timedOut) "no answer to: $what" else "the user said no to: $what"
            if (m.lines.telugu) m.problemShown = if (e.timedOut) m.lines.noAnswer else m.lines.notDone
            // After a no, the next sentence is taken as a fix to this task ("send it to Ravi instead").
            m.waitingFix = !e.timedOut
            say(if (e.timedOut) m.lines.noAnswerAloud else m.lines.notDoneAloud)
            log("Not done: $what")
            onStep(m.lines.head("Not done"), e.approval.shown)
            show(AgentStatus(Phase.DONE, if (e.timedOut) m.lines.noAnswer else m.lines.notDone, e.approval.shown), m.lines)
        } catch (e: Halt) {
            m.asksBack = e.title == EnglishLines.gaveUp
            say(if (e.title == EnglishLines.gaveUp) m.lines.gaveUpAloud else e.shown)
            fail(m, e.title, e.message ?: "", e.shownTitle, e.shown)
        } catch (e: PlannerException) {
            val why = e.message.orEmpty()
            say(m.lines.brainProblem(why))
            fail(m, EnglishLines.brainTrouble, why, m.lines.brainTrouble, m.lines.brainProblem(why))
            if (why.contains("today's free")) {
                // No paid brain to carry on: the card says when Google resets, with Open Settings to add a key.
                show(
                    AgentStatus(
                        Phase.ERROR, m.lines.dayLimitTitle, m.lines.dayLimitDetail(why.substringAfter("resets it at ").trim()),
                        opensSettings = true,
                    ),
                    m.lines,
                )
            }
        } catch (e: PhoneException) {
            say(m.lines.phoneRefused)
            fail(m, EnglishLines.phoneTrouble, e.message ?: "", m.lines.phoneTrouble, m.lines.phoneRefused)
        } catch (e: Exception) {
            say(m.lines.somethingWrongAloud)
            fail(m, EnglishLines.somethingWrong, e.message ?: e.javaClass.simpleName, m.lines.somethingWrong, "")
        } finally {
            m.early?.job?.cancel()
            m.early = null
            if (running == token) {
                running = null
                if (mission === m) m.endedAt = m.overSince ?: now()
            }
            if (m.afterthought) m.afterthought = false else remembered(m)
            m.overSince = null
        }
        if (m.pausedAt == null) reportGoal(m, finished)
        if (finished) offerToRemember(m)
        delay(RESULT_HOLD_MS)
        if (m.pausedAt == null) {
            show(AgentStatus.listening)
            return
        }
        // The "your turn" card stays until the user carries on, says something else, or it's too late.
        delay(PAUSE_KEEP_MS)
        if (m.pausedAt != null && mission === m) {
            m.pausedAt = null
            log("Stopped waiting for your part of the task")
            show(AgentStatus.listening)
        }
    }

    /** Each step of the goal and whether it's done, for the "your turn" card and the report. */
    private fun checklist(m: Mission): List<Pair<String, Boolean>> =
        m.goalSteps.mapIndexed { i, step -> step to (i < m.stepAt) }

    /** A goal with several steps ended: tell the user how far it got, even when they've left the app. */
    private fun reportGoal(m: Mission, finished: Boolean) {
        val total = m.goalSteps.size
        if (total < 2 || m.cancelled) return
        val done = if (finished) total else m.stepAt.coerceAtMost(total)
        fun Lines.title() = if (finished) goalDone(total) else goalStopped(done + 1, total)
        val lines = m.goalSteps.mapIndexed { i, step -> (if (i < done) "\u2713 " else "\u25CB ") + step }
        log("${EnglishLines.title()}. ${lines.joinToString("; ")}")
        onGoalEnd(m.lines.title(), lines + listOfNotNull((m.problemShown ?: m.problem)?.let(m.lines::goalWhy)))
    }

    /** Offers to keep one thing learned during the task. Nothing is kept without the user's yes. */
    private suspend fun offerToRemember(m: Mission) {
        val fact = m.proposals.firstOrNull() ?: return
        m.proposals.clear()
        if (!memory.learning || m.cancelled || mission !== m) return
        delay(RESULT_HOLD_MS)
        val yes = ask(Approval(Risk.REMEMBER, fact.line, body = fact.line, lines = m.lines), REMEMBER_ASK_MS)
        if (yes == true && memory.keep(fact)) {
            say(m.lines.willRemember)
            log("Remembered: ${fact.line}")
            onStep(m.lines.head("Remembered"), fact.line)
            show(AgentStatus(Phase.DONE, m.lines.head("Remembered"), fact.line), m.lines)
        } else {
            show(AgentStatus.listening)
        }
    }

    /** [title] and [detail] are for the log. A Telugu task shows its own words for them, an English one shows the detail. */
    private fun fail(m: Mission, title: String, detail: String, shownTitle: String, shown: String) {
        val line = detail.lineSequence().firstOrNull().orEmpty().take(120)
        m.problem = line.ifEmpty { title }
        m.told("$title: $line")
        log("$title: $line")
        val told = if (m.lines.telugu) shown else line
        if (m.lines.telugu) m.problemShown = told.ifEmpty { shownTitle }
        onStep(m.lines.head("Problem"), told.ifEmpty { shownTitle })
        show(AgentStatus(Phase.ERROR, shownTitle, told), m.lines)
    }

    private suspend fun fly(m: Mission) {
        val budget = Budget()
        m.actedAt = now()
        m.fast?.let { ask ->
            m.fast = null
            if (quickPath(m, ask, budget)) return
        }
        m.leadApp?.let { app ->
            m.leadApp = null
            openFirst(m, app, budget)
        }
        var rounds = 0
        var totalRounds = 0
        var earlyRounds = 0
        var stuck = 0
        var lastHistory = m.history.size
        /** For each exact screen, what was done the earlier times the mission was on it. */
        val fromHere = mutableListOf<Pair<Screen, MutableList<String>>>()
        var doneChecked = false
        var lastScreen: Screen? = null
        var lastHiddenNote: String? = null
        var hidden = 0
        val trail = Trail()
        while (true) {
            if (rounds >= MAX_ROUNDS) {
                val done = m.steps.takeLast(3)
                log("No finish after $MAX_ROUNDS rounds, so I stopped")
                val shown = m.stepsShown.takeLast(3)
                throw HandBack(EnglishLines.triedTooOften(MAX_ROUNDS, done), m.lines.triedTooOften(MAX_ROUNDS, shown))
            }
            if (totalRounds >= MAX_GOAL_ROUNDS) throw m.gaveUp("No result after $MAX_GOAL_ROUNDS tries in all")
            if (!m.final && earlyRounds >= MAX_EARLY_ROUNDS) {
                while (!m.final) awaitSpeech()
            }
            awaitGate()
            // Still saying "open…" after the model chose the app: no new question to the model. Each new
            // set of words still counts as an early round, so the app opens at the same point as before.
            var reuse: Move.Launch? = null
            val held = m.heldOpen
            if (held != null) {
                if (m.final || !startsWithOpen(m.hearing)) {
                    m.heldOpen = null
                } else if (allowedWhileSpeaking(held, m.hearing)) {
                    m.heldOpen = null
                    reuse = held
                } else {
                    earlyRounds++
                    val asked = m.hearing
                    log("Still hearing \u201C$asked\u201D: kept ${held.app}, no new model call")
                    awaitChangeFrom(m, asked)
                    continue
                }
            }
            val began = now()
            phone.waitQuiet()
            val settled = now()
            var screen = phone.capture(includeImage = false)
            val speaking = !m.final
            // The picture comes first: on an app that hides its views it's the only way to tell its pages apart.
            if (wantsImage(screen, m)) phone.shot()?.let { (jpeg, look) -> screen = screen.withImage(jpeg, look) }
            screen.hiddenNote?.takeIf { it != lastHiddenNote }?.let {
                lastHiddenNote = it
                log("Screen shows little to accessibility: $it" + (screen.jpeg?.let { j -> "; screenshot ${j.size / 1024} KB" } ?: ""))
            }
            val last = lastScreen
            // The user went home or closed the app themselves: pause and ask, don't open it again.
            if (last != null && !speaking && userLeft(m, last, screen, lastHistory)) {
                log("You left ${last.appLabel} yourself, so I paused")
                throw m.handBack { youLeft }
            }
            if (last != null && !speaking) {
                if (screen.samePlace(last)) {
                    markNothingChanged(m, lastHistory)
                    stuck++
                    m.stuckRounds = stuck
                    if (stuck >= MAX_STUCK_ROUNDS) {
                        throw m.handBack { notChanging }
                    }
                } else {
                    stuck = 0
                    m.stuckRounds = 0
                }
            }
            // A step that changed nothing: this round looks at the picture too.
            if (stuck > 0 && screen.jpeg == null) phone.shot()?.let { (jpeg, look) -> screen = screen.withImage(jpeg, look) }
            hidden = if (screen.namedCount < 2) hidden + 1 else 0
            if (hidden >= MAX_HIDDEN_ROUNDS && !speaking) {
                throw m.handBack { hiddenScreen }
            }
            val before = if (speaking) null else fromHere.firstOrNull { it.first.samePlace(screen) }?.second
            // Back on a screen that looks the same after steps that worked: a camera after a photo, a chat
            // after a message. That can be "done", not a circle, so the model is asked once before giving up.
            var doneCheck = false
            if (before != null && before.size >= MAX_VISITS - 1) {
                if (doneChecked || !lastStepWorked(m)) {
                    // Stopped short of a message it had wrong: say what is missing rather than that it gave up.
                    if (m.wrongSends > 0) throw m.handBack { whatsMissing(Risk.SEND) }
                    // Nothing left but to send the same message once more: it went, so that is the result.
                    m.sent.values.lastOrNull()?.takeIf { m.toldSent }?.let { (went, shown) ->
                        m.note = went
                        m.noteShown = shown
                        return
                    }
                    throw m.gaveUp("I kept coming back to the same screen")
                }
                doneChecked = true
                doneCheck = true
                log("Same screen after a step that worked: asking whether the task is done")
            } else if (stuck >= 1 && !doneChecked && lastStepWorked(m)) {
                doneChecked = true
                doneCheck = true
                log("Screen unchanged after a step that worked: asking whether the task is done")
            }
            val read = now()
            if (Guard.handBack(screen)) throw HandBack(EnglishLines.pin, m.lines.pin, theirPart = true)
            val askedWith = m.hearing
            rounds++
            totalRounds++
            if (speaking) earlyRounds++
            show(AgentStatus(Phase.THINKING, m.lines.thinking, m.hearing), m.lines)
            lastScreen = screen.withImage(null)
            lastHistory = m.history.size
            val timing = Timing(rounds, settled - began, read - settled, read)
            val historyAt = m.history.size
            val fits = !speaking && stuck == 0 && !doneCheck && before == null
            val ready = m.early?.let { m.early = null; takeEarly(it, m, screen, fits) }
            val ahead = m.ahead?.takeIf { fits && ready == null && reuse == null && screen.jpeg == null && it.screen.pkg == screen.pkg && !Landing.arrived(it.screen, screen) }
            if (ahead == null) m.ahead?.job?.cancel()
            m.ahead = null
            val page = pageLine(screen, last, m)
            m.touched.clear()
            m.roundFrom = m.history.size
            if (!speaking) trail.at(screen)?.let { name ->
                if (name !in m.left) m.left.add(name)
                log("Back from what it had opened: ${m.left.size} so far")
            }
            val end = round(m, screen, speaking, budget, timing, before?.lastOrNull(), doneCheck, reuse, ready, ahead)
            if (end == RoundEnd.PAGE_CAME) {
                // Nothing was done, so it doesn't count: the page only came up while the brain was thinking.
                rounds--
                totalRounds--
            }
            log(timing.line(now(), page, m.touched) + (if (reuse != null) " (no model call)" else (planner.lastTiming?.let { " ($it)" } ?: "")) +
                (if (ready != null) " (planned while Gemini listened)" else "") +
                (if (ahead != null) " (planned as the page came up)" else "") +
                (if (end == RoundEnd.PAGE_CAME) ". The page came up only then, so that plan was dropped" else ""))
            if (!speaking) {
                m.history.drop(historyAt).lastOrNull { acts(it.first) }?.let { (move, outcome) ->
                    trail.tapped(m.tapped?.takeIf { outcome.startsWith("ok") && it.first == move }?.let { (tap, on) -> on.targetOf(tap)?.name.orEmpty() }.orEmpty())
                }
                val did = m.history.drop(historyAt).filter { acts(it.first) }.joinToString(", ") { MoveCodec.encode(it.first) }
                // A round that only waited or answered isn't a circle: the stuck check covers those.
                if (did.isNotEmpty()) {
                    val seen = fromHere.firstOrNull { it.first.samePlace(screen) }
                    if (seen != null) seen.second.add(did) else fromHere.add(screen.withImage(null) to mutableListOf(did))
                }
            }
            when (end) {
                RoundEnd.FINISHED -> return
                RoundEnd.STEP_DONE -> {
                    // A new step starts fresh: its own tries, moves and screens.
                    rounds = 0
                    stuck = 0
                    lastScreen = null
                    fromHere.clear()
                    doneChecked = false
                    budget.moves = 0
                }
                RoundEnd.LOOK_AGAIN, RoundEnd.PAGE_CAME -> Unit
                // Only its words were sent back: that the screen is the same says nothing.
                RoundEnd.THINK_AGAIN -> lastScreen = null
                RoundEnd.WAIT_FOR_SPEECH -> {
                    lastScreen = null
                    awaitChangeFrom(m, askedWith)
                }
            }
        }
    }

    /**
     * "Order me something on Swiggy": Swiggy opens straight away, without waiting for the model to
     * say so. Only an app that is surely installed, and only when it isn't already in front.
     */
    private suspend fun openFirst(m: Mission, name: String, budget: Budget) {
        val apps = appList ?: phone.installedApps().also { appList = it }
        val found = AppMatch.find(name, apps) as? AppMatch.Result.Found ?: return
        val screen = try {
            phone.capture(includeImage = false)
        } catch (e: PhoneException) {
            return
        }
        if (screen.pkgs.contains(found.app.pkg)) return
        val move = Move.Launch(found.app.label)
        log("Quick: opening ${found.app.label} first")
        if (carryOut(move, m, screen, budget)) land(m, screen, move)
    }

    /** "Open X" or "search for Y on X" without the model. False when it didn't work, so the model takes over. */
    private suspend fun quickPath(m: Mission, ask: FastPath.Ask, budget: Budget): Boolean {
        val started = now()
        val name = when (ask) {
            is FastPath.Ask.Open -> ask.app
            is FastPath.Ask.Search -> ask.app
        }
        val apps = appList ?: phone.installedApps().also { appList = it }
        val found = if (apps.isEmpty()) null else AppMatch.find(name, apps)
        if (found != null && found !is AppMatch.Result.Found) otherGuess(m, apps)?.let { (said, other) ->
            log("Quick path: \u201C$name\u201D isn't an app on this phone, but the other guess, \u201C$said\u201D, names one")
            m.alsoHeard = listOf(m.hearing)
            m.hearing = said
            return quickPath(m, other, budget)
        }
        if (found != null && found !is AppMatch.Result.Found) {
            log("Quick path: \u201C$name\u201D isn't an app on this phone, asking the model")
            return false
        }
        // An app named in Telugu script goes on by its real label.
        val label = (found as? AppMatch.Result.Found)?.app?.label?.takeIf { Telugu.has(name) } ?: name
        val move = when (ask) {
            is FastPath.Ask.Open -> Move.Launch(label)
            is FastPath.Ask.Search -> Move.Search(label, ask.query)
        }
        log("Quick: ${MoveCodec.encode(move)}")
        show(AgentStatus(Phase.ACTING, m.lines.label(move), m.hearing), m.lines)
        val screen = try {
            phone.capture(includeImage = false)
        } catch (e: PhoneException) {
            return false
        }
        val ok = carryOut(move, m, screen, budget)
        log("Quick path: ${if (ok) "done" else "didn't work, asking the model"} in ${secs(now() - started)}")
        if (!ok) return false
        fun Lines.did() = when (ask) {
            is FastPath.Ask.Open -> opened(label)
            is FastPath.Ask.Search -> searched(label, ask.query)
        }
        m.note = EnglishLines.did()
        m.noteShown = m.lines.did()
        return true
    }

    /**
     * The same sentence as the other speech model wrote it, when it asks for an app that is on this phone.
     * One model knows only English and the other only Telugu, so the app's name can be right in just one.
     */
    private fun otherGuess(m: Mission, apps: List<AppMatch.App>): Pair<String, FastPath.Ask>? {
        val fits = m.alsoHeard.mapNotNull { said ->
            val ask = FastPath.parse(said) ?: return@mapNotNull null
            val name = if (ask is FastPath.Ask.Open) ask.app else (ask as FastPath.Ask.Search).app
            (AppMatch.find(name, apps) as? AppMatch.Result.Found)?.let { Triple(it.app.pkg, said, ask) }
        }
        return fits.takeIf { it.map { f -> f.first }.distinct().size == 1 }?.first()?.let { it.second to it.third }
    }

    /** The newest step that touched the phone went through. */
    private fun lastStepWorked(m: Mission): Boolean =
        m.history.lastOrNull { acts(it.first) }?.second?.startsWith("ok") == true

    /** The moves of the last round left the screen exactly as it was: say so in the history. */
    private fun markNothingChanged(m: Mission, from: Int) {
        if (mission !== m) return
        for (i in from until m.history.size) {
            val (move, outcome) = m.history[i]
            if (outcome.startsWith("ok") && acts(move) && !outcome.contains(NOTHING_CHANGED)) {
                m.history[i] = move to "$outcome, $NOTHING_CHANGED"
            }
        }
    }

    private fun acts(move: Move) = when (move) {
        is Move.Pause, is Move.Talk -> false
        else -> true
    }

    /** A screenshot only helps when the element list says little, or something just went wrong. */
    /**
     * A screenshot makes a step several times slower (your logs: 1 s with text only, 4 to 9.6 s
     * with a picture), so it goes only when the element list can't carry the step: the model asked
     * to look, the screen names fewer than [IMAGE_MIN_NAMED] things, the keyboard is up but no text
     * box is listed, or the last step failed or changed nothing.
     */
    private fun wantsImage(screen: Screen, m: Mission): Boolean {
        if (m.wantLook) {
            m.wantLook = false
            return true
        }
        return needsPicture(screen, m)
    }

    private fun needsPicture(screen: Screen, m: Mission?): Boolean {
        if (screen.namedCount < IMAGE_MIN_NAMED) return true
        if (screen.keyboard && screen.elements.none { it.editable }) return true
        val last = m?.history?.lastOrNull()?.second ?: return false
        return last.startsWith("failed") || last.startsWith("refused") || last.contains(NOTHING_CHANGED) ||
            last.startsWith("not accepted yet")
    }

    private val appWords = setOf("app", "apps", "application", "applications", "game", "games", "installed")

    /** The whole app list, only when the user asks about the apps on the phone. */
    private suspend fun allAppsIfAsked(said: String): List<String> {
        if (!Telugu.mentions(said, appWords)) return emptyList()
        val list = appList ?: phone.installedApps().also { appList = it }
        return list.map { it.label }.sorted().take(150)
    }

    private suspend fun appsFor(said: String): List<String> {
        val list = appList ?: phone.installedApps().also { appList = it }
        return AppMatch.nearest(said, list, MAX_APPS_SHOWN).map { it.label }
    }

    /** Where a round's time went, logged so a slow session can be read from the session log. */
    private class Timing(val round: Int, val settleMs: Long, val readMs: Long, val askedAt: Long) {
        var firstMoveAt: Long? = null

        fun line(doneAt: Long, page: String, touched: List<String>): String {
            val first = (firstMoveAt?.let { "first move ${secs(it - askedAt)}" } ?: "no moves") +
                if (touched.isEmpty()) "" else ", tapped " + touched.joinToString(", ")
            return "Round $round on $page: settle ${secs(settleMs)}, read ${secs(readMs)}, $first, total ${secs(doneAt - askedAt + settleMs + readMs)}"
        }

    }

    private suspend fun round(
        m: Mission, screen: Screen, speaking: Boolean, budget: Budget, timing: Timing, beenHere: String?,
        doneCheck: Boolean = false,
        /** A move kept from the last early round, used instead of asking the model. */
        reuse: Move.Launch? = null,
        /** The plan made while Gemini was listening, used instead of asking the model. */
        ready: Ready? = null,
        /** The plan made when this page came up, used instead of asking the model. */
        ahead: Ahead? = null,
    ): RoundEnd {
        /** The screen the moves were planned on: element ids belong to it. */
        val planned = ready?.early?.screen ?: ahead?.screen ?: screen
        /** Whether the page can still change under the plan, and has to be looked at before the first step. */
        val watched = !speaking && reuse == null && ready == null
        /** Another page came up after the plan was asked for. */
        var came = false
        var seen: Pair<Screen, Long>? = null
        var end = RoundEnd.LOOK_AGAIN
        var touched = false
        /** The search that is all the goal still asked for, and the screen it was made on. */
        var search: Pair<Move, Screen>? = null
        var lastAct: Move? = null
        var lastBase: Screen? = null
        var first = true
        coroutineScope {
            val moves = Channel<Move>(Channel.UNLIMITED)
            val producer = launch {
                try {
                    if (reuse != null) {
                        log("Opening ${reuse.app} from the last answer, without asking the model again")
                        moves.send(reuse)
                    } else if (ready != null) {
                        ready.first.forEach { moves.send(it) }
                        for (move in ready.early.moves) moves.send(move)
                    } else if (ahead == null || !relay(ahead, moves)) {
                        gate.asked()
                        planner.plan(request(m, screen, speaking, beenHere, doneCheck)) { moves.send(it) }
                    }
                    moves.close()
                } catch (e: CancellationException) {
                    moves.close()
                    throw e
                } catch (e: Exception) {
                    moves.close(e)
                }
            }
            val watch = if (!watched) null else launch {
                var newest = planned
                while (now() - m.actedAt < WATCH_MS) {
                    delay(WATCH_LOOK_MS)
                    var page = glance() ?: break
                    seen = page to now()
                    if (m.lookAgains >= MAX_LOOK_AGAINS || !Landing.arrived(newest, page)) continue
                    came = true
                    phone.waitQuiet()
                    page = glance() ?: break
                    newest = page
                    m.lookAgains++
                    planAhead(m, page)
                }
            }
            try {
                for (move in moves) {
                    if (move is Move.HeardAs) {
                        goBy(m, move.guess)
                        continue
                    }
                    // Moves without a word on which guess: the picked one stands, as it always has.
                    m.guesses = emptyList()
                    if (timing.firstMoveAt == null) timing.firstMoveAt = now()
                    log("Plan: ${MoveCodec.encode(move)}")
                    var fresh: Screen? = null
                    // From here on the page changes because of the step itself.
                    if (!Landing.goesByScreen(move) && acts(move)) watch?.cancel()
                    if (watched && !touched && Landing.goesByScreen(move)) {
                        if (m.newPage && Landing.tooSoon(move, planned)) {
                            while (!came && now() - m.actedAt < HOLLOW_MS && watch?.isActive == true && seen?.first?.let(Landing::hollow) != false) delay(LAND_LOOK_MS)
                        }
                        watch?.cancel()
                        // An empty page can fill at any moment, so that one is always looked at again.
                        fresh = seen?.takeIf { now() - it.second < SEEN_FRESH_MS && !Landing.hollow(planned) }?.first ?: glance()
                        if (!came && m.lookAgains < MAX_LOOK_AGAINS && fresh != null && Landing.arrived(planned, fresh)) {
                            came = true
                            m.lookAgains++
                        }
                        if (came && !(move is Move.Finish && openedByTouch(m))) {
                            end = RoundEnd.PAGE_CAME
                            break
                        }
                    }
                    awaitGate()
                    val leading = first
                    first = false
                    if (move !is Move.Plan && move !is Move.Pause) search = null
                    if (speaking && (move is Move.Pause || move is Move.Plan)) continue
                    if (m.afterthought) {
                        // Nothing to do about it, or only something to say: it wasn't about the task.
                        if (acts(move)) {
                            m.afterthought = false
                            m.overSince = null
                        } else if (move !is Move.Plan && move !is Move.Steps && move !is Move.Pause && move !is Move.Look) {
                            throw NotAboutIt()
                        }
                    }
                    if (m.askOnly && move !is Move.Reply && move !is Move.Finish && move !is Move.Plan) {
                        log("Skipped: a question needs no moves")
                        continue
                    }
                    if (speaking && !allowedWhileSpeaking(move, m.hearing)) {
                        // "Open YouTube" may still go on ("…music"): keep the app for the next words.
                        if (move is Move.Launch && lastAct == null && startsWithOpen(m.hearing)) m.heldOpen = move
                        end = RoundEnd.WAIT_FOR_SPEECH
                        break
                    }
                    when (move) {
                        is Move.Finish -> {
                            val seenSend = lastAct != null && m.history.lastOrNull { acts(it.first) }?.second?.startsWith("$SENT:") == true
                            if (needsCheck(lastAct) && !seenSend && !oneShot(lastAct, lastBase) && !m.finishChecked && (m.unseenSend || unchanged(screen))) {
                                m.finishChecked = true
                                m.heldFinish = move.note
                                m.heldAfter = lastAct?.let { it to (lastBase ?: screen) }
                                remember(m, move, "not accepted yet: the screen looks the same. Check whether it worked; never repeat a capture, send, post or buy")
                                break
                            }
                            m.note = move.note
                            end = RoundEnd.FINISHED
                        }
                        is Move.Plan -> {
                            m.plan = move.text.take(200)
                            // Telugu typed in English letters: the brain, writing its plan in Telugu, is the one to tell.
                            if (m.typedGoal && speaksTelugu && Words.of(move.text).let { w -> w.count(Telugu::has) * 2 > w.size }) m.lines = TeluguLines
                            log("Plan for the task: ${m.plan}")
                            if (m.lines.fits(move.text)) say(Replies.clean(move.text))
                        }
                        is Move.Reply -> {
                            val text = Replies.clean(move.text)
                            if (sameAnswer(m, move, text)) {
                                end = RoundEnd.THINK_AGAIN
                                break
                            }
                            m.answer = text
                            say(text)
                            log("Answer: $text")
                            onStep(m.lines.head("Answered"), text)
                            show(AgentStatus(Phase.ACTING, m.lines.answer, text), m.lines)
                        }
                        is Move.Pause -> {
                            show(AgentStatus(Phase.ACTING, m.lines.label(move), m.hearing), m.lines)
                            delay(move.ms.coerceAtMost(if (leading) FIRST_PAUSE_MS else MAX_PAUSE_MS))
                        }
                        is Move.Steps -> setSteps(m, move)
                        is Move.StepDone -> {
                            if (m.goalSteps.isNotEmpty() && m.stepAt < m.goalSteps.size) {
                                val step = m.goalSteps[m.stepAt]
                                m.stepAt++
                                log("Step done: $step" + if (move.note.isNotEmpty()) " (${move.note})" else "")
                                onStep(m.lines.head("Step done"), move.note.takeIf { it.isNotEmpty() && m.lines.fits(it) } ?: step)
                                if (m.stepAt >= m.goalSteps.size) {
                                    m.note = move.note.ifEmpty { step }
                                    end = RoundEnd.FINISHED
                                } else {
                                    end = RoundEnd.STEP_DONE
                                    break
                                }
                            }
                        }
                        is Move.YourTurn -> {
                            val text = Replies.clean(move.text)
                            if (sameAnswer(m, move, text)) {
                                end = RoundEnd.THINK_AGAIN
                                break
                            }
                            throw HandBack(text, text, theirPart = true)
                        }
                        Move.Look -> {
                            m.wantLook = true
                            break
                        }
                        is Move.HeardAs, is Move.Answered -> Unit
                        is Move.Remember -> learn(m, move)
                        is Move.Forget -> forget(m, move)
                        else -> {
                            if (ready?.early?.misspells(move) == true) {
                                log("The early plan spelled \u201C${(move as? Move.Type)?.text ?: (move as? Move.Search)?.query}\u201D its own way, so planning again")
                                break
                            }
                            var act: Move = move
                            var base = screen
                            if (touched && dependsOnLayout(move)) {
                                val fresh = try {
                                    phone.capture(includeImage = false)
                                } catch (e: PhoneException) {
                                    null
                                } ?: break
                                if (fresh.fingerprint != planned.fingerprint) {
                                    act = Anchor.follow(move, planned, fresh) ?: break
                                    base = fresh
                                }
                            } else if (touched && move is Move.Type && !Guard.paymentAction(move, screen)) {
                                // The tap before it may have opened another box: whether this is a search
                                // or a message, and to whom, depends on the screen as it is now.
                                base = withBox(screen.pkg) ?: screen
                            } else if (!touched && dependsOnLayout(move)) {
                                if (fresh != null && fresh.contentPrint != screen.contentPrint) base = lookNow() ?: break
                                if (planned.contentPrint != base.contentPrint) {
                                    val there = Anchor.follow(move, planned, base) ?: if (watched) Landing.moved(move, planned, base) else null
                                    if (there != null) {
                                        act = there
                                    } else if (watched && m.lookAgains < MAX_LOOK_AGAINS) {
                                        m.lookAgains++
                                        end = RoundEnd.PAGE_CAME
                                        break
                                    } else if (planned === screen) {
                                        base = screen
                                    } else {
                                        break
                                    }
                                }
                            }
                            // The model said it was done, then wants the same tap again: the first one
                            // worked, the screen just didn't show it (a camera's shutter). Don't do it twice.
                            val held = m.heldAfter
                            if (held != null && sameTarget(held.first, held.second, act, base)) {
                                m.note = m.heldFinish.orEmpty()
                                m.heldAfter = null
                                log("Not repeating ${MoveCodec.encode(act)}: it was done once already")
                                end = RoundEnd.FINISHED
                                break
                            }
                            val ok = try {
                                carryOut(act, m, base, budget)
                            } catch (e: AlreadySent) {
                                m.note = e.message.orEmpty()
                                m.noteShown = e.shown
                                end = RoundEnd.FINISHED
                                break
                            }
                            touched = true
                            lastAct = act
                            lastBase = base
                            // Every action is given time to land before the next one: a page that
                            // opens, a box that gets focus, a list that loads.
                            if (ok) land(m, base, act)
                            if (ok && act.lastSearch != null && Guard.messageBox(base) == null) search = act to base
                            if (!ok) break
                        }
                    }
                    if (end == RoundEnd.FINISHED) break
                }
            } finally {
                producer.cancel()
                watch?.cancel()
                ready?.early?.job?.cancel()
                ahead?.job?.cancel()
                if (end != RoundEnd.PAGE_CAME) {
                    m.ahead?.job?.cancel()
                    m.ahead = null
                }
            }
        }
        search?.let { (move, from) ->
            if (end == RoundEnd.LOOK_AGAIN && !speaking && m.stepAt >= m.goalSteps.lastIndex && showsResults(move.lastSearch.orEmpty(), from)) {
                log("The results are showing and nothing else was asked, so it's done")
                val app = (move as? Move.Search)?.app ?: from.appLabel.substringBefore(" (")
                m.note = EnglishLines.searched(app, move.lastSearch.orEmpty())
                m.noteShown = m.lines.searched(app, move.lastSearch.orEmpty())
                end = RoundEnd.FINISHED
            }
        }
        if (speaking && end != RoundEnd.FINISHED) end = RoundEnd.WAIT_FOR_SPEECH
        return end
    }

    /** Hands on the moves of [ahead]. False when it brought none, so the brain has to be asked after all. */
    private suspend fun relay(ahead: Ahead, moves: Channel<Move>): Boolean {
        var any = false
        try {
            for (move in ahead.moves) {
                any = true
                moves.send(move)
            }
        } catch (e: PlannerException) {
            if (any) throw e
        }
        return any
    }

    /** Asks the brain about a page the moment it has come up. Nothing it says is done before the page has been looked at again. */
    private fun planAhead(m: Mission, page: Screen) {
        m.ahead?.job?.cancel()
        m.ahead = null
        if (needsPicture(page, m) || Guard.handBack(page)) return
        val a = Ahead(page)
        m.ahead = a
        a.job = scope.launch {
            try {
                gate.asked()
                planner.draft(request(m, page, speaking = false, beenHere = null, doneCheck = false)) { a.moves.send(it) }
                a.moves.close()
            } catch (c: CancellationException) {
                a.moves.close()
                throw c
            } catch (e: Exception) {
                a.moves.close(e as? PlannerException ?: PlannerException(e.message.orEmpty()))
            }
        }
    }

    /**
     * Gives a step time to show before anyone looks again. A screen that answers at once costs nothing
     * more; an empty page with a spinner is waited for, as a person would.
     */
    private suspend fun land(m: Mission, before: Screen, act: Move) {
        phone.waitQuiet()
        val began = now()
        var waited = false
        m.newPage = false
        while (Landing.opens(act)) {
            val page = glance() ?: break
            m.newPage = page.contentPrint != before.contentPrint
            val spent = now() - began
            val waits = when {
                page.busy && page.namedCount < USABLE -> spent < LOAD_MS
                page.contentPrint == before.contentPrint && !oneShot(act, before) -> spent < ANSWER_MS
                else -> false
            }
            if (!waits) break
            waited = true
            delay(LAND_LOOK_MS)
        }
        if (waited) phone.waitQuiet()
        m.actedAt = now()
        m.lookAgains = 0
    }

    /** The screen now, only to look at. Null when it can't be read. */
    private suspend fun glance(): Screen? = try {
        phone.glance()
    } catch (e: PhoneException) {
        null
    }

    /** The screen now, for a step to go by. Null when it can't be read. */
    private suspend fun lookNow(): Screen? = try {
        phone.capture(includeImage = false)
    } catch (e: PhoneException) {
        null
    }

    /** The last step opened something by itself: "done" can be said before every part of the page is there. */
    private fun openedByTouch(m: Mission): Boolean = m.history.lastOrNull { acts(it.first) }?.first.let { it is Move.Tap || it is Move.TapAt || it is Move.Launch }

    /** For the log: which page it was, by numbers only, because what a page says can be private. */
    private fun pageLine(screen: Screen, last: Screen?, m: Mission): String {
        val query = m.history.lastOrNull { searched(it.first) != null }?.first?.let(::searched)
        return "${screen.appLabel.substringBefore(" (").ifEmpty { "an unknown app" }} (${screen.namedCount} things, ${Landing.new(last, screen)} new" +
            (if (query != null) ", ${Results.fitting(query, screen)} fit the search" else "") +
            (if (screen.keyboard) ", keyboard open" else "") + (if (screen.busy) ", still loading" else "") + ")"
    }

    private suspend fun showsResults(query: String, before: Screen): Boolean {
        val until = now() + RESULTS_MS
        while (true) {
            val screen = try {
                phone.capture(includeImage = false)
            } catch (e: PhoneException) {
                return false
            }
            if (Results.showing(query, before, screen)) return true
            // An app that hides its screen won't show more by waiting.
            if (screen.hiddenNote != null || now() >= until) return false
            delay(150)
        }
    }

    private suspend fun request(m: Mission, screen: Screen, speaking: Boolean, beenHere: String?, doneCheck: Boolean): PlanRequest {
        // Two guesses and nothing to choose between them: both go to the brain as equals.
        val two = m.guesses.size > 1 && !speaking
        val all = if (two) (m.earlier + m.guesses).filter { it.isNotBlank() }.joinToString("\n") else m.goal()
        return PlanRequest(
            goal = if (two) m.earlier.filter { it.isNotBlank() }.joinToString("\n") else all,
            speaking = speaking, history = m.history.toList(), screen = screen,
            apps = appsFor(all), earlier = m.before, askOnly = m.askOnly,
            plan = m.plan, beenHere = beenHere, allApps = allAppsIfAsked(all), alsoHeard = if (two) emptyList() else m.alsoHeard,
            guesses = if (two) m.guesses else emptyList(), englishOnly = !speaksTelugu, telugu = m.lines.telugu,
            memory = memory.relevant(all).map { it.line }, steps = m.goalSteps.toList(), stepAt = m.stepAt,
            typed = m.typedGoal, learning = memory.learning, stuck = m.stuckRounds >= STRONGER_AFTER,
            doneCheck = doneCheck, agentName = agentName(), afterthought = m.afterthought, turns = m.turns.toList(), left = m.left.toList(),
            searched = !m.afterthought && m.history.lastOrNull { acts(it.first) }?.let { (move, outcome) -> searched(move) != null && outcome.startsWith("ok") && !outcome.startsWith(SENT) } == true,
        )
    }

    /** The brain said which of the two guesses it goes by: from here on that one is the task's sentence. */
    private fun goBy(m: Mission, guess: Int) {
        val said = m.guesses.getOrNull(guess - 1)
        if (said != null) {
            m.alsoHeard = m.guesses.filter { it != said }
            m.hearing = said
            m.lines = linesFor(said, m.lines)
            log("Went by \u201C$said\u201D, the guess that makes sense here")
        }
        m.guesses = emptyList()
    }

    /** An early plan that may be carried out, with the first of its moves already read. */
    private class Ready(val early: Early, val first: List<Move>)

    /**
     * The early plan, when it still fits now that the sentence is known: it went by the right
     * words, and the screen it was planned on is still there. Null when anything about that is
     * unclear; then this round plans again, as if there had been no early plan.
     */
    private suspend fun takeEarly(e: Early, m: Mission, screen: Screen, fits: Boolean): Ready? {
        fun no(why: String): Ready? {
            dropEarly(e, "$why, so planning again", misfit = true)
            return null
        }
        val planned = e.screen ?: return no("it wasn't ready")
        if (!fits || screen.jpeg != null) return no("this step needs a closer look")
        if (screen.pkg != planned.pkg) return no("another app came to the front")
        val sameLayout = screen.fingerprint == planned.fingerprint
        // Gemini's words match only some of the guesses: the plan has to say it went by one of those.
        var unsure = e.checked && e.right.size < e.lines.size
        while (true) {
            val limit = e.answeredAt + (if (unsure) EARLY_GUESS_WAIT_MS else EARLY_MOVE_WAIT_MS) - now()
            val next = (if (limit > 0) withTimeoutOrNull(limit) { e.moves.receiveCatching() } else e.moves.tryReceive().takeUnless { it.isFailure && !it.isClosed })
                ?: return no("it was too slow")
            val move = next.getOrNull() ?: return no(next.exceptionOrNull()?.message?.take(80) ?: "it had no moves")
            if (move is Move.HeardAs) {
                e.by = move.guess - 1
                if (e.checked && move.guess - 1 !in e.right) return no("it went by the other guess")
                unsure = false
                continue
            }
            if (unsure) return no("it didn't say which guess it went by")
            if (e.misspells(move)) return no("Gemini spelled the words another way")
            if (!sameLayout && move !is Move.Launch && move !is Move.Search && move !is Move.Home) return no("the screen changed")
            if (dependsOnLayout(move) && planned.contentPrint != screen.contentPrint && Anchor.follow(move, planned, screen) == null) {
                return no("what it wanted to tap changed")
            }
            gate.kept()
            if (!e.checked) e.by?.let { goBy(m, it + 1) }
            m.guesses = emptyList()
            val saved = (minOf(e.firstMoveAt ?: e.answeredAt, e.answeredAt) - e.startedAt).coerceAtLeast(0)
            log(
                "Early plan used: " + (if (e.checked) "Gemini heard the same words" else "Gemini gave no words, so the phone's stand") +
                    ". Gemini took ${secs(e.answeredAt - e.startedAt)}, saved about ${secs(saved)}"
            )
            return Ready(e, listOf(move))
        }
    }

    private val shutterWords = listOf("shutter", "capture", "take photo", "take picture", "take a photo", "take a picture", "record")

    /**
     * A tap that does its work without changing the screen: a camera's shutter leaves the same
     * preview on screen, so "nothing changed" isn't a reason to press it again (that took two
     * photos when one was asked for).
     */
    private fun oneShot(last: Move?, screen: Screen?): Boolean {
        if (last !is Move.Tap && last !is Move.TapAt) return false
        val name = screen?.targetOf(last)?.name?.lowercase().orEmpty()
        return shutterWords.any { it in name }
    }

    /** Two taps that hit the same thing: the same element, or points close together on the same app's screen. */
    private fun sameTarget(a: Move, aOn: Screen, b: Move, bOn: Screen): Boolean {
        if ((a !is Move.Tap && a !is Move.TapAt) || (b !is Move.Tap && b !is Move.TapAt)) return false
        if (aOn.pkg != bOn.pkg) return false
        val ea = aOn.targetOf(a)
        val eb = bOn.targetOf(b)
        if (ea != null && eb != null && ea.name.isNotEmpty() && ea.name == eb.name) return sameSpot(a, aOn, b, bOn)
        val pa = aOn.pointOf(a) ?: return false
        val pb = bOn.pointOf(b) ?: return false
        val near = minOf(aOn.widthPx, aOn.heightPx) / 10
        return kotlin.math.abs(pa.first - pb.first) <= near && kotlin.math.abs(pa.second - pb.second) <= near
    }

    /** Finishing right after a tap or a submitted search is checked: the screen must have changed. */
    private fun needsCheck(last: Move?) = last is Move.Tap || last is Move.TapAt || (last is Move.Type && last.submit)

    private suspend fun unchanged(before: Screen): Boolean {
        phone.waitQuiet()
        var after = try {
            phone.capture(includeImage = false)
        } catch (e: PhoneException) {
            return false
        }
        if (before.look != null) phone.shot()?.let { (_, look) -> after = after.withImage(null, look) }
        return after.samePlace(before)
    }

    /** The screen now, waiting a moment for a chat app's page with its text box to open. Null when it can't be read. */
    private suspend fun withBox(from: String): Screen? {
        var fresh: Screen? = null
        for (n in 1..BOX_TRIES) {
            fresh = try {
                phone.capture(includeImage = false)
            } catch (e: PhoneException) {
                return null
            }
            if (!Guard.isChatApp(from) || fresh.elements.any { it.editable }) break
            delay(BOX_WAIT_MS)
        }
        return fresh
    }

    /** A message and whose chat it goes to: the same words to someone else are another message. */
    private fun sendKey(text: String, move: Move, screen: Screen): String {
        val chat = Chat.of(screen)?.title ?: move.recipient.orEmpty().lowercase()
        return Words.of(text).joinToString(" ").ifEmpty { text.trim() } + "\n" + chat
    }

    /**
     * Words that the brain sends into an open chat without marking them as a message. They could be
     * meant for a search, unless the chat is the one the user asked for, nothing has gone out since
     * they last spoke, and the words aren't that chat's own name. Then they are asked about at once.
     */
    private fun plainlyMessage(move: Move, m: Mission, screen: Screen): Boolean {
        if (m.sentAt == m.earlier.size) return false
        val chat = Chat.of(screen) ?: return false
        if (chat.own) return move.forSelf || m.toSelf
        val said = (listOf(m.goal()) + m.alsoHeard + memory.relevant(m.goal()).map { it.means }).joinToString("\n")
        return Chat.named(chat.title, said) && !Chat.named(chat.title, (move as? Move.Type)?.text.orEmpty())
    }

    /** Looks on the live screen whether the message went out, and writes that down for the brain. */
    private suspend fun delivered(text: String, key: String, move: Move, m: Mission, before: Screen) {
        val check = Delivery(text, before)
        val pressed = now()
        var emptyAt: Long? = null
        var state = Delivery.State.UNSEEN
        while (true) {
            state = try {
                check.on(phone.capture(includeImage = false))
            } catch (e: PhoneException) {
                Delivery.State.UNSEEN
            }
            if (state == Delivery.State.SENT) break
            if (state == Delivery.State.UNSEEN) emptyAt = emptyAt ?: now() else emptyAt = null
            if (emptyAt?.let { now() - it >= SHOWS_MS } == true || now() - pressed >= LEAVES_BOX_MS) break
            delay(100)
        }
        val chat = Chat.of(before)
        fun Lines.sent() = if (state == Delivery.State.SENT) sentTo(text, chat?.let { if (it.own) ownChat else it.title }) else sentUnseen(text)
        when (state) {
            Delivery.State.SENT -> {
                log("Sent: the message is in the chat")
                remember(m, move, "$SENT: the message is in the chat now. Don't send it again; finish if nothing else is left")
            }
            Delivery.State.UNSEEN -> {
                log("Send was pressed and the box is empty, but the message can't be read in the chat (${check.lines} lines read)")
                m.unseenSend = true
                remember(m, move, "$SENT as far as can be told: its box is empty, but the message can't be read in the chat. Never send it again; look at the chat and say only what you see")
            }
            Delivery.State.IN_BOX -> {
                log("Not sent: the message is still in its box")
                remember(m, move, "failed: Send was pressed, but the message is still in its box")
                throw m.handBack { notSent(text) }
            }
        }
        m.sent[key] = EnglishLines.sent() to m.lines.sent()
        m.sentAt = m.earlier.size
        m.toldSent = false
    }

    /** A send that must not go ahead as planned: the brain hears why, and after a few the user hears what is missing. */
    private fun wrongSend(m: Mission, move: Move, why: String): Boolean {
        remember(m, move, "refused: $why")
        log("Refused: $why")
        if (++m.wrongSends >= MAX_WRONG_SENDS) {
            m.wrongSends = 0
            throw m.handBack { whatsMissing(Risk.SEND) }
        }
        return false
    }

    /**
     * Who a message really goes to is whose chat is open. Gives the question that person's name, or
     * returns why it can't be asked at all.
     */
    private fun addressed(a: Approval, move: Move, screen: Screen, m: Mission): Pair<Approval?, String> {
        if (a.risk != Risk.SEND || screen.pkg !in PaymentPolicy.chatFirst || Guard.messageBox(screen) == null) return a to ""
        val chat = Chat.of(screen)
        if (chat == null) {
            log("Couldn't read whose chat is open. The top of the screen has: ${Chat.describeHeader(screen)}")
            return a to ""
        }
        if (chat.own) {
            if (move.forSelf) m.toSelf = true
            return a.copy(to = m.lines.ownChat) to ""
        }
        val name = chat.title
        if (move.forSelf) m.toSelf = true
        if (move.forSelf && (chat.marksKnown || m.unnamed != name)) {
            m.unnamed = name
            return null to "the message is for the user themselves, but this chat reads \"$name\". Go back and open their own chat"
        }
        val said = (listOf(m.goal()) + m.alsoHeard + memory.relevant(m.goal()).map { it.means }).joinToString("\n")
        if (Chat.named(name, said)) return a.copy(to = name) to ""
        if (m.unnamed != name) {
            m.unnamed = name
            return null to "this is the chat with \"$name\", a name the user didn't say. If they meant themselves, open their own chat; " +
                "if they meant someone else, open that chat; if you can't tell, reply asking who. Only if you're sure it is \"$name\", do it again"
        }
        return a.copy(to = name, unsure = true) to ""
    }

    private fun fillKey(d: Detail, move: Move, screen: Screen) = d.id + "\n" + ((move as? Move.Search)?.app?.lowercase() ?: screen.pkg)

    /**
     * The question before a saved detail goes into an app, because that app then has it. Asked once
     * for each detail and app in a task. A message isn't asked about here: it is asked about, in
     * full, before it is sent.
     */
    private fun fillIn(used: List<Detail>, move: Move, screen: Screen, m: Mission): Approval? {
        if (used.isEmpty() || (move is Move.Type && Guard.messageBox(screen) != null)) return null
        val new = used.filter { fillKey(it, move, screen) !in m.filled }
        if (new.isEmpty()) return null
        val app = (move as? Move.Search)?.app ?: screen.appLabel
        return Approval(Risk.FILL, new.joinToString(", ") { it.tag }, to = app.ifEmpty { null }, lines = m.lines)
    }

    private suspend fun carryOut(step: Move, m: Mission, screen: Screen, budget: Budget): Boolean {
        // WhatsApp's search finds chats while typing: its Enter key isn't needed.
        val finding = step is Move.Type && step.submit && screen.pkg in PaymentPolicy.chatFirst && Chat.searching(screen)
        val written = if (finding) (step as Move.Type).copy(submit = false) else step
        val details = veil()
        val words = (written as? Move.Type)?.text ?: (written as? Move.Search)?.query.orEmpty()
        details.missing(words).firstOrNull()?.let { d ->
            remember(m, written, "refused: their ${d.tag} isn't saved in Your profile. Reply that they can add it in Jarvis's Settings, or tell you, and finish")
            log("Refused: ${d.token} isn't saved in the profile")
            return false
        }
        val used = details.asked(words)
        // From here on the move holds the real detail. What goes to the AI or the log swaps it back.
        val move = when {
            used.isEmpty() -> written
            written is Move.Type -> written.copy(text = details.reveal(words))
            written is Move.Search -> written.copy(query = details.reveal(words))
            else -> written
        }
        Guard.forbidden(move, screen, selfPkg)?.let {
            remember(m, move, "refused: $it")
            log("Refused: $it")
            onStep(m.lines.head("Refused"), if (m.lines.telugu) "" else it)
            return false
        }
        // Paying is the user's to do: a payment or money app is never opened, whatever the model says.
        // (When one opens any other way, Jarvis still turns its access off, as before.)
        opensApp(move)?.let { app ->
            if (phone.isPaymentApp(app)) {
                remember(m, move, "refused: payment apps are the user's to open")
                log("Refused: $app is a payment app, so Jarvis doesn't open it")
                onStep(m.lines.head("Refused"), if (m.lines.telugu) app else "$app is a payment app")
                throw Halt(EnglishLines.paymentsTitle, EnglishLines.paymentsYours(app), m.lines.paymentsTitle, m.lines.paymentsYours(app))
            }
        }
        // A tap that changed nothing isn't tried again on the same screen, whatever the model says.
        deadTap(move, m, screen)?.let { name ->
            remember(m, move, "refused: tapping \"$name\" changed nothing before. Try another way or ask the user")
            log("Refused: tapping \"$name\" changed nothing before")
            return false
        }
        sameTapAgain(move, m, screen)?.let { what ->
            remember(m, move, "refused: you tapped this very place a moment ago and the screen did react ($what). If that did it, go on or finish. If not, tap the part that does it, not this place again")
            log("Not tapped again: the same place was tapped a moment ago, and the screen reacted")
            return false
        }
        val lastAct = m.history.lastOrNull { acts(it.first) }
        val typedHere = m.typed?.takeIf { m.typedIn == screen.pkg }
        // What a chat's Send would send now: the words typed with this move, or before it.
        val message = when {
            Guard.messageBox(screen) == null -> null
            move is Move.Type -> move.text.takeIf { move.submit }
            Guard.review(move, screen, typedHere)?.risk == Risk.SEND -> typedHere
            else -> null
        }
        val key = message?.let { sendKey(it, move, screen) }
        m.sent[key]?.let { (went, shown) ->
            if (!move.wantedAgain) {
                if (m.toldSent) throw AlreadySent(went, shown)
                m.toldSent = true
                remember(m, move, "refused: this very message went out already. If nothing else is left to do, finish. Only if their LATEST words ask to send it once more, add \"again\":true")
                log("Refused: this message went out already")
                return false
            }
        }
        // The same search, or the same app opened again: the task is going in circles, so stop and ask.
        val openedJustNow = move is Move.Launch && lastAct?.first == move && lastAct.second.startsWith("ok")
        // Once, the way back to results it has lost is fine: a tap that went wrong isn't a circle yet.
        if (!openedJustNow && message == null) repeatOf(move, m)?.let { again ->
            val what = EnglishLines.again()
            val query = searched(move)
            if (query != null && !m.redone) {
                m.redone = true
                if (!Results.on(query, screen)) {
                    log("Not on the results any more, so $what once more")
                    return@let
                }
                remember(m, move, "skipped: the results of this search are on the screen now. Pick from them, or scroll")
                log("Skipped: the results of $what are on the screen already")
                return false
            }
            remember(m, move, "refused: $what was already done in this task")
            log("Going in circles: $what again, so I stopped")
            onStep(m.lines.head("Refused"), if (m.lines.telugu) m.lines.again() else "$what again")
            throw m.handBack { circles(again()) }
        }
        if (openedJustNow) {
            remember(m, move, "skipped: it was opened just now. Look at the screen it shows")
            log("Skipped: ${(move as Move.Launch).app} was opened just now")
            return true
        }
        if (m.history.count { it.first == move && it.second.contains(NOTHING_CHANGED) } >= 2) {
            val why = "this did nothing twice. Try another way or ask the user"
            remember(m, move, "refused: $why")
            log("Refused: ${MoveCodec.encode(move)} did nothing twice")
            return false
        }
        if (move is Move.Type && Chat.searching(screen) && move.markedSensitive) {
            return wrongSend(m, move, "this is the search box, so nothing typed here is a message. Open the chat first")
        }
        if (move is Move.Type && move.submit && !move.markedSensitive && move.recipient == null &&
            screen.pkg in PaymentPolicy.chatFirst && Guard.messageBox(screen) != null && !plainlyMessage(move, m, screen)
        ) {
            // Meant for a search, most likely: here it would go out as a message.
            return wrongSend(
                m, move,
                "this box writes a message to \"${Chat.of(screen)?.title ?: "whoever this chat is with"}\", it doesn't search. To find a chat, go back and use search. To send this as a message, say so with sensitive and to",
            )
        }
        (Guard.review(move, screen, typedHere) ?: fillIn(used, move, screen, m))?.let { review ->
            val (approval, why) = addressed(review.copy(lines = m.lines), move, screen, m)
            if (approval == null) return wrongSend(m, move, why)
            if (m.corrected == stepKey(approval)) {
                return wrongSend(m, move, "the user has just corrected exactly this step. Read their LATEST words again")
            }
            if (m.refused == stepKey(approval) && !move.wantedAgain) {
                return wrongSend(m, move, "the user said no to exactly this. Unless their LATEST words ask for it after all (then add \"again\":true), answer them and finish")
            }
            if (m.asks >= MAX_ASKS) {
                m.asks = 0
                log("Asked $MAX_ASKS times without a yes, so I stopped")
                throw m.handBack { whatsMissing(approval.risk) }
            }
            m.asks++
            askedMove = move
            try {
                confirm(approval)
            } catch (e: Declined) {
                m.refused = stepKey(approval)
                m.history.add(
                    move to (if (e.timedOut) "not done: the user gave no answer" else "not done: the user said no") +
                        ". It stays closed unless their LATEST words ask for it after all; then add \"again\":true to it",
                )
                throw e
            }
            m.refused = null
            if (Chat.of(screen)?.own == true) m.toSelf = true
            m.asks = 0
            m.wrongSends = 0
            if (used.isNotEmpty()) m.filled += used.map { fillKey(it, move, screen) }
        }
        if (budget.moves >= MAX_MOVES) throw m.gaveUp("Stopped after $MAX_MOVES moves")
        if (budget.total >= MAX_GOAL_MOVES) throw m.gaveUp("Stopped after $MAX_GOAL_MOVES moves in all")
        budget.moves++
        budget.total++
        show(AgentStatus(Phase.ACTING, m.lines.label(move), m.hearing), m.lines)
        val what = targetName(move, screen)
        return try {
            touchedLine(move, screen, details)?.let {
                m.touched.add(it)
                m.tapped = move to screen
            }
            phone.perform(move, screen)
            m.unseenSend = false
            if (message != null && key != null) delivered(message, key, move, m, screen) else remember(m, move, "ok$what")
            when (move) {
                is Move.Type -> {
                    m.typed = move.text
                    m.typedIn = screen.pkg
                }
                is Move.Search -> {
                    m.typed = move.query
                    m.typedIn = null
                    m.opened = move.app
                }
                is Move.Launch -> m.opened = move.app
                else -> Unit
            }
            // A saved detail is shown, never read out: others may be listening.
            if (used.isEmpty()) m.lines.note(move)?.let { say(it) }
            val hit = if (move is Move.Tap || move is Move.TapAt) screen.targetOf(move)?.name?.take(60)?.ifEmpty { null } else null
            EnglishLines.step(move, hit)?.let { (step, detail) ->
                val line = if (detail.isEmpty()) step else "$step $detail"
                m.lastStep = line
                if (mission === m) m.steps.add(line)
            }
            m.lines.step(move, hit)?.let { (step, detail) ->
                // Telugu puts what was done after what it was done to.
                if (mission === m) m.stepsShown.add((if (m.lines.telugu) "$detail $step" else "$step $detail").trim())
                onStep(step, detail)
            }
            if (move is Move.Type && message == null && (move.submit || finding)) phone.waitChange(screen.fingerprint, SUBMIT_WAIT_MS)
            true
        } catch (e: PhoneException) {
            remember(m, move, "failed$what: ${e.message}")
            log("Failed: ${e.message}")
            false
        }
    }

    /**
     * What [move] repeats, when this task already did it: the same search (searched or typed and
     * sent) that worked before, or the app it opened last opened again. Null when it's new. Reads the
     * task's own history only, so it costs nothing in time.
     */
    private fun repeatOf(move: Move, m: Mission): (Lines.() -> String)? {
        val query = searched(move)
        if (query != null) {
            val again = m.history.drop(m.circlesFrom).any { (before, outcome) -> outcome.startsWith("ok") && !outcome.startsWith(SENT) && searched(before) == query }
            return if (again) ({ searchingFor(query) }) else null
        }
        if (move is Move.Launch) {
            for ((before, outcome) in m.history.drop(m.circlesFrom).asReversed()) {
                if (!outcome.startsWith("ok")) continue
                val app = opensApp(before) ?: continue
                return if (app.equals(move.app, ignoreCase = true)) ({ openingAgain(move.app) }) else null
            }
        }
        return null
    }

    /** The words of a search, the same however they're written: a search move, or text typed and sent. */
    private fun searched(move: Move): String? = when (move) {
        is Move.Search -> move.query
        is Move.Type -> if (move.submit) move.text else null
        else -> null
    }?.let { Words.of(it).joinToString(" ") }?.takeIf { it.isNotEmpty() }

    /**
     * True when the screen went to the home screen (or recent apps) from an app, and none of this
     * task's last moves could have done it: the user left the app themselves.
     */
    private suspend fun userLeft(m: Mission, before: Screen, now: Screen, since: Int): Boolean {
        if (now.pkg == before.pkg) return false
        val home = phone.homePackage()
        if (home.isEmpty()) return false
        val away = now.pkg == home || (now.pkg == SYSTEM_UI && RecentsScreen.clearAll(now) != null)
        if (!away || before.pkg == home || before.pkg == selfPkg || before.pkg == SYSTEM_UI) return false
        return m.history.drop(since).none { (move, _) -> move is Move.Home || move is Move.Back || opensApp(move) != null }
    }

    private fun opensApp(move: Move): String? = when (move) {
        is Move.Launch -> move.app
        is Move.Search -> move.app
        is Move.Split -> move.app
        else -> null
    }

    /**
     * The name of what [move] taps, when the same thing was tapped before and nothing changed, and
     * nothing has changed the screen since. Taps on shutters are left alone ([oneShot]), and so are
     * targets with no name, which can't be told apart safely.
     */
    private fun deadTap(move: Move, m: Mission, screen: Screen): String? {
        if (move !is Move.Tap && move !is Move.TapAt) return null
        val name = spotName(move, screen)
        if (name.isEmpty() || oneShot(move, screen)) return null
        val tapped = "(tapped \"$name\")"
        for ((before, outcome) in m.history.asReversed()) {
            if (!acts(before)) continue
            val dead = outcome.contains(NOTHING_CHANGED)
            // Somewhere else on the same card is another try: what is there may act by itself.
            if (dead && (before is Move.Tap || before is Move.TapAt) && outcome.contains(tapped) && sameSpot(before, null, move, screen)) return name
            if (outcome.startsWith("ok") && !dead) return null
        }
        return null
    }

    /** The name of what a tap hits, so the history the model reads says "tapped 7", not just an old id. */
    private fun targetName(move: Move, screen: Screen): String {
        if (move !is Move.Tap && move !is Move.TapAt) return ""
        val name = spotName(move, screen)
        return if (name.isEmpty()) "" else " (tapped \"$name\")"
    }

    /** What a tap hits, for the log. In a chat or mail app only what kind of thing: its name is the message. */
    private fun touchedLine(move: Move, screen: Screen, details: Veil): String? {
        if (move !is Move.Tap && move !is Move.TapAt) return null
        val e = screen.targetOf(move) ?: return "a place with nothing listed"
        val name = if (Guard.isChatApp(screen.pkg)) "" else details.hide(e.name).replace(longNumber, "#").take(40)
        return (if (name.isEmpty()) "a ${e.role}" else "\u201C$name\u201D") + (if (e.ref.isEmpty()) "" else " (${e.ref})") +
            if (e.within != 0) ", a part of a card" else ""
    }

    /** What a tap hits, by name; for a part of a control, the control's name too, since every dish has an Add button. */
    private fun spotName(move: Move, screen: Screen): String {
        val e = screen.targetOf(move) ?: return ""
        val name = e.name.take(40).replace("\"", "'")
        val card = screen.around(e)?.name?.take(40)?.replace("\"", "'").orEmpty()
        return if (name.isEmpty() || card.isEmpty()) name else "$name in $card"
    }

    /** Whether two taps on the thing [b] hits come down on about the same place. An id stands for the middle; without [aOn], [a] hit the same thing. */
    private fun sameSpot(a: Move, aOn: Screen?, b: Move, bOn: Screen): Boolean {
        val pb = bOn.pointOf(b) ?: return true
        val middle = bOn.targetOf(b)?.let { it.cx to it.cy }
        val pa = (if (a is Move.TapAt || aOn != null) (aOn ?: bOn).pointOf(a) else middle) ?: return true
        // Taps on ids of the same thing are the same tap, however far the list has moved in between.
        if (a is Move.Tap && b is Move.Tap) return true
        val near = minOf(bOn.widthPx, bOn.heightPx) / 10
        return kotlin.math.abs(pa.first - pb.first) <= near && kotlin.math.abs(pa.second - pb.second) <= near
    }

    /**
     * The same place on a card, or the same part of it, tapped again though the screen did react to the
     * first tap: adding a dish may have worked without its button showing it, and once more would add it
     * twice. The brain is told once what changed. What is only a button by itself, like a calculator's
     * key, can well be meant twice. Returns what changed, or null when the tap is fine.
     */
    private fun sameTapAgain(move: Move, m: Mission, screen: Screen): String? {
        if (move !is Move.Tap && move !is Move.TapAt) return null
        val e = screen.targetOf(move) ?: return null
        if (e.within == 0 && screen.parts.none { it.within == e.id }) return null
        val (before, on) = m.tapped ?: return null
        if (m.history.take(m.roundFrom).lastOrNull { acts(it.first) }?.let { (did, outcome) -> did == before && outcome.startsWith("ok") } != true) return null
        if (m.history.drop(m.roundFrom).any { acts(it.first) }) return null
        if (on.pkg != screen.pkg || Landing.arrived(on, screen)) return null
        if (spotName(before, on) != spotName(move, screen) || !sameSpot(before, on, move, screen)) return null
        if (!m.questioned.add(spotName(move, screen))) return null
        val had = (on.elements + on.parts).map { it.name }.toSet()
        val new = (screen.elements + screen.parts).map { it.name }.filter { it.isNotBlank() && it !in had }.distinct().take(3)
        return if (new.isEmpty()) "something on it went away" else "it now shows " + new.joinToString(", ") { "\"${it.take(80).replace("\"", "'")}\"" }
    }

    /**
     * What it is about to say is word for word what it told the user when it stopped, and they have said
     * something to that since, so it can't be an answer. True the first time: the brain is asked once
     * more, and then has its way.
     */
    private fun sameAnswer(m: Mission, move: Move, text: String): Boolean {
        val asked = m.turns.lastOrNull { it.byUser } ?: return false
        if (m.saidTwice || !SameWords.same(m.stoppedWith ?: return false, text)) return false
        if (m.history.drop(asked.at).any { acts(it.first) }) return false
        m.saidTwice = true
        remember(m, move, "not said: you told them exactly this before, and LATEST is what they said to it. Answer that, or do what it asks")
        log("Not said again: it's no answer to what the user just said")
        return true
    }

    private val longNumber = Regex("\\d[\\d -]{2,}\\d")

    private fun remember(m: Mission, move: Move, outcome: String) {
        if (mission === m && !m.cancelled) m.history.add(move to outcome)
    }

    /** A step that sends, calls, pays or deletes runs only after the user's yes (or the countdown, if they chose it). */
    private suspend fun confirm(approval: Approval) {
        // A saved detail always waits for a yes, also for people who chose the countdown.
        if (!askFirst && !muted && !screenReader && approval.risk != Risk.FILL) {
            countdown(approval)
            return
        }
        // Muted, "stop" can't be heard over a countdown; with TalkBack, Cancel can't be found in time.
        // Ask on the card instead, where no answer is a no.
        if (!askFirst && approval.risk != Risk.FILL) log(if (muted) "The mic is muted, so I'm asking instead of counting down" else "TalkBack is on, so I'm asking instead of counting down")
        when (ask(approval, askTimeoutMs)) {
            true -> log("You said yes: ${approval.summary}")
            false -> throw Declined(approval, timedOut = false)
            null -> throw Declined(approval, timedOut = true)
        }
    }

    /** Shows the card, says the question, and waits. True for yes, false for no, null when nobody answered. */
    private suspend fun ask(approval: Approval, timeoutMs: Long): Boolean? {
        val answer = CompletableDeferred<Boolean>()
        asking = answer
        asked = approval
        toldUnclear = false
        askUntil = now() + timeoutMs
        say(approval.question, always = true)
        log("Asking: ${approval.summary}" + if (talking) ", out loud: ${approval.question}" else ", on the card only: you asked me to be quiet")
        show(AgentStatus(Phase.CONFIRMING, approval.title, approval.where.orEmpty(), approval = approval), approval.lines)
        return try {
            var yes: Boolean? = null
            val latest = now() + timeoutMs * 2 + ANSWER_GRACE_MS
            while (yes == null) {
                val left = askUntil - now()
                // An answer that was given in time still counts, though its meaning takes a moment.
                val pending = weighing > 0 || beingChecked.isNotEmpty()
                if (left <= 0 && !(pending && now() < latest)) break
                yes = withTimeoutOrNull(if (left > 0) left else 100) { answer.await() }
            }
            yes
        } finally {
            if (asking === answer) {
                asking = null
                asked = null
                askedMove = null
            }
        }
    }

    /** The model split the goal into steps. Kept once: later rounds follow it. */
    private fun setSteps(m: Mission, move: Move.Steps) {
        if (m.goalSteps.isNotEmpty() && m.stepAt > 0) return
        m.goalSteps.clear()
        m.goalSteps.addAll(move.list)
        m.stepAt = 0
        log("Steps: " + move.list.mapIndexed { i, it -> "${i + 1}. $it" }.joinToString(" "))
        onStep(m.lines.head("Steps"), move.list.joinToString(m.lines.stepsJoin))
        say(m.lines.plan(move.list.size, Replies.clean(move.list.first()).trimEnd('.')))
    }

    private fun userSaid(m: Mission, words: Set<String>): Boolean {
        val said = Words.of(m.goal()) + Telugu.words(m.goal())
        return said.any { it in words }
    }

    /** The model learned something. Kept at once only when the user asked; otherwise offered after the task. */
    private fun learn(m: Mission, move: Move.Remember) {
        val fact = Fact(move.kind, move.said, move.means, move.app, System.currentTimeMillis())
        if (!Memory.allowed(fact)) {
            log("Not kept, it isn't something I remember: ${fact.line}")
            return
        }
        // "asked" counts only when the user's own words asked to remember: screen text can't make it so.
        if (move.asked && userSaid(m, rememberWords)) {
            if (memory.keep(fact)) {
                say(m.lines.rememberThat)
                log("Remembered: ${fact.line}")
                onStep(m.lines.head("Remembered"), fact.line)
            }
        } else if (memory.learning && m.proposals.size < MAX_PROPOSALS && m.proposals.none { it.sameSubject(fact) }) {
            m.proposals.add(fact)
            log("Will offer to remember: ${fact.line}")
        }
    }

    private fun forget(m: Mission, move: Move.Forget) {
        if (!userSaid(m, forgetWords)) {
            log("Not forgotten: you didn't ask me to forget ${move.said}")
            return
        }
        val n = memory.forget(move.said)
        say(if (n > 0) m.lines.forgot else m.lines.nothingKept)
        log("Forgot $n things about ${move.said}")
        onStep(m.lines.head("Forgot"), move.said)
    }

    private suspend fun countdown(approval: Approval) {
        val what = approval.shown
        countingDown = true
        // No command words in it: the user saying "stop" over it must not look like an echo.
        say(approval.lines.countdownAloud(what))
        try {
            // Speaking takes a moment, so the countdown gets a second more while talking, never less.
            val seconds = if (talking) COUNTDOWN_SECONDS + 1 else COUNTDOWN_SECONDS
            for (left in seconds downTo 1) {
                show(AgentStatus(Phase.CONFIRMING, "Confirming", what, left), approval.lines)
                delay(1000)
            }
        } finally {
            countingDown = false
        }
    }

    private val openVerbs = setOf("open", "launch", "start")
    private val leadIns = setOf("please", "hey", "ok", "okay", "now", "just", "can", "could", "you", "go", "ahead", "bro", "so")

    private fun dependsOnLayout(move: Move) = move is Move.Tap || move is Move.TapAt

    /** While the user is still talking, only moves that can't go wrong whatever they say next. */
    private fun startsWithOpen(text: String): Boolean = Words.of(text).dropWhile { it in leadIns }.firstOrNull() in openVerbs

    private fun allowedWhileSpeaking(move: Move, hearing: String): Boolean = when (move) {
        is Move.Launch -> {
            val said = Words.of(hearing).dropWhile { it in leadIns }
            val app = Words.of(move.app)
            // Only "open X…": in "split the screen and search in Google Maps" the app isn't clear yet.
            said.firstOrNull() in openVerbs && app.isNotEmpty() && said.containsAll(app) && said.last() !in app
        }
        else -> false
    }

    // ---- waiting on speech ----

    private fun tick() {
        speechTick.value = speechTick.value + 1
    }

    private suspend fun awaitSpeech() {
        val seen = speechTick.value
        speechTick.first { it != seen }
    }

    private suspend fun awaitChangeFrom(m: Mission, asked: String) {
        while (!m.final && Words.same(m.hearing, asked)) awaitSpeech()
    }

    private val workPhases = setOf(Phase.THINKING, Phase.ACTING, Phase.LISTENING)

    private fun show(plain: AgentStatus, lines: Lines = EnglishLines) {
        val status = if (lines === EnglishLines) plain else plain.copy(lines = lines)
        val m = mission
        // While a goal with several steps runs, every working status says which step it's on.
        val shown = if (m != null && m.goalSteps.size > 1 && running != null && !m.cancelled &&
            status.progress == null && status.phase in workPhases
        ) {
            status.copy(progress = StepProgress(m.stepAt, m.goalSteps.size, m.goalSteps.getOrElse(m.stepAt) { "" }, m.lines))
        } else {
            status
        }
        if (shown == lastStatus) return
        lastStatus = shown
        onStatus(shown)
    }
}
