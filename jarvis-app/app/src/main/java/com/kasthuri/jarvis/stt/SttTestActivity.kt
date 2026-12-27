package com.kasthuri.jarvis.stt

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.kasthuri.jarvis.stt.core.Endpointer
import com.kasthuri.jarvis.stt.core.LanguagePick
import com.kasthuri.jarvis.stt.core.ModelCatalog
import java.util.concurrent.Executors

/**
 * A plain test screen: download the speech models, say one sentence, and see side by side what
 * the phone's recognizer and each model heard, and how long each took after you stopped talking.
 */
class SttTestActivity : AppCompatActivity() {

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val downloads = Executors.newSingleThreadExecutor()
    private lateinit var prefs: SttPrefs
    private lateinit var store: ModelStore
    private lateinit var modelRows: LinearLayout
    private lateinit var recordButton: Button
    private lateinit var playButton: Button
    private lateinit var status: TextView
    private lateinit var results: TextView
    private lateinit var memory: TextView
    private val history = StringBuilder()
    private val downloading = HashMap<String, String>()
    @Volatile private var cancelDownloads = false

    private var mic: MicFrames? = null
    private var endpointer: com.kasthuri.jarvis.stt.core.SentenceFinder? = null
    private var lastAudio: FloatArray? = null
    private var busy = false

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) record() else toast("Microphone permission is needed for the test")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = SttPrefs(this)
        store = ModelStore(this)
        val pad = dp(16)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        column.addView(text("Speech test", 22f))
        column.addView(text("Models download only when you tap Download. Nothing here is sent anywhere: the models run on this phone.", 14f))

        column.addView(heading("1. Models"))
        modelRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(modelRows)

        column.addView(heading("English model to use"))
        val english = RadioGroup(this)
        for (entry in ModelCatalog.english) {
            english.addView(RadioButton(this).apply {
                id = View.generateViewId()
                text = "${entry.label.substringBefore(" (")}, ${entry.sizeMb} MB"
                isChecked = prefs.englishModel == entry.id
                setOnCheckedChangeListener { _, on ->
                    if (on) {
                        prefs.englishModel = entry.id
                        worker.execute { SttEngine.closeAll(); main.post { showMemory() } }
                    }
                }
            })
        }
        column.addView(english)

        column.addView(heading("2. Language to test"))
        val language = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        for ((code, label) in listOf("auto" to "Auto", "en-IN" to "English", "te-IN" to "Telugu")) {
            language.addView(RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                isChecked = prefs.testLanguage == code
                setOnCheckedChangeListener { _, on -> if (on) prefs.testLanguage = code }
            })
        }
        column.addView(language)

        column.addView(heading("3. Say one sentence"))
        recordButton = Button(this).apply { setOnClickListener { if (mic == null) startRecording() else stopRecording() } }
        column.addView(recordButton)
        playButton = Button(this).apply {
            text = "Play my recording"
            isEnabled = false
            setOnClickListener { lastAudio?.let(::play) }
        }
        column.addView(playButton)
        status = text("", 14f)
        column.addView(status)
        results = text("", 16f).apply { setTextIsSelectable(true) }
        column.addView(results)
        memory = text("", 13f)
        column.addView(memory)

        column.addView(heading("4. Voice sessions"))
        column.addView(Switch(this).apply {
            text = "Listen with the downloaded models in Jarvis sessions (the phone's recognizer is used when no model is downloaded)"
            isChecked = prefs.useModels
            setOnCheckedChangeListener { _, on -> prefs.useModels = on }
        })

        column.addView(heading("5. Free AI brain (experiment)"))
        column.addView(text(
            "Uses your own free Google AI Studio key (aistudio.google.com, API keys). Google's free tier allows a set number " +
                "of requests per minute and per day, with no credits to run out. When it's used up, your OpenRouter models take over. " +
                "Privacy: on the free tier Google may use what's sent, including screenshots of your screen, to improve its products.",
            13f,
        ))
        val appSettings = com.kasthuri.jarvis.data.AppSettings(this)
        val secrets = com.kasthuri.jarvis.data.SecretStore(this)
        val keyState = text(if (secrets.geminiKey.isBlank()) "No key saved" else "Key saved", 14f)
        column.addView(Switch(this).apply {
            text = "Plan with the free Google AI Studio brain first"
            isChecked = appSettings.freeBrain
            setOnCheckedChangeListener { _, on -> appSettings.freeBrain = on }
        })
        val keyField = android.widget.EditText(this).apply {
            hint = "Paste your Google AI Studio key"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        column.addView(keyField)
        val modelField = android.widget.EditText(this).apply {
            hint = "Model"
            setText(appSettings.freeBrainModel)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        column.addView(text("Model (Flash-Lite has the most free requests a day):", 13f))
        column.addView(modelField)
        val keyButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        keyButtons.addView(Button(this).apply {
            text = "Save"
            setOnClickListener {
                val typed = keyField.text.toString().trim()
                if (typed.isNotEmpty()) secrets.geminiKey = typed
                appSettings.freeBrainModel = modelField.text.toString()
                keyField.setText("")
                keyState.text = if (secrets.geminiKey.isBlank()) "No key saved" else "Key saved"
                toast("Saved")
            }
        })
        keyButtons.addView(Button(this).apply {
            text = "Remove key"
            setOnClickListener {
                secrets.geminiKey = ""
                keyState.text = "No key saved"
            }
        })
        column.addView(keyButtons)
        column.addView(keyState)

        column.addView(heading("All results"))
        column.addView(Button(this).apply {
            text = "Copy all results"
            setOnClickListener {
                getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Speech test", history.toString()))
                toast("Copied")
            }
        })
        column.addView(text("", 13f).also { allResults = it; it.setTextIsSelectable(true) })

        setContentView(ScrollView(this).apply { addView(column) })
        renderModels()
        renderRecord()
        showMemory()
    }

    private lateinit var allResults: TextView

    override fun onDestroy() {
        super.onDestroy()
        cancelDownloads = true
        mic?.close()
        worker.execute { SttEngine.closeAll() }
        worker.shutdown()
        downloads.shutdown()
    }

    // ---- Models ----

    private fun renderModels() {
        modelRows.removeAllViews()
        for (entry in ModelCatalog.all) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val ready = store.isReady(entry)
            val state = downloading[entry.id] ?: if (ready) "On this phone, ${store.sizeOnPhoneMb(entry)} MB" else "Not downloaded"
            row.addView(text(entry.label, 16f))
            row.addView(text("Download ${entry.sizeMb} MB. ${entry.note}. Licence: ${entry.licence}.", 13f))
            row.addView(text(state, 14f))
            val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (entry.id !in downloading) {
                if (!ready) buttons.addView(Button(this).apply {
                    text = "Download ${entry.sizeMb} MB"
                    setOnClickListener { download(entry) }
                })
                else buttons.addView(Button(this).apply {
                    text = "Delete"
                    setOnClickListener {
                        worker.execute {
                            SttEngine.close(entry.id)
                            store.delete(entry)
                            main.post { renderModels(); showMemory() }
                        }
                    }
                })
            }
            row.addView(buttons)
            modelRows.addView(row)
        }
    }

    private fun download(entry: ModelCatalog.Entry) {
        downloading[entry.id] = "Waiting to download"
        renderModels()
        downloads.execute {
            var lastShown = -1
            try {
                store.download(entry, cancelled = { cancelDownloads }) { done, total ->
                    val pct = (done * 100 / total).toInt()
                    if (pct != lastShown) {
                        lastShown = pct
                        main.post {
                            downloading[entry.id] = "Downloading: ${done / (1024 * 1024)} of about ${total / (1024 * 1024)} MB"
                            renderModels()
                        }
                    }
                }
                main.post {
                    downloading.remove(entry.id)
                    renderModels()
                }
            } catch (e: Exception) {
                main.post {
                    downloading.remove(entry.id)
                    renderModels()
                    toast("${entry.label}: ${e.message}")
                }
            }
        }
    }

    // ---- Recording ----

    private fun renderRecord() {
        recordButton.text = when {
            mic != null -> "Stop"
            busy -> "Working..."
            else -> "Record a sentence"
        }
        recordButton.isEnabled = !busy || mic != null
    }

    private fun startRecording() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMic.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        record()
    }

    private fun record() {
        val ep = SttEngine.sentenceFinder(this)
        endpointer = ep
        val frames = MicFrames(
            onFrame = { frame ->
                when (val event = ep.feed(frame)) {
                    Endpointer.Event.VoiceStarted -> main.post { status.text = "Hearing you..." }
                    is Endpointer.Event.Sentence -> main.post { finishRecording(event.audio) }
                    Endpointer.Event.Dropped -> main.post { status.text = "That was too short. Say a sentence." }
                    null -> Unit
                }
            },
            onFailure = { reason -> main.post { status.text = "Microphone: $reason"; stopMic() } },
        )
        try {
            frames.start()
        } catch (e: Exception) {
            status.text = "Microphone: ${e.message}"
            return
        }
        mic = frames
        status.text = "Speak now (${frames.description}). It stops by itself when you pause."
        renderRecord()
    }

    private fun stopRecording() {
        val event = endpointer?.flush()
        if (event is Endpointer.Event.Sentence) finishRecording(event.audio)
        else {
            stopMic()
            status.text = "Nothing was recorded."
        }
    }

    private fun stopMic() {
        mic?.close()
        mic = null
        endpointer = null
        renderRecord()
    }

    private fun finishRecording(audio: FloatArray) {
        if (mic == null) return
        stopMic()
        lastAudio = audio
        playButton.isEnabled = true
        compare(audio)
    }

    // ---- Comparing ----

    private fun compare(audio: FloatArray) {
        busy = true
        renderRecord()
        val lang = prefs.testLanguage
        val seconds = "%.1f".format(audio.size / 16_000.0)
        val lines = ArrayList<String>()
        lines.add("Sentence of $seconds s, test language: ${label(lang)}")
        results.text = lines.joinToString("\n")
        status.text = "The models are writing it down..."
        worker.execute {
            val en = if (lang != "te-IN") SttEngine.englishEntry(this) else null
            val te = if (lang != "en-IN") SttEngine.teluguEntry(this) else null
            var enText: String? = null
            var teText: String? = null
            var enSure = 0f
            var teSure = 0f
            for (entry in listOfNotNull(en, te)) {
                val line = try {
                    val firstOpen = !SttEngine.loadMs.containsKey(entry.id)
                    val t = SttEngine.timed(this, entry, audio)
                    if (entry.language == "en") { enText = t.text; enSure = t.confidence } else { teText = t.text; teSure = t.confidence }
                    val load = if (firstOpen) " (opening the model took ${SttEngine.loadMs[entry.id]} ms, only the first time)" else ""
                    "${entry.label.substringBefore(" (")}: \u201C${t.text}\u201D, ${t.ms} ms$load"
                } catch (e: Throwable) {
                    "${entry.label.substringBefore(" (")}: failed, ${e.message}"
                }
                lines.add(line)
                main.post { results.text = lines.joinToString("\n") }
            }
            if (en == null && lang != "te-IN") lines.add("English model: not downloaded")
            if (te == null && lang != "en-IN") lines.add("Telugu model: not downloaded")
            if (lang == "auto" && enText != null && teText != null) {
                val pick = LanguagePick.pick(enText!!, teText!!, teSure)
                lines.add("Auto would use: ${if (pick == LanguagePick.Pick.TELUGU) "Telugu model" else "English model"}")
            }
            main.post {
                results.text = lines.joinToString("\n")
                showMemory()
                status.text = "Now the phone's recognizer, on the same recording (played to it in real time)..."
                val phoneLanguages = when (lang) {
                    "en-IN" -> listOf("en-IN")
                    "te-IN" -> listOf("te-IN")
                    else -> listOf("en-IN", "te-IN")
                }
                runPhone(audio, phoneLanguages, lines)
            }
        }
    }

    private fun runPhone(audio: FloatArray, languages: List<String>, lines: ArrayList<String>) {
        if (languages.isEmpty()) {
            busy = false
            renderRecord()
            status.text = "Done. Times are how long each took after you stopped talking."
            history.append(lines.joinToString("\n")).append("\n\n")
            allResults.text = history.toString()
            return
        }
        val language = languages.first()
        PhoneOnAudio(this).run(audio, language) { outcome ->
            lines.add(
                if (outcome.problem != null) "Phone recognizer ($language): ${outcome.problem}"
                else "Phone recognizer ($language): \u201C${outcome.text}\u201D, ${outcome.msAfterAudio} ms"
            )
            results.text = lines.joinToString("\n")
            runPhone(audio, languages.drop(1), lines)
        }
    }

    private fun showMemory() {
        val open = SttEngine.loadMs.keys.mapNotNull { ModelCatalog.byId(it)?.label?.substringBefore(" (") }
        memory.text = "Memory in use outside Java (models live here): ${SttEngine.nativeMb()} MB" +
            if (open.isEmpty()) ", no model open" else ", open: ${open.joinToString(", ")}"
    }

    private fun play(audio: FloatArray) {
        val pcm = ShortArray(audio.size) { (audio[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(16_000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        track.write(pcm, 0, pcm.size)
        track.play()
        main.postDelayed({ runCatching { track.release() } }, audio.size / 16L + 500)
    }

    // ---- Small helpers ----

    private fun label(code: String) = when (code) {
        "en-IN" -> "English"
        "te-IN" -> "Telugu"
        else -> "Auto"
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(value: String, size: Float) = TextView(this).apply {
        text = value
        textSize = size
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun heading(value: String) = text(value, 18f).apply { setPadding(0, dp(16), 0, dp(4)) }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
