package com.kasthuri.jarvis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.Phase
import com.kasthuri.jarvis.model.Brains
import com.kasthuri.jarvis.model.Models
import com.kasthuri.jarvis.ui.BrainScreens
import com.kasthuri.jarvis.ui.BrainUi
import com.kasthuri.jarvis.ui.Kit
import com.kasthuri.jarvis.ui.SettingsPage
import com.kasthuri.jarvis.ui.StatusOverlay
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Draws the AI brain screens the way the phone draws them, from the same code Settings uses, and
 * saves them as pictures (app/build/screens) to hold up against the mockups.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrainScreensShotTest {

    private val context: Context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_Jarvis)
    private val ui = BrainUi(context)
    private val kit = Kit(context)
    private val screens = BrainScreens(ui)
    private val out = File("build/screens").apply { mkdirs() }

    @Test fun drawTheBrainScreens() {
        save("1a-settings-free", settings(free = true, checked = false))
        save("1b-brain-choice", dialogOver(settings(free = true, checked = false), screens.brainChoice(true, {}, {})))
        save("2a-free-key-steps", dialogOver(settings(free = true, checked = false), screens.freeKey(null, {}, {}, null, {})))
        save("2b-settings-key-checked", settings(free = true, checked = true))
        save("3a-paid-brain", settings(free = false, checked = true))
        save(
            "3b-backup-picker",
            dialogOver(settings(free = false, checked = true), screens.modelPicker(false, Models.BACKUP_FREE, true, {}, {}, {})),
        )
        save("3c-costly-warning", dialogOver(settings(free = false, checked = true), screens.costly(Models.CLAUDE_OPUS, false, true, {}, {})))
        overlay("4a-free-busy") { it.notice("Free brain is busy", "Using your paid DeepSeek until it's back.") }
        overlay("4b-credit-out") { it.notice("OpenRouter credit ran out", "Carrying on with the free Google brain.") }
        overlay("4c-free-limit") {
            it.update(AgentStatus(
                Phase.ERROR, "Today's free limit is used",
                "Google resets it at 1:30 PM. Add a paid key to keep going now.", opensSettings = true,
            ))
        }
        assertTrue(File(out, "1b-brain-choice.png").exists())
    }

    /** The real Settings layout with the brain rows, as Settings fills it. */
    private fun settings(free: Boolean, checked: Boolean): View {
        val page = SettingsPage(kit) {}
        val setup = page.setup
        val models = page.models
        fun LinearLayout.put(row: View) = SettingsPage.put(kit, this, row)
        setup.put(kit.row("Accessibility", "On", lead = kit.setupMark(true)) {})
        setup.put(kit.row("Excluded apps", "Choose apps") {})
        setup.put(kit.row("Microphone", "Allowed", lead = kit.setupMark(true)) {})
        setup.put(kit.row(
            "AI brain", if (free) "Free \u00B7 Google" else "Paid \u00B7 OpenRouter", valueHex = BrainUi.LIME,
            sub = if (free && checked) "Key checked \u00B7 works" else null,
            badge = if (free && !checked) "New" else null, highlight = true,
        ) {})
        setup.put(kit.row("On-device speech", "On", lead = kit.setupMark(true)) {})
        if (free && checked) setup.addView(screens.readyCard())
        if (free) {
            page.modelLabel.text = "MODELS"
            models.put(kit.row("Google key", "Saved", valueHex = BrainUi.LIME) {})
            models.put(kit.row("When the free brain is busy", "Your paid DeepSeek V4.1 Flash") {})
        } else {
            page.modelLabel.text = "KEY FROM"
            screens.keyFrom(true, false, Brains.Source.OPENROUTER) {}.forEach { models.addView(it) }
            models.addView(kit.label("MODELS", 22))
            models.put(kit.row("Main", "DeepSeek V4.1 Flash", valueHex = BrainUi.LIME) {})
            models.put(kit.row("Backup", "Free Google brain", valueHex = BrainUi.LIME, highlight = true) {})
            models.put(kit.row("Google key", "Saved", valueHex = BrainUi.LIME) {})
        }
        models.put(kit.row("Speech language", "Auto: English and Telugu") {})
        return page.root
    }

    /** A dialog box over the dimmed page, 16 dp from each side, as the phone shows it. */
    private fun dialogOver(page: View, box: View): View = FrameLayout(context).apply {
        addView(page)
        addView(View(context).apply { setBackgroundColor(Color.parseColor("#99000000")) })
        addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            marginStart = ui.dp(16)
            marginEnd = ui.dp(16)
        })
    }

    /** The top bar over a plain light app, as during a task. */
    private fun overlay(name: String, show: (StatusOverlay) -> Unit) {
        val bar = StatusOverlay(context, onStop = {}, onCancel = {})
        bar.show()
        show(bar)
        val field = StatusOverlay::class.java.getDeclaredField("root").apply { isAccessible = true }
        val root = field.get(bar) as View
        (root.parent as? ViewGroup)?.removeView(root)
        val wm = context.getSystemService(android.view.WindowManager::class.java)
        try {
            wm.removeView(root)
        } catch (e: Exception) {
            // Already detached.
        }
        val page = FrameLayout(context).apply {
            setBackgroundColor(Color.WHITE)
            addView(root, FrameLayout.LayoutParams((ui.dp(411) * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = ui.dp(34)
            })
        }
        save(name, page)
    }

    private fun save(name: String, view: View) {
        val w = ui.dp(411)
        val h = ui.dp(891)
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.parseColor("#0B0C1A"))
        view.draw(canvas)
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
