package com.kasthuri.jarvis.phone

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

object PaymentApps {
    private fun prefs(context: Context) = context.getSharedPreferences("payment_apps", Context.MODE_PRIVATE)

    fun extra(context: Context): Set<String> = prefs(context).getStringSet("extra", emptySet()).orEmpty()

    fun save(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet("extra", packages.toSet()).apply()
    }

    /**
     * Apps that turn Jarvis off when they open: every app that answers UPI payment links, plus
     * installed apps whose name says they handle money (wallets, banks, brokers, crypto).
     */
    fun automatic(context: Context): Set<String> = automatic(context, names(context))

    /** The name of every app with an icon, by package. */
    private fun names(context: Context): Map<String, String> = try {
        val pm = context.packageManager
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .associate { it.activityInfo.packageName to it.loadLabel(pm)?.toString().orEmpty() }
    } catch (e: Exception) {
        // The UPI list and the known list still apply.
        emptyMap()
    }

    private fun automatic(context: Context, names: Map<String, String>): Set<String> {
        val pm = context.packageManager
        val found = pm.queryIntentActivities(
            Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay")), PackageManager.MATCH_ALL
        ).mapTo(mutableSetOf()) { it.activityInfo.packageName }
        names.filterValues(FinanceApps::looksFinancial).keys.let(found::addAll)
        return found
    }

    /** True when an app's name, as the phone shows it, says it handles money. */
    fun namedForMoney(context: Context, pkg: String): Boolean = try {
        val pm = context.packageManager
        pkg != context.packageName && FinanceApps.looksFinancial(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString())
    } catch (e: Exception) {
        false
    }

    fun policy(context: Context): PaymentPolicy {
        val names = names(context)
        return PaymentPolicy(automatic(context, names), extra(context), names)
    }
}
