package io.github.ragnorrs.mainbrain.domain.answer

import java.text.Normalizer

/**
 * Whether one way of writing a person's name may replace another.
 *
 * Knows no language's grammar. What it holds is that an edit touches a name and nothing beside it,
 * and that the result is either the same words with other endings or a name the material stores.
 * **Who is meant is the model's to judge where the two are in different scripts, or where a short
 * form stood alone**: nothing here can tell a rendering of one name from a rendering of another.
 */
internal object NameForms {

    /** Whether [corrected] may take the place of [written], where the material stores the names [stored]. */
    fun permitted(written: String, corrected: String, stored: Set<String>): Boolean {
        val from = written.split(' ')
        val to = corrected.split(' ')
        val head = from.zip(to).takeWhile { (a, b) -> a == b }.size
        val tail = from.drop(head).reversed().zip(to.drop(head).reversed()).takeWhile { (a, b) -> a == b }.size
        val before = bare(from.subList(head, from.size - tail))
        val after = bare(to.subList(head, to.size - tail))
        // The marks around a name are the sentence's, so an edit that moves one is not to a name.
        val touchesOnlyWords = before != null && after != null && before.marks == after.marks
        return touchesOnlyWords && before.words.size <= LONGEST && before.words.first().first().isUpperCase() &&
            (
                inflects(before.words, after.words) ||
                    stored.any { restores(it.trim().split(BLANKS), from, to, head, tail) }
                )
    }

    /** A run of words, and the marks standing before the first and after the last. */
    private data class Bare(val words: List<String>, val marks: Pair<String, String>)

    private fun bare(words: List<String>): Bare? {
        val text = words.joinToString(" ")
        val opening = text.takeWhile { !it.isLetter() }
        val closing = text.drop(opening.length).takeLastWhile { !it.isLetter() }
        val name = text.removePrefix(opening).removeSuffix(closing)
        return if (name.isEmpty()) null else Bare(name.split(' '), opening to closing)
    }

    /**
     * Whether the edit leaves [name] standing whole, over everything it changed and whatever words of
     * the name it kept.
     *
     * Exactly as stored where its script does not decline, and in any case where it does. Where what
     * it replaces is a name of several words in the same script, one word at least has to be the
     * stored one, so that a full name never becomes one it shares nothing with.
     */
    private fun restores(name: List<String>, from: List<String>, to: List<String>, head: Int, tail: Int): Boolean {
        val starts = maxOf(0, to.size - tail - name.size)..minOf(head, to.size - name.size)
        return starts.any { start ->
            val after = bare(to.subList(start, start + name.size))?.words
            val before = bare(from.subList(start, from.size - (to.size - start - name.size)))?.words.orEmpty()
            val whole = after == name || (after != null && inflects(name, after))
            whole && (before.size < 2 || !sameScript(before, name) || before.any { a -> name.any { b -> kin(a, b) } })
        }
    }

    /** One word of two names being the same word, whatever ending either carries. */
    private fun kin(a: String, b: String): Boolean =
        a == b || inflectsTo(a, b) || (b.all(::isLatin) && b.length > SHORTEST_STEM && a.startsWith(b))

    private fun sameScript(a: List<String>, b: List<String>): Boolean =
        a.any { word -> word.any(::isLatin) } == b.any { word -> word.any(::isLatin) }

    /**
     * Whether [to] is [from] with other endings, in a script that declines.
     *
     * A word too short to be told from another by its stem counts only beside one that can be.
     */
    private fun inflects(from: List<String>, to: List<String>): Boolean {
        val changed = from.zip(to).filter { (a, b) -> a != b }
        return from.size == to.size &&
            changed.all { (a, b) -> a.first().isUpperCase() && b.first().isUpperCase() } &&
            changed.all { (a, b) -> inflectsTo(a, b) || (a.length <= SHORT && shares(a, b, stem = 1, cut = SHORT)) } &&
            (changed.isEmpty() || changed.any { (a, b) -> a.length > SHORTEST_STEM && inflectsTo(a, b) })
    }

    /** Part by part, so that each half of a hyphenated name takes an ending of its own. */
    private fun inflectsTo(from: String, to: String): Boolean {
        val a = PARTS.findAll(from).map { it.value }.toList()
        val b = PARTS.findAll(to).map { it.value }.toList()
        return a.size == b.size && a.zip(b).all { (x, y) ->
            x == y || shares(x, y, stem = SHORTEST_STEM, cut = 1) || shares(x, y, stem = SHORTEST_STEM + 1, cut = 2)
        }
    }

    /** Whether two words share [stem] letters or more, all but [cut] of the shorter one, and a short ending. */
    private fun shares(from: String, to: String, stem: Int, cut: Int): Boolean {
        if ((from + to).any { !it.isLetter() || isLatin(it) }) return false
        val a = folded(from)
        val b = folded(to)
        val shared = a.commonPrefixWith(b).length
        return shared >= maxOf(stem, minOf(a.length, b.length) - cut) && maxOf(a.length, b.length) - shared <= ENDING
    }

    /** Lower case and without marks, because an ending can cost a letter the mark it carried. */
    private fun folded(word: String): String =
        Normalizer.normalize(word.lowercase(), Normalizer.Form.NFD).filter { it.isLetter() }

    fun isLatin(letter: Char): Boolean =
        letter.isLetter() && Character.UnicodeScript.of(letter.code) == Character.UnicodeScript.LATIN

    private val BLANKS = Regex("\\s+")

    /** A word's runs of letters and the marks between them, each on its own. */
    private val PARTS = Regex("\\p{L}+|[^\\p{L}]+")

    /** The most words a name being corrected runs to. */
    private const val LONGEST = 4

    /** The fewest letters two forms of one word share, and the longest ending either may carry. */
    private const val SHORTEST_STEM = 2
    private const val ENDING = 3

    /** A name this short can lose all but its first letter to an ending. */
    private const val SHORT = 3
}
