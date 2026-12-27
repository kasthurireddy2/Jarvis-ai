package com.kasthuri.jarvis.service

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import com.kasthuri.jarvis.model.BrainSwitch
import com.kasthuri.jarvis.R
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.Hearing
import com.kasthuri.jarvis.data.AppSettings
import com.kasthuri.jarvis.data.MemoryStore
import com.kasthuri.jarvis.model.ApiKeys
import com.kasthuri.jarvis.data.SecretStore
import com.kasthuri.jarvis.model.BackedUpPlanner
import com.kasthuri.jarvis.model.OpenRouterPlanner
import com.kasthuri.jarvis.phone.AccessibilityPhone
import com.kasthuri.jarvis.phone.PaymentApps
import com.kasthuri.jarvis.phone.PaymentPolicy
import android.view.accessibility.AccessibilityWindowInfo
import com.kasthuri.jarvis.speech.Listening
import com.kasthuri.jarvis.speech.SpeechListener
import com.kasthuri.jarvis.stt.ModelListener
import com.kasthuri.jarvis.stt.SttEngine
import com.kasthuri.jarvis.stt.SpeechModels
import com.kasthuri.jarvis.ui.MainActivity
import com.kasthuri.jarvis.ui.StatusOverlay
import com.kasthuri.jarvis.ui.TypeBar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The accessibility service: it reads and drives the screen, draws the status pill, and while
 * a session runs, listens and hands what it hears to the agent loop.
 */
