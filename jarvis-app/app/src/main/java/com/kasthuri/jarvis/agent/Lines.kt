package com.kasthuri.jarvis.agent

import com.kasthuri.jarvis.model.Dir
import com.kasthuri.jarvis.model.Move

/** The most of a message that is read out in the question before it is sent. */
private const val SPOKEN_BODY = 80

/**
 * Everything Jarvis itself says and shows about a task, in the language the task was asked in.
 * The brain writes its own replies; these are the app's lines around them: the step it is on, the
 * question before a message is sent, and why it stopped. App names stay as the phone writes them.
 * The session log and the notes for the brain stay in English.
 */
interface Lines {
    val telugu: Boolean

    /** Text the brain wrote, when it fits this language: an English note in a Telugu task doesn't. */
    fun fits(text: String): Boolean

    // The step it is on.
    val thinking: String
    val answer: String
    fun label(move: Move): String
    /** Whether [label] says where it is going (an app it opens or searches), so TalkBack reads it. */
    fun saysWhere(label: String): Boolean
    /** The short spoken note for a step worth hearing about. */
    fun note(move: Move): String?
    /** What a finished step did, and to what. [target] names what a tap hit. */
    fun step(move: Move, target: String?): Pair<String, String>?
    fun stepOf(at: Int, total: Int): String
    val closingApps: String
    val closingTheApp: String

    /** The heading of a line in the app's list of steps, by its English name. */
    fun head(name: String): String

    /** The answer to its own name. [user] is what to call the user, when they said. */
    fun called(user: String?): String

    // How a task ended.
    val done: String
    fun doneAll(steps: Int): String
    val doneTitle: String
    val yourTurn: String
    fun yourTurnAloud(text: String): String
    val noAnswer: String
    val notDone: String
    val noAnswerAloud: String
    val notDoneAloud: String
    val gaveUp: String
    val gaveUpAloud: String
    val couldnt: String
    val cancelled: String
    val stopped: String
    fun goalDone(total: Int): String
    fun goalStopped(at: Int, total: Int): String
    fun goalWhy(why: String): String
    fun opened(app: String): String
    fun searched(app: String, query: String): String

    // Several steps.
    fun plan(steps: Int, first: String): String
    val stepsJoin: String

    // Short commands.
    val quietNow: String
    val talkNow: String
    val waitingAloud: String
    val waiting: String
    val waitingHint: String
    val carryingOn: String
    val carryOnHead: String
    val insteadAloud: String
    val okay: String
    val instead: String

    // Closing apps.
    val closedAll: String
    fun closed(n: Int): String
    val couldntClose: String
    val wentHome: String
    val leftOpenNoAnswer: String
    val leftOpenAloud: String
    val leftOpen: String
    val closeAllTarget: String
    val recentApps: String
    val closedOne: String
    val closedTheApp: String

    // What it remembers.
    val willRemember: String
    val rememberThat: String
    val forgot: String
    val nothingKept: String

    // Handing over to the user.
    fun triedTooOften(tries: Int, did: List<String>): String
    val youLeft: String
    val notChanging: String
    val hiddenScreen: String
    val pin: String
    fun circles(what: String): String
    fun searchingFor(query: String): String
    fun openingAgain(app: String): String
    val paymentsTitle: String
    fun paymentsYours(app: String): String

    // Trouble.
    val brainTrouble: String
    val phoneTrouble: String
    val somethingWrong: String
    val somethingWrongAloud: String
    val phoneRefused: String
    /** Why the brain couldn't answer, from the brain's own error. */
    fun brainProblem(why: String): String
    val dayLimitTitle: String
    fun dayLimitDetail(time: String): String

