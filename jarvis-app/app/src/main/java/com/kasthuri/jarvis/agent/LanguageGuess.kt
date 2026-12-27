package com.kasthuri.jarvis.agent

/**
 * Phones that can't switch speech languages by themselves listen in one language at a time.
 * Auto starts in English and moves to Telugu once a sentence has Telugu words in it, and back
 * to English once a sentence heard as Telugu is really English words written in Telugu letters
 * ("వై డిడ్ యు" for "why did you").
 */
object LanguageGuess {

    /** Common Telugu words, loosely in Latin letters (see [Telugu.loose]), that aren't English. */
    private val telugu = setOf(
        "nenu", "nuvu", "meru", "memu", "manam", "naku", "neku", "meku", "mana", "vaalu", "valu",
        "emi", "enti", "emiti", "ela", "ekada", "epudu", "enduku", "evaru", "entha", "enta",
        "cheyi", "chey", "cheyu", "cheyandi", "chesi", "chesey", "cheyali", "chepu", "chepandi",
        "chudu", "chupinchu", "chupi", "petu", "petandi", "ivu", "ivandi", "tiyi", "teyi",
        "velu", "veli", "randi", "ledu", "undi", "unadi", "unanu", "unavu", "kavali", "kadu",
        "avunu", "sare", "inka", "kuda", "mariyu", "oka", "konchem", "chala", "baga", "bagundi",
        "ayindi", "aindi", "aipoyindi", "poyi", "vadu", "agu", "apu", "loki", "lo", "ki", "ni",
        "nu", "ga", "anni", "anta", "antha", "ipudu", "tarvata", "taruvata", "apudu", "ikada",
        "akada", "idi", "adi", "idhi", "adhi", "deni", "dani", "vachi", "vastanu", "telusa",
        "matladu", "pampu", "kotu", "teruvu", "teravu", "vetuku", "ra", "andi",
    )

    fun teluguWords(text: String): Int = Telugu.words(text).count { it in telugu }

    /** The language to listen in next, after hearing [text] while listening in [current]; null to stay. */
    fun next(current: String, text: String): String? {
        val words = Telugu.words(text)
        if (words.size < 2) return null
        val te = teluguWords(text)
        return when (current) {
            SpeechLanguage.TELUGU ->
                if (Telugu.has(text) && te == 0 && words.size >= 3) SpeechLanguage.ENGLISH_INDIA else null
            else ->
                if (Telugu.has(text) || (te >= 1 && te * 4 >= words.size)) SpeechLanguage.TELUGU else null
        }
    }
}
