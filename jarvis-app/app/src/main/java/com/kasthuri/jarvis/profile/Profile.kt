package com.kasthuri.jarvis.profile

import com.kasthuri.jarvis.memory.Memory
import org.json.JSONArray
import org.json.JSONObject

/**
 * One detail the user keeps about themselves. [label] is what the user sees, [tag] is all the AI
 * ever gets, such as "phone number", and [value] never leaves the phone.
 */
data class Detail(val id: String, val label: String, val tag: String, val value: String, val group: Group = Group.MORE) {
    enum class Group { YOU, CONTACT, PLACES, MORE }

    /** How the AI writes it, and how it reads it on a screen: [phone number]. */
    val token: String get() = "[$tag]"
}

/** The user's own details. Everything is optional. */
class Profile(details: List<Detail> = emptyList()) {
    /** The details the user filled in. */
    val all: List<Detail> = details.filter { it.value.isNotBlank() }

    /** What to call the user, for greetings said by the phone itself. */
    val callName: String? get() = value(CALL_NAME)

    fun value(id: String): String? = all.firstOrNull { it.id == id }?.value

    /** The same profile with [id] set to [value]; an empty value removes it. */
    fun with(id: String, value: String): Profile {
        val clean = tidy(value)
        val old = all.firstOrNull { it.id == id }
        val blank = fields.firstOrNull { it.id == id } ?: old ?: return this
        val next = blank.copy(value = clean)
        return Profile(if (old == null) all + next else all.map { if (it.id == id) next else it })
    }

    /** Adds a detail with the user's own [label]. Null when the label is empty or taken. */
    fun plus(label: String, value: String): Profile? {
        val name = tidy(label).filter { it !in "[]\"" }.take(MAX_LABEL).trim()
        val tag = name.lowercase()
        if (tag.isEmpty() || tidy(value).isEmpty()) return null
        if ((fields + all).any { it.tag == tag || it.label.equals(name, ignoreCase = true) }) return null
        return Profile(all + Detail("own:$tag", name, tag, tidy(value)))
    }

    fun toJson(): String = JSONArray().also { list ->
        all.forEach { list.put(JSONObject().put("id", it.id).put("label", it.label).put("value", it.value)) }
    }.toString()

    companion object {
        const val CALL_NAME = "call_name"
        const val MAX_LABEL = 30
        const val MAX_VALUE = 200

        /** The details the page offers, in its order. */
        val fields = listOf(
            Detail(CALL_NAME, "What to call you", "my name", "", Detail.Group.YOU),
            Detail("full_name", "Full name", "full name", "", Detail.Group.YOU),
            Detail("phone", "Phone number", "phone number", "", Detail.Group.CONTACT),
            Detail("email", "Email", "email", "", Detail.Group.CONTACT),
            Detail("home", "Home", "home address", "", Detail.Group.PLACES),
            Detail("work", "Work", "work address", "", Detail.Group.PLACES),
        )

        /** Why a detail can't be kept here, in words for the user, or null when it can. */
        fun refusal(label: String, value: String): String? =
            if (Memory.namesASecret(label) || cardLike(value)) "No passwords, PINs, cards or bank details here" else null

        /** Card numbers have 13 to 19 digits that pass the check every card number passes (Luhn). */
        private fun cardLike(value: String): Boolean {
            if (value.any { !it.isDigit() && it != ' ' && it != '-' }) return false
            val digits = value.filter { it.isDigit() }.map { it.digitToInt() }
            if (digits.size !in 13..19) return false
            return digits.reversed().mapIndexed { i, d -> if (i % 2 == 0) d else (d * 2).let { if (it > 9) it - 9 else it } }.sum() % 10 == 0
        }

        private val spaces = Regex("\\s+")
        private fun tidy(text: String) = text.trim().replace(spaces, " ").take(MAX_VALUE)

        fun fromJson(text: String): Profile {
            val list = try {
                JSONArray(text)
            } catch (e: Exception) {
                return Profile()
            }
            return Profile((0 until list.length()).mapNotNull { i ->
                val o = list.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id")
                val label = o.optString("label")
                val value = tidy(o.optString("value"))
                fields.firstOrNull { it.id == id }?.copy(value = value)
                    ?: Detail(id, label, label.lowercase(), value).takeIf { id.isNotEmpty() && label.isNotEmpty() }
            })
        }
    }
}
