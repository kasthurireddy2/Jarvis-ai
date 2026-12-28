package com.kasthuri.jarvis.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Settings with its sections, still empty. [SettingsActivity] and the screenshot tests fill the rows. */
class SettingsPage(private val kit: Kit, onBack: () -> Unit) {
    private val page = kit.page("Settings", onBack)
    val root: View get() = page.root
    val setup = section("SETUP", 70).second
    private val keys = section("MODELS", 40)
    val modelLabel: TextView = keys.first
    val models: LinearLayout = keys.second
    val assistant = section("ASSISTANT", 40).second
    /** One row between ASSISTANT and HELP, with everything about privacy behind it. */
    val privacy: LinearLayout = LinearLayout(kit.context).apply { orientation = LinearLayout.VERTICAL }.also { page.body.addView(it, kit.wide(40)) }
    val help = section("HELP", 40).second
    val version: TextView = kit.text("", 28, Kit.FAINT).apply { gravity = Gravity.CENTER }.also { page.body.addView(it, kit.wide(56)) }

    private fun section(title: String, top: Int): Pair<TextView, LinearLayout> {
        val label = kit.label(title, top)
        val rows = LinearLayout(kit.context).apply { orientation = LinearLayout.VERTICAL }
        page.body.addView(label)
        page.body.addView(rows, kit.wide())
        return label to rows
    }

    companion object {
        /** Adds a row under the ones already there, with the gap the pictures have. */
        fun put(kit: Kit, rows: LinearLayout, row: View) {
            (row.layoutParams as LinearLayout.LayoutParams).topMargin = if (rows.childCount == 0) 0 else kit.px(18)
            rows.addView(row)
        }

        fun privacyRow(kit: Kit, onClick: () -> Unit): View =
            kit.row("Privacy", "Read", sub = "What stays here and what's sent", lead = kit.leadMark(Mark.Kind.LOCK, Kit.LIME), onClick = onClick)

        /** Next to Accessibility, only while the phone may be blocking the switch. */
        fun restrictedRow(kit: Kit, toDo: Boolean, onClick: () -> Unit): View = kit.row(
            "Allow restricted settings", "See how", if (toDo) Kit.AMBER else Kit.SECONDARY,
            sub = "Only if your phone blocks the switch", lead = if (toDo) kit.setupMark(false) else null, onClick = onClick,
        )

        /** The deep blue Jarvis orb shown during a session. */
        fun toyRow(kit: Kit, on: Boolean, new: Boolean, onClick: () -> Unit): View =
            kit.row("Jarvis orb", if (on) "On" else "Off", if (on) Kit.LIME else Kit.SECONDARY, badge = "New".takeIf { new }, highlight = new, onClick = onClick)

        fun aboutToy(kit: Kit, on: Boolean, onOff: () -> Unit, onOn: () -> Unit): View = kit.dialogBox(
            "Jarvis orb",
            "A deep blue Jarvis orb stays on the screen while Jarvis runs. Its rings spin faster during a confirmation countdown. " +
                "Drag it anywhere.",
            emptyList(), if (on) "Turn off" else "Not now", if (on) "Keep it" else "Turn on", onOff, onOn,
        )

        /** The two rows for the name and the profile, first under ASSISTANT. "New" shows until each was opened once. */
        fun nameAndProfile(kit: Kit, rows: LinearLayout, wake: WakeState, newWake: Boolean, details: Int, newProfile: Boolean, onWake: () -> Unit, onProfile: () -> Unit) {
            val (value, hex) = when (wake) {
                WakeState.Off -> "Off" to Kit.SECONDARY
                WakeState.Unfinished -> "Finish setting up" to Kit.AMBER
                is WakeState.On -> wake.name to Kit.LIME
            }
            put(kit, rows, kit.row("Wake by name", value, hex, badge = "New".takeIf { newWake }, highlight = newWake, onClick = onWake))
            val saved = if (details == 0) "Empty" else if (details == 1) "1 detail" else "$details details"
            put(kit, rows, kit.row("Your profile", saved, badge = "New".takeIf { newProfile }, highlight = newProfile, onClick = onProfile))
        }
    }

    sealed interface WakeState {
        data object Off : WakeState
        data object Unfinished : WakeState
        class On(val name: String) : WakeState
    }
}