    // The question before a step that sends, calls, posts or deletes.
    fun askTitle(a: Approval): String
    fun askWarning(risk: Risk): String?
    fun yesLabel(risk: Risk): String
    val noLabel: String
    fun askQuestion(a: Approval): String
    /** The step in a few words, for the card after it and the countdown. */
    fun askSummary(a: Approval): String
    fun toWhom(where: String): String
    /** The answer couldn't be made out; [yes] is what the card's button says. */
    fun didntCatch(yes: String): String
    /** The user's own chat, "Message yourself". */
    val ownChat: String
    /** The same step kept coming back without a yes: what is missing, in one line. */
    fun whatsMissing(risk: Risk): String
    /** The message is in the chat; [to] is whose chat it is, when that's known. */
    fun sentTo(text: String, to: String?): String
    /** Send was pressed and the box is empty, but the message can't be read in the chat. */
    fun sentUnseen(text: String): String
    /** The message is still in its box after Send. */
    fun notSent(text: String): String
    fun sayYesOrNo(yes: String): String
    /** The line under the buttons of a card that asks before a saved detail goes into an app. */
    fun fillHint(muted: Boolean): String
    fun tapYesOrNo(yes: String): String
    /** Over the running countdown; [what] is [askSummary]. */
    fun goingAhead(what: String, seconds: Int): String
    fun countdownAloud(what: String): String
    val cancelLabel: String
    val carryOnLabel: String
    val stopLabel: String
    val carryOnHint: String
    val carryOnHintMuted: String

    companion object {
        fun of(telugu: Boolean): Lines = if (telugu) TeluguLines else EnglishLines

        /** The English name behind a heading, whichever language it is in. */
        fun nameOf(head: String): String = TeluguLines.names[head] ?: head
    }
}

object EnglishLines : Lines {
    override val telugu = false
    override fun fits(text: String) = true

    override val thinking = "Thinking"
    override val answer = "Answer"
    override fun called(user: String?) = if (user != null) "Yes, $user?" else "Yes?"
    /** The first words of a session. An [agent] with a name says that it answers to it. */
    fun greeting(user: String?, agent: String?): String = when {
        agent != null -> (if (user != null) "Hi $user, say " else "Say ") + "$agent, and then what you need."
        user != null -> "Hi $user, I'm listening."
        else -> "I'm listening."
    }
    override fun label(move: Move) = move.label

    private val going = listOf("Opening ", "Searching ", "Splitting screen with ", "Closing ")
    override fun saysWhere(label: String) = going.any { label.startsWith(it) }

    override fun note(move: Move): String? = when (move) {
        is Move.Launch -> "Opening ${move.app}."
        is Move.Search -> "Searching ${move.app} for ${move.query.take(60)}."
        is Move.Split -> "Putting ${move.app} beside it."
        is Move.Type -> if (move.submit) "Entering ${move.text.take(40)}." else null
        else -> null
    }

    override fun step(move: Move, target: String?): Pair<String, String>? = when (move) {
        is Move.Tap, is Move.TapAt -> "Tapped" to (target ?: "a spot on screen")
        is Move.Type -> (if (move.submit) "Sent" else "Typed") to move.text.take(60)
        is Move.Scroll -> "Scrolled" to move.dir.name.lowercase()
        is Move.Launch -> "Opened" to move.app
        is Move.Search -> "Searched" to "${move.app} for \u201C${move.query.take(50)}\u201D"
        is Move.Split -> "Split screen" to move.app
        Move.Back -> "Went back" to ""
        Move.Home -> "Went home" to ""
        Move.Recents -> "Opened recent apps" to ""
        else -> null
    }

    override fun stepOf(at: Int, total: Int) = "Step $at of $total"
    override val closingApps = "Closing apps"
    override val closingTheApp = "Closing the app"
    override fun head(name: String) = name

    override val done = "Done."
    override fun doneAll(steps: Int) = "Done, all $steps steps."
    override val doneTitle = "Done"
    override val yourTurn = "Your turn"
    // The PIN hand-back already says to tell Jarvis what's next.
    override fun yourTurnAloud(text: String) =
        if (Words.of(text).contains("tell")) text else "$text Let me know when you're ready for me."
    override val noAnswer = "No answer"
    override val notDone = "Not done"
    override val noAnswerAloud = "No answer, so I didn't do it."
    override val notDoneAloud = "Okay, I didn't do it."
    override val gaveUp = "Gave up"
    override val gaveUpAloud = "I couldn't get that done, so I stopped. Tell me another way to try."
    override val couldnt = "Couldn't do that"
    override val cancelled = "Cancelled"
    override val stopped = "Stopped"
    override fun goalDone(total: Int) = "Goal done: all $total steps"
    override fun goalStopped(at: Int, total: Int) = "Stopped at step $at of $total"
    override fun goalWhy(why: String) = "Why: $why"
    override fun opened(app: String) = "Opened $app"
    override fun searched(app: String, query: String) = "Searched $app for \u201C$query\u201D"

