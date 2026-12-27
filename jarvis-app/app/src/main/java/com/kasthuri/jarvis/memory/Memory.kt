package com.kasthuri.jarvis.memory

import com.kasthuri.jarvis.agent.Telugu
import com.kasthuri.jarvis.agent.Words
import com.kasthuri.jarvis.model.FactKind
import org.json.JSONArray
import org.json.JSONObject

/** One thing Jarvis keeps about the user, such as who "Amma" is in WhatsApp. */
data class Fact(val kind: FactKind, val said: String, val means: String, val app: String? = null, val at: Long = 0L) {
    /** The same subject: a newer fact about it replaces the older one. */
    fun sameSubject(other: Fact) =
        kind == other.kind && Words.same(said, other.said) && (app ?: "").equals(other.app ?: "", ignoreCase = true)

    /** The fact in plain words, for the model and for the user. */
    val line: String
        get() = when (kind) {
            FactKind.PERSON -> "\u201C$said\u201D means \u201C$means\u201D" + (app?.let { " in $it" } ?: "")
            FactKind.APP -> "For $said, use $means"
            FactKind.HABIT -> "$said: $means"
        }
}

/**
 * What Jarvis remembers, kept small and plain. It decides what may be kept at all (never
 * numbers, codes, passwords or long text) and which facts a request needs.
 */
class Memory(facts: List<Fact> = emptyList()) {
    private val list = facts.filter { allowed(it) }.toMutableList()

    val all: List<Fact> get() = list.toList()

    /** Adds or replaces a fact. False when it isn't the kind of thing Jarvis keeps. */
    fun keep(fact: Fact): Boolean {
        if (!allowed(fact)) return false
        list.removeAll { it.sameSubject(fact) }
        list.add(fact)
        while (list.size > MAX_FACTS) list.removeAt(0)
        return true
    }

    fun remove(fact: Fact) = list.remove(fact)

    /** Forgets every fact about [said]. Returns how many were removed. */
    fun forget(said: String): Int {
        val words = Words.of(said)
        if (words.isEmpty()) return 0
        val before = list.size
        list.removeAll { f -> Words.of(f.said) == words || Words.of(f.means) == words }
        return before - list.size
    }

    fun clear() = list.clear()

    /**
     * The facts a request needs: those whose words the user said, plus a few habits. When the
     * user asks what Jarvis remembers, all of them.
     */
    fun relevant(goal: String): List<Fact> {
        val said = Words.of(goal)
        val loose = Telugu.words(goal)
        if (asksAboutMemory(said)) return list.takeLast(MAX_LISTED)
        val matching = list.filter { f ->
            f.kind != FactKind.HABIT && Words.of(f.said).let { w ->
                w.isNotEmpty() && (Words.containsPhrase(said, w) || Words.containsPhrase(loose, w.map { Telugu.loose(it) }))
            }
        }
        val habits = list.filter { it.kind == FactKind.HABIT }.takeLast(MAX_HABITS)
        return (matching.takeLast(MAX_MATCHING) + habits).distinct()
    }

    fun toJson(): String = JSONArray().also { arr ->
        list.forEach { f ->
            arr.put(JSONObject().put("kind", f.kind.name).put("said", f.said).put("means", f.means).put("at", f.at).apply {
                f.app?.let { put("app", it) }
            })
        }
    }.toString()

    companion object {
        const val MAX_FACTS = 200
        private const val MAX_LISTED = 30
        private const val MAX_MATCHING = 6
        private const val MAX_HABITS = 3
        private const val MAX_SAID = 40
        private const val MAX_MEANS = 60

        private val about = listOf(listOf("remember"), listOf("know", "about", "me"), listOf("remembered"))
        private val blocked = setOf(
            "password", "passcode", "pin", "otp", "cvv", "upi", "card", "account", "bank", "aadhaar", "aadhar",
            "pan", "ifsc", "salary", "address", "pwd",
        )
        /** Whether [label] names something no page here keeps: a password, a card, a bank account. */
        fun namesASecret(label: String): Boolean = Words.of(label).any { it in blocked && it != "address" }

        private val longNumber = Regex("\\d[\\d\\s-]{4,}\\d")

        private fun asksAboutMemory(words: List<String>) =
            ("what" in words || "show" in words || "tell" in words) && about.any { Words.containsPhrase(words, it) }

        /** Only short, plain facts: no numbers that could be phones or codes, nothing about money or passwords. */
        fun allowed(f: Fact): Boolean {
            val parts = listOfNotNull(f.said, f.means, f.app)
            if (f.said.isBlank() || f.means.isBlank()) return false
            if (f.said.length > MAX_SAID || f.means.length > MAX_MEANS || (f.app?.length ?: 0) > MAX_SAID) return false
            if (parts.any { longNumber.containsMatchIn(it) || it.contains('@') || it.contains("http") }) return false
            return parts.flatMap { Words.of(it) }.none { it in blocked }
        }

        fun fromJson(text: String): Memory {
            val arr = try {
                JSONArray(text)
            } catch (e: Exception) {
                return Memory()
            }
            val facts = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val kind = runCatching { FactKind.valueOf(o.optString("kind")) }.getOrNull() ?: return@mapNotNull null
                Fact(kind, o.optString("said"), o.optString("means"), o.optString("app").ifEmpty { null }, o.optLong("at"))
            }
            return Memory(facts)
        }
    }
}

/** How the agent reaches the user's memory. The app keeps it encrypted on the phone. */
interface Recall {
    /** The user lets Jarvis suggest things to remember from tasks. */
    val learning: Boolean
    fun relevant(goal: String): List<Fact>
    fun keep(fact: Fact): Boolean
    fun forget(said: String): Int

    /** A memory that lives only as long as the object, for tests and when saving fails. */
    class InMemory(override val learning: Boolean = true) : Recall {
        val memory = Memory()
        override fun relevant(goal: String) = memory.relevant(goal)
        override fun keep(fact: Fact) = memory.keep(fact)
        override fun forget(said: String) = memory.forget(said)
    }

    object None : Recall {
        override val learning = false
        override fun relevant(goal: String) = emptyList<Fact>()
        override fun keep(fact: Fact) = false
        override fun forget(said: String) = 0
    }
}
