package com.kasthuri.jarvis.model

/** What Jarvis says, once, when another brain takes over, in the language of the task at hand. */
object BrainSwitch {
    fun message(brains: Brains.Pick, why: String, telugu: Boolean = false): String? {
        val backup = brains.backup ?: return null
        if (telugu) return teluguMessage(brains, backup, why)
        val mainFree = brains.main.provider == Provider.GEMINI
        val backupFree = backup.provider == Provider.GEMINI
        return when {
            mainFree && why.contains("today's free", ignoreCase = true) ->
                "Today's free Google limit is used, so I'm using your paid ${paidName(backup)} for now."
            mainFree -> "The free brain is busy, so I'm using your paid ${paidName(backup)} for now."
            backupFree && why.contains("credits are too low") ->
                "Your ${brains.main.provider.label} credit ran out, so I'm carrying on with the free Google brain."
            backupFree -> "Your paid brain isn't answering, so I'm using the free Google brain for now."
            else -> "Your main model isn't answering, so I'm using your backup."
        }
    }

    private fun teluguMessage(brains: Brains.Pick, backup: Brains.Brain, why: String): String {
        val mainFree = brains.main.provider == Provider.GEMINI
        val backupFree = backup.provider == Provider.GEMINI
        return when {
            mainFree && why.contains("today's free", ignoreCase = true) ->
                "ఈరోజు ఉచిత Google లిమిట్ అయిపోయింది, అందుకే ఇప్పుడు మీ ${paidName(backup)} వాడుతున్నాను."
            mainFree -> "ఉచిత Google AI బిజీగా ఉంది, అందుకే ఇప్పుడు మీ ${paidName(backup)} వాడుతున్నాను."
            backupFree && why.contains("credits are too low") ->
                "మీ ${brains.main.provider.label} క్రెడిట్ అయిపోయింది, అందుకే ఉచిత Google AI వాడుతున్నాను."
            backupFree -> "మీ paid AI జవాబు ఇవ్వడం లేదు, అందుకే ఉచిత Google AI వాడుతున్నాను."
            else -> "మీ మెయిన్ AI జవాబు ఇవ్వడం లేదు, అందుకే బ్యాకప్ AI వాడుతున్నాను."
        }
    }

    /** The backup's account ran out of credit, so the main brain carries on alone. */
    fun backMessage(brains: Brains.Pick, telugu: Boolean = false): String? {
        val backup = brains.backup ?: return null
        val name = paidName(backup)
        val main = mainName(brains.main, telugu)
        return if (telugu) "మీ $name క్రెడిట్ అయిపోయింది, అందుకే మళ్లీ $main వాడుతున్నాను."
        else "Your $name has no credit left, so I'm back on $main."
    }

    fun backNotice(brains: Brains.Pick, telugu: Boolean = false): Notice? {
        val backup = brains.backup ?: return null
        val name = paidName(backup)
        val main = mainName(brains.main, telugu)
        return if (telugu) Notice("$name క్రెడిట్ అయిపోయింది", "మళ్లీ $main వాడుతున్నాను.")
        else Notice("$name has no credit left", "Back on $main.")
    }

    private fun mainName(b: Brains.Brain, telugu: Boolean) = when {
        b.provider != Provider.GEMINI -> paidName(b)
        telugu -> "ఉచిత Google AI"
        else -> "the free Google brain"
    }

    /** The few words on the top bar for the same switch, as a title and a line under it. */
    data class Notice(val title: String, val detail: String)

    fun notice(brains: Brains.Pick, why: String, telugu: Boolean = false): Notice? {
        val backup = brains.backup ?: return null
        if (telugu) {
            // The bar shows what is spoken: why, and which brain carries on.
            val (title, detail) = teluguMessage(brains, backup, why).split(", అందుకే ", limit = 2)
            return Notice(title, detail)
        }
        val mainFree = brains.main.provider == Provider.GEMINI
        val backupFree = backup.provider == Provider.GEMINI
        return when {
            mainFree && why.contains("today's free", ignoreCase = true) ->
                Notice("Today's free limit is used", "Using your paid ${paidName(backup)} until Google resets it.")
            mainFree -> Notice("Free brain is busy", "Using your paid ${paidName(backup)} until it's back.")
            backupFree && why.contains("credits are too low") ->
                Notice("${brains.main.provider.label} credit ran out", "Carrying on with the free Google brain.")
            backupFree -> Notice("Your paid brain isn't answering", "Using the free Google brain for now.")
            else -> Notice("Main model isn't answering", "Using your backup for now.")
        }
    }

    private fun paidName(b: Brains.Brain): String =
        if (b.model.contains("deepseek", ignoreCase = true)) "DeepSeek" else b.model.substringAfter('/')
}
