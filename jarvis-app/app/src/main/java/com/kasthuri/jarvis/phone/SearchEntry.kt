package com.kasthuri.jarvis.phone

/**
 * Finds an app's own search box from what its views say about themselves, so "search for X on Y"
 * works in apps that have no search link (Swiggy, Zomato, Amazon and most others), and so typing
 * finds the field that a tap has just opened.
 */
object SearchEntry {

    data class View(
        val text: String,
        val desc: String,
        val hint: String,
        val id: String,
        val editable: Boolean,
        val top: Int,
        val width: Int,
        val height: Int,
        /** Has focus now (some apps' text boxes report focus but not that they're editable). */
        val focused: Boolean = false,
        /** Takes text, by its class or its actions, though it may not say it's editable. */
        val takesText: Boolean = false,
    )

    /** Search's neighbours that are not the search box: the mic, the camera, the history list. */
    private val notTheBox = listOf("voice", "mic", "camera", "lens", "image", "photo", "scan", "history", "clear", "recent", "filter")

    fun looksLikeSearch(v: View): Boolean {
        val words = listOf(v.text, v.desc, v.hint, v.id.substringAfterLast('/')).joinToString(" ").lowercase()
        if ("search" !in words) return false
        return notTheBox.none { it in words }
    }

    private fun shown(v: View) = v.width > 0 && v.height > 0

    /**
     * Where to start a search: a search field, then the one field near the top, then a search bar
     * or button in the top part of the screen; the higher, the likelier. -1 when there's none.
     */
    fun pick(views: List<View>, screenHeight: Int): Int {
        val shownAt = views.indices.filter { shown(views[it]) }
        val fields = shownAt.filter { views[it].editable }
        fields.filter { looksLikeSearch(views[it]) }.minByOrNull { views[it].top }?.let { return it }
        fields.singleOrNull()?.takeIf { views[it].top < screenHeight / 2 }?.let { return it }
        return shownAt.filter { !views[it].editable && looksLikeSearch(views[it]) && views[it].top < screenHeight * 6 / 10 }
            .minByOrNull { views[it].top } ?: -1
    }

    /**
     * The field to type into when none has input focus: the only field, or the only search field.
     * Apps built with their own widgets don't always mark a text box as editable, so a box that
     * takes text and has focus counts too. -1 when it's unclear.
     */
    fun field(views: List<View>): Int {
        val fields = views.indices.filter { views[it].editable && shown(views[it]) }
        fields.singleOrNull()?.let { return it }
        fields.filter { looksLikeSearch(views[it]) }.singleOrNull()?.let { return it }
        if (fields.isNotEmpty()) return fields.filter { views[it].focused }.singleOrNull() ?: -1
        val loose = views.indices.filter { (views[it].takesText || views[it].focused && looksLikeSearch(views[it])) && shown(views[it]) }
        return loose.filter { views[it].focused }.singleOrNull() ?: loose.singleOrNull() ?: -1
    }
}