class JarvisService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JarvisService? = null
            private set
        /** Counts the times Android connected this service, so a late check knows if it was switched on again. */
        @Volatile
        private var connections = 0
        /** After asking Android to turn the switch off, it's checked this often, this many times, that it is off. */
        private const val CONFIRM_EVERY_MS = 400L
        private const val CONFIRM_TIMES = 5

        /**
         * Jarvis is about to die from an error, on any thread. A dead or stuck service can't react to a
         * payment app while its switch stays on, so the switch goes off first.
         */
        internal fun broken() {
            val service = instance ?: return
            instance = null
            runCatching { service.disableSelf() }
            runCatching { service.notifyAccessOff(service.noteBroken()) }
        }

        private const val CHANNEL = "session"
        private const val RESULTS = "results"
        private const val NOTIFICATION_ID = 1
        private const val RESULT_ID = 2
        private const val ACCESS_CHANNEL = "access"
        private const val ACCESS_ID = 3
        /** A new screen is checked for payment labels this long after it appears, once it has settled. */
        private const val SCAN_AFTER_CHANGE_MS = 250L
        /** Screens that only update (a timer, a video) are checked at most this often. */
        private const val SCAN_EVERY_MS = 1_000L
        /** Nodes read per screen check, so a huge list stays cheap. */
        private const val SCAN_NODES = 600
        /** A typed command waits this long, so the type bar is gone before the screen is read. */
        private const val TYPE_SETTLE_MS = 250L
        private const val ACTION_STOP = "com.kasthuri.jarvis.STOP_SESSION"
        /** The notification's No or Cancel, shown only while TalkBack is on. It can only say no. */
        private const val ACTION_CANCEL = "com.kasthuri.jarvis.CANCEL_STEP"
        private const val ACTION_MUTE = "com.kasthuri.jarvis.TOGGLE_MUTE"
        /** "Turn off" on the notice that the phone listens for the agent's name. */
        private const val ACTION_WAKE_OFF = "com.kasthuri.jarvis.WAKE_OFF"
        private const val WAKE_CHANNEL = "wake"
        private const val WAKE_ID = 4
        /** A session the user started by calling the name ends after this much quiet, and the phone listens for the name again. */
        private const val WOKEN_STOP_MS = 25_000L
        /** A step is read out once the status has held this long, so quick changes aren't all read. */
        private const val READ_SETTLE_MS = 400L
        /** If Jarvis doesn't start saying the question by then, TalkBack's focus goes to No anyway. */
        private const val FOCUS_FALLBACK_MS = 1_500L
        /** Jarvis said this recently enough that TalkBack needn't say the same thing. */
        private const val JUST_SAID_MS = 4_000L
        private const val IDLE_STOP_MS = 5 * 60_000L
        /** The banner warns this long before the idle stop. */
        private const val IDLE_WARN_MS = 30_000L
    }

    private var scope: CoroutineScope? = null
    private var pilot: Pilot? = null
    private lateinit var payments: PaymentPolicy
    @Volatile
    private var disabling = false
    private var phone: AccessibilityPhone? = null
    private var speech: Listening? = null
    private var speaker: Speaker? = null
    private var knownApps: List<AppMatch.App> = emptyList()
    private var overlay: StatusOverlay? = null
    /** The Ultron orb on the screen, or null when it's turned off in Settings. */
    private var toy: com.kasthuri.jarvis.orb.OrbWindow? = null
    private var typeBar: TypeBar? = null
    private var activity: SessionActivity? = null
    /** The mute button: while on, nothing said is heard. Off at the start of every session. */
    private var muted = false
    /** Listens for the agent's name. Does nothing while the setting is off. */
    private var wake: WakeWatch? = null
    /** The name was just called and its sentence isn't over: this session's listener waits for it. */
    private var awaitingCall = false
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    /** Payment-screen checks run here, never on the main thread, so they can't hold up the session. */
    private val scannerThread = android.os.HandlerThread("pay-check").also { it.start() }
    private val scanner = android.os.Handler(scannerThread.looper)
    private var scanPending = false
    private var scanAll = false
    private val scanWindows = HashSet<Int>()
    private var lastScanAt = 0L
    private val scanStats = ScanStats()
    /** Asks the windows on screen which app they are. The switch goes off right there, on its own thread. */
    private val watch = PaymentWatch(
        windows = {
            windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .map { PaymentWatch.Window(it.title) { it.root?.packageName?.toString() } }
        },
        front = { rootInActiveWindow?.packageName?.toString() },
        policy = { payments },
        onFound = { pkg ->
            if (!disabling) {
                runCatching { disableSelf() }
                handler.postAtFrontOfQueue { turnOffAccess(trigger = pkg) }
            }
        },
    )
    /** Apps whose name was already checked for money words while Jarvis ran. */
    private val namesChecked = HashSet<String>()

    // ---- TalkBack: all of this stays idle while TalkBack is off ----
    private var reader: com.kasthuri.jarvis.ui.ScreenReader? = null
    @Volatile
    private var readerOn = false
    private var stepReader = StepReader()
    /** What Jarvis is saying now, and what it said last and when, so TalkBack doesn't talk over it. */
    private var speakingNow: String? = null
    private var lastSaid: String? = null
    private var lastSaidAt = 0L
    private var lastNotice: SessionNotice? = null
    private var focusNoPending = false
    private val readStep = Runnable {
        if (readerOn) stepReader.onStatus(SessionBus.status.value, speakingNow, justSaid())?.let(::readOut)
    }
    private val focusFallback = Runnable { if (focusNoPending && speakingNow == null) focusNo() }

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_CANCEL -> pilot?.cancelCountdown()
                ACTION_MUTE -> setMuted(!muted)
                ACTION_WAKE_OFF -> {
                    AppSettings(this@JarvisService).wakeByName = false
                    SessionBus.add("Wake by name turned off")
                    wake?.sync()
                }
                else -> stopSession()
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (com.kasthuri.jarvis.BuildConfig.DEBUG) SessionBus.echo = { android.util.Log.i("Jarvis", it) }
        disabling = false
        SessionBus.hide = { com.kasthuri.jarvis.data.ProfileStore.of(this).veil.hideOwn(it) }
        payments = PaymentApps.policy(this)
        val broke = runCatching { AccessRecord.brokeJustNow(this) }.getOrDefault(false)
        runCatching { AccessRecord.connected(this) }
        connections++
        instance = this
        CrashGuard.install()
        SessionBus.serviceConnected.value = true
        val actions = IntentFilter(ACTION_STOP).apply {
            addAction(ACTION_CANCEL)
            addAction(ACTION_MUTE)
            addAction(ACTION_WAKE_OFF)
        }
        registerReceiver(stopReceiver, actions, Context.RECEIVER_NOT_EXPORTED)
        if (broke) return turnOffAccess(broken = true)
        watch.look { handler.post { wakeChanged() } }
    }

    /** Wake by name was turned on or off, or a name was taught. */
    fun wakeChanged(newName: Boolean = false) {
        if (disabling) return
        if (wake == null) {
            if (!AppSettings(this).wakeByName) return
            wake = WakeWatch(
                this,
                inSession = { pilot != null },
                turningOff = { disabling },
                notice = ::wakeNotice,
                onCalled = ::calledByName,
                onFinished = ::finishedCalling,
            )
        }
        if (newName) wake?.relearn() else wake?.sync()
    }

    /** The user called the agent by its name. The bar shows at once, unless it may have been a video or other talk. */
    private fun calledByName(name: String, call: WakeWatch.Call): Boolean {
        val problem = begin(woken = true, hidden = !call.plain)
        if (problem != null) {
            SessionBus.add("Heard \u201C$name\u201D, but couldn't start: $problem")
            if (call.plain) android.widget.Toast.makeText(this, problem, android.widget.Toast.LENGTH_LONG).show()
        }
        return problem == null
    }

    /**
     * The sentence with the name in it is over. The phone writes it down, and only when that was a call do
     * the words after the name become this session's first command; with none, Jarvis answers.
     */
    private fun finishedCalling(call: WakeWatch.Call, what: com.kasthuri.jarvis.wake.NameSpotter.Event.Finished?) {
        if (!awaitingCall) return
        awaitingCall = false
        val listener = speech ?: return
        val agent = pilot ?: return
        activity?.speech(SystemClock.elapsedRealtime())
        val command = what?.command
        if (muted || what == null || (command == null && call.plain)) {
            if (!call.plain) return notCalled("the recording was lost")
            agent.calledByName()
            (listener as? ModelListener)?.muted = muted
            answerCall()
            listener.start()
            return
        }
        // Talk that went on without a stop needs the name among its words, however close the sound was.
        val sure = call.plain && !what.endless
        fun done(called: Boolean): Boolean {
            if (pilot !== agent) return false
            if (!called) {
                notCalled("the name isn't in the words")
                return false
            }
            agent.calledByName()
            appear()
            if (command == null) answerCall()
            return true
        }
        if (listener is ModelListener) {
            listener.muted = muted
            listener.start()
            listener.takeCall(what.whole, command, sure) { done(it) }
            return
        }
        // Without the on-device models, the phone's own recognizer writes the recording down.
        val language = com.kasthuri.jarvis.agent.SpeechLanguage.listenAs(AppSettings(this).language)
        com.kasthuri.jarvis.stt.PhoneOnAudio(this).run(what.whole, language, realTime = false, timeoutMs = 6_000) { heard ->
            if (pilot !== agent) return@run
            if (heard.text.isBlank()) SessionBus.add("The phone's recognizer didn't get the call" + (heard.problem?.let { " ($it)" } ?: ""))
            if (!done(agent.callsMe(listOf(heard.text)) || sure)) return@run
            if (command != null && heard.text.isNotBlank()) {
                activity?.speech(SystemClock.elapsedRealtime())
                SessionBus.heard.value = heard.text
                overlay?.updateHeard(heard.text)
                agent.onHeard(heard.text, final = true)
            } else if (command != null) {
                answerCall()
            }
            speech?.takeIf { it === listener }?.start()
        }
    }

    /** It wasn't a call after all: a video, a TV, someone else. The session ends without a word, and nothing was sent. */
    private fun notCalled(why: String) {
        SessionBus.add("That wasn't a call: $why. Nothing was sent")
        if (!byHand) return stopSession()
        (speech as? ModelListener)?.muted = muted
        speech?.start()
    }

    private fun answerCall() {
        speaker?.say(com.kasthuri.jarvis.agent.EnglishLines.called(com.kasthuri.jarvis.data.ProfileStore.of(this).profile.callName))
    }

    /** Listens for the name in sentences that were already recorded. */
    private val nameEar by lazy {
        com.kasthuri.jarvis.wake.NameEar(
            open = { com.kasthuri.jarvis.wake.WakeModels.printer(this) },
            taught = { com.kasthuri.jarvis.data.NameStore.of(this).taught },
            note = { problem -> handler.post { SessionBus.add(problem) } },
        )
    }

    /** The name the user gave the agent, while Wake by name is on. */
    private fun agentName(): String? =
        if (AppSettings(this).wakeByName) com.kasthuri.jarvis.data.NameStore.of(this).taught?.name else null

    /** The notice while the phone listens for [name], with a way to turn it off. Null takes it away. */
    private fun wakeNotice(name: String?) {
        val manager = getSystemService(NotificationManager::class.java)
        if (name == null) {
            if (pilot == null) runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            manager.cancel(WAKE_ID)
            return
        }
        manager.createNotificationChannel(
            NotificationChannel(WAKE_CHANNEL, getString(R.string.wake_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 6, Intent(this, com.kasthuri.jarvis.ui.WakeActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val off = PendingIntent.getBroadcast(
            this, 7, Intent(ACTION_WAKE_OFF).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, WAKE_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle("Say \u201C$name\u201D to start")
            .setContentText("Listens for the name on this phone, while the screen is on")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Turn off", off).build())
            .build()
        try {
            startForeground(WAKE_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            // The user must still see it and be able to turn it off.
            runCatching { manager.notify(WAKE_ID, notification) }
            SessionBus.add("Wake by name: plain notice (${e.message})")
        }
    }

    /** The protected app on screen, or null. Waits for each app to answer, so only for a session's start. */
    private fun protectedPackage(): String? = watch.named() ?: watch.asked()

    /** Saves what the app in front shows to accessibility, [delayMs] from now, as a file in Downloads. */
    fun saveScreenDump(delayMs: Long, done: (String) -> Unit) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        main.postDelayed({
            val message = try {
                val saved = ScreenDump.save(this) { payments.protects(it) }
                "Saved \u201C${saved.name}\u201D in Downloads (${saved.views} views)" +
                    if (saved.skipped.isNotEmpty()) ". A payment app on screen was left out" else ""
            } catch (e: Exception) {
                "Couldn't save the screen (${e.message})"
            }
            SessionBus.add(message)
            done(message)
        }, delayMs)
    }

    fun reloadPaymentApps() {
        if (disabling) return
        stopSession()
        payments = PaymentApps.policy(this)
        protectedPackage()?.let { turnOffAccess(trigger = it) }
    }

    /**
     * Turns Jarvis's own Accessibility access off. [trigger] is the protected app that caused it,
     * when known; [byUser] is the "Turn off before paying" button; [broken] is Jarvis itself having
     * just died from an error. Android is asked first, before anything else that takes time or could
     * fail, because some payment apps look at the switch as soon as they open.
     */
    fun turnOffAccess(
        trigger: String? = null,
        byUser: Boolean = false,
        screen: com.kasthuri.jarvis.phone.PayScreen.Hit? = null,
        broken: Boolean = false,
    ) {
        if (disabling) return
        disabling = true
        runCatching { disableSelf() }
        confirmOff(connections, CONFIRM_TIMES)
        handler.removeCallbacksAndMessages(null)
        scanner.removeCallbacksAndMessages(null)
        scanPending = false
        phone?.invalidate()
        val note = runCatching { if (broken) noteBroken() else noteSelfOff(trigger, byUser, screen) }.getOrNull()
        try {
            stopSession()
        } finally {
            instance = null
            SessionBus.serviceConnected.value = false
            SessionBus.add("Jarvis accessibility switch-off requested" + (note?.let { ": $it" } ?: ""))
            if (note != null && !byUser) runCatching { notifyAccessOff(note) }
        }
    }

    /**
     * Makes sure the switch really went off, and asks again while it didn't. When Android never does it,
     * the user is told to do it by hand, and the next sign of a payment app tries once more.
     * On a handler of its own: the service's own one is emptied when it ends.
     */
    private fun confirmOff(connection: Int, left: Int) {
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (connections != connection || !AccessRecord.switchOn(this)) return@postDelayed
            if (left > 0) {
                runCatching { disableSelf() }
                confirmOff(connection, left - 1)
            } else {
                SessionBus.add("Android didn't turn Jarvis's accessibility off")
                runCatching { notifyStillOn() }
                disabling = false
            }
        }, CONFIRM_EVERY_MS)
    }

    /** Saves that Jarvis turned itself off because of its own error. */
    private fun noteBroken(): String {
        AccessRecord.selfOff(this, OffReason.SelfOffWhy.ERROR, "")
        return OffReason.BROKEN_NOTICE
    }

    /** Saves why Jarvis is turning itself off. Returns the sentence for the notice. */
    private fun noteSelfOff(trigger: String?, byUser: Boolean, screen: com.kasthuri.jarvis.phone.PayScreen.Hit?): String {
        if (byUser) {
            AccessRecord.selfOff(this, OffReason.SelfOffWhy.BEFORE_PAYING, "")
            return "turned off before paying"
        }
        if (screen != null) {
            val app = trigger?.let { appLabel(it) } ?: "an app"
            AccessRecord.selfOff(this, OffReason.SelfOffWhy.PAYMENT_SCREEN, app, screen.evidence)
            return "a ${screen.kind} opened in $app (\u201C${screen.evidence}\u201D)"
        }
        val pkg = trigger
        val app = pkg?.let { appLabel(it) } ?: "a payment app"
        val excluded = pkg != null && pkg in PaymentApps.extra(this)
        val why = if (excluded) OffReason.SelfOffWhy.EXCLUDED_APP else OffReason.SelfOffWhy.PAYMENT_APP
        AccessRecord.selfOff(this, why, app)
        return if (excluded) "$app opened (an excluded app)" else "$app opened (it handles payments or money)"
    }

    private fun appLabel(pkg: String): String? = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString().takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        null
    }

    /** A quiet notice, so a switch that's off doesn't look like a bug. Tapping it opens Accessibility. */
    private fun notifyAccessOff(why: String) = accessNotice(
        "Jarvis access is off",
        if (why == OffReason.BROKEN_NOTICE) why
        else "Jarvis turned its access off because $why. Turn it back on after you close that app.",
    )

    /** Android refused the switch-off: only the user can do it now. */
    private fun notifyStillOn() = accessNotice(
        "Turn Jarvis off before you pay",
        "Jarvis asked Android to turn its access off, but it's still on. Tap here and switch it off yourself.",
    )

    private fun accessNotice(title: String, text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(ACCESS_CHANNEL, getString(R.string.access_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 3,
            Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, ACCESS_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(ACCESS_ID, notification)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (disabling || !::payments.isInitialized || event == null) return
        val changed = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        val pkg = event.packageName?.toString()
        if (payments.protects(pkg)) return turnOffAccess(trigger = pkg)
        // A window's title needs no answer from the app. Asking the app itself does, and one that is still
        // starting can take seconds, so that happens on a thread of its own and never holds up the next event.
        if (changed) {
            watch.named()?.let { return turnOffAccess(trigger = it) }
            watch.look()
        }
        // Payment screens inside apps that aren't payment apps (WhatsApp Pay, Amazon Pay inside
        // Amazon, a UPI PIN pad in any app), and money apps the lists above don't know yet.
        if (pkg != null && pkg != packageName && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val hit = com.kasthuri.jarvis.phone.PayScreen.byClass(event.className?.toString())
            if (hit != null) {
                turnOffAccess(trigger = pkg, screen = hit)
                return
            }
            if (namesChecked.add(pkg) && PaymentApps.namedForMoney(this, pkg)) {
                payments = payments.with(pkg)
                turnOffAccess(trigger = pkg)
                return
            }
        }
        scheduleScan(urgent = changed, windowId = if (changed) -1 else event.windowId)
        phone?.noteEvent()
    }

    /**
     * Checks the apps on screen for payment, wallet and UPI PIN labels a moment after the screen
     * changes. Runs on the phone only; nothing is kept or sent. The check walks every view of the
     * app in front, so it runs on its own thread: on the main thread it held up the voice session,
     * the screen reading and app launches while it ran (build 74 was slow because of this).
     * [windowId] is the window that changed; -1 means windows came or went, so all are checked.
     */
    private fun scheduleScan(urgent: Boolean, windowId: Int) {
        if (disabling) return
        // A screen change asks for every window; content changes only for the window that changed.
        if (urgent || windowId < 0) scanAll = true else scanWindows.add(windowId)
        if (scanPending) return
        val now = SystemClock.elapsedRealtime()
        val wait = if (urgent) SCAN_AFTER_CHANGE_MS else maxOf(SCAN_AFTER_CHANGE_MS, lastScanAt + SCAN_EVERY_MS - now)
        scanPending = true
        val height = getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds.height()
            .coerceAtLeast(1).toFloat()
        handler.postDelayed({
            scanPending = false
            if (disabling) return@postDelayed
            val all = scanAll
            val only = if (all) emptySet() else scanWindows.toSet()
            scanAll = false
            scanWindows.clear()
            val policy = payments
            scanner.post {
                val started = SystemClock.elapsedRealtime()
                val found = runCatching { scanForPayScreen(policy, height, all, only) }.getOrNull()
                val took = SystemClock.elapsedRealtime() - started
                handler.post {
                    lastScanAt = SystemClock.elapsedRealtime()
                    scanStats.add(took, found?.nodes ?: 0)
                    val turnOff = found?.turnOff
                    if (turnOff != null && !disabling) turnOffAccess(trigger = turnOff.first, screen = turnOff.second)
                }
            }
        }, wait)
    }

    /** What one check found: the app and screen to turn off for (none when null), and views read. */
    private class ScanResult(val turnOff: Pair<String, com.kasthuri.jarvis.phone.PayScreen.Hit?>?, val nodes: Int)

    /** Runs on the [scanner] thread. Reads views only; turning off happens back on the main thread. */
    private fun scanForPayScreen(policy: PaymentPolicy, height: Float, all: Boolean, only: Set<Int>): ScanResult {
        var nodes = 0
        for (window in windows) {
            if (disabling) break
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            if (!all && window.id !in only) continue
            val root = window.root ?: continue
            val pkg = root.packageName?.toString() ?: continue
            if (pkg == packageName) continue
            if (policy.protects(pkg)) return ScanResult(pkg to null, nodes)
            val items = ArrayList<com.kasthuri.jarvis.phone.PayScreen.Item>()
            val panes = ArrayList<String>()
            nodes += collectItems(root, height, items, panes)
            val hit = com.kasthuri.jarvis.phone.PayScreen.byScreen(window.title?.toString(), panes, items)
            if (hit != null) return ScanResult(pkg to hit, nodes)
        }
        return ScanResult(null, nodes)
    }

    /**
     * The texts the user can see in one app window, with where they sit and whether they're
     * buttons. Returns how many views were read.
     */
    private fun collectItems(
        root: android.view.accessibility.AccessibilityNodeInfo,
        height: Float,
        items: MutableList<com.kasthuri.jarvis.phone.PayScreen.Item>,
        panes: MutableList<String>,
    ): Int {
        val rect = android.graphics.Rect()
        // Each node with whether it or the row holding it can be tapped.
        val queue = ArrayDeque<Pair<android.view.accessibility.AccessibilityNodeInfo, Boolean>>()
        queue.add(root to false)
        var seen = 0
        while (queue.isNotEmpty() && seen < SCAN_NODES) {
            val (node, inTappable) = queue.removeFirst()
            seen++
            node.paneTitle?.toString()?.let(panes::add)
            val tappable = inTappable || node.isClickable || node.isLongClickable
            if (node.isVisibleToUser) {
                node.getBoundsInScreen(rect)
                val top = rect.top / height
                for (text in listOfNotNull(node.text?.toString(), node.contentDescription?.toString())) {
                    if (text.isNotBlank()) items.add(com.kasthuri.jarvis.phone.PayScreen.Item(text, top, tappable, node.isEditable))
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it to tappable) }
        }
        return seen
    }

    override fun onInterrupt() = Unit

    /** Android let go of the service while the app kept running, e.g. the switch was turned off in Settings. */
    override fun onUnbind(intent: Intent?): Boolean {
        if (!disabling) runCatching { AccessRecord.unbound(this) }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        scanner.removeCallbacksAndMessages(null)
        scannerThread.quitSafely()
        watch.stop()
        wake?.stop()
        wake = null
        stopSession()
        try {
            unregisterReceiver(stopReceiver)
        } catch (e: IllegalArgumentException) {
            // It was never registered.
        }
        instance = null
        SessionBus.serviceConnected.value = false
        super.onDestroy()
    }

    private fun showOrb() {
        try {
            toy = com.kasthuri.jarvis.orb.OrbWindow(this) { why ->
                SessionBus.add("Ultron orb: this phone couldn't draw it ($why)")
                hideOrb()
            }.also { it.show() }
        } catch (e: RuntimeException) {
            // The orb is only for fun: the session goes on without it.
            SessionBus.add("Ultron orb: couldn't show it (${e.message})")
            hideOrb()
        }
    }

    /** The orb leaves with the session, and at once when it's turned off in Settings. */
    fun hideOrb() {
        runCatching { toy?.hide() }
        toy = null
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        toy?.refit()
    }

    /** Starts listening and acting. Returns a problem to show the user, or null when it started. */
    fun startSession(): String? {
        if (pilot != null) {
            // It may be deciding just now, unseen, whether it was called. The user's own tap settles that.
            byHand = true
            appear()
            return null
        }
        val problem = begin(woken = false)
        // The session has the microphone now; if it didn't start, the phone goes on listening for the name.
        wake?.sync()
        return problem
    }

    /** Puts the session on the screen. Safe to call twice. */
    private fun appear() {
        val bar = overlay ?: return
        if (shown) return
        shown = true
        // Before the bar, so the bar and its question card always lie over it.
        if (AppSettings(this).toy) showOrb()
        bar.show()
        bar.update(SessionBus.status.value)
    }

    private var shown = false
    private var byHand = false

    /**
     * [woken]: the user called the agent by its name, and may still be saying what they want.
     * [hidden]: it isn't sure yet that they did, so nothing shows until [appear].
     */
    private fun begin(woken: Boolean, hidden: Boolean = false): String? {
        if (pilot != null) return null
        if (disabling) return "Turn on accessibility after leaving the excluded app"
        val listStarted = SystemClock.elapsedRealtime()
        payments = PaymentApps.policy(this)
        val listMs = SystemClock.elapsedRealtime() - listStarted
        protectedPackage()?.let {
            turnOffAccess(trigger = it)
            return "Close excluded apps before starting Jarvis"
        }
        val hands = AccessibilityPhone(this, payments, ::stopSession) { pkg -> turnOffAccess(trigger = pkg) }
        val secrets = SecretStore(this)
        val settings = AppSettings(this)
        // A Google AI Studio key pasted where the OpenRouter key goes: use it as the free brain's key.
        if (ApiKeys.kind(secrets.openRouterKey) == ApiKeys.Kind.GOOGLE) {
            if (secrets.geminiKey.isBlank()) secrets.geminiKey = secrets.openRouterKey
            secrets.openRouterKey = ""
            settings.freeBrain = true
            SessionBus.add("The OpenRouter key was a Google AI Studio key, so it's now the free brain's key")
        }
        val keys = com.kasthuri.jarvis.model.Brains.Keys(
            openRouter = secrets.openRouterKey, deepSeek = secrets.deepseekKey, google = secrets.geminiKey,
        )
        val mode = settings.brainMode(secrets)
        val brains = com.kasthuri.jarvis.model.Brains.choose(
            mode, settings.paidSource, keys, settings.primaryModel, settings.fallbackModel, settings.freeBrainModel,
        ) ?: return "Add an AI key in Settings first: a free Google key, or a paid OpenRouter or DeepSeek key"
        fun keyFor(p: com.kasthuri.jarvis.model.Provider) = when (p) {
            com.kasthuri.jarvis.model.Provider.GEMINI -> keys.google
            com.kasthuri.jarvis.model.Provider.DEEPSEEK -> keys.deepSeek
            com.kasthuri.jarvis.model.Provider.OPENROUTER -> keys.openRouter
        }
        fun brain(b: com.kasthuri.jarvis.model.Brains.Brain) = OpenRouterPlanner(b.model, keyFor(b.provider), b.provider)
        val main = brain(brains.main)
        val backup = brains.backup?.let(::brain)
        val wantedFree = mode == com.kasthuri.jarvis.model.Brains.Mode.FREE
        if (wantedFree && brains.main.provider != com.kasthuri.jarvis.model.Provider.GEMINI) {
            SessionBus.add("The free brain needs a Google key, so your paid key thinks this time")
        }
        SessionBus.add("Brain: ${brains.main.model} (${brains.main.provider.label})" +
            (brains.backup?.let { ", backup ${it.model} (${it.provider.label})" } ?: ", no backup"))

        startForegroundNotice()
        getSystemService(NotificationManager::class.java).cancel(WAKE_ID)

        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = sessionScope
        val bar = TypeBar(this) { text -> submitTyped(text) }
        typeBar = bar
        muted = false
        awaitingCall = woken
        val barStyle = com.kasthuri.jarvis.ui.BarStyle.of(settings.barStyle)
        val statusOverlay = StatusOverlay(
            this,
            onStop = {
                speech?.dropWaiting()
                pilot?.stop()
            },
            onCancel = { pilot?.cancelCountdown() },
            onApprove = { pilot?.approve() },
            onResume = { pilot?.resume() },
            onOpenSettings = {
                startActivity(Intent(this, com.kasthuri.jarvis.ui.SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            onKeyboard = { bar.toggle() },
            onMute = { setMuted(!muted) },
            style = barStyle,
        )
        overlay = statusOverlay
        if (!hidden) appear()
        hands.aside = { away ->
            statusOverlay.stepAside(away)
            bar.stepAside(away)
            toy?.stepAside(away)
        }
        hands.caught = { x, y -> toy?.caught(x, y) ?: false }
        hands.unseen = { on, gone -> toy?.unseen(on, gone) ?: false }

        val voice = Speaker(
            this, settings.language,
            onSpeaking = { text ->
                speech?.speaking = text
                spoke(text)
            },
            onVoices = { telugu ->
                pilot?.speaksTelugu = telugu
                SessionBus.add(if (telugu) "Telugu voice ready" else "This phone has no Telugu voice, so replies are in English")
            },
            onEnded = { speech?.voiceEnded() },
        )
        speaker = voice

        phone = hands
        // Racing a slow step against the backup doubles the cost on paid models, so it's only for a
        // free main model.
        val planner = BackedUpPlanner(
            main, backup, note = { SessionBus.add(it) }, race = brains.race, sharesCredit = brains.sharesCredit,
            onSwitch = { error ->
                val why = error.message.orEmpty()
                switchedBrain({ BrainSwitch.message(brains, why, it) }, { BrainSwitch.notice(brains, why, it) })
            },
            onBack = { switchedBrain({ BrainSwitch.backMessage(brains, it) }, { BrainSwitch.backNotice(brains, it) }) },
        )
        val profiles = com.kasthuri.jarvis.data.ProfileStore.of(this)
        val agent = Pilot(
            phone = hands,
            // The profile stays on the phone: the AI gets labels like [phone number] in its place.
            planner = com.kasthuri.jarvis.profile.VeiledPlanner(planner, { profiles.veil }, com.kasthuri.jarvis.profile.Cover::paint),
            veil = { profiles.veil },
            agentName = ::agentName,
            userName = { profiles.profile.callName },
            playing = { getSystemService(AudioManager::class.java)?.isMusicActive == true },
            appNames = { knownApps.map { it.label } },
            scope = sessionScope,
            onStatus = { status ->
                SessionBus.status.value = status
                statusOverlay.update(status)
                toy?.status(status)
                if (readerOn) forScreenReader(status)
            },
            log = { SessionBus.add(it) },
            selfPkg = packageName,
            onStep = { what, detail -> SessionBus.step(what, detail) },
            speak = { text -> voice.say(text) },
            askFirst = settings.askFirst,
            memory = MemoryStore.of(this),
            onGoalEnd = { title, lines -> notifyResult(title, lines) },
            gate = com.kasthuri.jarvis.agent.EarlyGate(
                // The free brain and Gemini's hearing are both on the user's one Google key.
                sharedKey = brains.main.provider == com.kasthuri.jarvis.model.Provider.GEMINI,
                never = if (brains.main.provider == com.kasthuri.jarvis.model.Provider.OPENROUTER && com.kasthuri.jarvis.ui.Names.costly(brains.main.model)) {
                    "your main model is a costly one, and planning twice would cost twice"
                } else {
                    null
                },
                clock = { SystemClock.elapsedRealtime() },
            ),
        )
        pilot = agent
        stepReader = StepReader()
        reader = com.kasthuri.jarvis.ui.ScreenReader(this) { on -> handler.post { screenReaderChanged(on) } }
        if (reader?.on == true) screenReaderChanged(true)

        val activity = SessionActivity(SystemClock.elapsedRealtime())
        this.activity = activity
        fun heardSpeech() {
            activity.speech(SystemClock.elapsedRealtime())
            statusOverlay.keepScreenOn(true)
        }

        val onPartialWords = { text: String ->
            // Talk that isn't for an agent that waits for its name doesn't show on its bar.
            if (!agent.missesName(listOf(text))) {
                heardSpeech()
                SessionBus.heard.value = text
                statusOverlay.updateHeard(text)
                agent.onHeard(text, final = false)
            }
        }

        fun phoneListener(): SpeechListener = SpeechListener(
            context = this,
            language = settings.language,
            onPartial = { text -> onPartialWords(text) },
            onFinal = { text, others ->
                val forMe = text.isBlank() || agent.heeds(listOf(text) + others)
                if (text.isNotBlank() && forMe) {
                    heardSpeech()
                    SessionBus.heard.value = text
                    statusOverlay.updateHeard(text)
                }
                agent.onHeard(if (forMe) text else "", final = true, alsoHeard = if (forMe) others else emptyList())
            },
            onProblem = { problem ->
                SessionBus.add(problem)
                statusOverlay.update(AgentStatus(com.kasthuri.jarvis.agent.Phase.ERROR, "Speech", problem))
            },
            onNote = { note -> SessionBus.add(note) },
            choose = { guesses -> Hearing.pick(guesses, knownApps) },
            onBargeIn = {
                voice.quiet()
                SessionBus.add("You spoke over me, so I stopped talking")
            },
            onVoice = {
                // While a video or music plays, its own sound would pause the work: wait for words instead.
                val audio = getSystemService(AudioManager::class.java)
                if (audio?.isMusicActive != true) {
                    heardSpeech()
                    agent.onVoice()
                }
            },
            onSpeechEnd = { activity.speechEnded(SystemClock.elapsedRealtime()) },
        )

        // The models know only English and Telugu. For any other language the phone's own recognizer
        // listens, whether they're downloaded or not.
        val modelLanguage = SpeechModels.languageFor(settings.language)
        val useModels = SpeechModels.inUse(this, settings.language)
        SessionBus.add(
            if (useModels) {
                "Listening with the on-device speech models: " +
                    listOfNotNull(SttEngine.englishEntry(this)?.label, SttEngine.teluguEntry(this)?.label).joinToString(" and ")
            } else if (modelLanguage == null) {
                "Listening with the phone's recognizer: the on-device speech models know only English and Telugu, not ${com.kasthuri.jarvis.ui.Names.language(settings.language)}"
            } else {
                "Listening with the phone's recognizer. Download the on-device speech models in Settings to use them instead"
            }
        )
        // With a Google AI Studio key, Gemini hears each command too: the on-device model alone gets
        // accents and words like "biryani" wrong. The recording goes to Google with the key.
        val googleKey = SecretStore(this).geminiKey
        val ear = googleKey.takeIf { it.isNotBlank() }?.let { com.kasthuri.jarvis.stt.core.GeminiEar(it, hide = { words -> profiles.veil.hideOwn(words) }, called = ::agentName) }
        if (useModels) {
            SessionBus.add(
                if (ear != null) "Gemini hears each command too (your Google key; commands are sent to Google)"
                else "Only the on-device model hears you. Add a free Google AI Studio key in Settings so Gemini hears you better"
            )
        }
        val listener: Listening = if (useModels && modelLanguage != null) ModelListener(
            context = this,
            language = modelLanguage,
            ear = ear,
            englishOnly = settings.language == "en-IN",
            onPartial = onPartialWords,
            onFinal = { text, others, secondEar ->
                if (text.isNotBlank()) {
                    heardSpeech()
                    SessionBus.heard.value = text
                    statusOverlay.updateHeard(text)
                }
                agent.onHeard(text, final = true, alsoHeard = others, ear = secondEar)
            },
            onWaiting = { sentence, lines, mayPlan -> agent.onGuess(sentence, lines, mayPlan) },
            onUnheard = { sentence -> agent.onUnheard(sentence) },
            justMyName = agent::justMyName,
            heeds = agent::heeds,
            unaddressed = agent::unaddressed,
            missesName = agent::missesName,
            callsMe = agent::callsMe,
            aboutTheTask = agent::aboutTheTask,
            nameSound = { audio -> nameEar.heard(audio) },
            question = { agent.question },
            onProblem = { problem ->
                SessionBus.add(problem)
                statusOverlay.update(AgentStatus(com.kasthuri.jarvis.agent.Phase.ERROR, "Speech", problem))
            },
            onNote = { note -> SessionBus.add(note) },
            onBargeIn = {
                voice.quiet()
                SessionBus.add("You spoke over me, so I stopped talking")
            },
            onVoice = {
                val audio = getSystemService(AudioManager::class.java)
                if (audio?.isMusicActive != true) {
                    heardSpeech()
                    agent.onVoice()
                }
            },
            onSpeechEnd = { activity.speechEnded(SystemClock.elapsedRealtime()) },
            onGiveUp = { reason ->
                // The models can't be used right now: carry on with the phone's recognizer.
                SessionBus.add("$reason, so I'm listening with the phone's recognizer instead")
                if (scope === sessionScope) {
                    speech?.stop()
                    val phone = phoneListener()
                    speech = phone
                    phone.bias = Hearing.biasing(knownApps)
                    phone.muted = muted
                    phone.start()
                }
            },
        ) else phoneListener()
        speech = listener
        // Called by name: the rest of that sentence is still being recorded, so the microphone changes
        // hands when it ends. The models open meanwhile.
        if (!woken) listener.start() else (listener as? ModelListener)?.warm()
        sessionScope.launch {
            knownApps = hands.installedApps()
            speech?.bias = Hearing.biasing(knownApps)
            (speech as? ModelListener)?.apps = knownApps.map { it.label }
        }

        SessionBus.timeline.value = emptyList()
        sessionScope.launch { planner.warm() }
        if (barStyle == com.kasthuri.jarvis.ui.BarStyle.ISLAND) {
            sessionScope.launch { watchPhoneIsland(statusOverlay) }
            SessionBus.add("Top bar: island around the camera")
        } else if (barStyle == com.kasthuri.jarvis.ui.BarStyle.PILL) {
            SessionBus.add("Top bar: pill")
        }
        sessionScope.launch {
            var warned = false
            while (true) {
                delay(5_000)
                val now = SystemClock.elapsedRealtime()
                if (agent.busy) activity.working(now)
                statusOverlay.keepScreenOn(activity.keepScreenOn(now))
                // A task waiting for the user's part keeps the session, for as long as it waits.
                val quiet = activity.quietTime(now, agent.busy || agent.waitingOnUser)
                if (woken && quiet > WOKEN_STOP_MS && !awaitingCall) {
                    SessionBus.add("No speech for ${WOKEN_STOP_MS / 1000} seconds, so the phone listens for the name again")
                    stopSession()
                    break
                }
                if (quiet > IDLE_STOP_MS) {
                    SessionBus.add("No speech for 5 minutes, so the session stopped")
                    stopSession()
                    break
                }
                if (quiet > IDLE_STOP_MS - IDLE_WARN_MS) {
                    if (!warned) {
                        warned = true
                        statusOverlay.update(
                            AgentStatus(com.kasthuri.jarvis.agent.Phase.LISTENING, "Still listening?", "I'll stop in 30 seconds if I hear nothing")
                        )
                    }
                } else if (warned) {
                    warned = false
                    statusOverlay.update(SessionBus.status.value)
                }
            }
        }

        // The phone itself says the user's name. No AI is involved.
        if (!woken) voice.say(com.kasthuri.jarvis.agent.EnglishLines.greeting(profiles.profile.callName, agentName()))
        SessionBus.running.value = true
        scanStats.summary() // Counts this session's checks only.
        SessionBus.add("Session started, Jarvis ${com.kasthuri.jarvis.BuildConfig.VERSION_NAME}, with ${main.name}" + (backup?.let { ", backup ${it.name}" } ?: ""))
        SessionBus.add(if (woken) "Started by its name" else "Started by hand. ${WakeWatch.report(this, wake)}")
        SessionBus.add("Payment app list ready in $listMs ms")
        SessionBus.add(
            "Keys: OpenRouter ${ApiKeys.describe(keys.openRouter, ApiKeys.Kind.OPENROUTER)}" +
                ", DeepSeek ${ApiKeys.describe(keys.deepSeek, ApiKeys.Kind.DEEPSEEK)}" +
                ", Google AI Studio ${ApiKeys.describe(keys.google, ApiKeys.Kind.GOOGLE)}"
        )
        return null
    }

    /**
     * A command typed in Jarvis's own screen or the type bar. Starts a session first when none
     * is running. Returns a problem to show, or null when the command was taken.
     */
    fun submitTyped(text: String): String? {
        val command = text.trim()
        if (command.isEmpty()) return null
        if (pilot == null) startSession()?.let { return it }
        val agent = pilot ?: return "Jarvis couldn't start"
        activity?.speech(SystemClock.elapsedRealtime())
        overlay?.keepScreenOn(true)
        SessionBus.heard.value = command
        overlay?.updateHeard(command)
        scope?.launch {
            delay(TYPE_SETTLE_MS)
            agent.onTyped(command)
        }
        return null
    }

    /** The mute button, pressed on the bar: stops or starts hearing, and says so on the bar. */
    /**
     * Another brain stepped in because one failed: tell the user once, in plain words and in the
     * language of the task, which brain carries on and why.
     */
    private fun switchedBrain(message: (telugu: Boolean) -> String?, notice: (telugu: Boolean) -> BrainSwitch.Notice?) {
        val telugu = pilot?.lines?.telugu == true
        val text = message(telugu) ?: return
        val notice = notice(telugu)
        SessionBus.add("Brain: $text")
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (notice != null) overlay?.notice(notice.title, notice.detail)
            speaker?.say(text)
        }
    }

    private fun setMuted(on: Boolean) {
        if (pilot == null || muted == on) return
        muted = on
        speech?.muted = on
        pilot?.muted = on
        overlay?.setMuted(on)
        if (!on) activity?.speech(SystemClock.elapsedRealtime())
        if (readerOn) postNotice(SessionBus.status.value)
    }

    /** TalkBack turned on or off during the session. Off puts everything back as it always was. */
    private fun screenReaderChanged(on: Boolean) {
        if (pilot == null || readerOn == on) return
        readerOn = on
        pilot?.screenReader = on
        overlay?.setScreenReader(on)
        if (on) {
            SessionBus.add("TalkBack is on: steps are read out and shown in the notification, and steps that send ask first")
            postNotice(SessionBus.status.value)
        } else {
            SessionBus.add("TalkBack is off")
            handler.removeCallbacks(readStep)
            handler.removeCallbacks(focusFallback)
            focusNoPending = false
            lastNotice = null
            startForegroundNotice()
        }
    }

    /** A new status while TalkBack is on: the notification, the step to read out, and the card's No. */
    private fun forScreenReader(status: AgentStatus) {
        postNotice(status)
        handler.removeCallbacks(readStep)
        handler.postDelayed(readStep, READ_SETTLE_MS)
        if (status.approval != null) {
            if (!focusNoPending) {
                focusNoPending = true
                handler.removeCallbacks(focusFallback)
                handler.postDelayed(focusFallback, FOCUS_FALLBACK_MS)
            }
        } else {
            focusNoPending = false
            handler.removeCallbacks(focusFallback)
        }
    }

    /** Jarvis started or stopped talking. TalkBack waits for it to finish. */
    private fun spoke(text: String?) {
        speakingNow = text
        pilot?.voice(text)
        if (text != null) {
            lastSaid = text
            lastSaidAt = SystemClock.elapsedRealtime()
            return
        }
        if (!readerOn) return
        stepReader.onQuiet(justSaid())?.let(::readOut)
        if (focusNoPending) focusNo()
    }

    private fun justSaid(): String? =
        lastSaid?.takeIf { SystemClock.elapsedRealtime() - lastSaidAt < JUST_SAID_MS }

    /** TalkBack reads [text]; the mic is told, so it doesn't take TalkBack's voice for the user's. */
    private fun readOut(text: String) {
        speech?.readOut(text)
        reader?.announce(text)
        SessionBus.add("TalkBack read: $text")
    }

    private fun focusNo() {
        focusNoPending = false
        handler.removeCallbacks(focusFallback)
        if (overlay?.focusNo() == true) {
            speech?.readOut("${SessionBus.status.value.lines.noLabel}, button. Double-tap to activate.")
            SessionBus.add("TalkBack focus is on No")
        }
    }

    /**
     * Island style: once a second, whether the phone's own island is probably showing a song or a
     * call, so Jarvis's island moves below it instead of covering it.
     */
    private suspend fun watchPhoneIsland(bar: StatusOverlay) {
        val audio = getSystemService(AudioManager::class.java) ?: return
        val island = com.kasthuri.jarvis.ui.PhoneIsland()
        while (true) {
            delay(1000)
            val media = try {
                audio.activePlaybackConfigurations.any {
                    val a = it.audioAttributes
                    (a.usage == android.media.AudioAttributes.USAGE_MEDIA || a.usage == android.media.AudioAttributes.USAGE_GAME) &&
                        a.contentType != android.media.AudioAttributes.CONTENT_TYPE_SPEECH
                }
            } catch (e: Exception) {
                false
            }
            val call = audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION ||
                audio.mode == AudioManager.MODE_RINGTONE
            if (island.check(media, call, weSpeak = speech?.speaking != null)) {
                bar.setPhoneIsland(island.busy)
                SessionBus.add(if (island.busy) "The phone's island is showing something, so Jarvis's island moved below it" else "Jarvis's island is back around the camera")
            }
        }
    }

    /** Tells the user how a goal with several steps ended, even when they're in another app. */
    private fun notifyResult(title: String, lines: List<String>) {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(RESULTS, getString(R.string.results_channel), NotificationManager.IMPORTANCE_DEFAULT)
            )
            val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, RESULTS)
                .setSmallIcon(R.drawable.ic_stat_jarvis)
                .setContentTitle(title)
                .setContentText(lines.firstOrNull().orEmpty())
                .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            manager.notify(RESULT_ID, notification)
        } catch (e: Exception) {
            SessionBus.add("Couldn't show the result notification: ${e.message}")
        }
    }

    fun stopSession() {
        if (disabling) wake?.stop()
        if (pilot == null) return
        awaitingCall = false
        shown = false
        byHand = false
        reader?.release()
        reader = null
        readerOn = false
        handler.removeCallbacks(readStep)
        handler.removeCallbacks(focusFallback)
        focusNoPending = false
        lastNotice = null
        speakingNow = null
        lastSaid = null
        typeBar?.hide()
        typeBar = null
        activity = null
        speech?.stop()
        speech = null
        nameEar.close()
        speaker?.shutdown()
        speaker = null
        pilot?.shutdown()
        pilot = null
        phone?.invalidate()
        phone = null
        scope?.cancel()
        scope = null
        hideOrb()
        overlay?.hide()
        overlay = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        SessionBus.running.value = false
        SessionBus.status.value = AgentStatus.idle
        SessionBus.heard.value = ""
        scanStats.summary()?.let(SessionBus::add)
        SessionBus.add("Session stopped")
        wake?.sync()
    }

    /** The session notification while TalkBack is on: the step now, with Stop and Mute, or No and Stop. */
    private fun postNotice(status: AgentStatus) {
        val notice = SessionNotice.of(status, muted)
        if (notice == lastNotice) return
        // Logged when its buttons change (working, asking, muted), not for every step it shows.
        if (notice.buttons != lastNotice?.buttons) {
            SessionBus.add("Notification: \u201C${notice.title}\u201D with " + notice.buttons.joinToString(" and ") { it.label })
        }
        lastNotice = notice
        try {
            val manager = getSystemService(NotificationManager::class.java)
            val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            fun send(action: String, code: Int) =
                PendingIntent.getBroadcast(this, code, Intent(action).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
            val builder = Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_jarvis)
                .setContentTitle(notice.title)
                .setContentText(notice.text)
                .setStyle(Notification.BigTextStyle().bigText(notice.text))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
            for (button in notice.buttons) {
                val intent = when (button) {
                    SessionNotice.Button.STOP -> send(ACTION_STOP, 1)
                    SessionNotice.Button.MUTE, SessionNotice.Button.UNMUTE -> send(ACTION_MUTE, 4)
                    SessionNotice.Button.NO, SessionNotice.Button.CANCEL -> send(ACTION_CANCEL, 5)
                }
                builder.addAction(Notification.Action.Builder(null, button.label, intent).build())
            }
            manager.notify(NOTIFICATION_ID, builder.build())
        } catch (e: Exception) {
            SessionBus.add("Couldn't update the session notification: ${e.message}")
        }
    }

    private fun startForegroundNotice() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getBroadcast(
            this, 1, Intent(ACTION_STOP).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        try {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            SessionBus.add("Couldn't show the session notification: ${e.message}")
        }
    }
}
