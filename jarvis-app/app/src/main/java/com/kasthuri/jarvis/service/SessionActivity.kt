package com.kasthuri.jarvis.service

/** Session-local elapsed time. Background work extends the session, never the screen hold. */
internal class SessionActivity(start: Long) {
    private var lastActivity = start
    private var lastInput = start
    private var keepUntil = start

    fun speech(now: Long) {
        lastActivity = now
        lastInput = now
        // A recognizer can stop sending callbacks mid-utterance. Never hold the screen indefinitely.
        keepUntil = now + 60_000L
    }

    fun speechEnded(now: Long) {
        // Allow a short pause between sentences. Empty recognition cycles must not extend the hold.
        keepUntil = minOf(keepUntil, now + 5_000L)
    }

    /**
     * A task is being carried out: the phone must not lock under it, because a locked phone
     * can't be worked. The hold is short and ends [WORK_HOLD_MS] after the user last spoke or
     * typed, so a stuck task never keeps the display on.
     */
    fun working(now: Long) {
        val cap = lastInput + WORK_HOLD_MS
        if (now < cap) keepUntil = maxOf(keepUntil, minOf(now + WORK_STEP_MS, cap))
    }

    fun keepScreenOn(now: Long) = now < keepUntil

    fun quietTime(now: Long, busy: Boolean): Long {
        if (busy) lastActivity = now
        return now - lastActivity
    }

    companion object {
        const val WORK_HOLD_MS = 3 * 60_000L
        private const val WORK_STEP_MS = 10_000L
    }
}
