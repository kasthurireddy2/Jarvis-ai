package com.kasthuri.jarvis.wake

/** When the phone may listen for the name. Every line has to hold, and it stops as soon as one doesn't. */
data class WakeRules(
    /** The user turned it on. */
    val on: Boolean,
    /** A name has been taught and the model that hears it is on the phone. */
    val ready: Boolean,
    val micAllowed: Boolean,
    /** Jarvis is turning its own access off, for a payment app or because the user asked. */
    val turningOff: Boolean,
    /** The user is already talking with Jarvis. */
    val inSession: Boolean,
    val screenOn: Boolean,
    val locked: Boolean,
    val inCall: Boolean,
    /** Another app is recording: it goes first. */
    val micTaken: Boolean,
    /** Jarvis's own page for teaching and trying the name is using the microphone. */
    val beingTaught: Boolean,
) {
    /** The setting is on and could work: the notice shows. */
    val standingBy get() = on && ready && micAllowed && !turningOff && !inSession
    val listen get() = standingBy && screenOn && !locked && !inCall && !micTaken && !beingTaught

    /** What keeps it from listening, for the session log; null when nothing does. */
    val resting: String?
        get() = when {
            !on -> "it's off"
            !ready -> "no name is taught yet, or its small download is missing"
            !micAllowed -> "the microphone isn't allowed"
            turningOff -> "accessibility is being turned off"
            inSession -> "a session was on"
            !screenOn -> "the screen was off"
            locked -> "the phone was locked"
            inCall -> "a call was on"
            micTaken -> "another app was using the microphone"
            beingTaught -> "the page for teaching the name was open"
            else -> null
        }
}
