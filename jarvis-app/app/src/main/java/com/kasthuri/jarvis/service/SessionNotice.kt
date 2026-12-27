package com.kasthuri.jarvis.service

import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.Phase

/**
 * What the session notification says while TalkBack is on. TalkBack's swipe can't reach the
 * floating bar, but it always reaches notifications, so the current step and a way to stop are here.
 * Its buttons can only stop, cancel or mute: a notification never answers yes to anything.
 */
data class SessionNotice(val title: String, val text: String, val buttons: List<Button>) {

    enum class Button(val label: String) {
        STOP("Stop"),
        MUTE("Mute"),
        UNMUTE("Unmute"),
        /** Answers no to the question on the card, or cancels a countdown. */
        NO("No"),
        CANCEL("Cancel"),
    }

    companion object {
        fun of(status: AgentStatus, muted: Boolean): SessionNotice {
            val approval = status.approval
            val mic = if (muted) Button.UNMUTE else Button.MUTE
            return when {
                approval != null -> {
                    val body = approval.body?.let { "\u201C$it\u201D" } ?: approval.warning
                    val text = listOfNotNull(approval.where?.let(approval.lines::toWhom), body).joinToString(": ")
                    SessionNotice(approval.title, text, listOf(Button.NO, Button.STOP))
                }
                status.phase == Phase.CONFIRMING ->
                    SessionNotice(if (status.lines.telugu) status.lines.goingAhead(status.detail, status.countdown ?: 3) else "Going ahead in ${status.countdown ?: 3}", status.detail, listOf(Button.CANCEL, Button.STOP))
                status.canResume -> SessionNotice(status.label, status.detail, listOf(Button.STOP))
                muted && status.progress == null && status.phase == Phase.LISTENING ->
                    SessionNotice("Muted", "Unmute to talk to Jarvis again", listOf(Button.STOP, mic))
                else -> {
                    val progress = status.progress
                    val text = if (progress != null) {
                        listOf(progress.label, progress.current).filter { it.isNotBlank() }.joinToString(" \u00B7 ")
                    } else {
                        status.detail
                    }
                    SessionNotice(status.label, text, listOf(Button.STOP, mic))
                }
            }
        }
    }
}
