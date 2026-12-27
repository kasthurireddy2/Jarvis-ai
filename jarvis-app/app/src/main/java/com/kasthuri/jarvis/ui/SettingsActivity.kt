package com.kasthuri.jarvis.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.kasthuri.jarvis.BuildConfig
import com.kasthuri.jarvis.R
import com.kasthuri.jarvis.data.AppSettings
import com.kasthuri.jarvis.data.MemoryStore
import com.kasthuri.jarvis.model.ApiKeys
import com.kasthuri.jarvis.model.Brains
import com.kasthuri.jarvis.model.Models
import com.kasthuri.jarvis.stt.SpeechModels
import com.kasthuri.jarvis.stt.SttPrefs
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import com.kasthuri.jarvis.data.SecretStore
import com.kasthuri.jarvis.service.SessionBus
import com.kasthuri.jarvis.service.JarvisService
import com.kasthuri.jarvis.phone.PaymentApps
import com.kasthuri.jarvis.phone.PaymentPolicy

class SettingsActivity : AppCompatActivity() {

    private lateinit var settings: AppSettings
    private lateinit var secrets: SecretStore
    private lateinit var setupRows: LinearLayout
    private lateinit var modelRows: LinearLayout
    private lateinit var assistantRows: LinearLayout
    private lateinit var helpRows: LinearLayout
    private lateinit var modelLabel: TextView
    private lateinit var kit: Kit
    private lateinit var page: SettingsPage
    private lateinit var ui: BrainUi
    private lateinit var screens: BrainScreens
    /** Set when Google accepted the key just now, so the "Free brain is ready" card shows. */
    private var justChecked = false

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kit = Kit(this)
        page = SettingsPage(kit) { finish() }
        setContentView(page.root)
        settings = AppSettings(this)
        secrets = SecretStore(this)
        setupRows = page.setup
        modelRows = page.models
        assistantRows = page.assistant
        helpRows = page.help
        modelLabel = page.modelLabel
        ui = BrainUi(this)
        screens = BrainScreens(ui)
        page.version.text = "Jarvis ${BuildConfig.VERSION_NAME}"
        // The speech download keeps going in the background; its row follows it here.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SpeechModels.state.collect { render() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun chooseExcludedApps() {
        val automatic = PaymentPolicy(PaymentApps.automatic(this))
        val selected = PaymentApps.extra(this).toMutableSet()
        val apps = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        ).map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .distinctBy { it.first }
            .filter { it.first != packageName && !automatic.protects(it.first) }
            .sortedBy { it.second.lowercase() }
        MaterialAlertDialogBuilder(this)
            .setTitle("Turn off Jarvis access when I open…")
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(),
                BooleanArray(apps.size) { apps[it].first in selected }) { _, i, checked ->
                if (checked) selected.add(apps[i].first) else selected.remove(apps[i].first)
            }
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (SessionBus.running.value) "Save and stop session" else "Save") { _, _ ->
                PaymentApps.save(this, selected)
                JarvisService.instance?.reloadPaymentApps()
            }.show()
    }

    private fun render() {
        setupRows.removeAllViews()
        val accessibility = Setup.accessibilityOn()
        val mic = Setup.micAllowed(this)
        val key = secrets.openRouterKey
        setupRows.put(row("Accessibility", if (accessibility) "On" else "Turn on", done = accessibility) {
            RestrictedGuide.openAccessibility(this)
        })
        val restricted = com.kasthuri.jarvis.service.AccessRecord.restricted(this)
        if (com.kasthuri.jarvis.service.RestrictedAccess.offers(restricted)) {
            val toDo = com.kasthuri.jarvis.service.RestrictedAccess.mayBlock(restricted) && !accessibility
            setupRows.put(SettingsPage.restrictedRow(kit, toDo) { RestrictedGuide.show(this, ::render) })
        }
        setupRows.put(row("Excluded apps", "Choose apps") { chooseExcludedApps() })
        setupRows.put(row("Microphone", if (mic) "Allowed" else "Allow", done = mic) {
            if (mic) openAppSettings() else askMic.launch(Manifest.permission.RECORD_AUDIO)
        })
        val mode = settings.brainMode(secrets)
        val free = mode == Brains.Mode.FREE
        val google = secrets.geminiKey
        val viaDeepSeek = settings.paidSource == Brains.Source.DEEPSEEK
        val paidKey = if (viaDeepSeek) secrets.deepseekKey else key
        val brainReady = if (free) google.isNotBlank() else paidKey.isNotBlank()
        val checked = keyCheck(google)
        val brainSub = when {
            free && checked == true -> "Key checked \u00B7 works"
            free && checked == false -> "Google didn't accept the key"
            else -> null
        }
        setupRows.put(kit.row(
            "AI brain",
            when {
                free && google.isBlank() -> "Free \u00B7 add a Google key"
                free -> "Free \u00B7 Google"
                paidKey.isBlank() -> "Paid \u00B7 add a key"
                viaDeepSeek -> "Paid \u00B7 DeepSeek"
                else -> "Paid \u00B7 OpenRouter"
            },
            valueHex = if (brainReady && checked != false) BrainUi.LIME else BrainUi.AMBER,
            sub = brainSub,
            badge = if (brainSub == null && !settings.brainSeen) "New" else null,
            highlight = true,
        ) { pickBrain() })
        setupRows.put(speechRow())
        if (free && justChecked && checked == true) setupRows.addView(screens.readyCard())

        modelRows.removeAllViews()
        if (free) {
            modelLabel.text = "MODELS"
            modelRows.put(kit.row(
                "Google key", if (google.isBlank()) "Add" else "Saved",
                valueHex = if (google.isBlank()) BrainUi.AMBER else BrainUi.LIME,
            ) { editFreeBrain() })
            modelRows.put(row("When the free brain is busy", when {
                secrets.deepseekKey.isNotBlank() && viaDeepSeek -> "Your paid DeepSeek"
                key.isNotBlank() -> "Your paid ${Names.model(settings.primaryModel)}"
                secrets.deepseekKey.isNotBlank() -> "Your paid DeepSeek"
                else -> "Wait \u00B7 no paid key"
            }) { pickPaidSource() })
        } else {
            modelLabel.text = "KEY FROM"
            screens.keyFrom(key.isNotBlank(), secrets.deepseekKey.isNotBlank(), settings.paidSource) { source ->
                val same = source == settings.paidSource
                settings.paidSource = source
                val missing = (if (source == Brains.Source.DEEPSEEK) secrets.deepseekKey else secrets.openRouterKey).isBlank()
                if (same || missing) {
                    if (source == Brains.Source.DEEPSEEK) editDeepSeekKey() else editKey()
                }
                if (!same && SessionBus.running.value) toast("Applies from the next session")
                render()
            }.forEach { modelRows.addView(it) }
            if (paidKey.isNotBlank()) {
                val wrong = if (viaDeepSeek) ApiKeys.wrongService(paidKey, ApiKeys.Kind.DEEPSEEK) else ApiKeys.wrongService(paidKey, ApiKeys.Kind.OPENROUTER)
                if (wrong) modelRows.addView(ui.text(
                    if (viaDeepSeek) "The saved key doesn't look like a DeepSeek key. Tap DeepSeek to check it."
                    else "The saved key doesn't look like an OpenRouter key. Tap OpenRouter to check it.",
                    13f, BrainUi.AMBER,
                ).apply { setPadding(ui.dp(8), 0, ui.dp(8), ui.dp(10)) })
            }
            modelRows.addView(kit.label("MODELS", 22))
            modelRows.put(kit.row(
                "Main", if (viaDeepSeek) Names.model(Models.DEEPSEEK_DIRECT) else Names.model(settings.primaryModel),
                valueHex = if (Names.costly(settings.primaryModel) && !viaDeepSeek) BrainUi.AMBER else BrainUi.LIME,
            ) {
                if (viaDeepSeek) toast("With a DeepSeek key, the main model is DeepSeek V4.1 Flash") else pickModel(main = true)
            })
            val freeBackup = settings.fallbackModel == Models.BACKUP_FREE
            val backupValue = when {
                freeBackup -> if (google.isBlank()) "None \u00B7 no Google key" else "Free Google brain"
                else -> Names.model(settings.fallbackModel)
            }
            modelRows.put(kit.row(
                "Backup", backupValue,
                valueHex = when {
                    freeBackup && google.isBlank() -> BrainUi.AMBER
                    Names.costly(settings.fallbackModel) -> BrainUi.AMBER
                    settings.fallbackModel == Models.BACKUP_NONE -> BrainUi.MUTED
                    else -> BrainUi.LIME
                },
                highlight = freeBackup && google.isNotBlank(),
            ) { pickModel(main = false) })
            modelRows.put(kit.row(
                "Google key", if (google.isBlank()) "Add \u00B7 free backup" else "Saved",
                valueHex = if (google.isBlank()) BrainUi.MUTED else BrainUi.LIME,
            ) { editFreeBrain() })
        }
        modelRows.put(row("Speech language", Names.language(settings.language)) { pickLanguage() })

        assistantRows.removeAllViews()
        val name = com.kasthuri.jarvis.data.NameStore.of(this).taught?.name
        SettingsPage.nameAndProfile(
            kit, assistantRows,
            wake = when {
                !settings.wakeByName -> SettingsPage.WakeState.Off
                name == null || !com.kasthuri.jarvis.wake.WakeModels.ready(this) -> SettingsPage.WakeState.Unfinished
                else -> SettingsPage.WakeState.On(name)
            },
            newWake = !settings.wakeSeen,
            details = com.kasthuri.jarvis.data.ProfileStore.of(this).profile.all.size,
            newProfile = !settings.profileSeen,
            onWake = ::openWakeByName,
            onProfile = { startActivity(Intent(this, ProfileActivity::class.java)) },
        )
        assistantRows.put(SettingsPage.toyRow(kit, settings.toy, new = !settings.toySeen, onClick = ::askAboutToy))
        assistantRows.put(row("Before sending or calling", if (settings.askFirst) "Ask me" else "3-second countdown") {
            pickConfirmStyle()
        })
        assistantRows.put(row("Top bar", BarStyle.of(settings.barStyle).label) { pickBarStyle() })
        assistantRows.put(row("What I remember", "${MemoryStore.of(this).all.size} things") {
            startActivity(Intent(this, MemoryActivity::class.java))
        })

        page.privacy.removeAllViews()
        page.privacy.put(SettingsPage.privacyRow(kit, ::showPrivacy))

        helpRows.removeAllViews()
        helpRows.put(row("Session log", "For bug reports") { showLog() })
        helpRows.put(row("Keep Jarvis on", "If your phone turns it off") { KeepOnDialog.showSteps(this) })
        // For testing only: hidden in the public release.
        if (com.kasthuri.jarvis.BuildConfig.DEV_TOOLS) {
            helpRows.put(row("Save screen dump", "Any app, in 6 s") { saveScreenDump() })
            helpRows.put(row("Speech test", "Compare how each model hears you") {
                startActivity(Intent(this, com.kasthuri.jarvis.stt.SttTestActivity::class.java))
            })
        }
        helpRows.put(row("Report a problem", "GitHub") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/kasthurireddy2/Jarvis-ai/issues")))
        })
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun LinearLayout.put(row: View) = SettingsPage.put(kit, this, row)

    private fun row(title: String, value: String, done: Boolean? = null, onClick: () -> Unit): View =
        kit.row(title, value, if (done == false) Kit.AMBER else Kit.SECONDARY, lead = done?.let(kit::setupMark), onClick = onClick)

    /** Says plainly what it does before anything starts listening. Once it's on, the row opens its page. */
    private fun openWakeByName() {
        settings.wakeSeen = true
        val open = { startActivity(Intent(this, WakeActivity::class.java)) }
        if (settings.wakeByName) {
            open()
            return
        }
        var dialog: Dialog? = null
        val box = WakePage.consent(kit, onNo = { dialog?.dismiss() }) {
            dialog?.dismiss()
            settings.wakeByName = true
            JarvisService.instance?.wakeChanged()
            open()
        }
        dialog = kit.show(box)
        dialog?.setOnDismissListener { render() }
    }

    private fun showPrivacy() {
        var dialog: Dialog? = null
        dialog = kit.show(PrivacyBox.box(kit) { dialog?.dismiss() }, long = true)
    }

    private fun askAboutToy() {
        settings.toySeen = true
        val on = settings.toy
        var dialog: Dialog? = null
        fun choose(value: Boolean) {
            dialog?.dismiss()
            if (value == on) return
            settings.toy = value
            if (!SessionBus.running.value) return
            if (value) toast("The Ultron orb shows the next time Jarvis starts") else JarvisService.instance?.hideOrb()
        }
        dialog = kit.show(SettingsPage.aboutToy(kit, on, onOff = { choose(false) }, onOn = { choose(true) }))
        dialog?.setOnDismissListener { render() }
    }

    private fun input(hint: String, password: Boolean): EditText = EditText(this).apply {
        this.hint = hint
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or (if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else 0)
    }

    private fun padded(view: View): View = FrameLayout(this).apply {
        setPadding(dp(24), dp(8), dp(24), 0)
        addView(view)
    }

    /** On-device speech: download the models, follow the download, or switch them on and off. */
    private fun speechRow(): View {
        val language = settings.language
        val missing = SpeechModels.missingMb(this, language)
        val state = SpeechModels.state.value
        val value = when {
            state is SpeechModels.State.Downloading -> "Downloading ${state.percent}%"
            missing > 0 && state is SpeechModels.State.Failed -> "Try again · ${state.reason.take(30)}"
            // The size is in the download prompt; here the row says why to download.
            missing > 0 -> "Download for faster responses"
            SpeechModels.inUse(this, language) -> "On"
            else -> "Off · phone recognizer"
        }
        val ready = missing == 0 && SpeechModels.inUse(this, language)
        return row("On-device speech", value, done = ready) {
            when {
                SpeechModels.downloading -> MaterialAlertDialogBuilder(this)
                    .setTitle("Stop the download?")
                    .setPositiveButton("Stop") { _, _ -> SpeechModels.cancel() }
                    .setNegativeButton("Keep going", null)
                    .show()
                missing > 0 -> offerSpeechDownload()
                // Nothing to switch on for a language the models don't know.
                SpeechModels.languageFor(language) == null ->
                    toast("On-device speech knows English and Telugu. For ${Names.language(language)}, the phone's recognizer listens.")
                else -> {
                    val prefs = SttPrefs(this)
                    prefs.useModels = !prefs.useModels
                    toast(if (prefs.useModels) "On-device speech on" else "Using the phone's recognizer")
                    render()
                }
            }
        }
    }

    private fun offerSpeechDownload() {
        val mb = SpeechModels.missingMb(this, settings.language)
        MaterialAlertDialogBuilder(this)
            .setTitle("Download on-device speech?")
            .setMessage(
                "Jarvis will hear you with free models that run on this phone, in English and Telugu. " +
                    "If you also save a Google AI Studio key, Gemini hears each command too. " +
                    "It's a one-time download of about $mb MB, best on Wi-Fi. " +
                    "Until it finishes, the phone's own recognizer is used."
            )
            .setPositiveButton("Download") { _, _ ->
                SpeechModels.download(this, settings.language)
                render()
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    /** Whether Google accepted [key] the last time it was checked; null when it wasn't checked. */
    private fun keyCheck(key: String): Boolean? {
        if (key.isBlank()) return null
        val hash = key.hashCode().toString()
        return when (settings.googleKeyCheck) {
            "ok:$hash" -> true
            "no:$hash" -> false
            else -> null
        }
    }

    /** Free or paid: which brain thinks (mockup 1). */
    private fun pickBrain() {
        settings.brainSeen = true
        var dialog: Dialog? = null
        val box = screens.brainChoice(
            freeChosen = settings.brainMode(secrets) == Brains.Mode.FREE,
            onCancel = {
                dialog?.dismiss()
                render()
            },
        ) { free ->
            dialog?.dismiss()
            if (free) {
                settings.setBrainMode(Brains.Mode.FREE)
                settings.freeBrain = true
                if (secrets.geminiKey.isBlank()) editFreeBrain()
            } else {
                settings.setBrainMode(Brains.Mode.PAID)
                val viaDeepSeek = settings.paidSource == Brains.Source.DEEPSEEK
                if ((if (viaDeepSeek) secrets.deepseekKey else secrets.openRouterKey).isBlank()) pickPaidSource()
            }
            if (SessionBus.running.value) toast("Applies from the next session")
            render()
        }
        dialog = ui.show(box)
    }

    /**
     * The user's own Google AI Studio key (mockup 2): the free brain thinks with it, and Gemini hears
     * commands with it, which fixes most mishearing.
     */
    private fun editFreeBrain() {
        val saved = secrets.geminiKey.isNotBlank()
        var dialog: Dialog? = null
        val remove: (() -> Unit)? = if (!saved) null else fun() {
            secrets.geminiKey = ""
            settings.googleKeyCheck = ""
            justChecked = false
            dialog?.dismiss()
            render()
        }
        val box = screens.freeKey(
            savedNote = if (saved) "Saved key: ${ApiKeys.describe(secrets.geminiKey, ApiKeys.Kind.GOOGLE)}. Paste a new one to replace it." else null,
            onOpenStudio = { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))) },
            onCancel = { dialog?.dismiss() },
            onRemove = remove,
        ) { typed ->
            val value = ApiKeys.clean(typed)
            if (value.isNotEmpty()) secrets.geminiKey = value
            if (secrets.geminiKey.isBlank()) {
                toast("Paste your Google AI Studio key first")
            } else {
                dialog?.dismiss()
                settings.freeBrain = true
                if (ApiKeys.kind(secrets.geminiKey) != ApiKeys.Kind.GOOGLE) {
                    toast("Saved, but Google AI Studio keys start with AQ. or AIza. Check you copied the whole key")
                } else {
                    checkGoogleKey(secrets.geminiKey)
                }
                render()
            }
        }
        dialog = ui.show(box)
    }

    /** Asks Google once whether the key works, so the user knows before a session needs it. */
    private fun checkGoogleKey(key: String) {
        toast("Checking the key with Google\u2026")
        Thread {
            val works = try {
                val http = okhttp3.OkHttpClient.Builder().callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build()
                val request = okhttp3.Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1")
                    .header("x-goog-api-key", key)
                    .build()
                http.newCall(request).execute().use { it.code }
            } catch (e: Exception) {
                -1
            }
            runOnUiThread {
                val hash = key.hashCode().toString()
                when (works) {
                    200 -> {
                        settings.googleKeyCheck = "ok:$hash"
                        justChecked = true
                    }
                    -1 -> {
                        settings.googleKeyCheck = ""
                        toast("Couldn't reach Google to check the key. It's saved; it will be tried when a session starts")
                    }
                    else -> {
                        settings.googleKeyCheck = "no:$hash"
                        toast("Google didn't accept this key (HTTP $works). Copy it again from AI Studio")
                    }
                }
                if (!isFinishing && !isDestroyed) render()
            }
        }.start()
    }

    /** Where the paid key comes from: OpenRouter (cheapest route) or DeepSeek's own site. */
    private fun pickPaidSource() {
        var dialog: Dialog? = null
        val cards = screens.keyFrom(secrets.openRouterKey.isNotBlank(), secrets.deepseekKey.isNotBlank(), settings.paidSource) { source ->
            dialog?.dismiss()
            settings.paidSource = source
            if (source == Brains.Source.DEEPSEEK) editDeepSeekKey() else editKey()
            render()
        }
        dialog = ui.show(
            ui.box(
                "Paid key from", "Used when the free brain is busy, or when you pick Paid.", cards,
                ui.buttons(ui.button("Cancel", BrainUi.ButtonStyle.TEXT) { dialog?.dismiss() }),
            )
        )
    }

    private fun editDeepSeekKey() {
        var dialog: Dialog? = null
        val saved = secrets.deepseekKey.isNotBlank()
        val remove: (() -> Unit)? = if (!saved) null else fun() {
            secrets.deepseekKey = ""
            dialog?.dismiss()
            render()
        }
        val box = screens.paidKey(
            "DeepSeek key",
            "Create one at platform.deepseek.com, under API keys, after adding a little balance. It starts with sk-. " +
                "Jarvis uses DeepSeek V4.1 Flash with it. It's stored encrypted on this phone.",
            "sk-\u2026",
            if (saved) "Saved key: ${ApiKeys.describe(secrets.deepseekKey, ApiKeys.Kind.DEEPSEEK)}" else null,
            onCancel = { dialog?.dismiss() },
            onRemove = remove,
        ) { typed ->
            dialog?.dismiss()
            val value = ApiKeys.clean(typed)
            when {
                value.isEmpty() -> Unit
                ApiKeys.kind(value) == ApiKeys.Kind.GOOGLE -> {
                    secrets.geminiKey = value
                    toast("That's a Google AI Studio key, so I saved it as the free brain's key")
                }
                ApiKeys.kind(value) == ApiKeys.Kind.OPENROUTER -> {
                    secrets.openRouterKey = value
                    settings.paidSource = Brains.Source.OPENROUTER
                    toast("That's an OpenRouter key, so I saved it as your OpenRouter key")
                }
                else -> {
                    secrets.deepseekKey = value
                    toast(if (ApiKeys.wrongService(value, ApiKeys.Kind.DEEPSEEK)) "Saved, but DeepSeek keys start with sk-. Check you copied the whole key" else "Key saved")
                }
            }
            render()
        }
        dialog = ui.show(box)
    }

    private fun editKey() {
        var dialog: Dialog? = null
        val saved = secrets.openRouterKey.isNotBlank()
        val remove: (() -> Unit)? = if (!saved) null else fun() {
            secrets.openRouterKey = ""
            dialog?.dismiss()
            render()
        }
        val box = screens.paidKey(
            "OpenRouter key",
            "Create one at openrouter.ai/keys. It starts with sk-or-. It's stored encrypted on this phone.",
            "sk-or-\u2026",
            if (saved) "Saved key: ${ApiKeys.describe(secrets.openRouterKey, ApiKeys.Kind.OPENROUTER)}" else null,
            onCancel = { dialog?.dismiss() },
            onRemove = remove,
        ) { typed ->
            dialog?.dismiss()
            val value = ApiKeys.clean(typed)
            when {
                value.isEmpty() -> Unit
                ApiKeys.kind(value) == ApiKeys.Kind.GOOGLE -> {
                    // A Google AI Studio key belongs to the free brain, not OpenRouter.
                    secrets.geminiKey = value
                    settings.freeBrain = true
                    toast("That's a Google AI Studio key, so I saved it as the free brain's key")
                }
                ApiKeys.kind(value) != ApiKeys.Kind.OPENROUTER -> {
                    secrets.openRouterKey = value
                    val other = ApiKeys.kind(value)
                    toast(
                        if (other == ApiKeys.Kind.UNKNOWN) "Saved, but OpenRouter keys start with sk-or-. Check you copied the whole key"
                        else "Saved, but that's a ${other.label} key. OpenRouter keys start with sk-or-, from openrouter.ai/keys"
                    )
                }
                !ApiKeys.looksWhole(value) -> {
                    secrets.openRouterKey = value
                    toast("Saved, but it's not the usual length. Check you copied the whole key")
                }
                else -> {
                    secrets.openRouterKey = value
                    toast("Key saved")
                }
            }
            render()
        }
        dialog = ui.show(box)
    }

    private fun pickBarStyle() {
        val styles = BarStyle.entries
        val labels = styles.map { "${it.label}: ${it.about}" }
        val current = styles.indexOf(BarStyle.of(settings.barStyle))
        MaterialAlertDialogBuilder(this)
            .setTitle("Top bar")
            .setSingleChoiceItems(labels.toTypedArray(), current) { dialog, which ->
                dialog.dismiss()
                settings.barStyle = styles[which].id
                render()
                if (SessionBus.running.value) {
                    android.widget.Toast.makeText(this, "The new top bar shows the next time Jarvis starts", android.widget.Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** The main or backup model, each with its cost next to DeepSeek (mockup 3, middle). */
    private fun pickModel(main: Boolean) {
        var dialog: Dialog? = null
        val box = screens.modelPicker(
            main = main,
            current = if (main) settings.primaryModel else settings.fallbackModel,
            googleKey = secrets.geminiKey.isNotBlank(),
            onPick = { id ->
                dialog?.dismiss()
                confirmModel(main, id)
            },
            onCustom = {
                dialog?.dismiss()
                customModel(main)
            },
            onCancel = { dialog?.dismiss() },
        )
        dialog = ui.show(box)
    }

    /** Saves a model choice; a model that costs far more than DeepSeek asks once first (mockup 3, right). */
    private fun confirmModel(main: Boolean, id: String) {
        fun save() {
            if (main) settings.primaryModel = id else settings.fallbackModel = id
            render()
        }
        if (!Names.costly(id)) {
            save()
            return
        }
        var dialog: Dialog? = null
        val box = screens.costly(
            id, main,
            sharesCredit = settings.paidSource == Brains.Source.OPENROUTER,
            onKeep = {
                dialog?.dismiss()
                render()
            },
            onUse = {
                dialog?.dismiss()
                save()
            },
        )
        dialog = ui.show(box)
    }

    private fun customModel(main: Boolean) {
        val field = input("provider/model-name", password = false)
        MaterialAlertDialogBuilder(this)
            .setTitle("OpenRouter model ID")
            .setMessage("Any model on openrouter.ai/models that accepts images.")
            .setView(padded(field))
            .setPositiveButton("Save") { _, _ ->
                val id = field.text.toString().trim()
                if (id.contains('/')) {
                    confirmModel(main, id)
                } else {
                    toast("Model IDs look like provider/model-name")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** A picker line, with an optional smaller grey note under it. */
    private fun choice(name: String, note: String?, color: Int): CharSequence {
        if (note == null) return name
        val b = SpannableStringBuilder(name).append('\n')
        val start = b.length
        b.append(note)
        b.setSpan(RelativeSizeSpan(0.85f), start, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        b.setSpan(ForegroundColorSpan(color), start, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return b
    }

    private fun pickConfirmStyle() {
        val choices = arrayOf("Ask me, and wait for my yes", "3-second countdown I can cancel")
        MaterialAlertDialogBuilder(this)
            .setTitle("Before sending, calling, posting or deleting")
            .setSingleChoiceItems(choices, if (settings.askFirst) 0 else 1) { dialog, which ->
                settings.askFirst = which == 0
                if (SessionBus.running.value) toast("Applies from the next session")
                dialog.dismiss()
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickLanguage() {
        val codes = Names.languages.keys.toList()
        val secondary = ContextCompat.getColor(this, R.color.text_secondary)
        val labels: Array<CharSequence> = Names.languages.map { (code, name) -> choice(name, Names.languageNotes[code], secondary) }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("Speech language")
            .setSingleChoiceItems(labels, codes.indexOf(settings.language).coerceAtLeast(0)) { dialog, which ->
                settings.language = codes[which]
                dialog.dismiss()
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showLog() {
        val text = SessionBus.log.value.joinToString("\n").ifEmpty { "Nothing yet. Start a session first." }
        val view = TextView(this).apply {
            this.text = text
            setTextIsSelectable(true)
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.text_secondary))
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Session log")
            .setView(ScrollView(this).apply { addView(view) })
            .setPositiveButton("Copy") { _, _ ->
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Jarvis log", text))
                toast("Copied")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    /**
     * For an app that hides its screen from Jarvis: the user opens it within 6 seconds, and
     * what it shows to accessibility is saved as a text file in Downloads, to share for a fix.
     */
    private fun saveScreenDump() {
        val service = JarvisService.instance
        if (service == null) {
            toast("Turn on Jarvis's Accessibility switch first")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Save screen dump")
            .setMessage(
                "After you tap Start, open the app and screen you want, like Swiggy's home or search. " +
                    "In 6 seconds Jarvis saves what that screen shows it as a text file in Downloads. " +
                    "It can include text on that screen. It stays on your phone until you share it."
            )
            .setPositiveButton("Start") { _, _ ->
                toast("Open the app now. Saving in 6 seconds")
                service.saveScreenDump(6_000) { message -> Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show() }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
