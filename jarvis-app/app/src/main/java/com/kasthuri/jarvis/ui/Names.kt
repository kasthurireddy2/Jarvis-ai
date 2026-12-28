package com.kasthuri.jarvis.ui

import com.kasthuri.jarvis.agent.SpeechLanguage
import com.kasthuri.jarvis.model.Models

object Names {
    private val models = linkedMapOf(
        Models.DEEPSEEK_FLASH to "DeepSeek V4.1 Flash",
        Models.GPT_TERRA to "GPT-6.1 Terra",
        Models.GEMINI_FLASH to "Gemini 3.5 Flash",
        Models.CLAUDE_OPUS to "Claude Opus 5.5",
    )

    val modelIds: List<String> get() = models.keys.toList()

    fun model(id: String): String = when {
        id.isBlank() -> "None"
        id == Models.BACKUP_FREE -> "Free Google brain"
        id == Models.BACKUP_NONE -> "No backup"
        id == Models.DEEPSEEK_DIRECT -> "DeepSeek V4.1 Flash"
        else -> models[id] ?: id.substringAfter('/')
    }

    /**
     * How much a model costs next to DeepSeek, the default, from OpenRouter's prices on Dec 24 2026,
     * for a 4-step task. Rough figures: screenshots cost more.
     */
    private val costs = mapOf(
        Models.DEEPSEEK_FLASH to "Default, cheapest · about 1,000 tasks per \$1",
        Models.GPT_TERRA to "About 50 times the cost · about 20 to 40 tasks per \$1",
        Models.GEMINI_FLASH to "About 75 times the cost · about 20 to 40 tasks per \$1",
        Models.CLAUDE_OPUS to "About 200 times the cost · about 10 to 15 tasks per \$1",
    )

    fun cost(id: String): String? = costs[id]

    /** The cost chip in the model pickers: lime for the cheap default, amber for costly, red for very costly. */
    fun costChip(id: String): BrainUi.Chip? = when (id) {
        Models.DEEPSEEK_FLASH -> BrainUi.Chip("Cheapest", BrainUi.Tone.LIME)
        Models.GPT_TERRA -> BrainUi.Chip("About 50\u00D7 the cost", BrainUi.Tone.AMBER)
        Models.GEMINI_FLASH -> BrainUi.Chip("About 75\u00D7 the cost", BrainUi.Tone.AMBER)
        Models.CLAUDE_OPUS -> BrainUi.Chip("About 200\u00D7 the cost", BrainUi.Tone.RED)
        else -> null
    }

    /** The line under a model's cost chip. */
    fun costNote(id: String): String? = when (id) {
        Models.DEEPSEEK_FLASH -> "About 1,000 tasks per \$1"
        Models.GPT_TERRA, Models.GEMINI_FLASH -> "About 20 to 40 tasks per \$1"
        Models.CLAUDE_OPUS -> "About 10 to 15 tasks per \$1"
        else -> null
    }

    /** Models that cost far more than the default: picking one asks first. */
    fun costly(id: String): Boolean = id != Models.DEEPSEEK_FLASH && id != Models.BACKUP_FREE &&
        id != Models.BACKUP_NONE && id != Models.DEEPSEEK_DIRECT && id.isNotBlank()

    /** "about 200 times" for the warning, or a plain line for a model with no known price. */
    fun costWarning(id: String): String = when (id) {
        Models.CLAUDE_OPUS -> "${model(id)} costs about 200 times more than DeepSeek. \$5 of credit lasts about 50 to 75 tasks with it, instead of about 5,000."
        Models.GEMINI_FLASH -> "${model(id)} costs about 75 times more than DeepSeek and thinks before answering. \$5 of credit lasts about 100 to 200 tasks with it, instead of about 5,000."
        Models.GPT_TERRA -> "${model(id)} costs about 50 times more than DeepSeek. \$5 of credit lasts about 100 to 200 tasks with it, instead of about 5,000."
        else -> "${model(id)} may cost much more than DeepSeek. Check its price on openrouter.ai/models before using it."
    }

    val languages = linkedMapOf(
        SpeechLanguage.AUTO to "Auto: English and Telugu",
        "en-IN" to "English (India)",
        "te-IN" to "Telugu",
        "en-US" to "English (US)",
        "hi-IN" to "Hindi",
        "ta-IN" to "Tamil",
        "kn-IN" to "Kannada",
        "ml-IN" to "Malayalam",
        "mr-IN" to "Marathi",
        "bn-IN" to "Bengali",
        "" to "Phone default",
    )

    /** A second, smaller line under some choices in the language picker. */
    val languageNotes = mapOf(
        SpeechLanguage.AUTO to "Hears either one, or both mixed",
        "te-IN" to "English words mixed in are fine",
    )

    fun language(code: String): String = languages[code] ?: code
}