    override fun plan(steps: Int, first: String): String {
        val lead = if (first.length > 1 && first[1].isLowerCase()) first.replaceFirstChar { it.lowercase() } else first
        return "I'll do this in $steps steps. First, $lead."
    }
    override val stepsJoin = ", then "

    override val quietNow = "Okay, I'll stay quiet."
    override val talkNow = "Okay, I'll talk."
    override val waitingAloud = "Okay, waiting."
    override val waiting = "Waiting"
    override val waitingHint = "Say \u201Cgo on\u201D when you're ready"
    override val carryingOn = "Carrying on."
    override val carryOnHead = "Carry on"
    override val insteadAloud = "Okay. What should I do instead?"
    override val okay = "Okay"
    override val instead = "What should I do instead?"

    override val closedAll = "Closed all apps"
    override fun closed(n: Int) = "Closed $n apps"
    override val couldntClose = "I couldn't close the apps on this phone, so I only went home."
    override val wentHome = "Went home"
    override val leftOpenNoAnswer = "No answer, so I left them open."
    override val leftOpenAloud = "Okay, I left them open."
    override val leftOpen = "Left open"
    override val closeAllTarget = "Close all recent apps"
    override val recentApps = "Recent apps"
    override val closedOne = "Closed."
    override val closedTheApp = "Closed the app"

    override val willRemember = "Okay, I'll remember."
    override val rememberThat = "Okay, I'll remember that."
    override val forgot = "Okay, I've forgotten that."
    override val nothingKept = "I didn't have anything kept about that."

    override fun triedTooOften(tries: Int, did: List<String>) =
        "I tried $tries times without finishing, so I stopped." +
            (if (did.isEmpty()) "" else " So far: ${did.joinToString(", ")}.") + " Tell me what to try next."
    override val youLeft = "You closed the app, so I've paused. Should I stop? Tell me to carry on if you want me to keep going."
    override val notChanging = "The screen isn't changing, so I stopped. Carry on yourself, or tell me what to try."
    override val hiddenScreen = "This screen is hidden from me, so please carry on yourself. Tell me when you're done."
    override val pin = "Enter your PIN yourself. Then tell me what's next."
    override fun circles(what: String) = "I was going in circles, $what again, so I stopped. Tell me if it's done, or what to try next."
    override fun searchingFor(query: String) = "searching for \u201C$query\u201D"
    override fun openingAgain(app: String) = "opening $app"
    override val paymentsTitle = "Payments are yours"
    override fun paymentsYours(app: String) = "Payments are yours to do, so I didn't open $app. Please open it and pay yourself."

    override val brainTrouble = "Model problem"
    override val phoneTrouble = "Phone problem"
    override val somethingWrong = "Something went wrong"
    override val somethingWrongAloud = "Something went wrong."
    override val phoneRefused = "The phone didn't let me do that."
    override fun brainProblem(why: String) = when {
        why.contains("didn't accept the key") -> "My AI key isn't working, so I can't think right now. Please paste it again in Settings."
        why.contains("today's free") ->
            "Today's free Google limit is used. Google resets it at ${why.substringAfter("resets it at ").trim()}. Add a paid key in Settings to keep going now."
        why.contains("limit is used up") -> "The free Google brain is busy right now. Try again in a minute."
        why.contains("DeepSeek credits") -> "Your DeepSeek credit is too low, so I can't think right now."
        why.contains("credits") -> "Your OpenRouter credits are too low, so I can't think right now."
        else -> "I couldn't reach the AI just now."
    }
    override val dayLimitTitle = "Today's free limit is used"
    override fun dayLimitDetail(time: String) = "Google resets it at $time. Add a paid key to keep going now."

