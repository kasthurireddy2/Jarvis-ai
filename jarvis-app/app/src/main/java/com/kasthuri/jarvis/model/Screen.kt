package com.kasthuri.jarvis.model

data class Element(
    val id: Int,
    val role: String,
    val name: String,
    val ref: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val editable: Boolean,
    val toggle: Boolean,
    val pkg: String = "",
    /** The id of the control this is a part of, 0 for a thing of its own. */
    val within: Int = 0,
) {
    val cx: Int get() = (left + right) / 2
    val cy: Int get() = (top + bottom) / 2
    val area: Long get() = (right - left).toLong() * (bottom - top)

    fun contains(x: Int, y: Int) = x in left..right && y in top..bottom
}

class Screen(
    val widthPx: Int,
    val heightPx: Int,
    val elements: List<Element>,
    val appLabel: String,
    val pkg: String,
    val keyboard: Boolean,
    val jpeg: ByteArray?,
    val takenAt: Long,
    val pkgs: List<String> = listOf(pkg),
    /** A tiny picture of the screen (16 by 16 brightness bits), for telling screens apart when the app hides its views. */
    val look: LongArray? = null,
    /** What the reading found when an app hides its views, for the session log. */
    val hiddenNote: String? = null,
    /** The page shows that it is still loading. */
    val busy: Boolean = false,
    /**
     * Things inside a control that may act by themselves though Android doesn't say so, like the Add
     * button of a dish in a menu. Kept apart from [elements], with ids of their own.
     */
    val parts: List<Element> = emptyList(),
) {
    val fingerprint: Int = (listOf(pkg) + elements.map { "${it.role}:${it.left},${it.top},${it.right},${it.bottom}" }).hashCode()

    /** Like [fingerprint], but also changes when text on screen changes, such as a typed word or a result. */
    val contentPrint: Int = run {
        // A control with parts of its own counts with its whole name: what one of them did can show at the very end of it.
        val whole = parts.map { it.within }.toSet()
        (listOf(pkg) + (elements + parts).map { "${it.role}:${if (it.id in whole) it.name else it.name.take(60)}:${it.left},${it.top},${it.right},${it.bottom}" }).hashCode()
    }

    fun element(id: Int): Element? = elements.firstOrNull { it.id == id } ?: parts.firstOrNull { it.id == id }

    /** The control that [e] is a part of, null for a thing of its own. */
    fun around(e: Element): Element? = if (e.within == 0) null else elements.firstOrNull { it.id == e.within }

    /** The same reading with a screenshot added. */
    fun withImage(image: ByteArray?, look: LongArray? = null): Screen =
        Screen(widthPx, heightPx, elements, appLabel, pkg, keyboard, image, takenAt, pkgs, look ?: this.look, hiddenNote, busy, parts)

    /**
     * The same screen as [other]: the same views, and, when both have a tiny picture, a picture
     * that looks the same. An app that hides its views gives the same (empty) view list on every
     * page, so without the picture every page looked like the last one.
     */
    fun samePlace(other: Screen): Boolean {
        if (contentPrint != other.contentPrint) return false
        val a = look ?: return true
        val b = other.look ?: return true
        return Looks.distance(a, b) <= Looks.SAME_MAX
    }

    /** How many elements have a name or label the model can read. */
    val namedCount: Int get() = elements.count { it.name.isNotBlank() || it.ref.isNotBlank() }

    fun elementAt(x: Int, y: Int): Element? = (parts + elements).filter { it.contains(x, y) }.minByOrNull { it.area }

    fun gx(px: Int): Int = if (widthPx > 0) px * 1000 / widthPx else 0
    fun gy(py: Int): Int = if (heightPx > 0) py * 1000 / heightPx else 0
    fun px(gx: Int): Int = gx * widthPx / 1000
    fun py(gy: Int): Int = gy * heightPx / 1000

    fun pointOf(move: Move): Pair<Int, Int>? = when (move) {
        is Move.Tap -> element(move.id)?.let { it.cx to it.cy }
        is Move.TapAt -> px(move.gx) to py(move.gy)
        else -> null
    }

    fun targetOf(move: Move): Element? = pointOf(move)?.let { (x, y) ->
        if (move is Move.Tap) element(move.id) else elementAt(x, y)
    }
}

