package com.kasthuri.jarvis.service

/**
 * Android 13 and newer can refuse to switch Accessibility on for an app that was installed from a
 * file, until the user allows it in App info ("Allow restricted settings"). An app can't lift that
 * block and Android doesn't let it read whether it's there, so this works it out from what an app
 * may know: the Android version, how the app was installed, and whether the user has switched
 * Accessibility on since then. Pure, so it can be tested; [AccessRecord] reads the facts.
 */
object RestrictedAccess {
    const val FIRST_SDK = 33

    /** The same numbers as PackageInstaller.PACKAGE_SOURCE_... */
    const val UNKNOWN = 0
    const val STORE = 2
    const val LOCAL_FILE = 3
    const val DOWNLOADED_FILE = 4

    /**
     * [installedAt]: the last install or update. An update from a file brings the block back, so
     * only what happened after it counts.
     */
    data class Facts(
        val sdk: Int,
        val source: Int,
        val installedAt: Long,
        val switchOn: Boolean,
        /** When the user last switched Accessibility on after it had been off. */
        val turnedOnAt: Long = 0L,
        /** When Jarvis last sent the user to Android's Accessibility settings. */
        val triedAt: Long = 0L,
        /** When Jarvis last sent the user to its App info. */
        val infoAt: Long = 0L,
    )

    private fun Facts.tried() = triedAt > 0L && triedAt >= installedAt

    private fun Facts.turnedOn() = turnedOnAt > 0L && turnedOnAt >= installedAt

    /**
     * Whether Settings has the steps: always on a phone that can have the block, so they can be found
     * before they are needed. A store's installs are never blocked.
     */
    fun offers(f: Facts): Boolean = f.sdk >= FIRST_SDK && f.source != STORE

    /** Whether the block may be what keeps the switch off now. Not once it was turned on by hand since the last install. */
    fun mayBlock(f: Facts): Boolean = offers(f) && !f.switchOn && !f.turnedOn()

    /**
     * Which of the three steps comes next: try the switch, allow it in App info, switch it on. A try
     * after App info that left the switch off leads back to App info. 0 while the switch is on.
     */
    fun next(f: Facts): Int = when {
        f.switchOn -> 0
        !f.tried() -> 1
        f.infoAt >= f.triedAt -> 3
        else -> 2
    }

    /** For the report a user can copy. */
    fun line(f: Facts): String = when {
        f.sdk < FIRST_SDK -> "not on this Android version"
        f.turnedOn() -> "switched on since the last install"
        mayBlock(f) -> "may block the switch"
        else -> "not checked since the last install"
    } + ", installed from " + when (f.source) {
        STORE -> "a store"
        LOCAL_FILE -> "a file"
        DOWNLOADED_FILE -> "a downloaded file"
        else -> "an unnamed source"
    }
}