    override fun askTitle(a: Approval) = when (a.risk) {
        Risk.SEND -> "Send this message?"
        Risk.POST -> "Post this?"
        Risk.CALL -> "Start this call?"
        Risk.REMEMBER -> "Remember this?"
        Risk.FILL -> "Fill in ${yours(a.target)}?"
        Risk.MONEY, Risk.DESTROY, Risk.SENSITIVE -> "Tap \u201C${a.target.take(30)}\u201D?"
    }
    override fun askWarning(risk: Risk) = when (risk) {
        Risk.MONEY -> "This may spend money."
        Risk.DESTROY -> "This can't be undone."
        else -> null
    }
    override fun yesLabel(risk: Risk) = when (risk) {
        Risk.SEND -> "Send"
        Risk.POST -> "Post"
        Risk.CALL -> "Call"
        Risk.REMEMBER -> "Remember"
        Risk.FILL -> "Fill in"
        else -> "Yes"
    }
    override val noLabel = "No"
    override fun askQuestion(a: Approval) = when (a.risk) {
        Risk.SEND -> {
            val message = a.body?.let { "\u201C${it.take(SPOKEN_BODY)}\u201D" } ?: "this message"
            when {
                a.unsure -> "This is the chat with ${a.to}, but I didn't hear you say that name. Should I send $message there?"
                a.to != null -> "Should I send $message to ${a.to}?"
                else -> "Should I send $message?"
            }
        }
        Risk.POST -> "Should I post this?"
        Risk.CALL -> if (a.to != null) "Should I call ${a.to}?" else "Should I start this call?"
        Risk.REMEMBER -> "Should I remember this for next time?"
        Risk.FILL -> "Should I fill in ${yours(a.target)}" + (a.to?.let { " in $it" } ?: "") + "?"
        Risk.MONEY -> "This step may spend money. Should I?"
        Risk.DESTROY -> "This can't be undone. Should I?"
        Risk.SENSITIVE -> "This step needs your word. Should I?"
    }
    override fun askSummary(a: Approval) = a.summary
    override fun toWhom(where: String) = "To $where"
    override fun didntCatch(yes: String) = "I didn't catch that. Say \u201C$yes\u201D or \u201CNo\u201D, or tap the card."
    override val ownChat = "your own chat"
    override fun sentTo(text: String, to: String?) = "Sent \u201C${text.take(SPOKEN_BODY)}\u201D" + (to?.let { " to $it" } ?: "") + "."
    override fun sentUnseen(text: String) = "I pressed Send for \u201C${text.take(SPOKEN_BODY)}\u201D, but I can't see it in the chat. Please check."
    override fun notSent(text: String) = "\u201C${text.take(SPOKEN_BODY)}\u201D is written in the chat, but it didn't go out. Tap Send yourself, or tell me to try again."
    override fun whatsMissing(risk: Risk) =
        if (risk == Risk.SEND) "I still don't know who this message is for, so nothing was sent. Tell me the person's name and the message."
        else "I still don't have a clear answer from you, so I didn't do it. Tell me what you'd like instead."
    override fun sayYesOrNo(yes: String) = "Say \u201C${yes.lowercase()}\u201D or \u201Cno\u201D"
    private fun yours(details: String) = "your ${details.removePrefix("my ")}"
    override fun fillHint(muted: Boolean) = (if (muted) "Tap No or Fill in" else "Say \u201Cyes\u201D or \u201Cno\u201D") + "  \u00B7  cancels in 30 s"
    override fun tapYesOrNo(yes: String) = "The mic is muted: tap No or $yes"
    override fun goingAhead(what: String, seconds: Int) =
        (if (what.startsWith("Send")) "Sending in " else "Going ahead in ") + seconds
    override fun countdownAloud(what: String) = "$what in a few seconds."
    override val cancelLabel = "Cancel"
    override val carryOnLabel = "Carry on"
    override val stopLabel = "Stop"
    override val carryOnHint = "Or say \u201Ccarry on\u201D when you're done"
    override val carryOnHintMuted = "Tap Carry on when you're done"
}

/** The same lines in everyday spoken Telugu, with the English words people use for phone things. */
object TeluguLines : Lines {
    override val telugu = true
    override fun fits(text: String) = Telugu.has(text)

    override val thinking = "ఆలోచిస్తున్నాను"
    override val answer = "జవాబు"
    override fun called(user: String?) = if (user != null) "చెప్పండి, $user" else "చెప్పండి"

    private const val OPENING = " తెరుస్తున్నాను"
    private const val SEARCHING = " లో వెతుకుతున్నాను"
    private const val CLOSING = " మూసేస్తున్నాను"

