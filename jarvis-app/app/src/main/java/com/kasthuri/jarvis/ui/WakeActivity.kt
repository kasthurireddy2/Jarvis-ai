package com.kasthuri.jarvis.ui

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import com.kasthuri.jarvis.data.AppSettings
import com.kasthuri.jarvis.data.NameStore
import com.kasthuri.jarvis.service.SessionBus
import com.kasthuri.jarvis.service.JarvisService
import com.kasthuri.jarvis.service.WakeWatch
import com.kasthuri.jarvis.stt.MicFrames
import com.kasthuri.jarvis.stt.core.Endpointer
import com.kasthuri.jarvis.wake.NameSpotter
import com.kasthuri.jarvis.wake.Sample
import com.kasthuri.jarvis.wake.SoundPrints
import com.kasthuri.jarvis.wake.Sureness
import com.kasthuri.jarvis.wake.TaughtName
import com.kasthuri.jarvis.wake.Teacher
import com.kasthuri.jarvis.wake.WakeModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import kotlin.math.sqrt

/**
 * Wake by name: type a name, say it three times, and try it. While this page is open it uses the
 * microphone itself, and the service's own listening for the name rests.
 */
class WakeActivity : Activity(), WakePage.Does {
    private lateinit var kit: Kit
    private lateinit var settings: AppSettings
    private lateinit var store: NameStore
    private lateinit var view: WakePage
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Jarvis-teach").apply { isDaemon = true } }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var dialog: Dialog? = null

    /** The name being taught, or null when one is taught and the page shows it. */
    private var typed: String? = null
    private val samples = ArrayList<Sample>()
    private var problem: String? = null
    private var heard = false

    private var mic: MicFrames? = null
    private var hears: Hears? = null
    /** Counts each time the microphone opens or closes, so a late answer is ignored. */
    @Volatile private var turn = 0
    private var shown = false
    private var askedMic = false

    private val learned get() = typed == null && store.taught != null
    private val micAllowed get() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        kit = Kit(this)
        settings = AppSettings(this)
        store = NameStore.of(this)
        settings.wakeSeen = true
        view = WakePage(kit, this)
        typed = savedInstanceState?.getString(TYPED) ?: if (store.taught == null) "" else null
        render()
        scope.launch {
            WakeModels.state.collect {
                if (!learned) view.show(teaching())
                if (it == WakeModels.State.Idle) listen()
            }
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString(TYPED, typed)
    }

    override fun onResume() {
        super.onResume()
        shown = true
        WakeWatch.beingTaught = true
        JarvisService.instance?.wakeChanged()
        if (settings.wakeByName) {
            WakeModels.download(this)
            if (!micAllowed && !askedMic) askMic()
        }
        if (!learned) view.show(teaching())
        listen()
    }

    override fun onPause() {
        shown = false
        quiet()
        WakeWatch.beingTaught = false
        JarvisService.instance?.wakeChanged()
        super.onPause()
    }

    override fun onDestroy() {
        dialog?.dismiss()
        scope.cancel()
        worker.shutdown()
        super.onDestroy()
    }

