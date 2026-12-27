package com.kasthuri.jarvis.agent

/** Whether something said after a task takes up that task again: "send it in English" after "send hi to Latha". */
object Afterthought {

    /**
     * One of [lines] shares a word with the [task] that carries meaning, in either script. Short words
     * are in every sentence, so they show nothing, and neither do the names of the [apps] the task is about.
     */
    fun about(task: String, lines: List<String>, apps: List<String>): Boolean {
        val all = Telugu.words(task)
        val sounds = all.map(Telugu::skeleton).toSet()
        val names = apps.map { app -> Telugu.words(app).map(Telugu::skeleton) }.filter { it.isNotEmpty() && sounds.containsAll(it) }.flatten().toSet()
        val want = all.filter { says(it) && Telugu.skeleton(it) !in names }
        return lines.any { line -> Telugu.words(line).any { word -> says(word) && want.any { same(it, word) } } }
    }

    private fun says(word: String) = (word.length >= LETTERS || Telugu.skeleton(word).length >= SOUNDS) && !FastPath.saysLittle(word)

    /** The same word, or the same with an ending on either: Telugu adds to the end of a word ("పంపు", "పంపించు"). */
    private fun same(a: String, b: String): Boolean {
        if (a == b) return true
        val x = Telugu.skeleton(a)
        val y = Telugu.skeleton(b)
        if (minOf(x.length, y.length) < SOUNDS) return false
        return x == y || (x.startsWith(y) || y.startsWith(x)) && a.take(LETTERS) == b.take(LETTERS)
    }

    private const val LETTERS = 4
    private const val SOUNDS = 3
}