    override fun label(move: Move) = when (move) {
        is Move.Tap, is Move.TapAt -> "నొక్కుతున్నాను"
        is Move.Type -> if (move.submit) "టైప్ చేసి ఎంటర్ చేస్తున్నాను" else "టైప్ చేస్తున్నాను"
        is Move.Scroll -> "స్క్రోల్ చేస్తున్నాను"
        is Move.Launch -> move.app + OPENING
        is Move.Search -> move.app + SEARCHING
        is Move.Split -> "${move.app} పక్కన" + OPENING
        Move.Back -> "వెనక్కి వెళ్తున్నాను"
        Move.Home -> "హోమ్‌కి వెళ్తున్నాను"
        Move.Recents -> "ఇటీవలి యాప్‌లు" + OPENING
        is Move.Pause -> "కాసేపు ఆగుతున్నాను"
        is Move.Plan, is Move.Steps -> "ప్లాన్ చేస్తున్నాను"
        is Move.Reply -> answer
        is Move.Finish -> doneTitle
        is Move.StepDone -> "తర్వాతి స్టెప్"
        is Move.YourTurn -> yourTurn
        is Move.Remember -> "గుర్తు పెట్టుకుంటున్నాను"
        is Move.Forget -> "మర్చిపోతున్నాను"
        is Move.HeardAs, is Move.Answered -> "వింటున్నాను"
        Move.Look -> "స్క్రీన్ చూస్తున్నాను"
    }

    override fun saysWhere(label: String) = listOf(OPENING, SEARCHING, CLOSING).any { label.endsWith(it) }

    override fun note(move: Move): String? = when (move) {
        is Move.Launch -> "${move.app}$OPENING."
        is Move.Search -> "${move.app} లో ${move.query.take(60)} వెతుకుతున్నాను."
        is Move.Split -> "${move.app} పక్కన$OPENING."
        is Move.Type -> if (move.submit) "${move.text.take(40)} అని టైప్ చేస్తున్నాను." else null
        else -> null
    }

    override fun step(move: Move, target: String?): Pair<String, String>? = when (move) {
        is Move.Tap, is Move.TapAt -> "నొక్కాను" to (target ?: "స్క్రీన్ మీద ఒక చోట")
        is Move.Type -> (if (move.submit) "టైప్ చేసి ఎంటర్ చేశాను" else "టైప్ చేశాను") to move.text.take(60)
        is Move.Scroll -> "స్క్రోల్ చేశాను" to when (move.dir) {
            Dir.DOWN -> "కిందికి"
            Dir.UP -> "పైకి"
            Dir.LEFT -> "ఎడమకి"
            Dir.RIGHT -> "కుడికి"
        }
        is Move.Launch -> "తెరిచాను" to move.app
        is Move.Search -> "వెతికాను" to "${move.app} లో \u201C${move.query.take(50)}\u201D"
        is Move.Split -> "స్క్రీన్ రెండుగా చేశాను" to move.app
        Move.Back -> "వెనక్కి వెళ్లాను" to ""
        Move.Home -> "హోమ్‌కి వెళ్లాను" to ""
        Move.Recents -> "ఇటీవలి యాప్‌లు తెరిచాను" to ""
        else -> null
    }

    override fun stepOf(at: Int, total: Int) = "$total లో స్టెప్ $at"
    override val closingApps = "యాప్‌లు$CLOSING"
    override val closingTheApp = "యాప్‌ని$CLOSING"

    override val done = "పని పూర్తయింది."
    override fun doneAll(steps: Int) = "మొత్తం $steps స్టెప్‌లు పూర్తయ్యాయి."
    override val doneTitle = "పూర్తయింది"
    override val yourTurn = "ఇప్పుడు మీ వంతు"
    override fun yourTurnAloud(text: String) =
        if (text.contains("చెప్పండి")) text else "$text నాతో పని ఉన్నప్పుడు చెప్పండి."
    override val noAnswer = "జవాబు రాలేదు"
    override val notDone = "పని జరగలేదు"
    override val noAnswerAloud = "మీ జవాబు రాలేదు, అందుకే ఆ పని చేయలేదు."
    override val notDoneAloud = "అలాగే, ఆ పని చేయలేదు."
    override val gaveUp = "చేయలేకపోయాను"
    override val gaveUpAloud = "ఆ పని చేయలేకపోయాను, అందుకే ఆపేశాను. ఇంకోలా ఎలా చేయాలో చెప్పండి."
    override val couldnt = "అది చేయలేకపోయాను"
    override val cancelled = "రద్దు చేశాను"
    override val stopped = "ఆపేశాను"
    override fun goalDone(total: Int) = "మొత్తం $total స్టెప్‌లు పూర్తయ్యాయి"
    override fun goalStopped(at: Int, total: Int) = "$total స్టెప్‌లలో ${at}వ స్టెప్ దగ్గర ఆగింది"
    override fun goalWhy(why: String) = "కారణం: $why"
    override fun opened(app: String) = "$app తెరిచాను"
    override fun searched(app: String, query: String) = "$app లో \u201C$query\u201D వెతికాను"

