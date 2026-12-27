package com.kasthuri.jarvis.service

/**
 * How long the payment-screen checks took during one session, for the log, so the cost of the
 * check can be seen on a real phone. Pure, so it can be tested on a computer.
 */
class ScanStats {
    private var count = 0
    private var totalMs = 0L
    private var longestMs = 0L
    private var mostNodes = 0

    fun add(ms: Long, nodes: Int) {
        count++
        totalMs += ms
        longestMs = maxOf(longestMs, ms)
        mostNodes = maxOf(mostNodes, nodes)
    }

    /** One log line, or null when nothing was checked. Clears the numbers for the next session. */
    fun summary(): String? {
        if (count == 0) return null
        val line = "Payment screen checks: $count, average ${totalMs / count} ms, longest $longestMs ms, " +
            "up to $mostNodes views (on their own thread)"
        count = 0
        totalMs = 0
        longestMs = 0
        mostNodes = 0
        return line
    }
}