data class PlanRequest(
    val goal: String,
    val speaking: Boolean,
    val history: List<Pair<Move, String>>,
    val screen: Screen,
    /** Installed apps whose names are closest to the goal's words. */
    val apps: List<String> = emptyList(),
    /** Short summaries of tasks finished a little earlier in this session, oldest first. */
    val earlier: List<String> = emptyList(),
    /** The user asked about Jarvis's own work: the answer needs no moves. */
    val askOnly: Boolean = false,
    /** The plan the model gave earlier in this task. */
    val plan: String? = null,
    /** What was done the last time the task was on this exact screen, when it has been here before. */
    val beenHere: String? = null,
    /** Every app on the phone, sent only when the user asks about their apps. */
    val allApps: List<String> = emptyList(),
    /** The speech recognizer's other guesses for the latest sentence. */
    val alsoHeard: List<String> = emptyList(),
    /**
     * The latest sentence as each of the phone's two speech models wrote it, when nothing better is
     * known: the brain works out which one was said. [goal] then holds only what came before it.
     */
    val guesses: List<String> = emptyList(),
    /** The phone can't speak Telugu, so replies must be in English. */
    val englishOnly: Boolean = false,
    /** The user is speaking Telugu, though the words may have arrived in English letters. */
    val telugu: Boolean = false,
    /** What the user told Jarvis before that bears on this goal, in plain lines. */
    val memory: List<String> = emptyList(),
    /** The goal's steps, when it has several parts, and which one is being worked on. */
    val steps: List<String> = emptyList(),
    val stepAt: Int = 0,
    /** The goal was typed, not spoken, so it has no speech recognition mistakes. */
    val typed: Boolean = false,
    /** Jarvis may suggest things to remember from this task. */
    val learning: Boolean = false,
    /** The last steps changed nothing: the stronger model is asked first. */
    val stuck: Boolean = false,
    /** The last step worked but left the screen looking the same: is the request already done? */
    val doneCheck: Boolean = false,
    /** The last move was a search, so what it found may already be all that was asked for. */
    val searched: Boolean = false,
    /** Not a task: only what the user's answer to a question means. Everything else here is then left out. */
    val answer: AnswerCheck? = null,
    /** The labels of the details in the user's profile, such as [phone number]. The details themselves stay on the phone. */
    val profile: List<String> = emptyList(),
    /** The name the user gave Jarvis. */
    val agentName: String? = null,
    /** The latest words came without its name, right after the task was over. */
    val afterthought: Boolean = false,
    /** What was said between the moves of [history], by the user and by Jarvis. */
    val turns: List<Turn> = emptyList(),
    /** Things this request already opened and left again. */
    val left: List<String> = emptyList(),
)

/** Said after the first [at] moves of the history: by the user, or by Jarvis to them. */
data class Turn(val at: Int, val byUser: Boolean, val text: String)

/** Jarvis asked [question] before doing [step], and the user's answer was written down as [lines]. */
data class AnswerCheck(val question: String, val step: String, val lines: List<String>)

/** Tiny brightness pictures of screens and how far apart two of them are. */
object Looks {
    /** Out of 256 bits: more than this many differences is another screen, fewer is the same one. */
    const val SAME_MAX = 20

    fun distance(a: LongArray, b: LongArray): Int {
        var d = 0
        for (i in 0 until minOf(a.size, b.size)) d += java.lang.Long.bitCount(a[i] xor b[i])
        return d + 64 * kotlin.math.abs(a.size - b.size)
    }

    /** 256 brightness values (16 by 16, row by row) to 256 bits: brighter than their average or not. */
    fun fromGray(gray: IntArray): LongArray {
        val mean = gray.average()
        val bits = LongArray((gray.size + 63) / 64)
        gray.forEachIndexed { i, g -> if (g > mean) bits[i / 64] = bits[i / 64] or (1L shl (i % 64)) }
        return bits
    }
}