    override fun plan(steps: Int, first: String) =
        "దీన్ని $steps స్టెప్‌లలో చేస్తాను." + if (fits(first)) " ముందుగా, $first." else ""
    override val stepsJoin = ", తర్వాత "

    private val heads = mapOf(
        "Heard" to "విన్నది", "Typed" to "టైప్ చేసినది", "Answered" to "జవాబు ఇచ్చాను", "Done" to doneTitle,
        "Your turn" to yourTurn, "Not done" to notDone, "Problem" to "సమస్య", "Refused" to "వద్దన్నాను",
        "Steps" to "స్టెప్‌లు", "Step done" to "స్టెప్ పూర్తయింది", "Remembered" to "గుర్తు పెట్టుకున్నాను",
        "Forgot" to "మర్చిపోయాను", "Carry on" to "కొనసాగింపు",
    )
    internal val names = heads.entries.associate { (name, head) -> head to name }
    override fun head(name: String) = heads[name] ?: name

    override val quietNow = "ఇకపై మాట్లాడను."
    override val talkNow = "ఇకపై మాట్లాడతాను."
    override val waitingAloud = "అలాగే, మీ కోసం ఎదురుచూస్తాను."
    override val waiting = "ఎదురుచూస్తున్నాను"
    override val waitingHint = "సిద్ధమయ్యాక \u201Cకొనసాగించు\u201D అనండి"
    override val carryingOn = "పని కొనసాగిస్తున్నాను."
    override val carryOnHead = "కొనసాగింపు"
    override val insteadAloud = "అలాగే. దాని బదులు ఏం చేయాలి?"
    override val okay = "అలాగే"
    override val instead = "దాని బదులు ఏం చేయాలి?"

    override val closedAll = "యాప్‌లన్నీ మూసేశాను"
    override fun closed(n: Int) = "$n యాప్‌లు మూసేశాను"
    override val couldntClose = "ఈ ఫోన్‌లో యాప్‌లు మూయలేకపోయాను, అందుకే హోమ్‌కి మాత్రమే వెళ్లాను."
    override val wentHome = "హోమ్‌కి వెళ్లాను"
    override val leftOpenNoAnswer = "మీ జవాబు రాలేదు, అందుకే యాప్‌లు అలాగే ఉంచాను."
    override val leftOpenAloud = "అలాగే, యాప్‌లు అలానే ఉంచాను."
    override val leftOpen = "అలాగే ఉంచాను"
    override val closeAllTarget = "ఇటీవలి యాప్‌లన్నీ మూసేయడం"
    override val recentApps = "ఇటీవలి యాప్‌లు"
    override val closedOne = "యాప్‌ని మూసేశాను."
    override val closedTheApp = "యాప్‌ని మూసేశాను"

    override val willRemember = "ఇది గుర్తు పెట్టుకుంటాను."
    override val rememberThat = "ఇది గుర్తు పెట్టుకుంటాను."
    override val forgot = "అది మర్చిపోయాను."
    override val nothingKept = "దాని గురించి నా దగ్గర ఏమీ రాసి లేదు."

    override fun triedTooOften(tries: Int, did: List<String>) =
        "$tries సార్లు ప్రయత్నించినా పని పూర్తి కాలేదు, అందుకే ఆపేశాను." +
            (if (did.isEmpty()) "" else " ఇప్పటివరకు: ${did.joinToString(", ")}.") + " తర్వాత ఏం చేయాలో చెప్పండి."
    override val youLeft = "మీరు యాప్ మూసేశారు, అందుకే పని ఆపాను. ఇంకా చేయాలంటే నాకు చెప్పండి."
    override val notChanging = "స్క్రీన్ మారడం లేదు, అందుకే ఆపేశాను. మీరే చేయండి, లేదా ఏం చేయాలో చెప్పండి."
    override val hiddenScreen = "ఈ స్క్రీన్ నాకు కనిపించడం లేదు, మీరే చేయండి. మీ పని అయ్యాక చెప్పండి."
    override val pin = "మీ PIN మీరే ఎంటర్ చేయండి. తర్వాత ఏం చేయాలో చెప్పండి."
    override fun circles(what: String) = "$what, అదే పని మళ్లీ మళ్లీ జరుగుతోంది, అందుకే ఆపేశాను. తర్వాత ఏం చేయాలో చెప్పండి."
    override fun searchingFor(query: String) = "\u201C$query\u201D వెతకడం"
    override fun openingAgain(app: String) = "$app తెరవడం"
    override val paymentsTitle = "డబ్బు పనులు మీవే"
    override fun paymentsYours(app: String) = "డబ్బు కట్టే పనులు మీరే చేయాలి, అందుకే $app తెరవలేదు. మీరే తెరిచి కట్టండి."

