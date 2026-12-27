package com.kasthuri.jarvis.ui

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.Toast
import com.kasthuri.jarvis.service.AccessRecord
import com.kasthuri.jarvis.service.RestrictedAccess

/**
 * The three steps that let Accessibility be switched on when Android blocks it for an app that was
 * installed from a file. Jarvis opens the two Android screens; the taps there are the user's.
 */
object RestrictedGuide {
    const val STEP_IN_OFF_DIALOG = "If your phone blocks the switch, open Jarvis's Settings and tap Allow restricted settings."

    fun box(kit: Kit, next: Int, onAccessibility: () -> Unit, onAppInfo: () -> Unit, onClose: () -> Unit): View = kit.dialogBox(
        "Allow restricted settings",
        "Android can block the Accessibility switch of an app you installed from a file. You can allow it in three steps.",
        listOf(
            kit.step(1, "Try the switch once", "Tap Jarvis in the list, even if it looks grey. If the switch turns on, you're done. If your phone blocks it, close the message and come back.",
                "Open Accessibility", next == 1, first = true, onAccessibility),
            kit.step(2, "Allow it in App info", "Tap the three dots at the top right, then Allow restricted settings. Your phone may ask for your PIN or fingerprint.",
                "Open App info", next == 2, first = false, onAppInfo),
            kit.step(3, "Turn the switch on", "Go back to Accessibility and switch Jarvis on.",
                "Open Accessibility", next == 3, first = false, onAccessibility),
            kit.infoCard(Mark.Kind.SHIELD, "Good to know", listOf(
                "No three dots, or no such line?" to "It shows only after your phone has blocked the switch once. Do step 1 first.",
                "Only you can allow it" to "Jarvis can't do this for you or see whether it's done. Allow it only if you got Jarvis from its GitHub page.",
                "After an update" to "Your phone may block the switch again. The same steps help.",
            ), Kit.Tone.OUT).apply { layoutParams = kit.wide(44) },
        ),
        no = "Close", yes = null, onNo = onClose, onYes = onClose, long = true,
    )

    /**
     * Shows the steps, also while the switch is on. Back from Android's settings, it lights the next
     * one, or closes when the switch has just been turned on.
     */
    fun show(activity: Activity, onClosed: () -> Unit = {}) {
        val kit = Kit(activity)
        var dialog: Dialog? = null
        var drawn = -1
        var on = true
        val holder = object : FrameLayout(activity) {
            fun draw() {
                val facts = AccessRecord.restricted(activity)
                val turnedOn = facts.switchOn && !on
                on = facts.switchOn
                if (turnedOn) {
                    // Android is still telling this window about the focus. Taking it away now would crash.
                    post { dialog?.dismiss() }
                    return
                }
                val next = RestrictedAccess.next(facts)
                if (next == drawn) return
                drawn = next
                removeAllViews()
                addView(
                    box(kit, next, { openAccessibility(activity) }, { openAppInfo(activity) }, { dialog?.dismiss() }),
                    LayoutParams(MATCH_PARENT, WRAP_CONTENT),
                )
            }

            override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
                super.onWindowFocusChanged(hasWindowFocus)
                if (hasWindowFocus) draw()
            }
        }
        holder.draw()
        dialog = kit.show(holder, long = true)
        dialog?.setOnDismissListener { onClosed() }
    }

    /** Android's list of Accessibility services. Android gives an app no way to open its own entry. */
    fun openAccessibility(activity: Activity) {
        // Only a visit with the switch off is a try that the phone can refuse.
        if (!AccessRecord.switchOn(activity)) AccessRecord.tried(activity)
        try {
            activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (e: Exception) {
            Toast.makeText(activity, "Open Settings > Accessibility on your phone", Toast.LENGTH_LONG).show()
        }
    }

    /** Jarvis's own App info. Its menu has Allow restricted settings. */
    private fun openAppInfo(activity: Activity) {
        if (!AccessRecord.switchOn(activity)) AccessRecord.openedInfo(activity)
        try {
            activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))
            )
        } catch (e: Exception) {
            Toast.makeText(activity, "Open Settings > Apps > Jarvis on your phone", Toast.LENGTH_LONG).show()
        }
    }
}
