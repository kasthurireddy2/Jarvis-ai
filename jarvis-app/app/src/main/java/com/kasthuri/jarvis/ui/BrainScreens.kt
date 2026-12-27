package com.kasthuri.jarvis.ui

import android.view.View
import android.widget.LinearLayout
import com.kasthuri.jarvis.model.Brains
import com.kasthuri.jarvis.model.Models
import com.kasthuri.jarvis.ui.BrainUi.ButtonStyle
import com.kasthuri.jarvis.ui.BrainUi.Chip
import com.kasthuri.jarvis.ui.BrainUi.Tone

/**
 * The AI brain screens from the approved mockups, built from [BrainUi]. Each returns a dialog's box
 * (or rows) and only calls back; Settings decides what to save. The screenshot test builds the same
 * boxes, so they can be held up against the mockups.
 */
class BrainScreens(private val ui: BrainUi) {

    /** Mockup 1: Free or Paid, as two cards. OK applies the card that is chosen. */
    fun brainChoice(freeChosen: Boolean, onCancel: () -> Unit, onOk: (free: Boolean) -> Unit): LinearLayout {
        var free = freeChosen
        val cards = LinearLayout(ui.context).apply { orientation = LinearLayout.VERTICAL }
        fun draw() {
            cards.removeAllViews()
            cards.addView(
                ui.option(
                    "Free", "Google Gemini Flash-Lite with your own free Google key.",
                    listOf(Chip("Free", Tone.LIME), Chip("About 1 second a step", Tone.NEUTRAL)),
                    "Google sets a daily free limit. Google may use what's sent to improve its products.",
                    selected = free,
                ) { free = true; draw() }
            )
            cards.addView(
                ui.option(
                    "Paid", "DeepSeek, with your OpenRouter or DeepSeek key.",
                    listOf(Chip("Most accurate", Tone.LIME), Chip("About 1,000 tasks per \$1", Tone.AMBER)),
                    "You pay per task. Pick the backup on the next screen.",
                    selected = !free,
                ) { free = false; draw() }
            )
        }
        draw()
        return ui.box(
            "AI brain", "The brain reads your screen and decides each tap.", listOf(cards),
            ui.buttons(
                ui.button("Cancel", ButtonStyle.TEXT) { onCancel() },
                ui.button("OK", ButtonStyle.TEXT) { onOk(free) },
            ),
        )
    }

    /** Mockup 2: the three steps to a free Google key, the key box and the privacy note. */
    fun freeKey(
        savedNote: String?,
        onOpenStudio: () -> Unit,
        onCancel: () -> Unit,
        onRemove: (() -> Unit)?,
        onTurnOn: (String) -> Unit,
    ): LinearLayout {
        val (keyRow, field) = ui.keyField("AQ.\u2026 or AIza\u2026")
        val body = mutableListOf<View>(
            ui.step(1, "Tap Open Google AI Studio below and sign in."),
            ui.step(2, "Tap Get API key, then Create API key."),
            ui.step(3, "Tap Copy, come back here and tap Paste."),
            ui.wideButton("Open Google AI Studio", ButtonStyle.TONAL, top = 6) { onOpenStudio() },
            keyRow,
        )
        if (savedNote != null) body.add(ui.text(savedNote, 12f, BrainUi.MUTED).apply { setPadding(ui.dp(4), 0, 0, ui.dp(10)) })
        body.add(
            ui.note(
                "On Google's free plan, Google may use what's sent, like your commands and what's on screen, " +
                    "to improve its products, and people may read it.",
                Tone.AMBER,
            )
        )
        val buttons = mutableListOf<View>()
        if (onRemove != null) buttons.add(ui.button("Remove key", ButtonStyle.TEXT) { onRemove() })
        buttons.add(ui.button("Cancel", ButtonStyle.TEXT) { onCancel() })
        buttons.add(ui.button("Turn on", ButtonStyle.FILLED) { onTurnOn(field.text.toString()) })
        return ui.box(
            "Free Google brain", "You need a Google account. No card, no payment.", body,
            ui.buttons(*buttons.toTypedArray()),
        )
    }

    /** A paid key (OpenRouter or DeepSeek): where to get it, the box, and Save. */
    fun paidKey(
        title: String,
        help: String,
        hint: String,
        savedNote: String?,
        onCancel: () -> Unit,
        onRemove: (() -> Unit)?,
        onSave: (String) -> Unit,
    ): LinearLayout {
        val (keyRow, field) = ui.keyField(hint)
        val body = mutableListOf<View>(ui.text(help, 14f, BrainUi.TEXT), keyRow)
        if (savedNote != null) body.add(ui.text(savedNote, 12f, BrainUi.MUTED).apply { setPadding(ui.dp(4), 0, 0, ui.dp(4)) })
        val buttons = mutableListOf<View>()
        if (onRemove != null) buttons.add(ui.button("Remove", ButtonStyle.TEXT) { onRemove() })
        buttons.add(ui.button("Cancel", ButtonStyle.TEXT) { onCancel() })
        buttons.add(ui.button("Save", ButtonStyle.FILLED) { onSave(field.text.toString()) })
        return ui.box(title, null, body, ui.buttons(*buttons.toTypedArray()))
    }

