package com.kasthuri.jarvis.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.kasthuri.jarvis.R
import com.kasthuri.jarvis.agent.Phase
import com.kasthuri.jarvis.data.AppSettings
import com.kasthuri.jarvis.data.SecretStore
import com.kasthuri.jarvis.stt.SpeechModels
import com.kasthuri.jarvis.stt.SttPrefs
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.kasthuri.jarvis.service.SessionBus
import com.kasthuri.jarvis.service.JarvisService
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var settings: AppSettings
    private lateinit var secrets: SecretStore

    private lateinit var idleGroup: View
    private lateinit var liveGroup: View
    private lateinit var tipsGroup: View
    private lateinit var setupCard: View
    private lateinit var setupTitle: TextView
    private lateinit var setupDetail: TextView
    private lateinit var statusLabel: TextView
    private lateinit var statusDetail: TextView
    private lateinit var timeline: LinearLayout
    private lateinit var timelineEmpty: View
    private lateinit var talk: TextView
    private lateinit var haloOuter: View
    private lateinit var haloInner: View
    private lateinit var modelsLine: TextView
    private lateinit var typeField: EditText
    /** Why Accessibility is off, when Jarvis knows. Shown from the setup card. */
    private var offReason: com.kasthuri.jarvis.service.OffReason.Explanation? = null
    /** A typed command that waits for the notification permission answer. */
    private var pendingTyped: String? = null

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        val typed = pendingTyped
        pendingTyped = null
        if (typed != null) sendTyped(typed) else start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        settings = AppSettings(this)
        secrets = SecretStore(this)

        idleGroup = findViewById(R.id.idle_group)
        liveGroup = findViewById(R.id.live_group)
        tipsGroup = findViewById(R.id.tips_group)
        setupCard = findViewById(R.id.setup_card)
        setupTitle = findViewById(R.id.setup_title)
        setupDetail = findViewById(R.id.setup_detail)
        statusLabel = findViewById(R.id.status_label)
        statusDetail = findViewById(R.id.status_detail)
        timeline = findViewById(R.id.timeline)
        timelineEmpty = findViewById(R.id.timeline_empty)
        talk = findViewById(R.id.talk)
        haloOuter = findViewById(R.id.halo_outer)
        haloInner = findViewById(R.id.halo_inner)
        modelsLine = findViewById(R.id.models_line)

        findViewById<ImageButton>(R.id.settings).setOnClickListener { openSettings() }
        setupCard.setOnClickListener {
            val reason = offReason
            if (reason != null) KeepOnDialog.showOff(this, reason) else openSettings()
        }
        talk.setOnClickListener { onTalk() }
        typeField = findViewById(R.id.type_field)
        findViewById<View>(R.id.type_send).setOnClickListener { onType() }
        typeField.setOnEditorActionListener { _, action, event ->
            // The keyboard's Send key, or Enter on a hardware keyboard.
            val enter = event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER && event.action == android.view.KeyEvent.ACTION_DOWN
            if (action == EditorInfo.IME_ACTION_SEND || enter) {
                onType()
                true
            } else {
                false
            }
        }
        findViewById<View>(R.id.payment_off).setOnClickListener {
            JarvisService.instance?.turnOffAccess(byUser = true)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { SessionBus.running.collect { refresh() } }
                launch { SessionBus.serviceConnected.collect { refresh() } }
                launch {
                    SessionBus.status.collect { s ->
                        statusLabel.text = if (s.countdown != null) "${s.label} in ${s.countdown}" else s.label
                        statusDetail.text = s.detail
                        statusDetail.visibility = if (s.detail.isEmpty()) View.GONE else View.VISIBLE
                        statusLabel.setTextColor(
                            ContextCompat.getColor(
                                this@MainActivity,
                                when (s.phase) {
                                    Phase.ERROR -> R.color.error
                                    Phase.CONFIRMING -> R.color.amber
                                    else -> R.color.text_primary
                                }
                            )
                        )
                    }
                }
                launch { SessionBus.timeline.collect { renderTimeline(it) } }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    private fun onTalk() {
        if (SessionBus.running.value) {
            JarvisService.instance?.stopSession()
            return
        }
        val missing = Setup.missing(this, secrets)
        if (missing.isNotEmpty()) {
            Toast.makeText(this, "Finish setup first: ${missing.first()}", Toast.LENGTH_SHORT).show()
            openSettings()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (offerSpeech()) return
        start()
    }

    /**
     * The first time Talk is tapped without the on-device speech models, offer them once.
     * True when the offer is showing; the session starts when it's answered.
     */
    private fun offerSpeech(): Boolean {
        val prefs = SttPrefs(this)
        val mb = SpeechModels.missingMb(this, settings.language)
        if (prefs.offered || mb == 0 || SpeechModels.downloading) return false
        prefs.offered = true
        MaterialAlertDialogBuilder(this)
            .setTitle("Hear you better, on this phone?")
            .setMessage(
                "Jarvis can listen with free speech models that run on your phone, in English and Telugu. " +
                    "It's a one-time download of about $mb MB, best on Wi-Fi. Until it finishes, " +
                    "the phone's own recognizer is used. You can do this later in Settings."
            )
            .setPositiveButton("Download") { _, _ ->
                SpeechModels.download(this, settings.language)
                Toast.makeText(this, "Downloading speech models. Settings shows the progress.", Toast.LENGTH_LONG).show()
                start()
            }
            .setNegativeButton("Not now") { _, _ -> start() }
            .setCancelable(false)
            .show()
        return true
    }

    /** A typed command does the same as saying it. It starts a session when none is running. */
    private fun onType() {
        val text = typeField.text.toString().trim()
        if (text.isEmpty()) return
        val missing = Setup.missing(this, secrets)
        if (missing.isNotEmpty()) {
            Toast.makeText(this, "Finish setup first: ${missing.first()}", Toast.LENGTH_SHORT).show()
            openSettings()
            return
        }
        if (!SessionBus.running.value && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingTyped = text
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        sendTyped(text)
    }

    private fun sendTyped(text: String) {
        val service = JarvisService.instance ?: return openSettings()
        val problem = service.submitTyped(text)
        if (problem != null) {
            Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
            return
        }
        typeField.text.clear()
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(typeField.windowToken, 0)
        // The command works on other apps, so Jarvis steps out of the way, as it does after Talk.
        moveTaskToBack(true)
        refresh()
    }

    private fun start() {
        val service = JarvisService.instance ?: return openSettings()
        val problem = service.startSession()
        if (problem != null) {
            Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
        } else {
            moveTaskToBack(true)
        }
        refresh()
    }

    private fun refresh() {
        findViewById<View>(R.id.payment_off).visibility = if (Setup.accessibilityOn()) View.VISIBLE else View.GONE
        if (!::talk.isInitialized) return
        val running = SessionBus.running.value
        val missing = Setup.missing(this, secrets)

        idleGroup.visibility = if (running) View.GONE else View.VISIBLE
        liveGroup.visibility = if (running) View.VISIBLE else View.GONE
        tipsGroup.visibility = if (running) View.GONE else View.VISIBLE
        haloOuter.visibility = if (running) View.INVISIBLE else View.VISIBLE
        haloInner.visibility = if (running) View.INVISIBLE else View.VISIBLE

        talk.text = if (running) "Stop" else "Talk"
        talk.setBackgroundResource(if (running) R.drawable.bg_talk_stop else R.drawable.bg_talk)
        talk.setTextColor(ContextCompat.getColor(this, if (running) R.color.stop_text else R.color.bg))

        if (missing.isEmpty() || running) {
            offReason = null
            setupCard.visibility = View.GONE
        } else {
            setupCard.visibility = View.VISIBLE
            setupTitle.text = "Finish setup · ${Setup.TOTAL - missing.size} of ${Setup.TOTAL} done"
            offReason = if (!Setup.accessibilityOn()) {
                runCatching { com.kasthuri.jarvis.service.AccessRecord.explain(this) }.getOrNull()
            } else {
                null
            }
            setupDetail.text = "Next: ${missing.first()}" + if (offReason != null) ". Tap to see why it went off" else ""
        }

        val backup = settings.fallbackModel
        modelsLine.text = Names.model(settings.primaryModel) +
            if (backup.isNotBlank() && backup != settings.primaryModel) "  ·  backup ${Names.model(backup)}" else ""
    }

    private fun renderTimeline(steps: List<Pair<String, String>>) {
        timeline.removeAllViews()
        timelineEmpty.visibility = if (steps.isEmpty()) View.VISIBLE else View.GONE
        steps.takeLast(8).forEachIndexed { i, (what, detail) ->
            val last = i == steps.takeLast(8).size - 1
            timeline.addView(stepRow(what, detail, last))
        }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun stepRow(what: String, detail: String, last: Boolean): View {
        val color = when (com.kasthuri.jarvis.agent.Lines.nameOf(what)) {
            "Heard" -> R.color.text_muted
            "Problem", "Refused" -> R.color.error
            "Your turn" -> R.color.amber
            "Done", "Answered" -> R.color.text_primary
            else -> R.color.lime
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val rail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(dp(14), LinearLayout.LayoutParams.MATCH_PARENT)
        }
        rail.addView(View(this).apply {
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_voice)?.mutate()
            backgroundTintList = ContextCompat.getColorStateList(this@MainActivity, color)
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { topMargin = dp(6) }
        })
        if (!last) {
            rail.addView(View(this).apply {
                setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.surface_line))
                layoutParams = LinearLayout.LayoutParams(dp(2), 0, 1f).apply { topMargin = dp(4) }
            })
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) }
            setPadding(0, 0, 0, dp(18))
        }
        texts.addView(TextView(this).apply {
            text = what
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            textSize = 14f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(dp(92), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        texts.addView(TextView(this).apply {
            text = detail
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(rail)
        row.addView(texts)
        return row
    }
}
