package com.kasthuri.jarvis.agent

enum class Phase { IDLE, LISTENING, THINKING, ACTING, CONFIRMING, DONE, ERROR }

/** Where a goal with several steps stands: [at] is the current step, counted from 0. */
data class StepProgress(val at: Int, val total: Int, val current: String, val lines: Lines = EnglishLines) {
    val label: String get() = lines.stepOf(minOf(at + 1, total), total)
}

data class AgentStatus(
    val phase: Phase,
    val label: String,
    val detail: String = "",
    val countdown: Int? = null,
    /** Set while Jarvis waits for the user's yes to this step. */
    val approval: Approval? = null,
    val progress: StepProgress? = null,
    /** The user has a part to do; "carry on" picks the task up again. */
    val canResume: Boolean = false,
    /** The goal's steps with whether each is done, shown on the "your turn" card. */
    val checklist: List<Pair<String, Boolean>> = emptyList(),
    /** The brain can't go on until the user adds a key: the card offers Open Settings. */
    val opensSettings: Boolean = false,
    /** The language of the task this is about. */
    val lines: Lines = EnglishLines,
) {
    companion object {
        val idle = AgentStatus(Phase.IDLE, "Off")
        val listening = AgentStatus(Phase.LISTENING, "Listening")
    }
}

/** The task ends here. [title] and the message are for the log and the brain; [shown] is what the user reads and hears. */
class Halt(val title: String, message: String, val shownTitle: String = title, val shown: String = message) : Exception(message)

/** The user said no to a step, or didn't answer in time. */
class Declined(val approval: Approval, val timedOut: Boolean) : Exception(approval.summary)
