package com.kasthuri.jarvis.phone

import com.kasthuri.jarvis.agent.Words

/**
 * Apps whose whole job is money: wallets, banks, brokers, crypto exchanges and payment apps that
 * don't register for UPI links, so the UPI check alone misses them (Binance, Amazon Pay and the
 * like). Jarvis treats them like UPI apps and turns its access off when they open. It only adds
 * apps; it never takes one out of the protected set.
 */
object FinanceApps {

    /** Well-known packages. Names an app's label check could miss go here. */
    val known: Set<String> = setOf(
        // Crypto exchanges and wallets
        "com.binance.dev", "com.coinbase.android", "com.wallet.crypto.trustapp", "io.metamask",
        "com.bybit.app", "com.kubi.kucoin", "com.wrx.wazirx",
        // Brokers and investing
        "com.zerodha.kite3", "com.nextbillion.groww", "com.msf.angelmobile", "com.paytmmoney",
        // Wallets, cards and payment apps
        "com.paypal.android.p2pmobile", "com.naviapp", "indwin.c3.shareapp", "money.jupiter",
        "com.epifi.paisa", "money.super.payments", "com.google.android.apps.walletnfcrel",
        "com.samsung.android.spay",
        // Banks
        "com.msf.kbank.mobile", "com.bankofbaroda.mconnect", "com.csam.icici.bank.imobile",
        "com.sbi.lotusintouch", "com.sbi.SBIFreedomPlus", "com.snapwork.hdfc", "com.hdfcbank.payzapp",
        "com.axis.mobile", "com.idfcfirstbank.optimus",
    )

    /** Whole words in an app's name that mean money (an app called "… Pay", "… Bank", "… Wallet"). */
    private val nameWords = setOf(
        "pay", "bank", "banking", "wallet", "upi", "crypto", "bitcoin", "exchange", "trading", "trade",
        "stocks", "broker", "invest", "investing", "mutual", "finance", "loan", "loans", "credit",
        "netbanking", "paypal", "binance",
    )

    /** Parts of a joined-up name that mean money ("CoinDCX", "PayZapp", "BHIM"). */
    private val nameParts = listOf("bank", "wallet", "crypto", "coin", "bitcoin", "bhim", "payzapp", "netbank")

    /** Payment and money apps by the name people say, joined up and in lower case ("PhonePe", "G Pay"). */
    private val spokenNames = setOf(
        "phonepe", "phonepay", "paytm", "gpay", "googlepay", "bhim", "bhimupi", "cred", "mobikwik", "freecharge",
        "amazonpay", "payzapp", "navi", "supermoney", "jupiter", "fimoney", "groww", "zerodha", "kite", "upstox",
        "binance", "coinbase", "coindcx", "wazirx", "paypal", "imobile", "yono", "googlewallet", "samsungwallet",
    )

    /**
     * True when the name of an app the model wants to open is a payment or money app. Jarvis never
     * opens those: paying is the user's to do. This only refuses the opening; when such an app opens
     * any other way, Jarvis still turns its access off as before.
     */
    fun paymentAppName(name: String?): Boolean {
        val text = name?.trim().orEmpty()
        if (text.isEmpty()) return false
        val joined = text.lowercase().filter { it.isLetterOrDigit() }
        return joined in spokenNames || looksFinancial(text)
    }

    /** True when an app's name says it handles money. */
    fun looksFinancial(label: String?): Boolean {
        val text = label?.trim().orEmpty()
        if (text.isEmpty()) return false
        val words = Words.of(text)
        if (words.any { it in nameWords }) return true
        val joined = text.lowercase()
        return nameParts.any { joined.contains(it) }
    }
}
