package com.kasthuri.jarvis.phone

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.kasthuri.jarvis.model.Element

/**
 * Turns the accessibility tree into a short list of things on screen. Controls a user can act on
 * are listed with their names (a control without text of its own takes the text inside it).
 * Text and images are listed only when they're not already part of a listed control. What is inside
 * a control and looks like a button of its own is listed apart, as a part of it.
 */
class Reading(
    val elements: List<Element>,
    val nodes: Map<Int, AccessibilityNodeInfo>,
    val scroller: AccessibilityNodeInfo?,
    /** A spinner is on screen: something is still loading. */
    val busy: Boolean = false,
    /** What a control has inside that may act by itself, see [com.kasthuri.jarvis.model.Screen.parts]. */
    val parts: List<Element> = emptyList(),
)

class ScreenReader(private val screen: Rect) {
    private val found = mutableListOf<Element>()
    private val parts = mutableListOf<Element>()
    private val nodes = mutableMapOf<Int, AccessibilityNodeInfo>()
    private var scroller: AccessibilityNodeInfo? = null
    private var scrollerArea = 0L
    private var busy = false

    private var pkg = ""

    fun read(root: AccessibilityNodeInfo): Reading = read(listOf(root))

    /** Reads several windows into one list, as when two apps share the screen. */
    fun read(roots: List<AccessibilityNodeInfo>): Reading {
        for (root in roots) {
            pkg = root.packageName?.toString().orEmpty()
            visit(root, inside = null)
        }
        return Reading(found.toList(), nodes.toMap(), scroller, busy, parts.toList())
    }

    private fun visit(node: AccessibilityNodeInfo, inside: Element?) {
        val insideControl = inside != null
        if (found.size >= LIMIT || !node.isVisibleToUser) return
        val box = Rect()
        node.getBoundsInScreen(box)
        val onScreen = box.intersect(screen) && box.width() >= MIN_SIZE && box.height() >= MIN_SIZE
        if (onScreen && node.isScrollable) {
            val area = box.width().toLong() * box.height()
            if (area > scrollerArea) {
                scrollerArea = area
                scroller = node
            }
        }

        val cls = node.className?.toString()?.substringAfterLast('.') ?: ""
        // A bar with a range shows how far something is, like a download or a video. One without only spins.
        if (onScreen && cls == "ProgressBar" && node.rangeInfo.let { it == null || it.max <= it.min }) busy = true
        val editable = node.isEditable || cls.contains("EditText")
        val toggle = node.isCheckable
        val control = editable || toggle || node.isClickable || node.isLongClickable
        var listedHere: Element? = null

        if (onScreen && (control || !insideControl)) {
            val name = nameOf(node, editable, toggle, control)
            val ref = node.viewIdResourceName?.substringAfter(":id/") ?: ""
            if ((control && (name.isNotEmpty() || ref.isNotEmpty())) || (!control && name.isNotEmpty())) {
                val role = roleOf(cls, editable, toggle, control)
                if (!(role == "image" && insideControl) && found.none { it.name == name && it.left == box.left && it.top == box.top }) {
                    val id = found.size + 1
                    nodes[id] = node
                    val e = Element(
                        id = id, role = role, name = name, ref = ref,
                        left = box.left, top = box.top, right = box.right, bottom = box.bottom,
                        editable = editable, toggle = toggle, pkg = pkg,
                    )
                    found.add(e)
                    if (control) listedHere = e
                }
            }
        } else if (onScreen && inside != null) {
            part(node, cls, box, inside)
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            visit(child, listedHere ?: inside)
        }
    }

    /**
     * Some apps handle touches themselves and never tell Android which of a card's insides is a button.
     * What gives it away: it is called a button, takes focus or clicks, or it was given a spoken name
     * because it shows no text. Plain text of the card is already in the card's name.
     */
    private fun part(node: AccessibilityNodeInfo, cls: String, box: Rect, card: Element) {
        if (parts.size >= MAX_PARTS || parts.count { it.within == card.id } >= MAX_CARD_PARTS) return
        val acts = cls.endsWith("Button") || node.isFocusable || node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }
        val name = if (acts) nameOf(node, editable = false, toggle = false, control = true) else if (clean(node.text).isEmpty()) clean(node.contentDescription).take(MAX_NAME) else ""
        if (name.isEmpty() || name == card.name) return
        // As big as the card, it is the card.
        if (box.width().toLong() * box.height() * 10 >= card.area * 6) return
        if (parts.any { it.within == card.id && (it.name == name || (it.left == box.left && it.top == box.top)) }) return
        val id = FIRST_PART + parts.size
        nodes[id] = node
        parts.add(
            Element(
                id = id, role = "button", name = name, ref = node.viewIdResourceName?.substringAfter(":id/") ?: "",
                left = box.left, top = box.top, right = box.right, bottom = box.bottom, editable = false, toggle = false, pkg = pkg, within = card.id,
            )
        )
    }

    private fun roleOf(cls: String, editable: Boolean, toggle: Boolean, control: Boolean): String = when {
        editable -> "field"
        toggle && cls.contains("Switch") -> "switch"
        toggle && cls.contains("CheckBox") -> "checkbox"
        toggle && cls.contains("Radio") -> "radio"
        toggle -> "toggle"
        control -> "button"
        cls.contains("Image") -> "image"
        else -> "text"
    }

    private fun nameOf(node: AccessibilityNodeInfo, editable: Boolean, toggle: Boolean, control: Boolean): String {
        val text = clean(node.text)
        val desc = clean(node.contentDescription)
        val hint = clean(node.hintText)
        var name = when {
            editable -> {
                val label = desc.ifEmpty { hint }
                val value = if (node.isShowingHintText || node.isPassword) "" else text
                when {
                    label.isNotEmpty() && value.isNotEmpty() -> "$label: $value"
                    else -> label.ifEmpty { value }
                }
            }
            desc.isNotEmpty() && text.isNotEmpty() && desc != text -> "$desc. $text"
            else -> desc.ifEmpty { text }
        }
        if (name.isEmpty() && control) name = innerText(node)
        if (toggle) name = (if (name.isEmpty()) "" else "$name ") + if (node.isChecked) "[on]" else "[off]"
        return name.take(MAX_NAME)
    }

    private fun innerText(node: AccessibilityNodeInfo): String {
        val parts = LinkedHashSet<String>()
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it to 1) }
        while (queue.isNotEmpty() && parts.size < 5) {
            val (n, depth) = queue.removeFirst()
            if (!n.isVisibleToUser) continue
            clean(n.text).ifEmpty { clean(n.contentDescription) }.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
            if (depth < 5) for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it to depth + 1) }
        }
        return parts.joinToString(" · ")
    }

    private fun clean(s: CharSequence?): String = s?.toString()?.replace(Regex("\\s+"), " ")?.trim().orEmpty()

    companion object {
        const val LIMIT = 100
        const val FIRST_PART = LIMIT + 1
        const val MAX_PARTS = 20
        const val MAX_CARD_PARTS = 4
        const val MIN_SIZE = 8
        const val MAX_NAME = 120
    }
}