    override val brainTrouble = "AI సమస్య"
    override val phoneTrouble = "ఫోన్ సమస్య"
    override val somethingWrong = "ఏదో తప్పు జరిగింది"
    override val somethingWrongAloud = "ఏదో తప్పు జరిగింది."
    override val phoneRefused = "ఫోన్ ఆ పని చేయనివ్వలేదు."
    override fun brainProblem(why: String) = when {
        why.contains("didn't accept the key") -> "నా AI key పని చేయడం లేదు. Settings లో మళ్లీ పేస్ట్ చేయండి."
        why.contains("today's free") ->
            "ఈరోజు Google ఉచిత లిమిట్ అయిపోయింది. ${why.substringAfter("resets it at ").trim()} కి మళ్లీ వస్తుంది. ఇప్పుడే కావాలంటే Settings లో paid key పెట్టండి."
        why.contains("limit is used up") -> "ఉచిత Google AI ఇప్పుడు బిజీగా ఉంది. ఒక నిమిషం తర్వాత మళ్లీ అడగండి."
        why.contains("DeepSeek credits") -> "మీ DeepSeek క్రెడిట్ అయిపోయింది, అందుకే ఇప్పుడు ఆలోచించలేను."
        why.contains("credits") -> "మీ OpenRouter క్రెడిట్ అయిపోయింది, అందుకే ఇప్పుడు ఆలోచించలేను."
        else -> "ఇప్పుడు AI ని చేరుకోలేకపోయాను."
    }
    override val dayLimitTitle = "ఈరోజు ఉచిత లిమిట్ అయిపోయింది"
    override fun dayLimitDetail(time: String) = "$time కి మళ్లీ వస్తుంది. ఇప్పుడే కావాలంటే paid key పెట్టండి."

