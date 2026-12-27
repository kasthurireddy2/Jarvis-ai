package com.kasthuri.jarvis.service

import android.app.ApplicationExitInfo

/**
 * Works out why Jarvis's Accessibility switch is off, in words a user understands. Pure, so it
 * can be tested on a computer: the Android parts (saved record, exit history) are read in
 * [AccessRecord] and handed in.
 */
object OffReason {

    enum class SelfOffWhy { PAYMENT_APP, PAYMENT_SCREEN, EXCLUDED_APP, BEFORE_PAYING, ERROR }

    data class SelfOff(val at: Long, val why: SelfOffWhy, val app: String, val seen: String = "")

    /** One of Android's records of how Jarvis's process ended. */
    data class Exit(val at: Long, val reason: Int, val description: String?, val status: Int = 0)

    data class Explanation(
        /** What happened, in one or two sentences. */
        val happened: String,
        /** What to do now, as numbered steps. */
        val todo: List<String>,
        /** True when the phone closed Jarvis, so the phone-cleaner steps help. */
        val phoneClosedIt: Boolean,
        /** A short name for the report and the session log. */
        val kind: String,
    ) {
        /** All of it as plain text. */
        val text: String get() = (listOf(happened) + todo).joinToString(" ")
    }

    const val BROKEN_NOTICE = "Jarvis had an error and turned its access off, so it can't stay on when you pay. Tap to turn it back on."

    /** A restart this soon after an error is Android bringing Jarvis back, not the user. */
    private const val RESTART_MS = 60_000L

    /** Signals that mean native code broke. A plain kill by the phone isn't an error. */
    private val errorSignals = setOf(4, 5, 6, 7, 8, 11)

    fun isError(e: Exit): Boolean = when (e.reason) {
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> true
        ApplicationExitInfo.REASON_SIGNALED -> e.status in errorSignals
        else -> false
    }

    /**
     * Whether Jarvis died from an error moments ago with its switch on. Android starts it again
     * once, but after a second error it gives up and leaves the switch on with nothing behind it. So
     * Jarvis turns the switch off the first time.
     */
    fun brokeJustNow(connectedAt: Long, selfOffAt: Long, now: Long, exits: List<Exit>): Boolean {
        if (connectedAt <= 0L || selfOffAt >= connectedAt) return false
        val last = exits.filter { it.at >= connectedAt }.maxByOrNull { it.at } ?: return false
        return isError(last) && now - last.at <= RESTART_MS
    }

    private const val TURN_ON = "Tap Turn it on and switch Jarvis on in Accessibility."
    private const val KEEP_ON = "Tap Keep it on to stop your phone doing this again."

    /**
     * [connectedAt]: when the switch was last turned on (0 if never). [unboundAt]: when Android last
     * let go of the service while Jarvis was still running (0 if never). Returns null when
     * there's nothing to explain, like a first setup.
     */
    fun explain(connectedAt: Long, selfOff: SelfOff?, unboundAt: Long, exits: List<Exit>): Explanation? {
        if (connectedAt <= 0L) return null
        if (selfOff != null && selfOff.at >= connectedAt) return selfOffText(selfOff)
        // Android let go of the service while Jarvis kept running: someone switched it off in
        // Settings, by hand or by a phone setting. A force stop gives no such callback.
        if (unboundAt >= connectedAt) {
            return Explanation(
                "Accessibility for Jarvis was switched off in Android's settings, by hand or by a phone setting.",
                listOf(TURN_ON), phoneClosedIt = false, kind = "switched off in settings",
            )
        }
        val exit = exits.filter { it.at >= connectedAt }.maxByOrNull { it.at }
            ?: return Explanation(
                "Accessibility for Jarvis is off, and Jarvis didn't turn it off itself.",
                listOf(TURN_ON), phoneClosedIt = false, kind = "off, cause unknown",
            )
        return exitText(exit)
    }

    private fun selfOffText(s: SelfOff): Explanation {
        val app = s.app.ifBlank { "a payment app" }
        val appTitle = app.replaceFirstChar { it.uppercase() }
        return when (s.why) {
            SelfOffWhy.PAYMENT_APP -> Explanation(
                "$appTitle opened. $appTitle handles payments or money, and Jarvis always turns its own access off in payment, wallet, bank and crypto apps.",
                listOf("Finish in $app.", TURN_ON), phoneClosedIt = false, kind = "payment app opened: $app",
            )
            SelfOffWhy.PAYMENT_SCREEN -> Explanation(
                "A payment screen opened in $app" +
                    (if (s.seen.isNotBlank()) " (it showed \u201C${s.seen}\u201D)" else "") +
                    ". Jarvis always turns its own access off on payment, wallet and UPI PIN screens.",
                listOf("Finish in $app.", TURN_ON),
                phoneClosedIt = false, kind = "payment screen opened: $app" + (if (s.seen.isNotBlank()) " (${s.seen})" else ""),
            )
            SelfOffWhy.EXCLUDED_APP -> Explanation(
                "$appTitle opened. You chose $app in Excluded apps, so Jarvis turned its own access off.",
                listOf("Finish in $app.", TURN_ON), phoneClosedIt = false, kind = "excluded app opened: $app",
            )
            SelfOffWhy.ERROR -> Explanation(
                "Jarvis had an error. It turned its own access off, so its switch can't stay on when you open a payment app.",
                listOf(TURN_ON, "Send the report: Settings > Help > Keep Jarvis on > Copy report."),
                phoneClosedIt = false, kind = "turned off after an error",
            )
            SelfOffWhy.BEFORE_PAYING -> Explanation(
                "You turned Jarvis's access off before paying.",
                listOf("Finish paying.", TURN_ON), phoneClosedIt = false, kind = "turned off before paying",
            )
        }
    }

    private fun exitText(e: Exit): Explanation = when (e.reason) {
        ApplicationExitInfo.REASON_USER_REQUESTED -> Explanation(
            "Your phone fully closed Jarvis (Force stop, a cleaner, battery saver, or clearing recent apps). Android then turns its Accessibility off.",
            listOf(TURN_ON, KEEP_ON), phoneClosedIt = true, kind = "force stopped",
        )
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> Explanation(
            "Jarvis stopped after an error (${label(e.reason)}), and its access was off afterwards.",
            listOf(TURN_ON, "Send the report: Settings > Help > Keep Jarvis on > Copy report."),
            phoneClosedIt = false, kind = "error: ${label(e.reason)}",
        )
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> Explanation(
            "Jarvis was updated, and its access was off afterwards.",
            listOf(TURN_ON), phoneClosedIt = false, kind = "updated",
        )
        else -> Explanation(
            "Your phone stopped Jarvis in the background (${label(e.reason)}), and its access was off afterwards.",
            listOf(TURN_ON, KEEP_ON), phoneClosedIt = true, kind = "stopped by the phone: ${label(e.reason)}",
        )
    }

    fun label(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "exited"
        ApplicationExitInfo.REASON_SIGNALED -> "killed by a signal"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
        ApplicationExitInfo.REASON_CRASH -> "crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
        ApplicationExitInfo.REASON_ANR -> "not responding"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "failed to start"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission changed"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "used too much battery or memory"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "force stopped"
        ApplicationExitInfo.REASON_USER_STOPPED -> "user stopped"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "a needed app stopped"
        ApplicationExitInfo.REASON_OTHER -> "closed by the phone"
        ApplicationExitInfo.REASON_FREEZER -> "frozen in the background"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "app state changed"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "updated"
        else -> "reason $reason"
    }
}
