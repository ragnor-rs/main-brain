package io.github.ragnorrs.mainbrain.domain.answer

import java.text.Normalizer

/**
 * Whether one way of writing a person's name may replace another.
 *
 * Knows no language's grammar: what it holds is that two forms of one word share a stem and differ in
 * a short ending, which is enough to refuse an edit that changes who is named or anything else.
 */
internal object NameForms {

    /**
     * Whether [corrected] may take the place of [written]: they differ in one name alone, and it is the
     * same name with another ending or a name in [stored].
     */
    fun permitted(written: String, corrected: String, stored: Set<String>): Boolean {
        val (from, to) = difference(written.split(' '), corrected.split(' ')) ?: return false
        val named = (from + to).all { it.first().isUpperCase() }
        return named && from.size <= LONGEST && (inflects(from, to) || restores(from, to, stored))
    }

    /** What two phrases differ in, less the words and the closing punctuation they share. */
    private fun difference(written: List<String>, corrected: List<String>): Pair<List<String>, List<String>>? {
        val head = written.zip(corrected).takeWhile { (a, b) -> a == b }.size
        val from = written.drop(head)
        val to = corrected.drop(head)
        val tail = from.reversed().zip(to.reversed()).takeWhile { (a, b) -> a == b }.size
        val before = from.dropLast(tail)
        val after = to.dropLast(tail)
        val closing = before.lastOrNull().orEmpty().takeLastWhile { !it.isLetter() }
        val opening = before.firstOrNull().orEmpty().takeWhile { !it.isLetter() }
        val bare = { words: List<String> ->
            words.joinToString(" ").removePrefix(opening).removeSuffix(closing).split(' ')
        }
        // Punctuation only one of the two carries stays on its word, and the comparison refuses it.
        return (bare(before) to bare(after)).takeIf { (a, b) -> (a + b).none { it.isEmpty() } }
    }

    /** Whether [to] is [from] with other endings, in a script that declines. */
    private fun inflects(from: List<String>, to: List<String>): Boolean =
        from.size == to.size && from.zip(to).all { (a, b) -> a == b || a.inflectsTo(b) }

    /**
     * Whether [to] is a stored name: exactly where its script does not decline, in any case where it
     * does. Part of a name counts only where [from] is already in that script, so a surname can lose
     * an ending it was given while a short form cannot stand in for the name.
     */
    private fun restores(from: List<String>, to: List<String>, stored: Set<String>): Boolean = when {
        !to.latin() -> stored.any { inflects(it.trim().split(BLANKS), to) }
        from.size == to.size && from.all { word -> word.any { isLatin(it) } } -> stored.any { it.holds(to) }
        else -> stored.any { it.trim().split(BLANKS) == to }
    }

    /** Whether [words] stand together in this name. */
    private fun String.holds(words: List<String>): Boolean =
        trim().split(BLANKS).windowed(words.size).any { it == words }

    private fun List<String>.latin(): Boolean = all { word -> word.none { it.isLetter() && !isLatin(it) } }

    private fun String.inflectsTo(other: String): Boolean {
        // Letters alone, so that a digit or a mark cannot ride in on a name.
        if ((this + other).any { isLatin(it) || !(it.isLetter() || it == '-') }) return false
        val a = folded()
        val b = other.folded()
        val stem = a.commonPrefixWith(b).length
        return stem >= maxOf(SHORTEST_STEM, minOf(a.length, b.length) - ENDING_CUT) &&
            maxOf(a.length, b.length) - stem <= ENDING
    }

    /** Lower case and without marks, because an ending can cost a letter the mark it carried. */
    private fun String.folded(): String =
        Normalizer.normalize(lowercase(), Normalizer.Form.NFD).filter { it.isLetter() }

    fun isLatin(letter: Char): Boolean =
        letter.isLetter() && Character.UnicodeScript.of(letter.code) == Character.UnicodeScript.LATIN

    private val BLANKS = Regex("\\s+")

    /** The most words a name being corrected runs to. */
    private const val LONGEST = 4

    /** The letters two forms of one word have to share, however short the word. */
    private const val SHORTEST_STEM = 2

    /** How much of the shorter form an ending may replace, and how long an ending may be. */
    private const val ENDING_CUT = 2
    private const val ENDING = 3
}
