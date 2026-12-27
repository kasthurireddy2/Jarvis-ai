package com.kasthuri.jarvis.service

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * Remembers when Jarvis's Accessibility switch was turned on, and why Jarvis turned it off
 * itself, so the app can explain a switch that's off instead of looking broken. Kept on the phone
 * only. It never changes when or whether Jarvis turns itself off.
 */
object AccessRecord {
    private const val CONNECTED_AT = "connected_at"
    private const val UNBOUND_AT = "unbound_at"
    private const val SELF_OFF_AT = "self_off_at"
    private const val SELF_OFF_WHY = "self_off_why"
    private const val SELF_OFF_APP = "self_off_app"
    private const val SELF_OFF_SEEN = "self_off_seen"
    private const val LAST_KIND = "last_kind"
    private const val LAST_AT = "last_at"
    private const val OFF_SEEN_AT = "off_seen_at"
    private const val TURNED_ON_AT = "turned_on_at"
    private const val TRIED_AT = "tried_at"
    private const val INFO_AT = "info_at"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("access_record", Context.MODE_PRIVATE)

    /** The service was connected: the switch is on. */
    fun connected(context: Context) {
        val now = System.currentTimeMillis()
        val p = prefs(context)
        val edit = p.edit().putLong(CONNECTED_AT, now)
        // Android also reconnects a switch that stayed on, after an update for example. Only a switch
        // that was off since the last install and is on now shows that nothing blocks it.
        val off = maxOf(p.getLong(OFF_SEEN_AT, 0L), p.getLong(SELF_OFF_AT, 0L))
        if (off > 0L && off >= installedAt(context)) edit.putLong(TURNED_ON_AT, now)
        edit.apply()
    }

    /** Android started Jarvis again because it had just died from an error. Ask before [connected]. */
    fun brokeJustNow(context: Context): Boolean {
        val p = prefs(context)
        return OffReason.brokeJustNow(p.getLong(CONNECTED_AT, 0L), p.getLong(SELF_OFF_AT, 0L), System.currentTimeMillis(), exits(context))
    }

    /** Jarvis is sending the user to Android's Accessibility settings. */
    fun tried(context: Context) = prefs(context).edit().putLong(TRIED_AT, System.currentTimeMillis()).apply()

    /** Jarvis is sending the user to its App info, to allow restricted settings. */
    fun openedInfo(context: Context) = prefs(context).edit().putLong(INFO_AT, System.currentTimeMillis()).apply()

    private fun installedAt(context: Context): Long = try {
        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    } catch (e: Exception) {
        0L
    }

    /** How this copy of Jarvis was installed, as the installer told Android. */
    private fun source(context: Context): Int = try {
        if (Build.VERSION.SDK_INT < RestrictedAccess.FIRST_SDK) RestrictedAccess.UNKNOWN
        else context.packageManager.getInstallSourceInfo(context.packageName).packageSource
    } catch (e: Exception) {
        RestrictedAccess.UNKNOWN
    }

    /** What is known about Android's block on apps installed from a file. Also notes a switch that is off. */
    fun restricted(context: Context): RestrictedAccess.Facts {
        val p = prefs(context)
        val on = switchOn(context)
        val installed = installedAt(context)
        if (!on && p.getLong(OFF_SEEN_AT, 0L) <= installed) p.edit().putLong(OFF_SEEN_AT, System.currentTimeMillis()).apply()
        return RestrictedAccess.Facts(
            sdk = Build.VERSION.SDK_INT,
            source = source(context),
            installedAt = installed,
            switchOn = on,
            turnedOnAt = p.getLong(TURNED_ON_AT, 0L),
            triedAt = p.getLong(TRIED_AT, 0L),
            infoAt = p.getLong(INFO_AT, 0L),
        )
    }

    /** Android let go of the service while Jarvis kept running. */
    fun unbound(context: Context) {
        val now = System.currentTimeMillis()
        val edit = prefs(context).edit().putLong(UNBOUND_AT, now)
        // After an update Android lets go and connects again while the switch stays on.
        if (!switchOn(context)) edit.putLong(OFF_SEEN_AT, now)
        edit.apply()
    }

