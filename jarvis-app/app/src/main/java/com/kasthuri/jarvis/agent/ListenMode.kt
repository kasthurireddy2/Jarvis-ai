package com.kasthuri.jarvis.agent

/**
 * Which speech recognizer to listen with. The phone's online recognizer hears best, so it is
 * used whenever it can be. With no internet, the phone's own offline recognizer takes over if
 * the phone has one, and the online one is tried again every so often.
 */
object ListenMode {
    enum class Mode { ONLINE, OFFLINE }

    /** How long to stay offline before trying the online recognizer again. */
    const val RETRY_ONLINE_MS = 60_000L

    // Android's SpeechRecognizer error codes.
    private const val NETWORK_TIMEOUT = 1
    private const val NETWORK = 2
    private const val SERVER = 4
    private const val SERVER_DISCONNECTED = 11
    private const val LANGUAGE_NOT_SUPPORTED = 12
    private const val LANGUAGE_UNAVAILABLE = 13

    private val noInternet = setOf(NETWORK_TIMEOUT, NETWORK, SERVER, SERVER_DISCONNECTED)
    private val noLanguagePack = setOf(LANGUAGE_NOT_SUPPORTED, LANGUAGE_UNAVAILABLE)

    /**
     * The mode to switch to after [error], or null to stay as it is. A server error while the
     * phone has internet is a hiccup, not a lost connection, so only [hasInternet] false moves
     * listening offline.
     */
    fun afterError(mode: Mode, error: Int, offlineAvailable: Boolean, hasInternet: Boolean = false): Mode? = when {
        mode == Mode.ONLINE && error in noInternet && offlineAvailable && !hasInternet -> Mode.OFFLINE
        mode == Mode.OFFLINE && error in noLanguagePack -> Mode.ONLINE
        else -> null
    }

    /** True when the offline recognizer lacks the language, so it shouldn't be tried again this session. */
    fun packMissing(error: Int) = error in noLanguagePack

    fun retryOnline(mode: Mode, offlineSince: Long, now: Long) = mode == Mode.OFFLINE && now - offlineSince >= RETRY_ONLINE_MS
}
