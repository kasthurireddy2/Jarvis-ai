package com.kasthuri.jarvis.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.kasthuri.jarvis.service.AccessRecord
import com.kasthuri.jarvis.service.KeepOn
import com.kasthuri.jarvis.service.OffReason
import com.kasthuri.jarvis.service.RestrictedAccess

/** Says why Accessibility is off, and how to stop the phone from closing Jarvis fully. */
object KeepOnDialog {

    /** Why the switch is off, with a button to turn it back on. Adds the phone steps when they help. */
    fun showOff(activity: Activity, reason: OffReason.Explanation) {
        val blocked = RestrictedAccess.mayBlock(AccessRecord.restricted(activity))
        val message = RichHelp(activity)
            .heading("What happened").para(reason.happened)
            .heading("What to do").steps(reason.todo + if (blocked) listOf(RestrictedGuide.STEP_IN_OFF_DIALOG) else emptyList())
            .build()
        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle("Jarvis's access is off")
            .setMessage(message)
            .setPositiveButton("Turn it on") { _, _ -> RestrictedGuide.openAccessibility(activity) }
            .setNegativeButton("Close", null)
        if (reason.phoneClosedIt) builder.setNeutralButton("Keep it on") { _, _ -> showSteps(activity) }
        builder.show()
    }

    /** The steps for this phone's maker, the battery state, and a report the user can copy. */
    fun showSteps(activity: Activity) {
        val maker = Build.MANUFACTURER.ifBlank { Build.BRAND }
        val unrestricted = AccessRecord.batteryUnrestricted(activity)
        val message = RichHelp(activity)
            .heading("Why it turns off").para(KeepOn.WHY)
            .heading(KeepOn.phoneHeading(maker)).steps(KeepOn.steps(maker, batteryDone = unrestricted))
            .heading("Battery").para(KeepOn.batteryLine(unrestricted))
            .space().para(KeepOn.NOTE)
            .build()
        MaterialAlertDialogBuilder(activity)
            .setTitle("Keep Jarvis on")
            .setMessage(message)
            .setPositiveButton("Open settings") { _, _ -> chooseSetting(activity) }
            .setNeutralButton("Copy report") { _, _ -> copyReport(activity) }
            .setNegativeButton("Close", null)
            .show()
    }

    /** The settings that keep Jarvis running on this phone, each opened directly where it can be. */
    private fun chooseSetting(activity: Activity) {
        val family = KeepOn.family(Build.MANUFACTURER.ifBlank { Build.BRAND })
        val choices = buildList<Pair<String, () -> Unit>> {
            if (!AccessRecord.batteryUnrestricted(activity)) add("Allow in the background (battery)" to { askBattery(activity) })
            if (KeepOn.autostartScreens(family).isNotEmpty()) add("Autostart" to { openAutostart(activity, family) })
            add("Jarvis's app info" to { openAppInfo(activity) })
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("Open which setting?")
            .setItems(choices.map { it.first }.toTypedArray()) { _, i -> choices[i].second() }
            .setNegativeButton("Close", null)
            .show()
    }

    /** Android's own prompt to leave Jarvis out of battery saving. */
    private fun askBattery(activity: Activity) {
        try {
            activity.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${activity.packageName}"))
            )
        } catch (e: Exception) {
            openAppInfo(activity)
        }
    }

    private fun openAutostart(activity: Activity, family: KeepOn.Family) {
        for ((pkg, cls) in KeepOn.autostartScreens(family)) {
            try {
                activity.startActivity(Intent().setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
                // Not on this phone's version; try the next.
            }
        }
        Toast.makeText(activity, "Find Autostart in Jarvis's app info", Toast.LENGTH_LONG).show()
        openAppInfo(activity)
    }

    private fun openAppInfo(activity: Activity) {
        try {
            activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))
            )
        } catch (e: Exception) {
            Toast.makeText(activity, "Open Settings > Apps > Jarvis on your phone", Toast.LENGTH_LONG).show()
        }
    }

    private fun copyReport(activity: Activity) {
        val report = AccessRecord.report(activity)
        activity.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("Jarvis report", report))
        Toast.makeText(activity, "Report copied. Paste it in your message or GitHub issue.", Toast.LENGTH_LONG).show()
    }
}
