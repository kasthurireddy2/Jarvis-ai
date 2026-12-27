package com.kasthuri.jarvis.service

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.kasthuri.jarvis.data.AppSettings
import com.kasthuri.jarvis.data.NameStore
import com.kasthuri.jarvis.stt.MicFrames
import com.kasthuri.jarvis.wake.NameInSpeech
import com.kasthuri.jarvis.wake.NameSpotter
import com.kasthuri.jarvis.wake.SoundPrints
import com.kasthuri.jarvis.wake.Sureness
import com.kasthuri.jarvis.wake.TaughtName
import com.kasthuri.jarvis.wake.WakeModels
import com.kasthuri.jarvis.wake.WakeRules
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Listens for the agent's name while the setting is on, and only while [WakeRules] allow it. What it
 * hears stays in memory for a second or two and never leaves the phone. While the setting is off,
 * nothing here runs: no receiver, no microphone, no model. Main thread only, unless noted.
 */
class WakeWatch(
    private val context: Context,
    private val inSession: () -> Boolean,
    private val turningOff: () -> Boolean,
    /** Shows or takes away the notice that the phone listens for this name. */
    private val notice: (String?) -> Unit,
    /** The name was called: start getting ready. [Call.plain] says whether to show it yet. False when no session could start. */
    private val onCalled: (String, Call) -> Boolean,
    /** The user finished the sentence with the name in it; null when the recording is lost. */
    private val onFinished: (Call, NameSpotter.Event.Finished?) -> Unit,
) {
    /** What is known of a call from its sound alone. */
    class Call(
        /** So close to the taught name that hardly any other talk comes there. */
        val clear: Boolean,
        /** The phone itself was playing something, which may be what was heard. */
        val overSound: Boolean,
    ) {
        /** Beyond doubt already: Jarvis shows itself and answers at once. Otherwise the written words decide first. */
        val plain get() = clear && !overSound
    }

    private val main = Handler(Looper.getMainLooper())
    private val settings = AppSettings(context)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val opener = Executors.newSingleThreadExecutor { Thread(it, "Jarvis-name").apply { isDaemon = true } }
    private var watching = false
    private var mic: MicFrames? = null
    /** Counts each time listening starts or stops, so a late answer from an earlier time is ignored. */
    @Volatile private var turn = 0
    private var opening = false
    private var noticeFor: String? = null
    /** The name was called and the user is still speaking: the microphone stays until they finish. */
    private val called get() = call != null
    private var call: Call? = null
    private var failures = 0
    private var notBefore = 0L

    /** The opened models, kept between screens so listening starts at once. */
    private class Ear(val taught: TaughtName, val prints: SoundPrints, val spotter: NameSpotter)
    private var ear: Ear? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) = sync()
    }
    private val recordings = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) = sync()
    }
    /** A call gives no signal an app may read, so it is looked for while the screen is on. */
    private val look = object : Runnable {
        override fun run() {
            sync()
            if (watching && screenOn()) main.postDelayed(this, LOOK_EVERY_MS)
        }
    }

    private fun screenOn() = context.getSystemService(PowerManager::class.java).isInteractive

    private fun rules(taught: TaughtName?) = WakeRules(
        on = settings.wakeByName,
        ready = taught != null && WakeModels.ready(context),
        micAllowed = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
        turningOff = turningOff(),
        inSession = inSession(),
        screenOn = screenOn(),
        locked = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked,
        inCall = audio.mode != AudioManager.MODE_NORMAL,
        micTaken = runCatching {
            audio.activeRecordingConfigurations.any { it.clientAudioSessionId != mic?.sessionId && it.clientAudioSource != HOTWORD }
        }.getOrDefault(false),
        beingTaught = beingTaught,
    )

    /** Looks at how things are now, and starts or stops listening to match. Safe to call at any time. */
    fun sync() {
        if (!settings.wakeByName || turningOff()) {
            noted(if (turningOff()) "accessibility was being turned off" else "it was turned off")
            stop()
            return
        }
        val taught = NameStore.of(context).taught
        val rules = rules(taught)
        if (!watching) {
            watching = true
            context.registerReceiver(receiver, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            })
            audio.registerAudioRecordingCallback(recordings, main)
        }
        main.removeCallbacks(look)
        if (rules.standingBy && rules.screenOn) main.postDelayed(look, LOOK_EVERY_MS)
        val name = taught?.name?.takeIf { rules.standingBy }
        if (name != noticeFor) {
            // A session shows its own notice in this one's place.
            if (!(name == null && rules.inSession)) notice(name)
            noticeFor = name
        }
        noted(rules.resting)
        if (called) return
        if (!rules.listen) close() else if (SystemClock.elapsedRealtime() >= notBefore) open(taught!!)
    }

    /** Ends everything at once: the setting went off, or Jarvis is giving up its access. */
    fun stop() {
        main.removeCallbacks(look)
        call = null
        close()
        if (noticeFor != null) {
            notice(null)
            noticeFor = null
        }
        release()
        failures = 0
        notBefore = 0L
        if (!watching) return
        watching = false
        runCatching { context.unregisterReceiver(receiver) }
        audio.unregisterAudioRecordingCallback(recordings)
    }

    /** Taught again, or a different name: listen for the new one. */
    fun relearn() {
        call = null
        close()
        release()
        sync()
    }

    private fun release() {
        val old = ear ?: return
        ear = null
        opener.execute { synchronized(old) { old.prints.close() } }
    }

    private fun open(taught: TaughtName) {
        if (mic != null || opening) return
        val mine = ++turn
        ear?.takeIf { it.taught === taught }?.let {
            start(mine, it)
            return
        }
        release()
        opening = true
        opener.execute {
            val made = runCatching {
                val prints = WakeModels.printer(context)
                val spotter = NameSpotter(
                    WakeModels.finder(context), prints, taught,
                    onMissed = { closeness -> main.post { missed(closeness) } },
                    sureness = { Sureness.of(settings.wakeSureness) },
                )
                Ear(taught, prints, spotter)
            }
            main.post {
                val fresh = made.getOrNull()
                ear = fresh
                when {
                    mine != turn -> {
                        opening = false
                        if (turningOff() || !settings.wakeByName) release() else sync()
                    }
                    fresh == null -> {
                        opening = false
                        failed("the name listener couldn't open (${made.exceptionOrNull()?.message})")
                    }
                    else -> {
                        opening = false
                        start(mine, fresh)
                    }
                }
            }
        }
    }

    private fun start(mine: Int, ear: Ear) {
        synchronized(ear) { ear.spotter.reset() }
        var silent = 0
        val frames = MicFrames(
            onFrame = { frame ->
                // Android hands an app that may not listen just now nothing but zeros. Say so in the log, once.
                silent = if (frame.all { it == 0f }) silent + 1 else 0
                if (silent == SILENT_FRAMES) SessionBus.add("Wake by name: the phone gives no sound from the microphone")
                // Mic thread. Once this turn is over, or a payment app opened, sound is dropped unheard.
                val event = synchronized(ear) { if (mine == turn && !turningOff()) ear.spotter.feed(frame) else null }
                when (event) {
                    is NameSpotter.Event.Called -> main.post { if (mine == turn) wake(event) }
                    is NameSpotter.Event.Finished -> main.post { if (mine == turn) finished(event) }
                    null -> Unit
                }
            },
            onFailure = { reason ->
                main.post {
                    if (mine != turn) return@post
                    close()
                    if (called) finished(null) else failed("the microphone stopped ($reason)")
                }
            },
            background = true,
        )
        try {
            frames.start()
            mic = frames
            failures = 0
        } catch (e: Exception) {
            frames.close()
            failed("the microphone couldn't open (${e.message})")
        }
    }

    /** Tries again later, each time further apart, so a phone that says no isn't asked all day. */
    private fun failed(why: String) {
        failures++
        trouble = why
        notBefore = SystemClock.elapsedRealtime() + minOf(RETRY_MS shl minOf(failures, 6), LONGEST_RETRY_MS)
        if (failures <= LOGGED_FAILURES) SessionBus.add("Wake by name: $why")
    }

    /** When listening began and why it ended, the last few times. Only for the log. */
    private val times = ArrayDeque<String>()
    private var restingFor: String? = ""
    private var voices = 0
    private var nearest = Float.MAX_VALUE
    private var trouble: String? = null

    private fun noted(why: String?) {
        if (why == restingFor) return
        restingFor = why
        val at = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        times.addLast(if (why == null) "$at listening" else "$at resting, $why")
        while (times.size > TIMES_KEPT) times.removeFirst()
    }

    private fun missed(closeness: Float) {
        voices++
        if (closeness < nearest) nearest = closeness
    }

    /** What happened since the last session, in one line. */
    private fun summary(): String {
        val limit = Sureness.of(settings.wakeSureness)
        val heard = when {
            voices == 0 -> "heard no voice"
            else -> "heard $voices voice${if (voices == 1) "" else "s"}, the closest to the name was ${"%.2f".format(Locale.US, nearest)} and it takes under ${"%.2f".format(Locale.US, limit.first)}"
        }
        val line = times.joinToString("; ") + ". While listening it $heard" + (trouble?.let { ". Last problem: $it" } ?: "")
        voices = 0
        nearest = Float.MAX_VALUE
        trouble = null
        return line
    }

    private fun wake(event: NameSpotter.Event.Called) {
        if (called || inSession() || turningOff()) return
        val name = NameStore.of(context).taught?.name ?: return
        val clear = NameInSpeech.together(event.closeness.first, event.closeness.second) < NameInSpeech.CLEAR
        val now = Call(clear, overSound = audio.isMusicActive)
        call = now
        SessionBus.add("Heard \u201C$name\u201D (${"%.2f".format(event.closeness.first)}, second sample ${"%.2f".format(event.closeness.second)})" + when {
            now.overSound -> " while the phone played sound, so checking the words first"
            !clear -> ", not close enough to be sure, so checking the words first"
            else -> ""
        })
        if (!onCalled(name, now)) {
            call = null
            return
        }
        // The sentence always ends by itself; this is only for a microphone that goes silent.
        val mine = turn
        main.postDelayed({ if (called && mine == turn) finished(null) }, LONGEST_MS)
    }

    private fun finished(what: NameSpotter.Event.Finished?) {
        val now = call ?: return
        call = null
        close()
        onFinished(now, what)
        sync()
    }

    private fun close() {
        turn++
        mic?.close()
        mic = null
    }

    companion object {
        private const val TIMES_KEPT = 5

        /** Whether the name could have started a session, and what became of it, for the session log. */
        fun report(context: Context, watch: WakeWatch?): String {
            val settings = AppSettings(context)
            if (!settings.wakeByName) return "Wake by name is off"
            fun yes(fact: Boolean) = if (fact) "yes" else "no"
            return "Wake by name is on. Name taught: ${yes(NameStore.of(context).taught != null)}, " +
                "download ready: ${yes(WakeModels.ready(context))}, " +
                "microphone allowed: ${yes(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)}. " +
                (watch?.summary() ?: "It wasn't started")
        }

        /** A second phone feature that listens for "Hey Google" and the like. It shares the microphone. */
        private const val HOTWORD = 1999
        private const val LOOK_EVERY_MS = 2_000L
        private const val RETRY_MS = 2_000L
        private const val LONGEST_RETRY_MS = 5 * 60_000L
        private const val LOGGED_FAILURES = 3
        /** Ten seconds of zeros. */
        private const val SILENT_FRAMES = 500
        private const val LONGEST_MS = 14_000L

        /** Jarvis's page for teaching the name is open and uses the microphone itself. */
        @Volatile var beingTaught = false
    }
}