    /** Jarvis is about to turn its own access off. Written at once, before the switch-off. */
    fun selfOff(context: Context, why: OffReason.SelfOffWhy, app: String, seen: String = "") {
        prefs(context).edit()
            .putLong(SELF_OFF_AT, System.currentTimeMillis())
            .putString(SELF_OFF_WHY, why.name)
            .putString(SELF_OFF_APP, app)
            .putString(SELF_OFF_SEEN, seen)
            .commit()
    }

    /** True when Jarvis's service is in Android's list of switched-on accessibility services. */
    fun switchOn(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val mine = ComponentName(context, JarvisService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it.trim()) == mine }
    }

    /**
     * The apps whose Accessibility switch Android has on, straight from the setting that payment apps
     * can read too. Only names, and only for the report the user copies.
     */
    fun servicesOn(context: Context): List<String> =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').mapNotNull { ComponentName.unflattenFromString(it.trim())?.packageName }.distinct().map { pkg ->
                val name = runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)) }.toString() }.getOrNull()
                if (name == null || name == pkg) pkg else "$name ($pkg)"
            }

    /** Android's own record of how Jarvis's process ended lately (Android 11+). */
    fun exits(context: Context): List<OffReason.Exit> = try {
        context.getSystemService(ActivityManager::class.java)
            ?.getHistoricalProcessExitReasons(context.packageName, 0, 10)
            .orEmpty()
            .map { OffReason.Exit(it.timestamp, it.reason, it.description, it.status) }
    } catch (e: Exception) {
        emptyList()
    }

    /** Why the switch is off, or null when it's on or there's nothing to explain. */
    fun explain(context: Context): OffReason.Explanation? {
        if (switchOn(context)) return null
        val found = explainRecorded(context) ?: return null
        prefs(context).edit().putString(LAST_KIND, found.kind).putLong(LAST_AT, System.currentTimeMillis()).apply()
        return found
    }

    private fun explainRecorded(context: Context): OffReason.Explanation? {
        val p = prefs(context)
        val selfOff = p.getString(SELF_OFF_WHY, null)
            ?.let { runCatching { OffReason.SelfOffWhy.valueOf(it) }.getOrNull() }
            ?.let { OffReason.SelfOff(p.getLong(SELF_OFF_AT, 0L), it, p.getString(SELF_OFF_APP, null) ?: "a payment app", p.getString(SELF_OFF_SEEN, null).orEmpty()) }
        return OffReason.explain(p.getLong(CONNECTED_AT, 0L), selfOff, p.getLong(UNBOUND_AT, 0L), exits(context))
    }

    fun batteryUnrestricted(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    /** The last explained switch-off, like "force stopped, 2 h ago", or null. */
    private fun lastOff(context: Context): String? {
        val p = prefs(context)
        val kind = p.getString(LAST_KIND, null) ?: return null
        val minutes = ((System.currentTimeMillis() - p.getLong(LAST_AT, 0L)) / 60_000L).coerceAtLeast(0L)
        return "$kind, ${KeepOn.ago(minutes)}"
    }

    fun report(context: Context): String {
        val on = switchOn(context)
        val version = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
        } catch (e: Exception) {
            "?"
        }
        return KeepOn.report(
            appVersion = version,
            maker = Build.MANUFACTURER,
            model = Build.MODEL,
            android = Build.VERSION.RELEASE,
            sdk = Build.VERSION.SDK_INT,
            batteryUnrestricted = batteryUnrestricted(context),
            switchOn = on,
            running = JarvisService.instance != null,
            servicesOn = servicesOn(context),
            restricted = RestrictedAccess.line(restricted(context)),
            lastOff = if (on) lastOff(context) else explain(context)?.kind,
            exits = exits(context),
            now = System.currentTimeMillis(),
        )
    }
}