    private fun askMic() {
        askedMic = true
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun teaching() = WakePage.Teaching(
        name = typed.orEmpty(),
        done = samples.size,
        problem = problem,
        percent = (WakeModels.state.value as? WakeModels.State.Downloading)?.percent,
        failed = !WakeModels.ready(this) && WakeModels.state.value is WakeModels.State.Failed,
        micAllowed = micAllowed,
    )

    private var page: Kit.Page? = null

    private fun render() {
        val next = kit.page("Wake by name") { finish() }
        val taught = store.taught
        if (learned && taught != null) view.ready(next.body, settings.wakeByName, taught, heard, Sureness.of(settings.wakeSureness))
        else view.teaching(next.body, settings.wakeByName, teaching())
        val at = page?.root?.scrollY ?: 0
        page = next
        setContentView(next.root)
        if (at > 0) next.root.post { next.root.scrollTo(0, at) }
    }

    // ---- what the user presses ----

    override fun turn(on: Boolean) {
        settings.wakeByName = on
        heard = false
        SessionBus.add(if (on) "Wake by name turned on" else "Wake by name turned off")
        if (on) {
            WakeModels.download(this)
            if (!micAllowed) askMic()
        }
        JarvisService.instance?.wakeChanged()
        render()
        listen()
    }

    override fun rename() = startTeaching(store.taught?.name.orEmpty())

    override fun teachAgain() = startTeaching(store.taught?.name.orEmpty())

    private fun startTeaching(name: String) {
        quiet()
        typed = name
        samples.clear()
        problem = null
        render()
        listen()
    }

    override fun pick(sureness: Sureness) {
        settings.wakeSureness = sureness.name.lowercase()
        heard = false
        render()
    }

    override fun typed(name: String) {
        if (name == typed) return
        typed = name
        // What was said so far belongs to the name as it was typed then.
        samples.clear()
        problem = null
        view.show(teaching())
        quiet()
        main.removeCallbacks(startListening)
        main.postDelayed(startListening, TYPING_MS)
    }

    override fun retry() {
        if (!micAllowed) {
            // Android stops asking after a few refusals; its own page always works.
            if (askedMic && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            } else askMic()
        } else WakeModels.download(this)
    }

    /** Back from a new name to the one already taught; otherwise leaves. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (typed != null && store.taught != null) {
            quiet()
            typed = null
            render()
            listen()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    // ---- the microphone ----

    private val startListening = Runnable { listen() }

    private fun quiet() {
        turn++
        mic?.close()
        mic = null
        hears?.let { old -> worker.execute { old.close() } }
        hears = null
        view.card?.wave?.level = 0f
    }

    /** Listens when there is something to hear: samples of a typed name, or tries of the taught one. */
    private fun listen() {
        if (!shown || mic != null || !settings.wakeByName || !micAllowed || !WakeModels.ready(this)) return
        if (SessionBus.running.value) return
        val name = typed
        if (name != null && name.length < WakePage.MIN_NAME) return
        val taught = if (name == null) store.taught ?: return else null
        val mine = ++turn
        worker.execute {
            val made = runCatching { if (taught != null) trying(mine, taught) else learning(mine) }
            main.post {
                val opened = made.getOrNull()
                if (mine != turn || mic != null) {
                    opened?.close()
                    return@post
                }
                if (opened == null) {
                    toast("The name listener couldn't open. Try once more")
                    return@post
                }
                val frames = MicFrames(
                    onFrame = { if (mine == turn) opened.feed(it) },
                    onFailure = { main.post { if (mine == turn) quiet() } },
                    background = true,
                )
                try {
                    frames.start()
                    mic = frames
                    hears = opened
                } catch (e: Exception) {
                    frames.close()
                    opened.close()
                    toast("Another app is using the microphone. Close it and try again")
                }
            }
        }
    }

    /** The opened models with what to do with each piece of sound; closed when the microphone is. */
    private class Hears(private val prints: SoundPrints, private val frame: (FloatArray) -> Unit) {
        private var open = true
        @Synchronized fun feed(audio: FloatArray) {
            if (open) frame(audio)
        }
        @Synchronized fun close() {
            if (open) prints.close()
            open = false
        }
    }

    private fun trying(mine: Int, taught: TaughtName): Hears {
        val prints = WakeModels.printer(this)
        val spotter = NameSpotter(WakeModels.finder(this), prints, taught) { Sureness.of(settings.wakeSureness) }
        return Hears(prints) { audio ->
            if (spotter.feed(audio) is NameSpotter.Event.Called) main.post { if (mine == turn) heardIt() }
        }
    }

    private val forgetHeard = Runnable {
        heard = false
        if (learned) render()
    }

    private fun heardIt() {
        heard = true
        render()
        main.removeCallbacks(forgetHeard)
        main.postDelayed(forgetHeard, HEARD_MS)
    }

    private fun learning(mine: Int): Hears {
        val prints = WakeModels.printer(this)
        val teacher = Teacher(prints, WakeModels.everyday(this))
        val finder = WakeModels.finder(this)
        var shownAt = 0
        return Hears(prints) { audio ->
            val event = finder.feed(audio)
            if (++shownAt % FRAMES_PER_LOOK == 0) {
                var sum = 0f
                for (v in audio) sum += v * v
                val loud = if (finder.speaking) sqrt(sqrt(sum / audio.size) * 12f) else 0f
                main.post { if (mine == turn) view.card?.wave?.level = loud }
            }
            if (event is Endpointer.Event.Sentence) {
                val result = teacher.hear(event.audio, samples.toList())
                main.post { if (mine == turn) learned(result) }
            }
        }
    }

    private fun learned(result: Teacher.Result) {
        when (result) {
            is Teacher.Result.Again -> problem = result.why
            is Teacher.Result.Good -> {
                samples.add(result.sample)
                problem = null
            }
        }
        view.show(teaching())
        if (samples.size < TaughtName.SAMPLES) return
        quiet()
        val saved = runCatching { store.save(TaughtName(typed.orEmpty(), samples.toList())) }.isSuccess
        samples.clear()
        if (!saved) {
            problem = "Couldn't save it on your phone. Try once more"
            view.show(teaching())
            listen()
            return
        }
        typed = null
        view.field?.let { getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0) }
        SessionBus.add("Wake by name: a name was taught")
        val service = JarvisService.instance
        service?.wakeChanged(newName = true)
        if (service == null) toast("Turn on Jarvis's access too, so the name works in other apps")
        render()
        listen()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (!learned) view.show(teaching())
        JarvisService.instance?.wakeChanged()
        listen()
    }

    private companion object {
        const val TYPED = "typed"
        /** The name counts as typed after this long without a key. */
        const val TYPING_MS = 900L
        const val HEARD_MS = 6_000L
        const val FRAMES_PER_LOOK = 3
    }
}
