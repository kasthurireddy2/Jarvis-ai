package com.kasthuri.jarvis.service

import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.Echo
import com.kasthuri.jarvis.agent.Phase

/**
 * While TalkBack is on, picks which steps TalkBack reads out: each new step once, never over
 * Jarvis's own voice, and not when Jarvis has just said the same thing. Answers, questions
 * and results are already spoken by Jarvis. Only where it is going is read: the app it opens or
 * searches, and each new step of a goal with several steps. Taps and scrolls are not.
 */
class StepReader {
    private var lastRead: String? = null
    /** A step that came while Jarvis was talking, read once it's quiet. */
    private var waiting: String? = null

    /** A new status. Returns the words to read now, or null. */
    fun onStatus(status: AgentStatus, speaking: String?, justSaid: String?): String? {
        val line = lineFor(status)
        waiting = null
        if (line == null || line == lastRead) return null
        if (speaking != null) {
            waiting = line
            return null
        }
        return read(line, justSaid)
    }

    /** Jarvis stopped talking. Returns the step that waited, if it is still the one showing. */
    fun onQuiet(justSaid: String?): String? {
        val line = waiting ?: return null
        waiting = null
        if (line == lastRead) return null
        return read(line, justSaid)
    }

    private fun read(line: String, justSaid: String?): String? {
        lastRead = line
        if (justSaid != null && Echo.sameMessage(line, justSaid)) return null
        return line
    }

    companion object {
        fun lineFor(status: AgentStatus): String? {
            if (status.approval != null || status.canResume) return null
            val progress = status.progress
            // A goal with several steps: each step once, when it starts.
            if (progress != null && progress.total >= 2) {
                if (status.phase != Phase.ACTING && status.phase != Phase.THINKING) return null
                val now = progress.current.trim().trimEnd('.')
                return if (now.isEmpty()) "${progress.label}." else "${progress.label}. $now."
            }
            if (status.phase != Phase.ACTING) return null
            val label = status.label.trim()
            // Only labels that say where Jarvis is going: "Tapping" or "Scrolling" says nothing.
            return label.takeIf(status.lines::saysWhere)
        }
    }
}