    override fun askTitle(a: Approval) = when (a.risk) {
        Risk.SEND -> "ఈ మెసేజ్ పంపాలా?"
        Risk.POST -> "ఇది పోస్ట్ చెయ్యాలా?"
        Risk.CALL -> "ఈ కాల్ చెయ్యాలా?"
        Risk.REMEMBER -> "ఇది గుర్తు పెట్టుకోవాలా?"
        Risk.FILL -> "మీ ${a.target.removePrefix("my ")} నింపాలా?"
        Risk.MONEY, Risk.DESTROY, Risk.SENSITIVE -> "\u201C${a.target.take(30)}\u201D నొక్కాలా?"
    }
    override fun askWarning(risk: Risk) = when (risk) {
        Risk.MONEY -> "దీనికి డబ్బు ఖర్చు కావచ్చు."
        Risk.DESTROY -> "దీన్ని మళ్లీ వెనక్కి తీసుకోలేరు."
        else -> null
    }
    override fun yesLabel(risk: Risk) = when (risk) {
        Risk.SEND -> "పంపు"
        Risk.POST -> "పోస్ట్ చెయ్యి"
        Risk.CALL -> "కాల్ చెయ్యి"
        Risk.REMEMBER -> "గుర్తు పెట్టుకో"
        Risk.FILL -> "నింపు"
        else -> "చెయ్యి"
    }
    override val noLabel = "వద్దు"
    // Asked the way people ask it, with the words on the buttons (see [Approval.question]).
    override fun askQuestion(a: Approval) = when (a.risk) {
        Risk.SEND -> {
            val message = a.body?.let { "\u201C${it.take(SPOKEN_BODY)}\u201D అని" } ?: "ఈ మెసేజ్"
            when {
                a.unsure -> "ఇది ${a.to} చాట్, కానీ ఆ పేరు మీరు చెప్పినట్టు వినిపించలేదు. $message ఇక్కడ పంపాలా, వద్దా?"
                a.to != null -> "${a.to} కి $message పంపాలా, వద్దా?"
                else -> "$message పంపాలా, వద్దా?"
            }
        }
        Risk.POST -> "ఇది పోస్ట్ చెయ్యాలా, వద్దా?"
        Risk.CALL -> if (a.to != null) "${a.to} కి కాల్ చెయ్యాలా, వద్దా?" else "ఈ కాల్ చెయ్యాలా, వద్దా?"
        Risk.REMEMBER -> "ఇది గుర్తు పెట్టుకోవాలా, వద్దా?"
        Risk.FILL -> (a.to?.let { "$it లో " } ?: "") + "మీ ${a.target.removePrefix("my ")} నింపాలా, వద్దా?"
        Risk.MONEY -> "దీనికి డబ్బు ఖర్చు కావచ్చు. చెయ్యాలా, వద్దా?"
        Risk.DESTROY -> "దీన్ని మళ్లీ వెనక్కి తీసుకోలేరు. చెయ్యాలా, వద్దా?"
        Risk.SENSITIVE -> "ఇది మీరు చెబితేనే చేస్తాను. చెయ్యాలా, వద్దా?"
    }
    override fun askSummary(a: Approval) = when {
        a.risk == Risk.FILL -> "${a.target} నింపడం"
        a.risk == Risk.REMEMBER -> "గుర్తు: ${a.body.orEmpty().take(60)}"
        a.body != null && a.target == a.body -> "\u201C${a.body.take(40)}\u201D$SENDING"
        else -> "\u201C${a.target.take(40)}\u201D నొక్కడం"
    }
    private const val SENDING = " పంపడం"
    override fun toWhom(where: String) = "ఎవరికి: $where"
    override fun didntCatch(yes: String) = "మీ జవాబు అర్థం కాలేదు. \u201C$yes\u201D లేదా \u201C$noLabel\u201D అనండి, లేదా కార్డ్ మీద నొక్కండి."
    override val ownChat = "మీ సొంత చాట్"
    override fun sentTo(text: String, to: String?) = (to?.let { "$it కి " } ?: "") + "\u201C${text.take(SPOKEN_BODY)}\u201D పంపాను."
    override fun sentUnseen(text: String) = "\u201C${text.take(SPOKEN_BODY)}\u201D పంపే బటన్ నొక్కాను, కానీ చాట్‌లో కనిపించడం లేదు. ఒకసారి చూడండి."
    override fun notSent(text: String) = "\u201C${text.take(SPOKEN_BODY)}\u201D చాట్‌లో రాశాను, కానీ అది వెళ్లలేదు. మీరే Send నొక్కండి, లేదా మళ్లీ ప్రయత్నించమని చెప్పండి."
    override fun whatsMissing(risk: Risk) =
        if (risk == Risk.SEND) "మెసేజ్ ఎవరికో నాకు ఇంకా తెలియలేదు, అందుకే ఏమీ పంపలేదు. ఆ మనిషి పేరు, మెసేజ్ చెప్పండి."
        else "మీ జవాబు నాకు స్పష్టంగా తెలియలేదు, అందుకే ఆ పని చేయలేదు. బదులుగా ఏం చేయాలో చెప్పండి."
    override fun sayYesOrNo(yes: String) = "\u201C$yes\u201D లేదా \u201C$noLabel\u201D అనండి"
    override fun fillHint(muted: Boolean) = (if (muted) tapYesOrNo("నింపు") else sayYesOrNo("నింపు")) + "  \u00B7  30 సెకన్లు"
    override fun tapYesOrNo(yes: String) = "మైక్ ఆఫ్‌లో ఉంది: $noLabel లేదా $yes నొక్కండి"
    override fun goingAhead(what: String, seconds: Int) =
        if (what.endsWith(SENDING)) "$seconds సెకన్లలో పంపుతాను" else "$seconds సెకన్లలో చేస్తాను"
    override fun countdownAloud(what: String) = "$what, కొద్ది సెకన్లలో."
    override val cancelLabel = "రద్దు"
    override val carryOnLabel = "కొనసాగించు"
    override val stopLabel = "ఆపు"
    override val carryOnHint = "లేదా పని అయ్యాక \u201Cకొనసాగించు\u201D అనండి"
    override val carryOnHintMuted = "పని అయ్యాక కొనసాగించు నొక్కండి"
}