    /** Mockup 3, left: where the paid key comes from, as two small cards. */
    fun keyFrom(openRouterSaved: Boolean, deepSeekSaved: Boolean, current: Brains.Source, onPick: (Brains.Source) -> Unit): List<View> = listOf(
        ui.option(
            "OpenRouter", (if (openRouterSaved) "Saved" else "Add your key") + " \u00B7 cheapest route",
            listOf(Chip("About 1,000 tasks per \$1", Tone.LIME)), null,
            selected = current == Brains.Source.OPENROUTER, small = true,
        ) { onPick(Brains.Source.OPENROUTER) },
        ui.option(
            "DeepSeek", (if (deepSeekSaved) "Saved \u00B7 " else "") + "Key from platform.deepseek.com",
            listOf(Chip("Several hundred tasks per \$1", Tone.AMBER)), null,
            selected = current == Brains.Source.DEEPSEEK, small = true,
        ) { onPick(Brains.Source.DEEPSEEK) },
    )

    /** Mockup 3, middle: the main or backup model, each with what it costs next to DeepSeek. */
    fun modelPicker(
        main: Boolean,
        current: String,
        googleKey: Boolean,
        onPick: (String) -> Unit,
        onCustom: () -> Unit,
        onCancel: () -> Unit,
    ): LinearLayout {
        val ids = (if (main) emptyList() else listOf(Models.BACKUP_FREE, Models.BACKUP_NONE)) + Names.modelIds
        val body = mutableListOf<View>()
        ids.forEach { id ->
            val chip: Chip?
            val note: String?
            when (id) {
                Models.BACKUP_FREE -> {
                    chip = if (googleKey) Chip("Free \u00B7 uses your Google key", Tone.LIME) else Chip("Needs a free Google key", Tone.NEUTRAL)
                    note = "No credit used"
                }
                Models.BACKUP_NONE -> {
                    chip = null
                    note = "If the main model fails, Jarvis stops and says why"
                }
                else -> {
                    chip = Names.costChip(id)
                    note = Names.costNote(id)
                }
            }
            body.add(ui.modelOption(Names.model(id), chip, note, selected = id == current) { onPick(id) })
        }
        val custom = current.isNotBlank() && current !in ids
        body.add(
            ui.modelOption(
                "Custom model ID\u2026", null,
                if (custom) "Now: ${current.substringAfter('/')}" else "Any OpenRouter model that accepts images",
                selected = custom,
            ) { onCustom() }
        )
        body.add(ui.text("Rough figures for a 4-step task, from OpenRouter's prices on Dec 24.", 12f, BrainUi.MUTED).apply {
            setPadding(0, ui.dp(10), 0, 0)
        })
        return ui.box(
            if (main) "Main model" else "Backup model",
            if (main) "Thinks for every step of a task." else "Used only when the main model fails or is busy.",
            body,
            ui.buttons(ui.button("Cancel", ButtonStyle.TEXT) { onCancel() }),
        )
    }

    /** Mockup 3, right: a costly model asks once, and the safe choice is the big button. */
    fun costly(id: String, main: Boolean, sharesCredit: Boolean, onKeep: () -> Unit, onUse: () -> Unit): LinearLayout {
        val body = mutableListOf<View>(ui.text(Names.costWarning(id), 15f, BrainUi.TEXT))
        if (sharesCredit) body.add(ui.text("Main and backup share the same credit.", 13f, BrainUi.MUTED).apply { setPadding(0, ui.dp(22), 0, 0) })
        body.add(ui.wideButton(if (main) "Keep DeepSeek" else "Keep the free backup", ButtonStyle.FILLED, top = 24) { onKeep() })
        body.add(ui.wideButton("Use ${Names.model(id)}", ButtonStyle.TONAL, top = 12) { onUse() })
        return ui.box("Use a costly model?", null, body, null, icon = ui.warningMark())
    }

    /** Mockup 2, right: shown under the rows once Google has accepted the key. */
    fun readyCard(): View = ui.note(
        "Jarvis checked the key with Google, and Google accepted it, so the free brain is ready to use.",
        Tone.LIME, title = "Free brain is ready",
    )
}

