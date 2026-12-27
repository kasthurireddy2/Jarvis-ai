package com.kasthuri.jarvis.service

/**
 * Turns the Accessibility switch off when Jarvis crashes, before Android deals with the crash as
 * usual. Without this the switch can stay on with a dead or stuck service behind it, and nothing
 * would turn it off when a payment app opens.
 */
object CrashGuard {
    private var installed = false

    @Synchronized
    fun install() {
        if (installed) return
        installed = true
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                JarvisService.broken()
            } catch (_: Throwable) {
                // The crash itself still has to reach Android.
            }
            next?.uncaughtException(thread, error)
        }
    }
}
