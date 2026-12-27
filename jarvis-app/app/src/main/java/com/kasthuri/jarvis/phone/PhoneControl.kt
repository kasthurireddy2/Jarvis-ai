package com.kasthuri.jarvis.phone

import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.Screen
import kotlinx.coroutines.delay

class PhoneException(message: String) : Exception(message)

interface PhoneControl {
    suspend fun capture(includeImage: Boolean): Screen
    suspend fun perform(move: Move, screen: Screen)
    suspend fun fingerprint(): Int

    /** The screen as it is now, only to look at: a move still goes by the last [capture]. */
    suspend fun glance(): Screen = capture(includeImage = false)
    suspend fun waitQuiet()

    /** A screenshot of the screen as it is now, or null when it can't be taken. */
    suspend fun screenshot(): ByteArray? = null

    /** A screenshot and its tiny picture (see [com.kasthuri.jarvis.model.Screen.look]). */
    suspend fun shot(): Pair<ByteArray, LongArray?>? = screenshot()?.let { it to null }

    /** True when [name] is a payment or money app, which Jarvis never opens. */
    suspend fun isPaymentApp(name: String): Boolean = FinanceApps.paymentAppName(name)

    /** The home screen's app (the launcher), so a task can tell when the user went home themselves. */
    suspend fun homePackage(): String = ""

    /** The names of the apps that can be opened. */
    suspend fun appNames(): List<String> = emptyList()

    /** The apps that can be opened, with their packages. */
    suspend fun installedApps(): List<AppMatch.App> = appNames().map { AppMatch.App(it, it) }

    /** Closes the app in front (through the recent apps screen) and goes home. */
    suspend fun closeFrontApp(selfPkg: String) {
        perform(Move.Home, capture(includeImage = false))
    }

    /**
     * On the recent apps screen, swipes the app cards away one by one, at most [max], and
     * returns how many went. Phones without such a screen return 0.
     */
    suspend fun dismissRecentCards(selfPkg: String, max: Int): Int = 0

    /** Waits until the screen differs from [from], for at most [ms]. True when it changed. */
    suspend fun waitChange(from: Int, ms: Long): Boolean {
        var left = ms
        while (left > 0) {
            if (fingerprint() != from) return true
            delay(100)
            left -= 100
        }
        return fingerprint() != from
    }
}
