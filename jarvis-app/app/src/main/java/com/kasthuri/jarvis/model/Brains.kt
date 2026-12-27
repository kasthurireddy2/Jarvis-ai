package com.kasthuri.jarvis.model

/**
 * Which models think, in which order.
 *
 * Free brain: Google's free model on the user's own Google key thinks. If they also saved a paid
 * key, their paid main model is the backup, for when Google is busy or the free limit is used up.
 *
 * Paid brain: their paid main model thinks, through OpenRouter or DeepSeek's own API. The backup is
 * what they chose: the free Google brain ([Models.BACKUP_FREE], the default, used only when a Google
 * key is saved), none ([Models.BACKUP_NONE]), or another OpenRouter model.
 *
 * A brain whose key is missing gives way to one whose key is there. Two models never answer the
 * same step at once here, because a race on paid models doubles the bill.
 */
object Brains {
    data class Brain(val model: String, val provider: Provider)
    data class Pick(val main: Brain, val backup: Brain?, val race: Boolean) {
        /** Main and backup draw on the same paid account, so the backup can't help when its credit runs out. */
        val sharesCredit: Boolean get() = backup != null && backup.provider == main.provider && main.provider != Provider.GEMINI
    }

    enum class Mode { FREE, PAID }
    enum class Source { OPENROUTER, DEEPSEEK }

    data class Keys(val openRouter: String = "", val deepSeek: String = "", val google: String = "")

    fun choose(mode: Mode, source: Source, keys: Keys, primary: String, fallback: String, freeModel: String): Pick? {
        val free = if (keys.google.isBlank()) null else Brain(freeModel, Provider.GEMINI)
        val paidMain = paidMain(source, keys, primary)
        return when {
            mode == Mode.FREE && free != null -> Pick(free, paidMain, race = false)
            paidMain != null -> Pick(paidMain, paidBackup(fallback, paidMain, keys, free), race = false)
            else -> free?.let { Pick(it, null, race = false) }
        }
    }

    /** The paid main model, through the key the user picked, or the other paid key when that one is missing. */
    private fun paidMain(source: Source, keys: Keys, primary: String): Brain? {
        val viaOpenRouter = if (keys.openRouter.isBlank()) null else Brain(primary, Provider.OPENROUTER)
        val viaDeepSeek = if (keys.deepSeek.isBlank()) null else Brain(Models.DEEPSEEK_DIRECT, Provider.DEEPSEEK)
        return if (source == Source.DEEPSEEK) viaDeepSeek ?: viaOpenRouter else viaOpenRouter ?: viaDeepSeek
    }

    private fun paidBackup(fallback: String, main: Brain, keys: Keys, free: Brain?): Brain? = when {
        fallback == Models.BACKUP_NONE -> null
        fallback.isBlank() || fallback == Models.BACKUP_FREE -> free
        fallback == main.model -> free
        keys.openRouter.isNotBlank() -> Brain(fallback, Provider.OPENROUTER)
        else -> free
    }

    /** The older way of choosing, for callers that only know an OpenRouter key and a Google key. */
    fun pick(openRouterKey: String, freeKey: String, primary: String, fallback: String, freeModel: String): Pick? =
        choose(Mode.PAID, Source.OPENROUTER, Keys(openRouter = openRouterKey, google = freeKey), primary, fallback, freeModel)
}
