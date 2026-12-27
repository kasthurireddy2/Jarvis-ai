package com.kasthuri.jarvis.service

import android.os.Handler
import android.os.HandlerThread
import com.kasthuri.jarvis.phone.PaymentPolicy

/** Finds a protected app among the windows on screen, reading only which app each window belongs to. */
class PaymentWatch(
    /** The app windows on screen now. */
    private val windows: () -> List<Window>,
    /** The app in front, as it answers itself. */
    private val front: () -> String?,
    private val policy: () -> PaymentPolicy,
    /** Called on the watch's own thread. */
    private val onFound: (String) -> Unit,
) {
    /** One app window: its title, and its app, which answers itself. */
    class Window(val title: CharSequence?, val app: () -> String?)

    private val thread = HandlerThread("pay-watch").also { it.start() }
    private val worker = Handler(thread.looper)

    /** The protected app named by a window's title. Quick: nothing waits for the app itself. */
    fun named(): String? = windows().firstNotNullOfOrNull { policy().titled(it.title) }

    /** The protected app on screen, asking each app. One that is still starting can take seconds to answer. */
    fun asked(): String? {
        val rules = policy()
        front()?.takeIf(rules::protects)?.let { return it }
        return windows().firstNotNullOfOrNull { it.app()?.takeIf(rules::protects) }
    }

    /** Asks the apps on screen, off the main thread. [clear] runs when none of them is protected. */
    fun look(clear: (() -> Unit)? = null) {
        // One look waiting its turn sees everything that changed meanwhile.
        if (clear == null) worker.removeCallbacksAndMessages(LATEST)
        worker.postDelayed({
            val found = runCatching { named() ?: asked() }.getOrNull()
            if (found != null) onFound(found) else clear?.invoke()
        }, if (clear == null) LATEST else null, 0L)
    }

    fun stop() {
        worker.removeCallbacksAndMessages(null)
        thread.quitSafely()
    }

    private companion object {
        val LATEST = Any()
    }
}
