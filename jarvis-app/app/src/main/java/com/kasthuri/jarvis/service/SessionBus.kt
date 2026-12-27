package com.kasthuri.jarvis.service

import com.kasthuri.jarvis.agent.AgentStatus
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the screen of the app shows about the session. Written on the main thread. */
object SessionBus {
    val serviceConnected = MutableStateFlow(false)
    val running = MutableStateFlow(false)
    val status = MutableStateFlow(AgentStatus.idle)
    val heard = MutableStateFlow("")
    val log = MutableStateFlow<List<String>>(emptyList())
    val timeline = MutableStateFlow<List<Pair<String, String>>>(emptyList())

    private val time = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun step(what: String, detail: String) {
        timeline.value = (timeline.value + (what to detail)).takeLast(40)
    }

    /** Debug builds also print the session log to logcat, for the emulator check. Null in release builds. */
    var echo: ((String) -> Unit)? = null

    /** Swaps the user's saved details for their labels, so a log someone shares gives none of them away. */
    var hide: (String) -> String = { it }

    fun add(said: String) {
        val line = hide(said)
        val entry = "${time.format(Date())}  $line"
        log.value = (log.value + entry).takeLast(80)
        echo?.invoke(line)
    }
}
